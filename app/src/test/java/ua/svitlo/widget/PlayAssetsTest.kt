// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZonedDateTime

/**
 * Картинки для сторінки в Google Play → build/play:
 * icon_512.png, feature_1024x500.png, screen_1..5.png (1080×1920).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-xxhdpi")
class PlayAssetsTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val out = File("build/play").apply { mkdirs() }
    private val now: ZonedDateTime = ZonedDateTime.now(KYIV)

    private fun save(b: Bitmap, name: String) = File(out, name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun snap(powerOn: Boolean?, emergency: Boolean, volt: Double? = 226.0): Snapshot {
        val d = now.toLocalDate()
        return Snapshot(
            powerOn = powerOn, since = now.minusMinutes(134), tgNext = null,
            today = DaySchedule(d, listOf(Range(0, 300), Range(450, 930), Range(1080, 1440)), if (emergency) "EmergencyShutdowns" else "ScheduleApplies", "yasno"),
            tomorrow = DaySchedule(d.plusDays(1), listOf(Range(240, 480), Range(780, 1020)), "ScheduleApplies", "yasno"),
            notice = null, fetchedAt = now.minusMinutes(2), errors = emptyList(),
            volt = volt?.let { Parser.Volt(it, now.minusHours(3)) },
        )
    }

    private fun events(): List<PowerEvt> {
        val ev = mutableListOf<PowerEvt>()
        for (back in 7 downTo 0) {
            val day = now.toLocalDate().minusDays(back.toLong()).atStartOfDay(KYIV)
            val shift = (back * 7) % 25
            for ((offMin, onMin) in listOf(0 to 300 + shift, 450 + shift to 930, 1080 - shift to 1440)) {
                val off = day.plusMinutes(offMin.toLong())
                val on = day.plusMinutes(onMin.toLong())
                if (off.isBefore(now)) ev += PowerEvt(off.toInstant().toEpochMilli(), false)
                if (on.isBefore(now) && onMin < 1440) ev += PowerEvt(on.toInstant().toEpochMilli(), true)
            }
        }
        return ev
    }

    /** Віджет потрібного розміру в бітмапі (dp → px за щільністю тесту). */
    private fun widget(s: Snapshot, size: WSize, channel: String = "svitlobot_bukova4"): Bitmap {
        val p = Prefs(ctx)
        p.channel = channel
        p.group = "1.1"
        p.setRegion(RegionDef.KYIV)
        p.snapshot = s
        p.addEvents(events())
        val d = ctx.resources.displayMetrics.density
        val w = ((if (size == WSize.SMALL) 180 else 340) * d).toInt()
        val h = ((when (size) { WSize.TINY -> 64; WSize.SMALL -> 72; WSize.MEDIUM -> 178; WSize.LARGE -> 370 }) * d).toInt()
        val frame = FrameLayout(ctx)
        val v: View = Widgets.build(ctx, p.pid, size, weekH = Widgets.weekHeight((w / d).toInt(), (h / d).toInt()), ringDp = Widgets.ringDp((w / d).toInt(), (h / d).toInt())).apply(ctx, frame)
        frame.addView(v, FrameLayout.LayoutParams(w, h))
        frame.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, w, h)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(b))
        return b
    }

    private fun bg(c: Canvas, w: Int, h: Int) {
        // чорний фон — як чорні шпалери на телефоні
        c.drawColor(Color.BLACK)
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, w: Int, size: Float, color: Int, bold: Boolean = false, center: Boolean = true): Float {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val l = StaticLayout.Builder.obtain(s, 0, s.length, tp, w)
            .setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).build()
        c.save(); c.translate(x, y); l.draw(c); c.restore()
        return l.height.toFloat()
    }

    private fun drawScaled(c: Canvas, b: Bitmap, cx: Float, top: Float, width: Float) {
        val h = b.height * width / b.width
        c.drawBitmap(b, null, RectF(cx - width / 2, top, cx + width / 2, top + h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    }

    /** Скриншот 1080×1920: заголовок + віджети на «робочому столі». */
    private fun screen(name: String, title: String, sub: String, parts: List<Bitmap>, widths: List<Float>) {
        val w = 1080; val h = 1920
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        bg(c, w, h)
        var y = 110f
        y += text(c, title, 60f, y, w - 120, 76f, Color.WHITE, bold = true) + 24
        y += text(c, sub, 80f, y, w - 160, 40f, Color.argb(200, 255, 255, 255)) + 80
        for ((i, part) in parts.withIndex()) {
            drawScaled(c, part, w / 2f, y, widths[i])
            y += part.height * widths[i] / part.width + 60
        }
        save(b, name)
    }

    /** Як на телефоні, де все вже дозволено — без жовтого попередження. */
    private fun grantAll() {
        org.robolectric.Shadows.shadowOf(ctx.getSystemService(android.os.PowerManager::class.java))
            .setIgnoringBatteryOptimizations(ctx.packageName, true)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun appScreen(cls: Class<out android.app.Activity> = MainActivity::class.java): Bitmap {
        grantAll()
        val p = Prefs(ctx)
        p.group = "1.1"
        p.address = "бул. Бикова Леоніда, 4"
        p.setRegion(RegionDef.KYIV)
        p.channel = "svitlobot_bukova4"
        p.snapshot = snap(true, false).copy(checked = listOf("канал", "Yasno", "ДТЕК"), voltDay = "мін 217 / сер 226 / макс 232 V · поза нормою: не було")
        p.addEvents(events())
        p.lastAttempt = System.currentTimeMillis()
        runCatching { androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build()) }
        val act = org.robolectric.Robolectric.buildActivity(cls).setup().get()
        val root = act.findViewById<View>(android.R.id.content)
        val d = ctx.resources.displayMetrics.density
        val w = (400 * d).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((2600 * d).toInt(), View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, (2600 * d).toInt())
        val content = ((root as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(0)
        content.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        content.layout(0, 0, w, content.measuredHeight)
        val bmp = Bitmap.createBitmap(w, content.measuredHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(11, 16, 22))
        content.draw(c)
        return bmp
    }

    @Test
    fun icon() {
        val s = 512
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        for (id in listOf(R.drawable.ic_bg, R.drawable.ic_fg)) {
            ctx.getDrawable(id)!!.apply { bounds = Rect(0, 0, s, s); draw(c) }
        }
        save(b, "icon_512.png")
    }

    @Test
    fun featureAndScreens() {
        // банер 1024×500
        val fw = 1024; val fh = 500
        val f = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)
        val fc = Canvas(f)
        bg(fc, fw, fh)
        text(fc, "⚡ Світло", 60f, 120f, 430, 78f, Color.WHITE, bold = true, center = false)
        text(fc, "Чи є світло, графік твоєї черги й екстрені відключення — прямо на екрані", 62f, 240f, 420, 34f, Color.argb(215, 255, 255, 255), center = false)
        drawScaled(fc, widget(snap(true, false), WSize.MEDIUM), 760f, 120f, 480f)
        save(f, "feature_1024x500.png")

        screen("screen_1.png", "Чи є світло — одразу видно", "Живий статус з каналу СвітлоБота твого будинку, графік черги на 24 години і напруга",
            listOf(widget(snap(true, false), WSize.MEDIUM), widget(snap(true, false, 205.3), WSize.MEDIUM)), listOf(960f, 960f))
        screen("screen_2.png", "Три розміри віджета", "Малий — статус і таймер, середній — коло на добу, великий — графік і статистика",
            listOf(widget(snap(true, false), WSize.SMALL), widget(snap(false, false, null), WSize.LARGE)), listOf(600f, 900f))
        screen("screen_3.png", "Екстрені відключення", "Віджет попереджає, коли графік не діє — за даними Yasno і ДТЕК",
            listOf(widget(snap(false, true, null), WSize.MEDIUM), widget(snap(null, true, null), WSize.MEDIUM, channel = "")), listOf(960f, 960f))

        // екран застосунку: верх і середина; потім налаштування (⚙)
        val app = appScreen()
        val set = appScreen(SettingsActivity::class.java)
        val w = 1080; val h = 1920
        for ((i, pair) in listOf(app to 0, app to (app.height * 0.33).toInt(), set to 0).withIndex()) {
            val (app, top) = pair
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawColor(Color.rgb(11, 16, 22))
            val scale = w.toFloat() / app.width
            val srcH = (h / scale).toInt().coerceAtMost(app.height - top)
            c.drawBitmap(app, Rect(0, top, app.width, top + srcH), RectF(0f, 0f, w.toFloat(), srcH * scale), Paint(Paint.FILTER_BITMAP_FLAG))
            save(b, "screen_${4 + i}.png")
        }
    }
}
