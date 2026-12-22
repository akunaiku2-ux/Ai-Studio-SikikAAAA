#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::io::SeekFrom;
use std::sync::Arc;
use std::time::Instant;

use bytes::Bytes;
use reqwest::header::{CONTENT_LENGTH, CONTENT_TYPE, LOCATION};
use serde_json::{json, Value};
use tokio::fs::File;
use tokio::io::{AsyncReadExt, AsyncSeekExt};

use crate::error::{CoreError, CoreResult};
use crate::gemini::wire::validate_resource_name;
use crate::gemini::{sleep_or_cancel, GeminiClient, API_KEY_HEADER};
use crate::runtime::compute_retry_delay;
use crate::types::{CancelToken, FfiAuthContext, FfiUploadEvent};

pub async fn upload_file<F>(
    client: &GeminiClient,
    auth: &FfiAuthContext,
    local_path: &str,
    mime_type: &str,
    display_name: &str,
    cancel: &Arc<CancelToken>,
    on_event: F,
) -> CoreResult<()>
where
    F: FnMut(FfiUploadEvent),
{
    if cancel.is_cancelled() {
        return Err(CoreError::Cancelled {
            partial_text: String::new(),
        });
    }
    tokio::select! {
        biased;
        () = cancel.cancelled() => Err(CoreError::Cancelled { partial_text: String::new() }),
        res = upload_file_inner(
            client,
            auth,
            local_path,
            mime_type,
            display_name,
            cancel,
            on_event,
        ) => res,
    }
}

