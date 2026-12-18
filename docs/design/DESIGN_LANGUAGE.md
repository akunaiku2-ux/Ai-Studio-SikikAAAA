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

## Telaah kode dan visual lanjutan

Sumber di bawah dipatok ke commit agar temuan dapat diperiksa ulang; ini belum menutup audit keenam referensi atau pengujian perangkat.

- **Orion**: [`Theme.kt`](https://github.com/RookieEnough/Orion-Store/blob/2f6ad989af397c4a2e35b23c5997043a2259fe51/app/src/main/java/com/orion/store/ui/Theme.kt) memilih dynamic color secara kondisional dan mengganti `MotionScheme.expressive()` dengan gerak instan saat animasi dinonaktifkan; [`Sheets.kt`](https://github.com/RookieEnough/Orion-Store/blob/2f6ad989af397c4a2e35b23c5997043a2259fe51/app/src/main/java/com/orion/store/ui/Sheets.kt) menggunakan `LocalSheetClose` dan bentuk grup. Pada [screenshot Settings](https://github.com/RookieEnough/Orion-Store/blob/2f6ad989af397c4a2e35b23c5997043a2259fe51/assets/screenshots/settings.jpg), pilihan cepat memiliki label serta status eksplisit. Adaptasi: status kontrol harus terbaca dan penutupan sheet ditunggu; jangan bawa grid dekoratif berwarna ke feed chat. Catatan: contoh `colShape` di kode yang ditinjau memakai 20dp/4dp, bukan bukti bahwa semua grup saat ini memakai 24dp; 24dp/4dp/2dp di proyek ini adalah persyaratan prompt sendiri.
- **Rhythm**: [`Theme.kt`](https://github.com/cromaguy/Rhythm/blob/a5d230d5fe7dfb4b056a8158357bed826f0a84ea/app/src/main/java/chromahub/rhythm/app/shared/presentation/theme/Theme.kt) memisahkan skema warna/preset; [screenshot Home](https://github.com/cromaguy/Rhythm/blob/a5d230d5fe7dfb4b056a8158357bed826f0a84ea/assets/ScreenShots/Phone/Home.png) menempatkan kontrol pemutaran di bagian bawah. Adaptasi: tindakan utama tetap mudah dicapai, tanpa membawa gambar sampul dominan atau efek visual pemutar ke percakapan.
- **Compose Samples**: [`Jetchat/UserInput.kt`](https://github.com/android/compose-samples/blob/924e1b5587f54f1a8b48c39aee0f30c2f503f97d/Jetchat/app/src/main/java/com/example/compose/jetchat/conversation/UserInput.kt) menunjukkan kontrol composer bertema, status fokus dan semantik. Adaptasi: kelompokkan masukan dan aksi terkait; efek dekoratif fokus tidak menjadi syarat dan harus menghormati pengurangan gerak. Screenshot sampel belum ditelaah pada putaran ini.
- **Material 3 Design Kit**: [`Theme.kt`](https://github.com/devrath/Material-3-Design-Kit/blob/4d26a5a84cb594b6f3150e2220e3d0a60c904251/Application/app/src/main/java/com/istudio/materialapp/ui/theme/Theme.kt) menggunakan pasangan light/dark dan dynamic color di Android 12+. Adaptasi peran warna, bukan palet contoh. Pemeriksaan komponen dan visual lebih luas masih perlu dilakukan.
- **Storytold**: [`button.tsx`](https://github.com/storytold/artcraft/blob/0fa1ff705541b2f0b7b0e321cee18609b40ddaf7/frontend/libs/components/button/src/lib/button.tsx) menunjukkan komponen aksi bersama dan variasi ikon dalam produk kreatif. Adaptasi konsistensi aksi, bukan implementasi web atau susunan desktop. Pemeriksaan tema dan screenshot produk masih terbuka.
- **getartcraft.com**: tetap belum tersedia dari jaringan lingkungan ini; jangan menyamakan observasi repositori Storytold dengan observasi situs tersebut.

### Aturan implementasi dan batas bukti
Grup pengaturan memakai wadah tonal dan item berurutan, sementara sheet dipakai untuk pilihan singkat. Drawer menyimpan perpindahan mode/riwayat; composer dan aksi kirim dekat bawah, tindakan pesan dekat pesan. Jangan mengandalkan warna saja untuk status. Kontrol berlabel harus menjadi satu simpul aksesibilitas dan dapat diaktifkan dari seluruh target ≥48dp; ini diterapkan pada opsi Live, tetapi TalkBack, skala font besar, urutan fokus, serta kontras seluruh komponen masih perlu audit pada perangkat. Kurva/durasi tepat mengikuti `MotionScheme` yang dipilih, bukan angka yang diklaim terukur dari screenshot.
