// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** Чисті функції без Android API — їх перевіряють unit-тести. */
object Parser {

    data class TgMsg(val time: ZonedDateTime, val text: String, val id: Int = 0)

    data class PowerEvent(val on: Boolean, val at: ZonedDateTime, val next: String?)

    // ---------- Telegram (публічний прев'ю t.me/s/<канал>) ----------

    private val textRe = Regex(
        """class="tgme_widget_message_text[^"]*"[^>]*>(.*?)</div>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val timeRe = Regex("""<time datetime="([^"]+)"""")
    private val postIdRe = Regex("""data-post="[^"/]+/(\d+)"""")

    fun parseTelegram(html: String): List<TgMsg> =
        html.split("tgme_widget_message_wrap").drop(1).mapNotNull { part ->
            // «канал закріпив «…»» — застаріла копія тексту на момент закріплення, не окремий пост
            if (part.contains("service_message")) return@mapNotNull null
            val t = textRe.find(part) ?: return@mapNotNull null
            val dt = timeRe.findAll(part).lastOrNull() ?: return@mapNotNull null
            val time = try {
                OffsetDateTime.parse(dt.groupValues[1]).atZoneSameInstant(KYIV)
            } catch (e: Exception) {
                return@mapNotNull null
            }
            TgMsg(time, htmlToText(t.groupValues[1]), postIdRe.find(part)?.groupValues?.get(1)?.toIntOrNull() ?: 0)
        }.sortedBy { it.time }

    fun htmlToText(s: String): String {
        var t = s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        t = t.replace(Regex("<[^>]+>"), "")
        t = t.replace(Regex("&#(\\d+);")) { String(Character.toChars(it.groupValues[1].toInt())) }
        t = t.replace(Regex("&#x([0-9a-fA-F]+);")) { String(Character.toChars(it.groupValues[1].toInt(16))) }
        t = t.replace("&quot;", "\"").replace("&apos;", "'").replace("&nbsp;", " ")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        return t.lines().joinToString("\n") { it.trim() }.trim()
    }

    private val eventRe = Regex("""(\d{1,2}):(\d{2})\s+Світло\s+(з.явилося|зникло)""")
    private val nextRe = Regex("""Наступне планове:\s*(\d{1,2}:\d{2})\s*[-–]\s*(\d{1,2}:\d{2})""")
    private val waitRe = Regex("""Очікуємо за розкладом о\s*(\d{1,2}:\d{2})""")

    private fun eventOf(m: TgMsg): PowerEvent? {
        val r = eventRe.find(m.text) ?: return null
        val h = r.groupValues[1].toInt()
        val mi = r.groupValues[2].toInt()
        if (h > 23 || mi > 59) return null
        val on = r.groupValues[3] != "зникло"
        var at = ZonedDateTime.of(m.time.toLocalDate(), LocalTime.of(h, mi), KYIV)
        if (at.isAfter(m.time.plusMinutes(2))) at = at.minusDays(1)
        val next = nextRe.find(m.text)?.let { "Наступне планове: ${it.groupValues[1]}–${it.groupValues[2]}" }
            ?: waitRe.find(m.text)?.let { "Очікуємо за розкладом о ${it.groupValues[1]}" }
        return PowerEvent(on, at, next)
    }

    /**
     * Остання подія СвітлоБота «🟢 Світло з'явилося» / «🔴 Світло зникло» — за часом самої події, а не поста:
     * адмін може ще раз переслати старий пост. «Зникло» і «з'явилося» в одну хвилину — вірний пізніший пост.
     */
    fun lastPowerEvent(msgs: List<TgMsg>): PowerEvent? =
        msgs.mapNotNull { eventOf(it) }.asReversed().maxByOrNull { it.at }

    /**
     * Подія мала б бути видна на сторінці каналу (є старіші за неї пости), але її там немає:
     * пост видалили або подія взялася не з цього каналу. 5 хв запасу — бот пише із запізненням.
     */
    fun absent(e: PowerEvent, msgs: List<TgMsg>): Boolean {
        val oldest = msgs.minOfOrNull { it.time } ?: return false
        return e.at.isAfter(oldest.plusMinutes(5)) &&
            msgs.none { m -> eventOf(m)?.let { it.on == e.on && it.at.isEqual(e.at) } == true }
    }

    /** Усі події «є/немає світла» зі сторінки — для статистики. */
    fun powerEvents(msgs: List<TgMsg>): List<PowerEvt> =
        msgs.mapNotNull { eventOf(it) }.map { PowerEvt(it.at.toInstant().toEpochMilli(), it.on) }

    private val rangeRe = Regex("""(\d{1,2}):(\d{2})\s*[-–—]\s*(\d{1,2}):(\d{2})""")
    private val dateRe = Regex("""\b(\d{2})\.(\d{2})(?:\.(\d{2,4}))?\b""")

    private val months = listOf("січня", "лютого", "березня", "квітня", "травня", "червня", "липня", "серпня", "вересня", "жовтня", "листопада", "грудня")
    private val dayMonthRe = Regex("""\b(\d{1,2})\s+(${months.joinToString("|")})""", RegexOption.IGNORE_CASE)
    /** «✅ Відключень не прогнозується», «🔌Відключення світла не заплановано» — графік є, і він порожній. */
    private val noOutagesRe = Regex(
        """відключ\S*\s+(?:світла\s+)?(?:не\s+(?:запланован|прогноз|передбач|очіку|планує|буде)|немає)|без\s+відключень""",
        RegexOption.IGNORE_CASE,
    )
    /** «група 5.1», «черги 1.1, 1.2», «1.1 група»; (?!\d) — щоб дату 27.12 не прийняти за групу 27.1. */
    private val groupInRe = Regex(
        """(?:груп\S*|черг\S*)\s*:?\s*\d{1,2}\.\d(?!\d)(?:\s*(?:,|/|та|і|й)\s*\d{1,2}\.\d(?!\d))*|\d{1,2}\.\d\s+(?:група|черга)""",
        RegexOption.IGNORE_CASE,
    )
    private val groupNumRe = Regex("""\d{1,2}\.\d(?!\d)""")

    /** У графіку названо лише чужі черги. «5» підходить до «5.1»: підчергу могли не вказати. */
    private fun foreignGroup(sec: String, group: String): Boolean {
        if (group.isBlank()) return false
        val named = groupInRe.findAll(sec).flatMap { groupNumRe.findAll(it.value) }.map { it.value }.toList()
        return named.isNotEmpty() && named.none { it == group || it.startsWith("$group.") }
    }

    /** Початок розділу з графіком на одну добу. */
    private val schedHeadRe = Regex("""Графік відключень|Змінився графік|Коригування змін графіка|🔖\s*на (сьогодні|завтра)""")

    private fun ranges(text: String): List<Range> = rangeRe.findAll(text).mapNotNull {
        val s = it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt()
        val e = it.groupValues[3].toInt() * 60 + it.groupValues[4].toInt()
        if (e > s && e <= 1440) Range(s, e) else null
    }.toList()

    private fun dateIn(text: String, base: LocalDate): LocalDate? {
        val (d, mo) = dayMonthRe.find(text)?.let { it.groupValues[1].toInt() to months.indexOf(it.groupValues[2].lowercase()) + 1 }
            ?: dateRe.find(text)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
            ?: return null
        val parsed = runCatching { LocalDate.of(base.year, mo, d) }.getOrNull() ?: return null
        return when {
            parsed.isBefore(base.minusDays(180)) -> parsed.plusYears(1)
            parsed.isAfter(base.plusDays(180)) -> parsed.minusYears(1)
            else -> parsed
        }
    }

    /**
     * Графіки з постів каналу, по днях (новіший пост перемагає). Формати СвітлоБота:
     *  «🗓️Графік відключень, 1.1 група / 7:30 - 15:30»;
     *  «Графік відключень на середу, 2 грудня / 💡Група 4.1 / 00:00 - 03:00 (3 год.)» — кілька днів в одному пості;
     *  «Змінився графік на середу, 2 грудня … Стало: 00:00 - 03:00, 06:00 - 10:00»;
     *  «Розклад: 🔖 на сьогодні, 02.12.2026: 🪫 00:00 - 03:00 / 🔋 03:00 - 06:30» (🔋 — світло є).
     * group — черга адреси: у деяких каналах є графіки кількох черг, чужі пропускаємо.
     */
    fun tgSchedules(msgs: List<TgMsg>, group: String = ""): Map<LocalDate, DaySchedule> {
        val out = LinkedHashMap<LocalDate, DaySchedule>()
        for (m in msgs) {
            val heads = schedHeadRe.findAll(m.text).toList()
            heads.forEachIndexed { i, h ->
                val sec = m.text.substring(h.range.first, if (i + 1 < heads.size) heads[i + 1].range.first else m.text.length)
                if (foreignGroup(sec, group)) return@forEachIndexed
                val head = sec.lines().first()
                val base = m.time.toLocalDate()
                val date = when {
                    head.contains("на завтра") -> base.plusDays(1)
                    else -> dateIn(head, base) ?: base
                }
                val rs = when {
                    h.value.startsWith("Змінився") || h.value.startsWith("Коригування") ->
                        sec.lines().firstOrNull { it.trim().startsWith("Стало:") }?.let { ranges(it) } ?: return@forEachIndexed
                    else -> ranges(
                        sec.lines().filterNot {
                            it.contains("🔋") || it.contains("Додали") || it.contains("Скасували") || it.contains("Далі")
                        }.joinToString("\n"),
                    )
                }
                // без самого заголовка: «Графік відключень немає» — це не «відключень немає»
                val none = rs.isEmpty() && noOutagesRe.containsMatchIn(sec.substring(h.value.length))
                out[date] = DaySchedule(date, mergeRanges(rs), if (none) "ScheduleApplies" else null, "tg")
            }
        }
        return out
    }

    /** Графік з найновішого поста (для сумісності). */
    fun tgSchedule(msgs: List<TgMsg>): DaySchedule? {
        val m = msgs.lastOrNull { schedHeadRe.containsMatchIn(it.text) } ?: return null
        return tgSchedules(listOf(m)).values.lastOrNull()
    }

    private val voltRe = Regex("""(\d{3})(?:[.,]\d+)?\s*V\b""")

    /** Напруга з каналу СвітлоБота (функція є не в усіх каналах). Норма в Україні 230 V ±10% = 207…253. */
    data class Volt(val v: Double, val at: ZonedDateTime, val unconfirmed: Boolean = false) {
        val state: String get() = when {
            v < 207 -> "low"
            v > 253 -> "high"
            else -> "ok"
        }
    }

    private val arrowVoltRe = Regex("""(\d{2,3}(?:[.,]\d+)?)\s*→\s*(\d{2,3}(?:[.,]\d+)?)\s*V\b""")
    private val oneVoltRe = Regex("""(\d{2,3}(?:[.,]\d+)?)\s*V\b""")
    private val voltAtRe = Regex("""(?:Станом на|(?:^|[^\p{L}])[оз])\s+(\d{1,2}):(\d{2})""")
    private val voltDayRe = Regex("""Напруга:\s*(мін[^|\n]*?V)""")
    private val outOfNormRe = Regex("""Поза нормою:\s*([^|\n#]+)""")

    /**
     * Остання поточна напруга: «Станом на 00:03 у нормі: 229.1 V», «Напруга піднялась 215 → 225 V о 23:13»,
     * «Низька напруга 207 V, з 01:19», «Напруга після відновлення: 218 V (у нормі)»,
     * «Різка зміна напруги 198 → 221 V … не підтверджене». Бот пише лише при зміні — остання і є поточна.
     */
    fun lastVoltage(msgs: List<TgMsg>): Volt? {
        for (m in msgs.asReversed()) {
            val t = m.text
            if (t.contains("Звіт за добу")) continue
            if (liveRe.containsMatchIn(t)) continue // закріплений «Стан мережі» — див. liveStatus
            if (!t.contains("напруг", true) && !t.contains("нормі", true)) continue
            val raw = arrowVoltRe.find(t)?.groupValues?.get(2) ?: oneVoltRe.find(t)?.groupValues?.get(1) ?: continue
            val v = raw.replace(',', '.').toDoubleOrNull()?.takeIf { it >= 100 } ?: continue
            var at = m.time
            voltAtRe.find(t)?.let {
                val h = it.groupValues[1].toInt()
                val mi = it.groupValues[2].toInt()
                if (h <= 23 && mi <= 59) {
                    var a = m.time.withHour(h).withMinute(mi).withSecond(0).withNano(0)
                    if (a.isAfter(m.time.plusMinutes(2))) a = a.minusDays(1)
                    at = a
                }
            }
            return Volt(v, at, t.contains("не підтверджен", true))
        }
        return null
    }

    private val liveRe = Regex("""Стан мережі\s*\(оновлено о\s+(\d{1,2}):(\d{2})\)""")

    /** Закріплений пост, який бот редагує: «⚡ Стан мережі (оновлено о 15:06): 🟢 Світло є / Напруга: 225 V». */
    data class LiveStatus(val id: Int, val at: ZonedDateTime, val on: Boolean?, val volt: Volt?)

    /**
     * Бот не пише нових постів, а переписує один закріплений — тож дата поста стара, а свіжий лише час
     * «оновлено о». Відлічуємо його від «зараз», а не від дати поста.
     */
    fun liveStatus(msgs: List<TgMsg>, now: ZonedDateTime): LiveStatus? {
        val m = msgs.filter { liveRe.containsMatchIn(it.text) }.maxByOrNull { it.id } ?: return null
        val g = liveRe.find(m.text)!!.groupValues
        val h = g[1].toInt()
        val mi = g[2].toInt()
        if (h > 23 || mi > 59) return null
        var at = now.withHour(h).withMinute(mi).withSecond(0).withNano(0)
        if (at.isAfter(now.plusMinutes(2))) at = at.minusDays(1)
        if (at.isBefore(m.time.minusMinutes(2))) at = m.time // не редагувався з публікації
        val t = m.text
        val on = when {
            t.contains("Світла немає", true) || t.contains("🔴") -> false
            t.contains("Світло є", true) || t.contains("🟢") -> true
            else -> null
        }
        val volt = Regex("""Напруга:\s*(\d{2,3}(?:[.,]\d+)?)\s*V\b""").find(t)?.groupValues?.get(1)
            ?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it >= 100 }?.let { Volt(it, at) }
        return LiveStatus(m.id, at, on, volt)
    }

    /** «мін 217 / сер 226 / макс 232 V · поза нормою: не було» з останнього «Звіт за добу». */
    fun voltReport(msgs: List<TgMsg>): String? {
        val m = msgs.lastOrNull { it.text.contains("Звіт за добу") && voltDayRe.containsMatchIn(it.text) } ?: return null
        val day = voltDayRe.find(m.text)!!.groupValues[1].trim()
        val out = outOfNormRe.find(m.text)?.groupValues?.get(1)?.trim()
        return day + (out?.let { " · поза нормою: $it" } ?: "")
    }

    /**
     * Останній «пульс» бота з напругою: «🟢 Станом на 11:32 у нормі: 227.5 V», «ℹ️ Звіт за добу … Напруга: мін 217 / … V».
     * Напругу міряє пристрій у мережі — отже, бот живий і світло було.
     */
    fun lastHeartbeat(msgs: List<TgMsg>): ZonedDateTime? = msgs.lastOrNull { m ->
        voltRe.findAll(m.text).any { it.groupValues[1].toInt() >= 150 }
    }?.time

    private val pauseRe = Regex("""^[^\p{L}\d]*Канал зупинено на технічну перерву""", RegexOption.IGNORE_CASE)
    private val resumeRe = Regex("""^[^\p{L}\d]*Роботу каналу відновлено""", RegexOption.IGNORE_CASE)

    /** Стан каналу за останнім постом бота: paused — «⚠️ Канал зупинено на технічну перерву!». */
    data class ChannelState(val paused: Boolean, val at: ZonedDateTime)

    /**
     * Канал на паузі чи працює. Знімає паузу «✅ Роботу каналу відновлено!» або будь-який новіший пост бота
     * (світло, графік, напруга). Чужі пости в каналах-групах не рахуються. null — постів бота немає.
     */
    fun channelState(msgs: List<TgMsg>): ChannelState? {
        for (m in msgs.asReversed()) {
            if (pauseRe.containsMatchIn(m.text)) return ChannelState(true, m.time)
            if (resumeRe.containsMatchIn(m.text) || schedHeadRe.containsMatchIn(m.text) ||
                lastPowerEvent(listOf(m)) != null || lastHeartbeat(listOf(m)) != null
            ) return ChannelState(false, m.time)
        }
        return null
    }

    /** Скільки діб бот має не писати нічого взагалі, щоб вважати його непрацюючим. */
    const val SILENT_DAYS = 3L

    /**
     * Канал відкрився, у ньому «світла немає», але бот мовчить уже [SILENT_DAYS] доби — не лише про світло,
     * а й про графік чи напругу. Коротша тиша — не поломка: світла може не бути й добу, і дві, а бот пише лише про зміни.
     * botAt — останній пост бота будь-якого виду.
     */
    fun channelSilent(lastAt: ZonedDateTime, botAt: ZonedDateTime?, now: ZonedDateTime): Boolean =
        Duration.between(listOfNotNull(lastAt, botAt).max(), now).toHours() >= SILENT_DAYS * 24

    /**
     * Канал не відкривається: чи могло світло з'явитися, поки ми його не бачимо — відтоді за графіком минуло
     * кілька відключень. lastAt — коли востаннє знали стан напевно, scheds — графіки по днях (історія + сьогодні/завтра).
     */
    fun outagesMissed(lastAt: ZonedDateTime, now: ZonedDateTime, scheds: Map<LocalDate, List<Range>>): Boolean {
        val age = Duration.between(lastAt, now)
        if (age.toHours() >= 48) return true
        // відключення в абсолютному часі; 22:30–24:00 + 00:00–03:30 — одне
        val wins = mutableListOf<Pair<ZonedDateTime, ZonedDateTime>>()
        var d = lastAt.toLocalDate()
        while (!d.isAfter(now.toLocalDate())) {
            for (r in scheds[d].orEmpty().filter { !it.possible }.sortedBy { it.start }) {
                val s = d.atStartOfDay(KYIV).plusMinutes(r.start.toLong())
                val e = d.atStartOfDay(KYIV).plusMinutes(r.end.toLong())
                val l = wins.lastOrNull()
                if (l != null && !s.isAfter(l.second)) wins[wins.size - 1] = l.first to maxOf(l.second, e) else wins += s to e
            }
            d = d.plusDays(1)
        }
        val missed = wins.count { (s, e) -> s.isAfter(lastAt.plusMinutes(20)) && e.isBefore(now.minusMinutes(20)) }
        return missed >= 2 || (missed >= 1 && age.toHours() >= 24)
    }

    data class Notice(val text: String, val at: ZonedDateTime)

    private val untilRe = Regex("""орієнтовно до\s*(\d{1,2}):(\d{2})""")

    /** Пост СвітлоБота про екстрені: «🚨 адреса · черга · Аварійні ремонтні роботи…», «📢 ДТЕК повідомляє: …графіки не діють». */
    private fun isNoticePost(t: String) =
        t.startsWith("🚨") ||
            ((t.startsWith("📢") || t.startsWith("⚠") || t.startsWith("❗") ||
                t.contains("графік не діє", true) || t.contains("графіки не діють", true)) && isEmergencyText(t))

    /** Кінець екстрених: «✅ …знято», або нове 📢 вже без екстрених (графіки знову діють). */
    private fun isEndPost(t: String) =
        t.startsWith("✅") || t.contains("знято", true) || t.contains("скасовано", true) ||
            (t.startsWith("📢") && !isEmergencyText(t))

    /**
     * Чинне повідомлення каналу про екстрені / аварійні відключення.
     * Не чинне, якщо бот уже дописав у пост «❎ неактуально», після нього був пост «✅ …знято»,
     * минув час «орієнтовно до HH:MM» (+3 год запасу) або минуло 24 год.
     * Новий пост «Графік відключень» екстрені НЕ скасовує — бот публікує графік і під час них.
     */
    fun tgNoticeFull(msgs: List<TgMsg>, now: ZonedDateTime): Notice? {
        val i = msgs.indexOfLast { isNoticePost(it.text) }
        if (i < 0) return null
        val n = msgs[i]
        if (n.text.contains("неактуально", true)) return null
        if (msgs.drop(i + 1).any { isEndPost(it.text) }) return null
        if (n.time.isAfter(now.plusMinutes(5)) || Duration.between(n.time, now).toHours() >= 24) return null
        untilRe.find(n.text)?.let { m ->
            val h = m.groupValues[1].toInt()
            val mi = m.groupValues[2].toInt()
            if (h <= 23 && mi <= 59) {
                var until = n.time.withHour(h).withMinute(mi).withSecond(0).withNano(0)
                if (until.isBefore(n.time.minusHours(1))) until = until.plusDays(1)
                if (now.isAfter(until.plusHours(3))) return null
            }
        }
        return Notice(noticeText(n.text), n.time)
    }

    fun tgNotice(msgs: List<TgMsg>, now: ZonedDateTime): String? = tgNoticeFull(msgs, now)?.text

    private fun noticeText(t: String): String {
        val lines = t.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("❎") && !it.startsWith("🔄") }
        val first = lines.firstOrNull() ?: return "екстрені відключення"
        if (first.startsWith("🚨")) {
            // «🚨 м. Київ, вул. …, 4 · черга 1.1 · Аварійні ремонтні роботи · з 07:34 · орієнтовно до 11:34»
            val parts = first.split("·").map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("🚨") && !it.startsWith("черга") }
            return (parts.joinToString(" · ").ifEmpty { first.removePrefix("🚨").trim() }).take(120)
        }
        // «⚠️Екстрені відключення у Бучанському районі з 08:23» — заголовок і є суть
        val head = first.trimStart { !it.isLetterOrDigit() }
        if (!first.startsWith("📢") && isEmergencyText(head)) return head.take(120)
        // 📢 — беремо речення, де саме сказано про екстрені / аварійні
        val body = lines.drop(if (first.startsWith("📢")) 1 else 0).joinToString(" ")
        val sentence = body.split(Regex("""(?<=[.!])\s+""")).firstOrNull { isEmergencyText(it) }
        return (sentence ?: body.ifEmpty { first }).trim().take(160)
    }

    // ---------- Yasno API ----------

    fun yasnoUrl(region: String, dso: String) =
        "https://app.yasno.ua/api/blackout-service/public/shutdowns/regions/$region/dsos/$dso/planned-outages"

    fun parseYasno(json: String, group: String): Pair<DaySchedule?, DaySchedule?> {
        val root = JSONObject(json)
        val g = root.optJSONObject(group) ?: return null to null

        fun day(key: String): DaySchedule? {
            val d = g.optJSONObject(key) ?: return null
            val date = try {
                OffsetDateTime.parse(d.getString("date")).toLocalDate()
            } catch (e: Exception) {
                return null
            }
            val arr = d.optJSONArray("slots") ?: JSONArray()
            val raw = (0 until arr.length()).map { arr.getJSONObject(it) }
            val maxEnd = raw.maxOfOrNull { it.optDouble("end", 0.0) } ?: 0.0
            val k = if (maxEnd > 0.0 && maxEnd <= 24.0) 60.0 else 1.0 // години або хвилини
            val ranges = raw.mapNotNull { s ->
                val type = s.optString("type").lowercase()
                val possible = type.contains("possib")
                if (!type.contains("definite") && !possible) return@mapNotNull null
                Range((s.optDouble("start") * k).roundToInt(), (s.optDouble("end") * k).roundToInt(), possible)
            }
            return DaySchedule(date, ranges, d.str("status"), "yasno")
        }
        return day("today") to day("tomorrow")
    }

    // ---------- DTEK (github.com/uapowerguardkit/outage-data-ua) ----------

    fun dtekUrl(file: String) =
        "https://raw.githubusercontent.com/uapowerguardkit/outage-data-ua/main/data/$file.json"

    data class DtekResult(
        val days: List<DaySchedule>,
        val attention: String?,
        val emergency: Boolean,
        val check: EmCheck = EmCheck(Em.NO),
        /** «02.12.2026 09:54» — коли ДТЕК оновив дані */
        val updated: String? = null,
    )

    enum class Em { YES, NO, PARTIAL }

    /** Що каже оголошення обленерго: YES — екстрені діють для тебе, PARTIAL — лише в деяких районах, а твій невідомий. */
    data class EmCheck(val state: Em, val sentence: String? = null, val districts: List<String> = emptyList())

    /** Речення, яке саме вводить екстрені / аварійні: «введені екстрені відключення», «графіки … не діють». */
    private val emPosRe = Regex(
        """екстрені відключення|екстрене відключення|аварійн\S*\s+відключен|графік\S*(\s+\S+){0,3}\s+не\s+ді|застосовуються екстрені|введен\S* екстрен""",
        RegexOption.IGNORE_CASE,
    )
    /** Речення, яке їх знімає: «екстрені відключення скасовано», «аварійні відключення завершено». */
    private val emEndRe = Regex(
        """(скасован|скасував|знят|відмінен|завершен|припинен|більше не застосов)""",
        RegexOption.IGNORE_CASE,
    )
    /** «в Бучанському та Вишгородському районах» → Бучанськ, Вишгородськ */
    private val districtWordRe = Regex("""([А-ЯІЇЄҐ][а-яіїєґʼ'’]+?(?:ськ|цьк|зьк))[а-яіїєґ]*""")

    private fun sentences(t: String) =
        t.split(Regex("""(?<=[.!?])\s+|\n+""")).map { it.trim() }.filter { it.isNotEmpty() }

    /** Райони, згадані в тексті поряд зі словом «район» (основа слова: «Бучанськ»). */
    fun districtsIn(t: String): List<String> =
        sentences(t).filter { it.contains("район", true) }
            .flatMap { s -> districtWordRe.findAll(s).map { it.groupValues[1] } }
            .distinct()

    /**
     * Розбір оголошення ДТЕК за змістом, а не за словом «аварійні»:
     * порада «щоб уникнути екстрених» — ні; «екстрені скасовано» — ні;
     * «в Бучанському та Вишгородському районах застосовуються екстрені. В інших районах діють графіки» —
     * лише для цих районів (hints — райони адреси/каналу).
     */
    fun classifyEmergency(text: String?, hints: List<String> = emptyList()): EmCheck {
        if (text.isNullOrBlank()) return EmCheck(Em.NO)
        val all = sentences(text.replace(avoidRe, ""))
        val posIdx = all.indices.filter { emPosRe.containsMatchIn(all[it]) && !emEndRe.containsMatchIn(all[it]) }
        if (posIdx.isEmpty()) return EmCheck(Em.NO)
        fun distOf(s: String) = if (s.contains("район", true)) districtWordRe.findAll(s).map { it.groupValues[1] }.toList() else emptyList()
        // «Знеструмлено частково Білоцерківський район. Тут графіки не діють.» — район з попереднього речення.
        // Але «…по всій області» — для всіх.
        val everywhere = Regex("""(по\s+)?(всій|усій|всіх|усіх)\s+(області|районах|регіоні)""", RegexOption.IGNORE_CASE)
        var anyWhole = false
        val districts = posIdx.flatMap { i ->
            val own = distOf(all[i])
            when {
                own.isNotEmpty() -> own
                everywhere.containsMatchIn(all[i]) -> { anyWhole = true; emptyList() }
                i > 0 && distOf(all[i - 1]).isNotEmpty() -> distOf(all[i - 1])
                else -> { anyWhole = true; emptyList() }
            }
        }.distinct()
        if (anyWhole) return EmCheck(Em.YES, all[posIdx.first()].take(200))
        val first = posIdx.first()
        // у пояснення — разом із реченням про район, інакше «Тут графіки не діють» незрозуміло
        val sentence = (if (first > 0 && distOf(all[first]).isEmpty()) all[first - 1] + " " + all[first] else all[first]).take(200)
        if (districts.isEmpty()) return EmCheck(Em.YES, sentence)
        val h = hints.map { it.lowercase() }
        return when {
            h.isEmpty() -> EmCheck(Em.PARTIAL, sentence, districts)
            districts.any { it.lowercase() in h } -> EmCheck(Em.YES, sentence, districts)
            else -> EmCheck(Em.NO, sentence, districts)
        }
    }

    private val emergencyRe = Regex(
        """аварійн|екстрені відключення|екстрене відключення|не діють|не діє""",
        RegexOption.IGNORE_CASE,
    )
    /** «…щоб уникнути екстрених/аварійних відключень» — порада, а не екстрені. */
    private val avoidRe = Regex("""уникнути\s+\S+\s+відключень""", RegexOption.IGNORE_CASE)

    fun isEmergencyText(t: String?) = t != null && emergencyRe.containsMatchIn(t.replace(avoidRe, ""))

    /** fact.data: { "<unix опівночі>": { "GPV1.1": { "1": "yes|no|first|second|maybe|mfirst|msecond", … "24": … } } } */
    fun parseDtek(json: String, group: String, hints: List<String> = emptyList()): DtekResult {
        val root = JSONObject(json)
        val attention = root.optJSONObject("attention")?.str("text")?.trim()?.ifEmpty { null }
        val check = classifyEmergency(attention, hints)
        val emergency = check.state == Em.YES
        val fact = root.optJSONObject("fact")
        val updated = fact?.str("update")
        // екстрені — лише на «сьогодні» ДТЕК, а не на завтрашній графік
        val todayKey = fact?.opt("today")?.toString()
        val data = fact?.optJSONObject("data") ?: return DtekResult(emptyList(), attention, emergency, check, updated)
        val days = data.keys().asSequence().mapNotNull { k ->
            val date = k.toLongOrNull()?.let { java.time.Instant.ofEpochSecond(it).atZone(KYIV).toLocalDate() }
                ?: return@mapNotNull null
            val g = data.optJSONObject(k)?.optJSONObject("GPV$group") ?: return@mapNotNull null
            val raw = mutableListOf<Range>()
            for (h in 1..24) {
                val s = (h - 1) * 60
                when (g.optString(h.toString())) {
                    "no" -> raw += Range(s, s + 60)
                    "first" -> raw += Range(s, s + 30)
                    "second" -> raw += Range(s + 30, s + 60)
                    "maybe" -> raw += Range(s, s + 60, true)
                    "mfirst" -> raw += Range(s, s + 30, true)
                    "msecond" -> raw += Range(s + 30, s + 60, true)
                }
            }
            val em = emergency && (todayKey == null || todayKey == k)
            DaySchedule(date, mergeRanges(raw), if (em) "EmergencyShutdowns" else "ScheduleApplies", "dtek")
        }.sortedBy { it.date }.toList()
        return DtekResult(days, attention, emergency, check, updated)
    }

    fun mergeRanges(list: List<Range>): List<Range> {
        val out = mutableListOf<Range>()
        for (r in list.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && last.possible == r.possible && r.start <= last.end) {
                out[out.size - 1] = Range(last.start, maxOf(last.end, r.end), last.possible)
            } else {
                out += r
            }
        }
        return out
    }

    // ---------- Львівобленерго ----------

    const val LOE_TODAY = "https://api.loe.lviv.ua/api/menu_items/238"
    const val LOE_TOMORROW = "https://api.loe.lviv.ua/api/menu_items/256"

    private val loeDateRe = Regex("""відключень на (\d{2})\.(\d{2})\.(\d{4})""")
    private val loeRangeRe = Regex("""з (\d{1,2}):(\d{2}) до (\d{1,2}):(\d{2})""")

    /** rawHtml: «Графік погодинних відключень на 02.12.2026 … Група 1.1. Електроенергії немає з 17:00 до 21:00.» */
    fun parseLoe(json: String, group: String): DaySchedule? {
        val html = JSONObject(json).optString("rawHtml")
        if (html.isBlank()) return null
        val text = htmlToText(html.replace(Regex("</p>", RegexOption.IGNORE_CASE), "</p>\n"))
        val d = loeDateRe.find(text) ?: return null
        val date = runCatching {
            LocalDate.of(d.groupValues[3].toInt(), d.groupValues[2].toInt(), d.groupValues[1].toInt())
        }.getOrNull() ?: return null
        val line = text.lines().firstOrNull { it.startsWith("Група $group.") || it.startsWith("Група $group ") }
            ?: return DaySchedule(date, emptyList(), null, "loe")
        val ranges = loeRangeRe.findAll(line).mapNotNull {
            val s = it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt()
            val e = it.groupValues[3].toInt() * 60 + it.groupValues[4].toInt()
            if (e > s && e <= 1440) Range(s, e) else null
        }.toList()
        return DaySchedule(date, ranges, "ScheduleApplies", "loe")
    }

    // ---------- здогадки з каналу СвітлоБота ----------

    private val groupRes = listOf(
        Regex("""черга\s+(\d{1,2}\.\d)"""),
        Regex("""(\d{1,2}\.\d)\s+група"""),
        Regex("""[Гг]рупа\s+(\d{1,2}\.\d)"""),
    )

    fun tgGroup(msgs: List<TgMsg>): String? {
        for (m in msgs.asReversed()) for (re in groupRes) re.find(m.text)?.let { return it.groupValues[1] }
        return null
    }

    private val ogTitleRe = Regex("""<meta property="og:title" content="([^"]*)"""")

    fun channelTitle(html: String): String? =
        ogTitleRe.find(html)?.groupValues?.get(1)?.let { htmlToText(it) }?.ifBlank { null }

    // ---------- сповіщення Telegram ----------

    /** times — коли надіслано кожне повідомлення: у сповіщенні разом із новим лежать і давні непрочитані. */
    data class TgNotif(val title: String?, val texts: List<String>, val times: Map<String, Long> = emptyMap())

    private fun norm(s: String?) = (s ?: "").lowercase().filter { it.isLetterOrDigit() }

    /**
     * Чи це сповіщення з нашого каналу. Повертає тексти повідомлень або null.
     * Без відомої назви каналу приймаємо лише тексти у форматі СвітлоБота.
     */
    fun matchNotification(n: TgNotif, channelTitle: String?): List<String>? {
        val ct = norm(channelTitle)
        if (ct.isNotEmpty()) {
            if (norm(n.title).contains(ct)) return n.texts
            // згруповане сповіщення: «Назва каналу: текст»
            val lines = n.texts.filter { it.contains(':') && norm(it.substringBefore(':')).contains(ct) }
                .map { it.substringAfter(':').trim() }
            return lines.ifEmpty { null }
        }
        return n.texts.takeIf { t -> t.any { eventRe.containsMatchIn(it) } }
    }

    /** Рядку без власного часу віримо, лише якщо подія сталася щойно. */
    private const val FRESH_MIN = 15L

    /**
     * Остання подія зі сповіщення Telegram. Поруч із новим постом у ньому лежать і давні непрочитані; якщо датувати їх
     * часом сповіщення, старе «00:00 Світло зникло» стає сьогоднішнім з кожним новим постом каналу. Тому:
     *  • повідомлення, що мають власний час, датуємо за ним;
     *  • рядки зведеного сповіщення часу не мають — беремо лише щойно написане, решту дасть сама сторінка каналу.
     */
    fun notifEvent(n: TgNotif, texts: List<String>, posted: ZonedDateTime): PowerEvent? {
        val (own, lines) = texts.partition { it in n.times }
        // у зведеному новіші рядки вгорі — перевертаємо, щоб за однакового часу перемагав новіший
        val fresh = lines.asReversed().map { TgMsg(posted, it) }
            .filter { m -> eventOf(m)?.let { Duration.between(it.at, posted).toMinutes() <= FRESH_MIN } == true }
        return lastPowerEvent(fresh + own.map { TgMsg(java.time.Instant.ofEpochMilli(n.times.getValue(it)).atZone(KYIV), it) }.sortedBy { it.time })
    }

    fun normalizeGroup(g: String) = g.trim().replace(',', '.')

    /** Чи це сторінка публічного каналу (а не «Contact @…» для неіснуючого/приватного). */
    fun isChannelPage(html: String) = html.contains("tgme_channel_info")

    /** Група вручну: «1.1», «12.2», «3». Інше (літери, зайві символи) — null. */
    fun validGroup(g: String): String? = normalizeGroup(g).takeIf { Regex("""\d{1,2}(\.\d{1,2})?""").matches(it) }

    private val tmeRe = Regex("""t\.me/(?:s/)?([A-Za-z][A-Za-z0-9_]{3,31})(?![A-Za-z0-9_])""")
    private val nameRe = Regex("""@?([A-Za-z][A-Za-z0-9_]{3,31})""")

    /**
     * Назва каналу з того, що вставили в поле: посилання t.me/…, @назва або назва — навіть усередині
     * довшого тексту. "" — поле порожнє (канал прибрати), null — це не схоже на канал.
     */
    fun channelFrom(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return ""
        tmeRe.find(t)?.let { return it.groupValues[1] }
        return nameRe.matchEntire(normalizeChannel(t))?.groupValues?.get(1)
    }

    fun normalizeChannel(c: String) = c.trim()
        .removePrefix("https://").removePrefix("http://")
        .removePrefix("t.me/s/").removePrefix("t.me/").removePrefix("@")
        .trimEnd('/')
}
