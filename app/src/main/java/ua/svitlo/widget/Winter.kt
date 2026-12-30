// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Random
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Зимовий вигляд екранів застосунку: нічне небо, сніг, гірлянда, шапки снігу на картках і засніжений квартал унизу.
 * Гірлянда й вікна живуть за станом світла: є — горять, немає — темні, лише де-не-де свічка.
 * Це тільки прикраса: дотики проходять крізь сніг, TalkBack її не читає, віджетів вона не торкається.
 */
class Winter private constructor(a: Activity) {

    private val garland = Garland(a)
    private val town = Town(a, 1f, a.col(R.color.winter_low))

    init {
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        val scroll = content.getChildAt(0) as ViewGroup
        scroll.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(a.col(R.color.winter_top), a.col(R.color.winter_mid), a.col(R.color.winter_low)),
        )
        (scroll as ScrollView).isFillViewport = true
        val page = scroll.getChildAt(0) as LinearLayout
        val k = a.resources.displayMetrics.density
        val side = page.paddingLeft
        page.clipToPadding = false
        caps(page)
        page.addView(garland, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (40 * k).toInt()).apply {
            setMargins(-side, -page.paddingTop, -side, 0)
        })
        // weight: на короткому екрані квартал опускається до самого низу
        page.addView(town, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (230 * k).toInt(), 1f).apply {
            setMargins(-side, 0, -side, -page.paddingBottom)
        })
        a.addContentView(Snow(a, scroll, garland), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Стан світла вибраної адреси. Адреси ще немає — гірлянда просто святково горить. */
    fun light(c: Prefs) {
        val kind = if (!c.configured) Kind.ON
        else Texts.state(c.snapshot, ZonedDateTime.now(KYIV), c.channel.isNotBlank()).kind
        garland.kind = kind
        town.kind = kind
    }

    private var capNo = 0

    /** Шапка снігу на кожній картці (LinearLayout із фоном); усередину карток не заходимо. */
    private fun caps(g: ViewGroup) {
        g.clipChildren = false // сніг лежить трохи вище за край картки
        for (i in 0 until g.childCount) {
            val v = g.getChildAt(i) as? LinearLayout ?: continue
            if (v.background == null) {
                caps(v)
                continue
            }
            val big = v.id == R.id.now_card || v.id == R.id.welcome_card
            val cap = SnowCap(v.resources.displayMetrics.density, if (big) 0 else ++capNo, if (big) 24f else 20f)
            v.overlay.add(cap)
            v.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> cap.setBounds(0, 0, r - l, b - t) }
        }
    }

    companion object {
        /** Сьогоднішня дата; тести підставляють свою. */
        internal var today: () -> LocalDate = { LocalDate.now(KYIV) }

        /** Грудень, січень, лютий. Навесні вигляд сам стає звичайним, а з 1 грудня повертається до тих, хто його вибрав. */
        fun season() = today().monthValue in intArrayOf(12, 1, 2)

        fun on(ctx: Context) = season() && Settings(ctx).winterLook == true

        /** Питаємо один раз: у сезон і лише коли адресу вже вибрано — першому налаштуванню не заважаємо. */
        fun shouldAsk(ctx: Context, c: Prefs) = season() && c.configured && Settings(ctx).winterLook == null

        /** «Увімкнути зиму?» із живою сценою вгорі. «Назад» — те саме, що «Ні, дякую». */
        fun ask(a: Activity): Dialog {
            val s = Settings(a)
            val dm = a.resources.displayMetrics
            val ctx = ContextThemeWrapper(a, R.style.AppTheme_Winter) // кнопки — в зимових кольорах, хоч сам екран ще звичайний
            val v = LayoutInflater.from(ctx).inflate(R.layout.winter_ask, FrameLayout(ctx), false) as FrameLayout
            v.clipToOutline = true
            val full = ViewGroup.LayoutParams.MATCH_PARENT
            // на низькому екрані (телефон боком) чи з великим шрифтом сцена менша, щоб кнопки було видно без прокрутки
            val high = (dm.heightPixels / dm.density - 290 * a.resources.configuration.fontScale).coerceIn(90f, 190f)
            val garland = Garland(ctx).apply { kind = Kind.ON }
            val town = Town(ctx, high / 264, a.col(R.color.winter_card)).apply { kind = Kind.ON }
            v.findViewById<FrameLayout>(R.id.winter_scene).apply {
                layoutParams.height = (high * dm.density).toInt()
                clipChildren = false // сяйво лампочок ширше за саму гірлянду
                addView(town, full, full)
                addView(garland, full, (40 * dm.density).toInt())
            }
            v.addView(Snow(ctx, v.getChildAt(0), garland), full, full)
            val d = Dialog(a, R.style.WinterAsk)
            d.setContentView(v)
            fun answer(yes: Boolean) {
                s.winterLook = yes
                d.dismiss()
                if (yes) a.recreate()
            }
            v.findViewById<View>(R.id.winter_yes).setOnClickListener { answer(true) }
            v.findViewById<View>(R.id.winter_no).setOnClickListener { answer(false) }
            d.setCanceledOnTouchOutside(false) // випадковий дотик повз вікно — не відповідь
            d.setOnCancelListener { answer(false) }
            d.show()
            d.window?.setLayout(min((dm.widthPixels * 0.92f).toInt(), (380 * dm.density).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT)
            return d
        }

        /** Перед super.onCreate: кольори карток, кнопок і системних смуг беруться з теми. */
        fun theme(a: Activity) {
            if (on(a)) a.setTheme(R.style.AppTheme_Winter)
        }

        /** Після setContentView. null — зимовий вигляд вимкнено. */
        fun dress(a: Activity): Winter? = if (on(a)) Winter(a) else null
    }
}

