package com.sbbey.motionphoto

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager

/**
 * 统一的主题、动态取色、液态玻璃与系统状态栏/导航栏安全边距辅助工具（纯原生 SDK，无 AndroidX 依赖）。
 */
object ThemeHelper {

    fun applyTheme(activity: Activity) {
        val prefs = activity.getSharedPreferences(SettingsActivity.PREFS, Context.MODE_PRIVATE)
        val theme = prefs.getString(SettingsActivity.KEY_THEME, "system") ?: "system"
        val themeId = when (theme) {
            "blue" -> R.style.AppTheme
            "purple" -> R.style.AppThemePurple
            "green" -> R.style.AppThemeGreen
            "pink" -> R.style.AppThemePink
            else -> R.style.AppThemeDynamic
        }
        activity.setTheme(themeId)
    }

    fun applyEdgeToEdge(activity: Activity, rootView: View) {
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = activity.window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            activity.window.attributes = lp
        }
        if (Build.VERSION.SDK_INT >= 30) {
            activity.window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            activity.window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }

        val initLeft = rootView.paddingLeft
        val initTop = rootView.paddingTop
        val initRight = rootView.paddingRight
        val initBottom = rootView.paddingBottom

        rootView.setOnApplyWindowInsetsListener { v, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                left = bars.left
                top = bars.top
                right = bars.right
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                val sysL = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                val sysT = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val sysR = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                val sysB = insets.systemWindowInsetBottom
                if (Build.VERSION.SDK_INT >= 28) {
                    val cutout = insets.displayCutout
                    left = maxOf(sysL, cutout?.safeInsetLeft ?: 0)
                    top = maxOf(sysT, cutout?.safeInsetTop ?: 0)
                    right = maxOf(sysR, cutout?.safeInsetRight ?: 0)
                    bottom = maxOf(sysB, cutout?.safeInsetBottom ?: 0)
                } else {
                    left = sysL
                    top = sysT
                    right = sysR
                    bottom = sysB
                }
            }
            v.setPadding(
                initLeft + left,
                initTop + top,
                initRight + right,
                initBottom + bottom
            )
            insets
        }
        rootView.requestApplyInsets()
    }

    fun applyLiquidGlass(activity: Activity, cards: List<View>, enabled: Boolean) {
        val density = activity.resources.displayMetrics.density
        val radiusPx = 24f * density
        if (enabled) {
            val dark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            val surface = activity.getColor(
                if (dark) R.color.liquid_glass_surface_dark else R.color.liquid_glass_surface
            )
            val stroke = activity.getColor(
                if (dark) R.color.liquid_glass_stroke_dark else R.color.liquid_glass_stroke
            )
            val strokeWidth = activity.resources.getDimensionPixelSize(R.dimen.liquid_glass_stroke)
            for (card in cards) {
                card.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(surface)
                    setStroke(strokeWidth, stroke)
                }
            }
        } else {
            val surfaceColor = resolveThemeColor(activity, R.attr.colorSurface)
            val outlineColor = resolveThemeColor(activity, R.attr.colorOutlineVariant)
            val hairline = (1f * density).toInt().coerceAtLeast(1)
            for (card in cards) {
                card.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(surfaceColor)
                    setStroke(hairline, outlineColor)
                }
            }
        }
    }

    fun resolveThemeColor(context: Context, attrRes: Int): Int {
        val tv = TypedValue()
        context.theme.resolveAttribute(attrRes, tv, true)
        return if (tv.resourceId != 0) context.getColor(tv.resourceId) else tv.data
    }
}
