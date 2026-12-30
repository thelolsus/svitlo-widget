// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import org.junit.Assume.assumeTrue
import org.junit.Test

/** Перевірка на справжньому Yasno (Київ). Запускається лише з LIVE=1, щоб звичайні тести не ходили в мережу. */
class StreetSearchLiveTest {
    @Test
    fun liveKyiv() {
        assumeTrue(System.getenv("LIVE") == "1")
        val cases = listOf(
            "Тараса Шевченка", "Леоніда Бикова", "проспект Оболонський", "Шевченко", "Мар'яненка", "Быкова",
            "Крещатик", "Украинки", "проспект Бандери", "Лесі Українки", "вул. Хрещатик", "Хрещатик", "Героїв Дніпра",
            "Перемоги", "Берестейський", "Голосіївський проспект", "Петра Григоренка", "Григоренка", "Сєченова",
        )
        val sb = StringBuilder()
        for (q in cases) {
            val r = StreetSearch.search(q) { c -> Yasno.streets(25, 902, null, c) }
            sb.append(String.format("%-24s -> %2d  %s%n", q, r.size, r.take(3).joinToString(" | ") { it.name }))
        }
        // будинки: просп. Оболонський (1213), вул. Хрещатик (907) — більше за ліміт Yasno у 20
        for ((name, id) in listOf("просп. Оболонський" to 1213, "вул. Хрещатик" to 907, "бул. Бикова Леоніда" to 1342)) {
            val fetch = { q: String -> Yasno.houses(25, 902, null, id, q) }
            val all = HouseSearch.all(fetch)
            val f21 = HouseSearch.search("21", all, fetch).take(4).joinToString(", ") { it.name }
            sb.append(String.format("%-20s houses: %3d (було б %d)  «21» → %s%n", name, all.size, fetch("").size, f21))
        }
        java.io.File("build/street-live.txt").writeText(sb.toString())
    }

    /** Канал → адреса і група: справжній t.me і Yasno. */
    @Test
    fun liveChannelAuto() {
        assumeTrue(System.getenv("LIVE") == "1")
        val sb = StringBuilder()
        for (ch in listOf("svitlobot_bukova4", "svitlobot_group2pk")) {
            val html = Net.get("https://t.me/s/$ch")
            val title = Parser.channelTitle(html) ?: ""
            val h = ChannelAuto.hint(title, ChannelAuto.description(html))
            val f = ChannelAuto.detect(html, Parser.parseTelegram(html), null, ChannelAuto.KyivApi.live)
            sb.append("$ch | $title | hint=$h | found=$f\n")
        }
        java.io.File("build/channel-live.txt").writeText(sb.toString())
    }
}
