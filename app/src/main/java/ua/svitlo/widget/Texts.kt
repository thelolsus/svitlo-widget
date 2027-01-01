// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

enum class Kind { ON, OFF, UNKNOWN }

/** Що показати на віджеті. live = статус із СвітлоБота, інакше — оцінка за графіком. */
data class UiState(
    val kind: Kind,
    val live: Boolean,
    val title: String,
    val sub: String,
    val next: String,
    val emergency: Boolean,
    val scheduleChip: String,
    /** Факт розходиться з графіком (світло є, хоча мало не бути, або зникло позапланово) — підсвічуємо жовтим. */
    val offSchedule: Boolean = false,
)

/** Текстові підписи для віджета. Без Android API — тестується на JVM. */
object Texts {
    private val hm = DateTimeFormatter.ofPattern("HH:mm")
    private val dmhm = DateTimeFormatter.ofPattern("dd.MM HH:mm")

    fun hhmm(min: Int): String {
        val m = if (min > 0 && min % 1440 == 0) 1440 else min % 1440
        return "%02d:%02d".format(m / 60, m % 60)
    }

    /** Назва адреси: перший рядок, без зайвих пробілів, до 24 символів; порожня — fallback. */
    fun cleanName(raw: String, fallback: String): String =
        raw.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.replace(Regex("""\s+"""), " ")?.take(24)?.trim()
            ?.ifEmpty { null } ?: fallback

    /** Чи nowMin у проміжку [from, to), який може переходити через північ (23:00–07:00). */
    fun inWindow(nowMin: Int, from: Int, to: Int): Boolean = when {
        from == to -> false
        from < to -> nowMin in from until to
        else -> nowMin >= from || nowMin < to
    }

    /** Текст «Поділитися графіком»: стан зараз + сьогодні й завтра. */
    fun shareSchedule(name: String, group: String, snap: Snapshot?, now: ZonedDateTime, live: Boolean): String = buildString {
        append("⚡ ").append(name)
        if (group.isNotBlank()) append(" · група ").append(group)
        append('\n')
        val ui = state(snap, now, live)
        append(
            when (ui.kind) {
                Kind.ON -> "🟢 "
                Kind.OFF -> "🔴 "
                Kind.UNKNOWN -> "⚪ "
            },
        ).append(ui.title)
        if (ui.next.isNotBlank()) append(" · ").append(ui.next)
        append('\n')
        val d = DateTimeFormatter.ofPattern("dd.MM")
        val today = now.toLocalDate()
        for ((label, date, day) in listOf(
            Triple("Сьогодні", today, snap?.today?.takeIf { it.date == today }),
            Triple("Завтра", today.plusDays(1), tomorrow(snap, today)),
        )) {
            append('\n').append(label).append(' ').append(date.format(d)).append(": ")
            append(
                when {
                    day == null -> "графік ще не опубліковано"
                    day.ranges.isEmpty() -> statusLabel(day.status) ?: "без відключень"
                    else -> "без світла " + day.ranges.joinToString(", ") {
                        "${hhmm(it.start)}–${hhmm(it.end)}" + if (it.possible) " (можливо)" else ""
                    }
                },
            )
        }
    }

    fun duration(d: Duration): String = duration(d.toMinutes())

    fun duration(minutes: Long): String {
        val total = minutes.coerceAtLeast(0)
        val days = total / 1440
        val h = (total % 1440) / 60
        val m = total % 60
        return when {
            days > 0 -> "$days д $h год"
            h > 0 && m > 0 -> "$h год $m хв"
            h > 0 -> "$h год"
            else -> "$m хв"
        }
    }

    fun time(t: ZonedDateTime, now: ZonedDateTime): String =
        t.format(if (t.toLocalDate() == now.toLocalDate()) hm else dmhm)

    fun since(snap: Snapshot, now: ZonedDateTime): String {
        val s = snap.since ?: return ""
        return "з ${time(s, now)} · ${duration(Duration.between(s, now))}"
    }

    /** Для малого віджета: лише скільки часу триває стан — дата «з 14.12 21:04» туди не влазить. */
    fun subShort(ui: UiState, snap: Snapshot?, now: ZonedDateTime): String {
        val s = snap?.since?.takeIf { ui.live } ?: return ui.sub
        val m = Duration.between(s, now).toMinutes().coerceAtLeast(0)
        return "вже " + if (m < 1440) hours(m.toInt()) else duration(m)
    }

