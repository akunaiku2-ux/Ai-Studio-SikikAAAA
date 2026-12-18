#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::fmt::Debug;
use std::ops::Deref;
use std::sync::{Arc, Mutex};

use zeroize::Zeroize;

use crate::crypto;
use crate::drive::{codec, DriveClient};
use crate::error::{CoreError, CoreResult};
use crate::gemini::live::{self, LiveSessionHandle};
use crate::gemini::GeminiClient;
use crate::markdown::MarkdownLexer;
use crate::runtime::{self, build_http_client, RuntimeConfig};
use crate::tokens;
use crate::types::{
    CancelToken, FfiAuthContext, FfiDriveFileMeta, FfiDriveListPage, FfiGenerateRequest,
    FfiGenerateResult, FfiLiveConfig, FfiLiveEvent, FfiMdBlock, FfiMediaEvent, FfiMediaRequest,
    FfiModelInfo, FfiStreamEvent, FfiStudioPrompt, FfiTokenCount, FfiUploadEvent,
};

#[uniffi::export(foreign)]
pub trait FfiStreamListener: Send + Sync + Debug {
    fn on_event(&self, event: FfiStreamEvent);
    fn on_error(&self, error: CoreError);
    fn on_complete(&self);
}

#[uniffi::export(foreign)]
pub trait FfiUploadListener: Send + Sync + Debug {
    fn on_event(&self, event: FfiUploadEvent);
    fn on_error(&self, error: CoreError);
    fn on_complete(&self);
}

#[uniffi::export(foreign)]
pub trait FfiMediaListener: Send + Sync + Debug {
    fn on_event(&self, event: FfiMediaEvent);
    fn on_error(&self, error: CoreError);
    fn on_complete(&self);
}

#[uniffi::export(foreign)]
pub trait FfiLiveListener: Send + Sync + Debug {
    fn on_event(&self, event: FfiLiveEvent);
    fn on_closed(&self);
}

#[derive(Debug, uniffi::Object)]
pub struct FfiTaskHandle {
    cancel: Arc<CancelToken>,
}

#[uniffi::export]
impl FfiTaskHandle {
    pub fn cancel(&self) {
        self.cancel.cancel();
    }
}

#[derive(Debug, uniffi::Object)]
pub struct FfiMarkdownStream {
    inner: Mutex<MarkdownLexer>,
}

#[uniffi::export]
impl FfiMarkdownStream {
    pub fn append(&self, chunk: String) -> Vec<FfiMdBlock> {
        let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        guard.append(&chunk)
    }

    pub fn finish(&self) -> Vec<FfiMdBlock> {
        let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        guard.finish()
    }
}

#[derive(Debug, uniffi::Object)]
pub struct FfiLiveChannel {
    inner: Arc<LiveSessionHandle>,
}

#[uniffi::export]
impl FfiLiveChannel {
    pub async fn send_audio(&self, pcm16k: Vec<u8>) -> CoreResult<()> {
        let inner = Arc::clone(&self.inner);
        runtime::run_on_runtime(async move { inner.send_audio(pcm16k).await }).await
    }

    pub async fn send_video_frame(&self, jpeg: Vec<u8>) -> CoreResult<()> {
        let inner = Arc::clone(&self.inner);
        runtime::run_on_runtime(async move { inner.send_video_frame(jpeg).await }).await
    }

    pub async fn send_text(&self, text: String) -> CoreResult<()> {
        let inner = Arc::clone(&self.inner);
        runtime::run_on_runtime(async move { inner.send_text(text).await }).await
    }

    pub fn supports_manual_activity(&self) -> bool {
        self.inner.supports_manual_activity()
    }

    pub async fn begin_activity(&self) -> CoreResult<()> {
        let inner = Arc::clone(&self.inner);
        runtime::run_on_runtime(async move { inner.begin_activity().await }).await
    }

    pub async fn end_activity(&self) -> CoreResult<()> {
        let inner = Arc::clone(&self.inner);
        runtime::run_on_runtime(async move { inner.end_activity().await }).await
    }

    pub fn close_session(&self) {
        self.inner.close_now();
    }
}

/// RAII guard that zeroes copied API keys and OAuth tokens in Rust heap memory on drop while
/// keeping [`FfiAuthContext`] compatible with `#[derive(uniffi::Record)]` (which moves fields).
struct ZeroizeAuth(FfiAuthContext);

