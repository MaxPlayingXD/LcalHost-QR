package com.localhostqr

import java.io.File

/**
 * Lectores de /proc para las gráficas en vivo: CPU total y del proceso,
 * RAM residente y tráfico de red. Todo en Kotlin puro para poder probarse
 * en JVM (el sandbox de pruebas también tiene /proc).
 */
object ResourceMonitor {

    data class CpuSample(val totalPercent: Double, val processPercent: Double)
    data class NetSample(val rxBytesPerSecond: Long, val txBytesPerSecond: Long)

    private var lastTotalTicks: LongArray? = null
    private var lastProcessTicks: Pair<Long, Long>? = null
    private var lastProcessAt: Long = 0
    private var lastNet: Pair<Long, Long>? = null
    private var lastNetAt: Long = 0

    /** Ticks por segundo (CLK_TCK estándar en Android/Linux). */
    private fun ticksPerSecond(): Long = 100L

    /** Lee /proc/stat y calcula el uso total de CPU en % desde la llamada anterior. */
    fun totalCpuPercent(): Double {
        val line = runCatching { File("/proc/stat").readLines().firstOrNull { it.startsWith("cpu ") } }
            .getOrNull() ?: return 0.0
        val parts = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (parts.size < 4) return 0.0
        val user = parts[0]; val nice = parts[1]; val system = parts[2]; val idle = parts.getOrElse(3) { 0 }
        val iowait = parts.getOrElse(4) { 0 }; val irq = parts.getOrElse(5) { 0 }
        val softirq = parts.getOrElse(6) { 0 }; val steal = parts.getOrElse(7) { 0 }
        val total = user + nice + system + idle + iowait + irq + softirq + steal
        val busy = total - idle - iowait
        val previous = lastTotalTicks
        lastTotalTicks = longArrayOf(total, busy)
        if (previous == null) return 0.0
        val deltaTotal = total - previous[0]
        val deltaBusy = busy - previous[1]
        if (deltaTotal <= 0) return 0.0
        return (deltaBusy.toDouble() / deltaTotal * 100.0).coerceIn(0.0, 100.0)
    }

    /** Uso de CPU del proceso (utime+stime) en % desde la llamada anterior. */
    fun processCpuPercent(pid: Int): Double {
        if (pid <= 0) return 0.0
        val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return 0.0
        // El nombre del proceso puede contener espacios: todo tras el último ')' es seguro.
        val after = stat.substringAfterLast(')')
        val fields = after.trim().split(Regex("\\s+"))
        // Tras ')', field 14 (utime) y 15 (stime) son índices 12 y 13 en esta lista.
        val utime = fields.getOrNull(12)?.toLongOrNull() ?: return 0.0
        val stime = fields.getOrNull(13)?.toLongOrNull() ?: return 0.0
        val current = utime to stime
        val now = System.currentTimeMillis()
        val previous = lastProcessTicks
        val previousAt = lastProcessAt
        lastProcessTicks = current
        lastProcessAt = now
        if (previous == null || previousAt == 0L || now <= previousAt) return 0.0
        val deltaTicks = (current.first - previous.first) + (current.second - previous.second)
        if (deltaTicks <= 0) return 0.0
        val elapsedSeconds = (now - previousAt) / 1000.0
        val percent = deltaTicks.toDouble() / ticksPerSecond() / elapsedSeconds * 100.0
        return percent.coerceIn(0.0, 100.0)
    }

    /** Memoria del dispositivo: total y disponible (bytes). */
    fun deviceMemory(): Pair<Long, Long> {
        var total = 0L
        var available = 0L
        runCatching { File("/proc/meminfo").readLines() }.getOrNull()?.forEach { line ->
            val value = line.substringAfter(':').trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() ?: return@forEach
            when {
                line.startsWith("MemTotal") -> total = value * 1024
                line.startsWith("MemAvailable") -> available = value * 1024
            }
        }
        return total to available
    }

    /** RAM residente del proceso en bytes (VmRSS). */
    fun processRssBytes(pid: Int): Long {
        if (pid <= 0) return 0L
        val status = runCatching { File("/proc/$pid/status").readLines() }.getOrNull() ?: return 0L
        for (line in status) {
            if (line.startsWith("VmRSS")) {
                val kb = line.substringAfter(':').trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()
                return (kb ?: 0) * 1024
            }
        }
        return 0L
    }

    /** Tráfico de red acumulado por interfaz (rx, tx) en bytes. */
    fun netTotals(): Pair<Long, Long> {
        var rx = 0L
        var tx = 0L
        val net = File("/proc/net/dev")
        val lines = runCatching { net.readLines() }.getOrNull() ?: return 0L to 0L
        for (line in lines.drop(2)) {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 10) continue
            val iface = parts[0].removeSuffix(":").lowercase()
            if (iface == "lo" || iface.startsWith("rmnet") || iface.startsWith("ccmni")) continue
            rx += parts[1].toLongOrNull() ?: 0
            tx += parts[9].toLongOrNull() ?: 0
        }
        return rx to tx
    }

    /** Velocidad de red (B/s) desde la llamada anterior. */
    fun netSpeedSample(): NetSample {
        val now = System.currentTimeMillis()
        val current = netTotals()
        val previous = lastNet
        val previousAt = lastNetAt
        lastNet = current
        lastNetAt = now
        if (previous == null || previousAt == 0L || now <= previousAt) return NetSample(0, 0)
        val seconds = (now - previousAt) / 1000.0
        if (seconds <= 0) return NetSample(0, 0)
        val rx = ((current.first - previous.first).coerceAtLeast(0) / seconds).toLong()
        val tx = ((current.second - previous.second).coerceAtLeast(0) / seconds).toLong()
        return NetSample(rx, tx)
    }

    /** PID del runtime activo según el estado guardado. */
    fun activeRuntimePid(context: android.content.Context): Int {
        val all = ProcessStateStore.snapshotAll(context)
        for ((_, snapshot) in all) {
            if (snapshot.status == "RUNNING" && snapshot.pid > 0 && ProcessStateStore.isPidAlive(snapshot.pid)) {
                return snapshot.pid
            }
        }
        return 0
    }

    /** Muestra combinada para la pantalla de consumo. */
    fun sample(context: android.content.Context): Triple<Double, Double, Double> {
        val pid = activeRuntimePid(context)
        val cpu = totalCpuPercent()
        val cpuProc = processCpuPercent(pid)
        val rss = processRssBytes(pid) / (1024.0 * 1024.0)
        return Triple(cpu, cpuProc, rss)
    }
}
