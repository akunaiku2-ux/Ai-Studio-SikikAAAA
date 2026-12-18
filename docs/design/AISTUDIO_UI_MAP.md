# Peta UI seluler (rancangan, bukan observasi situs)

| Tujuan | Kontrol dan penempatan |
|---|---|
| Prompts & Chat | Top bar: pemilih model, akun/API key, chat baru; bawah: lampiran dan token; tengah: respons dan sumber. |
| Model & System | Instruksi sistem, keluarga Flash/Pro/Thinking/Gemma/Media, Interactions API. |
| Parameter | Temperature, Top-P, Top-K, output tokens, stop sequences, thinking level atau budget, include thoughts, media resolution, JSON Schema. |
| Tools & Safety | Function declarations, Safety, Search, Maps, URL Context, Code Execution. |
| Live Stream | Suara, voice-only/kamera, affective/proactive audio, transkrip dan interupsi. |
| Generate Media | Image (rasio), Video/Veo, Speech (single/multi), Music/Lyria; pratinjau dan simpan. |
| Library & History | Pencarian, waktu, Drive, impor/ekspor. |
| Templates & Artifacts | CRUD templat, file tree, kode, ZIP/Share, preview eksternal opsional. |
| Pengaturan | Akun, key, scope Drive, sinkronisasi, tema, aksen, animasi, wrap, diagnostik dan bantuan. |

Amandemen kontrak 0001 menambahkan metadata untuk thinking level/budget, tools, media resolution dan safety; UI menggunakan flag tersebut secara konservatif. Flag `supportsTools` belum membedakan dukungan setiap tool, dan kompatibilitas aktual per model serta mode masih perlu diverifikasi. Hindari menebak kemampuan dari nama model.