async fn upload_file_inner<F>(
    client: &GeminiClient,
    auth: &FfiAuthContext,
    local_path: &str,
    mime_type: &str,
    display_name: &str,
    cancel: &Arc<CancelToken>,
    mut on_event: F,
) -> CoreResult<()>
where
    F: FnMut(FfiUploadEvent),
{
    let api_key = GeminiClient::require_api_key(auth)?;
    let mime_type = mime_type.trim();
    let mime_type = if mime_type.is_empty() {
        "application/octet-stream"
    } else {
        mime_type
    };
    if !mime_type.bytes().all(|b| b.is_ascii_graphic() || b == b' ') {
        return Err(CoreError::BadRequest {
            detail: "invalid upload MIME type".to_owned(),
        });
    }
    let mut file = File::open(local_path)
        .await
        .map_err(|e| CoreError::BadRequest {
            detail: format!("cannot open local file: {e}"),
        })?;
    let meta = file.metadata().await.map_err(|e| CoreError::Internal {
        detail: format!("cannot read file metadata: {e}"),
    })?;
    if !meta.is_file() {
        return Err(CoreError::BadRequest {
            detail: "local path is not a regular file".to_owned(),
        });
    }
    let total_bytes = meta.len();
    let total_i64 = i64::try_from(total_bytes).map_err(|_| CoreError::BadRequest {
        detail: "file exceeds supported size".to_owned(),
    })?;

    if cancel.is_cancelled() {
        return Err(CoreError::Cancelled {
            partial_text: String::new(),
        });
    }

    // 1. Initiate resumable upload session.
    let start_url = format!("{}/upload/v1beta/files", client.cfg.gemini_base_url);
    let init_body = json!({ "file": { "displayName": display_name } });
    // Starting a resumable session creates server-side state. A timeout or 5xx does not
    // prove that no session was created, so never replay this initial POST automatically.
    let upload_url = {
        let resp = client
            .http
            .post(&start_url)
            .header(API_KEY_HEADER, api_key)
            .header("X-Goog-Upload-Protocol", "resumable")
            .header("X-Goog-Upload-Command", "start")
            .header(
                "X-Goog-Upload-Header-Content-Length",
                total_bytes.to_string(),
            )
            .header("X-Goog-Upload-Header-Content-Type", mime_type)
            .header(CONTENT_TYPE, "application/json")
            .query(&[("uploadType", "resumable")])
            .timeout(client.cfg.request_timeout)
            .json(&init_body)
            .send()
            .await
            .map_err(CoreError::from_reqwest)?;
        let status = resp.status();
        let headers = resp.headers().clone();
        if !status.is_success() {
            let text = resp.text().await.unwrap_or_default();
            return Err(CoreError::from_http(status, &headers, &text));
        }
        let raw_upload_url = headers
            .get("x-goog-upload-url")
            .and_then(non_empty_header)
            .or_else(|| headers.get(LOCATION).and_then(non_empty_header))
            .ok_or_else(|| CoreError::Parse {
                detail: "missing X-Goog-Upload-URL header in upload session response".to_owned(),
            })?;
        resolve_upload_url(&start_url, raw_upload_url)
    }?;

    on_event(FfiUploadEvent::Progress {
        sent_bytes: 0,
        total_bytes: total_i64,
    });

    // 2. Stream chunks from disk without loading the full file into memory.
    let chunk_size = (client.cfg.upload_chunk_bytes.max(1) as u64).min(total_bytes.max(1)) as usize;
    let mut offset: u64 = 0;
    let mut buf = vec![0u8; chunk_size];
    let mut stalled_resumes = 0usize;
    let max_stalled_resumes = client.cfg.max_retries.saturating_mul(2).max(2);

    let created = loop {
        if cancel.is_cancelled() {
            return Err(CoreError::Cancelled {
                partial_text: String::new(),
            });
        }
        let remaining = usize::try_from(total_bytes.saturating_sub(offset))
            .unwrap_or(buf.len())
            .min(buf.len());
        let read_len = read_full_chunk(&mut file, &mut buf[..remaining]).await?;
        if read_len == 0 && offset < total_bytes {
            return Err(CoreError::Internal {
                detail: "local file shrank during upload".to_owned(),
            });
        }
        let is_last = offset.saturating_add(read_len as u64) >= total_bytes;
        let command = if !is_last {
            "upload"
        } else if read_len == 0 && total_bytes > 0 {
            "finalize"
        } else {
            "upload, finalize"
        };
        let payload = Bytes::copy_from_slice(&buf[..read_len]);

        let mut attempt = 0usize;
        let (next_offset, resp_body, finalized) = loop {
            let send_fut = client
                .http
                .post(&upload_url)
                .header(CONTENT_LENGTH, payload.len().to_string())
                .header("X-Goog-Upload-Offset", offset.to_string())
                .header("X-Goog-Upload-Command", command)
                .timeout(client.cfg.request_timeout)
                .body(payload.clone())
                .send();

            let resp_res = tokio::select! {
                biased;
                () = cancel.cancelled() => {
                    return Err(CoreError::Cancelled { partial_text: String::new() });
                }
                r = send_fut => r,
            };

            let outcome = match resp_res {
                Ok(resp) => {
                    let status = resp.status();
                    let headers = resp.headers().clone();
                    if status.is_success() {
                        resp.text()
                            .await
                            .map(|text| (headers, text))
                            .map_err(CoreError::from_reqwest)
                    } else {
                        let text = resp.text().await.unwrap_or_default();
                        Err(CoreError::from_http(status, &headers, &text))
                    }
                }
                Err(e) => Err(CoreError::from_reqwest(e)),
            };

            match outcome {
                Ok((headers, text)) => {
                    if headers
                        .get("x-goog-upload-status")
                        .and_then(|v| v.to_str().ok())
                        .is_some_and(|s| s.trim().eq_ignore_ascii_case("cancelled"))
                    {
                        return Err(CoreError::Network {
                            detail: "upload session was cancelled by server".to_owned(),
                        });
                    }
                    let mut accepted = offset.saturating_add(read_len as u64);
                    if let Some(reported) = reported_upload_offset(&headers)? {
                        if reported < offset
                            || reported > accepted
                            || (is_last && reported != total_bytes)
                        {
                            return Err(CoreError::Parse {
                                detail: "server reported inconsistent upload offset".to_owned(),
                            });
                        }
                        if !is_last && reported < accepted {
                            file.seek(SeekFrom::Start(reported)).await.map_err(|e| {
                                CoreError::Internal {
                                    detail: format!("failed to seek after partial write: {e}"),
                                }
                            })?;
                            accepted = reported;
                        }
                    }
                    if accepted > offset {
                        stalled_resumes = 0;
                    } else if !is_last {
                        stalled_resumes += 1;
                        if stalled_resumes > max_stalled_resumes {
                            return Err(CoreError::Network {
                                detail: "upload made no forward progress".to_owned(),
                            });
                        }
                    }
                    break (accepted, text, is_last && accepted >= total_bytes);
                }
                Err(err) if attempt < client.cfg.max_retries && err.is_retryable() => {
                    let delay = compute_retry_delay(&client.cfg, attempt, &err);
                    attempt += 1;
                    sleep_or_cancel(delay, cancel).await?;
                    let query_result = tokio::select! {
                        biased;
                        () = cancel.cancelled() => {
                            return Err(CoreError::Cancelled { partial_text: String::new() });
                        }
                        result = query_upload_offset(client, &upload_url, total_bytes) => result,
                    };
                    match query_result {
                        Ok(QueryUploadState::Cancelled) => {
                            return Err(CoreError::Network {
                                detail: "upload session was cancelled by server".to_owned(),
                            });
                        }
                        Ok(QueryUploadState::Finalized(server_offset, body)) => {
                            if !is_last || server_offset != total_bytes {
                                return Err(CoreError::Parse {
                                    detail: "server finalized upload at an inconsistent offset"
                                        .to_owned(),
                                });
                            }
                            break (server_offset, body.unwrap_or_default(), true);
                        }
                        Ok(QueryUploadState::Active(server_offset)) => {
                            if server_offset < offset
                                || server_offset > offset.saturating_add(read_len as u64)
                            {
                                return Err(CoreError::Parse {
                                    detail: "server reported upload offset outside the sent chunk"
                                        .to_owned(),
                                });
                            }
                            if server_offset != offset {
                                stalled_resumes = 0;
                                file.seek(SeekFrom::Start(server_offset))
                                    .await
                                    .map_err(|e| CoreError::Internal {
                                        detail: format!("failed to seek file during resume: {e}"),
                                    })?;
                                break (server_offset, String::new(), false);
                            }
                        }
                        // An ambiguous query cannot establish whether the server accepted the
                        // previous chunk. Never replay it without a confirmed active offset.
                        Ok(QueryUploadState::Unknown) | Err(_) => return Err(err),
                    }
                }
                Err(err) => return Err(err),
            }
        };

        offset = next_offset;
        on_event(FfiUploadEvent::Progress {
            sent_bytes: i64::try_from(offset).unwrap_or(total_i64),
            total_bytes: total_i64,
        });

        if finalized {
            if resp_body.trim().is_empty() {
                return Err(CoreError::Network {
                    detail: "upload reached final offset without metadata response; please retry"
                        .to_owned(),
                });
            }
            let parsed: Value =
                serde_json::from_str(resp_body.trim()).map_err(|e| CoreError::Parse {
                    detail: format!("invalid file metadata JSON after upload finalize: {e}"),
                })?;
            break parsed;
        }
    };

    if let Some(err_val) = created.get("error").filter(|v| !v.is_null()) {
        return Err(CoreError::from_api_error_value(
            err_val,
            "file upload failed",
        ));
    }
    let mut file_obj = created.get("file").cloned().unwrap_or(created);
    if let Some(err_val) = file_obj.get("error").filter(|v| !v.is_null()) {
        return Err(CoreError::from_api_error_value(
            err_val,
            "file upload failed",
        ));
    }
    let name = file_obj
        .get("name")
        .and_then(Value::as_str)
        .ok_or_else(|| CoreError::Parse {
            detail: "uploaded file metadata missing name".to_owned(),
        })?
        .to_owned();

    // 3. Poll until file processing transitions to ACTIVE.
    let start = Instant::now();
    let mut delay = client.cfg.poll_initial_delay;
    loop {
        if let Some(err_val) = file_obj.get("error").filter(|v| !v.is_null()) {
            return Err(CoreError::from_api_error_value(
                err_val,
                "file processing failed",
            ));
        }
        let state = file_obj
            .get("state")
            .and_then(Value::as_str)
            .unwrap_or("ACTIVE");
        match state {
            "ACTIVE" => break,
            "FAILED" => {
                return Err(CoreError::from_api_error_value(
                    &Value::Null,
                    "file processing failed",
                ));
            }
            _ => {
                if start.elapsed() > client.cfg.poll_timeout {
                    return Err(CoreError::Timeout);
                }
                sleep_or_cancel(delay, cancel).await?;
                let safe_name = validate_resource_name(&name)?;
                let poll_url = format!("{}/v1beta/{safe_name}", client.cfg.gemini_base_url);
                let polled = client.get_json_with_retry(&poll_url, api_key).await?;
                file_obj = polled.get("file").cloned().unwrap_or(polled);
                delay = (delay * 3 / 2).min(client.cfg.poll_max_delay);
            }
        }
    }

    let file_uri = file_obj
        .get("uri")
        .and_then(Value::as_str)
        .unwrap_or_default()
        .to_owned();
    let resolved_mime = file_obj
        .get("mimeType")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(mime_type)
        .to_owned();
    let resolved_name = file_obj
        .get("name")
        .and_then(Value::as_str)
        .unwrap_or(&name)
        .to_owned();

    on_event(FfiUploadEvent::Done {
        file_uri,
        mime_type: resolved_mime,
        name: resolved_name,
    });
    Ok(())
}

