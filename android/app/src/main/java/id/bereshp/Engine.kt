package id.bereshp

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Calendar
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max

const val TRASH = ".BeresHP"
private const val DAY = 86_400_000L

class Item(val id: Int, val file: File, val root: File, val rel: String, val size: Long, val mtime: Long) {
    val name: String get() = file.name
    val ext = file.name.substringAfterLast('.', "").lowercase()
    val kind = when (ext) {
        "jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "avif", "gif" -> "img"
        "mp4", "mkv", "mov", "3gp", "webm", "avi", "m4v" -> "vid"
        "mp3", "m4a", "opus", "ogg", "wav", "aac", "amr", "flac" -> "aud"
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf", "odt", "epub" -> "doc"
        "apk", "xapk", "apks", "apkm" -> "apk"
        "zip", "rar", "7z", "tar", "gz" -> "zip"
        else -> ""
    }
    val date: Long = nameDate(file.name).let { if (it in 1 until mtime) it else mtime }
    val hidden = rel.split('/').any { it.startsWith(".") }
    val wa = rel.contains("WhatsApp", true) || Regex("-WA\\d{4}").containsMatchIn(name)
    val shot = kind == "img" && Regex("screenshot|screen_shot|tangkapan", RegexOption.IGNORE_CASE).containsMatchIn(rel)
    lateinit var facts: Facts
    var apk: android.content.pm.PackageInfo? = null; var apkRead = false
    // saran
    var cat = ""; var why = ""; var safe = false; var pair = 0

    companion object {
        private val rx = Regex("(?:^|\\D)(20[0-3]\\d)[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\\d|3[01])(?:[-_. ]+([01]\\d|2[0-3])[-_.]?([0-5]\\d)[-_.]?([0-5]\\d))?(?=\\D|$)")
        fun nameDate(n: String): Long {
            val g = rx.find(n)?.groupValues ?: return 0
            return Calendar.getInstance().apply { clear(); set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toIntOrNull() ?: 0, g[5].toIntOrNull() ?: 0, g[6].toIntOrNull() ?: 0) }.timeInMillis
        }
    }
}

/** Alur: daftar semua file (cepat) -> cari yang dobel -> nilai foto -> baca teks gambar. Saran diperbarui di tiap tahap. */
object Engine {
    private lateinit var app: Context
    private lateinit var store: Store
    private var nextId = 1
    @Volatile var items: List<Item> = emptyList(); private set
    @Volatile private var byId: Map<Int, Item> = emptyMap()
    @Volatile var running = false; private set
    @Volatile private var phase = ""
    private val done = AtomicInteger(); @Volatile private var total = 0
    @Volatile private var version = 0
    @Volatile private var suggestions = "[]"
    @Volatile private var important = 0
    @Volatile private var kept = HashSet<String>()
    private val lock = Any()

    fun init(c: Context) { if (!::app.isInitialized) { app = c.applicationContext; store = Store(app) } }
    fun item(id: Int) = byId[id]
    private val prefs get() = app.getSharedPreferences("atur", 0)
    var age: Int get() = prefs.getInt("umur", 90); set(v) { prefs.edit().putInt("umur", v).apply() }

    fun roots(): List<File> {
        val main = Environment.getExternalStorageDirectory()
        val extra = if (Build.VERSION.SDK_INT >= 30) app.getSystemService(StorageManager::class.java).storageVolumes.filter { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }.mapNotNull { it.directory } else emptyList()
        return (listOf(main) + extra).distinctBy { it.path }
    }

    fun state(): String {
        val s = try { StatFs(Environment.getExternalStorageDirectory().path) } catch (e: Exception) { null }
        return JSONObject().put("run", running).put("phase", phase).put("done", done.get()).put("total", total).put("v", version)
            .put("files", items.size).put("disk", s?.totalBytes ?: 0).put("free", s?.availableBytes ?: 0)
            .put("important", important).put("kept", kept.size).put("age", age).toString()
    }
    fun list() = suggestions

    fun scan() {
        synchronized(lock) { if (running) return; running = true }
        Thread {
            try { work() } catch (e: Throwable) { android.util.Log.e("BeresHP", "pindai gagal", e) }
            finally { try { store.save(items.map { it.facts }) } catch (e: Throwable) {}; phase = ""; running = false; publish() }
        }.start()
    }

    private fun stage(name: String, n: Int) { done.set(0); total = n; phase = name }

