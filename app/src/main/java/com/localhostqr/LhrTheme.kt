package com.localhostqr

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Paleta compartida del panel LocalHost QR: superficies carbón, texto siempre
 * claro y verde reservado a indicadores (secciones, estados, bordes). Regla
 * dura del tema: ningún texto negro sobre verde ni texto oscuro sobre fondos
 * oscuros; los botones primarios usan superficie clara con texto oscuro para
 * máxima legibilidad.
 */
object LhrTheme {
    // Superficies
    val BACKGROUND = Color.rgb(16, 20, 18)
    val SURFACE = Color.rgb(23, 28, 25)
    val SURFACE_RAISED = Color.rgb(32, 39, 35)
    val BORDER = Color.rgb(52, 63, 57)

    // Texto (siempre claro sobre superficies oscuras)
    val TEXT = Color.rgb(243, 246, 244)
    val MUTED = Color.rgb(176, 186, 179)

    // Acentos
    val ACCENT = Color.rgb(62, 207, 142)
    val ACCENT_DARK = Color.rgb(16, 46, 33)
    val WARNING = Color.rgb(236, 184, 92)
    val DANGER = Color.rgb(246, 116, 116)
    val ON_TINT = Color.rgb(12, 22, 17)
    val PRIMARY_BUTTON = Color.rgb(235, 241, 237)

    // Editor de código
    val EDITOR_BG = Color.rgb(12, 15, 13)
    val GUTTER_TEXT = Color.rgb(98, 112, 104)
    val SYNTAX_KEYWORD = Color.rgb(133, 166, 255)
    val SYNTAX_STRING = Color.rgb(166, 227, 161)
    val SYNTAX_COMMENT = Color.rgb(106, 120, 112)
    val SYNTAX_NUMBER = Color.rgb(250, 179, 135)
    val SYNTAX_TYPE = Color.rgb(137, 220, 235)
    val SYNTAX_FUNC = Color.rgb(229, 217, 130)

    // Menú lateral (hamburguesa)
    val SCRIM = Color.argb(172, 0, 0, 0)
    val DRAWER_BG = Color.rgb(24, 30, 26)
    val DRAWER_ACTIVE = Color.rgb(36, 48, 41)

    enum class ButtonStyle { PRIMARY, SECONDARY, DANGER }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun panel(context: Context, raised: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            setColor(if (raised) SURFACE_RAISED else SURFACE)
            cornerRadius = dp(context, 16).toFloat()
            setStroke(dp(context, 1), BORDER)
        }

    fun field(context: Context): GradientDrawable =
        GradientDrawable().apply {
            setColor(SURFACE_RAISED)
            cornerRadius = dp(context, 12).toFloat()
            setStroke(dp(context, 1), BORDER)
        }

    /** Píldora de estado: fondo oscuro con borde del color indicado. */
    fun pill(context: Context, color: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(SURFACE_RAISED)
            cornerRadius = dp(context, 20).toFloat()
            setStroke(dp(context, 1), color)
        }

    /** Color legible asociado a cada estado del runtime. */
    fun statusColor(status: String): Int = when (status) {
        "RUNNING" -> ACCENT
        "STARTING", "INSTALLING" -> WARNING
        "FAILED" -> DANGER
        else -> MUTED
    }

