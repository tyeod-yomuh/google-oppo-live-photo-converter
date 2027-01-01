package com.sbbey.motionphoto

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ImageSpan
import android.widget.Button
import android.widget.TextView

/**
 * 原生 Material 3 Expressive 胶囊控件渲染辅助工具（零 Material Components / AppCompat 依赖）。
 */
object UiKit {

    fun stylePillButton(
        btn: Button,
        bgColor: Int,
        fgColor: Int,
        iconRes: Int = 0,
        iconDp: Int = 18,
        radiusDp: Float = 26f,
        labelOverride: String? = null
    ) {
        val density = btn.resources.displayMetrics.density
        val shape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(bgColor)
        }
        val rippleColor = if (isLightColor(bgColor)) 0x22000000 else 0x33FFFFFF
        btn.background = RippleDrawable(ColorStateList.valueOf(rippleColor), shape, null)
        btn.setTextColor(fgColor)
        val label = labelOverride ?: btn.text.toString().trimStart()
        setPillLabel(btn, label, fgColor, iconRes, iconDp)
    }

    fun setPillLabel(
        btn: Button,
        label: String,
        fgColor: Int,
        iconRes: Int = 0,
        iconDp: Int = 18
    ) {
        if (iconRes == 0) {
            btn.text = label
            return
        }
        val d = btn.context.getDrawable(iconRes)?.mutate()
        if (d == null) {
            btn.text = label
            return
        }
        val sizePx = (iconDp * btn.resources.displayMetrics.density).toInt()
        d.setBounds(0, 0, sizePx, sizePx)
        d.setTint(fgColor)
        val ssb = SpannableStringBuilder("  $label")
        ssb.setSpan(CenteredImageSpan(d), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        btn.text = ssb
    }

    fun styleStatusChip(tv: TextView, label: String, bgColor: Int, fgColor: Int) {
        val density = tv.resources.displayMetrics.density
        tv.text = label
        tv.setTextColor(fgColor)
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            setColor(bgColor)
        }
    }

    fun styleFilterChip(tv: TextView, selected: Boolean, baseLabel: String) {
        val ctx = tv.context
        val d = tv.resources.displayMetrics.density
        val ph = (14f * d).toInt()
        val pv = (7f * d).toInt()
        tv.setPadding(ph, pv, ph, pv)
        tv.textSize = 13f
        tv.isSingleLine = true

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * d
            if (selected) {
                setColor(ThemeHelper.resolveThemeColor(ctx, R.attr.colorPrimaryContainer))
            } else {
                setColor(ThemeHelper.resolveThemeColor(ctx, R.attr.colorSurface))
                setStroke((1f * d).toInt().coerceAtLeast(1), ThemeHelper.resolveThemeColor(ctx, R.attr.colorOutline))
            }
        }
        val rippleColor = if (selected) 0x22000000 else 0x18000000
        tv.background = RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null)
        tv.setTextColor(
            ThemeHelper.resolveThemeColor(
                ctx,
                if (selected) R.attr.colorOnPrimaryContainer else R.attr.colorOnSurfaceVariant
            )
        )
        tv.text = if (selected) "✓ $baseLabel" else baseLabel
    }

    private fun isLightColor(color: Int): Boolean {
        val luma = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return luma >= 150.0
    }

    private class CenteredImageSpan(drawable: Drawable) : ImageSpan(drawable) {
        override fun draw(
            canvas: Canvas,
            text: CharSequence,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint
        ) {
            val d = drawable
            val fm = paint.fontMetricsInt
            val transY = y + (fm.descent + fm.ascent) / 2 - d.bounds.height() / 2
            canvas.save()
            canvas.translate(x, transY.toFloat())
            d.draw(canvas)
            canvas.restore()
        }
    }
}
