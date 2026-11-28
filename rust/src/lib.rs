//! LibreTV JNI 核心：Android TV 应用的内嵌引擎。
//!
//! 设计要点：
//! - 不监听任何端口、不依赖本地 HTTP。axum Router 仅作为进程内方法分发器，
//!   通过 tower::ServiceExt::oneshot 直接喂 Request，16 个 handler 零改造复用。
//! - 视频流单独走 streamOpen/streamRead/streamClose，由 Media3 DataSource 调用，
//!   复用 Rust 的 SSRF 校验、逐跳重定向与 Header 透传。
//! - 无登录、无访问验证：ensure_login 已改为无条件放行。

use std::{
    collections::HashMap,
    sync::{
        atomic::{AtomicU64, Ordering},
        Arc, Mutex, OnceLock,
    },
    time::Duration,
};

use axum::{
    body::{to_bytes, Body},
    http::{header, HeaderMap, HeaderValue, Method, Request, StatusCode},
    Router,
};
use jni::{
    objects::{JByteArray, JClass, JString},
    sys::{jbyte, jint, jlong, jstring},
    JNIEnv,
};
use serde_json::{json, Map, Value};
use tower::ServiceExt;

use crate::{config::Config, net::FetchOptions, state::AppState};

pub mod api;
pub mod auth;
pub mod cms;
pub mod config;
pub mod error;
pub mod m3u8;
pub mod net;
pub mod state;
pub mod store;
pub mod util;

static RUNTIME: OnceLock<tokio::runtime::Runtime> = OnceLock::new();
static STATE: OnceLock<Arc<AppState>> = OnceLock::new();
static ROUTER: OnceLock<Router> = OnceLock::new();
static STREAMS: OnceLock<Mutex<HashMap<u64, StreamHandle>>> = OnceLock::new();
static NEXT_STREAM: AtomicU64 = AtomicU64::new(1);

struct StreamHandle {
    response: reqwest::Response,
    #[allow(dead_code)]
    status: StatusCode,
    #[allow(dead_code)]
    headers: HeaderMap,
    finished: bool,
}

fn runtime() -> &'static tokio::runtime::Runtime {
    RUNTIME.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(4)
            .thread_name("libretv-rt")
            .enable_all()
            .build()
            .expect("创建 tokio runtime 失败")
    })
}

fn state() -> Option<&'static Arc<AppState>> {
    STATE.get()
}

fn jstr(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s)
        .map(|v| v.to_str().map(|t| t.to_string()).unwrap_or_else(|_| v.to_string_lossy().to_string()))
        .unwrap_or_default()
}

