// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/** Подія «світло з'явилося (on=true) / зникло» у мілісекундах epoch. */
data class PowerEvt(val at: Long, val on: Boolean)

/** Підсумок за добу, хвилини. unknown — коли стан невідомий (до першої події, без каналу). */
data class DayStat(
    val date: LocalDate,
    val onMin: Int,
    val offMin: Int,
    val unknownMin: Int,
    /** За графіком без світла (для адрес без каналу). */
    val plannedOffMin: Int?,
    val live: Boolean,
)

/** Статистика без Android API — тестується на JVM. */
object Stats {
    /** Скільки днів історії тримаємо: місяць статистики + запас. */
    const val KEEP_DAYS = 40L

    fun mergeEvents(old: List<PowerEvt>, add: List<PowerEvt>, nowMs: Long): List<PowerEvt> {
        val minAt = nowMs - KEEP_DAYS * 86_400_000L
        val byMinute = LinkedHashMap<Long, PowerEvt>()
        for (e in (old + add).sortedBy { it.at }) {
            if (e.at < minAt) continue
            byMinute[e.at / 60_000] = e
        }
        // підряд однакові стани — лишаємо найраніший
        val out = mutableListOf<PowerEvt>()
        for (e in byMinute.values.sortedBy { it.at }) if (out.lastOrNull()?.on != e.on) out += e
        return out
    }

    /** Хвилини зі світлом / без світла по днях за останні [days] діб (останній — сьогодні до «зараз»). */
    fun days(
        events: List<PowerEvt>,
        sched: Map<LocalDate, List<Range>>,
        now: ZonedDateTime,
        days: Int = 7,
        live: Boolean = events.isNotEmpty(),
    ): List<DayStat> {
        val ev = events.sortedBy { it.at }
        val nowMs = now.toInstant().toEpochMilli()
        return (days - 1 downTo 0).map { back ->
            val date = now.toLocalDate().minusDays(back.toLong())
            val start = date.atStartOfDay(KYIV).toInstant().toEpochMilli()
            val end = minOf(date.plusDays(1).atStartOfDay(KYIV).toInstant().toEpochMilli(), nowMs)
            var on = 0L
            var off = 0L
            var unknown = 0L
            if (end > start) {
                var state: Boolean? = ev.lastOrNull { it.at <= start }?.on
                var t = start
                for (e in ev) {
                    if (e.at <= start) continue
                    if (e.at >= end) break
                    when (state) { true -> on += e.at - t; false -> off += e.at - t; null -> unknown += e.at - t }
                    state = e.on
                    t = e.at
                }
                when (state) { true -> on += end - t; false -> off += end - t; null -> unknown += end - t }
            }
            val planned = sched[date]?.let { rs ->
                val limit = if (date == now.toLocalDate()) now.hour * 60 + now.minute else 1440
                rs.filter { !it.possible }.sumOf { (minOf(it.end, limit) - it.start).coerceAtLeast(0) }
            }
            DayStat(date, (on / 60_000).toInt(), (off / 60_000).toInt(), (unknown / 60_000).toInt(), planned, live)
        }
    }

    /** Найдовше відключення за період, хвилини. */
    fun longestOutage(events: List<PowerEvt>, since: ZonedDateTime, now: ZonedDateTime): Int {
        val ev = events.sortedBy { it.at }
        var best = 0L
        var offAt: Long? = null
        for (e in ev) {
            if (!e.on) offAt = e.at
            else if (offAt != null) {
                if (e.at >= since.toInstant().toEpochMilli()) best = maxOf(best, e.at - offAt)
                offAt = null
            }
        }
        offAt?.let { best = maxOf(best, now.toInstant().toEpochMilli() - it) }
        return (best / 60_000).toInt()
    }

    fun percentOn(list: List<DayStat>): Int? {
        val on = list.sumOf { it.onMin }
        val off = list.sumOf { it.offMin }
        if (on + off == 0) return null
        return on * 100 / (on + off)
    }

    @Suppress("unused")
    fun at(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(KYIV)
}
