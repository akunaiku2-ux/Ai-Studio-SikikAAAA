#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use std::future::Future;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use tokio::runtime::{Builder, Handle, Runtime};
use tokio::task::JoinHandle;

use crate::error::{CoreError, CoreResult};

pub const DEFAULT_GEMINI_BASE_URL: &str = "https://generativelanguage.googleapis.com";
pub const DEFAULT_GEMINI_WS_BASE_URL: &str = "wss://generativelanguage.googleapis.com";
pub const DEFAULT_DRIVE_BASE_URL: &str = "https://www.googleapis.com";
pub const DEFAULT_UPLOAD_CHUNK_BYTES: usize = 8 * 1024 * 1024;

static RUNTIME: OnceLock<Runtime> = OnceLock::new();
static RUNTIME_INIT_LOCK: Mutex<()> = Mutex::new(());
static JITTER_COUNTER: AtomicU64 = AtomicU64::new(1);

#[derive(Debug, Clone)]
pub struct RuntimeConfig {
    pub gemini_base_url: String,
    pub gemini_ws_base_url: String,
    pub drive_base_url: String,
    pub max_retries: usize,
    pub retry_base_delay: Duration,
    pub retry_max_delay: Duration,
    pub poll_initial_delay: Duration,
    pub poll_max_delay: Duration,
    pub poll_timeout: Duration,
    pub upload_chunk_bytes: usize,
    pub ws_ping_interval: Duration,
    pub ws_max_reconnects: usize,
    pub request_timeout: Duration,
    pub connect_timeout: Duration,
}

impl Default for RuntimeConfig {
    fn default() -> Self {
        Self {
            gemini_base_url: DEFAULT_GEMINI_BASE_URL.to_owned(),
            gemini_ws_base_url: DEFAULT_GEMINI_WS_BASE_URL.to_owned(),
            drive_base_url: DEFAULT_DRIVE_BASE_URL.to_owned(),
            max_retries: 2,
            retry_base_delay: Duration::from_millis(250),
            retry_max_delay: Duration::from_secs(30),
            poll_initial_delay: Duration::from_secs(2),
            poll_max_delay: Duration::from_secs(15),
            poll_timeout: Duration::from_secs(600),
            upload_chunk_bytes: DEFAULT_UPLOAD_CHUNK_BYTES,
            ws_ping_interval: Duration::from_secs(30),
            ws_max_reconnects: 3,
            request_timeout: Duration::from_secs(120),
            connect_timeout: Duration::from_secs(20),
        }
    }
}

#[allow(deprecated)]
fn ring_provider() -> rustls::crypto::CryptoProvider {
    // ADR-002: ring avoids aws-lc-rs CMake/NDK build overhead and symbol bloat on Android.
    rustls::crypto::ring::default_provider()
}

pub fn install_crypto_provider() {
    let _ = ring_provider().install_default();
}

struct AbortOnDrop<T>(JoinHandle<T>);

impl<T> Drop for AbortOnDrop<T> {
    fn drop(&mut self) {
        self.0.abort();
    }
}

/// Returns a handle to the single process-wide, thread-bounded Tokio runtime.
pub fn handle() -> CoreResult<Handle> {
    if let Some(rt) = RUNTIME.get() {
        return Ok(rt.handle().clone());
    }
    let _guard = RUNTIME_INIT_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(rt) = RUNTIME.get() {
        return Ok(rt.handle().clone());
    }
    install_crypto_provider();
    let rt = Builder::new_multi_thread()
        .worker_threads(2)
        .max_blocking_threads(4)
        .thread_name("aistudio-core-rt")
        .enable_all()
        .build()
        .map_err(|e| CoreError::Internal {
            detail: format!("failed to start tokio runtime: {e}"),
        })?;
    let _ = RUNTIME.set(rt);
    RUNTIME
        .get()
        .map(|r| r.handle().clone())
        .ok_or_else(|| CoreError::Internal {
            detail: "tokio runtime unavailable after initialization".to_owned(),
        })
}

/// Spawns `fut` onto the shared bounded Tokio runtime and awaits its result.
/// Dropping the returned future aborts the spawned task so caller cancellation stops in-flight
/// network calls and prevents orphaned background polls or WebSocket handshakes.
pub async fn run_on_runtime<F, T>(fut: F) -> CoreResult<T>
where
    F: Future<Output = CoreResult<T>> + Send + 'static,
    T: Send + 'static,
{
    let h = handle()?;
    let mut guard = AbortOnDrop(h.spawn(fut));
    (&mut guard.0).await.map_err(|e| {
        if e.is_cancelled() {
            CoreError::Cancelled {
                partial_text: String::new(),
            }
        } else {
            CoreError::Internal {
                detail: format!("background task failed: {e}"),
            }
        }
    })?
}

