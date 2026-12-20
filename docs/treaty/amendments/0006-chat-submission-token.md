# Amandemen 0006 — Token submisi klien pada pesan pengguna chat

- Tanggal: 20 Desember 2026
- Pengusul: PLATFORM (Issue #283)
- Label: treaty-amendment
- Sifat: aditif murni (B.6) — tidak ada penghapusan/rename/perubahan
  semantik pada API lama.

## Alasan

UI saat ini membersihkan draf terkirim dengan heuristik kecocokan
konten pesan pengguna yang teramati (#282). Konten identik dan
multiplisitas tidak dapat membedakan dua pengiriman identik yang
tumpang-tindih, acknowledgment tertunda dari pengiriman terdahulu
terbaca sebagai milik pengiriman sekarang, dan ketidakcocokan
membiarkan draf tetap tampil. Diperlukan korelasi eksak berbasis
token yang digenerate klien dan di-echo platform pada pesan
pengguna yang terpersist — bukan tebakan konten.

## Perubahan aditif pada `:contract`

1. `ChatMessage.clientSubmissionId: String? = null` — token submisi
   yang mengiringi pesan pengguna hasil satu panggilan kirim.
   `null` untuk pesan model, riwayat lama, dan hasil impor Drive.
   Token adalah metadata korelasi lokal: tidak termasuk skema JSON
   Drive dan tidak mengubah format ekspor/impor.
2. `ChatRepository.send(sessionId, text, attachments,
   clientSubmissionId)` — overload baru dengan badan default yang
   mendelegasikan ke `send` 3-argumen lama, agar implementer
   eksisting (termasuk fake UI) tetap kompilasi. Token digenerate
   klien (direkomendasikan UUID), unik per percobaan submisi,
   dan hanya bermakna dalam lingkup satu sesi.

## Semantik implementasi produksi (mengikat PR implementasi PLATFORM)

- Token terpersist bersama pesan pengguna yang di-append (kolom
  Room; migrasi v6) dan ter-echo pada `ChatMessage` di flow riwayat
  maupun event mana pun yang memuat pesan tersebut.
- **Idempotensi**: pengiriman ulang dengan `(sessionId,
  clientSubmissionId)` yang sama SETELAH pesan pertama terpersist
  tidak meng-append pesan pengguna duplikat; generasi berjalan di
  atas riwayat yang sudah ada.
- **Pembatalan** generasi tidak menghapus pesan pengguna/token
  yang terlanjur terpersist (alur berhenti di tengah stream tetap
  menyimpan parsial seperti sebelumnya).
- **Isolasi**: pencarian token hanya dalam sesi yang sudah lolos
  pemeriksaan akun aktif; token sesi/akun lain tidak pernah cocok.
- Jalur lama (`send` 3-argumen, `regenerate`, `editAndRerun`)
  tidak berubah: token `null` untuk pesan baru lewat jalur lama;
  suntingan pesan mempertahankan token pesan asal.

## Adopsi UI (langkah pemilik UI, terpisah)

UI mengenerate token per panggilan kirim dan membersihkan draf
hanya bila pesan pengguna teramati memuat token yang sama dengan
submisi yang menunggu — menggantikan heuristik konten #282. Tes UI
meliputi dua kirim identik tumpang-tindih, ack tertunda, dan
retry. Lihat issue adopsi yang diterbitkan PLATFORM.
