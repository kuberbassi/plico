use super::{ai_safety, constant_time_eq, now, require, Result, Snapshot, Store, WRITES};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use reqwest::blocking::Client;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{
    io::{Read, Write},
    net::TcpListener,
    time::{Duration, Instant},
};
use url::Url;
use uuid::Uuid;

const DRIVE: &str = "https://www.googleapis.com/drive/v3/files";
const UPLOAD: &str = "https://www.googleapis.com/upload/drive/v3/files";
const TOKEN: &str = "https://oauth2.googleapis.com/token";
const MAX_SYNC_BYTES: usize = 25 * 1024 * 1024;
static SYNC: std::sync::Mutex<()> = std::sync::Mutex::new(());

fn sanitize_device_id(raw: &str) -> String {
    let clean: String = raw
        .trim()
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
        .take(64)
        .collect();
    if clean.is_empty() {
        Uuid::new_v4().to_string()
    } else {
        clean
    }
}

fn validate_drive_file_id(file_id: &str) -> Result<&str> {
    let trimmed = file_id.trim();
    if trimmed.len() < 8
        || trimmed.len() > 128
        || !trimmed
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    {
        return Err("Invalid Google Drive file identifier".into());
    }
    Ok(trimmed)
}

fn client() -> Result<Client> {
    Ok(Client::builder()
        .connect_timeout(Duration::from_secs(10))
        .timeout(Duration::from_secs(60))
        .build()?)
}

const MAX_EMBED_THUMB_BYTES: usize = 1536 * 1024;

fn cache_thumbnail(store: &Store, http: &Client, image_url: &str) -> Option<String> {
    let parsed = Url::parse(image_url).ok()?;
    if parsed.scheme() != "https" {
        return None;
    }
    let host = parsed.host_str()?;
    if is_blocked_host(host) {
        return None;
    }
    let mut resp = http.get(parsed.as_str()).send().ok()?;
    if !resp.status().is_success() {
        return None;
    }
    if let Some(final_host) = resp.url().host_str() {
        if is_blocked_host(final_host) {
            return None;
        }
    }
    let content_type = resp
        .headers()
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("")
        .split(';')
        .next()
        .unwrap_or("")
        .trim()
        .to_ascii_lowercase();
    let ext = match content_type.as_str() {
        "image/jpeg" | "image/jpg" => "jpg",
        "image/png" => "png",
        "image/webp" => "webp",
        "image/gif" => "gif",
        _ => return None,
    };
    let mut buf = Vec::with_capacity(64 * 1024);
    resp.by_ref()
        .take((MAX_EMBED_THUMB_BYTES + 1) as u64)
        .read_to_end(&mut buf)
        .ok()?;
    if buf.is_empty() || buf.len() > MAX_EMBED_THUMB_BYTES {
        return None;
    }
    let saved = store.save_attachment_bytes(ext, &buf).ok()?;
    Some(format!("attachment:{saved}"))
}

