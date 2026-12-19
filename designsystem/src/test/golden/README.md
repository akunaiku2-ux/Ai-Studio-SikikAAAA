# Golden tema Compose

Keempat PNG adalah baseline komponen `SegmentedGroup` pada `AiStudioTheme` Light, Dark, Dusk dan OLED. Input sintetis, aksen default, warna dinamis mati, gerak dikurangi; Robolectric API 34, mdpi, viewport 320×480 dp. `StudioGoldenTest` merekam hasil **hanya ke `build/golden-actual/`** dengan Roborazzi 1.59.0 lalu membandingkan tiap piksel dengan PNG yang di-commit. UI checks memakai Ubuntu 24.04 dan JDK 17. Perubahan atau file hilang harus menggagalkan tes, bukan memperbarui baseline otomatis.

Untuk pembaruan yang disengaja, jalankan `./gradlew :designsystem:testDebugUnitTest --tests '*StudioGoldenTest'` pada runner Android yang setara. Jika desain berubah, bandingkan dan tinjau PNG dalam `designsystem/build/golden-actual/` terhadap baseline, lalu salin ke direktori ini, commit, dan jalankan ulang tes. Jangan terima hasil yang kosong, rusak, atau berbeda tanpa penjelasan. Perubahan versi renderer/font atau sistem operasi juga memerlukan tinjauan. Snapshot ini hanya mencakup komponen inti pada empat tema tetap, bukan seluruh layar, semua aksen, dynamic color, atau aksesibilitas perangkat.

Baseline awal dibuat oleh UI checks pada commit `0b30acc`, lalu keempat gambar ditinjau secara visual sebelum di-commit. Tes pembanding juga memiliki pemeriksaan sintetis satu piksel berubah; ini bukan pengganti meninjau diff saat memperbarui baseline.

Perubahan celah 2 dp: kandidat Robolectric untuk Dark ditinjau (run UI `50444258439`); tepat 416 piksel pada persegi x=16–223, y=92–93 berubah ke `surfaceContainer`. Baseline tema lain diperbarui pada area identik ke warna kontainer masing-masing; tes pembanding CI tetap harus membuktikan seluruh hasil renderer cocok sebelum merge.
