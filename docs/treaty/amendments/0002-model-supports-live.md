# Amandemen 0002 — Flag kapabilitas Live API (`ModelInfo.supportsLive`)

- Pengusul: Agen 1 — RUST (menindaklanjuti Issue #17)
- Jenis: aditif murni (Treaty B.6) — tidak ada tipe/anggota yang dihapus,
  diganti nama, atau diubah tipe maupun semantiknya.
- Berlabel: `treaty-amendment`

## Alasan

Saat ini `ModelInfo` tidak membedakan model Live API (`BidiGenerateContent`)
dari model media satu arah (Imagen, Nano Banana, Veo, TTS, Lyria):

- Di `rust-core` (ADR-007), model `bidiGenerateContent`-only ditandai
  `isMedia = true` agar tidak terpilih di `ModelPicker` chat
  (`:generateContent`), yang akan menolaknya.
- Akibatnya, `LiveStreamScreen` (`models.filter { !it.isMedia }`) menyaring
  keluar seluruh model Live (Issue #17 butir 1), sementara
  `GenerateMediaScreen` (`models.filter { it.isMedia }`) tidak dapat
  membedakan model Live dari model media generator tanpa menebak substring ID.

## Perubahan aditif pada kontrak

1. `ModelInfo` — anggota baru berdefault `false` di akhir:
   `val supportsLive: Boolean = false`
   Semantik: `true` = terkonfirmasi mendukung Gemini Live API
   (`BidiGenerateContent`, bukan `transcribe`, `live-translate`, atau
   `liveInteractions`-only seperti `gemini-live-duplex-1`); `false` = belum
   terkonfirmasi didukung.
2. **Semantik `isMedia` tidak diubah** (tetap `true` untuk model Live
   `bidiGenerateContent`-only) sesuai larangan perubahan semantik Treaty B.6,
   sehingga perilaku `ModelPicker` chat tetap aman tanpa regresi.

## Tindak lanjut pemilik implementasi (PR terpisah per agen)

- **RUST** (segera di PR `[rust]` berikutnya): tambah `supports_live: bool`
  pada `FfiModelInfo`, hitung di `classify_model` (`gemini/wire.rs`), dan
  petakan ke `ModelInfo.supportsLive` di `rustbridge` (`Mappers.kt`).
- **PLATFORM** (via issue `for:platform`): tambah kolom
  `supportsLive INTEGER NOT NULL DEFAULT 0` pada `model_cache` (migrasi Room
  `MIGRATION_2_3`) dan petakan di `ModelRepositoryImpl.kt`. Sampai selesai,
  nilai default `false` berlaku dan perilaku eksisting tidak berubah.
- **UI** (Issue #17): setelah `supportsLive` diteruskan oleh `ModelRepository`,
  saring `LiveStreamScreen` memakai `it.supportsLive` (dengan fallback aman
  selama migrasi Platform belum masuk), izinkan pemilihan model `supportsLive`
  pada `ModelPicker` dari layar Live, dan kecualikan `!it.supportsLive` pada
  `GenerateMediaScreen`.