pub fn link_preview(store: &Store, args: &Value) -> Result<Value> {
    let raw_url = require(args, "url")?;
    let parsed = Url::parse(raw_url.trim()).map_err(|_| "Invalid URL")?;
    if !matches!(parsed.scheme(), "http" | "https") {
        return Err("Only http and https URLs are supported".into());
    }
    let host = parsed.host_str().ok_or("URL is missing a host")?;
    // Block loopback, private, and link-local addresses to prevent SSRF.
    if is_blocked_host(host) {
        return Err("Local or private network URLs cannot be previewed".into());
    }
    let clean_url = parsed.as_str().to_owned();
    let http = Client::builder()
        .connect_timeout(Duration::from_secs(5))
        .timeout(Duration::from_secs(7))
        .user_agent("Mozilla/5.0 (compatible; Plico/1.0)")
        .redirect(reqwest::redirect::Policy::limited(4))
        .build()?;

    let host_lc = host.to_ascii_lowercase();
    let host_clean = host_lc.strip_prefix("www.").unwrap_or(&host_lc);

    // YouTube oEmbed gives reliable title, channel name, and thumbnail without scraping.
    if host_clean == "youtu.be" || host_clean.ends_with("youtube.com") {
        let mut oembed = Url::parse("https://www.youtube.com/oembed")?;
        oembed
            .query_pairs_mut()
            .append_pair("url", &clean_url)
            .append_pair("format", "json");
        if let Ok(resp) = http.get(oembed).send() {
            if resp.status().is_success() {
                if let Ok(data) = resp.json::<Value>() {
                    let title = data["title"].as_str().unwrap_or("").trim().to_owned();
                    let author = data["author_name"].as_str().unwrap_or("").trim().to_owned();
                    let thumb = data["thumbnail_url"]
                        .as_str()
                        .filter(|s| s.starts_with("https://"))
                        .unwrap_or("")
                        .to_owned();
                    if !title.is_empty() {
                        let cached_image = if thumb.is_empty() {
                            String::new()
                        } else {
                            cache_thumbnail(store, &http, &thumb).unwrap_or(thumb)
                        };
                        return Ok(json!({
                            "url": clean_url,
                            "title": title,
                            "description": author,
                            "image": cached_image,
                            "site": "YouTube",
                        }));
                    }
                }
            }
        }
    }

    let mut resp = http.get(&clean_url).send()?.error_for_status()?;
    if let Some(final_host) = resp.url().host_str() {
        if is_blocked_host(final_host) {
            return Err("Redirected to a blocked private host".into());
        }
    }
    let mut buf = Vec::with_capacity(64 * 1024);
    resp.by_ref()
        .take(256 * 1024)
        .read_to_end(&mut buf)?;
    let html = String::from_utf8_lossy(&buf);

    let title = extract_meta(&html, "og:title")
        .or_else(|| extract_meta(&html, "twitter:title"))
        .or_else(|| extract_title(&html))
        .unwrap_or_default();
    let description = extract_meta(&html, "og:description")
        .or_else(|| extract_meta(&html, "twitter:description"))
        .or_else(|| extract_meta(&html, "description"))
        .unwrap_or_default();
    let image = extract_meta(&html, "og:image")
        .or_else(|| extract_meta(&html, "twitter:image"))
        .and_then(|src| {
            let resolved = parsed.join(src.trim()).ok()?;
            (resolved.scheme() == "https").then(|| resolved.to_string())
        })
        .unwrap_or_default();
    let image = if image.is_empty() {
        String::new()
    } else {
        cache_thumbnail(store, &http, &image).unwrap_or(image)
    };
    let site = extract_meta(&html, "og:site_name")
        .unwrap_or_else(|| host_clean.to_owned());

    Ok(json!({
        "url": clean_url,
        "title": truncate_chars(&decode_html_entities(&title), 140),
        "description": truncate_chars(&decode_html_entities(&description), 220),
        "image": image,
        "site": truncate_chars(&decode_html_entities(&site), 48),
    }))
}

fn is_blocked_host(host: &str) -> bool {
    let trimmed = host.trim_matches(['[', ']']).to_ascii_lowercase();
    if trimmed == "localhost" || trimmed.ends_with(".local") || trimmed.ends_with(".internal") {
        return true;
    }
    if let Ok(ip) = trimmed.parse::<std::net::IpAddr>() {
        return match ip {
            std::net::IpAddr::V4(v4) => {
                v4.is_loopback()
                    || v4.is_private()
                    || v4.is_link_local()
                    || v4.is_unspecified()
                    || v4.is_multicast()
                    || (v4.octets()[0] == 100 && (v4.octets()[1] & 0xC0) == 64)
            }
            std::net::IpAddr::V6(v6) => {
                v6.is_loopback()
                    || v6.is_unspecified()
                    || v6.is_multicast()
                    || (v6.segments()[0] & 0xFE00) == 0xFC00
                    || (v6.segments()[0] & 0xFFC0) == 0xFE80
            }
        };
    }
    false
}

fn extract_meta(html: &str, name: &str) -> Option<String> {
    let target = name.to_ascii_lowercase();
    let mut rest = html;
    while let Some(idx) = rest.to_ascii_lowercase().find("<meta") {
        let after = &rest[idx + 5..];
        let Some(end) = after.find('>') else { break };
        let tag = &after[..end];
        let tag_lc = tag.to_ascii_lowercase();
        let has_key = ["property", "name"].iter().any(|attr| {
            extract_attr(&tag_lc, attr).is_some_and(|v| v.trim() == target)
        });
        if has_key {
            if let Some(content) = extract_attr(tag, "content") {
                let clean = content.trim();
                if !clean.is_empty() {
                    return Some(clean.to_owned());
                }
            }
        }
        rest = &after[end + 1..];
    }
    None
}

