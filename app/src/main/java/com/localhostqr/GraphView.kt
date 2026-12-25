package com.localhostqr

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/**
 * Gráfica de línea ligera dibujada a mano (sin librerías): recibe una serie
 * de valores 0..max y la pinta con rejilla suave y la última etiqueta.
 */
class GraphView(context: android.content.Context) : View(context) {

    private val series = ArrayDeque<Double>()
    private var maxValue = 100.0
    private var suffix = ""
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density * 2
        color = LhrTheme.ACCENT
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = (LhrTheme.ACCENT and 0x00FFFFFF) or 0x28000000
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
        color = LhrTheme.BORDER
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = LhrTheme.MUTED
        textSize = resources.displayMetrics.density * 10
    }

    fun configure(maxValue: Double, suffix: String) {
        this.maxValue = maxValue.coerceAtLeast(0.0001)
        this.suffix = suffix
        linePaint.color = LhrTheme.ACCENT
        fillPaint.color = (LhrTheme.ACCENT and 0x00FFFFFF) or 0x28000000
        gridPaint.color = LhrTheme.BORDER
        labelPaint.color = LhrTheme.MUTED
        invalidate()
    }

    fun push(value: Double, window: Int = 60) {
        series.addLast(value)
        while (series.size > window) series.removeFirst()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = resources.displayMetrics.density * 6
        val width = width.toFloat()
        val height = height.toFloat()
        for (i in 1..3) {
            val y = height * i / 4f
            canvas.drawLine(pad, y, width - pad, y, gridPaint)
        }
        if (series.isEmpty()) {
            canvas.drawText("--", pad, height - pad, labelPaint)
            return
        }
        val points = series.toList()
        val stepX = if (points.size > 1) (width - pad * 2) / (points.size - 1) else 0f
        val baseline = height - pad
        val path = android.graphics.Path()
        points.forEachIndexed { index, value ->
            val ratio = (value / maxValue).coerceIn(0.0, 1.0)
            val x = pad + stepX * index
            val y = baseline - ((baseline - pad) * ratio).toFloat()
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        // Relleno bajo la curva
        val fill = android.graphics.Path(path)
        fill.lineTo(pad + stepX * (points.size - 1), baseline)
        fill.lineTo(pad, baseline)
        fill.close()
        canvas.drawPath(fill, fillPaint)
        canvas.drawPath(path, linePaint)
        val last = points.last()
        val label = if (maxValue <= 100.5 && maxValue >= 99.5) "${last.toInt()}%$suffix"
        else String.format("%.1f%s", last, suffix)
        canvas.drawText(label, pad, pad + labelPaint.textSize, labelPaint)
    }
}
