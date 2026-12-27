package br.com.cineos.launcher.catalog

import java.net.InetAddress
import java.net.Inet4Address
import java.net.Socket
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test

/** Real TCP exchanges with dummy credentials only. No TMDB call or Android storage. */
class LocalPairingServerTest {
    private val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address

    private fun server(
        count: AtomicInteger,
        done: CountDownLatch = CountDownLatch(1),
        clock: () -> Long = { System.nanoTime() / 1_000_000L },
        duration: Long = 300_000,
        valid: () -> Boolean = { true },
    ) = LocalPairingServer(loopback, { it == loopback }, valid, true, { token, commit ->
        token == "dummy-token" && commit { count.incrementAndGet(); true }
    }, { done.countDown() }, clock, duration).also { it.start() }

    private fun request(server: LocalPairingServer, method: String = "GET", path: String? = null,
                        host: String? = null, origin: String? = null, form: String? = null): String {
        val uri = URI(server.url)
        Socket(uri.host, uri.port).use { socket ->
            socket.soTimeout = 3500
            val body = form?.toByteArray(Charsets.UTF_8)
            val headers = buildString {
                append("$method ${path ?: uri.rawPath} HTTP/1.1\r\nHost: ${host ?: uri.authority}\r\nConnection: close\r\n")
                if (origin != null) append("Origin: $origin\r\n")
                if (body != null) append("Content-Type: application/x-www-form-urlencoded\r\nContent-Length: ${body.size}\r\n")
                append("\r\n")
            }
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.US_ASCII))
                if (body != null) write(body)
                flush()
            }
            return socket.getInputStream().bufferedReader().readText()
        }
    }

    @Test fun validSessionRejectsAttacksAndConsumesOnce() {
        val count = AtomicInteger()
        val done = CountDownLatch(1)
        server(count, done).use { s ->
            val uri = URI(s.url)
            val origin = "http://${uri.authority}"
            val page = request(s)
            assertTrue(page.startsWith("HTTP/1.1 200"))
            assertTrue(page.contains("Cache-Control: no-store"))
            assertTrue(page.contains("API Read Access Token"))
            assertTrue(request(s, path = "/pair/wrong").startsWith("HTTP/1.1 404"))
            assertTrue(request(s, host = "other.invalid").startsWith("HTTP/1.1 400"))
            assertTrue(request(s, "POST", origin = "https://other.invalid", form = "token=dummy-token").startsWith("HTTP/1.1 403"))
            assertTrue(request(s, "POST", origin = origin, form = "token=wrong").startsWith("HTTP/1.1 422"))
            assertEquals(0, count.get())
            val success = request(s, "POST", origin = origin, form = "token=dummy-token")
            assertTrue(success.startsWith("HTTP/1.1 200"))
            assertFalse(success.contains("dummy-token"))
            assertTrue(done.await(2, TimeUnit.SECONDS))
            assertEquals(1, count.get())
            assertTrue(runCatching { request(s, "POST", origin = origin, form = "token=dummy-token") }.isFailure)
        }
    }

    @Test fun expiryAndCancelCloseListener() {
        val count = AtomicInteger()
        val clock = AtomicLong(100)
        server(count, clock = clock::get, duration = 100).use { s ->
            clock.set(201)
            assertFalse(s.available())
            Thread.sleep(700)
            assertTrue(runCatching { request(s) }.isFailure)
            assertEquals(0, count.get())
        }
        val s = server(count)
        s.close()
        assertTrue(runCatching { request(s) }.isFailure)
        assertEquals(0, count.get())
    }

    @Test fun networkLossRejectsPendingSession() {
        val connected = java.util.concurrent.atomic.AtomicBoolean(true)
        val count = AtomicInteger()
        server(count, valid = connected::get).use { s ->
            connected.set(false)
            assertFalse(s.available())
            Thread.sleep(700)
            assertTrue(runCatching { request(s) }.isFailure)
            assertEquals(0, count.get())
        }
    }

    @Test fun cancellationDuringValidationPreventsPersistence() {
        val count = AtomicInteger()
        val started = CountDownLatch(1)
        val attempted = CountDownLatch(1)
        val s = LocalPairingServer(loopback, { it == loopback }, { true }, true, { _, commit ->
            started.countDown()
            // Model a validation call which finishes after the dialog was cancelled.
            try { delay(1000) } finally { commit { count.incrementAndGet(); true }; attempted.countDown() }
            false
        }, {}).also { it.start() }
        try {
            val origin = "http://${URI(s.url).authority}"
            val worker = Thread { runCatching { request(s, "POST", origin = origin, form = "token=dummy-token") } }.apply { start() }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            s.close()
            assertTrue(attempted.await(2, TimeUnit.SECONDS))
            worker.join(3000)
            assertEquals(0, count.get())
        } finally { s.close() }
    }

    @Test fun simultaneousSubmissionsCannotSaveTwice() {
        val count = AtomicInteger()
        val started = CountDownLatch(1)
        val release = java.util.concurrent.atomic.AtomicBoolean(false)
        val finished = CountDownLatch(1)
        val s = LocalPairingServer(loopback, { it == loopback }, { true }, true, { _, commit ->
            started.countDown()
            while (!release.get()) delay(10)
            commit { count.incrementAndGet(); true }
        }, { finished.countDown() }).also { it.start() }
        try {
            val origin = "http://${URI(s.url).authority}"
            val first = Thread { runCatching { request(s, "POST", origin = origin, form = "token=dummy-token") } }.apply { start() }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            val second = Thread { runCatching { request(s, "POST", origin = origin, form = "token=dummy-token") } }.apply { start() }
            release.set(true)
            assertTrue(finished.await(2, TimeUnit.SECONDS))
            first.join(4000)
            second.join(4000)
            assertEquals(1, count.get())
        } finally {
            release.set(true)
            s.close()
        }
    }

    @Test fun generatedQrContainsExactPairingUrl() {
        val count = AtomicInteger()
        server(count).use { s ->
            val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(s.url, com.google.zxing.BarcodeFormat.QR_CODE, 512, 512)
            val pixels = IntArray(matrix.width * matrix.height) { i -> if (matrix[i % matrix.width, i / matrix.width]) 0xff000000.toInt() else 0xffffffff.toInt() }
            val luminance = com.google.zxing.RGBLuminanceSource(matrix.width, matrix.height, pixels)
            val bitmap = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(luminance))
            assertEquals(s.url, com.google.zxing.qrcode.QRCodeReader().decode(bitmap).text)
        }
    }

}
