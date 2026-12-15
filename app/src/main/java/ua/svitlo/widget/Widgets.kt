package ua.svitlo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.widget.RemoteViews
import java.time.ZonedDateTime
import kotlin.math.cos
import kotlin.math.sin

/** Кольори віджета для темної/світлої теми. */
data class Theme(
    val light: Boolean,
    val text: Int,
    val sub: Int,
    val muted: Int,
    val faint: Int,
    val green: Int,
    val red: Int,
    val amber: Int,
    val gray: Int,
    val track: Int,
    val card: Int,
    val dot: Int,
) {
    companion object {
        val DARK = Theme(
            false, 0xFFFFFFFF.toInt(), 0xB3FFFFFF.toInt(), 0x80FFFFFF.toInt(), 0x66FFFFFF,
            0xFF4ADE80.toInt(), 0xFFF87171.toInt(), 0xFFFBBF24.toInt(), 0xFF94A3B8.toInt(),
            0x33FFFFFF, 0xFF0E141B.toInt(), 0xFFFFFFFF.toInt(),
        )
        val LIGHT = Theme(
            true, 0xFF0F172A.toInt(), 0xFF475569.toInt(), 0xFF64748B.toInt(), 0xFF94A3B8.toInt(),
            0xFF16A34A.toInt(), 0xFFDC2626.toInt(), 0xFFD97706.toInt(), 0xFF64748B.toInt(),
            0x1F000000, 0xFFFFFFFF.toInt(), 0xFF0F172A.toInt(),
        )

        fun of(s: Settings) = if (s.lightTheme) LIGHT else DARK
    }
}

object Widgets {

    private val providers = listOf(
        SvitloWidgetTiny::class.java to WSize.TINY,
        SvitloWidgetSmall::class.java to WSize.SMALL,
        SvitloWidget::class.java to WSize.MEDIUM,
        SvitloWidgetLarge::class.java to WSize.LARGE,
    )