async fn read_full_chunk(file: &mut File, buf: &mut [u8]) -> CoreResult<usize> {
    let mut filled = 0;
    while filled < buf.len() {
        let n = file
            .read(&mut buf[filled..])
            .await
            .map_err(|e| CoreError::Internal {
                detail: format!("failed reading local file: {e}"),
            })?;
        if n == 0 {
            break;
        }
        filled += n;
    }
    Ok(filled)
}

fn non_empty_header(v: &reqwest::header::HeaderValue) -> Option<&str> {
    v.to_str().ok().map(str::trim).filter(|s| !s.is_empty())
}

fn reported_upload_offset(headers: &reqwest::header::HeaderMap) -> CoreResult<Option<u64>> {
    headers
        .get("x-goog-upload-size-received")
        .map(|value| {
            value
                .to_str()
                .ok()
                .and_then(|s| s.trim().parse::<u64>().ok())
                .ok_or_else(|| CoreError::Parse {
                    detail: "invalid upload offset response header".to_owned(),
                })
        })
        .transpose()
}

enum QueryUploadState {
    Active(u64),
    Finalized(u64, Option<String>),
    Cancelled,
    Unknown,
}

async fn query_upload_offset(
    client: &GeminiClient,
    upload_url: &str,
    total_bytes: u64,
) -> CoreResult<QueryUploadState> {
    let resp = client
        .http
        .post(upload_url)
        .header("X-Goog-Upload-Command", "query")
        .header(CONTENT_LENGTH, "0")
        .timeout(client.cfg.request_timeout)
        .send()
        .await
        .map_err(CoreError::from_reqwest)?;
    if !resp.status().is_success() {
        return Ok(QueryUploadState::Unknown);
    }
    let status = resp
        .headers()
        .get("x-goog-upload-status")
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .unwrap_or("");
    if status.eq_ignore_ascii_case("cancelled") {
        return Ok(QueryUploadState::Cancelled);
    }
    let is_final = status.eq_ignore_ascii_case("final");
    if !status.is_empty() && !status.eq_ignore_ascii_case("active") && !is_final {
        return Ok(QueryUploadState::Unknown);
    }
    let offset =
        reported_upload_offset(resp.headers())?.or_else(|| is_final.then_some(total_bytes));
    let Some(offset) = offset else {
        return Ok(QueryUploadState::Unknown);
    };
    if is_final {
        let text = resp.text().await.map_err(CoreError::from_reqwest)?;
        let body = (!text.trim().is_empty()).then_some(text);
        Ok(QueryUploadState::Finalized(offset, body))
    } else {
        Ok(QueryUploadState::Active(offset))
    }
}

