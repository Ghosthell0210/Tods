package com.todusvpn.client.vpn

import com.todusvpn.client.protocol.FrameCodec
import java.io.Closeable
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Proxy SOCKS5 local (RFC 1928, solo TCP CONNECT) que multiplexa cada conexión
 * como un stream (sid) sobre el DataChannel "todus-vpn" de rtcvpn_server.py.
 */
class LocalSocks5Server(
    private val port: Int,
    private val sendFrame: (type: Byte, sid: Long, payload: ByteArray, length: Int) -> Boolean,
    private val log: (String) -> Unit,
) : Closeable {
    private data class OpenResult(val ok: Boolean, val error: String = "")

    private class StreamState(
        val socket: Socket,
        val output: OutputStream,
        val openFuture: CompletableFuture<OpenResult> = CompletableFuture(),
        val outputLock: Any = Any(),
        var target: String = "",
        val createdNs: Long = System.nanoTime(),
        val streamTxBytes: AtomicLong = AtomicLong(0L),
        val streamRxBytes: AtomicLong = AtomicLong(0L),
        @Volatile var closeReason: String = "closed",
        var replySent: Boolean = false,
        var earlyDataBytes: Int = 0,
        val earlyData: ArrayList<ByteArray> = ArrayList(),
        @Volatile var closed: Boolean = false,
    )

    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "socks5-worker").apply { isDaemon = true }
    }
    private val nextSid = AtomicLong(1L)
    private val totalAccepted = AtomicLong(0L)
    private val streams = ConcurrentHashMap<Long, StreamState>()
    private val txBytes = AtomicLong(0L)
    private val rxBytes = AtomicLong(0L)

    fun getTxBytes(): Long = txBytes.get()
    fun getRxBytes(): Long = rxBytes.get()
    fun getActiveStreamCount(): Int = streams.size

    fun start() {
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress("127.0.0.1", port), 64)
        serverSocket = ss
        running = true
        log("[socks5] escuchando en 127.0.0.1:$port (backlog=64, solo TCP)")

        executor.execute {
            while (running) {
                try {
                    val client = ss.accept()
                    client.tcpNoDelay = true
                    totalAccepted.incrementAndGet()
                    executor.execute { handleClient(client) }
                } catch (e: Exception) {
                    if (running) {
                        log("[socks5] accept error (${e.javaClass.simpleName}): ${e.message}")
                    }
                    break
                }
            }
        }
    }

    fun onRemoteFrame(frame: FrameCodec.Frame) {
        when (frame.type) {
            FrameCodec.TYPE_OPEN_OK -> {
                val st = streams[frame.sid]
                if (st != null) {
                    val openMs = (System.nanoTime() - st.createdNs) / 1_000_000L
                    log("[socks5] <- OPEN_OK sid=${frame.sid} target=${st.target} (${openMs}ms)")
                    st.openFuture.complete(OpenResult(ok = true))
                } else {
                    log("[socks5] aviso: OPEN_OK para sid desconocido=${frame.sid}")
                }
            }
            FrameCodec.TYPE_OPEN_ERROR -> {
                val msg = if (frame.payload.size > 1) {
                    String(frame.payload, 1, frame.payload.size - 1, StandardCharsets.UTF_8)
                } else {
                    "OPEN_ERROR"
                }
                val code = frame.payload.firstOrNull()?.toInt()?.and(0xFF) ?: 1
                val st = streams[frame.sid]
                if (st != null) {
                    val openMs = (System.nanoTime() - st.createdNs) / 1_000_000L
                    log("[socks5] <- OPEN_ERROR sid=${frame.sid} target=${st.target} code=$code (${openMs}ms): $msg")
                    st.openFuture.complete(
                        OpenResult(ok = false, error = "Error remoto ($code): $msg")
                    )
                } else {
                    log("[socks5] aviso: OPEN_ERROR para sid desconocido=${frame.sid} code=$code")
                }
            }
            FrameCodec.TYPE_DATA -> {
                val st = streams[frame.sid] ?: run {
                    log("[socks5] aviso: DATA para sid cerrado/desconocido=${frame.sid} (${frame.payload.size}B)")
                    return
                }
                if (st.closed) return
                try {
                    synchronized(st.outputLock) {
                        if (st.closed) return
                        if (!st.replySent) {
                            if (st.earlyDataBytes + frame.payload.size > MAX_EARLY_DATA_BYTES) {
                                throw IllegalStateException("Buffer previo a SOCKS5 lleno")
                            }
                            st.earlyData.add(frame.payload)
                            st.earlyDataBytes += frame.payload.size
                        } else {
                            st.output.write(frame.payload)
                            st.output.flush()
                            val n = frame.payload.size.toLong()
                            st.streamRxBytes.addAndGet(n)
                            rxBytes.addAndGet(n)
                        }
                    }
                } catch (e: Exception) {
                    log("[socks5] error escribiendo DATA en sid=${frame.sid}: ${e.message}")
                    closeStream(frame.sid, notifyRemote = true, reason = "local_write_error")
                }
            }
            FrameCodec.TYPE_CLOSE -> {
                closeStream(frame.sid, notifyRemote = false, reason = "remote_close")
            }
            else -> {
                log("[socks5] aviso: frame tipo desconocido=${frame.type.toInt() and 0xFF} sid=${frame.sid} len=${frame.payload.size}")
            }
        }
    }

    fun closeAllStreams() {
        val ids = streams.keys.toList()
        if (ids.isNotEmpty()) {
            log("[socks5] cerrando ${ids.size} stream(s) activo(s)...")
        }
        for (sid in ids) {
            closeStream(sid, notifyRemote = false, reason = "global_close")
        }
    }

    private fun handleClient(client: Socket) {
        var sid = -1L
        var closeReason = "local_eof"
        try {
            client.soTimeout = 25_000
            val input = DataInputStream(client.getInputStream())
            val output = client.getOutputStream()

            // Saludo SOCKS5
            val ver = input.readUnsignedByte()
            if (ver != 0x05) {
                log("[socks5] rechazo: versión inválida 0x${ver.toString(16)} desde puerto ${client.port}")
                client.close()
                return
            }
            val nMethods = input.readUnsignedByte()
            val methods = ByteArray(nMethods)
            input.readFully(methods)
            // Sin autenticación (0x00)
            output.write(byteArrayOf(0x05, 0x00))
            output.flush()

            // Solicitud CONNECT
            val reqVer = input.readUnsignedByte()
            val cmd = input.readUnsignedByte()
            input.readUnsignedByte() // RSV
            val atyp = input.readUnsignedByte()
            if (reqVer != 0x05 || cmd != 0x01) {
                log("[socks5] rechazo: comando no soportado ver=$reqVer cmd=0x${cmd.toString(16)}")
                sendReply(output, 0x07) // Command not supported
                client.close()
                return
            }

            val atypLabel: String
            val host = when (atyp) {
                0x01 -> {
                    atypLabel = "IPv4"
                    val addr = ByteArray(4)
                    input.readFully(addr)
                    InetAddress.getByAddress(addr).hostAddress ?: ""
                }
                0x03 -> {
                    atypLabel = "DOM"
                    val len = input.readUnsignedByte()
                    val name = ByteArray(len)
                    input.readFully(name)
                    String(name, StandardCharsets.UTF_8)
                }
                0x04 -> {
                    atypLabel = "IPv6"
                    val addr = ByteArray(16)
                    input.readFully(addr)
                    val ip6 = InetAddress.getByAddress(addr).hostAddress ?: ""
                    "[$ip6]"
                }
                else -> {
                    log("[socks5] rechazo: tipo de dirección inválido atyp=0x${atyp.toString(16)}")
                    sendReply(output, 0x08) // Address type not supported
                    client.close()
                    return
                }
            }
            val targetPort = input.readUnsignedShort()
            if (host.isBlank() || targetPort !in 1..65535) {
                log("[socks5] rechazo: destino inválido '$host:$targetPort'")
                sendReply(output, 0x04) // Host unreachable / invalid target
                client.close()
                return
            }
            val target = "$host:$targetPort"

            sid = nextSid.getAndIncrement()
            val state = StreamState(client, output, target = target)
            streams[sid] = state
            log("[socks5] -> OPEN sid=$sid [$atypLabel] $target (activas=${streams.size})")

            val targetBytes = target.toByteArray(StandardCharsets.UTF_8)
            val sentOpen = sendFrame(
                FrameCodec.TYPE_OPEN,
                sid,
                targetBytes,
                targetBytes.size,
            )
            if (!sentOpen) {
                log("[socks5] fallo enviando OPEN sid=$sid $target (canal no abierto)")
                sendReply(output, 0x01)
                closeStream(sid, notifyRemote = false, reason = "open_send_fail")
                return
            }

            val openRes = try {
                state.openFuture.get(22, TimeUnit.SECONDS)
            } catch (_: Exception) {
                OpenResult(ok = false, error = "Timeout abriendo $target")
            }

            if (!openRes.ok) {
                log("[socks5] sid=$sid $target fallo: ${openRes.error}")
                sendReply(output, 0x05)
                closeStream(sid, notifyRemote = false, reason = "open_error")
                return
            }

            synchronized(state.outputLock) {
                if (state.closed) return
                sendReply(output, 0x00)
                state.replySent = true
                if (state.earlyData.isNotEmpty()) {
                    var flushed = 0L
                    for (chunk in state.earlyData) {
                        output.write(chunk)
                        flushed += chunk.size.toLong()
                    }
                    output.flush()
                    state.earlyData.clear()
                    state.earlyDataBytes = 0
                    state.streamRxBytes.addAndGet(flushed)
                    rxBytes.addAndGet(flushed)
                    log("[socks5] sid=$sid vaciados ${flushed}B previos a reply")
                }
            }
            client.soTimeout = 0

            val buf = ByteArray(FrameCodec.MAX_CHUNK)
            while (running && !state.closed) {
                val read = input.read(buf)
                if (read <= 0) break
                if (!sendFrame(FrameCodec.TYPE_DATA, sid, buf, read)) {
                    closeReason = "data_send_fail"
                    break
                }
                val n = read.toLong()
                state.streamTxBytes.addAndGet(n)
                txBytes.addAndGet(n)
            }
        } catch (e: Exception) {
            closeReason = "io_error:${e.javaClass.simpleName}"
            if (sid < 0 && running) {
                log("[socks5] error en handshake local (${e.javaClass.simpleName}): ${e.message}")
            }
        } finally {
            if (sid >= 0) {
                closeStream(sid, notifyRemote = true, reason = closeReason)
            } else {
                try {
                    client.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun closeStream(sid: Long, notifyRemote: Boolean, reason: String) {
        val st = streams.remove(sid) ?: return
        if (st.closed) return
        st.closed = true
        st.closeReason = reason
        st.openFuture.cancel(false)
        try {
            st.socket.close()
        } catch (_: Exception) {
        }
        val durMs = (System.nanoTime() - st.createdNs) / 1_000_000L
        log(
            "[socks5] cierre sid=$sid ${st.target} motivo=$reason " +
                "dur=${durMs}ms tx=${st.streamTxBytes.get()}B rx=${st.streamRxBytes.get()}B " +
                "(activas=${streams.size})"
        )
        if (notifyRemote) {
            sendFrame(FrameCodec.TYPE_CLOSE, sid, EMPTY_BYTES, 0)
        }
    }

    private fun sendReply(output: OutputStream, status: Int) {
        try {
            output.write(byteArrayOf(0x05, status.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
        } catch (e: Exception) {
            if (running) {
                log("[socks5] aviso enviando reply status=$status: ${e.message}")
            }
        }
    }

    override fun close() {
        val wasRunning = running
        running = false
        closeAllStreams()
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            log("[socks5] aviso cerrando ServerSocket: ${e.message}")
        }
        serverSocket = null
        executor.shutdownNow()
        if (wasRunning) {
            log("[socks5] detenido (aceptadas=${totalAccepted.get()}, tx=${txBytes.get()}B, rx=${rxBytes.get()}B)")
        }
    }

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
        private const val MAX_EARLY_DATA_BYTES = 1_048_576
    }
}
