package com.todusvpn.client.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.todusvpn.client.MainActivity
import hev.htproxy.TProxyService
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Servicio VPN nativo:
 * - Modo "vpn": crea interfaz TUN, excluye esta propia app + apps seleccionadas
 *   por el usuario (split tunneling) y conecta tun0 con LocalSocks5Server.
 * - Modo "socks5": solo levanta el DataChannel + SOCKS5 en 127.0.0.1:<puerto>.
 * - Incluye reconexión automática con backoff exponencial, monitor de red física
 *   (Wi-Fi / datos) y publicación periódica de métricas reales.
 */
class RtcVpnService : VpnService() {
    data class SessionConfig(
        val clientPhone: String,
        val clientSecret: String,
        val serverPhone: String,
        val clientSuffix: String,
        val serverSuffix: String,
        val verifyTls: Boolean,
        val socksPort: Int,
        val mode: String,
        val autoReconnect: Boolean,
        val excludedApps: List<String>,
    )

    data class MetricsSnapshot(
        val txBytes: Long = 0L,
        val rxBytes: Long = 0L,
        val txRateBps: Long = 0L,
        val rxRateBps: Long = 0L,
        val rttMs: Long = -1L,
        val activeStreams: Int = 0,
        val connectedSinceMs: Long = 0L,
    )

    private var engine: RtcVpnEngine? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var tunnelThread: Thread? = null
    private var activeConfig: SessionConfig? = null
    private val activeSessionId = AtomicLong(0L)
    private val tunLock = Any()

    private val manualDisconnect = AtomicBoolean(true)
    private val reconnectAttempt = AtomicInteger(0)
    private var scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private var reconnectFuture: ScheduledFuture<*>? = null
    private var metricsFuture: ScheduledFuture<*>? = null
    private var metricsTick = 0
    private var prevTxBytes = 0L
    private var prevRxBytes = 0L
    private var prevSampleAtMs = 0L

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastPhysicalNetworkId: Long = -1L
    private var lastNetSummary: String = ""
    private var lostPhysicalNetwork = false
    private var channelCreated = false
    private var cachedOpenIntent: PendingIntent? = null
    private var cachedStopIntent: PendingIntent? = null
    private var lastNotificationText: String = ""

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                appendLog("[vpn] ACTION_STOP recibido (desconexión manual)")
                manualDisconnect.set(true)
                cancelReconnect()
                unregisterNetworkMonitor()
                stopAll(notifyDisconnected = true)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val excluded = intent.getStringArrayListExtra(EXTRA_EXCLUDED_APPS)
                    ?.filter { it.isNotBlank() && it != packageName }
                    ?.distinct()
                    .orEmpty()

                val rawPort = intent.getIntExtra(EXTRA_SOCKS_PORT, 1080)
                val safePort = if (rawPort in 1024..65535) rawPort else 1080

                val cfg = SessionConfig(
                    clientPhone = intent.getStringExtra(EXTRA_CLIENT_PHONE).orEmpty(),
                    clientSecret = intent.getStringExtra(EXTRA_CLIENT_SECRET).orEmpty(),
                    serverPhone = intent.getStringExtra(EXTRA_SERVER_PHONE).orEmpty(),
                    clientSuffix = intent.getStringExtra(EXTRA_CLIENT_SUFFIX).orEmpty().ifBlank { "_Android" },
                    serverSuffix = intent.getStringExtra(EXTRA_SERVER_SUFFIX).orEmpty().ifBlank { "_Server" },
                    verifyTls = intent.getBooleanExtra(EXTRA_VERIFY_TLS, false),
                    socksPort = safePort,
                    mode = intent.getStringExtra(EXTRA_MODE).orEmpty().ifBlank { MODE_VPN },
                    autoReconnect = intent.getBooleanExtra(EXTRA_AUTO_RECONNECT, true),
                    excludedApps = excluded,
                )

                activeConfig = cfg
                manualDisconnect.set(false)
                reconnectAttempt.set(0)
                cancelReconnect()
                ensureChannel()

