# Penelusuran C.4.3 — Markdown streaming

Baseline Rust `7f8a366` (#464). Ini bukan audit penuh atau bukti bahwa target
kompleksitas keseluruhan telah tercapai. `markdown.rs` menggunakan
`pulldown-cmark`; adapter UniFFI memetakan hasil ke model kontrak.

| Subbutir | Bukti | Batas / tindak lanjut |
|---|---|---|
| `append` snapshot dan `finish` | `MarkdownLexer::append`/`finish`; property `incremental_matches_single_pass_across_random_splits` dan tes snapshot prefix jalur cepat. | Property memakai generator dan titik potong terbatas; bukan bukti semua input. |
| Code fence belum selesai | `parses_all_supported_blocks_and_unclosed_fence`, `simple_unclosed_fence_matches_each_snapshot_and_closing_fallback`. | Jalur cepat hanya subset fence awal; sintaks lain kembali ke parser penuh. |
| Heading, paragraf, inline, code, table, quote, list, rule, math | `parses_all_supported_blocks_and_unclosed_fence` memeriksa struktur utama; parser dan property lain berada di `markdown.rs`. | Tidak semua kombinasi nesting, input malformed, atau render Compose diuji di sini. |
| Menghindari parse ulang seluruh dokumen | Scanner mengunci blok pada batas aman dan menghitung byte parsing di konfigurasi tes. `incremental_parsing_is_subquadratic_for_large_stream` menguji 400 paragraf terpisah dan membatasi byte parse <6 kali input; `single_append_of_large_doc_is_linear` menguji satu append. | Pengukuran hanya byte yang masuk parser untuk fixture tersebut. Ia **tidak** mengukur semua penyalinan snapshot, alokasi, CPU, GC, atau worst-case pending panjang. Nama tes bukan bukti kompleksitas seluruh API. |
| Biaya mendekati linier | Optimasi #247/#257/#266/#269/#279 membatasi pemindaian newline dan parsing subset awal. | **Belum terpenuhi secara umum:** `append` mengklon blok selesai dan tetap menyalin snapshot; pending dengan markup dapat diparse berulang. Mengembalikan setiap snapshot penuh secara terpisah menghasilkan total output kuadratik pada urutan chunk tetap. Perlukan pengukuran menyeluruh dan kajian delta/structural sharing atau batching; perubahan kontrak lewat B.6 bila diperlukan. |
| Ribuan baris di Compose | `ui` mengonsumsi blok kontrak; bukti parsial tercatat di audit UI. | Belum ada bukti pengukuran end-to-end CPU/GC dan perangkat ARM64 untuk ribuan baris. |

Kesetaraan fungsional pada fixture tidak boleh disamakan dengan jaminan
kompleksitas; tindak lanjut tetap terbuka di `BACKLOG.md`. Hasil CI Rust untuk
baseline baru harus diperiksa terpisah dari bukti historis.
