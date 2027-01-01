package com.sbbey.motionphoto

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import kotlin.math.max

/**
 * 轻量流式换行容器，替代 Material ChipGroup 以实现零额外依赖的多行筛选胶囊排列。
 */
class FlowRowLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ViewGroup(context, attrs, defStyleAttr) {

    private val gapPx = (8f * resources.displayMetrics.density).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val childWidthSpec = if (widthMode == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        } else {
            MeasureSpec.makeMeasureSpec(maxWidth.coerceAtLeast(0), MeasureSpec.AT_MOST)
        }

        var rowW = 0
        var rowH = 0
        var totalH = paddingTop + paddingBottom
        var usedW = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            child.measure(childWidthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val cw = child.measuredWidth
            val ch = child.measuredHeight

            if (rowW > 0 && widthMode != MeasureSpec.UNSPECIFIED && rowW + gapPx + cw > maxWidth) {
                totalH += rowH + gapPx
                usedW = max(usedW, rowW)
                rowW = cw
                rowH = ch
            } else {
                rowW = if (rowW == 0) cw else rowW + gapPx + cw
                rowH = max(rowH, ch)
            }
        }
        if (rowH > 0) {
            totalH += rowH
            usedW = max(usedW, rowW)
        }

        setMeasuredDimension(
            resolveSize(usedW + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(totalH, heightMeasureSpec)
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxRight = r - l - paddingRight
        var x = paddingLeft
        var y = paddingTop
        var rowH = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x > paddingLeft && x + cw > maxRight) {
                x = paddingLeft
                y += rowH + gapPx
                rowH = 0
            }
            child.layout(x, y, x + cw, y + ch)
            x += cw + gapPx
            rowH = max(rowH, ch)
        }
    }
}
