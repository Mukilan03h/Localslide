package app.localslide

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.webkit.*
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/** A full-screen web view on the in-app server, with the microphone, file picker and downloads wired to Android. */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private var pendingMic: PermissionRequest? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        startForegroundService(Intent(this, EngineService::class.java))
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        val server = (application as App).server
        web = WebView(this)
        setContentView(web)
        window.statusBarColor = 0xFFF2EEE5.toInt()
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        with(web.settings) {
            javaScriptEnabled = true; domStorageEnabled = true; mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false; allowContentAccess = true; setSupportZoom(false)
            userAgentString = "$userAgentString LocalSlideApp"
        }
        CookieManager.getInstance().setAcceptCookie(true)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                if (u.host == "127.0.0.1" || u.host == "localhost") return false
                startActivity(Intent(Intent.ACTION_VIEW, u)); return true   // links to other sites open in the browser
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                if (request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    else { pendingMic = request; requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
                } else request.deny()
            }
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null); fileCallback = cb
                val accept = params.acceptTypes.flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
                val mimes = accept.mapNotNull { a ->
                    when {
                        a.contains('/') -> a
                        a == ".pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                        a.startsWith(".") -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(a.drop(1))
                        else -> null
                    }
                }.distinct()
                val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (mimes.size == 1) mimes[0] else "*/*")
                if (mimes.size > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toTypedArray())
                return try { startActivityForResult(i, 2); true } catch (e: Exception) { fileCallback = null; false }
            }
        }
        web.setDownloadListener { url, _, disposition, mime, _ -> download(url, disposition, mime) }
        if (state != null) web.restoreState(state) else web.loadUrl(server.startUrl)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        if (code == 1) {
            val req = pendingMic; pendingMic = null
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) req?.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else req?.deny()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code == 2) { fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data)); fileCallback = null }
        else super.onActivityResult(code, result, data)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else super.onBackPressed() }

    /** Save a finished file into Downloads, then offer to open or share it. */
    private fun download(url: String, disposition: String?, mime: String?) {
        val server = (application as App).server
        Thread {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.setRequestProperty("X-LocalSlide-Key", server.token)
                val cd = c.getHeaderField("Content-Disposition") ?: disposition ?: ""
                val name = Regex("filename\\*=UTF-8''([^;]+)").find(cd)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }
                    ?: URLUtil.guessFileName(url, cd, mime)
                val type = c.contentType ?: mime ?: "application/octet-stream"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, type)
                    if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = if (Build.VERSION.SDK_INT >= 29) contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) else null
                if (uri != null) {
                    contentResolver.openOutputStream(uri)!!.use { o -> c.inputStream.use { it.copyTo(o) } }
                    runOnUiThread {
                        Toast.makeText(this, "Saved to Downloads: $name", Toast.LENGTH_LONG).show()
                        val share = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        startActivity(Intent.createChooser(share, "Open or share $name"))
                    }
                } else {
                    val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!; val f = File(dir, name)
                    f.outputStream().use { o -> c.inputStream.use { it.copyTo(o) } }
                    runOnUiThread { Toast.makeText(this, "Saved: ${f.path}", Toast.LENGTH_LONG).show() }
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Could not save the file: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }
}
