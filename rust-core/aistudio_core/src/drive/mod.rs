#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

pub mod codec;

use std::sync::Arc;

use bytes::Bytes;
use reqwest::header::CONTENT_TYPE;
use serde::Deserialize;
use serde_json::{json, Value};

use crate::error::{CoreError, CoreResult};
use crate::runtime::{read_response_text, with_retry, RuntimeConfig};
use crate::types::{FfiAuthContext, FfiDriveFileMeta, FfiDriveListPage, FfiStudioPrompt};

const STUDIO_FOLDER_NAME: &str = "Google AI Studio";
const FOLDER_MIME: &str = "application/vnd.google-apps.folder";
const PROMPT_MIME: &str = "application/vnd.google-makersuite.prompt";
const JSON_MIME: &str = "application/json";

#[derive(Debug, Clone)]
pub struct DriveClient {
    http: reqwest::Client,
    cfg: Arc<RuntimeConfig>,
}

impl DriveClient {
    pub fn new(http: reqwest::Client, cfg: Arc<RuntimeConfig>) -> Self {
        Self { http, cfg }
    }

    fn require_token(auth: &FfiAuthContext) -> CoreResult<&str> {
        let token = auth
            .drive_access_token
            .as_deref()
            .map(str::trim)
            .filter(|t| !t.is_empty())
            .ok_or_else(|| CoreError::Unauthorized {
                detail: "missing Google Drive access token".to_owned(),
            })?;
        if !crate::error::is_valid_token_header(token) {
            return Err(CoreError::Unauthorized {
                detail: "invalid Google Drive access token".to_owned(),
            });
        }
        Ok(token)
    }

    pub async fn find_studio_folder(&self, auth: &FfiAuthContext) -> CoreResult<Option<String>> {
        let token = Self::require_token(auth)?;
        let url = format!("{}/drive/v3/files", self.cfg.drive_base_url);
        let query = format!(
            "name = '{}' and mimeType = '{}' and trashed = false",
            escape_query_literal(STUDIO_FOLDER_NAME),
            FOLDER_MIME
        );

        let body: DriveListResponse = self
            .send_json_with_retry(|| {
                self.http
                    .get(&url)
                    .bearer_auth(token)
                    .timeout(self.cfg.request_timeout)
                    .query(&[
                        ("q", query.as_str()),
                        ("fields", "files(id,name)"),
                        ("pageSize", "1"),
                        ("spaces", "drive"),
                    ])
            })
            .await?;

        Ok(body.files.into_iter().next().map(|f| f.id))
    }

