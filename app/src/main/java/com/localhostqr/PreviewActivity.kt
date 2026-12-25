package com.localhostqr

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Vista previa a pantalla completa con la consola JavaScript eruda opcional:
 * el script se sirve desde el servidor local (/__localhostqr__/eruda.js, con
 * el asset incluido en la app, funciona sin internet) y se inyecta con
 * evaluateJavascript en la página actual.
 */
class PreviewActivity : Activity() {
    companion object {
        const val EXTRA_URL = "preview_url"
        const val EXTRA_TITLE = "preview_title"
        private const val ERUDA_INJECT =
            "(function(){var s=document.createElement('script');s.src='http://127.0.0.1:__PORT__/__localhostqr__/eruda.js';" +
                "s.onload=function(){try{eruda.init()}catch(e){}};document.body.appendChild(s)})();"
    }

    private lateinit var web: WebView
    private lateinit var erudaButton: Button
    private var erudaEnabled = false
    private var url = ""
    private var port = 8080

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND
        ThemeManager.apply(this)
        I18n.init(this)
        url = intent.getStringExtra(EXTRA_URL) ?: ""
        val title = intent.getStringExtra(EXTRA_TITLE) ?: I18n.t("pv.title")
        port = url.substringAfter(":", "").substringBefore("/").toIntOrNull() ?: 8080

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(LhrTheme.SURFACE)
        }
        bar.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(LhrTheme.TEXT)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        erudaButton = Button(this).apply {
            text = I18n.t("pv.erudaOff")
            textSize = 11.5f
            LhrTheme.styleButton(this@PreviewActivity, this, LhrTheme.ButtonStyle.SECONDARY)
            minHeight = dp(38)
            setOnClickListener { toggleEruda() }
        }
        bar.addView(erudaButton)
        val reload = Button(this).apply {
            text = I18n.t("pv.reload")
            textSize = 11.5f
            LhrTheme.styleButton(this@PreviewActivity, this, LhrTheme.ButtonStyle.SECONDARY)
            minHeight = dp(38)
            setOnClickListener { web.reload() }
        }
        bar.addView(reload)
        root.addView(bar)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                    if (erudaEnabled) injectEruda()
                }
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame == true) {
                        Toast.makeText(this@PreviewActivity, I18n.t("pv.unavailable"), Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        if (url.isNotBlank()) web.loadUrl(url)
    }

    private fun toggleEruda() {
        erudaEnabled = !erudaEnabled
        erudaButton.text = if (erudaEnabled) I18n.t("pv.erudaOn") else I18n.t("pv.erudaOff")
        if (erudaEnabled) injectEruda()
    }

    private fun injectEruda() {
        web.evaluateJavascript(ERUDA_INJECT.replace("__PORT__", port.toString())) {
            Toast.makeText(this, I18n.t("pv.erudaEnabled"), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
