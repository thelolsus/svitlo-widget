// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

/**
 * Звідки брати графік для регіону.
 * yasno — пошук за адресою + графік Yasno; dtek — файл з github.com/uapowerguardkit/outage-data-ua; loe — API Львівобленерго.
 */
enum class RegionDef(
    val key: String,
    val title: String,
    val yasnoRegion: Int?,
    val dtek: String?,
    val loe: Boolean,
    val lookupUrl: String?,
    val lookupName: String?,
) {
    KYIV("kyiv", "Київ", 25, "kyiv", false, "https://www.dtek-kem.com.ua/ua/shutdowns", "ДТЕК Київські електромережі"),
    DNIPRO("dnipro", "Дніпро та область", 3, "dnipro", false, "https://www.dtek-dnem.com.ua/ua/shutdowns", "ДТЕК Дніпровські електромережі"),
    KYIV_REGION("kyiv-region", "Київська область", null, "kyiv-region", false, "https://www.dtek-krem.com.ua/ua/shutdowns", "ДТЕК Київські регіональні електромережі"),
    ODESA("odesa", "Одеса та область", null, "odesa", false, "https://www.dtek-oem.com.ua/ua/shutdowns", "ДТЕК Одеські електромережі"),
    LVIV("lviv", "Львівська область", null, null, true, "https://poweron.loe.lviv.ua/", "Львівобленерго"),
    CHERNIHIV("chernihiv", "Чернігівська область", null, "chernihiv", false, "https://chernihivoblenergo.com.ua/blackouts", "Чернігівобленерго"),
    OTHER("other", "Інша область", null, null, false, null, null);

    val hasSchedule get() = yasnoRegion != null || dtek != null || loe
    val addressSearch get() = yasnoRegion != null
    /** Чий графік у файлі outage-data-ua: там є не лише ДТЕК. */
    val dtekLabel get() = if (this == CHERNIHIV) "обленерго" else "ДТЕК"

    companion object {
        fun byKey(k: String?): RegionDef? = entries.firstOrNull { it.key == k }

        private const val CITY = """(?:м(?:\.|істо|іст[аі])\s*)?Ки(?:їв|єв[аіу]|євом)(?!\p{L})"""
        private const val REGION = """(?:Київськ\p{L}+\s+обл\p{L}*\.?|Київщин\p{L}*)"""
        private const val AND = """\s*(?:,|/|\+|&|та|і|й)\s*(?:(?:на|в|у)\s+)?"""

        /** «Київ та Київська область: екстрені…», «у Києві та на Київщині» — новина для всіх: чий це будинок, не каже. */
        private val bothRe = Regex("$CITY$AND$REGION|$REGION$AND$CITY")

        /** Підпис самого СвітлоБота: «м. Київ, бул. Бикова, 4 · черга 1.1», «ДТЕК повідомляє · Київ». */
        private val ownRe = Regex("""(?:(м\. Київ|Київська обл)[^\n·]{0,120}·\s*черга)|(?:повідомляє\s*·\s*(Київ(?!\p{L})|Київськ))""")

        /** Область, прямо названа в адресі будинку. Надійно, на відміну від новин, які канал пересилає. */
        fun ofAddress(text: String): RegionDef? = ownRe.findAll(bothRe.replace(text, " ")).lastOrNull()?.let {
            if ((it.groupValues[1] + it.groupValues[2]).contains("Київськ")) KYIV_REGION else KYIV
        }

        /** Черги від 7 до 60 є лише в Києві: в областях їх 6, у ЦЕК Дніпра — від 1001. */
        fun ofGroup(group: String?): RegionDef? = KYIV.takeIf { group?.substringBefore('.')?.toIntOrNull() in 7..99 }

        /** Здогадка за текстом постів СвітлоБота («м. Київ, …»). */
        fun guess(posts: String): RegionDef? = ofAddress(posts) ?: guessNews(bothRe.replace(posts, " "))

        private fun guessNews(text: String): RegionDef? = when {
            text.contains("Чернігівобленерго") -> CHERNIHIV // «Графік відключень світла від Чернігівобленерго на сьогодні»
            Regex("""Київська\s+обл""").containsMatchIn(text) -> KYIV_REGION
            text.contains("м. Київ") -> KYIV
            // канали-групи без адреси в постах: «…у Бучанському районі», «ДТЕК скасував їх на Київщині»
            Regex("""Київщин|(Бучанськ|Броварськ|Бориспільськ|Обухівськ|Фастівськ|Вишгородськ|Білоцерківськ)\S*\s+район""")
                .containsMatchIn(text) -> KYIV_REGION
            text.contains("Дніпр") -> DNIPRO
            text.contains("Одес") -> ODESA
            text.contains("Львів") -> LVIV
            else -> null
        }
    }
}
