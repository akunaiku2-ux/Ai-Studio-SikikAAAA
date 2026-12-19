#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::sync::Arc;
use std::time::{Duration, Instant};

use base64::engine::general_purpose::STANDARD as BASE64;
use base64::Engine;
use bytes::Bytes;
use futures_util::{SinkExt, StreamExt};
use serde_json::{json, Map, Value};
use tokio::net::TcpStream;
use tokio::sync::mpsc;
use tokio_tungstenite::tungstenite::http::Uri;
use tokio_tungstenite::tungstenite::protocol::frame::coding::CloseCode;
use tokio_tungstenite::tungstenite::protocol::CloseFrame;
use tokio_tungstenite::tungstenite::{ClientRequestBuilder, Error as WsError, Message};
use tokio_tungstenite::{connect_async, MaybeTlsStream, WebSocketStream};
use zeroize::Zeroizing;

use crate::error::{parse_retry_after_str, sanitize_error_text, CoreError, CoreResult};
use crate::gemini::wire::{normalize_model_path, require_model_path, strip_model_prefix};
use crate::gemini::{sleep_or_cancel, GeminiClient, API_KEY_HEADER};
use crate::runtime::{compute_retry_delay, install_crypto_provider, RuntimeConfig};
use crate::types::{CancelToken, FfiAuthContext, FfiLiveConfig, FfiLiveEvent};

const OUTBOUND_CHANNEL_CAPACITY: usize = 64;
const LIVE_WS_PATH: &str =
    "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
const ACTIVITY_START_JSON: &str = r#"{"realtimeInput":{"activityStart":{}}}"#;
const ACTIVITY_END_JSON: &str = r#"{"realtimeInput":{"activityEnd":{}}}"#;

type WsStream = WebSocketStream<MaybeTlsStream<TcpStream>>;

#[derive(Debug)]
enum LiveCommand {
    Json(String),
    Audio(String),
    BeginActivity,
    EndActivity,
    Close,
    #[cfg(test)]
    TestReconnect(tokio::sync::oneshot::Sender<bool>),
}

#[derive(Debug)]
pub struct LiveSessionHandle {
    tx: mpsc::Sender<LiveCommand>,
    cancel: Arc<CancelToken>,
    manual_activity_detection: bool,
}

impl Drop for LiveSessionHandle {
    fn drop(&mut self) {
        self.close_now();
    }
}

impl LiveSessionHandle {
    pub async fn send_audio(&self, pcm16k: Vec<u8>) -> CoreResult<()> {
        let msg = json!({
            "realtimeInput": {
                "audio": {
                    "mimeType": "audio/pcm;rate=16000",
                    "data": BASE64.encode(pcm16k),
                }
            }
        });
        if self.cancel.is_cancelled() {
            return Err(CoreError::Network {
                detail: "live session is closed".to_owned(),
            });
        }
        let text = serde_json::to_string(&msg).map_err(|e| CoreError::Parse {
            detail: format!("failed to encode live message: {e}"),
        })?;
        self.enqueue(LiveCommand::Audio(text)).await
    }

    pub async fn send_video_frame(&self, jpeg: Vec<u8>) -> CoreResult<()> {
        let msg = json!({
            "realtimeInput": {
                "video": {
                    "mimeType": "image/jpeg",
                    "data": BASE64.encode(jpeg),
                }
            }
        });
        self.send_json(msg).await
    }

    pub async fn send_text(&self, text: String) -> CoreResult<()> {
        let msg = json!({ "realtimeInput": { "text": text } });
        self.send_json(msg).await
    }

    pub fn supports_manual_activity(&self) -> bool {
        self.manual_activity_detection
    }

    pub async fn begin_activity(&self) -> CoreResult<()> {
        self.send_activity_command(LiveCommand::BeginActivity).await
    }

    pub async fn end_activity(&self) -> CoreResult<()> {
        self.send_activity_command(LiveCommand::EndActivity).await
    }

    // Test-only fault injection: request reconnect only after a resume handle is
    // available, without exposing a production API or logging that handle.
    #[cfg(test)]
    async fn test_reconnect_if_resumable(&self) -> bool {
        let (reply, result) = tokio::sync::oneshot::channel();
        if self
            .enqueue(LiveCommand::TestReconnect(reply))
            .await
            .is_err()
        {
            return false;
        }
        result.await.unwrap_or(false)
    }

    /// Signals the session loop to close synchronously without waiting on the network.
    pub fn close_now(&self) {
        self.cancel.cancel();
        let _ = self.tx.try_send(LiveCommand::Close);
    }

    pub async fn close(&self) -> CoreResult<()> {
        self.close_now();
        Ok(())
    }

    async fn send_activity_command(&self, cmd: LiveCommand) -> CoreResult<()> {
        if self.cancel.is_cancelled() {
            return Err(CoreError::Network {
                detail: "live session is closed".to_owned(),
            });
        }
        if !self.manual_activity_detection {
            return Err(CoreError::BadRequest {
                detail: concat!(
                    "manual activity signaling requires ",
                    "manual_activity_detection = true",
                )
                .to_owned(),
            });
        }
        self.enqueue(cmd).await
    }

    async fn send_json(&self, val: Value) -> CoreResult<()> {
        if self.cancel.is_cancelled() {
            return Err(CoreError::Network {
                detail: "live session is closed".to_owned(),
            });
        }
        let text = serde_json::to_string(&val).map_err(|e| CoreError::Parse {
            detail: format!("failed to encode live message: {e}"),
        })?;
        self.enqueue(LiveCommand::Json(text)).await
    }

    async fn enqueue(&self, cmd: LiveCommand) -> CoreResult<()> {
        tokio::select! {
            biased;
            () = self.cancel.cancelled() => Err(CoreError::Network {
                detail: "live session is closed".to_owned(),
            }),
            res = self.tx.send(cmd) => res.map_err(|_| CoreError::Network {
                detail: "live session channel closed".to_owned(),
            }),
        }
    }
}

struct CloseGuard<C: FnOnce()>(Option<C>);

impl<C: FnOnce()> Drop for CloseGuard<C> {
    fn drop(&mut self) {
        if let Some(cb) = self.0.take() {
            cb();
        }
    }
}

pub async fn connect<F>(
    cfg: Arc<RuntimeConfig>,
    auth: &FfiAuthContext,
    live_cfg: FfiLiveConfig,
    on_event: F,
) -> CoreResult<LiveSessionHandle>
where
    F: Fn(FfiLiveEvent) + Send + Sync + 'static,
{
    connect_with_close(cfg, auth, live_cfg, on_event, || {}).await
}

pub async fn connect_with_close<F, C>(
    cfg: Arc<RuntimeConfig>,
    auth: &FfiAuthContext,
    live_cfg: FfiLiveConfig,
    on_event: F,
    on_closed: C,
) -> CoreResult<LiveSessionHandle>
where
    F: Fn(FfiLiveEvent) + Send + Sync + 'static,
    C: FnOnce() + Send + 'static,
{
    let api_key = Zeroizing::new(GeminiClient::require_api_key(auth)?.to_owned());
    let manual_activity_detection = live_cfg.manual_activity_detection;
    let ws = dial_and_setup(&cfg, &api_key, &live_cfg, None).await?;
    let (tx, rx) = mpsc::channel(OUTBOUND_CHANNEL_CAPACITY);
    let cancel = CancelToken::new();
    let cancel_loop = Arc::clone(&cancel);

    tokio::spawn(async move {
        let _close_guard = CloseGuard(Some(on_closed));
        run_session_loop(ws, cfg, api_key, live_cfg, rx, cancel_loop, on_event).await;
    });

    Ok(LiveSessionHandle {
        tx,
        cancel,
        manual_activity_detection,
    })
}

async fn dial_and_setup(
    cfg: &RuntimeConfig,
    api_key: &str,
    live_cfg: &FfiLiveConfig,
    resume_handle: Option<&str>,
) -> CoreResult<WsStream> {
    let _ = require_model_path(&live_cfg.model)?;
    install_crypto_provider();
    let url = format!(
        "{}{LIVE_WS_PATH}",
        cfg.gemini_ws_base_url.trim_end_matches('/')
    );
    let uri: Uri = url.parse().map_err(|e| CoreError::BadRequest {
        detail: format!("invalid Live API WebSocket URI: {e}"),
    })?;
    let req = ClientRequestBuilder::new(uri).with_header(API_KEY_HEADER, api_key);

    let (mut ws, _resp) = tokio::time::timeout(cfg.connect_timeout, connect_async(req))
        .await
        .map_err(|_| CoreError::Timeout)?
        .map_err(map_ws_error)?;

    let setup_payload = build_setup_message(live_cfg, resume_handle);
    let setup_str = serde_json::to_string(&setup_payload).map_err(|e| CoreError::Parse {
        detail: format!("failed to encode live setup: {e}"),
    })?;
    tokio::time::timeout(
        cfg.connect_timeout,
        ws.send(Message::Text(setup_str.into())),
    )
    .await
    .map_err(|_| CoreError::Timeout)?
    .map_err(map_ws_error)?;

    // Wait for `setupComplete` before resolving `liveConnect`.
    tokio::time::timeout(cfg.connect_timeout, async {
        while let Some(frame) = ws.next().await {
            let msg = frame.map_err(map_ws_error)?;
            match msg {
                Message::Text(txt) => {
                    if is_setup_complete(txt.as_str())? {
                        return Ok(());
                    }
                }
                Message::Binary(bin) => {
                    let s = std::str::from_utf8(&bin).map_err(|e| CoreError::Parse {
                        detail: format!("invalid UTF-8 in setup frame: {e}"),
                    })?;
                    if is_setup_complete(s)? {
                        return Ok(());
                    }
                }
                Message::Ping(payload) => {
                    let _ = ws.send(Message::Pong(payload)).await;
                }
                Message::Close(frame) => {
                    let code = frame.as_ref().map(|f| u16::from(f.code));
                    let detail = match frame {
                        Some(f) => {
                            let c = u16::from(f.code);
                            let reason = sanitize_error_text(f.reason.as_str());
                            if reason.is_empty() {
                                format!("live setup closed (ws close {c})")
                            } else {
                                format!("live setup closed (ws close {c}: {reason})")
                            }
                        }
                        None => "server closed live connection during setup".to_owned(),
                    };
                    if matches!(code, Some(1003 | 1007 | 1009)) {
                        return Err(CoreError::BadRequest { detail });
                    }
                    return Err(CoreError::Network { detail });
                }
                _ => {}
            }
        }
        Err(CoreError::Network {
            detail: "live connection ended before setupComplete".to_owned(),
        })
    })
    .await
    .map_err(|_| CoreError::Timeout)??;

    Ok(ws)
}

fn is_setup_complete(raw: &str) -> CoreResult<bool> {
    let val: Value = serde_json::from_str(raw).map_err(|e| CoreError::Parse {
        detail: format!("invalid JSON during live setup: {e}"),
    })?;
    if let Some(err_val) = val.get("error").filter(|v| !v.is_null()) {
        return Err(CoreError::from_api_error_value(
            err_val,
            "live setup failed",
        ));
    }
    Ok(val.get("setupComplete").is_some_and(|v| !v.is_null()))
}

