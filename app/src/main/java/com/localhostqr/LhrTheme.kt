package com.localhostqr

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.Button
import android.widget.EditText

/**
 * Shared Supabase-inspired mobile dashboard palette: charcoal surfaces,
 * understated borders, readable secondary text and restrained green accents.
 */
object LhrTheme {
    val BACKGROUND = Color.rgb(17, 19, 18)
    val SURFACE = Color.rgb(24, 28, 26)
    val SURFACE_RAISED = Color.rgb(31, 36, 33)
    val BORDER = Color.rgb(48, 56, 51)
    val TEXT = Color.rgb(237, 239, 237)
    val MUTED = Color.rgb(157, 167, 160)
    val ACCENT = Color.rgb(62, 207, 142)
    val ACCENT_DARK = Color.rgb(16, 46, 33)
    val DANGER = Color.rgb(241, 104, 104)

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun panel(context: Context, raised: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            setColor(if (raised) SURFACE_RAISED else SURFACE)
            cornerRadius = dp(context, 14).toFloat()
            setStroke(dp(context, 1), BORDER)
        }

    fun field(context: Context): GradientDrawable =
        GradientDrawable().apply {
            setColor(SURFACE_RAISED)
            cornerRadius = dp(context, 10).toFloat()
            setStroke(dp(context, 1), BORDER)
        }

    fun styleButton(context: Context, button: Button, primary: Boolean = false) {
        button.isAllCaps = false
        button.textSize = 14f
        button.setPadding(dp(context, 16), dp(context, 11), dp(context, 16), dp(context, 11))
        button.background = GradientDrawable().apply {
            setColor(if (primary) ACCENT_DARK else SURFACE_RAISED)
            cornerRadius = dp(context, 10).toFloat()
            setStroke(dp(context, 1), if (primary) ACCENT else BORDER)
        }
        button.setTextColor(if (primary) ACCENT else TEXT)
        button.minHeight = dp(context, 44)
        button.stateListAnimator = null
    }

    fun styleEdit(context: Context, edit: EditText) {
        edit.setTextColor(TEXT)
        edit.setHintTextColor(MUTED)
        edit.background = field(context)
        edit.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
    }
}
