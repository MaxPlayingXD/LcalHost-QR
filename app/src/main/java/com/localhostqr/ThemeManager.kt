package com.localhostqr

import android.content.Context

/**
 * Gestor de tema: variantes Oscuro / AMOLED / Claro y color de acento.
 * Aplica la paleta sobre las propiedades mutables de LhrTheme y guarda la
 * elección en preferencias. Las pantallas se recrean para redibujarse.
 */
object ThemeManager {
    const val PREF_THEME = "app_theme" // "dark" | "amoled" | "light"
    const val PREF_ACCENT = "app_accent" // índice en ACCENTS

    class Accent(val key: String, val rgb: Int)

    val ACCENTS = listOf(
        Accent("green", android.graphics.Color.rgb(62, 207, 142)),
        Accent("blue", android.graphics.Color.rgb(96, 165, 250)),
        Accent("purple", android.graphics.Color.rgb(167, 139, 250)),
        Accent("orange", android.graphics.Color.rgb(251, 146, 60)),
        Accent("pink", android.graphics.Color.rgb(244, 114, 182)),
        Accent("red", android.graphics.Color.rgb(248, 113, 113))
    )

    fun currentTheme(context: Context): String =
        context.getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(PREF_THEME, "dark") ?: "dark"

    fun currentAccent(context: Context): Int =
        context.getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getInt(PREF_ACCENT, 0).coerceIn(0, ACCENTS.size - 1)

    fun setTheme(context: Context, value: String) {
        context.getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().putString(PREF_THEME, value).apply()
        apply(context)
    }

    fun setAccent(context: Context, index: Int) {
        context.getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().putInt(PREF_ACCENT, index.coerceIn(0, ACCENTS.size - 1)).apply()
        apply(context)
    }

    /** Escribe la paleta elegida en las propiedades de LhrTheme. */
    fun apply(context: Context) {
        val prefs = context.getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val theme = prefs.getString(PREF_THEME, "dark") ?: "dark"
        val accent = ACCENTS[prefs.getInt(PREF_ACCENT, 0).coerceIn(0, ACCENTS.size - 1)].rgb
        when (theme) {
            "amoled" -> {
                LhrTheme.BACKGROUND = android.graphics.Color.BLACK
                LhrTheme.SURFACE = android.graphics.Color.rgb(8, 10, 9)
                LhrTheme.SURFACE_RAISED = android.graphics.Color.rgb(16, 20, 18)
                LhrTheme.BORDER = android.graphics.Color.rgb(44, 54, 48)
                LhrTheme.TEXT = android.graphics.Color.rgb(240, 244, 242)
                LhrTheme.MUTED = android.graphics.Color.rgb(150, 162, 154)
                LhrTheme.DRAWER_BG = android.graphics.Color.rgb(10, 13, 11)
                LhrTheme.DRAWER_ACTIVE = android.graphics.Color.rgb(24, 34, 29)
                LhrTheme.PRIMARY_BUTTON = android.graphics.Color.rgb(235, 241, 237)
                LhrTheme.ON_TINT = android.graphics.Color.rgb(12, 22, 17)
            }
            "light" -> {
                LhrTheme.BACKGROUND = android.graphics.Color.rgb(243, 246, 244)
                LhrTheme.SURFACE = android.graphics.Color.rgb(255, 255, 255)
                LhrTheme.SURFACE_RAISED = android.graphics.Color.rgb(235, 241, 238)
                LhrTheme.BORDER = android.graphics.Color.rgb(196, 207, 201)
                LhrTheme.TEXT = android.graphics.Color.rgb(20, 27, 23)
                LhrTheme.MUTED = android.graphics.Color.rgb(88, 102, 94)
                LhrTheme.DRAWER_BG = android.graphics.Color.rgb(252, 253, 252)
                LhrTheme.DRAWER_ACTIVE = android.graphics.Color.rgb(214, 233, 224)
                LhrTheme.PRIMARY_BUTTON = android.graphics.Color.rgb(17, 24, 20)
                LhrTheme.ON_TINT = android.graphics.Color.rgb(245, 250, 247)
            }
            else -> {
                LhrTheme.BACKGROUND = android.graphics.Color.rgb(16, 20, 18)
                LhrTheme.SURFACE = android.graphics.Color.rgb(23, 28, 25)
                LhrTheme.SURFACE_RAISED = android.graphics.Color.rgb(32, 39, 35)
                LhrTheme.BORDER = android.graphics.Color.rgb(52, 63, 57)
                LhrTheme.TEXT = android.graphics.Color.rgb(243, 246, 244)
                LhrTheme.MUTED = android.graphics.Color.rgb(176, 186, 179)
                LhrTheme.DRAWER_BG = android.graphics.Color.rgb(24, 30, 26)
                LhrTheme.DRAWER_ACTIVE = android.graphics.Color.rgb(36, 48, 41)
                LhrTheme.PRIMARY_BUTTON = android.graphics.Color.rgb(235, 241, 237)
                LhrTheme.ON_TINT = android.graphics.Color.rgb(12, 22, 17)
            }
        }
        LhrTheme.ACCENT = accent
        LhrTheme.ACCENT_DARK = shade(accent, 0.22f)
        LhrTheme.SCRIM = android.graphics.Color.argb(178, 0, 0, 0)
        // El editor de código y la consola mantienen fondo oscuro estable en todos los temas.
        LhrTheme.WARNING = android.graphics.Color.rgb(236, 184, 92)
        LhrTheme.DANGER = if (theme == "light") android.graphics.Color.rgb(214, 69, 69)
        else android.graphics.Color.rgb(246, 116, 116)
    }

    private fun shade(color: Int, factor: Float): Int {
        val r = ((android.graphics.Color.red(color) * factor).toInt()).coerceIn(0, 255)
        val g = ((android.graphics.Color.green(color) * factor).toInt()).coerceIn(0, 255)
        val b = ((android.graphics.Color.blue(color) * factor).toInt()).coerceIn(0, 255)
        return android.graphics.Color.rgb(r, g, b)
    }
}