    fn require_non_empty_id<'a>(value: &'a str, label: &str) -> CoreResult<&'a str> {
        let trimmed = value.trim();
        if trimmed.is_empty() || trimmed == "." || trimmed == ".." {
            return Err(CoreError::BadRequest {
                detail: format!("missing or invalid Drive {label}"),
            });
        }
        Ok(trimmed)
    }

    pub async fn list(
        &self,
        auth: &FfiAuthContext,
        folder_id: &str,
        page_token: Option<&str>,
    ) -> CoreResult<FfiDriveListPage> {
        let token = Self::require_token(auth)?;
        let folder_id = Self::require_non_empty_id(folder_id, "folderId")?;
        let url = format!("{}/drive/v3/files", self.cfg.drive_base_url);
        let query = format!(
            "'{}' in parents and trashed = false and (mimeType = '{}' or mimeType = '{}')",
            escape_query_literal(folder_id),
            PROMPT_MIME,
            JSON_MIME
        );
        let mut params = vec![
            ("q", query.as_str()),
            (
                "fields",
                "nextPageToken,files(id,name,modifiedTime,mimeType)",
            ),
            ("orderBy", "modifiedTime desc"),
            ("pageSize", "100"),
            ("spaces", "drive"),
        ];
        if let Some(pt) = page_token.filter(|s| !s.is_empty()) {
            params.push(("pageToken", pt));
        }

        let body: DriveListResponse = self
            .send_json_with_retry(|| {
                self.http
                    .get(&url)
                    .bearer_auth(token)
                    .timeout(self.cfg.request_timeout)
                    .query(&params)
            })
            .await?;

        Ok(FfiDriveListPage {
            files: body.files.into_iter().map(Into::into).collect(),
            next_page_token: body.next_page_token,
        })
    }

    pub async fn read_prompt(
        &self,
        auth: &FfiAuthContext,
        file_id: &str,
    ) -> CoreResult<FfiStudioPrompt> {
        let token = Self::require_token(auth)?;
        let file_id = Self::require_non_empty_id(file_id, "fileId")?;
        let encoded_id = encode_path_segment(file_id);
        let url = format!("{}/drive/v3/files/{encoded_id}", self.cfg.drive_base_url);

        let text = with_retry(&self.cfg, || async {
            let mut current_url = url.clone();
            let mut attach_token = true;
            let mut first_hop = true;
            for _ in 0..4 {
                let mut rb = self
                    .http
                    .get(&current_url)
                    .timeout(self.cfg.request_timeout);
                if attach_token {
                    rb = rb.bearer_auth(token);
                }
                if first_hop {
                    rb = rb.query(&[("alt", "media")]);
                    first_hop = false;
                }
                let resp = rb.send().await.map_err(CoreError::from_reqwest)?;
                let status = resp.status();
                if status.is_redirection() {
                    let headers = resp.headers().clone();
                    let Some(loc) = headers
                        .get(reqwest::header::LOCATION)
                        .and_then(|v| v.to_str().ok())
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                    else {
                        return Err(CoreError::from_http(status, &headers, ""));
                    };
                    let resp_url = resp.url().clone();
                    let next = resp_url.join(loc).map_err(|e| CoreError::Network {
                        detail: format!("invalid redirect Location URL: {e}"),
                    })?;
                    if next == resp_url {
                        return Err(CoreError::from_http(status, &headers, ""));
                    }
                    attach_token = crate::gemini::media::is_same_origin_host(
                        &self.cfg.drive_base_url,
                        next.as_str(),
                    );
                    current_url = next.into();
                    continue;
                }
                return read_response_text(resp).await;
            }
            Err(CoreError::Network {
                detail: "too many redirects reading Drive file".to_owned(),
            })
        })
        .await?;

        let mut prompt = codec::parse_prompt_json(&text)?;
        if prompt.title.trim().is_empty() {
            if let Some(name) = self.fetch_file_name(token, &url).await {
                prompt.title = strip_json_extension(&name).to_owned();
            }
        }
        Ok(prompt)
    }

    async fn fetch_file_name(&self, token: &str, file_url: &str) -> Option<String> {
        let resp = self
            .http
            .get(file_url)
            .bearer_auth(token)
            .timeout(self.cfg.request_timeout)
            .query(&[("fields", "name")])
            .send()
            .await
            .ok()?;
        if !resp.status().is_success() {
            return None;
        }
        let meta: DriveFileWire = resp.json().await.ok()?;
        let trimmed = meta.name.trim();
        if trimmed.is_empty() {
            None
        } else {
            Some(trimmed.to_owned())
        }
    }

    pub async fn write_prompt(
        &self,
        auth: &FfiAuthContext,
        file_id: Option<&str>,
        folder_id: &str,
        name: &str,
        prompt: &FfiStudioPrompt,
    ) -> CoreResult<FfiDriveFileMeta> {
        let token = Self::require_token(auth)?;
        let payload_json = codec::serialize_prompt_json(prompt)?;
        let target_id = match file_id.map(str::trim).filter(|s| !s.is_empty()) {
            Some(id) => Some(Self::require_non_empty_id(id, "fileId")?),
            None => None,
        };
        let metadata: Value = if target_id.is_some() {
            // Preserve the existing file's mimeType (e.g. Google AI Studio's prompt MIME).
            json!({ "name": name })
        } else {
            let folder_id = Self::require_non_empty_id(folder_id, "folderId")?;
            json!({ "name": name, "parents": [folder_id], "mimeType": JSON_MIME })
        };
        let meta_str = serde_json::to_string(&metadata).map_err(|e| CoreError::Parse {
            detail: format!("failed to serialize Drive metadata: {e}"),
        })?;

        let mut boundary = format!(
            "aistudio_{}",
            &crate::crypto::sha256_hex(payload_json.as_bytes())[..24]
        );
        while meta_str.contains(&boundary) || payload_json.contains(&boundary) {
            boundary.push('x');
        }
        let multipart_body =
            Bytes::from(build_multipart_related(&boundary, &meta_str, &payload_json));
        let content_type = format!("multipart/related; boundary={boundary}");

        let (is_update, url) = match target_id {
            Some(id) => (
                true,
                format!(
                    "{}/upload/drive/v3/files/{}",
                    self.cfg.drive_base_url,
                    encode_path_segment(id)
                ),
            ),
            None => (
                false,
                format!("{}/upload/drive/v3/files", self.cfg.drive_base_url),
            ),
        };

        let build_req = || {
            let req = if is_update {
                self.http.patch(&url)
            } else {
                self.http.post(&url)
            };
            req.bearer_auth(token)
                .timeout(self.cfg.request_timeout)
                .query(&[
                    ("uploadType", "multipart"),
                    ("fields", "id,name,modifiedTime,mimeType"),
                ])
                .header(CONTENT_TYPE, &content_type)
                .body(multipart_body.clone())
        };

        // PATCH updates to a specific `file_id` are idempotent; POST creates are not (retrying
        // after a 5xx/timeout/EOF can create duplicate files in Google Drive).
        let meta: DriveFileWire = if is_update {
            self.send_json_with_retry(build_req).await?
        } else {
            self.send_json_once(build_req()).await?
        };

        Ok(meta.into())
    }

    pub async fn rename(
        &self,
        auth: &FfiAuthContext,
        file_id: &str,
        new_name: &str,
    ) -> CoreResult<()> {
        let token = Self::require_token(auth)?;
        let file_id = Self::require_non_empty_id(file_id, "fileId")?;
        let url = format!(
            "{}/drive/v3/files/{}",
            self.cfg.drive_base_url,
            encode_path_segment(file_id)
        );
        let body = json!({ "name": new_name });
        let _: Value = self
            .send_json_with_retry(|| {
                self.http
                    .patch(&url)
                    .bearer_auth(token)
                    .timeout(self.cfg.request_timeout)
                    .json(&body)
            })
            .await?;
        Ok(())
    }

    pub async fn delete(&self, auth: &FfiAuthContext, file_id: &str) -> CoreResult<()> {
        let token = Self::require_token(auth)?;
        let file_id = Self::require_non_empty_id(file_id, "fileId")?;
        let url = format!(
            "{}/drive/v3/files/{}",
            self.cfg.drive_base_url,
            encode_path_segment(file_id)
        );
        with_retry(&self.cfg, || async {
            let resp = self
                .http
                .delete(&url)
                .bearer_auth(token)
                .timeout(self.cfg.request_timeout)
                .send()
                .await
                .map_err(CoreError::from_reqwest)?;
            let status = resp.status();
            if status.is_success() {
                return Ok(());
            }
            let headers = resp.headers().clone();
            let text = resp.text().await.unwrap_or_default();
            Err(CoreError::from_http(status, &headers, &text))
        })
        .await
    }

    async fn send_json_once<T>(&self, req: reqwest::RequestBuilder) -> CoreResult<T>
    where
        T: for<'de> Deserialize<'de>,
    {
        let resp = req.send().await.map_err(CoreError::from_reqwest)?;
        let text = read_response_text(resp).await?;
        serde_json::from_str(&text).map_err(|e| CoreError::Parse {
            detail: format!("failed to parse Drive response JSON: {e}"),
        })
    }

    async fn send_json_with_retry<T, F>(&self, build: F) -> CoreResult<T>
    where
        T: for<'de> Deserialize<'de>,
        F: Fn() -> reqwest::RequestBuilder,
    {
        with_retry(&self.cfg, || self.send_json_once(build())).await
    }
}

