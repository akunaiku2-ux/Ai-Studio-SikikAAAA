# Riset awal UI

- Temuan referensi: [bahasa desain](../../design/DESIGN_LANGUAGE.md).
- Penempatan kontrol: [peta UI](../../design/AISTUDIO_UI_MAP.md).
- Baseline Android mengikuti katalog Jetchat (`android/compose-samples`): AGP 9.5.3, Kotlin 2.5.0, Compose BOM 2026.12.00, SDK 37, Gradle 9.6.0. Ini versi yang terlihat pada sumber, bukan bukti resolusi/build lokal.
- API tema dan enam metode `MotionScheme` diperiksa pada sumber AndroidX; kompatibilitas artefak yang dipilih perlu diuji di runner Android.
- Kotlin Compose + Android library menjadi baseline. Pemilihan library screenshot dan navigasi ditunda hingga resolusi dependensi dapat diverifikasi.

## Telaah kode terpin dan sampel visual lanjutan

Catatan sumber per commit dan perbedaan antara pengamatan dan adaptasi kini ada di bagian “Telaah kode dan visual lanjutan” pada [bahasa desain](../../design/DESIGN_LANGUAGE.md). Screenshot Orion Settings dan Rhythm Home telah ditinjau; screenshot referensi lain belum. Situs ArtCraft dan AI Studio tetap tidak dapat diakses dari jaringan sandbox. Jangan menandai C.3/C.4 selesai dari temuan parsial ini.
