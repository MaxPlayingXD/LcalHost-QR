package com.localhostqr

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Ajustes: tema (oscuro/AMOLED/claro), color de acento, idioma ES/EN,
 * bloqueo de la app y explicación del autoarranque.
 */
class SettingsActivity : Activity() {
    companion object {
        const val PREF_APP_LOCK = "app_lock_enabled"
    }

    private lateinit var lockCheck: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND
        ThemeManager.apply(this)
        I18n.init(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }

        // ── Apariencia ────────────────────────────────────────
        val appearance = LhrTheme.card(this, I18n.t("se.appearance"))
        appearance.addView(LhrTheme.sectionLabel(this, I18n.t("se.theme")))
        val themes = listOf(
            Triple("dark", I18n.t("se.themeDark"), LhrTheme.ButtonStyle.SECONDARY),
            Triple("amoled", I18n.t("se.themeAmoled"), LhrTheme.ButtonStyle.SECONDARY),
            Triple("light", I18n.t("se.themeLight"), LhrTheme.ButtonStyle.SECONDARY)
        )
        appearance.addView(LhrTheme.row(this, *themes.map { theme ->
            Button(this).apply {
                text = theme.second
                textSize = 12.5f
                LhrTheme.styleButton(this@SettingsActivity, this, theme.third)
                minHeight = dp(40)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) }
                setOnClickListener {
                    ThemeManager.setTheme(this@SettingsActivity, theme.first)
                    Toast.makeText(this@SettingsActivity, I18n.t("se.applied"), Toast.LENGTH_SHORT).show()
                    recreate()
                }
            }
        }.toTypedArray()))
        val currentTheme = ThemeManager.currentTheme(this)
        themes.filter { it.first == currentTheme }.forEach { theme ->
            appearance.addView(LhrTheme.label(this, "→ " + theme.second))
        }

        appearance.addView(LhrTheme.sectionLabel(this, I18n.t("se.accent")))
        val accentRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ThemeManager.ACCENTS.forEachIndexed { index, accent ->
            val swatch = Button(this).apply {
                textSize = 11f
                isAllCaps = false
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(accent.rgb)
                    setStroke(dp(2), if (ThemeManager.currentAccent(this@SettingsActivity) == index) LhrTheme.TEXT else LhrTheme.BORDER)
                }
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) }
                setOnClickListener {
                    ThemeManager.setAccent(this@SettingsActivity, index)
                    Toast.makeText(this@SettingsActivity, I18n.t("se.applied"), Toast.LENGTH_SHORT).show()
                    recreate()
                }
            }
            accentRow.addView(swatch)
        }
        appearance.addView(accentRow)
        content.addView(appearance, margins())

        // ── Idioma ────────────────────────────────────────────
        val languageCard = LhrTheme.card(this, I18n.t("se.language"))
        languageCard.addView(LhrTheme.row(this,
            languageButton(I18n.t("se.langSystem"), "system"),
            languageButton(I18n.t("se.spanish"), "es"),
            languageButton(I18n.t("se.english"), "en")))
        languageCard.addView(LhrTheme.label(this, "→ " + when (I18n.current(this)) {
            "es" -> I18n.t("se.spanish")
            "en" -> I18n.t("se.english")
            else -> I18n.t("se.langSystem")
        }))
        content.addView(languageCard, margins())

        // ── Seguridad ─────────────────────────────────────────
        val security = LhrTheme.card(this, I18n.t("se.security"))
        lockCheck = LhrTheme.check(this, I18n.t("se.appLock"))
        lockCheck.isChecked = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
            .getBoolean(PREF_APP_LOCK, false)
        lockCheck.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                val manager = getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager
                if (!manager.isDeviceSecure) {
                    lockCheck.isChecked = false
                    Toast.makeText(this, I18n.t("se.lockNeedDeviceSecure"), Toast.LENGTH_LONG).show()
                    return@setOnCheckedChangeListener
                }
            }
            getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
                .edit().putBoolean(PREF_APP_LOCK, checked).apply()
            Toast.makeText(this, I18n.t(if (checked) "se.lockEnabled" else "se.lockDisabled"), Toast.LENGTH_SHORT).show()
        }
        security.addView(lockCheck)
        security.addView(LhrTheme.label(this, I18n.t("se.appLockHint")))
        content.addView(security, margins())

        // ── Autoarranque ──────────────────────────────────────
        val autostart = LhrTheme.card(this, I18n.t("se.autostart"))
        autostart.addView(LhrTheme.label(this, I18n.t("se.autostartHint")))
        val autostartProjects = ProjectLauncher.loadAll(this).filter { it.autostart }
        autostart.addView(LhrTheme.label(this,
            if (autostartProjects.isEmpty()) "· " + I18n.t("boot.none")
            else autostartProjects.joinToString("\n") { "· " + it.name }))
        content.addView(autostart, margins())

        // ── Acerca de ─────────────────────────────────────────
        val about = LhrTheme.card(this, I18n.t("se.about"))
        about.addView(LhrTheme.label(this, I18n.tf("se.aboutBody", "2.3.0", 12)))
        content.addView(about, margins())

        val scroll = ScrollView(this)
        scroll.addView(content)
        LhrDrawer.install(this, I18n.t("se.title"), LhrDrawer.Section.SETTINGS, scroll)
    }

    private fun languageButton(value: String, code: String): Button = Button(this).apply {
        text = value
        textSize = 12.5f
        LhrTheme.styleButton(this@SettingsActivity, this, LhrTheme.ButtonStyle.SECONDARY)
        minHeight = dp(40)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) }
        setOnClickListener {
            I18n.setLanguage(this@SettingsActivity, code)
            Toast.makeText(this@SettingsActivity, I18n.t("se.applied"), Toast.LENGTH_SHORT).show()
            recreate()
        }
    }

    private fun margins(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, dp(10), 0, 0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
