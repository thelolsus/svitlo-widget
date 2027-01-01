// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime

/** Загальні налаштування застосунку (не залежать від адреси). */
class Settings(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val legacy = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /** Як часто перевіряти, хвилин. */
    var interval: Int
        get() = sp.getInt("interval", legacy.getInt("interval", 5))
        set(v) = sp.edit().putInt("interval", v).apply()

    /** Список адрес (id профілів). Профіль 0 — «Дім», існує завжди. */
    var profiles: List<Int>
        get() = (sp.getString("profiles", "0") ?: "0").split(',').mapNotNull { it.trim().toIntOrNull() }.ifEmpty { listOf(0) }
        set(v) = sp.edit().putString("profiles", v.distinct().joinToString(",")).apply()

    /** Адреса, яку зараз редагуємо в застосунку. */
    var current: Int
        get() = sp.getInt("current", 0).takeIf { it in profiles } ?: 0
        set(v) = sp.edit().putInt("current", v).apply()

    fun newProfile(): Int {
        val id = (profiles.maxOrNull() ?: 0) + 1
        profiles = profiles + id
        return id
    }

    fun deleteProfile(ctx: Context, id: Int) {
        if (id == 0) return
        profiles = profiles - id
        if (current == id) current = 0
        ctx.getSharedPreferences("cfg_$id", Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun widgetProfile(widgetId: Int): Int = sp.getInt("w_$widgetId", 0).takeIf { it in profiles } ?: 0
    fun setWidgetProfile(widgetId: Int, pid: Int) = sp.edit().putInt("w_$widgetId", pid).apply()

    // --- сповіщення
    var notifyPower: Boolean
        get() = sp.getBoolean("nPower", true)
        set(v) = sp.edit().putBoolean("nPower", v).apply()
    var notifyRemind: Boolean
        get() = sp.getBoolean("nRemind", true)
        set(v) = sp.edit().putBoolean("nRemind", v).apply()
    var remindMinutes: Int
        get() = sp.getInt("remindMin", 30)
        set(v) = sp.edit().putInt("remindMin", v).apply()
    var notifySchedule: Boolean
        get() = sp.getBoolean("nSched", true)
        set(v) = sp.edit().putBoolean("nSched", v).apply()
    var notifyEmergency: Boolean
        get() = sp.getBoolean("nEmerg", true)
        set(v) = sp.edit().putBoolean("nEmerg", v).apply()
    /** Постійне сповіщення зі станом світла в шторці (за замовчуванням вимкнене). */
    var statusNotif: Boolean
        get() = sp.getBoolean("nStatus", false)
        set(v) = sp.edit().putBoolean("nStatus", v).apply()
    /** Тихі години: сповіщення приходять без звуку й вібрації. Час — хвилини від півночі. */
    var quiet: Boolean
        get() = sp.getBoolean("quiet", false)
        set(v) = sp.edit().putBoolean("quiet", v).apply()
    var quietFrom: Int
        get() = sp.getInt("quietFrom", 23 * 60)
        set(v) = sp.edit().putInt("quietFrom", v).apply()
    var quietTo: Int
        get() = sp.getInt("quietTo", 7 * 60)
        set(v) = sp.edit().putInt("quietTo", v).apply()

    fun isQuiet(nowMin: Int) = quiet && Texts.inWindow(nowMin, quietFrom, quietTo)

    /** Зимовий вигляд застосунку: null — ще не питали, true / false — вибір людини. Чи діє зараз — див. Winter.on. */
    var winterLook: Boolean?
        get() = if (sp.contains("winterLook")) sp.getBoolean("winterLook", false) else null
        set(v) = sp.edit().apply { if (v == null) remove("winterLook") else putBoolean("winterLook", v) }.apply()

    // --- вигляд віджета
    /** Тема віджета: "dark" (типово), "light", "auto" — як у системі. Раніше була лише галочка «світла». */
    var themeMode: String
        get() = sp.getString("themeMode", null) ?: if (sp.getBoolean("light", false)) "light" else "dark"
        set(v) = sp.edit().putString("themeMode", v).apply()

    /** Система зараз у темному режимі. До Android 10 системної теми немає — тоді темна, як було завжди. */
    val systemDark: Boolean
        get() = android.os.Build.VERSION.SDK_INT < 29 ||
            (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    var lightTheme: Boolean
        get() = when (themeMode) {
            "light" -> true
            "dark" -> false
            else -> !systemDark
        }
        set(v) { themeMode = if (v) "light" else "dark" }
    /** Непрозорість фону, %. */
    var opacity: Int
        get() = sp.getInt("opacity", 95)
        set(v) = sp.edit().putInt("opacity", v).apply()
    /** Фон підсвічується кольором стану (зелений/червоний). */
    var colorBg: Boolean
        get() = sp.getBoolean("colorBg", true)
        set(v) = sp.edit().putBoolean("colorBg", v).apply()
    /** У центрі кола — таймер до наступної зміни замість значка. */
    var centerTimer: Boolean
        get() = sp.getBoolean("centerTimer", false)
        set(v) = sp.edit().putBoolean("centerTimer", v).apply()
}

/** Налаштування й дані однієї адреси. Профіль 0 зберігається у старому файлі «cfg» — так оновлення нічого не губить. */
class Prefs(private val ctx: Context, val pid: Int = Settings(ctx).current) {
    private val sp = ctx.getSharedPreferences(if (pid == 0) "cfg" else "cfg_$pid", Context.MODE_PRIVATE)

    init {
        if (pid == 0) migrate()
    }

    var name: String
        get() = sp.getString("name", null) ?: if (pid == 0) "Дім" else "Адреса $pid"
        set(v) = sp.edit().putString("name", v.trim().take(24)).apply()

    /** Порожньо = немає каналу, світло показується за графіком. */
    var channel: String
        get() = sp.getString("channel", "")!!
        set(v) {
            val n = Parser.normalizeChannel(v)
            val e = sp.edit().putString("channel", n).putBoolean("backfilledM", false)
            if (n != channel) e.remove("events") // історія старого каналу — про інший будинок
            e.apply()
        }
    var group: String
        get() = sp.getString("group", "")!!
        set(v) = sp.edit().putString("group", Parser.normalizeGroup(v)).apply()
    /** Yasno: регіон 25 = Київ (DSO 902), регіон 3 = Дніпро (DSO 301/303). */
    var region: String
        get() = sp.getString("region", "25")!!
        set(v) = sp.edit().putString("region", v.trim()).apply()
    var dso: String
        get() = sp.getString("dso", "902")!!
        set(v) = sp.edit().putString("dso", v.trim()).apply()
    var address: String
        get() = sp.getString("address", "")!!
        set(v) = sp.edit().putString("address", v).apply()
    /** Назва каналу як у Telegram — щоб упізнавати його сповіщення. */
    var channelTitle: String
        get() = sp.getString("channelTitle", "")!!
        set(v) = sp.edit().putString("channelTitle", v).apply()

    /** Ключ RegionDef; порожньо — ще не вибрано. */
    var regionKey: String
        get() = sp.getString("regionKey", "")!!
        set(v) = sp.edit().putString("regionKey", v).apply()
    val regionDef: RegionDef? get() = RegionDef.byKey(regionKey)

    /** Вибір регіону; для Yasno-регіонів ставить типовий DSO (Дніпро: ДнЕМ). */
    fun setRegion(def: RegionDef, dsoId: Int? = null) {
        regionKey = def.key
        def.yasnoRegion?.let { region = it.toString() }
        when (def) {
            RegionDef.KYIV -> dso = "902"
            RegionDef.DNIPRO -> dso = (dsoId ?: 301).toString()
            else -> {}
        }
    }

    val configured get() = group.isNotBlank() || channel.isNotBlank()

    var snapshot: Snapshot?
        get() = Snapshot.fromJson(sp.getString("snapshot", null))
        set(v) = sp.edit().putString("snapshot", v?.toJson()).apply()

    var lastAttempt: Long
        get() = sp.getLong("lastAttempt", 0)
        set(v) = sp.edit().putLong("lastAttempt", v).apply()

    /** Чи вже підтягнули історію каналу за місяць (для статистики). Ключ новий: з 9.0 гортаємо глибше, ніж тиждень. */
    var backfilled: Boolean
        get() = sp.getBoolean("backfilledM", false)
        set(v) = sp.edit().putBoolean("backfilledM", v).apply()

    // --- історія подій «є/немає світла» (для статистики)
    var events: List<PowerEvt>
        get() = runCatching {
            val a = JSONArray(sp.getString("events", "[]"))
            (0 until a.length()).map { val e = a.getJSONArray(it); PowerEvt(e.getLong(0), e.getInt(1) == 1) }
        }.getOrDefault(emptyList())
        private set(v) = sp.edit().putString(
            "events", JSONArray().apply { v.forEach { put(JSONArray().put(it.at).put(if (it.on) 1 else 0)) } }.toString(),
        ).apply()

    fun addEvents(list: List<PowerEvt>, nowMs: Long = System.currentTimeMillis()) {
        if (list.isEmpty()) return
        events = Stats.mergeEvents(events, list, nowMs)
    }

    fun removeEvent(at: Long) { events = events.filterNot { it.at / 60_000 == at / 60_000 } }

    /** Історія містить чуже — зібрати її з каналу заново. */
    fun rebuildEvents() {
        events = emptyList()
        backfilled = false
    }

    // --- графіки по днях (для статистики без каналу)
    var schedHistory: Map<LocalDate, List<Range>>
        get() = runCatching {
            val o = JSONObject(sp.getString("schedHist", "{}")!!)
            o.keys().asSequence().associate { k ->
                val a = o.getJSONArray(k)
                LocalDate.parse(k) to (0 until a.length()).map { val r = a.getJSONArray(it); Range(r.getInt(0), r.getInt(1), r.optInt(2) == 1) }
            }
        }.getOrDefault(emptyMap())
        private set(v) = sp.edit().putString(
            "schedHist",
            JSONObject().apply {
                v.forEach { (d, rs) -> put(d.toString(), JSONArray().apply { rs.forEach { put(JSONArray().put(it.start).put(it.end).put(if (it.possible) 1 else 0)) } }) }
            }.toString(),
        ).apply()

    fun rememberSchedule(day: DaySchedule?, today: LocalDate) {
        if (day == null || (day.ranges.isEmpty() && day.status != "ScheduleApplies")) return
        val h = schedHistory.toMutableMap()
        h[day.date] = day.ranges
        schedHistory = h.filterKeys { !it.isBefore(today.minusDays(Stats.KEEP_DAYS)) }
    }

    // --- що вже сповіщали (щоб не повторювати)
    fun mark(key: String): String? = sp.getString("n_$key", null)
    fun setMark(key: String, v: String?) = sp.edit().putString("n_$key", v).apply()

    /** v1 мав зашиті дефолти. Якщо це оновлення з v1 — зберігаємо їх, свіжа установка (друг) починає з нуля. */
    private fun migrate() {
        if (!sp.getBoolean("v2", false)) sp.edit().putBoolean("v2", true).apply()
        if (!sp.getBoolean("v3", false)) {
            // v2 знав лише Yasno: регіон 3 = Дніпро, інакше Київ
            if (!sp.contains("regionKey") && !sp.getString("group", "").isNullOrBlank()) {
                sp.edit().putString("regionKey", if (sp.getString("region", "25") == "3") "dnipro" else "kyiv").apply()
            }
            sp.edit().putBoolean("v3", true).apply()
        }
    }

    companion object {
        fun all(ctx: Context) = Settings(ctx).profiles.map { Prefs(ctx, it) }
    }
}

object Net {
    val UA = "Mozilla/5.0 (Linux; Android) SvitloWidget/${BuildConfig.VERSION_NAME}"

    /** GET сторінки. t.me — з обходом блокування через DNS (див. TgNet). */
    fun get(url: String, cacheDir: File? = null): String =
        if (url.startsWith(TgNet.PREFIX)) TgNet.get(url) else direct(url, cacheDir)

    /**
     * GET з кешем за ETag: якщо файл не змінився, сервер віддає 304 і нічого не качаємо.
     * Android сам просить gzip і розпаковує.
     */
    internal fun direct(url: String, cacheDir: File? = null): String {
        val key = cacheDir?.let { File(it, "http-" + Integer.toHexString(url.hashCode())) }
        val tagFile = key?.let { File(it.path + ".etag") }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.useCaches = false
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Language", "uk,en;q=0.5")
        if (key != null && key.exists() && tagFile!!.exists()) c.setRequestProperty("If-None-Match", tagFile.readText())
        try {
            val code = c.responseCode
            if (code == 304 && key != null && key.exists()) return key.readText()
            if (code !in 200..299) throw HttpError(code)
            val body = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val etag = c.getHeaderField("ETag")
            if (key != null) {
                if (etag != null) {
                    runCatching { key.writeText(body); tagFile!!.writeText(etag) }
                } else {
                    key.delete(); tagFile?.delete()
                }
            }
            return body
        } finally {
            c.disconnect()
        }
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

/** Пошук адреси та групи через Yasno. */
object Yasno {
    private const val A = "https://app.yasno.ua/api/blackout-service/public/shutdowns/addresses/v2"

    data class Item(val id: Int, val name: String)
    data class Region(val id: Int, val name: String, val hasCities: Boolean, val dsos: List<Item>)

    fun parseItems(json: String, nameKey: String = "value"): List<Item> {
        val a = JSONArray(json)
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Item(it.getInt("id"), it.optString(nameKey).trim()) }
    }

    fun parseRegions(json: String): List<Region> {
        val a = JSONArray(json)
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val ds = o.optJSONArray("dsos") ?: JSONArray()
            Region(
                o.getInt("id"), o.optString("value"), o.optBoolean("hasCities"),
                (0 until ds.length()).map { ds.getJSONObject(it) }.map { Item(it.getInt("id"), it.optString("name")) },
            )
        }
    }

    private fun city(cityId: Int?) = if (cityId != null) "&cityId=$cityId" else ""

    fun regions() = parseRegions(Net.get("$A/regions"))
    fun cities(region: Int, dso: Int, q: String) =
        parseItems(Net.get("$A/cities?regionId=$region&dsoId=$dso&query=${Net.enc(q)}"))
    fun streets(region: Int, dso: Int, cityId: Int?, q: String) =
        parseItems(Net.get("$A/streets?regionId=$region${city(cityId)}&dsoId=$dso&query=${Net.enc(q)}"))
    /** Не більше 20 будинків на запит (обмеження Yasno); query — підрядок номера. Повний список — HouseSearch.all. */
    fun houses(region: Int, dso: Int, cityId: Int?, street: Int, query: String = "") =
        parseItems(Net.get("$A/houses?regionId=$region${city(cityId)}&streetId=$street&dsoId=$dso&query=${Net.enc(query)}"))

    fun group(region: Int, dso: Int, cityId: Int?, street: Int, house: Int): String {
        val o = JSONObject(
            Net.get("$A/group?regionId=$region${city(cityId)}&streetId=$street&houseId=$house&dsoId=$dso"),
        )
        return "${o.getInt("group")}.${o.getInt("subgroup")}"
    }
}

object Repo {
    /** Оновлює всі налаштовані адреси. Лише з фонового потоку. */
    fun refreshAll(ctx: Context) {
        for (p in Prefs.all(ctx)) if (p.configured) runCatching { refresh(ctx, p.pid) }
    }

    /** Тягне TG-канал (якщо є) і графіки, зводить у Snapshot, зберігає і розсилає сповіщення. */
    @Synchronized
    fun refresh(ctx: Context, pid: Int = Settings(ctx).current): Snapshot {
        val cfg = Prefs(ctx, pid)
        cfg.lastAttempt = System.currentTimeMillis()
        val now = ZonedDateTime.now(KYIV)
        val prev = cfg.snapshot
        val errors = mutableListOf<String>()
        val channel = cfg.channel
        var group = cfg.group

        var msgs: List<Parser.TgMsg>? = null
        var page = ""
        if (channel.isNotBlank()) {
            try {
                val html = Net.get("https://t.me/s/$channel")
                page = html
                msgs = Parser.parseTelegram(html)
                Parser.channelTitle(html)?.let { if (it != cfg.channelTitle) cfg.channelTitle = it }
                if (msgs.isEmpty()) errors += "TG: постів не знайдено (канал публічний?)"
                cfg.addEvents(Parser.powerEvents(msgs))
                if (!cfg.backfilled && msgs.isNotEmpty()) backfill(cfg, msgs, now)
            } catch (e: Exception) {
                errors += "TG: ${e.message ?: e.javaClass.simpleName}"
            }
        }

        // Канал є, а група/регіон не задані — беремо з постів СвітлоБота
        if (msgs != null) {
            if (group.isBlank()) Parser.tgGroup(msgs)?.let { cfg.group = it; group = it }
            val was = cfg.regionDef
            if (was == null || was == RegionDef.OTHER) {
                val g = RegionDef.guess(msgs.joinToString("\n") { it.text }) ?: RegionDef.ofGroup(group).takeIf { was == null }
                // «Інша область» вибрана самим користувачем — міняємо лише на точну назву обленерго
                if (g != null && (was == null || g == RegionDef.CHERNIHIV)) cfg.setRegion(g)
            } else if (was == RegionDef.KYIV_REGION && cfg.address.isBlank() && group.isNotBlank()) {
                // пошук адреси в Yasno — кілька запитів, тож не частіше разу на добу
                val today = now.toLocalDate().toString()
                val api = ChannelAuto.KyivApi.live.takeIf { cfg.mark("region") != today }
                if (api != null) cfg.setMark("region", today)
                runCatching { ChannelAuto.kyivNotRegion(page, msgs, group, api) }.getOrNull()?.let { f ->
                    cfg.setRegion(RegionDef.KYIV)
                    f.address?.let { cfg.address = it }
                }
            }
        }

        val reg = cfg.regionDef
        // Кандидати графіків у порядку пріоритету
        val cands = mutableListOf<DaySchedule>()
        var anySource = false
        var attention: String? = null
        var dtekEmergency = false
        var dtek: Parser.DtekResult? = null
        // Райони адреси — щоб зрозуміти «екстрені в Бучанському та Вишгородському районах» (з адреси і постів каналу)
        val hints = (Parser.districtsIn(cfg.address) + (msgs?.let { m -> Parser.districtsIn(m.joinToString("\n") { it.text }) } ?: emptyList())).distinct()
        if (group.isNotBlank() && reg != null) {
            if (reg.yasnoRegion != null) try {
                val y = Parser.parseYasno(Net.get(Parser.yasnoUrl(cfg.region, cfg.dso), ctx.cacheDir), group)
                cands += listOfNotNull(y.first, y.second)
                anySource = true
            } catch (e: Exception) {
                errors += "Yasno: ${e.message ?: e.javaClass.simpleName}"
            }
            if (reg.dtek != null) try {
                val d = Parser.parseDtek(Net.get(Parser.dtekUrl(reg.dtek), ctx.cacheDir), group, hints)
                dtek = d
                cands += d.days
                attention = d.attention
                dtekEmergency = d.emergency
                anySource = true
            } catch (e: Exception) {
                errors += "${reg.dtekLabel}: ${e.message ?: e.javaClass.simpleName}"
            }
            if (reg.loe) try {
                Parser.parseLoe(Net.get(Parser.LOE_TODAY), group)?.let { cands += it }
                runCatching { Parser.parseLoe(Net.get(Parser.LOE_TOMORROW), group) }.getOrNull()?.let { cands += it }
                anySource = true
            } catch (e: Exception) {
                errors += "ЛОЕ: ${e.message ?: e.javaClass.simpleName}"
            }
        }

        // Остання подія «Світло зникло/з'явилося», звірена з тим, що справді є в каналі
        val ev = msgs?.let { lastEvent(cfg, channel, it, prev, now) }?.also { storeEvent(cfg, channel, it) }
        // Графік з каналу — лише запасний, коли Yasno/ДТЕК нічого не дали на цей день
        val tgScheds = msgs?.let { Parser.tgSchedules(it, group) }.orEmpty()
        val today = now.toLocalDate()

        fun pick(date: LocalDate, old: DaySchedule?): DaySchedule? {
            val c = cands.filter { it.date == date }
            val withRanges = c.firstOrNull { it.ranges.isNotEmpty() }
                ?: tgScheds[date]?.takeIf { it.ranges.isNotEmpty() }
            val status = when {
                c.any { it.status == "EmergencyShutdowns" } -> "EmergencyShutdowns"
                dtekEmergency && date == today -> "EmergencyShutdowns"
                withRanges == null && c.any { it.status == "WaitingForSchedule" } -> "WaitingForSchedule"
                else -> withRanges?.status ?: c.firstOrNull()?.status
            }
            return (withRanges ?: c.firstOrNull())?.copy(status = status)
                ?: tgScheds[date]?.takeIf { it.status == "ScheduleApplies" } // канал прямо пише «відключень не заплановано»
                ?: old?.takeIf { it.date == date }
        }

        val okAny = msgs != null || anySource
        val keepPrev = channel.isNotBlank() // без каналу старий live-статус не потрібен
        // Екстрені / аварійні — лише з Yasno і ДТЕК (оголошення ДТЕК розбираємо за змістом).
        // Пости каналу про екстрені — це пересказ тих самих оголошень, часто вже «замінено новим», тому їх не беремо.
        val notice: String? = null
        // Для перевірки: хто саме сказав «екстрені» і які джерела опитано
        val why = buildList {
            if (cands.any { it.date == today && it.status == "EmergencyShutdowns" && it.source == "yasno" }) {
                add("Yasno: для черги $group сьогодні статус «екстрені відключення»")
            }
            val upd = dtek?.updated?.let { " (оновлено ${it.substringAfter(' ')})" } ?: ""
            if (dtekEmergency) add("${reg?.dtekLabel ?: "ДТЕК"}$upd: ${dtek?.check?.sentence ?: attention?.take(160)}")
        }
        val checked = buildList {
            if (msgs != null) add("канал")
            if (reg?.yasnoRegion != null && cands.any { it.source == "yasno" }) add("Yasno")
            if (reg?.dtek != null && (cands.any { it.source == "dtek" } || attention != null)) add(reg.dtekLabel)
            if (reg?.loe == true && cands.any { it.source == "loe" }) add("ЛОЕ")
        }
        // Канал не завантажився — лишаємо те, що знали
        val usePrev = keepPrev && msgs == null && prev?.since != null && prev.powerOn != null
        val todayS = pick(today, listOfNotNull(prev?.today, prev?.tomorrow).firstOrNull { it.date == today })
        val tomorrowS = pick(today.plusDays(1), prev?.tomorrow)
        var liveOn = if (usePrev) prev!!.powerOn else ev?.on
        var liveSince = if (usePrev) prev!!.since else ev?.at
        var liveNext = if (usePrev) prev!!.tgNext else ev?.next
        // Закріплений «Стан мережі», який бот переписує, — свіжіший за останню подію, якщо оновлений пізніше
        var live = msgs?.let { liveStatusOf(cfg, channel, it, now) }
        // «Канал зупинено на технічну перерву» — статусу не віримо, доки бот не напише знову
        val pausedAt = pausedSince(cfg, channel, msgs)?.takeIf { p -> liveSince.let { it == null || p.isAfter(it) } }
        if (pausedAt != null) {
            live = null
            liveOn = null; liveSince = null; liveNext = null
        }
        if (live?.on != null && live.on != liveOn && (liveSince == null || live.at.isAfter(liveSince))) {
            liveOn = live.on; liveSince = null; liveNext = null
        }
        // «Світла немає» з каналу головніше за графік, скільки б воно не тривало. Виняток — channelDoubt.
        val scheds = cfg.schedHistory.toMutableMap().apply {
            todayS?.let { put(it.date, it.ranges) }
            tomorrowS?.let { put(it.date, it.ranges) }
        }
        val doubt = if (channel.isBlank() || liveOn != false) null else
            liveSince?.let { channelDoubt(cfg, channel, it, msgs, live?.takeIf { l -> l.on == false }?.at, now, scheds) }
        if (!msgs.isNullOrEmpty()) cfg.setMark("tgSeen", "$channel|${now.toInstant().toEpochMilli()}")
        if (doubt != null) {
            errors += doubt
            liveOn = null; liveSince = null; liveNext = null
        }
        // Напруга — лише якщо канал її публікує (СвітлоБот з вимірюванням напруги)
        var volt: Parser.Volt? = null
        var voltDay: String? = null
        if (channel.isNotBlank()) {
            volt = msgs?.let { Parser.lastVoltage(it) }
            voltDay = msgs?.let { Parser.voltReport(it) } ?: prev?.voltDay
            // Бот пише напругу лише при зміні — останнє значення зберігаємо окремо від знімка,
            // щоб не губити його, коли знімок скидається (пересохранили канал, змінили адресу).
            val stored = storedVolt(cfg, channel)
            if (volt == null && prev?.volt == null && stored == null && msgs != null && cfg.mark("voltScan2") != channel) {
                cfg.setMark("voltScan2", channel)
                volt = findOlderVolt(cfg, msgs)
            }
            volt = listOfNotNull(volt, live?.volt, prev?.volt, stored).maxByOrNull { it.at }
            volt?.let { storeVolt(cfg, channel, it) }
        }
        val snap = Snapshot(
            volt = volt,
            voltDay = voltDay,
            pausedAt = pausedAt,
            powerOn = liveOn,
            since = liveSince,
            // «Наступне планове: …» з поста стосується найближчої доби — зі старого поста не показуємо
            tgNext = liveNext?.takeIf { liveSince != null && Duration.between(liveSince, now).toHours() < 24 },
            today = todayS,
            tomorrow = tomorrowS,
            notice = notice,
            fetchedAt = if (okAny) now else prev?.fetchedAt,
            errors = errors,
            attention = (attention?.let { a ->
                val c = dtek?.check
                when {
                    c?.state == Parser.Em.PARTIAL ->
                        "екстрені лише в ${c.districts.joinToString(", ") { "${it}ому" }} р-ні(ах); твій район невідомий — вкажи канал СвітлоБота або адресу з районом.\n$a"
                    c?.state == Parser.Em.NO && c.districts.isNotEmpty() ->
                        "екстрені в ${c.districts.joinToString(", ") { "${it}ому" }} р-ні(ах), твого району це не стосується.\n$a"
                    else -> a
                }
            }) ?: prev?.attention?.takeIf { !okAny },
            why = why,
            checked = checked,
        )
        cfg.snapshot = snap
        cfg.rememberSchedule(snap.today, today)
        cfg.rememberSchedule(snap.tomorrow, today)
        runCatching { Notifier.onUpdate(ctx, cfg, snap, now) }
        return snap
    }

    /**
     * Чому не віримо «світла немає» з каналу; null — віримо.
     *  • канал відкрився — віримо, доки бот не мовчить кілька діб поспіль (Parser.channelSilent);
     *  • не відкрився — віримо, доки за графіком не минуло кілька відключень, відколи ми востаннє його бачили.
     * Для «світло є» не потрібно: тиша означає, що світло просто не вимикали (про паузу бот пише сам).
     */
    internal fun channelDoubt(
        cfg: Prefs, channel: String, since: ZonedDateTime, msgs: List<Parser.TgMsg>?, pinnedAt: ZonedDateTime?,
        now: ZonedDateTime, scheds: Map<LocalDate, List<Range>>,
    ): String? {
        if (!msgs.isNullOrEmpty()) {
            val botAt = listOfNotNull(Parser.channelState(msgs)?.at, pinnedAt).maxOrNull()
            if (!Parser.channelSilent(since, botAt, now)) return null
            return "Канал: останній пост про світло ${Texts.time(since, now)} — бот каналу, схоже, не працює. Показую за графіком."
        }
        val p = cfg.mark("tgSeen").orEmpty().split('|')
        val seen = p.getOrNull(1)?.toLongOrNull()?.takeIf { p[0] == channel }?.let { java.time.Instant.ofEpochMilli(it).atZone(KYIV) }
        val known = listOfNotNull(since, seen).max()
        if (!Parser.outagesMissed(known, now, scheds)) return null
        return "Канал: не бачу новин про світло з ${Texts.time(known, now)}. Показую за графіком."
    }

    /** Відколи канал на технічній перерві (null — працює). Пам'ятаємо: у каналах-групах пост швидко зникає зі сторінки. */
    private fun pausedSince(cfg: Prefs, channel: String, msgs: List<Parser.TgMsg>?): ZonedDateTime? {
        if (channel.isBlank()) return null
        val st = msgs?.let { Parser.channelState(it) }
        if (st != null) {
            val v = if (st.paused) "$channel|${st.at.toInstant().toEpochMilli()}" else ""
            if (cfg.mark("paused").orEmpty() != v) cfg.setMark("paused", v)
        }
        val p = cfg.mark("paused").orEmpty().split('|')
        if (p.size < 2 || p[0] != channel) return null
        return p[1].toLongOrNull()?.let { java.time.Instant.ofEpochMilli(it).atZone(KYIV) }
    }

    /** Один раз гортає канал назад (до ~31 дня, до 60 сторінок), щоб одразу була статистика за місяць. */
    private fun backfill(cfg: Prefs, first: List<Parser.TgMsg>, now: ZonedDateTime) {
        var oldest = first
        for (i in 0 until 60) {
            val minId = oldest.filter { it.id > 0 }.minOfOrNull { it.id } ?: break
            if (oldest.minOf { it.time }.isBefore(now.minusDays(31))) break
            val page = runCatching { Parser.parseTelegram(Net.get("https://t.me/s/${cfg.channel}?before=$minId")) }.getOrNull()
                ?: break
            if (page.isEmpty()) break
            cfg.addEvents(Parser.powerEvents(page))
            oldest = page
        }
        cfg.backfilled = true
    }

    /**
     * Закріплений «Стан мережі». Пост старий і з часом зникає з першої сторінки t.me/s —
     * тоді беремо його окремо за запам'ятованим номером («канал|id»).
     */
    private fun liveStatusOf(cfg: Prefs, channel: String, msgs: List<Parser.TgMsg>, now: ZonedDateTime): Parser.LiveStatus? {
        Parser.liveStatus(msgs, now)?.let {
            if (cfg.mark("liveMsg") != "$channel|${it.id}") cfg.setMark("liveMsg", "$channel|${it.id}")
            return it
        }
        val p = cfg.mark("liveMsg")?.split('|') ?: return null
        val id = p.getOrNull(1)?.toIntOrNull()?.takeIf { p[0] == channel } ?: return null
        if (msgs.any { it.id == id }) return null // пост на сторінці, але вже не «Стан мережі»
        val page = runCatching { Parser.parseTelegram(Net.get("https://t.me/s/$channel?before=${id + 1}")) }.getOrNull()
            ?: return null
        val s = Parser.liveStatus(page.filter { it.id == id }, now)
        if (s == null) cfg.setMark("liveMsg", "") // пост видалили — більше не шукаємо
        return s
    }

    /** Остання відома напруга каналу: «канал|V|мс|u». Лише для цього ж каналу. */
    fun storedVolt(cfg: Prefs, channel: String): Parser.Volt? {
        val p = cfg.mark("lastVolt")?.split('|') ?: return null
        if (p.size < 4 || p[0] != channel) return null
        val v = p[1].toDoubleOrNull() ?: return null
        val ms = p[2].toLongOrNull() ?: return null
        return Parser.Volt(v, java.time.Instant.ofEpochMilli(ms).atZone(KYIV), p[3] == "1")
    }

    private fun storeVolt(cfg: Prefs, channel: String, v: Parser.Volt) =
        cfg.setMark("lastVolt", "$channel|${v.v}|${v.at.toInstant().toEpochMilli()}|${if (v.unconfirmed) 1 else 0}")

    /**
     * Бот пише напругу лише при зміні, тож на першій сторінці її може не бути. Один раз на канал гортаємо назад:
     * до 20 сторінок (≈400 постів), але не глибше 30 днів.
     */
    private fun findOlderVolt(cfg: Prefs, first: List<Parser.TgMsg>): Parser.Volt? =
        scanBack(cfg, first) { Parser.lastVoltage(it) }

    /** Результат гортання: ok = false — мережа підвела, тож «не знайшли» нічого не означає. */
    private class Scan<T>(val found: T?, val ok: Boolean)

    /** Гортає канал назад сторінками по ~20 постів, поки find не знайде (до 20 сторінок, не глибше 30 днів). */
    private fun <T> scan(
        first: List<Parser.TgMsg>, now: ZonedDateTime, older: (Int) -> List<Parser.TgMsg>?, find: (List<Parser.TgMsg>) -> T?,
    ): Scan<T> {
        val limit = now.minusDays(SCAN_DAYS)
        var oldest = first
        repeat(SCAN_PAGES) {
            val minId = oldest.filter { it.id > 0 }.minOfOrNull { it.id } ?: return Scan(null, true)
            val page = older(minId) ?: return Scan(null, false)
            if (page.isEmpty()) return Scan(null, true)
            find(page)?.let { return Scan(it, true) }
            if (page.minOf { it.time }.isBefore(limit)) return Scan(null, true)
            oldest = page
        }
        return Scan(null, true)
    }

    private fun <T> scanBack(cfg: Prefs, first: List<Parser.TgMsg>, find: (List<Parser.TgMsg>) -> T?): T? =
        scan(first, ZonedDateTime.now(KYIV), { olderPage(cfg.channel, it) }, find).found

    /** Сторінка каналу перед постом id; null — не завантажилась. */
    private fun olderPage(channel: String, id: Int): List<Parser.TgMsg>? =
        runCatching { Parser.parseTelegram(Net.get("https://t.me/s/$channel?before=$id")) }.getOrNull()

    /** Скільки чекаємо, доки пост зі сповіщення з'явиться на t.me/s, перш ніж вважати його видаленим. */
    private const val MISSING_MIN = 10L

    /**
     * Остання подія «є/немає світла». Знаємо її зі сторінки, зі сповіщень, історії та минулого знімка, але правда — те,
     * що зараз є в каналі: пост могли видалити, а стара історія — бути від іншого каналу. Тому:
     *  • подія мала б бути на сторінці, а її немає довше [MISSING_MIN] хв — забуваємо її;
     *  • подія старша за сторінку (у каналах-групах багато інших постів) — один раз гортаємо назад і звіряємо.
     */
    internal fun lastEvent(
        cfg: Prefs, channel: String, msgs: List<Parser.TgMsg>, prev: Snapshot?, now: ZonedDateTime,
        older: (Int) -> List<Parser.TgMsg>? = { olderPage(channel, it) },
    ): Parser.PowerEvent? {
        var shown = if (prev?.powerOn != null && prev.since != null) Parser.PowerEvent(prev.powerOn, prev.since, prev.tgNext) else null
        fun known() = listOfNotNull(
            shown,
            cfg.events.maxByOrNull { it.at }?.let { Parser.PowerEvent(it.on, java.time.Instant.ofEpochMilli(it.at).atZone(KYIV), null) },
            storedEvent(cfg, channel),
        ).maxByOrNull { it.at }
        if (msgs.isEmpty()) return known()

        val page = Parser.lastPowerEvent(msgs)
        var k = known()
        var sure = false // новішої події точно немає — старіші з тих, що зникли, вже не чекаємо
        while (k != null && (page == null || k.at.isAfter(page.at)) && Parser.absent(k, msgs)) {
            if (!sure && !missingLong(cfg, evKey(channel, k), now)) return k
            sure = true
            if (shown?.at?.isEqual(k.at) == true) shown = null
            if (storedEvent(cfg, channel)?.at?.isEqual(k.at) == true) cfg.setMark("lastEvt", null)
            cfg.removeEvent(k.at.toInstant().toEpochMilli())
            cfg.setMark("evScan", null) // те, що знали, виявилось хибним — канал треба перечитати
            k = known()
        }
        if (page != null && (k == null || !k.at.isAfter(page.at))) {
            if (cfg.mark("evMiss") != null) cfg.setMark("evMiss", null) // подія в каналі є — чекати більше нічого
            return page
        }

        if (k != null && cfg.mark("evOk") == evKey(channel, k)) return k
        if (k == null && cfg.mark("evScan") == channel) return null
        val sc = scan(msgs, now, older) { Parser.lastPowerEvent(it) }
        if (!sc.ok) return k // звіримо наступного разу
        cfg.setMark("evScan", channel)
        val real = listOfNotNull(page, sc.found).maxByOrNull { it.at } ?: k ?: return null
        if (k != null && k.at.isAfter(real.at)) cfg.rebuildEvents()
        cfg.addEvents(listOf(evtNow(real.on, real.at)))
        cfg.setMark("evOk", evKey(channel, real))
        return if (k != null && k.on == real.on && k.at.isEqual(real.at)) k else real
    }

    private fun evKey(channel: String, e: Parser.PowerEvent) = "$channel|${if (e.on) 1 else 0}|${e.at.toInstant().toEpochMilli()}"

    private fun missingLong(cfg: Prefs, key: String, now: ZonedDateTime): Boolean {
        val ms = now.toInstant().toEpochMilli()
        val since = cfg.mark("evMiss")?.takeIf { it.startsWith("$key|") }?.substringAfterLast('|')?.toLongOrNull()
        if (since == null) cfg.setMark("evMiss", "$key|$ms")
        return since != null && ms - since >= MISSING_MIN * 60_000
    }

    private const val SCAN_PAGES = 20
    private const val SCAN_DAYS = 30L

    /** Остання подія каналу поза 15-денною історією: «канал|1/0|мс». */
    private fun storedEvent(cfg: Prefs, channel: String): Parser.PowerEvent? {
        val p = cfg.mark("lastEvt")?.split('|') ?: return null
        if (p.size < 3 || p[0] != channel) return null
        val ms = p[2].toLongOrNull() ?: return null
        return Parser.PowerEvent(p[1] == "1", java.time.Instant.ofEpochMilli(ms).atZone(KYIV), null)
    }

    private fun storeEvent(cfg: Prefs, channel: String, e: Parser.PowerEvent) =
        cfg.setMark("lastEvt", evKey(channel, e))

    fun evtNow(on: Boolean, at: ZonedDateTime) = PowerEvt(at.toInstant().toEpochMilli(), on)
}
