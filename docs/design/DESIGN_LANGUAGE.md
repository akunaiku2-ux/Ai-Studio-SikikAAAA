# Bahasa desain — studio kerja tonal

| Referensi | Prinsip yang diadopsi | Yang tidak dibawa |
|---|---|---|
| ArtCraft (situs) | Ritme dan tipografi belum diverifikasi; lihat BLOCKERS. | Tidak menebak gaya situs dari README. |
| [Storytold ArtCraft](https://github.com/storytold/artcraft) | Konsep IDE kreatif: ruang kerja utama, pengaturan sekunder. | Jangan meniru layout desktop di ponsel. |
| [Compose Samples](https://github.com/android/compose-samples) | Jetchat: state composer dan penanganan Back; Reply: adaptasi terhadap lebar jendela. | Jangan mengambil arsitektur Fragment sampel untuk aplikasi baru. |
| [Material 3 Design Kit](https://github.com/devrath/Material-3-Design-Kit) | Peran warna, tipografi, bentuk, dan elevasi diperlakukan sebagai token. | Jangan menambah widget non-Compose. |
| [Rhythm](https://github.com/cromaguy/Rhythm) | Kontrol berkelanjutan tetap dekat jempol; konten tidak berebut dengan kontrol. | Jangan meniru struktur pemutar musik. |
| [Orion Store](https://github.com/RookieEnough/Orion-Store/blob/main/ARCHITECTURE.md) | 24dp sudut luar, 4dp dalam, 2dp pemisah; ikon tonal dan animasi tutup sheet. | Jangan membawa iklan, parallax, atau palet toko. |

## Token dan tata letak
- Permukaan dasar: Light `#FAF9F5`, Dark `#121513`, Dusk `#23242D`, OLED `#000000`. Aksen hutan atau oker; dynamic color mengikuti Android 12+ pada Light/Dark. Sinyal galat memakai pasangan `error`/`onError`.
- Tipografi sistem M3: `titleLarge` untuk layar, `bodyLarge` untuk chat, `labelLarge` untuk tindakan, monospace untuk kode dan `tnum` untuk angka.
- Spasi 4/8/12/16/24/32dp. Ikon 24dp pada target minimal 48dp. Pisahkan lapisan dengan permukaan tonal, bukan bayangan bertumpuk.
- Gerak menggunakan spring Expressive; jika dikurangi, gunakan snap untuk token gerak dan hilangkan efek dekoratif.
- Chat memakai lebar penuh untuk jawaban dan permukaan tonal untuk pesan pengguna. Composer di bawah; aksi pesan dekat konten yang dipengaruhi. Sheet untuk pilihan singkat, drawer untuk berpindah mode dan riwayat.
- Hindari gradasi neon ungu/cyan, glow, glassmorphism, emoji pada kontrol, dan rentetan kartu berbingkai.

Telaah awal ini berdasarkan README dan dokumen arsitektur; inspeksi kode dan screenshot semua referensi belum lengkap.