fn extract_attr(tag: &str, attr: &str) -> Option<String> {
    let lower = tag.to_ascii_lowercase();
    let mut search = 0usize;
    while let Some(rel) = lower[search..].find(attr) {
        let pos = search + rel;
        let before_ok = pos == 0 || tag.as_bytes()[pos - 1].is_ascii_whitespace();
        let after_pos = pos + attr.len();
        if before_ok && lower[after_pos..].trim_start().starts_with('=') {
            let eq_idx = after_pos + lower[after_pos..].find('=')? + 1;
            let val_part = tag[eq_idx..].trim_start();
            let first = val_part.chars().next()?;
            if first == '"' || first == '\'' {
                let inner = &val_part[1..];
                let end = inner.find(first)?;
                return Some(inner[..end].to_owned());
            }
            let end = val_part.find(char::is_whitespace).unwrap_or(val_part.len());
            return Some(val_part[..end].to_owned());
        }
        search = after_pos;
    }
    None
}

fn extract_title(html: &str) -> Option<String> {
    let lower = html.to_ascii_lowercase();
    let start = lower.find("<title")?;
    let open_end = lower[start..].find('>')? + start + 1;
    let close = lower[open_end..].find("</title>")? + open_end;
    let raw = html[open_end..close].trim();
    (!raw.is_empty()).then(|| raw.to_owned())
}

fn decode_html_entities(input: &str) -> String {
    input
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&#x27;", "'")
        .replace("&nbsp;", " ")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn truncate_chars(input: &str, max_chars: usize) -> String {
    let count = input.chars().count();
    if count <= max_chars {
        input.to_owned()
    } else {
        let mut out: String = input.chars().take(max_chars.saturating_sub(3)).collect();
        out.push_str("...");
        out
    }
}

fn run_gemini_checked(store: &Store, args: &Value) -> Result<ai_safety::AiReviewResult> {
    let key = store
        .setting("gemini_key")?
        .filter(|s| !s.is_empty())
        .ok_or("Add a Gemini API key in Settings")?;
    let model = store
        .setting("gemini_model")?
        .unwrap_or_else(|| "gemini-3.1-flash-lite".into());
    if !model
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '.')
    {
        return Err("Invalid Gemini model".into());
    }
    let original = require(args, "text")?;
    ai_safety::validate_input(&original)?;
    let mode = ai_safety::AiMode::parse(args["mode"].as_str().unwrap_or("format"));
    let body = ai_safety::build_request_body(mode, &original);

    let resp = client()?
        .post(format!(
            "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
        ))
        .header("x-goog-api-key", key)
        .json(&body)
        .send()
        .map_err(|e| {
            if e.is_timeout() {
                "Gemini took too long to respond. Your note was left untouched.".to_owned()
            } else {
                "Couldn't reach Gemini. Check your connection and try again.".to_owned()
            }
        })?;
    let status = resp.status();
    if !status.is_success() {
        return Err(ai_safety::map_http_error(status.as_u16()).into());
    }
    let response: Value = resp.json()?;
    let candidate = response["candidates"]
        .as_array()
        .and_then(|c| c.first())
        .ok_or("Gemini returned no text. Your note was left untouched.")?;
    ai_safety::check_finish_reason(candidate)?;
    let parts = candidate["content"]["parts"]
        .as_array()
        .ok_or("Gemini returned no text. Your note was left untouched.")?;
    let text = parts
        .iter()
        .filter(|p| p["thought"] != true)
        .filter_map(|p| p["text"].as_str())
        .collect::<Vec<_>>()
        .join("");
    if text.trim().is_empty() {
        return Err("Gemini returned no text. Your note was left untouched.".into());
    }
    Ok(ai_safety::verify_and_protect(mode, &original, &text)?)
}

pub fn gemini(store: &Store, args: &Value) -> Result<Value> {
    let result = run_gemini_checked(store, args)?;
    Ok(json!(result.markdown))
}

pub fn gemini_review(store: &Store, args: &Value) -> Result<Value> {
    let result = run_gemini_checked(store, args)?;
    Ok(serde_json::to_value(result)?)
}

pub fn configure(store: &Store, args: &Value) -> Result<Value> {
    for (arg, setting) in [
        ("clientId", "drive_client_id"),
        ("clientSecret", "drive_client_secret"),
        ("refreshToken", "drive_refresh"),
        ("accessToken", "drive_access"),
    ] {
        if let Some(value) = args[arg].as_str() {
            store.set_setting(setting, value)?;
        }
    }
    Ok(json!(true))
}

