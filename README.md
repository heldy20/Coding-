# XHMOOD

Aplikasi file manager Android native berbasis Kotlin, Jetpack Compose, dan Material 3.

## Build
- Android Studio terbaru dengan JDK 17
- Buka folder repository ini sebagai proyek Gradle.
- Jalankan `gradle :app:assembleDebug` atau build dari Android Studio.
- APK debug akan berada di `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions workflow tersedia di `.github/workflows/android.yml` untuk membangun APK debug saat workflow berjalan.

## Implementasi saat ini
- Dual pane untuk melihat dua direktori.
- Navigasi folder dan pemilihan banyak item.
- Copy, move, dan delete dengan konfirmasi.
- Repository operasi file, ZIP/extract ZIP, formatter hex.
- Entitas/DAO/database Room untuk bookmark (belum dihubungkan ke layar).
- Permission helper untuk membuka halaman izin akses semua file.

## Batasan yang belum selesai
Editor teks, APK installer/uninstaller, pencarian pada UI, bookmark UI, rename/create-folder UI, info file, tema gelap/terang yang dapat diubah, dan akses SD card melalui Storage Access Framework belum diimplementasikan.
Root explorer tidak menjalankan perintah root; RootChecker hanya mendeteksi keberadaan binary su. Tidak ada bypass, patching, atau cracking APK.

## Penyimpanan
Pada Android 11+, akses file luas membutuhkan persetujuan pengguna melalui pengaturan "All files access". Android versi lebih lama membutuhkan izin penyimpanan runtime. Perilaku izin perlu diuji pada perangkat target sebelum distribusi.
