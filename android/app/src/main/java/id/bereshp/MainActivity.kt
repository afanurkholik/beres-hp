package id.bereshp

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors

private const val HOST = "beres.local"

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val pool = Executors.newSingleThreadExecutor()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Engine.init(this)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.allowFileAccess = false; settings.allowContentAccess = false; settings.textZoom = 100
            setBackgroundColor(0xFFFFD60A.toInt())
            addJavascriptInterface(Bridge(), "App")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) = serve(r.url)
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.host != HOST
            }
            loadUrl("https://$HOST/")
        }
        setContentView(web)
    }
    override fun onResume() { super.onResume(); web.evaluateJavascript("window.resumed&&resumed()", null) }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = web.evaluateJavascript("window.goBack?goBack():false") { if (it != "true") finish() }
    override fun onDestroy() { web.destroy(); super.onDestroy() }

    private fun access() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun reply(type: String, data: ByteArray) = WebResourceResponse(type, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(data))
    /** Halaman dan gambar dilayani dari dalam aplikasi. Alamat lain selalu ditolak. */
    private fun serve(u: Uri): WebResourceResponse {
        val none = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        if (u.host != HOST) return none
        val s = u.pathSegments
        if (s.isEmpty()) return reply("text/html", assets.open("index.html").use { it.readBytes() })
        val id = s.getOrNull(1)?.toIntOrNull() ?: return none
        val f = if (s[0].startsWith("s")) Trash.bin(id)?.file else Engine.item(id)?.file
        f ?: return none
        if (s[0].endsWith("teks")) return reply("text/plain", f.inputStream().use { val b = ByteArray(4000); val n = it.read(b); if (n > 0) b.copyOf(n) else ByteArray(0) })
        val side = if (s[0].endsWith("besar")) 1600 else 320
        val cache = File(cacheDir, "kecil/" + Integer.toHexString((f.path + f.lastModified() + f.length()).hashCode()) + "_" + f.length() + ".jpg")
        if (side == 320 && cache.exists()) return reply("image/jpeg", cache.readBytes())
        val b = Pictures.preview(this, f, Trash.kind(f), side) ?: return none
        val o = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 82, o)
        if (side == 320) try { cache.parentFile?.mkdirs(); cache.writeBytes(o.toByteArray()) } catch (e: Exception) {}
        return reply("image/jpeg", o.toByteArray())
    }

    inner class Bridge {
        private fun ids(j: String) = JSONArray(j).let { a -> List(a.length()) { a.getInt(it) } }
        private fun later(cb: Int, f: () -> Any) = pool.execute { val r = try { f().toString() } catch (e: Throwable) { JSONObject().put("error", e.toString()).toString() }; runOnUiThread { web.evaluateJavascript("answered($cb,$r)", null) } }
        @JavascriptInterface fun access() = this@MainActivity.access()
        @JavascriptInterface fun ask() = runOnUiThread {
            if (Build.VERSION.SDK_INT >= 30) try { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) } catch (e: ActivityNotFoundException) { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
        @JavascriptInterface fun scan() { if (this@MainActivity.access()) Engine.scan() }
        @JavascriptInterface fun state() = Engine.state()
        @JavascriptInterface fun list() = Engine.list()
        @JavascriptInterface fun awake(on: Boolean) = runOnUiThread { if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        @JavascriptInterface fun age(d: Int) { Engine.age = d; Engine.publish(); Engine.scan() }
        @JavascriptInterface fun keep(id: Int) = Engine.keep(id)
        @JavascriptInterface fun clearKept() = Engine.clearKept()
        @JavascriptInterface fun trash(cb: Int, j: String) = later(cb) { Trash.put(this@MainActivity, ids(j)) }
        @JavascriptInterface fun bins(cb: Int) = later(cb) { Trash.list() }
        @JavascriptInterface fun restore(cb: Int, j: String) = later(cb) { Trash.restore(this@MainActivity, ids(j)) }
        @JavascriptInterface fun wipe(cb: Int, j: String) = later(cb) { Trash.wipe(ids(j)) }
        @JavascriptInterface fun play(id: Int, bin: Boolean) = runOnUiThread { startActivity(Intent(this@MainActivity, PlayerActivity::class.java).putExtra("id", id).putExtra("bin", bin)) }
        @JavascriptInterface fun openWith(id: Int) = runOnUiThread {
            val f = Engine.item(id)?.file ?: return@runOnUiThread
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://id.bereshp.files/$id"), mime(f.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try { startActivity(Intent.createChooser(i, f.name)) } catch (e: Exception) {}
        }
    }
    @Deprecated("Deprecated in Java") override fun onRequestPermissionsResult(c: Int, p: Array<out String>, g: IntArray) { web.evaluateJavascript("window.resumed&&resumed()", null) }
}

fun mime(n: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

/** Pemutar video dan audio sederhana. */
class PlayerActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent.getIntExtra("id", 0)
        val f = (if (intent.getBooleanExtra("bin", false)) Trash.bin(id)?.file else Engine.item(id)?.file) ?: return finish()
        val v = VideoView(this)
        setContentView(FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()); addView(v, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)) })
        val c = MediaController(this); c.setAnchorView(v); v.setMediaController(c)
        v.setOnPreparedListener { v.start(); c.show() }
        v.setOnErrorListener { _, _, _ -> finish(); true }
        v.setVideoPath(f.path)
    }
}

/** Meminjamkan satu file ke aplikasi lain, hanya baca, saat kamu menekan "Buka di aplikasi lain". */
class ShareProvider : ContentProvider() {
    private fun file(u: Uri) = u.lastPathSegment?.toIntOrNull()?.let { Engine.item(it)?.file }
    override fun onCreate() = true
    override fun openFile(u: Uri, m: String): ParcelFileDescriptor? = file(u)?.let { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
    override fun getType(u: Uri) = file(u)?.let { mime(it.name) }
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = file(u)?.let { f -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>(f.name, f.length())) } }
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
