// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

class TgNetTest {
    private fun resp(s: String) = TgNet.readResponse(s.toByteArray().inputStream())

    @Test
    fun dnsAnswer() {
        assertEquals(
            listOf("149.154.167.99"),
            TgNet.parseDns("""{"Status":0,"Answer":[{"name":"a","type":5,"data":"b."},{"name":"t.me.","type":1,"data":"127.0.0.1"},{"name":"t.me.","type":1,"data":"149.154.167.99"}]}"""),
        )
        assertTrue(TgNet.parseDns("""{"Status":3}""").isEmpty())
    }

    @Test
    fun responseBodies() {
        assertEquals("Світло", resp("HTTP/1.1 200 OK\r\nContent-Length: 12\r\n\r\nСвітло"))
        // межа шматка посеред літери
        val b = "Світло".toByteArray()
        val chunked = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\n".toByteArray() + b.copyOf(3) +
            "\r\n9\r\n".toByteArray() + b.copyOfRange(3, 12) + "\r\n0\r\n\r\n".toByteArray()
        assertEquals("Світло", TgNet.readResponse(chunked.inputStream()))
        assertThrows(HttpError::class.java) { resp("HTTP/1.1 404 Not Found\r\n\r\n") }
        assertThrows(IOException::class.java) { resp("HTTP/1.1 200 OK\r\nContent-Length: 99\r\n\r\nabc") }
    }

    @Test
    fun fallsBackAndRemembers() {
        val calls = mutableListOf<Int>()
        var directOk = false
        val ways = listOf<() -> String>(
            { calls += 0; if (directOk) "0" else throw ConnectException("t.me/127.0.0.1:443") },
            { calls += 1; throw ConnectException("telegram.me") },
            { calls += 2; "2" },
        )
        val t = 1_000_000_000L
        assertEquals("2", TgNet.firstWorking(ways, t))
        assertEquals(listOf(0, 1, 2), calls)
        calls.clear()
        assertEquals("2", TgNet.firstWorking(ways, t + 60_000)) // одразу робочим шляхом
        assertEquals(listOf(2), calls)
        calls.clear(); directOk = true
        assertEquals("0", TgNet.firstWorking(ways, t + 31 * 60_000)) // згодом знову пробуємо звичайний
        assertEquals(listOf(0), calls)
        // усе лежить — показуємо причину звичайного шляху
        val dead = listOf<() -> String>({ throw ConnectException("a") }, { throw ConnectException("b") })
        assertEquals("a", assertThrows(IOException::class.java) { TgNet.firstWorking(dead, t + 99 * 60_000) }.message)
        // відповідь сервера з помилкою — не привід для обходу
        calls.clear()
        assertThrows(HttpError::class.java) { TgNet.firstWorking(listOf({ throw HttpError(404) }, { calls += 1; "x" }), t) }
        assertTrue(calls.isEmpty())
    }

    /** Справжня мережа: SVITLO_LIVE=1. */
    @Test
    fun livePublicDns() {
        assumeTrue(System.getenv("SVITLO_LIVE") == "1")
        for (html in listOf(
            TgNet.viaPublicDns("https://t.me/s/svitlobot_hatapesdata"),
            Net.direct("https://telegram.me/s/svitlobot_hatapesdata"),
        )) {
            val m = Parser.parseTelegram(html)
            println("live: ${m.size} posts, last id ${m.maxOf { it.id }}")
            assertTrue(m.isNotEmpty() && Parser.isChannelPage(html))
        }
    }

    /** Сайт з чужим сертифікатом за правильним ім'ям має бути відхилений. */
    @Test
    fun liveWrongCertificateRejected() {
        assumeTrue(System.getenv("SVITLO_LIVE") == "1")
        val f = TgNet::class.java.declaredMethods.single { it.name == "fetchAt" }.apply { isAccessible = true }
        val e = assertThrows(java.lang.reflect.InvocationTargetException::class.java) { f.invoke(TgNet, "1.1.1.1", "t.me", "/") }
        println("wrong cert: ${e.cause}")
        assertTrue(e.cause is javax.net.ssl.SSLException)
    }
}
