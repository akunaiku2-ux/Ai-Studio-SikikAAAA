# Keputusan

1. Simpan prompt asli tanpa edit di wilayah docs UI supaya dapat ditelusuri langsung dari riwayat Git.
2. Gunakan scaffold bersama B.3a karena `main` kosong selain LICENSE; setelah integrasi jangan mengambil alih implementasi Platform/Rust.
3. Untuk menjaga hitam OLED dan identitas Dusk, Dynamic Color berlaku pada Light/Dark. Aksen lokal berlaku saat dynamic tidak aktif.
4. Peta fitur adalah spesifikasi kerja, tidak diklaim sebagai hasil inspeksi situs AI Studio.
5. Tahap chat: stream memberi snapshot per pesan dan repository memberi riwayat durabel. Reducer memakai ID stabil dan mempertahankan pesan parsial hingga terlihat di riwayat. Room/Markdown produksi tetap milik implementasi dependensi.
6. Draft dikosongkan hanya setelah stream mengakui pesan pengguna yang sama, agar galat awal tidak membuang prompt. Estimasi token gagal tanpa memblokir composer.
7. Operasi chat sekarang terikat pada composition sesi. Pindah halaman/sesi membatalkan coroutine UI; kelanjutan stream lintas navigasi serta ViewModel/SavedStateHandle masih backlog.
8. Katalog di `src/debug` memakai data synthetic in-memory yang tidak memanggil layanan, kamera, browser, atau sistem auth. Untuk permukaan yang belum dilayani, fake mengembalikan galat eksplisit alih-alih hasil palsu yang dianggap sukses.
9. Run Settings menggunakan salinan sesi yang menyimpan bidang tak disentuh. Bilangan desimal menerima koma atau titik. Kemampuan model yang tidak tersedia pada kontrak bukan alasan untuk menebak dari ID model; dukungan parameter lanjutan tetap backlog.
10. Berkas dari SAF disalin ke cache privat (batas lokal 20 MiB), diunggah melalui kontrak, dan file sementara dihapus saat selesai atau batal. Kamera memakai aplikasi kamera perangkat dan hasil JPEG preview; pengambilan resolusi penuh belum diklaim. Dudukan lampiran berlaku untuk sesi UI aktif; URI lokal tidak dipersistenkan ke SavedState.
11. Tautan grounding dibatasi ke HTTP(S) absolut tanpa kredensial tertanam. Sorotan kode membatasi blok besar dan hanya menghias kata kunci umum di luar string/komentar.
12. Menerapkan templat membuat sesi baru, menyalin setelan/instruksi, dan menyimpan prompt sebagai draf tanpa mengirim permintaan otomatis. Bila penyimpanan gagal, UI mencoba menghapus sesi baru.
13. Live memakai `LiveRepository` untuk audio/perangkat; UI hanya meminta izin, menampilkan CameraX Preview dan mengelola masa hidup channel. `ModelInfo` v1 belum punya penanda Live, sehingga picker tidak menebak kompatibilitas. `LiveChannel` tidak punya perintah interupsi terpisah; UI menampilkan event interupsi dan menyediakan akhiri sesi.
14. Media memakai Coil untuk gambar lokal dan Media3 untuk hasil audio/video. Berkas pratinjau hanya ditulis ke cache selama layar aktif; simpan ke galeri tetap melalui `MediaRepository`. Metadata katalog v1 tidak membedakan jenis media, sehingga pengguna memilih model dan kesalahan layanan ditampilkan.
15. ZIP memakai URI `content://` dari repository dan grant baca sementara melalui share sheet, tidak memakai path mentah. Preview HTML hanya dimulai setelah ketukan dan konfirmasi. API Key input tidak memakai `rememberSaveable` dan tidak dimasukkan ke pesan galat; validasi dan penyimpanan tetap ditangani Platform.
16. Impor dan ekspor prompt JSON menggunakan SAF tanpa izin penyimpanan umum; parsing/serialisasi dipertahankan di `LibraryRepository`. UI membatasi impor ke 4 MiB UTF-8 dan tidak memulihkan permintaan picker lama setelah akun atau proses berganti. Ekspor hanya menggunakan sesi aktif yang dibawa ke layar pengaturan.
17. Baseline bersama dipertahankan. Pin Material 3 Expressive 1.5.0 di katalog milik UI karena BOM bersama memetakan ke versi dengan API Expressive internal. Rujukan versi: https://developer.android.com/jetpack/androidx/releases/compose-material3. Kompatibilitas SDK/AGP tetap harus dibuktikan oleh CI.
18. Run `50085532977` membuktikan Material 3 1.5.0 stabil membawa Compose UI 1.12.0 yang mensyaratkan SDK 37 dan AGP ≥ 9.1. Coba 1.5.0-alpha01 untuk API Expressive pada baseline SDK 36 tanpa mengubah plugin Platform. Ini pin kompatibilitas sementara dan belum dianggap lulus.