fn ret_string(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s)
        .map(|v| v.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn err_json(msg: &str) -> String {
    json!({ "status": 0, "body": msg }).to_string()
}

/// 初始化引擎。dataDir 为应用私有目录（context.filesDir.absolutePath）。
#[no_mangle]
pub extern "system" fn Java_com_libretv_tv_core_Libretv_nativeInit(
    mut env: JNIEnv,
    _class: JClass,
    data_dir: JString,
) -> jstring {
    let dir = jstr(&mut env, &data_dir);
    if dir.is_empty() {
        return ret_string(&mut env, &err_json("dataDir 为空"));
    }

    // 自用版：无密码、无访问验证
    std::env::set_var("PASSWORD", "");
    std::env::set_var("DATA_DIR", &dir);

    let rt = runtime();
    let init_result = rt.block_on(async {
        let cfg = Config::from_env();
        let st = AppState::new(cfg);
        let router = api::router(st.clone());
        (st, router)
    });

    let (st, router) = init_result;
    let _ = STATE.set(Arc::new(st));
    let _ = ROUTER.set(router);
    let _ = STREAMS.set(Mutex::new(HashMap::new()));

    let version = STATE
        .get()
        .map(|s| s.cfg.version.clone())
        .unwrap_or_default();
    ret_string(
        &mut env,
        &json!({ "status": 200, "body": json!({ "ok": true, "version": version }).to_string() })
            .to_string(),
    )
}

/// 通用业务调用。
/// method: 方法名；params: JSON 对象字符串。
/// 返回: { "status": number, "body": string }，body 为原始响应文本（可能是 NDJSON）。
#[no_mangle]
pub extern "system" fn Java_com_libretv_tv_core_Libretv_nativeCall(
    mut env: JNIEnv,
    _class: JClass,
    method: JString,
    params: JString,
) -> jstring {
    let method = jstr(&mut env, &method);
    let params_raw = jstr(&mut env, &params);

    let mut params: Map<String, Value> = serde_json::from_str(&params_raw)
        .map_err(|_| ())
        .unwrap_or_default();

    // 抽出内部标记（以下划线开头）
    let section = params.remove("_section").and_then(|v| v.as_str().map(str::to_string));
    let stream = params
        .remove("_stream")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    // _body: 调用方已序列化好的完整 JSON body，直接透传
    let raw_body = params.remove("_body").and_then(|v| v.as_str().map(str::to_string));

    let spec = match method_spec(&method, section.as_deref(), stream) {
        Some(s) => s,
        None => return ret_string(&mut env, &err_json(&format!("未知方法: {}", method))),
    };

    let (uri, body) = match build_request(&spec, &params, raw_body.as_deref()) {
        Ok(v) => v,
        Err(e) => return ret_string(&mut env, &err_json(&e)),
    };

    let router = match ROUTER.get() {
        Some(r) => r.clone(),
        None => return ret_string(&mut env, &err_json("引擎未初始化")),
    };

    let rt = runtime();
    let result = rt.block_on(async {
        let req = Request::builder()
            .method(spec.method)
            .uri(&uri)
            .header(header::CONTENT_TYPE, "application/json")
            .body(if spec.has_body {
                Body::from(body)
            } else {
                Body::empty()
            })
            .map_err(|e| e.to_string())?;
        let resp = router.oneshot(req).await.map_err(|e| e.to_string())?;
        let status = resp.status().as_u16();
        let bytes = to_bytes(resp.into_body(), 32 * 1024 * 1024)
            .await
            .map_err(|e| e.to_string())?;
        Ok::<_, String>((status, String::from_utf8_lossy(&bytes).to_string()))
    });

    match result {
        Ok((status, body_text)) => ret_string(
            &mut env,
            &json!({ "status": status, "body": body_text }).to_string(),
        ),
        Err(e) => ret_string(&mut env, &err_json(&e)),
    }
}

struct MethodSpec {
    method: Method,
    path: String,
    /// 参数为 query 还是 body
    as_query: bool,
    has_body: bool,
}

fn method_spec(name: &str, section: Option<&str>, stream: bool) -> Option<MethodSpec> {
    let s = if stream { "1" } else { "" };
    let q = |p: &str| -> Option<MethodSpec> {
        Some(MethodSpec {
            method: Method::GET,
            path: if s.is_empty() {
                p.to_string()
            } else {
                format!("{}?stream={}", p, s)
            },
            as_query: true,
            has_body: false,
        })
    };
    let b = |m: Method, p: &str| -> Option<MethodSpec> {
        Some(MethodSpec {
            method: m,
            path: p.to_string(),
            as_query: false,
            has_body: true,
        })
    };

    match name {
        "status" => q("/api/status"),
        "search" => {
            let mut sp = MethodSpec {
                method: Method::POST,
                path: "/api/search".into(),
                as_query: false,
                has_body: true,
            };
            if stream {
                sp.path.push_str("?stream=1");
            }
            Some(sp)
        }
        "detail" => q("/api/detail"),
        "sourceTest" => b(Method::POST, "/api/source/test"),
        "quality" => {
            let mut sp = MethodSpec {
                method: Method::POST,
                path: "/api/quality".into(),
                as_query: false,
                has_body: true,
            };
            if stream {
                sp.path.push_str("?stream=1");
            }
            Some(sp)
        }
        "douban" => q("/api/douban"),
        "bangumi" => q("/api/bangumi/calendar"),
        "hotList" => q("/api/hot-list"),
        "sourceList" => q("/api/source-list"),
        "publish" => b(Method::POST, "/api/publish"),
        "livePlaylist" => q("/api/live/playlist"),
        "liveEpg" => q("/api/live/epg"),
        "liveProbe" => {
            let mut sp = MethodSpec {
                method: Method::POST,
                path: "/api/live/probe".into(),
                as_query: false,
                has_body: true,
            };
            if stream {
                sp.path.push_str("?stream=1");
            }
            Some(sp)
        }
        "dataAll" => q("/api/data"),
        "dataUpsert" => section.map(|s| MethodSpec {
            method: Method::PUT,
            path: format!("/api/data/{}", s),
            as_query: false,
            has_body: true,
        }),
        "dataRemove" => section.map(|s| MethodSpec {
            method: Method::DELETE,
            path: format!("/api/data/{}", s),
            as_query: false,
            has_body: true,
        }),
        _ => None,
    }
}

fn build_request(
    spec: &MethodSpec,
    params: &Map<String, Value>,
    raw_body: Option<&str>,
) -> Result<(String, String), String> {
    let mut body = "{}".to_string();
    let uri = if spec.as_query {
        let mut pairs = Vec::new();
        for (k, v) in params {
            let val = match v {
                Value::String(s) => s.clone(),
                Value::Null => continue,
                other => other.to_string(),
            };
            pairs.push(format!("{}={}", urlencoding(k), urlencoding(&val)));
        }
        if pairs.is_empty() {
            spec.path.clone()
        } else {
            let sep = if spec.path.contains('?') { "&" } else { "?" };
            format!("{}{}{}", spec.path, sep, pairs.join("&"))
        }
    } else {
        body = raw_body
            .map(|s| s.to_string())
            .unwrap_or_else(|| serde_json::Value::Object(params.clone()).to_string());
        spec.path.clone()
    };
    Ok((uri, body))
}

fn urlencoding(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char)
            }
            _ => out.push_str(&format!("%{:02X}", b)),
        }
    }
    out
}