impl Deref for ZeroizeAuth {
    type Target = FfiAuthContext;

    fn deref(&self) -> &Self::Target {
        &self.0
    }
}

impl Drop for ZeroizeAuth {
    fn drop(&mut self) {
        if let Some(ref mut key) = self.0.api_key {
            key.zeroize();
        }
        if let Some(ref mut token) = self.0.drive_access_token {
            token.zeroize();
        }
    }
}

#[derive(Debug, uniffi::Object)]
pub struct FfiCoreBridge {
    cfg: Arc<RuntimeConfig>,
    gemini: GeminiClient,
    drive: DriveClient,
}

#[uniffi::export]
impl FfiCoreBridge {
    #[uniffi::constructor]
    pub fn new() -> CoreResult<Arc<Self>> {
        let _ = runtime::handle()?;
        let cfg = Arc::new(RuntimeConfig::default());
        let http = build_http_client(&cfg)?;
        let gemini = GeminiClient::new(http.clone(), Arc::clone(&cfg));
        let drive = DriveClient::new(http, Arc::clone(&cfg));
        Ok(Arc::new(Self { cfg, gemini, drive }))
    }

    pub fn start_stream_generate(
        &self,
        auth: FfiAuthContext,
        req: FfiGenerateRequest,
        listener: Arc<dyn FfiStreamListener>,
    ) -> CoreResult<Arc<FfiTaskHandle>> {
        let h = runtime::handle()?;
        let gemini = self.gemini.clone();
        let auth = ZeroizeAuth(auth);
        let cancel = CancelToken::new();
        let cancel_task = Arc::clone(&cancel);
        h.spawn(async move {
            let res = gemini
                .stream_generate(&auth, &req, &cancel_task, |ev| listener.on_event(ev))
                .await;
            match res {
                Ok(()) => listener.on_complete(),
                Err(err) => listener.on_error(err),
            }
        });
        Ok(Arc::new(FfiTaskHandle { cancel }))
    }

