package com.todusvpn.client.protocol

import android.util.Base64
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * Cliente XMPP mínimo compatible con TodusXmpp de xproto.py.
 */
class TodusXmpp(
    private val phone: String,
    private val jwt: String,
    private val resSuffix: String = "_Android",
    private val verifyTls: Boolean = false,
    private val host: String = "im.todus.cu",
    private val port: Int = 1756,
    private val log: (String) -> Unit = {},
) : Closeable {
    val resource: String = md5Hex(phone) + resSuffix
    val fullJid: String = "$phone@$host/$resource"

    @Volatile
    private var running = false
    private var socket: SSLSocket? = null
    private val sendLock = Any()
    private val readBuf = ByteArray(65536)
    private val buffer = StringBuilder()
    private var readerThread: Thread? = null

    var onMessage: ((body: String, fromJid: String, rawXml: String) -> Unit)? = null
    var onDisconnected: ((reason: String) -> Unit)? = null

    fun connect(timeoutMs: Int = 15000) {
        val totalStartNs = System.nanoTime()
        log("[xmpp] TCP conectando a $host:$port (timeout=${timeoutMs}ms, verifyTls=$verifyTls)...")
        val raw = Socket()
        raw.tcpNoDelay = true
        raw.connect(InetSocketAddress(host, port), timeoutMs)
        val tcpMs = (System.nanoTime() - totalStartNs) / 1_000_000L
        log("[xmpp] TCP conectado (${raw.remoteSocketAddress}) en ${tcpMs}ms")

        val factory = if (verifyTls) {
            SSLSocketFactory.getDefault() as SSLSocketFactory
        } else {
            createUnsafeSslFactory()
        }

        val tlsStartNs = System.nanoTime()
        val ssl = factory.createSocket(raw, host, port, true) as SSLSocket
        ssl.soTimeout = 1000
        ssl.startHandshake()
        socket = ssl
        val tlsMs = (System.nanoTime() - tlsStartNs) / 1_000_000L
        log("[xmpp] TLS OK (${ssl.session.protocol} / ${ssl.session.cipherSuite}) en ${tlsMs}ms")

        log("[xmpp] -> stream #1 abierto (o='$host')")
        sendRaw("<stream:stream xmlns='jc' o='$host' xmlns:stream='x1' v='1.0'>")
        val feat1 = waitFor(listOf("<stream:features"), 15000)
        log("[xmpp] <- features #1 (${feat1.length} chars)")

        val plainBytes = "\u0000$phone\u0000$jwt".toByteArray(StandardCharsets.UTF_8)
        val authB64 = Base64.encodeToString(plainBytes, Base64.NO_WRAP)
        log("[xmpp] -> auth PLAIN (payload=${authB64.length} chars base64, credenciales ocultas)")
        sendRaw("<ah xmlns='ah:ns' e='PLAIN'>$authB64</ah>")

        val authRes = waitFor(listOf("<ok", "<not-authorized", "<failure"), 15000)
        val tailAfterOk = authRes.substringAfter("<ok", authRes)
        if (tailAfterOk.contains("<not-authorized") || authRes.contains("<failure")) {
            log("[xmpp] <- auth rechazada (${authRes.length} chars)")
            throw IllegalStateException("Autenticación XMPP rechazada: ${authRes.takeLast(200)}")
        }
        log("[xmpp] <- auth <ok> recibida")

        log("[xmpp] -> stream #2 abierto")
        sendRaw("<stream:stream xmlns='jc' o='$host' xmlns:stream='x1' v='1.0'>")
        val feat2 = waitFor(listOf("<stream:features"), 15000)
        log("[xmpp] <- features #2 (${feat2.length} chars)")

        val bindId = randomId(12)
        sendRaw("<iq i='$bindId' t='set'><b1 xmlns='x4'><re>$resource</re></b1></iq>")
        sendRaw("<p/>")
        log("[xmpp] -> bind recurso '$resource' (iq=$bindId) y presencia <p/>")

        running = true
        readerThread = thread(start = true, isDaemon = true, name = "todus-xmpp-reader") {
            readLoop()
        }
        val totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L
        log("[xmpp] conectado y escuchando como $fullJid (total=${totalMs}ms)")
    }

    fun sendMessage(toJid: String, body: String) {
        val cmdTag = body.substringBefore(':').take(20)
        val msgId = randomId(16)
        val escaped = xmlEscape(body)
        val stanza = "<m o='$toJid' t='c' i='$msgId' xmlns='jc'><k xmlns='x8'/><b>$escaped</b></m>"
        sendRaw(stanza)
        log("[xmpp] -> <m> id=$msgId tag=$cmdTag len=${body.length} to=$toJid")
    }

    private fun sendRaw(data: String) {
        val s = socket ?: throw IllegalStateException("Socket XMPP no inicializado")
        synchronized(sendLock) {
            val out = s.getOutputStream()
            out.write(data.toByteArray(StandardCharsets.UTF_8))
            out.flush()
        }
    }

    private fun readSome(timeoutMs: Int): String {
        val s = socket ?: return ""
        s.soTimeout = timeoutMs
        return try {
            val read = s.getInputStream().read(readBuf)
            if (read <= 0) {
                if (read == -1) throw IllegalStateException("Conexión XMPP cerrada por el servidor")
                ""
            } else {
                String(readBuf, 0, read, StandardCharsets.UTF_8)
            }
        } catch (_: SocketTimeoutException) {
            ""
        }
    }

    private fun waitFor(needles: List<String>, timeoutMs: Long): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        val acc = StringBuilder()
        while (System.currentTimeMillis() < deadline) {
            val chunk = readSome(500)
            if (chunk.isNotEmpty()) {
                acc.append(chunk)
                val current = acc.toString()
                if (needles.any { current.contains(it) }) {
                    return current
                }
            }
        }
        throw IllegalStateException("Timeout esperando $needles; recibido='${acc.toString().take(250)}'")
    }

    private fun readLoop() {
        var lastPingNs = System.nanoTime()
        val pingIntervalNs = 30_000_000_000L
        while (running) {
            try {
                val chunk = readSome(500)
                if (chunk.isNotEmpty()) {
                    buffer.append(chunk)
                    drainStanzas()
                }
                val nowNs = System.nanoTime()
                if (nowNs - lastPingNs > pingIntervalNs) {
                    sendRaw(" ")
                    lastPingNs = nowNs
                    log("[xmpp] -> keepalive enviado (30s)")
                }
            } catch (e: Exception) {
                if (running) {
                    val reason = e.message ?: e.javaClass.simpleName
                    log("[xmpp] reader terminó (${e.javaClass.simpleName}): $reason")
                    running = false
                    onDisconnected?.invoke(reason)
                }
                break
            }
        }
    }

    private fun drainStanzas() {
        if (buffer.isEmpty()) return
        val snapshot = buffer.toString()
        val totalLen = snapshot.length
        var cursor = 0
        while (cursor < totalLen) {
            val match = TAG_START_REGEX.find(snapshot, cursor)
            if (match == null) {
                if (totalLen - cursor > 200_000) {
                    log("[xmpp] aviso: buffer sin stanza >200KB (${totalLen - cursor} chars), limpiando")
                    cursor = totalLen
                }
                break
            }
            if (match.range.first > cursor) {
                cursor = match.range.first
            }
            val tag = match.groupValues[1]
            val headEnd = snapshot.indexOf('>', cursor)
            if (headEnd < 0) break

            if (tag == "presence" || (headEnd > cursor && snapshot[headEnd - 1] == '/')) {
                val len = headEnd + 1 - cursor
                if (tag == "iq") {
                    log("[xmpp] <- <$tag/> (${len} chars)")
                }
                cursor = headEnd + 1
                continue
            }
            val closeTag = "</$tag>"
            val closeIdx = snapshot.indexOf(closeTag, headEnd + 1)
            if (closeIdx < 0) break

            val elemEnd = closeIdx + closeTag.length
            if (tag == "m") {
                val elem = snapshot.substring(cursor, elemEnd)
                val body = extractBody(elem)
                if (body != null) {
                    val fromJid = FROM_REGEX.find(elem)?.groupValues?.get(1)
                        ?: TO_REGEX.find(elem)?.groupValues?.get(1)
                        ?: ""
                    val cmdTag = body.substringBefore(':').take(20)
                    log("[xmpp] <- <m> tag=$cmdTag len=${body.length} from=$fromJid")
                    try {
                        onMessage?.invoke(body, fromJid, elem)
                    } catch (e: Exception) {
                        log("[xmpp] error en onMessage: ${e.message}")
                    }
                } else {
                    log("[xmpp] <- <m> sin <body> (${elem.length} chars)")
                }
            } else if (tag == "iq") {
                log("[xmpp] <- <iq> (${elemEnd - cursor} chars)")
            }
            cursor = elemEnd
        }
        if (cursor > 0) {
            if (cursor >= totalLen) {
                buffer.setLength(0)
            } else {
                buffer.delete(0, cursor)
            }
        }
    }

    override fun close() {
        val wasRunning = running
        running = false
        if (wasRunning) {
            try {
                sendRaw("</stream:stream>")
                log("[xmpp] -> </stream:stream> enviado")
            } catch (e: Exception) {
                log("[xmpp] aviso enviando cierre de stream: ${e.message}")
            }
        }
        try {
            socket?.close()
            if (wasRunning) {
                log("[xmpp] socket cerrado")
            }
        } catch (e: Exception) {
            log("[xmpp] aviso cerrando socket: ${e.message}")
        }
        socket = null
    }

    companion object {
        private const val ALPHA = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        private val RNG = SecureRandom()
        private val TAG_START_REGEX = Regex("<(m|iq|presence)\\b")
        private val BODY_REGEX = Regex("<b\\b[^>]*>(.*?)</b>", setOf(RegexOption.DOT_MATCHES_ALL))
        private val FROM_REGEX = Regex("\\bf=['\"]([^'\"]+)['\"]")
        private val TO_REGEX = Regex("\\bo=['\"]([^'\"]+)['\"]")

        fun md5Hex(input: String): String {
            val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun randomId(length: Int): String {
            val sb = StringBuilder(length)
            repeat(length) { sb.append(ALPHA[RNG.nextInt(ALPHA.length)]) }
            return sb.toString()
        }

        fun xmlEscape(s: String): String = s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("'", "&apos;")
            .replace("\"", "&quot;")

        fun xmlUnescape(s: String): String = s
            .replace("&apos;", "'")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")

        private fun extractBody(xml: String): String? {
            val m = BODY_REGEX.find(xml) ?: return null
            return xmlUnescape(m.groupValues[1])
        }

        private fun createUnsafeSslFactory(): SSLSocketFactory {
            val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            })
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, trustAll, SecureRandom())
            return ctx.socketFactory
        }
    }
}
