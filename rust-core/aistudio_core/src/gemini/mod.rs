#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

pub mod files;
pub mod interactions;
pub mod live;
pub mod media;
pub mod wire;

use std::collections::HashSet;
use std::sync::Arc;

use serde_json::Value;

use crate::error::{CoreError, CoreResult};
use crate::runtime::{read_response_text, with_retry, RuntimeConfig};
use crate::sse::SseParser;
use crate::types::{
    CancelToken, FfiAuthContext, FfiGenerateRequest, FfiGenerateResult, FfiModelInfo,
    FfiStreamEvent, FfiTokenCount,
};

pub const API_KEY_HEADER: &str = "x-goog-api-key";

#[derive(Debug, Clone)]
pub struct GeminiClient {
    pub(crate) http: reqwest::Client,
    pub(crate) cfg: Arc<RuntimeConfig>,
}

impl GeminiClient {
    pub fn new(http: reqwest::Client, cfg: Arc<RuntimeConfig>) -> Self {
        Self { http, cfg }
    }

    pub(crate) fn require_api_key(auth: &FfiAuthContext) -> CoreResult<&str> {
        let key = auth
            .api_key
            .as_deref()
            .map(str::trim)
            .filter(|k| !k.is_empty())
            .ok_or_else(|| CoreError::Unauthorized {
                detail: "missing Gemini API key".to_owned(),
            })?;
        if !crate::error::is_valid_token_header(key) {
            return Err(CoreError::Unauthorized {
                detail: "invalid Gemini API key".to_owned(),
            });
        }
        Ok(key)
    }

    pub async fn generate(
        &self,
        auth: &FfiAuthContext,
        req: &FfiGenerateRequest,
    ) -> CoreResult<FfiGenerateResult> {
        if req.use_interactions_api {
            return interactions::generate(self, auth, req).await;
        }
        let api_key = Self::require_api_key(auth)?;
        let model_path = wire::require_model_path(&req.model)?;
        let url = format!(
            "{}/v1beta/{model_path}:generateContent",
            self.cfg.gemini_base_url
        );
        let body = wire::build_generate_content_body(req)?;

        let json_val: Value = self.post_json_once(&url, api_key, &body).await?;
        if let Some(err_val) = json_val.get("error").filter(|v| !v.is_null()) {
            return Err(CoreError::from_api_error_value(
                err_val,
                "Gemini generate error",
            ));
        }
        wire::parse_generate_response(&json_val)
    }

    pub async fn stream_generate<F>(
        &self,
        auth: &FfiAuthContext,
        req: &FfiGenerateRequest,
        cancel: &Arc<CancelToken>,
        mut on_event: F,
    ) -> CoreResult<()>
    where
        F: FnMut(FfiStreamEvent),
    {
        if req.use_interactions_api {
            return interactions::stream_generate(self, auth, req, cancel, on_event).await;
        }
        let api_key = Self::require_api_key(auth)?;
        let model_path = wire::require_model_path(&req.model)?;
        let url = format!(
            "{}/v1beta/{model_path}:streamGenerateContent",
            self.cfg.gemini_base_url
        );
        let body = wire::build_generate_content_body(req)?;

        let mut resp = self.open_sse_stream(&url, api_key, &body, cancel).await?;

        let mut parser = SseParser::new();
        let mut seen_citations = HashSet::new();
        let mut partial_text = String::new();
        let mut finished = false;
        let mut saw_done = false;

        let chunk_timeout = self
            .cfg
            .request_timeout
            .saturating_mul(2)
            .max(std::time::Duration::from_secs(1));

        loop {
            let next = tokio::select! {
                biased;
                () = cancel.cancelled() => {
                    return Err(CoreError::Cancelled { partial_text });
                }
                chunk = tokio::time::timeout(chunk_timeout, resp.chunk()) => chunk,
            };

            let bytes = match next {
                Ok(Ok(Some(b))) => b,
                Ok(Ok(None)) => break,
                Ok(Err(_)) | Err(_) if finished => break,
                Err(_) => return Err(CoreError::Timeout),
                Ok(Err(e)) => return Err(CoreError::from_reqwest(e)),
            };

            for sse in parser.push(&bytes)? {
                if cancel.is_cancelled() {
                    return Err(CoreError::Cancelled { partial_text });
                }
                let data = sse.data.trim();
                if data.is_empty() {
                    continue;
                }
                if data == "[DONE]" {
                    saw_done = true;
                    continue;
                }
                let val: Value = serde_json::from_str(data).map_err(|e| CoreError::Parse {
                    detail: format!("invalid JSON in Gemini SSE chunk: {e}"),
                })?;
                if let Some(err_val) = val.get("error").filter(|v| !v.is_null()) {
                    let err = CoreError::from_api_error_value(err_val, "Gemini stream error");
                    return Err(err.with_partial_text(partial_text));
                }
                for ev in wire::parse_stream_chunk(&val, &mut seen_citations) {
                    if cancel.is_cancelled() {
                        return Err(CoreError::Cancelled { partial_text });
                    }
                    if let FfiStreamEvent::TextDelta { ref text } = ev {
                        partial_text.push_str(text);
                    }
                    if matches!(ev, FfiStreamEvent::Finished { .. }) {
                        if finished {
                            continue;
                        }
                        finished = true;
                    }
                    on_event(ev);
                }
            }
        }
        let truncated_frame = parser.has_incomplete_frame();
        let _ = parser.finish()?;
        if !finished && truncated_frame {
            return Err(CoreError::Network {
                detail: "Gemini SSE stream ended with an incomplete event".to_owned(),
            });
        }
        if !finished {
            let reason = if saw_done { "STOP" } else { "INCOMPLETE" };
            on_event(FfiStreamEvent::Finished {
                reason: reason.to_owned(),
            });
        }
        Ok(())
    }