pub fn exchange(store: &Store, args: &Value) -> Result<Value> {
    let client_id = store
        .setting("drive_client_id")?
        .ok_or("Missing OAuth client ID")?;
    let client_secret = store.setting("drive_client_secret")?.unwrap_or_default();
    let code = require(args, "code")?;
    let redirect = args["redirect"].as_str().unwrap_or("");
    let verifier = args["verifier"].as_str().unwrap_or("");
    let mut fields = vec![
        ("client_id", client_id.as_str()),
        ("client_secret", client_secret.as_str()),
        ("code", code.as_str()),
        ("grant_type", "authorization_code"),
        ("redirect_uri", redirect),
    ];
    if !verifier.is_empty() {
        fields.push(("code_verifier", verifier));
    }
    let result: Value = client()?
        .post(TOKEN)
        .form(&fields)
        .send()?
        .error_for_status()?
        .json()?;
    let refresh = result["refresh_token"]
        .as_str()
        .ok_or("Google did not return offline access. Reconnect and grant consent.")?;
    store.set_setting("drive_refresh", refresh)?;
    Ok(json!(true))
}

pub fn connect(store: &Store, args: &Value) -> Result<Value> {
    configure(store, args)?;
    let client_id = store
        .setting("drive_client_id")?
        .filter(|s| !s.is_empty())
        .ok_or("Google Drive is not configured in this build")?;
    let listener = TcpListener::bind("127.0.0.1:0")?;
    listener.set_nonblocking(true)?;
    let redirect = format!("http://127.0.0.1:{}", listener.local_addr()?.port());
    let verifier = format!("{}{}", Uuid::new_v4().simple(), Uuid::new_v4().simple());
    let challenge = URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes()));
    let state = Uuid::new_v4().to_string();
    let mut url = Url::parse("https://accounts.google.com/o/oauth2/v2/auth")?;
    url.query_pairs_mut().extend_pairs([
        ("client_id", client_id.as_str()),
        ("redirect_uri", redirect.as_str()),
        ("response_type", "code"),
        ("scope", "https://www.googleapis.com/auth/drive.appdata"),
        ("access_type", "offline"),
        ("prompt", "consent"),
        ("code_challenge", challenge.as_str()),
        ("code_challenge_method", "S256"),
        ("state", state.as_str()),
    ]);
    let root = store.root.clone();
    store.set_setting("drive_auth_error", "")?;
    std::thread::spawn(move || {
        let deadline = Instant::now() + Duration::from_secs(180);
        while Instant::now() < deadline {
            let Ok((mut stream, _)) = listener.accept() else {
                std::thread::sleep(Duration::from_millis(100));
                continue;
            };
            let _ = stream.set_read_timeout(Some(Duration::from_secs(3)));
            let mut buffer = [0u8; 8192];
            let Ok(length) = stream.read(&mut buffer) else {
                continue;
            };
            let request = String::from_utf8_lossy(&buffer[..length]);
            let Some(path) = request
                .lines()
                .next()
                .and_then(|line| line.split_whitespace().nth(1))
            else {
                continue;
            };
            let Ok(callback) = Url::parse(&format!("http://localhost{path}")) else {
                continue;
            };
            let query: std::collections::HashMap<_, _> =
                callback.query_pairs().into_owned().collect();
            let incoming_state = query.get("state").map(String::as_str).unwrap_or("");
            if !constant_time_eq(incoming_state.as_bytes(), state.as_bytes()) {
                continue;
            }
            let result = (|| {
                let store = Store::open(&root)?;
                let code = query.get("code").ok_or("Google sign-in cancelled")?;
                exchange(
                    &store,
                    &json!({"code":code,"verifier":verifier,"redirect":redirect}),
                )
            })();
            let message = if result.is_ok() {
                "Plico is connected. Return to the app."
            } else {
                "Couldn't connect. Return to Plico and try again."
            };
            if let Err(error) = result {
                if let Ok(store) = Store::open(&root) {
                    let _ = store.set_setting("drive_auth_error", &error.to_string());
                }
            }
            let response = format!("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{message}", message.len());
            let _ = stream.write_all(response.as_bytes());
            return;
        }
    });
    Ok(json!(url.as_str()))
}

fn access_token(store: &Store, http: &Client) -> Result<String> {
    let refresh = store.setting("drive_refresh")?.filter(|s| !s.is_empty());
    if let Some(refresh) = refresh {
        let id = store
            .setting("drive_client_id")?
            .ok_or("Missing OAuth client ID")?;
        let secret = store.setting("drive_client_secret")?.unwrap_or_default();
        let response: Value = http
            .post(TOKEN)
            .form(&[
                ("client_id", id),
                ("client_secret", secret),
                ("refresh_token", refresh),
                ("grant_type", "refresh_token".into()),
            ])
            .send()?
            .error_for_status()?
            .json()?;
        return require(&response, "access_token");
    }
    store
        .setting("drive_access")?
        .filter(|s| !s.is_empty())
        .ok_or("Connect Google Drive first".into())
}

