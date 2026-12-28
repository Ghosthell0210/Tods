package com.todusvpn.client.vpn

import android.content.Context
import com.todusvpn.client.protocol.FrameCodec
import com.todusvpn.client.protocol.TodusAuth
import com.todusvpn.client.protocol.TodusXmpp
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import android.os.SystemClock
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Orquesta todo el protocolo real de rtcvpn_server.py:
 * 1) Auth HTTP protobuf -> JWT
 * 2) XMPP TLS -> CALL:<cliente> -> ACCEPT:{server_jid, turn}
 * 3) WebRTC PeerConnection RELAY-ONLY -> DataChannel "todus-vpn"
 * 4) OFFER:<sdp> -> ANSWER:<sdp> -> READY
 * 5) Proxy SOCKS5 local conectado a tramas binarias >BIH + PING/PONG cada 25s
 */
class RtcVpnEngine(
    private val context: Context,
    private val params: Params,
    private val onState: (State, String) -> Unit,
    private val log: (String) -> Unit,
) {
    data class Params(
        val clientPhone: String,
        val clientSecret: String,
        val serverPhone: String,
        val clientSuffix: String,
        val serverSuffix: String,
        val verifyXmppTls: Boolean,
        val socksPort: Int,
    )

    data class Metrics(
        val txBytes: Long = 0L,
        val rxBytes: Long = 0L,
        val rttMs: Long = -1L,
        val activeStreams: Int = 0,
    )

    enum class State {
        DISCONNECTED,
        CONNECTING,
        RECONNECTING,
        CONNECTED,
        ERROR,
    }

    private var xmpp: TodusXmpp? = null
    private var factory: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    private var dc: DataChannel? = null
    private var socksServer: LocalSocks5Server? = null
    private var serverJid: String = ""
    private var scheduler: ScheduledExecutorService? = null
    private val sendLock = Any()
    private val offerSent = AtomicBoolean(false)
    private val answerApplied = AtomicBoolean(false)
    private val relayCandidates = AtomicInteger(0)
    private val srflxCandidates = AtomicInteger(0)
    private val hostCandidates = AtomicInteger(0)
    private val stopped = AtomicBoolean(false)
    private val pingTimestamps = ConcurrentLinkedQueue<Long>()
    private val lastRttMs = AtomicLong(-1L)
    private var gatherStartNs: Long = 0L
    private var lastLoggedBufferedBucket: Long = 0L

    fun getMetrics(): Metrics {
        val srv = socksServer
        return Metrics(
            txBytes = srv?.getTxBytes() ?: 0L,
            rxBytes = srv?.getRxBytes() ?: 0L,
            rttMs = lastRttMs.get(),
            activeStreams = srv?.getActiveStreamCount() ?: 0,
        )
    }

    fun start() {
        stopped.set(false)
        offerSent.set(false)
        answerApplied.set(false)
        relayCandidates.set(0)
        srflxCandidates.set(0)
        hostCandidates.set(0)
        gatherStartNs = 0L
        lastLoggedBufferedBucket = 0L
        pingTimestamps.clear()
        lastRttMs.set(-1L)
        onState(State.CONNECTING, "Autenticando en toDus...")
        try {
            val authStartNs = System.nanoTime()
            log("[auth] iniciando obtención de JWT (suffix=${params.clientSuffix}, verifyXmppTls=${params.verifyXmppTls})")
            val jwt = TodusAuth.fetchToken(params.clientPhone, params.clientSecret, log = log)
            if (stopped.get()) return
            val authMs = (System.nanoTime() - authStartNs) / 1_000_000L
            log("[auth] JWT listo (${jwt.length} chars en ${authMs}ms)")

            onState(State.CONNECTING, "Conectando XMPP...")
            val client = TodusXmpp(
                phone = params.clientPhone,
                jwt = jwt,
                resSuffix = params.clientSuffix,
                verifyTls = params.verifyXmppTls,
                log = log,
            )
            client.onMessage = { body, fromJid, _ -> handleXmppMessage(body, fromJid) }
            client.onDisconnected = { reason ->
                if (!stopped.get()) {
                    failAsync("[xmpp] desconectado: $reason", "XMPP desconectado")
                }
            }
            client.connect()
            xmpp = client

            if (stopped.get()) {
                client.close()
                return
            }

            serverJid = "${params.serverPhone}@im.todus.cu/${TodusXmpp.md5Hex(params.serverPhone)}${params.serverSuffix}"
            log("[sig] enviando CALL -> $serverJid")
            onState(State.CONNECTING, "Esperando ACCEPT del servidor...")
            client.sendMessage(serverJid, "CALL:${params.clientPhone}")
        } catch (e: Exception) {
            if (!stopped.get()) {
                val msg = e.message ?: e.javaClass.simpleName
                log("[err] $msg")
                onState(State.ERROR, msg)
                stop(notifyDisconnected = false)
            }
        }
    }

    private fun failAsync(logLine: String, uiMessage: String) {
        if (stopped.get()) return
        log(logLine)
        onState(State.ERROR, uiMessage)
        // Nunca cerrar PeerConnection/Factory dentro de su propio hilo observer (evita deadlock/SIGABRT).
        thread(start = true, isDaemon = true, name = "rtcvpn-stop") {
            stop(notifyDisconnected = false)
        }
    }

    private fun handleXmppMessage(body: String, fromJid: String) {
        if (stopped.get()) return
        val cmdTag = body.substringBefore(':').take(20)
        log("[sig] <- $fromJid: $cmdTag (${body.length} chars)")
        when {
            body.startsWith("ACCEPT:") -> handleAccept(body.removePrefix("ACCEPT:"), fromJid)
            body.startsWith("ANSWER:") -> handleAnswer(body.removePrefix("ANSWER:"))
        }
    }

    private fun handleAccept(jsonStr: String, fromJid: String) {
        try {
            val json = JSONObject(jsonStr)
            serverJid = json.optString("server_jid", fromJid).ifBlank { fromJid }
            val turn = json.getJSONObject("turn")
            val urisArr = turn.getJSONArray("uris")
            val urls = mutableListOf<String>()
            for (i in 0 until urisArr.length()) {
                val uri = urisArr.optString(i)
                if (uri.isNotBlank()) urls.add(uri)
            }
            if (urls.isEmpty()) {
                throw IllegalStateException("ACCEPT no incluye URIs TURN")
            }
            val username = turn.getString("username")
            val password = turn.getString("password")
            val safeUris = urls.joinToString(", ") { it.substringBefore('?') }
            log("[turn] ${urls.size} URIs recibidas de $serverJid: [$safeUris] (userLen=${username.length}, passLen=${password.length})")

            onState(State.CONNECTING, "Negociando WebRTC (relay-only)...")
            initWebRtc(urls, username, password)
        } catch (e: Exception) {
            failAsync("[sig] error parseando ACCEPT: ${e.message}", "ACCEPT inválido")
        }
    }

    private fun initWebRtc(turnUrls: List<String>, username: String, password: String) {
        offerSent.set(false)
        answerApplied.set(false)
        relayCandidates.set(0)
        srflxCandidates.set(0)
        hostCandidates.set(0)
        gatherStartNs = 0L
        lastLoggedBufferedBucket = 0L

        if (webrtcInitialized.compareAndSet(false, true)) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                    .createInitializationOptions()
            )
            log("[rtc] PeerConnectionFactory inicializado")
        }
        val pcf = PeerConnectionFactory.builder().createPeerConnectionFactory()
        factory = pcf
        scheduler = Executors.newSingleThreadScheduledExecutor()
        log("[rtc] PeerConnectionFactory creado (iceTransportsType=RELAY)")

        val iceServers = listOf(
            PeerConnection.IceServer.builder(turnUrls)
                .setUsername(username)
                .setPassword(password)
                .createIceServer()
        )
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            // rtcvpn_server.py espera cliente relay-only
            iceTransportsType = PeerConnection.IceTransportsType.RELAY
        }

        val peer = pcf.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(newState: PeerConnection.SignalingState?) {
                log("[pc] signalingState=$newState")
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                log("[pc] iceState=$newState")
                if (newState == PeerConnection.IceConnectionState.FAILED ||
                    newState == PeerConnection.IceConnectionState.CLOSED
                ) {
                    failAsync("[pc] fallo ICE: $newState", "ICE $newState")
                }
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) {
                log("[pc] iceReceiving=$receiving")
            }

            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {
                val elapsed = if (gatherStartNs > 0L) "${(System.nanoTime() - gatherStartNs) / 1_000_000L}ms" else "--"
                log(
                    "[pc] gather=$newState (relay=${relayCandidates.get()}, srflx=${srflxCandidates.get()}, " +
                        "host=${hostCandidates.get()}, t=$elapsed)"
                )
                if (newState == PeerConnection.IceGatheringState.COMPLETE) {
                    sendOfferOnce(fromTimeout = false)
                }
            }

            override fun onIceCandidate(candidate: IceCandidate?) {
                val sdp = candidate?.sdp ?: return
                val parts = sdp.trim().split(' ')
                val proto = parts.getOrNull(2) ?: "?"
                val addr = parts.getOrNull(4) ?: "?"
                val port = parts.getOrNull(5) ?: "?"
                val typIdx = parts.indexOf("typ")
                val candType = if (typIdx >= 0 && typIdx + 1 < parts.size) parts[typIdx + 1] else "unknown"
                when (candType) {
                    "relay" -> relayCandidates.incrementAndGet()
                    "srflx" -> srflxCandidates.incrementAndGet()
                    "host" -> hostCandidates.incrementAndGet()
                }
                log("[pc] candidato #$candType $proto $addr:$port (relay=${relayCandidates.get()})")
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {
                log("[pc] candidatos eliminados: ${candidates?.size ?: 0}")
            }

            override fun onAddStream(stream: MediaStream?) {
                log("[pc] onAddStream (no esperado): ${stream?.id}")
            }

            override fun onRemoveStream(stream: MediaStream?) {
                log("[pc] onRemoveStream: ${stream?.id}")
            }

            override fun onDataChannel(dataChannel: DataChannel?) {
                log("[pc] onDataChannel remoto: label=${dataChannel?.label()} id=${dataChannel?.id()}")
            }

            override fun onRenegotiationNeeded() {
                log("[pc] renegotiationNeeded")
            }

            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                log("[pc] onAddTrack (no esperado): ${receiver?.id()}")
            }
        }) ?: throw IllegalStateException("No se pudo crear PeerConnection")

        pc = peer

        val dcInit = DataChannel.Init().apply { ordered = true }
        val channel = peer.createDataChannel("todus-vpn", dcInit)
        dc = channel
        log("[dc] creado label='${channel.label()}' ordered=${dcInit.ordered} id=${channel.id()}")
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {
                val cur = try { channel.bufferedAmount() } catch (_: Exception) { 0L }
                val bucket = when {
                    cur >= 262_144L -> 262_144L
                    cur >= 65_536L -> 65_536L
                    cur >= 16_384L -> 16_384L
                    else -> 0L
                }
                if (bucket != lastLoggedBufferedBucket) {
                    lastLoggedBufferedBucket = bucket
                    log("[dc] bufferedAmount=${cur}B (antes=${previousAmount}B)")
                }
            }

            override fun onStateChange() {
                val st = channel.state()
                val bufAmt = try { channel.bufferedAmount() } catch (_: Exception) { -1L }
                log("[dc] state=$st (buffered=${bufAmt}B)")
                when (st) {
                    DataChannel.State.OPEN -> {
                        thread(start = true, isDaemon = true, name = "rtcvpn-dc-open") {
                            onChannelOpen()
                        }
                    }
                    DataChannel.State.CLOSED -> {
                        if (!stopped.get()) {
                            socksServer?.closeAllStreams()
                            failAsync("[dc] canal cerrado", "DataChannel cerrado")
                        }
                    }
                    else -> {}
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                if (!buffer.binary) {
                    log("[dc] aviso: mensaje de texto no binario ignorado (${buffer.data.remaining()}B)")
                    return
                }
                val data = ByteArray(buffer.data.remaining())
                buffer.data.get(data)
                FrameCodec.decodeAll(data) { frame ->
                    when (frame.type) {
                        FrameCodec.TYPE_PONG -> {
                            val sentAt = pingTimestamps.poll()
                            if (sentAt != null) {
                                val rtt = (SystemClock.elapsedRealtime() - sentAt).coerceAtLeast(0L)
                                lastRttMs.set(rtt)
                                log("[rtc] <- PONG rtt=${rtt}ms (pendientes=${pingTimestamps.size})")
                            } else {
                                log("[rtc] <- PONG sin PING previo")
                            }
                        }
                        else -> socksServer?.onRemoteFrame(frame)
                    }
                }
            }
        })

        val offerStartNs = System.nanoTime()
        log("[rtc] createOffer iniciado...")
        peer.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null || stopped.get()) return
                val lines = desc.description.lineSequence().count()
                val createMs = (System.nanoTime() - offerStartNs) / 1_000_000L
                log("[rtc] createOffer OK (${desc.description.length} chars, $lines líneas en ${createMs}ms)")
                val setLocalStartNs = System.nanoTime()
                peer.setLocalDescription(object : SdpObserver {
                    override fun onCreateSuccess(p0: SessionDescription?) {}
                    override fun onSetSuccess() {
                        val setMs = (System.nanoTime() - setLocalStartNs) / 1_000_000L
                        gatherStartNs = System.nanoTime()
                        log("[rtc] setLocalDescription OK (${setMs}ms), reuniendo candidatos relay (timeout 8s)...")
                        // Iniciar el timeout de 8s SOLO después de que localDescription existe
                        try {
                            scheduler?.schedule({ sendOfferOnce(fromTimeout = true) }, 8, TimeUnit.SECONDS)
                        } catch (e: Exception) {
                            log("[rtc] aviso programando timeout OFFER: ${e.message}")
                        }
                    }
                    override fun onCreateFailure(error: String?) {}
                    override fun onSetFailure(error: String?) {
                        failAsync("[rtc] setLocalDescription error: $error", "setLocalDescription falló")
                    }
                }, desc)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) {
                failAsync("[rtc] createOffer error: $error", "createOffer falló")
            }
            override fun onSetFailure(error: String?) {}
        }, MediaConstraints())
    }

    private fun sendOfferOnce(fromTimeout: Boolean) {
        if (stopped.get()) return
        val sdp = pc?.localDescription?.description
        if (sdp.isNullOrBlank()) {
            if (fromTimeout) {
                failAsync("[rtc] timeout esperando localDescription", "SDP local no listo")
            }
            return
        }
        val candLines = sdp.lineSequence().filter { it.startsWith("a=candidate:") && it.contains(" typ relay") }.toList()
        val relayCount = candLines.size
        if (relayCount == 0) {
            if (fromTimeout) {
                failAsync("[rtc] 0 candidatos relay reunidos; verifica TURN/red", "Sin candidatos relay TURN")
            }
            return
        }
        val udpCount = candLines.count { it.contains(" udp ", ignoreCase = true) }
        val tcpCount = candLines.count { it.contains(" tcp ", ignoreCase = true) }
        // Solo bloquear offerSent cuando ya tenemos un SDP válido con candidatos relay
        if (!offerSent.compareAndSet(false, true)) return
        val client = xmpp ?: return
        val trigger = if (fromTimeout) "timeout-8s" else "gather-complete"
        val gatherMs = if (gatherStartNs > 0L) (System.nanoTime() - gatherStartNs) / 1_000_000L else -1L
        log(
            "[rtc] enviando OFFER (${sdp.length} chars, relay=$relayCount [udp=$udpCount, tcp=$tcpCount], " +
                "trigger=$trigger, gather=${gatherMs}ms) -> $serverJid"
        )
        client.sendMessage(serverJid, "OFFER:$sdp")
    }

    private fun handleAnswer(sdp: String) {
        if (stopped.get() || !offerSent.get()) {
            log("[rtc] ANSWER ignorado (OFFER aún no enviado o detenido)")
            return
        }
        if (!answerApplied.compareAndSet(false, true)) {
            log("[rtc] ANSWER duplicado ignorado")
            return
        }
        val peer = pc ?: return
        val lines = sdp.lineSequence().count()
        val relayInAnswer = sdp.lineSequence().count { it.startsWith("a=candidate:") && it.contains(" typ relay") }
        log("[rtc] ANSWER recibido (${sdp.length} chars, $lines líneas, relay=$relayInAnswer)")
        val setRemoteStartNs = System.nanoTime()
        val remote = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        peer.setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onSetSuccess() {
                val ms = (System.nanoTime() - setRemoteStartNs) / 1_000_000L
                log("[rtc] setRemoteDescription(ANSWER) OK (${ms}ms)")
            }
            override fun onCreateFailure(error: String?) {}
            override fun onSetFailure(error: String?) {
                failAsync("[rtc] setRemoteDescription error: $error", "ANSWER inválido")
            }
        }, remote)
    }

    private fun onChannelOpen() {
        if (stopped.get()) return
        try {
            xmpp?.sendMessage(serverJid, "READY")
            log("[sig] READY enviado")
        } catch (e: Exception) {
            log("[sig] error enviando READY: ${e.message}")
        }

        val proxy = LocalSocks5Server(params.socksPort, ::sendFrame, log)
        try {
            proxy.start()
        } catch (e: Exception) {
            failAsync("[socks5] error iniciando proxy local: ${e.message}", "Puerto SOCKS5 no disponible")
            return
        }
        socksServer = proxy

        try {
            scheduler?.scheduleAtFixedRate({
                if (!stopped.get()) {
                    sendPing()
                }
            }, 1L, 10L, TimeUnit.SECONDS)
        } catch (e: Exception) {
            log("[rtc] aviso programando PING: ${e.message}")
        }

        onState(State.CONNECTED, "Conectado (SOCKS5 127.0.0.1:${params.socksPort})")
    }

    private fun sendPing() {
        while (pingTimestamps.size >= 8) {
            pingTimestamps.poll()
        }
        val sentAt = SystemClock.elapsedRealtime()
        if (sendFrame(FrameCodec.TYPE_PING, 0L, EMPTY_BYTES, 0)) {
            pingTimestamps.add(sentAt)
            val bufAmt = try { dc?.bufferedAmount() ?: -1L } catch (_: Exception) { -1L }
            log("[rtc] -> PING enviado (pendientes=${pingTimestamps.size}, buffered=${bufAmt}B)")
        } else {
            log("[rtc] aviso: fallo enviando PING (canal no listo)")
        }
    }

    private fun sendFrame(type: Byte, sid: Long, payload: ByteArray, length: Int = payload.size): Boolean {
        val channel = dc ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        val safeLen = length.coerceIn(0, payload.size)
        return synchronized(sendLock) {
            try {
                if (type == FrameCodec.TYPE_DATA && safeLen > FrameCodec.MAX_CHUNK) {
                    var offset = 0
                    while (offset < safeLen) {
                        val end = (offset + FrameCodec.MAX_CHUNK).coerceAtMost(safeLen)
                        val chunkLen = end - offset
                        val slice = if (offset == 0) payload else payload.copyOfRange(offset, end)
                        val encoded = FrameCodec.encode(type, sid, slice, chunkLen)
                        if (!channel.send(DataChannel.Buffer(ByteBuffer.wrap(encoded), true))) {
                            log("[dc] aviso: channel.send devolvió false (sid=$sid, chunk=${chunkLen}B)")
                            return@synchronized false
                        }
                        offset = end
                    }
                    true
                } else {
                    val encoded = FrameCodec.encode(type, sid, payload, safeLen)
                    val ok = channel.send(DataChannel.Buffer(ByteBuffer.wrap(encoded), true))
                    if (!ok) {
                        log("[dc] aviso: channel.send devolvió false (type=${type.toInt() and 0xFF}, sid=$sid, len=${safeLen}B)")
                    }
                    ok
                }
            } catch (e: Exception) {
                log("[dc] send error (${e.javaClass.simpleName}): ${e.message}")
                false
            }
        }
    }

    fun stop(notifyDisconnected: Boolean = true) {
        if (!stopped.compareAndSet(false, true)) return
        val stopStartNs = System.nanoTime()
        log("[rtc] deteniendo motor (notifyDisconnected=$notifyDisconnected)...")
        scheduler?.shutdownNow()
        scheduler = null
        socksServer?.close()
        socksServer = null
        try {
            dc?.close()
        } catch (e: Exception) {
            log("[dc] aviso cerrando DataChannel: ${e.message}")
        }
        dc = null
        try {
            pc?.close()
        } catch (e: Exception) {
            log("[pc] aviso cerrando PeerConnection: ${e.message}")
        }
        pc = null
        try {
            factory?.dispose()
        } catch (e: Exception) {
            log("[rtc] aviso liberando PeerConnectionFactory: ${e.message}")
        }
        factory = null
        xmpp?.close()
        xmpp = null
        val stopMs = (System.nanoTime() - stopStartNs) / 1_000_000L
        log("[rtc] motor detenido completamente en ${stopMs}ms")
        if (notifyDisconnected) {
            onState(State.DISCONNECTED, "Desconectado")
        }
    }

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
        private val webrtcInitialized = AtomicBoolean(false)
    }
}