    pub async fn count_tokens(
        &self,
        auth: &FfiAuthContext,
        req: &FfiGenerateRequest,
    ) -> CoreResult<FfiTokenCount> {
        let api_key = Self::require_api_key(auth)?;
        let model_path = wire::require_model_path(&req.model)?;
        let url = format!(
            "{}/v1beta/{model_path}:countTokens",
            self.cfg.gemini_base_url
        );
        let body = wire::build_count_tokens_body(req)?;
        let val = self.post_json_with_retry(&url, api_key, &body).await?;
        if let Some(err_val) = val.get("error").filter(|v| !v.is_null()) {
            return Err(CoreError::from_api_error_value(
                err_val,
                "Gemini countTokens error",
            ));
        }
        let total = val
            .get("totalTokens")
            .and_then(Value::as_i64)
            .and_then(|n| i32::try_from(n.max(0)).ok())
            .ok_or_else(|| CoreError::Parse {
                detail: "missing totalTokens in countTokens response".to_owned(),
            })?;
        Ok(FfiTokenCount {
            total_tokens: total,
        })
    }

    pub async fn list_models(&self, auth: &FfiAuthContext) -> CoreResult<Vec<FfiModelInfo>> {
        let api_key = Self::require_api_key(auth)?;
        let url = format!("{}/v1beta/models", self.cfg.gemini_base_url);
        const MAX_MODEL_PAGES: usize = 50;
        let mut all = Vec::new();
        let mut page_token: Option<String> = None;
        let mut seen_tokens: HashSet<String> = HashSet::new();

        for _ in 0..MAX_MODEL_PAGES {
            let token_ref = page_token.clone();
            let page: wire::ListModelsResponse = with_retry(&self.cfg, || async {
                let mut rb = self
                    .http
                    .get(&url)
                    .header(API_KEY_HEADER, api_key)
                    .timeout(self.cfg.request_timeout)
                    .query(&[("pageSize", "100")]);
                if let Some(ref pt) = token_ref {
                    rb = rb.query(&[("pageToken", pt.as_str())]);
                }
                let resp = rb.send().await.map_err(CoreError::from_reqwest)?;
                let text = read_response_text(resp).await?;
                serde_json::from_str(&text).map_err(|e| CoreError::Parse {
                    detail: format!("failed to parse models.list response: {e}"),
                })
            })
            .await?;

            all.extend(
                page.models
                    .into_iter()
                    .map(wire::classify_model)
                    .filter(|m| !m.id.is_empty()),
            );
            match page.next_page_token.filter(|s| !s.is_empty()) {
                None => return Ok(all),
                Some(next) => {
                    if !seen_tokens.insert(next.clone()) {
                        return Err(CoreError::Parse {
                            detail: "models.list pagination token repeated".to_owned(),
                        });
                    }
                    page_token = Some(next);
                }
            }
        }
        Err(CoreError::Parse {
            detail: "models.list exceeded pagination limit".to_owned(),
        })
    }