fn parse_retry_after_secs(headers: &reqwest::header::HeaderMap) -> Option<u64> {
    headers
        .get(reqwest::header::RETRY_AFTER)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<u64>().ok())
        .map(|s| s.clamp(5, 1800))
}

fn check_drive_status(resp: &reqwest::blocking::Response, context: &str) -> Result<()> {
    let status = resp.status();
    if status.is_success() {
        return Ok(());
    }
    let code = status.as_u16();
    if code == 401 {
        return Err("Google Drive authorization expired (HTTP 401). Please reconnect in Settings.".into());
    }
    if code == 403 || code == 429 {
        let retry = parse_retry_after_secs(resp.headers())
            .map(|s| format!(" retry_after={s}"))
            .unwrap_or_default();
        return Err(format!(
            "Google Drive rate limit reached (HTTP {code}). Backing off automatically.{retry}"
        )
        .into());
    }
    Err(format!("Google Drive returned HTTP {code} while {context}.").into())
}

const MAX_LIST_PAGES: usize = 10;

fn sync_with_endpoints(
    store: &mut Store,
    drive_base: &str,
    upload_base: &str,
    token: &str,
    http: &Client,
) -> Result<Value> {
    let started = Instant::now();
    let device = match store.setting("device_id")? {
        Some(id) => sanitize_device_id(&id),
        None => {
            let id = Uuid::new_v4().to_string();
            store.set_setting("device_id", &id)?;
            id
        }
    };
    let own_name = format!("plico-{device}.json");
    let mut own_id = None;
    let mut page = String::new();
    let mut pages_fetched = 0usize;
    let mut merged_peers = 0usize;
    let mut skipped_peers = 0usize;
    let mut list_requests = 0u64;
    let mut download_requests = 0u64;
    let mut upload_requests = 0u64;
    loop {
        if pages_fetched >= MAX_LIST_PAGES {
            return Err("Google Drive file list exceeded maximum pagination limit.".into());
        }
        pages_fetched += 1;
        let mut request = http.get(drive_base).bearer_auth(token).query(&[
            ("spaces", "appDataFolder"),
            ("q", "trashed = false and name contains 'plico-'"),
            ("fields", "nextPageToken,files(id,name,size,modifiedTime)"),
            ("pageSize", "1000"),
        ]);
        if !page.is_empty() {
            request = request.query(&[("pageToken", &page)]);
        }
        list_requests += 1;
        let resp = request.send()?;
        check_drive_status(&resp, "checking peer devices")?;
        let response: Value = resp.json()?;
        if let Some(files) = response["files"].as_array() {
            for file in files {
                let raw_id = require(file, "id")?;
                let id = validate_drive_file_id(&raw_id)?.to_owned();
                let name = require(file, "name")?;
                if !name.starts_with("plico-") || !name.ends_with(".json") {
                    continue;
                }
                if name == own_name {
                    own_id = Some(id);
                    // Never download & re-merge our own previous snapshot.
                    continue;
                }
                let peer_mod = file["modifiedTime"].as_str().unwrap_or("");
                let mod_key = format!("peer_mod_{id}");
                if !peer_mod.is_empty() && store.setting(&mod_key)?.as_deref() == Some(peer_mod) {
                    skipped_peers += 1;
                    continue;
                }
                if let Some(size) = file["size"].as_str().and_then(|s| s.parse::<usize>().ok()) {
                    if size > MAX_SYNC_BYTES {
                        return Err("Remote sync file exceeds 25 MB limit".into());
                    }
                }
                download_requests += 1;
                let dl_resp = http
                    .get(format!("{drive_base}/{id}"))
                    .bearer_auth(token)
                    .query(&[("alt", "media")])
                    .send()?;
                check_drive_status(&dl_resp, "downloading peer snapshot")?;
                let bytes = dl_resp.bytes()?;
                if bytes.len() > MAX_SYNC_BYTES {
                    return Err("Remote sync file exceeds 25 MB limit".into());
                }
                let snapshot: Snapshot = serde_json::from_slice(&bytes)?;
                let _writes = WRITES.lock().map_err(|_| "Workspace lock failed")?;
                store.merge(snapshot)?;
                if !peer_mod.is_empty() {
                    store.set_setting(&mod_key, peer_mod)?;
                }
                merged_peers += 1;
            }
        }
        page = response["nextPageToken"].as_str().unwrap_or("").to_owned();
        if page.is_empty() {
            break;
        }
    }
    let (data, local_hash) = {
        let _writes = WRITES.lock().map_err(|_| "Workspace lock failed")?;
        store.purge_bin(crate::now())?;
        let payload = serde_json::to_string(&store.sync_snapshot()?)?;
        let hash = hex_sha256(payload.as_bytes());
        (payload, hash)
    };
    if data.len() > MAX_SYNC_BYTES {
        return Err("Local workspace snapshot exceeds 25 MB sync limit".into());
    }
    let prev_hash = store.setting("last_synced_hash")?.unwrap_or_default();
    let needs_upload = own_id.is_none() || merged_peers > 0 || prev_hash != local_hash;
    let mut uploaded = false;
    // Each device writes its own snapshot; simultaneous uploads cannot overwrite another device.
    // On PATCH HTTP 404 (cached file deleted remotely), recreate cleanly. On 401/403/429/5xx,
    // fail immediately without creating duplicate files.
    if needs_upload {
        let mut should_create = own_id.is_none();
        if let Some(id) = own_id {
            upload_requests += 1;
            let up_resp = http
                .patch(format!("{upload_base}/{id}?uploadType=media"))
                .bearer_auth(token)
                .header("Content-Type", "application/json")
                .body(data.clone())
                .send()?;
            if up_resp.status().as_u16() == 404 {
                should_create = true;
            } else {
                check_drive_status(&up_resp, "uploading local snapshot")?;
            }
        }
        if should_create {
            upload_requests += 1;
            let metadata =
                json!({"name":own_name,"parents":["appDataFolder"],"mimeType":"application/json"});
            let boundary = format!("plico-{}", Uuid::new_v4());
            let body = format!("--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{metadata}\r\n--{boundary}\r\nContent-Type: application/json\r\n\r\n{data}\r\n--{boundary}--\r\n");
            let up_resp = http
                .post(format!("{upload_base}?uploadType=multipart"))
                .bearer_auth(token)
                .header(
                    "Content-Type",
                    format!("multipart/related; boundary={boundary}"),
                )
                .body(body)
                .send()?;
            check_drive_status(&up_resp, "creating local snapshot")?;
            let created: Value = up_resp.json()?;
            let created_id = require(&created, "id")?;
            validate_drive_file_id(&created_id)?;
        }
        uploaded = true;
    }
    let synced_at = now();
    {
        let _writes = WRITES.lock().map_err(|_| "Workspace lock failed")?;
        store.set_setting("last_sync", &synced_at.to_string())?;
        if uploaded {
            store.set_setting("last_synced_hash", &local_hash)?;
        }
    }
    Ok(json!({
        "ok": true,
        "syncedAt": synced_at,
        "peersMerged": merged_peers,
        "skippedPeers": skipped_peers,
        "uploaded": uploaded,
        "skippedUpload": !uploaded,
        "metrics": {
            "listRequests": list_requests,
            "downloadRequests": download_requests,
            "uploadRequests": upload_requests,
            "durationMs": started.elapsed().as_millis() as u64,
        }
    }))
}