fn build_setup_message(cfg: &FfiLiveConfig, resume_handle: Option<&str>) -> Value {
    let short = strip_model_prefix(&cfg.model).to_ascii_lowercase();
    // Per Oct 2026 Gemini Live API capabilities: enableAffectiveDialog was removed on Gemini 3/4
    // Live models, and proactiveAudio is permanently enabled on Gemini 3.8/4 Live (unsupported on
    // 3.1). Both are only sent for Gemini 2.5 Live models when explicitly enabled.
    let supports_legacy_live_flags = short.starts_with("gemini-2.5");

    let modality = if cfg.response_audio { "AUDIO" } else { "TEXT" };
    let mut gen_cfg = Map::new();
    gen_cfg.insert("responseModalities".to_owned(), json!([modality]));
    if cfg.response_audio && !cfg.voice_name.trim().is_empty() {
        gen_cfg.insert(
            "speechConfig".to_owned(),
            json!({
                "voiceConfig": {
                    "prebuiltVoiceConfig": { "voiceName": cfg.voice_name.trim() }
                }
            }),
        );
    }
    if cfg.affective_dialog && supports_legacy_live_flags {
        gen_cfg.insert("enableAffectiveDialog".to_owned(), json!(true));
    }

    let mut setup = Map::new();
    setup.insert("model".to_owned(), json!(normalize_model_path(&cfg.model)));
    setup.insert("generationConfig".to_owned(), Value::Object(gen_cfg));
    setup.insert("inputAudioTranscription".to_owned(), json!({}));
    if cfg.response_audio {
        setup.insert("outputAudioTranscription".to_owned(), json!({}));
    }

    if let Some(sys) = cfg
        .system_instruction
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        setup.insert(
            "systemInstruction".to_owned(),
            json!({ "parts": [{ "text": sys }] }),
        );
    }
    if cfg.proactive_audio && supports_legacy_live_flags {
        setup.insert("proactivity".to_owned(), json!({ "proactiveAudio": true }));
    }
    if cfg.manual_activity_detection {
        setup.insert(
            "realtimeInputConfig".to_owned(),
            json!({
                "automaticActivityDetection": { "disabled": true },
                "activityHandling": "START_OF_ACTIVITY_INTERRUPTS",
            }),
        );
    }
    let mut resumption = Map::new();
    if let Some(handle) = resume_handle {
        resumption.insert("handle".to_owned(), json!(handle));
    }
    setup.insert("sessionResumption".to_owned(), Value::Object(resumption));

    json!({ "setup": Value::Object(setup) })
}

async fn close_ws_gracefully(ws: &mut WsStream) {
    let _ = tokio::time::timeout(Duration::from_secs(2), async {
        let _ = ws
            .send(Message::Close(Some(CloseFrame {
                code: CloseCode::Normal,
                reason: "client closed".into(),
            })))
            .await;
        let _ = ws.close(None).await;
    })
    .await;
}

async fn send_ws_with_timeout(
    ws: &mut WsStream,
    msg: Message,
    timeout: Duration,
    cancel: &Arc<CancelToken>,
) -> CoreResult<()> {
    tokio::select! {
        biased;
        () = cancel.cancelled() => Err(CoreError::Cancelled {
            partial_text: String::new(),
        }),
        res = tokio::time::timeout(timeout, ws.send(msg)) => {
            res.map_err(|_| CoreError::Timeout)?.map_err(map_ws_error)
        }
    }
}

async fn run_session_loop<F>(
    mut ws: WsStream,
    cfg: Arc<RuntimeConfig>,
    api_key: Zeroizing<String>,
    live_cfg: FfiLiveConfig,
    mut rx: mpsc::Receiver<LiveCommand>,
    cancel: Arc<CancelToken>,
    on_event: F,
) where
    F: Fn(FfiLiveEvent) + Send + Sync + 'static,
{
    let mut resume_handle: Option<String> = None;
    let mut reconnects: usize = 0;
    let mut used_resume_handle = false;
    // Logical intent survives a reconnect; the wire state below remains per-connection.
    let mut manual_turn_open = false;
    let min_healthy = cfg.connect_timeout.min(Duration::from_secs(5));

    loop {
        let connected_at = Instant::now();
        let mut ping_interval = tokio::time::interval(cfg.ws_ping_interval);
        ping_interval.tick().await; // skip immediate tick
        let mut wants_reconnect = false;
        let mut last_error: Option<CoreError>;
        let mut close_code: Option<u16> = None;
        let mut activity_active = false;

        loop {
            tokio::select! {
                biased;
                () = cancel.cancelled() => {
                    close_ws_gracefully(&mut ws).await;
                    return;
                }
                cmd = rx.recv() => {
                    match cmd {
                        Some(LiveCommand::Audio(txt)) if live_cfg.manual_activity_detection => {
                            if !manual_turn_open {
                                cancel.cancel();
                                on_event(FfiLiveEvent::Failed { error: CoreError::BadRequest {
                                    detail: "manual audio requires an open activity".to_owned(),
                                }});
                                return;
                            }
                            // On a new connection, restore the still-open logical turn only
                            // when audio actually follows it; a queued End must not cause an
                            // empty turn. The synthetic start is ordered before that audio.
                            if !activity_active {
                                if let Err(e) = send_ws_with_timeout(
                                    &mut ws,
                                    Message::Text(ACTIVITY_START_JSON.into()),
                                    cfg.connect_timeout,
                                    &cancel,
                                ).await {
                                    last_error = Some(e);
                                    wants_reconnect = true;
                                    break;
                                }
                                activity_active = true;
                            }
                            if let Err(e) = send_ws_with_timeout(
                                &mut ws,
                                Message::Text(txt.into()),
                                cfg.connect_timeout,
                                &cancel,
                            ).await {
                                last_error = Some(e);
                                wants_reconnect = true;
                                break;
                            }
                        }
                        Some(LiveCommand::Json(txt) | LiveCommand::Audio(txt)) => {
                            if let Err(e) = send_ws_with_timeout(
                                &mut ws,
                                Message::Text(txt.into()),
                                cfg.connect_timeout,
                                &cancel,
                            )
                            .await
                            {
                                last_error = Some(e);
                                wants_reconnect = true;
                                break;
                            }
                        }
                        Some(LiveCommand::BeginActivity) if activity_active => {
                            manual_turn_open = true;
                        }
                        Some(LiveCommand::EndActivity) if !activity_active => {
                            manual_turn_open = false;
                        }
                        Some(cmd @ (LiveCommand::BeginActivity | LiveCommand::EndActivity)) => {
                            let starting = matches!(cmd, LiveCommand::BeginActivity);
                            manual_turn_open = starting;
                            let payload = if starting {
                                ACTIVITY_START_JSON
                            } else {
                                ACTIVITY_END_JSON
                            };
                            if let Err(e) = send_ws_with_timeout(
                                &mut ws,
                                Message::Text(payload.into()),
                                cfg.connect_timeout,
                                &cancel,
                            )
                            .await
                            {
                                last_error = Some(e);
                                wants_reconnect = true;
                                break;
                            }
                            activity_active = starting;
                        }
                        #[cfg(test)]
                        Some(LiveCommand::TestReconnect(reply)) => {
                            let resumable = resume_handle.is_some();
                            let _ = reply.send(resumable);
                            if resumable {
                                last_error = Some(CoreError::Network {
                                    detail: "test-induced reconnect".to_owned(),
                                });
                                wants_reconnect = true;
                                break;
                            }
                        }
                        Some(LiveCommand::Close) | None => {
                            cancel.cancel();
                            close_ws_gracefully(&mut ws).await;
                            return;
                        }
                    }
                }
                _ = ping_interval.tick() => {
                    if let Err(e) = send_ws_with_timeout(
                        &mut ws,
                        Message::Ping(Bytes::new()),
                        cfg.connect_timeout,
                        &cancel,
                    )
                    .await
                    {
                        last_error = Some(e);
                        wants_reconnect = true;
                        break;
                    }
                }
                incoming = ws.next() => {
                    match incoming {
                        Some(Ok(Message::Text(txt))) => {
                            let frame = handle_server_json(
                                txt.as_str(),
                                &live_cfg,
                                &mut resume_handle,
                                &on_event,
                            );
                            if let Some((err, retry)) = server_frame_stop(frame) {
                                last_error = Some(err);
                                wants_reconnect = retry;
                                break;
                            }
                        }
                        Some(Ok(Message::Binary(bin))) => {
                            if let Ok(txt) = std::str::from_utf8(&bin) {
                                let frame = handle_server_json(
                                    txt,
                                    &live_cfg,
                                    &mut resume_handle,
                                    &on_event,
                                );
                                if let Some((err, retry)) = server_frame_stop(frame) {
                                    last_error = Some(err);
                                    wants_reconnect = retry;
                                    break;
                                }
                            }
                        }
                        Some(Ok(Message::Ping(payload))) => {
                            let _ = send_ws_with_timeout(
                                &mut ws,
                                Message::Pong(payload),
                                cfg.connect_timeout,
                                &cancel,
                            )
                            .await;
                        }
                        Some(Ok(Message::Close(frame))) => {
                            if cancel.is_cancelled() {
                                return;
                            }
                            let code = frame.as_ref().map(|f| u16::from(f.code)).unwrap_or(1000);
                            close_code = Some(code);
                            if code == 1000 {
                                cancel.cancel();
                                return;
                            }
                            let reason = frame
                                .map(|f| {
                                    let r = sanitize_error_text(f.reason.as_str());
                                    if r.is_empty() {
                                        format!("ws close {code}")
                                    } else {
                                        format!("ws close {code}: {r}")
                                    }
                                })
                                .unwrap_or_else(|| format!("ws close {code}"));
                            last_error = if matches!(code, 1003 | 1007 | 1009) {
                                Some(CoreError::BadRequest { detail: reason })
                            } else {
                                Some(CoreError::Network { detail: reason })
                            };
                            if matches!(code, 1001 | 1006 | 1011 | 1012 | 1013) {
                                wants_reconnect = true;
                            }
                            break;
                        }
                        Some(Err(e)) => {
                            let mapped = map_ws_error(e);
                            wants_reconnect = mapped.is_retryable();
                            last_error = Some(mapped);
                            break;
                        }
                        None => {
                            if cancel.is_cancelled() {
                                return;
                            }
                            last_error = Some(CoreError::Network {
                                detail: "live WebSocket stream ended unexpectedly".to_owned(),
                            });
                            wants_reconnect = true;
                            break;
                        }
                        Some(Ok(_)) => {}
                    }
                }
            }
        }

        if cancel.is_cancelled() {
            return;
        }
        let session_elapsed = connected_at.elapsed();
        if session_elapsed >= min_healthy {
            reconnects = 0;
        } else if used_resume_handle && close_code == Some(1011) {
            // Drop potentially poisoned resumption handle when a resumed session dies immediately
            // with 1011 (Internal error), so the next attempt can open a clean session.
            resume_handle = None;
        }
        if !wants_reconnect || reconnects >= cfg.ws_max_reconnects {
            cancel.cancel();
            if let Some(err) = last_error {
                on_event(FfiLiveEvent::Failed { error: err });
            }
            return;
        }

        let _ = tokio::time::timeout(Duration::from_secs(2), ws.close(None)).await;
        let reconnected = loop {
            if cancel.is_cancelled() {
                return;
            }
            if reconnects >= cfg.ws_max_reconnects {
                break None;
            }
            reconnects += 1;
            let backoff = match &last_error {
                Some(err) => compute_retry_delay(&cfg, reconnects - 1, err),
                None => cfg.retry_base_delay.min(cfg.retry_max_delay),
            };
            if sleep_or_cancel(backoff, &cancel).await.is_err() {
                return;
            }
            let attempt_with_handle = resume_handle.is_some();
            let dial_res = tokio::select! {
                biased;
                () = cancel.cancelled() => return,
                res = dial_and_setup(&cfg, &api_key, &live_cfg, resume_handle.as_deref()) => res,
            };
            match dial_res {
                Ok(new_ws) => {
                    used_resume_handle = attempt_with_handle;
                    break Some(new_ws);
                }
                Err(err) => {
                    let is_close_1008 = matches!(
                        &err,
                        CoreError::Network { detail } if detail.contains("ws close 1008")
                    );
                    let is_close_1007 = matches!(
                        &err,
                        CoreError::BadRequest { detail } | CoreError::Network { detail }
                            if detail.contains("ws close 1007")
                    );
                    if attempt_with_handle && (is_close_1007 || is_close_1008) {
                        resume_handle = None;
                        last_error = Some(err);
                        continue;
                    }
                    let retryable = err.is_retryable() && !is_close_1008;
                    last_error = Some(err);
                    if !retryable {
                        break None;
                    }
                }
            }
        };
        match reconnected {
            Some(new_ws) => {
                ws = new_ws;
            }
            None => {
                cancel.cancel();
                if let Some(err) = last_error {
                    on_event(FfiLiveEvent::Failed { error: err });
                }
                return;
            }
        }
    }
}

