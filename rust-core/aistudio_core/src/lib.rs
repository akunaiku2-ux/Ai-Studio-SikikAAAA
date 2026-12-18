#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

uniffi::setup_scaffolding!("aistudio_core");

pub mod crypto;
pub mod drive;
pub mod error;
pub mod ffi;
pub mod gemini;
pub mod markdown;
pub mod runtime;
pub mod sse;
pub mod tokens;
pub mod types;
