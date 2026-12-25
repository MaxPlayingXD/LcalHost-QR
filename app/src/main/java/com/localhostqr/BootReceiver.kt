package com.localhostqr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Autoarranque: tras reiniciar el teléfono, lanza los proyectos marcados con
 * «Iniciar al encender». El tipo dataSync permite iniciar un servicio en
 * primer plano desde BOOT_COMPLETED en las versiones actuales de Android.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            val prefs = context.getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(SettingsActivity.PREF_APP_LOCK, false)) {
                // Sin bloqueo activo arrancamos los proyectos directamente.
                Thread {
                    try { ProjectLauncher.autoStartOnBoot(context) } catch (_: Exception) {}
                }.start()
            }
            // Con bloqueo activo no abrimos servidores sin desbloqueo.
        } catch (_: Exception) {}
    }
}
