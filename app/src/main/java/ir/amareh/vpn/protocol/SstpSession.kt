package ir.amareh.vpn.protocol

import ir.amareh.vpn.crypto.SstpCrypto
import ir.amareh.vpn.model.ConnectionPhase
import ir.amareh.vpn.model.VpnProfile
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Complete pure-Kotlin MS-SSTP tunnel session.
 * Bridges TLS <-> SSTP/PPP <-> caller-provided TUN streams.
 *
 * Key Android hardening:
 * - Drops SoftEther/VPN Gate shared-hub broadcast & multicast noise before writing to TUN.
 * - Uses soTimeout=0 post-handshake + ticker watchdog to avoid Conscrypt TLS 1.3 timeout aborts.
 * - Validates IPv4 totalLength before SSTP 12-bit framing.
 * - Logs real TX/RX packet counts and runs an automatic in-tunnel DNS self-test.
 */
class SstpSession(
    private val profile: VpnProfile,
    private val mtu: Int,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun protectSocket(socket: Socket): Boolean
        fun onPhase(phase: ConnectionPhase)
        fun onLog(info: String)
        fun onWarn(warn: String)
        fun onTlsInfo(info: String)
        fun onAuthMethod(method: String)
        fun onIpAssigned(ip: String, dns1: String, dns2: String, mtu: Int): TunnelStreams?
        fun onTrafficSample(rxBps: Long, txBps: Long, rxTotal: Long, txTotal: Long)
        fun onPingUpdate(pingMs: Int) {}
        fun onError(message: String, retryable: Boolean)
        fun onClosed(expected: Boolean)
    }

    data class TunnelStreams(
        val input: FileInputStream,
        val output: FileOutputStream,
        val closeAll: () -> Unit
    )

    private val stopped = AtomicBoolean(false)
    private val expectedStop = AtomicBoolean(false)
    private val writeLock = Any()
    private val tunWriteLock = Any()

    private val rxBytes = AtomicLong(0L)
    private val txBytes = AtomicLong(0L)
    private val rxPackets = AtomicLong(0L)
    private val txPackets = AtomicLong(0L)
    private val droppedBcast = AtomicLong(0L)
    private val lastActivityMs = AtomicLong(System.currentTimeMillis())
    private val lastTunErrLogMs = AtomicLong(0L)
    private val probeSentMs = AtomicLong(0L)
    private val probeDone = AtomicBoolean(false)

    @Volatile
    private var assignedIpBytes: ByteArray? = null

    @Volatile
    private var assignedIpStr: String = ""

    @Volatile
    private var rawSocket: Socket? = null

    @Volatile
    private var sslSocket: SSLSocket? = null

    @Volatile
    private var outStream: OutputStream? = null

    @Volatile
    private var tunStreams: TunnelStreams? = null

    @Volatile
    private var pppLayer: PppLayer? = null

    @Volatile
    private var serverCertDer: ByteArray? = null

    @Volatile
    private var cryptoBindingReq: CryptoBindingRequest? = null

    @Volatile
    private var fatalErrorMessage: String? = null

    @Volatile
    private var lastWriteError: String? = null

    private var tunReaderThread: Thread? = null
    private var tickerThread: Thread? = null

    fun runBlocking() {
        var retryable = true
        try {
            val host = profile.host
            val port = profile.port
            if (host.isBlank()) {
                retryable = false
                throw IOException("Server address is empty")
            }

            // 1. DNS Resolution
            callbacks.onPhase(ConnectionPhase.RESOLVING)
            callbacks.onLog("Resolving $host:$port ...")
            val resolvedIp = InetAddress.getByName(host)
            if (stopped.get()) return
            callbacks.onLog("Resolved -> ${resolvedIp.hostAddress}:$port")

            // 2. TCP + TLS Handshake
            callbacks.onPhase(ConnectionPhase.TLS_HANDSHAKE)
            val plain = Socket()
            rawSocket = plain
            // CRITICAL: bind() forces the OS to allocate the underlying POSIX socket fd immediately!
            // Calling VpnService.protect(Socket) before fd exists silently returns false on Android,
            // causing the SSTP tunnel socket to loop back into tun0 once routes come up.
            plain.bind(InetSocketAddress(0))
            val protected = callbacks.protectSocket(plain)
            if (protected) {
                callbacks.onLog("Socket protected from VPN loop (OK)")
            } else {
                callbacks.onWarn("protect(socket) returned false (relying on app bypass)")
            }
            plain.tcpNoDelay = true
            plain.keepAlive = true
            // Do NOT override SO_RCVBUF / SO_SNDBUF manually: on Android/Linux that disables
            // kernel TCP autotuning (default 2MB-8MB window on LTE/Wi-Fi) and hurts high-RTT SSTP speed.
            val connectStartMs = System.currentTimeMillis()
            plain.connect(InetSocketAddress(resolvedIp, port), CONNECT_TIMEOUT_MS)
            val tcpRttMs = (System.currentTimeMillis() - connectStartMs).toInt().coerceAtLeast(1)
            callbacks.onPingUpdate(tcpRttMs)
            callbacks.onLog("TCP connected in ${tcpRttMs}ms")
            plain.soTimeout = HANDSHAKE_TIMEOUT_MS

            val sslFactory = createSslContext(profile.ignoreSslCert).socketFactory
            val ssl = sslFactory.createSocket(plain, host, port, true) as SSLSocket
            sslSocket = ssl
            ssl.soTimeout = HANDSHAKE_TIMEOUT_MS
            try {
                val params = ssl.sslParameters ?: SSLParameters()
                params.serverNames = listOf(SNIHostName(host))
                ssl.sslParameters = params
            } catch (_: Exception) {
                // Non-fatal on IP literal hosts
            }
            ssl.startHandshake()

            val session = ssl.session
            val tlsSummary = "${session.protocol} • ${session.cipherSuite}"
            callbacks.onTlsInfo(tlsSummary)
            callbacks.onLog("TLS established: $tlsSummary")

            val certChain = session.peerCertificates
            if (certChain.isEmpty()) {
                throw IOException("Server did not present a TLS certificate")
            }
            serverCertDer = certChain[0].encoded

            val input = BufferedInputStream(ssl.inputStream, 131072)
            val output = BufferedOutputStream(ssl.outputStream, 131072)
            outStream = output

            // 3. SSTP_DUPLEX_POST HTTP Upgrade
            callbacks.onPhase(ConnectionPhase.SSTP_HANDSHAKE)
            val correlationId = ByteUtils.newCorrelationId()
            val hostHeader = if (port == 443) host else "$host:$port"
            val httpReq = buildString {
                append("SSTP_DUPLEX_POST ").append(SstpConstants.SSTP_URI).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                append("Content-Length: 18446744073709551615\r\n")
                append("SSTPCORRELATIONID: ").append(correlationId).append("\r\n")
                append("\r\n")
            }
            writeRaw(httpReq.toByteArray(StandardCharsets.US_ASCII))

            val statusLine = readHttpResponseHeaders(input)
            callbacks.onLog("SSTP HTTP: $statusLine")
            if (!statusLine.contains(" 200 ")) {
                retryable = false
                throw IOException("Server rejected SSTP upgrade: $statusLine")
            }

            // 4. Send SSTP_MSG_CALL_CONNECT_REQUEST
            writeRaw(SstpPacketCodec.buildCallConnectRequest())
            val hdrBuf = ByteArray(4)

            val bindingReq = awaitCallConnectAck(input, hdrBuf)
            cryptoBindingReq = bindingReq
            val chosenHash = SstpCrypto.chooseHashProtocol(bindingReq.hashProtocolBitmask)
            val hashName = if (chosenHash == SstpCrypto.CERT_HASH_PROTOCOL_SHA256) "SHA-256" else "SHA-1"
            callbacks.onLog("SSTP Call Connect ACK (CryptoBinding=$hashName)")

            // Clear socket read timeout so Android Conscrypt never aborts TLS 1.3 mid-frame;
            // dead-peer detection is handled cleanly by tickerThread watchdog below.
            plain.soTimeout = 0
            ssl.soTimeout = 0
            lastActivityMs.set(System.currentTimeMillis())

            // 5. Start PPP Negotiation
            callbacks.onPhase(ConnectionPhase.PPP_NEGOTIATING)
            val ppp = PppLayer(
                username = profile.username,
                password = profile.password,
                domain = profile.domain,
                desiredMtu = mtu,
                listener = object : PppLayer.Listener {
                    override fun sendPppFrame(frame: ByteArray) {
                        writeRawSafe(SstpPacketCodec.buildDataPacket(frame))
                    }

                    override fun deliverIpv4Packet(packet: ByteArray, offset: Int, length: Int) {
                        if (length < 20) return
                        val ver = (packet[offset].toInt() ushr 4) and 0x0F
                        if (ver != 4) return

                        // Check for our in-tunnel self-test / live ping reply (UDP src=8.8.8.8:53, dstPort=54321)
                        if (length >= 28) {
                            val proto = packet[offset + 9].toInt() and 0xFF
                            val ihl = (packet[offset].toInt() and 0x0F) * 4
                            if (proto == 17 && offset + ihl + 4 <= offset + length) {
                                val srcPort = ByteUtils.readU16BE(packet, offset + ihl)
                                val dstPort = ByteUtils.readU16BE(packet, offset + ihl + 2)
                                if (srcPort == 53 && dstPort == PROBE_SRC_PORT) {
                                    val sentAt = probeSentMs.get()
                                    if (sentAt > 0L) {
                                        val rtt = (System.currentTimeMillis() - sentAt).toInt().coerceAtLeast(1)
                                        callbacks.onPingUpdate(rtt)
                                        if (probeDone.compareAndSet(false, true)) {
                                            callbacks.onLog("Self-test OK: DNS reply inside tunnel in ${rtt}ms")
                                        }
                                    }
                                    return
                                }
                            }
                        }

                        // Filter out shared-hub broadcast (255.255.255.255) & multicast (224.0.0.0/4)
                        // and packets not addressed to our assigned tunnel IPv4.
                        val d0 = packet[offset + 16].toInt() and 0xFF
                        val d1 = packet[offset + 17].toInt() and 0xFF
                        val d2 = packet[offset + 18].toInt() and 0xFF
                        val d3 = packet[offset + 19].toInt() and 0xFF
                        val isBroadcast = (d0 == 255 && d1 == 255 && d2 == 255 && d3 == 255) ||
                            (d0 == 224 || d0 in 225..239)
                        val myIp = assignedIpBytes
                        val isForMe = myIp == null || (
                            packet[offset + 16] == myIp[0] &&
                                packet[offset + 17] == myIp[1] &&
                                packet[offset + 18] == myIp[2] &&
                                packet[offset + 19] == myIp[3]
                            )
                        if (isBroadcast || !isForMe) {
                            droppedBcast.incrementAndGet()
                            return
                        }

                        val tun = tunStreams ?: return
                        try {
                            synchronized(tunWriteLock) {
                                tun.output.write(packet, offset, length)
                            }
                            rxBytes.addAndGet(length.toLong())
                            rxPackets.incrementAndGet()
                        } catch (e: IOException) {
                            if (!stopped.get()) {
                                val now = System.currentTimeMillis()
                                val prev = lastTunErrLogMs.get()
                                if (now - prev > 5000L && lastTunErrLogMs.compareAndSet(prev, now)) {
                                    callbacks.onWarn("TUN write error: ${e.message}")
                                }
                            }
                        }
                    }

                    override fun onLog(info: String) = callbacks.onLog(info)
                    override fun onWarn(warn: String) = callbacks.onWarn(warn)
                    override fun onPhaseAuth() = callbacks.onPhase(ConnectionPhase.AUTHENTICATING)

                    override fun onAuthComplete(hlak32: ByteArray, method: String) {
                        callbacks.onAuthMethod(method)
                        val cert = serverCertDer ?: ByteArray(0)
                        val req = cryptoBindingReq
                        if (req != null && cert.isNotEmpty()) {
                            val hp = SstpCrypto.chooseHashProtocol(req.hashProtocolBitmask)
                            val connectedPkt = SstpCrypto.buildCallConnectedPacket(
                                nonce32 = req.nonce32,
                                serverCertDer = cert,
                                hashProtocol = hp,
                                hlak32 = hlak32
                            )
                            writeRawSafe(connectedPkt)
                            callbacks.onLog("SSTP Call Connected sent (CryptoBinding OK)")
                        }
                    }

                    override fun onPhaseIpConfig() = callbacks.onPhase(ConnectionPhase.IP_CONFIG)

                    override fun onIpReady(ip: String, dns1: String, dns2: String, mtu: Int) {
                        assignedIpStr = ip
                        assignedIpBytes = ByteUtils.ipv4StringToBytes(ip)
                        callbacks.onLog("Tunnel UP -> IP $ip, DNS $dns1 / $dns2, MTU $mtu")
                        val streams = callbacks.onIpAssigned(ip, dns1, dns2, mtu)
                        if (streams == null) {
                            fatalErrorMessage = "Could not establish Android VPN interface"
                            stop(expected = false)
                            return
                        }
                        tunStreams = streams
                        startTunReader(streams.input)
                        callbacks.onPhase(ConnectionPhase.CONNECTED)
                        sendInTunnelDnsProbe(ip)
                    }

                    override fun onRemoteTerminate(reason: String) {
                        fatalErrorMessage = reason
                        stop(expected = false)
                    }

                    override fun onFatalError(message: String) {
                        fatalErrorMessage = message
                        if (message.contains("Authentication failed", ignoreCase = true) ||
                            message.contains("E=691") ||
                            message.contains("E=647") ||
                            message.contains("E=648") ||
                            message.contains("E=649")
                        ) {
                            retryable = false
                        }
                        stop(expected = false)
                    }
                }
            )
            pppLayer = ppp
            startTicker()
            ppp.startLcp()

            // 6. Main TLS Reader Loop (zero-allocation data hot path)
            val rxDataBuf = ByteArray(SstpConstants.MAX_PACKET_SIZE)
            var shouldBreak = false
            while (!stopped.get() && !shouldBreak) {
                try {
                    SstpPacketCodec.readFrameZeroCopy(
                        input = input,
                        headerBuf = hdrBuf,
                        dataBuf = rxDataBuf,
                        onData = { buf, len ->
                            lastActivityMs.set(System.currentTimeMillis())
                            ppp.handleIncomingFrame(buf, len)
                        },
                        onControl = { frame ->
                            lastActivityMs.set(System.currentTimeMillis())
                            when (frame.messageType) {
                                SstpConstants.MSG_ECHO_REQUEST -> {
                                    writeRawSafe(SstpPacketCodec.buildSimpleControl(SstpConstants.MSG_ECHO_RESPONSE))
                                }
                                SstpConstants.MSG_ECHO_RESPONSE -> {
                                    // Keepalive ACK received
                                }
                                SstpConstants.MSG_CALL_ABORT -> {
                                    val status = SstpPacketCodec.parseStatusInfo(frame)
                                    throw IOException("Server aborted SSTP call: $status")
                                }
                                SstpConstants.MSG_CALL_DISCONNECT -> {
                                    writeRawSafe(SstpPacketCodec.buildSimpleControl(SstpConstants.MSG_CALL_DISCONNECT_ACK))
                                    val status = SstpPacketCodec.parseStatusInfo(frame)
                                    if (status.contains("NO_ERROR") && expectedStop.get()) {
                                        shouldBreak = true
                                    } else {
                                        throw IOException("Server disconnected: $status")
                                    }
                                }
                                SstpConstants.MSG_CALL_DISCONNECT_ACK -> {
                                    shouldBreak = true
                                }
                            }
                        }
                    )
                } catch (_: SocketTimeoutException) {
                    val idleMs = System.currentTimeMillis() - lastActivityMs.get()
                    if (idleMs > DEAD_TIMEOUT_MS) {
                        throw IOException("Connection timed out (no response from server)")
                    }
                    continue
                }
            }

            fatalErrorMessage?.let { msg ->
                if (!expectedStop.get()) {
                    callbacks.onError(msg, retryable)
                }
            }
        } catch (e: Exception) {
            if (!expectedStop.get()) {
                val writeHint = lastWriteError?.let { " [write: $it]" }.orEmpty()
                val msg = fatalErrorMessage ?: when (e) {
                    is EOFException -> "Server closed the connection$writeHint"
                    is java.net.UnknownHostException -> "Cannot resolve server hostname"
                    is javax.net.ssl.SSLHandshakeException ->
                        if (!profile.ignoreSslCert) "SSL certificate rejected (enable Ignore SSL Cert)"
                        else "TLS handshake failed: ${e.message}"
                    is java.net.ConnectException -> "Connection refused by server (check address/port)"
                    is SocketTimeoutException -> "Connection timed out"
                    else -> "${e.javaClass.simpleName}: ${e.message ?: "Connection error"}$writeHint"
                }
                callbacks.onLog(
                    "Session ended: tx=${txPackets.get()} pkts, rx=${rxPackets.get()} pkts, dropped=${droppedBcast.get()} bcast"
                )
                if (msg.contains("SSL certificate rejected", ignoreCase = true)) {
                    retryable = false
                }
                callbacks.onError(msg, retryable)
            }
        } finally {
            cleanupResources()
            callbacks.onClosed(expectedStop.get())
        }
    }

    fun stop(expected: Boolean) {
        if (expected) expectedStop.set(true)
        if (!stopped.compareAndSet(false, true)) return

        if (expected) {
            Thread {
                try {
                    pppLayer?.sendLcpTerminate()
                    writeRawSafe(SstpPacketCodec.buildDisconnect())
                } catch (_: Exception) {
                }
            }.start()
        }

        try { sslSocket?.close() } catch (_: Exception) {}
        try { rawSocket?.close() } catch (_: Exception) {}
        try { tunStreams?.closeAll?.invoke() } catch (_: Exception) {}
    }

    private fun startTunReader(tunIn: FileInputStream) {
        val t = Thread({
            val buf = ByteArray(32768)
            val txFrameBuf = ByteArray(4100)
            try {
                while (!stopped.get()) {
                    val n = tunIn.read(buf)
                    if (n < 0) break
                    if (n == 0) {
                        // Safety guard against non-blocking TUN returning 0 (never burn 100% CPU)
                        try { Thread.sleep(1L) } catch (_: InterruptedException) { break }
                        continue
                    }
                    if (n < 20) continue
                    val version = (buf[0].toInt() ushr 4) and 0x0F
                    if (version != 4) continue
                    val ipTotalLen = ByteUtils.readU16BE(buf, 2)
                    if (ipTotalLen < 20 || ipTotalLen > 4080 || ipTotalLen > n) continue

                    // Fast-path: drop QUIC (UDP:443) so Instagram, YouTube & Chrome immediately use
                    // TCP HTTP/2, which performs dramatically better inside TCP-based SSTP tunnels.
                    val proto = buf[9].toInt() and 0xFF
                    if (proto == 17) {
                        val ihl = (buf[0].toInt() and 0x0F) * 4
                        if (ihl + 4 <= ipTotalLen) {
                            val dstPort = ByteUtils.readU16BE(buf, ihl + 2)
                            if (dstPort == 443) continue
                        }
                    }

                    val frameLen = SstpPacketCodec.encodeIpv4DataPacketInto(buf, 0, ipTotalLen, txFrameBuf)
                    // Smart flush: only flush immediately when no more packets are queued in TUN
                    val moreQueued = try { tunIn.available() > 0 } catch (_: Exception) { false }
                    if (!writeRawRangeSafe(txFrameBuf, 0, frameLen, flush = !moreQueued)) {
                        if (!stopped.get()) {
                            callbacks.onWarn("Tunnel socket write failed: ${lastWriteError ?: "unknown"}")
                        }
                        break
                    }
                    txBytes.addAndGet(ipTotalLen.toLong())
                    txPackets.incrementAndGet()
                }
            } catch (e: IOException) {
                if (!stopped.get()) {
                    callbacks.onWarn("TUN read closed: ${e.message}")
                }
            }
        }, "AmarehVPN-TunReader").apply { isDaemon = true }
        tunReaderThread = t
        t.start()
    }

    private fun startTicker() {
        val t = Thread({
            var prevRx = 0L
            var prevTx = 0L
            var tick = 0
            while (!stopped.get()) {
                try {
                    Thread.sleep(1000L)
                } catch (_: InterruptedException) {
                    break
                }
                if (stopped.get()) break
                tick++

                val curRx = rxBytes.get()
                val curTx = txBytes.get()
                val dRx = (curRx - prevRx).coerceAtLeast(0L)
                val dTx = (curTx - prevTx).coerceAtLeast(0L)
                prevRx = curRx
                prevTx = curTx
                callbacks.onTrafficSample(dRx, dTx, curRx, curTx)

                val p = pppLayer
                if (p != null && p.stage != PppLayer.Stage.OPEN && p.stage != PppLayer.Stage.CLOSED) {
                    if (tick % 2 == 0) {
                        p.retransmitIfPending()
                    }
                    if (tick > 25) {
                        fatalErrorMessage = "PPP negotiation timed out"
                        stop(expected = false)
                        break
                    }
                } else {
                    // Watchdog: detect silent dead link cleanly without Conscrypt soTimeout issues
                    val idleMs = System.currentTimeMillis() - lastActivityMs.get()
                    if (idleMs > DEAD_TIMEOUT_MS) {
                        fatalErrorMessage = "Connection lost (no keepalive from server for ${idleMs / 1000}s)"
                        stop(expected = false)
                        break
                    }
                    if (tick % 12 == 0) {
                        writeRawSafe(SstpPacketCodec.buildSimpleControl(SstpConstants.MSG_ECHO_REQUEST))
                        val ip = assignedIpStr
                        if (ip.isNotBlank()) sendInTunnelDnsProbe(ip)
                    }
                    if (tick % 20 == 0) {
                        callbacks.onLog(
                            "Health: TX=${txPackets.get()} pkts, RX=${rxPackets.get()} pkts, filtered=${droppedBcast.get()} bcast, idle=${idleMs / 1000}s"
                        )
                    }
                }
            }
        }, "AmarehVPN-Ticker").apply { isDaemon = true }
        tickerThread = t
        t.start()
    }

    private fun sendInTunnelDnsProbe(srcIp: String) {
        try {
            val src = ByteUtils.ipv4StringToBytes(srcIp) ?: return
            val dst = byteArrayOf(8, 8, 8, 8)
            // DNS query for "example.com"
            val qname = byteArrayOf(
                7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(),
                'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
                3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 0
            )
            val dnsLen = 12 + qname.size + 4
            val udpLen = 8 + dnsLen
            val ipLen = 20 + udpLen
            val pkt = ByteArray(ipLen)
            pkt[0] = 0x45
            ByteUtils.writeU16BE(pkt, 2, ipLen)
            pkt[8] = 64
            pkt[9] = 17 // UDP
            System.arraycopy(src, 0, pkt, 12, 4)
            System.arraycopy(dst, 0, pkt, 16, 4)
            val csum = ipv4Checksum(pkt, 0, 20)
            ByteUtils.writeU16BE(pkt, 10, csum)
            ByteUtils.writeU16BE(pkt, 20, PROBE_SRC_PORT)
            ByteUtils.writeU16BE(pkt, 22, 53)
            ByteUtils.writeU16BE(pkt, 24, udpLen)
            pkt[28] = 0x41; pkt[29] = 0x56 // TxID "AV"
            pkt[30] = 0x01; pkt[31] = 0x00 // RD=1
            pkt[32] = 0x00; pkt[33] = 0x01 // QDCOUNT=1
            System.arraycopy(qname, 0, pkt, 40, qname.size)
            val tail = 40 + qname.size
            pkt[tail] = 0; pkt[tail + 1] = 1 // A
            pkt[tail + 2] = 0; pkt[tail + 3] = 1 // IN

            probeSentMs.set(System.currentTimeMillis())
            writeRawSafe(SstpPacketCodec.buildIpv4DataPacket(pkt, 0, ipLen))
        } catch (_: Exception) {
        }
    }

    private fun ipv4Checksum(buf: ByteArray, off: Int, len: Int): Int {
        var sum = 0
        var i = off
        while (i < off + len) {
            val hi = buf[i].toInt() and 0xFF
            val lo = if (i + 1 < off + len) buf[i + 1].toInt() and 0xFF else 0
            sum += (hi shl 8) or lo
            i += 2
        }
        while ((sum ushr 16) != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        return sum.inv() and 0xFFFF
    }

    private fun awaitCallConnectAck(input: InputStream, hdrBuf: ByteArray): CryptoBindingRequest {
        val deadline = System.currentTimeMillis() + HANDSHAKE_TIMEOUT_MS
        while (!stopped.get() && System.currentTimeMillis() < deadline) {
            val frame = SstpPacketCodec.readFrame(input, hdrBuf)
            if (frame is SstpFrame.Control) {
                when (frame.messageType) {
                    SstpConstants.MSG_CALL_CONNECT_ACK -> {
                        return SstpPacketCodec.parseCryptoBindingRequest(frame)
                            ?: throw IOException("Missing CryptoBindingRequest in CallConnectAck")
                    }
                    SstpConstants.MSG_CALL_CONNECT_NAK -> {
                        val status = SstpPacketCodec.parseStatusInfo(frame)
                        throw IOException("SSTP CallConnect NAK: $status")
                    }
                    SstpConstants.MSG_CALL_ABORT -> {
                        val status = SstpPacketCodec.parseStatusInfo(frame)
                        throw IOException("SSTP Call Aborted: $status")
                    }
                    SstpConstants.MSG_ECHO_REQUEST -> {
                        writeRaw(SstpPacketCodec.buildSimpleControl(SstpConstants.MSG_ECHO_RESPONSE))
                    }
                }
            }
        }
        throw IOException("Timed out waiting for SSTP CallConnectAck")
    }

    private fun readHttpResponseHeaders(input: InputStream): String {
        val out = StringBuilder()
        var prev3 = 0
        var prev2 = 0
        var prev1 = 0
        while (out.length < 8192) {
            val b = input.read()
            if (b < 0) throw EOFException("Server closed connection during SSTP HTTP handshake")
            out.append(b.toChar())
            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                break
            }
            prev3 = prev2; prev2 = prev1; prev1 = b
        }
        return out.toString().lineSequence().firstOrNull()?.trim().orEmpty()
    }

    private fun writeRaw(bytes: ByteArray) {
        val out = outStream ?: throw IOException("Output stream not initialized")
        synchronized(writeLock) {
            out.write(bytes)
            out.flush()
        }
    }

    private fun writeRawSafe(bytes: ByteArray): Boolean =
        writeRawRangeSafe(bytes, 0, bytes.size, flush = true)

    private fun writeRawRangeSafe(bytes: ByteArray, offset: Int, length: Int, flush: Boolean): Boolean {
        return try {
            val out = outStream ?: throw IOException("Output stream not initialized")
            synchronized(writeLock) {
                out.write(bytes, offset, length)
                if (flush) out.flush()
            }
            true
        } catch (e: IOException) {
            lastWriteError = e.message ?: e.javaClass.simpleName
            false
        }
    }

    private fun cleanupResources() {
        stopped.set(true)
        tickerThread?.interrupt()
        tunReaderThread?.interrupt()
        try { tunStreams?.closeAll?.invoke() } catch (_: Exception) {}
        try { sslSocket?.close() } catch (_: Exception) {}
        try { rawSocket?.close() } catch (_: Exception) {}
        tunStreams = null
        outStream = null
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val HANDSHAKE_TIMEOUT_MS = 15_000
        private const val DEAD_TIMEOUT_MS = 45_000L
        private const val PROBE_SRC_PORT = 54321

        fun createSslContext(ignoreCert: Boolean): SSLContext {
            val ctx = SSLContext.getInstance("TLS")
            if (ignoreCert) {
                val trustAll = arrayOf<javax.net.ssl.TrustManager>(object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
                    override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                })
                ctx.init(null, trustAll, SecureRandom())
            } else {
                ctx.init(null, null, SecureRandom())
            }
            return ctx
        }
    }
}
