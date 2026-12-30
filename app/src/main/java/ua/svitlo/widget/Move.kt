// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import android.provider.Settings as SysSettings

/**
 * Переїзд зі старого імені пакета (ua.svitlo.widget, GitHub до 10.3) на спільне з Google Play (com.srx8.svitlo).
 * Для Android це два різні застосунки, тож оновити один одним не можна. Збірка bridge — остання під старим ім'ям:
 * вона ставить новий застосунок і віддає йому налаштування, а потім мовчить, щоб сповіщення не приходили двічі.
 */
object Move {
    const val OLD = "ua.svitlo.widget"
    const val NEW = BuildConfig.PLAY_ID
    /** З цієї версії налаштування вміють віддавати (стара) й забирати (нова). */
    const val BRIDGE_CODE = 34
    private val uri: Uri get() = Uri.parse("content://$OLD.move")
    private val busy = AtomicBoolean(false)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("move", Context.MODE_PRIVATE)

    /** Застосунок стоїть і підписаний нашим ключем: ім'я ua.svitlo.widget у Google Play має чужий застосунок. */
    private fun ours(ctx: Context, pkg: String) =
        ctx.packageManager.checkSignatures(ctx.packageName, pkg) == PackageManager.SIGNATURE_MATCH

    /** Версія з Play до 10.4 переносити ще не вміє — її спершу оновлюємо, як і будь-яку. */
    fun newInstalled(ctx: Context) = BuildConfig.BRIDGE && ours(ctx, NEW) && code(ctx, NEW) >= BRIDGE_CODE
    fun oldInstalled(ctx: Context) = !BuildConfig.BRIDGE && ctx.packageName != OLD && ours(ctx, OLD)

    @Suppress("DEPRECATION")
    private fun code(ctx: Context, pkg: String): Int = runCatching { ctx.packageManager.getPackageInfo(pkg, 0).versionCode }.getOrDefault(0)

    private fun configured(ctx: Context) = Prefs.all(ctx).any { it.configured }

    // ---------- стара версія ----------

    /** Питає саме новий застосунок, підписаний нашим ключем. */
    fun isNew(ctx: Context, uid: Int) = ctx.packageManager.getPackagesForUid(uid)?.contains(NEW) == true && ours(ctx, NEW)

    /** Нова версія працює і сама надсилає сповіщення — стара мовчить. Нову видалили — стара говорить знову. */
    fun silent(ctx: Context): Boolean {
        if (!BuildConfig.BRIDGE || !sp(ctx).getBoolean("done", false)) return false
        if (newInstalled(ctx)) return true
        sp(ctx).edit().remove("done").apply() // поставлять знову — нехай спершу знову налаштується
        return false
    }

    /** Ще не переїхали — на віджеті значок завантаження. */
    fun pending(ctx: Context) = BuildConfig.BRIDGE && !newInstalled(ctx)

    fun markDone(ctx: Context) {
        sp(ctx).edit().putBoolean("done", true).commit()
        runCatching { NotificationManagerCompat.from(ctx).cancelAll() }
    }

    /** Одне сповіщення про переїзд, більше не нагадуємо. */
    fun nudgeOnce(ctx: Context) {
        if (!pending(ctx) || sp(ctx).getBoolean("nudged", false)) return
        if (Updater.notify(ctx, "Світло переїжджає", "Нові версії виходять в окремому застосунку. Натисни, щоб перейти: налаштування перенесуться самі."))
            sp(ctx).edit().putBoolean("nudged", true).apply()
    }

