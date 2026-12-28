package com.todusvpn.client

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.todusvpn.client.vpn.RtcVpnEngine
import com.todusvpn.client.vpn.RtcVpnService
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity(), RtcVpnService.Companion.UiListener {
    private data class AppEntry(
        val label: String,
        val packageName: String,
        val icon: Drawable,
    )

    private lateinit var txtModeBadge: TextView
    private lateinit var btnThemeMode: MaterialButton
    private lateinit var viewStatusDot: View
    private lateinit var txtStatus: TextView
    private lateinit var txtTimer: TextView
    private lateinit var btnToggle: MaterialButton
    private lateinit var txtTx: TextView
    private lateinit var txtRx: TextView
    private lateinit var txtRtt: TextView
    private lateinit var txtStreams: TextView

    private lateinit var headerConfig: LinearLayout
    private lateinit var txtConfigSummary: TextView
    private lateinit var txtConfigToggle: TextView
    private lateinit var contentConfig: LinearLayout
    private lateinit var inputClientPhone: EditText
    private lateinit var inputClientSecret: EditText
    private lateinit var inputServerPhone: EditText
    private lateinit var inputSocksPort: EditText
    private lateinit var radioVpn: RadioButton
    private lateinit var radioSocks5: RadioButton
    private lateinit var switchAutoReconnect: SwitchMaterial
    private lateinit var switchVerifyTls: SwitchMaterial
    private lateinit var btnExcludedApps: MaterialButton

    private lateinit var headerLogs: LinearLayout
    private lateinit var txtLastLog: TextView
    private lateinit var txtLogsToggle: TextView
    private lateinit var contentLogs: LinearLayout
    private lateinit var btnCopyLogs: MaterialButton
    private lateinit var btnClearLogs: MaterialButton
    private lateinit var txtLogs: TextView
    private lateinit var scrollLogs: ScrollView

    private val prefs by lazy { getSharedPreferences("todus_vpn_prefs", MODE_PRIVATE) }
    private var excludedPackages: MutableSet<String> = mutableSetOf()
    private var configExpanded = true
    private var logsExpanded = false
    private var themeMode = THEME_SYSTEM

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                startServiceWithInputs()
            } else {
                Toast.makeText(this, "Se necesita permiso VPN para activar tun0", Toast.LENGTH_SHORT).show()
            }
        }

    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Continuar aunque el usuario niegue la notificación
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        themeMode = prefs.getInt("theme_mode", THEME_SYSTEM)
        applyNightMode(themeMode)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        syncSystemBarIcons()

        bindViews()
        loadSavedFields()
        setupListeners()
        requestNotificationPermissionIfNeeded()
    }

    private fun bindViews() {
        txtModeBadge = findViewById(R.id.txtModeBadge)
        btnThemeMode = findViewById(R.id.btnThemeMode)
        viewStatusDot = findViewById(R.id.viewStatusDot)
        txtStatus = findViewById(R.id.txtStatus)
        txtTimer = findViewById(R.id.txtTimer)
        btnToggle = findViewById(R.id.btnToggle)
        txtTx = findViewById(R.id.txtTx)
        txtRx = findViewById(R.id.txtRx)
        txtRtt = findViewById(R.id.txtRtt)
        txtStreams = findViewById(R.id.txtStreams)

        headerConfig = findViewById(R.id.headerConfig)
        txtConfigSummary = findViewById(R.id.txtConfigSummary)
        txtConfigToggle = findViewById(R.id.txtConfigToggle)
        contentConfig = findViewById(R.id.contentConfig)
        inputClientPhone = findViewById(R.id.inputClientPhone)
        inputClientSecret = findViewById(R.id.inputClientSecret)
        inputServerPhone = findViewById(R.id.inputServerPhone)
        inputSocksPort = findViewById(R.id.inputSocksPort)
        radioVpn = findViewById(R.id.radioVpn)
        radioSocks5 = findViewById(R.id.radioSocks5)
        switchAutoReconnect = findViewById(R.id.switchAutoReconnect)
        switchVerifyTls = findViewById(R.id.switchVerifyTls)
        btnExcludedApps = findViewById(R.id.btnExcludedApps)

        headerLogs = findViewById(R.id.headerLogs)
        txtLastLog = findViewById(R.id.txtLastLog)
        txtLogsToggle = findViewById(R.id.txtLogsToggle)
        contentLogs = findViewById(R.id.contentLogs)
        btnCopyLogs = findViewById(R.id.btnCopyLogs)
        btnClearLogs = findViewById(R.id.btnClearLogs)
        txtLogs = findViewById(R.id.txtLogs)
        scrollLogs = findViewById(R.id.scrollLogs)
    }

    private fun setupListeners() {
        btnThemeMode.setOnClickListener {
            themeMode = when (themeMode) {
                THEME_SYSTEM -> THEME_LIGHT
                THEME_LIGHT -> THEME_DARK
                else -> THEME_SYSTEM
            }
            prefs.edit().putInt("theme_mode", themeMode).apply()
            updateThemeButtonLabel()
            applyNightMode(themeMode)
        }

        btnToggle.setOnClickListener {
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

        headerConfig.setOnClickListener {
            configExpanded = !configExpanded
            prefs.edit().putBoolean("config_expanded", configExpanded).apply()
            applyConfigVisibility()
        }

        headerLogs.setOnClickListener {
            logsExpanded = !logsExpanded
            prefs.edit().putBoolean("logs_expanded", logsExpanded).apply()
            applyLogsVisibility()
        }

        radioVpn.setOnCheckedChangeListener { _, _ -> updateModeSummary() }
        radioSocks5.setOnCheckedChangeListener { _, _ -> updateModeSummary() }

        btnExcludedApps.setOnClickListener {
            showExcludedAppsDialog()
        }

        btnCopyLogs.setOnClickListener {
            val text = RtcVpnService.getLogs().joinToString("\n")
            if (text.isBlank()) {
                Toast.makeText(this, "No hay logs para copiar", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ToDus VPN logs", text))
            Toast.makeText(this, "Logs copiados", Toast.LENGTH_SHORT).show()
        }

        btnClearLogs.setOnClickListener {
            RtcVpnService.clearLogs()
            txtLogs.text = ""
            txtLastLog.text = "Sin eventos todavía"
        }
    }

    override fun onStart() {
        super.onStart()
        RtcVpnService.addListener(this)
        updateUi(RtcVpnService.currentState, RtcVpnService.currentStatusText)
        updateMetricsUi(RtcVpnService.currentMetrics)
        val logs = RtcVpnService.getLogs()
        txtLogs.text = logs.joinToString("\n")
        txtLastLog.text = logs.lastOrNull() ?: "Sin eventos todavía"
        if (logsExpanded) {
            scrollLogs.post { scrollLogs.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    override fun onStop() {
        RtcVpnService.removeListener(this)
        super.onStop()
    }

    private fun loadSavedFields() {
        inputClientPhone.setText(prefs.getString("client_phone", ""))
        inputClientSecret.setText(prefs.getString("client_secret", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"))
        inputServerPhone.setText(prefs.getString("server_phone", "53XXXXXXXX"))
        inputSocksPort.setText(prefs.getInt("socks_port", 1080).toString())

        val mode = prefs.getString("mode", RtcVpnService.MODE_VPN)
        if (mode == RtcVpnService.MODE_SOCKS5) {
            radioSocks5.isChecked = true
        } else {
            radioVpn.isChecked = true
        }

        switchAutoReconnect.isChecked = prefs.getBoolean("auto_reconnect", true)
        switchVerifyTls.isChecked = prefs.getBoolean("verify_tls", false)
        excludedPackages = prefs.getStringSet("excluded_apps", emptySet())
            ?.toMutableSet()
            ?: mutableSetOf()

        configExpanded = prefs.getBoolean("config_expanded", true)
        logsExpanded = prefs.getBoolean("logs_expanded", false)

        updateThemeButtonLabel()
        updateExcludedButtonLabel()
        updateModeSummary()
        applyConfigVisibility()
        applyLogsVisibility()
    }

    private fun saveFields() {
        val port = inputSocksPort.text.toString().toIntOrNull() ?: 1080
        prefs.edit()
            .putString("client_phone", inputClientPhone.text.toString().trim())
            .putString("client_secret", inputClientSecret.text.toString().trim())
            .putString("server_phone", inputServerPhone.text.toString().trim())
            .putInt("socks_port", port)
            .putString("mode", if (radioSocks5.isChecked) RtcVpnService.MODE_SOCKS5 else RtcVpnService.MODE_VPN)
            .putBoolean("auto_reconnect", switchAutoReconnect.isChecked)
            .putBoolean("verify_tls", switchVerifyTls.isChecked)
            .putStringSet("excluded_apps", excludedPackages.toSet())
            .apply()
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

    private fun updateThemeButtonLabel() {
        btnThemeMode.text = when (themeMode) {
            THEME_LIGHT -> "Tema: Claro"
            THEME_DARK -> "Tema: Oscuro"
            else -> "Tema: Auto"
        }
    }

    private fun updateExcludedButtonLabel() {
        btnExcludedApps.text = "Apps excluidas (${excludedPackages.size})"
    }

    private fun updateModeSummary() {
        val modeLabel = if (radioSocks5.isChecked) "SOCKS5 local" else "VPN sistema"
        val port = inputSocksPort.text.toString().toIntOrNull() ?: 1080
        txtModeBadge.text = if (radioSocks5.isChecked) {
            "Modo SOCKS5 (127.0.0.1:$port) · solo TCP"
        } else {
            "Modo VPN · solo TCP"
        }
        txtConfigSummary.text = "$modeLabel · ${excludedPackages.size} excluidas"
    }

    private fun applyConfigVisibility() {
        contentConfig.visibility = if (configExpanded) View.VISIBLE else View.GONE
        txtConfigToggle.text = if (configExpanded) "Ocultar" else "Mostrar"
    }

    private fun applyLogsVisibility() {
        contentLogs.visibility = if (logsExpanded) View.VISIBLE else View.GONE
        txtLogsToggle.text = if (logsExpanded) "Ocultar" else "Mostrar"
        if (logsExpanded) {
            scrollLogs.post { scrollLogs.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    private fun prepareAndStart() {
        val clientPhone = inputClientPhone.text.toString().trim()
        val serverPhone = inputServerPhone.text.toString().trim()
        val port = inputSocksPort.text.toString().toIntOrNull() ?: -1

        if (!PHONE_REGEX.matches(clientPhone)) {
            Toast.makeText(this, "Tu número debe tener 10 dígitos empezando con 53", Toast.LENGTH_SHORT).show()
            return
        }
        if (!PHONE_REGEX.matches(serverPhone)) {
            Toast.makeText(this, "El número del socio debe tener 10 dígitos empezando con 53", Toast.LENGTH_SHORT).show()
            return
        }
        if (port !in 1024..65535) {
            Toast.makeText(this, "Puerto SOCKS5 inválido (1024-65535)", Toast.LENGTH_SHORT).show()
            return
        }

        saveFields()
        updateModeSummary()

        if (radioVpn.isChecked) {
            val prep = VpnService.prepare(this)
            if (prep != null) {
                vpnPermissionLauncher.launch(prep)
                return
            }
        }
        startServiceWithInputs()
    }

    private fun startServiceWithInputs() {
        val intent = Intent(this, RtcVpnService::class.java).apply {
            action = RtcVpnService.ACTION_START
            putExtra(RtcVpnService.EXTRA_CLIENT_PHONE, inputClientPhone.text.toString().trim())
            putExtra(RtcVpnService.EXTRA_CLIENT_SECRET, inputClientSecret.text.toString().trim())
            putExtra(RtcVpnService.EXTRA_SERVER_PHONE, inputServerPhone.text.toString().trim())
            putExtra(RtcVpnService.EXTRA_CLIENT_SUFFIX, "_Android")
            putExtra(RtcVpnService.EXTRA_SERVER_SUFFIX, "_Server")
            putExtra(RtcVpnService.EXTRA_VERIFY_TLS, switchVerifyTls.isChecked)
            putExtra(RtcVpnService.EXTRA_SOCKS_PORT, inputSocksPort.text.toString().toIntOrNull() ?: 1080)
            putExtra(
                RtcVpnService.EXTRA_MODE,
                if (radioSocks5.isChecked) RtcVpnService.MODE_SOCKS5 else RtcVpnService.MODE_VPN,
            )
            putExtra(RtcVpnService.EXTRA_AUTO_RECONNECT, switchAutoReconnect.isChecked)
            putStringArrayListExtra(RtcVpnService.EXTRA_EXCLUDED_APPS, ArrayList(excludedPackages))
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopVpnService() {
        val intent = Intent(this, RtcVpnService::class.java).apply {
            action = RtcVpnService.ACTION_STOP
        }
        startService(intent)
    }

    private fun showExcludedAppsDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_excluded_apps, null)
        val inputSearch = view.findViewById<EditText>(R.id.inputSearchApps)
        val txtCount = view.findViewById<TextView>(R.id.txtExcludedCount)
        val progress = view.findViewById<ProgressBar>(R.id.progressLoadingApps)
        val listView = view.findViewById<ListView>(R.id.listExcludedApps)

        val tempSelected = excludedPackages.toMutableSet()
        var allApps: List<AppEntry> = emptyList()
        var filteredApps: List<AppEntry> = emptyList()

        fun refreshCount() {
            txtCount.text = "${tempSelected.size} seleccionada(s) · no pasarán por tun0"
        }

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filteredApps.size
            override fun getItem(position: Int): AppEntry = filteredApps[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView ?: LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_excluded_app, parent, false)
                val entry = filteredApps[position]
                row.findViewById<ImageView>(R.id.imgAppIcon).setImageDrawable(entry.icon)
                row.findViewById<TextView>(R.id.txtAppName).text = entry.label
                row.findViewById<TextView>(R.id.txtAppPackage).text = entry.packageName
                row.findViewById<CheckBox>(R.id.checkAppExcluded).isChecked =
                    tempSelected.contains(entry.packageName)
                return row
            }
        }
        listView.adapter = adapter

        fun applyFilter(query: String) {
            val q = query.trim().lowercase(Locale.ROOT)
            filteredApps = if (q.isEmpty()) {
                allApps
            } else {
                allApps.filter {
                    it.label.lowercase(Locale.ROOT).contains(q) ||
                        it.packageName.lowercase(Locale.ROOT).contains(q)
                }
            }
            adapter.notifyDataSetChanged()
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            val pkg = filteredApps[position].packageName
            if (!tempSelected.add(pkg)) {
                tempSelected.remove(pkg)
            }
            refreshCount()
            adapter.notifyDataSetChanged()
        }

        inputSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle("Apps excluidas del túnel")
            .setView(view)
            .setNeutralButton("Limpiar") { _, _ ->
                excludedPackages.clear()
                prefs.edit().putStringSet("excluded_apps", emptySet()).apply()
                updateExcludedButtonLabel()
                updateModeSummary()
                Toast.makeText(this, "Se limpiaron las apps excluidas", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar") { _, _ ->
                excludedPackages = tempSelected
                prefs.edit().putStringSet("excluded_apps", excludedPackages.toSet()).apply()
                updateExcludedButtonLabel()
                updateModeSummary()
                if (RtcVpnService.currentState == RtcVpnEngine.State.CONNECTED) {
                    Toast.makeText(this, "Guardado. Reconecta para aplicar al túnel.", Toast.LENGTH_SHORT).show()
                }
            }
            .create()

        dialog.show()

        thread(start = true, isDaemon = true, name = "load-launchable-apps") {
            val loaded = loadLaunchableApps()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = loaded
                progress.visibility = View.GONE
                listView.visibility = View.VISIBLE
                refreshCount()
                applyFilter(inputSearch.text?.toString().orEmpty())
            }
        }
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
                AppEntry(label = label, packageName = pkg, icon = icon)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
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
        runOnUiThread { updateUi(state, text) }
    }

    override fun onMetricsUpdated(metrics: RtcVpnService.MetricsSnapshot) {
        runOnUiThread { updateMetricsUi(metrics) }
    }

    override fun onLogAppended(line: String) {
        runOnUiThread {
            txtLastLog.text = line
            txtLogs.append(if (txtLogs.text.isEmpty()) line else "\n$line")
            if (logsExpanded) {
                scrollLogs.post { scrollLogs.fullScroll(ScrollView.FOCUS_DOWN) }
            }
        }
    }

    private fun updateUi(state: RtcVpnEngine.State, text: String) {
        txtStatus.text = text
        val active = state == RtcVpnEngine.State.CONNECTED ||
            state == RtcVpnEngine.State.CONNECTING ||
            state == RtcVpnEngine.State.RECONNECTING
        btnToggle.text = if (active) "Desconectar" else "Conectar"

        val stateColorRes = when (state) {
            RtcVpnEngine.State.CONNECTED -> R.color.state_connected
            RtcVpnEngine.State.CONNECTING, RtcVpnEngine.State.RECONNECTING -> R.color.state_connecting
            RtcVpnEngine.State.ERROR -> R.color.state_error
            RtcVpnEngine.State.DISCONNECTED -> R.color.state_disconnected
        }
        val stateColor = ContextCompat.getColor(this, stateColorRes)
        ViewCompat.setBackgroundTintList(viewStatusDot, ColorStateList.valueOf(stateColor))

        val btnColorRes = when (state) {
            RtcVpnEngine.State.CONNECTED, RtcVpnEngine.State.CONNECTING, RtcVpnEngine.State.RECONNECTING -> R.color.state_error
            RtcVpnEngine.State.ERROR, RtcVpnEngine.State.DISCONNECTED -> R.color.brand_teal
        }
        btnToggle.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, btnColorRes))
    }

    private fun updateMetricsUi(m: RtcVpnService.MetricsSnapshot) {
        txtTx.text = RtcVpnService.formatBytes(m.txBytes)
        txtRx.text = RtcVpnService.formatBytes(m.rxBytes)
        txtRtt.text = if (m.rttMs >= 0L) "${m.rttMs} ms" else "--"
        txtStreams.text = m.activeStreams.toString()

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
        private val PHONE_REGEX = Regex("^53\\d{8}$")
    }
}
