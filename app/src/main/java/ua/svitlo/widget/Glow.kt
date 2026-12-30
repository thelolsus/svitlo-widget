// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.app.Activity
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
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import kotlin.math.cos
import kotlin.math.sin

/** Вигляд екранів у стилі іконки: темно-синє небо, тонкі золоті дуги в кутку й скляна куля, що світиться, коли є світло. */
object Glow {

    /** Після setContentView. arcs = false — узимку, коли вгорі висить гірлянда. */
    fun dress(a: Activity, arcs: Boolean = true) {
        val scroll = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val sky = Sky(scroll, intArrayOf(a.col(R.color.bg_top), a.col(R.color.bg), a.col(R.color.bg_low)), arcs)
        scroll.background = sky
        if (!arcs) return
        // дуги їдуть угору разом із заголовком, а небо стоїть на місці
        val onScroll = ViewTreeObserver.OnScrollChangedListener { sky.scrolled() }
        scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnScrollChangedListener(onScroll)
            override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnScrollChangedListener(onScroll)
        })
    }
}

private const val GOLD = 0xFFF3CD8C.toInt()
private const val STEEL = 0xFF7FA3D6.toInt()

private fun clear(c: Int) = c and 0x00FFFFFF

/** Фігура, яку малюємо самі: прозорість і фільтри не потрібні. */
abstract class Painted internal constructor() : Drawable() {
    override fun setAlpha(a: Int) = Unit
    override fun setColorFilter(f: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Фон екрана: перехід кольору на всю висоту і, за потреби, дуги з вузлами у правому верхньому кутку. */
private class Sky(private val scroll: View, private val colors: IntArray, private val arcs: Boolean) : Painted() {

    private val k = scroll.resources.displayMetrics.density
    /** Де дуги намальовано востаннє. */
    private var drawnAt = 0

    fun scrolled() {
        val y = scroll.scrollY
        if (y != drawnAt && minOf(y, drawnAt) < REACH * k) invalidateSelf() // обидва рази за краєм — малювати нічого
    }

    private val back = Paint()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * k }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 9 * k, 0x80FFD58A.toInt(), 0x00FFD58A, Shader.TileMode.CLAMP)
    }
    private val box = RectF()

    override fun onBoundsChange(b: Rect) {
        back.shader = LinearGradient(0f, 0f, b.width() * 0.12f, b.height().toFloat(), colors, floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        c.drawRect(bounds, back)
        drawnAt = scroll.scrollY
        if (!arcs || drawnAt >= REACH * k) return
        c.save()
        c.translate(bounds.right + 20 * k, bounds.top + 34 * k - drawnAt)
        arc(c, 150f, 60f, 200f, GOLD)
        arc(c, 128f, 95f, 170f, STEEL)
        arc(c, 128f, 176f, 215f, GOLD)
        arc(c, 104f, 50f, 130f, GOLD)
        arc(c, 104f, 138f, 200f, STEEL)
        node(c, 150f, 150f)
        node(c, 128f, 120f)
        node(c, 104f, 165f)
        c.restore()
    }

    private fun arc(c: Canvas, r: Float, from: Float, to: Float, color: Int) {
        line.color = clear(color) or 0x78000000
        box.set(-r * k, -r * k, r * k, r * k)
        c.drawArc(box, from, to - from, false, line)
    }

    private fun node(c: Canvas, r: Float, deg: Float) {
        val a = Math.toRadians(deg.toDouble())
        c.save()
        c.translate(r * k * cos(a).toFloat(), r * k * sin(a).toFloat())
        c.drawCircle(0f, 0f, 9 * k, halo)
        dot.color = 0x99FFE9BF.toInt()
        c.drawCircle(0f, 0f, 2.1f * k, dot)
        c.restore()
    }

    private companion object {
        /** Нижче за стільки dp від верху дуг уже немає. */
        const val REACH = 200
    }
}

/**
 * Куля з іконки замість лампочки: є світло — горить, немає — згасла, невідомо — ледь тепла.
 * rim — тонке кільце довкола (у віджеті його роль грає коло графіка).
 * Сяйво трохи ширше за саму кулю, тому в батьків має бути clipChildren="false".
 */
class Orb(private val kind: Kind, private val rim: Boolean = true) : Painted() {

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wave = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val box = RectF()

    init {
        val glass = when (kind) {
            Kind.ON -> intArrayOf(0xFFFFF3CF.toInt(), 0xFFFFD27A.toInt(), 0xFF6F6244.toInt(), 0xFF2B3A4A.toInt())
            Kind.OFF -> intArrayOf(0xFF33445F.toInt(), 0xFF263650.toInt(), 0xFF1B2942.toInt(), 0xFF15223A.toInt())
            Kind.UNKNOWN -> intArrayOf(0xFFB39D6E.toInt(), 0xFF6B6350.toInt(), 0xFF33405A.toInt(), 0xFF1B2A45.toInt())
        }
        // малюємо в полі 60×60 із центром у нулі
        fill.shader = RadialGradient(0f, 0f, 22f, glass, floatArrayOf(0f, 0.22f, 0.6f, 1f), Shader.TileMode.CLAMP)
        halo.shader = RadialGradient(0f, 0f, 41f, intArrayOf(0xA6FFC766.toInt(), 0x4DFFC766, 0x00FFC766), floatArrayOf(0.35f, 0.62f, 1f), Shader.TileMode.CLAMP)
        path.moveTo(-21.5f, 3f)
        path.cubicTo(-13f, 10f, -6f, 5f, 0f, 0f)
        path.cubicTo(6f, -5f, 13f, -10f, 21.5f, -3f)
    }

    override fun draw(c: Canvas) {
        val on = kind == Kind.ON
        c.save()
        c.translate(bounds.exactCenterX(), bounds.exactCenterY())
        val z = minOf(bounds.width(), bounds.height()) / 60f
        c.scale(z, z)
        if (on) c.drawCircle(0f, 0f, 41f, halo)
        // кільце з восьми відрізків, як в іконці
        ring.strokeWidth = 1.1f
        ring.color = if (on) 0x99F0CB8C.toInt() else 0x666D83A8
        box.set(-28.5f, -28.5f, 28.5f, 28.5f)
        if (rim) for (i in 0 until 8) c.drawArc(box, i * 45f + 4, 37f, false, ring)
        c.drawCircle(0f, 0f, 22f, fill)
        ring.color = if (on) 0xCCFFDF9F.toInt() else 0x807388AB.toInt()
        c.drawCircle(0f, 0f, 22f, ring)
        wave.strokeWidth = 1.5f
        wave.color = if (on) 0xF2FFE2A3.toInt() else 0x8C7388AB.toInt()
        c.drawPath(path, wave)
        c.restore()
    }
}