    private val nextRe = Regex("""відкл\. (завтра )?(\d{2}:\d{2})–\d{2}:\d{2}""")

    /** Рядок «далі» для малого віджета, коли таймер уже в колі: «відкл. о 07:30», «світло о 15:30», «поза графіком». */
    fun smallNext(ui: UiState): String {
        if (ui.offSchedule) return "поза графіком"
        val c = compact(ui.next)
        nextRe.matchEntire(c)?.let { return (if (it.groupValues[1].isEmpty()) "відкл. о " else "завтра о ") + it.groupValues[2] }
        return c.replace(Regex("^[Уу]вімкнуть о "), "світло о ")
    }

    /** Плашка на віджеті поруч із часом оновлення — коротше, ніж у застосунку. */
    fun chipShort(chip: String): String = chip.replace("Ще сьогодні: ", "Ще ").replace("Екстрені відключення", "Екстрені відкл.")

    /** Години без світла для застосунку: проміжки або чому їх немає. */
    fun offHours(day: DaySchedule?): String = when {
        day == null -> "графік ще не опубліковано"
        day.ranges.isEmpty() -> statusLabel(day.status) ?: "без відключень"
        else -> day.ranges.joinToString(", ") { "${hhmm(it.start)}–${hhmm(it.end)}" + if (it.possible) " (можливо)" else "" }
    }

    /** «7 год», «7,5 год», «40 хв» — до пів години. */
    fun hours(min: Int): String {
        if (min < 60) return "$min хв"
        val halves = (min + 15) / 30
        return if (halves % 2 == 0) "${halves / 2} год" else "${halves / 2},5 год"
    }

    /**
     * Плашка замість «✓ Діє графік»: скільки ще відключень сьогодні, а ввечері (або коли сьогодні вже все) —
     * що буде завтра. null — сказати нічого корисного.
     */
    fun planChip(snap: Snapshot, now: ZonedDateTime): String? {
        val nowMin = now.hour * 60 + now.minute
        val today = now.toLocalDate()
        val later = snap.today?.takeIf { it.date == today }?.ranges.orEmpty().filter { !it.possible && it.start > nowMin }
        val tmr = snap.tomorrow?.takeIf { it.date == today.plusDays(1) && (it.ranges.isNotEmpty() || it.status == "ScheduleApplies") }
        if (tmr != null && (later.isEmpty() || nowMin >= 16 * 60)) {
            val rs = tmr.ranges.filter { !it.possible }
            return if (rs.isEmpty()) "Завтра без відключень"
            else "Завтра: ${rs.size} відкл. · ${hours(rs.sumOf { it.end - it.start })}"
        }
        if (later.isNotEmpty()) return "Ще сьогодні: ${later.size} відкл. · ${hours(later.sumOf { it.end - it.start })}"
        return null
    }

    /** Відрізки відключень сьогодні+завтра в абсолютних хвилинах від півночі сьогодні, злиті. */
    fun absRanges(snap: Snapshot, now: ZonedDateTime): List<Range> {
        val today = now.toLocalDate()
        val list = mutableListOf<Range>()
        snap.today?.takeIf { it.date == today }?.ranges?.forEach { list += it }
        snap.tomorrow?.takeIf { it.date == today.plusDays(1) }?.ranges?.forEach {
            list += Range(it.start + 1440, it.end + 1440, it.possible)
        }
        list.sortBy { it.start }
        val merged = mutableListOf<Range>()
        for (r in list) {
            val last = merged.lastOrNull()
            if (last != null && r.start <= last.end) {
                merged[merged.size - 1] = Range(last.start, maxOf(last.end, r.end), last.possible && r.possible)
            } else {
                merged += r
            }
        }
        return merged
    }

    private fun span(r: Range): String {
        val day = if (r.start >= 1440) "завтра " else ""
        return "$day${hhmm(r.start)}–${hhmm(r.end)}"
    }

    private val untilRe = Regex("""до\s*(\d{1,2}:\d{2})""")

    /**
     * Напруга для віджета: «⚡ 226 V», «⚠ 205 V низька», «⚠ 256 V висока».
     * null — канал напругу не публікує або канал не підтверджує, що світло зараз є.
     */
    fun voltLabel(snap: Snapshot?, short: Boolean = false): String? {
        val v = snap?.volt ?: return null
        if (snap.powerOn != true) return null
        val n = "%.0f V".format(java.util.Locale.US, v.v) + if (v.unconfirmed) "?" else ""
        return when (v.state) {
            "low" -> if (short) "⚠ $n" else "⚠ $n низька"
            "high" -> if (short) "⚠ $n" else "⚠ $n висока"
            else -> "⚡ $n"
        }
    }