private fun mix(a: Int, b: Int, k: Float): Int {
    fun ch(s: Int) = ((a ushr s and 255) + ((b ushr s and 255) - (a ushr s and 255)) * k).roundToInt().coerceIn(0, 255) shl s
    return ch(24) or ch(16) or ch(8) or ch(0)
}

private fun alpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

/** М'яка кругла пляма: яскрава в центрі, прозора на краю. */
private fun glow(size: Int, color: Int, core: Float): Bitmap {
    val r = size / 2f
    val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = RadialGradient(
        r, r, r, intArrayOf(color, alpha(color, (color ushr 24) / 255f * 0.55f), color and 0x00FFFFFF),
        floatArrayOf(core, core + (1 - core) * 0.35f, 1f), Shader.TileMode.CLAMP,
    )
    Canvas(b).drawCircle(r, r, r, p)
    return b
}

/** Падаючий сніг поверх екрана [under]. Місце сніжинки — функція часу, тож між кадрами нічого не зберігається. */
private class Snow(ctx: Context, private val under: View, private val garland: Garland) : View(ctx) {

    private class Flake(
        val x: Float, val y: Float, val r: Float, val speed: Float,
        val sway: Float, val freq: Float, val phase: Float, val alpha: Float, val star: Boolean,
    )

    private val k = resources.displayMetrics.density
    private val dot = glow(48, 0xFFFFFFFF.toInt(), 0.45f)
    private val star = star((26 * k).toInt())
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()
    private val start = SystemClock.uptimeMillis()
    private var flakes = emptyList<Flake>()
    private var moving = false
    private var frame = 0
    private val next = Runnable { invalidate() }

    /**
     * Поки екран стоїть, він лежить у пам'яті відеочипа готовою картинкою, і за кадр малюється лише сніг —
     * інакше заради сніжинок щоразу перемальовувалось би все. Під час прокрутки — як звичайно.
     */
    private val hold = Runnable { if (moving) under.setLayerType(LAYER_TYPE_HARDWARE, null) }
    private val onScroll = ViewTreeObserver.OnScrollChangedListener {
        if (under.layerType != LAYER_TYPE_NONE) under.setLayerType(LAYER_TYPE_NONE, null)
        holdSoon()
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun holdSoon() {
        removeCallbacks(hold)
        postDelayed(hold, 250)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnScrollChangedListener(onScroll)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnScrollChangedListener(onScroll)
        removeCallbacks(hold)
        removeCallbacks(next)
        super.onDetachedFromWindow()
    }

    private fun star(size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val m = size / 2f
        val ln = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = size * 0.055f
        }
        repeat(6) {
            c.drawLine(m, m, m, m * 0.12f, ln)
            for ((at, len) in listOf(0.62f to 0.26f, 0.36f to 0.2f)) {
                c.drawLine(m, m * at, m - m * len, m * (at - len * 0.8f), ln)
                c.drawLine(m, m * at, m + m * len, m * (at - len * 0.8f), ln)
            }
            c.rotate(60f, m, m)
        }
        return b
    }

