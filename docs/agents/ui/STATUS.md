# Status UI — riwayat dan status

**Status terkini (26 Desember 2026):** Seluruh pekerjaan lane UI yang dapat diverifikasi dari sandbox telah ter-merge ke `main` dengan bukti per PR di [issue #141](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/141) — rantai test-only dan perbaikan kecil sesi Arena dari #360 sampai #500 (termasuk golden `StudioProgress` #458, golden ochre #452, golden `TonalCircleIcon` #484, `AiModalSheet` dismissible/reduce-motion #463, sign-out `TemplateDraftStore` #469, `buildMediaRequest` #481, validasi URL avatar #500). Inventaris golden kini 17 PNG di `designsystem/src/test/golden/` (default 4, ochre 5, `progress-*` 4, `tonal-*` 4), semua dikunci perbandingan piksel ketat dan direkam lewat langkah CI yang hanya menambah file baru. Audit putaran kedua atas fungsi murni modul `ui`/`designsystem` bersih cabang demi cabang; lokalisasi `values`/`values-en` 295/295 string identik tanpa mismatch placeholder. Satu flake tercatat (#141): timeout `TemplateEditorRetryTest` satu kali di main dengan rerun hijau — akan diinvestigasi akarnya hanya bila berulang. Tes ini tidak membuktikan SAF, media, mikrofon, Live nyata, atau TalkBack pada perangkat; cakupan kontras `StudioColorsTest` tidak menggantikan itu. Definition of Done tetap terbuka karena blocker eksternal B-1 (Client ID + SHA-1), B-2 (secret keystore rilis), B-6 (token Drive uji), B-7c (verifikasi perangkat/Live nyata) dan sisa verifikasi process-death pada #352/#335/#307/#252; lihat [audit](AUDIT_MASTER_PROMPT_KODE.md), [backlog](BACKLOG.md) dan [BLOCKERS.md](BLOCKERS.md). Paragraf berikut adalah riwayat, bukan status terkini.

UI pada main di baseline `d6ced01` masih stub. Implementasi dari PR #1 disalin ke wilayah UI cabang sesi; master prompt sama byte-per-byte dengan lampiran. UI checks dan Android Build pada HEAD PR #1 lulus, tetapi Ownership Guard gagal karena `arena/*` dikenali sebagai Platform. CI cabang ini belum dibuktikan. Audit, bukti, dan kekurangan: [AUDIT_2026-12-17.md](AUDIT_2026-12-17.md) dan [BACKLOG.md](BACKLOG.md). Definition of Done belum terpenuhi.

Lanjutan Run Settings menambah thinking level/budget, media resolution, JSON schema, ambang safety, validasi input dan pemulihan form. Metadata model belum memuat matriks kemampuan lengkap; Interactions API belum dapat dinyalakan dari kontrak sesi. Verifikasi CI untuk perubahan ini diperlukan; lihat keputusan terkait di DECISIONS.md.


Pada commit `f4237d4`, [UI checks](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50136000949) lulus termasuk tes unit, Robolectric, pemulihan state, penyimpanan Run Settings, isolasi akun, pergantian model dan lint. Markdown sekarang mengirim hanya delta ke `MarkdownService`, dengan fallback dan tes penggantian snapshot. [Issue #32](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/32) melacak Interactions dan metadata kemampuan model. Ownership Guard masih gagal; golden screenshot, audit perangkat dan DoD belum terpenuhi.


PR #20 telah tergabung sebagai `f8371d3`; [UI checks main](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50199654323) lulus. Lanjutan di PR #36 menambahkan panduan parameter bilingual, chip alat aktif, label lampiran tanpa URI/data, dan menyelaraskan fake edit/regenerate dengan perilaku repository Platform. CI revisi terakhir masih perlu diverifikasi. Ownership Guard tetap salah mengidentifikasi branch sesi; golden screenshot dan audit aksesibilitas/perangkat masih terbuka.


PR #36 sudah masuk `main`. Lanjutan PR #45 mengadopsi amandemen kontrak 0001: mode Interactions untuk chat kosong, kontrol sesuai metadata kemampuan, dan perlindungan nilai/schema tersimpan. Pergantian model pada sesi Interactions diblokir sebagai mitigasi issue #44; metadata Rust masih ditindaklanjuti pada issue #42. [UI checks](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50206766646) dan Ownership Guard lulus pada `b65ad41`; build APK sedang berjalan saat dicatat. Golden screenshot, audit perangkat, dan DoD masih terbuka.


`main` kini memuat PR Rust #46 yang mengisi metadata capability (#42); integrasi UI dan APK diuji ulang setelah sinkronisasi. Mitigasi UI issue #44 tetap diperlukan sampai Platform mereset ID stateful saat mode atau model berubah.


Platform #49 memperbaiki pergantian mode/model dan menutup #44 setelah PR #45 masuk. Pembatasan UI sementara dicabut: pengguna dapat mengaktifkan Interactions dalam chat yang sudah memiliki pesan dan mengganti model saat mode aktif. Perubahan ini memerlukan verifikasi CI dan perangkat.

Opsi Live kini menyatukan label dan switch sebagai satu kontrol berperan switch dengan target baris minimal 48dp ([PR #53](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/53)); tes Compose dan semua checks PR lulus. Ini belum merupakan audit TalkBack atau perangkat. Telaah kode lima repositori dan dua screenshot ditambahkan secara terpin; situs ArtCraft dan audit visual referensi lainnya masih terbuka.


Lanjutan Live: PR #56 dan #57 menambah scroll setup untuk teks besar serta tes reducer dan fake. PR #60 memperbaiki regresi transkrip yang sempat tersembunyi ketika sesi berakhir; PR #62 menambah pesan galat yang dapat ditindaklanjuti dan live region. Seluruh checks pada kedua PR terakhir lulus. UI checks main pada `ff6c6de` lulus; run main terbaru pada `6676e0d` belum selesai saat dicatat. Ini bukan bukti audit perangkat atau golden empat tema. Issue #47 ditutup setelah perbaikan Platform #50.


PR #77 menambahkan tes Compose scroll chat: mengikuti pesan baru, jeda saat drag ke riwayat, dan kembali ke akhir. PR #78 menguji stop stream, respons parsial, draf baru, dan kegagalan sebelum konfirmasi kirim. UI checks, build APK arm64-v8a, guard dan secret scan kedua PR lulus. Bukti ini memakai fake dan input sentuh, bukan verifikasi TalkBack/perangkat atau golden.


Golden komponen `SegmentedGroup` untuk Light, Dark, Dusk dan OLED dibuat dengan Robolectric native graphics dan Roborazzi, ditinjau visual, lalu disimpan di `designsystem/src/test/golden/`. CI membandingkan hasil baru per piksel, dan pemeriksaan sintetis membuktikan perubahan piksel terdeteksi. UI checks serta build APK PR #81 lulus pada `d2ba542`; snapshot layar lain, aksen selain default, dynamic color dan audit perangkat tetap terbuka.


PR #86 memperkuat penyalinan lampiran berbatas dan menangani kegagalan pemilih, dengan tes unit. PR #88 mengunci editor templat saat menyimpan dan mencoba pembersihan sesi tak terekspos saat pembatalan; tes Compose/korutin tersedia. Seluruh checks kedua PR lulus. Ini tidak menggantikan uji SAF/kamera perangkat; pembatalan sebelum `createSession` mengembalikan ID masih memerlukan jaminan di repository.


PR #91 melindungi Run Settings dari penutupan oleh pengguna selama penyimpanan; tes Compose menguji gestur dan penutupan programatis, bukan Back/TalkBack perangkat. PR #94 menambahkan ekspor ZIP artefak offline khusus katalog debug dengan FileProvider terpisah dan tes konten serta path. UI checks, build APK arm64-v8a, guard dan secret scan kedua PR lulus. Berbagi perangkat dan integrasi provider produksi belum diverifikasi. Issue #90 melacak celah pembatalan sebelum ID sesi dikembalikan; issue #93 melacak galat pembukaan browser artefak yang ditelan Platform.


PR #102 menangani galat pemutaran Media3 asinkron dan menambahkan live region untuk umpan balik media; PR #106 membatalkan pengiriman Live milik sesi yang berakhir dan melindungi sesi baru dari hasil lama. UI checks, build APK, guard dan secret scan kedua PR lulus. Tes memakai fake/Robolectric, bukan bukti audio fisik atau TalkBack. Potensi celah pembersihan startup/close Live dan pengiriman pada channel tertutup dilacak pada issue #107. Telaah visual parsial kini mencakup lima sumber; situs ArtCraft belum tersedia.


PR #117 membuat pembacaan impor JSON responsif terhadap pembatalan di antara panggilan provider; PR #118 memperbaiki keterjangkauan aksi kode layar penuh pada teks besar; PR #119 menguji isolasi status sibuk antarsesi; PR #120 menambah umpan balik spring pada label Kirim/Hentikan dengan jalur reduce motion. UI checks, build APK, guard dan secret scan seluruh PR tersebut lulus. Ini bukan bukti TalkBack atau perangkat; stream chat masih dibatalkan ketika layar sesi ditinggalkan.

### Katalog templat setelah Platform #181
Fake debug menyimulasikan daftar bawaan, override dan tombstone per akun serta penghapusan state lokal saat sign-out; daftar kosong tanpa bawaan hanya dipakai sebagai fixture uji eksplisit. Data bawaan demo dipelihara terpisah dari Platform dan dapat menyimpang; fake dalam memori bukan bukti migrasi Room, persistensi, transaksi, atau perilaku operasi yang masih berjalan saat sign-out. Risiko atomisitas repository Platform dilacak di #182. Pengujian Compose/Robolectric tidak menggantikan pengujian perangkat.


### Tindak lanjut stream fake dan Live — catatan historis sebelum #208
Fake chat kini menolak event lanjutan dan penyimpanan respons dari stream yang melewati sign-out akun, termasuk setelah akun demo yang sama masuk kembali; pergantian akun saja tidak menghapus data. Ini pengujian fake, bukan jaminan sinkronisasi operasi provider nyata atau pembatalan seluruh operasi sign-out. Amandemen Treaty 0003 sudah ada, tetapi implementasi LiveSession Platform belum meneruskan kapabilitas manual; UI tidak mengiklankan interupsi manual sampai alur itu tersedia (#176).

### Kelanjutan Live setelah Platform #190 — catatan historis sebelum #202/#208
Wrapper Live Platform kini meneruskan sinyal aktivitas manual. Namun pembacaan kode menemukan mikrofon masih mengirim PCM terus-menerus dan `beginActivity` belum mengelola flush/supresi audio; tindak lanjut dicatat pada #176, sehingga opt-in manual belum diekspos UI. UI juga menolak event Live yang tiba setelah pembatalan meskipun sumber tidak kooperatif; tes menggambarkan race lokal, bukan pembuktian transport, server atau perangkat fisik. PR Platform #192 menangani risiko transaksi templat #182; status dan tesnya perlu dipakai pada audit berikutnya.

### Stream chat setelah Stop
UI menolak event stream chat yang kembali setelah coroutine operasi dibatalkan, sambil mempertahankan respons parsial yang sudah diterima. Tes memakai sumber yang sengaja tidak kooperatif. Permintaan stop ke repository dikirim sebelum menunggu stream selesai, sehingga sumber yang mengabaikan pembatalan tidak menghalangi sinyal stop; kontrol tetap menunggu cleanup sebelum mengizinkan operasi berikutnya. Ini bukan jaminan rollback server, pembatalan provider, atau penyelesaian sumber yang macet.

### Pemulihan chat setelah akun dihapus
Pilihan sesi tersimpan tidak lagi membuka composer atau ekspor/artefak hingga sesi tersebut ada dalam daftar sesi akun aktif; state layar akun yang diamati dihapus dari holder ketika akun dikeluarkan dari daftar. Pergantian akun biasa tetap mempertahankan state masing-masing. Tes Compose memakai akun fake; ini tidak membuktikan perilaku process-death penuh, penghapusan seluruh salinan data perangkat, atau otorisasi repository produksi.

### Hasil draf dan estimasi terlambat
Layar chat memeriksa pembatalan sebelum menerapkan history, hasil pemuatan draf, menulis draf berikutnya, dan menampilkan estimasi token; pengujian Compose mensimulasikan repository tidak kooperatif saat teks berubah dan akun berganti. Ini mencegah aplikasi hasil terlambat di UI pada skenario yang diuji, bukan membatalkan penulisan repository yang sudah dimulai atau membuktikan keamanan provider/perangkat nyata.

### Semantik status dan galat
Galat chat, templat, artefak, pengaturan, dan status transfer JSON kini memakai live region polite; galat editor templat tidak lagi digandakan di belakang dialog. Tes Compose memeriksa semantik galat chat, editor templat dan artefak. Ini belum merupakan bukti pengumuman TalkBack pada perangkat, audit semua pesan, atau audit aksesibilitas lengkap.

### Pemulihan kegagalan membaca draf
Jika pembacaan draf gagal, composer dan lampiran tidak diaktifkan serta draf kosong tidak ditulis menimpa data yang belum terbaca. UI menyediakan aksi muat ulang dan mengumumkan galat; tes Compose mencakup gagal lalu berhasil. Ini tidak menjamin keberhasilan provider atau mengatasi risiko snapshot penuh pada penyimpanan Platform (#204).

### Giliran suara Live manual
Sesudah Platform #202 dan Rust #206, setup menawarkan mode giliran suara manual secara opt-in. UI hanya menampilkan kontrol mulai/selesai pada channel yang mengaku mendukung, mengunci aksi selama permintaan berjalan, dan mencoba mengakhiri giliran terbuka sebelum menutup sesi (berbatas waktu). Katalog mensimulasikan batas giliran tanpa mikrofon/transport. Tes fake dan Compose bukan bukti interupsi server Gemini, resumption, audio fisik, TalkBack, atau perilaku perangkat; verifikasi end-to-end tetap terbuka pada #176.

### Grup mode drawer
Mode drawer menggunakan grup tonal bersegmen dengan ikon vektor kecil yang dekoratif; tiap tujuan tetap item lazy, minimal 48 dp, dan artefak tanpa sesi aktif dinonaktifkan. Tes Compose memeriksa label, status terpilih/nonaktif, jangkauan pada layar kecil/teks 2×, dan semantik tombol. Tampilan fisik, kontras dinamis, serta TalkBack belum dibuktikan dengan tes ini.

### Aksi ikon tonal
`TonalCircleIcon` dipakai untuk menu, pengaturan sesi dan chat baru pada top bar. Tes memeriksa role, label, target 48 dp, status disabled, dan pasangan warna `onSecondaryContainer`/`secondaryContainer` palet statis. Ini belum membuktikan kontras dynamic color atau pengoperasian TalkBack perangkat.

### Artefak katalog dan isolasi akun
Fake katalog membatasi daftar serta ekspor artefak sintetis ke sesi milik akun aktif, memperbarui observasi saat akun/sesi berubah, dan memeriksa ulang sebelum mengembalikan URI ekspor. ZIP yang sudah dibuat atau telah dibagikan tidak dapat ditarik kembali oleh guard ini; fake bukan bukti otorisasi repository produksi atau pengujian FileProvider di perangkat.

### Perlindungan masukan kunci dan status draf Platform
Kolom API key menggunakan keyboard bertipe password tanpa koreksi otomatis selain masking visual, dan kunci yang belum dikirim tidak disimpan dalam saved state. Tes Compose memeriksa semantik password, pemulihan state dan pergantian akun; perilaku tiap IME/perangkat tetap perlu diverifikasi dan keyboard pihak ketiga tidak dapat dijamin aman.

Platform [#215](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/215) menutup [#204](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/204) dengan UPDATE kolom ter-scope dan tes repository; catatan audit yang lebih lama tentang #204 adalah historis. Ini bukan bukti pengujian perangkat atau penyelesaian seluruh race lain.

### Pemulihan observasi dan editor — parsial
Pada baseline `37f00bf8b2f323c14847f46d7dac483f5dea4357`, UI menyediakan retry setelah observasi daftar templat, riwayat/sesi chat, dan artefak gagal (#221, #224–#226). #230 membatalkan ekspor artefak yang sedang berjalan bila observasi gagal; #231 mempertahankan input dialog templat saat retry dan #232 mempertahankannya jika templat hilang. Tes fake/Compose dan lint lulus dalam CI PR; repository macet, konflik edit bersamaan, process death penuh, URI yang telah dibagikan dan pengujian perangkat masih belum dijamin.
