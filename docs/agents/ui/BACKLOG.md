# Backlog UI — irisan berukuran PR

Kotak dicentang hanya bila kriteria butir terbukti. `Parsial` berarti kode/dokumen tersedia, bukan kelulusan.

- [ ] C.1/C.9: konsolidasi scaffold dengan PLATFORM; SDK dan resolver bisa build; UI checks hijau di PR dan `main`. Scaffold di main sudah diadopsi; run PR 50087383679 lulus unit dan lint. UI checks main lulus; perbaikan guard pada main mengenali judul [ui], dan guard PR #45 lulus.
- [ ] C.2/C.3: audit keenam referensi (kode, tema, tangkapan layar), selesaikan token dan aturan aksesibilitas. Parsial: `docs/design/DESIGN_LANGUAGE.md`.
- [ ] C.4: cocokkan fitur AI Studio dengan dokumentasi publik resmi dan lengkapi matriks kemampuan model. Parsial: `AISTUDIO_UI_MAP.md` dan `RESEARCH.md`.
- [ ] C.5: tema, aksen, gerak terbatas dan tes kontras. Parsial: `AiStudioTheme`, tes kontras inti lulus di CI; kontras seluruh komponen belum diaudit.
- [ ] C.5: Sym, tonal icons, segmented item, animated sheet close, progress expressive, pil/chip/spring, kartu kode. Progres wavy dan jalur statis reduce motion ditulis.
- [ ] C.7: fake chat dan akun terisolasi, skenario lambat/galat/kosong. Kode dan tes fake chat/akun lulus di CI; skenario perlu diperluas.
- [ ] C.7: fake semua repository tambahan. Activity katalog debug empat tema dan scenario picker sudah ditulis; fake mendukung transkrip Live teks dan gambar; preview kamera, audio/video serta ekspor belum didukung.
- [ ] C.6.1: navigasi adaptif dan predictive/shared back, ViewModel factory dan SavedStateHandle. Parsial: halaman Compose dengan `rememberSaveable`.
- [ ] C.6.2–3: top bar/filter model, switcher akun, drawer mode dan pengelompokan riwayat. Parsial: filter model chat baru dan aktif, switcher akun, pencarian dan kelompok riwayat tanggal lokal; tes pergantian model dan isolasi akun lulus pada CI f4237d4.
- [ ] C.6.4: feed, sitasi, aksi pesan, thinking duration, code card dan auto-scroll. Parsial: AST, teks parsial, thinking expandable, aksi edit/ulang/salin/token, sitasi HTTP(S), kartu kode dan layar penuh. Scroll mengikuti streaming dan ada tombol menuju akhir; tes Compose drag sentuh dan kembali ke akhir lulus pada PR #77. Durasi thinking dan verifikasi TalkBack/perangkat masih terbuka.
- [ ] C.6.5: lampiran dengan SAF/kamera/progres, Live Mode, chip alat. Parsial: composer teks/draf/token, picker kamera/galeri/dokumen/audio, progres unggah wavy, dan tombol Live. Chip alat yang dikonfigurasi dan shortcut ke Run Settings ditambahkan; verifikasi perangkat belum tuntas.
- [ ] C.6.6: run settings tiga tab, validasi dan wiring semua parameter/alat/kemampuan via `updateSession`. Parsial: system, sampling, stop sequences, thinking level/budget, media resolution, JSON schema, tools dan safety serta pemulihan form. Amandemen 0001 dipakai untuk gerbang capability dan toggle Interactions. Tes unit/Compose tersedia; metadata kapabilitas Rust dari PR #46 perlu diverifikasi bersama UI; Platform #49 telah menangani ID usang (#44); audit perangkat tetap terbuka.
- [ ] C.6.7: Live screen, izin kontekstual, CameraX preview, mic meter, transkrip, suara dan stop ditulis. Opsi Live memiliki semantik switch; setup dapat digulir pada teks besar; transkrip tetap terlihat setelah sesi berakhir dan galat dipetakan ke pesan yang dapat ditindaklanjuti. Tes unit dan Compose untuk kasus ini lulus di CI PR #53, #56, #57, #60 dan #62. Verifikasi perangkat/TalkBack, metadata model, aksi interupsi manual, kamera dan audio nyata masih terbuka.
- [ ] C.6.8: formulir empat mode, progres, Coil/Media3, simpan lewat repository ditulis. Fake gambar tersedia; kompatibilitas per model, hasil audio/video dan verifikasi perangkat masih terbuka.
- [ ] C.6.9: CRUD, cari, dan terapkan templat. Implementasi dan tes fake lulus pada CI; audit perilaku lengkap masih terbuka.
- [ ] C.6.10: pohon berkas, tampilan kode, share ZIP via URI konten, dan preview eksternal atas konfirmasi. Kode dan tes pohon ada; FileProvider Platform dan verifikasi UI belum terbukti.
- [ ] C.6.11: akun/key/Drive, tema dan preferensi lengkap, bantuan dan diagnostik. Parsial: tema/gerak/aksen/wrap, masuk dan keluar, validasi key, scope serta sync Drive dan diagnostik. Impor/ekspor prompt JSON lewat SAF telah ditulis; pembaca JSON berbatas diuji pada PR #68, namun integrasi picker perangkat belum; panduan parameter bilingual telah ditambahkan; validasi menyeluruh masih terbuka.
- [ ] C.6.12: CTA masuk, pengaturan key serta penautan Drive tersedia; onboarding bertahap dan audit keadaan kosong/galat/luring semua mode belum tuntas.
- [ ] C.8: tes reducer/ViewModel untuk stream, stop, draf, akun, pengaturan; jalankan lint. Parsial: reducer stream, error dan stop; tes Compose simpan Run Settings, isolasi akun, scroll (#77), stop dan retensi draf (#78) lulus di CI.
- [ ] C.8–9: tes Compose JVM + golden empat tema, scan dependency, laporan CI dan audit performa/a11y.
- [ ] C.10: verifikasi build terintegrasi Platform/Rust tanpa mengubah wilayah mereka.
- [ ] C.11–12: dua audit penuh bersih, laporan dengan bukti unit/Compose/golden/lint/main hijau. Semua lima butir DoD masih terbuka.