pub fn sync(store: &mut Store) -> Result<Value> {
    let _sync = SYNC.lock().map_err(|_| "Sync lock failed")?;
    let http = client()?;
    let token = access_token(store, &http)?;
    sync_with_endpoints(store, DRIVE, UPLOAD, &token, &http)
}

fn find_latest_drive_file(
    store: &Store,
    drive_base: &str,
    token: &str,
    http: &Client,
) -> Result<Option<Value>> {
    let own_name = store
        .setting("device_id")?
        .map(|id| format!("plico-{}.json", sanitize_device_id(&id)));
    let mut page = String::new();
    let mut pages_fetched = 0usize;
    let mut latest: Option<(String, Value)> = None;
    loop {
        if pages_fetched >= MAX_LIST_PAGES {
            return Err("Google Drive file list exceeded maximum pagination limit.".into());
        }
        pages_fetched += 1;
        let mut request = http.get(drive_base).bearer_auth(token).query(&[
            ("spaces", "appDataFolder"),
            ("q", "trashed = false and name contains 'plico-'"),
            ("fields", "nextPageToken,files(id,name,size,modifiedTime)"),
            ("pageSize", "100"),
        ]);
        if !page.is_empty() {
            request = request.query(&[("pageToken", &page)]);
        }
        let resp = request.send()?;
        check_drive_status(&resp, "listing cloud snapshots")?;
        let response: Value = resp.json()?;
        if let Some(files) = response["files"].as_array() {
            for file in files {
                let raw_id = match file["id"].as_str() {
                    Some(id) => id,
                    None => continue,
                };
                if validate_drive_file_id(raw_id).is_err() {
                    continue;
                }
                let name = file["name"].as_str().unwrap_or("");
                if !name.starts_with("plico-") || !name.ends_with(".json") {
                    continue;
                }
                let mod_time = file["modifiedTime"].as_str().unwrap_or("").to_owned();
                let replace = latest
                    .as_ref()
                    .map(|(best, _)| mod_time > *best)
                    .unwrap_or(true);
                if replace {
                    latest = Some((mod_time, file.clone()));
                }
            }
        }
        page = response["nextPageToken"].as_str().unwrap_or("").to_owned();
        if page.is_empty() {
            break;
        }
    }
    Ok(latest.map(|(_, f)| {
        let name = f["name"].as_str().unwrap_or("");
        let is_own = own_name.as_deref() == Some(name);
        json!({
            "fileId": f["id"].as_str().unwrap_or(""),
            "name": name,
            "size": f["size"].as_str().and_then(|s| s.parse::<u64>().ok()).unwrap_or(0),
            "modifiedTime": f["modifiedTime"].as_str().unwrap_or(""),
            "isOwnDevice": is_own,
        })
    }))
}

