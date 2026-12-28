package id.bereshp

import android.content.Context
import android.media.MediaScannerConnection
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Sampah: <penyimpanan>/.BeresHP/<waktu dibuang>/<alamat asal>. File cuma dipindah, jadi cepat dan tanggalnya tetap. */
object Trash {
    class Bin(val id: Int, val file: File, val root: File, val rel: String, val at: Long, val size: Long)
    @Volatile private var bins: Map<Int, Bin> = emptyMap()
    private var next = 1
    fun bin(id: Int) = bins[id]

    @Synchronized fun put(ctx: Context, ids: List<Int>): JSONObject {
        val at = System.currentTimeMillis(); val ok = HashSet<Int>(); var bytes = 0L; val paths = ArrayList<String>()
        for (id in ids) {
            val i = Engine.item(id) ?: continue
            if (!i.file.isFile || i.file.length() != i.size) continue // berubah sejak dipindai: jangan disentuh
            val top = File(i.root, TRASH); val to = File(top, "$at/${i.rel}")
            to.parentFile?.mkdirs(); File(top, ".nomedia").let { if (!it.exists()) try { it.createNewFile() } catch (e: Exception) {} }
            if (!to.exists() && i.file.renameTo(to)) { ok.add(id); bytes += i.size; paths.add(i.file.path) }
        }
        Engine.drop(ok); refresh(ctx, paths)
        return JSONObject().put("ok", ok.size).put("bytes", bytes).put("fail", ids.size - ok.size)
    }

    @Synchronized fun list(): String {
        val m = LinkedHashMap<Int, Bin>(); val old = bins.values.associateBy { it.file.path }
        for (r in Engine.roots()) for (d in File(r, TRASH).listFiles().orEmpty()) {
            val at = d.name.toLongOrNull() ?: continue
            d.walkTopDown().filter { it.isFile }.forEach { f -> val id = old[f.path]?.id ?: next++; m[id] = Bin(id, f, r, f.path.substring(d.path.length + 1), at, f.length()) }
        }
        bins = m
        return JSONArray().also { a -> m.values.sortedByDescending { it.at }.forEach { a.put(JSONObject().put("i", it.id).put("n", it.file.name).put("p", it.rel).put("s", it.size).put("d", it.at).put("k", kind(it.file))) } }.toString()
    }
    fun kind(f: File) = Item(0, f, f, f.name, 0, 0).kind

    @Synchronized fun restore(ctx: Context, ids: List<Int>): JSONObject {
        var n = 0; val paths = ArrayList<String>()
        for (b in ids.mapNotNull { bins[it] }) {
            var to = File(b.root, b.rel); to.parentFile?.mkdirs(); var c = 2
            while (to.exists()) { val e = b.file.extension; to = File(to.parentFile, b.file.nameWithoutExtension + " (${c++})" + if (e.isEmpty()) "" else ".$e") }
            if (b.file.renameTo(to)) { n++; paths.add(to.path) }
        }
        tidy(); refresh(ctx, paths); return JSONObject().put("ok", n).put("fail", ids.size - n)
    }

    @Synchronized fun wipe(ids: List<Int>): JSONObject {
        var n = 0; var bytes = 0L
        for (b in ids.mapNotNull { bins[it] }) if (b.file.path.contains("/$TRASH/") && b.file.delete()) { n++; bytes += b.size }
        tidy(); return JSONObject().put("ok", n).put("bytes", bytes).put("fail", ids.size - n)
    }

    private fun tidy() { for (r in Engine.roots()) for (d in File(r, TRASH).listFiles().orEmpty()) if (d.isDirectory) d.walkBottomUp().forEach { if (it.isDirectory) it.delete() } } // delete() cuma berhasil untuk folder kosong
    private fun refresh(ctx: Context, p: List<String>) { for (c in p.chunked(200)) MediaScannerConnection.scanFile(ctx.applicationContext, c.toTypedArray(), null, null) }
}
