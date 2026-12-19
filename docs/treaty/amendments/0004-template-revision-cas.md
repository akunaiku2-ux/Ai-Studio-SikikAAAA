# Amandemen 0004 — Revisi templat & simpan/hapus kondisional atomik

- Tanggal: 19 Desember 2026
- Pengusul: PLATFORM (Issue #245)
- Label: treaty-amendment
- Sifat: aditif murni (B.6) — tidak ada penghapusan/rename/perubahan semantik pada tipe lama.

## Alasan

UI hanya dapat mengandalkan penjaga observasi untuk konflik edit
templat: celah antara observasi dan `save`/`delete` tetap balapan,
perubahan intervening yang kembali identik tidak terdeteksi, dan
versi asal tidak dapat dipulihkan lintas kematian proses. Kontrak
membutuhkan token revisi + operasi kondisional atomik
(compare-and-swap) dengan hasil konflik tipikal, tanpa mengorbankan
pemanggil eksisting.

## Perubahan aditif pada `:contract`

1. `PromptTemplate.revision: Long = 0` — token revisi optimistik.
   Nilai 0 berarti belum tersimpan (templat baru) atau templat
   bawaan tanpa override tersimpan. Implementasi produksi menaikkan
   revisi secara monoton (+1 per mutasi berhasil, termasuk
   penghapusan bawaan via tombstone) per (akun, id), sehingga
   perubahan intervening apa pun — termasuk yang kembali identik —
   terdeteksi sebagai revisi berbeda.
2. `TemplateSaveResult` (`Saved(template)` | `Conflict`) dan
   `TemplateDeleteResult` (`Deleted` | `Conflict`) — tipe hasil baru.
3. `TemplateRepository.saveIfUnchanged(expected)` dan
   `deleteIfUnchanged(expected)` — metode interface baru dengan
   badan default non-atomik (mendelegasikan ke `save`/`delete`
   lama) agar implementer eksisting (antara lain fake UI) tetap
   kompilasi dan berperilaku seperti sebelumnya. Implementasi
   produksi PLATFORM meng-override dengan CAS atomik dalam satu
   transaksi: revisi efektif (baris override, tombstone, bawaan
   polos = 0, atau tidak-ada) dibandingkan dengan
   `expected.revision`; tidak sama → `Conflict` tanpa menulis apa
   pun. `Conflict` juga menutup balapan hapus-bersamaan dan
   pembuatan-ulang id yang sama (penggantian dengan id sama
   menaikkan revisi).

## Kompatibilitas

- `save(t)` / `delete(id)` tidak berubah semantiknya.
- Pemanggil lama (termasuk penjaga observasi UI #244) tidak
  terpengaruh; migrasi ke CAS dapat bertahap.
- Kolom revisi pada skema Room adalah wilayah implementasi
  PLATFORM (migrasi v4 → v5), bukan perubahan kontrak.