    /** Текст картки «Екстрені: звідки це» в застосунку — щоб можна було перевірити джерело. */
    fun emergencyCheck(snap: Snapshot?, now: ZonedDateTime, oblName: String?): String? {
        if (snap?.fetchedAt == null) return null
        val at = "перевірено ${time(snap.fetchedAt, now)}"
        val src = snap.checked.joinToString(", ").ifEmpty { null }
        val sb = StringBuilder()
        if (isEmergency(snap)) {
            sb.append("⚠ Екстрені — звідки це:\n")
            val why = snap.why.ifEmpty {
                listOfNotNull(
                    snap.notice?.let { "Канал СвітлоБота: $it" },
                    "Статус графіка: екстрені відключення".takeIf { snap.today?.status == "EmergencyShutdowns" },
                )
            }
            why.forEach { sb.append("• ").append(it).append('\n') }
        } else {
            sb.append("✓ Екстрених немає\n")
            snap.attention?.let { sb.append("📢 ${oblName ?: "Обленерго"}: ").append(it.take(200)).append('\n') }
        }
        sb.append(at).append(src?.let { " ($it)" } ?: "").append(" · натисни, щоб перевірити зараз")
        return sb.toString()
    }

    /** Помилка оновлення людською мовою: «TG: Failed to connect to t.me/127.0.0.1:443» → «Канал Telegram: мережа блокує сайт…». */
    fun explainError(e: String): String {
        val src = e.substringBefore(':', "").trim()
        val name = when (src) {
            "TG" -> "Канал Telegram"
            "Yasno", "ДТЕК", "ЛОЕ", "обленерго" -> "Графік $src"
            "Канал" -> return e
            else -> return e
        }
        val d = e.substringAfter(':').lowercase()
        val human = when {
            "постів не знайдено" in d -> "у каналі не видно постів. Перевір, що канал публічний і посилання правильне."
            "127.0.0.1" in d || "/0.0.0.0" in d || "/::1" in d ->
                "мережа блокує сайт. Спробуй мобільний інтернет або інший DNS: Налаштування → Приватний DNS → dns.google."
            "resolve host" in d || "unknownhost" in d || "no address associated" in d || "could not be found" in d ->
                "сайт не знаходиться: немає інтернету або мережа його блокує."
            "offline" in d || "unreachable" in d -> "немає інтернету."
            "timeout" in d || "timed out" in d -> "сайт довго не відповідає: повільний інтернет або сайт перевантажений."
            "http 404" in d -> if (src == "TG") "канал не знайдено. Може, його перейменували або видалили?" else "сторінку не знайдено."
            "http 429" in d -> "забагато запитів, спробую трохи пізніше."
            "http 5" in d -> "сайт тимчасово не працює, спробую пізніше."
            "failed to connect" in d || "refused" in d || "could not connect" in d || "connectexception" in d || "reset" in d ->
                "не вдалося з'єднатися: немає інтернету або сайт заблоковано."
            "ssl" in d || "certificate" in d || "trust anchor" in d || "handshake" in d ->
                "мережа підмінює сайт (Wi‑Fi з входом через браузер?). Спробуй іншу мережу."
            else -> "не вдалося завантажити."
        }
        return "$name: $human"
    }

    /**
     * Картка «Джерела даних»: ✓ що завантажилось, ✗ що ні і чому людською мовою, ⚠ попередження каналу.
     * null — даних ще немає.
     */
    fun sourcesText(snap: Snapshot?, now: ZonedDateTime): String? {
        if (snap == null || (snap.fetchedAt == null && snap.errors.isEmpty())) return null
        val names = mapOf("канал" to "Канал Telegram", "Yasno" to "Графік Yasno", "ДТЕК" to "Графік ДТЕК", "ЛОЕ" to "Графік ЛОЕ", "обленерго" to "Графік обленерго")
        val failed = snap.errors.map { it.substringBefore(':') }.toSet()
        val lines = mutableListOf<String>()
        for (c in snap.checked) {
            val src = if (c == "канал") "TG" else c
            if (src !in failed) lines += "✓ ${names[c] ?: c}"
        }
        for (e in snap.errors) lines += (if (e.startsWith("Канал:")) "⚠ " else "✗ ") + explainError(e)
        snap.pausedAt?.let { lines += "⏸ Канал на технічній перерві з ${time(it, now)}" }
        lines += snap.fetchedAt?.let { "Оновлено о ${time(it, now)}" } ?: "Ще жодного вдалого оновлення"
        return lines.joinToString("\n")
    }

