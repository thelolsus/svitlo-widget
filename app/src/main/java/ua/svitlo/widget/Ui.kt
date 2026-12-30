// Copyright (C) 2026 thelolsus — https://github.com/thelolsus/svitlo-widget
// SPDX-License-Identifier: GPL-3.0-only
package ua.svitlo.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.widget.TextView

/** Дрібні помічники вигляду застосунку: векторні значки в кнопках і кольорові позначки ✓ ✗ ⚠. */
object Ui {
    const val GREEN = 0xFF4ADE80.toInt()
    const val RED = 0xFFF87171.toInt()
    const val AMBER = 0xFFFBBF24.toInt()
    /** Золото з іконки: значки в кнопках і вибране. Для стану світла не вживаємо. */
    const val GOLD = 0xFFF6CD84.toInt()

    /** Символ, замість якого малюється значок. Не пробіл: самотній пробіл Android не малює. */
    private const val MARK = "\uFFFC"

    /** Значок у рядку тексту, вирівняний по середині рядка (ImageSpan так уміє лише з Android 10). */
    private class IconSpan(private val d: Drawable, private val gap: Int) : ReplacementSpan() {
        override fun getSize(p: Paint, t: CharSequence?, s: Int, e: Int, fm: Paint.FontMetricsInt?): Int {
            // без цього рядок лише зі значка має нульову висоту — і значок не малюється
            if (fm != null) p.getFontMetricsInt(fm)
            return d.bounds.width() + gap
        }

        override fun draw(c: Canvas, t: CharSequence?, s: Int, e: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
            val fm = p.fontMetrics
            c.save()
            c.translate(x, y + (fm.ascent + fm.descent) / 2 - d.bounds.height() / 2f)
            d.draw(c)
            c.restore()
        }
    }

    private fun span(tv: TextView, res: Int, color: Int, sizeDp: Int, gapDp: Int): IconSpan {
        val k = tv.resources.displayMetrics.density
        val d = tv.context.getDrawable(res)!!.mutate()
        d.setColorFilter(color, PorterDuff.Mode.SRC_IN)
        d.setBounds(0, 0, (sizeDp * k).toInt(), (sizeDp * k).toInt())
        return IconSpan(d, (gapDp * k).toInt())
    }

    /** Текст зі значком перед ним (і, за потреби, ще одним після). */
    fun icon(tv: TextView, res: Int, text: String, color: Int = tv.currentTextColor, size: Int = 18, after: Int = 0) {
        val sb = SpannableStringBuilder()
        sb.append(MARK).setSpan(span(tv, res, color, size, if (text.isEmpty()) 0 else 8), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append(text)
        if (after != 0) {
            sb.append(MARK)
            sb.setSpan(span(tv, after, tv.currentTextColor, size, 0), sb.length - 1, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        tv.text = sb
    }

    /** Фарбує позначки: ✓ зелена, ✗ червона, ⚠ і ⏸ жовті. */
    fun marks(text: CharSequence): CharSequence {
        val sb = SpannableStringBuilder(text)
        for (i in sb.indices) {
            val c = when (sb[i]) { '✓' -> GREEN; '✗' -> RED; '⚠', '⏸' -> AMBER; else -> continue }
            sb.setSpan(ForegroundColorSpan(c), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }
}
