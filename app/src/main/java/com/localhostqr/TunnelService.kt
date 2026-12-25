package com.localhostqr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Túnel público estilo ngrok: ejecuta el paquete npm "localtunnel" con el
 * Node.js incluido en la app y expone el puerto de un proyecto como enlace
 * https público temporal (https://algo.loca.lt).
 */
class TunnelService : Service() {
    companion object {
        const val ACTION_START = "com.localhostqr.tunnel.START"
        const val ACTION_STOP = "com.localhostqr.tunnel.STOP"
        const val EXTRA_PORT = "tunnel_port"
        const val PREFS = "localhostqr_tunnel"
        const val KEY_URL = "tunnel_url"
        const val KEY_PORT = "tunnel_port"
        private const val CHANNEL = "localhost_qr_tunnel"
        private const val LOG_PROJECT = "__tunnel__"
        // Las URLs reales de localtunnel son https://subdominio-aleatorio.loca.lt
        private val URL_REGEX = Regex("https://[A-Za-z0-9-]+\\.loca\\.lt")

        fun stop(context: android.content.Context) {
            context.startService(Intent(context, TunnelService::class.java).setAction(ACTION_STOP))
        }

        fun currentUrl(context: android.content.Context): String =
            context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_URL, "") ?: ""

        fun currentPort(context: android.content.Context): Int =
            context.getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_PORT, 0)
    }

    @Volatile private var process: Process? = null
    private val active = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "LocalHost QR · Túnel", NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                active.set(false)
                runCatching { process?.destroy() }
                process = null
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_URL, "").apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_START -> {
                val port = intent.getIntExtra(EXTRA_PORT, 0)
                if (port <= 0) return START_NOT_STICKY
                if (active.get()) { runCatching { process?.destroy() }; process = null }
                active.set(true)
                startForeground(88, notification(I18n.tf("tunnel.starting", port)))
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_URL, "").putInt(KEY_PORT, port).apply()
                Thread({ runTunnel(port) }, "localhostqr-tunnel").start()
            }
        }
        return START_NOT_STICKY
    }

    private fun toolsRoot(): File = File(filesDir, "tools/localtunnel")

    private fun runTunnel(port: Int) {
        try {
            RuntimeLogStore.append(this, LOG_PROJECT, "Túnel: preparando Node…")
            EmbeddedRuntime.prepare(this, "node")
            val tools = toolsRoot()
            val ltBin = File(tools, "node_modules/localtunnel/bin/lt.js")
            if (!ltBin.isFile) {
                RuntimeLogStore.append(this, LOG_PROJECT, I18n.t("tunnel.installing"))
                getSystemService(NotificationManager::class.java)?.notify(88, notification(I18n.t("tunnel.installing")))
                val env = EmbeddedRuntime.processEnvironment(this, "node", tools, 0).toMutableMap()
                val install = ProcessBuilder(
                    listOf(EmbeddedRuntime.nodeBinary(this).absolutePath,
                        EmbeddedRuntime.nodeNpm(this).absolutePath,
                        "install", "localtunnel@2.0.2", "--no-audit", "--no-fund", "--ignore-scripts")
                ).directory(tools.apply { mkdirs() }).redirectErrorStream(true)
                install.environment().putAll(env)
                val installProcess = install.start()
                installProcess.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { RuntimeLogStore.append(this, LOG_PROJECT, it.take(500)) }
                }
                val code = installProcess.waitFor()
                if (code != 0 || !ltBin.isFile) {
                    fail(I18n.tf("tunnel.fail", "npm install localtunnel terminó con código $code"))
                    return
                }
            }
            RuntimeLogStore.append(this, LOG_PROJECT, "Túnel: abriendo puente al puerto $port…")
            val env = EmbeddedRuntime.processEnvironment(this, "node", toolsRoot(), port)
            val command = listOf(
                EmbeddedRuntime.nodeBinary(this).absolutePath,
                ltBin.absolutePath, "--port", port.toString()
            )
            RuntimeLogStore.append(this, LOG_PROJECT, "Ejecutando: " + command.joinToString(" "))
            val builder = ProcessBuilder(command)
                .directory(toolsRoot())
                .redirectErrorStream(true)
            builder.environment().putAll(env)
            val child = builder.start()
            process = child
            child.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    RuntimeLogStore.append(this, LOG_PROJECT, line.take(500))
                    val match = URL_REGEX.find(line)
                    if (match != null && active.get()) {
                        val url = match.value
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_URL, url).apply()
                        getSystemService(NotificationManager::class.java)?.notify(88, notification(url))
                        RuntimeLogStore.append(this, LOG_PROJECT, I18n.t("tunnel.ready") + ": $url")
                    }
                }
            }
            val exit = child.waitFor()
            if (active.get() && exit != 0) fail(I18n.tf("tunnel.fail", "el proceso terminó con código $exit"))
        } catch (error: Exception) {
            if (active.get()) fail(I18n.tf("tunnel.fail", error.message ?: error.javaClass.simpleName))
        } finally {
            active.set(false)
        }
    }

    private fun fail(message: String) {
        RuntimeLogStore.append(this, LOG_PROJECT, "ERROR: $message")
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_URL, "").apply()
        getSystemService(NotificationManager::class.java)?.notify(88, notification(message))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(message: String): Notification {
        val stopIntent = PendingIntent.getService(
            this, 89, Intent(this, TunnelService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val url = currentUrl(this)
        val openIntent = if (url.startsWith("http")) {
            PendingIntent.getActivity(
                this, 90, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getActivity(
                this, 91, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(I18n.t("tunnel.notification"))
            .setContentText(message)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, I18n.t("nt.stopServer"), stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        active.set(false)
        runCatching { process?.destroy() }
        super.onDestroy()
    }
}
