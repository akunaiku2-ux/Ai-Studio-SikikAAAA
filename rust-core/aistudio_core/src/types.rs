#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::fmt;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use tokio::sync::Notify;

use crate::error::CoreError;

#[derive(Debug, Default)]
pub struct CancelToken {
    cancelled: AtomicBool,
    notify: Notify,
}

impl CancelToken {
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn cancel(&self) {
        if !self.cancelled.swap(true, Ordering::SeqCst) {
            self.notify.notify_waiters();
        }
    }

    pub fn is_cancelled(&self) -> bool {
        self.cancelled.load(Ordering::SeqCst)
    }

    pub async fn cancelled(&self) {
        if self.is_cancelled() {
            return;
        }
        let notified = self.notify.notified();
        tokio::pin!(notified);
        notified.as_mut().enable();
        if self.is_cancelled() {
            return;
        }
        notified.await;
    }
}

#[derive(Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct FfiAuthContext {
    pub api_key: Option<String>,
    pub drive_access_token: Option<String>,
}

impl fmt::Debug for FfiAuthContext {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("FfiAuthContext")
            .field("api_key", &self.api_key.as_ref().map(|_| "[REDACTED]"))
            .field(
                "drive_access_token",
                &self.drive_access_token.as_ref().map(|_| "[REDACTED]"),
            )
            .finish()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiPart {
    Text {
        text: String,
        is_thought: bool,
        thought_signature: Option<String>,
    },
    InlineData {
        mime_type: String,
        base64: String,
    },
    FileData {
        mime_type: String,
        file_uri: String,
    },
    FunctionCall {
        name: String,
        args_json: String,
    },
    FunctionResponse {
        name: String,
        response_json: String,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiContent {
    pub role: String,
    pub parts: Vec<FfiPart>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiThinkingLevel {
    Minimal,
    Low,
    Medium,
    High,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiThinkingConfig {
    pub level: Option<FfiThinkingLevel>,
    pub budget_tokens: Option<i32>,
    pub include_thoughts: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, uniffi::Enum)]
pub enum FfiMediaResolution {
    #[default]
    Unspecified,
    Low,
    Medium,
    High,
    UltraHigh,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiSafetySetting {
    pub category: String,
    pub threshold: String,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct FfiRunSettings {
    pub temperature: Option<f64>,
    pub top_p: Option<f64>,
    pub top_k: Option<i32>,
    pub max_output_tokens: Option<i32>,
    pub stop_sequences: Vec<String>,
    pub thinking: Option<FfiThinkingConfig>,
    pub media_resolution: FfiMediaResolution,
    pub response_mime_type: Option<String>,
    pub response_schema_json: Option<String>,
    pub safety: Vec<FfiSafetySetting>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct FfiToolsConfig {
    pub google_search: bool,
    pub google_maps: bool,
    pub url_context: bool,
    pub code_execution: bool,
    pub function_declarations_json: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct FfiGenerateRequest {
    pub model: String,
    pub system_instruction: Option<String>,
    pub contents: Vec<FfiContent>,
    pub settings: FfiRunSettings,
    pub tools: FfiToolsConfig,
    pub use_interactions_api: bool,
    pub previous_interaction_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiCitation {
    pub title: Option<String>,
    pub uri: String,
    pub kind: String,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct FfiUsageInfo {
    pub prompt_tokens: i32,
    pub output_tokens: i32,
    pub thought_tokens: i32,
    pub total_tokens: i32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiStreamEvent {
    TextDelta { text: String },
    ThoughtDelta { text: String },
    Grounding { citations: Vec<FfiCitation> },
    Call { name: String, args_json: String },
    Usage { usage: FfiUsageInfo },
    InteractionId { id: String },
    Finished { reason: String },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiGenerateResult {
    pub contents: Vec<FfiContent>,
    pub usage: Option<FfiUsageInfo>,
    pub citations: Vec<FfiCitation>,
    pub interaction_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiTokenCount {
    pub total_tokens: i32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiModelInfo {
    pub id: String,
    pub display_name: String,
    pub description: Option<String>,
    pub input_token_limit: Option<i32>,
    pub output_token_limit: Option<i32>,
    pub supports_thinking: bool,
    pub supports_multimodal: bool,
    pub is_media: bool,
    pub is_fast: bool,
    pub supports_thinking_levels: bool,
    pub supports_thinking_budget: bool,
    pub supports_tools: bool,
    pub supports_media_resolution: bool,
    pub supports_safety_settings: bool,
    pub supports_live: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiUploadEvent {
    Progress {
        sent_bytes: i64,
        total_bytes: i64,
    },
    Done {
        file_uri: String,
        mime_type: String,
        name: String,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiLiveConfig {
    pub model: String,
    pub voice_name: String,
    pub response_audio: bool,
    pub system_instruction: Option<String>,
    pub affective_dialog: bool,
    pub proactive_audio: bool,
    pub with_video: bool,
    pub manual_activity_detection: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiLiveEvent {
    AudioChunk { pcm24k: Vec<u8> },
    Transcript { text: String, from_user: bool },
    Interrupted,
    TurnComplete,
    Failed { error: CoreError },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiVoiceSpec {
    pub speaker: String,
    pub voice: String,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiMediaRequest {
    Image {
        model: String,
        prompt: String,
        aspect_ratio: String,
        count: i32,
    },
    Video {
        model: String,
        prompt: String,
        aspect_ratio: String,
        image_base64: Option<String>,
    },
    Speech {
        model: String,
        text: String,
        voices: Vec<FfiVoiceSpec>,
    },
    Music {
        model: String,
        prompt: String,
    },
}

#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum FfiMediaEvent {
    Progress { fraction: Option<f32> },
    Result { mime_type: String, bytes: Vec<u8> },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiDriveFileMeta {
    pub id: String,
    pub name: String,
    pub modified_time_iso: String,
    pub mime_type: String,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiDriveListPage {
    pub files: Vec<FfiDriveFileMeta>,
    pub next_page_token: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiStudioChunk {
    pub role: String,
    pub text: Option<String>,
    pub is_thought: bool,
    pub parts: Vec<FfiPart>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct FfiStudioPrompt {
    pub title: String,
    pub system_instruction: Option<String>,
    pub settings: FfiRunSettings,
    pub model: Option<String>,
    pub chunks: Vec<FfiStudioChunk>,
    pub extra_json: String,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiMdInline {
    Text {
        text: String,
    },
    Bold {
        children: Vec<FfiMdInline>,
    },
    Italic {
        children: Vec<FfiMdInline>,
    },
    Code {
        text: String,
    },
    Link {
        url: String,
        children: Vec<FfiMdInline>,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMdInlineList {
    pub inlines: Vec<FfiMdInline>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMdTableRow {
    pub cells: Vec<FfiMdInlineList>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMdBlockList {
    pub blocks: Vec<FfiMdBlock>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiMdBlock {
    Heading {
        level: i32,
        inlines: Vec<FfiMdInline>,
    },
    Paragraph {
        inlines: Vec<FfiMdInline>,
    },
    CodeBlock {
        language: Option<String>,
        code: String,
        closed: bool,
    },
    Quote {
        children: Vec<FfiMdBlock>,
    },
    ListBlock {
        ordered: bool,
        items: Vec<FfiMdBlockList>,
    },
    Table {
        header: Vec<FfiMdInlineList>,
        rows: Vec<FfiMdTableRow>,
    },
    MathBlock {
        latex: String,
    },
    Rule,
}