    /** Сам сніг місця не просить: інакше розтягнув би вікно, висота якого — за вмістом. */
    override fun onMeasure(ws: Int, hs: Int) = setMeasuredDimension(
        MeasureSpec.getSize(ws), if (MeasureSpec.getMode(hs) == MeasureSpec.EXACTLY) MeasureSpec.getSize(hs) else 0,
    )

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val rnd = Random(7)
        fun f(a: Float, b: Float) = a + rnd.nextFloat() * (b - a)
        // на планшеті сніжинок більше, але не безмежно
        val area = (w / k * h / k / (384 * 800)).coerceIn(0.35f, 2.5f)
        fun many(n: Int, star: Boolean, r: ClosedFloatingPointRange<Float>, v: ClosedFloatingPointRange<Float>, a: ClosedFloatingPointRange<Float>) =
            List((n * area).roundToInt()) {
                Flake(rnd.nextFloat(), rnd.nextFloat(), f(r.start, r.endInclusive) * k, f(v.start, v.endInclusive) * k,
                    f(4f, 12f) * k, f(0.35f, 0.9f), f(0f, 6.3f), f(a.start, a.endInclusive), star)
            }
        flakes = many(46, false, 1.0f..1.8f, 13f..21f, 0.4f..0.65f) +
            many(26, false, 2.0f..3.2f, 24f..35f, 0.55f..0.85f) +
            many(8, true, 5f..7.5f, 30f..42f, 0.35f..0.55f)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) return
        moving = canMove()
        garland.steady = !moving
        if (moving) holdSoon() else under.setLayerType(LAYER_TYPE_NONE, null)
        invalidate()
    }

    /** Анімації вимкнено в системі або ввімкнено енергозбереження (саме коли світла немає) — сніг просто лежить у повітрі. */
    private fun canMove(): Boolean {
        val scale = if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
        else android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        return scale && context.service<PowerManager>()?.isPowerSaveMode != true
    }

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        val m = 12 * k
        val h = height + 2 * m
        val w = width + 2 * m
        for (f in flakes) {
            val way = f.y + f.speed * t / h
            val lap = floor(way)
            val y = (way - lap) * h - m
            // кожне нове падіння — в іншому місці
            val fx = f.x + lap * 0.618f
            val x = (fx - floor(fx)) * w - m + sin(t * f.freq + f.phase) * f.sway
            // нижче, де картки з текстом, сніг прозоріший
            val fade = 1f - 0.45f * ((y - 130 * k) / (170 * k)).coerceIn(0f, 1f)
            p.alpha = (f.alpha * fade * 255).toInt()
            dst.set(x - f.r, y - f.r, x + f.r, y + f.r)
            if (f.star) {
                c.save()
                c.rotate(f.phase * 57 + t * (if (f.phase > 3.1f) 14 else -14), x, y)
                c.drawBitmap(star, null, dst, p)
                c.restore()
            } else {
                c.drawBitmap(dot, null, dst, p)
            }
        }
        if (moving) {
            // 30–45 кадрів за секунду: повільному снігу досить, а батареї легше, ніж за повних 90.
            // removeCallbacks — щоб перемальовування з іншої причини не запустило другу таку саму чергу кадрів
            removeCallbacks(next)
            postDelayed(next, 16)
            if (frame++ % 2 == 0) garland.tick()
        }
    }
}

/** Гірлянда під рядком стану: лампочки загоряються одна за одною, коли світло є, і темні, коли його немає. */
private class Garland(ctx: Context) : View(ctx) {

    var kind = Kind.UNKNOWN
        set(v) {
            if (v == field) return
            field = v
            since = SystemClock.uptimeMillis()
            invalidate()
        }

    /** Без анімації: лампочки горять рівно. */
    var steady = false

