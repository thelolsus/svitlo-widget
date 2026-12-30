// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

/**
 * Автозаповнення з каналу СвітлоБота: адміни зазвичай пишуть адресу і чергу в назві/описі каналу
 * («СвітлоБот ⚡ Бикова 4», «ЛУ / Соборна - Черга 4.1»). Для Києва адресу ще й шукаємо в Yasno —
 * тоді і назва вулиці, і група точні. Не знайшли — група з опису або з постів.
 */
object ChannelAuto {
    data class Hint(val group: String?, val street: String?, val house: String?, val region: RegionDef?)
    data class Found(val group: String?, val address: String?, val region: RegionDef?, val fromYasno: Boolean)

    /** Запити до Yasno (Київ: регіон 25, DSO 902, без міста). */
    class KyivApi(
        val streets: (String) -> List<Yasno.Item>,
        val houses: (street: Int, q: String) -> List<Yasno.Item>,
        val group: (street: Int, house: Int) -> String,
    ) {
        companion object {
            val live = KyivApi(
                { q -> Yasno.streets(25, 902, null, q) },
                { s, q -> Yasno.houses(25, 902, null, s, q) },
                { s, h -> Yasno.group(25, 902, null, s, h) },
            )
        }
    }

    private val ogDescRe = Regex("""<meta property="og:description" content="([^"]*)"""")
    fun description(html: String): String = ogDescRe.find(html)?.groupValues?.get(1)?.let { Parser.htmlToText(it) } ?: ""

    private val groupRes = listOf(
        Regex("""(?iu)(?:черга|черги|група|групи|(?<!\p{L})гр\.)(?:\s+відключень)?\s*[№#:]?\s*(\d{1,2})[.,](\d)\b"""),
        Regex("""(?iu)\b(\d{1,2})[.,](\d)\s*(?:черга|група)"""),
    )

    fun groupIn(s: String): String? = groupRes.firstNotNullOfOrNull { re ->
        re.find(s)?.let { "${it.groupValues[1]}.${it.groupValues[2]}" }
    }

    private val botRe = Regex("""(?iu)світло\s*бот|svitlo\s*bot|светло\s*бот|^\s*(?:світло|свет|світ)(?:\s+(?:на|в|у))?(?=\s)""")
    private val queueWordRe = Regex("""(?iu)черг|груп""")
    private val houseRe = Regex("""(?iu)^(.*?\p{L}{3,}.*?)[\s,]+(?:буд\.?|будинок|№)?\s*(\d{1,4}(?:\s?[а-яіїєґa-z](?!\p{L}))?(?:\s?[/-]\s?\d{1,3}[а-яіїєґa-z]?)?)$""")

    /** Адреса й черга з назви і опису каналу. */
    fun hint(title: String, desc: String): Hint {
        val group = groupIn(title) ?: groupIn(desc)
        // «Бикова 4 - Черга 1.1», «Соборна | група 4.1», «Українки 12 (5.1 група)» — чергу вирізаємо
        val noGroup = groupRes.fold(title) { s, re -> re.replace(s, " ") }
        val cleaned = botRe.replace(noGroup, " ")
            .replace(Regex("""[^\p{L}\p{N}\s.,'’ʼ/\-–—|]"""), " ")
        val parts = cleaned.split(Regex("""\s[-–—]\s|\|""")).filterNot { queueWordRe.containsMatchIn(it) }
        val t = parts.joinToString(" ").replace(Regex("""\s+"""), " ").trim().trim(',', '.', '-', ' ')
        val m = houseRe.find(t)
        val street = m?.groupValues?.get(1)?.trim()?.trim(',', '.', ' ')?.takeIf { StreetSearch.words(it).isNotEmpty() }
        val house = m?.groupValues?.get(2)?.replace(" ", "")
        return Hint(group, street, if (street != null) house else null, RegionDef.guess("$title\n$desc"))
    }

    private fun houseNorm(s: String) = s.lowercase().replace(" ", "").replace('a', 'а').replace('b', 'б')
        .replace('-', '/')

    /** Точна адреса й група з Yasno. Лише якщо вулиця з таким будинком знайшлася одна. */
    fun lookupKyiv(street: String, house: String, api: KyivApi): Pair<String, String>? {
        val ws = StreetSearch.words(street).size
        if (ws == 0) return null
        val streets = StreetSearch.search(street, api.streets)
            .filter { StreetSearch.score(street, it.name) / 2 >= ws }
            .take(6)
        val hits = streets.mapNotNull { s ->
            val hs = runCatching { api.houses(s.id, house) }.getOrDefault(emptyList())
            hs.firstOrNull { houseNorm(it.name) == houseNorm(house) }?.let { s to it }
        }
        if (hits.size != 1) return null
        val (s, h) = hits[0]
        return "${s.name}, ${h.name}" to api.group(s.id, h.id)
    }

    /**
     * Що можна взяти з каналу. region — уже вибрана область профілю (null — не вибрана).
     * kyiv — запити до Yasno (null — без мережі, лише з тексту).
     */
    fun detect(html: String, msgs: List<Parser.TgMsg>, region: RegionDef?, kyiv: KyivApi?): Found? {
        val h = hint(Parser.channelTitle(html) ?: "", description(html))
        val posts = msgs.joinToString("\n") { it.text }
        val known = region ?: h.region ?: RegionDef.ofAddress(posts)
        val reg = known ?: RegionDef.guess(posts)
        var group = h.group
        var address: String? = null
        var yasno = false
        if (kyiv != null && h.street != null && h.house != null &&
            (reg == null || reg == RegionDef.KYIV || (known == null && reg == RegionDef.KYIV_REGION))
        ) {
            // область лише з новин каналу — ще не доказ: віримо Києву, якщо збіглася й група
            val sure = reg != RegionDef.KYIV_REGION
            runCatching { lookupKyiv(h.street, h.house, kyiv) }.getOrNull()?.takeIf { sure || it.second == Parser.tgGroup(msgs) }?.let { (a, g) ->
                address = a; group = g; yasno = true
            }
        }
        if (group == null) group = Parser.tgGroup(msgs)
        if (group == null && address == null) return null
        return Found(group?.let { Parser.normalizeGroup(it) }, address, if (yasno) RegionDef.KYIV else reg ?: RegionDef.ofGroup(group), yasno)
    }

    /**
     * До 10.3 новина ДТЕК «Київ та Київська область: екстрені…» робила київський будинок обласним —
     * і графік був чужий. Повертає Київ (і адресу, якщо знайшлась), коли канал це підтверджує; інакше null.
     */
    fun kyivNotRegion(html: String, msgs: List<Parser.TgMsg>, group: String, kyiv: KyivApi?): Found? {
        val posts = msgs.joinToString("\n") { it.text }
        val own = RegionDef.ofAddress(posts)
        if (own == RegionDef.KYIV || RegionDef.ofGroup(group) == RegionDef.KYIV) return Found(group, null, RegionDef.KYIV, false)
        if (own != null || RegionDef.guess(posts) == RegionDef.KYIV_REGION) return null
        return detect(html, msgs, null, kyiv)?.takeIf { it.fromYasno && it.group == group }
    }
}
