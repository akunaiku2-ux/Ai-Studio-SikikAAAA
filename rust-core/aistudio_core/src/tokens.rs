#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

/// Fast, zero-allocation heuristic local token estimator based on published Gemini/Gemma
/// SentencePiece/BPE tokenization patterns (typical error ~±20–25%; not yet empirically
/// benchmarked against the live `countTokens` API without `GEMINI_API_KEY`; see
/// `docs/agents/rust/DECISIONS.md` ADR-010 and ADR-032).
pub fn estimate_tokens_local(text: &str) -> i32 {
    if text.is_empty() {
        return 0;
    }
    let mut weight = 0.0f64;
    for ch in text.chars() {
        let code = ch as u32;
        if ch.is_ascii_alphabetic() {
            weight += 0.25;
        } else if ch.is_ascii_digit() {
            // Gemini/Gemma SentencePiece splits each individual ASCII digit into its own token.
            weight += 1.0;
        } else if ch.is_ascii_whitespace() {
            weight += 0.125;
        } else if ch.is_ascii() {
            weight += 0.45;
        } else if (0x00C0..=0x024F).contains(&code) {
            weight += 0.40;
        } else if is_cjk(code) {
            weight += 0.67;
        } else if code > 0xFFFF {
            // Emoji & supplementary plane symbols often split into 1–3 byte tokens.
            weight += 1.5;
        } else {
            weight += 0.85;
        }
    }
    let est = weight.ceil();
    if est < 1.0 {
        1
    } else if est >= i32::MAX as f64 {
        i32::MAX
    } else {
        est as i32
    }
}

fn is_cjk(code: u32) -> bool {
    matches!(
        code,
        0x3000..=0x303F // CJK symbols & punctuation
            | 0x3040..=0x309F // Hiragana
            | 0x30A0..=0x30FF // Katakana
            | 0x3400..=0x4DBF // CJK Extension A
            | 0x4E00..=0x9FFF // CJK Unified Ideographs
            | 0xAC00..=0xD7AF // Hangul Syllables
            | 0xF900..=0xFAFF // CJK Compatibility Ideographs
            | 0xFF00..=0xFFEF // Halfwidth/Fullwidth
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn empty_and_whitespace() {
        assert_eq!(estimate_tokens_local(""), 0);
        assert_eq!(estimate_tokens_local(" "), 1);
        assert_eq!(estimate_tokens_local("hi"), 1);
    }

    #[test]
    fn heuristic_matches_reference_ranges() {
        // Heuristic sanity ranges based on SentencePiece/BPE tokenization rules (not measured
        // against the live `countTokens` endpoint without `GEMINI_API_KEY`).
        let cases: &[(&str, i32, i32)] = &[
            (
                "Hello, how are you doing today? I would like to build a Rust library.",
                12,
                22,
            ),
            (
                "Halo, selamat pagi! Tolong buatkan contoh kode Kotlin untuk Android.",
                12,
                22,
            ),
            ("fn main() { println!(\"hello, world!\"); }", 9, 20),
            ("1234567890123456", 14, 18),
            ("{\"id\": 20261217, \"ok\": true}", 12, 22),
            ("Café résumé naïve über", 6, 12),
            ("こんにちは世界、今日はいい天気ですね。", 9, 18),
            ("🚀🎉🔥✨", 4, 8),
        ];
        for (sample, min_tok, max_tok) in cases {
            let est = estimate_tokens_local(sample);
            assert!(
                est >= *min_tok && est <= *max_tok,
                "sample={sample:?} estimated={est} expected=[{min_tok}, {max_tok}]"
            );
        }
    }
}
