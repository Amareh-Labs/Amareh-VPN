package ir.amareh.vpn.protocol

import ir.amareh.vpn.crypto.MsChapV2
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin PPP + LCP + MS-CHAPv2 + PAP + IPCP state machine for SSTP tunnels.
 * Handles SoftEther / VPN Gate, Windows RRAS, MikroTik, and Azure VPN quirks.
 */
class PppLayer(
    private val username: String,
    private val password: String,
    private val domain: String,
    private val desiredMtu: Int,
    private val listener: Listener
) {
    interface Listener {
        fun sendPppFrame(frame: ByteArray)
        fun deliverIpv4Packet(packet: ByteArray, offset: Int, length: Int)
        fun onLog(info: String)
        fun onWarn(warn: String)
        fun onPhaseAuth()
        fun onAuthComplete(hlak32: ByteArray, method: String)
        fun onPhaseIpConfig()
        fun onIpReady(ip: String, dns1: String, dns2: String, mtu: Int)
        fun onRemoteTerminate(reason: String)
        fun onFatalError(message: String)
    }

    enum class Stage { LCP, AUTH, IPCP, OPEN, CLOSED }

    @Volatile
    var stage: Stage = Stage.LCP
        private set

    private var negotiatedMtu: Int = desiredMtu.coerceIn(1280, 1500)
    private var localMagic: Int = ByteUtils.randomInt().let { if (it == 0) 0x5A17C391 else it }
    private var sendMruInLcp: Boolean = true
    private var sendMagicInLcp: Boolean = true
    private var lcpReqId: Int = 1
    private var localLcpAcked: Boolean = false
    private var peerLcpAcked: Boolean = false
    private var lcpOpenDone: Boolean = false

    // Auth negotiation
    private var peerAuthProto: Int = 0 // 0 = none, 0xC223 = CHAP, 0xC023 = PAP
    private var peerChapAlgo: Int = 0  // 0x81 = MS-CHAPv2
    private var authDone: Boolean = false
    private var papReqId: Int = 1

    // Saved MS-CHAPv2 state for verifying server's Success S=... and deriving HLAK
    private var lastPeerChallenge: ByteArray? = null
    private var lastAuthChallenge: ByteArray? = null
    private var lastNtHashHash: ByteArray? = null
    private var lastNtResponse: ByteArray? = null
    private var lastAuthUserBytes: ByteArray? = null

    // IPCP state
    private var ipcpReqId: Int = 1
    private var wantIpOption: Boolean = true
    private var wantDns1Option: Boolean = true
    private var wantDns2Option: Boolean = true
    private var assignedIp: String = "0.0.0.0"
    private var assignedDns1: String = "0.0.0.0"
    private var assignedDns2: String = "0.0.0.0"
    private var localIpcpAcked: Boolean = false
    private var peerIpcpAcked: Boolean = false
    private var ipReadyNotified: Boolean = false

    private val effectiveUserName: String
        get() = if (domain.isNotBlank() && !username.contains('\\')) {
            "${domain.trim()}\\${username.trim()}"
        } else {
            username.trim()
        }

    fun startLcp() {
        stage = Stage.LCP
        sendLcpConfigureRequest()
    }

    fun retransmitIfPending() {
        when (stage) {
            Stage.LCP -> if (!localLcpAcked) sendLcpConfigureRequest()
            Stage.AUTH -> if (peerAuthProto == PROTO_PAP && !authDone) sendPapRequest()
            Stage.IPCP -> if (!localIpcpAcked) sendIpcpConfigureRequest()
            else -> {}
        }
    }

    fun handleIncomingFrame(raw: ByteArray, length: Int = raw.size) {
        if (length <= 0) return
        var pos = 0
        // Strip PPP Address (0xFF) & Control (0x03) if present
        if (length >= 2 && (raw[0].toInt() and 0xFF) == 0xFF && (raw[1].toInt() and 0xFF) == 0x03) {
            pos = 2
        }
        if (pos >= length) return

        // Support Protocol-Field-Compression (1-byte protocol if LSB is 1)
        val first = raw[pos].toInt() and 0xFF
        val protocol: Int
        if ((first and 0x01) == 1) {
            protocol = first
            pos += 1
        } else {
            if (pos + 2 > length) return
            protocol = ByteUtils.readU16BE(raw, pos)
            pos += 2
        }

        val payloadLen = length - pos
        if (payloadLen <= 0) return

        when (protocol) {
            PROTO_IP -> {
                listener.deliverIpv4Packet(raw, pos, payloadLen)
            }
            PROTO_LCP -> handleLcp(raw, pos, payloadLen)
            PROTO_PAP -> handlePap(raw, pos, payloadLen)
            PROTO_CHAP -> handleChap(raw, pos, payloadLen)
            PROTO_IPCP -> handleIpcp(raw, pos, payloadLen)
            PROTO_IPV6CP, PROTO_CCP -> {
                sendLcpProtocolReject(protocol, raw, pos, payloadLen)
            }
            else -> {
                if (stage == Stage.OPEN || stage == Stage.IPCP) {
                    sendLcpProtocolReject(protocol, raw, pos, payloadLen)
                }
            }
        }
    }

    fun sendLcpTerminate() {
        stage = Stage.CLOSED
        val pkt = buildControlPacket(PROTO_LCP, CODE_TERM_REQ, nextId(lcpReqId++), ByteArray(0))
        listener.sendPppFrame(pkt)
    }

    private fun nextId(n: Int): Int = (n and 0xFF).let { if (it == 0) 1 else it }

    private fun buildControlPacket(protocol: Int, code: Int, id: Int, body: ByteArray): ByteArray {
        val totalPppLen = 4 + body.size
        val out = ByteArray(4 + totalPppLen) // 2B FF03 + 2B proto + 4B hdr + body
        out[0] = 0xFF.toByte()
        out[1] = 0x03.toByte()
        ByteUtils.writeU16BE(out, 2, protocol)
        out[4] = code.toByte()
        out[5] = id.toByte()
        ByteUtils.writeU16BE(out, 6, totalPppLen)
        if (body.isNotEmpty()) {
            System.arraycopy(body, 0, out, 8, body.size)
        }
        return out
    }

    // ==================== LCP (0xC021) ====================

    private fun sendLcpConfigureRequest() {
        val opts = ByteArrayOutputStream()
        if (sendMruInLcp) {
            opts.write(1) // MRU
            opts.write(4)
            opts.write((negotiatedMtu ushr 8) and 0xFF)
            opts.write(negotiatedMtu and 0xFF)
        }
        if (sendMagicInLcp) {
            opts.write(5) // Magic-Number
            opts.write(6)
            opts.write((localMagic ushr 24) and 0xFF)
            opts.write((localMagic ushr 16) and 0xFF)
            opts.write((localMagic ushr 8) and 0xFF)
            opts.write(localMagic and 0xFF)
        }
        val pkt = buildControlPacket(PROTO_LCP, CODE_CONF_REQ, nextId(lcpReqId++), opts.toByteArray())
        listener.sendPppFrame(pkt)
    }

    private fun sendLcpProtocolReject(badProto: Int, payload: ByteArray, offset: Int, length: Int) {
        val copyLen = length.coerceAtMost(128)
        val body = ByteArray(2 + copyLen)
        ByteUtils.writeU16BE(body, 0, badProto)
        System.arraycopy(payload, offset, body, 2, copyLen)
        listener.sendPppFrame(buildControlPacket(PROTO_LCP, CODE_PROTO_REJ, nextId(lcpReqId++), body))
    }

    private fun handleLcp(buf: ByteArray, offset: Int, maxLen: Int) {
        if (maxLen < 4) return
        val code = ByteUtils.readU8(buf, offset)
        val id = ByteUtils.readU8(buf, offset + 1)
        val len = ByteUtils.readU16BE(buf, offset + 2).coerceAtMost(maxLen)
        val optStart = offset + 4
        val optEnd = offset + len

        when (code) {
            CODE_CONF_REQ -> handleLcpConfReq(id, buf, optStart, optEnd)
            CODE_CONF_ACK -> {
                localLcpAcked = true
                listener.onLog("LCP Configure-Ack received (MTU=$negotiatedMtu)")
                checkLcpOpened()
            }
            CODE_CONF_NAK -> {
                var p = optStart
                while (p + 2 <= optEnd) {
                    val type = ByteUtils.readU8(buf, p)
                    val olen = ByteUtils.readU8(buf, p + 1)
                    if (olen < 2 || p + olen > optEnd) break
                    if (type == 1 && olen >= 4) {
                        val suggested = ByteUtils.readU16BE(buf, p + 2).coerceIn(1280, 1500)
                        negotiatedMtu = suggested
                    } else if (type == 5 && olen >= 6) {
                        localMagic = ByteUtils.randomInt().let { if (it == 0) 0x3C71B2A5 else it }
                    }
                    p += olen
                }
                sendLcpConfigureRequest()
            }
            CODE_CONF_REJ -> {
                var p = optStart
                while (p + 2 <= optEnd) {
                    val type = ByteUtils.readU8(buf, p)
                    val olen = ByteUtils.readU8(buf, p + 1)
                    if (olen < 2 || p + olen > optEnd) break
                    when (type) {
                        1 -> sendMruInLcp = false
                        5 -> sendMagicInLcp = false
                    }
                    p += olen
                }
                sendLcpConfigureRequest()
            }
            CODE_ECHO_REQ -> {
                // Reply with our own magic number + echo payload
                val echoBody = ByteArray(len - 4)
                if (echoBody.isNotEmpty()) {
                    System.arraycopy(buf, optStart, echoBody, 0, echoBody.size)
                }
                if (echoBody.size >= 4) {
                    ByteUtils.writeU32BE(echoBody, 0, localMagic)
                }
                listener.sendPppFrame(buildControlPacket(PROTO_LCP, CODE_ECHO_REPLY, id, echoBody))
            }
            CODE_TERM_REQ -> {
                listener.sendPppFrame(buildControlPacket(PROTO_LCP, CODE_TERM_ACK, id, ByteArray(0)))
                stage = Stage.CLOSED
                listener.onRemoteTerminate("Server sent LCP Terminate-Request")
            }
            CODE_TERM_ACK -> {
                stage = Stage.CLOSED
            }
        }
    }

    private fun handleLcpConfReq(id: Int, buf: ByteArray, start: Int, end: Int) {
        val nakOpts = ByteArrayOutputStream()
        val rejOpts = ByteArrayOutputStream()
        var p = start
        var foundAuthProto = 0
        var foundChapAlgo = 0
        var peerMtuOffer = -1

        while (p + 2 <= end) {
            val type = ByteUtils.readU8(buf, p)
            val olen = ByteUtils.readU8(buf, p + 1)
            if (olen < 2 || p + olen > end) break
            when (type) {
                1 -> { // MRU
                    if (olen == 4) {
                        peerMtuOffer = ByteUtils.readU16BE(buf, p + 2)
                    } else {
                        rejOpts.write(buf, p, olen)
                    }
                }
                3 -> { // Authentication-Protocol
                    val proto = if (olen >= 4) ByteUtils.readU16BE(buf, p + 2) else 0
                    if (proto == PROTO_CHAP && olen >= 5) {
                        val algo = ByteUtils.readU8(buf, p + 4)
                        if (algo == CHAP_ALGO_MSCHAPV2) {
                            foundAuthProto = PROTO_CHAP
                            foundChapAlgo = CHAP_ALGO_MSCHAPV2
                        } else {
                            // Nak proposing MS-CHAPv2
                            nakOpts.write(byteArrayOf(3, 5, 0xC2.toByte(), 0x23, CHAP_ALGO_MSCHAPV2.toByte()))
                        }
                    } else if (proto == PROTO_PAP && olen == 4) {
                        foundAuthProto = PROTO_PAP
                    } else {
                        // Propose MS-CHAPv2
                        nakOpts.write(byteArrayOf(3, 5, 0xC2.toByte(), 0x23, CHAP_ALGO_MSCHAPV2.toByte()))
                    }
                }
                5 -> { // Magic-Number
                    if (olen == 6) {
                        val peerMagic = ByteUtils.readU32BE(buf, p + 2).toInt()
                        if (peerMagic == localMagic && peerMagic != 0) {
                            val replacement = ByteUtils.randomInt()
                            nakOpts.write(5) // Option 5: Magic-Number
                            nakOpts.write(6)
                            nakOpts.write(byteArrayOf(
                                (replacement ushr 24).toByte(),
                                (replacement ushr 16).toByte(),
                                (replacement ushr 8).toByte(),
                                replacement.toByte()
                            ))
                        }
                    } else {
                        rejOpts.write(buf, p, olen)
                    }
                }
                7, 8 -> {
                    // PFC (7) / ACFC (8) — accept (our parser handles compressed headers)
                }
                else -> {
                    rejOpts.write(buf, p, olen)
                }
            }
            p += olen
        }

        if (rejOpts.size() > 0) {
            listener.sendPppFrame(buildControlPacket(PROTO_LCP, CODE_CONF_REJ, id, rejOpts.toByteArray()))
            return
        }
        if (nakOpts.size() > 0) {
            listener.sendPppFrame(buildControlPacket(PROTO_LCP, CODE_CONF_NAK, id, nakOpts.toByteArray()))
            return
        }

        // Ack exact option bytes from server
        val ackBody = buf.copyOfRange(start, end)
        listener.sendPppFrame(buildControlPacket(PROTO_LCP, CODE_CONF_ACK, id, ackBody))
        peerAuthProto = foundAuthProto
        peerChapAlgo = foundChapAlgo
        if (peerMtuOffer in 1280..1500) {
            negotiatedMtu = negotiatedMtu.coerceAtMost(peerMtuOffer)
        }
        peerLcpAcked = true
        val authName = when (peerAuthProto) {
            PROTO_CHAP -> "MS-CHAPv2"
            PROTO_PAP -> "PAP"
            else -> "None"
        }
        listener.onLog("LCP Peer-Ack sent (Auth=$authName)")
        checkLcpOpened()
    }

    private fun checkLcpOpened() {
        if (lcpOpenDone || !localLcpAcked || !peerLcpAcked) return
        lcpOpenDone = true

        when (peerAuthProto) {
            PROTO_CHAP -> {
                stage = Stage.AUTH
                listener.onPhaseAuth()
                listener.onLog("Waiting for MS-CHAPv2 challenge...")
            }
            PROTO_PAP -> {
                stage = Stage.AUTH
                listener.onPhaseAuth()
                sendPapRequest()
            }
            else -> {
                // Server requires no PPP auth
                authDone = true
                listener.onAuthComplete(ByteArray(32), "None")
                startIpcp()
            }
        }
    }

    // ==================== MS-CHAPv2 (0xC223) ====================

    private fun handleChap(buf: ByteArray, offset: Int, maxLen: Int) {
        if (maxLen < 4) return
        val code = ByteUtils.readU8(buf, offset)
        val id = ByteUtils.readU8(buf, offset + 1)
        val len = ByteUtils.readU16BE(buf, offset + 2).coerceAtMost(maxLen)
        val dataStart = offset + 4
        val dataEnd = offset + len

        when (code) {
            1 -> { // Challenge
                if (dataStart >= dataEnd) return
                val valueSize = ByteUtils.readU8(buf, dataStart)
                if (valueSize < 16 || dataStart + 1 + valueSize > dataEnd) {
                    listener.onFatalError("Invalid MS-CHAPv2 challenge length: $valueSize")
                    return
                }
                val authChallenge = buf.copyOfRange(dataStart + 1, dataStart + 1 + 16)
                val peerChallenge = ByteUtils.randomBytes(16)
                val userBytes = effectiveUserName.toByteArray(StandardCharsets.UTF_8)

                val nt = MsChapV2.generateNtResponse(
                    authChallenge16 = authChallenge,
                    peerChallenge16 = peerChallenge,
                    userName = userBytes,
                    password = password
                )

                lastPeerChallenge = peerChallenge
                lastAuthChallenge = authChallenge
                lastNtHashHash = nt.ntHashHash
                lastNtResponse = nt.ntResponse
                lastAuthUserBytes = userBytes

                // Response value = 16B PeerChallenge + 8B reserved zeros + 24B NT-Response + 1B Flags (0) = 49B
                val body = ByteArray(1 + 49 + userBytes.size)
                body[0] = 49.toByte()
                System.arraycopy(peerChallenge, 0, body, 1, 16)
                // bytes 17..24 are 0x00 reserved
                System.arraycopy(nt.ntResponse, 0, body, 25, 24)
                body[49] = 0x00 // Flags
                System.arraycopy(userBytes, 0, body, 50, userBytes.size)

                listener.onLog("Sending MS-CHAPv2 response for '$effectiveUserName'")
                listener.sendPppFrame(buildControlPacket(PROTO_CHAP, 2, id, body))
            }
            3 -> { // Success
                val msg = if (dataEnd > dataStart) {
                    String(buf, dataStart, dataEnd - dataStart, StandardCharsets.UTF_8)
                } else ""
                val peerCh = lastPeerChallenge
                val authCh = lastAuthChallenge
                val ntHH = lastNtHashHash
                val ntResp = lastNtResponse
                val userB = lastAuthUserBytes
                if (peerCh == null || authCh == null || ntHH == null || ntResp == null || userB == null) {
                    listener.onFatalError("Unexpected MS-CHAPv2 Success state")
                    return
                }
                val sToken = msg.split(' ', '\t').firstOrNull {
                    it.startsWith("S=", ignoreCase = true)
                }
                if (sToken != null) {
                    val expected = MsChapV2.generateAuthenticatorResponse(ntHH, ntResp, peerCh, authCh, userB)
                    if (!MsChapV2.verifyAuthenticatorResponse(expected, sToken)) {
                        listener.onWarn("MS-CHAPv2 server authenticator mismatch; continuing cautiously or aborting")
                        // Some proxies modify S=; log warning & reject strictly to stay RFC compliant
                        listener.onFatalError("Server authenticator verification failed (S= mismatch)")
                        return
                    }
                }
                val hlak = MsChapV2.deriveHlak(ntHH, ntResp)
                authDone = true
                listener.onLog("MS-CHAPv2 authentication succeeded")
                listener.onAuthComplete(hlak, "MS-CHAPv2")
                startIpcp()
            }
            4 -> { // Failure
                val msg = if (dataEnd > dataStart) {
                    String(buf, dataStart, dataEnd - dataStart, StandardCharsets.UTF_8).trim()
                } else ""
                val humanMsg = explainChapFailure(msg)
                listener.onFatalError(humanMsg)
            }
        }
    }

    private fun explainChapFailure(raw: String): String {
        return when {
            "E=691" in raw -> "Authentication failed (E=691): wrong username or password"
            "E=646" in raw -> "Account restricted at this time (E=646)"
            "E=647" in raw -> "Account is disabled (E=647)"
            "E=648" in raw -> "Password has expired (E=648)"
            "E=649" in raw -> "Account does not have VPN dial-in permission (E=649)"
            raw.isNotBlank() -> "Authentication failed: $raw"
            else -> "Authentication failed (MS-CHAPv2 Failure)"
        }
    }

    // ==================== PAP (0xC023) ====================

    private fun sendPapRequest() {
        val uBytes = effectiveUserName.toByteArray(StandardCharsets.UTF_8)
        val pBytes = password.toByteArray(StandardCharsets.UTF_8)
        val body = ByteArray(1 + uBytes.size + 1 + pBytes.size)
        body[0] = uBytes.size.toByte()
        System.arraycopy(uBytes, 0, body, 1, uBytes.size)
        body[1 + uBytes.size] = pBytes.size.toByte()
        System.arraycopy(pBytes, 0, body, 2 + uBytes.size, pBytes.size)
        listener.onLog("Sending PAP authentication request for '$effectiveUserName'")
        listener.sendPppFrame(buildControlPacket(PROTO_PAP, 1, nextId(papReqId++), body))
    }

    private fun handlePap(buf: ByteArray, offset: Int, maxLen: Int) {
        if (maxLen < 4) return
        val code = ByteUtils.readU8(buf, offset)
        val len = ByteUtils.readU16BE(buf, offset + 2).coerceAtMost(maxLen)
        val msgStart = offset + 4
        val msgEnd = offset + len
        when (code) {
            2 -> { // Authenticate-Ack
                authDone = true
                listener.onLog("PAP authentication succeeded")
                // Per [MS-SSTP] §3.2.5.1, PAP uses 32 zero bytes as HLAK
                listener.onAuthComplete(ByteArray(32), "PAP")
                startIpcp()
            }
            3 -> { // Authenticate-Nak
                val msg = if (msgEnd > msgStart + 1) {
                    val mLen = ByteUtils.readU8(buf, msgStart).coerceAtMost(msgEnd - msgStart - 1)
                    String(buf, msgStart + 1, mLen, StandardCharsets.UTF_8)
                } else ""
                listener.onFatalError("PAP authentication failed${if (msg.isNotBlank()) ": $msg" else ""}")
            }
        }
    }

    // ==================== IPCP (0x8021) ====================

    private fun startIpcp() {
        stage = Stage.IPCP
        listener.onPhaseIpConfig()
        sendIpcpConfigureRequest()
    }

    private fun sendIpcpConfigureRequest() {
        val opts = ByteArrayOutputStream()
        if (wantIpOption) {
            val bytes = ByteUtils.ipv4StringToBytes(assignedIp) ?: ByteArray(4)
            opts.write(3); opts.write(6); opts.write(bytes)
        }
        if (wantDns1Option) {
            val bytes = ByteUtils.ipv4StringToBytes(assignedDns1) ?: ByteArray(4)
            opts.write(129); opts.write(6); opts.write(bytes)
        }
        if (wantDns2Option) {
            val bytes = ByteUtils.ipv4StringToBytes(assignedDns2) ?: ByteArray(4)
            opts.write(131); opts.write(6); opts.write(bytes)
        }
        listener.sendPppFrame(buildControlPacket(PROTO_IPCP, CODE_CONF_REQ, nextId(ipcpReqId++), opts.toByteArray()))
    }

    private fun handleIpcp(buf: ByteArray, offset: Int, maxLen: Int) {
        if (maxLen < 4) return
        val code = ByteUtils.readU8(buf, offset)
        val id = ByteUtils.readU8(buf, offset + 1)
        val len = ByteUtils.readU16BE(buf, offset + 2).coerceAtMost(maxLen)
        val optStart = offset + 4
        val optEnd = offset + len

        when (code) {
            CODE_CONF_REQ -> {
                // Reject Van Jacobson compression (2) or unknown; accept server IP (3)
                val rej = ByteArrayOutputStream()
                var p = optStart
                while (p + 2 <= optEnd) {
                    val type = ByteUtils.readU8(buf, p)
                    val olen = ByteUtils.readU8(buf, p + 1)
                    if (olen < 2 || p + olen > optEnd) break
                    if (type == 3 && olen == 6) {
                        // Accept server's own IPCP IP address
                    } else {
                        rej.write(buf, p, olen)
                    }
                    p += olen
                }
                if (rej.size() > 0) {
                    listener.sendPppFrame(buildControlPacket(PROTO_IPCP, CODE_CONF_REJ, id, rej.toByteArray()))
                } else {
                    val ackBody = buf.copyOfRange(optStart, optEnd)
                    listener.sendPppFrame(buildControlPacket(PROTO_IPCP, CODE_CONF_ACK, id, ackBody))
                    peerIpcpAcked = true
                    checkIpcpOpened()
                }
            }
            CODE_CONF_NAK -> {
                var p = optStart
                while (p + 2 <= optEnd) {
                    val type = ByteUtils.readU8(buf, p)
                    val olen = ByteUtils.readU8(buf, p + 1)
                    if (olen < 2 || p + olen > optEnd) break
                    if (olen == 6) {
                        val ipStr = ByteUtils.ipv4BytesToString(buf, p + 2)
                        when (type) {
                            3 -> assignedIp = ipStr
                            129 -> assignedDns1 = ipStr
                            131 -> assignedDns2 = ipStr
                        }
                    }
                    p += olen
                }
                sendIpcpConfigureRequest()
            }
            CODE_CONF_REJ -> {
                var p = optStart
                while (p + 2 <= optEnd) {
                    val type = ByteUtils.readU8(buf, p)
                    val olen = ByteUtils.readU8(buf, p + 1)
                    if (olen < 2 || p + olen > optEnd) break
                    when (type) {
                        3 -> wantIpOption = false
                        129 -> wantDns1Option = false
                        131 -> wantDns2Option = false
                    }
                    p += olen
                }
                sendIpcpConfigureRequest()
            }
            CODE_CONF_ACK -> {
                var p = optStart
                while (p + 2 <= optEnd) {
                    val type = ByteUtils.readU8(buf, p)
                    val olen = ByteUtils.readU8(buf, p + 1)
                    if (olen < 2 || p + olen > optEnd) break
                    if (olen == 6) {
                        val ipStr = ByteUtils.ipv4BytesToString(buf, p + 2)
                        when (type) {
                            3 -> assignedIp = ipStr
                            129 -> assignedDns1 = ipStr
                            131 -> assignedDns2 = ipStr
                        }
                    }
                    p += olen
                }
                localIpcpAcked = true
                listener.onLog("IPCP assigned IP=$assignedIp DNS=$assignedDns1/$assignedDns2")
                checkIpcpOpened()
            }
        }
    }

    private fun checkIpcpOpened() {
        if (ipReadyNotified || !localIpcpAcked) return
        if (!peerIpcpAcked) return
        if (assignedIp == "0.0.0.0") {
            listener.onFatalError("Server did not assign an IPv4 address")
            return
        }
        ipReadyNotified = true
        stage = Stage.OPEN
        val d1 = if (assignedDns1 == "0.0.0.0") "1.1.1.1" else assignedDns1
        val d2 = if (assignedDns2 == "0.0.0.0") "8.8.8.8" else assignedDns2
        listener.onIpReady(assignedIp, d1, d2, negotiatedMtu)
    }

    companion object {
        const val PROTO_IP = 0x0021
        const val PROTO_LCP = 0xC021
        const val PROTO_PAP = 0xC023
        const val PROTO_CHAP = 0xC223
        const val PROTO_IPCP = 0x8021
        const val PROTO_IPV6CP = 0x8057
        const val PROTO_CCP = 0x80FD

        const val CHAP_ALGO_MSCHAPV2 = 0x81

        const val CODE_CONF_REQ = 1
        const val CODE_CONF_ACK = 2
        const val CODE_CONF_NAK = 3
        const val CODE_CONF_REJ = 4
        const val CODE_TERM_REQ = 5
        const val CODE_TERM_ACK = 6
        const val CODE_PROTO_REJ = 8
        const val CODE_ECHO_REQ = 9
        const val CODE_ECHO_REPLY = 10
    }
}