    pub async fn generate(
        &self,
        auth: FfiAuthContext,
        req: FfiGenerateRequest,
    ) -> CoreResult<FfiGenerateResult> {
        let gemini = self.gemini.clone();
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move { gemini.generate(&auth, &req).await }).await
    }

    pub async fn count_tokens(
        &self,
        auth: FfiAuthContext,
        req: FfiGenerateRequest,
    ) -> CoreResult<FfiTokenCount> {
        let gemini = self.gemini.clone();
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move { gemini.count_tokens(&auth, &req).await }).await
    }

    pub fn estimate_tokens_local(&self, text: String) -> i32 {
        tokens::estimate_tokens_local(&text)
    }

    pub async fn list_models(&self, auth: FfiAuthContext) -> CoreResult<Vec<FfiModelInfo>> {
        let gemini = self.gemini.clone();
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move { gemini.list_models(&auth).await }).await
    }

    pub fn start_upload_file(
        &self,
        auth: FfiAuthContext,
        local_path: String,
        mime_type: String,
        display_name: String,
        listener: Arc<dyn FfiUploadListener>,
    ) -> CoreResult<Arc<FfiTaskHandle>> {
        let h = runtime::handle()?;
        let gemini = self.gemini.clone();
        let auth = ZeroizeAuth(auth);
        let cancel = CancelToken::new();
        let cancel_task = Arc::clone(&cancel);
        h.spawn(async move {
            let res = crate::gemini::files::upload_file(
                &gemini,
                &auth,
                &local_path,
                &mime_type,
                &display_name,
                &cancel_task,
                |ev| listener.on_event(ev),
            )
            .await;
            match res {
                Ok(()) => listener.on_complete(),
                Err(err) => listener.on_error(err),
            }
        });
        Ok(Arc::new(FfiTaskHandle { cancel }))
    }

    pub async fn live_connect(
        &self,
        auth: FfiAuthContext,
        config: FfiLiveConfig,
        listener: Arc<dyn FfiLiveListener>,
    ) -> CoreResult<Arc<FfiLiveChannel>> {
        let cfg = Arc::clone(&self.cfg);
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move {
            let listener_close = Arc::clone(&listener);
            let handle = live::connect_with_close(
                cfg,
                &auth,
                config,
                move |ev| listener.on_event(ev),
                move || listener_close.on_closed(),
            )
            .await?;
            Ok(Arc::new(FfiLiveChannel {
                inner: Arc::new(handle),
            }))
        })
        .await
    }

    pub fn start_generate_media(
        &self,
        auth: FfiAuthContext,
        req: FfiMediaRequest,
        listener: Arc<dyn FfiMediaListener>,
    ) -> CoreResult<Arc<FfiTaskHandle>> {
        let h = runtime::handle()?;
        let gemini = self.gemini.clone();
        let auth = ZeroizeAuth(auth);
        let cancel = CancelToken::new();
        let cancel_task = Arc::clone(&cancel);
        h.spawn(async move {
            let res =
                crate::gemini::media::generate_media(&gemini, &auth, &req, &cancel_task, |ev| {
                    listener.on_event(ev)
                })
                .await;
            match res {
                Ok(()) => listener.on_complete(),
                Err(err) => listener.on_error(err),
            }
        });
        Ok(Arc::new(FfiTaskHandle { cancel }))
    }

    pub async fn drive_find_studio_folder(
        &self,
        auth: FfiAuthContext,
    ) -> CoreResult<Option<String>> {
        let drive = self.drive.clone();
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move { drive.find_studio_folder(&auth).await }).await
    }

    pub async fn drive_list(
        &self,
        auth: FfiAuthContext,
        folder_id: String,
        page_token: Option<String>,
    ) -> CoreResult<FfiDriveListPage> {
        let drive = self.drive.clone();
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move {
            drive.list(&auth, &folder_id, page_token.as_deref()).await
        })
        .await
    }

    pub async fn drive_read_prompt(
        &self,
        auth: FfiAuthContext,
        file_id: String,
    ) -> CoreResult<FfiStudioPrompt> {
        let drive = self.drive.clone();
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move { drive.read_prompt(&auth, &file_id).await }).await
    }

    pub async fn drive_write_prompt(
        &self,
        auth: FfiAuthContext,
        file_id: Option<String>,
        folder_id: String,
        name: String,
        prompt: FfiStudioPrompt,
    ) -> CoreResult<FfiDriveFileMeta> {
        let drive = self.drive.clone();
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move {
            drive
                .write_prompt(&auth, file_id.as_deref(), &folder_id, &name, &prompt)
                .await
        })
        .await
    }

    pub async fn drive_rename(
        &self,
        auth: FfiAuthContext,
        file_id: String,
        new_name: String,
    ) -> CoreResult<()> {
        let drive = self.drive.clone();
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move { drive.rename(&auth, &file_id, &new_name).await }).await
    }

    pub async fn drive_delete(&self, auth: FfiAuthContext, file_id: String) -> CoreResult<()> {
        let drive = self.drive.clone();
        let auth = ZeroizeAuth(auth);
        runtime::run_on_runtime(async move { drive.delete(&auth, &file_id).await }).await
    }

    pub fn parse_prompt_json(&self, json: String) -> CoreResult<FfiStudioPrompt> {
        codec::parse_prompt_json(&json)
    }

    pub fn serialize_prompt_json(&self, prompt: FfiStudioPrompt) -> CoreResult<String> {
        codec::serialize_prompt_json(&prompt)
    }

    pub fn new_markdown_stream(&self) -> Arc<FfiMarkdownStream> {
        Arc::new(FfiMarkdownStream {
            inner: Mutex::new(MarkdownLexer::new()),
        })
    }

    pub fn encrypt(&self, master_key: Vec<u8>, plain: Vec<u8>) -> CoreResult<Vec<u8>> {
        let mut key = master_key;
        let mut plain = plain;
        let res = crypto::encrypt(&key, &plain);
        key.zeroize();
        plain.zeroize();
        res
    }

    pub fn decrypt(&self, master_key: Vec<u8>, sealed: Vec<u8>) -> CoreResult<Vec<u8>> {
        let mut key = master_key;
        let res = crypto::decrypt(&key, &sealed);
        key.zeroize();
        res
    }

    pub fn sha256_hex(&self, data: Vec<u8>) -> String {
        crypto::sha256_hex(&data)
    }
}