    /** Рядок на картці «Зараз»: «✓ канал · ✓ Yasno · ✗ ДТЕК · 04:47 ›». */
    fun sourcesLine(snap: Snapshot?, now: ZonedDateTime): String {
        if (snap?.fetchedAt == null && snap?.errors.isNullOrEmpty()) return "Ще не оновлено"
        val short = mapOf("TG" to "канал", "канал" to "канал")
        val failed = snap!!.errors.mapNotNull { e -> e.substringBefore(':', "").takeIf { it.isNotEmpty() && it != "Канал" } }.toSet()
        val parts = snap.checked.filter { (if (it == "канал") "TG" else it) !in failed }.map { "✓ ${short[it] ?: it}" } +
            failed.map { "✗ ${short[it] ?: it}" } +
            listOfNotNull("⚠ канал".takeIf { snap.errors.any { it.startsWith("Канал:") } }, "⏸ пауза".takeIf { snap.pausedAt != null })
        val at = snap.fetchedAt?.let { time(it, now) } ?: "—"
        return (parts + at).joinToString(" · ") + " ›"
    }

    /** Текст вікна «Що не так» (тап по «!» на віджеті). null — помилок немає. */
    fun problemsText(snap: Snapshot?, now: ZonedDateTime): String? {
        if (snap == null || snap.errors.isEmpty()) return null
        val sb = StringBuilder()
        sb.append(snap.fetchedAt?.let { "Дані на віджеті — станом на ${time(it, now)}." } ?: "Даних ще немає.").append("\n\n")
        snap.errors.forEach { sb.append("• ").append(explainError(it)).append('\n') }
        sb.append("\nТехнічно:\n").append(snap.errors.joinToString("\n"))
        return sb.toString()
    }

    fun isEmergency(snap: Snapshot?): Boolean =
        snap != null && (snap.today?.status == "EmergencyShutdowns" || snap.notice != null)

    fun state(snap: Snapshot?, now: ZonedDateTime, hasChannel: Boolean): UiState {
        if (snap == null) return UiState(Kind.UNKNOWN, false, "Завантаження…", "", "", false, "")
        val nowMin = now.hour * 60 + now.minute
        val ranges = absRanges(snap, now)
        val cur = ranges.firstOrNull { nowMin >= it.start && nowMin < it.end }
        val up = ranges.firstOrNull { it.start > nowMin }
        val emergency = isEmergency(snap)
        val hasSched = ranges.isNotEmpty() || snap.today?.status == "ScheduleApplies"
        // відключення сьогодні були, але всі вже позаду: «без відключень» звучало б, ніби їх не було зовсім
        val hadToday = snap.today?.date == now.toLocalDate() && snap.today.ranges.isNotEmpty()
        val live = hasChannel && snap.powerOn != null

        val kind = when {
            live -> if (snap.powerOn == true) Kind.ON else Kind.OFF
            hasSched -> if (cur != null) Kind.OFF else Kind.ON
            else -> Kind.UNKNOWN
        }
        val title = when (kind) {
            Kind.ON -> "Світло є"
            Kind.OFF -> "Світла немає"
            Kind.UNKNOWN -> if (emergency) "Можливі відключення" else "Невідомо"
        }
        val sub = when {
            live -> since(snap, now)
            cur != null -> "за графіком · ще ${duration((cur.end - nowMin).toLong())}"
            up != null -> "за графіком · ще ${duration((up.start - nowMin).toLong())}"
            hasSched -> if (hadToday) "за графіком · до кінця доби" else "за графіком · без відключень"
            else -> "немає даних про світло"
        }
        val repairUntil = snap.notice?.let { untilRe.find(it)?.groupValues?.get(1) }
        val next = when {
            live && kind == Kind.OFF && repairUntil != null -> "Аварійні роботи · орієнтовно до $repairUntil"
            live && kind == Kind.ON && cur != null -> "Хоча за графіком немає до ${hhmm(cur.end)}"
            live && kind == Kind.ON && up != null -> "Відключення: ${span(up)}"
            live && kind == Kind.OFF && cur != null -> "За графіком увімкнуть о ${hhmm(cur.end)}"
            live && kind == Kind.OFF && up != null -> "Позапланово. Далі: ${span(up)}"
            !live && cur != null -> "Увімкнуть о ${hhmm(cur.end)}"
            !live && up != null -> "Відключення: ${span(up)}"
            !snap.tgNext.isNullOrBlank() && live -> snap.tgNext
            hasSched -> if (hadToday) "Сьогодні більше без відключень" else "Сьогодні без відключень"
            emergency -> "Графік зараз не діє"
            else -> "Графіка немає"
        }
        val chip = when {
            snap.notice?.contains("ремонтні роботи", true) == true -> "⚠ Аварійні роботи"
            emergency -> "⚠ Екстрені відключення"
            hasChannel && snap.pausedAt != null -> "⏸ Канал на паузі"
            snap.today?.status == "WaitingForSchedule" -> "⏳ Очікуємо графік"
            hasSched -> planChip(snap, now) ?: "✓ Діє графік"
            else -> "Немає графіка"
        }
        val offSchedule = live && !emergency && ((kind == Kind.ON && cur != null && !cur.possible) || (kind == Kind.OFF && cur == null))
        return UiState(kind, live, title, sub, next, emergency, chip, offSchedule)
    }

