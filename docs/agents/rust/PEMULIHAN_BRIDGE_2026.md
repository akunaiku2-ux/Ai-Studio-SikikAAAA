# Pemulihan bridge produksi

Commit `5c104ed` mengganti factory dan wiring UniFFI dengan gateway Kotlin yang
memang bisa dibangun tanpa Rust/NDK, tetapi belum setara: `liveConnect` selalu
mengembalikan error, dan aplikasi tidak lagi memakai core Rust. Ini bertentangan
dengan persyaratan master prompt untuk core Rust dan membuat pemeriksaan APK
UniFFI gagal. Karena itu bridge, pengujian, dan task native dari parent commit
tersebut dipulihkan secara selektif; perubahan lain dalam commit itu, termasuk
sanitasi error Rust dan konfigurasi secrets, tidak dibatalkan. Implementasi JVM
tetap disimpan sebagai kode, tetapi bukan gateway produksi atau fallback otomatis.

Build produksi kembali memerlukan Rust, cargo-ndk dan Android NDK; `skipRustBuild`
hanya cocok bila bindings dan library yang sesuai sudah tersedia. Keberhasilan
CI bukan pengganti uji Gemini, Drive, audio dan perangkat ARM64 sungguhan. Bukti
CI untuk baseline yang dipulihkan harus dicatat setelah seluruh pemeriksaan
selesai, bukan disimpulkan dari hasil sebelum `5c104ed`.
