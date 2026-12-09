# Asisten Layar AI (maskot CARLEY)

Maskot 3D CARLEY mengambang di atas layar HP Android.

- Seret maskot untuk memindah. Posisinya diingat.
- Ketuk maskot untuk membuka panel (maskot tidak hilang). Ketuk lagi untuk menutup panel.
- Tab **Aplikasi**: daftar pilihanmu. Ketuk + untuk menambah aplikasi terpasang atau situs web. Ketuk untuk membuka, tahan untuk menghapus.
- Tab **Chat**: ngobrol dengan AI. Maskot bereaksi (berpikir, menjawab). Ketik "buka YouTube" dan AI membuka aplikasinya.
- Header biru bisa diseret, tarik ◢ untuk mengubah ukuran jendela.

## Cara bikin APK lewat GitHub

1. Taruh file-file ini di repo (struktur folder harus sama):
   - `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`
   - `app/build.gradle.kts`
   - `app/src/main/AndroidManifest.xml`
   - `app/src/main/assets/mascot.html`
   - `app/src/main/java/com/asistenlayar/MainActivity.kt`
   - `app/src/main/java/com/asistenlayar/FloatingService.kt`
   - `.github/workflows/build.yml`
2. Buka tab **Tindakan (Actions)**. Build jalan otomatis setelah commit.
3. Kalau hijau, unduh artifact `AsistenLayar-APK`, ekstrak, pasang `app-debug.apk`.
4. Setiap build memakai kunci penanda tangan berbeda, jadi **copot dulu aplikasi lama** sebelum memasang yang baru.

## Cara pakai

1. Buka aplikasi **Asisten Layar AI**, isi API key Anthropic.
2. Langkah 1: izinkan "tampil di atas aplikasi lain".
3. Langkah 2: Simpan & mulai. Maskot muncul di layar.

## Catatan penting

- **Aplikasi terpasang jadi jendela mini** hanya berhasil kalau HP mendukung mode freeform. Di vivo Funtouch OS 11 kemungkinan besar tidak, jadi aplikasi terbuka layar penuh (halaman utama aplikasi menampilkan status dukungan HP-mu).
- **Situs web** (mis. m.youtube.com) dibuka di jendela milik aplikasi ini, jadi pasti mengambang, bisa digeser dan diubah ukuran. Untuk mengetik di dalamnya, ketuk kolom ketik dua kali (pertama membuat jendela bisa menerima keyboard).
- Maskot memuat Three.js dari internet. Tanpa internet maskot menampilkan tulisan "Maskot butuh internet".
- Hemat suhu: animasi maskot dibatasi 15 fps saat diam dan berhenti saat layar mati.
- Setiap pesan chat dikirim ke API Anthropic bersama daftar nama aplikasi terpasang. API ini berbayar sesuai pemakaian.
- Kode ini belum dicoba di-build di sini. Kalau Actions gagal, kirim teks error-nya.