    /** Таймер для кола/маленького віджета: (хвилини, підпис) або null, коли рахувати нема до чого. */
    fun countdown(snap: Snapshot?, now: ZonedDateTime, kind: Kind): Pair<Int, String>? {
        if (snap == null) return null
        // світла немає вже понад добу — графік явно не діє, тож «2:28 до світла» було б вигадкою
        if (kind == Kind.OFF && snap.powerOn == false && snap.since != null && Duration.between(snap.since, now).toHours() >= 24) return null
        val nowMin = now.hour * 60 + now.minute
        val ranges = absRanges(snap, now).filter { !it.possible }
        val cur = ranges.firstOrNull { nowMin >= it.start && nowMin < it.end }
        return when (kind) {
            Kind.OFF -> cur?.let { (it.end - nowMin) to "до світла" }
            // світло є, хоча за графіком зараз відключення — рахуємо до кінця цього вікна
            Kind.ON -> if (cur != null) (cur.end - nowMin) to "до кінця відкл."
                else ranges.firstOrNull { it.start > nowMin }?.let { (it.start - nowMin) to "до відкл." }
            Kind.UNKNOWN -> null
        }
    }

    /**
     * Цифри в центрі кола: скільки до зміни, а коли це невідомо (світла немає поза графіком, екстрені,
     * відключень попереду немає) — скільки вже триває. Null, лише коли сказати справді нічого.
     */
    fun ringTime(snap: Snapshot?, now: ZonedDateTime, ui: UiState): Pair<Int, String>? {
        countdown(snap, now, ui.kind)?.let { return it }
        val since = snap?.since?.takeIf { ui.live } ?: return null
        val min = Duration.between(since, now).toMinutes().coerceAtLeast(0).toInt()
        return min to if (ui.kind == Kind.ON) "зі світлом" else "без світла"
    }

    /** Час великими цифрами в колі: «25хв», «2:16», від доби — «3 д». */
    fun ringDigits(min: Int): String = when {
        min >= 1440 -> "${min / 1440} д"
        min >= 60 -> "${min / 60}:%02d".format(min % 60)
        else -> "${min}хв"
    }

    /** Коротка форма рядка «далі» для маленького віджета. */
    fun compact(next: String): String = next
        .replace("Хоча за графіком немає до", "графік: немає до")
        .replace("За графіком увімкнуть о", "увімкнуть о")
        .replace("Позапланово. Далі:", "далі:")
        .replace("Відключення:", "відкл.")
        .replace("Наступне планове:", "далі:")
        .replace("Сьогодні без відключень", "без відключень")
        .replace("Сьогодні більше без відключень", "більше без відкл.")

    fun weekTitle(stats: List<DayStat>): String {
        if (stats.any { it.live }) {
            val p = Stats.percentOn(stats) ?: return "Статистика збирається…"
            val on = stats.sumOf { it.onMin }
            val period = if (stats.size > 7) "${stats.size} днів" else "тиждень"
            return "Світло за $period: $p% часу · ${on / 60} год"
        }
        val planned = stats.mapNotNull { it.plannedOffMin }
        if (planned.isEmpty()) return "Статистика збирається…"
        return "За графіком без світла: ${planned.sum() / 60} год за ${planned.size} дн."
    }

