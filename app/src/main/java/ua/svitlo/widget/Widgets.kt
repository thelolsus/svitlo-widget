// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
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
            0x33FFFFFF, 0xFF0F1D35.toInt(), 0xFFFFFFFF.toInt(),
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
        // кнопка зміни адреси знає свій віджет, тож за кількох адрес кожен віджет малюємо окремо
        val swap = swapList(ctx).size > 1
        ids.groupBy {
            Triple(
                s.widgetProfile(it) to if (swap) it else 0,
                if (size == WSize.LARGE) weekHeight(ctx, mgr, it) else WEEK_H,
                if (size == WSize.MEDIUM) ringDp(mgr, it) else RING_DP,
            )
        }.forEach { (key, wids) ->
            val rv = build(ctx, key.first.first, size, refreshing, key.second, key.third, key.first.second)
            for (id in wids) mgr.updateAppWidget(id, rv)
        }
    }

    /** Адреси, між якими перемикає віджет: лише налаштовані. */
    private fun swapList(ctx: Context) = Prefs.all(ctx).filter { it.configured }.map { it.pid }

    /** Наступна адреса по колу для цього віджета. */
    fun nextProfile(ctx: Context, widgetId: Int): Int {
        val now = Settings(ctx).widgetProfile(widgetId)
        val all = swapList(ctx)
        return if (all.isEmpty()) now else all[(all.indexOf(now) + 1) % all.size]
    }

    /** Тап по назві адреси — показати наступну просто у віджеті. */
    private fun swapIntent(ctx: Context, widgetId: Int, size: WSize): PendingIntent = PendingIntent.getBroadcast(
        ctx, widgetId,
        Intent(ctx, providers.first { it.second == size }.first).setAction(BaseWidget.ACTION_NEXT)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Висота картинки статистики за замовчуванням (ширина — 900). */
    const val WEEK_H = 250

    /** Скільки місця лишається під стовпчики великого віджета — щоб вони заповнювали його, а не висіли посередині. */
    fun weekHeight(wDp: Int, hDp: Int): Int {
        if (wDp <= 0 || hDp <= 0) return WEEK_H
        val inner = (wDp - 28).coerceAtLeast(100)
        val free = hDp - 28 - 104 - 12 - inner * DAYS_H / 900 - 28 - 6
        return (900 * free / inner).coerceIn(200, 620) / 20 * 20
    }

    private fun weekHeight(ctx: Context, mgr: AppWidgetManager, id: Int): Int {
        // на старих малих екранах ліміт пам'яті RemoteViews маленький — там лишаємо стандартну висоту
        val dm = ctx.resources.displayMetrics
        if (dm.widthPixels.toLong() * dm.heightPixels < 900_000) return WEEK_H
        val o = mgr.getAppWidgetOptions(id) ?: return WEEK_H
        return weekHeight(o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT))
    }

    /** Коло середнього віджета за замовчуванням, dp (як у widget.xml). */
    const val RING_DP = 110

    /** На високій комірці (Samsung, планшети) коло більше — інакше над ним і під ним порожньо. Тексту лишаємо не менше 180 dp. */
    fun ringDp(wDp: Int, hDp: Int): Int =
        if (wDp <= 0 || hDp <= 0) RING_DP else minOf(hDp - 74, wDp - 36 - 180, 150).coerceAtLeast(RING_DP)

    private fun ringDp(mgr: AppWidgetManager, id: Int): Int {
        val o = mgr.getAppWidgetOptions(id) ?: return RING_DP
        return ringDp(o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT))
    }

    /** Просторий середній віджет: більше коло, трохи більші підписи й товстіші смуги. */
    private fun roomy(ctx: Context, rv: RemoteViews, ringDp: Int) {
        val px = (ringDp * ctx.resources.displayMetrics.density).toInt()
        rv.setInt(R.id.ring, "setMaxWidth", px)
        rv.setInt(R.id.ring, "setMaxHeight", px)
        // за збільшеного системного шрифту підписи й так великі
        if (ctx.resources.configuration.fontScale <= 1.1f) {
            rv.setTextViewTextSize(R.id.since, TypedValue.COMPLEX_UNIT_SP, 13f)
            for (id in listOf(R.id.chip, R.id.updated, R.id.today_label, R.id.tomorrow_label, R.id.today_none, R.id.tomorrow_none))
                rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        if (Build.VERSION.SDK_INT >= 31) for (id in listOf(R.id.today_bar, R.id.tomorrow_bar))
            rv.setViewLayoutHeight(id, 14f, TypedValue.COMPLEX_UNIT_DIP)
    }

    /** Колір значка. Прозорість — окремо: напівпрозорий фільтр поверх білого значка лишав би його білим. */
    private fun tint(rv: RemoteViews, id: Int, color: Int) {
        rv.setInt(id, "setColorFilter", color or 0xFF000000.toInt())
        rv.setInt(id, "setImageAlpha", color ushr 24)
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

    /** Готові RemoteViews — і для віджета, і для прев'ю в застосунку. widgetId ≠ 0 — із кнопкою зміни адреси. */
    fun build(ctx: Context, pid: Int, size: WSize = WSize.MEDIUM, refreshing: Boolean = false, weekH: Int = WEEK_H, ringDp: Int = RING_DP, widgetId: Int = 0): RemoteViews {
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
        if (size == WSize.MEDIUM && ringDp > RING_DP) roomy(ctx, rv, ringDp)
        if (size != WSize.SMALL) rv.setOnClickPendingIntent(R.id.settings, openPi)
        rv.setTextColor(R.id.status, t.text)
        rv.setTextColor(R.id.since, t.sub)
        if (size != WSize.SMALL) tint(rv, R.id.settings, t.muted)

        if (!cfg.configured) {
            rv.setViewVisibility(R.id.swap, View.GONE)
            rv.setImageViewResource(R.id.bg, bgOf(Kind.UNKNOWN, false, s))
            rv.setImageViewBitmap(R.id.ring, ring(null, null, now, t, "", s.centerTimer))
            rv.setTextViewText(R.id.status, "Вибери адресу")
            rv.setTextViewText(R.id.since, "Тап — налаштування")
            if (size == WSize.SMALL) rv.setTextViewText(R.id.timer, "⚙")
            else {
                rv.setTextViewText(R.id.next, "")
                rv.setViewVisibility(R.id.chip, View.GONE)
                rv.setViewVisibility(R.id.updated_box, View.GONE)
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
        rv.setViewVisibility(R.id.swap, if (widgetId != 0) View.VISIBLE else View.GONE)
        if (widgetId != 0) {
            tint(rv, R.id.swap, t.muted)
            val pi = swapIntent(ctx, widgetId, size)
            // у малому віджеті назва внизу дрібна — тиснеться вся нижня половина тексту
            for (id in if (size == WSize.SMALL) listOf(R.id.timer, R.id.place) else listOf(R.id.status, R.id.swap)) rv.setOnClickPendingIntent(id, pi)
        }

        if (size == WSize.SMALL) {
            // таймер уже в колі — тут кажемо, що далі, а не повторюємо ті самі цифри
            val inRing = s.centerTimer && countdown != null
            rv.setTextViewText(
                R.id.timer,
                if (countdown == null || inRing) Texts.smallNext(ui) else "${timerText(countdown.first)} ${countdown.second}",
            )
            rv.setTextColor(R.id.timer, if (ui.offSchedule) t.amber else acc)
            // у малому місця мало: напругу показуємо лише коли вона не в нормі — і першою
            val vs = Texts.voltLabel(snap, short = true)?.takeIf { snap?.volt?.state != "ok" }
            rv.setTextViewText(R.id.since, listOfNotNull(vs, cfg.name.takeIf { multi }, Texts.subShort(ui, snap, now).ifEmpty { null }).joinToString(" · "))
            return rv
        }

        rv.setTextViewText(R.id.since, listOfNotNull(ui.sub.ifEmpty { null }, Texts.voltLabel(snap, short = true)).joinToString(" · "))
        rv.setTextViewText(R.id.next, ui.next)
        rv.setTextColor(R.id.next, if (ui.offSchedule) t.amber else acc)
        rv.setViewVisibility(R.id.chip, if (ui.scheduleChip.isEmpty()) View.GONE else View.VISIBLE)
        rv.setTextViewText(R.id.chip, Texts.chipShort(ui.scheduleChip))
        rv.setInt(
            R.id.chip, "setBackgroundResource",
            when {
                ui.emergency -> R.drawable.chip_red
                t.light -> R.drawable.chip_neutral_l
                else -> R.drawable.chip_neutral
            },
        )
        rv.setTextColor(R.id.chip, if (ui.emergency) (if (t.light) 0xFFB91C1C.toInt() else 0xFFFFD4D4.toInt()) else t.sub)

        val failed = !refreshing && snap?.errors?.isNotEmpty() == true
        val newVersion = Updater.available(ctx) != null || Move.pending(ctx)
        rv.setViewVisibility(R.id.updated_box, View.VISIBLE)
        rv.setTextViewText(
            R.id.updated,
            when {
                refreshing -> "оновлюю…"
                snap?.fetchedAt != null -> Texts.time(snap.fetchedAt, now) + if (failed) " !" else ""
                else -> if (failed) "!" else ""
            },
        )
        rv.setImageViewResource(R.id.updated_icon, if (newVersion) R.drawable.ic_download else R.drawable.ic_refresh)
        tint(rv, R.id.updated_icon, if (newVersion) t.green else if (failed) t.amber else t.faint)
        // «!» — тап відкриває «Що не так» із причиною, інакше — як увесь віджет (оновити)
        rv.setOnClickPendingIntent(
            R.id.updated_box,
            if (failed) PendingIntent.getActivity(
                ctx, 30 + pid,
                Intent(ctx, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_PROFILE, pid)
                    .putExtra(MainActivity.EXTRA_PROBLEMS, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ) else refreshPi,
        )
        rv.setTextColor(R.id.updated, if (failed) t.amber else t.faint)

        if (size == WSize.MEDIUM) {
            rv.setViewVisibility(R.id.bottom, View.VISIBLE)
            val today = now.toLocalDate()
            val nowMin = now.hour * 60 + now.minute
            var anyBar = false
            for ((label, barId, noneId, day, mark) in listOf(
                Row(R.id.today_label, R.id.today_bar, R.id.today_none, snap?.today?.takeIf { it.date == today }, nowMin),
                Row(R.id.tomorrow_label, R.id.tomorrow_bar, R.id.tomorrow_none, Texts.tomorrow(snap, today), null),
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
            rv.setImageViewBitmap(R.id.week, week(stats, now, t, weekH))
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

    /** Суцільний відрізок доби з одним станом, хвилини. */
    data class Run(val from: Int, val to: Int, val state: Int, val past: Boolean)

    /** Доба суцільними відрізками «є / немає», поділеними позначкою «зараз» (минуле притемнюємо). */
    fun runs(day: DaySchedule?, nowMin: Int?): List<Run> {
        val out = mutableListOf<Run>()
        var i = 0
        while (i < 48) {
            val st = slotState(day, i)
            var j = i
            while (j < 48 && slotState(day, j) == st) j++
            val from = i * 30
            val to = j * 30
            when {
                st == 0 || nowMin == null || nowMin <= from -> out += Run(from, to, st, false)
                nowMin >= to -> out += Run(from, to, st, true)
                else -> { out += Run(from, nowMin, st, true); out += Run(nowMin, to, st, false) }
            }
            i = j
        }
        return out
    }

    private fun runColor(r: Run, t: Theme) = slotColor(r.state, t).let { if (r.past) dim(it) else it }

    /** Смуга доби суцільними блоками із заокругленими кутами. */
    private fun drawRuns(c: Canvas, day: DaySchedule?, nowMin: Int?, t: Theme, x0: Float, width: Float, top: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val gap = 2f
        for (r in runs(day, nowMin)) {
            val a = x0 + width * r.from / 1440f + if (r.from == 0) 0f else gap
            val b = x0 + width * r.to / 1440f - if (r.to == 1440) 0f else gap
            if (b <= a) continue
            p.color = runColor(r, t)
            val rad = minOf(h * 0.3f, (b - a) / 2)
            c.drawRoundRect(RectF(a, top, b, top + h), rad, rad, p)
        }
    }

    /** Позначка «зараз»: біла риска з темною обвідкою, трохи вища за смугу. */
    private fun drawNow(c: Canvas, x: Float, top: Float, bottom: Float, t: Theme) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = t.card
        c.drawRoundRect(RectF(x - 5.5f, top, x + 5.5f, bottom), 5f, 5f, p)
        p.color = t.dot
        c.drawRoundRect(RectF(x - 2.5f, top, x + 2.5f, bottom), 2.5f, 2.5f, p)
    }

    /** Циферблат на 24 години: суцільні дуги «є / немає», минуле притемнене, риска — зараз. */
    fun ring(snap: Snapshot?, ui: UiState?, now: ZonedDateTime, t: Theme, group: String, timer: Boolean, tiny: Boolean = false): Bitmap {
        val size = 360
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val stroke = 30f
        val r = cx - stroke / 2 - 6
        val day = snap?.today?.takeIf { it.date == now.toLocalDate() }
        val nowMin = now.hour * 60 + now.minute
        val kind = ui?.kind ?: Kind.UNKNOWN

        // дуга — один контур із заокругленими кутами, лише заливка. Заливку з обводкою разом (FILL_AND_STROKE) тут не можна:
        // за деяких кутів Skia плутає напрям контуру, і замість дуги лишаються порожні лінії (06:30–15:30 у 10.4)
        val rs = runs(day, nowMin)
        val seg = Paint(Paint.ANTI_ALIAS_FLAG)
        val outer = r + stroke / 2
        val inside = r - stroke / 2
        fun box(q: Float) = RectF(cx - q, cx - q, cx + q, cx + q)
        fun px(q: Float, deg: Float) = cx + q * cos(Math.toRadians(deg.toDouble())).toFloat()
        fun py(q: Float, deg: Float) = cx + q * sin(Math.toRadians(deg.toDouble())).toFloat()
        for (run in rs) {
            seg.color = runColor(run, t)
            if (rs.size == 1) {
                seg.style = Paint.Style.STROKE
                seg.strokeWidth = stroke
                c.drawCircle(cx, cx, r, seg)
                continue
            }
            val sweep = (run.to - run.from) / 4f - 1.6f
            if (sweep <= 0.4f) continue
            val a = -90f + run.from / 4f + 0.8f
            val z = a + sweep
            val rad = minOf(8f, Math.toRadians(sweep.toDouble()).toFloat() * inside / 3)
            val dOut = Math.toDegrees((rad / outer).toDouble()).toFloat()
            val dIn = Math.toDegrees((rad / inside).toDouble()).toFloat()
            c.drawPath(
                Path().apply {
                    moveTo(px(outer - rad, a), py(outer - rad, a))
                    quadTo(px(outer, a), py(outer, a), px(outer, a + dOut), py(outer, a + dOut))
                    arcTo(box(outer), a + dOut, sweep - 2 * dOut, false)
                    quadTo(px(outer, z), py(outer, z), px(outer - rad, z), py(outer - rad, z))
                    lineTo(px(inside + rad, z), py(inside + rad, z))
                    quadTo(px(inside, z), py(inside, z), px(inside, z - dIn), py(inside, z - dIn))
                    arcTo(box(inside), z - dIn, -(sweep - 2 * dIn), false)
                    quadTo(px(inside, a), py(inside, a), px(inside + rad, a), py(inside + rad, a))
                    close()
                },
                seg,
            )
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

        val time = if (timer && ui != null) Texts.ringTime(snap, now, ui) else null
        if (time != null) {
            val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = t.text
                textSize = (if (time.first in 600 until 1440) 64f else 76f) * (if (tiny) 1.3f else 1f)
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            c.drawText(Texts.ringDigits(time.first), cx, cx + if (tiny) 24f else 18f, big)
            val lab = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (ui?.offSchedule == true) t.amber else acc
                textSize = if (tiny) 34f else 26f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
            // у 1×1 «до кінця відкл.» не влазить — коротше
            val label = if (tiny && time.second == "до кінця відкл.") "до кінця" else time.second
            c.drawText(label, cx, cx + if (tiny) 74f else 56f, lab)
        } else {
            // куля з іконки; під нею — номер групи
            val cy = cx - if (group.isNotEmpty()) 18f else 0f
            val half = if (group.isNotEmpty()) 64 else 76
            Orb(kind, rim = false).apply { setBounds(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half) }.draw(c)
            if (group.isNotEmpty()) {
                val g = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = t.sub
                    textSize = 30f
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.DEFAULT_BOLD
                }
                c.drawText(group, cx, cx + 72f, g)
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

    /** Смужка на добу. nowMin — для «сьогодні»: минуле притемнене і позначка «зараз». */
    fun bar(day: DaySchedule?, t: Theme, nowMin: Int? = null): Bitmap {
        val w = 720
        val h = 28
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        drawRuns(c, day, nowMin, t, 0f, w.toFloat(), 4f, h - 8f)
        if (nowMin != null) drawNow(c, (w * nowMin / 1440f).coerceIn(3f, w - 3f), 0f, h.toFloat(), t)
        return bmp
    }

    /** Висота картинки «Сьогодні/Завтра» (ширина — 900). */
    private const val DAYS_H = 126

    /** Великий віджет: смуги «Сьогодні/Завтра» з підписами годин і позначкою «зараз». */
    fun days(snap: Snapshot?, now: ZonedDateTime, t: Theme): Bitmap {
        val w = 900
        val labelW = 132
        val rowH = 34
        val gap = 14
        val tickH = DAYS_H - 2 * (rowH + gap)
        val right = w - 4
        val today = now.toLocalDate()
        val rows = listOf(
            "Сьогодні" to snap?.today?.takeIf { it.date == today },
            "Завтра" to Texts.tomorrow(snap, today),
        )
        val h = rows.size * (rowH + gap) + tickH
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = t.sub
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        }
        val nowMin = now.hour * 60 + now.minute
        rows.forEachIndexed { ri, (label, day) ->
            val top = (ri * (rowH + gap) + 4).toFloat()
            c.drawText(label, 0f, top + rowH / 2f + 9f, text)
            drawRuns(c, day, nowMin.takeIf { ri == 0 }, t, labelW.toFloat(), (right - labelW).toFloat(), top, rowH.toFloat())
            if (day == null || (day.ranges.isEmpty() && day.status != "ScheduleApplies")) {
                val msg = Texts.statusLabel(day?.status) ?: "графік ще не опубліковано"
                val mp = Paint(text).apply { textSize = 23f; textAlign = Paint.Align.CENTER }
                c.drawText(msg, labelW + (right - labelW) / 2f, top + rowH / 2f + 8f, mp)
            }
            if (ri == 0) {
                val nx = labelW + (right - labelW) * nowMin / 1440f
                drawNow(c, nx, top - 4f, top + rowH + 4f, t)
            }
        }
        val tick = Paint(text).apply { textSize = 23f; typeface = Typeface.DEFAULT; color = t.muted }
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
    fun week(stats: List<DayStat>, now: ZonedDateTime, t: Theme, h: Int = WEEK_H): Bitmap {
        val w = 900
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val n = stats.size.coerceAtLeast(1)
        val month = n > 7
        val colW = w / n.toFloat()
        val barW = colW * (if (month) 0.7f else 0.56f)
        val rad = if (month) barW * 0.3f else 14f
        val top = 38f
        val bottom = h - 40f
        val full = bottom - top
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; textAlign = Paint.Align.CENTER; color = t.muted }
        val value = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; color = t.sub }
        stats.forEachIndexed { i, d ->
            val x0 = i * colW + (colW - barW) / 2
            val isToday = d.date == now.toLocalDate()
            val (on, off, unk) = if (d.live) Triple(d.onMin, d.offMin, d.unknownMin) else {
                val elapsed = if (isToday) now.hour * 60 + now.minute else 1440
                val po = d.plannedOffMin ?: -1
                if (po < 0) Triple(0, 0, elapsed) else Triple(elapsed - po, po, 0)
            }
            // стовпчик — одна «пігулка»: заокруглені лише зовнішні кути, частини стикуються рівно
            val rest = (1440 - on - off - unk).coerceAtLeast(0)
            val parts = listOf(off to t.red, on to t.green, unk to ((t.gray and 0x00FFFFFF) or 0x66000000), rest to t.track).filter { it.first > 0 }
            val join = if (month) 1f else 3f
            var y = bottom
            parts.forEachIndexed { k, (min, col) ->
                val hh = full * min / 1440f
                val lo = if (k == 0) rad else 0f
                val up = if (k == parts.lastIndex) rad else 0f
                p.color = col
                val r = RectF(x0, y - hh, x0 + barW, y - if (k == 0) 0f else join)
                if (r.height() > 0.5f) c.drawPath(Path().apply { addRoundRect(r, floatArrayOf(up, up, up, up, lo, lo, lo, lo), Path.Direction.CW) }, p)
                y -= hh
            }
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
