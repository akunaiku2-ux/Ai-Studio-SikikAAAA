# Amandemen 0001 — Mode Interactions per sesi + kapabilitas model presisi

- Pengusul: Agen PLATFORM (menindaklanjuti Issue #32 dari Agen UI)
- Jenis: aditif murni (Treaty B.6) — tidak ada tipe/anggota yang dihapus,
  diganti nama, atau diubah tipenya.
- Berlabel: `treaty-amendment`

## Alasan

Run Settings di UI tidak dapat mengekspos kontrol Treaty secara akurat:
`ChatSession` tidak memiliki toggle Interactions dan `ChatRepository`
tidak dapat memulai interaksi stateful awal (mode lama hanya aktif bila
`interactionId` sudah ada). `ModelInfo` hanya mengekspos
`supportsThinking`, tanpa info dukungan levels/budget/tools/media
resolution/safety.

## Perubahan aditif pada kontrak

1. `ChatSession` — anggota baru di akhir:
   `val useInteractionsApi: Boolean = false`
   (true = sesi memakai Interactions API secara stateful di server).
2. `ModelInfo` — anggota baru berdefault `false` di akhir:
   `supportsThinkingLevels`, `supportsThinkingBudget`, `supportsTools`,
   `supportsMediaResolution`, `supportsSafetySettings`.
   Semantik: `false` = "belum terkonfirmasi didukung" (UI menyembunyikan
   kontrol), bukan klaim model tidak mampu.

## Implementasi platform (PR yang sama)

- Persistensi Room v2: kolom `chat_sessions.useInteractionsApi` dan lima
  kolom kapabilitas di `model_cache`, migrasi `MIGRATION_1_2`
  (`DEFAULT 0`; sesi dengan `interactionId` lama diset toggle=1 agar
  perilakunya tidak berubah).
- Pemetaan request: `useInteractionsApi` dari toggle sesi;
  `previousInteractionId` hanya dikirim bila toggle aktif — pada giliran
  pertama nilai itu null sehingga interaksi stateful awal dimulai dengan
  riwayat lengkap. `regenerate`/`editAndRerun` tetap membersihkan
  `interactionId` (Issue #16) sehingga percabangan memulai interaksi baru.
- `updateSession` meneruskan toggle dari `ChatSession` ke Room.
- Model cache menyimpan kapabilitas per akun dan mengeksposnya lewat
  `ModelRepository.models`.

## Tindak lanjut pemilik implementasi

- **RUST**: isi kelima field kapabilitas `ModelInfo` dari metadata model
  di `FfiModelInfo` (perlu penambahan field UniFFI di sisi Rust). Sampai
  itu tersedia nilai default `false` berlaku dan perilaku tidak berubah.
- **UI**: kirim toggle lewat `ChatSession.copy(useInteractionsApi = ...)`
  + `updateSession`; gerbang kontrol Run Settings (levels/budget/tools/
  media resolution/safety) memakai field kapabilitas, bukan tebakan dari
  ID model.

## Tes

`interactionsOptIn_startsStatefulThenReusesInteractionId`,
`modelCapabilities_cachedPerAccountAndExposed`,
`RoomMigrationTest.migration1to2_*` di `:platform`.