// Cross-origin upload hosts may be legitimate; reject transport downgrade without
// assuming that the session endpoint shares the API host.
fn resolve_upload_url(start_url: &str, raw_upload_url: &str) -> CoreResult<String> {
    let base = url::Url::parse(start_url).map_err(|_| CoreError::Network {
        detail: "invalid upload start URL".to_owned(),
    })?;
    let upload = base.join(raw_upload_url).map_err(|_| CoreError::Parse {
        detail: "invalid X-Goog-Upload-URL header".to_owned(),
    })?;
    if !matches!(upload.scheme(), "http" | "https")
        || (base.scheme() == "https" && upload.scheme() != "https")
        || !upload.username().is_empty()
        || upload.password().is_some()
    {
        return Err(CoreError::Parse {
            detail: "unsafe upload session URL".to_owned(),
        });
    }
    Ok(upload.into())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::gemini::tests::{auth, mock_gemini};
    use std::io::Write;
    use tempfile::NamedTempFile;
    use wiremock::matchers::{header, headers, method, path};
    use wiremock::{Mock, MockServer, ResponseTemplate};

    #[test]
    fn upload_url_rejects_downgrade_and_embedded_credentials() {
        let base = "https://api.example.test/upload/v1beta/files";
        for raw in [
            "http://upload.example.test/session?token=private-value",
            "ftp://upload.example.test/session",
            "https://user:password@upload.example.test/session",
        ] {
            let err = resolve_upload_url(base, raw).unwrap_err();
            assert!(matches!(err, CoreError::Parse { .. }));
            assert!(!err.to_string().contains("private-value"));
            assert!(!err.to_string().contains("password"));
        }
        assert_eq!(
            resolve_upload_url(base, "https://other.example.test/session?x=opaque").unwrap(),
            "https://other.example.test/session?x=opaque"
        );
        assert_eq!(
            resolve_upload_url(base, "/session").unwrap(),
            "https://api.example.test/session"
        );
        assert_eq!(
            resolve_upload_url("http://localhost/upload", "/session").unwrap(),
            "http://localhost/session"
        );
    }

    #[tokio::test]
    async fn unsafe_session_url_fails_before_uploading_bytes() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let mut tmp = NamedTempFile::new().unwrap();
        tmp.write_all(b"private content").unwrap();
        tmp.flush().unwrap();
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(ResponseTemplate::new(200).insert_header(
                "x-goog-upload-url",
                "ftp://upload.example.test/session?token=private-value",
            ))
            .expect(1)
            .mount(&server)
            .await;
        let mut events = Vec::new();
        let result = upload_file(
            &client,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "demo.txt",
            &CancelToken::new(),
            |event| events.push(event),
        )
        .await;
        assert!(matches!(result, Err(CoreError::Parse { .. })));
        assert!(events.is_empty());
        assert_eq!(server.received_requests().await.unwrap().len(), 1);
    }

    #[tokio::test]
    async fn upload_session_start_is_not_replayed_after_server_error() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let mut tmp = NamedTempFile::new().unwrap();
        tmp.write_all(b"hello").unwrap();
        tmp.flush().unwrap();
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .and(header("x-goog-upload-command", "start"))
            .respond_with(ResponseTemplate::new(503))
            .expect(1)
            .mount(&server)
            .await;

        let result = upload_file(
            &client,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "demo.txt",
            &CancelToken::new(),
            |_| {},
        )
        .await;
        assert!(matches!(result, Err(CoreError::Network { .. })));
        assert_eq!(server.received_requests().await.unwrap().len(), 1);
    }

    #[tokio::test]
    async fn upload_does_not_replay_when_offset_query_is_unknown() {
        for query_response in [
            ResponseTemplate::new(503),
            ResponseTemplate::new(200),
            ResponseTemplate::new(200)
                .insert_header("x-goog-upload-status", "unexpected")
                .insert_header("x-goog-upload-size-received", "0"),
            ResponseTemplate::new(200)
                .insert_header("x-goog-upload-status", "active")
                .insert_header("x-goog-upload-size-received", "invalid"),
        ] {
            let server = MockServer::start().await;
            let mut tmp = NamedTempFile::new().unwrap();
            tmp.write_all(b"hello").unwrap();
            tmp.flush().unwrap();
            Mock::given(method("POST"))
                .and(path("/upload/v1beta/files"))
                .respond_with(
                    ResponseTemplate::new(200)
                        .insert_header("x-goog-upload-url", "/upload-session/unknown"),
                )
                .expect(1)
                .mount(&server)
                .await;
            Mock::given(method("POST"))
                .and(path("/upload-session/unknown"))
                .and(headers("x-goog-upload-command", vec!["upload", "finalize"]))
                .respond_with(ResponseTemplate::new(503))
                .expect(1)
                .mount(&server)
                .await;
            Mock::given(method("POST"))
                .and(path("/upload-session/unknown"))
                .and(header("x-goog-upload-command", "query"))
                .respond_with(query_response)
                .expect(1)
                .mount(&server)
                .await;
            let result = upload_file(
                &mock_gemini(&server.uri()),
                &auth(),
                tmp.path().to_str().unwrap(),
                "text/plain",
                "demo.txt",
                &CancelToken::new(),
                |_| {},
            )
            .await;
            assert!(matches!(result, Err(CoreError::Network { .. })));
            assert_eq!(server.received_requests().await.unwrap().len(), 3);
        }
    }

    #[tokio::test]
    async fn upload_rejects_inconsistent_server_offsets_without_success() {
        // More bytes than sent, malformed acknowledgement, or a short final offset must not
        // produce Done, even if the response also supplies plausible-looking file metadata.
        for (contents, chunk_response, query_response) in [
            (
                "0123456789abcdefXYZ",
                ResponseTemplate::new(200).insert_header("x-goog-upload-size-received", "17"),
                None,
            ),
            (
                "hello",
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-size-received", "bad")
                    .set_body_json(json!({"file": {"name": "files/demo", "state": "ACTIVE"}})),
                None,
            ),
            (
                "hello",
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-size-received", "4")
                    .set_body_json(json!({"file": {"name": "files/demo", "state": "ACTIVE"}})),
                None,
            ),
            (
                "hello",
                ResponseTemplate::new(503),
                Some(
                    ResponseTemplate::new(200)
                        .insert_header("x-goog-upload-status", "final")
                        .insert_header("x-goog-upload-size-received", "4")
                        .set_body_json(json!({"file": {"name": "files/demo", "state": "ACTIVE"}})),
                ),
            ),
            (
                "0123456789abcdefXYZ",
                ResponseTemplate::new(503),
                Some(
                    ResponseTemplate::new(200)
                        .insert_header("x-goog-upload-status", "active")
                        .insert_header("x-goog-upload-size-received", "17"),
                ),
            ),
        ] {
            let server = MockServer::start().await;
            let mut tmp = NamedTempFile::new().unwrap();
            tmp.write_all(contents.as_bytes()).unwrap();
            tmp.flush().unwrap();
            Mock::given(method("POST"))
                .and(path("/upload/v1beta/files"))
                .respond_with(
                    ResponseTemplate::new(200)
                        .insert_header("x-goog-upload-url", "/upload-session/invalid-offset"),
                )
                .expect(1)
                .mount(&server)
                .await;
            Mock::given(method("POST"))
                .and(path("/upload-session/invalid-offset"))
                .and(header("x-goog-upload-offset", "0"))
                .respond_with(chunk_response)
                .expect(1)
                .mount(&server)
                .await;
            if let Some(response) = query_response {
                Mock::given(method("POST"))
                    .and(path("/upload-session/invalid-offset"))
                    .and(header("x-goog-upload-command", "query"))
                    .respond_with(response)
                    .expect(1)
                    .mount(&server)
                    .await;
            }
            let mut events = Vec::new();
            let result = upload_file(
                &mock_gemini(&server.uri()),
                &auth(),
                tmp.path().to_str().unwrap(),
                "text/plain",
                "demo.txt",
                &CancelToken::new(),
                |event| events.push(event),
            )
            .await;
            assert!(matches!(result, Err(CoreError::Parse { .. })));
            assert!(!events
                .iter()
                .any(|event| matches!(event, FfiUploadEvent::Done { .. })));
        }
    }

    #[tokio::test]
    async fn upload_rejects_offset_regression_after_confirmed_progress() {
        for query_after_failure in [false, true] {
            let server = MockServer::start().await;
            let mut tmp = NamedTempFile::new().unwrap();
            tmp.write_all(b"0123456789abcdef0123456789abcdefEXTRA123")
                .unwrap();
            tmp.flush().unwrap();
            Mock::given(method("POST"))
                .and(path("/upload/v1beta/files"))
                .respond_with(
                    ResponseTemplate::new(200)
                        .insert_header("x-goog-upload-url", "/upload-session/regression"),
                )
                .expect(1)
                .mount(&server)
                .await;
            Mock::given(method("POST"))
                .and(path("/upload-session/regression"))
                .and(header("x-goog-upload-offset", "0"))
                .respond_with(
                    ResponseTemplate::new(200).insert_header("x-goog-upload-size-received", "16"),
                )
                .expect(1)
                .mount(&server)
                .await;
            let second = if query_after_failure {
                ResponseTemplate::new(503)
            } else {
                ResponseTemplate::new(200).insert_header("x-goog-upload-size-received", "8")
            };
            Mock::given(method("POST"))
                .and(path("/upload-session/regression"))
                .and(header("x-goog-upload-offset", "16"))
                .respond_with(second)
                .expect(1)
                .mount(&server)
                .await;
            if query_after_failure {
                Mock::given(method("POST"))
                    .and(path("/upload-session/regression"))
                    .and(header("x-goog-upload-command", "query"))
                    .respond_with(
                        ResponseTemplate::new(200)
                            .insert_header("x-goog-upload-status", "active")
                            .insert_header("x-goog-upload-size-received", "8"),
                    )
                    .expect(1)
                    .mount(&server)
                    .await;
            }
            let mut events = Vec::new();
            let result = upload_file(
                &mock_gemini(&server.uri()),
                &auth(),
                tmp.path().to_str().unwrap(),
                "text/plain",
                "demo.txt",
                &CancelToken::new(),
                |event| events.push(event),
            )
            .await;
            assert!(matches!(result, Err(CoreError::Parse { .. })));
            assert!(!events
                .iter()
                .any(|e| matches!(e, FfiUploadEvent::Done { .. })));
            let requests = server.received_requests().await.unwrap();
            assert_eq!(requests.len(), if query_after_failure { 4 } else { 3 });
            assert!(events
                .iter()
                .any(|e| matches!(e, FfiUploadEvent::Progress { sent_bytes: 16, .. })));
        }
    }

    #[tokio::test]
    async fn cancellation_interrupts_pending_upload_offset_query() {
        let server = MockServer::start().await;
        let mut tmp = NamedTempFile::new().unwrap();
        tmp.write_all(b"hello").unwrap();
        tmp.flush().unwrap();
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-url", "/upload-session/slow-query"),
            )
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/slow-query"))
            .and(headers("x-goog-upload-command", vec!["upload", "finalize"]))
            .respond_with(ResponseTemplate::new(503))
            .expect(1)
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/slow-query"))
            .and(header("x-goog-upload-command", "query"))
            .respond_with(ResponseTemplate::new(200).set_delay(std::time::Duration::from_secs(10)))
            .mount(&server)
            .await;
        let cancel = CancelToken::new();
        let cancel_clone = Arc::clone(&cancel);
        let server_uri = server.uri();
        let path = tmp.path().to_str().unwrap().to_owned();
        let task = tokio::spawn(async move {
            upload_file(
                &mock_gemini(&server_uri),
                &auth(),
                &path,
                "text/plain",
                "demo.txt",
                &cancel_clone,
                |_| {},
            )
            .await
        });
        // Wait for the query itself, rather than racing its scheduling with cancellation.
        tokio::time::timeout(std::time::Duration::from_secs(2), async {
            loop {
                if server.received_requests().await.unwrap().len() >= 3 {
                    break;
                }
                tokio::time::sleep(std::time::Duration::from_millis(5)).await;
            }
        })
        .await
        .unwrap();
        cancel.cancel();
        let result = tokio::time::timeout(std::time::Duration::from_secs(1), task)
            .await
            .unwrap()
            .unwrap();
        assert!(matches!(result, Err(CoreError::Cancelled { .. })));
    }

    #[tokio::test]
    async fn resumable_chunked_upload_and_poll_active() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri()); // chunk_size = 16
        let mut tmp = NamedTempFile::new().unwrap();
        let data = b"0123456789abcdefABCDEF0123456789xyz"; // 35 bytes -> 3 chunks (16 + 16 + 3)
        tmp.write_all(data).unwrap();
        tmp.flush().unwrap();

        let upload_session = format!("{}/upload-session/abc", server.uri());
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .and(header("x-goog-upload-command", "start"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-url", upload_session.as_str()),
            )
            .mount(&server)
            .await;

        Mock::given(method("POST"))
            .and(path("/upload-session/abc"))
            .and(header("x-goog-upload-offset", "0"))
            .and(header("x-goog-upload-command", "upload"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-status", "active"),
            )
            .mount(&server)
            .await;

        Mock::given(method("POST"))
            .and(path("/upload-session/abc"))
            .and(header("x-goog-upload-offset", "16"))
            .and(header("x-goog-upload-command", "upload"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-status", "active"),
            )
            .mount(&server)
            .await;

        Mock::given(method("POST"))
            .and(path("/upload-session/abc"))
            .and(header("x-goog-upload-offset", "32"))
            .and(headers("x-goog-upload-command", vec!["upload", "finalize"]))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "file": {
                    "name": "files/demo1",
                    "uri": "https://generativelanguage.googleapis.com/v1beta/files/demo1",
                    "mimeType": "text/plain",
                    "state": "PROCESSING"
                }
            })))
            .mount(&server)
            .await;

        Mock::given(method("GET"))
            .and(path("/v1beta/files/demo1"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "name": "files/demo1",
                "uri": "https://generativelanguage.googleapis.com/v1beta/files/demo1",
                "mimeType": "text/plain",
                "state": "ACTIVE"
            })))
            .mount(&server)
            .await;

        let mut events = Vec::new();
        upload_file(
            &client,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "demo.txt",
            &CancelToken::new(),
            |e| events.push(e),
        )
        .await
        .unwrap();

        assert!(events.contains(&FfiUploadEvent::Progress {
            sent_bytes: 0,
            total_bytes: 35
        }));
        assert!(events.contains(&FfiUploadEvent::Progress {
            sent_bytes: 16,
            total_bytes: 35
        }));
        assert!(events.contains(&FfiUploadEvent::Progress {
            sent_bytes: 32,
            total_bytes: 35
        }));
        assert!(events.contains(&FfiUploadEvent::Progress {
            sent_bytes: 35,
            total_bytes: 35
        }));
        assert!(matches!(
            events.last(),
            Some(FfiUploadEvent::Done { name, mime_type, .. }) if name == "files/demo1" && mime_type == "text/plain"
        ));
    }

    #[tokio::test]
    async fn resumable_upload_empty_file_and_query_recovery() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri()); // chunk_size = 16

        // 1. 0-byte file
        let empty = NamedTempFile::new().unwrap();
        let empty_url = format!("{}/upload-session/empty", server.uri());
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .and(header("x-goog-upload-header-content-length", "0"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-url", empty_url.as_str()),
            )
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/empty"))
            .and(header("x-goog-upload-offset", "0"))
            .and(headers("x-goog-upload-command", vec!["upload", "finalize"]))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "file": {
                    "name": "files/empty",
                    "uri": "https://generativelanguage.googleapis.com/v1beta/files/empty",
                    "mimeType": "text/plain",
                    "state": "ACTIVE"
                }
            })))
            .mount(&server)
            .await;
        let mut empty_events = Vec::new();
        upload_file(
            &client,
            &auth(),
            empty.path().to_str().unwrap(),
            "text/plain",
            "empty.txt",
            &CancelToken::new(),
            |e| empty_events.push(e),
        )
        .await
        .unwrap();
        assert!(matches!(
            empty_events.last(),
            Some(FfiUploadEvent::Done { name, .. }) if name == "files/empty"
        ));

        // 2. Transient 503 on first chunk -> query reports offset 16 -> resume from offset 16
        let mut tmp = NamedTempFile::new().unwrap();
        tmp.write_all(b"0123456789abcdefXYZ").unwrap(); // 19 bytes
        tmp.flush().unwrap();
        let rec_url = format!("{}/upload-session/rec", server.uri());
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .and(header("x-goog-upload-header-content-length", "19"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-url", rec_url.as_str()),
            )
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/rec"))
            .and(header("x-goog-upload-offset", "0"))
            .and(header("x-goog-upload-command", "upload"))
            .respond_with(ResponseTemplate::new(503))
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/rec"))
            .and(header("x-goog-upload-command", "query"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-size-received", "16"),
            )
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/rec"))
            .and(header("x-goog-upload-offset", "16"))
            .and(headers("x-goog-upload-command", vec!["upload", "finalize"]))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "file": {
                    "name": "files/rec",
                    "uri": "https://generativelanguage.googleapis.com/v1beta/files/rec",
                    "mimeType": "text/plain",
                    "state": "ACTIVE"
                }
            })))
            .mount(&server)
            .await;
        let mut rec_events = Vec::new();
        upload_file(
            &client,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "rec.txt",
            &CancelToken::new(),
            |e| rec_events.push(e),
        )
        .await
        .unwrap();
        assert!(matches!(
            rec_events.last(),
            Some(FfiUploadEvent::Done { name, .. }) if name == "files/rec"
        ));
    }

    #[tokio::test]
    async fn upload_rejects_directory_and_cancels_during_start() {
        let dir = tempfile::tempdir().unwrap();
        let client = mock_gemini("http://127.0.0.1:1");
        let err = upload_file(
            &client,
            &auth(),
            dir.path().to_str().unwrap(),
            "text/plain",
            "dir",
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(err, CoreError::BadRequest { .. }));

        let server = MockServer::start().await;
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(ResponseTemplate::new(200).set_delay(std::time::Duration::from_secs(10)))
            .mount(&server)
            .await;
        let tmp = NamedTempFile::new().unwrap();
        let cancel = CancelToken::new();
        let cancel_c = Arc::clone(&cancel);
        tokio::spawn(async move {
            tokio::time::sleep(std::time::Duration::from_millis(40)).await;
            cancel_c.cancel();
        });
        let client2 = mock_gemini(&server.uri());
        let err2 = upload_file(
            &client2,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "slow.txt",
            &cancel,
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(err2, CoreError::Cancelled { .. }));

        // Query returning x-goog-upload-status: cancelled aborts immediately.
        let mut tmp2 = NamedTempFile::new().unwrap();
        tmp2.write_all(b"hello").unwrap();
        tmp2.flush().unwrap();
        let server3 = MockServer::start().await;
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-url", "/upload-session/c"),
            )
            .mount(&server3)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/c"))
            .and(headers("x-goog-upload-command", vec!["upload", "finalize"]))
            .respond_with(ResponseTemplate::new(503))
            .mount(&server3)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/c"))
            .and(header("x-goog-upload-command", "query"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-status", "cancelled"),
            )
            .mount(&server3)
            .await;
        let err3 = upload_file(
            &mock_gemini(&server3.uri()),
            &auth(),
            tmp2.path().to_str().unwrap(),
            "text/plain",
            "c.txt",
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(err3, CoreError::Network { detail } if detail.contains("cancelled")));
    }

    #[tokio::test]
    async fn upload_aborts_on_stalled_partial_ack_and_recovers_final_without_offset() {
        let mut tmp = NamedTempFile::new().unwrap();
        tmp.write_all(b"0123456789abcdefXYZ").unwrap(); // 19 bytes (> 16 byte chunk)
        tmp.flush().unwrap();

        let server = MockServer::start().await;
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-url", "/upload-session/stall"),
            )
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/stall"))
            .and(header("x-goog-upload-command", "upload"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-size-received", "0"),
            )
            .mount(&server)
            .await;
        let err = upload_file(
            &mock_gemini(&server.uri()),
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "stall.txt",
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(
            err,
            CoreError::Network { detail } if detail.contains("no forward progress")
        ));

        // Query returns x-goog-upload-status: final with body and no x-goog-upload-size-received.
        let mut tmp2 = NamedTempFile::new().unwrap();
        tmp2.write_all(b"short").unwrap();
        tmp2.flush().unwrap();
        let server2 = MockServer::start().await;
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-url", "/upload-session/fin"),
            )
            .mount(&server2)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/fin"))
            .and(headers("x-goog-upload-command", vec!["upload", "finalize"]))
            .respond_with(ResponseTemplate::new(503))
            .mount(&server2)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/fin"))
            .and(header("x-goog-upload-command", "query"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-status", "final")
                    .set_body_json(json!({
                        "file": {
                            "name": "files/fin1",
                            "uri": "https://generativelanguage.googleapis.com/v1beta/files/fin1",
                            "mimeType": "text/plain",
                            "state": "ACTIVE"
                        }
                    })),
            )
            .mount(&server2)
            .await;
        let mut evs = Vec::new();
        upload_file(
            &mock_gemini(&server2.uri()),
            &auth(),
            tmp2.path().to_str().unwrap(),
            "text/plain",
            "fin.txt",
            &CancelToken::new(),
            |e| evs.push(e),
        )
        .await
        .unwrap();
        assert!(matches!(
            evs.last(),
            Some(FfiUploadEvent::Done { name, .. }) if name == "files/fin1"
        ));

        // File growing after metadata() is capped at the announced total_bytes.
        let mut grow = NamedTempFile::new().unwrap();
        grow.write_all(b"abcde").unwrap(); // 5 bytes (< 16 byte chunk)
        grow.flush().unwrap();
        let grow_path = grow.path().to_path_buf();
        let server3 = MockServer::start().await;
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .and(header("x-goog-upload-header-content-length", "5"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-url", "/upload-session/grow"),
            )
            .mount(&server3)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload-session/grow"))
            .and(header("content-length", "5"))
            .and(headers("x-goog-upload-command", vec!["upload", "finalize"]))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "file": {
                    "name": "files/grow1",
                    "uri": "https://generativelanguage.googleapis.com/v1beta/files/grow1",
                    "mimeType": "text/plain",
                    "state": "ACTIVE"
                }
            })))
            .mount(&server3)
            .await;
        upload_file(
            &mock_gemini(&server3.uri()),
            &auth(),
            grow_path.to_str().unwrap(),
            "text/plain",
            "grow.txt",
            &CancelToken::new(),
            |e| {
                if e == (FfiUploadEvent::Progress {
                    sent_bytes: 0,
                    total_bytes: 5,
                }) {
                    let mut f = std::fs::OpenOptions::new()
                        .append(true)
                        .open(&grow_path)
                        .unwrap();
                    f.write_all(b"EXTRA").unwrap();
                }
            },
        )
        .await
        .unwrap();
    }

    #[tokio::test]
    async fn upload_recovers_truncated_200_body_via_query_and_validates_mime() {
        use tokio::io::AsyncWriteExt;
        use tokio::net::TcpListener;

        let mut tmp = NamedTempFile::new().unwrap();
        tmp.write_all(b"hello").unwrap();
        tmp.flush().unwrap();
        let tmp_path = tmp.path().to_str().unwrap().to_owned();

        let bad_err = upload_file(
            &mock_gemini("http://127.0.0.1:1"),
            &auth(),
            &tmp_path,
            "text/plain\r\nX-Injected: 1",
            "bad.txt",
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(bad_err, CoreError::BadRequest { .. }));
        assert!(!bad_err.is_retryable());

        async fn read_http_req(stream: &mut tokio::net::TcpStream) -> String {
            let mut buf = Vec::new();
            let mut chunk = [0u8; 1024];
            let mut header_end = None;
            let mut content_len = 0usize;
            loop {
                let n = stream.read(&mut chunk).await.unwrap();
                if n == 0 {
                    break;
                }
                buf.extend_from_slice(&chunk[..n]);
                if header_end.is_none() {
                    if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
                        let end = pos + 4;
                        let head = String::from_utf8_lossy(&buf[..pos]);
                        for line in head.lines() {
                            if let Some((k, v)) = line.split_once(':') {
                                if k.trim().eq_ignore_ascii_case("content-length") {
                                    content_len = v.trim().parse().unwrap_or(0);
                                }
                            }
                        }
                        header_end = Some(end);
                    }
                }
                if let Some(end) = header_end {
                    if buf.len() >= end + content_len {
                        break;
                    }
                }
            }
            String::from_utf8_lossy(&buf).into_owned()
        }

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let (mut s1, _) = listener.accept().await.unwrap();
            let _ = read_http_req(&mut s1).await;
            let r1 = concat!(
                "HTTP/1.1 200 OK\r\n",
                "x-goog-upload-url: /upload-session/trunc\r\n",
                "Content-Length: 0\r\nConnection: close\r\n\r\n",
            );
            s1.write_all(r1.as_bytes()).await.unwrap();
            drop(s1);

            let (mut s2, _) = listener.accept().await.unwrap();
            let _ = read_http_req(&mut s2).await;
            let r2 = concat!(
                "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n",
                "Connection: close\r\n\r\n{\"file\":",
            );
            s2.write_all(r2.as_bytes()).await.unwrap();
            drop(s2);

            let (mut s3, _) = listener.accept().await.unwrap();
            let req3 = read_http_req(&mut s3).await;
            let lower3 = req3.to_ascii_lowercase();
            assert!(lower3.contains("x-goog-upload-command: query"));
            let body = concat!(
                "{\"file\":{\"name\":\"files/trunc\",",
                "\"uri\":\"https://generativelanguage.googleapis.com/v1beta/files/trunc\",",
                "\"mimeType\":\"  \",\"state\":\"ACTIVE\"}}",
            );
            let r3 = format!(
                "HTTP/1.1 200 OK\r\nx-goog-upload-status: final\r\nContent-Length: {}\r\n",
                body.len()
            );
            s3.write_all(r3.as_bytes()).await.unwrap();
            s3.write_all(b"Connection: close\r\n\r\n").await.unwrap();
            s3.write_all(body.as_bytes()).await.unwrap();
        });

        let client = mock_gemini(&format!("http://{addr}"));
        let mut events = Vec::new();
        upload_file(
            &client,
            &auth(),
            &tmp_path,
            "  text/plain  ",
            "trunc.txt",
            &CancelToken::new(),
            |e| events.push(e),
        )
        .await
        .unwrap();
        assert!(matches!(
            events.last(),
            Some(FfiUploadEvent::Done { name, mime_type, .. })
                if name == "files/trunc" && mime_type == "text/plain"
        ));
    }

    #[tokio::test]
    async fn upload_poll_error_without_state_fails() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let mut tmp = NamedTempFile::new().unwrap();
        tmp.write_all(b"hi").unwrap();
        tmp.flush().unwrap();
        let upload_url = format!("{}/upload/err-poll", server.uri());

        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-url", upload_url.as_str()),
            )
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload/err-poll"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "file": { "name": "files/f-err", "state": "PROCESSING" }
            })))
            .mount(&server)
            .await;
        Mock::given(method("GET"))
            .and(path("/v1beta/files/f-err"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "error": { "code": 5, "message": "missing" }
            })))
            .expect(1)
            .mount(&server)
            .await;

        let err = upload_file(
            &client,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "f.txt",
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(err, CoreError::BadRequest { .. }));

        // Blank X-Goog-Upload-URL must be rejected as Parse rather than resolving to start_url.
        let s2 = MockServer::start().await;
        let c2 = mock_gemini(&s2.uri());
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(ResponseTemplate::new(200).insert_header("x-goog-upload-url", "   "))
            .expect(1)
            .mount(&s2)
            .await;
        let blank_err = upload_file(
            &c2,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "f.txt",
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(blank_err, CoreError::Parse { .. }));
    }

    #[tokio::test]
    async fn upload_finalizes_active_full_offset_and_checks_cancel_and_error() {
        let server = MockServer::start().await;
        let client = mock_gemini(&server.uri());
        let mut tmp = NamedTempFile::new().unwrap();
        tmp.write_all(b"abc").unwrap();
        tmp.flush().unwrap();
        let u1 = format!("{}/upload/act", server.uri());

        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-url", "   ")
                    .insert_header("location", u1.as_str()),
            )
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload/act"))
            .and(headers("x-goog-upload-command", vec!["upload", "finalize"]))
            .respond_with(ResponseTemplate::new(503))
            .up_to_n_times(1)
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload/act"))
            .and(header("x-goog-upload-command", "query"))
            .respond_with(
                ResponseTemplate::new(200)
                    .insert_header("x-goog-upload-status", "active")
                    .insert_header("x-goog-upload-size-received", "3"),
            )
            .expect(1)
            .mount(&server)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload/act"))
            .and(header("x-goog-upload-command", "finalize"))
            .and(header("x-goog-upload-offset", "3"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "file": { "name": "files/f3", "uri": "https://x/f3", "state": "ACTIVE" }
            })))
            .expect(1)
            .mount(&server)
            .await;

        let mut events = Vec::new();
        upload_file(
            &client,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "f.txt",
            &CancelToken::new(),
            |ev| events.push(ev),
        )
        .await
        .unwrap();
        let done = events
            .iter()
            .any(|e| matches!(e, FfiUploadEvent::Done { name, .. } if name == "files/f3"));
        assert!(done);

        // Chunk 200 with x-goog-upload-status: cancelled aborts immediately.
        let s2 = MockServer::start().await;
        let c2 = mock_gemini(&s2.uri());
        let u2 = format!("{}/upload/cancel", s2.uri());
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-url", u2.as_str()),
            )
            .mount(&s2)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload/cancel"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-status", "cancelled"),
            )
            .expect(1)
            .mount(&s2)
            .await;
        let cancel_err = upload_file(
            &c2,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "f.txt",
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(cancel_err, CoreError::Network { .. }));

        // Finalize 200 error payload without name maps to Forbidden instead of Parse.
        let s3 = MockServer::start().await;
        let c3 = mock_gemini(&s3.uri());
        let u3 = format!("{}/upload/err", s3.uri());
        Mock::given(method("POST"))
            .and(path("/upload/v1beta/files"))
            .respond_with(
                ResponseTemplate::new(200).insert_header("x-goog-upload-url", u3.as_str()),
            )
            .mount(&s3)
            .await;
        Mock::given(method("POST"))
            .and(path("/upload/err"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "error": { "code": 7, "message": "denied" }
            })))
            .mount(&s3)
            .await;
        let err = upload_file(
            &c3,
            &auth(),
            tmp.path().to_str().unwrap(),
            "text/plain",
            "f.txt",
            &CancelToken::new(),
            |_| {},
        )
        .await
        .unwrap_err();
        assert!(matches!(err, CoreError::Forbidden { .. }));
    }
}