    /** Підказка в нагадуванні перед відключенням — з урахуванням заряду телефона. */
    fun chargeHint(pct: Int?, charging: Boolean): String = when {
        pct == null -> "Заряди телефон і павербанк"
        charging && pct >= 95 -> "🔌 Телефон заряджено ($pct%) ✓ — тепер павербанк"
        charging -> "🔌 Телефон заряджається ($pct%) — добре, і павербанк теж заряди"
        pct >= 90 -> "🔋 Телефон: $pct% ✓ — заряди павербанк"
        pct >= 50 -> "🔋 Телефон: $pct% — варто дозарядити, і павербанк теж"
        else -> "🪫 Телефон: лише $pct% — постав на зарядку зараз! І павербанк"
    }

    /** Рядки під стовпчиками статистики (тиждень чи місяць — за розміром stats). */
    fun statsLines(stats: List<DayStat>, events: List<PowerEvt>, now: ZonedDateTime, live: Boolean): List<String> {
        val n = stats.size
        val month = n > 7
        val period = if (month) "$n днів" else "тиждень"
        val lines = mutableListOf<String>()
        val today = stats.last()
        if (live) {
            if (!month && today.onMin + today.offMin > 0) {
                lines += "Сьогодні: світло ${duration(today.onMin.toLong())} · без світла ${duration(today.offMin.toLong())}"
            }
            val known = stats.filter { it.onMin + it.offMin > 0 }
            if (month && known.isNotEmpty()) {
                lines += "Без світла за $period: ${(stats.sumOf { it.offMin } + 30) / 60} год"
                // повна доба з даними і жодної хвилини без світла
                val clean = known.count { it.offMin == 0 && it.date != now.toLocalDate() && it.unknownMin < 60 }
                lines += "Днів зовсім без відключень: $clean"
                // графік проти реальності — лише за дні, де відомі обидва
                val both = known.filter { it.plannedOffMin != null && it.unknownMin < 60 }
                if (both.size >= 3) {
                    val plan = (both.sumOf { it.plannedOffMin!! } + 30) / 60
                    val real = (both.sumOf { it.offMin } + 30) / 60
                    lines += "За графіком мало бути без світла $plan год, насправді $real год (за ${both.size} дн.)"
                }
                if (known.size < n) lines += "Дані є за ${known.size} з $n дн. — решта набереться сама."
            }
            val longest = Stats.longestOutage(events, now.minusDays(n.toLong()), now)
            if (longest > 0) lines += "Найдовше відключення за $period: ${duration(longest.toLong())}"
            lines += "Дані з каналу СвітлоБота. Зелене — світло було, червоне — не було, сіре — невідомо."
        } else {
            if (month) {
                val planned = stats.filter { it.date != now.toLocalDate() }.mapNotNull { it.plannedOffMin }
                if (planned.isNotEmpty()) lines += "У середньому за графіком без світла ${duration(planned.sum().toLong() / planned.size)} на добу"
            } else {
                today.plannedOffMin?.let { lines += "Сьогодні за графіком без світла: ${duration(it.toLong())}" }
            }
            lines += "Без каналу СвітлоБота статистика рахується за графіком. Додай канал — буде реальна."
        }
        return lines
    }

    /** Скільки хвилин до наступної зміни за графіком (початок чи кінець відключення). */
    fun minutesToNextBoundary(snap: Snapshot?, now: ZonedDateTime): Int? {
        if (snap == null) return null
        val nowMin = now.hour * 60 + now.minute
        return absRanges(snap, now).flatMap { listOf(it.start, it.end) }
            .filter { it > nowMin }.minOrNull()?.minus(nowMin)
    }

    /**
     * Графік на завтра для рядка «Завтра». «Екстрені» без проміжків — це про сьогодні й так написано вище,
     * а сам графік на завтра просто ще не опубліковано.
     */
    fun tomorrow(snap: Snapshot?, today: LocalDate): DaySchedule? =
        snap?.tomorrow?.takeIf { it.date == today.plusDays(1) && (it.ranges.isNotEmpty() || it.status != "EmergencyShutdowns") }

    fun statusLabel(status: String?): String? = when (status) {
        "EmergencyShutdowns" -> "екстрені відключення"
        "WaitingForSchedule" -> "очікуємо графік"
        null, "ScheduleApplies" -> null
        else -> status
    }
}