    pub(crate) async fn post_json_with_retry(
        &self,
        url: &str,
        api_key: &str,
        body: &Value,
    ) -> CoreResult<Value> {
        self.post_json(url, api_key, body, true).await
    }

    /// Do not replay requests that can create a persistent or billable operation.
    pub(crate) async fn post_json_once(
        &self,
        url: &str,
        api_key: &str,
        body: &Value,
    ) -> CoreResult<Value> {
        self.post_json(url, api_key, body, false).await
    }

    async fn post_json(
        &self,
        url: &str,
        api_key: &str,
        body: &Value,
        retry: bool,
    ) -> CoreResult<Value> {
        let mut cfg = (*self.cfg).clone();
        if !retry {
            cfg.max_retries = 0;
        }
        with_retry(&cfg, || async {
            let resp = self
                .http
                .post(url)
                .header(API_KEY_HEADER, api_key)
                .timeout(self.cfg.request_timeout)
                .json(body)
                .send()
                .await
                .map_err(CoreError::from_reqwest)?;
            let text = read_response_text(resp).await?;
            serde_json::from_str(&text).map_err(|e| CoreError::Parse {
                detail: format!("failed to parse Gemini JSON response: {e}"),
            })
        })
        .await
    }

    pub(crate) async fn get_json_with_retry(&self, url: &str, api_key: &str) -> CoreResult<Value> {
        with_retry(&self.cfg, || async {
            let resp = self
                .http
                .get(url)
                .header(API_KEY_HEADER, api_key)
                .timeout(self.cfg.request_timeout)
                .send()
                .await
                .map_err(CoreError::from_reqwest)?;
            let text = read_response_text(resp).await?;
            serde_json::from_str(&text).map_err(|e| CoreError::Parse {
                detail: format!("failed to parse Gemini JSON response: {e}"),
            })
        })
        .await
    }

    /// Never replay an initial generation POST: the server may already have started work.
    pub(crate) async fn open_sse_stream(
        &self,
        url: &str,
        api_key: &str,
        body: &Value,
        cancel: &Arc<CancelToken>,
    ) -> CoreResult<reqwest::Response> {
        tokio::select! {
            biased;
            () = cancel.cancelled() => Err(CoreError::Cancelled { partial_text: String::new() }),
            res = async {
                let send_fut = self
                    .http
                    .post(url)
                    .header(API_KEY_HEADER, api_key)
                    .header(reqwest::header::ACCEPT, "text/event-stream")
                    .query(&[("alt", "sse")])
                    .json(body)
                    .send();
                let resp = tokio::time::timeout(self.cfg.request_timeout, send_fut)
                    .await
                    .map_err(|_| CoreError::Timeout)?
                    .map_err(CoreError::from_reqwest)?;
                let status = resp.status();
                if !status.is_success() {
                    let headers = resp.headers().clone();
                    let text = tokio::time::timeout(self.cfg.request_timeout, resp.text())
                        .await
                        .ok()
                        .and_then(Result::ok)
                        .unwrap_or_default();
                    return Err(CoreError::from_http(status, &headers, &text));
                }
                Ok(resp)
            } => res,
        }
    }
}

