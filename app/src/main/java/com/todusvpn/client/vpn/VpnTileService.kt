package com.todusvpn.client.vpn

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.todusvpn.client.MainActivity

/**
 * Mosaico rápido en el panel de notificaciones para conectar/desconectar
 * la VPN sin necesidad de abrir la aplicación.
 */
class VpnTileService : TileService(), RtcVpnService.Companion.UiListener {
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        super.onStartListening()
        RtcVpnService.addListener(this)
        updateTile(RtcVpnService.currentState, RtcVpnService.currentStatusText)
    }

    override fun onStopListening() {
        RtcVpnService.removeListener(this)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val st = RtcVpnService.currentState
        if (st == RtcVpnEngine.State.CONNECTED ||
            st == RtcVpnEngine.State.CONNECTING ||
            st == RtcVpnEngine.State.RECONNECTING
        ) {
            val stopIntent = Intent(this, RtcVpnService::class.java).apply {
                action = RtcVpnService.ACTION_STOP
            }
            RtcVpnService.logEvent("[tile] desconexión solicitada desde mosaico rápido")
            startService(stopIntent)
            updateTile(RtcVpnEngine.State.DISCONNECTED, "Desconectado")
            return
        }

        val prefs = getSharedPreferences("todus_vpn_prefs", MODE_PRIVATE)
        val clientPhone = prefs.getString("client_phone", "").orEmpty().trim()
        val clientSecret = prefs.getString("client_secret", "").orEmpty().trim()
        val serverPhone = prefs.getString("server_phone", "").orEmpty().trim()
        val port = prefs.getInt("socks_port", 1080)
        val mode = prefs.getString("mode", RtcVpnService.MODE_VPN).orEmpty().ifBlank { RtcVpnService.MODE_VPN }
        val verifyTls = prefs.getBoolean("verify_tls", false)
        val autoReconnect = prefs.getBoolean("auto_reconnect", true)
        val excluded = prefs.getStringSet("excluded_apps", emptySet()).orEmpty()

        val validPhones = PHONE_REGEX.matches(clientPhone) && PHONE_REGEX.matches(serverPhone)
        val validPort = port in 1024..65535
        val needsVpnPermission = mode == RtcVpnService.MODE_VPN && VpnService.prepare(this) != null

        if (!validPhones || !validPort || clientSecret.isBlank() || needsVpnPermission) {
            RtcVpnService.logEvent(
                "[tile] abriendo app (phonesOk=$validPhones portOk=$validPort secretOk=${clientSecret.isNotBlank()} needsVpnPerm=$needsVpnPermission)"
            )
            openMainActivity()
            return
        }

        val startIntent = Intent(this, RtcVpnService::class.java).apply {
            action = RtcVpnService.ACTION_START
            putExtra(RtcVpnService.EXTRA_CLIENT_PHONE, clientPhone)
            putExtra(RtcVpnService.EXTRA_CLIENT_SECRET, clientSecret)
            putExtra(RtcVpnService.EXTRA_SERVER_PHONE, serverPhone)
            putExtra(RtcVpnService.EXTRA_CLIENT_SUFFIX, "_Android")
            putExtra(RtcVpnService.EXTRA_SERVER_SUFFIX, "_Server")
            putExtra(RtcVpnService.EXTRA_VERIFY_TLS, verifyTls)
            putExtra(RtcVpnService.EXTRA_SOCKS_PORT, port)
            putExtra(RtcVpnService.EXTRA_MODE, mode)
            putExtra(RtcVpnService.EXTRA_AUTO_RECONNECT, autoReconnect)
            putStringArrayListExtra(RtcVpnService.EXTRA_EXCLUDED_APPS, ArrayList(excluded))
        }
        RtcVpnService.logEvent("[tile] iniciando VPN modo=$mode port=$port excluidas=${excluded.size}")
        ContextCompat.startForegroundService(this, startIntent)
        updateTile(RtcVpnEngine.State.CONNECTING, "Conectando…")
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                100,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    override fun onStateChanged(state: RtcVpnEngine.State, text: String) {
        mainHandler.post { updateTile(state, text) }
    }

    override fun onMetricsUpdated(metrics: RtcVpnService.MetricsSnapshot) = Unit

    override fun onLogAppended(line: String) = Unit

    private fun updateTile(state: RtcVpnEngine.State, statusText: String) {
        val tile = qsTile ?: return
        when (state) {
            RtcVpnEngine.State.CONNECTED -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = "Conectado"
            }
            RtcVpnEngine.State.CONNECTING -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = "Conectando…"
            }
            RtcVpnEngine.State.RECONNECTING -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = "Reconectando…"
            }
            RtcVpnEngine.State.ERROR -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = "Error"
            }
            RtcVpnEngine.State.DISCONNECTED -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = statusText.ifBlank { "Desconectado" }.take(24)
            }
        }
        tile.label = "ToDus VPN"
        tile.updateTile()
    }

    companion object {
        private val PHONE_REGEX = Regex("^53\\d{8}$")
    }
}
