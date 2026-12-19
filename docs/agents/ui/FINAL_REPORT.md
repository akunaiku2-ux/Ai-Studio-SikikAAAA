# Laporan UI sementara — 17 Desember 2026

**Definition of Done belum terpenuhi; ini bukan laporan kelulusan akhir.** Daftar bukti historis di bawah terutama mencakup perubahan hingga PR #99, bukan semua commit selanjutnya. Untuk perbandingan terkini terhadap prompt dan baseline PR #134 lihat [AUDIT_MASTER_PROMPT_KODE.md](AUDIT_MASTER_PROMPT_KODE.md); pekerjaan terbuka juga dirinci di [BACKLOG.md](BACKLOG.md).

Snapshot parsial terbaru: [AUDIT_SNAPSHOT_TERKINI.md](AUDIT_SNAPSHOT_TERKINI.md); status isu dalam daftar historis di bawah perlu dicek ulang.

## Hasil yang tersedia

- Master prompt tersimpan di [MASTER_PROMPT_3_AGEN_UI.md](MASTER_PROMPT_3_AGEN_UI.md); salinannya telah dibandingkan byte-per-byte dengan lampiran awal. Implementasi awal dipulihkan dari PR #1 dan digabung melalui PR #20, kemudian dilanjutkan dalam PR UI terpisah.
- Modul native `:ui` dan `:designsystem` menyediakan tema, komponen Compose, navigasi, chat, Run Settings, Live, Generate Media, templat, artefak, pengaturan akun dan Drive. UI mengonsumsi `:contract`; katalog debug menggunakan fake terisolasi. Ketersediaan kode tidak berarti seluruh perilaku pada perangkat sudah diaudit.
- Katalog dapat mensimulasikan normal, lambat, galat dan kosong; ia menyediakan PNG sintetis lima rasio, nada WAV sintetis, pola MP4 dua rasio dan ZIP artefak lokal. Semua itu **bukan** hasil generasi model; preview kamera dan penyimpanan media belum disimulasikan, dan pemutaran/penyimpanan perangkat belum diverifikasi.
- Telaah sumber referensi dipatok di [DESIGN_LANGUAGE.md](../../design/DESIGN_LANGUAGE.md); visual dari lima sumber referensi telah diperiksa secara parsial, termasuk frame awal aset demo Storytold; visual situs ArtCraft belum. ArtCraft dan antarmuka AI Studio tidak dapat diakses dari lingkungan ini. Jangan menyimpulkan audit visual keenam referensi telah selesai.

## Bukti pengujian yang dapat diperiksa

- [PR #81](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/81): golden `SegmentedGroup` Light, Dark, Dusk, OLED, dibandingkan per piksel di Robolectric/Roborazzi; tes regresi satu piksel dan tinjauan visual baseline. Ini **bukan** screenshot seluruh layar, dynamic color, atau seluruh aksen.
- [PR #77](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/77) dan [#78](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/78): Compose scroll sentuh, stop stream, respons parsial dan retensi draf dengan fake. Metode scroll lainnya dan perangkat nyata belum terbukti.
- [PR #86](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/86), [#88](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/88), dan [#91](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/91): tes batas salinan lampiran, penyimpanan templat dan perlindungan Run Settings selama penyimpanan. SAF/kamera dan Back/TalkBack perangkat tetap memerlukan pengujian.
- [PR #94](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/94) dan [#98](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/98): tes ZIP katalog debug dan safeguards UI berbagi/pratinjau; ini bukan verifikasi provider produksi atau berbagi pada perangkat.
- [PR #99 UI checks](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50240550170) lulus unit/Compose dan lint; [build APK](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50240550013), ownership guard dan secret scan PR tersebut juga lulus. Tes WAV memeriksa struktur PCM dan skenario galat, bukan pemutaran audio fisik. Bukti PR ini tidak secara otomatis membuktikan semua commit `main` berikutnya.
- Pemeriksaan batas native menggunakan tes dan scanner sumber; scanner tidak membuktikan seluruh graf dependensi transitif hasil resolusi.

## Kesenjangan dan koordinasi

1. Audit kode, tema dan visual keenam referensi serta pencocokan fitur AI Studio resmi masih parsial. Screenshot layar lebih luas, dynamic color dan audit seluruh kontras belum selesai.
2. TalkBack, urutan fokus, font besar, predictive Back, SAF, kamera, Live/audio/video, berbagi, kompatibilitas model dan performa perlu pengujian perangkat. Sandbox tidak menyediakan JDK/Android SDK; CI Android bukan pengganti pengujian tersebut.
3. Isu historis [#90](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/90), [#93](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/93), dan [#97](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/issues/97) telah ditutup melalui perbaikan Platform; CI bukan pengganti pembuktian seluruh jalur provider atau perangkat.
4. Dua putaran audit penuh bersih dan bukti lengkap integrasi lintas agen belum tersedia. Jangan menandai DoD selesai sampai seluruh kriteria dan bukti pada master prompt terpenuhi.

### Pembaruan parsial setelah PR #232

- #221, #231 dan #232 menambah retry daftar templat, menjaga editor/dialog saat observasi gagal, dan mempertahankan teks editor ketika templat yang sedang diedit hilang. Pemulihan editor setelah process death dan konflik perubahan bersamaan belum dibuktikan.
- #224 dan #225 membedakan kegagalan observasi riwayat/daftar sesi dari data kosong serta menyediakan retry; draf dijaga pada skenario Compose yang diuji. #226 dan #230 menyediakan retry artefak serta membatalkan ekspor saat observasi gagal, tanpa menarik kembali URI yang sudah dibagikan.
- Bukti revisi terakhir #232: [UI checks](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50490951798), [Android build](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/50490951872), ownership guard dan secret scan lulus. Ini bukan audit penuh atau tes perangkat.
- #204 ditutup melalui Platform #215. #176 tetap terbuka: Platform #229 menguatkan lifecycle pada tes, tetapi Gemini, audio fisik dan TalkBack belum diverifikasi end-to-end.

Baseline snapshot lama tetap historis. Daftar ini tidak mengklaim dua audit penuh bersih atau Definition of Done terpenuhi.
