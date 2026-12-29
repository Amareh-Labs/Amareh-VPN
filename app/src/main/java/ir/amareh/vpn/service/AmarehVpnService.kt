package ir.amareh.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import ir.amareh.vpn.R
import ir.amareh.vpn.data.PrefsStore
import ir.amareh.vpn.model.ConnectionPhase
import ir.amareh.vpn.model.LogEntry
import ir.amareh.vpn.model.VlessConfig
import ir.amareh.vpn.model.VpnProfile
import ir.amareh.vpn.model.VpnStateBus
import ir.amareh.vpn.protocol.ByteUtils
import ir.amareh.vpn.protocol.SstpSession
import ir.amareh.vpn.ui.MainActivity
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

class AmarehVpnService : VpnService() {

    private lateinit var store: PrefsStore
    private val manualStop = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingRetryRunnable: Runnable? = null

    private var currentSession: SstpSession? = null
    private var workerThread: Thread? = null
    private var currentProfile: VpnProfile? = null
    private var xrayController: CoreController? = null
    private var xrayTunPfd: ParcelFileDescriptor? = null
    private var xrayMonitorThread: Thread? = null
    private val xrayStopping = AtomicBoolean(false)
    private var xrayInitialized = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var retryAttempt = 0
    private var lastNotifUpdateMs = 0L

