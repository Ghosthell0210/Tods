package com.todusvpn.client.protocol

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Replica auth_token() de xproto.py:
 * POST https://auth.todus.cu/v2/auth/token con protobuf (field 1=phone, field 2=secret).
 */
object TodusAuth {
    private const val AUTH_URL = "https://auth.todus.cu/v2/auth/token"
    private val JWT_REGEX = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")

    private fun pbField(num: Int, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((num shl 3) or 2)
        var n = data.size
        while (n > 127) {
            out.write((n and 0x7F) or 0x80)
            n = n ushr 7
        }
        out.write(n)
        out.write(data)
        return out.toByteArray()
    }

    fun fetchToken(
        phone: String,
        secret: String,
        timeoutMs: Int = 25000,
        log: (String) -> Unit = {},
    ): String {
        val startedNs = System.nanoTime()
        val body = ByteArrayOutputStream().apply {
            write(pbField(1, phone.toByteArray(StandardCharsets.UTF_8)))
            write(pbField(2, secret.toByteArray(StandardCharsets.UTF_8)))
        }.toByteArray()

        log("[auth] POST $AUTH_URL (protobuf=${body.size}B, timeout=${timeoutMs}ms, secretLen=${secret.length})")
        val conn = (URL(AUTH_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("content-type", "application/octet-stream")
            setRequestProperty("user-agent", "ToDus 2.1.1")
        }

        try {
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseBytes = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (total < MAX_RESPONSE_BYTES) {
                    val read = input.read(buf, 0, (MAX_RESPONSE_BYTES - total).coerceAtMost(buf.size))
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                }
                out.toByteArray()
            } ?: ByteArray(0)
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
            val responseText = String(responseBytes, StandardCharsets.ISO_8859_1)

            log("[auth] respuesta HTTP $code (${responseBytes.size}B en ${elapsedMs}ms)")
            if (code != 200) {
                val safeErr = JWT_REGEX.replace(responseText.take(200), "[JWT_OCULTO]")
                throw IllegalStateException("Auth HTTP $code: $safeErr")
            }

            val match = JWT_REGEX.find(responseText)
                ?: throw IllegalStateException("La respuesta de auth no contiene un JWT válido")
            log("[auth] JWT extraído correctamente (${match.value.length} chars)")
            return match.value
        } catch (e: Exception) {
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
            val safeMsg = JWT_REGEX.replace(e.message ?: e.javaClass.simpleName, "[JWT_OCULTO]")
            log("[auth] fallo tras ${elapsedMs}ms (${e.javaClass.simpleName}): $safeMsg")
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private const val MAX_RESPONSE_BYTES = 262_144
}
