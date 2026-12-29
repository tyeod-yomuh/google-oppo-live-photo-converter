package com.sbbey.motionphoto

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors

/**
 * 统一的主题、动态取色、液态玻璃与系统状态栏/导航栏安全边距辅助工具。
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
        if (theme == "system" && DynamicColors.isDynamicColorAvailable()) {
            DynamicColors.applyToActivityIfAvailable(activity)
        }
    }

    fun applyEdgeToEdge(activity: Activity, rootView: View) {
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = activity.window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            activity.window.attributes = lp
        }
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val initLeft = rootView.paddingLeft
        val initTop = rootView.paddingTop
        val initRight = rootView.paddingRight
        val initBottom = rootView.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(
                initLeft + bars.left,
                initTop + bars.top,
                initRight + bars.right,
                initBottom + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(rootView)
    }

    fun applyLiquidGlass(activity: Activity, cards: List<MaterialCardView>, enabled: Boolean) {
        if (enabled) {
            val dark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            val surface = ContextCompat.getColor(
                activity, if (dark) R.color.liquid_glass_surface_dark else R.color.liquid_glass_surface
            )
            val stroke = ContextCompat.getColor(
                activity, if (dark) R.color.liquid_glass_stroke_dark else R.color.liquid_glass_stroke
            )
            val strokeWidth = activity.resources.getDimensionPixelSize(R.dimen.liquid_glass_stroke)
            for (card in cards) {
                card.setCardBackgroundColor(surface)
                card.strokeColor = stroke
                card.strokeWidth = strokeWidth
            }
        } else {
            val surfaceColor = resolveThemeColor(activity, com.google.android.material.R.attr.colorSurface)
            val outlineColor = resolveThemeColor(activity, com.google.android.material.R.attr.colorOutlineVariant)
            val hairline = (1f * activity.resources.displayMetrics.density).toInt().coerceAtLeast(1)
            for (card in cards) {
                card.setCardBackgroundColor(surfaceColor)
                card.strokeColor = outlineColor
                card.strokeWidth = hairline
            }
        }
    }

    fun resolveThemeColor(context: Context, attrRes: Int): Int {
        val tv = TypedValue()
        context.theme.resolveAttribute(attrRes, tv, true)
        return if (tv.resourceId != 0) ContextCompat.getColor(context, tv.resourceId) else tv.data
    }
}
