package ir.amareh.vpn.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ConnectionPhase {
    DISCONNECTED,
    RESOLVING,
    TLS_HANDSHAKE,
    SSTP_HANDSHAKE,
    PPP_NEGOTIATING,
    AUTHENTICATING,
    IP_CONFIG,
    CONNECTED,
    RECONNECTING,
    DISCONNECTING,
    ERROR
}

data class LogEntry(
    val timestamp: String,
    val level: Level,
    val message: String
) {
    enum class Level { INFO, OK, WARN, ERROR }
}

data class VpnSnapshot(
    val phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val activeProfileId: String? = null,
    val activeProfileName: String = "",
    val activeEndpoint: String = "",
    val assignedIp: String = "",
    val assignedDns: String = "",
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val rxSpeedBps: Long = 0L,
    val txSpeedBps: Long = 0L,
    val connectedSinceMs: Long = 0L,
    val pingMs: Int = -1,
    val errorMessage: String = "",
    val authMethod: String = "MS-CHAPv2",
    val tlsInfo: String = "",
    val speedHistoryRx: List<Float> = emptyList(),
    val speedHistoryTx: List<Float> = emptyList()
) {
    val isActive: Boolean
        get() = phase in listOf(
            ConnectionPhase.RESOLVING,
            ConnectionPhase.TLS_HANDSHAKE,
            ConnectionPhase.SSTP_HANDSHAKE,
            ConnectionPhase.PPP_NEGOTIATING,
            ConnectionPhase.AUTHENTICATING,
            ConnectionPhase.IP_CONFIG,
            ConnectionPhase.CONNECTED,
            ConnectionPhase.RECONNECTING
        )

    val isConnected: Boolean
        get() = phase == ConnectionPhase.CONNECTED
}

object VpnStateBus {
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private const val MAX_LOGS = 180
    private const val MAX_HISTORY = 36

    private val _snapshot = MutableStateFlow(VpnSnapshot())
    val snapshot: StateFlow<VpnSnapshot> = _snapshot.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    @Synchronized
    fun update(transform: (VpnSnapshot) -> VpnSnapshot) {
        _snapshot.value = transform(_snapshot.value)
    }

    @Synchronized
    fun pushSpeedSample(rxBps: Long, txBps: Long, rxTotal: Long, txTotal: Long) {
        val cur = _snapshot.value
        val nextRx = (cur.speedHistoryRx + rxBps.toFloat()).takeLast(MAX_HISTORY)
        val nextTx = (cur.speedHistoryTx + txBps.toFloat()).takeLast(MAX_HISTORY)
        _snapshot.value = cur.copy(
            rxSpeedBps = rxBps,
            txSpeedBps = txBps,
            rxBytes = rxTotal,
            txBytes = txTotal,
            speedHistoryRx = nextRx,
            speedHistoryTx = nextTx
        )
    }

    @Synchronized
    fun log(level: LogEntry.Level, message: String) {
        val entry = LogEntry(
            timestamp = synchronized(timeFmt) { timeFmt.format(Date()) },
            level = level,
            message = message
        )
        _logs.value = (_logs.value + entry).takeLast(MAX_LOGS)
        try {
            when (level) {
                LogEntry.Level.ERROR -> android.util.Log.e("AmarehVPN", message)
                LogEntry.Level.WARN -> android.util.Log.w("AmarehVPN", message)
                else -> android.util.Log.i("AmarehVPN", message)
            }
        } catch (_: Throwable) {
            // Ignored when running in pure JVM unit tests
        }
    }

    @Synchronized
    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b < 1024L -> "$b B"
            b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
            b < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", b / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun formatSpeed(bps: Long): String {
        val b = bps.coerceAtLeast(0L)
        return when {
            b < 1024L -> "$b B/s"
            b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", b / 1024.0)
            else -> String.format(Locale.US, "%.2f MB/s", b / (1024.0 * 1024.0))
        }
    }

    fun formatDuration(elapsedMs: Long): String {
        val totalSec = (elapsedMs / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }
}
