package id.bereshp

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Hasil penilaian satu file. Disimpan supaya pemindaian berikutnya nggak mengulang dari nol. */
class Facts(val path: String, val size: Long, val mtime: Long) {
    var part: String? = null      // sidik jari sebagian isi
    var full: String? = null      // sidik jari seluruh isi
    var sharp = -1.0              // ketajaman; -1 belum dinilai, -2 gagal dibuka
    var mean = 0.0                // terang rata-rata 0..255
    var sd = 0.0                  // kontras
    var look = 0L                 // sidik jari tampilan foto
    var w = 0; var h = 0
    var text: String? = null      // P penting, U ucapan, T teks biasa, K kosong. Isi teksnya sendiri nggak disimpan.
    @Volatile var dirty = false
}

class Store(ctx: Context) : SQLiteOpenHelper(ctx, "nilai.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE nilai(path TEXT PRIMARY KEY,size INTEGER,mtime INTEGER,part TEXT,full TEXT,sharp REAL,mean REAL,sd REAL,look INTEGER,w INTEGER,h INTEGER,text TEXT)")
        db.execSQL("CREATE TABLE simpan(path TEXT PRIMARY KEY)")
    }
    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) {}

    fun load(): HashMap<String, Facts> {
        val m = HashMap<String, Facts>()
        readableDatabase.rawQuery("SELECT path,size,mtime,part,full,sharp,mean,sd,look,w,h,text FROM nilai", null).use { c ->
            while (c.moveToNext()) m[c.getString(0)] = Facts(c.getString(0), c.getLong(1), c.getLong(2)).apply {
                part = c.getString(3); full = c.getString(4); sharp = c.getDouble(5); mean = c.getDouble(6); sd = c.getDouble(7)
                look = c.getLong(8); w = c.getInt(9); h = c.getInt(10); text = c.getString(11)
            }
        }
        return m
    }

    @Synchronized fun save(all: Collection<Facts>) {
        val list = all.filter { it.dirty }
        if (list.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (f in list) {
                f.dirty = false
                db.insertWithOnConflict("nilai", null, ContentValues().apply {
                    put("path", f.path); put("size", f.size); put("mtime", f.mtime); put("part", f.part); put("full", f.full)
                    put("sharp", f.sharp); put("mean", f.mean); put("sd", f.sd); put("look", f.look); put("w", f.w); put("h", f.h); put("text", f.text)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun forget(paths: Collection<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try { for (p in paths) db.delete("nilai", "path=?", arrayOf(p)); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    fun kept(): HashSet<String> = HashSet<String>().also { s ->
        readableDatabase.rawQuery("SELECT path FROM simpan", null).use { c -> while (c.moveToNext()) s.add(c.getString(0)) }
    }
    fun keep(p: String) { writableDatabase.insertWithOnConflict("simpan", null, ContentValues().apply { put("path", p) }, SQLiteDatabase.CONFLICT_IGNORE) }
    fun clearKept() { writableDatabase.delete("simpan", null, null) }
}
