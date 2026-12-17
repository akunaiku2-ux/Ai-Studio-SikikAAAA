# Laporan tahap awal UI — 17 Desember 2026

**Status: Definition of Done belum terpenuhi.**

- Prompt tersimpan utuh dan sudah dipush. `main` hanya berisi LICENSE saat diperiksa; branch ini menambah scaffold enam modul dan kontrak B.5 tanpa perubahan tipe. Tidak ada perubahan di `main`.
- Draft [bahasa desain](../../design/DESIGN_LANGUAGE.md) dan [peta UI](../../design/AISTUDIO_UI_MAP.md) tersedia. Telaah situs ArtCraft/AI Studio dan audit visual referensi belum tuntas.
- `:designsystem` tidak memiliki dependensi modul proyek. `:ui` memakai `:contract` dan `:designsystem` tanpa Rust/Platform. Implementasi saat ini meliputi tema, segmented group, angka tabular, dan layar awal preferensi yang membaca/menyimpan melalui `UiDependencies`. Tidak ada WebView atau paket ikon extended pada sumber UI.
- Pemeriksaan yang dijalankan: perbandingan prompt byte-per-byte; arsip wrapper terbaca; parsing YAML/XML/TOML; pemindaian sumber UI. `./gradlew --version` tidak dapat berjalan tanpa Java. Tes kontras ditambahkan tetapi belum dieksekusi; tidak ada klaim Android build, lint, screenshot atau CI hijau.
- Lihat [blockers](BLOCKERS.md) dan [backlog](BACKLOG.md). Belum ada fake/katalog, alur chat/live/media, integrasi Platform/Rust, golden screenshot, atau dua putaran audit lulus.

## Lanjutan: irisan Prompts & Chat

- Tambahan native: drawer riwayat dengan pencarian, pemilih model untuk chat baru, riwayat pesan, draft repository, hitung token tertunda, aksi Kirim/Hentikan/Buat ulang, tampilan pemikiran yang dapat dibuka, serta rendering blok Markdown melalui kontrak (bukan parser Kotlin). Galat stream menjaga respons parsial.
- Ditambahkan empat tes reducer snapshot/galat/penghentian, belum dieksekusi. Nama resource Indonesia/Inggris dan TOML diperiksa statis. Build Android masih belum terverifikasi.
- Belum ada alur onboarding, pengubah model sesi aktif, lampiran, kemampuan app tetap streaming lintas navigasi, aksi kode/sitasi penuh, fake/katalog, atau layar lanjutan. Model picker memilih model untuk chat baru saja.