    private fun work() {
        stage("Mendaftar semua file", 0)
        kept = store.kept()
        val same = items.associate { it.file.path to it.id } // nomor file tetap sama setelah pindai ulang
        val old = store.load(); val out = ArrayList<Item>()
        for (r in roots()) walk(r, r, out, old, same)
        items = out; byId = out.associateBy { it.id }
        val alive = out.mapTo(HashSet()) { it.file.path }
        store.forget(old.keys.filter { it !in alive })
        publish()

        // 1. File dobel: ukuran sama -> potongan isi sama -> seluruh isi sama
        val sameSize = out.filter { it.size >= 10_000 && usable(it) }.groupBy { it.size }.values.filter { it.size > 1 }
        val cand = sameSize.flatten()
        stage("Mencari file dobel", cand.size)
        parallel(cand) { if (it.facts.part == null) { it.facts.part = hash(it.file, true); it.facts.dirty = true } }
        val again = cand.filter { it.facts.part != null }.groupBy { it.size to it.facts.part }.values.filter { it.size > 1 }.flatten()
        stage("Memastikan isinya sama persis", again.size)
        parallel(again) { if (it.facts.full == null) { it.facts.full = hash(it.file, false); it.facts.dirty = true } }
        publish()

        // 2. Nilai foto
        val pics = out.filter { it.kind == "img" && it.ext != "gif" && it.size > 15_000 && usable(it) }
        stage("Menilai foto", pics.size)
        parallel(pics, 150) { if (it.facts.sharp == -1.0) Pictures.judge(it.file, it.facts) }
        publish()

        // 3. Baca teks, hanya untuk gambar yang calon disarankan
        val now = System.currentTimeMillis()
        val texts = pics.filter { (((it.shot || it.wa) && now - it.date > age * DAY) || blurry(it.facts) || dark(it.facts)) && it.facts.sharp >= 0 }
        stage("Membaca teks di gambar", texts.size)
        for ((i, t) in texts.withIndex()) { if (t.facts.text == null) Pictures.read(t.file, t.facts); done.incrementAndGet(); if (i % 40 == 39) publish() }
    }

    private fun parallel(l: List<Item>, every: Int = 0, f: (Item) -> Unit) {
        val pool = Executors.newFixedThreadPool((Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4))
        for (i in l) pool.execute { try { f(i) } catch (e: Throwable) { android.util.Log.w("BeresHP", i.rel, e) }; val n = done.incrementAndGet(); if (every > 0 && n % every == 0) publish() }
        pool.shutdown(); pool.awaitTermination(6, TimeUnit.HOURS)
        store.save(l.map { it.facts })
    }

    private fun walk(root: File, dir: File, out: ArrayList<Item>, old: Map<String, Facts>, same: Map<String, Int>) {
        val stack = ArrayDeque<File>(); stack.add(dir)
        while (stack.isNotEmpty()) {
            for (f in stack.removeLast().listFiles() ?: continue) {
                val rel = f.path.substring(root.path.length + 1)
                if (f.isDirectory) {
                    if (rel == TRASH || rel == "Android/data" || rel == "Android/obb") continue
                    if (rel.contains("WhatsApp", true) && (f.name == "Databases" || f.name == "Backups")) continue // cadangan chat
                    stack.add(f)
                } else {
                    if (f.name == ".nomedia" || f.name.startsWith(".trashed-") || Regex("\\.crypt\\d*$").containsMatchIn(f.name)) continue
                    val i = Item(same[f.path] ?: nextId++, f, root, rel, f.length(), f.lastModified())
                    val o = old[f.path]
                    i.facts = if (o != null && o.size == i.size && o.mtime == i.mtime) o else Facts(f.path, i.size, i.mtime)
                    out.add(i); done.incrementAndGet()
                }
            }
        }
    }

    /** File milik aplikasi lain atau di folder tersembunyi nggak pernah disarankan, kecuali yang memang sisa sementara. */
    private fun usable(i: Item) = (!i.hidden || i.rel.contains("/.Statuses/")) && (!i.rel.startsWith("Android/") || i.rel.startsWith("Android/media/com.whatsapp"))