    /** Налаштування всіх адрес. Прив'язку віджетів (w_…) не беремо: у новому застосунку віджети інші. */
    fun export(ctx: Context): String {
        val files = listOf("settings") + Settings(ctx).profiles.map { file(it) }
        return JSONObject().apply {
            for (f in files) put(f, JSONObject().apply {
                for ((k, v) in ctx.getSharedPreferences(f, Context.MODE_PRIVATE).all) {
                    if (f == "settings" && k.startsWith("w_")) continue
                    val type = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> continue }
                    put(k, JSONArray().put(type).put(if (v is Float) v.toDouble() else v))
                }
            })
        }.toString()
    }

    private fun file(pid: Int) = if (pid == 0) "cfg" else "cfg_$pid"

    // ---------- нова версія ----------

    /** Записує перенесене. Лише свої файли: нічого зайвого в пам'яті не з'явиться. */
    fun import(ctx: Context, json: String) {
        val o = JSONObject(json)
        for (f in o.keys()) {
            if (!Regex("settings|cfg|cfg_\\d+").matches(f)) continue
            write(ctx, f, o.getJSONObject(f))
        }
        sp(ctx).edit().putBoolean("imported", true).putBoolean("taken", true).commit()
    }

    private fun write(ctx: Context, file: String, vals: JSONObject) {
        val e = ctx.getSharedPreferences(file, Context.MODE_PRIVATE).edit().clear()
        for (k in vals.keys()) {
            val a = vals.getJSONArray(k)
            when (a.getString(0)) {
                "b" -> e.putBoolean(k, a.getBoolean(1))
                "i" -> e.putInt(k, a.getInt(1))
                "l" -> e.putLong(k, a.getLong(1))
                "f" -> e.putFloat(k, a.getDouble(1).toFloat())
                "s" -> e.putString(k, a.getString(1))
            }
        }
        e.commit()
    }

    /**
     * Нову вже налаштували самі (наприклад, версію з Play): її налаштувань не чіпаємо, лише дописуємо адреси,
     * яких у ній немає, — інакше вони зникли б разом зі старою версією. Один раз: видалене не повертається.
     */
    fun merge(ctx: Context, json: String): Int {
        val o = JSONObject(json)
        val s = Settings(ctx)
        val old = o.keys().asSequence().filter { Regex("cfg|cfg_\\d+").matches(it) }
            .sortedBy { it.removePrefix("cfg").removePrefix("_").toIntOrNull() ?: 0 }.toList()
        var added = 0
        for (f in old) {
            val v = o.getJSONObject(f)
            fun str(k: String) = v.optJSONArray(k)?.optString(1).orEmpty()
            val channel = str("channel")
            val group = str("group")
            if (channel.isBlank() && group.isBlank()) continue
            val known = Prefs.all(ctx).any {
                if (channel.isNotBlank()) it.channel.equals(channel, true)
                else it.channel.isBlank() && it.group == group && it.address == str("address")
            }
            if (known) continue
            val name = str("name").ifBlank { if (f == "cfg") "Дім" else "Адреса" }
            val names = Prefs.all(ctx).map { it.name }
            val id = s.newProfile()
            write(ctx, file(id), v)
            Prefs(ctx, id).name = if (name in names) "$name (2)" else name
            added++
        }
        sp(ctx).edit().putBoolean("taken", true).putInt("added", added).commit()
        return added
    }

    /**
     * Порожній новий застосунок забирає налаштування зі старого, налаштований — лише адреси, яких у ньому немає. Стару версію просимо замовкнути лише тоді,
     * коли нова вже налаштована і має дозвіл на сповіщення, — інакше про відключення не сказав би ніхто.
     */
    fun sync(act: Activity, imported: () -> Unit) {
        val ctx = act.applicationContext
        if (!oldInstalled(ctx) || !busy.compareAndSet(false, true)) return
        Thread {
            try {
                if (!configured(ctx)) {
                    val json = call(ctx, "export")?.getString("json")
                    if (json != null && !configured(ctx)) {
                        import(ctx, json)
                        if (configured(ctx)) act.runOnUiThread { if (!act.isFinishing && !act.isDestroyed) imported() }
                    }
                } else if (!taken(ctx)) {
                    val json = call(ctx, "export")?.getString("json")
                    if (json != null && merge(ctx, json) > 0) act.runOnUiThread { if (!act.isFinishing && !act.isDestroyed) imported() }
                }
                if (configured(ctx) && taken(ctx) && NotificationManagerCompat.from(ctx).areNotificationsEnabled()) {
                    // постійне сповіщення старої щойно зникло — одразу показуємо своє
                    if (call(ctx, "done") != null) Notifier.status(ctx)
                }
            } finally {
                busy.set(false)
            }
        }.start()
    }

    /** Адреси зі старої версії вже забрали. */
    private fun taken(ctx: Context) = sp(ctx).getBoolean("taken", false)

    /** null — стара версія ще не вміє (до 10.4) або не відповіла. */
    private fun call(ctx: Context, method: String): Bundle? =
        runCatching { ctx.contentResolver.call(uri, method, null, null) }.getOrNull()

    // ---------- картка на головному ----------

    enum class Act { INSTALL, OPEN_NEW, OPEN_OLD, ADD_WIDGET, DELETE_OLD }
    data class Card(val title: String, val text: String, val main: Pair<String, Act>, val extra: Pair<String, Act>? = null)

    private fun hasWidgets(ctx: Context): Boolean {
        val m = AppWidgetManager.getInstance(ctx) ?: return false
        return listOf(SvitloWidgetTiny::class.java, SvitloWidgetSmall::class.java, SvitloWidget::class.java, SvitloWidgetLarge::class.java)
            .any { m.getAppWidgetIds(ComponentName(ctx, it)).isNotEmpty() }
    }

    fun card(ctx: Context): Card? = when {
        BuildConfig.BRIDGE -> when {
            !newInstalled(ctx) -> Card(
                "Світло переїжджає",
                "Нові версії виходять в окремому застосунку, з тим самим ім'ям, що й у Google Play. Встанови його й відкрий: адреси та налаштування перенесуться самі. Віджет треба буде додати ще раз.",
                "Встановити" to Act.INSTALL,
            )
            !silent(ctx) -> Card(
                "Нова версія вже стоїть", "Відкрий її: адреси та налаштування перенесуться самі.", "Відкрити нову" to Act.OPEN_NEW,
            )
            else -> Card(
                "Ти вже на новій версії",
                "Ця стара більше не надсилає сповіщень. Додай віджет із нової, а цю можна видалити.",
                "Відкрити нову" to Act.OPEN_NEW, "Видалити цю" to Act.DELETE_OLD,
            )
        }
        !oldInstalled(ctx) -> null
        // поки адреси не забрали, видаляти стару не пропонуємо
        !taken(ctx) -> if (code(ctx, OLD) >= BRIDGE_CODE) null else Card(
            "На телефоні є стара версія",
            "Щоб перенести адреси й налаштування: відкрий стару, натисни «Оновити», а потім повернися сюди.",
            "Відкрити стару" to Act.OPEN_OLD,
        )
        !hasWidgets(ctx) -> Card(
            when {
                sp(ctx).getBoolean("imported", false) -> "Налаштування перенесено"
                sp(ctx).getInt("added", 0) > 0 -> "Адреси зі старої версії додано"
                else -> "На телефоні є стара версія"
            },
            "Лишилося додати віджет і ще раз дати дозволи. Старий віджет зникне разом зі старою версією.",
            "Додати віджет" to Act.ADD_WIDGET, "Видалити стару версію" to Act.DELETE_OLD,
        )
        else -> Card(
            "Стару версію можна видалити", "Новий віджет уже на екрані, налаштування тут.", "Видалити стару версію" to Act.DELETE_OLD,
        )
    }

    fun launch(ctx: Context, pkg: String): Intent? = ctx.packageManager.getLaunchIntentForPackage(pkg)

    /** Видаляє завжди сама система, зі своїм запитанням. У версії для Play — через екран застосунку: зайвого дозволу не просимо. */
    fun deleteOld(): Intent = Uri.parse("package:$OLD").let {
        if (BuildConfig.PLAY) Intent(SysSettings.ACTION_APPLICATION_DETAILS_SETTINGS, it) else Intent(Intent.ACTION_DELETE, it)
    }
}

/** Є лише у збірці bridge (src/bridge/AndroidManifest.xml). Відповідає тільки новому «Світлу» з нашим ключем підпису. */
class MoveProvider : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (!Move.isNew(ctx, Binder.getCallingUid())) throw SecurityException("Лише для «Світла»")
        return when (method) {
            "export" -> Bundle().apply { putString("json", Move.export(ctx)) }
            "done" -> Bundle().also { Move.markDone(ctx) }
            else -> null
        }
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0
}
