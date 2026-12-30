// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

/**
 * Будинки з Yasno. Yasno віддає не більше 20 будинків на запит і шукає за підрядком номера,
 * тож повний список збираємо кількома запитами («» і цифри 1–9), а введений номер ще й питаємо окремо.
 */
object HouseSearch {
    const val CAP = 20

    private val numRe = Regex("""^\D*(\d+)""")

    /** Природний порядок: 2 < 2А < 10 < 10/2 < 21. */
    val natural: Comparator<Yasno.Item> = compareBy<Yasno.Item>(
        { numRe.find(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE },
        { it.name.length },
        { it.name.lowercase() },
    )

    private fun norm(s: String) = s.lowercase().replace(" ", "").replace('a', 'а').replace('b', 'б')

    /** Точний збіг → починається з введеного → містить, кожна група в природному порядку. */
    fun rank(q: String, items: Collection<Yasno.Item>): List<Yasno.Item> {
        val t = norm(q)
        val uniq = items.distinctBy { it.id }
        if (t.isEmpty()) return uniq.sortedWith(natural)
        fun group(it: Yasno.Item): Int {
            val n = norm(it.name)
            return when {
                n == t -> 0
                n.startsWith(t) && (n.length == t.length || !n[t.length].isDigit()) -> 1 // «21» → 21А, 21/2, але не 210
                n.startsWith(t) -> 2
                n.contains(t) -> 3
                else -> 4
            }
        }
        return uniq.filter { group(it) < 4 }.sortedWith(compareBy<Yasno.Item> { group(it) }.then(natural))
    }

    /** Повний список будинків вулиці (скільки вдасться зібрати). fetch(query) — запит до Yasno. */
    fun all(fetch: (String) -> List<Yasno.Item>): List<Yasno.Item> {
        val first = fetch("")
        if (first.size < CAP) return first.sortedWith(natural) // менше за ліміт — це вже всі
        val map = LinkedHashMap<Int, Yasno.Item>()
        first.forEach { map[it.id] = it }
        for (d in 1..9) runCatching { fetch(d.toString()) }.getOrNull()?.forEach { map.putIfAbsent(it.id, it) }
        return map.values.sortedWith(natural)
    }

    /** Пошук під час набору: локальний фільтр повного списку + окремий запит саме цього номера. */
    fun search(q: String, known: List<Yasno.Item>, fetch: (String) -> List<Yasno.Item>): List<Yasno.Item> {
        val t = q.trim()
        if (t.isEmpty()) return known
        val extra = runCatching { fetch(t) }.getOrDefault(emptyList())
        return rank(t, known + extra)
    }
}
