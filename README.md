# Asisten Layar AI

Asisten AI yang mengambang di atas layar HP Android.

- Jendela chat bisa digeser (seret bagian biru di atas).
- Ukuran bisa diubah (tarik ◢ di pojok kanan bawah).
- Tombol — mengecilkan jadi bulatan "AI"; ketuk bulatan untuk membuka lagi.
- Ketik "buka YouTube" dan asisten membuka aplikasinya.

## Cara bikin APK lewat GitHub

1. Buat file-file ini di repo (di web GitHub: Add file > Create new file, ketik nama dengan `/` untuk membuat folder, tempel isinya, Commit):
   - `settings.gradle.kts`
   - `build.gradle.kts`
   - `gradle.properties`
   - `app/build.gradle.kts`
   - `app/src/main/AndroidManifest.xml`
   - `app/src/main/java/com/asistenlayar/MainActivity.kt`
   - `app/src/main/java/com/asistenlayar/FloatingService.kt`
   - `.github/workflows/build.yml`
2. Buka tab **Tindakan (Actions)**. Build jalan otomatis setelah commit, atau jalankan manual lewat "Build APK" > Run workflow.
3. Kalau sudah hijau, buka run-nya, turun ke **Artifacts**, unduh `AsistenLayar-APK`, ekstrak zip-nya.
4. Pasang `app-debug.apk` di HP (izinkan "pasang dari sumber tidak dikenal").

## Cara pakai

1. Buka aplikasi **Asisten Layar AI**.
2. Isi API key Anthropic (dari console.anthropic.com), tekan langkah 1 dan izinkan "tampil di atas aplikasi lain".
3. Tekan langkah 2 (Simpan & mulai asisten). Jendela AI muncul mengambang.

## Catatan penting

- **Jendela mini untuk aplikasi lain** (YouTube, WhatsApp, dll.) hanya jalan kalau ROM HP mendukung mode freeform. Di vivo Funtouch OS 11 kemungkinan besar tidak, jadi aplikasi terbuka layar penuh sementara jendela asisten tetap mengambang di atasnya.
- Setiap pesan dikirim ke API Anthropic, termasuk daftar nama aplikasi terpasang (supaya AI tahu nama aplikasi yang bisa dibuka). API ini berbayar sesuai pemakaian.
- Aplikasi tidak bekerja di latar belakang saat kamu tidak chat, jadi ringan dan tidak bikin HP panas. Kecilkan jadi bulatan kalau tidak dipakai, atau tutup dengan ✕.
- Kode ini belum dicoba di-build, jadi kalau Actions gagal, kirim teks error-nya supaya diperbaiki.
