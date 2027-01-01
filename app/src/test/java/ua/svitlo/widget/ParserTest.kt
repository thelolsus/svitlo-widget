// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class ParserTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText(Charsets.UTF_8)

    private val msgs by lazy { Parser.parseTelegram(res("tg.html")) }

    private fun k(h: Int, m: Int = 0, d: Int = 2) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, KYIV)
    private fun tg(t: ZonedDateTime, s: String) = Parser.TgMsg(t, s)

    @Test
    fun noticeRepairWorks() {
        val repair = tg(k(7, 34), "🚨 м. Київ, бул. Бикова Леоніда, 4 · черга 1.1 · Аварійні ремонтні роботи · з 07:34 · орієнтовно до 11:34")
        assertEquals("Аварійні ремонтні роботи · з 07:34 · орієнтовно до 11:34", Parser.tgNotice(listOf(repair), k(8)))
        // бот дописав «неактуально» — все
        val done = repair.copy(text = repair.text + "\n❎ неактуально з 08:05")
        assertNull(Parser.tgNotice(listOf(done), k(8, 10)))
        // не дописав, але «орієнтовно до 11:34» + 3 год минуло
        assertNull(Parser.tgNotice(listOf(repair), k(15)))
        // на віджеті — коли увімкнуть
        val snap = Snapshot(false, k(7, 34), "Очікуємо за розкладом о 15:30", null, null,
            Parser.tgNotice(listOf(repair), k(8)), k(8), emptyList())
        val st = Texts.state(snap, k(8), true)
        assertEquals("Аварійні роботи · орієнтовно до 11:34", st.next)
        assertTrue(Texts.isEmergency(snap))
    }

    @Test
    fun noticeDtekAnnouncementAndEnd() {
        val ann = tg(k(22, 11, 1), "📢 ДТЕК повідомляє · Київ:\n\nЧерез атаку на енергообʼєкти в столиці зафіксовано аварійні відключення світла, через це стабілізаційні графіки не діють.\n\nЕнергетики вже працюють.\n\n🔄 оновлено: 22:11")
        val sched = tg(k(1, 10), "🗓️Графік відключень, 1.1 група\n0:00 - 5:00\n7:30 - 15:30")
        val n = Parser.tgNotice(listOf(ann, sched), k(6))
        assertEquals("Через атаку на енергообʼєкти в столиці зафіксовано аварійні відключення світла, через це стабілізаційні графіки не діють.", n)
        val end = tg(k(7, 38), "✅ ДТЕК повідомляє · Київ\nОголошення про екстрені відключення знято о 07:33.")
        assertNull(Parser.tgNotice(listOf(ann, sched, end), k(7, 40)))
        // звичайне 📢 без екстрених — не екстрені
        assertNull(Parser.tgNotice(listOf(tg(k(9), "📢 ДТЕК повідомляє · Київ:\nДіють стабілізаційні відключення. Розумно споживайте, щоб уникнути аварійних відключень.")), k(10)))
    }

    @Test
    fun noticeLiveChannel() {
        // Реальна сторінка 02.12: 📢 (неактуально з 07:33), ✅ знято, 🚨 Аварійні ремонтні роботи (неактуально з 08:05)
        val live = Parser.parseTelegram(res("tg_emerg.html"))
        assertNull(Parser.tgNotice(live, k(9)))
        // а якби бот ще не дописав «неактуально» — о 08:00 були б аварійні роботи (пост 07:50)
        val raw = live.map { it.copy(text = it.text.lines().filterNot { l -> l.contains("неактуально") }.joinToString("\n")) }
            .filter { it.time.isBefore(k(8)) }
        assertEquals("Аварійні ремонтні роботи · з 07:34 · орієнтовно до 11:34", Parser.tgNotice(raw, k(8)))
        // а о 05:00 — ще нічні екстрені з 📢 ДТЕК (графік о 01:10 їх не скасовує)
        val night = raw.filter { it.time.isBefore(k(5)) }
        assertTrue(Parser.tgNotice(night, k(5))!!.contains("графіки не діють"))
    }

    @Test
    fun groupChannelFormats() {
        // t.me/s/svitlobot_group2pk (Бучанський р-н, черга 4.1) на 02.12 ~10:00
        val g = Parser.parseTelegram(res("tg_group.html"))
        assertEquals("4.1", Parser.tgGroup(g))
        assertEquals(RegionDef.KYIV_REGION, RegionDef.guess(g.joinToString("\n") { it.text }))
        // на першій сторінці самі новини — подій «Світло зникло/з'явилося» немає
        assertNull(Parser.lastPowerEvent(g))
        // але бот живий: щодня «Звіт за добу … Напруга: мін 217 / сер 226 / макс 232 V» — світло є
        assertEquals(k(9, 0), Parser.lastHeartbeat(g)?.withSecond(0)?.withNano(0)?.withMinute(0))
        // графік на 02.12: останній пост «Розклад: 🔖 на сьогодні, 02.12.2026: 🪫 …» (🔋 — це коли світло є)
        val s = Parser.tgSchedules(g)
        assertEquals(listOf(Range(0, 180), Range(390, 600), Range(1110, 1320)), s[LocalDate.of(2026, 12, 2)]!!.ranges)
        // «Графік відключень на понеділок, 30 листопада … на вівторок, 1 грудня» — два дні в одному пості
        assertTrue(s.containsKey(LocalDate.of(2026, 11, 30)))
        assertTrue(s.containsKey(LocalDate.of(2026, 12, 1)))
        // екстрені: «❗️ У КИЄВІ … ДІЮТЬ АВАРІЙНІ ВІДКЛЮЧЕННЯ» о 08:23
        val n = Parser.tgNotice(g, k(10))
        assertTrue("$n", n != null && n.contains("АВАРІЙНІ"))
        // ⚠️ формат і ✅ кінець
        val warn = tg(k(8, 23), "⚠️Екстрені відключення у Бучанському районі з 08:23\nСвітла може не бути поза графіком.\n\nГрафік відключень на середу, 2 грудня")
        assertEquals("Екстрені відключення у Бучанському районі з 08:23", Parser.tgNotice(listOf(warn), k(9)))
        val ok = tg(k(11, 50), "✅Екстрені відключення скасовано\nДТЕК скасував їх на Київщині о 11:50. Діяли з 08:23.\n\nЗнову діє графік.")
        assertNull(Parser.tgNotice(listOf(warn, ok), k(12)))
        // «Змінився графік … Стало:» — береться саме «Стало»
        val ch = tg(k(23, 44, 1), "Змінився графік на середу, 2 грудня\n\n🔴Група 4.1: без світла на 2 години довше\nДодали: 00:00 - 03:00\nСкасували: 10:00 - 11:00\nСтало: 00:00 - 03:00, 06:00 - 10:00, 18:30 - 22:00")
        assertEquals(listOf(Range(0, 180), Range(360, 600), Range(1110, 1320)), Parser.tgSchedules(listOf(ch))[LocalDate.of(2026, 12, 2)]!!.ranges)
    }

    @Test
    fun dtekAnnouncementByMeaning() {
        // Київ 02.12 09:41 — так
        assertEquals(Parser.Em.YES, Parser.classifyEmergency("За наказом НЕК Укренерго введені екстрені відключення електроенергії.\nГрафіки відключень при цьому не діють. Будь ласка, розумно споживайте електроенергію.").state)
        assertEquals(Parser.Em.YES, Parser.classifyEmergency("Через атаку на енергообʼєкти в столиці зафіксовано аварійні відключення світла, через це стабілізаційні графіки не діють.").state)
        // порада і звичайні графіки — ні
        assertEquals(Parser.Em.NO, Parser.classifyEmergency("За наказом НЕК Укренерго 02.12 діють стабілізаційні відключення електроенергії.\nБудь ласка, розумно споживайте електроенергію — це допоможе зменшити навантаження на мережу та уникнути екстрених відключень.").state)
        // скасовано — ні
        assertEquals(Parser.Em.NO, Parser.classifyEmergency("Екстрені відключення скасовано. Знову діють графіки стабілізаційних відключень.").state)
        // Київщина: лише два райони
        val reg = "За розпорядженням НЕК Укренерго в Бучанському та Вишгородському районах застосовуються екстрені відключення.\nВ інших районах діють графіки стабілізаційних відключень."
        val p = Parser.classifyEmergency(reg)
        assertEquals(Parser.Em.PARTIAL, p.state)
        assertEquals(listOf("Бучанськ", "Вишгородськ"), p.districts)
        assertEquals(Parser.Em.YES, Parser.classifyEmergency(reg, listOf("Бучанськ")).state)
        assertEquals(Parser.Em.NO, Parser.classifyEmergency(reg, listOf("Обухівськ")).state)

        // ДТЕК 05.12: район в одному реченні, «не діють» — у наступному
        val bc = "За наказом НЕК Укренерго 05.12 діють стабілізаційні відключення електроенергії.\n" +
            "Через аварію в мережі знеструмлено частково Білоцерківський район. Тут графіки не діють."
        val c = Parser.classifyEmergency(bc)
        assertEquals(Parser.Em.PARTIAL, c.state)
        assertEquals(listOf("Білоцерківськ"), c.districts)
        assertTrue(c.sentence!!.contains("Білоцерківський район"))
        assertEquals(Parser.Em.NO, Parser.classifyEmergency(bc, listOf("Обухівськ")).state)
        assertEquals(Parser.Em.YES, Parser.classifyEmergency(bc, listOf("Білоцерківськ")).state)
        val two = Parser.classifyEmergency(
            "Через аварію в мережі знеструмлені частково Бучанський і Фастівський райони. Тут графіки не діють.",
        )
        assertEquals(listOf("Бучанськ", "Фастівськ"), two.districts)
        assertEquals(Parser.Em.PARTIAL, two.state)
        // а «по всій області» — для всіх, навіть якщо район згадано перед тим
        assertEquals(
            Parser.Em.YES,
            Parser.classifyEmergency("Аварія в Бучанському районі. Через дефіцит потужності графіки не діють по всій області.").state,
        )
        // район з постів каналу-групи («…у Бучанському районі»)
        val g = Parser.parseTelegram(res("tg_group.html"))
        assertTrue(Parser.districtsIn(g.joinToString("\n") { it.text }).contains("Бучанськ"))
    }

    @Test
    fun voltageFromChannel() {
        fun v(s: String, at: ZonedDateTime = k(12)) = Parser.lastVoltage(listOf(tg(at, s)))
        assertEquals(229.1, v("🟢 Станом на 00:03 у нормі: 229.1 V", k(0, 4))!!.v, 0.01)
        assertEquals(k(0, 3), v("🟢 Станом на 00:03 у нормі: 229.1 V", k(0, 4))!!.at)
        val up = v("ℹ️ Напруга піднялась 215 → 225 V о 23:13.", k(23, 14))!!
        assertEquals(225.0, up.v, 0.01)
        assertEquals(k(23, 13), up.at)
        val low = v("⚠️ Низька напруга 207 V, з 01:19.", k(1, 20))!!
        assertEquals(k(1, 19), low.at)
        assertEquals("low", v("📍 ЛУ/Соборна\n🟠 Низька напруга: 205.3 V\nСтаном на 19:44")!!.state)
        assertEquals(215.0, v("ℹ️ Напруга в нормі 215 V о 20:23. Низька напруга тривала 40 хв, мінімум 205 V.")!!.v, 0.01)
        assertTrue(v("⚠️ Різка зміна напруги\n198 → 221 V о 14:01.\nОдне вимірювання, ще не підтверджене.")!!.unconfirmed)
        assertEquals(218.0, v("ℹ️ Напруга після відновлення: 218 V (у нормі)")!!.v, 0.01)
        // звіт за добу — не поточна напруга, а підсумок
        assertNull(v("ℹ️ Звіт за добу 1–2 грудня 2026\nНапруга: мін 217 / сер 226 / макс 232 V\nПоза нормою: не було\n#звіт_за_добу"))
        val g = Parser.parseTelegram(res("tg_group.html"))
        assertEquals("мін 217 / сер 226 / макс 232 V · поза нормою: не було", Parser.voltReport(g))
        // канал без напруги (Бикова 4) — нічого
        assertNull(Parser.lastVoltage(msgs))
        assertNull(Parser.voltReport(msgs))
        // віджет
        val snap = Snapshot(true, k(9), null, null, null, null, k(12), emptyList(), volt = up)
        assertEquals("⚡ 225 V", Texts.voltLabel(snap))
        assertEquals("⚠ 205 V низька", Texts.voltLabel(snap.copy(volt = Parser.Volt(205.3, k(1)))))
        assertNull(Texts.voltLabel(snap.copy(powerOn = false)))
        assertEquals(up, Snapshot.fromJson(snap.toJson())!!.volt)
    }

    @Test
    fun channelStaleness() {
        val day = LocalDate.of(2026, 12, 2)
        val sched = mapOf(day to listOf(Range(0, 180), Range(390, 600), Range(1110, 1320)))
        // канал не відкривається з 03:05, минуло одне відключення 06:30–10:00 — ще віримо
        assertEquals(false, Parser.outagesMissed(k(3, 5), k(10, 30), sched))
        // о 23:00 — минуло вже два: 06:30–10:00 і 18:30–22:00
        assertTrue(Parser.outagesMissed(k(3, 5), k(23), sched))
        assertEquals(false, Parser.outagesMissed(k(9), k(10), sched))
        // канал відкрився: останній пост 27.11 — 5 днів тому, бот мовчить
        val old = k(21, 43, 27).withMonth(11)
        assertTrue(Parser.channelSilent(old, null, k(10)))
        // …але графіки публікує — працює, просто світла досі немає
        assertEquals(false, Parser.channelSilent(old, k(0, 5), k(10)))
        // дві доби без світла й без жодного поста — ще не поломка
        assertEquals(false, Parser.channelSilent(k(10), null, k(10, 0, 4)))
    }

    @Test
    fun problemsExplained() {
        assertEquals("Канал Telegram: мережа блокує сайт. Спробуй мобільний інтернет або інший DNS: Налаштування → Приватний DNS → dns.google.",
            Texts.explainError("TG: Failed to connect to t.me/127.0.0.1:443"))
        assertEquals("Графік Yasno: сайт довго не відповідає: повільний інтернет або сайт перевантажений.", Texts.explainError("Yasno: timeout"))
        assertEquals("Графік ДТЕК: сайт тимчасово не працює, спробую пізніше.", Texts.explainError("ДТЕК: HTTP 502"))
        assertEquals("Канал Telegram: сайт не знаходиться: немає інтернету або мережа його блокує.",
            Texts.explainError("TG: Unable to resolve host \"t.me\": No address associated with hostname"))
        val stale = "Канал: останній пост про світло 09.12 12:14 — бот каналу, схоже, не працює. Показую за графіком."
        assertEquals(stale, Texts.explainError(stale))
        assertNull(Texts.problemsText(Snapshot.EMPTY, k(12)))
        val t = Texts.problemsText(Snapshot.EMPTY.copy(fetchedAt = k(10, 46), errors = listOf("TG: Failed to connect to t.me/127.0.0.1:443")), k(15))!!
        assertTrue(t, t.startsWith("Дані на віджеті — станом на 10:46.\n\n• Канал Telegram: мережа блокує"))
        assertTrue(t.endsWith("Технічно:\nTG: Failed to connect to t.me/127.0.0.1:443"))
    }

    @Test
    fun sourcesCard() {
        assertNull(Texts.sourcesText(null, k(12)))
        val s = Snapshot.EMPTY.copy(fetchedAt = k(15, 5), checked = listOf("канал", "Yasno"),
            errors = listOf("ДТЕК: timeout", "Канал: останній пост про світло 09.12 12:14 — бот каналу, схоже, не працює. Показую за графіком."))
        assertEquals(
            "✓ Канал Telegram\n✓ Графік Yasno\n✗ Графік ДТЕК: сайт довго не відповідає: повільний інтернет або сайт перевантажений.\n" +
                "⚠ Канал: останній пост про світло 09.12 12:14 — бот каналу, схоже, не працює. Показую за графіком.\nОновлено о 15:05",
            Texts.sourcesText(s, k(16)),
        )
        // канал є в checked, але постів не знайдено — лише ✗
        val e = Texts.sourcesText(s.copy(errors = listOf("TG: постів не знайдено (канал публічний?)")), k(16))!!
        assertFalse(e, e.contains("✓ Канал"))
        assertTrue(e, e.contains("✗ Канал Telegram: у каналі не видно постів"))
    }

    @Test
    fun channelPause() {
        val on = tg(k(8), "🟢 08:00 Світло з'явилося")
        val pause = tg(k(9), "⚠️ Канал зупинено на технічну перерву!")
        val chat = tg(k(10), "Сусіди, чому канал зупинено на технічну перерву?")
        val resume = tg(k(11), "✅ Роботу каналу відновлено!")
        assertNull(Parser.channelState(listOf(chat)))
        assertEquals(Parser.ChannelState(false, k(8)), Parser.channelState(listOf(on)))
        assertEquals(Parser.ChannelState(true, k(9)), Parser.channelState(listOf(on, pause, chat)))
        assertEquals(false, Parser.channelState(listOf(on, pause, chat, resume))!!.paused)
        // «відновлено» пропустили, але бот знову пише — пауза скінчилась
        assertEquals(false, Parser.channelState(listOf(pause, tg(k(12), "🔴 12:00 Світло зникло")))!!.paused)

        val snap = Snapshot(null, null, null, DaySchedule(k(9).toLocalDate(), listOf(Range(780, 990)), null, "yasno"),
            null, null, k(14), emptyList(), pausedAt = k(9))
        assertEquals(k(9), Snapshot.fromJson(snap.toJson())!!.pausedAt)
        val ui = Texts.state(snap, k(14), true)
        assertEquals("⏸ Канал на паузі", ui.scheduleChip)
        assertEquals("Світла немає", ui.title)
        assertEquals("✓ Діє графік", Texts.state(snap.copy(pausedAt = null), k(14), true).scheduleChip)
    }

    @Test
    fun emergencyCheckCard() {
        val snap = Snapshot(true, null, null, null, null, "Аварійні ремонтні роботи · до 11:34", k(8), emptyList(),
            why = listOf("Канал СвітлоБота, пост о 07:34: Аварійні ремонтні роботи · до 11:34"), checked = listOf("канал", "Yasno", "ДТЕК"))
        val t = Texts.emergencyCheck(snap, k(8, 5), "ДТЕК")!!
        assertTrue(t, t.startsWith("⚠ Екстрені — звідки це:\n• Канал СвітлоБота, пост о 07:34"))
        assertTrue(t, t.contains("перевірено 08:00 (канал, Yasno, ДТЕК)"))
        val ok = Texts.emergencyCheck(snap.copy(notice = null, why = emptyList()), k(8, 5), "ДТЕК")!!
        assertTrue(ok, ok.startsWith("✓ Екстрених немає"))
        // why/checked переживають збереження
        val back = Snapshot.fromJson(snap.toJson())!!
        assertEquals(snap.why, back.why)
        assertEquals(snap.checked, back.checked)
    }

    @Test
    fun parsesTelegramPosts() {
        assertTrue("posts: ${msgs.size}", msgs.size >= 15)
        assertTrue(msgs.any { it.text.contains("Світло з'явилося") })
    }

    @Test
    fun lastPowerEvent() {
        val ev = Parser.lastPowerEvent(msgs)!!
        assertEquals(true, ev.on)
        assertEquals(ZonedDateTime.of(2026, 12, 1, 23, 50, 0, 0, KYIV), ev.at)
        assertEquals("Наступне планове: 07:30–15:30", ev.next)
    }

    @Test
    fun tgSchedule() {
        val s = Parser.tgSchedule(msgs)!!
        assertEquals(LocalDate.of(2026, 12, 2), s.date)
        assertEquals(listOf(Range(0, 300), Range(450, 930), Range(1080, 1440)), s.ranges)
    }

    @Test
    fun noticeNotSupersededBySchedule() {
        // 🚨 о 22:25, графік на завтра прийшов о 01:10 — екстрені тривали (бот публікує графік і під час них)
        assertEquals(
            "Екстрені відключення, графік не діє",
            Parser.tgNotice(msgs, ZonedDateTime.of(2026, 12, 2, 2, 0, 0, 0, KYIV)),
        )
        // через добу — вже ні
        assertNull(Parser.tgNotice(msgs, ZonedDateTime.of(2026, 12, 3, 0, 0, 0, 0, KYIV)))
        val before = msgs.filter { it.time.isBefore(ZonedDateTime.of(2026, 12, 2, 0, 0, 0, 0, KYIV)) }
        assertEquals(
            "Екстрені відключення, графік не діє",
            Parser.tgNotice(before, ZonedDateTime.of(2026, 12, 1, 23, 0, 0, 0, KYIV)),
        )
    }

    @Test
    fun yasnoEmergency() {
        val (today, tomorrow) = Parser.parseYasno(res("yasno.json"), "1.1")
        assertNotNull(today)
        assertEquals(LocalDate.of(2026, 12, 2), today!!.date)
        assertEquals("EmergencyShutdowns", today.status)
        assertTrue(today.ranges.isEmpty())
        assertEquals(LocalDate.of(2026, 12, 3), tomorrow!!.date)
    }

    @Test
    fun yasnoSlotsMinutesAndHours() {
        val mins = """{"1.1":{"today":{"slots":[{"start":0,"end":300,"type":"Definite"},{"start":300,"end":450,"type":"NotPlanned"},{"start":1080,"end":1440,"type":"Definite"}],"date":"2026-12-02T00:00:00+02:00","status":"ScheduleApplies"}}}"""
        assertEquals(listOf(Range(0, 300), Range(1080, 1440)), Parser.parseYasno(mins, "1.1").first!!.ranges)
        val hours = """{"1.1":{"today":{"slots":[{"start":16.5,"end":20,"type":"Definite"}],"date":"2026-12-02T00:00:00+02:00","status":"ScheduleApplies"}}}"""
        assertEquals(listOf(Range(990, 1200)), Parser.parseYasno(hours, "1.1").first!!.ranges)
    }

    private val day = LocalDate.of(2026, 12, 2)
    private val sched = Snapshot(
        powerOn = true, since = ZonedDateTime.of(2026, 12, 1, 23, 50, 0, 0, KYIV), tgNext = null,
        today = DaySchedule(day, listOf(Range(0, 300), Range(450, 930), Range(1080, 1440)), "ScheduleApplies", "yasno"),
        tomorrow = DaySchedule(day.plusDays(1), listOf(Range(0, 120)), "ScheduleApplies", "yasno"),
        notice = null, fetchedAt = null, errors = emptyList(),
    )
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 2, h, m, 0, 0, KYIV)

    @Test
    fun junkInputRejected() {
        // те, що monkey вставила з буфера в поле каналу
        assertNull(Parser.channelFrom("єг.ф пю3Самоделка ESP32 + датчик PZEM-004T10:55-11:30\n11:30 -12:00"))
        assertEquals("", Parser.channelFrom("   "))
        assertEquals("svitlobot_bukova4", Parser.channelFrom("https://t.me/svitlobot_bukova4"))
        assertEquals("svitlobot_bukova4", Parser.channelFrom("t.me/s/svitlobot_bukova4/"))
        assertEquals("svitlobot_bukova4", Parser.channelFrom("@svitlobot_bukova4"))
        assertEquals("svitlobot_bukova4", Parser.channelFrom("Мій канал: https://t.me/svitlobot_bukova4 — тут"))
        assertNull(Parser.channelFrom("svitlo bot"))
        assertEquals("1.1", Parser.validGroup(" 1,1 "))
        assertEquals("12.2", Parser.validGroup("12.2"))
        assertNull(Parser.validGroup("1.1щ"))
        assertNull(Parser.validGroup(""))
        assertEquals("Батьки", Texts.cleanName("  Батьки \nсміття", "x"))
        assertEquals("x", Texts.cleanName(" \n ", "x"))
        assertEquals(24, Texts.cleanName("а".repeat(100), "x").length)
    }

    @Test
    fun quietWindowAcrossMidnight() {
        assertTrue(Texts.inWindow(23 * 60 + 30, 23 * 60, 7 * 60))
        assertTrue(Texts.inWindow(3 * 60, 23 * 60, 7 * 60))
        assertFalse(Texts.inWindow(7 * 60, 23 * 60, 7 * 60))
        assertFalse(Texts.inWindow(12 * 60, 23 * 60, 7 * 60))
        assertTrue(Texts.inWindow(14 * 60, 13 * 60, 15 * 60))
        assertFalse(Texts.inWindow(16 * 60, 13 * 60, 15 * 60))
        assertFalse(Texts.inWindow(5, 600, 600))
    }

    @Test
    fun pinnedLiveStatusEditedInPlace() {
        fun post(id: Int, utc: String, text: String, extra: String = "") =
            """<div class="tgme_widget_message_wrap"><div class="tgme_widget_message $extra" data-post="c/$id">""" +
                """<div class="tgme_widget_message_text js-message_text">$text</div>""" +
                """<time datetime="$utc" class="time"></time></div>"""
        val html = post(22, "2026-12-09T19:47:57+00:00", "⚡ Поточний стан мережі:<br/>Напруга: 218 V<br/>Частота: 50.0 Гц") +
            post(23, "2026-12-09T19:52:18+00:00", "🔴 21:52 Світло зникло<br/>🕓 Воно було 7хв") +
            post(40, "2026-12-10T09:36:47+00:00", "⚡ Стан мережі (оновлено о 15:06):<br/>🟢 Світло є<br/>Напруга: 225 V<br/>Частота: 49.9 Гц") +
            post(41, "2026-12-10T09:39:19+00:00", "СвітлоБот pinned «🔴 21:52 Світло зникло Напруга: 225 V»", "service_message")
        val msgs = Parser.parseTelegram(html)
        assertEquals(listOf(22, 23, 40), msgs.map { it.id }) // закріплення — не пост
        val now = ZonedDateTime.of(2026, 12, 10, 15, 11, 0, 0, KYIV)
        val live = Parser.liveStatus(msgs, now)!!
        assertEquals(ZonedDateTime.of(2026, 12, 10, 15, 6, 0, 0, KYIV), live.at) // сьогодні, а не вчора
        assertEquals(true, live.on)
        assertEquals(225.0, live.volt!!.v, 0.01)
        assertEquals(218.0, Parser.lastVoltage(msgs)!!.v, 0.01) // звичайні пости — як і раніше
        // о 00:10 «оновлено о 23:58» — це вчора
        assertEquals(LocalDate.of(2026, 12, 10), Parser.liveStatus(
            listOf(msgs[2].copy(text = "Стан мережі (оновлено о 23:58): 🟢 Світло є")),
            ZonedDateTime.of(2026, 12, 11, 0, 10, 0, 0, KYIV),
        )!!.at.toLocalDate())
    }

    @Test
    fun shareScheduleText() {
        val t = Texts.shareSchedule("Дім", "3.1", sched, at(6), live = true)
        assertEquals(
            "⚡ Дім · група 3.1\n🟢 Світло є · Відключення: 07:30–15:30\n\n" +
                "Сьогодні 02.12: без світла 00:00–05:00, 07:30–15:30, 18:00–24:00\n" +
                "Завтра 03.12: без світла 00:00–02:00",
            t,
        )
        val none = Texts.shareSchedule("Дім", "", sched.copy(tomorrow = null), at(6), live = true)
        assertTrue(none, none.endsWith("Завтра 03.12: графік ще не опубліковано"))
    }

    @Test
    fun liveState() {
        val s = Texts.state(sched, at(6), hasChannel = true)
        assertEquals(Kind.ON, s.kind)
        assertTrue(s.live)
        assertEquals("з 01.12 23:50 · 6 год 10 хв", s.sub)
        assertEquals("Відключення: 07:30–15:30", s.next)
        assertEquals("Ще сьогодні: 2 відкл. · 14 год", s.scheduleChip)
        assertEquals("Завтра: 1 відкл. · 2 год", Texts.state(sched, at(16), true).scheduleChip)
        assertEquals("Завтра без відключень", Texts.state(sched.copy(tomorrow = sched.tomorrow!!.copy(ranges = emptyList())), at(19), true).scheduleChip)
        assertEquals("✓ Діє графік", Texts.state(sched.copy(tomorrow = null), at(19), true).scheduleChip)
        assertEquals("7,5 год", Texts.hours(450))
        assertEquals("40 хв", Texts.hours(40))
        assertEquals("Відключення: 18:00–02:00", Texts.state(sched, at(16), true).next)
        assertEquals("За графіком увімкнуть о 15:30", Texts.state(sched.copy(powerOn = false), at(9), true).next)
        assertEquals(sched, Snapshot.fromJson(sched.toJson()))
    }

    @Test
    fun scheduleOnlyState() {
        val noLive = sched.copy(powerOn = null, since = null)
        val off = Texts.state(noLive, at(9), hasChannel = false)
        assertEquals(Kind.OFF, off.kind)
        assertEquals("за графіком · ще 6 год 30 хв", off.sub)
        assertEquals("Увімкнуть о 15:30", off.next)
        val on = Texts.state(noLive, at(16), hasChannel = false)
        assertEquals(Kind.ON, on.kind)
        assertEquals("за графіком · ще 2 год", on.sub)
        // канал є в снапшоті, але користувач його прибрав → не live
        assertEquals(false, Texts.state(sched, at(16), hasChannel = false).live)
    }

    @Test
    fun emergencyState() {
        val em = sched.copy(
            powerOn = null, since = null,
            today = DaySchedule(day, emptyList(), "EmergencyShutdowns", "yasno"),
            tomorrow = null,
        )
        val s = Texts.state(em, at(12), hasChannel = false)
        assertEquals(Kind.UNKNOWN, s.kind)
        assertTrue(s.emergency)
        assertEquals("Можливі відключення", s.title)
        assertEquals("⚠ Екстрені відключення", s.scheduleChip)
        // З каналом: статус живий, але плашка екстрених лишається
        val live = Texts.state(em.copy(powerOn = true, since = at(11)), at(12), hasChannel = true)
        assertEquals(Kind.ON, live.kind)
        assertTrue(live.emergency)
    }

    @Test
    fun yasnoAddressParsing() {
        val r = Yasno.parseRegions(
            """[{"hasCities":false,"dsos":[{"id":902,"name":"ТОВ «ДТЕК КИЇВСЬКІ ЕЛЕКТРОМЕРЕЖІ»"}],"id":25,"value":"Київ"},{"hasCities":true,"dsos":[{"id":301,"name":"ДнЕМ"},{"id":303,"name":"ЦЕК"}],"id":3,"value":"Дніпро"}]""",
        )
        assertEquals(2, r.size)
        assertEquals(902, r[0].dsos[0].id)
        assertTrue(r[1].hasCities)
        val h = Yasno.parseItems("""[{"id":33,"value":"4"},{"id":34,"value":"4А"}]""")
        assertEquals(Yasno.Item(34, "4А"), h[1])
    }

    @Test
    fun dtekKyiv() {
        val d = Parser.parseDtek(res("dtek_kyiv.json"), "1.1")
        assertTrue(d.emergency) // «стабілізаційні графіки не діють»
        assertTrue(d.attention!!.contains("аварійні"))
        val today = d.days.single()
        assertEquals(LocalDate.of(2026, 12, 2), today.date)
        assertEquals("EmergencyShutdowns", today.status)
        // те саме, що пост «Графік відключень, 1.1 група» у каналі: 0–5, 7:30–15:30, 18–24
        assertEquals(listOf(Range(0, 300), Range(450, 930), Range(1080, 1440)), today.ranges)
    }

    @Test
    fun dtekEmergencyWording() {
        assertTrue(Parser.isEmergencyText("через це стабілізаційні графіки не діють"))
        assertTrue(Parser.isEmergencyText("Екстрені відключення, графік не діє"))
        // Київська обл.: «...уникнути екстрених відключень» — це не екстрені
        assertEquals(false, Parser.isEmergencyText("За наказом НЕК Укренерго діють стабілізаційні відключення. Розумно споживайте, щоб уникнути екстрених відключень."))
    }

    @Test
    fun loeLviv() {
        val d = Parser.parseLoe(res("loe_today.json"), "1.1")!!
        assertEquals(LocalDate.of(2026, 12, 2), d.date)
        assertEquals(listOf(Range(1020, 1260)), d.ranges)
        assertEquals(listOf(Range(660, 810)), Parser.parseLoe(res("loe_today.json"), "3.1")!!.ranges)
        assertNull(Parser.parseLoe(res("loe_tomorrow.json"), "1.1")) // ще не опубліковано
    }

    @Test
    fun guessFromChannel() {
        assertEquals("1.1", Parser.tgGroup(msgs))
        assertEquals(RegionDef.KYIV, RegionDef.guess(msgs.joinToString("\n") { it.text }))
        assertEquals(RegionDef.DNIPRO, RegionDef.guess("🚨 м. Дніпро, вул. Робоча · черга 3.2"))
        assertEquals(RegionDef.KYIV_REGION, RegionDef.guess("Київська обл., м. Бровари · черга 2.1"))
    }

    @Test
    fun telegramNotifications() {
        assertEquals("СвітлоБот ⚡ Бикова 4", Parser.channelTitle(res("tg.html")))
        val title = "СвітлоБот ⚡ Бикова 4"
        val single = Parser.TgNotif(title, listOf("🔴 06:32 Світло зникло\n🕓 Воно було 8год 49хв"))
        assertEquals(single.texts, Parser.matchNotification(single, title))
        // чужий чат — ігноруємо
        assertNull(Parser.matchNotification(Parser.TgNotif("Мама", listOf("Світло зникло?")), title))
        // згруповане сповіщення Telegram
        val grouped = Parser.TgNotif("Telegram", listOf("Мама: привіт", "СвітлоБот ⚡ Бикова 4: 🟢 10:33 Світло з'явилося"))
        assertEquals(listOf("🟢 10:33 Світло з'явилося"), Parser.matchNotification(grouped, title))
        // назва ще невідома — приймаємо лише формат СвітлоБота
        assertNotNull(Parser.matchNotification(single.copy(title = "Щось"), null))
        assertNull(Parser.matchNotification(Parser.TgNotif("Щось", listOf("привіт")), null))

        val t = ZonedDateTime.of(2026, 12, 2, 6, 36, 0, 0, KYIV)
        val ev = Parser.lastPowerEvent(single.texts.map { Parser.TgMsg(t, it) })!!
        assertEquals(false, ev.on)
        assertEquals(ZonedDateTime.of(2026, 12, 2, 6, 32, 0, 0, KYIV), ev.at)
    }

    @Test
    fun boundaries() {
        assertEquals(90, Texts.minutesToNextBoundary(sched, at(6))) // 07:30
        assertEquals(30, Texts.minutesToNextBoundary(sched, at(15))) // 15:30
        assertEquals(120, Texts.minutesToNextBoundary(sched, at(16))) // 18:00 (далі злито з завтра до 02:00)
        assertNull(Texts.minutesToNextBoundary(sched.copy(today = null, tomorrow = null), at(12)))
    }

    private fun ms(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, KYIV).toInstant().toEpochMilli()

    @Test
    fun powerEventsFromChannel() {
        val ev = Parser.powerEvents(msgs)
        assertTrue("events: ${ev.size}", ev.size >= 10)
        // остання подія — 01.12 23:50 світло з'явилося
        assertEquals(PowerEvt(ms(1, 23, 50), true), ev.last())
        assertTrue(msgs.all { it.id > 0 })
    }

    @Test
    fun mergeEventsDedupesAndPrunes() {
        val now = ms(10, 12)
        val old = listOf(PowerEvt(ms(1, 0), false)) // старше 15 днів? ні — 9 днів, лишається
        val add = listOf(PowerEvt(ms(5, 10), false), PowerEvt(ms(5, 10), false), PowerEvt(ms(5, 14), true), PowerEvt(ms(5, 15), true))
        val m = Stats.mergeEvents(old, add, now)
        // однаковий стан підряд — лишається найраніший; дубль тієї ж хвилини — один
        assertEquals(listOf(PowerEvt(ms(1, 0), false), PowerEvt(ms(5, 14), true)), m)
        // історія — 40 днів (місячна статистика): через 30 днів ще є, через 46 — вже ні
        assertEquals(2, Stats.mergeEvents(m, emptyList(), ms(30, 0)).size)
        assertTrue(Stats.mergeEvents(m, emptyList(), ms(5, 15) + 41L * 86_400_000L).isEmpty())
    }

    @Test
    fun weekStats() {
        val now = ZonedDateTime.of(2026, 12, 2, 12, 0, 0, 0, KYIV)
        val ev = listOf(
            PowerEvt(ms(1, 0), true),
            PowerEvt(ms(1, 6), false), PowerEvt(ms(1, 10), true), // 1.12: 4 год без світла
            PowerEvt(ms(2, 3), false), PowerEvt(ms(2, 9), true), // 2.12: 6 год без світла до 12:00
        )
        val st = Stats.days(ev, emptyMap(), now, 3)
        assertEquals(LocalDate.of(2026, 11, 30), st[0].date)
        assertEquals(1440, st[0].unknownMin) // до першої події — невідомо
        assertEquals(20 * 60, st[1].onMin)
        assertEquals(4 * 60, st[1].offMin)
        assertEquals(6 * 60, st[2].onMin)
        assertEquals(6 * 60, st[2].offMin)
        assertEquals(6 * 60, Stats.longestOutage(ev, now.minusDays(7), now))
        assertEquals(26 * 100 / 36, Stats.percentOn(st)) // 26 год зі світлом з 36 відомих
        // без каналу — за графіком
        val planned = Stats.days(emptyList(), mapOf(LocalDate.of(2026, 12, 2) to listOf(Range(0, 300), Range(450, 930))), now, 1, live = false)
        assertEquals(300 + (720 - 450), planned[0].plannedOffMin) // сьогодні рахуємо лише до «зараз»
    }

    @Test
    fun chargeHintByBattery() {
        assertTrue(Texts.chargeHint(34, false).contains("постав на зарядку"))
        assertTrue(Texts.chargeHint(95, false).contains("✓"))
        assertTrue(Texts.chargeHint(60, true).contains("заряджається"))
        assertEquals("Заряди телефон і павербанк", Texts.chargeHint(null, false))
    }

    @Test
    fun monthStats() {
        val now = ZonedDateTime.of(2026, 12, 5, 12, 0, 0, 0, KYIV)
        val ev = mutableListOf<PowerEvt>()
        // 20 днів: кожен третій без відключень, решта — 4 год без світла (08:00–12:00)
        for (back in 20 downTo 1) {
            val d = now.toLocalDate().minusDays(back.toLong()).atStartOfDay(KYIV)
            if (back % 3 == 0) continue
            ev += PowerEvt(d.plusHours(8).toInstant().toEpochMilli(), false)
            ev += PowerEvt(d.plusHours(12).toInstant().toEpochMilli(), true)
        }
        val stats = Stats.days(ev, emptyMap(), now, 30, live = true)
        assertEquals(30, stats.size)
        val lines = Texts.statsLines(stats, ev, now, live = true)
        assertTrue(Texts.weekTitle(stats), Texts.weekTitle(stats).startsWith("Світло за 30 днів"))
        // з 20 днів 6 кратні трьом, з першого дня даних (−20) до сьогодні
        assertTrue(lines.joinToString("\n"), lines.any { it == "Днів зовсім без відключень: 6" })
        assertTrue(lines.any { it.startsWith("Дані є за") })
        assertTrue(lines.any { it.startsWith("Найдовше відключення за 30 днів: 4 год") })
        // події старші за 40 днів відкидаються, за 30 — лишаються
        val old = PowerEvt(now.minusDays(35).toInstant().toEpochMilli(), false)
        assertEquals(1, Stats.mergeEvents(emptyList(), listOf(old), now.toInstant().toEpochMilli()).size)
    }

    @Test
    fun countdownTimer() {
        assertEquals(90 to "до відкл.", Texts.countdown(sched, at(6), Kind.ON))
        assertEquals(390 to "до світла", Texts.countdown(sched, at(9), Kind.OFF))
        assertEquals(390 to "до кінця відкл.", Texts.countdown(sched, at(9), Kind.ON)) // за графіком відключення, але світло є
        assertEquals("1:30", Widgets.timerText(90))
        assertEquals("25 хв", Widgets.timerText(25))
    }

    @Test
    fun ringTimeNeverSilentlyMissing() {
        val now = at(12, 27)
        fun ring(on: Boolean?, s: Snapshot) = s.copy(powerOn = on, since = now.minusMinutes(136)).let { Texts.ringTime(it, now, Texts.state(it, now, true)) }
        val later = sched.copy(today = sched.today!!.copy(ranges = listOf(Range(810, 1260)))) // як у користувача: графік з 13:30, а світла вже немає
        assertEquals(136 to "без світла", ring(false, later))
        assertEquals(63 to "до відкл.", ring(true, later))
        val free = sched.copy(today = sched.today!!.copy(ranges = emptyList()), tomorrow = null)
        assertEquals(136 to "зі світлом", ring(true, free))
        assertEquals(136 to "без світла", ring(false, free))
        // без світла вже 1 д 11 год, а графік обіцяє його за 2:28 — рахуємо те, що знаємо напевно
        val long = sched.copy(powerOn = false, since = now.minusMinutes(2131), today = sched.today!!.copy(ranges = listOf(Range(600, 895))))
        assertEquals(2131 to "без світла", Texts.ringTime(long, now, Texts.state(long, now, true)))
        assertEquals(148 to "до світла", Texts.countdown(long.copy(powerOn = null, since = null), now, Kind.OFF))
        // без каналу й відключень рахувати нема від чого
        assertEquals(null, Texts.ringTime(free, now, Texts.state(free, now, false)))
        assertEquals(listOf("25хв", "2:16", "23:59", "1 д", "3 д"), listOf(25, 136, 1439, 1440, 4400).map(Texts::ringDigits))
    }

    @Test
    fun scheduleSignature() {
        assertEquals("0-300,450-930?", Notifier.schedSig(listOf(Range(0, 300), Range(450, 930, true))))
        assertEquals(Range(1080, 1560), Notifier.nextOutage(sched, at(16)))
    }

    @Test
    fun shareTexts() {
        val repo = BuildConfig.UPDATE_REPO.ifBlank { "owner/svitlo-widget" }
        val base = "https://github.com/$repo/releases/latest/download"
        val a = ShareKit.android(base)
        // Telegram обрізає підпис до файлу на 1024 символах
        assertTrue("android text ${a.length} chars", a.length <= 1024)
        assertTrue(a.contains("Все одно встановити") && a.contains("https://github.com/$repo"))
        val i = ShareKit.iphone(base)
        assertTrue(i.length <= 4096) // ліміт повідомлення Telegram
        assertTrue(i.contains("$base/svitlo.js") && i.contains("Scriptable"))
        assertTrue(ShareKit.installer(base).contains("replace(/[^/]+$/,\"Світло.js\")"))
        // збірка без автооновлень — без посилань
        assertTrue(!ShareKit.android(null).contains("http") && !ShareKit.iphone(null).contains("const c="))
        assertTrue(ShareKit.faq(play = false).contains("Play Захист") && ShareKit.faq(play = false).contains("Оновлення — з GitHub"))
        // у Google Play не можна радити ставити APK чи вимикати Play Захист
        val play = ShareKit.faq(play = true)
        for (w in listOf("Play Захист", "APK", "Сканувати", "Обмежене налаштування", "обмежені налаштування", "Chrome", "встановлено не з")) assertTrue(w, !play.contains(w))
        assertTrue(play.contains("Оновлення — з Google Play") && play.contains("іде лише в Yasno") && play.startsWith("🔋"))
        // короткий пост у групу влазить у підпис до APK — одне повідомлення
        val s = ShareKit.groupShort(base)
        assertTrue("short group post ${s.length} chars", s.length <= 1024)
        assertTrue(s.contains("Все одно встановити") && s.contains("#-iphone"))
        val g = ShareKit.group(base)
        assertTrue("group post ${g.length} chars", g.length <= 4096)
        // готові тексти — release.ps1 кладе їх у dist/
        java.io.File("build/share").mkdirs()
        java.io.File("build/share/group_post.txt").writeText(s)
        java.io.File("build/share/group_post_full.txt").writeText(g)
        java.io.File("build/share/android_friend.txt").writeText(a)
        java.io.File("build/share/iphone_friend.txt").writeText(i)
    }

    /** Імітація Yasno: шукає підрядок у назві без урахування регістру, не більше 20 результатів. */
    private val kyivStreets = listOf(
        "бул. Бикова Леоніда", "вул. Хрещатик", "вул. Набережно-Хрещатицька", "вул. Перемоги", "сел. Перемоги",
        "пров. Мар’яненка Івана", "вул. Шевченка", "бул. Шевченка Тараса", "вул. Шевченка Тараса (Жуляни)",
        "пров. Шевченка Тараса", "вул. Шевченка Тараса (Троєщина)", "Києво-Святошинський, вул.Т.Шевченка",
        "вул. Українська", "бул. Українки Лесі", "вул. Українки Лесі", "майдан Лесі Українки", "просп. Оболонський",
        "вул. Садова (Оболонський)", "просп. Степана Бандери", "пров. Степана Бандери", "вул. Героїв Дніпра",
    ).mapIndexed { i, n -> Yasno.Item(i, n) }
    private val queries = mutableListOf<String>()
    private fun fakeYasno(q: String): List<Yasno.Item> {
        queries += q
        return kyivStreets.filter { it.name.lowercase().contains(q.lowercase()) }.take(20)
    }
    private fun find(q: String) = StreetSearch.search(q, ::fakeYasno).map { it.name }

    @Test
    fun streetSearch() {
        assertEquals("бул. Шевченка Тараса", find("Тараса Шевченка").first())
        assertEquals("бул. Шевченка Тараса", find("бульвар Тараса Шевченка").first())
        assertEquals(listOf("бул. Бикова Леоніда"), find("Леоніда Бикова"))
        assertEquals("просп. Оболонський", find("проспект Оболонський").first())
        assertEquals("просп. Оболонський", find("пр. Оболонський").first())
        assertTrue(find("Шевченко").contains("вул. Шевченка"))
        assertEquals(listOf("пров. Мар’яненка Івана"), find("Мар'яненка"))
        assertEquals(listOf("бул. Бикова Леоніда"), find("Быкова"))
        assertEquals(listOf("бул. Бикова Леоніда"), find("бул. Бикова")) // як і раніше
        assertTrue(find("Крещатик").contains("вул. Хрещатик"))
        assertTrue(find("Украинки").first().contains("Українки"))
        assertEquals("просп. Степана Бандери", find("проспект Бандери").first())
        assertTrue(StreetSearch.candidates("Хр").isEmpty()) // закоротко
        assertTrue(StreetSearch.candidates("вул.").isEmpty())
        // однослівний запит, знайдено одразу — лише один запит до Yasno
        queries.clear(); find("Хрещатик"); assertEquals(1, queries.size)
    }

    /** Імітація будинків Yasno: підрядок, природний порядок, не більше 20. */
    private val bigStreet = (1..150).flatMap { n -> listOf("$n") + (if (n % 7 == 0) listOf("${n}А", "$n/2") else emptyList()) }
        .mapIndexed { i, n -> Yasno.Item(i, n) }
    private var houseCalls = 0
    private fun fakeHouses(q: String): List<Yasno.Item> {
        houseCalls++
        return bigStreet.filter { it.name.contains(q) }.sortedWith(HouseSearch.natural).take(HouseSearch.CAP)
    }

    @Test
    fun housesBeyondYasnoLimit() {
        val all = HouseSearch.all(::fakeHouses)
        assertTrue("collected ${all.size}", all.size > 100) // замість 20
        assertEquals("1", all.first().name)
        // будинок, якого немає серед зібраних, знаходиться окремим запитом
        val partial = all.filter { it.name != "147" }
        assertEquals("147", HouseSearch.search("147", partial, ::fakeHouses).first().name)
        // точний номер першим, далі 21А/21/2, але не 210
        val r = HouseSearch.search("21", all, ::fakeHouses).map { it.name }
        assertEquals(listOf("21", "21А", "21/2"), r.take(3))
        assertTrue("121" in r && r.indexOf("121") > 2)
        // коротка вулиця — один запит
        houseCalls = 0
        HouseSearch.all { q -> fakeHouses(q).take(12).also { } }
        assertEquals(1, houseCalls)
        // латинська «A» замість кириличної
        assertEquals("21А", HouseSearch.rank("21A", all).first().name)
    }

    @Test
    fun normalize() {
        assertEquals("1.1", Parser.normalizeGroup("1,1"))
        assertEquals("svitlobot_bukova4", Parser.normalizeChannel("https://t.me/svitlobot_bukova4"))
        assertEquals("svitlobot_bukova4", Parser.normalizeChannel("@svitlobot_bukova4"))
    }

    @Test
    fun channelAutoHint() {
        fun h(t: String, d: String = "") = ChannelAuto.hint(t, d)
        h("СвітлоБот ⚡ Бикова 4").let { assertEquals("Бикова", it.street); assertEquals("4", it.house); assertNull(it.group) }
        h("СвітлоБот ⚡ ЛУ / Соборна - Черга 4.1").let { assertNull(it.street); assertEquals("4.1", it.group) }
        h("Світлобот Харківське шосе 19а").let { assertEquals("Харківське шосе", it.street); assertEquals("19а", it.house) }
        h("СвітлоБот вул. Драгоманова, 2/1 | група 3.2").let { assertEquals("вул. Драгоманова", it.street); assertEquals("2/1", it.house); assertEquals("3.2", it.group) }
        h("SvitloBot ЖК Сонячний", "Світлобот ЖК Сонячний, черга 2.2").let { assertNull(it.house); assertEquals("2.2", it.group) }
        h("Світло на Лесі Українки 12 (5.1 група)").let { assertEquals("Лесі Українки", it.street); assertEquals("12", it.house); assertEquals("5.1", it.group) }
        assertNull(h("СвітлоБот ⚡ Новобудова").house)
    }

    @Test
    fun channelAutoDetect() {
        var groupCalls = 0
        val api = ChannelAuto.KyivApi(
            streets = { q -> if ("бикова".startsWith(q.lowercase().take(4))) listOf(Yasno.Item(7, "бул. Бикова Леоніда")) else emptyList() },
            houses = { s, q -> if (s == 7) listOf(Yasno.Item(40, "4"), Yasno.Item(41, "4А"), Yasno.Item(42, "40")).filter { it.name.startsWith(q) } else emptyList() },
            group = { _, h -> groupCalls++; if (h == 40) "1.1" else "9.9" },
        )
        val html = res("tg.html")
        val f = ChannelAuto.detect(html, Parser.parseTelegram(html), null, api)!!
        assertEquals("бул. Бикова Леоніда, 4", f.address)
        assertEquals("1.1", f.group)
        assertEquals(RegionDef.KYIV, f.region)
        assertTrue(f.fromYasno)
        assertEquals(1, groupCalls)

        // інша область профілю — Yasno Києва не питаємо, лише текст/пости
        val noKyiv = ChannelAuto.detect(html, Parser.parseTelegram(html), RegionDef.LVIV, api)
        assertNull(noKyiv?.address)
        assertEquals(1, groupCalls)

        // канал групи: черга з назви, без адреси
        val g = res("tg_group.html")
        val fg = ChannelAuto.detect(g, Parser.parseTelegram(g), null, api)!!
        assertEquals("4.1", fg.group)
        assertNull(fg.address)
        assertFalse(fg.fromYasno)

        // дві вулиці з таким будинком — не вгадуємо
        val twin = ChannelAuto.KyivApi(
            streets = { listOf(Yasno.Item(1, "вул. Бикова"), Yasno.Item(2, "пров. Бикова")) },
            houses = { _, _ -> listOf(Yasno.Item(5, "4")) },
            group = { _, _ -> "2.1" },
        )
        assertNull(ChannelAuto.lookupKyiv("Бикова", "4", twin))
    }

    /** 30.12.2026: у київському каналі лежала переслана новина ДТЕК — і нова установка вирішила, що будинок в області. */
    @Test
    fun newsAboutBothDoesNotMakeKyivARegion() {
        val news = "‼️ Київ та Київська область: за командою Укренерго тривають екстрені відключення. Г"
        assertNull(RegionDef.guess(news))
        assertNull(RegionDef.guess("У Києві та на Київщині скасовано екстрені"))
        assertNull(RegionDef.guess("Київська область і м. Київ: графіки не діють"))
        assertEquals(RegionDef.KYIV, RegionDef.guess("$news\n🚨 м. Київ, бул. Бикова Леоніда, 4 · черга 1.1 · Екстрені\nКиївська область: графіки діють"))
        assertEquals(RegionDef.KYIV_REGION, RegionDef.guess("$news\nКиївська обл., м. Бровари · черга 2.1"))
        assertEquals(RegionDef.KYIV_REGION, RegionDef.guess("$news\nГрафіки на Київщині"))
        assertEquals("29.1", ChannelAuto.groupIn("Теремки-1 (гр. 29.1: пр. Ак. Глушкова 13-61)"))
        assertEquals(RegionDef.KYIV, RegionDef.ofGroup("29.1"))
        assertNull(RegionDef.ofGroup("6.2"))
        assertNull(RegionDef.ofGroup("1001.1"))

        val api = ChannelAuto.KyivApi(
            streets = { q -> if ("бикова".startsWith(q.lowercase().take(4))) listOf(Yasno.Item(7, "бул. Бикова Леоніда")) else emptyList() },
            houses = { _, q -> listOf(Yasno.Item(40, "4")).filter { it.name == q } },
            group = { _, _ -> "1.1" },
        )
        val html = """<meta property="og:title" content="СвітлоБот ⚡ Бикова 4">"""
        fun posts(vararg t: String) = t.mapIndexed { i, s -> Parser.TgMsg(ZonedDateTime.now(KYIV).plusMinutes(i.toLong()), s) }
        val now = posts(news, "🗓️Графік відключень, 1.1 група\n0:00 - 5:00")
        ChannelAuto.detect(html, now, null, api)!!.let { assertEquals(RegionDef.KYIV, it.region); assertEquals("бул. Бикова Леоніда, 4", it.address) }
        // хто вже встиг отримати «Київську область» — виправляємо, але справжню область не чіпаємо
        assertEquals("бул. Бикова Леоніда, 4", ChannelAuto.kyivNotRegion(html, now, "1.1", api)!!.address)
        assertNull(ChannelAuto.kyivNotRegion(html, now, "2.1", api))
        assertNull(ChannelAuto.kyivNotRegion(html, now, "1.1", null))
        assertNull(ChannelAuto.kyivNotRegion(html, now + posts("Київська обл., м. Бровари, вул. Бикова, 4 · черга 1.1 · Екстрені"), "1.1", api))
        assertEquals(RegionDef.KYIV, ChannelAuto.kyivNotRegion("", now, "29.1", null)!!.region)
    }

    @Test
    fun barRunsAreSolidAndSplitAtNow() {
        val day = DaySchedule(java.time.LocalDate.of(2026, 12, 22), listOf(Range(180, 390), Range(720, 1110)), "ScheduleApplies", "yasno")
        val r = Widgets.runs(day, 300)
        assertEquals(listOf(0 to 180, 180 to 300, 300 to 390, 390 to 720, 720 to 1110, 1110 to 1440), r.map { it.from to it.to })
        assertEquals(listOf(true, true, false, false, false, false), r.map { it.past })
        assertEquals(listOf(1, 2, 2, 1, 2, 1), r.map { it.state })
        // графіка немає — одна нейтральна смуга, без «минулого»
        assertEquals(listOf(Widgets.Run(0, 1440, 0, false)), Widgets.runs(null, 300))
    }

    @Test
    fun weekBarsFillLargeWidget() {
        assertEquals(Widgets.WEEK_H, Widgets.weekHeight(0, 0))
        assertTrue(Widgets.weekHeight(348, 390) > 400)
        assertEquals(200, Widgets.weekHeight(348, 250))
        assertEquals(620, Widgets.weekHeight(300, 900))
    }

    @Test
    fun ringGrowsOnlyWhenThereIsRoom() {
        assertEquals(Widgets.RING_DP, Widgets.ringDp(0, 0))
        assertEquals(110, Widgets.ringDp(320, 150))
        assertEquals(138, Widgets.ringDp(401, 212)) // Samsung A24
        assertEquals(114, Widgets.ringDp(330, 212)) // вузький: спершу місце для тексту
        assertEquals(150, Widgets.ringDp(700, 400))
    }

    @Test
    fun offHoursForPeople() {
        val d = java.time.LocalDate.of(2026, 12, 22)
        assertEquals("03:00–06:30, 23:00–24:00", Texts.offHours(DaySchedule(d, listOf(Range(180, 390), Range(1380, 1440)), "ScheduleApplies", "yasno")))
        assertEquals("очікуємо графік", Texts.offHours(DaySchedule(d, emptyList(), "WaitingForSchedule", "yasno")))
        assertEquals("без відключень", Texts.offHours(DaySchedule(d, emptyList(), "ScheduleApplies", "yasno")))
        assertEquals("графік ще не опубліковано", Texts.offHours(null))
    }

    @Test
    fun outagesAlreadyOverToday() {
        val now = ZonedDateTime.of(2026, 12, 30, 22, 43, 0, 0, KYIV)
        fun ui(r: List<Range>, live: Boolean) = Texts.state(
            Snapshot(if (live) true else null, null, null, DaySchedule(now.toLocalDate(), r, "ScheduleApplies", "yasno"), null, null, now, emptyList()), now, live,
        )
        val over = listOf(Range(150, 750), Range(840, 1320))
        assertEquals("Сьогодні більше без відключень", ui(over, true).next)
        assertEquals("більше без відкл.", Texts.smallNext(ui(over, true)))
        assertEquals("за графіком · до кінця доби", ui(over, false).sub)
        assertEquals("Сьогодні без відключень", ui(emptyList(), true).next)
        assertEquals("за графіком · без відключень", ui(emptyList(), false).sub)
    }

    @Test
    fun tomorrowEmergencyMeansNotPublished() {
        val today = java.time.LocalDate.of(2026, 12, 30)
        fun snap(d: java.time.LocalDate, r: List<Range>, st: String) =
            Snapshot(true, null, null, null, DaySchedule(d, r, st, "yasno"), null, null, emptyList())
        // скарга користувача: у рядку «Завтра» було «екстрені відключення»
        assertNull(Texts.tomorrow(snap(today.plusDays(1), emptyList(), "EmergencyShutdowns"), today))
        assertEquals("графік ще не опубліковано", Texts.offHours(Texts.tomorrow(snap(today.plusDays(1), emptyList(), "EmergencyShutdowns"), today)))
        assertEquals("очікуємо графік", Texts.offHours(Texts.tomorrow(snap(today.plusDays(1), emptyList(), "WaitingForSchedule"), today)))
        // якщо години вже є — показуємо їх, хоч би який був статус
        assertEquals("03:00–06:30", Texts.offHours(Texts.tomorrow(snap(today.plusDays(1), listOf(Range(180, 390)), "EmergencyShutdowns"), today)))
        assertNull(Texts.tomorrow(snap(today, listOf(Range(180, 390)), "ScheduleApplies"), today)) // вчорашній знімок
    }

    @Test
    fun smallWidgetTextsAreShort() {
        fun ui(next: String, off: Boolean = false) = UiState(Kind.ON, true, "Світло є", "", next, false, "", off)
        assertEquals("відкл. о 07:30", Texts.smallNext(ui("Відключення: 07:30–15:30")))
        assertEquals("завтра о 04:00", Texts.smallNext(ui("Відключення: завтра 04:00–08:00")))
        assertEquals("світло о 15:30", Texts.smallNext(ui("За графіком увімкнуть о 15:30")))
        assertEquals("світло о 15:30", Texts.smallNext(ui("Увімкнуть о 15:30")))
        assertEquals("поза графіком", Texts.smallNext(ui("Хоча за графіком немає до 12:52", off = true)))
        assertEquals("без відключень", Texts.smallNext(ui("Сьогодні без відключень")))
        assertEquals("Ще 2 відкл. · 7,5 год", Texts.chipShort("Ще сьогодні: 2 відкл. · 7,5 год"))
    }
}
