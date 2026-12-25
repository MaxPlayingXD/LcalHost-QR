package com.localhostqr

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Pantalla de bloqueo: si el usuario activó el bloqueo en Ajustes, la app
 * arranca aquí y pide la credencial del teléfono (PIN, patrón o huella)
 * mediante el Intent oficial del sistema, sin dependencias nuevas.
 */
class LockActivity : Activity() {
    companion object {
        const val REQUEST_UNLOCK = 1201
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager.apply(this)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND
        I18n.init(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        content.addView(TextView(this).apply {
            text = I18n.t("lock.title")
            textSize = 26f
            setTextColor(LhrTheme.TEXT)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = android.view.Gravity.CENTER
        })
        content.addView(LhrTheme.label(this, I18n.t("lock.body")))
        val unlock = Button(this).apply {
            text = I18n.t("lock.unlock")
            LhrTheme.styleButton(this@LockActivity, this, LhrTheme.ButtonStyle.PRIMARY)
            setOnClickListener { requestUnlock() }
        }
        content.addView(unlock)
        setContentView(content)
    }

    override fun onResume() {
        super.onResume()
        if (!isLockEnabled()) { finish(); return }
    }

    private fun isLockEnabled(): Boolean =
        getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
            .getBoolean(SettingsActivity.PREF_APP_LOCK, false)

    private fun requestUnlock() {
        val manager = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (!manager.isDeviceSecure) {
            Toast.makeText(this, I18n.t("se.lockNeedDeviceSecure"), Toast.LENGTH_LONG).show()
            return
        }
        try {
            @Suppress("DEPRECATION")
            val intent = manager.createConfirmDeviceCredentialIntent(
                I18n.t("se.lockTitle"), I18n.t("se.lockDesc")
            )
            startActivityForResult(intent, REQUEST_UNLOCK)
        } catch (_: Exception) {
            Toast.makeText(this, I18n.t("lock.failed"), Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_UNLOCK) {
            if (resultCode == RESULT_OK) finish()
            else Toast.makeText(this, I18n.t("lock.failed"), Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Sin desbloquear no se entra; el botón atrás mantiene la app cerrada.
        finishAffinity()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
