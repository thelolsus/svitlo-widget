// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

val KYIV: ZoneId = try {
    ZoneId.of("Europe/Kyiv")
} catch (e: Exception) {
    ZoneId.of("Europe/Kiev") // старі tzdata на телефонах
}

/** Відрізок часу в хвилинах від початку доби (0..1440). */
data class Range(val start: Int, val end: Int, val possible: Boolean = false)

/** Графік на одну добу. status — статус Yasno (ScheduleApplies / EmergencyShutdowns / WaitingForSchedule). */
data class DaySchedule(
    val date: LocalDate,
    val ranges: List<Range>,
    val status: String?,
    val source: String,
)

data class Snapshot(
    val powerOn: Boolean?,
    val since: ZonedDateTime?,
    val tgNext: String?,
    val today: DaySchedule?,
    val tomorrow: DaySchedule?,
    val notice: String?,
    val fetchedAt: ZonedDateTime?,
    val errors: List<String>,
    /** Оголошення обленерго (DTEK «attention»). */
    val attention: String? = null,
    /** Звідки взялися екстрені: «Yasno: …», «ДТЕК: …», «Канал (07:34): …». Порожньо — екстрених немає. */
    val why: List<String> = emptyList(),
    /** Які джерела перевірено при останньому оновленні (для «екстрених немає, перевірено …»). */
    val checked: List<String> = emptyList(),
    /** Напруга з каналу (якщо канал її публікує). */
    val volt: Parser.Volt? = null,
    /** «мін 217 / сер 226 / макс 232 V · поза нормою: не було» */
    val voltDay: String? = null,
    /** Бот написав «Канал зупинено на технічну перерву» — відколи. Живого статусу немає, показуємо за графіком. */
    val pausedAt: ZonedDateTime? = null,
) {
    fun toJson(): String = JSONObject().apply {
        put("powerOn", powerOn ?: JSONObject.NULL)
        put("since", since?.toString() ?: JSONObject.NULL)
        put("tgNext", tgNext ?: JSONObject.NULL)
        put("today", today?.toJson() ?: JSONObject.NULL)
        put("tomorrow", tomorrow?.toJson() ?: JSONObject.NULL)
        put("notice", notice ?: JSONObject.NULL)
        put("fetchedAt", fetchedAt?.toString() ?: JSONObject.NULL)
        put("errors", JSONArray(errors))
        put("attention", attention ?: JSONObject.NULL)
        put("why", JSONArray(why))
        put("checked", JSONArray(checked))
        put("volt", volt?.let { JSONObject().put("v", it.v).put("at", it.at.toString()).put("u", it.unconfirmed) } ?: JSONObject.NULL)
        put("voltDay", voltDay ?: JSONObject.NULL)
        put("pausedAt", pausedAt?.toString() ?: JSONObject.NULL)
    }.toString()

    companion object {
        val EMPTY = Snapshot(null, null, null, null, null, null, null, emptyList())

        fun fromJson(s: String?): Snapshot? {
            if (s.isNullOrBlank()) return null
            return try {
                val o = JSONObject(s)
                val errs = o.optJSONArray("errors") ?: JSONArray()
                Snapshot(
                    powerOn = if (o.isNull("powerOn")) null else o.getBoolean("powerOn"),
                    since = o.str("since")?.let { ZonedDateTime.parse(it) },
                    tgNext = o.str("tgNext"),
                    today = dayFromJson(o.optJSONObject("today")),
                    tomorrow = dayFromJson(o.optJSONObject("tomorrow")),
                    notice = o.str("notice"),
                    fetchedAt = o.str("fetchedAt")?.let { ZonedDateTime.parse(it) },
                    errors = (0 until errs.length()).map { errs.getString(it) },
                    attention = o.str("attention"),
                    why = o.strList("why"),
                    checked = o.strList("checked"),
                    volt = o.optJSONObject("volt")?.let {
                        Parser.Volt(it.getDouble("v"), ZonedDateTime.parse(it.getString("at")), it.optBoolean("u"))
                    },
                    voltDay = o.str("voltDay"),
                    pausedAt = o.str("pausedAt")?.let { ZonedDateTime.parse(it) },
                )
            } catch (e: Exception) {
                null
            }
        }
    }
}

fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)

fun JSONObject.strList(key: String): List<String> =
    optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

private fun DaySchedule.toJson(): JSONObject = JSONObject().apply {
    put("date", date.toString())
    put("status", status ?: JSONObject.NULL)
    put("source", source)
    put("ranges", JSONArray().apply {
        ranges.forEach { put(JSONObject().put("s", it.start).put("e", it.end).put("p", it.possible)) }
    })
}

private fun dayFromJson(o: JSONObject?): DaySchedule? {
    if (o == null) return null
    val arr = o.optJSONArray("ranges") ?: JSONArray()
    return DaySchedule(
        date = LocalDate.parse(o.getString("date")),
        ranges = (0 until arr.length()).map {
            val r = arr.getJSONObject(it)
            Range(r.getInt("s"), r.getInt("e"), r.optBoolean("p"))
        },
        status = o.str("status"),
        source = o.optString("source", "?"),
    )
}
