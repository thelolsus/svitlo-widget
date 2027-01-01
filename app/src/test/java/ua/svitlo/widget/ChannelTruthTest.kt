// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Стан світла й графік мають збігатися з тим, що справді написано в каналі.
 * Сторінки зроблено зі справжніх каналів (скарга 27.12.2026), назви й адреси змінено.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChannelTruthTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val ch = "svitlobot_sadova"
    private fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, KYIV)
    private fun page(name: String) = Parser.parseTelegram(javaClass.classLoader!!.getResource(name)!!.readText())
    private fun post(id: Int, t: ZonedDateTime, text: String) = Parser.TgMsg(t, text, id)
    private fun ms(t: ZonedDateTime) = t.toInstant().toEpochMilli()

    /** Канал кількох будинків: на першій сторінці подій СвітлоБота немає, остання — 18.12 11:58 «з'явилося». */
    private val first = page("tg_many_houses.html")
    private var asked = 0
    private val older: (Int) -> List<Parser.TgMsg>? = { asked++; page("tg_many_houses_old.html") }

    private fun prefs() = Prefs(ctx).also { it.channel = ch }

    @Test
    fun historyDoesNotSurviveChannelChange() {
        val p = Prefs(ctx)
        p.channel = "svitlobot_other"
        p.addEvents(listOf(Repo.evtNow(false, at(27, 0))), ms(at(27, 15)))
        p.channel = "svitlobot_other" // той самий — історія лишається
        assertEquals(1, p.events.size)
        p.channel = ch
        assertEquals(emptyList<PowerEvt>(), p.events)
    }

    /** «останній пост про світло 00:00 — бот каналу, схоже, не працює», хоча світло є з 18.12. */
    @Test
    fun foreignEventIsReplacedByTheRealOne() {
        assertNull("на сторінці лише чужі будинки «Світло ➕/➖»", Parser.lastPowerEvent(first))
        val p = prefs()
        val now = at(27, 20, 49)
        p.addEvents(listOf(Repo.evtNow(false, at(27, 0))), ms(now))
        val ev = Repo.lastEvent(p, ch, first, null, now, older)!!
        assertEquals(true, ev.on)
        assertEquals(at(18, 11, 58), ev.at)
        assertTrue("чужа подія зникла з історії", p.events.none { it.at == ms(at(27, 0)) })
        // звірили один раз — далі канал не гортаємо
        assertEquals(1, asked)
        assertEquals(at(18, 11, 58), Repo.lastEvent(p, ch, first, null, now.plusMinutes(5), older)!!.at)
        assertEquals(1, asked)
        // «світло є» не застаріває, скільки б відключень не минуло за графіком — перевіряється лише «немає»
        assertEquals(true, ev.on)
    }

    /** Скарга 01.01.2027: світла немає з 30.12 22:31, бот мовчить, бо нічого не змінилось, — а ми перейшли на графік. */
    @Test
    fun longOutageStaysFromChannel() {
        val p = prefs()
        val off = at(30, 22, 31)
        val msgs = listOf(post(10, at(30, 16, 31), "🟢 16:30 Світло з'явилося"), post(11, at(30, 22, 32), "🔴 22:31 Світло зникло"))
        val day = listOf(Range(0, 210), Range(390, 750), Range(990, 1350))
        val scheds = listOf(30, 31).associate { LocalDate.of(2026, 12, it) to day } + (LocalDate.of(2027, 1, 1) to day)
        fun doubt(now: ZonedDateTime, m: List<Parser.TgMsg>?) = Repo.channelDoubt(p, ch, off, m, null, now, scheds)
        val now = at(31, 10, 2).plusDays(1)
        assertNull("канал відкрився й каже «немає»", doubt(now, msgs))
        // канал саме зараз не відкрився, але чверть години тому ми його бачили — теж віримо
        p.setMark("tgSeen", "$ch|${ms(now.minusMinutes(15))}")
        assertNull(doubt(now, null))
        // не відкривається давно — світло могло й з'явитися, а ми не знаємо
        p.setMark("tgSeen", "$ch|${ms(at(31, 0, 5))}")
        assertEquals("Канал: не бачу новин про світло з 31.12 00:05. Показую за графіком.", doubt(now, null))
        // чужа позначка від іншого каналу не рахується
        p.setMark("tgSeen", "svitlobot_other|${ms(now)}")
        assertTrue(doubt(now, null)!!.contains("з 30.12 22:31"))
        // три доби цілковитої тиші — бот таки не працює; але якщо він публікує графіки — живий
        val later = off.plusDays(3).plusHours(1)
        assertTrue(doubt(later, msgs)!!.contains("схоже, не працює"))
        assertNull(doubt(later, msgs + post(12, later.minusHours(5), "🗓 Графік відключень на сьогодні, група 1.1\n00:00 - 03:30")))
    }

    @Test
    fun networkFailureDoesNotEraseWhatWeKnow() {
        val p = prefs()
        val now = at(27, 20, 49)
        p.addEvents(listOf(Repo.evtNow(false, at(27, 0))), ms(now))
        assertEquals(at(27, 0), Repo.lastEvent(p, ch, first, null, now) { null }!!.at)
        assertEquals("щойно мережа з'явилась — звіряємо", at(18, 11, 58), Repo.lastEvent(p, ch, first, null, now, older)!!.at)
    }

    /** Адмін видалив помилковий пост «Світло зникло»: за 10 хв повертаємось до того, що в каналі. */
    @Test
    fun deletedPostIsForgotten() {
        val p = prefs()
        val on = post(11, at(27, 9, 5), "🟢 09:02 Світло з'явилося")
        val msgs = listOf(post(10, at(27, 8, 0), "новина"), on, post(13, at(27, 12, 30), "ще новина"))
        val snap = Snapshot.EMPTY.copy(powerOn = false, since = at(27, 12, 0))
        p.addEvents(listOf(Repo.evtNow(true, at(27, 9, 2)), Repo.evtNow(false, at(27, 12, 0))), ms(at(27, 13)))
        // пост щойно прийшов сповіщенням, на t.me/s його ще може не бути — віримо
        assertEquals(false, Repo.lastEvent(p, ch, msgs, snap, at(27, 12, 32), older)!!.on)
        assertEquals(false, Repo.lastEvent(p, ch, msgs, snap, at(27, 12, 40), older)!!.on)
        val ev = Repo.lastEvent(p, ch, msgs, snap, at(27, 12, 43), older)!!
        assertEquals(true, ev.on)
        assertEquals(at(27, 9, 2), ev.at)
        assertEquals(listOf(PowerEvt(ms(at(27, 9, 2)), true)), p.events)
        assertEquals("гортати канал не довелося", 0, asked)
    }

    /** Видалений пост був єдиним, що ми знали, а канал уже колись гортали: треба перечитати ще раз. */
    @Test
    fun deletedOnlyEventMakesUsReadChannelAgain() {
        val p = prefs()
        p.setMark("evScan", ch)
        p.addEvents(listOf(Repo.evtNow(false, at(27, 12))), ms(at(27, 20)))
        assertEquals(false, Repo.lastEvent(p, ch, first, null, at(27, 20, 30), older)!!.on)
        assertNull("мережі немає — показуємо за графіком", Repo.lastEvent(p, ch, first, null, at(27, 20, 45)) { null })
        assertEquals(at(18, 11, 58), Repo.lastEvent(p, ch, first, null, at(27, 20, 50), older)!!.at)
    }

    /** t.me інколи віддає стару сторінку. Подію в каналі вже бачили — знову чекаємо, а не забуваємо одразу. */
    @Test
    fun stalePageDoesNotDropSeenEvent() {
        val p = prefs()
        val stale = listOf(post(10, at(27, 8), "новина"), post(11, at(27, 9, 3), "🟢 09:02 Світло з'явилося"))
        val full = stale + post(12, at(27, 12, 1), "🔴 12:00 Світло зникло")
        p.addEvents(listOf(Repo.evtNow(true, at(27, 9, 2)), Repo.evtNow(false, at(27, 12))), ms(at(27, 12, 1)))
        fun shown(m: List<Parser.TgMsg>, h: Int, min: Int) = Repo.lastEvent(p, ch, m, null, at(27, h, min), older)!!.at
        assertEquals("пост ще не з'явився на t.me", at(27, 12), shown(stale, 12, 1))
        assertEquals(at(27, 12), shown(full, 12, 5))
        assertEquals("стара сторінка", at(27, 12), shown(stale, 12, 40))
        assertEquals(at(27, 12), shown(full, 12, 45))
        assertEquals(at(27, 12), shown(stale, 13, 0))
        assertEquals("немає й далі — пост видалили", at(27, 9, 2), shown(stale, 13, 11))
    }

    /** Нова подія зі сторінки перемагає одразу, без очікувань. */
    @Test
    fun freshEventFromPageWins() {
        val p = prefs()
        val msgs = listOf(post(10, at(27, 8), "новина"), post(11, at(27, 12, 5), "🔴 12:01 Світло зникло"))
        val ev = Repo.lastEvent(p, ch, msgs, Snapshot.EMPTY.copy(powerOn = true, since = at(27, 9)), at(27, 12, 6), older)!!
        assertEquals(false, ev.on)
        assertEquals(at(27, 12, 1), ev.at)
    }

    /** Старий пост, пересланий ще раз після новішого, стану не міняє; «зникло» й «з'явилося» в одну хвилину — вірний пізніший. */
    @Test
    fun repostedOldEventDoesNotWin() {
        val off = post(302, at(17, 21, 17), "🔴 21:14 Світло зникло")
        val again = post(306, at(17, 22, 50), "🟢 17:17 Світло з'явилося")
        assertEquals(false, Parser.lastPowerEvent(listOf(off, again))!!.on)
        val a = post(427, at(21, 16, 0), "🔴 16:00 Світло зникло")
        val b = post(428, at(21, 16, 0), "🟢 16:00 Світло з'явилося")
        assertEquals(true, Parser.lastPowerEvent(listOf(a, b))!!.on)
    }

    /** У сповіщенні Telegram разом з новим постом лежать і давні непрочитані — у кожного свій час. */
    @Test
    fun oldUnreadMessageKeepsItsDate() {
        val old = "🔴 00:00 Світло зникло"
        val new = "🔴 16:16 Світло ➖ Садова 13-35"
        val n = Parser.TgNotif("СвітлоБот", listOf(old, new), mapOf(old to ms(at(20, 0, 3)), new to ms(at(27, 16, 25))))
        assertEquals(at(20, 0), Parser.notifEvent(n, n.texts, at(27, 16, 25))!!.at)
    }

    // Telegram показує канал двома сповіщеннями: окреме (кожен пост зі своїм часом) і зведене (рядки без часу, новіші вгорі)
    private val title = "СвітлоБот ⚡ Садова"
    private fun base(t: String) = NotificationCompat.Builder(ctx, "tg").setSmallIcon(android.R.drawable.ic_menu_info_details).setContentTitle(t)
    private fun chat(vararg m: Pair<ZonedDateTime, String>): Notification {
        val who = Person.Builder().setName(title).build()
        val st = NotificationCompat.MessagingStyle(who).setConversationTitle(title).setGroupConversation(true)
        m.forEach { st.addMessage(it.second, ms(it.first), who) }
        return base(title).setStyle(st).build()
    }
    private fun summary(head: String, vararg lines: String): Notification {
        val st = NotificationCompat.InboxStyle()
        lines.forEach { st.addLine(it) }
        return base(head).setContentText("${lines.size} нових повідомлень").setStyle(st).setGroup("m").setGroupSummary(true).build()
    }
    private fun seen(n: Notification, now: ZonedDateTime): Parser.PowerEvent? {
        val t = TgNotifyService.extract(n)
        return Parser.notifEvent(t, Parser.matchNotification(t, title)!!, now)
    }

    /** Давнє непрочитане «00:00 Світло зникло» не стає сьогоднішнім з кожним новим постом каналу. */
    @Test
    fun oldUnreadLineIsNotTodaysEvent() {
        val old = "🔴 00:00 Світло зникло"
        val news = "🔴 16:16 Світло ➖ Садова 13-35"
        assertEquals("окреме сповіщення: час посту відомий", at(20, 0), seen(chat(at(20, 0, 3) to old, at(27, 16, 25) to news), at(27, 16, 25))!!.at)
        assertNull("зведене: часу немає", seen(summary(title, "$title: $news", "$title: $old"), at(27, 16, 25)))
        assertNull("зведене з кількох чатів", seen(summary("Telegram", "Мама: привіт", "$title: $news", "$title: $old"), at(27, 16, 25)))
    }

    /** Щойно написане беремо одразу з будь-якого сповіщення — віджет реагує миттєво, як і раніше. */
    @Test
    fun freshLineIsTakenAtOnce() {
        val old = "🔴 00:00 Світло зникло"
        val off = "🔴 16:20 Світло зникло"
        val on = "🟢 16:20 Світло з'явилося"
        assertEquals(at(27, 16, 20), seen(chat(at(27, 16, 21) to off), at(27, 16, 21))!!.at)
        assertEquals(at(27, 16, 20), seen(summary(title, "$title: $off", "$title: $old"), at(27, 16, 21))!!.at)
        assertEquals(at(27, 16, 20), seen(summary("Telegram", "Мама: привіт", "$title: $off"), at(27, 16, 21))!!.at)
        assertEquals("одне повідомлення на старому Android", at(27, 16, 20), seen(base(title).setContentText(off).build(), at(27, 16, 21))!!.at)
        assertEquals("за хвилину світло повернулося: новіший рядок угорі", true, seen(summary(title, "$title: $on", "$title: $off"), at(27, 16, 22))!!.on)
        assertEquals("те саме в окремому: новіший унизу", true, seen(chat(at(27, 16, 21) to off, at(27, 16, 22) to on), at(27, 16, 22))!!.on)
        assertEquals("подія перед північчю", at(26, 23, 58), seen(summary(title, "$title: 🔴 23:58 Світло зникло"), at(27, 0, 1))!!.at)
    }

    // ---------- Чернігів, група 5.1

    @Test
    fun noOutagesPostIsASchedule() {
        val msgs = page("tg_two_groups.html")
        val days = Parser.tgSchedules(msgs, "5.1")
        val today = days[LocalDate.of(2026, 12, 27)]!!
        assertEquals("чужий графік 29.1 з того ж каналу не беремо", emptyList<Range>(), today.ranges)
        assertEquals("ScheduleApplies", today.status)
        assertEquals(listOf(Range(600, 810)), days[LocalDate.of(2026, 12, 28)]!!.ranges)
        // той самий канал для групи 29.1
        assertEquals(listOf(Range(30, 420), Range(570, 1080), Range(1260, 1440)), Parser.tgSchedules(msgs, "29.1")[LocalDate.of(2026, 12, 27)]!!.ranges)
        val other = post(1, at(25, 15), "🏷 Графік відключень світла від Чернігівобленерго на сьогодні,\n25.12.2026 (П'ятниця), група 5.1:\n\n✅ Відключень не прогнозується\n\n0 год 0 хв — сумарний час без світла за цей день")
        assertEquals("ScheduleApplies", Parser.tgSchedules(listOf(other), "5.1")[LocalDate.of(2026, 12, 25)]!!.status)
        // порожній незрозумілий пост — не «без відключень»
        assertNull(Parser.tgSchedules(listOf(post(1, at(25, 15), "Графік відключень, 5.1 група\nскоро буде")), "5.1")[LocalDate.of(2026, 12, 25)]!!.status)
    }

    /** Відкидаємо лише те, що точно чуже. */
    @Test
    fun scheduleGroupIsMatchedCarefully() {
        val day = LocalDate.of(2026, 12, 27)
        fun of(text: String, group: String) = Parser.tgSchedules(listOf(post(1, at(27, 8), text)), group)[day]
        val one = "Графік відключень на сьогодні, група 5.1, 27.12.2026:\n10:00 - 13:30"
        assertEquals(listOf(Range(600, 810)), of(one, "5.1")!!.ranges)
        assertEquals("підчергу не вказали", listOf(Range(600, 810)), of(one, "5")!!.ranges)
        assertEquals("група не вибрана", listOf(Range(600, 810)), of(one, "")!!.ranges)
        assertNull(of(one, "5.2"))
        assertNull("27.12 — це дата, а не група 27.1", of(one, "27.1"))
        val many = "🗓️Графік відключень, черги 1.1, 1.2 та 2.1\n7:30 - 15:30"
        for (g in listOf("1.1", "1.2", "2.1")) assertEquals(g, listOf(Range(450, 930)), of(many, g)!!.ranges)
        assertNull(of(many, "3.1"))
        assertEquals(listOf(Range(450, 930)), of("🗓️Графік відключень, 1.1 група\n7:30 - 15:30", "1.1")!!.ranges)
        assertEquals("без номера групи — беремо", listOf(Range(450, 930)), of("Графік відключень на сьогодні\n7:30 - 15:30", "4.2")!!.ranges)
        assertNull("«графік немає» — не «без відключень»", of("Графік відключень немає, чекаємо на оновлення", "1.1")!!.status)
        assertEquals("ScheduleApplies", of("Графік відключень на сьогодні, 1.1 група\nСьогодні без відключень", "1.1")!!.status)
    }

    @Test
    fun chernihivRegion() {
        assertEquals(RegionDef.CHERNIHIV, RegionDef.guess(page("tg_two_groups.html").joinToString("\n") { it.text }))
        assertEquals(RegionDef.KYIV, RegionDef.guess(first.joinToString("\n") { it.text }))
        val json = javaClass.classLoader!!.getResource("dtek_chernihiv.json")!!.readText()
        val day = LocalDate.of(2026, 12, 27)
        fun of(g: String) = Parser.parseDtek(json, g).days.single { it.date == day }
        assertEquals(emptyList<Range>(), of("5.1").ranges)
        assertEquals("ScheduleApplies", of("5.1").status)
        assertEquals(listOf(Range(960, 1080)), of("3.1").ranges)
        val snap = Snapshot.EMPTY.copy(powerOn = true, since = at(23, 19, 1), today = of("5.1"), checked = listOf("обленерго"), fetchedAt = at(27, 14, 55))
        val ui = Texts.state(snap, at(27, 14, 55), true)
        assertEquals("Сьогодні без відключень", ui.next)
        assertTrue(Texts.sourcesText(snap, at(27, 15))!!.startsWith("✓ Графік обленерго"))
        assertEquals("Графік обленерго: сайт довго не відповідає: повільний інтернет або сайт перевантажений.", Texts.explainError("обленерго: timeout"))
    }
}
