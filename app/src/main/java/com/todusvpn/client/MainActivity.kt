package com.todusvpn.client

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.ChipGroup
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.todusvpn.client.vpn.RtcVpnEngine
import com.todusvpn.client.vpn.RtcVpnService
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity(), RtcVpnService.Companion.UiListener {
    private data class AppEntry(
        val label: String,
        val packageName: String,
        val icon: Drawable,
        val labelLower: String,
        val packageLower: String,
    )

    private data class ServerProfile(
        val id: String,
        val alias: String,
        val serverPhone: String,
    )

    private enum class LogFilter {
        ALL, VPN, RTC, XMPP, NET, ERR
    }

    private enum class AppFilter {
        ALL, VPN_ON, EXCLUDED
    }

    // Navigation & Tabs
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var tabVpn: ScrollView
    private lateinit var tabApps: LinearLayout
    private lateinit var tabSettings: ScrollView
    private lateinit var tabLogs: LinearLayout

    // Tab 1: VPN
    private lateinit var txtTcpNote: TextView
    private lateinit var imgNetworkIcon: ImageView
    private lateinit var txtNetworkLabel: TextView
    private lateinit var btnActiveProfile: MaterialButton
    private lateinit var toggleModeQuick: MaterialButtonToggleGroup
    private lateinit var viewPulseRing: View
    private lateinit var btnConnectCircle: FrameLayout
    private lateinit var txtCircleAction: TextView
    private lateinit var txtStatus: TextView
    private lateinit var txtTimer: TextView
    private lateinit var txtTx: TextView
    private lateinit var txtTxRate: TextView
    private lateinit var txtRx: TextView
    private lateinit var txtRxRate: TextView
    private lateinit var txtRtt: TextView
    private lateinit var txtStreams: TextView

    // Tab 2: Apps
    private lateinit var txtAppsSummary: TextView
    private lateinit var inputAppsSearch: TextInputEditText
    private lateinit var chipGroupAppsFilter: ChipGroup
    private lateinit var btnAppsAllowAll: MaterialButton
    private lateinit var btnAppsExcludeAll: MaterialButton
    private lateinit var progressAppsLoading: ProgressBar
    private lateinit var txtAppsEmpty: TextView
    private lateinit var listApps: ListView

    // Tab 3: Ajustes
    private lateinit var btnAddProfile: MaterialButton
    private lateinit var containerProfiles: LinearLayout
    private lateinit var headerAccountCard: LinearLayout
    private lateinit var txtAccountSummary: TextView
    private lateinit var imgAccountChevron: ImageView
    private lateinit var contentAccountFields: LinearLayout
    private lateinit var inputClientPhone: TextInputEditText
    private lateinit var inputClientSecret: TextInputEditText
    private lateinit var inputSocksPort: TextInputEditText
    private lateinit var switchAutoReconnect: SwitchMaterial
    private lateinit var switchVerifyTls: SwitchMaterial
    private lateinit var btnExcludedApps: MaterialButton
    private lateinit var btnBatteryOpt: MaterialButton
    private lateinit var btnNotifPerm: MaterialButton
    private lateinit var toggleThemeMode: MaterialButtonToggleGroup
    private lateinit var txtAppVersion: TextView

    // Tab 4: Logs
    private lateinit var txtLogCount: TextView
    private lateinit var btnCopyLogs: MaterialButton
    private lateinit var btnShareLogs: MaterialButton
    private lateinit var btnClearLogs: MaterialButton
    private lateinit var inputLogsSearch: TextInputEditText
    private lateinit var btnToggleAutoScroll: MaterialButton
    private lateinit var chipGroupLogFilter: ChipGroup
    private lateinit var txtLogs: TextView
    private lateinit var scrollLogs: ScrollView

    private val prefs by lazy { getSharedPreferences("todus_vpn_prefs", MODE_PRIVATE) }
    private var profiles: MutableList<ServerProfile> = mutableListOf()
    private var activeProfileId: String = ""
    private var excludedPackages: MutableSet<String> = mutableSetOf()
    private var allApps: List<AppEntry> = emptyList()
    private var filteredApps: List<AppEntry> = emptyList()
    private var appsLoaded = false
    private var appsLoading = false
    private var currentAppFilter: AppFilter = AppFilter.ALL
    private var currentAppQuery: String = ""
    private var appsAdapter: BaseAdapter? = null
    private var isAccountExpanded = false
    private var selectedMode: String = RtcVpnService.MODE_VPN
    private var themeMode: Int = THEME_SYSTEM
    private var currentFilter: LogFilter = LogFilter.ALL
    private var currentLogQuery: String = ""
    private var autoScrollLogs = true
    private var unreadErrorCount = 0
    private var isUpdatingControls = false
    private var isStarted = false
    private var pulseAnimator: AnimatorSet? = null
    private var lastHapticState: RtcVpnEngine.State = RtcVpnService.currentState
    private var uiNetCallback: ConnectivityManager.NetworkCallback? = null
    private var renderedTotalCount = 0
    private var renderedFilteredCount = 0
    private var logRefreshPending = false
    private var scrollPending = false
    private val colorBrandTeal by lazy { ContextCompat.getColor(this, R.color.brand_teal) }
    private val colorTextMuted by lazy { ContextCompat.getColor(this, R.color.text_muted) }
    private val colorStateError by lazy { ContextCompat.getColor(this, R.color.state_error) }
    private val colorWhite by lazy { ContextCompat.getColor(this, android.R.color.white) }
    private val logRefreshRunnable = Runnable {
        logRefreshPending = false
        if (isStarted && !isFinishing && !isDestroyed && tabLogs.visibility == View.VISIBLE) {
            renderLogs(scrollToBottom = true)
        }
    }
    private val logFilterRunnable = Runnable {
        if (isStarted && !isFinishing && !isDestroyed && tabLogs.visibility == View.VISIBLE) {
            renderLogs(scrollToBottom = autoScrollLogs)
        }
    }
    private val scrollBottomRunnable = Runnable {
        scrollPending = false
        if (isStarted && !isFinishing && !isDestroyed && autoScrollLogs && tabLogs.visibility == View.VISIBLE) {
            scrollLogs.fullScroll(ScrollView.FOCUS_DOWN)
        }
    }

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                RtcVpnService.logEvent("[ui] permiso VPN concedido")
                startServiceWithInputs()
            } else {
                RtcVpnService.logEvent("[ui] permiso VPN denegado por el usuario")
                Toast.makeText(this, "Se necesita permiso VPN para activar tun0", Toast.LENGTH_SHORT).show()
            }
        }

    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            RtcVpnService.logEvent("[ui] permiso notificaciones: granted=$granted")
            if (!isFinishing && !isDestroyed) {
                refreshNotificationButton()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        themeMode = prefs.getInt("theme_mode", THEME_SYSTEM)
        applyNightMode(themeMode)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        syncSystemBarIcons()

        bindViews()
        loadSavedFields()
        setupAppsList()
        setupListeners()
        requestNotificationPermissionIfNeeded()

        isAccountExpanded = savedInstanceState?.getBoolean(KEY_ACCOUNT_EXPANDED, false) ?: false
        setAccountExpanded(isAccountExpanded, animate = false)

        val initialTab = savedInstanceState?.getInt(KEY_ACTIVE_TAB)
            ?: prefs.getInt(KEY_ACTIVE_TAB, R.id.nav_vpn)
        showTab(initialTab)
        bottomNav.selectedItemId = initialTab
        if (initialTab == R.id.nav_apps) {
            ensureAppsLoaded()
        }
        RtcVpnService.logEvent("[ui] app abierta (sdk=${Build.VERSION.SDK_INT}, modo=$selectedMode, tema=$themeMode)")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_ACTIVE_TAB, bottomNav.selectedItemId)
        outState.putBoolean(KEY_ACCOUNT_EXPANDED, isAccountExpanded)
    }

    override fun onResume() {
        super.onResume()
        refreshBatteryButton()
        refreshNotificationButton()
    }

    override fun onPause() {
        saveFields()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        isStarted = true
        lastHapticState = RtcVpnService.currentState
        RtcVpnService.addListener(this)
        registerUiNetworkMonitor()
        updateUi(RtcVpnService.currentState, RtcVpnService.currentStatusText, emitHaptic = false)
        updateMetricsUi(RtcVpnService.currentMetrics)
        renderLogs(scrollToBottom = true)
    }

    override fun onStop() {
        isStarted = false
        scrollLogs.removeCallbacks(logRefreshRunnable)
        scrollLogs.removeCallbacks(logFilterRunnable)
        scrollLogs.removeCallbacks(scrollBottomRunnable)
        logRefreshPending = false
        scrollPending = false
        stopPulseAnimation()
        unregisterUiNetworkMonitor()
        RtcVpnService.removeListener(this)
        super.onStop()
    }

    private fun bindViews() {
        bottomNav = findViewById(R.id.bottomNav)
        tabVpn = findViewById(R.id.tabVpn)
        tabApps = findViewById(R.id.tabApps)
        tabSettings = findViewById(R.id.tabSettings)
        tabLogs = findViewById(R.id.tabLogs)

        txtTcpNote = findViewById(R.id.txtTcpNote)
        imgNetworkIcon = findViewById(R.id.imgNetworkIcon)
        txtNetworkLabel = findViewById(R.id.txtNetworkLabel)
        btnActiveProfile = findViewById(R.id.btnActiveProfile)
        toggleModeQuick = findViewById(R.id.toggleModeQuick)
        viewPulseRing = findViewById(R.id.viewPulseRing)
        btnConnectCircle = findViewById(R.id.btnConnectCircle)
        txtCircleAction = findViewById(R.id.txtCircleAction)
        txtStatus = findViewById(R.id.txtStatus)
        txtTimer = findViewById(R.id.txtTimer)
        txtTx = findViewById(R.id.txtTx)
        txtTxRate = findViewById(R.id.txtTxRate)
        txtRx = findViewById(R.id.txtRx)
        txtRxRate = findViewById(R.id.txtRxRate)
        txtRtt = findViewById(R.id.txtRtt)
        txtStreams = findViewById(R.id.txtStreams)

        txtAppsSummary = findViewById(R.id.txtAppsSummary)
        inputAppsSearch = findViewById(R.id.inputAppsSearch)
        chipGroupAppsFilter = findViewById(R.id.chipGroupAppsFilter)
        btnAppsAllowAll = findViewById(R.id.btnAppsAllowAll)
        btnAppsExcludeAll = findViewById(R.id.btnAppsExcludeAll)
        progressAppsLoading = findViewById(R.id.progressAppsLoading)
        txtAppsEmpty = findViewById(R.id.txtAppsEmpty)
        listApps = findViewById(R.id.listApps)

        btnAddProfile = findViewById(R.id.btnAddProfile)
        containerProfiles = findViewById(R.id.containerProfiles)
        headerAccountCard = findViewById(R.id.headerAccountCard)
        txtAccountSummary = findViewById(R.id.txtAccountSummary)
        imgAccountChevron = findViewById(R.id.imgAccountChevron)
        contentAccountFields = findViewById(R.id.contentAccountFields)
        inputClientPhone = findViewById(R.id.inputClientPhone)
        inputClientSecret = findViewById(R.id.inputClientSecret)
        inputSocksPort = findViewById(R.id.inputSocksPort)
        switchAutoReconnect = findViewById(R.id.switchAutoReconnect)
        switchVerifyTls = findViewById(R.id.switchVerifyTls)
        btnExcludedApps = findViewById(R.id.btnExcludedApps)
        btnBatteryOpt = findViewById(R.id.btnBatteryOpt)
        btnNotifPerm = findViewById(R.id.btnNotifPerm)
        toggleThemeMode = findViewById(R.id.toggleThemeMode)
        txtAppVersion = findViewById(R.id.txtAppVersion)

        txtLogCount = findViewById(R.id.txtLogCount)
        btnCopyLogs = findViewById(R.id.btnCopyLogs)
        btnShareLogs = findViewById(R.id.btnShareLogs)
        btnClearLogs = findViewById(R.id.btnClearLogs)
        inputLogsSearch = findViewById(R.id.inputLogsSearch)
        btnToggleAutoScroll = findViewById(R.id.btnToggleAutoScroll)
        chipGroupLogFilter = findViewById(R.id.chipGroupLogFilter)
        txtLogs = findViewById(R.id.txtLogs)
        scrollLogs = findViewById(R.id.scrollLogs)
    }

    private fun setupListeners() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (bottomNav.selectedItemId != R.id.nav_vpn) {
                    bottomNav.selectedItemId = R.id.nav_vpn
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        bottomNav.setOnItemSelectedListener { item ->
            showTab(item.itemId)
            prefs.edit().putInt(KEY_ACTIVE_TAB, item.itemId).apply()
            when (item.itemId) {
                R.id.nav_vpn -> updateModeNote()
                R.id.nav_apps -> ensureAppsLoaded()
                R.id.nav_settings -> {
                    updateAccountSummary()
                    refreshBatteryButton()
                    refreshNotificationButton()
                }
                R.id.nav_logs -> {
                    clearErrorBadge()
                    renderLogs(scrollToBottom = autoScrollLogs)
                }
            }
            true
        }

        txtTcpNote.setOnClickListener {
            if (selectedMode == RtcVpnService.MODE_SOCKS5) {
                val port = inputSocksPort.text?.toString()?.toIntOrNull() ?: 1080
                val addr = "127.0.0.1:$port"
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ToDus SOCKS5", addr))
                performTapHaptic(it)
                Toast.makeText(this, "Proxy copiado: $addr", Toast.LENGTH_SHORT).show()
            }
        }

        btnConnectCircle.setOnClickListener { view ->
            performTapHaptic(view)
            val st = RtcVpnService.currentState
            if (st == RtcVpnEngine.State.CONNECTED ||
                st == RtcVpnEngine.State.CONNECTING ||
                st == RtcVpnEngine.State.RECONNECTING
            ) {
                stopVpnService()
            } else {
                prepareAndStart()
            }
        }

        btnActiveProfile.setOnClickListener {
            showQuickProfilePicker()
        }

        toggleModeQuick.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || isUpdatingControls) return@addOnButtonCheckedListener
            val newMode = if (checkedId == R.id.btnModeSocks) {
                RtcVpnService.MODE_SOCKS5
            } else {
                RtcVpnService.MODE_VPN
            }
            if (newMode != selectedMode) {
                selectedMode = newMode
                prefs.edit().putString("mode", selectedMode).apply()
                updateModeNote()
                RtcVpnService.logEvent("[ui] modo cambiado -> $selectedMode")
                if (isVpnActive(RtcVpnService.currentState)) {
                    Toast.makeText(
                        this,
                        "Modo cambiado. Desconecta y vuelve a conectar para aplicar.",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }

        headerAccountCard.setOnClickListener {
            setAccountExpanded(!isAccountExpanded, animate = true)
            updateAccountSummary()
        }

        val summaryWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!isUpdatingControls) updateAccountSummary()
            }
        }
        inputClientPhone.addTextChangedListener(summaryWatcher)
        inputSocksPort.addTextChangedListener(summaryWatcher)

        inputAppsSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentAppQuery = s?.toString().orEmpty()
                if (appsLoaded) applyAppsFilter(resort = true)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        chipGroupAppsFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: R.id.chipAppsAll
            currentAppFilter = when (id) {
                R.id.chipAppsAllowed -> AppFilter.VPN_ON
                R.id.chipAppsExcluded -> AppFilter.EXCLUDED
                else -> AppFilter.ALL
            }
            if (appsLoaded) applyAppsFilter(resort = true)
        }

        btnAppsAllowAll.setOnClickListener {
            applyBulkAppSelection(allow = true)
        }

        btnAppsExcludeAll.setOnClickListener {
            applyBulkAppSelection(allow = false)
        }

        btnAddProfile.setOnClickListener {
            showProfileEditDialog(existing = null)
        }

        btnExcludedApps.setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_apps
        }

        btnBatteryOpt.setOnClickListener {
            requestBatteryOptimizationExemption()
        }

        btnNotifPerm.setOnClickListener {
            openNotificationSettings()
        }

        switchAutoReconnect.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingControls) {
                prefs.edit().putBoolean("auto_reconnect", checked).apply()
                RtcVpnService.logEvent("[ui] autoReconnect=$checked")
            }
        }

        switchVerifyTls.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingControls) {
                prefs.edit().putBoolean("verify_tls", checked).apply()
                RtcVpnService.logEvent("[ui] verifyTls=$checked")
            }
        }

        toggleThemeMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || isUpdatingControls) return@addOnButtonCheckedListener
            val chosen = when (checkedId) {
                R.id.btnThemeLight -> THEME_LIGHT
                R.id.btnThemeDark -> THEME_DARK
                else -> THEME_SYSTEM
            }
            if (chosen != themeMode) {
                themeMode = chosen
                prefs.edit()
                    .putInt("theme_mode", themeMode)
                    .putInt(KEY_ACTIVE_TAB, bottomNav.selectedItemId)
                    .apply()
                RtcVpnService.logEvent("[ui] tema cambiado -> $themeMode")
                applyNightMode(themeMode)
            }
        }

        chipGroupLogFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: R.id.chipLogAll
            currentFilter = when (id) {
                R.id.chipLogVpn -> LogFilter.VPN
                R.id.chipLogRtc -> LogFilter.RTC
                R.id.chipLogXmpp -> LogFilter.XMPP
                R.id.chipLogNet -> LogFilter.NET
                R.id.chipLogErr -> LogFilter.ERR
                else -> LogFilter.ALL
            }
            renderLogs(scrollToBottom = true)
        }

        btnCopyLogs.setOnClickListener {
            val filtered = getFilteredLogs()
            if (filtered.isEmpty()) {
                Toast.makeText(this, "No hay logs para copiar", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val safeText = RtcVpnService.maskSensitiveForExport(filtered.joinToString("\n"))
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ToDus VPN logs", safeText))
            RtcVpnService.logEvent("[ui] logs copiados (${filtered.size} líneas, filtro=$currentFilter)")
            Toast.makeText(this, "Logs copiados (tokens enmascarados)", Toast.LENGTH_SHORT).show()
        }

        btnShareLogs.setOnClickListener {
            val filtered = getFilteredLogs()
            if (filtered.isEmpty()) {
                Toast.makeText(this, "No hay logs para enviar", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val safeText = RtcVpnService.maskSensitiveForExport(filtered.joinToString("\n"))
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "ToDus VPN - Registro")
                putExtra(Intent.EXTRA_TEXT, safeText)
            }
            RtcVpnService.logEvent("[ui] compartiendo logs (${filtered.size} líneas, filtro=$currentFilter)")
            startActivity(Intent.createChooser(sendIntent, "Compartir logs"))
        }

        inputLogsSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentLogQuery = s?.toString().orEmpty().trim()
                scrollLogs.removeCallbacks(logFilterRunnable)
                scrollLogs.postDelayed(logFilterRunnable, 100L)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnToggleAutoScroll.setOnClickListener {
            autoScrollLogs = !autoScrollLogs
            updateAutoScrollButton()
            if (autoScrollLogs) {
                scheduleScrollLogsToBottom()
            }
        }

        btnClearLogs.setOnClickListener {
            val count = RtcVpnService.getLogCount()
            if (count == 0) {
                Toast.makeText(this, "No hay logs para limpiar", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AlertDialog.Builder(this)
                .setTitle("Limpiar logs")
                .setMessage("Se borrarán las $count líneas actuales del registro.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Limpiar") { _, _ ->
                    RtcVpnService.clearLogs()
                    clearErrorBadge()
                    renderLogs(scrollToBottom = false)
                }
                .show()
        }
    }

    private fun showTab(tabId: Int) {
        tabVpn.visibility = if (tabId == R.id.nav_vpn) View.VISIBLE else View.GONE
        tabApps.visibility = if (tabId == R.id.nav_apps) View.VISIBLE else View.GONE
        tabSettings.visibility = if (tabId == R.id.nav_settings) View.VISIBLE else View.GONE
        tabLogs.visibility = if (tabId == R.id.nav_logs) View.VISIBLE else View.GONE
        if (tabId == R.id.nav_logs) {
            clearErrorBadge()
        }
    }

    private fun loadSavedFields() {
        isUpdatingControls = true
        try {
            inputClientPhone.setText(prefs.getString("client_phone", ""))
            inputClientSecret.setText(
                prefs.getString("client_secret", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
            )
            inputSocksPort.setText(prefs.getInt("socks_port", 1080).toString())

            selectedMode = prefs.getString("mode", RtcVpnService.MODE_VPN)
                .orEmpty()
                .ifBlank { RtcVpnService.MODE_VPN }
            toggleModeQuick.check(
                if (selectedMode == RtcVpnService.MODE_SOCKS5) R.id.btnModeSocks else R.id.btnModeVpn
            )

            switchAutoReconnect.isChecked = prefs.getBoolean("auto_reconnect", true)
            switchVerifyTls.isChecked = prefs.getBoolean("verify_tls", false)
            excludedPackages = prefs.getStringSet("excluded_apps", emptySet())
                ?.toMutableSet()
                ?: mutableSetOf()

            toggleThemeMode.check(
                when (themeMode) {
                    THEME_LIGHT -> R.id.btnThemeLight
                    THEME_DARK -> R.id.btnThemeDark
                    else -> R.id.btnThemeAuto
                }
            )

            loadProfiles()
            renderProfiles()
            updateExcludedButtonLabel()
            updateAccountSummary()
            updateModeNote()
            updateAutoScrollButton()
            updateAppVersionLabel()
            refreshBatteryButton()
            refreshNotificationButton()
        } finally {
            isUpdatingControls = false
        }
    }

    private fun saveFields() {
        val port = inputSocksPort.text?.toString()?.toIntOrNull() ?: 1080
        val active = getActiveProfile()
        prefs.edit()
            .putString("client_phone", inputClientPhone.text?.toString().orEmpty().trim())
            .putString("client_secret", inputClientSecret.text?.toString().orEmpty().trim())
            .putString("server_phone", active?.serverPhone ?: "53XXXXXXXX")
            .putInt("socks_port", port)
            .putString("mode", selectedMode)
            .putBoolean("auto_reconnect", switchAutoReconnect.isChecked)
            .putBoolean("verify_tls", switchVerifyTls.isChecked)
            .putStringSet("excluded_apps", excludedPackages.toSet())
            .apply()
        saveProfiles()
    }

    private fun loadProfiles() {
        val raw = prefs.getString(KEY_PROFILES_JSON, null)
        val parsed = mutableListOf<ServerProfile>()
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                    val alias = obj.optString("alias").ifBlank { "Servidor ${i + 1}" }
                    val phone = obj.optString("serverPhone").trim()
                    if (phone.isNotBlank()) {
                        parsed.add(ServerProfile(id, alias, phone))
                    }
                }
            } catch (e: Exception) {
                RtcVpnService.logEvent("[ui] aviso: JSON de perfiles inválido, reconstruyendo (${e.message})")
            }
        }
        if (parsed.isEmpty()) {
            val legacyPhone = prefs.getString("server_phone", "53XXXXXXXX").orEmpty().trim()
                .ifBlank { "53XXXXXXXX" }
            parsed.add(ServerProfile(UUID.randomUUID().toString(), "Principal", legacyPhone))
        }
        profiles = parsed
        val savedActiveId = prefs.getString(KEY_ACTIVE_PROFILE_ID, "").orEmpty()
        activeProfileId = profiles.firstOrNull { it.id == savedActiveId }?.id ?: profiles.first().id
        saveProfiles()
    }

    private fun saveProfiles() {
        val arr = JSONArray()
        for (p in profiles) {
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("alias", p.alias)
                    .put("serverPhone", p.serverPhone)
            )
        }
        val active = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()
        prefs.edit()
            .putString(KEY_PROFILES_JSON, arr.toString())
            .putString(KEY_ACTIVE_PROFILE_ID, active?.id.orEmpty())
            .putString("server_phone", active?.serverPhone ?: "53XXXXXXXX")
            .apply()
    }

    private fun getActiveProfile(): ServerProfile? =
        profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()

    private fun renderProfiles() {
        val active = getActiveProfile()
        btnActiveProfile.text = if (active != null) {
            "${active.alias} · ${active.serverPhone}"
        } else {
            "Servidor: --"
        }

        containerProfiles.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val activeColor = ContextCompat.getColor(this, R.color.brand_teal)
        val inactiveColor = ContextCompat.getColor(this, R.color.state_disconnected)

        for ((index, profile) in profiles.withIndex()) {
            val row = inflater.inflate(R.layout.item_profile, containerProfiles, false)
            if (index > 0) {
                val lp = row.layoutParams as LinearLayout.LayoutParams
                lp.topMargin = (8 * resources.displayMetrics.density).toInt()
                row.layoutParams = lp
            }
            val dot = row.findViewById<View>(R.id.viewProfileDot)
            val txtAlias = row.findViewById<TextView>(R.id.txtProfileAlias)
            val txtPhone = row.findViewById<TextView>(R.id.txtProfilePhone)
            val btnEdit = row.findViewById<MaterialButton>(R.id.btnProfileEdit)
            val btnDelete = row.findViewById<MaterialButton>(R.id.btnProfileDelete)

            val isActive = profile.id == activeProfileId
            ViewCompat.setBackgroundTintList(
                dot,
                ColorStateList.valueOf(if (isActive) activeColor else inactiveColor),
            )
            txtAlias.text = if (isActive) "${profile.alias} (activo)" else profile.alias
            txtPhone.text = profile.serverPhone

            row.setOnClickListener {
                activeProfileId = profile.id
                saveProfiles()
                renderProfiles()
                RtcVpnService.logEvent("[ui] perfil activo -> '${profile.alias}' (${RtcVpnService.maskPhone(profile.serverPhone)})")
                if (isVpnActive(RtcVpnService.currentState)) {
                    Toast.makeText(
                        this,
                        "Perfil seleccionado. Reconecta para usar ${profile.alias}.",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }

            btnEdit.setOnClickListener {
                showProfileEditDialog(existing = profile)
            }

            btnDelete.isEnabled = profiles.size > 1
            btnDelete.alpha = if (profiles.size > 1) 1f else 0.4f
            btnDelete.setOnClickListener {
                if (profiles.size <= 1) return@setOnClickListener
                profiles.removeAll { it.id == profile.id }
                if (activeProfileId == profile.id) {
                    activeProfileId = profiles.first().id
                }
                saveProfiles()
                renderProfiles()
                RtcVpnService.logEvent("[ui] perfil eliminado -> '${profile.alias}'")
            }

            containerProfiles.addView(row)
        }
    }

    private fun showQuickProfilePicker() {
        val labels = profiles.map { "${it.alias} (${it.serverPhone})" }.toTypedArray()
        val currentIdx = profiles.indexOfFirst { it.id == activeProfileId }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Elegir servidor del socio")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val chosen = profiles[which]
                activeProfileId = chosen.id
                saveProfiles()
                renderProfiles()
                dialog.dismiss()
                RtcVpnService.logEvent("[ui] perfil rápido -> '${chosen.alias}' (${RtcVpnService.maskPhone(chosen.serverPhone)})")
                if (isVpnActive(RtcVpnService.currentState)) {
                    Toast.makeText(
                        this,
                        "Perfil activo: ${chosen.alias}. Reconecta para aplicar.",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            .setNeutralButton("Administrar") { _, _ ->
                bottomNav.selectedItemId = R.id.nav_settings
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun showProfileEditDialog(existing: ServerProfile?) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_profile_edit, null)
        val inputAlias = view.findViewById<TextInputEditText>(R.id.inputProfileAlias)
        val inputPhone = view.findViewById<TextInputEditText>(R.id.inputProfilePhone)
        if (existing != null) {
            inputAlias.setText(existing.alias)
            inputPhone.setText(existing.serverPhone)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Nuevo perfil" else "Editar perfil")
            .setView(view)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val alias = inputAlias.text?.toString().orEmpty().trim()
                val phone = inputPhone.text?.toString().orEmpty().trim()
                if (alias.isBlank()) {
                    inputAlias.error = "Escribe un alias"
                    return@setOnClickListener
                }
                if (!PHONE_REGEX.matches(phone)) {
                    inputPhone.error = "10 dígitos empezando con 53"
                    return@setOnClickListener
                }
                if (existing == null) {
                    val created = ServerProfile(UUID.randomUUID().toString(), alias, phone)
                    profiles.add(created)
                    activeProfileId = created.id
                } else {
                    val idx = profiles.indexOfFirst { it.id == existing.id }
                    if (idx >= 0) {
                        profiles[idx] = existing.copy(alias = alias, serverPhone = phone)
                    }
                }
                saveProfiles()
                renderProfiles()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun prepareAndStart() {
        val clientPhone = inputClientPhone.text?.toString().orEmpty().trim()
        val clientSecret = inputClientSecret.text?.toString().orEmpty().trim()
        val serverPhone = getActiveProfile()?.serverPhone.orEmpty().trim()
        val port = inputSocksPort.text?.toString()?.toIntOrNull() ?: -1

        if (!PHONE_REGEX.matches(clientPhone)) {
            bottomNav.selectedItemId = R.id.nav_settings
            setAccountExpanded(true, animate = true)
            inputClientPhone.requestFocus()
            Toast.makeText(this, "Tu número debe tener 10 dígitos empezando con 53", Toast.LENGTH_SHORT).show()
            return
        }
        if (clientSecret.isBlank()) {
            bottomNav.selectedItemId = R.id.nav_settings
            setAccountExpanded(true, animate = true)
            inputClientSecret.requestFocus()
            Toast.makeText(this, "Introduce tu secreto de autenticación", Toast.LENGTH_SHORT).show()
            return
        }
        if (!PHONE_REGEX.matches(serverPhone)) {
            bottomNav.selectedItemId = R.id.nav_settings
            Toast.makeText(this, "Configura un número válido del socio (53XXXXXXXX)", Toast.LENGTH_SHORT).show()
            return
        }
        if (port !in 1024..65535) {
            bottomNav.selectedItemId = R.id.nav_settings
            setAccountExpanded(true, animate = true)
            inputSocksPort.requestFocus()
            Toast.makeText(this, "Puerto SOCKS5 inválido (1024-65535)", Toast.LENGTH_SHORT).show()
            return
        }

        saveFields()
        updateModeNote()

        if (selectedMode == RtcVpnService.MODE_VPN) {
            val prep = VpnService.prepare(this)
            if (prep != null) {
                RtcVpnService.logEvent("[ui] solicitando permiso VPN del sistema")
                vpnPermissionLauncher.launch(prep)
                return
            }
        }
        startServiceWithInputs()
    }

    private fun startServiceWithInputs() {
        val serverPhone = getActiveProfile()?.serverPhone.orEmpty().trim()
        val port = inputSocksPort.text?.toString()?.toIntOrNull() ?: 1080
        val intent = Intent(this, RtcVpnService::class.java).apply {
            action = RtcVpnService.ACTION_START
            putExtra(RtcVpnService.EXTRA_CLIENT_PHONE, inputClientPhone.text?.toString().orEmpty().trim())
            putExtra(RtcVpnService.EXTRA_CLIENT_SECRET, inputClientSecret.text?.toString().orEmpty().trim())
            putExtra(RtcVpnService.EXTRA_SERVER_PHONE, serverPhone)
            putExtra(RtcVpnService.EXTRA_CLIENT_SUFFIX, "_Android")
            putExtra(RtcVpnService.EXTRA_SERVER_SUFFIX, "_Server")
            putExtra(RtcVpnService.EXTRA_VERIFY_TLS, switchVerifyTls.isChecked)
            putExtra(RtcVpnService.EXTRA_SOCKS_PORT, port)
            putExtra(RtcVpnService.EXTRA_MODE, selectedMode)
            putExtra(RtcVpnService.EXTRA_AUTO_RECONNECT, switchAutoReconnect.isChecked)
            putStringArrayListExtra(RtcVpnService.EXTRA_EXCLUDED_APPS, ArrayList(excludedPackages))
        }
        RtcVpnService.logEvent("[ui] botón Conectar -> modo=$selectedMode port=$port excluidas=${excludedPackages.size}")
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopVpnService() {
        RtcVpnService.logEvent("[ui] botón Desconectar")
        val intent = Intent(this, RtcVpnService::class.java).apply {
            action = RtcVpnService.ACTION_STOP
        }
        startService(intent)
    }

    private fun refreshBatteryButton() {
        val pm = getSystemService(PowerManager::class.java)
        val ignoring = pm?.isIgnoringBatteryOptimizations(packageName) == true
        if (ignoring) {
            btnBatteryOpt.text = "Ahorro de batería: desactivado (óptimo)"
            btnBatteryOpt.setTextColor(ContextCompat.getColor(this, R.color.brand_teal))
        } else {
            btnBatteryOpt.text = "Desactivar ahorro de batería"
            btnBatteryOpt.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        }
    }

    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm?.isIgnoringBatteryOptimizations(packageName) == true) {
            Toast.makeText(this, "La app ya está excluida del ahorro de batería", Toast.LENGTH_SHORT).show()
            return
        }
        RtcVpnService.logEvent("[ui] abriendo solicitud de exclusión de ahorro de batería")
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e: Exception) {
                RtcVpnService.logEvent("[ui] aviso: no se pudo abrir ajuste de batería (${e.message})")
                Toast.makeText(this, "No se pudo abrir el ajuste de batería", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun registerUiNetworkMonitor() {
        unregisterUiNetworkMonitor()
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        refreshPhysicalNetworkBadge(cm)
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread {
                    if (isStarted && !isFinishing && !isDestroyed) refreshPhysicalNetworkBadge(cm)
                }
            }
            override fun onLost(network: Network) {
                runOnUiThread {
                    if (isStarted && !isFinishing && !isDestroyed) refreshPhysicalNetworkBadge(cm)
                }
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                runOnUiThread {
                    if (isStarted && !isFinishing && !isDestroyed) refreshPhysicalNetworkBadge(cm)
                }
            }
        }
        try {
            cm.registerNetworkCallback(request, cb)
            uiNetCallback = cb
        } catch (_: Exception) {
            refreshPhysicalNetworkBadge(cm)
        }
    }

    private fun unregisterUiNetworkMonitor() {
        val cb = uiNetCallback ?: return
        uiNetCallback = null
        try {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
            // Ya liberado
        }
    }

    private fun refreshPhysicalNetworkBadge(cm: ConnectivityManager) {
        var hasWifi = false
        var hasCell = false
        var hasOther = false
        @Suppress("DEPRECATION")
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> hasWifi = true
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> hasCell = true
                else -> hasOther = true
            }
        }
        val (label, iconRes, tintRes) = when {
            hasWifi -> Triple("Wi-Fi", R.drawable.ic_wifi, R.color.brand_teal)
            hasCell -> Triple("Datos", R.drawable.ic_cell, R.color.state_connecting)
            hasOther -> Triple("Red", R.drawable.ic_wifi, R.color.brand_teal)
            else -> Triple("Sin red", R.drawable.ic_offline, R.color.state_error)
        }
        txtNetworkLabel.text = label
        imgNetworkIcon.setImageResource(iconRes)
        val tint = ContextCompat.getColor(this, tintRes)
        imgNetworkIcon.imageTintList = ColorStateList.valueOf(tint)
        txtNetworkLabel.setTextColor(tint)
    }

    private fun startPulseAnimation(color: Int) {
        ViewCompat.setBackgroundTintList(viewPulseRing, ColorStateList.valueOf(color))
        if (pulseAnimator?.isRunning == true) return
        val sx = ObjectAnimator.ofFloat(viewPulseRing, View.SCALE_X, 0.92f, 1.24f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
        }
        val sy = ObjectAnimator.ofFloat(viewPulseRing, View.SCALE_Y, 0.92f, 1.24f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
        }
        val alpha = ObjectAnimator.ofFloat(viewPulseRing, View.ALPHA, 0.72f, 0f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
        }
        pulseAnimator = AnimatorSet().apply {
            playTogether(sx, sy, alpha)
            duration = 1200L
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun stopPulseAnimation() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        viewPulseRing.alpha = 0f
        viewPulseRing.scaleX = 1f
        viewPulseRing.scaleY = 1f
    }

    private fun performTapHaptic(view: View) {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(code)
    }

    private fun performStateHaptic(state: RtcVpnEngine.State) {
        if (state == lastHapticState) return
        lastHapticState = state
        val code = when (state) {
            RtcVpnEngine.State.CONNECTED -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
            RtcVpnEngine.State.ERROR -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.REJECT
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
            RtcVpnEngine.State.DISCONNECTED -> HapticFeedbackConstants.VIRTUAL_KEY
            else -> return
        }
        btnConnectCircle.performHapticFeedback(code)
    }

    private class AppRowViewHolder(view: View) {
        val icon: ImageView = view.findViewById(R.id.imgAppIcon)
        val name: TextView = view.findViewById(R.id.txtAppName)
        val pkg: TextView = view.findViewById(R.id.txtAppPackage)
        val state: TextView = view.findViewById(R.id.txtAppState)
        val toggle: SwitchMaterial = view.findViewById(R.id.switchAppVpn)
    }

    private fun setupAppsList() {
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filteredApps.size
            override fun getItem(position: Int): AppEntry = filteredApps[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row: View
                val holder: AppRowViewHolder
                if (convertView == null) {
                    row = LayoutInflater.from(parent.context)
                        .inflate(R.layout.item_excluded_app, parent, false)
                    holder = AppRowViewHolder(row)
                    row.tag = holder
                } else {
                    row = convertView
                    holder = row.tag as AppRowViewHolder
                }
                val entry = filteredApps[position]
                val isExcluded = excludedPackages.contains(entry.packageName)
                holder.icon.setImageDrawable(entry.icon)
                holder.name.text = entry.label
                holder.pkg.text = entry.packageName
                holder.state.text = if (isExcluded) "Directo (sin VPN)" else "Usa VPN"
                holder.state.setTextColor(if (isExcluded) colorTextMuted else colorBrandTeal)
                holder.toggle.isChecked = !isExcluded
                return row
            }
        }
        appsAdapter = adapter
        listApps.adapter = adapter
        listApps.setOnItemClickListener { _, view, position, _ ->
            val entry = filteredApps.getOrNull(position) ?: return@setOnItemClickListener
            val isNowExcluded = excludedPackages.add(entry.packageName)
            if (!isNowExcluded) {
                excludedPackages.remove(entry.packageName)
            }
            performTapHaptic(view)
            persistExcludedApps()
            if (currentAppFilter == AppFilter.ALL) {
                val holder = view.tag as? AppRowViewHolder
                if (holder != null) {
                    holder.state.text = if (isNowExcluded) "Directo (sin VPN)" else "Usa VPN"
                    holder.state.setTextColor(if (isNowExcluded) colorTextMuted else colorBrandTeal)
                    holder.toggle.isChecked = !isNowExcluded
                }
                val excludedCount = allApps.count { excludedPackages.contains(it.packageName) }
                val allowedCount = allApps.size - excludedCount
                txtAppsSummary.text = "$allowedCount con VPN · $excludedCount excluidas"
            } else {
                applyAppsFilter(resort = true)
            }
            if (isVpnActive(RtcVpnService.currentState)) {
                Toast.makeText(this, "Guardado. Reconecta para aplicar al túnel.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun ensureAppsLoaded() {
        if (appsLoaded) {
            applyAppsFilter(resort = true)
            return
        }
        if (appsLoading) return
        appsLoading = true
        progressAppsLoading.visibility = View.VISIBLE
        txtAppsEmpty.visibility = View.GONE
        listApps.visibility = View.GONE
        txtAppsSummary.text = "Cargando apps…"

        thread(start = true, isDaemon = true, name = "load-launchable-apps") {
            val loaded = loadLaunchableApps()
            runOnUiThread {
                appsLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = loaded
                appsLoaded = true
                progressAppsLoading.visibility = View.GONE
                applyAppsFilter(resort = true)
                RtcVpnService.logEvent("[ui] lista de apps cargada (total=${loaded.size}, excluidas=${excludedPackages.size})")
            }
        }
    }

    private fun applyAppsFilter(resort: Boolean) {
        if (!appsLoaded) return
        val excludedCount = allApps.count { excludedPackages.contains(it.packageName) }
        val allowedCount = allApps.size - excludedCount
        txtAppsSummary.text = "$allowedCount con VPN · $excludedCount excluidas"

        if (resort) {
            val q = currentAppQuery.trim().lowercase(Locale.ROOT)
            val pinExcluded = excludedCount <= allowedCount
            filteredApps = allApps
                .filter { entry ->
                    val matchesQuery = q.isEmpty() ||
                        entry.labelLower.contains(q) ||
                        entry.packageLower.contains(q)
                    if (!matchesQuery) return@filter false
                    val isExcluded = excludedPackages.contains(entry.packageName)
                    when (currentAppFilter) {
                        AppFilter.ALL -> true
                        AppFilter.VPN_ON -> !isExcluded
                        AppFilter.EXCLUDED -> isExcluded
                    }
                }
                .sortedWith(
                    compareBy<AppEntry>(
                        { entry ->
                            val isExcluded = excludedPackages.contains(entry.packageName)
                            val pinned = if (pinExcluded) isExcluded else !isExcluded
                            if (pinned) 0 else 1
                        },
                        { it.labelLower },
                    )
                )
        }

        val hasItems = filteredApps.isNotEmpty()
        listApps.visibility = if (hasItems) View.VISIBLE else View.GONE
        txtAppsEmpty.visibility = if (hasItems) View.GONE else View.VISIBLE
        if (!hasItems) {
            txtAppsEmpty.text = if (currentAppQuery.isNotBlank()) {
                "No se encontraron apps para \"$currentAppQuery\"."
            } else {
                when (currentAppFilter) {
                    AppFilter.VPN_ON -> "No hay apps usando la VPN ahora mismo."
                    AppFilter.EXCLUDED -> "No hay apps excluidas. Todas usan la VPN."
                    AppFilter.ALL -> "No se encontraron apps instaladas."
                }
            }
        }
        appsAdapter?.notifyDataSetChanged()
    }

    private fun applyBulkAppSelection(allow: Boolean) {
        if (!appsLoaded) {
            Toast.makeText(this, "Espera a que cargue la lista de apps", Toast.LENGTH_SHORT).show()
            return
        }
        val q = currentAppQuery.trim().lowercase(Locale.ROOT)
        val scope = if (q.isEmpty()) {
            allApps
        } else {
            allApps.filter {
                it.labelLower.contains(q) || it.packageLower.contains(q)
            }
        }
        if (scope.isEmpty()) {
            Toast.makeText(this, "No hay apps para actualizar", Toast.LENGTH_SHORT).show()
            return
        }
        val previousExcluded = excludedPackages.toSet()
        var changed = 0
        for (entry in scope) {
            if (allow) {
                if (excludedPackages.remove(entry.packageName)) changed++
            } else {
                if (excludedPackages.add(entry.packageName)) changed++
            }
        }
        persistExcludedApps()
        applyAppsFilter(resort = true)
        val actionLabel = if (allow) "permitidas" else "excluidas"
        val scopeLabel = if (q.isEmpty()) "total=${scope.size}" else "busqueda=${scope.size}"
        RtcVpnService.logEvent("[ui] apps $actionLabel en bloque (cambios=$changed, $scopeLabel)")
        val reconnectHint = if (isVpnActive(RtcVpnService.currentState)) " Reconecta para aplicar." else ""
        if (!allow && changed > 0) {
            Snackbar.make(tabApps, "$changed app(s) excluidas.$reconnectHint", Snackbar.LENGTH_LONG)
                .setAnchorView(bottomNav)
                .setAction("Deshacer") {
                    excludedPackages = previousExcluded.toMutableSet()
                    persistExcludedApps()
                    applyAppsFilter(resort = true)
                    RtcVpnService.logEvent("[ui] apps quitar todas deshecho (excluidas=${excludedPackages.size})")
                }
                .show()
        } else {
            val message = if (changed == 0) {
                "Sin cambios en las apps seleccionadas."
            } else {
                "$changed app(s) $actionLabel.$reconnectHint"
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun persistExcludedApps() {
        prefs.edit().putStringSet("excluded_apps", excludedPackages.toSet()).apply()
        updateExcludedButtonLabel()
    }

    private fun setAccountExpanded(expanded: Boolean, animate: Boolean) {
        isAccountExpanded = expanded
        contentAccountFields.visibility = if (expanded) View.VISIBLE else View.GONE
        txtAccountSummary.visibility = if (expanded) View.GONE else View.VISIBLE
        val targetRotation = if (expanded) 180f else 0f
        if (animate) {
            imgAccountChevron.animate().rotation(targetRotation).setDuration(180L).start()
        } else {
            imgAccountChevron.rotation = targetRotation
        }
    }

    private fun updateAccountSummary() {
        val phone = inputClientPhone.text?.toString().orEmpty().trim()
        val port = inputSocksPort.text?.toString()?.toIntOrNull() ?: 1080
        val masked = if (phone.isBlank()) "Sin configurar" else RtcVpnService.maskPhone(phone)
        txtAccountSummary.text = "$masked · SOCKS5 $port"
    }

    private fun loadLaunchableApps(): List<AppEntry> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return resolves
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg }
                val icon = info.loadIcon(pm)
                AppEntry(
                    label = label,
                    packageName = pkg,
                    icon = icon,
                    labelLower = label.lowercase(Locale.ROOT),
                    packageLower = pkg.lowercase(Locale.ROOT),
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.labelLower }
    }

    private fun applyNightMode(mode: Int) {
        val target = when (mode) {
            THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != target) {
            AppCompatDelegate.setDefaultNightMode(target)
        }
    }

    private fun syncSystemBarIcons() {
        val isDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val ctrl = WindowInsetsControllerCompat(window, window.decorView)
        ctrl.isAppearanceLightStatusBars = !isDark
        ctrl.isAppearanceLightNavigationBars = !isDark
    }

    private fun updateExcludedButtonLabel() {
        btnExcludedApps.text = "Administrar apps (${excludedPackages.size} excluidas)"
    }

    private fun updateModeNote() {
        val port = inputSocksPort.text?.toString()?.toIntOrNull() ?: 1080
        txtTcpNote.text = if (selectedMode == RtcVpnService.MODE_SOCKS5) {
            "SOCKS5 127.0.0.1:$port · solo TCP (toca para copiar)"
        } else {
            "Túnel WebRTC · solo TCP"
        }
    }

    private fun updateAutoScrollButton() {
        btnToggleAutoScroll.text = if (autoScrollLogs) "Auto" else "Pausa"
        val colorRes = if (autoScrollLogs) R.color.brand_teal else R.color.text_muted
        btnToggleAutoScroll.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    private fun updateAppVersionLabel() {
        try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0)
            }
            val code = info.longVersionCode
            val name = info.versionName.orEmpty().ifBlank { "1.0.0" }
            txtAppVersion.text = "ToDus VPN Cliente · v$name ($code)"
        } catch (e: Exception) {
            RtcVpnService.logEvent("[ui] aviso: no se pudo leer versión de la app (${e.message})")
            txtAppVersion.text = "ToDus VPN Cliente"
        }
    }

    private fun refreshNotificationButton() {
        val enabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
        if (enabled) {
            btnNotifPerm.text = "Notificaciones: activadas"
            btnNotifPerm.setTextColor(ContextCompat.getColor(this, R.color.brand_teal))
        } else {
            btnNotifPerm.text = "Activar notificaciones"
            btnNotifPerm.setTextColor(ContextCompat.getColor(this, R.color.state_connecting))
        }
    }

    private fun openNotificationSettings() {
        if (NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            Toast.makeText(this, "Las notificaciones ya están activadas", Toast.LENGTH_SHORT).show()
            return
        }
        RtcVpnService.logEvent("[ui] abriendo ajustes de notificaciones")
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        } catch (e: Exception) {
            RtcVpnService.logEvent("[ui] aviso: no se pudo abrir notificaciones (${e.message})")
            Toast.makeText(this, "No se pudo abrir el ajuste de notificaciones", Toast.LENGTH_SHORT).show()
        }
    }

    private fun clearErrorBadge() {
        unreadErrorCount = 0
        bottomNav.removeBadge(R.id.nav_logs)
    }

    private fun incrementErrorBadge() {
        unreadErrorCount++
        val badge = bottomNav.getOrCreateBadge(R.id.nav_logs)
        badge.backgroundColor = colorStateError
        badge.badgeTextColor = colorWhite
        badge.number = unreadErrorCount.coerceAtMost(99)
    }

    private fun scheduleScrollLogsToBottom() {
        if (!autoScrollLogs || scrollPending || tabLogs.visibility != View.VISIBLE) return
        scrollPending = true
        scrollLogs.post(scrollBottomRunnable)
    }

    private fun isVpnActive(state: RtcVpnEngine.State): Boolean =
        state == RtcVpnEngine.State.CONNECTED ||
            state == RtcVpnEngine.State.CONNECTING ||
            state == RtcVpnEngine.State.RECONNECTING

    private fun matchesLogFilter(line: String, filter: LogFilter): Boolean {
        if (filter == LogFilter.ALL) return true
        val start = if (line.length > 13 && line[2] == ':' && line[5] == ':' && line[8] == '.' && line[12] == ' ') 13 else 0
        val body = if (start > 0) line.substring(start) else line
        return when (filter) {
            LogFilter.ALL -> true
            LogFilter.VPN -> body.startsWith("[vpn]", true) || body.startsWith("[socks5]", true) ||
                body.startsWith("[tile]", true) || body.startsWith("[ui]", true)
            LogFilter.RTC -> body.startsWith("[rtc]", true) || body.startsWith("[pc]", true) ||
                body.startsWith("[dc]", true) || body.startsWith("[turn]", true) || body.startsWith("[sig]", true)
            LogFilter.XMPP -> body.startsWith("[xmpp]", true) || body.startsWith("[auth]", true)
            LogFilter.NET -> body.startsWith("[net]", true)
            LogFilter.ERR -> body.startsWith("[err]", true) || body.contains("error", true) ||
                body.contains("fallo", true) || body.contains("falló", true) || body.contains("inválid", true) ||
                body.contains("timeout", true) || body.contains("rechaz", true) || body.contains("aviso", true)
        }
    }

    private fun matchesLogSearch(line: String): Boolean {
        return currentLogQuery.isEmpty() || line.contains(currentLogQuery, ignoreCase = true)
    }

    private fun getFilteredLogs(): List<String> =
        RtcVpnService.getLogs().filter { matchesLogFilter(it, currentFilter) && matchesLogSearch(it) }

    private fun updateLogCountLabel(filteredCount: Int, totalCount: Int) {
        val filtering = currentFilter != LogFilter.ALL || currentLogQuery.isNotEmpty()
        txtLogCount.text = if (!filtering) {
            "$totalCount líneas"
        } else {
            "$filteredCount / $totalCount líneas"
        }
    }

    private fun renderLogs(scrollToBottom: Boolean) {
        val all = RtcVpnService.getLogs()
        val filtering = currentFilter != LogFilter.ALL || currentLogQuery.isNotEmpty()
        val filtered = if (!filtering) {
            all
        } else {
            all.filter { matchesLogFilter(it, currentFilter) && matchesLogSearch(it) }
        }
        renderedTotalCount = all.size
        renderedFilteredCount = filtered.size
        updateLogCountLabel(renderedFilteredCount, renderedTotalCount)
        txtLogs.text = filtered.joinToString("\n")
        if (scrollToBottom) {
            scheduleScrollLogsToBottom()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onStateChanged(state: RtcVpnEngine.State, text: String) {
        runOnUiThread { updateUi(state, text, emitHaptic = true) }
    }

    override fun onMetricsUpdated(metrics: RtcVpnService.MetricsSnapshot) {
        runOnUiThread { updateMetricsUi(metrics) }
    }

    override fun onLogAppended(line: String) {
        runOnUiThread {
            if (!isStarted || isFinishing || isDestroyed) return@runOnUiThread
            if (tabLogs.visibility == View.VISIBLE) {
                val total = RtcVpnService.getLogCount()
                if (total == renderedTotalCount + 1 && total <= RtcVpnService.MAX_LOG_LINES) {
                    renderedTotalCount = total
                    if (matchesLogFilter(line, currentFilter) && matchesLogSearch(line)) {
                        if (renderedFilteredCount == 0) {
                            txtLogs.text = line
                        } else {
                            txtLogs.append("\n$line")
                        }
                        renderedFilteredCount++
                        scheduleScrollLogsToBottom()
                    }
                    updateLogCountLabel(renderedFilteredCount, renderedTotalCount)
                } else if (!logRefreshPending) {
                    logRefreshPending = true
                    scrollLogs.postDelayed(logRefreshRunnable, 250L)
                }
            } else if (matchesLogFilter(line, LogFilter.ERR)) {
                incrementErrorBadge()
            }
        }
    }

    private fun updateUi(state: RtcVpnEngine.State, text: String, emitHaptic: Boolean) {
        txtStatus.text = text
        val circleColorRes = when (state) {
            RtcVpnEngine.State.CONNECTED -> R.color.state_connected
            RtcVpnEngine.State.CONNECTING, RtcVpnEngine.State.RECONNECTING -> R.color.state_connecting
            RtcVpnEngine.State.ERROR -> R.color.state_error
            RtcVpnEngine.State.DISCONNECTED -> R.color.state_disconnected
        }
        val circleColor = ContextCompat.getColor(this, circleColorRes)
        ViewCompat.setBackgroundTintList(btnConnectCircle, ColorStateList.valueOf(circleColor))

        txtCircleAction.text = when (state) {
            RtcVpnEngine.State.CONNECTED -> "Conectado"
            RtcVpnEngine.State.CONNECTING -> "Conectando"
            RtcVpnEngine.State.RECONNECTING -> "Reintento"
            RtcVpnEngine.State.ERROR -> "Reintentar"
            RtcVpnEngine.State.DISCONNECTED -> "Conectar"
        }

        if (isStarted && (state == RtcVpnEngine.State.CONNECTING || state == RtcVpnEngine.State.RECONNECTING)) {
            startPulseAnimation(circleColor)
        } else {
            stopPulseAnimation()
        }

        if (emitHaptic) {
            performStateHaptic(state)
        }
    }

    private fun updateMetricsUi(m: RtcVpnService.MetricsSnapshot) {
        txtTx.text = RtcVpnService.formatBytes(m.txBytes)
        txtRx.text = RtcVpnService.formatBytes(m.rxBytes)
        txtTxRate.text = RtcVpnService.formatRate(m.txRateBps)
        txtRxRate.text = RtcVpnService.formatRate(m.rxRateBps)
        txtRtt.text = if (m.rttMs >= 0L) "${m.rttMs} ms" else "--"
        txtStreams.text = "${m.activeStreams} TCP"

        if (m.connectedSinceMs > 0L) {
            val elapsedSec = ((SystemClock.elapsedRealtime() - m.connectedSinceMs) / 1000L).coerceAtLeast(0L)
            val h = elapsedSec / 3600L
            val min = (elapsedSec % 3600L) / 60L
            val s = elapsedSec % 60L
            txtTimer.text = String.format(Locale.US, "%02d:%02d:%02d", h, min, s)
        } else {
            txtTimer.text = "00:00:00"
        }
    }

    companion object {
        private const val THEME_SYSTEM = 0
        private const val THEME_LIGHT = 1
        private const val THEME_DARK = 2
        private const val KEY_ACTIVE_TAB = "active_tab_id"
        private const val KEY_ACCOUNT_EXPANDED = "account_card_expanded"
        private const val KEY_PROFILES_JSON = "server_profiles_json"
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
        private val PHONE_REGEX = Regex("^53\\d{8}$")
    }
}
