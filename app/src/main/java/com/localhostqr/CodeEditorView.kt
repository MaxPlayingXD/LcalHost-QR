package com.localhostqr

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Editor de código monoespaciado con números de línea y resaltado de sintaxis
 * básico. Construido solo con vistas del sistema (sin dependencias nuevas) y
 * compartido por el Editor de código y el SQL Studio.
 */
class CodeEditorView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    enum class Language { NONE, JS, TS, HTML, CSS, JSON, SQL, PYTHON, MARKDOWN }

    companion object {
        private const val HIGHLIGHT_LIMIT = 40000
        private const val MAX_SOURCE_CHARS = 1000000

        fun fromExtension(name: String): Language = when (name.substringAfterLast('.', "").lowercase()) {
            "js", "mjs", "cjs", "jsx" -> Language.JS
            "ts", "tsx" -> Language.TS
            "json" -> Language.JSON
            "html", "htm", "xml", "svg" -> Language.HTML
            "css" -> Language.CSS
            "sql" -> Language.SQL
            "py" -> Language.PYTHON
            "md", "markdown" -> Language.MARKDOWN
            else -> Language.NONE
        }

        private val jsKeywords = setOf(
            "const", "let", "var", "function", "return", "if", "else", "for", "while", "do",
            "class", "new", "import", "export", "from", "default", "async", "await", "try",
            "catch", "finally", "throw", "typeof", "instanceof", "interface", "type", "enum",
            "extends", "implements", "null", "undefined", "true", "false", "this", "super",
            "static", "get", "set", "yield", "switch", "case", "break", "continue", "of",
            "in", "void", "delete", "public", "private", "protected", "readonly", "as"
        )

        private val pythonKeywords = setOf(
            "def", "return", "if", "elif", "else", "for", "while", "class", "import", "from",
            "as", "try", "except", "finally", "raise", "with", "lambda", "None", "True",
            "False", "and", "or", "not", "in", "is", "pass", "break", "continue", "global",
            "nonlocal", "yield", "async", "await", "assert", "del", "self"
        )

        private val sqlKeywords = setOf(
            "select", "from", "where", "insert", "into", "values", "create", "table", "update",
            "set", "delete", "join", "left", "right", "inner", "outer", "on", "group", "by",
            "order", "limit", "offset", "pragma", "and", "or", "not", "null", "primary", "key",
            "autoincrement", "unique", "index", "if", "exists", "alter", "add", "column",
            "drop", "as", "distinct", "count", "sum", "avg", "min", "max", "default",
            "current_timestamp", "text", "integer", "real", "blob", "numeric", "boolean",
            "foreign", "references", "begin", "commit", "rollback", "transaction", "like",
            "is", "between", "having", "asc", "desc", "view", "trigger", "vacuum", "explain",
            "replace", "constraint", "check", "collate", "cast"
        )
    }

    val editor: EditText
    private val gutter: TextView
    private var language: Language = Language.NONE
    private var dirty = false
    private val handler = Handler(Looper.getMainLooper())
    private var gutterPending = false
    private var highlightPending = false
    var onContentChanged: (() -> Unit)? = null

    init {
        orientation = HORIZONTAL
        background = GradientDrawable().apply {
            setColor(LhrTheme.EDITOR_BG)
            cornerRadius = LhrTheme.dp(context, 12).toFloat()
            setStroke(LhrTheme.dp(context, 1), LhrTheme.BORDER)
        }

        gutter = TextView(context).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(LhrTheme.GUTTER_TEXT)
            gravity = Gravity.END or Gravity.TOP
            includeFontPadding = false
            setPadding(LhrTheme.dp(context, 10), LhrTheme.dp(context, 12), LhrTheme.dp(context, 8), LhrTheme.dp(context, 12))
        }
        addView(gutter, LinearLayout.LayoutParams(LhrTheme.dp(context, 46), LayoutParams.MATCH_PARENT))

        editor = EditText(context).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(LhrTheme.TEXT)
            setHintTextColor(LhrTheme.GUTTER_TEXT)
            setBackgroundColor(Color.TRANSPARENT)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.TOP or Gravity.START
            includeFontPadding = false
            setHorizontallyScrolling(true)
            isVerticalScrollBarEnabled = true
            setPadding(LhrTheme.dp(context, 10), LhrTheme.dp(context, 12), LhrTheme.dp(context, 12), LhrTheme.dp(context, 12))
        }
        addView(editor, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))

        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                dirty = true
                onContentChanged?.invoke()
            }
            override fun afterTextChanged(s: Editable?) {
                scheduleGutter()
                scheduleHighlight()
            }
        })
        editor.setOnScrollChangeListener { _, _, scrollY, _, _ -> gutter.scrollTo(0, scrollY) }
        updateGutter()
    }

    // ─── API pública ────────────────────────────────────────────

    fun setLanguage(value: Language) {
        language = value
        handler.post { applyHighlight() }
    }

    fun setSource(value: String) {
        editor.setText(value.take(MAX_SOURCE_CHARS))
        dirty = false
        editor.setSelection(0)
        handler.post { updateGutter() }
    }

    fun source(): String = editor.text.toString()

    fun hasUnsavedChanges(): Boolean = dirty

    fun markSaved() {
        dirty = false
    }

    /** Inserta texto en la posición del cursor (usado por las plantillas SQL). */
    fun insertAtCursor(value: String) {
        val length = editor.length()
        val start = editor.selectionStart.coerceIn(0, length)
        val end = editor.selectionEnd.coerceIn(start, length)
        editor.text.replace(start, end, value)
        editor.setSelection(start + value.length)
        requestHighlight()
    }

    fun requestHighlight() {
        handler.post { applyHighlight() }
    }

    fun languageName(): String = when (language) {
        Language.JS -> "JavaScript"
        Language.TS -> "TypeScript"
        Language.HTML -> "HTML"
        Language.CSS -> "CSS"
        Language.JSON -> "JSON"
        Language.SQL -> "SQL"
        Language.PYTHON -> "Python"
        Language.MARKDOWN -> "Markdown"
        Language.NONE -> "Texto"
    }

    // ─── Números de línea ───────────────────────────────────────

    private fun scheduleGutter() {
        if (gutterPending) return
        gutterPending = true
        handler.postDelayed({
            gutterPending = false
            updateGutter()
        }, 140)
    }

    private fun updateGutter() {
        val lines = editor.lineCount.coerceAtLeast(1)
        val builder = StringBuilder()
        for (i in 1..lines) builder.append(i).append('\n')
        gutter.text = builder.toString()
    }

    // ─── Resaltado de sintaxis ─────────────────────────────────

    private fun scheduleHighlight() {
        if (highlightPending) return
        highlightPending = true
        handler.postDelayed({
            highlightPending = false
            applyHighlight()
        }, 260)
    }

    private fun applyHighlight() {
        val text = editor.editableText ?: return
        val length = text.length
        for (span in text.getSpans(0, length, ForegroundColorSpan::class.java)) text.removeSpan(span)
        if (language == Language.NONE || length == 0 || length > HIGHLIGHT_LIMIT) return
        val plain = text.toString()
        val spans = mutableListOf<Triple<Int, Int, Int>>()
        collectSpans(plain, spans)
        for ((start, end, color) in spans) {
            if (start in 0 until end && end <= length) {
                text.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private fun collectSpans(text: String, out: MutableList<Triple<Int, Int, Int>>) {
        when (language) {
            Language.JS, Language.TS -> highlightCode(text, out, jsKeywords, "//", blockComment = true)
            Language.PYTHON -> highlightCode(text, out, pythonKeywords, "#", blockComment = false)
            Language.JSON -> highlightJson(text, out)
            Language.SQL -> highlightSql(text, out)
            Language.HTML -> highlightHtml(text, out)
            Language.CSS -> highlightCss(text, out)
            Language.MARKDOWN, Language.NONE -> {}
        }
    }

    private fun rangesOf(text: String, pattern: Regex): List<IntRange> =
        pattern.findAll(text).map { it.range }.toList()

    private fun inside(position: Int, ranges: List<IntRange>): Boolean =
        ranges.any { position >= it.first && position <= it.last }

    private fun highlightCode(
        text: String,
        out: MutableList<Triple<Int, Int, Int>>,
        keywords: Set<String>,
        lineComment: String,
        blockComment: Boolean
    ) {
        val protectedRanges = mutableListOf<IntRange>()
        if (blockComment) for (r in rangesOf(text, Regex("/\\*[\\s\\S]*?\\*/"))) {
            protectedRanges.add(r)
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_COMMENT))
        }
        for (r in rangesOf(text, Regex(Regex.escape(lineComment) + "[^\\n]*"))) {
            protectedRanges.add(r)
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_COMMENT))
        }
        for (r in rangesOf(text, Regex("\"(\\\\.|[^\"\\\\\\n])*\"|'(\\\\.|[^'\\\\\\n])*'|`(\\\\.|[^`\\\\])*`"))) {
            protectedRanges.add(r)
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_STRING))
        }
        for (r in rangesOf(text, Regex("\\b\\d+(\\.\\d+)?\\b"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_NUMBER))
        }
        for (m in Regex("\\b[A-Za-z_]\\w*\\b").findAll(text)) {
            if (inside(m.range.first, protectedRanges)) continue
            val end = m.range.last + 1
            when {
                m.value in keywords -> out.add(Triple(m.range.first, end, LhrTheme.SYNTAX_KEYWORD))
                m.value[0].isUpperCase() -> out.add(Triple(m.range.first, end, LhrTheme.SYNTAX_TYPE))
                text.getOrNull(m.range.last + 1) == '(' -> out.add(Triple(m.range.first, end, LhrTheme.SYNTAX_FUNC))
            }
        }
    }

    private fun highlightJson(text: String, out: MutableList<Triple<Int, Int, Int>>) {
        for (r in rangesOf(text, Regex("\\b(true|false|null)\\b"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_KEYWORD))
        }
        for (r in rangesOf(text, Regex("\"(\\\\.|[^\"\\\\])*\"\\s*:"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_TYPE))
        }
        for (r in rangesOf(text, Regex("\"(\\\\.|[^\"\\\\])*\""))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_STRING))
        }
        for (r in rangesOf(text, Regex("-?\\b\\d+(\\.\\d+)?([eE][-+]?\\d+)?\\b"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_NUMBER))
        }
    }

    private fun highlightSql(text: String, out: MutableList<Triple<Int, Int, Int>>) {
        val protectedRanges = mutableListOf<IntRange>()
        for (r in rangesOf(text, Regex("--[^\\n]*"))) {
            protectedRanges.add(r)
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_COMMENT))
        }
        for (r in rangesOf(text, Regex("/\\*[\\s\\S]*?\\*/"))) {
            protectedRanges.add(r)
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_COMMENT))
        }
        for (r in rangesOf(text, Regex("'(''|[^'])*'"))) {
            protectedRanges.add(r)
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_STRING))
        }
        for (r in rangesOf(text, Regex("\"[^\"]*\""))) {
            protectedRanges.add(r)
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_TYPE))
        }
        for (r in rangesOf(text, Regex("\\b\\d+(\\.\\d+)?\\b"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_NUMBER))
        }
        for (m in Regex("[A-Za-z_][A-Za-z0-9_]*").findAll(text)) {
            if (inside(m.range.first, protectedRanges)) continue
            if (m.value.lowercase() in sqlKeywords) {
                out.add(Triple(m.range.first, m.range.last + 1, LhrTheme.SYNTAX_KEYWORD))
            }
        }
    }

    private fun highlightHtml(text: String, out: MutableList<Triple<Int, Int, Int>>) {
        for (r in rangesOf(text, Regex("<!--[\\s\\S]*?-->"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_COMMENT))
        }
        for (r in rangesOf(text, Regex("</?[A-Za-z][A-Za-z0-9_-]*"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_KEYWORD))
        }
        for (r in rangesOf(text, Regex("\"[^\"]*\""))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_STRING))
        }
    }

    private fun highlightCss(text: String, out: MutableList<Triple<Int, Int, Int>>) {
        for (r in rangesOf(text, Regex("/\\*[\\s\\S]*?\\*/"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_COMMENT))
        }
        for (r in rangesOf(text, Regex("(?m)^[^{}\\n/][^{}\\n]*(?=\\s*\\{)"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_TYPE))
        }
        for (r in rangesOf(text, Regex("[a-z-]+(?=\\s*:)"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_KEYWORD))
        }
        for (r in rangesOf(text, Regex("\"[^\"]*\"|'[^']*'"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_STRING))
        }
        for (r in rangesOf(text, Regex("#[0-9a-fA-F]{3,8}\\b"))) {
            out.add(Triple(r.first, r.last + 1, LhrTheme.SYNTAX_NUMBER))
        }
    }
}