    override fun onCreate() {
        super.onCreate()
        store = PrefsStore(this)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                manualStop.set(true)
                cancelPendingRetry()
                stopCurrentSession(expected = true)
                VpnStateBus.log(LogEntry.Level.INFO, "Disconnected by user")
                VpnStateBus.update {
                    it.copy(
                        phase = ConnectionPhase.DISCONNECTED,
                        rxSpeedBps = 0L,
                        txSpeedBps = 0L,
                        connectedSinceMs = 0L,
                        errorMessage = ""
                    )
                }
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CONNECT -> {
                val profileId = intent.getStringExtra(EXTRA_PROFILE_ID)
                val profile = if (!profileId.isNullOrBlank()) {
                    store.loadProfiles().firstOrNull { it.id == profileId }
                } else {
                    store.getSelectedProfile()
                }
                if (profile == null) {
                    VpnStateBus.update {
                        it.copy(phase = ConnectionPhase.ERROR, errorMessage = "No server selected")
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
                manualStop.set(false)
                cancelPendingRetry()
                retryAttempt = 0
                currentProfile = profile
                startForegroundCompat(buildNotification("Amareh VPN", "Connecting to ${profile.displayEndpoint}..."))
                acquireWakeLock()
                launchSession(profile)
                return START_STICKY
            }
            ACTION_CONNECT_VLESS -> {
                val vlessId = intent.getStringExtra(EXTRA_VLESS_ID)
                val cfg = if (!vlessId.isNullOrBlank()) {
                    store.loadVlessConfigs().firstOrNull { it.id == vlessId }
                } else {
                    store.getSelectedVless()
                }
                if (cfg == null) {
                    VpnStateBus.update {
                        it.copy(phase = ConnectionPhase.ERROR, errorMessage = "No VLESS config selected")
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
                manualStop.set(false)
                cancelPendingRetry()
                retryAttempt = 0
                currentProfile = null
                store.setSelectedVlessId(cfg.id)
                startForegroundCompat(buildNotification("Amareh VPN", "Connecting VLESS: ${cfg.name}..."))
                acquireWakeLock()
                launchVlessSession(cfg)
                return START_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    private fun cancelPendingRetry() {
        pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    private fun launchSession(profile: VpnProfile) {
        cancelPendingRetry()
        stopCurrentSession(expected = true)
        val settings = store.loadSettings()
        VpnStateBus.update {
            it.copy(
                phase = ConnectionPhase.RESOLVING,
                activeProfileId = profile.id,
                activeProfileName = profile.name,
                activeEndpoint = profile.displayEndpoint,
                assignedIp = "",
                assignedDns = "",
                rxBytes = 0L,
                txBytes = 0L,
                rxSpeedBps = 0L,
                txSpeedBps = 0L,
                connectedSinceMs = 0L,
                errorMessage = "",
                tlsInfo = "",
                speedHistoryRx = emptyList(),
                speedHistoryTx = emptyList()
            )
        }
        VpnStateBus.log(
            LogEntry.Level.INFO,
            "Connecting to ${profile.name} (${profile.displayEndpoint}), MTU=${settings.mtu}, bypassLan=${settings.bypassLan} ..."
        )

        val session = SstpSession(
            profile = profile,
            mtu = settings.mtu,
            callbacks = object : SstpSession.Callbacks {
                override fun protectSocket(socket: Socket): Boolean = protect(socket)

                override fun onPhase(phase: ConnectionPhase) {
                    if (manualStop.get()) return
                    VpnStateBus.update { cur ->
                        cur.copy(
                            phase = phase,
                            connectedSinceMs = if (phase == ConnectionPhase.CONNECTED && cur.connectedSinceMs == 0L) {
                                System.currentTimeMillis()
                            } else cur.connectedSinceMs
                        )
                    }
                    if (phase == ConnectionPhase.CONNECTED) {
                        retryAttempt = 0
                        VpnStateBus.log(LogEntry.Level.OK, "VPN tunnel is active and protecting traffic")
                        updateNotification(
                            profile.name,
                            "Connected • ${VpnStateBus.snapshot.value.assignedIp}"
                        )
                    } else {
                        updateNotification(profile.name, "Stage: ${phase.name}")
                    }
                }

                override fun onLog(info: String) = VpnStateBus.log(LogEntry.Level.INFO, info)

                override fun onWarn(warn: String) = VpnStateBus.log(LogEntry.Level.WARN, warn)

                override fun onTlsInfo(info: String) {
                    VpnStateBus.update { it.copy(tlsInfo = info) }
                }

                override fun onAuthMethod(method: String) {
                    VpnStateBus.update { it.copy(authMethod = method) }
                }

                override fun onIpAssigned(ip: String, dns1: String, dns2: String, mtu: Int): SstpSession.TunnelStreams? {
                    val settingsNow = store.loadSettings()
                    val custom1 = settingsNow.dnsPrimary.takeIf { ByteUtils.ipv4StringToBytes(it) != null }
                    val custom2 = settingsNow.dnsSecondary.takeIf { ByteUtils.ipv4StringToBytes(it) != null }
                    // SoftEther/VPN Gate shared hubs assign overloaded private DNS (e.g. 10.211.254.254)
                    // that can take 5-7s per lookup. Prefer fast Anycast public DNS unless user set custom DNS.
                    val isPrivateDns1 = isPrivateIpv4(dns1)
                    val finalDns1 = custom1 ?: if (isPrivateDns1) "1.1.1.1" else dns1
                    val finalDns2 = custom2 ?: if (finalDns1 == "8.8.8.8") "1.1.1.1" else "8.8.8.8"
                    val pfd = buildTunInterface(
                        ip = ip,
                        dns1 = finalDns1,
                        dns2 = finalDns2,
                        mtu = mtu,
                        bypassLan = settingsNow.bypassLan,
                        blockIpv6Leak = settingsNow.blockIpv6Leak
                    ) ?: return null
                    VpnStateBus.update {
                        it.copy(assignedIp = ip, assignedDns = "$finalDns1, $finalDns2")
                    }
                    val fd = pfd.fileDescriptor
                    val inStream = FileInputStream(fd)
                    val outStream = FileOutputStream(fd)
                    val closed = AtomicBoolean(false)
                    return SstpSession.TunnelStreams(inStream, outStream) {
                        if (closed.compareAndSet(false, true)) {
                            try { inStream.close() } catch (_: Exception) {}
                            try { outStream.close() } catch (_: Exception) {}
                            try { pfd.close() } catch (_: Exception) {}
                        }
                    }
                }

                override fun onTrafficSample(rxBps: Long, txBps: Long, rxTotal: Long, txTotal: Long) {
                    if (manualStop.get()) return
                    VpnStateBus.pushSpeedSample(rxBps, txBps, rxTotal, txTotal)
                    val now = System.currentTimeMillis()
                    if (now - lastNotifUpdateMs > 1800L && VpnStateBus.snapshot.value.isConnected) {
                        lastNotifUpdateMs = now
                        val ping = VpnStateBus.snapshot.value.pingMs
                        val pingText = if (ping > 0) "  •  ${ping}ms" else ""
                        updateNotification(
                            profile.name,
                            "↓ ${VpnStateBus.formatSpeed(rxBps)}  ↑ ${VpnStateBus.formatSpeed(txBps)}$pingText"
                        )
                    }
                }

                override fun onPingUpdate(pingMs: Int) {
                    if (manualStop.get() || pingMs <= 0) return
                    VpnStateBus.update { it.copy(pingMs = pingMs) }
                    store.updatePing(profile.id, pingMs)
                }

                override fun onError(message: String, retryable: Boolean) {
                    if (manualStop.get()) return
                    VpnStateBus.log(LogEntry.Level.ERROR, message)
                    val shouldRetry = retryable &&
                        store.loadSettings().autoReconnect &&
                        retryAttempt < MAX_RETRIES
                    if (shouldRetry) {
                        retryAttempt++
                        val delayMs = (2500L * (1L shl (retryAttempt - 1).coerceAtMost(3))).coerceAtMost(15000L)
                        VpnStateBus.update {
                            it.copy(
                                phase = ConnectionPhase.RECONNECTING,
                                rxSpeedBps = 0L,
                                txSpeedBps = 0L,
                                errorMessage = "$message (Retry $retryAttempt/$MAX_RETRIES)"
                            )
                        }
                        VpnStateBus.log(LogEntry.Level.WARN, "Reconnecting in ${delayMs / 1000}s (attempt $retryAttempt/$MAX_RETRIES)...")
                        updateNotification(profile.name, "Reconnecting ($retryAttempt/$MAX_RETRIES)...")
                        cancelPendingRetry()
                        val runnable = Runnable {
                            pendingRetryRunnable = null
                            if (!manualStop.get()) {
                                currentProfile?.let { launchSession(it) }
                            }
                        }
                        pendingRetryRunnable = runnable
                        mainHandler.postDelayed(runnable, delayMs)
                    } else {
                        VpnStateBus.update {
                            it.copy(
                                phase = ConnectionPhase.ERROR,
                                rxSpeedBps = 0L,
                                txSpeedBps = 0L,
                                connectedSinceMs = 0L,
                                errorMessage = message
                            )
                        }
                        releaseWakeLock()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }

                override fun onClosed(expected: Boolean) {
                    if (expected && manualStop.get()) {
                        VpnStateBus.update {
                            it.copy(
                                phase = ConnectionPhase.DISCONNECTED,
                                rxSpeedBps = 0L,
                                txSpeedBps = 0L,
                                connectedSinceMs = 0L
                            )
                        }
                    }
                }
            }
        )
        currentSession = session
        workerThread = Thread({ session.runBlocking() }, "AmarehVPN-Session").apply {
            isDaemon = true
            start()
        }
    }

    private fun buildTunInterface(
        ip: String,
        dns1: String,
        dns2: String,
        mtu: Int,
        bypassLan: Boolean,
        blockIpv6Leak: Boolean
    ): ParcelFileDescriptor? {
        return try {
            val builder = Builder()
                .setSession("Amareh VPN")
                .setBlocking(true) // CRITICAL: prevents tun0 from returning EAGAIN (0) and spinning TunReader at 100% CPU!
                .setMtu(mtu.coerceIn(1280, 1500))
                .addAddress(ip, 32)
                .addDnsServer(dns1)

            if (dns2 != dns1 && ByteUtils.ipv4StringToBytes(dns2) != null) {
                builder.addDnsServer(dns2)
            }

            if (bypassLan) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    // Android 13+: native exact route exclusions!
                    builder.addRoute("0.0.0.0", 0)
                    for ((net, prefix) in LAN_EXCLUSIONS) {
                        builder.excludeRoute(IpPrefix(InetAddress.getByName(net), prefix))
                    }
                } else {
                    for ((net, prefix) in PUBLIC_ROUTES_BYPASS_LAN) {
                        builder.addRoute(net, prefix)
                    }
                }
                // CRITICAL: Always force VPN DNS servers (e.g. SoftEther 10.211.254.254)
                // and tunnel IP back through the VPN even when LAN bypass is enabled!
                builder.addRoute(dns1, 32)
                if (dns2 != dns1 && ByteUtils.ipv4StringToBytes(dns2) != null) {
                    builder.addRoute(dns2, 32)
                }
                builder.addRoute(ip, 32)
            } else {
                // Full tunnel: routes 100% of IPv4 including private VPN DNS (10.x / 192.168.x)
                builder.addRoute("0.0.0.0", 0)
            }

            if (blockIpv6Leak) {
                // Capture IPv6 into TUN (dropped cleanly by SstpSession) so dual-stack apps
                // fall back instantaneously to IPv4 instead of stalling on mobile carrier IPv6.
                try {
                    builder.addAddress("fd00:1::1", 128)
                    builder.addRoute("::", 0)
                } catch (e: Exception) {
                    VpnStateBus.log(LogEntry.Level.WARN, "IPv6 block skipped: ${e.message}")
                }
            }

            // Belt-and-suspenders: exclude Amareh VPN itself so its SSTP socket and TCP ping probe
            // can never loop back into tun0 on any Android/MIUI version.
            try {
                builder.addDisallowedApplication(packageName)
            } catch (e: Exception) {
                VpnStateBus.log(LogEntry.Level.WARN, "addDisallowedApplication skipped: ${e.message}")
            }

            // Follow active Wi-Fi / 4G / 5G network seamlessly
            builder.setUnderlyingNetworks(null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            val pendingOpen = PendingIntent.getActivity(
                this,
                1,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setConfigureIntent(pendingOpen)
            val pfd = builder.establish()
            if (pfd != null) {
                VpnStateBus.log(
                    LogEntry.Level.INFO,
                    "TUN ready: ip=$ip dns=$dns1,$dns2 mtu=$mtu fullTunnel=${!bypassLan} ipv6Block=$blockIpv6Leak"
                )
            }
            pfd
        } catch (e: Exception) {
            VpnStateBus.log(LogEntry.Level.ERROR, "TUN establish error: ${e.message}")
            null
        }
    }

    private fun isPrivateIpv4(ip: String): Boolean {
        val b = ByteUtils.ipv4StringToBytes(ip) ?: return true
        val o0 = b[0].toInt() and 0xFF
        val o1 = b[1].toInt() and 0xFF
        return o0 == 10 ||
            o0 == 127 ||
            (o0 == 172 && o1 in 16..31) ||
            (o0 == 192 && o1 == 168) ||
            (o0 == 169 && o1 == 254)
    }

    private fun stopCurrentSession(expected: Boolean) {
        currentSession?.stop(expected = expected)
        currentSession = null
        workerThread = null
        stopXraySession()
    }

    private fun ensureXrayEnv() {
        if (xrayInitialized) return
        try {
            val baseDir = filesDir.absolutePath
            Libv2ray.initCoreEnv(baseDir, "")
            xrayInitialized = true
            VpnStateBus.log(LogEntry.Level.INFO, "Xray-core initialized (${Libv2ray.checkVersionX()})")
        } catch (e: Throwable) {
            VpnStateBus.log(LogEntry.Level.ERROR, "Xray init warning: ${e.message}")
        }
    }

    private fun launchVlessSession(cfg: VlessConfig) {
        cancelPendingRetry()
        stopCurrentSession(expected = true)
        xrayStopping.set(false)
        val settings = store.loadSettings()

        VpnStateBus.update {
            it.copy(
                phase = ConnectionPhase.RESOLVING,
                activeProfileId = cfg.id,
                activeProfileName = cfg.name,
                activeEndpoint = cfg.displayEndpoint,
                assignedIp = "",
                assignedDns = "",
                rxBytes = 0L,
                txBytes = 0L,
                rxSpeedBps = 0L,
                txSpeedBps = 0L,
                connectedSinceMs = 0L,
                errorMessage = "",
                tlsInfo = "Xray-core • ${cfg.security.uppercase()}",
                authMethod = "VLESS • ${cfg.network.uppercase()}",
                speedHistoryRx = emptyList(),
                speedHistoryTx = emptyList()
            )
        }
        VpnStateBus.log(
            LogEntry.Level.INFO,
            "Connecting VLESS ${cfg.name} (${cfg.displayEndpoint}) [${cfg.badgeText}] ..."
        )

        workerThread = Thread({
            try {
                ensureXrayEnv()
                val custom1 = settings.dnsPrimary.takeIf { ByteUtils.ipv4StringToBytes(it) != null }
                val custom2 = settings.dnsSecondary.takeIf { ByteUtils.ipv4StringToBytes(it) != null }
                val finalDns1 = custom1 ?: "1.1.1.1"
                val finalDns2 = custom2 ?: if (finalDns1 == "8.8.8.8") "1.1.1.1" else "8.8.8.8"
                val tunMtu = settings.mtu.coerceIn(1280, 1500)

                val pfd = buildTunInterface(
                    ip = "10.0.0.2",
                    dns1 = finalDns1,
                    dns2 = finalDns2,
                    mtu = tunMtu,
                    bypassLan = settings.bypassLan,
                    blockIpv6Leak = settings.blockIpv6Leak
                )
                if (pfd == null) {
                    throw IllegalStateException("Failed to create Android TUN interface")
                }
                xrayTunPfd = pfd

                val configJson = cfg.toXrayJson(tunFd = pfd.fd, mtu = tunMtu)
                val callback = object : CoreCallbackHandler {
                    override fun onEmitStatus(l: Long, s: String?): Long {
                        if (!s.isNullOrBlank()) {
                            VpnStateBus.log(LogEntry.Level.INFO, "Xray: $s")
                        }
                        return 0L
                    }

                    override fun shutdown(): Long = 0L

                    override fun startup(): Long = 0L
                }

                val controller = Libv2ray.newCoreController(callback)
                xrayController = controller

                VpnStateBus.update {
                    it.copy(
                        phase = ConnectionPhase.TLS_HANDSHAKE,
                        assignedIp = "10.0.0.2",
                        assignedDns = "$finalDns1, $finalDns2"
                    )
                }

                controller.startLoop(configJson, pfd.fd)

                if (xrayStopping.get() || manualStop.get()) return@Thread

                VpnStateBus.update {
                    it.copy(
                        phase = ConnectionPhase.CONNECTED,
                        connectedSinceMs = System.currentTimeMillis()
                    )
                }
                VpnStateBus.log(LogEntry.Level.OK, "VLESS tunnel active via Xray-core (${cfg.displayEndpoint})")
                updateNotification(cfg.name, "Connected • VLESS ${cfg.security.uppercase()}")

                startXrayMonitor(controller, cfg)
            } catch (e: Throwable) {
                if (!manualStop.get() && !xrayStopping.get()) {
                    val msg = e.message ?: "Xray-core failed to start"
                    VpnStateBus.log(LogEntry.Level.ERROR, "VLESS error: $msg")
                    VpnStateBus.update {
                        it.copy(
                            phase = ConnectionPhase.ERROR,
                            rxSpeedBps = 0L,
                            txSpeedBps = 0L,
                            connectedSinceMs = 0L,
                            errorMessage = msg
                        )
                    }
                    stopXraySession()
                    releaseWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }, "AmarehVPN-Xray").apply {
            isDaemon = true
            start()
        }
    }

    private fun startXrayMonitor(controller: CoreController, cfg: VlessConfig) {
        xrayMonitorThread = Thread({
            var lastRx = 0L
            var lastTx = 0L
            var lastTickMs = System.currentTimeMillis()
            var lastPingMs = 0L
            while (!xrayStopping.get() && !manualStop.get()) {
                try {
                    if (!controller.isRunning) break
                    val now = System.currentTimeMillis()
                    val dtSec = ((now - lastTickMs).coerceAtLeast(250L)) / 1000.0
                    lastTickMs = now

                    val statsRaw = try {
                        controller.queryAllOutboundTrafficStats()
                    } catch (_: Throwable) {
                        ""
                    }
                    val (curTx, curRx) = parseXrayStats(statsRaw)
                    val dRx = (curRx - lastRx).coerceAtLeast(0L)
                    val dTx = (curTx - lastTx).coerceAtLeast(0L)
                    if (curRx > 0L || curTx > 0L) {
                        lastRx = curRx
                        lastTx = curTx
                    }
                    val rxBps = (dRx / dtSec).toLong()
                    val txBps = (dTx / dtSec).toLong()
                    VpnStateBus.pushSpeedSample(rxBps, txBps, lastRx, lastTx)

                    if (now - lastNotifUpdateMs > 1800L) {
                        lastNotifUpdateMs = now
                        val ping = VpnStateBus.snapshot.value.pingMs
                        val pingText = if (ping > 0) "  •  ${ping}ms" else ""
                        updateNotification(
                            cfg.name,
                            "↓ ${VpnStateBus.formatSpeed(rxBps)}  ↑ ${VpnStateBus.formatSpeed(txBps)}$pingText"
                        )
                    }

                    if (now - lastPingMs > 12_000L || lastPingMs == 0L) {
                        lastPingMs = now
                        val delay = try {
                            controller.measureDelay("https://www.gstatic.com/generate_204").toInt()
                        } catch (_: Throwable) {
                            -1
                        }
                        if (delay > 0) {
                            VpnStateBus.update { it.copy(pingMs = delay) }
                            store.updateVlessPing(cfg.id, delay)
                            VpnStateBus.log(LogEntry.Level.INFO, "VLESS ping: ${delay}ms")
                        }
                    }

                    Thread.sleep(1000L)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Throwable) {
                    try { Thread.sleep(1000L) } catch (_: InterruptedException) { break }
                }
            }
        }, "AmarehVPN-XrayMonitor").apply {
            isDaemon = true
            start()
        }
    }

    private fun parseXrayStats(raw: String?): Pair<Long, Long> {
        if (raw.isNullOrBlank()) return 0L to 0L
        return try {
            var up = 0L
            var down = 0L
            if (raw.trimStart().startsWith("[")) {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val tag = o.optString("tag", "")
                    if (tag == "proxy" || arr.length() == 1) {
                        up += o.optLong("uplink", 0L)
                        down += o.optLong("downlink", 0L)
                    }
                }
            } else if (raw.trimStart().startsWith("{")) {
                val root = JSONObject(raw)
                val proxy = root.optJSONObject("proxy") ?: root
                up = proxy.optLong("uplink", 0L)
                down = proxy.optLong("downlink", 0L)
            }
            up to down
        } catch (_: Exception) {
            0L to 0L
        }
    }

    private fun stopXraySession() {
        xrayStopping.set(true)
        xrayMonitorThread?.interrupt()
        xrayMonitorThread = null
        val ctrl = xrayController
        xrayController = null
        if (ctrl != null) {
            try {
                if (ctrl.isRunning) ctrl.stopLoop()
            } catch (e: Throwable) {
                VpnStateBus.log(LogEntry.Level.WARN, "Xray stopLoop: ${e.message}")
            }
        }
        val pfd = xrayTunPfd
        xrayTunPfd = null
        if (pfd != null) {
            try { pfd.close() } catch (_: Exception) {}
        }
    }

    override fun onRevoke() {
        manualStop.set(true)
        cancelPendingRetry()
        stopCurrentSession(expected = true)
        VpnStateBus.log(LogEntry.Level.WARN, "VPN permission revoked by system")
        VpnStateBus.update {
            it.copy(
                phase = ConnectionPhase.DISCONNECTED,
                rxSpeedBps = 0L,
                txSpeedBps = 0L,
                connectedSinceMs = 0L
            )
        }
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onRevoke()
    }

    override fun onDestroy() {
        manualStop.set(true)
        cancelPendingRetry()
        stopCurrentSession(expected = true)
        releaseWakeLock()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Amareh VPN Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows live SSTP VPN connection status and speed"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, AmarehVpnService::class.java).apply { action = ACTION_DISCONNECT },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_vpn)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Disconnect", stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(title, text))
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AmarehVPN::TunnelLock")
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(6 * 60 * 60 * 1000L)
            }
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
    }

    companion object {
        const val ACTION_CONNECT = "ir.amareh.vpn.CONNECT"
        const val ACTION_CONNECT_VLESS = "ir.amareh.vpn.CONNECT_VLESS"
        const val ACTION_DISCONNECT = "ir.amareh.vpn.DISCONNECT"
        const val EXTRA_PROFILE_ID = "profile_id"
        const val EXTRA_VLESS_ID = "vless_id"

        private const val CHANNEL_ID = "amareh_vpn_channel"
        private const val NOTIF_ID = 1042
        private const val MAX_RETRIES = 5

        private val LAN_EXCLUSIONS = listOf(
            "10.0.0.0" to 8,
            "127.0.0.0" to 8,
            "169.254.0.0" to 16,
            "172.16.0.0" to 12,
            "192.168.0.0" to 16,
            "224.0.0.0" to 4
        )

        /**
         * Exact complement of RFC1918 + loopback + link-local + multicast across 0.0.0.0/0
         * for Android 8–12 (API 26–32).
         */
        private val PUBLIC_ROUTES_BYPASS_LAN = listOf(
            "1.0.0.0" to 8,
            "2.0.0.0" to 7,
            "4.0.0.0" to 6,
            "8.0.0.0" to 7,
            "11.0.0.0" to 8,
            "12.0.0.0" to 6,
            "16.0.0.0" to 4,
            "32.0.0.0" to 3,
            "64.0.0.0" to 2,
            "128.0.0.0" to 3,
            "160.0.0.0" to 5,
            "168.0.0.0" to 8,
            "169.0.0.0" to 9,
            "169.128.0.0" to 10,
            "169.192.0.0" to 11,
            "169.224.0.0" to 12,
            "169.240.0.0" to 13,
            "169.248.0.0" to 14,
            "169.252.0.0" to 15,
            "169.255.0.0" to 16,
            "170.0.0.0" to 7,
            "172.0.0.0" to 12,
            "172.32.0.0" to 11,
            "172.64.0.0" to 10,
            "172.128.0.0" to 9,
            "173.0.0.0" to 8,
            "174.0.0.0" to 7,
            "176.0.0.0" to 4,
            "192.0.0.0" to 9,
            "192.128.0.0" to 11,
            "192.160.0.0" to 13,
            "192.169.0.0" to 16,
            "192.170.0.0" to 15,
            "192.172.0.0" to 14,
            "192.176.0.0" to 12,
            "192.192.0.0" to 10,
            "193.0.0.0" to 8,
            "194.0.0.0" to 7,
            "196.0.0.0" to 6,
            "200.0.0.0" to 5,
            "208.0.0.0" to 4
        )
    }
}
