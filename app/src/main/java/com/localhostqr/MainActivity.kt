package com.localhostqr

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {
    private val pickFolder = 41
    private lateinit var folderText: TextView
    private lateinit var statusText: TextView
    private lateinit var addressesText: TextView
    private lateinit var urlText: TextView
    private lateinit var qrImage: ImageView
    private lateinit var customUrl: EditText
    private lateinit var portInput: EditText
    private lateinit var hostnameInput: EditText
    private lateinit var hostnameEnabled: CheckBox
    private var folderUri: Uri? = null
    private var running = false
    private var localUrl = ""
    private var preferredIp = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(15, 23, 42)
        window.navigationBarColor = android.graphics.Color.rgb(15, 23, 42)
        buildUi()
        val prefs = getPreferences(0)
        folderUri = prefs.getString("folder", null)?.let(Uri::parse)
        hostnameInput.setText(prefs.getString("hostname", "localhostqr"))
        hostnameEnabled.isChecked = prefs.getBoolean("hostname_enabled", true)
        updateFolderLabel()
        detectAddresses()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 22, 24, 28)
            setBackgroundColor(android.graphics.Color.rgb(248, 250, 252))
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            text = "LocalHost QR"
            textSize = 28f
            setTextColor(android.graphics.Color.rgb(15, 23, 42))
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        content.addView(title)
        content.addView(label("Publica una web desde tu teléfono, sin Internet."))
        folderText = label("Ninguna carpeta seleccionada")
        content.addView(folderText)
        content.addView(button("Seleccionar carpeta de la web") { chooseFolder() })

        content.addView(label("Puerto del servidor"))
        portInput = EditText(this).apply {
            setText("8080")
            inputType = 2
            isSingleLine = true
        }
        content.addView(portInput)

        content.addView(label("Nombre local permanente (mDNS)"))
        hostnameEnabled = CheckBox(this).apply {
            text = "Usar dirección .local en lugar de la IP"
            isChecked = true
        }
        content.addView(hostnameEnabled)
        hostnameInput = EditText(this).apply {
            setText("localhostqr")
            hint = "Ejemplo: localhostqr"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        content.addView(hostnameInput)
        content.addView(label("La dirección será http://nombre.local:puerto/. Usa letras, números y guiones."))
        content.addView(button("INICIAR SERVIDOR") { startServer() })
        content.addView(button("APLICAR CAMBIOS DEL NOMBRE") {
            if (running) startServer() else toast("Inicia primero el servidor")
        })
        content.addView(button("DETENER SERVIDOR") { stopServer() })
        statusText = label("Servidor detenido")
        content.addView(statusText)

        content.addView(label("Direcciones IP detectadas"))
        addressesText = label("Buscando direcciones…")
        content.addView(addressesText)
        content.addView(button("Actualizar direcciones") { detectAddresses() })

        content.addView(label("Dirección de la web local"))
        urlText = label("Selecciona una carpeta e inicia el servidor.")
        content.addView(urlText)
        content.addView(button("Copiar dirección local") {
            if (localUrl.isNotBlank()) {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("URL local", localUrl))
                toast("Dirección copiada")
            }
        })
        content.addView(button("Abrir web local en esta app") { openPreview() })

        content.addView(label("QR: dirección personalizada (opcional)"))
        customUrl = EditText(this).apply {
            hint = "https://ejemplo.com o http://192.168.1.20"
            isSingleLine = true
            inputType = UriTextInput
        }
        content.addView(customUrl)
        content.addView(button("Generar QR de la dirección escrita") {
            val value = customUrl.text.toString().trim()
            if (value.isBlank() || !(value.startsWith("http://") || value.startsWith("https://"))) {
                toast("Escribe una dirección que comience por http:// o https://")
            } else generateQr(value)
        })
        content.addView(button("Generar QR de mi web local") {
            if (localUrl.isBlank()) toast("Primero inicia el servidor") else generateQr(localUrl)
        })
        qrImage = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(20, 20, 20, 20)
        }
        content.addView(qrImage, LinearLayout.LayoutParams(-1, 620))
        content.addView(label("Los dispositivos deben estar en la misma Wi-Fi/hotspot. El nombre .local requiere que la red y el dispositivo cliente admitan mDNS."))

        hostnameEnabled.setOnCheckedChangeListener { _, checked ->
            getPreferences(0).edit().putBoolean("hostname_enabled", checked).apply()
            refreshLocalUrl()
        }
        hostnameInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                getPreferences(0).edit().putString("hostname", s?.toString() ?: "").apply()
                refreshLocalUrl()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        scroll.addView(content)
        root.addView(scroll)
        setContentView(root)
    }

    private val UriTextInput: Int get() = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI

    private fun label(value: String) = TextView(this).apply {
        text = value
        textSize = 15f
        setTextColor(android.graphics.Color.rgb(51, 65, 85))
        setPadding(0, 12, 0, 8)
    }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun chooseFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        startActivityForResult(intent, pickFolder)
    }

    @Deprecated("Deprecated in Android API, retained for broad compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickFolder && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            contentResolver.takePersistableUriPermission(uri, flags)
            folderUri = uri
            getPreferences(0).edit().putString("folder", uri.toString()).apply()
            updateFolderLabel()
            toast("Carpeta seleccionada")
        }
    }

    private fun updateFolderLabel() {
        val name = folderUri?.let { DocumentFile.fromTreeUri(this, it)?.name }
        folderText.text = if (name == null) "Ninguna carpeta seleccionada" else "Carpeta: $name"
    }

    private fun startServer() {
        val uri = folderUri
        if (uri == null) { toast("Selecciona primero la carpeta de tu web"); return }
        val port = portInput.text.toString().toIntOrNull()
        if (port == null || port !in 1024..65535) { toast("Usa un puerto entre 1024 y 65535"); return }
        val host = cleanHostname(hostnameInput.text.toString())
        if (hostnameEnabled.isChecked && host.isBlank()) {
            toast("Escribe un nombre local válido"); return
        }
        val intent = Intent(this, WebServerService::class.java).apply {
            action = WebServerService.ACTION_START
            putExtra(WebServerService.EXTRA_TREE_URI, uri.toString())
            putExtra(WebServerService.EXTRA_PORT, port)
            putExtra(WebServerService.EXTRA_HOSTNAME, if (hostnameEnabled.isChecked) host else "")
        }
        ContextCompat.startForegroundService(this, intent)
        running = true
        statusText.text = if (hostnameEnabled.isChecked) "Servidor iniciado. Anunciando $host.local…" else "Servidor iniciado (si el puerto está disponible)"
        detectAddresses(port)
    }

    private fun stopServer() {
        startService(Intent(this, WebServerService::class.java).setAction(WebServerService.ACTION_STOP))
        running = false
        statusText.text = "Servidor detenido"
    }

    private fun cleanHostname(value: String): String =
        value.trim().lowercase().removeSuffix(".local").replace(Regex("[^a-z0-9-]"), "-")
            .trim('-').take(40)

    private fun detectAddresses(port: Int = portInputOrDefault()) {
        val all = mutableListOf<Pair<String, String>>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val addresses = ni.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && !address.isLoopbackAddress) {
                        all.add(ni.displayName to address.hostAddress)
                    }
                }
            }
        } catch (_: Exception) {}
        addressesText.text = if (all.isEmpty()) "No se detectaron IPv4. Activa Wi-Fi/hotspot y vuelve a intentar."
            else all.joinToString("\n") { (iface, ip) -> "$iface  •  $ip" }
        preferredIp = all.firstOrNull { it.second.startsWith("192.168.") || it.second.startsWith("10.") || it.second.startsWith("172.") }?.second
            ?: all.firstOrNull()?.second ?: ""
        refreshLocalUrl(port)
    }

    private fun refreshLocalUrl(port: Int = portInputOrDefault()) {
        val host = cleanHostname(hostnameInput.text.toString())
        localUrl = when {
            hostnameEnabled.isChecked && host.isNotBlank() -> "http://$host.local:$port/"
            preferredIp.isNotBlank() -> "http://$preferredIp:$port/"
            else -> ""
        }
        urlText.text = if (localUrl.isBlank()) "No se pudo determinar una dirección local." else localUrl
    }

    private fun portInputOrDefault() = portInput.text.toString().toIntOrNull() ?: 8080

    private fun generateQr(value: String) {
        try {
            val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 640, 640)
            val bitmap = android.graphics.Bitmap.createBitmap(640, 640, android.graphics.Bitmap.Config.RGB_565)
            for (x in 0 until 640) for (y in 0 until 640) {
                bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
            qrImage.setImageBitmap(bitmap)
            toast("QR generado")
        } catch (e: Exception) { toast("No se pudo generar el QR: ${e.message}") }
    }

    private fun openPreview() {
        if (!running || localUrl.isBlank()) { toast("Inicia primero el servidor"); return }
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            loadUrl("http://127.0.0.1:${portInputOrDefault()}/")
        }
        setContentView(web)
    }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()
}