pub fn latest_snapshot(store: &mut Store) -> Result<Value> {
    let http = client()?;
    let token = access_token(store, &http)?;
    Ok(find_latest_drive_file(store, DRIVE, &token, &http)?.unwrap_or(Value::Null))
}

fn fetch_drive_snapshot_bytes(
    store: &mut Store,
    file_id: Option<&str>,
) -> Result<(Value, Vec<u8>)> {
    let http = client()?;
    let token = access_token(store, &http)?;
    let meta = match file_id.map(str::trim).filter(|s| !s.is_empty()) {
        Some(id) => {
            let safe_id = validate_drive_file_id(id)?;
            let meta_resp = http
                .get(format!("{DRIVE}/{safe_id}"))
                .bearer_auth(&token)
                .query(&[("fields", "id,name,modifiedTime")])
                .send()?;
            check_drive_status(&meta_resp, "reading cloud snapshot metadata")?;
            let m: Value = meta_resp.json()?;
            json!({
                "fileId": safe_id,
                "name": m["name"].as_str().unwrap_or("plico-cloud.json"),
                "modifiedTime": m["modifiedTime"].as_str().unwrap_or(""),
            })
        }
        None => find_latest_drive_file(store, DRIVE, &token, &http)?
            .ok_or("No cloud snapshot found in Google Drive yet.")?,
    };
    let id = require(&meta, "fileId")?;
    validate_drive_file_id(&id)?;
    let dl_resp = http
        .get(format!("{DRIVE}/{id}"))
        .bearer_auth(&token)
        .query(&[("alt", "media")])
        .send()?;
    check_drive_status(&dl_resp, "downloading cloud snapshot")?;
    let bytes = dl_resp.bytes()?;
    if bytes.len() > MAX_SYNC_BYTES {
        return Err("Remote sync file exceeds 25 MB limit".into());
    }
    Ok((meta, bytes.to_vec()))
}

pub fn download_snapshot(store: &mut Store, args: &Value) -> Result<Value> {
    let (meta, bytes) = fetch_drive_snapshot_bytes(store, args["fileId"].as_str())?;
    let text = String::from_utf8(bytes).map_err(|_| "Cloud snapshot is not valid UTF-8 JSON")?;
    Ok(json!({
        "fileId": meta["fileId"],
        "name": meta["name"],
        "modifiedTime": meta["modifiedTime"],
        "data": text,
    }))
}

pub fn restore_snapshot(store: &mut Store, args: &Value) -> Result<Value> {
    let _sync = SYNC.lock().map_err(|_| "Sync lock failed")?;
    let (meta, bytes) = fetch_drive_snapshot_bytes(store, args["fileId"].as_str())?;
    let snapshot: Snapshot = serde_json::from_slice(&bytes)?;
    let total_items = snapshot.items.len();
    let _writes = WRITES.lock().map_err(|_| "Workspace lock failed")?;
    let (merged_items, merged_attachments) = store.merge(snapshot)?;
    let synced_at = now();
    store.set_setting("last_sync", &synced_at.to_string())?;
    Ok(json!({
        "ok": true,
        "mergedItems": merged_items,
        "mergedAttachments": merged_attachments,
        "totalItems": total_items,
        "name": meta["name"],
        "modifiedTime": meta["modifiedTime"],
        "syncedAt": synced_at,
    }))
}