    private val k = resources.displayMetrics.density
    private var since = SystemClock.uptimeMillis()
    private val colors = intArrayOf(0xFFFFC44D.toInt(), 0xFFFF6B5E.toInt(), 0xFF5BE08A.toInt(), 0xFF6CB8FF.toInt())
    private val halos = colors.map { glow(96, it, 0.05f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val soft = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val wire = Path()
    private val glass = Path().apply {
        // крапля вершиною донизу
        moveTo(-2.1f * k, 3.4f * k)
        cubicTo(-5.6f * k, 7f * k, -3.6f * k, 12.2f * k, 0f, 14.6f * k)
        cubicTo(3.6f * k, 12.2f * k, 5.6f * k, 7f * k, 2.1f * k, 3.4f * k)
        close()
    }
    private val dst = RectF()
    private val seen = Rect()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Кадр від снігу: перемальовуємо, лише коли є чому мерехтіти і гірлянду видно. */
    fun tick() {
        if (kind == Kind.ON && getLocalVisibleRect(seen)) postInvalidateOnAnimation()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val n = max(3, (w / (128 * k)).roundToInt())
        val sw = w / n
        val pin = 5 * k
        val sag = 12 * k
        wire.rewind()
        wire.moveTo(0f, pin)
        repeat(n) { wire.rQuadTo(sw / 2, sag * 2, sw, 0f) }
        line.color = 0xFF3E5878.toInt()
        line.strokeWidth = 1.4f * k
        c.drawPath(wire, line)
        for (i in 1 until n) c.drawLine(i * sw, 0f, i * sw, pin, line)
        val t = (SystemClock.uptimeMillis() - since) / 1000f
        var i = 0
        for (s in 0 until n) for (j in 0 until PER) {
            val u = (j + 0.5f) / PER
            bulb(c, (s + u) * sw, pin + 4 * sag * u * (1 - u), (u - 0.5f) * 26, i++, t)
        }
    }

    private fun bulb(c: Canvas, x: Float, y: Float, tilt: Float, i: Int, t: Float) {
        val col = colors[i % colors.size]
        val lit = when (kind) {
            Kind.ON -> if (steady) 1f else ((t - i * 0.06f) / 0.25f).coerceIn(0f, 1f) * (0.93f + 0.07f * sin(t * 1.5f + i * 2.1f))
            Kind.OFF -> 0f
            Kind.UNKNOWN -> 0.3f
        }
        c.save()
        c.translate(x, y)
        c.rotate(tilt)
        if (kind == Kind.ON && lit > 0) {
            soft.alpha = (lit * if (steady) 150f else 145 + 45 * sin(t * 1.5f + i * 2.1f)).toInt()
            val r = 18.5f * k
            dst.set(-r, 9 * k - r, r, 9 * k + r)
            c.drawBitmap(halos[i % halos.size], null, dst, soft)
        }
        fill.color = mix(0xFF26364C.toInt(), col, lit)
        c.drawPath(glass, fill)
        // нитка розжарення, а в темної лампочки — відблиск на склі
        fill.color = alpha(0xFFFFFFFF.toInt(), 0.14f + 0.62f * lit)
        dst.set(-1.7f * k, 6f * k, 1.7f * k, 11f * k)
        c.drawOval(dst, fill)
        fill.color = 0xFF4A6485.toInt()
        dst.set(-2.2f * k, -0.4f * k, 2.2f * k, 4.2f * k)
        c.drawRoundRect(dst, 1.2f * k, 1.2f * k, fill)
        c.restore()
    }

    private companion object {
        /** Лампочок на одному провисанні дроту. */
        const val PER = 4
    }
}

/** Шапка снігу на верхньому краї картки. seed 0 — головна картка: на всю ширину. corner — заокруглення картки, dp. */
private class SnowCap(private val k: Float, private val seed: Int, private val corner: Float) : Drawable() {

    private val body = Path()
    private val ice = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x38000A18 }
    private var built = 0

    override fun onBoundsChange(b: Rect) {
        if (b.width() == built || b.width() <= 0) return
        built = b.width()
        build(b.width().toFloat())
    }

    private fun build(w: Float) {
        val rnd = Random(seed * 31L + 5)
        fun f(a: Float, b: Float) = a + rnd.nextFloat() * (b - a)
        // на сусідніх картках сніг лежить по-різному: зліва, справа, майже всюди
        val side = corner * 0.42f * k
        val (x0, x1) = when (if (seed == 0) 'F' else "LWRLRWLR"[(seed - 1) % 8]) {
            'F' -> side to w - side
            'L' -> side to w * f(0.5f, 0.62f)
            'R' -> w * f(0.4f, 0.5f) to w - side
            else -> side to w * f(0.84f, 0.92f)
        }
        val rad = corner * k
        fun edge(x: Float): Float {
            val d = max(rad - x, x - (w - rad))
            return if (d <= 0) 0f else rad - sqrt(max(0f, rad * rad - d * d))
        }
        // патьоки по нижньому краю: заокруглені, різної ширини й довжини
        class Lobe(val a: Float, val b: Float, val d: Float)
        val lobes = mutableListOf<Lobe>()
        var x = x0
        while (x < x1) {
            val len = f(13f, 30f) * k
            lobes += Lobe(x, x + len, f(1.4f, 6.8f) * k)
            x += len
        }
        val p1 = f(0f, 6f)
        val p2 = f(0f, 6f)
        fun taper(x: Float, len: Float) = sqrt((min(x - x0, x1 - x) / len).coerceIn(0f, 1f))
        fun up(x: Float) = edge(x) - taper(x, 26 * k) *
            (5f + 1.9f * sin(x / (19 * k) + p1) + 0.9f * sin(x / (8.1f * k) + p2)) * k
        fun down(x: Float): Float {
            val l = lobes.firstOrNull { x < it.b } ?: lobes.last()
            val u = ((x - l.a) / (l.b - l.a) * 2 - 1).coerceIn(-1f, 1f)
            return edge(x) + taper(x, 14 * k) * (1.4f * k + l.d * sqrt(1 - u * u))
        }
        body.rewind()
        val step = max(1f, 0.8f * k)
        body.moveTo(x0, edge(x0))
        x = x0 + step
        while (x < x1) { body.lineTo(x, up(x)); x += step }
        body.lineTo(x1, edge(x1))
        x = x1 - step
        while (x > x0) { body.lineTo(x, down(x)); x -= step }
        body.close()
        // бурульки — лише праворуч від підпису картки, щоб не лізли на текст
        ice.rewind()
        lobes.filter { it.d > 3.2f * k && it.a > max(x0 + 12 * k, w * 0.45f) && it.b < x1 - 12 * k }.take(4).forEach { l ->
            val cx = (l.a + l.b) / 2
            val top = down(cx) - 2 * k
            val half = f(1.3f, 2f) * k
            ice.moveTo(cx - half, top)
            ice.lineTo(cx + half, top)
            ice.quadTo(cx + half * 0.35f, top + 4 * k, cx, top + f(6f, 9.5f) * k)
            ice.quadTo(cx - half * 0.35f, top + 4 * k, cx - half, top)
            ice.close()
        }
        fill.shader = LinearGradient(
            0f, -6 * k, 0f, 8 * k,
            intArrayOf(0xFFF7FBFF.toInt(), 0xFFDCEBFA.toInt(), 0xFF9DBCDF.toInt()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
        )
        icePaint.shader = LinearGradient(0f, 4 * k, 0f, 15 * k, 0xE6CFE6FB.toInt(), 0x667FB2E6, Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        if (built == 0) return
        c.save()
        c.translate(0f, 1.6f * k)
        c.drawPath(body, shade)
        c.restore()
        c.drawPath(ice, icePaint)
        c.drawPath(body, fill)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * Засніжений квартал: вікна й ліхтар горять, коли світло є; без світла — темно, лише кілька свічок.
 * zoom — масштаб сцени, fade — колір, у який переходить сніг донизу (фон під сценою).
 */
private class Town(ctx: Context, private val zoom: Float, private val fade: Int) : View(ctx) {

    var kind = Kind.UNKNOWN
        set(v) {
            if (v == field) return
            field = v
            invalidate()
        }

    private val k = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val path = Path()
    private val warm = glow(128, 0xFFFFC76B.toInt(), 0.02f)
    private val soft = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private class House(val x: Float, val cols: Int, val floors: Int, val seed: Long)

    override fun onDraw(c: Canvas) {
        // малюємо в «сцені» 384 dp завширшки й розтягуємо відстані (не самі будинки) на справжню ширину
        val z = k * zoom
        val w = width / z
        val s = w / 384f
        c.save()
        c.scale(z, z)
        val ground = height / z - 58
        // далекі будинки
        p.shader = null
        p.color = 0xFF11203A.toInt()
        for ((x, ww, h) in FAR) c.drawRect(x * s, ground - h, x * s + ww, ground + 10, p)
        if (kind == Kind.ON) spot(c, w / 2, ground - 6, min(w * 0.5f, ground), 0.22f)
        for (h in HOUSES) house(c, h, h.x * s, ground)
        lamp(c, 262 * s, ground + 8)
        snowField(c, w, ground, height / z)
        for ((x, h) in FIRS) fir(c, x * s, ground + 14, h)
        snowman(c, 205 * s, ground + 26)
        c.restore()
    }

    private fun spot(c: Canvas, x: Float, y: Float, rad: Float, a: Float) {
        soft.alpha = (a * 255).toInt()
        r.set(x - rad, y - rad, x + rad, y + rad)
        c.drawBitmap(warm, null, r, soft)
    }

    private fun house(c: Canvas, h: House, x: Float, ground: Float) {
        val px = 14f
        val py = 14.5f
        val ww = h.cols * px + 8
        val hh = h.floors * py + 9
        val top = ground - hh
        p.shader = LinearGradient(0f, top, 0f, ground, 0xFF22395C.toInt(), 0xFF192A46.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(x, top, x + ww, ground + 12, p)
        p.shader = null
        val rnd = Random(h.seed)
        for (f in 0 until h.floors) for (i in 0 until h.cols) {
            val dice = rnd.nextFloat()
            val tone = rnd.nextInt(WARM.size)
            val wx = x + 7 + i * px
            val wy = top + 8 + f * py
            val candle = dice < 0.06f
            p.color = when (kind) {
                Kind.ON -> if (dice < 0.66f) WARM[tone] else DARK_WIN
                Kind.OFF -> if (candle) 0xFFB9702C.toInt() else DARK_WIN
                Kind.UNKNOWN -> DARK_WIN
            }
            if (kind == Kind.OFF && candle) spot(c, wx + 4, wy + 6, 13f, 0.5f)
            r.set(wx, wy, wx + 8, wy + 9)
            c.drawRoundRect(r, 1f, 1f, p)
            // сніг на підвіконні
            p.color = 0x66DCEBFA
            c.drawRect(wx - 0.6f, wy + 9, wx + 8.6f, wy + 10.1f, p)
        }
        // сніг на даху
        path.rewind()
        path.moveTo(x - 2, top + 2.4f)
        var q = x - 2
        val n = (ww / 13).roundToInt()
        val step = (ww + 4) / n
        repeat(n) {
            path.quadTo(q + step / 2, top - 6f - rnd.nextFloat() * 3, q + step, top - 0.6f)
            q += step
        }
        path.lineTo(x + ww + 2, top + 2.4f)
        path.close()
        p.color = 0xFFD5E5F6.toInt()
        c.drawPath(path, p)
    }

    private fun lamp(c: Canvas, x: Float, base: Float) {
        val top = base - 58
        if (kind == Kind.ON) {
            path.rewind()
            path.moveTo(x + 11, top + 3)
            path.lineTo(x + 30, base + 6)
            path.lineTo(x - 10, base + 6)
            path.close()
            p.shader = LinearGradient(0f, top, 0f, base + 6, 0x66FFD98A, 0x00FFD98A, Shader.TileMode.CLAMP)
            c.drawPath(path, p)
            p.shader = null
            spot(c, x + 11, top + 2, 20f, 0.75f)
        }
        p.color = 0xFF0C1728.toInt()
        c.drawRect(x - 1, top, x + 1, base, p)
        c.drawRect(x - 1, top - 1, x + 12, top + 1, p)
        p.color = if (kind == Kind.ON) 0xFFFFE7B0.toInt() else 0xFF31486A.toInt()
        r.set(x + 7, top + 0.6f, x + 15, top + 3.6f)
        c.drawRoundRect(r, 1.5f, 1.5f, p)
        p.color = 0xFFD5E5F6.toInt()
        r.set(x + 5.5f, top - 3, x + 15.5f, top + 0.4f)
        c.drawRoundRect(r, 1.7f, 1.7f, p)
    }

    private fun snowField(c: Canvas, w: Float, ground: Float, h: Float) {
        fun hill(y: Float, a: Float, b: Float, top: Int, mid: Int) {
            path.rewind()
            path.moveTo(0f, y + a)
            path.cubicTo(w * 0.22f, y - 9, w * 0.36f, y + 11, w * 0.55f, y + b)
            path.cubicTo(w * 0.72f, y - 8, w * 0.86f, y + 6, w, y - a)
            path.lineTo(w, h)
            path.lineTo(0f, h)
            path.close()
            // до низу сніг розчиняється в ночі — під системною смугою не видно межі
            p.shader = LinearGradient(0f, y - 6, 0f, h, intArrayOf(top, mid, fade), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            c.drawPath(path, p)
            p.shader = null
        }
        hill(ground, 4f, 2f, 0xFF9DB9DA.toInt(), 0xFF4A6A95.toInt())
        hill(ground + 14, -3f, 6f, 0xFFD3E4F6.toInt(), 0xFF6F92BD.toInt())
    }

    private fun fir(c: Canvas, x: Float, base: Float, h: Float) {
        p.color = 0xFF1A2A33.toInt()
        c.drawRect(x - 1.8f, base - 6, x + 1.8f, base + 2, p)
        for (i in 0..2) {
            val b = base - 4 - i * h * 0.25f
            val t = b - h * 0.45f
            val half = h * (0.34f - i * 0.075f)
            path.rewind()
            path.moveTo(x, t)
            path.quadTo(x + half * 0.3f, (t + b) / 2, x + half, b)
            path.quadTo(x, b + 4.5f, x - half, b)
            path.quadTo(x - half * 0.3f, (t + b) / 2, x, t)
            p.color = FIR[i]
            c.drawPath(path, p)
            // сніг на гілках
            path.rewind()
            path.moveTo(x, t - 0.8f)
            path.quadTo(x + half * 0.28f, (t + b) / 2 - 1, x + half * 0.82f, b - 2.4f)
            path.quadTo(x + half * 0.45f, b - 4.5f, x + half * 0.22f, (t + b) / 2 + 2.5f)
            path.quadTo(x, (t + b) / 2 - 1, x - half * 0.3f, (t + b) / 2 + 1)
            path.quadTo(x - half * 0.16f, (t + b) / 2 - 2, x, t - 0.8f)
            p.color = 0xFFD9E8F7.toInt()
            c.drawPath(path, p)
        }
    }

    private fun snowman(c: Canvas, x: Float, base: Float) {
        fun ball(y: Float, rad: Float) {
            p.shader = RadialGradient(x - rad * 0.35f, y - rad * 0.4f, rad * 1.7f, 0xFFFFFFFF.toInt(), 0xFFA9C4E2.toInt(), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, rad, p)
            p.shader = null
        }
        ball(base - 8, 10.5f)
        ball(base - 23, 8f)
        p.color = 0xFFE0564B.toInt() // шарф
        r.set(x - 6.6f, base - 31.6f, x + 6.6f, base - 28f)
        c.drawRoundRect(r, 1.8f, 1.8f, p)
        c.drawRect(x + 2.4f, base - 29.5f, x + 5.4f, base - 20.5f, p)
        ball(base - 35, 6.2f)
        p.color = 0xFF16233A.toInt()
        c.drawCircle(x - 2.2f, base - 36.4f, 0.95f, p)
        c.drawCircle(x + 2.2f, base - 36.4f, 0.95f, p)
        c.drawCircle(x, base - 24.5f, 0.95f, p)
        c.drawCircle(x, base - 20.5f, 0.95f, p)
        p.color = 0xFFFF9B45.toInt() // морквина
        path.rewind()
        path.moveTo(x - 0.4f, base - 35.4f)
        path.lineTo(x + 7f, base - 33.6f)
        path.lineTo(x - 0.4f, base - 33.2f)
        path.close()
        c.drawPath(path, p)
        p.color = 0xFF6B5140.toInt() // руки-гілки
        p.strokeWidth = 1.3f
        c.drawLine(x - 7, base - 25, x - 16, base - 31, p)
        c.drawLine(x + 7, base - 25, x + 16, base - 30, p)
    }

    private companion object {
        val WARM = intArrayOf(0xFFFFD27A.toInt(), 0xFFFFE2A6.toInt(), 0xFFFFBC5E.toInt(), 0xFFFFD27A.toInt(), 0xFFFFE2A6.toInt(), 0xFFFFBC5E.toInt(), 0xFFFFD27A.toInt(), 0xFFA9CCFF.toInt())
        val DARK_WIN = 0xFF0E1A2E.toInt()
        val FIR = intArrayOf(0xFF1C4A4B.toInt(), 0xFF225656.toInt(), 0xFF286261.toInt())
        val FAR = listOf(
            Triple(-6f, 34f, 62f), Triple(40f, 26f, 104f), Triple(96f, 40f, 84f), Triple(176f, 30f, 112f),
            Triple(250f, 44f, 92f), Triple(306f, 26f, 128f), Triple(356f, 40f, 74f),
        )
        val HOUSES = listOf(House(16f, 4, 8, 3), House(104f, 8, 5, 11), House(296f, 4, 9, 23))
        val FIRS = listOf(6f to 50f, 92f to 40f, 238f to 36f, 372f to 58f)
    }
}