/// 打开视频流。headersJson: { "user-agent": ..., "referer": ..., "range": ..., ... }
/// 返回句柄（>0），失败返回 0。
#[no_mangle]
pub extern "system" fn Java_com_libretv_tv_core_Libretv_nativeStreamOpen(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    headers_json: JString,
) -> jlong {
    let url = jstr(&mut env, &url);
    let headers_raw = jstr(&mut env, &headers_json);
    let headers: Map<String, Value> = serde_json::from_str(&headers_raw).unwrap_or_default();

    let st = match state() {
        Some(s) => s,
        None => return 0,
    };

    let mut opts = FetchOptions::default()
        .with_timeout(st.cfg.request_timeout.as_millis() as u64)
        .header("user-agent", &st.cfg.user_agent);
    for (k, v) in &headers {
        if let Some(val) = v.as_str() {
            opts = opts.header(k.as_str(), val);
        }
    }
    // 直播长连接：只等响应头，body 不限时
    opts = opts.allow_private(false);

    let rt = runtime();
    let result = rt.block_on(async { st.upstream.fetch(&url, &opts).await });
    let fetch = match result {
        Ok(f) => f,
        Err(e) => {
            tracing::warn!("streamOpen 失败 {}: {}", url, e);
            return 0;
        }
    };

    let handle = NEXT_STREAM.fetch_add(1, Ordering::Relaxed) + 1;
    let streams = STREAMS.get_or_init(|| Mutex::new(HashMap::new()));
    if let Ok(mut map) = streams.lock() {
        map.insert(
            handle,
            StreamHandle {
                response: fetch.response,
                status: fetch.status,
                headers: fetch.headers,
                finished: false,
            },
        );
        handle as jlong
    } else {
        0
    }
}

/// 从流中读取数据。返回 -1 表示已读完，0 表示暂时无数据（调用方稍后重试）。
#[no_mangle]
pub extern "system" fn Java_com_libretv_tv_core_Libretv_nativeStreamRead(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    buffer: JByteArray,
    offset: jint,
    length: jint,
) -> jint {
    if handle <= 0 || length <= 0 {
        return -1;
    }
    let streams = match STREAMS.get() {
        Some(s) => s,
        None => return -1,
    };
    let mut map = match streams.lock() {
        Ok(m) => m,
        Err(_) => return -1,
    };
    let stream = match map.get_mut(&(handle as u64)) {
        Some(s) => s,
        None => return -1,
    };
    if stream.finished {
        return -1;
    }

    let rt = runtime();
    let chunk = rt.block_on(async { stream.response.chunk().await });
    match chunk {
        Ok(Some(bytes)) => {
            let n = bytes.len().min(length as usize);
            let signed: Vec<jbyte> = bytes[..n].iter().map(|b| *b as jbyte).collect();
            if env.set_byte_array_region(&buffer, offset as jsize, &signed).is_err() {
                return -1;
            }
            n as jint
        }
        Ok(None) => {
            stream.finished = true;
            -1
        }
        Err(e) => {
            tracing::warn!("streamRead 失败: {}", e);
            stream.finished = true;
            -1
        }
    }
}

type jsize = jint;

/// 关闭流，释放上游连接。
#[no_mangle]
pub extern "system" fn Java_com_libretv_tv_core_Libretv_nativeStreamClose(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if let Some(streams) = STREAMS.get() {
        if let Ok(mut map) = streams.lock() {
            map.remove(&(handle as u64));
        }
    }
}

/// 关闭引擎（通常不需要调用，进程退出时自动释放）。
#[no_mangle]
pub extern "system" fn Java_com_libretv_tv_core_Libretv_nativeShutdown(_env: JNIEnv, _class: JClass) {
    if let Some(streams) = STREAMS.get() {
        if let Ok(mut map) = streams.lock() {
            map.clear();
        }
    }
}