pub(crate) async fn sleep_or_cancel(
    duration: std::time::Duration,
    cancel: &Arc<CancelToken>,
) -> CoreResult<()> {
    tokio::select! {
        biased;
        () = cancel.cancelled() => Err(CoreError::Cancelled { partial_text: String::new() }),
        () = tokio::time::sleep(duration) => Ok(()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::runtime::build_http_client;
    use crate::types::{FfiContent, FfiPart};
    use serde_json::json;
    use std::time::Duration;
    use wiremock::matchers::{header, method, path, query_param};
    use wiremock::{Mock, MockServer, ResponseTemplate};

    pub(crate) fn mock_gemini(uri: &str) -> GeminiClient {
        let cfg = Arc::new(RuntimeConfig {
            gemini_base_url: uri.to_owned(),
            retry_base_delay: Duration::from_millis(1),
            retry_max_delay: Duration::from_millis(10),
            poll_initial_delay: Duration::from_millis(1),
            poll_max_delay: Duration::from_millis(10),
            poll_timeout: Duration::from_secs(5),
            upload_chunk_bytes: 16,
            max_retries: 2,
            ..Default::default()
        });
        let http = build_http_client(&cfg).unwrap();
        GeminiClient::new(http, cfg)
    }

    pub(crate) fn auth() -> FfiAuthContext {
        FfiAuthContext {
            api_key: Some("test-api-key".to_owned()),
            drive_access_token: None,
        }
    }

    #[tokio::test]
    async fn interaction_creation_is_not_replayed_for_json_or_stream_errors() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        Mock::given(method("POST"))
            .and(path("/v1beta/interactions"))
            .respond_with(ResponseTemplate::new(503))
            .expect(2)
            .mount(&server)
            .await;
        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            use_interactions_api: true,
            ..Default::default()
        };
        assert!(client.generate(&auth(), &req).await.is_err());
        assert!(client
            .stream_generate(&auth(), &req, &CancelToken::new(), |_| {})
            .await
            .is_err());
        assert_eq!(server.received_requests().await.unwrap().len(), 2);
    }

    #[tokio::test]
    async fn media_creation_is_not_replayed_after_server_error() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        Mock::given(method("POST"))
            .and(path("/v1beta/models/imagen-3:predict"))
            .respond_with(ResponseTemplate::new(503))
            .expect(1)
            .mount(&server)
            .await;
        let req = crate::types::FfiMediaRequest::Image {
            model: "imagen-3".to_owned(),
            prompt: "test".to_owned(),
            aspect_ratio: "1:1".to_owned(),
            count: 1,
        };
        assert!(
            media::generate_media(&client, &auth(), &req, &CancelToken::new(), |_| {})
                .await
                .is_err()
        );
        assert_eq!(server.received_requests().await.unwrap().len(), 1);
    }

    #[tokio::test]
    async fn generation_is_not_replayed_for_json_or_stream_errors() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        for endpoint in ["generateContent", "streamGenerateContent"] {
            Mock::given(method("POST"))
                .and(path(format!("/v1beta/models/gemini-3.8-flash:{endpoint}")))
                .and(header("x-goog-api-key", "test-api-key"))
                .respond_with(ResponseTemplate::new(503))
                .expect(1)
                .mount(&server)
                .await;
        }
        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            ..Default::default()
        };
        assert!(client.generate(&auth(), &req).await.is_err());
        assert!(client
            .stream_generate(&auth(), &req, &CancelToken::new(), |_| {})
            .await
            .is_err());
        assert_eq!(server.received_requests().await.unwrap().len(), 2);
    }

    #[tokio::test]
    async fn generate_returns_result_with_citations() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());

        Mock::given(method("POST"))
            .and(path("/v1beta/models/gemini-3.8-flash:generateContent"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "candidates": [{
                    "content": {
                        "role": "model",
                        "parts": [
                            {"text": "thinking...", "thought": true},
                            {"text": "Halo!", "thoughtSignature": "sig-1"}
                        ]
                    },
                    "groundingMetadata": {
                        "groundingChunks": [
                            {"web": {"title": "Doc", "uri": "https://a.example"}},
                            {"maps": {"title": "Place", "uri": "https://maps.example"}}
                        ]
                    },
                    "urlContextMetadata": {
                        "urlMetadata": [{"retrievedUrl": "https://u.example"}]
                    }
                }],
                "usageMetadata": {
                    "promptTokenCount": 5,
                    "candidatesTokenCount": 10,
                    "thoughtsTokenCount": 3,
                    "totalTokenCount": 18
                }
            })))
            .mount(&server)
            .await;

        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            contents: vec![FfiContent {
                role: "user".to_owned(),
                parts: vec![FfiPart::Text {
                    text: "hi".to_owned(),
                    is_thought: false,
                    thought_signature: None,
                }],
            }],
            ..Default::default()
        };

        let res = client.generate(&auth(), &req).await.unwrap();
        assert_eq!(res.contents[0].parts.len(), 2);
        assert_eq!(res.citations.len(), 3);
        assert_eq!(res.usage.unwrap().thought_tokens, 3);
    }

    #[tokio::test]
    async fn stream_generate_preserves_partial_text_on_cancellation() {
        use tokio::io::AsyncWriteExt;
        use tokio::net::TcpListener;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let (mut sock, _) = listener.accept().await.unwrap();
            let mut buf = [0u8; 4096];
            let _ = tokio::io::AsyncReadExt::read(&mut sock, &mut buf).await;
            let chunk1 = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n";
            let _ = sock.write_all(chunk1.as_bytes()).await;
            let sse1 =
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Halo \"}]}}]}\n\n";
            let frame1 = format!("{:x}\r\n{}\r\n", sse1.len(), sse1);
            let _ = sock.write_all(frame1.as_bytes()).await;
            let sse2 =
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"dunia 🌍\"}]}}]}\n\n";
            let frame2 = format!("{:x}\r\n{}\r\n", sse2.len(), sse2);
            let _ = sock.write_all(frame2.as_bytes()).await;
            let _ = sock.flush().await;
            tokio::time::sleep(Duration::from_secs(10)).await;
        });

        let client = mock_gemini(&format!("http://{addr}"));
        let cancel = CancelToken::new();
        let cancel_clone = Arc::clone(&cancel);
        let mut received = 0usize;

        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            ..Default::default()
        };
        let err = client
            .stream_generate(&auth(), &req, &cancel, |ev| {
                if matches!(ev, FfiStreamEvent::TextDelta { .. }) {
                    received += 1;
                    if received == 2 {
                        cancel_clone.cancel();
                    }
                }
            })
            .await
            .unwrap_err();

        assert_eq!(
            err,
            CoreError::Cancelled {
                partial_text: "Halo dunia 🌍".to_owned()
            }
        );
    }

    #[tokio::test]
    async fn count_tokens_and_paginated_list_models() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());

        Mock::given(method("POST"))
            .and(path("/v1beta/models/gemini-3.8-flash:countTokens"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({"totalTokens": 42})))
            .mount(&server)
            .await;
        let tc = client
            .count_tokens(
                &auth(),
                &FfiGenerateRequest {
                    model: "gemini-3.8-flash".to_owned(),
                    ..Default::default()
                },
            )
            .await
            .unwrap();
        assert_eq!(tc.total_tokens, 42);

        Mock::given(method("GET"))
            .and(path("/v1beta/models"))
            .and(query_param("pageSize", "100"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "models": [{"name": "models/gemini-4-argon", "displayName": "Argon"}],
                "nextPageToken": "p2"
            })))
            .up_to_n_times(1)
            .mount(&server)
            .await;
        Mock::given(method("GET"))
            .and(path("/v1beta/models"))
            .and(query_param("pageToken", "p2"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "models": [{"name": "models/lyria-3.5", "displayName": "Lyria 3.5"}]
            })))
            .mount(&server)
            .await;

        let models = client.list_models(&auth()).await.unwrap();
        assert_eq!(models.len(), 2);
        assert_eq!(models[0].id, "gemini-4-argon");
        assert_eq!(models[1].id, "lyria-3.5");
    }

    #[tokio::test]
    async fn stream_generate_surfaces_mid_stream_error_and_list_rejects_repeat_token() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let sse = "data: {\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\",\"message\":\"limit\"}}\n\n";
        Mock::given(method("POST"))
            .and(path(
                "/v1beta/models/gemini-3.8-flash:streamGenerateContent",
            ))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .mount(&server)
            .await;
        let err = client
            .stream_generate(
                &auth(),
                &FfiGenerateRequest {
                    model: "gemini-3.8-flash".to_owned(),
                    ..Default::default()
                },
                &CancelToken::new(),
                |_| {},
            )
            .await
            .unwrap_err();
        assert!(matches!(err, CoreError::RateLimited { .. }));

        Mock::given(method("GET"))
            .and(path("/v1beta/models"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "models": [
                    {"name": ""},
                    {"name": "models/gemini-3.8-flash"}
                ],
                "nextPageToken": "loop"
            })))
            .mount(&server)
            .await;
        let err = client.list_models(&auth()).await.unwrap_err();
        assert!(matches!(err, CoreError::Parse { .. }));
        assert!(!err.to_string().contains("loop"));
        assert_eq!(server.received_requests().await.unwrap().len(), 3);
    }

    #[tokio::test]
    async fn list_models_requires_final_page_within_limit() {
        use std::sync::atomic::{AtomicUsize, Ordering};

        for complete_on_last_page in [false, true] {
            let server = MockServer::start().await;
            let client = mock_gemini(&server.uri());
            let requests = Arc::new(AtomicUsize::new(0));
            let seen = Arc::clone(&requests);
            Mock::given(method("GET"))
                .and(path("/v1beta/models"))
                .respond_with(move |_: &wiremock::Request| {
                    let page = seen.fetch_add(1, Ordering::SeqCst) + 1;
                    let mut body = json!({"models": [{"name": format!("models/m{page}")}]});
                    if !complete_on_last_page || page < 50 {
                        body["nextPageToken"] = json!(format!("token-{page}"));
                    }
                    ResponseTemplate::new(200).set_body_json(body)
                })
                .mount(&server)
                .await;
            let result = client.list_models(&auth()).await;
            assert_eq!(requests.load(Ordering::SeqCst), 50);
            if complete_on_last_page {
                assert_eq!(result.unwrap().len(), 50);
            } else {
                let err = result.unwrap_err();
                assert!(matches!(err, CoreError::Parse { .. }));
                assert!(!err.to_string().contains("token-"));
            }
        }
    }

    #[tokio::test]
    async fn stream_generate_ignores_null_error_field() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let sse = concat!(
            "data: {\"error\":null,\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ok\"}]}}]}\n\n",
            "data: {\"candidates\":[{\"finishReason\":\"STOP\"}]}\n\n",
        );
        Mock::given(method("POST"))
            .and(path(
                "/v1beta/models/gemini-3.8-flash:streamGenerateContent",
            ))
            .and(query_param("alt", "sse"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .mount(&server)
            .await;

        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            ..Default::default()
        };
        let mut events = Vec::new();
        client
            .stream_generate(&auth(), &req, &CancelToken::new(), |ev| events.push(ev))
            .await
            .unwrap();
        let has_ok = events
            .iter()
            .any(|e| matches!(e, FfiStreamEvent::TextDelta { text } if text == "ok"));
        let has_stop = events
            .iter()
            .any(|e| matches!(e, FfiStreamEvent::Finished { reason } if reason == "STOP"));
        assert!(has_ok);
        assert!(has_stop);
    }

    #[tokio::test]
    async fn stream_cancelled_error_preserves_partial_text_and_rejects_bad_key() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let sse = concat!(
            "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hello \"}]}}]}\n\n",
            "data: {\"error\":{\"code\":1,\"status\":\"CANCELLED\",\"message\":\"stop\"}}\n\n",
        );
        Mock::given(method("POST"))
            .and(path(
                "/v1beta/models/gemini-3.8-flash:streamGenerateContent",
            ))
            .and(query_param("alt", "sse"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("content-type", "text/event-stream")
                    .set_body_string(sse),
            )
            .mount(&server)
            .await;

        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            ..Default::default()
        };
        let err = client
            .stream_generate(&auth(), &req, &CancelToken::new(), |_| {})
            .await
            .unwrap_err();
        assert!(matches!(
            err,
            CoreError::Cancelled { partial_text } if partial_text == "hello "
        ));

        Mock::given(method("POST"))
            .and(path("/v1beta/models/gemini-3.8-flash:generateContent"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "error": {"code": 400, "status": "INVALID_ARGUMENT", "message": "bad req"}
            })))
            .mount(&server)
            .await;
        let unary_err = client.generate(&auth(), &req).await.unwrap_err();
        assert!(matches!(unary_err, CoreError::BadRequest { .. }));

        let bad_auth = FfiAuthContext {
            api_key: Some("test-secret-key\r\nX-Injected: 1".to_owned()),
            drive_access_token: None,
        };
        let key_err = client.generate(&bad_auth, &req).await.unwrap_err();
        assert!(matches!(
            &key_err,
            CoreError::Unauthorized { detail } if !detail.contains("test-secret-key")
        ));
    }

    #[tokio::test]
    async fn stream_generate_ignores_trailing_eof_after_finished() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let (mut sock, _) = listener.accept().await.unwrap();
            let mut req_buf = Vec::new();
            let mut tmp = [0u8; 4096];
            while !req_buf.windows(4).any(|w| w == b"\r\n\r\n") {
                let n = sock.read(&mut tmp).await.unwrap();
                if n == 0 {
                    break;
                }
                req_buf.extend_from_slice(&tmp[..n]);
            }
            let body = "data: {\"candidates\":[{\"finishReason\":\"STOP\"}]}\n\n";
            let head = format!(
                "HTTP/1.1 200 OK\r\ncontent-type: text/event-stream\r\ncontent-length: {}\r\n\r\n",
                body.len() + 64
            );
            let _ = sock.write_all(head.as_bytes()).await;
            let _ = sock.write_all(body.as_bytes()).await;
            let _ = sock.flush().await;
            let _ = sock.shutdown().await;
        });

        let client = mock_gemini(&format!("http://{addr}"));
        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            ..Default::default()
        };
        let mut events = Vec::new();
        client
            .stream_generate(&auth(), &req, &CancelToken::new(), |ev| events.push(ev))
            .await
            .unwrap();
        assert!(matches!(
            events.as_slice(),
            [FfiStreamEvent::Finished { reason }] if reason == "STOP"
        ));
    }

    #[tokio::test]
    async fn stream_generate_distinguishes_clean_eof_and_truncated_frame() {
        let req = FfiGenerateRequest {
            model: "gemini-3.8-flash".to_owned(),
            ..Default::default()
        };
        let cases = [
            (
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hi\"}]}}]}\n\n",
                Some("INCOMPLETE"),
            ),
            (
                concat!(
                    "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hi\"}]}}]}\n\n",
                    "data: [DONE]\n\n",
                ),
                Some("STOP"),
            ),
            ("data: {\"candidates\":[", None),
            ("id: pending\n", None),
            ("id:\n", None),
            ("id: committed\n\n", Some("INCOMPLETE")),
            ("\n\n", Some("INCOMPLETE")),
            (":\n", Some("INCOMPLETE")),
        ];
        for (body, expected_reason) in cases {
            let server = MockServer::start().await;
            Mock::given(method("POST"))
                .and(path(
                    "/v1beta/models/gemini-3.8-flash:streamGenerateContent",
                ))
                .and(query_param("alt", "sse"))
                .respond_with(
                    ResponseTemplate::new(200)
                        .insert_header("content-type", "text/event-stream")
                        .set_body_string(body),
                )
                .mount(&server)
                .await;
            let client = mock_gemini(&server.uri());
            let mut events = Vec::new();
            let res = client
                .stream_generate(&auth(), &req, &CancelToken::new(), |ev| events.push(ev))
                .await;
            match expected_reason {
                Some(want) => {
                    res.unwrap();
                    let got = events.iter().find_map(|e| match e {
                        FfiStreamEvent::Finished { reason } => Some(reason.as_str()),
                        _ => None,
                    });
                    assert_eq!(got, Some(want), "body={body:?}");
                }
                None => {
                    assert!(matches!(res, Err(CoreError::Network { .. })), "res={res:?}");
                }
            }
        }
    }

    #[tokio::test]
    async fn live_gemini_smoke_optional() {
        let Ok(key) = std::env::var("GEMINI_API_KEY") else {
            return;
        };
        if key.trim().is_empty() {
            return;
        }
        let cfg = Arc::new(RuntimeConfig::default());
        let http = build_http_client(&cfg).unwrap();
        let client = GeminiClient::new(http, cfg);
        let models = client
            .list_models(&FfiAuthContext {
                api_key: Some(key),
                drive_access_token: None,
            })
            .await
            .unwrap();
        assert!(!models.is_empty());
    }

    #[tokio::test]
    async fn live_count_tokens_calibration_optional() {
        let Ok(key) = std::env::var("GEMINI_API_KEY") else {
            return;
        };
        if key.trim().is_empty() {
            return;
        }
        let model = std::env::var("GEMINI_CALIBRATION_MODEL")
            .ok()
            .filter(|m| !m.trim().is_empty())
            .unwrap_or_else(|| "gemini-2.5-flash".to_owned());
        let cfg = Arc::new(RuntimeConfig::default());
        let http = build_http_client(&cfg).unwrap();
        let client = GeminiClient::new(http, cfg);
        let auth = FfiAuthContext {
            api_key: Some(key),
            drive_access_token: None,
        };
        for (idx, (sample, _, _)) in crate::tokens::CALIBRATION_CASES.iter().enumerate() {
            let req = FfiGenerateRequest {
                model: model.clone(),
                contents: vec![FfiContent {
                    role: "user".to_owned(),
                    parts: vec![FfiPart::Text {
                        text: (*sample).to_owned(),
                        is_thought: false,
                        thought_signature: None,
                    }],
                }],
                ..Default::default()
            };
            let actual = client.count_tokens(&auth, &req).await.unwrap().total_tokens;
            let est = crate::tokens::estimate_tokens_local(sample);
            let pct = ((est - actual) as f64 / actual.max(1) as f64) * 100.0;
            println!(
                "CALIBRATION: idx={idx} model={model} est={est} actual={actual} delta={pct:+.1}%"
            );
            assert!(
                actual > 0,
                "expected positive token count for fixture {idx}"
            );
        }
    }
}