    private fun hash(f: File, part: Boolean): String? = try {
        val md = MessageDigest.getInstance("SHA-256"); val buf = ByteArray(if (part) 65_536 else 1 shl 20)
        RandomAccessFile(f, "r").use { r ->
            if (part) for (at in longArrayOf(0, r.length() / 2, max(0, r.length() - buf.size))) { r.seek(at); val n = r.read(buf); if (n > 0) md.update(buf, 0, n) }
            else while (true) { val n = r.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (e: Exception) { null }

    private fun blurry(f: Facts) = f.sharp in 0.0..5.5 && f.mean > 14 && f.sd > 10
    private fun dark(f: Facts) = f.sharp >= 0 && (f.mean <= 14 || (f.mean < 24 && f.sd < 10))

    // ---------- Aturan saran ----------
    private fun ago(t: Long): String { val d = ((System.currentTimeMillis() - t) / DAY).toInt(); return when { d >= 730 -> "${d / 365} tahun lalu"; d >= 365 -> "setahun lalu"; d >= 60 -> "${d / 30} bulan lalu"; d >= 30 -> "sebulan lalu"; d >= 1 -> "$d hari lalu"; else -> "hari ini" } }
    private fun where(i: Item) = i.rel.substringBeforeLast('/', "").substringAfterLast('/').ifEmpty { "penyimpanan utama" }
    private fun copyish(i: Item) = Regex("(^|/)(Sent|Private|\\.Statuses)/|\\(\\d+\\)|copy|salinan", RegexOption.IGNORE_CASE).containsMatchIn(i.rel)

    fun publish() = synchronized(lock) {
        val all = items; val now = System.currentTimeMillis(); val limit = age * DAY; val pm = app.packageManager
        for (i in all) { i.cat = ""; i.why = ""; i.safe = false; i.pair = 0 }
        val anchor = HashSet<Int>() // file yang dijanjikan "disimpan": nggak boleh ikut disarankan
        fun put(i: Item, cat: String, safe: Boolean, why: String, pair: Item? = null) {
            if (i.cat.isEmpty() && i.id !in anchor && i.file.path !in kept) { i.cat = cat; i.safe = safe; i.why = why; if (pair != null) { i.pair = pair.id; anchor.add(pair.id) } }
        }
        // sisa sementara
        for (i in all) when {
            i.ext in setOf("tmp", "temp", "crdownload", "part", "partial") && now - i.mtime > DAY -> if (!i.rel.startsWith("Android/")) put(i, "sisa", true, "Sisa unduhan atau file sementara yang nggak selesai.")
            i.rel.contains(".thumbnails/") && i.kind == "img" -> put(i, "sisa", true, "Gambar kecil otomatis dari galeri. HP akan bikin lagi kalau perlu.")
            i.size == 0L && usable(i) && i.kind.isNotEmpty() -> put(i, "sisa", true, "File kosong, ukurannya 0.")
        }
        // pemasang aplikasi
        for (i in all) if (i.ext == "apk" && usable(i)) {
            if (!i.apkRead) { i.apkRead = true; i.apk = try { pm.getPackageArchiveInfo(i.file.path, 0) } catch (e: Throwable) { null } }
            val a = i.apk
            @Suppress("DEPRECATION") val have = a?.let { try { pm.getPackageInfo(it.packageName, 0) } catch (e: Exception) { null } }
            @Suppress("DEPRECATION") when {
                a != null && have != null && a.versionCode <= have.versionCode -> put(i, "apk", true, "File pemasang ${have.applicationInfo?.loadLabel(pm) ?: a.packageName}. Aplikasinya sudah terpasang, jadi file ini nggak dipakai lagi.")
                a != null && have != null -> {}
                now - i.date > limit -> put(i, "apk", false, "File pemasang dari ${ago(i.date)}, dan aplikasinya nggak terpasang di HP ini.")
            }
        }
        // dobel persis
        for (g in all.filter { it.facts.full != null && it.cat.isEmpty() }.groupBy { it.size to it.facts.full }.values) if (g.size > 1) {
            val s = g.sortedWith(compareBy({ it.file.path !in kept }, { copyish(it) }, { it.wa }, { it.date }, { it.rel.length })); val k = s[0]
            for (i in s.drop(1)) put(i, "dobel", true, "Isinya sama persis dengan “${k.name}” di folder ${where(k)}. Yang itu disimpan.", k)
        }
        // foto
        val pics = all.filter { it.kind == "img" && !it.shot && it.facts.sharp >= 0 && usable(it) }
        for (i in pics) {
            val f = i.facts; if (f.text == "P") continue
            if (dark(f)) put(i, "buram", false, "Fotonya hampir gelap total, mungkin kepencet.")
            else if (blurry(f)) put(i, "buram", false, "Fotonya buram. Ketajamannya cuma ${(f.sharp * 100 / 40).toInt().coerceIn(1, 13)} dari 100, foto yang jelas biasanya di atas 25.")
        }
        // mirip: jepretan berdekatan yang tampilannya hampir sama, simpan yang paling tajam
        val seq = pics.filter { it.cat.isEmpty() && it.id !in anchor && it.facts.sd > 15 }.sortedBy { it.date }; val used = HashSet<Int>()
        for ((n, i) in seq.withIndex()) {
            if (i.id in used) continue
            val g = arrayListOf(i)
            for (j in n + 1 until minOf(seq.size, n + 30)) {
                val o = seq[j]; if (o.date - i.date > 180_000) break
                if (o.id !in used && java.lang.Long.bitCount(o.facts.look xor i.facts.look) <= 8 && abs(o.facts.mean - i.facts.mean) < 25 && (o.facts.w > o.facts.h) == (i.facts.w > i.facts.h)) g.add(o)
            }
            if (g.size < 2) continue
            g.forEach { used.add(it.id) }
            val k = g.maxWith(compareBy({ it.file.path in kept }, { it.facts.sharp }, { it.size }))
            for (o in g) if (o !== k && o.facts.text != "P") put(o, "mirip", false, if (k.facts.sharp > o.facts.sharp * 1.08) "Mirip dengan “${k.name}”, dan yang itu lebih tajam." else "Mirip dengan “${k.name}” yang diambil hampir bersamaan. Cukup simpan satu.", k)
        }
        // gambar berteks, screenshot, WhatsApp, video, unduhan
        var skip = 0
        for (i in all) {
            if (i.cat.isNotEmpty() || !usable(i)) continue
            val aged = now - i.date > limit; val t = i.facts.text
            if (i.kind == "img" && (i.shot || i.wa) && aged) {
                if (t == "P") { skip++; continue }
                if (t == null && i.ext != "gif" && i.size > 15_000 && i.facts.sharp != -2.0) continue // teksnya belum dibaca
            }
            when {
                i.kind == "img" && t == "U" -> put(i, "ucapan", false, "Gambar ucapan, bukan foto. Dikirim ${ago(i.date)}.")
                i.shot && aged -> put(i, "screenshot", false, "Screenshot dari ${ago(i.date)}. " + if (t == "T") "Ada teksnya, tapi nggak kelihatan penting." else "Nggak ada teks penting yang kebaca.")
                i.rel.contains("/.Statuses/") -> put(i, "wa", true, "Status WhatsApp orang lain yang pernah kamu lihat.")
                i.kind == "vid" && i.size >= 100_000_000 -> put(i, "video", false, "Video besar dari ${ago(i.date)}. " + if (i.wa) "Asalnya dari WhatsApp." else "Pindahkan ke laptop atau Drive dulu kalau masih perlu.")
                i.wa && aged -> put(i, "wa", false, when (i.kind) { "vid" -> "Video"; "aud" -> "Pesan suara atau audio"; "doc" -> "Dokumen"; "img" -> "Gambar"; else -> "File" } + " WhatsApp dari ${ago(i.date)}. Kalau dihapus, nggak bisa dibuka lagi dari chat.")
                i.rel.startsWith("Download/") && aged && i.kind.isNotEmpty() -> put(i, "unduhan", false, "Diunduh ${ago(i.date)}" + if (i.kind == "zip") ". Biasanya ZIP nggak perlu lagi setelah diekstrak." else " dan masih di folder Download.")
            }
        }
        important = skip
        val arr = JSONArray()
        fun brief(i: Item) = JSONObject().put("i", i.id).put("n", i.name).put("p", i.rel).put("s", i.size).put("d", i.date).put("k", i.kind)
        for (i in all) if (i.cat.isNotEmpty()) arr.put(brief(i).put("c", i.cat).put("w", i.why).put("a", i.safe).apply { if (i.pair != 0) byId[i.pair]?.let { put("k2", brief(it)) } })
        suggestions = arr.toString(); version++
    }

    fun keep(id: Int) { val i = byId[id] ?: return; store.keep(i.file.path); synchronized(lock) { kept = HashSet(kept).apply { add(i.file.path) } }; publish() }
    fun clearKept() { store.clearKept(); synchronized(lock) { kept = HashSet() }; publish() }
    fun drop(ids: Set<Int>) { synchronized(lock) { items = items.filter { it.id !in ids }; byId = items.associateBy { it.id } }; publish() }
}
