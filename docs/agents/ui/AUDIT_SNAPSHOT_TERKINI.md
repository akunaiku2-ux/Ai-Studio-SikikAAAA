# Snapshot audit UI — baseline `1a94e89`

Ini adalah **pembaruan parsial historis**; pembaruan sesudah baseline ini ada di [STATUS.md](STATUS.md) dan [FINAL_REPORT.md](FINAL_REPORT.md). Ini bukan audit penuh dan bukan salah satu dari dua putaran bersih yang disyaratkan master prompt. Baseline `main` `1a94e89ef9c1d301983e807645a56b93e3a80ebb`; laporan lama tetap berguna sebagai bukti historis, tetapi temuan dan status isunya tidak otomatis berlaku untuk baseline ini. Jumlah sumber yang dihitung: 32 file Kotlin produksi UI/design system dan 78 file tes Kotlin UI/design system. Hitungan bukan ukuran cakupan.

*Catatan pembaruan 26 Desember 2026:* inventaris golden tidak lagi hanya `SegmentedGroup` — kini 17 PNG (default 4, ochre 5, `StudioProgress` 4, `TonalCircleIcon` 4) dan audit fungsi murni putaran kedua selesai bersih; lihat "Status terkini" di [STATUS.md](STATUS.md). Baris C.8–C.12 di bawah yang menyebut golden empat tema adalah keadaan baseline lama.

## Perubahan yang menutup sebagian temuan lama

- Templat: Platform #181 dan #192 menangani override/tombstone per akun dan atomisitas yang sebelumnya dilaporkan di #147/#182; fake dan uji UI diselaraskan pada #183. Ini bukan bukti pengujian perangkat.
- Metadata Live: #162 memakai `supportsLive`, menggantikan temuan filter pada baseline `e00d8a7`. Amandemen 0003, Platform #202 dan Rust #206 memungkinkan giliran manual opt-in pada UI #208; #209 menambah cakupan layar kecil. [#176](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/176) tetap **terbuka** untuk bukti server Gemini, reconnect nyata, audio fisik dan TalkBack.
- Chat: #198/#199 melindungi event setelah Stop dan mengirim sinyal stop sebelum menunggu cleanup; #201 menjaga pilihan sesi terhadap akun aktif; #203 menolak hasil draf/token terlambat; #207 mencegah overwrite kosong ketika draf gagal dimuat dan menyediakan retry. Risiko snapshot `saveDraft` Platform sedang dilacak di [#204](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/204); risiko tersebut berasal dari inspeksi, belum dibuktikan sebagai kehilangan data.
- Aksesibilitas: #205 menambah live region pada beberapa status, bukan seluruh layar atau bukti TalkBack. #210 menambah grup mode drawer tonal/berikon, target 48dp dan tes semantik serta font besar; header akun tetap stabil ketika daftar akun belum dipancarkan.
- Bukti PR #210: [UI checks](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50442291286), [Android build](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50442291319), guard dan secret scan lulus pada revisi akhir. Python scanner: 2 tes dan scan batas native lulus; `git diff --check` lulus sebelum dokumen ini. CI bukan bukti provider atau perangkat nyata.

## Kesenjangan utama yang tetap terbuka

| Bagian master | Keadaan dan bukti yang masih diperlukan |
|---|---|
| C.2–C.5 | Lima sumber GitHub ditinjau parsial; ArtCraft/AI Studio tidak dapat diakses dari lingkungan ini. Palet dan sebagian pasangan kontras diuji; dynamic color, seluruh komponen, pengukuran gerak dan visual referensi belum lengkap. Gap segmented group generik belum dibuktikan pada semua latar. |
| C.6.1 | Navigasi masih enum dan `BackHandler`, bukan Navigation Compose/Nav3, ViewModel/SavedStateHandle atau predictive/shared back. Pemulihan seluruh proses belum dibuktikan. |
| C.6.2–C.6.6 | Picker, drawer, chat, composer dan settings ada; tes semantik bukan pengujian keyboard, TalkBack, SAF/kamera, atau seluruh kemampuan model pada perangkat. Beberapa panggilan provider yang sudah mulai tidak bisa di-rollback oleh guard UI. |
| C.6.7–C.6.8 | Live manual dan empat form media tersedia; uji server/perangkat, kompatibilitas model serta playback/galeri fisik masih terbuka. Hasil media tetap sementara, tidak disimpan sebagai byte saved state. |
| C.6.9–C.6.12 | Templat, artefak, pengaturan, Drive dan onboarding memiliki implementasi serta tes terarah; seluruh galat, alur perangkat, onboarding penuh dan proses mati belum diaudit. |
| C.7 | Fake JSON teks terbatas dan Live sintetis bukan codec/server/mikrofon sebenarnya; kamera, browser, penyimpanan galeri dan galeri komponen lengkap belum seluruhnya disimulasikan. |
| C.8–C.12 | Golden empat tema hanya komponen `SegmentedGroup`; screenshot layar luas, pengujian dinamis/kontras, aksesibilitas dan performa perangkat, integrasi layanan, serta **dua audit penuh berturut-turut tanpa temuan** belum tersedia. Definition of Done tetap terbuka. |

Audit terdahulu: [matriks baseline](AUDIT_MASTER_PROMPT_KODE.md), [audit lanjutan historis](AUDIT_MASTER_PROMPT_LANJUTAN.md), [backlog](BACKLOG.md), dan [riset](RESEARCH.md). Setiap baseline perlu diperbarui lagi jika main berubah.
