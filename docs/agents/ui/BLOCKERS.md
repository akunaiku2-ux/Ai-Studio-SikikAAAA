# Blockers — 17 Desember 2026

- Sandbox tidak memiliki JDK dan Android SDK. `./gradlew --version` gagal sebelum Gradle berjalan karena `JAVA_HOME` tidak disetel dan `java` tidak ditemukan. Resolver Google Maven dan unduhan SDK tidak termasuk host outbound sandbox. Build Android perlu runner dengan JDK, SDK 37, dan akses repositori Gradle/Google.
- Situs ArtCraft dan antarmuka AI Studio tidak tersedia melalui akses jaringan sandbox; GitHub README ArtCraft ditinjau sebagai sumber berbeda. Peta di bawah adalah rancangan berbasis kontrak, bukan verifikasi produk Desember 2026.
- `main` hanya memuat LICENSE saat fetch awal. Scaffold bersama dibuat di branch sesi sesuai B.3a. Rust, Platform, dan launcher belum terintegrasi.