    fun card(context: Context, title: String? = null): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = panel(context)
            setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 16))
        }
        if (!title.isNullOrBlank()) container.addView(sectionLabel(context, title))
        return container
    }

    fun sectionLabel(context: Context, value: String): TextView = TextView(context).apply {
        text = value
        textSize = 12.5f
        setTextColor(ACCENT)
        setTypeface(null, Typeface.BOLD)
        letterSpacing = 0.06f
        setPadding(0, dp(context, 10), 0, dp(context, 6))
    }

    fun heading(context: Context, value: String, size: Float = 26f): TextView = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(TEXT)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(context, 4), 0, dp(context, 2))
    }

    fun label(context: Context, value: String): TextView = TextView(context).apply {
        text = value
        textSize = 13.5f
        setTextColor(MUTED)
        setPadding(0, dp(context, 6), 0, dp(context, 4))
    }

    fun value(context: Context, value: String, size: Float = 14.5f): TextView = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(TEXT)
        setPadding(0, dp(context, 2), 0, dp(context, 2))
    }

    fun check(context: Context, textValue: String): CheckBox = CheckBox(context).apply {
        this.text = textValue
        setTextColor(TEXT)
        textSize = 14f
        buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
        setPadding(dp(context, 2), dp(context, 6), dp(context, 2), dp(context, 6))
    }

    fun styleButton(context: Context, button: Button, primary: Boolean) {
        styleButton(context, button, if (primary) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY)
    }

    fun styleButton(context: Context, button: Button, style: ButtonStyle = ButtonStyle.SECONDARY) {
        button.isAllCaps = false
        button.textSize = 14f
        button.setPadding(dp(context, 16), dp(context, 11), dp(context, 16), dp(context, 11))
        button.background = GradientDrawable().apply {
            cornerRadius = dp(context, 12).toFloat()
            when (style) {
                ButtonStyle.PRIMARY -> {
                    setColor(PRIMARY_BUTTON)
                    setStroke(dp(context, 1), PRIMARY_BUTTON)
                }
                ButtonStyle.DANGER -> {
                    setColor(SURFACE_RAISED)
                    setStroke(dp(context, 1), DANGER)
                }
                ButtonStyle.SECONDARY -> {
                    setColor(SURFACE_RAISED)
                    setStroke(dp(context, 1), BORDER)
                }
            }
        }
        button.setTextColor(
            when (style) {
                ButtonStyle.PRIMARY -> ON_TINT
                ButtonStyle.DANGER -> DANGER
                ButtonStyle.SECONDARY -> TEXT
            }
        )
        button.minHeight = dp(context, 44)
        button.stateListAnimator = null
    }

    fun styleEdit(context: Context, edit: EditText) {
        edit.setTextColor(TEXT)
        edit.setHintTextColor(MUTED)
        edit.background = field(context)
        edit.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
    }

    /** Diálogos oscuros independientes del tema claro del sistema. */
    fun dialog(context: Context): AlertDialog.Builder =
        AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    /** Texto monoespaciado para consolas, editores y datos. */
    fun mono(context: Context, value: String, size: Float = 12.5f, color: Int = TEXT): TextView =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(context, 2), 0, dp(context, 2))
        }

    /** Píldora con texto de estado legible (borde y texto del color dado). */
    fun statusPill(context: Context, textValue: String, color: Int): TextView =
        TextView(context).apply {
            this.text = textValue
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color)
            background = pill(context, color)
            setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6))
        }

    /** Tamaños legibles (B/KB/MB/GB). */
    fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
        else -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    /** Icono hamburguesa dibujado (tres barras), sin fuentes ni emojis. */
    fun hamburgerIcon(context: Context): android.graphics.drawable.Drawable =
        object : android.graphics.drawable.Drawable() {
            override fun draw(canvas: android.graphics.Canvas) {
                val bounds = getBounds()
                val paint = android.graphics.Paint().apply {
                    color = TEXT
                    style = android.graphics.Paint.Style.FILL
                    isAntiAlias = true
                }
                val width = bounds.width() * 0.58f
                val left = bounds.centerX() - width / 2
                val thickness = (dp(context, 2).coerceAtLeast(2)).toFloat()
                val gap = bounds.height() * 0.24f
                val centerY = bounds.exactCenterY()
                for (i in -1..1) {
                    val top = centerY + i * gap - thickness / 2
                    val bottom = centerY + i * gap + thickness / 2
                    canvas.drawRect(left, top, left + width, bottom, paint)
                }
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
            @Suppress("DEPRECATION")
            override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
            override fun getIntrinsicWidth(): Int = dp(context, 26)
            override fun getIntrinsicHeight(): Int = dp(context, 26)
        }

    /** Barra superior con título y botón hamburguesa en la esquina superior derecha. */
    fun topBar(context: Context, title: String, subtitle: String? = null, onMenu: () -> Unit): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(SURFACE)
                setStroke(dp(context, 1), BORDER)
            }
            setPadding(dp(context, 16), dp(context, 10), dp(context, 10), dp(context, 10))
        }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(TextView(context).apply {
            text = title
            textSize = 18f
            setTextColor(TEXT)
            setTypeface(null, Typeface.BOLD)
        })
        if (!subtitle.isNullOrBlank()) column.addView(TextView(context).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(MUTED)
        })
        bar.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val menu = android.widget.ImageButton(context).apply {
            setImageDrawable(hamburgerIcon(context))
            background = null
            contentDescription = "Abrir menú"
            setPadding(dp(context, 9), dp(context, 9), dp(context, 9), dp(context, 9))
        }
        menu.setOnClickListener { onMenu() }
        bar.addView(menu, LinearLayout.LayoutParams(dp(context, 42), dp(context, 42)))
        return bar
    }

    /** Fila compacta de elementos en un LinearLayout horizontal. */
    fun row(context: Context, vararg views: android.view.View): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 4), 0, dp(context, 4))
        }
        views.forEachIndexed { index, view ->
            container.addView(view, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                val margin = dp(context, if (index == 0) 0 else 6)
                marginStart = margin
            })
        }
        return container
    }
}
