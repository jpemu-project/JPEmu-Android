// JPEmu for Android - SPDX-License-Identifier: GPL-3.0-or-later
package io.github.jpemuproject.android.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** 画像を取ってくるとき、「無い（404）」と「混み合っている（429 など）」を取り違えないこと */
class HttpRetryTest {
    private lateinit var server: ServerSocket
    private val hits = AtomicInteger()
    private val base get() = "http://127.0.0.1:${server.localPort}"

    @Before
    fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (true) {
                val s = try { server.accept() } catch (_: Exception) { break }
                s.use {
                    val r = it.getInputStream().bufferedReader()
                    val path = r.readLine()?.split(" ")?.getOrNull(1) ?: return@use
                    while (!r.readLine().isNullOrEmpty()) { }
                    val n = hits.incrementAndGet()
                    val code = when (path) { "/busy" -> if (n <= 2) 429 else 200; "/none" -> 404; else -> 503 }
                    val body = "body$code"
                    it.getOutputStream().write("HTTP/1.1 $code X\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }
        }
    }

    @After
    fun stop() = server.close()

    @Test
    fun busyThenOk() {
        assertEquals("body200", Http.bytesWithRetry("$base/busy")!!.toString(Charsets.UTF_8))
        assertEquals(3, hits.get())
    }

    @Test
    fun missingIsNullAtOnce() {
        assertNull(Http.bytesWithRetry("$base/none"))
        assertEquals(1, hits.get())
    }

    @Test
    fun downIsAnErrorNotMissing() {
        try { Http.bytesWithRetry("$base/down"); fail("should throw") } catch (e: Http.StatusException) { assertEquals(503, e.code) }
        assertEquals(4, hits.get())
    }
}
