// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Автооновлення з GitHub Releases: version.json + Svitlo.apk в останньому релізі.
 * SvitloWidget.apk поруч — для тих, хто ще на старому імені пакета (див. Move.kt); його качають лише версії до 10.3.
 * Android без магазину не дає ставити тихо — показуємо системне вікно «Встановити».
 */
object Updater {
    data class Info(val code: Int, val name: String, val notes: String)

    const val APK = "Svitlo.apk"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L

    /** Сторінка релізів на GitHub — для посилань (iPhone-скрипт, «поділитися»). Є і в Play-збірці. */
    fun linksBase(): String? = BuildConfig.UPDATE_REPO.takeIf { it.isNotBlank() }
        ?.let { "https://github.com/$it/releases/latest/download" }

    /** Звідки ставити оновлення. У збірці для Google Play — нізвідки: оновлює сам Play. */
    fun base(): String? = if (BuildConfig.PLAY) null else linksBase()

    const val PLAY_URL = "https://play.google.com/store/apps/details?id=" + BuildConfig.PLAY_ID

    fun parse(json: String): Info {
        val o = JSONObject(json)
        return Info(o.getInt("versionCode"), o.optString("versionName"), o.optString("notes"))
    }

    fun current() = BuildConfig.VERSION_CODE

    /** Перевіряє реліз і запам'ятовує, якщо є новіша версія. */
    fun check(ctx: Context): Info? {
        val b = base() ?: return null
        val info = parse(Net.get("$b/version.json"))
        val sp = prefs(ctx)
        sp.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
        if (info.code > current()) {
            sp.edit().putInt("code", info.code).putString("name", info.name).putString("notes", info.notes).apply()
            return info
        }
        sp.edit().remove("code").apply()
        return null
    }

    fun available(ctx: Context): Info? {
        if (BuildConfig.PLAY || BuildConfig.BRIDGE) return null // версію з Play оновлює сам Play, запис про оновлення з GitHub тут нічого не значить
        val sp = prefs(ctx)
        val code = sp.getInt("code", 0)
        if (code <= current()) return null
        return Info(code, sp.getString("name", "")!!, sp.getString("notes", "")!!)
    }

    /** З фонової задачі: не частіше разу на 6 год, і одне сповіщення на версію. */
    fun maybeCheck(ctx: Context) {
        if (BuildConfig.BRIDGE) return Move.nudgeOnce(ctx)
        val sp = prefs(ctx)
        if (System.currentTimeMillis() - sp.getLong("lastCheck", 0) < CHECK_EVERY_MS) return
        val info = runCatching { check(ctx) }.getOrNull() ?: return
        if (sp.getInt("notified", 0) >= info.code) return
        notify(ctx, "Світло: доступна версія ${info.name}", info.notes.ifBlank { "Натисни, щоб оновити" })
        sp.edit().putInt("notified", info.code).apply()
    }

    /** false — сповіщення заборонені, людина його не побачила. */
    fun notify(ctx: Context, title: String, text: String): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.getSystemService(NotificationManager::class.java)
                ?.createNotificationChannel(NotificationChannel("updates", "Оновлення застосунку", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val pi = PendingIntent.getActivity(
            ctx, 3,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, "updates")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        return runCatching { NotificationManagerCompat.from(ctx).notify(42, n) }.isSuccess
    }

    /** Качає APK у кеш. Лише з фонового потоку. */
    fun download(ctx: Context, progress: (Int) -> Unit): File {
        val b = base() ?: throw IOException("Оновлення не налаштовані")
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, APK)
        val c = URL("$b/$APK").openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLength.toLong() // APK ~ кілька МБ, Int вистачає (contentLengthLong — лише з Android 7)
            var done = 0L
            var last = -1
            c.inputStream.use { inp ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 100 / total).toInt()
                            if (p != last) progress(p).also { last = p }
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        // Перевіряємо, що це справді наш застосунок з тим самим ключем
        val pm = ctx.packageManager
        val arch = pm.getPackageArchiveInfo(out.path, 0) ?: throw IOException("Файл пошкоджено")
        if (arch.packageName != if (BuildConfig.BRIDGE) Move.NEW else ctx.packageName) throw IOException("Чужий пакет")
        // Оновлення з чужим ключем Android не поставить сам, а новий застосунок (переїзд) — поставив би
        if (BuildConfig.BRIDGE && signers(pm.getPackageArchiveInfo(out.path, SIGS)).let { it.isEmpty() || it != signers(pm.getPackageInfo(ctx.packageName, SIGS)) })
            throw IOException("Чужий підпис")
        return out
    }

    @Suppress("DEPRECATION")
    private const val SIGS = PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo?): Set<String> = p?.signatures.orEmpty().map { it.toCharsString() }.toSet()

    /** Відкриває системне вікно встановлення. false — спершу треба дозволити встановлення з цього застосунку. */
    fun install(act: Activity, f: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            act.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return false
        }
        val uri = if (Build.VERSION.SDK_INT >= 24) {
            FileProvider.getUriForFile(act, "${act.packageName}.files", f)
        } else {
            // Android 5–6: встановлювач не вміє content://, лише file:// з місця, яке він може прочитати
            val ext = File(act.externalCacheDir ?: act.cacheDir, APK)
            f.copyTo(ext, overwrite = true)
            ext.setReadable(true, false)
            Uri.fromFile(ext)
        }
        act.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("update", Context.MODE_PRIVATE)
}