#[derive(Debug)]
enum ServerFrame {
    Continue,
    GoAway,
    Error(CoreError),
}

fn server_frame_stop(frame: ServerFrame) -> Option<(CoreError, bool)> {
    match frame {
        ServerFrame::Continue => None,
        ServerFrame::GoAway => Some((
            CoreError::Network {
                detail: "live session ended after server goAway".to_owned(),
            },
            true,
        )),
        ServerFrame::Error(err) => {
            let retry = err.is_retryable();
            Some((err, retry))
        }
    }
}

fn handle_server_json<F: Fn(FfiLiveEvent)>(
    raw: &str,
    live_cfg: &FfiLiveConfig,
    resume_handle: &mut Option<String>,
    on_event: &F,
) -> ServerFrame {
    let Ok(val) = serde_json::from_str::<Value>(raw) else {
        on_event(FfiLiveEvent::Failed {
            error: CoreError::Parse {
                detail: "invalid JSON from Live API server".to_owned(),
            },
        });
        return ServerFrame::Continue;
    };
    if let Some(err_val) = val.get("error").filter(|v| !v.is_null()) {
        let err = CoreError::from_api_error_value(err_val, "live session error");
        return ServerFrame::Error(err);
    }

    if let Some(update) = val
        .get("sessionResumptionUpdate")
        .and_then(Value::as_object)
    {
        let resumable = update
            .get("resumable")
            .and_then(Value::as_bool)
            .unwrap_or(true);
        if resumable {
            if let Some(handle) = update
                .get("newHandle")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())
            {
                *resume_handle = Some(handle.to_owned());
            }
        }
    }

    if let Some(sc) = val.get("serverContent").and_then(Value::as_object) {
        if let Some(txt) = sc
            .get("inputTranscription")
            .and_then(|t| t.get("text"))
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty())
        {
            on_event(FfiLiveEvent::Transcript {
                text: txt.to_owned(),
                from_user: true,
            });
        }
        if let Some(parts) = sc
            .get("modelTurn")
            .and_then(|m| m.get("parts"))
            .and_then(Value::as_array)
        {
            for part in parts {
                if let Some(inline) = part.get("inlineData").and_then(Value::as_object) {
                    let is_audio = inline
                        .get("mimeType")
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|m| !m.is_empty())
                        .is_none_or(|m| {
                            m.as_bytes()
                                .get(..6)
                                .is_some_and(|p| p.eq_ignore_ascii_case(b"audio/"))
                        });
                    if is_audio {
                        if let Some(b64) = inline.get("data").and_then(Value::as_str) {
                            if let Ok(bytes) = BASE64.decode(b64.trim()) {
                                if !bytes.is_empty() {
                                    on_event(FfiLiveEvent::AudioChunk { pcm24k: bytes });
                                }
                            }
                        }
                    }
                } else if !live_cfg.response_audio
                    && !part
                        .get("thought")
                        .and_then(Value::as_bool)
                        .unwrap_or(false)
                {
                    if let Some(txt) = part
                        .get("text")
                        .and_then(Value::as_str)
                        .filter(|s| !s.is_empty())
                    {
                        on_event(FfiLiveEvent::Transcript {
                            text: txt.to_owned(),
                            from_user: false,
                        });
                    }
                }
            }
        }
        if let Some(txt) = sc
            .get("outputTranscription")
            .and_then(|t| t.get("text"))
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty())
        {
            on_event(FfiLiveEvent::Transcript {
                text: txt.to_owned(),
                from_user: false,
            });
        }
        if sc
            .get("interrupted")
            .and_then(Value::as_bool)
            .unwrap_or(false)
        {
            on_event(FfiLiveEvent::Interrupted);
        }
        if sc
            .get("turnComplete")
            .and_then(Value::as_bool)
            .unwrap_or(false)
        {
            on_event(FfiLiveEvent::TurnComplete);
        }
    }

    if val.get("goAway").is_some_and(|v| !v.is_null()) {
        ServerFrame::GoAway
    } else {
        ServerFrame::Continue
    }
}