pub fn build_tls_config() -> CoreResult<rustls::ClientConfig> {
    install_crypto_provider();
    let roots = rustls::RootCertStore::from_iter(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    let mut cfg = rustls::ClientConfig::builder_with_provider(Arc::new(ring_provider()))
        .with_safe_default_protocol_versions()
        .map_err(|e| CoreError::Internal {
            detail: format!("tls protocol configuration failed: {e}"),
        })?
        .with_root_certificates(roots)
        .with_no_client_auth();
    cfg.alpn_protocols = vec![b"h2".to_vec(), b"http/1.1".to_vec()];
    Ok(cfg)
}

pub fn build_http_client(cfg: &RuntimeConfig) -> CoreResult<reqwest::Client> {
    let tls = build_tls_config()?;
    // Follow up to 10 same-origin redirects automatically, but stop on cross-origin redirects so
    // custom auth headers such as `x-goog-api-key` are never forwarded to third-party hosts.
    let redirect_policy = reqwest::redirect::Policy::custom(|attempt| {
        if attempt.previous().len() >= 10 {
            return attempt.error("too many redirects");
        }
        if let Some(prev) = attempt.previous().last() {
            let next = attempt.url();
            let same_origin = prev.scheme() == next.scheme()
                && prev.host_str().is_some()
                && prev.host_str() == next.host_str()
                && prev.port_or_known_default() == next.port_or_known_default();
            let is_self_loop = next == prev && attempt.status() != reqwest::StatusCode::SEE_OTHER;
            if !same_origin
                || is_self_loop
                || !next.username().is_empty()
                || next.password().is_some()
            {
                return attempt.stop();
            }
        }
        attempt.follow()
    });
    reqwest::Client::builder()
        .tls_backend_preconfigured(tls)
        .redirect(redirect_policy)
        .connect_timeout(cfg.connect_timeout)
        .pool_max_idle_per_host(4)
        .pool_idle_timeout(Duration::from_secs(60))
        .tcp_keepalive(Duration::from_secs(30))
        .user_agent("AiStudioMobile/0.1 (Android; aistudio_core)")
        .build()
        .map_err(|e| CoreError::Internal {
            detail: format!("failed to build http client: {e}"),
        })
}

/// Reads the response body as UTF-8 text after checking the HTTP status first so truncated
/// non-2xx error bodies preserve their status code and `Retry-After` header.
pub(crate) async fn read_response_text(resp: reqwest::Response) -> CoreResult<String> {
    let status = resp.status();
    if !status.is_success() {
        let headers = resp.headers().clone();
        let text = resp.text().await.unwrap_or_default();
        return Err(CoreError::from_http(status, &headers, &text));
    }
    resp.text().await.map_err(CoreError::from_reqwest)
}

/// Retries transient failures with exponential backoff and deterministic-entropy jitter.
pub async fn with_retry<F, Fut, T>(cfg: &RuntimeConfig, mut op: F) -> CoreResult<T>
where
    F: FnMut() -> Fut,
    Fut: Future<Output = CoreResult<T>>,
{
    let mut attempt = 0usize;
    loop {
        match op().await {
            Ok(val) => return Ok(val),
            Err(err) if attempt < cfg.max_retries && err.is_retryable() => {
                let delay = compute_retry_delay(cfg, attempt, &err);
                attempt += 1;
                tokio::time::sleep(delay).await;
            }
            Err(err) => return Err(err),
        }
    }
}

pub(crate) fn compute_retry_delay(
    cfg: &RuntimeConfig,
    attempt: usize,
    err: &CoreError,
) -> Duration {
    if let CoreError::RateLimited {
        retry_after_seconds: Some(secs),
    } = err
    {
        if *secs >= 0 {
            return Duration::from_secs(*secs as u64).min(cfg.retry_max_delay);
        }
    }
    let shift = attempt.min(10) as u32;
    let base_ms = u64::try_from(cfg.retry_base_delay.as_millis()).unwrap_or(u64::MAX);
    let exp_ms = base_ms.saturating_mul(1u64 << shift);
    let max_ms = u64::try_from(cfg.retry_max_delay.as_millis()).unwrap_or(u64::MAX);
    let capped = exp_ms.min(max_ms).max(1);
    let jitter_ratio = pseudo_unit_f64();
    let jittered = ((capped as f64) * (0.5 + jitter_ratio * 0.5)) as u64;
    Duration::from_millis(jittered.max(1))
}

fn pseudo_unit_f64() -> f64 {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.subsec_nanos() as u64)
        .unwrap_or(0);
    let seq = JITTER_COUNTER.fetch_add(1, Ordering::Relaxed);
    let mut x = nanos ^ seq.wrapping_mul(0x9E37_79B9_7F4A_7C15);
    x ^= x >> 30;
    x = x.wrapping_mul(0xBF58_476D_1CE4_E5B9);
    x ^= x >> 27;
    x = x.wrapping_mul(0x94D0_49BB_1331_11EB);
    x ^= x >> 31;
    (x >> 11) as f64 / ((1u64 << 53) as f64)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_preconfigured_rustls_client() {
        let client = build_http_client(&RuntimeConfig::default());
        assert!(client.is_ok());
    }

    #[test]
    fn retry_respects_retry_after_and_caps() {
        let cfg = RuntimeConfig {
            retry_max_delay: Duration::from_secs(10),
            ..Default::default()
        };
        let d = compute_retry_delay(
            &cfg,
            0,
            &CoreError::RateLimited {
                retry_after_seconds: Some(3),
            },
        );
        assert_eq!(d, Duration::from_secs(3));
        let capped = compute_retry_delay(
            &cfg,
            0,
            &CoreError::RateLimited {
                retry_after_seconds: Some(999),
            },
        );
        assert_eq!(capped, Duration::from_secs(10));
    }

    #[test]
    fn runtime_is_singleton() {
        let h1 = handle().unwrap();
        let h2 = handle().unwrap();
        assert_eq!(h1.id(), h2.id());
    }

    #[tokio::test]
    async fn run_on_runtime_aborts_task_when_dropped() {
        let started = Arc::new(tokio::sync::Notify::new());
        let dropped = Arc::new(tokio::sync::Notify::new());
        let started_c = Arc::clone(&started);
        let dropped_c = Arc::clone(&dropped);

        struct DropFlag(Arc<tokio::sync::Notify>);
        impl Drop for DropFlag {
            fn drop(&mut self) {
                self.0.notify_one();
            }
        }

        let fut = run_on_runtime(async move {
            let _flag = DropFlag(dropped_c);
            started_c.notify_one();
            tokio::time::sleep(Duration::from_secs(60)).await;
            Ok(())
        });
        let caller = tokio::spawn(fut);
        started.notified().await;
        caller.abort();
        let _ = caller.await;
        tokio::time::timeout(Duration::from_secs(2), dropped.notified())
            .await
            .expect("spawned runtime task must be aborted when caller future is dropped");
    }

    #[tokio::test]
    async fn read_response_text_preserves_http_error_status_on_truncated_body() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            let responses = [
                "HTTP/1.1 401 Unauthorized\r\nContent-Length: 500\r\nConnection: close\r\n\r\n{\"e",
                "HTTP/1.1 429 Too Many Requests\r\nRetry-After: 42\r\nContent-Length: 500\r\n\
                 Connection: close\r\n\r\n{",
                "HTTP/1.1 200 OK\r\nContent-Length: 500\r\nConnection: close\r\n\r\n{\"ok",
            ];
            for raw in responses {
                let (mut sock, _) = listener.accept().await.unwrap();
                let mut buf = [0u8; 1024];
                let mut seen = Vec::new();
                loop {
                    let n = sock.read(&mut buf).await.unwrap();
                    if n == 0 {
                        break;
                    }
                    seen.extend_from_slice(&buf[..n]);
                    if seen.windows(4).any(|w| w == b"\r\n\r\n") {
                        break;
                    }
                }
                sock.write_all(raw.as_bytes()).await.unwrap();
            }
        });

        let http = build_http_client(&RuntimeConfig::default()).unwrap();
        let url = format!("http://{addr}/test");

        let r1 = http.get(&url).send().await.unwrap();
        let e1 = read_response_text(r1).await.unwrap_err();
        assert!(matches!(e1, CoreError::Unauthorized { .. }));

        let r2 = http.get(&url).send().await.unwrap();
        let e2 = read_response_text(r2).await.unwrap_err();
        assert!(matches!(
            e2,
            CoreError::RateLimited {
                retry_after_seconds: Some(42),
            }
        ));

        let r3 = http.get(&url).send().await.unwrap();
        let e3 = read_response_text(r3).await.unwrap_err();
        assert!(matches!(e3, CoreError::Network { .. }));

        server.await.unwrap();
    }
}
