# Penelusuran C.4.2 — Drive dan codec prompt

Baseline Rust `85828fc` (#456). Penelusuran ini menghubungkan tiap subbutir ke
implementasi dan pengujian, bukan menjamin semua skema atau pengujian terhadap
Drive nyata. CI PR #456: [Rust #51773777826](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51773777826)
dan [APK #51773777885](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51773777885)
lulus, emulator smoke dilewati. Dua run awal gagal format dan diperbaiki;
CI main commit tersebut masih harus dipantau.

| Subbutir | Bukti yang ditemukan | Batas / pekerjaan tersisa |
|---|---|---|
| Cari folder, list berpaginasi, baca | `drive/mod.rs`, `drive_crud_and_pagination`, `drive_filters_prompt_mimes_preserves_patch_mime_and_fills_title`. | Mock tidak membuktikan scope akun, isi folder asli, seluruh field atau batas layanan. |
| Create/update, rename, hapus | `drive_crud_and_pagination`, `drive_write_prompt_retries_patch_only_not_post_create`; create tidak diulang otomatis. | Kegagalan respons ambigu saat create dapat meninggalkan file yang sudah dibuat; layanan nyata belum diuji. |
| JSON defensif dan field asing | `codec.rs` `round_trip_preserves_unknown_fields_at_every_level`, property `parse_serialize_parse_is_idempotent_and_preserves_unknown_fields`; tes fixture varian dan field asing. | Menggunakan `serde_json::Map`/envelope alih-alih pola literal `#[serde(flatten)]`; fixture/property terbatas. Tidak ada bukti bahwa semua nilai JSON dan semua perubahan dapat round-trip tanpa kehilangan. |
| `runSettings`, thinking level/budget | Tes `preserves_unrecognized_thinking_levels_and_allows_typed_edits`, `preserves_unrecognized_thinking_budgets_and_allows_typed_edits`, `preserves_shadowed_flat_thinking_values_and_applies_nested_edits`. | `includeThoughts` default `true` tidak membedakan fallback dengan edit eksplisit yang sama; kompatibilitas format asli AI Studio belum dibuktikan. |
| `systemInstruction` | Tes `preserves_mixed_system_part_order_and_boundaries_and_applies_edits`, `preserves_unrecognized_direct_system_text`, dan kasus nilai non-objek. | Beberapa edit tidak dapat direkonsiliasi dan ditolak; snapshot legacy tidak otomatis dimigrasi. |
| `chunks`, `parts`, isThought/signature | Tes `preserves_chunk_part_extensions_order_and_chunk_signature`, `preserves_unknown_parts_carrying_thought_signature`, `preserves_non_object_chunks_and_converts_explicit_edits`. | Perubahan pada bagian nonkanonis bisa ditolak; metadata tersimpan menurut indeks dan tidak memiliki identitas stabil. |
| Salah tempat metadata karena operasi struktural | #456 menambahkan fingerprint typed internal hanya bila ada metadata terindeks; `indexed_chunk_metadata_rejects_detectable_reordering_or_shift` dan `drive_write_preserves_part_extensions_and_rejects_unsafe_edits_before_io` menguji penolakan yang terdeteksi sebelum POST/PATCH. | Penghapusan, sebagian sisipan dan sebagian edit valid ditolak demi keamanan; append hanya bila prefix tidak berubah. Duplikat identik, perpindahan yang disertai edit, snapshot lama tanpa fingerprint, dan modifikasi extraJson tetap ambigu. Fingerprint bukan autentikasi dan bukan bukti lossless universal. |
| Impor/ekspor manual | `parse_prompt_json`/`serialize_prompt_json` diekspor melalui gateway dan codec. | Integrasi UI, scope `drive.file`, serta file AI Studio asli perlu pengujian interoperabilitas nyata. |

Tidak ada dasar untuk menandai C.4.2 atau dua audit berturut-turut bersih sebagai
selesai. Catatan operasional dan keputusan terdahulu ada di
`EVALUASI_MASTER_PROMPT_TERKINI.md` dan `BACKLOG.md`.

## Tindak lanjut: bentuk teks Platform dan metadata terindeks (#482)

Saat impor chunk `text` tanpa `parts`, `LibraryRepositoryImpl` membuat satu
`Part.Text`; ekspor menyusun kembali `text` dan `parts`. Fingerprint #456 yang
mencatat bentuk semula sebelumnya menolak append pesan walaupun isi teks lama
tidak berubah. Tes Rust mereproduksi transformasi tersebut; tes repository
Platform yang ada memakai fake codec sehingga bukan bukti end-to-end native.

PR #482 mengizinkan kecocokan alternatif **hanya untuk alignment** ketika
satu part teks sama persis dengan `text` dan `isThought`, tanpa signature;
hash baseline lama tidak dimigrasi. Isi/thought/signature berbeda dan urutan
terdeteksi tetap ditolak pada tes. Normalisasi dapat menghasilkan bentuk JSON
berbeda, dan kombinasi duplikat, perubahan bersama pemindahan, snapshot lama,
serta integrasi Room/Drive nyata masih belum terbukti. Kasus thought-only yang
Platform ekspor dengan `text = null` tidak dicakup pengecualian ini.
CI awal #51785489574 mencatat 179 lulus/3 ignored tetapi gagal format; format
diperbaiki, dan CI PR #51785904963 serta APK #51785904947 lulus pada head
`5bac3be`. Emulator dilewati. Setelah sinkronisasi dengan main, CI harus
diverifikasi ulang sebelum merge.

PR #485 memperluas kecocokan alignment untuk satu part thought tanpa signature
ketika `text = null`, dengan membandingkannya ke baseline `text` semula;
kasus signature berbeda dan pemindahan tetap ditolak pada tes. Ini juga hanya
menangani representasi khusus Platform, bukan identitas stabil atau bukti
integrasi native/Room/Drive. Run awal #51788055146 mencatat 180 lulus/3 ignored
tetapi gagal format; patch format diterapkan, CI ulang masih perlu diperiksa.

PR #496 menangani bentuk serupa untuk text kosong non-thought: Platform
menyimpan `Part.Text("")` lalu merekonstruksi `text = null`. Alignment menerima
hanya part kosong tanpa signature; kasus part berisi teks atau berpindah tetap
ditolak pada tes. Ini mempertahankan fingerprint lama dan metadata yang
terindeks untuk fixture tersebut, bukan identitas stabil atau jaminan semua
varian. Run awal #51918706294 mencatat 181 lulus/3 ignored tetapi gagal format;
patch format diterapkan dan CI ulang masih perlu diverifikasi.
CI PR setelah sinkronisasi berikutnya #51922499951 gagal di job Android bridge
karena plugin Compose Kotlin 2.2.20 tidak dapat di-resolve dari repositori
Gradle; penyebab jaringan/repositori yang lebih spesifik belum terbukti. Job
format/clippy/test lulus. Upaya rerun job gagal melalui API dibatasi rate limit;
penambahan uji kasus signature/part ekstra memicu CI baru. Jangan menghitung
run gagal ini sebagai hijau.

[#508](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/508) menguji
repository Platform/Room dengan fake gateway untuk bentuk ekspor text-only,
thought-only dan teks kosong, termasuk `extraJson`; Android PR
[#51928255519](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51928255519)
lulus, emulator dilewati. #509 menguji tiga bentuk yang sama bersamaan pada
codec Rust dengan append dan metadata terindeks: run pertama #51928861914
mencatat 182 lulus/3 ignored tetapi gagal format; patch diterapkan dan CI ulang
harus diperiksa. Kedua tes ini **terpisah**, bukan pengujian runtime native
bersama Room, bukan Drive nyata, dan tidak membuktikan seluruh skema.

## Pembaruan: pengujian bersama Room dan native, paginasi Platform

CI ulang #509 lulus pada [Rust #51929233565](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51929233565)
dan [Android #51929233640](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51929233640).
[#510](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/510) menambah tes codec
melalui UniFFI dan pemeriksaan XML hasil instrumentasi. [#511](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/511)
menambah tes **bersama** pada repository produksi, Room in-memory dan codec
native: impor tiga chunk text-only/thought-only/kosong, tambah pesan di Room,
ekspor dan periksa metadata. [Run emulator #51982056976](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51982056976)
sukses; guard XML mewajibkan tes tersebut dan tes launch/codec lain berhasil.
Ini emulator x86_64 dengan translasi native ARM64, bukan perangkat fisik,
bukan Drive nyata, bukan pengujian semua varian metadata atau UI chat. Koreksi:
pernyataan sebelumnya bahwa tidak ada uji bersama Room/native hanya berlaku
sebelum #511.

Pada Platform, [#512](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/pull/512)
memperbaiki sinkronisasi yang sebelumnya berhenti diam-diam setelah 50 halaman:
token berulang atau halaman ke-50 yang masih memiliki token menghasilkan error
sebelum impor atau push. Tepat 50 halaman lengkap diterima. Penghapusan yang
sudah antre tetap diproses **sebelum** pengambilan daftar dan tidak di-rollback
jika daftar gagal; katalog sah lebih dari 50 halaman ditolak. Tes memakai fake,
[Android PR #51982858105](https://github.com/akunaiku2-ux/Ai-Studio-SikikAAAA/actions/runs/51982858105)
lulus; emulator PR dilewati. Belum ada verifikasi Drive nyata.