fn map_ws_error(err: WsError) -> CoreError {
    match err {
        WsError::Http(resp) => {
            let code = resp.status().as_u16();
            match code {
                401 => CoreError::Unauthorized {
                    detail: "live WebSocket HTTP 401".to_owned(),
                },
                403 => CoreError::Forbidden {
                    detail: "live WebSocket HTTP 403".to_owned(),
                },
                408 | 504 => CoreError::Timeout,
                429 => {
                    let retry_after_seconds = resp
                        .headers()
                        .get("retry-after")
                        .and_then(|v| v.to_str().ok())
                        .and_then(parse_retry_after_str);
                    CoreError::RateLimited {
                        retry_after_seconds,
                    }
                }
                400..=499 => CoreError::BadRequest {
                    detail: format!("live WebSocket HTTP {code}"),
                },
                _ => CoreError::Network {
                    detail: format!("live WebSocket HTTP {code}"),
                },
            }
        }
        other @ (WsError::HttpFormat(_) | WsError::Url(_)) => CoreError::BadRequest {
            detail: sanitize_error_text(&other.to_string()),
        },
        other => CoreError::Network {
            detail: sanitize_error_text(&other.to_string()),
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;
    use tokio::net::TcpListener;
    use tokio_tungstenite::accept_async;

    #[tokio::test]
    async fn live_session_handshake_io_and_go_away_reconnect() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();

        tokio::spawn(async move {
            // Connection 1: setup -> receive audio -> emit audio + transcript + resumption + goAway
            let (stream1, _) = listener.accept().await.unwrap();
            let mut ws1 = accept_async(stream1).await.unwrap();
            let setup1 = ws1.next().await.unwrap().unwrap();
            let setup1_json: Value = serde_json::from_str(setup1.to_text().unwrap()).unwrap();
            assert_eq!(setup1_json["setup"]["model"], "models/gemini-3.8-live");
            assert!(setup1_json["setup"]["generationConfig"]
                .get("enableAffectiveDialog")
                .is_none());
            assert!(setup1_json["setup"].get("proactivity").is_none());

            ws1.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();

            let audio_in = ws1.next().await.unwrap().unwrap();
            assert!(audio_in.to_text().unwrap().contains("audio/pcm;rate=16000"));

            let reply = json!({
                "sessionResumptionUpdate": {"newHandle": "handle-v2"},
                "serverContent": {
                    "inputTranscription": {"text": "Halo"},
                    "modelTurn": {"parts": [{"inlineData": {"mimeType": "audio/pcm;rate=24000", "data": BASE64.encode(b"\x01\x02")}}]},
                    "outputTranscription": {"text": "Hai"},
                    "interrupted": true,
                    "turnComplete": true
                }
            });
            ws1.send(Message::Text(reply.to_string().into()))
                .await
                .unwrap();
            ws1.send(Message::Text(r#"{"goAway":{"timeLeft":"1s"}}"#.into()))
                .await
                .unwrap();

            // Connection 2: verify resume handle passed and respond to text.
            let (stream2, _) = listener.accept().await.unwrap();
            let mut ws2 = accept_async(stream2).await.unwrap();
            let setup2 = ws2.next().await.unwrap().unwrap();
            let setup2_json: Value = serde_json::from_str(setup2.to_text().unwrap()).unwrap();
            assert_eq!(
                setup2_json["setup"]["sessionResumption"]["handle"],
                "handle-v2"
            );
            ws2.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();

            let txt_in = ws2.next().await.unwrap().unwrap();
            assert!(txt_in.to_text().unwrap().contains("after-reconnect"));
            ws2.send(Message::Text(
                r#"{"serverContent":{"outputTranscription":{"text":"resumed"}}}"#.into(),
            ))
            .await
            .unwrap();
            let _ = ws2.next().await; // close frame
        });

        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            retry_base_delay: Duration::from_millis(5),
            ws_ping_interval: Duration::from_secs(60),
            ws_max_reconnects: 2,
            ..Default::default()
        });
        let auth = FfiAuthContext {
            api_key: Some("k".to_owned()),
            drive_access_token: None,
        };
        let live_cfg = FfiLiveConfig {
            model: "gemini-3.8-live".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: Some("Helpful".to_owned()),
            affective_dialog: true,
            proactive_audio: true,
            with_video: false,
            manual_activity_detection: false,
        };

        let events = Arc::new(Mutex::new(Vec::<FfiLiveEvent>::new()));
        let ev_clone = Arc::clone(&events);
        let session = connect(cfg, &auth, live_cfg, move |e| {
            ev_clone.lock().unwrap().push(e);
        })
        .await
        .unwrap();

        session.send_audio(vec![0, 1, 2, 3]).await.unwrap();
        tokio::time::sleep(Duration::from_millis(80)).await;
        session
            .send_text("after-reconnect".to_owned())
            .await
            .unwrap();
        tokio::time::sleep(Duration::from_millis(80)).await;
        session.close().await.unwrap();

        let captured = events.lock().unwrap().clone();
        assert!(captured.contains(&FfiLiveEvent::AudioChunk { pcm24k: vec![1, 2] }));
        assert!(captured.contains(&FfiLiveEvent::Transcript {
            text: "Halo".to_owned(),
            from_user: true
        }));
        assert!(captured.contains(&FfiLiveEvent::Transcript {
            text: "Hai".to_owned(),
            from_user: false
        }));
        assert!(captured.contains(&FfiLiveEvent::Interrupted));
        assert!(captured.contains(&FfiLiveEvent::TurnComplete));
        assert!(captured.contains(&FfiLiveEvent::Transcript {
            text: "resumed".to_owned(),
            from_user: false
        }));
    }

    #[tokio::test]
    async fn close_succeeds_even_when_outbound_channel_is_full() {
        let (tx, _rx) = mpsc::channel(1);
        tx.send(LiveCommand::Json("{}".to_owned())).await.unwrap();
        let cancel = CancelToken::new();
        let handle = LiveSessionHandle {
            tx,
            cancel: Arc::clone(&cancel),
            manual_activity_detection: false,
        };
        tokio::time::timeout(Duration::from_millis(200), handle.close())
            .await
            .expect("close must not block when outbound channel is full")
            .unwrap();
        assert!(handle.send_text("after".to_owned()).await.is_err());
        assert!(cancel.is_cancelled());

        // Dropping a handle also flips its CancelToken immediately.
        let (tx2, _rx2) = mpsc::channel(1);
        let cancel2 = CancelToken::new();
        let handle2 = LiveSessionHandle {
            tx: tx2,
            cancel: Arc::clone(&cancel2),
            manual_activity_detection: false,
        };
        drop(handle2);
        assert!(cancel2.is_cancelled());
    }

    #[tokio::test]
    async fn dial_surfaces_close_frame_reason() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let (stream, _) = listener.accept().await.unwrap();
            let mut ws = accept_async(stream).await.unwrap();
            let _ = ws.next().await;
            let _ = ws
                .send(Message::Close(Some(CloseFrame {
                    code: CloseCode::Policy,
                    reason: "unsupported model".into(),
                })))
                .await;
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            connect_timeout: Duration::from_secs(2),
            ..Default::default()
        });
        let err = connect(
            cfg,
            &FfiAuthContext {
                api_key: Some("k".to_owned()),
                drive_access_token: None,
            },
            FfiLiveConfig {
                model: "bad-model".to_owned(),
                voice_name: "Puck".to_owned(),
                response_audio: true,
                system_instruction: None,
                affective_dialog: false,
                proactive_audio: false,
                with_video: false,
                manual_activity_detection: false,
            },
            |_| {},
        )
        .await
        .unwrap_err();
        match err {
            CoreError::Network { detail } => {
                assert!(detail.contains("1008"), "detail={detail}");
                assert!(detail.contains("unsupported model"), "detail={detail}");
            }
            other => panic!("unexpected error: {other:?}"),
        }
    }

    #[test]
    fn setup_includes_affective_and_proactive_only_for_gemini_2_5() {
        let base = FfiLiveConfig {
            model: "gemini-2.5-flash-live-preview".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: true,
            proactive_audio: true,
            with_video: false,
            manual_activity_detection: false,
        };
        let legacy = build_setup_message(&base, None);
        assert_eq!(
            legacy["setup"]["generationConfig"]["enableAffectiveDialog"],
            true
        );
        assert_eq!(legacy["setup"]["proactivity"]["proactiveAudio"], true);

        let modern = build_setup_message(
            &FfiLiveConfig {
                model: "gemini-4-live".to_owned(),
                ..base.clone()
            },
            None,
        );
        assert!(modern["setup"]["generationConfig"]
            .get("enableAffectiveDialog")
            .is_none());
        assert!(modern["setup"].get("proactivity").is_none());
        assert!(modern["setup"].get("realtimeInputConfig").is_none());
        assert!(modern["setup"].get("outputAudioTranscription").is_some());

        let manual = build_setup_message(
            &FfiLiveConfig {
                model: "gemini-4-live".to_owned(),
                manual_activity_detection: true,
                ..base.clone()
            },
            None,
        );
        let rt_cfg = &manual["setup"]["realtimeInputConfig"];
        assert_eq!(rt_cfg["automaticActivityDetection"]["disabled"], true);
        assert_eq!(rt_cfg["activityHandling"], "START_OF_ACTIVITY_INTERRUPTS");

        let text_only = build_setup_message(
            &FfiLiveConfig {
                response_audio: false,
                ..base.clone()
            },
            None,
        );
        assert_eq!(
            text_only["setup"]["generationConfig"]["responseModalities"],
            json!(["TEXT"])
        );
        let setup = &text_only["setup"];
        assert!(setup.get("outputAudioTranscription").is_none());

        // sessionResumptionUpdate with resumable=false must keep the prior valid handle.
        let mut handle = Some("prev-handle".to_owned());
        handle_server_json(
            r#"{"sessionResumptionUpdate":{"resumable":false,"newHandle":""}}"#,
            &base,
            &mut handle,
            &|_| {},
        );
        assert_eq!(handle.as_deref(), Some("prev-handle"));
        handle_server_json(
            r#"{"sessionResumptionUpdate":{"resumable":true,"newHandle":"next-handle"}}"#,
            &base,
            &mut handle,
            &|_| {},
        );
        assert_eq!(handle.as_deref(), Some("next-handle"));
    }

    #[tokio::test]
    async fn reconnect_stops_immediately_on_non_retryable_401() {
        use std::sync::atomic::{AtomicUsize, Ordering};
        use tokio::io::AsyncWriteExt;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let attempts = Arc::new(AtomicUsize::new(0));
        let attempts_c = Arc::clone(&attempts);

        tokio::spawn(async move {
            // Connection 1 succeeds then sends goAway.
            let (stream1, _) = listener.accept().await.unwrap();
            attempts_c.fetch_add(1, Ordering::SeqCst);
            let mut ws1 = accept_async(stream1).await.unwrap();
            let _ = ws1.next().await;
            let _ = ws1
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await;
            let _ = ws1.send(Message::Text(r#"{"goAway":{}}"#.into())).await;

            // Subsequent connections get HTTP 401.
            while let Ok((mut sock, _)) = listener.accept().await {
                attempts_c.fetch_add(1, Ordering::SeqCst);
                let mut buf = [0u8; 1024];
                let _ = tokio::io::AsyncReadExt::read(&mut sock, &mut buf).await;
                let _ = sock
                    .write_all(b"HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n")
                    .await;
            }
        });

        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            retry_base_delay: Duration::from_millis(5),
            ws_ping_interval: Duration::from_secs(60),
            ws_max_reconnects: 5,
            ..Default::default()
        });
        let failed = Arc::new(Mutex::new(None::<CoreError>));
        let failed_c = Arc::clone(&failed);
        let notify = Arc::new(tokio::sync::Notify::new());
        let notify_c = Arc::clone(&notify);
        let _session = connect(
            cfg,
            &FfiAuthContext {
                api_key: Some("k".to_owned()),
                drive_access_token: None,
            },
            FfiLiveConfig {
                model: "gemini-3.8-live".to_owned(),
                voice_name: "Puck".to_owned(),
                response_audio: true,
                system_instruction: None,
                affective_dialog: false,
                proactive_audio: false,
                with_video: false,
                manual_activity_detection: false,
            },
            move |ev| {
                if let FfiLiveEvent::Failed { error } = ev {
                    *failed_c.lock().unwrap() = Some(error);
                    notify_c.notify_one();
                }
            },
        )
        .await
        .unwrap();

        tokio::time::timeout(Duration::from_secs(3), notify.notified())
            .await
            .expect("expected Failed event after 401 on reconnect");
        assert!(matches!(
            failed.lock().unwrap().as_ref(),
            Some(CoreError::Unauthorized { .. })
        ));
        assert_eq!(attempts.load(Ordering::SeqCst), 2);
    }

    #[tokio::test]
    async fn live_1007_fails_without_reconnect_and_1008_clears_expired_resume_handle() {
        use std::sync::atomic::{AtomicUsize, Ordering};

        let make_cfg = |addr| {
            Arc::new(RuntimeConfig {
                gemini_ws_base_url: format!("ws://{addr}"),
                retry_base_delay: Duration::from_millis(5),
                ws_ping_interval: Duration::from_secs(60),
                ws_max_reconnects: 3,
                ..Default::default()
            })
        };
        let make_auth = || FfiAuthContext {
            api_key: Some("k".to_owned()),
            drive_access_token: None,
        };
        let make_live = || FfiLiveConfig {
            model: "gemini-3.8-live".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: false,
        };

        // Case 1: Close 1007 mid-session -> BadRequest, no reconnect.
        let l1 = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let a1 = l1.local_addr().unwrap();
        let c1 = Arc::new(AtomicUsize::new(0));
        let c1_bg = Arc::clone(&c1);
        tokio::spawn(async move {
            while let Ok((stream, _)) = l1.accept().await {
                c1_bg.fetch_add(1, Ordering::SeqCst);
                let mut ws = accept_async(stream).await.unwrap();
                let _ = ws.next().await;
                let _ = ws
                    .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                    .await;
                let _ = ws
                    .send(Message::Close(Some(CloseFrame {
                        code: CloseCode::Invalid,
                        reason: "bad payload".into(),
                    })))
                    .await;
            }
        });
        let failed = Arc::new(Mutex::new(None::<CoreError>));
        let failed_c = Arc::clone(&failed);
        let n1 = Arc::new(tokio::sync::Notify::new());
        let n1_c = Arc::clone(&n1);
        let _s1 = connect(make_cfg(a1), &make_auth(), make_live(), move |ev| {
            if let FfiLiveEvent::Failed { error } = ev {
                *failed_c.lock().unwrap() = Some(error);
                n1_c.notify_one();
            }
        })
        .await
        .unwrap();
        tokio::time::timeout(Duration::from_secs(3), n1.notified())
            .await
            .expect("expected Failed event on 1007");
        assert!(matches!(
            failed.lock().unwrap().as_ref(),
            Some(CoreError::BadRequest { detail }) if detail.contains("1007")
        ));
        assert_eq!(c1.load(Ordering::SeqCst), 1);

        // Case 2: Stale handle rejected via 1008 -> clears handle and retries clean.
        let l2 = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let a2 = l2.local_addr().unwrap();
        tokio::spawn(async move {
            let (s1, _) = l2.accept().await.unwrap();
            let mut ws1 = accept_async(s1).await.unwrap();
            let _ = ws1.next().await;
            let _ = ws1
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await;
            let _ = ws1
                .send(Message::Text(
                    r#"{"sessionResumptionUpdate":{"resumable":true,"newHandle":"stale-h"}}"#
                        .into(),
                ))
                .await;
            let _ = ws1.send(Message::Text(r#"{"goAway":{}}"#.into())).await;

            let (s2, _) = l2.accept().await.unwrap();
            let mut ws2 = accept_async(s2).await.unwrap();
            let setup2 = ws2.next().await.unwrap().unwrap();
            let v2: Value = serde_json::from_str(setup2.to_text().unwrap()).unwrap();
            assert_eq!(v2["setup"]["sessionResumption"]["handle"], "stale-h");
            let _ = ws2
                .send(Message::Close(Some(CloseFrame {
                    code: CloseCode::Policy,
                    reason: "expired handle".into(),
                })))
                .await;

            let (s3, _) = l2.accept().await.unwrap();
            let mut ws3 = accept_async(s3).await.unwrap();
            let setup3 = ws3.next().await.unwrap().unwrap();
            let v3: Value = serde_json::from_str(setup3.to_text().unwrap()).unwrap();
            assert!(v3["setup"]["sessionResumption"].get("handle").is_none());
            let _ = ws3
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await;
            let _ = ws3
                .send(Message::Text(
                    r#"{"serverContent":{"outputTranscription":{"text":"fresh-ok"}}}"#.into(),
                ))
                .await;
            let _ = ws3.next().await;
        });
        let n2 = Arc::new(tokio::sync::Notify::new());
        let n2_c = Arc::clone(&n2);
        let s2 = connect(make_cfg(a2), &make_auth(), make_live(), move |ev| {
            if matches!(&ev, FfiLiveEvent::Transcript { text, .. } if text == "fresh-ok") {
                n2_c.notify_one();
            }
        })
        .await
        .unwrap();
        tokio::time::timeout(Duration::from_secs(3), n2.notified())
            .await
            .expect("expected clean reconnect after 1008 expired handle");
        s2.close().await.unwrap();
    }

    #[test]
    fn empty_mime_type_inline_audio_decodes() {
        let mut handle = None;
        let cfg = FfiLiveConfig {
            model: "gemini-3.8-live".to_owned(),
            voice_name: "Aoede".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: false,
        };
        let events = std::sync::Mutex::new(Vec::new());
        let raw = json!({
            "serverContent": {
                "modelTurn": {
                    "parts": [{"inlineData": {"mimeType": "", "data": "AQID"}}]
                }
            }
        })
        .to_string();
        handle_server_json(&raw, &cfg, &mut handle, &|ev| {
            events.lock().unwrap().push(ev);
        });
        let got = events.into_inner().unwrap();
        let ok = matches!(
            got.as_slice(),
            [FfiLiveEvent::AudioChunk { pcm24k }] if pcm24k == &[1, 2, 3]
        );
        assert!(ok);
    }

    #[tokio::test]
    async fn live_session_invokes_on_closed_on_normal_close() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();

        tokio::spawn(async move {
            let (stream, _) = listener.accept().await.unwrap();
            let mut ws = accept_async(stream).await.unwrap();
            let _ = ws.next().await;
            ws.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            ws.send(Message::Close(Some(CloseFrame {
                code: CloseCode::Normal,
                reason: "done".into(),
            })))
            .await
            .unwrap();
        });

        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            connect_timeout: Duration::from_secs(2),
            ..Default::default()
        });
        let auth = FfiAuthContext {
            api_key: Some("k".to_owned()),
            drive_access_token: None,
        };
        let live_cfg = FfiLiveConfig {
            model: "gemini-3.8-live".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: false,
        };
        let closed = Arc::new(tokio::sync::Notify::new());
        let closed_c = Arc::clone(&closed);
        let events = Arc::new(Mutex::new(Vec::<FfiLiveEvent>::new()));
        let ev_c = Arc::clone(&events);
        let _session = connect_with_close(
            cfg,
            &auth,
            live_cfg,
            move |ev| ev_c.lock().unwrap().push(ev),
            move || closed_c.notify_one(),
        )
        .await
        .unwrap();

        tokio::time::timeout(Duration::from_secs(2), closed.notified())
            .await
            .expect("on_closed must fire when server closes with code 1000");
        assert!(events.lock().unwrap().is_empty());

        use tokio_tungstenite::tungstenite::error::UrlError;
        use tokio_tungstenite::tungstenite::http::header::HeaderValue;
        let bad_hdr = HeaderValue::from_str("bad\n").unwrap_err();
        let hdr_err = map_ws_error(WsError::HttpFormat(bad_hdr.into()));
        assert!(matches!(hdr_err, CoreError::BadRequest { .. }));
        assert!(!hdr_err.is_retryable());
        let url_err = map_ws_error(WsError::Url(UrlError::UnsupportedUrlScheme));
        assert!(matches!(url_err, CoreError::BadRequest { .. }));
        assert!(!url_err.is_retryable());
    }

    #[tokio::test]
    async fn live_close_now_and_reconnect_1008_without_handle_stops() {
        use std::sync::atomic::{AtomicUsize, Ordering};

        let make_live_cfg = || FfiLiveConfig {
            model: "gemini-3.8-live".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: false,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: false,
        };
        let auth = FfiAuthContext {
            api_key: Some("k".to_owned()),
            drive_access_token: None,
        };

        // Case 1: synchronous close_now() rejects subsequent sends and triggers on_closed.
        let l1 = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let a1 = l1.local_addr().unwrap();
        tokio::spawn(async move {
            let (s, _) = l1.accept().await.unwrap();
            let mut ws = accept_async(s).await.unwrap();
            let _ = ws.next().await;
            let _ = ws
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await;
            while ws.next().await.is_some() {}
        });
        let cfg1 = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{a1}"),
            ws_ping_interval: Duration::from_secs(60),
            ..Default::default()
        });
        let closed1 = Arc::new(tokio::sync::Notify::new());
        let closed1_c = Arc::clone(&closed1);
        let sess = connect_with_close(
            cfg1,
            &auth,
            make_live_cfg(),
            |_| {},
            move || {
                closed1_c.notify_one();
            },
        )
        .await
        .unwrap();
        sess.close_now();
        let send_err = sess.send_text("hi".to_owned()).await.unwrap_err();
        assert!(matches!(send_err, CoreError::Network { .. }));
        tokio::time::timeout(Duration::from_secs(2), closed1.notified())
            .await
            .expect("on_closed must fire after close_now()");

        // Case 2: reconnect hitting 1008 with no resumption handle stops without retrying further.
        let l2 = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let a2 = l2.local_addr().unwrap();
        let hits = Arc::new(AtomicUsize::new(0));
        let hits_c = Arc::clone(&hits);
        tokio::spawn(async move {
            while let Ok((s, _)) = l2.accept().await {
                let n = hits_c.fetch_add(1, Ordering::SeqCst) + 1;
                let mut ws = accept_async(s).await.unwrap();
                let _ = ws.next().await;
                if n == 1 {
                    let _ = ws
                        .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                        .await;
                    let _ = ws
                        .send(Message::Close(Some(CloseFrame {
                            code: CloseCode::Error,
                            reason: "transient".into(),
                        })))
                        .await;
                } else {
                    let _ = ws
                        .send(Message::Close(Some(CloseFrame {
                            code: CloseCode::Policy,
                            reason: "revoked".into(),
                        })))
                        .await;
                }
            }
        });
        let cfg2 = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{a2}"),
            retry_base_delay: Duration::from_millis(1),
            ws_ping_interval: Duration::from_secs(60),
            ws_max_reconnects: 3,
            ..Default::default()
        });
        let closed2 = Arc::new(tokio::sync::Notify::new());
        let closed2_c = Arc::clone(&closed2);
        let events2 = Arc::new(Mutex::new(Vec::<FfiLiveEvent>::new()));
        let ev2_c = Arc::clone(&events2);
        let _sess2 = connect_with_close(
            cfg2,
            &auth,
            make_live_cfg(),
            move |ev| ev2_c.lock().unwrap().push(ev),
            move || closed2_c.notify_one(),
        )
        .await
        .unwrap();
        tokio::time::timeout(Duration::from_secs(2), closed2.notified())
            .await
            .expect("on_closed must fire after 1008 policy close on reconnect");
        assert_eq!(hits.load(Ordering::SeqCst), 2);
        assert!(events2.lock().unwrap().iter().any(|ev| matches!(
            ev,
            FfiLiveEvent::Failed {
                error: CoreError::Network { detail },
            } if detail.contains("1008")
        )));
    }

    #[tokio::test]
    async fn live_reconnect_stops_on_410_and_honors_retry_after() {
        use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
        use std::time::Instant;
        use tokio::io::{AsyncReadExt, AsyncWriteExt};

        let make_live_cfg = || FfiLiveConfig {
            model: "gemini-3.8-live".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: false,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: false,
        };
        let auth = FfiAuthContext {
            api_key: Some("test-key".to_owned()),
            drive_access_token: None,
        };

        // Case 1: HTTP 410 during reconnect maps to BadRequest and stops immediately.
        let l1 = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let a1 = l1.local_addr().unwrap();
        let hits1 = Arc::new(AtomicUsize::new(0));
        let hits1_c = Arc::clone(&hits1);
        tokio::spawn(async move {
            let (s1, _) = l1.accept().await.unwrap();
            hits1_c.fetch_add(1, Ordering::SeqCst);
            let mut ws1 = accept_async(s1).await.unwrap();
            let _ = ws1.next().await;
            let _ = ws1
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await;
            let _ = ws1.send(Message::Text(r#"{"goAway":{}}"#.into())).await;
            while let Ok((mut sock, _)) = l1.accept().await {
                hits1_c.fetch_add(1, Ordering::SeqCst);
                let mut buf = [0u8; 1024];
                let _ = sock.read(&mut buf).await;
                let _ = sock
                    .write_all(b"HTTP/1.1 410 Gone\r\nContent-Length: 0\r\n\r\n")
                    .await;
                let _ = sock.shutdown().await;
            }
        });
        let cfg1 = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{a1}"),
            retry_base_delay: Duration::from_millis(1),
            retry_max_delay: Duration::from_millis(50),
            ws_ping_interval: Duration::from_secs(60),
            ws_max_reconnects: 3,
            ..Default::default()
        });
        let closed1 = Arc::new(tokio::sync::Notify::new());
        let closed1_c = Arc::clone(&closed1);
        let ev1 = Arc::new(Mutex::new(Vec::<FfiLiveEvent>::new()));
        let ev1_c = Arc::clone(&ev1);
        let _s1 = connect_with_close(
            cfg1,
            &auth,
            make_live_cfg(),
            move |ev| ev1_c.lock().unwrap().push(ev),
            move || closed1_c.notify_one(),
        )
        .await
        .unwrap();
        tokio::time::timeout(Duration::from_secs(2), closed1.notified())
            .await
            .expect("on_closed must fire after HTTP 410");
        assert_eq!(hits1.load(Ordering::SeqCst), 2);
        assert!(ev1.lock().unwrap().iter().any(|ev| matches!(
            ev,
            FfiLiveEvent::Failed {
                error: CoreError::BadRequest { detail },
            } if detail.contains("410")
        )));

        // Case 2: HTTP 429 Retry-After delays reconnect (capped by retry_max_delay).
        let l2 = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let a2 = l2.local_addr().unwrap();
        let hits2 = Arc::new(AtomicUsize::new(0));
        let hits2_c = Arc::clone(&hits2);
        let wait_ms = Arc::new(AtomicU64::new(0));
        let wait_ms_c = Arc::clone(&wait_ms);
        tokio::spawn(async move {
            let (s1, _) = l2.accept().await.unwrap();
            hits2_c.fetch_add(1, Ordering::SeqCst);
            let mut ws1 = accept_async(s1).await.unwrap();
            let _ = ws1.next().await;
            let _ = ws1
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await;
            let _ = ws1.send(Message::Text(r#"{"goAway":{}}"#.into())).await;

            let (mut s2, _) = l2.accept().await.unwrap();
            hits2_c.fetch_add(1, Ordering::SeqCst);
            let mut buf = [0u8; 1024];
            let _ = s2.read(&mut buf).await;
            let _ = s2
                .write_all(b"HTTP/1.1 429 Too Many Requests\r\nRetry-After: 1\r\n")
                .await;
            let _ = s2.write_all(b"Content-Length: 0\r\n\r\n").await;
            let _ = s2.shutdown().await;
            let t_429 = Instant::now();

            let (s3, _) = l2.accept().await.unwrap();
            let elapsed = u64::try_from(t_429.elapsed().as_millis()).unwrap_or(u64::MAX);
            wait_ms_c.store(elapsed, Ordering::SeqCst);
            hits2_c.fetch_add(1, Ordering::SeqCst);
            let mut ws3 = accept_async(s3).await.unwrap();
            let _ = ws3.next().await;
            let _ = ws3
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await;
            let _ = ws3
                .send(Message::Close(Some(CloseFrame {
                    code: CloseCode::Normal,
                    reason: "done".into(),
                })))
                .await;
        });
        let cfg2 = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{a2}"),
            retry_base_delay: Duration::from_millis(1),
            retry_max_delay: Duration::from_millis(80),
            ws_ping_interval: Duration::from_secs(60),
            ws_max_reconnects: 3,
            ..Default::default()
        });
        let closed2 = Arc::new(tokio::sync::Notify::new());
        let closed2_c = Arc::clone(&closed2);
        let _s2 = connect_with_close(
            cfg2,
            &auth,
            make_live_cfg(),
            |_| {},
            move || closed2_c.notify_one(),
        )
        .await
        .unwrap();
        tokio::time::timeout(Duration::from_secs(2), closed2.notified())
            .await
            .expect("on_closed must fire after 429 recovery");
        assert_eq!(hits2.load(Ordering::SeqCst), 3);
        let waited = wait_ms.load(Ordering::SeqCst);
        assert!(waited >= 55, "expected Retry-After delay, got {waited}ms");
    }

    #[test]
    fn setup_error_null_go_away_and_empty_audio() {
        let err = is_setup_complete(r#"{"error":{"code":400,"message":"bad voice"}}"#).unwrap_err();
        assert!(matches!(err, CoreError::BadRequest { .. }));
        assert!(!is_setup_complete(r#"{"setupComplete":null}"#).unwrap());

        let mut handle = None;
        let cfg = FfiLiveConfig {
            model: "gemini-3.8-live".to_owned(),
            voice_name: "Aoede".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: false,
        };
        let events = std::sync::Mutex::new(Vec::new());
        let raw = json!({
            "goAway": null,
            "serverContent": {
                "modelTurn": {
                    "parts": [{"inlineData": {"mimeType": "audio/pcm", "data": "   "}}]
                }
            }
        })
        .to_string();
        let frame = handle_server_json(&raw, &cfg, &mut handle, &|ev| {
            events.lock().unwrap().push(ev);
        });
        assert!(matches!(frame, ServerFrame::Continue));
        assert!(events.into_inner().unwrap().is_empty());

        let null_err = handle_server_json(r#"{"error":null}"#, &cfg, &mut handle, &|_| {});
        assert!(matches!(null_err, ServerFrame::Continue));

        let go_away = handle_server_json(r#"{"goAway":{}}"#, &cfg, &mut handle, &|_| {});
        assert!(matches!(
            server_frame_stop(go_away),
            Some((CoreError::Network { .. }, true))
        ));

        let fatal = handle_server_json(
            r#"{"error":{"code":400,"message":"bad live frame"}}"#,
            &cfg,
            &mut handle,
            &|_| {},
        );
        assert!(matches!(
            server_frame_stop(fatal),
            Some((CoreError::BadRequest { detail }, false)) if detail.contains("bad live frame")
        ));

        let retryable = handle_server_json(
            r#"{"error":{"code":503,"message":"overloaded"}}"#,
            &cfg,
            &mut handle,
            &|_| {},
        );
        assert!(matches!(
            server_frame_stop(retryable),
            Some((CoreError::Network { .. }, true))
        ));
    }

    #[tokio::test]
    async fn manual_activity_signaling_covers_idempotence_reconnect_and_errors() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let seen_frames = Arc::new(Mutex::new(Vec::<Value>::new()));
        let seen_srv = Arc::clone(&seen_frames);
        let reconnected = Arc::new(tokio::sync::Notify::new());
        let reconnected_srv = Arc::clone(&reconnected);

        tokio::spawn(async move {
            async fn next_json(ws: &mut tokio_tungstenite::WebSocketStream<TcpStream>) -> Value {
                let msg = ws.next().await.unwrap().unwrap();
                serde_json::from_str(msg.to_text().unwrap()).unwrap()
            }

            // 1. Default AAD session: must receive no activityStart/activityEnd frames.
            let (s0, _) = listener.accept().await.unwrap();
            let mut ws0 = accept_async(s0).await.unwrap();
            let setup0 = next_json(&mut ws0).await;
            assert!(setup0["setup"].get("realtimeInputConfig").is_none());
            ws0.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            while let Some(Ok(Message::Text(txt))) = ws0.next().await {
                let val: Value = serde_json::from_str(txt.as_str()).unwrap();
                seen_srv.lock().unwrap().push(val);
            }

            // 2. Manual VAD session (conn 1): setup -> start -> audio -> end -> start -> goAway.
            let (s1, _) = listener.accept().await.unwrap();
            let mut ws1 = accept_async(s1).await.unwrap();
            let setup1 = next_json(&mut ws1).await;
            let rt1 = &setup1["setup"]["realtimeInputConfig"];
            assert_eq!(rt1["automaticActivityDetection"]["disabled"], true);
            ws1.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();

            for idx in 0..4 {
                let val = next_json(&mut ws1).await;
                seen_srv.lock().unwrap().push(val);
                if idx == 0 {
                    ws1.send(Message::Text(
                        r#"{"serverContent":{"interrupted":true,"turnComplete":true}}"#.into(),
                    ))
                    .await
                    .unwrap();
                }
            }
            ws1.send(Message::Text(r#"{"goAway":{}}"#.into()))
                .await
                .unwrap();
            let _ = ws1.close(None).await;

            // 3. Reconnected conn 2: next audio must be preceded by a fresh start,
            // and the queued end must follow the audio.
            let (s2, _) = listener.accept().await.unwrap();
            let mut ws2 = accept_async(s2).await.unwrap();
            let setup2 = next_json(&mut ws2).await;
            let rt2 = &setup2["setup"]["realtimeInputConfig"];
            assert_eq!(rt2["automaticActivityDetection"]["disabled"], true);
            ws2.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            reconnected_srv.notify_one();
            for _ in 0..3 {
                let val = next_json(&mut ws2).await;
                seen_srv.lock().unwrap().push(val);
            }
            ws2.send(Message::Text(
                r#"{"serverContent":{"turnComplete":true}}"#.into(),
            ))
            .await
            .unwrap();
            let _ = ws2.next().await;
        });

        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            retry_base_delay: Duration::from_millis(5),
            ws_ping_interval: Duration::from_secs(60),
            ws_max_reconnects: 2,
            ..Default::default()
        });
        let auth = FfiAuthContext {
            api_key: Some("k".to_owned()),
            drive_access_token: None,
        };
        let auto_cfg = FfiLiveConfig {
            model: "gemini-4-live".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: false,
        };
        let auto_handle = connect(Arc::clone(&cfg), &auth, auto_cfg.clone(), |_| {})
            .await
            .unwrap();
        assert!(!auto_handle.supports_manual_activity());
        assert!(matches!(
            auto_handle.begin_activity().await,
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            auto_handle.end_activity().await,
            Err(CoreError::BadRequest { .. })
        ));
        auto_handle.close().await.unwrap();
        assert!(matches!(
            auto_handle.begin_activity().await,
            Err(CoreError::Network { .. })
        ));

        let events = Arc::new(Mutex::new(Vec::<FfiLiveEvent>::new()));
        let ev_c = Arc::clone(&events);
        let manual_cfg = FfiLiveConfig {
            manual_activity_detection: true,
            ..auto_cfg
        };
        let h = connect(cfg, &auth, manual_cfg, move |ev| {
            ev_c.lock().unwrap().push(ev);
        })
        .await
        .unwrap();
        assert!(h.supports_manual_activity());
        // Orphan end_activity is a no-op; duplicate begin_activity sends only one frame.
        h.end_activity().await.unwrap();
        h.begin_activity().await.unwrap();
        h.begin_activity().await.unwrap();
        h.send_audio(vec![1, 2]).await.unwrap();
        h.end_activity().await.unwrap();
        h.end_activity().await.unwrap();
        // Start again right before server goAway; reconnect resets activity_active.
        h.begin_activity().await.unwrap();

        tokio::time::timeout(Duration::from_secs(3), async {
            loop {
                if seen_frames.lock().unwrap().len() >= 4 {
                    break;
                }
                tokio::time::sleep(Duration::from_millis(10)).await;
            }
        })
        .await
        .unwrap();
        tokio::time::timeout(Duration::from_secs(3), reconnected.notified())
            .await
            .unwrap();
        h.send_audio(vec![3, 4]).await.unwrap();
        h.end_activity().await.unwrap();

        tokio::time::timeout(Duration::from_secs(3), async {
            loop {
                if events.lock().unwrap().len() >= 3 {
                    break;
                }
                tokio::time::sleep(Duration::from_millis(10)).await;
            }
        })
        .await
        .unwrap();
        h.close().await.unwrap();
        assert!(matches!(
            h.begin_activity().await,
            Err(CoreError::Network { .. })
        ));
        assert!(matches!(
            h.end_activity().await,
            Err(CoreError::Network { .. })
        ));

        let frames = seen_frames.lock().unwrap().clone();
        assert_eq!(frames.len(), 7);
        assert!(frames[0]["realtimeInput"].get("activityStart").is_some());
        assert!(frames[1]["realtimeInput"].get("audio").is_some());
        assert!(frames[2]["realtimeInput"].get("activityEnd").is_some());
        assert!(frames[3]["realtimeInput"].get("activityStart").is_some());
        assert!(frames[4]["realtimeInput"].get("activityStart").is_some());
        assert!(frames[5]["realtimeInput"].get("audio").is_some());
        assert!(frames[6]["realtimeInput"].get("activityEnd").is_some());
        let evs = events.lock().unwrap().clone();
        assert_eq!(evs[0], FfiLiveEvent::Interrupted);
        assert_eq!(evs[1], FfiLiveEvent::TurnComplete);
        assert_eq!(evs[2], FfiLiveEvent::TurnComplete);
    }

    #[tokio::test]
    async fn manual_reconnect_end_does_not_open_an_empty_turn() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let ready = Arc::new(tokio::sync::Notify::new());
        let server_ready = Arc::clone(&ready);
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut first = accept_async(socket).await.unwrap();
            let _setup = first.next().await.unwrap().unwrap();
            first
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            let start = first.next().await.unwrap().unwrap();
            assert!(start.to_text().unwrap().contains("activityStart"));
            first
                .send(Message::Text(r#"{"goAway":{}}"#.into()))
                .await
                .unwrap();
            let _ = first.close(None).await;

            let (socket, _) = listener.accept().await.unwrap();
            let mut second = accept_async(socket).await.unwrap();
            let _setup = second.next().await.unwrap().unwrap();
            second
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            server_ready.notify_one();
            let next = second.next().await.unwrap().unwrap();
            let value: Value = serde_json::from_str(next.to_text().unwrap()).unwrap();
            assert_eq!(value["realtimeInput"]["text"], "after-end");
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            retry_base_delay: Duration::from_millis(5),
            ws_ping_interval: Duration::from_secs(60),
            ws_max_reconnects: 2,
            ..Default::default()
        });
        let auth = FfiAuthContext {
            api_key: Some("k".to_owned()),
            drive_access_token: None,
        };
        let live = FfiLiveConfig {
            model: "gemini-4-live".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: true,
        };
        let handle = connect(cfg, &auth, live, |_| {}).await.unwrap();
        handle.begin_activity().await.unwrap();
        tokio::time::timeout(Duration::from_secs(3), ready.notified())
            .await
            .unwrap();
        handle.end_activity().await.unwrap();
        handle.send_text("after-end".to_owned()).await.unwrap();
        tokio::time::timeout(Duration::from_secs(3), server)
            .await
            .unwrap()
            .unwrap();
        handle.close().await.unwrap();
    }

    #[tokio::test]
    async fn manual_audio_without_activity_fails_without_sending_frame() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut ws = accept_async(socket).await.unwrap();
            let _setup = ws.next().await.unwrap().unwrap();
            ws.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            let next = tokio::time::timeout(Duration::from_secs(3), ws.next())
                .await
                .unwrap();
            assert!(!matches!(next, Some(Ok(Message::Text(_)))));
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            ws_ping_interval: Duration::from_secs(60),
            ..Default::default()
        });
        let auth = FfiAuthContext {
            api_key: Some("k".to_owned()),
            drive_access_token: None,
        };
        let live = FfiLiveConfig {
            model: "gemini-4-live".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: true,
        };
        let (events_tx, mut events_rx) = tokio::sync::mpsc::unbounded_channel();
        let handle = connect(cfg, &auth, live, move |event| {
            let _ = events_tx.send(event);
        })
        .await
        .unwrap();
        handle.send_audio(vec![1, 2]).await.unwrap();
        let event = tokio::time::timeout(Duration::from_secs(3), events_rx.recv())
            .await
            .unwrap();
        assert!(matches!(
            event,
            Some(FfiLiveEvent::Failed {
                error: CoreError::BadRequest { .. }
            })
        ));
        tokio::time::timeout(Duration::from_secs(3), server)
            .await
            .unwrap()
            .unwrap();
    }

    #[tokio::test]
    async fn manual_audio_queued_during_resumption_is_bracketed_in_fifo_order() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let setup_received = Arc::new(tokio::sync::Notify::new());
        let resume_setup = Arc::new(tokio::sync::Notify::new());
        let setup_received_server = Arc::clone(&setup_received);
        let resume_setup_server = Arc::clone(&resume_setup);
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut first = accept_async(socket).await.unwrap();
            let _ = first.next().await.unwrap().unwrap();
            first
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            let start = first.next().await.unwrap().unwrap();
            assert!(start.to_text().unwrap().contains("activityStart"));
            first
                .send(Message::Text(
                    r#"{"sessionResumptionUpdate":{"resumable":true,"newHandle":"resume-manual"}}"#
                        .into(),
                ))
                .await
                .unwrap();
            first
                .send(Message::Text(r#"{"goAway":{}}"#.into()))
                .await
                .unwrap();
            let _ = first.close(None).await;

            let (socket, _) = listener.accept().await.unwrap();
            let mut second = accept_async(socket).await.unwrap();
            let setup = second.next().await.unwrap().unwrap();
            let setup: Value = serde_json::from_str(setup.to_text().unwrap()).unwrap();
            assert_eq!(
                setup["setup"]["sessionResumption"]["handle"],
                "resume-manual"
            );
            setup_received_server.notify_one();
            resume_setup_server.notified().await;
            second
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            let mut frames = Vec::new();
            for _ in 0..3 {
                let frame = second.next().await.unwrap().unwrap();
                frames.push(serde_json::from_str::<Value>(frame.to_text().unwrap()).unwrap());
            }
            assert!(frames[0]["realtimeInput"].get("activityStart").is_some());
            assert!(frames[1]["realtimeInput"].get("audio").is_some());
            assert!(frames[2]["realtimeInput"].get("activityEnd").is_some());
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            retry_base_delay: Duration::from_millis(5),
            ws_ping_interval: Duration::from_secs(60),
            ws_max_reconnects: 2,
            ..Default::default()
        });
        let auth = FfiAuthContext {
            api_key: Some("k".to_owned()),
            drive_access_token: None,
        };
        let live = FfiLiveConfig {
            model: "gemini-4-live".to_owned(),
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: true,
        };
        let handle = connect(cfg, &auth, live, |_| {}).await.unwrap();
        handle.begin_activity().await.unwrap();
        tokio::time::timeout(Duration::from_secs(3), setup_received.notified())
            .await
            .unwrap();
        handle.send_audio(vec![3, 4]).await.unwrap();
        handle.end_activity().await.unwrap();
        resume_setup.notify_one();
        tokio::time::timeout(Duration::from_secs(3), server)
            .await
            .unwrap()
            .unwrap();
        handle.close().await.unwrap();
    }

    // Shared by the real opt-in smoke and its deterministic fake-server test.
    // Never print the key, model response, or remote error details.
    async fn manual_ws_smoke(
        cfg: Arc<RuntimeConfig>,
        key: String,
        model: String,
    ) -> Result<(), &'static str> {
        let auth = FfiAuthContext {
            api_key: Some(key),
            drive_access_token: None,
        };
        let live = FfiLiveConfig {
            model,
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: true,
        };
        let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel();
        let handle = connect(cfg, &auth, live, move |event| {
            let _ = tx.send(event);
        })
        .await
        .map_err(|_| "Live setup failed")?;
        let result = tokio::time::timeout(Duration::from_secs(45), async {
            handle
                .begin_activity()
                .await
                .map_err(|_| "activity start failed")?;
            handle
                .send_audio(vec![0; 3200])
                .await
                .map_err(|_| "audio enqueue failed")?;
            handle
                .send_text("Say hello briefly.".to_owned())
                .await
                .map_err(|_| "text enqueue failed")?;
            handle
                .end_activity()
                .await
                .map_err(|_| "activity end failed")?;
            let mut output = false;
            while let Some(event) = rx.recv().await {
                match event {
                    FfiLiveEvent::AudioChunk { .. }
                    | FfiLiveEvent::Transcript {
                        from_user: false, ..
                    } => output = true,
                    FfiLiveEvent::TurnComplete if output => return Ok(()),
                    FfiLiveEvent::Failed { .. } => return Err("Live server reported failure"),
                    _ => {}
                }
            }
            Err("Live stream closed before a response completed")
        })
        .await
        .unwrap_or(Err("Live response timed out"));
        let _ = handle.close().await;
        result
    }

    #[tokio::test]
    async fn manual_ws_smoke_harness_with_fake_server() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut ws = accept_async(socket).await.unwrap();
            let setup = ws.next().await.unwrap().unwrap();
            let setup: Value = serde_json::from_str(setup.to_text().unwrap()).unwrap();
            assert_eq!(
                setup["setup"]["realtimeInputConfig"]["automaticActivityDetection"]["disabled"],
                true
            );
            ws.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            for expected in ["activityStart", "audio", "text", "activityEnd"] {
                let frame = ws.next().await.unwrap().unwrap();
                let value: Value = serde_json::from_str(frame.to_text().unwrap()).unwrap();
                assert!(value["realtimeInput"].get(expected).is_some());
            }
            ws.send(Message::Text(
                r#"{"serverContent":{"outputTranscription":{"text":"hello"},"turnComplete":true}}"#
                    .into(),
            ))
            .await
            .unwrap();
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            ..Default::default()
        });
        assert!(
            manual_ws_smoke(cfg, "fake-key".to_owned(), "gemini-4-live".to_owned())
                .await
                .is_ok()
        );
        server.await.unwrap();
    }

    #[tokio::test]
    #[ignore = "optional network test: set GEMINI_API_KEY and GEMINI_LIVE_MODEL"]
    async fn live_manual_ws_smoke_optional() {
        let key = std::env::var("GEMINI_API_KEY").unwrap_or_default();
        let model = std::env::var("GEMINI_LIVE_MODEL").unwrap_or_default();
        assert!(
            !key.trim().is_empty() && !model.trim().is_empty(),
            "Live smoke requires credentials and a model"
        );
        assert!(
            manual_ws_smoke(Arc::new(RuntimeConfig::default()), key, model)
                .await
                .is_ok(),
            "Live manual WebSocket smoke failed"
        );
    }

    // A real interruption test must observe model audio before issuing begin and
    // then observe Interrupted followed by TurnComplete. An early TurnComplete
    // is inconclusive, never a pass. No remote content is printed.
    async fn manual_interrupt_smoke(
        cfg: Arc<RuntimeConfig>,
        key: String,
        model: String,
    ) -> Result<(), &'static str> {
        let auth = FfiAuthContext {
            api_key: Some(key),
            drive_access_token: None,
        };
        let live = FfiLiveConfig {
            model,
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: true,
        };
        let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel();
        let handle = connect(cfg, &auth, live, move |event| {
            let _ = tx.send(event);
        })
        .await
        .map_err(|_| "Live setup failed")?;
        let result = tokio::time::timeout(Duration::from_secs(60), async {
            handle.begin_activity().await.map_err(|_| "start failed")?;
            handle
                .send_text("Explain the water cycle in detail, with many examples.".to_owned())
                .await
                .map_err(|_| "text enqueue failed")?;
            handle.end_activity().await.map_err(|_| "end failed")?;
            loop {
                match rx.recv().await {
                    Some(FfiLiveEvent::AudioChunk { .. }) => break,
                    Some(FfiLiveEvent::TurnComplete) => {
                        return Err("response finished before interruption")
                    }
                    Some(FfiLiveEvent::Failed { .. }) | None => {
                        return Err("stream failed before audio")
                    }
                    _ => {}
                }
            }
            handle
                .begin_activity()
                .await
                .map_err(|_| "interrupt start failed")?;
            handle
                .send_text("Please stop and say hello.".to_owned())
                .await
                .map_err(|_| "interrupt text enqueue failed")?;
            handle
                .end_activity()
                .await
                .map_err(|_| "interrupt end failed")?;
            let mut interrupted = false;
            while let Some(event) = rx.recv().await {
                match event {
                    FfiLiveEvent::Interrupted => interrupted = true,
                    FfiLiveEvent::TurnComplete if interrupted => return Ok(()),
                    FfiLiveEvent::TurnComplete => {
                        return Err("response ended before interruption was observed")
                    }
                    FfiLiveEvent::Failed { .. } => return Err("server reported failure"),
                    _ => {}
                }
            }
            Err("stream ended before interruption completed")
        })
        .await
        .unwrap_or(Err("interruption smoke timed out"));
        let _ = handle.close().await;
        result
    }

    #[tokio::test]
    async fn manual_interrupt_smoke_harness_with_fake_server() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut ws = accept_async(socket).await.unwrap();
            let _ = ws.next().await.unwrap().unwrap();
            ws.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            for expected in ["activityStart", "text", "activityEnd"] {
                let frame = ws.next().await.unwrap().unwrap();
                let value: Value = serde_json::from_str(frame.to_text().unwrap()).unwrap();
                assert!(value["realtimeInput"].get(expected).is_some());
            }
            ws.send(Message::Text(r#"{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm","data":"AQID"}}]}}}"#.into())).await.unwrap();
            for expected in ["activityStart", "text", "activityEnd"] {
                let frame = ws.next().await.unwrap().unwrap();
                let value: Value = serde_json::from_str(frame.to_text().unwrap()).unwrap();
                assert!(value["realtimeInput"].get(expected).is_some());
            }
            ws.send(Message::Text(
                r#"{"serverContent":{"interrupted":true,"turnComplete":true}}"#.into(),
            ))
            .await
            .unwrap();
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            ..Default::default()
        });
        assert!(
            manual_interrupt_smoke(cfg, "fake-key".to_owned(), "gemini-4-live".to_owned())
                .await
                .is_ok()
        );
        server.await.unwrap();
    }

    #[tokio::test]
    async fn manual_interrupt_smoke_does_not_pass_when_response_finishes_early() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut ws = accept_async(socket).await.unwrap();
            let _ = ws.next().await.unwrap().unwrap();
            ws.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            for _ in 0..3 {
                let _ = ws.next().await.unwrap().unwrap();
            }
            ws.send(Message::Text(
                r#"{"serverContent":{"turnComplete":true}}"#.into(),
            ))
            .await
            .unwrap();
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            ..Default::default()
        });
        assert!(
            manual_interrupt_smoke(cfg, "fake-key".to_owned(), "gemini-4-live".to_owned())
                .await
                .is_err()
        );
        server.await.unwrap();
    }

    #[tokio::test]
    async fn manual_interrupt_smoke_requires_interrupted_event() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut ws = accept_async(socket).await.unwrap();
            let _ = ws.next().await.unwrap().unwrap();
            ws.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            for _ in 0..3 {
                let _ = ws.next().await.unwrap().unwrap();
            }
            ws.send(Message::Text(r#"{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm","data":"AQID"}}]}}}"#.into())).await.unwrap();
            for _ in 0..3 {
                let _ = ws.next().await.unwrap().unwrap();
            }
            ws.send(Message::Text(
                r#"{"serverContent":{"turnComplete":true}}"#.into(),
            ))
            .await
            .unwrap();
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            ..Default::default()
        });
        assert!(
            manual_interrupt_smoke(cfg, "fake-key".to_owned(), "gemini-4-live".to_owned())
                .await
                .is_err()
        );
        server.await.unwrap();
    }

    #[tokio::test]
    #[ignore = "optional network test: requires GEMINI_API_KEY and GEMINI_LIVE_MODEL"]
    async fn live_manual_interrupt_smoke_optional() {
        let key = std::env::var("GEMINI_API_KEY").unwrap_or_default();
        let model = std::env::var("GEMINI_LIVE_MODEL").unwrap_or_default();
        assert!(
            !key.trim().is_empty() && !model.trim().is_empty(),
            "Live interruption smoke requires credentials and a model"
        );
        assert!(
            manual_interrupt_smoke(Arc::new(RuntimeConfig::default()), key, model)
                .await
                .is_ok(),
            "Live interruption was not confirmed"
        );
    }

    // Test-only forced reconnect: require a server-issued handle and check a
    // fixed, non-sensitive memory phrase after reconnect. It does not print
    // server output, model IDs, credentials, or session handles.
    async fn manual_resumption_smoke(
        cfg: Arc<RuntimeConfig>,
        key: String,
        model: String,
        handle_wait: Duration,
    ) -> Result<(), &'static str> {
        let auth = FfiAuthContext {
            api_key: Some(key),
            drive_access_token: None,
        };
        let live = FfiLiveConfig {
            model,
            voice_name: "Puck".to_owned(),
            response_audio: true,
            system_instruction: None,
            affective_dialog: false,
            proactive_audio: false,
            with_video: false,
            manual_activity_detection: true,
        };
        let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel();
        let handle = connect(cfg, &auth, live, move |event| {
            let _ = tx.send(event);
        })
        .await
        .map_err(|_| "Live setup failed")?;
        let result = tokio::time::timeout(Duration::from_secs(90), async {
            handle
                .begin_activity()
                .await
                .map_err(|_| "first start failed")?;
            handle
                .send_text("Remember these two words: violet mango. Say OK.".to_owned())
                .await
                .map_err(|_| "first text failed")?;
            handle
                .end_activity()
                .await
                .map_err(|_| "first end failed")?;
            loop {
                match rx.recv().await {
                    Some(FfiLiveEvent::TurnComplete) => break,
                    Some(FfiLiveEvent::Failed { .. }) | None => return Err("first turn failed"),
                    _ => {}
                }
            }
            handle
                .begin_activity()
                .await
                .map_err(|_| "second start failed")?;
            handle
                .send_audio(vec![0; 3200])
                .await
                .map_err(|_| "first audio failed")?;
            let reconnect = tokio::time::timeout(handle_wait, async {
                loop {
                    if handle.test_reconnect_if_resumable().await {
                        break;
                    }
                    if handle.cancel.is_cancelled() {
                        return false;
                    }
                    tokio::time::sleep(Duration::from_millis(100)).await;
                }
                true
            })
            .await
            .unwrap_or(false);
            if !reconnect {
                return Err("resume handle unavailable");
            }
            // These commands are queued while reconnect is being established.
            handle
                .send_audio(vec![0; 3200])
                .await
                .map_err(|_| "resumed audio failed")?;
            handle
                .send_text("What were the two words? Say them in order.".to_owned())
                .await
                .map_err(|_| "resumed text failed")?;
            handle
                .end_activity()
                .await
                .map_err(|_| "resumed end failed")?;
            let mut transcript = String::new();
            while let Some(event) = rx.recv().await {
                match event {
                    FfiLiveEvent::Transcript {
                        text,
                        from_user: false,
                    } => transcript.push_str(&text),
                    FfiLiveEvent::TurnComplete => {
                        let lower = transcript.to_lowercase();
                        return match (lower.find("violet"), lower.find("mango")) {
                            (Some(a), Some(b)) if a < b => Ok(()),
                            _ => Err("resumed context was not confirmed"),
                        };
                    }
                    FfiLiveEvent::Failed { .. } => return Err("resumed turn failed"),
                    _ => {}
                }
            }
            Err("resumed stream ended")
        })
        .await
        .unwrap_or(Err("resumption smoke timed out"));
        let _ = handle.close().await;
        result
    }

    #[tokio::test]
    async fn manual_resumption_smoke_harness_with_fake_server() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut first = accept_async(socket).await.unwrap();
            let _ = first.next().await.unwrap().unwrap();
            first
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            first
                .send(Message::Text(
                    r#"{"sessionResumptionUpdate":{"resumable":true,"newHandle":"fake-resume"}}"#
                        .into(),
                ))
                .await
                .unwrap();
            for expected in ["activityStart", "text", "activityEnd"] {
                let frame = first.next().await.unwrap().unwrap();
                let value: Value = serde_json::from_str(frame.to_text().unwrap()).unwrap();
                assert!(value["realtimeInput"].get(expected).is_some());
            }
            first.send(Message::Text(r#"{"serverContent":{"outputTranscription":{"text":"OK"},"turnComplete":true}}"#.into())).await.unwrap();
            for expected in ["activityStart", "audio"] {
                let frame = first.next().await.unwrap().unwrap();
                let value: Value = serde_json::from_str(frame.to_text().unwrap()).unwrap();
                assert!(value["realtimeInput"].get(expected).is_some());
            }
            let _ = first.next().await;
            let (socket, _) = listener.accept().await.unwrap();
            let mut second = accept_async(socket).await.unwrap();
            let setup = second.next().await.unwrap().unwrap();
            let value: Value = serde_json::from_str(setup.to_text().unwrap()).unwrap();
            assert_eq!(value["setup"]["sessionResumption"]["handle"], "fake-resume");
            second
                .send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            for expected in ["activityStart", "audio", "text", "activityEnd"] {
                let frame = second.next().await.unwrap().unwrap();
                let value: Value = serde_json::from_str(frame.to_text().unwrap()).unwrap();
                assert!(value["realtimeInput"].get(expected).is_some());
            }
            second.send(Message::Text(r#"{"serverContent":{"outputTranscription":{"text":"violet mango"},"turnComplete":true}}"#.into())).await.unwrap();
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            retry_base_delay: Duration::from_millis(5),
            ..Default::default()
        });
        assert!(manual_resumption_smoke(
            cfg,
            "fake-key".to_owned(),
            "gemini-4-live".to_owned(),
            Duration::from_secs(3)
        )
        .await
        .is_ok());
        server.await.unwrap();
    }

    #[tokio::test]
    async fn manual_resumption_smoke_requires_resume_handle() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let (socket, _) = listener.accept().await.unwrap();
            let mut ws = accept_async(socket).await.unwrap();
            let _ = ws.next().await.unwrap().unwrap();
            ws.send(Message::Text(r#"{"setupComplete":{}}"#.into()))
                .await
                .unwrap();
            for _ in 0..3 {
                let _ = ws.next().await.unwrap().unwrap();
            }
            ws.send(Message::Text(
                r#"{"serverContent":{"outputTranscription":{"text":"OK"},"turnComplete":true}}"#
                    .into(),
            ))
            .await
            .unwrap();
            for _ in 0..2 {
                let _ = ws.next().await.unwrap().unwrap();
            }
            let _ = ws.next().await;
            assert!(
                tokio::time::timeout(Duration::from_millis(300), listener.accept())
                    .await
                    .is_err()
            );
        });
        let cfg = Arc::new(RuntimeConfig {
            gemini_ws_base_url: format!("ws://{addr}"),
            ..Default::default()
        });
        assert!(manual_resumption_smoke(
            cfg,
            "fake-key".to_owned(),
            "gemini-4-live".to_owned(),
            Duration::from_millis(200)
        )
        .await
        .is_err());
        server.await.unwrap();
    }

    #[tokio::test]
    #[ignore = "optional network test: requires GEMINI_API_KEY and GEMINI_LIVE_MODEL"]
    async fn live_manual_resumption_smoke_optional() {
        let key = std::env::var("GEMINI_API_KEY").unwrap_or_default();
        let model = std::env::var("GEMINI_LIVE_MODEL").unwrap_or_default();
        assert!(
            !key.trim().is_empty() && !model.trim().is_empty(),
            "Live resumption smoke requires credentials and a model"
        );
        assert!(
            manual_resumption_smoke(
                Arc::new(RuntimeConfig::default()),
                key,
                model,
                Duration::from_secs(30)
            )
            .await
            .is_ok(),
            "Live resumption was not confirmed"
        );
    }
}
