package id.bereshp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.sqrt

object Pictures {
    /** Buka gambar dengan sisi terpanjang paling besar [side] piksel. */
    fun open(f: File, side: Int, size: IntArray? = null): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.isMutableRequired = false
            val w = info.size.width; val h = info.size.height; val m = max(w, h)
            size?.let { it[0] = w; it[1] = h }
            if (m > side) d.setTargetSize(max(1, (w.toLong() * side / m).toInt()), max(1, (h.toLong() * side / m).toInt()))
        } else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            size?.let { it[0] = o.outWidth; it[1] = o.outHeight }
            var s = 1; while (max(o.outWidth, o.outHeight) / (s * 2) >= side) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })?.let { b ->
                val m = max(b.width, b.height)
                if (m > side) Bitmap.createScaledBitmap(b, max(1, b.width * side / m), max(1, b.height * side / m), true) else b
            }
        }
    } catch (e: Throwable) { null }

    /** Nilai ketajaman, terang, kontras, dan sidik jari tampilan. */
    fun judge(file: File, f: Facts) {
        val dim = IntArray(2)
        val b = open(file, 640, dim)
        if (b == null || b.width < 24 || b.height < 24) { f.sharp = -2.0; f.dirty = true; return }
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h); b.recycle()
        val g = IntArray(w * h); var sum = 0.0; var sq = 0.0
        for (i in px.indices) {
            val c = px[i]; val v = (299 * (c shr 16 and 255) + 587 * (c shr 8 and 255) + 114 * (c and 255)) / 1000
            g[i] = v; sum += v; sq += v.toDouble() * v
        }
        f.mean = sum / g.size; f.sd = sqrt(max(0.0, sq / g.size - f.mean * f.mean))
        // Ragam Laplacian di 8x8 petak, lalu ambil 6 petak paling tajam.
        // Jadi foto dengan latar buram tapi objeknya tajam tetap dianggap tajam.
        val scores = DoubleArray(64)
        for (ty in 0 until 8) for (tx in 0 until 8) {
            var s = 0.0; var q = 0.0; var n = 0
            for (y in 1 + ty * (h - 2) / 8 until 1 + (ty + 1) * (h - 2) / 8) for (x in 1 + tx * (w - 2) / 8 until 1 + (tx + 1) * (w - 2) / 8) {
                val i = y * w + x; val l = (4 * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w]).toDouble()
                s += l; q += l * l; n++
            }
            scores[ty * 8 + tx] = if (n == 0) 0.0 else q / n - (s / n) * (s / n)
        }
        scores.sort()
        f.sharp = sqrt(max(0.0, scores.takeLast(6).average()))
        // dHash 9x8: bandingkan terang tiap kotak dengan tetangga kanannya.
        val cell = Array(8) { r -> DoubleArray(9) { c ->
            var s = 0.0; var n = 0
            for (y in r * h / 8 until (r + 1) * h / 8) for (x in c * w / 9 until (c + 1) * w / 9) { s += g[y * w + x]; n++ }
            if (n == 0) 0.0 else s / n
        } }
        var bits = 0L
        for (r in 0 until 8) for (c in 0 until 8) bits = (bits shl 1) or (if (cell[r][c] > cell[r][c + 1]) 1L else 0L)
        f.look = bits; f.w = dim[0]; f.h = dim[1]; f.dirty = true
    }

    private val reader by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val important = Regex("\\b(transfer|berhasil|pembayaran|bukti|struk|invoice|nota|tagihan|total|rekening|referensi|rp\\.? ?\\d|idr|tiket|booking|kode|otp|pin|password|sandi|alamat|jadwal|surat|sertifikat|ktp|nik|npwp|sim|bpjs|paspor|passport|resi|garansi|kontrak|login|wifi|wi-fi)", RegexOption.IGNORE_CASE)
    private val greeting = Regex("selamat (pagi|siang|sore|malam|hari|tahun|ulang|idul|natal|berbuka|menunaikan|berpuasa|datang)|jum.?at (berkah|mubarak)|barakallah|semangat pagi|good (morning|night)|happy (birthday|new year|weekend)|mohon maaf lahir", RegexOption.IGNORE_CASE)

    fun read(file: File, f: Facts) {
        val b = open(file, 1280)
        f.text = if (b == null || b.width < 32 || b.height < 32) "K" else try {
            val t = Tasks.await(reader.process(InputImage.fromBitmap(b, 0)), 30, TimeUnit.SECONDS).text.replace('\n', ' ')
            when { important.containsMatchIn(t) -> "P"; greeting.containsMatchIn(t) -> "U"; t.count { it.isLetter() } > 12 -> "T"; else -> "K" }
        } catch (e: Exception) { android.util.Log.w("BeresHP", "baca teks gagal", e); null }
        f.dirty = true
    }

    /** Gambar kecil atau pratinjau besar untuk jenis file apa pun yang bisa digambar. */
    fun preview(ctx: Context, f: File, kind: String, side: Int): Bitmap? = try {
        when {
            kind == "img" -> open(f, side)
            kind == "vid" -> MediaMetadataRetriever().let { r -> try { r.setDataSource(f.path); r.getFrameAtTime(1_000_000)?.let { shrink(it, side) } } finally { r.release() } }
            f.name.endsWith(".pdf", true) -> ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { r -> r.openPage(0).use { p ->
                    val m = max(p.width, p.height)
                    Bitmap.createBitmap(max(1, p.width * side / m), max(1, p.height * side / m), Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                } }
            }
            f.name.endsWith(".apk", true) -> ctx.packageManager.getPackageArchiveInfo(f.path, 0)?.applicationInfo?.let { a ->
                a.sourceDir = f.path; a.publicSourceDir = f.path
                val d = a.loadIcon(ctx.packageManager)
                Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); d.setBounds(16, 16, 176, 176); d.draw(Canvas(it)) }
            }
            else -> null
        }
    } catch (e: Throwable) { null }

    private fun shrink(b: Bitmap, side: Int): Bitmap { val m = max(b.width, b.height); return if (m <= side) b else Bitmap.createScaledBitmap(b, max(1, b.width * side / m), max(1, b.height * side / m), true) }
}