fn strip_json_extension(name: &str) -> &str {
    let trimmed = name.trim();
    if let Some((stem, ext)) = trimmed.rsplit_once('.') {
        if !stem.is_empty() && ext.eq_ignore_ascii_case("json") {
            return stem;
        }
    }
    trimmed
}

fn escape_query_literal(input: &str) -> String {
    input.replace('\\', "\\\\").replace('\'', "\\'")
}

pub fn encode_path_segment(seg: &str) -> String {
    let mut out = String::with_capacity(seg.len());
    for b in seg.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
            out.push(b as char);
        } else {
            out.push('%');
            let _ = std::fmt::Write::write_fmt(&mut out, format_args!("{b:02X}"));
        }
    }
    out
}

fn build_multipart_related(boundary: &str, metadata_json: &str, payload_json: &str) -> Vec<u8> {
    let mut out = Vec::with_capacity(metadata_json.len() + payload_json.len() + 256);
    out.extend_from_slice(format!("--{boundary}\r\n").as_bytes());
    out.extend_from_slice(b"Content-Type: application/json; charset=UTF-8\r\n\r\n");
    out.extend_from_slice(metadata_json.as_bytes());
    out.extend_from_slice(format!("\r\n--{boundary}\r\n").as_bytes());
    out.extend_from_slice(b"Content-Type: application/json; charset=UTF-8\r\n\r\n");
    out.extend_from_slice(payload_json.as_bytes());
    out.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());
    out
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct DriveListResponse {
    #[serde(default)]
    files: Vec<DriveFileWire>,
    next_page_token: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct DriveFileWire {
    #[serde(default)]
    id: String,
    #[serde(default)]
    name: String,
    #[serde(default)]
    modified_time: String,
    #[serde(default)]
    mime_type: String,
}

impl From<DriveFileWire> for FfiDriveFileMeta {
    fn from(w: DriveFileWire) -> Self {
        Self {
            id: w.id,
            name: w.name,
            modified_time_iso: w.modified_time,
            mime_type: w.mime_type,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::runtime::build_http_client;
    use crate::types::FfiRunSettings;
    use std::time::Duration;
    use wiremock::matchers::{header, method, path, query_param};
    use wiremock::{Mock, MockServer, ResponseTemplate};

    fn test_client(uri: &str) -> DriveClient {
        let cfg = Arc::new(RuntimeConfig {
            drive_base_url: uri.to_owned(),
            retry_base_delay: Duration::from_millis(1),
            max_retries: 1,
            ..Default::default()
        });
        let http = build_http_client(&cfg).unwrap();
        DriveClient::new(http, cfg)
    }

    fn auth() -> FfiAuthContext {
        FfiAuthContext {
            api_key: None,
            drive_access_token: Some("tok-123".to_owned()),
        }
    }

    #[tokio::test]
    async fn drive_crud_and_pagination() {
        let server = MockServer::start().await;
        let client = test_client(&server.uri());

        // Missing token -> Unauthorized
        assert!(matches!(
            client.find_studio_folder(&FfiAuthContext::default()).await,
            Err(CoreError::Unauthorized { .. })
        ));
        // Empty folderId / fileId -> BadRequest without hitting the collection endpoint
        assert!(matches!(
            client.list(&auth(), "  ", None).await,
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            client.delete(&auth(), "").await,
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            client.delete(&auth(), "..").await,
            Err(CoreError::BadRequest { .. })
        ));
        let empty_prompt = FfiStudioPrompt {
            title: String::new(),
            system_instruction: None,
            settings: FfiRunSettings::default(),
            model: None,
            chunks: Vec::new(),
            extra_json: "{}".to_owned(),
        };
        assert!(matches!(
            client
                .write_prompt(&auth(), Some(".."), "folder-1", "x", &empty_prompt)
                .await,
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            client
                .write_prompt(&auth(), Some("."), "folder-1", "x", &empty_prompt)
                .await,
            Err(CoreError::BadRequest { .. })
        ));

        Mock::given(method("GET"))
            .and(path("/drive/v3/files"))
            .and(header("authorization", "Bearer tok-123"))
            .and(query_param("pageSize", "1"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "files": [{"id": "folder-1", "name": "Google AI Studio"}]
            })))
            .mount(&server)
            .await;

        assert_eq!(
            client.find_studio_folder(&auth()).await.unwrap().as_deref(),
            Some("folder-1")
        );

        Mock::given(method("GET"))
            .and(path("/drive/v3/files"))
            .and(query_param("pageSize", "100"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "nextPageToken": "next-2",
                "files": [{
                    "id": "f1",
                    "name": "Prompt A",
                    "modifiedTime": "2026-12-17T00:00:00Z",
                    "mimeType": "application/json"
                }]
            })))
            .mount(&server)
            .await;

        let page = client.list(&auth(), "folder-1", None).await.unwrap();
        assert_eq!(page.next_page_token.as_deref(), Some("next-2"));
        assert_eq!(page.files[0].id, "f1");

        Mock::given(method("GET"))
            .and(path("/drive/v3/files/f1"))
            .and(query_param("alt", "media"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "runSettings": {"model": "gemini-3.8-flash"},
                "chunkedPrompt": {"chunks": [{"role": "user", "text": "hi"}]}
            })))
            .mount(&server)
            .await;

        let prompt = client.read_prompt(&auth(), "f1").await.unwrap();
        assert_eq!(prompt.chunks[0].text.as_deref(), Some("hi"));

        Mock::given(method("POST"))
            .and(path("/upload/drive/v3/files"))
            .and(query_param("uploadType", "multipart"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "id": "f2",
                "name": "New Prompt",
                "modifiedTime": "2026-12-17T01:00:00Z",
                "mimeType": "application/json"
            })))
            .mount(&server)
            .await;

        let created = client
            .write_prompt(
                &auth(),
                None,
                "folder-1",
                "New Prompt",
                &FfiStudioPrompt {
                    title: "New".to_owned(),
                    system_instruction: None,
                    settings: FfiRunSettings::default(),
                    model: None,
                    chunks: Vec::new(),
                    extra_json: "{}".to_owned(),
                },
            )
            .await
            .unwrap();
        assert_eq!(created.id, "f2");

        Mock::given(method("PATCH"))
            .and(path("/drive/v3/files/f2"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({"id": "f2"})))
            .mount(&server)
            .await;
        client.rename(&auth(), "f2", "Renamed").await.unwrap();

        Mock::given(method("DELETE"))
            .and(path("/drive/v3/files/f2"))
            .respond_with(ResponseTemplate::new(204))
            .mount(&server)
            .await;
        client.delete(&auth(), "f2").await.unwrap();
    }

    #[tokio::test]
    async fn drive_filters_prompt_mimes_preserves_patch_mime_and_fills_title() {
        use wiremock::matchers::body_string_contains;

        let server = MockServer::start().await;
        let client = test_client(&server.uri());

        let expected_q = concat!(
            "'folder-9' in parents and trashed = false and ",
            "(mimeType = 'application/vnd.google-makersuite.prompt' or ",
            "mimeType = 'application/json')"
        );
        Mock::given(method("GET"))
            .and(path("/drive/v3/files"))
            .and(query_param("q", expected_q))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({ "files": [] })))
            .mount(&server)
            .await;
        let page = client.list(&auth(), "folder-9", None).await.unwrap();
        assert!(page.files.is_empty());

        Mock::given(method("GET"))
            .and(path("/drive/v3/files/p1"))
            .and(query_param("alt", "media"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "chunkedPrompt": {"chunks": [{"role": "user", "text": "hello"}]}
            })))
            .mount(&server)
            .await;
        Mock::given(method("GET"))
            .and(path("/drive/v3/files/p1"))
            .and(query_param("fields", "name"))
            .respond_with(
                ResponseTemplate::new(200).set_body_json(json!({ "name": "My Chat.json" })),
            )
            .mount(&server)
            .await;
        let prompt = client.read_prompt(&auth(), "p1").await.unwrap();
        assert_eq!(prompt.title, "My Chat");
        assert_eq!(strip_json_extension("日本語"), "日本語");
        assert_eq!(strip_json_extension(".json"), ".json");

        Mock::given(method("PATCH"))
            .and(path("/upload/drive/v3/files/p1"))
            .and(query_param("uploadType", "multipart"))
            .and(body_string_contains("{\"name\":\"Updated\"}"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "id": "p1",
                "name": "Updated",
                "modifiedTime": "2026-12-17T02:00:00Z",
                "mimeType": "application/vnd.google-makersuite.prompt"
            })))
            .mount(&server)
            .await;
        let updated = client
            .write_prompt(&auth(), Some("p1"), "folder-9", "Updated", &prompt)
            .await
            .unwrap();
        assert_eq!(
            updated.mime_type,
            "application/vnd.google-makersuite.prompt"
        );
        let received = server.received_requests().await.unwrap();
        let patch_req = received.last().unwrap();
        let patch_body = String::from_utf8_lossy(&patch_req.body);
        let first_part = patch_body.split("\r\n--aistudio_").next().unwrap_or("");
        assert!(!first_part.contains("mimeType"));
    }

    #[tokio::test]
    async fn drive_read_prompt_strips_bearer_across_cross_origin_redirect() {
        let api_server = MockServer::start().await;
        let dl_server = MockServer::start().await;
        let client = test_client(&api_server.uri());
        let dl_url = format!("{}/blob/p2", dl_server.uri());

        Mock::given(method("GET"))
            .and(path("/drive/v3/files/p2"))
            .and(query_param("alt", "media"))
            .respond_with(ResponseTemplate::new(302).insert_header("location", dl_url.as_str()))
            .mount(&api_server)
            .await;
        Mock::given(method("GET"))
            .and(path("/blob/p2"))
            .respond_with(
                ResponseTemplate::new(200).set_body_json(json!({ "title": "Redirected" })),
            )
            .mount(&dl_server)
            .await;

        let prompt = client.read_prompt(&auth(), "p2").await.unwrap();
        assert_eq!(prompt.title, "Redirected");
        let dl_reqs = dl_server.received_requests().await.unwrap();
        assert_eq!(dl_reqs.len(), 1);
        assert!(!dl_reqs[0].headers.contains_key("authorization"));

        let bad_auth = FfiAuthContext {
            api_key: None,
            drive_access_token: Some("tok-secret\u{200b}val".to_owned()),
        };
        let err = client.find_studio_folder(&bad_auth).await.unwrap_err();
        assert!(matches!(
            &err,
            CoreError::Unauthorized { detail } if !detail.contains("tok-secret")
        ));

        // Blank Location header on redirect fails immediately instead of looping 6 times.
        let s3 = MockServer::start().await;
        let cfg3 = Arc::new(crate::runtime::RuntimeConfig {
            drive_base_url: s3.uri(),
            max_retries: 0,
            ..Default::default()
        });
        let c3 = DriveClient::new(build_http_client(&cfg3).unwrap(), cfg3);
        Mock::given(method("GET"))
            .and(path("/drive/v3/files/p3"))
            .and(query_param("alt", "media"))
            .respond_with(ResponseTemplate::new(302).insert_header("location", "   "))
            .expect(1)
            .mount(&s3)
            .await;
        let redir_err = c3.read_prompt(&auth(), "p3").await.unwrap_err();
        assert!(
            matches!(&redir_err, CoreError::Internal { detail } if detail.contains("302")),
            "expected Internal 302, got {redir_err:?}"
        );

        // Explicit same-URL redirect also fails immediately instead of looping/retrying.
        let cfg4 = Arc::new(crate::runtime::RuntimeConfig {
            drive_base_url: s3.uri(),
            max_retries: 2,
            ..Default::default()
        });
        let c4 = DriveClient::new(build_http_client(&cfg4).unwrap(), cfg4);
        let same = "/drive/v3/files/p4?alt=media";
        Mock::given(method("GET"))
            .and(path("/drive/v3/files/p4"))
            .and(query_param("alt", "media"))
            .respond_with(ResponseTemplate::new(302).insert_header("location", same))
            .expect(1)
            .mount(&s3)
            .await;
        let self_err = c4.read_prompt(&auth(), "p4").await.unwrap_err();
        assert!(matches!(self_err, CoreError::Internal { detail } if detail.contains("302")));
    }

    #[tokio::test]
    async fn drive_write_preserves_part_extensions_and_rejects_unsafe_edits_before_io() {
        let server = MockServer::start().await;
        let client = test_client(&server.uri());
        let raw = json!({"chunkedPrompt": {"chunks": [{"role": "user", "parts": [
            {"futurePart": {"version": 1}},
            {"text": "hello", "futureText": true}
        ]}]}});
        let prompt = codec::parse_prompt_json(&raw.to_string()).unwrap();
        let mut edited = prompt.clone();
        edited.chunks[0].text = Some("changed".to_owned());
        for id in [None, Some("existing")] {
            let result = client
                .write_prompt(&auth(), id, "folder", "test.json", &edited)
                .await;
            assert!(matches!(result, Err(CoreError::BadRequest { .. })));
        }
        let raw_indexed = json!({"chunkedPrompt": {"chunks": [
            {"role": "user", "text": "first", "future": "one"},
            {"role": "model", "text": "second", "future": "two"}
        ]}});
        let mut moved = codec::parse_prompt_json(&raw_indexed.to_string()).unwrap();
        moved.chunks.swap(0, 1);
        for id in [None, Some("existing")] {
            let result = client
                .write_prompt(&auth(), id, "folder", "test.json", &moved)
                .await;
            assert!(matches!(result, Err(CoreError::BadRequest { .. })));
        }
        assert!(server.received_requests().await.unwrap().is_empty());

        for (verb, route) in [
            ("POST", "/upload/drive/v3/files"),
            ("PATCH", "/upload/drive/v3/files/existing"),
        ] {
            Mock::given(method(verb))
                .and(path(route))
                .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                    "id": "existing", "name": "test.json", "mimeType": "application/json"
                })))
                .expect(1)
                .mount(&server)
                .await;
        }
        client
            .write_prompt(&auth(), None, "folder", "test.json", &prompt)
            .await
            .unwrap();
        client
            .write_prompt(&auth(), Some("existing"), "folder", "test.json", &prompt)
            .await
            .unwrap();
        let requests = server.received_requests().await.unwrap();
        assert_eq!(requests.len(), 2);
        for req in requests {
            let body = String::from_utf8(req.body).unwrap();
            let future = body.find("futurePart").unwrap();
            let text = body.find("futureText").unwrap();
            assert!(future < text);
            assert!(!body.contains("_rawChunks"));
            assert!(!body.contains("_chunkBaselines"));
        }
    }

    #[tokio::test]
    async fn drive_write_prompt_retries_patch_only_not_post_create() {
        let server = MockServer::start().await;
        let client = test_client(&server.uri());
        let prompt = FfiStudioPrompt {
            title: "Idem".to_owned(),
            system_instruction: None,
            settings: FfiRunSettings::default(),
            model: None,
            chunks: Vec::new(),
            extra_json: "{}".to_owned(),
        };

        // POST create is non-idempotent: must NOT retry on 503.
        Mock::given(method("POST"))
            .and(path("/upload/drive/v3/files"))
            .and(query_param("uploadType", "multipart"))
            .respond_with(ResponseTemplate::new(503))
            .expect(1)
            .mount(&server)
            .await;
        let create_err = client
            .write_prompt(&auth(), None, "folder-1", "Idem.json", &prompt)
            .await
            .unwrap_err();
        assert!(matches!(create_err, CoreError::Network { .. }));

        // PATCH update targets an existing file_id: safe to retry once on 503.
        Mock::given(method("PATCH"))
            .and(path("/upload/drive/v3/files/f-existing"))
            .and(query_param("uploadType", "multipart"))
            .respond_with(ResponseTemplate::new(503))
            .up_to_n_times(1)
            .expect(1)
            .mount(&server)
            .await;
        Mock::given(method("PATCH"))
            .and(path("/upload/drive/v3/files/f-existing"))
            .and(query_param("uploadType", "multipart"))
            .respond_with(ResponseTemplate::new(200).set_body_json(json!({
                "id": "f-existing",
                "name": "Idem.json",
                "modifiedTime": "2026-12-18T00:00:00Z",
                "mimeType": "application/json"
            })))
            .expect(1)
            .mount(&server)
            .await;
        let updated = client
            .write_prompt(
                &auth(),
                Some("f-existing"),
                "folder-1",
                "Idem.json",
                &prompt,
            )
            .await
            .unwrap();
        assert_eq!(updated.id, "f-existing");
    }
}
