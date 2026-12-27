# Beres HP

Web app untuk merapikan folder di HP Android: pilih folder, cek file yang kemungkinan nggak kepake, pindahkan ke karantina, lalu balikin atau hapus permanen. Semua diproses di HP, tanpa server.

- `public/`: app-nya (HTML biasa, tanpa build). Netlify menayangkan folder ini.
- `tests/android.py`: tes di Chrome Android sungguhan lewat emulator.
- `.github/workflows/android.yml`: menjalankan tes itu setiap ada perubahan. Hasil dan screenshot masuk ke branch `hasil-tes`.

Butuh Chrome Android 132 ke atas dan alamat https.