fn hex_sha256(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    let mut out = String::with_capacity(64);
    for b in digest {
        use std::fmt::Write;
        let _ = write!(out, "{b:02x}");
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::{
        atomic::{AtomicUsize, Ordering},
        Arc,
    };

    fn start_mock_server<F>(handler: F) -> (String, std::thread::JoinHandle<()>)
    where
        F: Fn(&str, &str) -> (u16, String, Vec<(&'static str, &'static str)>) + Send + Sync + 'static,
    {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let handler = Arc::new(handler);
        let handle = std::thread::spawn(move || {
            listener.set_nonblocking(false).unwrap();
            for stream in listener.incoming().flatten() {
                let mut stream = stream;
                let mut buf = vec![0u8; 65536];
                let n = stream.read(&mut buf).unwrap_or(0);
                if n == 0 {
                    continue;
                }
                let req = String::from_utf8_lossy(&buf[..n]);
                let first_line = req.lines().next().unwrap_or("");
                let mut parts = first_line.split_whitespace();
                let method = parts.next().unwrap_or("");
                let path = parts.next().unwrap_or("");
                let (status, body, extra_headers) = handler(method, path);
                let mut resp = format!(
                    "HTTP/1.1 {status} OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n",
                    body.len()
                );
                for (k, v) in extra_headers {
                    resp.push_str(&format!("{k}: {v}\r\n"));
                }
                resp.push_str("\r\n");
                resp.push_str(&body);
                let _ = stream.write_all(resp.as_bytes());
            }
        });
        (format!("http://{addr}"), handle)
    }

    #[test]
    fn patch_404_recreates_while_429_does_not_duplicate_or_advance_hash() {
        let dir = std::env::temp_dir().join(format!("plico-sync-test-{}", Uuid::new_v4()));
        let mut store = Store::open(&dir).unwrap();
        store.set_setting("device_id", "dev-12345678").unwrap();
        store.call(json!({"op":"create","args":{"kind":"note","title":"A"}})).unwrap();

        // 1) PATCH returns 429 -> must NOT POST multipart duplicate, must NOT advance hash.
        let posts_429 = Arc::new(AtomicUsize::new(0));
        let posts_clone = Arc::clone(&posts_429);
        let (base, _t) = start_mock_server(move |method, path| {
            if method == "GET" && path.starts_with("/drive") {
                (200, json!({"files":[{"id":"file_12345678","name":"plico-dev-12345678.json","modifiedTime":"2026-01-01T00:00:00Z"}]}).to_string(), vec![])
            } else if method == "PATCH" {
                (429, json!({"error":"rate"}).to_string(), vec![("Retry-After", "45")])
            } else if method == "POST" {
                posts_clone.fetch_add(1, Ordering::SeqCst);
                (200, json!({"id":"dup_12345678"}).to_string(), vec![])
            } else {
                (404, "{}".into(), vec![])
            }
        });
        let http = client().unwrap();
        let err = sync_with_endpoints(&mut store, &format!("{base}/drive"), &format!("{base}/upload"), "tok", &http).unwrap_err();
        assert!(err.to_string().contains("429") && err.to_string().contains("retry_after=45"));
        assert_eq!(posts_429.load(Ordering::SeqCst), 0);
        assert!(store.setting("last_synced_hash").unwrap().unwrap_or_default().is_empty());

        // 2) PATCH returns 404 -> MUST recreate once via POST and advance hash.
        let posts_404 = Arc::new(AtomicUsize::new(0));
        let posts_clone2 = Arc::clone(&posts_404);
        let (base2, _t2) = start_mock_server(move |method, path| {
            if method == "GET" && path.starts_with("/drive") {
                (200, json!({"files":[{"id":"file_12345678","name":"plico-dev-12345678.json","modifiedTime":"2026-01-01T00:00:00Z"}]}).to_string(), vec![])
            } else if method == "PATCH" {
                (404, json!({"error":"not found"}).to_string(), vec![])
            } else if method == "POST" {
                posts_clone2.fetch_add(1, Ordering::SeqCst);
                (200, json!({"id":"new_12345678"}).to_string(), vec![])
            } else {
                (404, "{}".into(), vec![])
            }
        });
        let res = sync_with_endpoints(&mut store, &format!("{base2}/drive"), &format!("{base2}/upload"), "tok", &http).unwrap();
        assert_eq!(res["uploaded"], true);
        assert_eq!(posts_404.load(Ordering::SeqCst), 1);
        assert!(!store.setting("last_synced_hash").unwrap().unwrap_or_default().is_empty());

        let _ = std::fs::remove_dir_all(&dir);
    }
}
