# Beres HP

Dua versi: **aplikasi Android** (`android/`) yang memeriksa seluruh HP, dan **versi web** (`public/`) yang memeriksa satu folder.

## Aplikasi Android

Mendaftar semua file, mencari yang dobel, menilai foto (buram, gelap, mirip), lalu membaca teks di gambar lama supaya bukti transfer dan tiket nggak ikut disarankan. Semua di HP, tanpa izin internet.

- `Engine.kt`: pemindaian dan aturan saran. Ubah aturan atau kalimat alasannya di sini.
- `Pictures.kt`: penilaian foto, baca teks, pratinjau.
- `Store.kt`: menyimpan hasil supaya pindai ulang cepat.
- `Trash.kt`: Sampah, balikin, hapus permanen.
- `assets/index.html`: tampilan.
- `tests/aplikasi.py`: tes di emulator. APK mentah dan screenshot masuk ke branch `hasil-apk`; APK ditandatangani terpisah dengan kunci yang nggak disimpan di repo.

## Versi web

Web app untuk merapikan folder di HP Android: pilih folder, cek file yang kemungkinan nggak kepake, pindahkan ke karantina, lalu balikin atau hapus permanen. Semua diproses di HP, tanpa server.

- `public/`: app-nya (HTML biasa, tanpa build). Netlify menayangkan folder ini.
- `tests/android.py`: tes di Chrome Android sungguhan lewat emulator.
- `.github/workflows/android.yml`: menjalankan tes itu setiap ada perubahan. Hasil dan screenshot masuk ke branch `hasil-tes`.

Butuh Chrome Android 132 ke atas dan alamat https.
