// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.annotation.SuppressLint
import android.os.Build
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Сервер відповів, але кодом помилки — тобто зв'язок є, обхід не допоможе. */
class HttpError(val code: Int) : IOException("HTTP $code")

/**
 * Сторінки t.me в обхід блокування через DNS. Деякі домашні мережі (провайдер, роутер з фільтром)
 * відповідають на «де t.me?» адресою 127.0.0.1, і віджет лишається без каналу.
 * Шляхи по черзі: t.me → telegram.me (той самий сайт) → t.me за адресою від Google/Cloudflare.
 * Сертифікат перевіряється на кожному шляху.
 */
object TgNet {
    const val PREFIX = "https://t.me/"
    private const val KEEP_MS = 30 * 60_000L

    /** Шлях, що спрацював останнім: щоб не чекати тайм-ауту t.me на кожній сторінці. */
    @Volatile private var good = 0
    @Volatile private var goodAt = 0L

    fun get(url: String): String = firstWorking(
        listOf(
            { Net.direct(url) },
            { Net.direct("https://telegram.me/" + url.removePrefix(PREFIX)) },
            { viaPublicDns(url) },
        ),
    )

    internal fun firstWorking(ways: List<() -> String>, nowMs: Long = System.currentTimeMillis()): String {
        val first = if (nowMs - goodAt in 0 until KEEP_MS) good else 0
        val errors = arrayOfNulls<IOException>(ways.size)
        for (i in listOf(first) + ways.indices.filter { it != first }) {
            try {
                val body = ways[i]()
                if (i != first || i == 0) { good = i; goodAt = nowMs }
                return body
            } catch (e: HttpError) {
                throw e
            } catch (e: IOException) {
                errors[i] = e
            }
        }
        good = 0
        throw errors[0]!! // причина звичайного шляху найзрозуміліша
    }

    internal fun viaPublicDns(url: String): String {
        val u = URL(url)
        var last: IOException? = null
        for (ip in resolve(u.host)) {
            try {
                return fetchAt(ip, u.host, u.file)
            } catch (e: HttpError) {
                throw e
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("Немає адреси ${u.host}")
    }

    /** DNS через HTTPS. Самі сервери — за IP, щоб не залежати від DNS мережі. */
    internal fun resolve(host: String): List<String> {
        for (base in listOf("https://8.8.8.8/resolve", "https://1.1.1.1/dns-query")) {
            val ips = runCatching {
                val c = URL("$base?name=$host&type=A").openConnection() as HttpURLConnection
                c.connectTimeout = 6_000
                c.readTimeout = 6_000
                c.useCaches = false
                c.setRequestProperty("Accept", "application/dns-json")
                try {
                    parseDns(c.inputStream.bufferedReader().use { it.readText() })
                } finally {
                    c.disconnect()
                }
            }.getOrDefault(emptyList())
            if (ips.isNotEmpty()) return ips
        }
        return emptyList()
    }

    private val ipv4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

    internal fun parseDns(json: String): List<String> {
        val a = JSONObject(json).optJSONArray("Answer") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optInt("type") == 1 }
            .map { it.optString("data") }
            .filter { ipv4.matches(it) && !it.startsWith("127.") && !it.startsWith("0.") }
    }

    /** HTTPS-запит на конкретну IP-адресу; у TLS і в Host іде справжнє ім'я сайту. */
    @SuppressLint("NewApi")
    private fun fetchAt(ip: String, host: String, path: String): String {
        val raw = Socket()
        try {
            raw.connect(InetSocketAddress(InetAddress.getByName(ip), 443), 10_000)
            raw.soTimeout = 20_000
            val s = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, 443, true) as SSLSocket
            // Ім'я в сертифікаті: з Android 7 перевіряє сам TLS, на 5–6 — перевіряльник системи
            val old = Build.VERSION.SDK_INT in 1..23
            if (!old) s.sslParameters = s.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            s.startHandshake()
            if (old && !HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.session)) {
                throw SSLPeerUnverifiedException("Чужий сертифікат замість $host")
            }
            s.outputStream.write(
                ("GET $path HTTP/1.1\r\nHost: $host\r\nUser-Agent: ${Net.UA}\r\n" +
                    "Accept-Language: uk,en;q=0.5\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            s.outputStream.flush()
            return readResponse(s.inputStream.buffered())
        } finally {
            runCatching { raw.close() }
        }
    }

    internal fun readResponse(i: InputStream): String {
        val code = line(i).split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("Незрозуміла відповідь")
        val head = HashMap<String, String>()
        while (true) {
            val l = line(i)
            if (l.isEmpty()) break
            head[l.substringBefore(':').trim().lowercase()] = l.substringAfter(':').trim()
        }
        if (code !in 200..299) throw HttpError(code)
        val out = ByteArrayOutputStream()
        val len = head["content-length"]?.toLongOrNull()
        when {
            head["transfer-encoding"]?.contains("chunked", true) == true -> while (true) {
                val n = line(i).substringBefore(';').trim().toLongOrNull(16) ?: throw IOException("Пошкоджена відповідь")
                if (n == 0L) break
                copy(i, out, n)
                line(i)
            }
            len != null -> copy(i, out, len)
            else -> i.copyTo(out)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun copy(i: InputStream, out: ByteArrayOutputStream, count: Long) {
        val buf = ByteArray(8192)
        var left = count
        while (left > 0) {
            val n = i.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (n < 0) throw EOFException("Відповідь обірвалась")
            out.write(buf, 0, n)
            left -= n
        }
    }

    private fun line(i: InputStream): String {
        val b = StringBuilder()
        while (true) {
            val c = i.read()
            if (c < 0) throw EOFException("Відповідь обірвалась")
            if (c == '\n'.code) return b.toString().trimEnd('\r')
            b.append(c.toChar())
        }
    }
}
