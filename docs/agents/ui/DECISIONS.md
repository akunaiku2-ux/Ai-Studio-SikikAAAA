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