                val initialStatus = "Iniciando conexión..."
                lastNotificationText = initialStatus
                val notif = buildNotification(initialStatus)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(NOTIF_ID, notif)
                }

                val pm = getSystemService(PowerManager::class.java)
                val batteryExempt = pm?.isIgnoringBatteryOptimizations(packageName) == true
                appendLog(
                    "[vpn] ACTION_START modo=${cfg.mode} cliente=${maskPhone(cfg.clientPhone)} " +
                        "server=${maskPhone(cfg.serverPhone)} port=${cfg.socksPort} " +
                        "autoReconnect=${cfg.autoReconnect} verifyTls=${cfg.verifyTls} " +
                        "excluidas=${cfg.excludedApps.size} bateriaSinRestriccion=$batteryExempt " +
                        "red=${describePhysicalNetwork()}"
                )

                registerNetworkMonitor()
                startConnection(cfg)
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureScheduler(): ScheduledExecutorService {
        if (scheduler.isShutdown) {
            scheduler = Executors.newSingleThreadScheduledExecutor()
        }
        return scheduler
    }

    private fun startConnection(cfg: SessionConfig) {
        stopAll(notifyDisconnected = false)
        val sessionId = activeSessionId.incrementAndGet()
        appendLog(
            "[vpn] sesión #$sessionId iniciando modo=${cfg.mode} server=${maskPhone(cfg.serverPhone)} " +
                "socks5=127.0.0.1:${cfg.socksPort} excluidas=${cfg.excludedApps.size}"
        )

        val params = RtcVpnEngine.Params(
            clientPhone = cfg.clientPhone,
            clientSecret = cfg.clientSecret,
            serverPhone = cfg.serverPhone,
            clientSuffix = cfg.clientSuffix,
            serverSuffix = cfg.serverSuffix,
            verifyXmppTls = cfg.verifyTls,
            socksPort = cfg.socksPort,
        )

        val newEngine = RtcVpnEngine(
            context = this,
            params = params,
            onState = { state, message ->
                if (activeSessionId.get() != sessionId) return@RtcVpnEngine
                currentState = state
                currentStatusText = message
                notifyState(state, message)
                updateNotification(message)

                when (state) {
                    RtcVpnEngine.State.CONNECTED -> {
                        reconnectAttempt.set(0)
                        cancelReconnect()
                        connectedSinceMs = SystemClock.elapsedRealtime()
                        startMetricsLoop(sessionId)
                        if (cfg.mode == MODE_VPN) {
                            thread(start = true, isDaemon = true, name = "rtcvpn-tun-start") {
                                startTunBridge(sessionId, cfg.socksPort, cfg.excludedApps)
                            }
                        }
                    }
                    RtcVpnEngine.State.ERROR -> {
                        stopMetricsLoop()
                        stopTunBridge()
                        if (cfg.autoReconnect && !manualDisconnect.get()) {
                            scheduleReconnect(reason = message, immediate = false)
                        }
                    }
                    RtcVpnEngine.State.DISCONNECTED -> {
                        stopMetricsLoop()
                        stopTunBridge()
                    }
                    else -> Unit
                }
            },
            log = ::appendLog,
        )
        engine = newEngine
        thread(start = true, isDaemon = true, name = "rtcvpn-connect") {
            newEngine.start()
        }
    }

    private fun scheduleReconnect(reason: String, immediate: Boolean) {
        val cfg = activeConfig ?: return
        if (!cfg.autoReconnect || manualDisconnect.get()) return
        cancelReconnect()

        val attempt = reconnectAttempt.incrementAndGet()
        val delaySec = if (immediate) {
            2L
        } else {
            val exp = 3L shl (attempt - 1).coerceAtMost(4)
            exp.coerceAtMost(30L)
        }

        val status = "Reconectando (intento $attempt en ${delaySec}s)..."
        currentState = RtcVpnEngine.State.RECONNECTING
        currentStatusText = status
        notifyState(currentState, status)
        updateNotification(status)
        appendLog("[net] $reason -> reintento #$attempt en ${delaySec}s")

        try {
            reconnectFuture = ensureScheduler().schedule({
                if (manualDisconnect.get() || activeConfig == null) return@schedule
                val current = activeConfig ?: return@schedule
                startConnection(current)
            }, delaySec, TimeUnit.SECONDS)
        } catch (e: Exception) {
            appendLog("[net] no se pudo programar reconexión: ${e.message}")
        }
    }

    private fun cancelReconnect() {
        val hadPending = reconnectFuture != null
        reconnectFuture?.cancel(false)
        reconnectFuture = null
        if (hadPending) {
            appendLog("[net] reconexión pendiente cancelada")
        }
    }

    private fun startMetricsLoop(sessionId: Long) {
        stopMetricsLoop()
        metricsTick = 0
        prevTxBytes = 0L
        prevRxBytes = 0L
        prevSampleAtMs = SystemClock.elapsedRealtime()
        try {
            metricsFuture = ensureScheduler().scheduleAtFixedRate({
                if (activeSessionId.get() != sessionId || currentState != RtcVpnEngine.State.CONNECTED) {
                    return@scheduleAtFixedRate
                }
                val eng = engine ?: return@scheduleAtFixedRate
                val m = eng.getMetrics()
                val now = SystemClock.elapsedRealtime()
                val dtMs = (now - prevSampleAtMs).coerceAtLeast(1L)
                val txRate = ((m.txBytes - prevTxBytes).coerceAtLeast(0L) * 1000L) / dtMs
                val rxRate = ((m.rxBytes - prevRxBytes).coerceAtLeast(0L) * 1000L) / dtMs
                prevTxBytes = m.txBytes
                prevRxBytes = m.rxBytes
                prevSampleAtMs = now

                val snapshot = MetricsSnapshot(
                    txBytes = m.txBytes,
                    rxBytes = m.rxBytes,
                    txRateBps = txRate,
                    rxRateBps = rxRate,
                    rttMs = m.rttMs,
                    activeStreams = m.activeStreams,
                    connectedSinceMs = connectedSinceMs,
                )
                currentMetrics = snapshot
                notifyMetrics(snapshot)

                metricsTick++
                if (metricsTick % 3 == 0) {
                    val rttPart = if (m.rttMs >= 0L) " · ${m.rttMs} ms" else ""
                    updateNotification("↑ ${formatBytes(m.txBytes)} · ↓ ${formatBytes(m.rxBytes)}$rttPart")
                }
                if (metricsTick % 30 == 0) {
                    val uptimeSec = ((now - connectedSinceMs) / 1000L).coerceAtLeast(0L)
                    val rttText = if (m.rttMs >= 0L) "${m.rttMs}ms" else "--"
                    appendLog(
                        "[vpn] resumen ${uptimeSec}s: tx=${formatBytes(m.txBytes)} (${formatRate(txRate)}) " +
                            "rx=${formatBytes(m.rxBytes)} (${formatRate(rxRate)}) rtt=$rttText tcp=${m.activeStreams}"
                    )
                }
            }, 1L, 1L, TimeUnit.SECONDS)
        } catch (e: Exception) {
            appendLog("[vpn] aviso iniciando métricas: ${e.message}")
        }
    }

    private fun stopMetricsLoop() {
        metricsFuture?.cancel(false)
        metricsFuture = null
        connectedSinceMs = 0L
        prevTxBytes = 0L
        prevRxBytes = 0L
        prevSampleAtMs = 0L
        currentMetrics = MetricsSnapshot()
        notifyMetrics(currentMetrics)
    }

    private fun registerNetworkMonitor() {
        unregisterNetworkMonitor()
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val netId = network.networkHandle
                val prevId = lastPhysicalNetworkId
                lastPhysicalNetworkId = netId
                val wasLost = lostPhysicalNetwork
                lostPhysicalNetwork = false
                val caps = cm.getNetworkCapabilities(network)
                val summary = formatCapsSummary(caps)
                lastNetSummary = summary
                appendLog("[net] red física disponible id=${netId and 0xFFFF} [$summary]")

                if (prevId == -1L && !wasLost) return
                if (manualDisconnect.get()) return
                val cfg = activeConfig ?: return
                if (!cfg.autoReconnect) return

                val changed = prevId != -1L && prevId != netId
                if (changed || wasLost) {
                    appendLog("[net] red física ${if (changed) "cambió" else "recuperada"} -> reconectar")
                    scheduleReconnect(
                        reason = if (changed) "cambio de red" else "red recuperada",
                        immediate = true,
                    )
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val summary = formatCapsSummary(caps)
                if (summary != lastNetSummary) {
                    lastNetSummary = summary
                    appendLog("[net] capacidades red id=${network.networkHandle and 0xFFFF}: [$summary]")
                }
            }

            override fun onLost(network: Network) {
                val netId = network.networkHandle
                if (netId == lastPhysicalNetworkId) {
                    lostPhysicalNetwork = true
                    lastNetSummary = "Sin red"
                    appendLog("[net] red física perdida id=${netId and 0xFFFF}")
                } else {
                    appendLog("[net] red secundaria perdida id=${netId and 0xFFFF}")
                }
            }
        }

        try {
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
            appendLog("[net] monitor de red física registrado")
        } catch (e: Exception) {
            appendLog("[net] aviso registrando monitor de red: ${e.message}")
        }
    }

    private fun formatCapsSummary(caps: NetworkCapabilities?): String {
        if (caps == null) return "desconocida"
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Datos"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Otra"
        }
        val valid = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return "$transport, valid=$valid, metered=$metered"
    }

    private fun describePhysicalNetwork(): String {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return "desconocida"
        @Suppress("DEPRECATION")
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            return formatCapsSummary(caps)
        }
        return "Sin red"
    }

    private fun unregisterNetworkMonitor() {
        val cb = networkCallback ?: return
        networkCallback = null
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            cm?.unregisterNetworkCallback(cb)
            appendLog("[net] monitor de red física liberado")
        } catch (e: Exception) {
            appendLog("[net] aviso liberando monitor de red: ${e.message}")
        }
        lastPhysicalNetworkId = -1L
        lastNetSummary = ""
        lostPhysicalNetwork = false
    }

    private fun startTunBridge(sessionId: Long, socksPort: Int, excludedApps: List<String>) {
        synchronized(tunLock) {
            if (activeSessionId.get() != sessionId || tunInterface != null) return
            val startNs = System.nanoTime()
            try {
                appendLog("[vpn] creando interfaz tun0 (mtu=8500, ipv4=198.18.0.1/15, dns=1.1.1.1, excluidas=${excludedApps.size})")
                val builder = Builder()
                    .setSession("ToDus VPN Cliente")
                    .setMtu(8500)
                    .addAddress("198.18.0.1", 15)
                    .addRoute("0.0.0.0", 0)
                    .addDnsServer("1.1.1.1")
                    // Obligatorio: auth/XMPP/TURN deben salir por la red física, nunca por tun0
                    .addDisallowedApplication(packageName)

                var excludedOk = 0
                for (pkg in excludedApps) {
                    if (pkg.isBlank() || pkg == packageName) continue
                    try {
                        builder.addDisallowedApplication(pkg)
                        excludedOk++
                    } catch (_: PackageManager.NameNotFoundException) {
                        appendLog("[vpn] app excluida ya no existe: $pkg")
                    }
                }
                if (excludedOk > 0) {
                    appendLog("[vpn] split-tunneling aplicado: $excludedOk app(s) excluida(s) + propia app")
                }

                val pfd = builder.establish()
                if (pfd == null) {
                    appendLog("[vpn] no se pudo crear interfaz TUN (permiso revocado)")
                    return
                }
                tunInterface = pfd
                val estMs = (System.nanoTime() - startNs) / 1_000_000L
                appendLog("[vpn] builder.establish() OK (fd=${pfd.fd}, ${estMs}ms)")

                val configFile = File(filesDir, "hev-socks5-tunnel.yml")
                configFile.writeText(
                    """
                    tunnel:
                      name: tun0
                      mtu: 8500
                      multi-queue: false
                      ipv4: 198.18.0.1
                      ipv6: 'fc00::1'
                      icmp: 'off'
                    socks5:
                      address: 127.0.0.1
                      port: $socksPort
                      # Limitación conocida: LocalSocks5Server solo implementa TCP CONNECT (0x01)
                      # porque rtcvpn_server.py reenvía únicamente TCP (asyncio.open_connection).
                      udp: 'tcp'
                    misc:
                      task-stack-size: 20480
                      connect-timeout: 5000
                      read-write-timeout: 60000
                      log-file: stderr
                      log-level: warn
                    """.trimIndent()
                )
                appendLog("[vpn] config hev-socks5-tunnel.yml escrita (${configFile.length()}B)")

                appendLog("[vpn] interfaz tun0 activa (hev-socks5-tunnel -> 127.0.0.1:$socksPort)")
                tunnelThread = thread(start = true, isDaemon = true, name = "hev-tunnel") {
                    try {
                        val ok = TProxyService.TProxyStartService(configFile.absolutePath, pfd.fd)
                        appendLog("[vpn] TProxyStartService finalizó (ok=$ok)")
                    } catch (e: Throwable) {
                        appendLog("[vpn] error en hev-socks5-tunnel: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                appendLog("[vpn] error creando TUN (${e.javaClass.simpleName}): ${e.message}")
            }
        }
    }

    private fun stopTunBridge() {
        synchronized(tunLock) {
            val hadTun = tunInterface != null
            if (!hadTun) return
            appendLog("[vpn] deteniendo puente tun0...")
            try {
                TProxyService.TProxyStopService()
            } catch (e: Throwable) {
                appendLog("[vpn] aviso al detener hev-socks5-tunnel: ${e.message}")
            }
            try {
                tunInterface?.close()
                appendLog("[vpn] interfaz tun0 cerrada")
            } catch (e: Exception) {
                appendLog("[vpn] aviso al cerrar tun0: ${e.message}")
            }
            tunInterface = null
            tunnelThread = null
        }
    }

    private fun stopAll(notifyDisconnected: Boolean) {
        activeSessionId.incrementAndGet()
        stopMetricsLoop()
        stopTunBridge()
        engine?.stop(notifyDisconnected = false)
        engine = null
        if (notifyDisconnected) {
            currentState = RtcVpnEngine.State.DISCONNECTED
            currentStatusText = "Desconectado"
            notifyState(currentState, currentStatusText)
            appendLog("[vpn] estado -> Desconectado")
        }
    }

    override fun onRevoke() {
        appendLog("[vpn] permiso VPN revocado por el sistema")
        manualDisconnect.set(true)
        cancelReconnect()
        unregisterNetworkMonitor()
        stopAll(notifyDisconnected = true)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        appendLog("[vpn] servicio destruyéndose (onDestroy)")
        manualDisconnect.set(true)
        cancelReconnect()
        unregisterNetworkMonitor()
        stopAll(notifyDisconnected = true)
        scheduler.shutdownNow()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (channelCreated) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Estado VPN",
                        NotificationManager.IMPORTANCE_LOW,
                    )
                )
            }
        }
        channelCreated = true
    }

    private fun buildNotification(text: String): Notification {
        ensureChannel()
        val openIntent = cachedOpenIntent ?: PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ).also { cachedOpenIntent = it }
        val stopIntent = cachedStopIntent ?: PendingIntent.getService(
            this,
            1,
            Intent(this, RtcVpnService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ).also { cachedStopIntent = it }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("ToDus VPN Cliente")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Desconectar", stopIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        if (text == lastNotificationText) return
        lastNotificationText = text
        try {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr?.notify(NOTIF_ID, buildNotification(text))
        } catch (e: Exception) {
            appendLog("[vpn] aviso actualizando notificación: ${e.message}")
        }
    }

    companion object {
        const val ACTION_START = "com.todusvpn.client.START"
        const val ACTION_STOP = "com.todusvpn.client.STOP"
        const val MODE_VPN = "vpn"
        const val MODE_SOCKS5 = "socks5"

        const val EXTRA_CLIENT_PHONE = "client_phone"
        const val EXTRA_CLIENT_SECRET = "client_secret"
        const val EXTRA_SERVER_PHONE = "server_phone"
        const val EXTRA_CLIENT_SUFFIX = "client_suffix"
        const val EXTRA_SERVER_SUFFIX = "server_suffix"
        const val EXTRA_VERIFY_TLS = "verify_tls"
        const val EXTRA_SOCKS_PORT = "socks_port"
        const val EXTRA_MODE = "mode"
        const val EXTRA_AUTO_RECONNECT = "auto_reconnect"
        const val EXTRA_EXCLUDED_APPS = "excluded_apps"

        private const val CHANNEL_ID = "todus_vpn_status"
        private const val NOTIF_ID = 42

        @Volatile
        var currentState: RtcVpnEngine.State = RtcVpnEngine.State.DISCONNECTED

        @Volatile
        var currentStatusText: String = "Desconectado"

        @Volatile
        var connectedSinceMs: Long = 0L

        @Volatile
        var currentMetrics: MetricsSnapshot = MetricsSnapshot()

        const val MAX_LOG_LINES = 2000

        private val LOG_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
        private val logLock = Any()
        private val logBuffer = ArrayDeque<String>(MAX_LOG_LINES)
        private val listeners = CopyOnWriteArrayList<UiListener>()

        interface UiListener {
            fun onStateChanged(state: RtcVpnEngine.State, text: String)
            fun onMetricsUpdated(metrics: MetricsSnapshot)
            fun onLogAppended(line: String)
        }

        fun addListener(listener: UiListener) {
            listeners.add(listener)
        }

        fun removeListener(listener: UiListener) {
            listeners.remove(listener)
        }

        fun getLogs(): List<String> = synchronized(logLock) { logBuffer.toList() }

        fun getLogCount(): Int = synchronized(logLock) { logBuffer.size }

        fun clearLogs() {
            synchronized(logLock) {
                logBuffer.clear()
            }
        }

        fun logEvent(line: String) = appendLog(line)

        fun maskPhone(phone: String): String {
            val clean = phone.trim()
            return if (clean.length >= 6) {
                "${clean.take(2)}****${clean.takeLast(4)}"
            } else {
                "****"
            }
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
            return String.format(Locale.US, "%.2f GB", mb / 1024.0)
        }

        fun formatRate(bytesPerSec: Long): String = "${formatBytes(bytesPerSec.coerceAtLeast(0L))}/s"

        private val JWT_MASK_REGEX = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
        private val KV_SECRET_MASK_REGEX = Regex(
            "(?i)(password|secret|token|credential|authorization)=([^&\\s,;\"]+)"
        )
        private val JSON_SECRET_MASK_REGEX = Regex(
            "(?i)\"(password|secret|token|credential)\"\\s*:\\s*\"[^\"]*\""
        )

        fun maskSensitiveForExport(text: String): String {
            val noJwt = JWT_MASK_REGEX.replace(text, "[JWT_OCULTO]")
            val noKv = KV_SECRET_MASK_REGEX.replace(noJwt) { "${it.groupValues[1]}=[OCULTO]" }
            return JSON_SECRET_MASK_REGEX.replace(noKv) { "\"${it.groupValues[1]}\":\"[OCULTO]\"" }
        }

        private fun appendLog(line: String) {
            val ts = LocalTime.now().format(LOG_TIME_FORMAT)
            val stamped = "$ts ${maskSensitiveForExport(line)}"
            synchronized(logLock) {
                while (logBuffer.size >= MAX_LOG_LINES) {
                    logBuffer.removeFirst()
                }
                logBuffer.addLast(stamped)
            }
            for (l in listeners) {
                l.onLogAppended(stamped)
            }
        }

        private fun notifyState(state: RtcVpnEngine.State, text: String) {
            for (l in listeners) {
                l.onStateChanged(state, text)
            }
        }

        private fun notifyMetrics(metrics: MetricsSnapshot) {
            for (l in listeners) {
                l.onMetricsUpdated(metrics)
            }
        }
    }
}
