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
    OTHER("other", "Інша область", null, null, false, null, null);

    val hasSchedule get() = yasnoRegion != null || dtek != null || loe
    val addressSearch get() = yasnoRegion != null

    companion object {
        fun byKey(k: String?): RegionDef? = entries.firstOrNull { it.key == k }

        /** Здогадка за текстом постів СвітлоБота («м. Київ, …»). */
        fun guess(text: String): RegionDef? = when {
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
