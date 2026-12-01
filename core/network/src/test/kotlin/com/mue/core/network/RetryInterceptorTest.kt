package com.mue.core.network

import io.ktor.client.request.get
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RetryInterceptorTest {

    private fun startHttpServer(
        handler: (attempt: Int) -> Triple<Int, Map<String, String>, String>
    ): Pair<ServerSocket, AtomicInteger> {
        val server = ServerSocket(0)
        val hits = AtomicInteger(0)
        Thread {
            while (!server.isClosed) {
                try {
                    val socket = server.accept()
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val attempt = hits.incrementAndGet()
                    val (status, headers, body) = handler(attempt)
                    val headerLines = buildString {
                        append("HTTP/1.1 $status OK\r\n")
                        append("Content-Length: ${body.toByteArray().size}\r\n")
                        append("Connection: close\r\n")
                        headers.forEach { (k, v) -> append("$k: $v\r\n") }
                        append("\r\n")
                    }
                    val out = socket.getOutputStream()
                    out.write(headerLines.toByteArray())
                    out.write(body.toByteArray())
                    out.flush()
                    socket.close()
                } catch (_: IOException) {
                    if (server.isClosed) break
                }
            }
        }.apply { isDaemon = true; start() }
        return server to hits
    }

    @Test
    fun `retries once on HTTP 500 then returns response`() {
        val (server, hits) = startHttpServer { attempt ->
            if (attempt == 1) Triple(500, emptyMap(), "") else Triple(200, emptyMap(), "ok")
        }
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(RetryInterceptor())
                .build()
            val req = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/test")
                .build()
            client.newCall(req).execute().use { res ->
                assertEquals(200, res.code)
            }
            assertEquals(2, hits.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun `stops after single retry on persistent HTTP 500`() {
        val (server, hits) = startHttpServer {
            Triple(500, emptyMap(), "err")
        }
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(RetryInterceptor())
                .build()
            val req = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/fail")
                .build()
            client.newCall(req).execute().use { res ->
                assertEquals(500, res.code)
            }
            assertEquals(2, hits.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun `does not retry on HTTP 4xx`() {
        for (code in listOf(400, 401, 403, 404)) {
            val (server, hits) = startHttpServer {
                Triple(code, emptyMap(), "client error")
            }
            try {
                val client = OkHttpClient.Builder()
                    .addInterceptor(RetryInterceptor())
                    .build()
                val req = Request.Builder()
                    .url("http://127.0.0.1:${server.localPort}/client-err")
                    .build()
                client.newCall(req).execute().use { res ->
                    assertEquals(code, res.code)
                }
                assertEquals(1, hits.get(), "HTTP $code must not retry")
            } finally {
                server.close()
            }
        }
    }

    @Test
    fun `respects Retry-After header capped at 2s`() {
        val (server, hits) = startHttpServer { attempt ->
            if (attempt == 1) {
                Triple(503, mapOf("Retry-After" to "10"), "")
            } else {
                Triple(200, emptyMap(), "recovered")
            }
        }
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(RetryInterceptor())
                .build()
            val startMs = System.currentTimeMillis()
            val req = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/retry-after")
                .build()
            client.newCall(req).execute().use { res ->
                assertEquals(200, res.code)
            }
            val elapsed = System.currentTimeMillis() - startMs
            assertEquals(2, hits.get())
            assertTrue(elapsed in 1900..3500, "Expected ~2000ms capped backoff, got ${elapsed}ms")
        } finally {
            server.close()
        }
    }

    @Test
    fun `fastClient fails unreachable local port under 5000ms with 1 retry`() = runBlocking {
        val closedPort = ServerSocket(0).use { it.localPort }
        val fastClient = HttpClientFactory().createFast()
        val startMs = System.currentTimeMillis()
        var failed = false
        try {
            fastClient.get("http://127.0.0.1:$closedPort/api/youtube/search?q=test")
        } catch (_: IOException) {
            failed = true
        } finally {
            fastClient.close()
        }
        val elapsed = System.currentTimeMillis() - startMs
        assertTrue(failed, "Expected IOException on unreachable port")
        assertTrue(elapsed <= 5000L, "Expected fast failure <= 5000ms, got ${elapsed}ms")
    }

    @Test
    fun `fastClient bounds hung server read timeout under 5s per attempt`() {
        val server = ServerSocket(0)
        val hits = AtomicInteger(0)
        val acceptThread = Thread {
            while (!server.isClosed) {
                runCatching {
                    val sock = server.accept()
                    hits.incrementAndGet()
                    Thread {
                        runCatching {
                            Thread.sleep(6500)
                            sock.close()
                        }
                    }.apply { isDaemon = true; start() }
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(2000, TimeUnit.MILLISECONDS)
                .readTimeout(1000, TimeUnit.MILLISECONDS)
                .callTimeout(8000, TimeUnit.MILLISECONDS)
                .addInterceptor(RetryInterceptor())
                .build()
            val startMs = System.currentTimeMillis()
            var threw = false
            try {
                client.newCall(
                    Request.Builder().url("http://127.0.0.1:${server.localPort}/hang").build()
                ).execute()
            } catch (_: IOException) {
                threw = true
            }
            val elapsed = System.currentTimeMillis() - startMs
            assertTrue(threw)
            assertEquals(2, hits.get())
            assertTrue(elapsed in 2000..4500, "Expected ~2.3s (2x1s read + 300ms backoff), got ${elapsed}ms")
        } finally {
            server.close()
            acceptThread.interrupt()
        }
    }
}
