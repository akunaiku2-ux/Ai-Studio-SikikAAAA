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