## 17 Desember 2026 — Run Settings dan kemampuan model

Kontrak `ModelInfo` hanya menyediakan `supportsThinking`, bukan matriks level/budget, media resolution, safety, atau tools. Form tidak menebak kemampuan dari ID model: thinking dinonaktifkan saat metadata false/tidak tersedia, dengan nilai lama dipertahankan; pengguna yang memiliki metadata thinking memilih level atau budget sesuai dokumentasi model. Parameter media/tools/safety tetap perlu validasi server. Mode Interactions tidak diaktifkan palsu karena `ChatSession`/`ChatRepository` tidak mengekspos pilihan tersebut. Form menyimpan input yang belum dikirim melalui `rememberSaveable` dan menolak schema bukan objek atau deklarasi fungsi bukan objek atau array JSON. Format dan kategori safety tidak dikenal dipertahankan.

## 17 Desember 2026 — scroll streaming

Chat mengikuti bagian akhir selama pengguna belum menyeret daftar menjauh dari bawah. Saat pengguna sedang membaca riwayat, pembaruan stream tidak memindahkan posisi; tombol kembali ke pesan terbaru mengaktifkan kembali pengikutan. Solusi ini tidak memerlukan ViewModel baru dan masih memerlukan uji interaksi perangkat/aksesibilitas.

## 17 Desember 2026 — pemilih model chat aktif

Pill menampilkan model sesi aktif; memilih model non-media pada sesi terbuka memperbarui sesi melalui `ChatRepository.updateSession`. Tanpa sesi, pilihan tetap menentukan model untuk chat baru. Perubahan dilaporkan melalui state sesi repository, dengan galat terlihat bila gagal. Tidak ada klaim bahwa semua parameter yang tersimpan kompatibel dengan model baru; kemampuan rinci masih dilacak di issue #32.

## 17 Desember 2026 — pengakuan pengiriman draf

Implementasi Platform yang terintegrasi menyimpan pesan pengguna ke history tetapi tidak mengeluarkan `ChatUiEvent.Message` untuk pesan itu. UI kini menerima pengakuan dari history ataupun event, mencocokkan teks/lampiran dan mengabaikan ID yang sudah ada sebelum pengiriman. Kirim menunggu history awal agar pesan lama tidak disalahartikan; draf baru yang telah diubah pengguna tidak dihapus. Tes fake mensimulasikan repository yang hanya mengirim pengakuan lewat history.

## Amandemen 0001 — capability dan Interactions

Run Settings menggunakan lima flag kapabilitas kontrak. Nilai `false` berarti belum terkonfirmasi, bukan bukti tidak didukung: kontrol dinonaktifkan dengan penjelasan dan nilai tersimpan tidak ditimpa. Mode level dan budget masing-masing digerbangkan independen. Toggle Interactions disimpan melalui `ChatSession` dan `updateSession`; untuk menghindari penggunaan ID server yang usang (issue #44), hanya chat yang history-nya terkonfirmasi kosong boleh mengaktifkannya. Mode yang sudah aktif tetap dapat dimatikan; buat chat baru untuk mengaktifkan kembali. Kegagalan memuat history diperlakukan konservatif. Ini mitigasi UI, bukan perbaikan lintas repository.

## Setelah Platform #49 — lepas pembatasan mode

Platform kini menghapus `interactionId` secara atomik ketika mode atau model berubah, dan menguji perubahan ulang setelah beberapa giliran (#44). Pembatasan UI yang hanya mengizinkan aktivasi pada chat kosong dan mengunci pemilih model dicabut. Pesan bantuan menjelaskan bahwa perubahan mode atau model memulai interaksi stateful baru dengan riwayat chat. Tes UI mencakup aktivasi setelah pesan ada dan pergantian model saat mode aktif.


## Durasi pemikiran yang teramati

Kontrak tidak menyediakan durasi pemikiran server. UI hanya mengukur interval monoton lokal dari snapshot thought streaming pertama yang terlihat sampai snapshot jawaban pertama atau akhir stream, dengan label eksplisit “teramati”. Nilai tidak disimpan di database, tidak direkonstruksi dari riwayat selesai dan dapat hilang saat layar ditinggalkan; ini bukan ukuran latensi internal model. Tes reducer menggunakan waktu sintetis.
