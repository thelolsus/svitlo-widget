// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

/**
 * Розумний пошук вулиці/міста поверх Yasno.
 *
 * Yasno шукає точний шматок своєї назви («бул. Шевченка Тараса»), тому без допомоги не знаходить:
 * «Тараса Шевченка» (інший порядок слів), «проспект Оболонський» (зайве слово), «Шевченко» (інше закінчення),
 * «Мар'яненка» (інший апостроф), «Быкова» (російською). Тут ми готуємо кілька коротких запитів і самі
 * сортуємо результати: першими — ті, де є всі введені слова.
 */
object StreetSearch {
    private val typeWords = setOf(
        "вул", "вулиця", "вулица", "улица", "ул", "просп", "проспект", "пр", "пр-т", "прт", "бул", "бульв", "бульвар",
        "пров", "провулок", "переулок", "пер", "пл", "площа", "площадь", "наб", "набережна", "набережная",
        "шосе", "шоссе", "узвіз", "спуск", "туп", "тупик", "майдан", "алея", "аллея", "проїзд", "проезд",
        "м", "місто", "город", "с", "село", "смт", "селище", "посёлок",
    )

    /** Тип вулиці з запиту → як він пишеться в назвах Yasno (щоб підняти правильний тип вгору). */
    private val typeHints = mapOf(
        "просп" to "просп", "проспект" to "просп", "пр" to "просп", "пр-т" to "просп", "прт" to "просп",
        "бул" to "бул", "бульв" to "бул", "бульвар" to "бул",
        "пров" to "пров", "провулок" to "пров", "переулок" to "пров", "пер" to "пров",
        "вул" to "вул", "вулиця" to "вул", "улица" to "вул", "ул" to "вул",
        "пл" to "пл", "площа" to "пл", "площадь" to "пл",
    )

    fun normalize(s: String): String = s.lowercase()
        .replace('\'', '’').replace('ʼ', '’').replace('`', '’').replace('´', '’')
        .replace('ы', 'и').replace('э', 'е').replace('ё', 'е').replace('ъ', '’')

    private fun tokens(q: String) = normalize(q).split(Regex("[\\s,.()]+")).filter { it.isNotBlank() }

    /** Значущі слова запиту без «вул.», «просп.» тощо. */
    fun words(q: String): List<String> =
        tokens(q).filter { it !in typeWords && it.any { c -> c.isLetter() } }

    private fun typeHint(q: String): String? = tokens(q).firstNotNullOfOrNull { typeHints[it] }

    /** Основа слова: відрізаємо закінчення, щоб «Шевченко» знаходило «Шевченка». */
    fun stem(w: String) = when {
        w.length >= 6 -> w.dropLast(2)
        w.length >= 4 -> w.dropLast(1)
        else -> w
    }

    /** Російське «и» → українське «і» (а після голосної — «ї»): «Украин» → «Україн». */
    fun uaVariant(s: String) = s
        .replace(Regex("([аеиоуяюєії])и")) { it.groupValues[1] + "ї" }
        .replace('и', 'і')

    /** Запити до Yasno в порядку спроб. */
    fun candidates(q: String): List<String> {
        val ws = words(q).sortedByDescending { it.length }
        if (ws.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        for (w in ws.take(2)) out += stem(w)
        val main = stem(ws[0])
        out += uaVariant(main)
        if (main.length >= 5) out += main.drop(1) // «Крещатик» → «рещат» знаходить «Хрещатик»
        return out.filter { it.length >= 3 }.distinct()
    }

    /** Скільки введених слів є в назві (+ бонус за правильний тип вулиці). */
    fun score(q: String, name: String): Int {
        val n = normalize(name)
        val s = words(q).map { stem(it) }.count { w ->
            n.contains(w) || n.contains(uaVariant(w)) || (w.length >= 5 && n.contains(w.drop(1)))
        } * 2
        val hint = typeHint(q)
        return s + if (hint != null && n.contains(hint)) 1 else 0
    }

    /** Наскільки довгий початок кожного слова є в назві: «Українки» ближче до «Українки Лесі», ніж до «Українська». */
    fun depth(q: String, name: String): Int {
        val n = normalize(name)
        return words(q).sumOf { w ->
            listOf(w, uaVariant(w)).maxOf { v -> (v.length downTo 1).firstOrNull { k -> n.contains(v.take(k)) } ?: 0 }
        }
    }

    fun rank(q: String, items: List<Yasno.Item>): List<Yasno.Item> =
        items.distinctBy { it.id }.sortedWith(
            compareByDescending<Yasno.Item> { score(q, it.name) }
                .thenByDescending { depth(q, it.name) }
                .thenBy { it.name.length },
        )

    /** Шукає кількома запитами й повертає найкращі збіги. fetch — запит до Yasno. Лише з фонового потоку. */
    fun search(q: String, fetch: (String) -> List<Yasno.Item>): List<Yasno.Item> {
        val ws = words(q)
        if (ws.isEmpty()) return emptyList()
        val all = LinkedHashMap<Int, Yasno.Item>()
        var lastError: Exception? = null
        var anyOk = false
        for ((i, c) in candidates(q).withIndex()) {
            try {
                fetch(c).forEach { all.putIfAbsent(it.id, it) }
                anyOk = true
            } catch (e: Exception) {
                lastError = e
            }
            // знайшли назву з усіма словами — далі не питаємо (але слова з багатослівного запиту питаємо всі)
            val best = all.values.maxOfOrNull { score(q, it.name) / 2 } ?: 0
            if (i >= minOf(ws.size, 2) - 1 && best >= ws.size) break
        }
        if (!anyOk && lastError != null) throw lastError
        val ranked = rank(q, all.values.toList())
        val top = ranked.firstOrNull()?.let { score(q, it.name) } ?: return emptyList()
        // якщо є назви з усіма словами — показуємо лише їх; інакше все знайдене, кращі зверху
        return if (top / 2 >= ws.size) ranked.filter { score(q, it.name) / 2 >= ws.size } else ranked
    }
}
