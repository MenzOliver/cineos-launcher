package br.com.cineos.launcher.catalog

import java.io.BufferedInputStream
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Temporary local HTTP only. The dialog discloses that HTTP requires a trusted home LAN. */
internal class LocalPairingServer(
    address: Inet4Address,
    private val onLocalNetwork: (InetAddress) -> Boolean,
    private val networkAvailable: () -> Boolean,
    private val english: Boolean,
    private val validateAndSave: suspend (String, ((() -> Boolean) -> Boolean)) -> Boolean,
    private val completed: () -> Unit,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    lifetimeMs: Long = 5 * 60_000L,
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val secret = ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private val path = "/pair/$secret"
    private val expiresAt = now() + lifetimeMs
    private val listener = ServerSocket().apply {
        reuseAddress = false
        try {
            bind(InetSocketAddress(address, 0), 4)
            soTimeout = 500
        } catch (error: Exception) {
            close()
            throw error
        }
    }
    private val host = "${address.hostAddress}:${listener.localPort}"
    val url = "http://$host$path"
    private val origin = "http://$host"
    @Volatile private var closed = false
    @Volatile private var used = false
    @Volatile private var client: Socket? = null
    private var attempts = 0

    fun remainingMillis(): Long = (expiresAt - now()).coerceAtLeast(0)
    fun available(): Boolean = !closed && !used && remainingMillis() > 0 && networkAvailable()
    fun ended(): Boolean = closed && !used
    fun consumed(): Boolean = used

    fun start() {
        scope.launch {
            try {
                while (available()) {
                    val socket = try { listener.accept() }
                    catch (_: java.net.SocketTimeoutException) { continue }
                    catch (_: java.io.IOException) { break }
                    synchronized(lock) {
                        if (!available()) socket.close() else client = socket
                    }
                    try {
                        if (!socket.isClosed && onLocalNetwork(socket.inetAddress)) {
                            socket.soTimeout = 1500
                            serve(socket)
                        }
                    } catch (_: Exception) {
                        // Intentionally never log requests, which contain credentials.
                    } finally {
                        runCatching { socket.close() }
                        synchronized(lock) { if (client === socket) client = null }
                    }
                    if (used) {
                        completed()
                        break
                    }
                }
            } finally {
                close()
            }
        }
    }

    /** No persistence may begin after timeout, cancellation, network change or consumption. */
    private fun commitOnce(persist: () -> Boolean): Boolean = synchronized(lock) {
        if (!available()) return@synchronized false
        val saved = persist()
        if (saved) {
            used = true
            runCatching { listener.close() }
        }
        saved
    }

    private suspend fun serve(socket: Socket) {
        val input = BufferedInputStream(socket.getInputStream())
        val readDeadline = minOf(now() + 5000L, expiresAt)
        fun readByte(): Int {
            if (now() >= readDeadline || closed) throw java.io.IOException("Request expired")
            return input.read()
        }
        fun line(): String {
            val buffer = java.io.ByteArrayOutputStream()
            while (buffer.size() < 4096) {
                val b = readByte()
                if (b < 0) throw java.io.EOFException()
                if (b == 13) {
                    if (readByte() != 10) throw java.io.IOException("Invalid request")
                    return buffer.toString("US-ASCII")
                }
                if (b < 32 || b > 126) throw java.io.IOException("Invalid request")
                buffer.write(b)
            }
            throw java.io.IOException("Request too large")
        }
        val request = line().split(' ')
        if (request.size != 3 || request[2] !in setOf("HTTP/1.0", "HTTP/1.1")) return reply(socket, 400, message(false))
        val headers = mutableMapOf<String, String>()
        var headerBytes = 0
        var finished = false
        repeat(40) {
            if (!finished) {
                val current = line()
                if (current.isEmpty()) finished = true
                else {
                    headerBytes += current.length
                    val colon = current.indexOf(':')
                    if (headerBytes > 10240 || colon <= 0) throw java.io.IOException("Invalid headers")
                    val key = current.substring(0, colon).lowercase(java.util.Locale.ROOT)
                    if (!key.matches(Regex("[a-z0-9-]+")) || key in headers) throw java.io.IOException("Invalid headers")
                    headers[key] = current.substring(colon + 1).trim()
                }
            }
        }
        if (!finished || headers["host"] != host || headers.containsKey("transfer-encoding")) return reply(socket, 400, message(false))
        if (!available()) return reply(socket, 410, message(false))
        if (!MessageDigest.isEqual(request[1].toByteArray(StandardCharsets.US_ASCII), path.toByteArray(StandardCharsets.US_ASCII))) return reply(socket, 404, message(false))
        if (request[0] == "GET" && (headers["content-length"] == null || headers["content-length"] == "0")) return reply(socket, 200, page())
        if (request[0] != "POST") return reply(socket, 405, message(false))
        if (headers["origin"] != origin || headers["sec-fetch-site"]?.let { it != "same-origin" } == true) return reply(socket, 403, message(false))
        if (headers["content-type"]?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT) != "application/x-www-form-urlencoded") return reply(socket, 415, message(false))
        val length = headers["content-length"]?.toIntOrNull()
        if (length == null || length !in 1..12294) return reply(socket, 413, message(false))
        if (++attempts > 8) {
            reply(socket, 429, message(false))
            close()
            return
        }
        val bytes = ByteArray(length)
        try {
            for (i in bytes.indices) {
                val b = readByte()
                if (b < 0) throw java.io.EOFException()
                bytes[i] = b.toByte()
            }
            val form = bytes.toString(StandardCharsets.UTF_8)
            if (!form.startsWith("token=") || '&' in form) return reply(socket, 400, message(false))
            val token = try { URLDecoder.decode(form.substring(6), "UTF-8").trim().removePrefix("Bearer ").trim() }
            catch (_: IllegalArgumentException) { return reply(socket, 400, message(false)) }
            if (!token.matches(Regex("[A-Za-z0-9._-]{1,4096}"))) return reply(socket, 400, page(error = true))
            withTimeoutOrNull(remainingMillis().coerceAtMost(30000L).coerceAtLeast(1L)) {
                validateAndSave(token, ::commitOnce)
            }
            if (used) reply(socket, 200, message(true))
            else if (available()) reply(socket, 422, page(error = true))
            else reply(socket, 410, message(false))
        } finally {
            bytes.fill(0)
        }
    }

    private fun reply(socket: Socket, code: Int, html: String) {
        val bytes = html.toByteArray(StandardCharsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"
            405 -> "Method Not Allowed"; 410 -> "Gone"; 413 -> "Content Too Large"
            415 -> "Unsupported Media Type"; 422 -> "Unprocessable Content"; 429 -> "Too Many Requests"
            else -> "Error"
        }
        val headers = "HTTP/1.1 $code $reason\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
            "Connection: close\r\nCache-Control: no-store, max-age=0\r\nPragma: no-cache\r\n" +
            "Referrer-Policy: origin\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\n" +
            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'\r\n\r\n"
        socket.getOutputStream().apply {
            write(headers.toByteArray(StandardCharsets.US_ASCII))
            write(bytes)
            flush()
        }
    }

    private fun wrap(content: String) = """<!doctype html><html lang="${if (english) "en" else "pt-BR"}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>CineOS</title><style>
        *{box-sizing:border-box}body{background:#10151e;color:#f3f4f6;font:16px system-ui,sans-serif;margin:0 auto;max-width:560px;padding:24px}h1{font-size:28px}a{color:#93c5fd}label{display:block;font-weight:bold;margin-top:20px}input,button{width:100%;padding:14px;font:inherit;border:0;border-radius:10px;margin-top:10px}input{background:#fff;color:#111}button{background:#e5e7eb;color:#111;font-weight:bold}small{color:#cbd5e1}li{margin:12px 0}
        </style></head><body><h1>CineOS</h1>$content</body></html>"""

    private fun page(error: Boolean = false): String = wrap(if (english) """
        <h2>Connect your TMDB catalog</h2><p>Use only your trusted home Wi-Fi. This local HTTP connection is not encrypted.</p>
        <ol><li>Open <a href="https://www.themoviedb.org/settings/api" target="_blank" rel="noopener noreferrer">TMDB API settings</a> and sign in or create your account on TMDB.</li><li>Request your own API access for personal use and copy the <strong>API Read Access Token</strong> (not the shorter API Key). If the registration page is difficult to use on your phone, request the desktop site in your browser.</li><li>Return here and paste only the token below.</li></ol>
        ${if (error) "<p>Could not validate that token. Check it and try again while the TV shows the QR code.</p>" else ""}
        <form method="post" autocomplete="off"><label for="token">API Read Access Token</label><input id="token" name="token" type="password" maxlength="4096" required autocomplete="off" autocapitalize="none" spellcheck="false"><button type="submit">Connect TV</button></form><p><small>Sent directly to your TV. The session expires in five minutes. If time runs out, open another code on the TV: the token you copied is still good. Never enter your TMDB password here.</small></p>
    """ else """
        <h2>Conecte seu catálogo TMDB</h2><p>Use somente sua rede doméstica confiável. Esta conexão HTTP local não é criptografada.</p>
        <ol><li>Abra as <a href="https://www.themoviedb.org/settings/api" target="_blank" rel="noopener noreferrer">configurações de API do TMDB</a> e entre ou crie sua conta no próprio TMDB.</li><li>Solicite seu acesso para uso pessoal e copie o <strong>API Read Access Token</strong> (não a API Key mais curta). Se a página for difícil de usar no celular, solicite o site para computador no navegador.</li><li>Volte aqui e cole apenas o token abaixo.</li></ol>
        ${if (error) "<p>Não foi possível validar o token. Confira e tente novamente enquanto a TV exibe o QR Code.</p>" else ""}
        <form method="post" autocomplete="off"><label for="token">API Read Access Token</label><input id="token" name="token" type="password" maxlength="4096" required autocomplete="off" autocapitalize="none" spellcheck="false"><button type="submit">Conectar TV</button></form><p><small>Enviado diretamente à sua TV. A sessão expira em cinco minutos. Se o tempo acabar, abra outro código na TV: o token que você copiou continua valendo. Nunca digite sua senha do TMDB aqui.</small></p>
    """)

    private fun message(success: Boolean) = wrap(if (english) {
        if (success) "<h2>Connected!</h2><p>You can close this page and return to the TV.</p>" else "<h2>Pairing unavailable</h2><p>Start a new session on the TV.</p>"
    } else {
        if (success) "<h2>Conectado!</h2><p>Você pode fechar esta página e voltar à TV.</p>" else "<h2>Pareamento indisponível</h2><p>Inicie uma nova sessão na TV.</p>"
    })

    override fun close() {
        synchronized(lock) {
            closed = true
            runCatching { listener.close() }
            runCatching { client?.close() }
        }
        scope.cancel()
    }
}