    fun renderAll(ctx: Context, refreshing: Boolean = false) {
        val mgr = AppWidgetManager.getInstance(ctx)
        for ((cls, size) in providers) {
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, cls))
            if (ids.isNotEmpty()) render(ctx, mgr, ids, size, refreshing)
        }
        if (!refreshing) runCatching { Notifier.status(ctx) }
    }

    fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray, size: WSize, refreshing: Boolean = false) {
        val s = Settings(ctx)
        ids.groupBy { s.widgetProfile(it) }.forEach { (pid, wids) ->
            val rv = build(ctx, pid, size, refreshing)
            for (id in wids) mgr.updateAppWidget(id, rv)
        }
    }

    fun accent(ui: UiState, t: Theme) = when (ui.kind) {
        Kind.ON -> t.green
        Kind.OFF -> t.red
        Kind.UNKNOWN -> if (ui.emergency) t.amber else t.gray
    }

    private fun layoutOf(size: WSize) = when (size) {
        WSize.TINY -> R.layout.widget_tiny
        WSize.SMALL -> R.layout.widget_small
        WSize.MEDIUM -> R.layout.widget
        WSize.LARGE -> R.layout.widget_large
    }

    private fun bgOf(kind: Kind, emergency: Boolean, s: Settings): Int {
        val k = if (!s.colorBg) Kind.UNKNOWN else kind
        val warn = s.colorBg && kind == Kind.UNKNOWN && emergency
        return if (s.lightTheme) when {
            warn -> R.drawable.bg_l_warn
            k == Kind.ON -> R.drawable.bg_l_on
            k == Kind.OFF -> R.drawable.bg_l_off
            else -> R.drawable.bg_l_unknown
        } else when {
            warn -> R.drawable.bg_warn
            k == Kind.ON -> R.drawable.bg_on
            k == Kind.OFF -> R.drawable.bg_off
            else -> R.drawable.bg_unknown
        }
    }

    /** «1:25» або «25 хв». */
    fun timerText(min: Int) = if (min >= 60) "${min / 60}:%02d".format(min % 60) else "$min хв"

    /** Готові RemoteViews — і для віджета, і для прев'ю в застосунку. */
    fun build(ctx: Context, pid: Int, size: WSize = WSize.MEDIUM, refreshing: Boolean = false): RemoteViews {
        val s = Settings(ctx)
        val t = Theme.of(s)
        val cfg = Prefs(ctx, pid)
        val snap = cfg.snapshot
        val now = ZonedDateTime.now(KYIV)
        val rv = RemoteViews(ctx.packageName, layoutOf(size))
        val multi = s.profiles.size > 1

        val openPi = PendingIntent.getActivity(
            ctx, 10 + pid,
            Intent(ctx, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_PROFILE, pid)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val refreshPi = PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, SvitloWidget::class.java).setAction(BaseWidget.ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        rv.setInt(R.id.bg, "setImageAlpha", (s.opacity.coerceIn(0, 100) * 255 / 100))
        if (size == WSize.TINY) {
            // 1×1: лише коло, таймер у центрі завжди. Тап — оновити (або налаштувати, якщо адреси ще немає)
            if (!cfg.configured) {
                rv.setImageViewResource(R.id.bg, bgOf(Kind.UNKNOWN, false, s))
                rv.setImageViewBitmap(R.id.ring, ring(null, null, now, t, "", true, tiny = true))
                rv.setOnClickPendingIntent(R.id.root, openPi)
            } else {
                val ui = Texts.state(snap, now, cfg.channel.isNotBlank())
                rv.setImageViewResource(R.id.bg, bgOf(ui.kind, ui.emergency, s))
                rv.setImageViewBitmap(R.id.ring, ring(snap, ui, now, t, cfg.group, true, tiny = true))
                rv.setOnClickPendingIntent(R.id.root, refreshPi)
            }
            return rv
        }
        if (size != WSize.SMALL) rv.setOnClickPendingIntent(R.id.settings, openPi)
        rv.setTextColor(R.id.status, t.text)
        rv.setTextColor(R.id.since, t.sub)
        if (size != WSize.SMALL) rv.setTextColor(R.id.settings, t.muted)

        if (!cfg.configured) {
            rv.setImageViewResource(R.id.bg, bgOf(Kind.UNKNOWN, false, s))
            rv.setImageViewBitmap(R.id.ring, ring(null, null, now, t, "", s.centerTimer))
            rv.setTextViewText(R.id.status, "Вибери адресу")
            rv.setTextViewText(R.id.since, "Тап — налаштування")
            if (size == WSize.SMALL) rv.setTextViewText(R.id.timer, "⚙")
            else {
                rv.setTextViewText(R.id.next, "")
                rv.setViewVisibility(R.id.chip, View.GONE)
                rv.setTextViewText(R.id.updated, "")
            }
            if (size == WSize.MEDIUM) rv.setViewVisibility(R.id.bottom, View.GONE)
            if (size == WSize.LARGE) {
                rv.setViewVisibility(R.id.days, View.GONE)
                rv.setViewVisibility(R.id.week_title, View.GONE)
                rv.setViewVisibility(R.id.week, View.GONE)
            }
            rv.setOnClickPendingIntent(R.id.root, openPi)
            return rv
        }

        val ui = Texts.state(snap, now, cfg.channel.isNotBlank())
        val acc = accent(ui, t)
        val countdown = Texts.countdown(snap, now, ui.kind)
        rv.setImageViewResource(R.id.bg, bgOf(ui.kind, ui.emergency, s))
        rv.setImageViewBitmap(R.id.ring, ring(snap, ui, now, t, cfg.group, s.centerTimer))
        rv.setTextViewText(R.id.status, if (multi && size != WSize.SMALL) "${ui.title} · ${cfg.name}" else ui.title)
        rv.setOnClickPendingIntent(R.id.root, refreshPi)

        if (size == WSize.SMALL) {
            rv.setTextViewText(R.id.timer, countdown?.let { "${timerText(it.first)} ${it.second}" } ?: Texts.compact(ui.next))
            rv.setTextColor(R.id.timer, acc)
            // у малому місця мало: напругу показуємо лише коли вона не в нормі — і першою
            val vs = Texts.voltLabel(snap, short = true)?.takeIf { snap?.volt?.state != "ok" }
            rv.setTextViewText(R.id.since, listOfNotNull(vs, cfg.name.takeIf { multi }, ui.sub.ifEmpty { null }).joinToString(" · "))
            return rv
        }

        rv.setTextViewText(R.id.since, listOfNotNull(ui.sub.ifEmpty { null }, Texts.voltLabel(snap, short = true)).joinToString(" · "))
        rv.setTextViewText(R.id.next, ui.next)
        rv.setTextColor(R.id.next, if (ui.offSchedule) t.amber else acc)
        rv.setViewVisibility(R.id.chip, if (ui.scheduleChip.isEmpty()) View.GONE else View.VISIBLE)
        rv.setTextViewText(R.id.chip, ui.scheduleChip)
        rv.setInt(
            R.id.chip, "setBackgroundResource",
            when {
                ui.emergency -> R.drawable.chip_red
                t.light -> R.drawable.chip_neutral_l
                else -> R.drawable.chip_neutral
            },
        )
        rv.setTextColor(R.id.chip, if (ui.emergency) (if (t.light) 0xFFB91C1C.toInt() else 0xFFFFD4D4.toInt()) else t.sub)

        val upd = when {
            refreshing -> "оновлюю…"
            snap?.fetchedAt != null -> "⟳ " + Texts.time(snap.fetchedAt, now) + if (snap.errors.isNotEmpty()) " !" else ""
            else -> "⟳"
        }
        rv.setTextViewText(R.id.updated, if (Updater.available(ctx) != null) "⬆ $upd" else upd)
        // «!» — тап відкриває «Що не так» із причиною, інакше — як увесь віджет (оновити)
        rv.setOnClickPendingIntent(
            R.id.updated,
            if (!refreshing && snap?.errors?.isNotEmpty() == true) PendingIntent.getActivity(
                ctx, 30 + pid,
                Intent(ctx, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_PROFILE, pid)
                    .putExtra(MainActivity.EXTRA_PROBLEMS, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ) else refreshPi,
        )
        rv.setTextColor(R.id.updated, t.faint)

        if (size == WSize.MEDIUM) {
            rv.setViewVisibility(R.id.bottom, View.VISIBLE)
            val today = now.toLocalDate()
            val nowMin = now.hour * 60 + now.minute
            var anyBar = false
            for ((label, barId, noneId, day, mark) in listOf(
                Row(R.id.today_label, R.id.today_bar, R.id.today_none, snap?.today?.takeIf { it.date == today }, nowMin),
                Row(R.id.tomorrow_label, R.id.tomorrow_bar, R.id.tomorrow_none, snap?.tomorrow?.takeIf { it.date == today.plusDays(1) }, null),
            )) {
                rv.setTextColor(label, t.muted)
                rv.setTextColor(noneId, t.faint)
                val has = day != null && (day.ranges.isNotEmpty() || day.status == "ScheduleApplies")
                rv.setViewVisibility(barId, if (has) View.VISIBLE else View.GONE)
                rv.setViewVisibility(noneId, if (has) View.GONE else View.VISIBLE)
                if (has) rv.setImageViewBitmap(barId, bar(day, t, mark))
                else rv.setTextViewText(noneId, Texts.statusLabel(day?.status) ?: "графік ще не опубліковано")
                anyBar = anyBar || has
            }
            rv.setViewVisibility(R.id.ticks, if (anyBar) View.VISIBLE else View.GONE)
            for (id in listOf(R.id.tick0, R.id.tick1, R.id.tick2, R.id.tick3)) rv.setTextColor(id, t.faint)
        } else {
            rv.setViewVisibility(R.id.days, View.VISIBLE)
            rv.setImageViewBitmap(R.id.days, days(snap, now, t))
            val stats = Stats.days(cfg.events, cfg.schedHistory, now, 7, live = cfg.channel.isNotBlank())
            rv.setViewVisibility(R.id.week_title, View.VISIBLE)
            rv.setViewVisibility(R.id.week, View.VISIBLE)
            rv.setTextViewText(R.id.week_title, Texts.weekTitle(stats))
            rv.setTextColor(R.id.week_title, t.muted)
            rv.setImageViewBitmap(R.id.week, week(stats, now, t))
        }
        return rv
    }

    private data class Row(val label: Int, val bar: Int, val none: Int, val day: DaySchedule?, val nowMin: Int?)

    // ------------------------------------------------------------ малювання

    private fun slotState(day: DaySchedule?, i: Int): Int {
        if (day == null) return 0
        val mid = i * 30 + 15
        val r = day.ranges.firstOrNull { mid >= it.start && mid < it.end }
        return when {
            r == null -> if (day.ranges.isNotEmpty() || day.status == "ScheduleApplies") 1 else 0
            r.possible -> 3
            else -> 2
        }
    }

    private fun slotColor(state: Int, t: Theme) = when (state) {
        1 -> t.green
        2 -> t.red
        3 -> t.amber
        else -> t.track
    }

    private fun dim(c: Int) = (c and 0x00FFFFFF) or 0x59000000

    /** Циферблат на 24 години: 48 сегментів по 30 хв, минуле притемнене, крапка — зараз. */
    fun ring(snap: Snapshot?, ui: UiState?, now: ZonedDateTime, t: Theme, group: String, timer: Boolean, tiny: Boolean = false): Bitmap {
        val size = 360
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val stroke = 30f
        val r = cx - stroke / 2 - 6
        val oval = RectF(cx - r, cx - r, cx + r, cx + r)
        val day = snap?.today?.takeIf { it.date == now.toLocalDate() }
        val nowMin = now.hour * 60 + now.minute
        val kind = ui?.kind ?: Kind.UNKNOWN

        val seg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
        }
        for (i in 0 until 48) {
            val st = slotState(day, i)
            var col = slotColor(st, t)
            if ((i + 1) * 30 <= nowMin && st != 0) col = dim(col)
            seg.color = col
            c.drawArc(oval, -90f + i * 7.5f + 0.9f, 7.5f - 1.8f, false, seg)
        }

        val acc = when (kind) {
            Kind.ON -> t.green
            Kind.OFF -> t.red
            Kind.UNKNOWN -> t.gray
        }
        val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (acc and 0x00FFFFFF) or (if (t.light) 0x1A000000 else 0x24000000) }
        c.drawCircle(cx, cx, r - stroke / 2 - 14, inner)

        val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = t.muted
            textSize = 22f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val tr = r - stroke / 2 - 28
        // в 1×1 цифри годин не читаються — там лише таймер, зате більший
        for ((h, label) in if (tiny) emptyList() else listOf(0 to "0", 6 to "6", 12 to "12", 18 to "18")) {
            val a = Math.toRadians(-90.0 + h * 15.0)
            c.drawText(label, cx + (tr * cos(a)).toFloat(), cx + (tr * sin(a)).toFloat() + 8f, tick)
        }

        val countdown = if (timer && ui != null) Texts.countdown(snap, now, kind) else null
        if (countdown != null) {
            val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = t.text
                textSize = (if (countdown.first >= 600) 64f else 76f) * (if (tiny) 1.3f else 1f)
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val txt = if (countdown.first >= 60) "${countdown.first / 60}:%02d".format(countdown.first % 60) else "${countdown.first}хв"
            c.drawText(txt, cx, cx + if (tiny) 24f else 18f, big)
            val lab = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = acc
                textSize = if (tiny) 34f else 26f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
            // у 1×1 «до кінця відкл.» не влазить — коротше
            val label = if (tiny && countdown.second == "до кінця відкл.") "до кінця" else countdown.second
            c.drawText(label, cx, cx + if (tiny) 74f else 56f, lab)
        } else {
            val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 92f
                textAlign = Paint.Align.CENTER
            }
            val emoji = when (kind) {
                Kind.ON -> "💡"
                Kind.OFF -> "🕯️"
                Kind.UNKNOWN -> "⚡"
            }
            c.drawText(emoji, cx, cx + (if (group.isNotEmpty()) 18f else 32f), icon)
            if (group.isNotEmpty()) {
                val g = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = t.sub
                    textSize = 30f
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.DEFAULT_BOLD
                }
                c.drawText(group, cx, cx + 64f, g)
            }
        }

        if (snap != null) {
            // «зараз» — коротка риска поперек кільця (з темною обвідкою, щоб видно на будь-якому кольорі)
            val a = Math.toRadians(-90.0 + nowMin / 4.0)
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            val r0 = r - stroke / 2 - 7
            val r1 = r + stroke / 2 + 4
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
            p.color = t.card
            p.strokeWidth = 15f
            c.drawLine(cx + r0 * ca, cx + r0 * sa, cx + r1 * ca, cx + r1 * sa, p)
            p.color = t.dot
            p.strokeWidth = 8f
            c.drawLine(cx + r0 * ca, cx + r0 * sa, cx + r1 * ca, cx + r1 * sa, p)
        }
        return bmp
    }

    /** Смужка на добу: 48 сегментів. nowMin — для «сьогодні»: минуле притемнене і позначка «зараз». */
    fun bar(day: DaySchedule?, t: Theme, nowMin: Int? = null): Bitmap {
        val w = 720
        val h = 22
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cell = w / 48f
        for (i in 0 until 48) {
            val st = slotState(day, i)
            var col = slotColor(st, t)
            if (nowMin != null && (i + 1) * 30 <= nowMin && st != 0) col = dim(col)
            p.color = col
            val gap = if (i % 2 == 1) 4f else 1.5f
            c.drawRoundRect(RectF(i * cell + 1f, 0f, (i + 1) * cell - gap, h.toFloat()), 4f, 4f, p)
        }
        if (nowMin != null) {
            val x = w * nowMin / 1440f
            p.color = t.card
            c.drawRect(x - 4f, 0f, x + 4f, h.toFloat(), p)
            p.color = t.dot
            c.drawRect(x - 2f, 0f, x + 2f, h.toFloat(), p)
        }
        return bmp
    }

    /** Великий віджет: смуги «Сьогодні/Завтра» з підписами годин і позначкою «зараз». */
    fun days(snap: Snapshot?, now: ZonedDateTime, t: Theme): Bitmap {
        val w = 900
        val labelW = 120
        val rowH = 34
        val gap = 12
        val tickH = 28
        val right = w - 4
        val today = now.toLocalDate()
        val rows = listOf(
            "Сьогодні" to snap?.today?.takeIf { it.date == today },
            "Завтра" to snap?.tomorrow?.takeIf { it.date == today.plusDays(1) },
        )
        val h = rows.size * (rowH + gap) + tickH
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = t.sub
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cell = (right - labelW) / 48f
        val nowMin = now.hour * 60 + now.minute
        rows.forEachIndexed { ri, (label, day) ->
            val top = (ri * (rowH + gap)).toFloat()
            c.drawText(label, 0f, top + rowH / 2f + 9f, text)
            for (i in 0 until 48) {
                val st = slotState(day, i)
                var col = slotColor(st, t)
                if (ri == 0 && (i + 1) * 30 <= nowMin && st != 0) col = dim(col)
                p.color = col
                val x = labelW + i * cell
                val g = if (i % 2 == 1) 4f else 1.5f
                c.drawRoundRect(RectF(x + 1f, top, x + cell - g, top + rowH), 5f, 5f, p)
            }
            if (day == null || (day.ranges.isEmpty() && day.status != "ScheduleApplies")) {
                val msg = Texts.statusLabel(day?.status) ?: "графік ще не опубліковано"
                val mp = Paint(text).apply { textSize = 22f; textAlign = Paint.Align.CENTER; color = t.text }
                c.drawText(msg, labelW + (right - labelW) / 2f, top + rowH / 2f + 8f, mp)
            }
            if (ri == 0) {
                val nx = labelW + (right - labelW) * nowMin / 1440f
                p.color = t.dot
                c.drawRect(nx - 2.5f, top - 3f, nx + 2.5f, top + rowH + 3f, p)
            }
        }
        val tick = Paint(text).apply { textSize = 20f; typeface = Typeface.DEFAULT; color = t.faint }
        for (hr in listOf(0, 6, 12, 18, 24)) {
            tick.textAlign = when (hr) {
                0 -> Paint.Align.LEFT
                24 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            c.drawText("%02d".format(hr), labelW + (right - labelW) * hr / 24f, h - 4f, tick)
        }
        return bmp
    }

    private val dayNames = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Нд")

    /** Стовпчики по днях (7 або 30): зелене — години зі світлом, червоне — без, сіре — невідомо. */
    fun week(stats: List<DayStat>, now: ZonedDateTime, t: Theme): Bitmap {
        val w = 900
        val h = 250
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val n = stats.size.coerceAtLeast(1)
        val month = n > 7
        val colW = w / n.toFloat()
        val barW = colW * (if (month) 0.7f else 0.56f)
        val rad = minOf(10f, barW / 2)
        val top = 34f
        val bottom = h - 36f
        val full = bottom - top
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f; textAlign = Paint.Align.CENTER; color = t.muted }
        val value = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; color = t.sub }
        stats.forEachIndexed { i, d ->
            val x0 = i * colW + (colW - barW) / 2
            val isToday = d.date == now.toLocalDate()
            // фон: уся доба
            p.color = t.track
            c.drawRoundRect(RectF(x0, top, x0 + barW, bottom), rad, rad, p)
            val (on, off, unk) = if (d.live) Triple(d.onMin, d.offMin, d.unknownMin) else {
                val elapsed = if (isToday) now.hour * 60 + now.minute else 1440
                val po = d.plannedOffMin ?: -1
                if (po < 0) Triple(0, 0, elapsed) else Triple(elapsed - po, po, 0)
            }
            var y = bottom
            fun seg(min: Int, col: Int) {
                if (min <= 0) return
                val hh = full * min / 1440f
                p.color = col
                c.drawRoundRect(RectF(x0, y - hh, x0 + barW, y), minOf(8f, rad), minOf(8f, rad), p)
                y -= hh
            }
            seg(off, t.red)
            seg(on, t.green)
            seg(unk, (t.gray and 0x00FFFFFF) or 0x66000000)
            val known = on + off
            label.typeface = if (isToday) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            label.color = if (isToday) t.text else t.muted
            if (!month) {
                if (known > 0) c.drawText("${(on + 30) / 60}г", x0 + barW / 2, top - 8f, value)
                c.drawText(dayNames[d.date.dayOfWeek.value - 1], x0 + barW / 2, h - 8f, label)
            } else if ((n - 1 - i) % 5 == 0) {
                // за місяць — число кожні 5 днів (і сьогодні), бо 30 підписів не влізуть
                c.drawText("${d.date.dayOfMonth}", x0 + barW / 2, h - 8f, label)
            }
        }
        return bmp
    }
}
