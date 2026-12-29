package ir.amareh.vpn.ui

import android.Manifest
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import ir.amareh.vpn.databinding.ActivityMainBinding
import ir.amareh.vpn.databinding.DialogImportBinding
import ir.amareh.vpn.databinding.DialogProfileBinding
import ir.amareh.vpn.data.FreeServerRepository
import ir.amareh.vpn.data.PrefsStore
import ir.amareh.vpn.model.AppThemeId
import ir.amareh.vpn.model.ConnectionPhase
import ir.amareh.vpn.model.FreeServer
import ir.amareh.vpn.model.LogEntry
import ir.amareh.vpn.model.VlessConfig
import ir.amareh.vpn.model.VpnProfile
import ir.amareh.vpn.model.VpnSettings
import ir.amareh.vpn.model.VpnSnapshot
import ir.amareh.vpn.model.VpnStateBus
import ir.amareh.vpn.protocol.ServerProbe
import ir.amareh.vpn.service.AmarehVpnService
import android.net.Uri
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var store: PrefsStore
    private lateinit var settings: VpnSettings
    private lateinit var palette: ThemePalette
    private lateinit var strings: Strings
    private lateinit var adapter: ProfileAdapter
    private lateinit var freeAdapter: FreeServerAdapter
    private lateinit var freeVlessAdapter: FreeVlessAdapter
    private lateinit var vlessAdapter: VlessAdapter

    private var serverSubTab = ServerSubTab.SSTP
    private var freeSubTab = ServerSubTab.SSTP
    private var freeServers: MutableList<FreeServer> = mutableListOf()
    private var freeFetchRunning = false
    private var freePingRunning = false
    private var currentTab = Tab.HOME
    private var pendingConnectProfile: VpnProfile? = null
    private var pendingConnectVless: VlessConfig? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    private enum class Tab { HOME, FREE, SERVERS, SETTINGS }
    private enum class ServerSubTab { SSTP, VLESS }

    private val durationTicker = object : Runnable {
        override fun run() {
            val snap = VpnStateBus.snapshot.value
            if (snap.isConnected && snap.connectedSinceMs > 0L) {
                b.tvDuration.text = VpnStateBus.formatDuration(System.currentTimeMillis() - snap.connectedSinceMs)
            }
            uiHandler.postDelayed(this, 1000L)
        }
    }

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                pendingConnectVless?.let { startVpnVlessService(it) }
                    ?: pendingConnectProfile?.let { startVpnService(it) }
            }
            pendingConnectProfile = null
            pendingConnectVless = null
        }

    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        store = PrefsStore(this)
        settings = store.loadSettings()
        palette = ThemeManager.palette(settings.theme)
        strings = Strings(settings.language)

        setupRecycler()
        setupListeners()
        loadSettingsIntoForm()
        applyThemeAndLanguage()
        refreshProfilesUi()
        observeVpnState()
        maybeRequestNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        uiHandler.post(durationTicker)
        refreshProfilesUi()
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(durationTicker)
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun setupRecycler() {
        adapter = ProfileAdapter(
            palette = palette,
            strings = strings,
            onSelect = { profile ->
                store.setSelectedProfileId(profile.id)
                refreshProfilesUi()
                switchTab(Tab.HOME)
                if (VpnStateBus.snapshot.value.isConnected &&
                    VpnStateBus.snapshot.value.activeProfileId != profile.id
                ) {
                    requestConnect(profile)
                }
            },
            onShare = { profile ->
                copyToClipboard("Amareh VPN Profile", profile.toShareString())
                toast(strings.profileCopied)
            },
            onEdit = { profile -> showProfileDialog(profile) },
            onDelete = { profile ->
                store.deleteProfile(profile.id)
                refreshProfilesUi()
                toast(strings.profileDeleted)
            }
        )
        b.rvProfiles.layoutManager = LinearLayoutManager(this)
        b.rvProfiles.adapter = adapter

        vlessAdapter = VlessAdapter(
            palette = palette,
            strings = strings,
            onConnect = { cfg ->
                switchTab(Tab.HOME)
                requestConnectVless(cfg)
            },
            onPing = { cfg -> pingSingleVless(cfg) },
            onCopy = { cfg ->
                copyToClipboard("VLESS Config", cfg.rawUri)
                toast(strings.t("کانفیگ VLESS کپی شد", "VLESS config copied"))
            },
            onShare = { cfg ->
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, cfg.rawUri)
                }
                startActivity(Intent.createChooser(send, cfg.name))
            },
            onDelete = { cfg ->
                store.deleteVless(cfg.id)
                refreshProfilesUi()
                toast(strings.profileDeleted)
            }
        )
        b.rvVless.layoutManager = LinearLayoutManager(this)
        b.rvVless.adapter = vlessAdapter

        freeAdapter = FreeServerAdapter(
            palette = palette,
            strings = strings,
            onConnect = { server ->
                val profile = upsertFreeServerProfile(server)
                refreshProfilesUi()
                switchTab(Tab.HOME)
                requestConnect(profile)
            },
            onSave = { server ->
                upsertFreeServerProfile(server)
                refreshProfilesUi()
                toast(strings.freeSaved)
            },
            onPingOne = { server -> pingSingleFreeServer(server) }
        )
        b.rvFreeServers.layoutManager = LinearLayoutManager(this)
        b.rvFreeServers.adapter = freeAdapter

        freeVlessAdapter = FreeVlessAdapter(
            palette = palette,
            strings = strings,
            onConnect = { cfg ->
                store.upsertVless(cfg)
                refreshProfilesUi()
                switchTab(Tab.HOME)
                requestConnectVless(cfg)
            },
            onSave = { cfg ->
                store.upsertVless(cfg)
                refreshProfilesUi()
                toast(strings.freeSaved)
            },
            onPingOne = { cfg -> pingSingleVless(cfg) }
        )
        b.rvFreeVless.layoutManager = LinearLayoutManager(this)
        b.rvFreeVless.adapter = freeVlessAdapter

        // Load cached/bundled live free servers instantly (works even when vpngate.net is blocked!)
        freeServers = FreeServerRepository.loadCache(this).toMutableList()
        if (freeServers.isNotEmpty()) {
            val countries = freeServers.map { it.countryName }.distinct().size
            b.tvFreeStatus.text = strings.t(
                "${freeServers.size} سرور آماده از $countries کشور • برای آپدیت زنده ↻ بزنید",
                "${freeServers.size} ready servers across $countries countries • Tap ↻ to refresh"
            )
        }
        renderFreeServersUi()
    }

    private fun upsertFreeServerProfile(server: FreeServer): VpnProfile {
        val existing = store.loadProfiles().firstOrNull {
            it.host.equals(server.host, ignoreCase = true) && it.port == server.port
        }
        val profile = if (existing != null) {
            existing.copy(lastPingMs = if (server.pingMs > 0) server.pingMs else existing.lastPingMs)
        } else {
            server.toVpnProfile()
        }
        store.upsertProfile(profile)
        store.setSelectedProfileId(profile.id)
        return profile
    }

    private fun setupListeners() {
        b.navTabHome.setOnClickListener { switchTab(Tab.HOME) }
        b.navTabFree.setOnClickListener {
            switchTab(Tab.FREE)
            if (freeServers.isEmpty() && !freeFetchRunning) {
                fetchFreeServers()
            }
        }
        b.navTabServers.setOnClickListener { switchTab(Tab.SERVERS) }
        b.navTabSettings.setOnClickListener { switchTab(Tab.SETTINGS) }

        b.btnFreeRefresh.setOnClickListener {
            if (freeSubTab == ServerSubTab.SSTP) {
                fetchFreeServers()
            } else {
                refreshProfilesUi()
                pingAllVless()
            }
        }
        b.btnFreePingAll.setOnClickListener {
            if (freeSubTab == ServerSubTab.SSTP) pingAllFreeServers() else pingAllVless()
        }
        b.segFreeSstp.setOnClickListener {
            freeSubTab = ServerSubTab.SSTP
            updateFreeSegmentStyles()
            renderFreeServersUi()
        }
        b.segFreeVless.setOnClickListener {
            freeSubTab = ServerSubTab.VLESS
            updateFreeSegmentStyles()
            renderFreeServersUi()
        }
        b.btnFreeIpSpeed.setOnClickListener {
            val targetUrl = if (freeSubTab == ServerSubTab.VLESS) {
                "https://ipspeed.info/free-vless-reality.php"
            } else {
                FreeServerRepository.IPSPEED_URL
            }
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
            } catch (_: Exception) {
                toast(targetUrl)
            }
        }

        b.btnLangToggle.setOnClickListener {
            val nextLang = if (settings.language == "fa") "en" else "fa"
            settings = settings.copy(language = nextLang)
            store.saveSettings(settings)
            strings = Strings(nextLang)
            applyThemeAndLanguage()
            renderSnapshot(VpnStateBus.snapshot.value)
            refreshProfilesUi()
        }

        b.cardActiveServer.setOnClickListener {
            if (store.loadProfiles().isEmpty()) {
                showProfileDialog(null)
            } else {
                switchTab(Tab.SERVERS)
            }
        }

        b.vpnPowerCore.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            toggleVpn()
        }

        b.btnHomeAddServer.setOnClickListener { showProfileDialog(null) }
        b.btnHomeQuickImport.setOnClickListener { showImportDialog() }
        b.btnAddServer.setOnClickListener {
            if (serverSubTab == ServerSubTab.VLESS) showImportDialog() else showProfileDialog(null)
        }
        b.btnImportCode.setOnClickListener { showImportDialog() }
        b.btnPingAll.setOnClickListener {
            if (serverSubTab == ServerSubTab.VLESS) pingAllVless() else pingAllProfiles()
        }
        b.segSstp.setOnClickListener {
            serverSubTab = ServerSubTab.SSTP
            updateServerSegmentStyles()
            refreshProfilesUi()
        }
        b.segVless.setOnClickListener {
            serverSubTab = ServerSubTab.VLESS
            updateServerSegmentStyles()
            refreshProfilesUi()
        }

        b.btnSaveSettings.setOnClickListener {
            val mtuVal = b.etMtu.text.toString().trim().toIntOrNull()?.coerceIn(1280, 1500) ?: 1300
            settings = settings.copy(
                dnsPrimary = b.etDns1.text.toString().trim(),
                dnsSecondary = b.etDns2.text.toString().trim(),
                mtu = mtuVal,
                autoReconnect = b.swAutoReconnect.isChecked,
                bypassLan = b.swBypassLan.isChecked
            )
            store.saveSettings(settings)
            b.etMtu.setText(mtuVal.toString())
            toast(strings.settingsSaved)
        }

        b.btnCopyLogs.setOnClickListener {
            val text = VpnStateBus.logs.value.joinToString("\n") { "[${it.timestamp}] ${it.level}: ${it.message}" }
            copyToClipboard("Amareh VPN Logs", text)
            toast(strings.logsCopied)
        }

        b.btnClearLogs.setOnClickListener {
            VpnStateBus.clearLogs()
        }
    }

    private fun setTheme(id: AppThemeId) {
        settings = settings.copy(theme = id)
        store.saveSettings(settings)
        palette = ThemeManager.palette(id)
        applyThemeAndLanguage()
        renderSnapshot(VpnStateBus.snapshot.value)
        refreshProfilesUi()
    }

    private fun loadSettingsIntoForm() {
        b.etDns1.setText(settings.dnsPrimary)
        b.etDns2.setText(settings.dnsSecondary)
        b.etMtu.setText(settings.mtu.toString())
        b.swAutoReconnect.isChecked = settings.autoReconnect
        b.swBypassLan.isChecked = settings.bypassLan
    }

    private fun switchTab(tab: Tab) {
        currentTab = tab
        b.pageHome.visibility = if (tab == Tab.HOME) View.VISIBLE else View.GONE
        b.pageFree.visibility = if (tab == Tab.FREE) View.VISIBLE else View.GONE
        b.pageServers.visibility = if (tab == Tab.SERVERS) View.VISIBLE else View.GONE
        b.pageSettings.visibility = if (tab == Tab.SETTINGS) View.VISIBLE else View.GONE
        updateBottomNavStyles()
    }

    private fun toggleVpn() {
        val snap = VpnStateBus.snapshot.value
        if (snap.isActive) {
            stopVpnService()
            return
        }
        if (store.getActiveMode() == PrefsStore.MODE_VLESS) {
            val vless = store.getSelectedVless()
            if (vless != null) {
                requestConnectVless(vless)
                return
            }
        }
        val selected = store.getSelectedProfile()
        if (selected == null) {
            val vlessFallback = store.getSelectedVless()
            if (vlessFallback != null) {
                requestConnectVless(vlessFallback)
                return
            }
            showProfileDialog(null)
            return
        }
        requestConnect(selected)
    }

    private fun requestConnect(profile: VpnProfile) {
        store.setSelectedProfileId(profile.id)
        refreshProfilesUi()
        pendingConnectVless = null
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            pendingConnectProfile = profile
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            startVpnService(profile)
        }
    }

    private fun requestConnectVless(cfg: VlessConfig) {
        store.setSelectedVlessId(cfg.id)
        refreshProfilesUi()
        pendingConnectProfile = null
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            pendingConnectVless = cfg
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            startVpnVlessService(cfg)
        }
    }

    private fun startVpnService(profile: VpnProfile) {
        val intent = Intent(this, AmarehVpnService::class.java).apply {
            action = AmarehVpnService.ACTION_CONNECT
            putExtra(AmarehVpnService.EXTRA_PROFILE_ID, profile.id)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun startVpnVlessService(cfg: VlessConfig) {
        val intent = Intent(this, AmarehVpnService::class.java).apply {
            action = AmarehVpnService.ACTION_CONNECT_VLESS
            putExtra(AmarehVpnService.EXTRA_VLESS_ID, cfg.id)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopVpnService() {
        val intent = Intent(this, AmarehVpnService::class.java).apply {
            action = AmarehVpnService.ACTION_DISCONNECT
        }
        startService(intent)
    }

    private fun observeVpnState() {
        lifecycleScope.launch {
            VpnStateBus.snapshot.collectLatest { snap ->
                renderSnapshot(snap)
            }
        }
        lifecycleScope.launch {
            VpnStateBus.logs.collectLatest { entries ->
                if (entries.isEmpty()) {
                    b.tvLogsOutput.text = "No log entries yet."
                } else {
                    b.tvLogsOutput.text = entries.takeLast(60).joinToString("\n") { e ->
                        val tag = when (e.level) {
                            LogEntry.Level.OK -> "OK "
                            LogEntry.Level.WARN -> "WRN"
                            LogEntry.Level.ERROR -> "ERR"
                            LogEntry.Level.INFO -> "INF"
                        }
                        "[${e.timestamp}] $tag  ${e.message}"
                    }
                }
            }
        }
    }

    private fun renderSnapshot(snap: VpnSnapshot) {
        val visual = when (snap.phase) {
            ConnectionPhase.CONNECTED -> VpnShieldPulseView.VisualState.CONNECTED
            ConnectionPhase.ERROR -> VpnShieldPulseView.VisualState.ERROR
            ConnectionPhase.DISCONNECTED, ConnectionPhase.DISCONNECTING -> VpnShieldPulseView.VisualState.IDLE
            else -> VpnShieldPulseView.VisualState.CONNECTING
        }
        b.vpnPowerCore.setVisualState(visual)
        b.tvPhasePill.text = strings.phaseText(snap.phase)

        val d = resources.displayMetrics.density
        val pillColor = when (snap.phase) {
            ConnectionPhase.CONNECTED -> palette.connected
            ConnectionPhase.ERROR -> palette.danger
            ConnectionPhase.DISCONNECTED -> palette.textSecondary
            else -> palette.accent
        }
        val pillBg = when (snap.phase) {
            ConnectionPhase.CONNECTED -> palette.connectedSoft
            ConnectionPhase.ERROR -> palette.dangerSoft
            ConnectionPhase.DISCONNECTED -> palette.bgElevated
            else -> palette.accentSoft
        }
        b.tvPhasePill.setTextColor(pillColor)
        b.tvPhasePill.background = GradientDrawable().apply {
            cornerRadius = 999f * d
            setColor(pillBg)
            setStroke((1f * d).toInt(), pillColor)
        }

        b.tvTapHint.text = when {
            snap.isConnected -> strings.tapToDisconnect
            snap.isActive -> strings.cancelConnect
            else -> strings.tapToConnect
        }

        if (snap.isConnected && snap.connectedSinceMs > 0L) {
            b.tvDuration.text = VpnStateBus.formatDuration(System.currentTimeMillis() - snap.connectedSinceMs)
        } else if (!snap.isActive) {
            b.tvDuration.text = "00:00:00"
        }

        b.tvDlSpeed.text = VpnStateBus.formatSpeed(snap.rxSpeedBps)
        b.tvUlSpeed.text = VpnStateBus.formatSpeed(snap.txSpeedBps)
        b.tvDlTotal.text = VpnStateBus.formatBytes(snap.rxBytes)
        b.tvUlTotal.text = VpnStateBus.formatBytes(snap.txBytes)
        b.tvTunnelIp.text = snap.assignedIp.ifBlank { "— . — . — . —" }
        val livePing = if (snap.pingMs > 0) snap.pingMs else (store.getSelectedProfile()?.lastPingMs ?: -1)
        val pingStr = if (livePing > 0) "$livePing ms" else "-- ms"
        val pingColor = when {
            livePing <= 0 -> palette.textMuted
            livePing < 250 -> palette.connected
            livePing < 500 -> palette.accent
            else -> palette.danger
        }
        val pingBgColor = when {
            livePing <= 0 -> palette.bgElevated
            livePing < 250 -> palette.connectedSoft
            livePing < 500 -> palette.accentSoft
            else -> palette.dangerSoft
        }
        b.tvTunnelPing.text = pingStr
        b.tvTunnelPing.setTextColor(pingColor)
        b.tvTunnelPing.background = GradientDrawable().apply {
            cornerRadius = 8f * d
            setColor(pingBgColor)
        }
        b.tvActivePingBadge.text = pingStr
        b.tvActivePingBadge.setTextColor(pingColor)

        b.tvProtocolMeta.text = when {
            snap.authMethod.startsWith("VLESS") -> snap.authMethod
            snap.tlsInfo.isNotBlank() -> "SSTP • ${snap.authMethod}"
            store.getActiveMode() == PrefsStore.MODE_VLESS -> "VLESS • REALITY"
            else -> "TLS • SSTP"
        }
        b.speedSparkline.setSamples(snap.speedHistoryRx, snap.speedHistoryTx)

        if (snap.errorMessage.isNotBlank() &&
            (snap.phase == ConnectionPhase.ERROR || snap.phase == ConnectionPhase.RECONNECTING)
        ) {
            b.tvErrorBanner.visibility = View.VISIBLE
            b.tvErrorBanner.text = snap.errorMessage
            b.tvErrorBanner.setTextColor(palette.danger)
            b.tvErrorBanner.background = GradientDrawable().apply {
                cornerRadius = 12f * d
                setColor(palette.dangerSoft)
                setStroke((1f * d).toInt(), palette.danger)
            }
        } else {
            b.tvErrorBanner.visibility = View.GONE
        }

        b.dotServerStatus.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                when (snap.phase) {
                    ConnectionPhase.CONNECTED -> palette.connected
                    ConnectionPhase.ERROR -> palette.danger
                    ConnectionPhase.DISCONNECTED -> palette.textMuted
                    else -> palette.accent
                }
            )
        }
    }

    private fun refreshProfilesUi() {
        val list = store.loadProfiles()
        val vlessList = store.loadVlessConfigs()
        val selected = store.getSelectedProfile()
        adapter.updateStyle(palette, strings)
        adapter.submit(list, selected?.id)
        vlessAdapter.updateStyle(palette, strings)
        vlessAdapter.submit(vlessList)

        b.emptyHomeActions.visibility = if (list.isEmpty() && vlessList.isEmpty()) View.VISIBLE else View.GONE

        if (serverSubTab == ServerSubTab.SSTP) {
            val isEmpty = list.isEmpty()
            b.tvVlessInfoBanner.visibility = View.GONE
            b.emptyServersView.visibility = if (isEmpty) View.VISIBLE else View.GONE
            b.rvProfiles.visibility = if (isEmpty) View.GONE else View.VISIBLE
            b.rvVless.visibility = View.GONE
            b.lblEmptyTitle.text = strings.noServerTitle
            b.lblEmptySub.text = strings.noServerSub
        } else {
            val isEmpty = vlessList.isEmpty()
            b.tvVlessInfoBanner.visibility = View.VISIBLE
            b.rvProfiles.visibility = View.GONE
            b.rvVless.visibility = if (isEmpty) View.GONE else View.VISIBLE
            b.emptyServersView.visibility = if (isEmpty) View.VISIBLE else View.GONE
            b.lblEmptyTitle.text = strings.t("هنوز کانفیگ VLESS اضافه نکردید", "No VLESS configs yet")
            b.lblEmptySub.text = strings.t(
                "روی دکمه «کد» یا «+ افزودن» بزنید و لینک‌های vless:// خودتان را وارد کنید",
                "Tap Code or + Add to paste your vless:// links"
            )
        }

        val activeMode = store.getActiveMode()
        val selectedVless = store.getSelectedVless()
        if (activeMode == PrefsStore.MODE_VLESS && selectedVless != null) {
            b.tvActiveServerName.text = "${selectedVless.flagEmoji} ${selectedVless.name}"
            b.tvActiveServerHost.text = "${selectedVless.displayEndpoint} • VLESS"
            val p = selectedVless.lastPingMs
            b.tvActivePingBadge.text = if (p > 0) "$p ms" else "-- ms"
            val pColor = when {
                p <= 0 -> palette.textMuted
                p < 250 -> palette.connected
                p < 500 -> palette.accent
                else -> palette.danger
            }
            b.tvActivePingBadge.setTextColor(pColor)
        } else if (selected != null) {
            b.tvActiveServerName.text = selected.name
            b.tvActiveServerHost.text = selected.displayEndpoint
            val p = selected.lastPingMs
            b.tvActivePingBadge.text = if (p > 0) "$p ms" else "-- ms"
            val pColor = when {
                p <= 0 -> palette.textMuted
                p < 220 -> palette.connected
                p < 450 -> palette.accent
                else -> palette.danger
            }
            b.tvActivePingBadge.setTextColor(pColor)
        } else {
            b.tvActiveServerName.text = strings.noServerTitle
            b.tvActiveServerHost.text = "SSTP • VLESS"
            b.tvActivePingBadge.text = "-- ms"
            b.tvActivePingBadge.setTextColor(palette.textMuted)
        }
        renderFreeServersUi()
    }

    private fun fetchFreeServers() {
        if (freeFetchRunning) return
        freeFetchRunning = true
        b.pbFreeLoading.visibility = View.VISIBLE
        b.lblFreeEmpty.text = strings.freeLoading
        b.tvFreeStatus.text = strings.freeLoading
        if (freeServers.isEmpty()) {
            b.emptyFreeView.visibility = View.VISIBLE
            b.rvFreeServers.visibility = View.GONE
        }
        lifecycleScope.launch {
            val fetched = withContext(Dispatchers.IO) { FreeServerRepository.fetchAllLive() }
            freeFetchRunning = false
            b.pbFreeLoading.visibility = View.GONE
            if (fetched.isNotEmpty()) {
                val prevPings = freeServers.associate { it.id to it.pingMs }
                freeServers = fetched.map { s ->
                    val old = prevPings[s.id] ?: -1
                    if (old > 0) s.copy(pingMs = old) else s
                }.toMutableList()
                FreeServerRepository.saveCache(this@MainActivity, freeServers)
                val countries = freeServers.map { it.countryName }.distinct().size
                b.tvFreeStatus.text = strings.t(
                    "${freeServers.size} سرور فعال از $countries کشور • ${strings.freeIpSpeedNote}",
                    "${freeServers.size} live servers across $countries countries"
                )
                renderFreeServersUi()
                pingAllFreeServers()
            } else {
                b.tvFreeStatus.text = strings.freeEmpty
                renderFreeServersUi()
            }
        }
    }

    private fun renderFreeServersUi() {
        freeAdapter.updateStyle(palette, strings)
        freeAdapter.submitServers(freeServers.toList())
        val vlessList = store.loadVlessConfigs()
        freeVlessAdapter.updateStyle(palette, strings)
        freeVlessAdapter.submitConfigs(vlessList)

        if (freeSubTab == ServerSubTab.SSTP) {
            val isEmpty = freeServers.isEmpty()
            b.rvFreeVless.visibility = View.GONE
            b.emptyFreeView.visibility = if (isEmpty) View.VISIBLE else View.GONE
            b.rvFreeServers.visibility = if (isEmpty) View.GONE else View.VISIBLE
            if (isEmpty && !freeFetchRunning) {
                b.lblFreeEmpty.text = strings.freeEmpty
            } else if (!isEmpty && !freeFetchRunning) {
                val countries = freeServers.map { it.countryName }.distinct().size
                b.tvFreeStatus.text = strings.t(
                    "${freeServers.size} سرور SSTP از $countries کشور • برای آپدیت زنده ↻ بزنید",
                    "${freeServers.size} SSTP servers across $countries countries"
                )
            }
        } else {
            val isEmpty = vlessList.isEmpty()
            b.rvFreeServers.visibility = View.GONE
            b.emptyFreeView.visibility = if (isEmpty) View.VISIBLE else View.GONE
            b.rvFreeVless.visibility = if (isEmpty) View.GONE else View.VISIBLE
            val countries = vlessList.map { it.countryName }.distinct().size
            b.tvFreeStatus.text = strings.t(
                "${vlessList.size} کانفیگ رایگان VLESS + Reality از $countries کشور • اتصال مستقیم با هسته داخلی Xray",
                "${vlessList.size} free VLESS + Reality configs across $countries countries • Native Xray-core"
            )
            if (isEmpty) {
                b.lblFreeEmpty.text = strings.t("کانفیگ VLESS رایگانی موجود نیست.", "No free VLESS configs available.")
            }
        }
    }

    private fun updateFreeSegmentStyles() {
        val p = palette
        val d = resources.displayMetrics.density
        b.freeSegmentBar.background = roundedRect(p.bgElevated, p.cardStroke, 13f * d, 1f * d)
        val sstpActive = freeSubTab == ServerSubTab.SSTP
        b.segFreeSstp.background = if (sstpActive) roundedRect(p.accent, p.accent, 10f * d, 0f) else null
        b.segFreeSstp.setTextColor(if (sstpActive) p.accentFg else p.textSecondary)
        b.segFreeVless.background = if (!sstpActive) roundedRect(p.accent, p.accent, 10f * d, 0f) else null
        b.segFreeVless.setTextColor(if (!sstpActive) p.accentFg else p.textSecondary)
    }

    private fun pingSingleFreeServer(target: FreeServer) {
        val idx = freeServers.indexOfFirst { it.id == target.id }
        if (idx < 0) return
        freeServers[idx] = freeServers[idx].copy(isTestingPing = true)
        freeAdapter.submitServers(freeServers.toList())
        lifecycleScope.launch {
            val ms = withContext(Dispatchers.IO) {
                ServerProbe.pingTcpMs(target.toVpnProfile(), timeoutMs = 3000)
            }
            val pos = freeServers.indexOfFirst { it.id == target.id }
            if (pos >= 0) {
                freeServers[pos] = freeServers[pos].copy(
                    pingMs = if (ms > 0) ms else -2,
                    isTestingPing = false
                )
                FreeServerRepository.saveCache(this@MainActivity, freeServers)
                freeAdapter.submitServers(freeServers.toList())
            }
        }
    }

    private fun pingAllFreeServers() {
        if (freePingRunning || freeServers.isEmpty()) return
        freePingRunning = true
        b.btnFreePingAll.text = "..."
        val snapshotList = freeServers.toList()
        lifecycleScope.launch {
            val sem = Semaphore(8)
            coroutineScope {
                snapshotList.map { server ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            val ms = ServerProbe.pingTcpMs(server.toVpnProfile(), timeoutMs = 2600)
                            server.id to (if (ms > 0) ms else -2)
                        }
                    }
                }.awaitAll()
            }.forEach { (id, ms) ->
                val pos = freeServers.indexOfFirst { it.id == id }
                if (pos >= 0) {
                    freeServers[pos] = freeServers[pos].copy(pingMs = ms, isTestingPing = false)
                }
            }
            FreeServerRepository.saveCache(this@MainActivity, freeServers)
            freePingRunning = false
            b.btnFreePingAll.text = strings.freePingAll
            freeAdapter.submitServers(freeServers.toList())
        }
    }

    private fun pingSingleVless(cfg: VlessConfig) {
        freeVlessAdapter.setTesting(cfg.id, true)
        lifecycleScope.launch {
            val ms = withContext(Dispatchers.IO) {
                ServerProbe.pingTcpMs(
                    VpnProfile(name = cfg.name, serverRaw = cfg.displayEndpoint, username = "", password = ""),
                    timeoutMs = 3000
                )
            }
            freeVlessAdapter.setTesting(cfg.id, false)
            store.updateVlessPing(cfg.id, if (ms > 0) ms else -2)
            refreshProfilesUi()
        }
    }

    private fun pingAllVless() {
        val list = store.loadVlessConfigs()
        if (list.isEmpty()) return
        b.btnPingAll.text = "..."
        b.btnFreePingAll.text = "..."
        lifecycleScope.launch {
            val sem = Semaphore(8)
            coroutineScope {
                list.map { c ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            val ms = ServerProbe.pingTcpMs(
                                VpnProfile(name = c.name, serverRaw = c.displayEndpoint, username = "", password = ""),
                                timeoutMs = 2800
                            )
                            c.id to (if (ms > 0) ms else -2)
                        }
                    }
                }.awaitAll()
            }.forEach { (id, ms) -> store.updateVlessPing(id, ms) }
            b.btnPingAll.text = strings.pingAll
            b.btnFreePingAll.text = strings.freePingAll
            refreshProfilesUi()
        }
    }

    private fun updateServerSegmentStyles() {
        val p = palette
        val d = resources.displayMetrics.density
        b.serversSegmentBar.background = roundedRect(p.bgElevated, p.cardStroke, 13f * d, 1f * d)
        val sstpActive = serverSubTab == ServerSubTab.SSTP
        b.segSstp.background = if (sstpActive) roundedRect(p.accent, p.accent, 10f * d, 0f) else null
        b.segSstp.setTextColor(if (sstpActive) p.accentFg else p.textSecondary)
        b.segVless.background = if (!sstpActive) roundedRect(p.accent, p.accent, 10f * d, 0f) else null
        b.segVless.setTextColor(if (!sstpActive) p.accentFg else p.textSecondary)
        b.tvVlessInfoBanner.text = strings.t(
            "هسته داخلی Xray-core فعال است • برای اتصال مستقیم به VLESS / Reality روی «اتصال» بزنید",
            "Built-in Xray-core active • Tap Connect on any VLESS / Reality config"
        )
        b.tvVlessInfoBanner.setTextColor(p.textSecondary)
        b.tvVlessInfoBanner.background = roundedRect(p.accentSoft, p.cardStroke, 11f * d, 1f * d)
    }

    private fun pingAllProfiles() {
        val profiles = store.loadProfiles()
        if (profiles.isEmpty()) return
        b.btnPingAll.text = "..."
        lifecycleScope.launch {
            for (p in profiles) {
                val ms = withContext(Dispatchers.IO) { ServerProbe.pingTcpMs(p) }
                store.updatePing(p.id, ms)
            }
            b.btnPingAll.text = strings.pingAll
            refreshProfilesUi()
        }
    }

    private fun applyThemeAndLanguage() {
        val p = palette
        val d = resources.displayMetrics.density

        window.statusBarColor = p.bg
        window.navigationBarColor = p.navBg
        b.rootFrame.setBackgroundColor(p.bg)
        b.rootFrame.layoutDirection = if (strings.isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        b.tvBrandTitle.setTextColor(p.textPrimary)
        b.tvBrandSub.setTextColor(p.textSecondary)

        b.btnLangToggle.text = if (strings.isFa) "فا / EN" else "EN / فا"
        b.btnLangToggle.setTextColor(p.textPrimary)
        b.btnLangToggle.background = roundedRect(p.card, p.cardStroke, 999f * d, 1f * d)

        // Home Cards
        b.cardActiveServer.background = roundedRect(p.card, p.cardStroke, 18f * d, 1f * d)
        b.tvActiveServerName.setTextColor(p.textPrimary)
        b.tvActiveServerHost.setTextColor(p.textSecondary)
        b.tvActivePingBadge.background = roundedRect(p.bgElevated, p.cardStroke, 10f * d, 1f * d)

        b.cardHeroStage.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(p.heroStart, p.heroEnd)
        ).apply {
            cornerRadius = 26f * d
            setStroke((1.3f * d).toInt(), p.cardStroke)
        }

        b.vpnPowerCore.applyPalette(p)
        b.speedSparkline.applyPalette(p)

        b.tvDuration.setTextColor(p.textPrimary)
        b.tvTapHint.setTextColor(p.textSecondary)

        b.btnHomeAddServer.text = strings.addServer
        b.btnHomeAddServer.setTextColor(p.accentFg)
        b.btnHomeAddServer.background = roundedRect(p.accent, p.accent, 14f * d, 0f)

        b.btnHomeQuickImport.text = strings.quickImport
        b.btnHomeQuickImport.setTextColor(p.textPrimary)
        b.btnHomeQuickImport.background = roundedRect(p.card, p.cardStroke, 14f * d, 1f * d)

        b.cardDownload.background = roundedRect(p.card, p.cardStroke, 18f * d, 1f * d)
        b.cardUpload.background = roundedRect(p.card, p.cardStroke, 18f * d, 1f * d)
        b.cardSparkline.background = roundedRect(p.card, p.cardStroke, 18f * d, 1f * d)

        b.ivDlIcon.imageTintList = ColorStateList.valueOf(p.connected)
        b.ivUlIcon.imageTintList = ColorStateList.valueOf(p.accent)
        b.lblDownload.text = strings.download
        b.lblUpload.text = strings.upload
        b.lblTunnelIp.text = strings.tunnelIp
        b.lblDownload.setTextColor(p.textSecondary)
        b.lblUpload.setTextColor(p.textSecondary)
        b.lblTunnelIp.setTextColor(p.textSecondary)
        b.tvDlSpeed.setTextColor(p.textPrimary)
        b.tvUlSpeed.setTextColor(p.textPrimary)
        b.tvDlTotal.setTextColor(p.textMuted)
        b.tvUlTotal.setTextColor(p.textMuted)
        b.tvTunnelIp.setTextColor(p.textPrimary)
        b.tvProtocolMeta.setTextColor(p.textMuted)

        // Free Tab
        b.lblFreeTitle.text = strings.freeTitle
        b.lblFreeTitle.setTextColor(p.textPrimary)
        b.tvFreeStatus.setTextColor(p.textSecondary)
        if (freeServers.isEmpty() && !freeFetchRunning) {
            b.tvFreeStatus.text = strings.freeIpSpeedNote
        }
        b.btnFreeIpSpeed.textColor(p.accent)
        b.btnFreeIpSpeed.background = roundedRect(p.accentSoft, p.cardStroke, 10f * d, 1f * d)
        b.btnFreePingAll.text = if (freePingRunning) "..." else strings.freePingAll
        b.btnFreePingAll.setTextColor(p.connected)
        b.btnFreePingAll.background = roundedRect(p.connectedSoft, p.cardStroke, 10f * d, 1f * d)
        b.btnFreeRefresh.setTextColor(p.textPrimary)
        b.btnFreeRefresh.background = roundedRect(p.card, p.cardStroke, 10f * d, 1f * d)
        b.lblFreeEmpty.setTextColor(p.textSecondary)
        updateFreeSegmentStyles()
        freeAdapter.updateStyle(p, strings)
        freeVlessAdapter.updateStyle(p, strings)

        // Servers Tab
        b.lblServersTitle.text = strings.serversTitle
        b.lblServersTitle.setTextColor(p.textPrimary)
        b.btnPingAll.text = strings.pingAll
        b.btnPingAll.setTextColor(p.connected)
        b.btnPingAll.background = roundedRect(p.connectedSoft, p.cardStroke, 11f * d, 1f * d)
        b.btnImportCode.text = strings.t("کد", "Code")
        b.btnImportCode.setTextColor(p.textPrimary)
        b.btnImportCode.background = roundedRect(p.card, p.cardStroke, 11f * d, 1f * d)
        b.btnAddServer.text = "+ ${strings.t("افزودن", "Add")}"
        b.btnAddServer.setTextColor(p.accentFg)
        b.btnAddServer.background = roundedRect(p.accent, p.accent, 11f * d, 0f)
        b.lblEmptyTitle.text = strings.noServerTitle
        b.lblEmptySub.text = strings.noServerSub
        b.lblEmptyTitle.setTextColor(p.textPrimary)
        b.lblEmptySub.setTextColor(p.textSecondary)
        updateServerSegmentStyles()

        // Settings Tab
        b.cardThemePicker.background = roundedRect(p.card, p.cardStroke, 18f * d, 1f * d)
        b.cardNetworkSettings.background = roundedRect(p.card, p.cardStroke, 18f * d, 1f * d)
        b.cardLogs.background = roundedRect(p.card, p.cardStroke, 18f * d, 1f * d)

        b.lblThemeTitle.text = strings.themeTitle
        b.lblThemeTitle.setTextColor(p.textPrimary)
        b.lblNetworkTitle.text = strings.networkTitle
        b.lblNetworkTitle.setTextColor(p.textPrimary)
        b.lblDns.text = strings.dnsLabel
        b.lblDns.setTextColor(p.textSecondary)
        b.lblMtu.text = strings.mtuLabel
        b.lblMtu.setTextColor(p.textSecondary)
        b.lblAutoReconnect.text = strings.autoReconnect
        b.lblAutoReconnect.setTextColor(p.textPrimary)
        b.lblAutoReconnectSub.text = strings.autoReconnectSub
        b.lblAutoReconnectSub.setTextColor(p.textSecondary)
        b.lblBypassLan.text = strings.bypassLan
        b.lblBypassLan.setTextColor(p.textPrimary)
        b.lblBypassLanSub.text = strings.bypassLanSub
        b.lblBypassLanSub.setTextColor(p.textSecondary)
        b.btnSaveSettings.text = strings.saveSettings
        b.btnSaveSettings.setTextColor(p.accentFg)
        b.btnSaveSettings.background = roundedRect(p.accent, p.accent, 13f * d, 0f)

        styleInput(b.etDns1, p, d)
        styleInput(b.etDns2, p, d)
        styleInput(b.etMtu, p, d)

        buildThemeChips(d)

        b.lblLogsTitle.text = strings.logsTitle
        b.lblLogsTitle.setTextColor(p.textPrimary)
        b.btnCopyLogs.text = strings.copyLogs
        b.btnCopyLogs.setTextColor(p.textPrimary)
        b.btnCopyLogs.background = roundedRect(p.bgElevated, p.cardStroke, 9f * d, 1f * d)
        b.btnClearLogs.text = strings.clearLogs
        b.btnClearLogs.setTextColor(p.danger)
        b.btnClearLogs.background = roundedRect(p.dangerSoft, p.cardStroke, 9f * d, 1f * d)
        b.tvLogsOutput.setTextColor(p.textSecondary)
        b.tvLogsOutput.background = roundedRect(p.bg, p.cardStroke, 12f * d, 1f * d)

        // Bottom Nav
        b.bottomNav.setBackgroundColor(p.navBg)
        b.tvNavHome.text = strings.navHome
        b.tvNavFree.text = strings.navFree
        b.tvNavServers.text = strings.navServers
        b.tvNavSettings.text = strings.navSettings
        updateBottomNavStyles()
    }

    private fun buildThemeChips(d: Float) {
        val row = b.themeChipsRow
        row.removeAllViews()
        for (id in ThemeManager.allIds) {
            val tp = ThemeManager.palette(id)
            val selected = settings.theme == id
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                val padH = (12f * d).toInt()
                val padV = (9f * d).toInt()
                setPadding(padH, padV, padH, padV)
                background = GradientDrawable().apply {
                    cornerRadius = 12f * d
                    setColor(if (selected) tp.accentSoft else palette.bgElevated)
                    setStroke(
                        if (selected) (2f * d).toInt() else (1f * d).toInt(),
                        if (selected) tp.accent else palette.cardStroke
                    )
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (7f * d).toInt()
                }
                setOnClickListener { setTheme(id) }
            }

            val dot = View(this).apply {
                val sz = (12f * d).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    marginEnd = (6f * d).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(tp.accent)
                    setStroke((1f * d).toInt(), tp.connected)
                }
            }

            val label = TextView(this).apply {
                text = tp.displayName
                textSize = 11.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (selected) tp.accent else palette.textSecondary)
            }

            chip.addView(dot)
            chip.addView(label)
            row.addView(chip)
        }
    }

    private fun TextView.textColor(color: Int) = setTextColor(color)

    private fun updateBottomNavStyles() {
        val p = palette
        val d = resources.displayMetrics.density
        val items = listOf(
            Triple(Tab.HOME, b.navTabHome, Pair(b.ivNavHome, b.tvNavHome)),
            Triple(Tab.FREE, b.navTabFree, Pair(b.ivNavFree, b.tvNavFree)),
            Triple(Tab.SERVERS, b.navTabServers, Pair(b.ivNavServers, b.tvNavServers)),
            Triple(Tab.SETTINGS, b.navTabSettings, Pair(b.ivNavSettings, b.tvNavSettings))
        )
        for ((tab, container, views) in items) {
            val active = tab == currentTab
            val color = if (active) p.accent else p.textMuted
            views.first.imageTintList = ColorStateList.valueOf(color)
            views.second.setTextColor(color)
            container.background = if (active) {
                roundedRect(p.accentSoft, Color.TRANSPARENT, 14f * d, 0f)
            } else null
        }
    }

    private fun showProfileDialog(existing: VpnProfile?) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val db = DialogProfileBinding.inflate(layoutInflater)
        dialog.setContentView(db.root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val p = palette
        val d = resources.displayMetrics.density
        db.dialogRoot.layoutDirection = if (strings.isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        db.dialogRoot.background = roundedRect(p.card, p.cardStroke, 22f * d, 1.3f * d)
        db.tvDialogTitle.text = if (existing == null) strings.dialogNewServer else strings.dialogEditServer
        db.tvDialogTitle.setTextColor(p.textPrimary)

        db.lblFieldName.text = strings.fieldName
        db.lblFieldServer.text = strings.fieldServer
        db.lblFieldUser.text = strings.fieldUsername
        db.lblFieldPass.text = strings.fieldPassword
        db.lblFieldDomain.text = strings.fieldDomain
        db.swIgnoreSsl.text = strings.fieldIgnoreSsl
        db.swIgnoreSsl.setTextColor(p.textSecondary)

        listOf(db.lblFieldName, db.lblFieldServer, db.lblFieldUser, db.lblFieldPass, db.lblFieldDomain)
            .forEach { it.setTextColor(p.textSecondary) }
        listOf(db.etName, db.etServer, db.etUsername, db.etPassword, db.etDomain)
            .forEach { styleInput(it, p, d) }

        db.btnCancel.text = strings.cancel
        db.btnCancel.setTextColor(p.textSecondary)
        db.btnCancel.background = roundedRect(p.bgElevated, p.cardStroke, 12f * d, 1f * d)

        db.btnSave.text = strings.save
        db.btnSave.setTextColor(p.accentFg)
        db.btnSave.background = roundedRect(p.accent, p.accent, 12f * d, 0f)

        existing?.let {
            db.etName.setText(it.name)
            db.etServer.setText(it.serverRaw)
            db.etUsername.setText(it.username)
            db.etPassword.setText(it.password)
            db.etDomain.setText(it.domain)
            db.swIgnoreSsl.isChecked = it.ignoreSslCert
        }

        db.btnCancel.setOnClickListener { dialog.dismiss() }
        db.btnSave.setOnClickListener {
            val serverRaw = db.etServer.text.toString().trim()
            val user = db.etUsername.text.toString().trim()
            val pass = db.etPassword.text.toString()
            if (serverRaw.isEmpty()) {
                toast(strings.enterServerError)
                return@setOnClickListener
            }
            if (user.isEmpty() || pass.isEmpty()) {
                toast(strings.enterCredsError)
                return@setOnClickListener
            }
            val parsed = VpnProfile.parseServerAddress(serverRaw)
            val label = db.etName.text.toString().trim().ifBlank { parsed.host.substringBefore('.') }
            val updated = (existing ?: VpnProfile(
                name = label,
                serverRaw = serverRaw,
                username = user,
                password = pass
            )).copy(
                name = label,
                serverRaw = serverRaw,
                username = user,
                password = pass,
                domain = db.etDomain.text.toString().trim(),
                ignoreSslCert = db.swIgnoreSsl.isChecked
            )
            store.upsertProfile(updated)
            store.setSelectedProfileId(updated.id)
            refreshProfilesUi()
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showImportDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val ib = DialogImportBinding.inflate(layoutInflater)
        dialog.setContentView(ib.root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val p = palette
        val d = resources.displayMetrics.density
        ib.importRoot.layoutDirection = if (strings.isFa) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        ib.importRoot.background = roundedRect(p.card, p.cardStroke, 22f * d, 1.3f * d)
        ib.tvImportTitle.text = strings.importTitle
        ib.tvImportTitle.setTextColor(p.textPrimary)
        ib.tvImportHint.text = strings.importHint
        ib.tvImportHint.setTextColor(p.textSecondary)
        styleInput(ib.etImportText, p, d)

        ib.btnImportCancel.text = strings.cancel
        ib.btnImportCancel.setTextColor(p.textSecondary)
        ib.btnImportCancel.background = roundedRect(p.bgElevated, p.cardStroke, 12f * d, 1f * d)

        ib.btnImportConfirm.text = strings.importBtn
        ib.btnImportConfirm.setTextColor(p.accentFg)
        ib.btnImportConfirm.background = roundedRect(p.accent, p.accent, 12f * d, 0f)

        ib.btnImportCancel.setOnClickListener { dialog.dismiss() }
        ib.btnImportConfirm.setOnClickListener {
            val rawInput = ib.etImportText.text.toString().trim()
            val vlessList = VlessConfig.parseMany(rawInput)
            if (vlessList.isNotEmpty()) {
                for (c in vlessList) store.upsertVless(c)
                serverSubTab = ServerSubTab.VLESS
                updateServerSegmentStyles()
                refreshProfilesUi()
                switchTab(Tab.SERVERS)
                toast(strings.t("${vlessList.size} کانفیگ VLESS اضافه شد", "Imported ${vlessList.size} VLESS config(s)"))
                dialog.dismiss()
                return@setOnClickListener
            }
            val parsed = VpnProfile.parseImportText(rawInput)
            if (parsed == null) {
                toast(strings.importFailed)
                return@setOnClickListener
            }
            store.upsertProfile(parsed)
            store.setSelectedProfileId(parsed.id)
            serverSubTab = ServerSubTab.SSTP
            updateServerSegmentStyles()
            refreshProfilesUi()
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun styleInput(et: EditText, p: ThemePalette, d: Float) {
        et.setTextColor(p.textPrimary)
        et.setHintTextColor(p.textMuted)
        et.background = roundedRect(p.bg, p.cardStroke, 12f * d, 1f * d)
    }

    private fun roundedRect(fill: Int, stroke: Int, radiusPx: Float, strokePx: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fill)
            if (strokePx > 0f) setStroke(strokePx.toInt().coerceAtLeast(1), stroke)
        }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
