use super::{constant_time_eq, now, require, Result, Snapshot, Store, WRITES};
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
        .timeout(Duration::from_secs(45))
        .build()?)
}

pub fn gemini(store: &Store, args: &Value) -> Result<Value> {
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
    let instruction = match args["mode"].as_str().unwrap_or("format") {
        "snippet" => "Create a concise Markdown snippet from the supplied request.",
        "restructure" => "Organize this note into clear sections and lists, preserving the facts and meaning.",
        _ => "Improve the Markdown formatting and spacing of this note, preserving its wording and meaning.",
    };
    let response: Value = client()?.post(format!("https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"))
        .header("x-goog-api-key", key)
        .json(&json!({"systemInstruction":{"parts":[{"text":format!("{instruction} Return only the Markdown text.")}]},
            "contents":[{"parts":[{"text":require(args,"text")?}]}]}))
        .send()?.error_for_status()?.json()?;
    let parts = response["candidates"][0]["content"]["parts"]
        .as_array()
        .ok_or("Gemini returned no text")?;
    let text = parts
        .iter()
        .filter(|p| p["thought"] != true)
        .filter_map(|p| p["text"].as_str())
        .collect::<Vec<_>>()
        .join("");
    if text.is_empty() {
        return Err("Gemini returned no text".into());
    }
    Ok(json!(text))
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

pub fn sync(store: &mut Store) -> Result<Value> {
    let _sync = SYNC.lock().map_err(|_| "Sync lock failed")?;
    let http = client()?;
    let token = access_token(store, &http)?;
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
    let mut merged_peers = 0usize;
    loop {
        let mut request = http.get(DRIVE).bearer_auth(&token).query(&[
            ("spaces", "appDataFolder"),
            ("q", "trashed = false and name contains 'plico-'"),
            ("fields", "nextPageToken,files(id,name,size)"),
            ("pageSize", "1000"),
        ]);
        if !page.is_empty() {
            request = request.query(&[("pageToken", &page)]);
        }
        let response: Value = request.send()?.error_for_status()?.json()?;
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
                if let Some(size) = file["size"].as_str().and_then(|s| s.parse::<usize>().ok()) {
                    if size > MAX_SYNC_BYTES {
                        return Err("Remote sync file exceeds 25 MB limit".into());
                    }
                }
                let bytes = http
                    .get(format!("{DRIVE}/{id}"))
                    .bearer_auth(&token)
                    .query(&[("alt", "media")])
                    .send()?
                    .error_for_status()?
                    .bytes()?;
                if bytes.len() > MAX_SYNC_BYTES {
                    return Err("Remote sync file exceeds 25 MB limit".into());
                }
                let snapshot: Snapshot = serde_json::from_slice(&bytes)?;
                let _writes = WRITES.lock().map_err(|_| "Workspace lock failed")?;
                store.merge(snapshot)?;
                merged_peers += 1;
            }
        }
        page = response["nextPageToken"].as_str().unwrap_or("").to_owned();
        if page.is_empty() {
            break;
        }
    }
    let data = {
        let _writes = WRITES.lock().map_err(|_| "Workspace lock failed")?;
        store.purge_bin(crate::now())?;
        serde_json::to_string(&store.snapshot()?)?
    };
    if data.len() > MAX_SYNC_BYTES {
        return Err("Local workspace snapshot exceeds 25 MB sync limit".into());
    }
    // Each device writes its own snapshot; simultaneous uploads cannot overwrite another device.
    if let Some(id) = own_id {
        http.patch(format!("{UPLOAD}/{id}?uploadType=media"))
            .bearer_auth(&token)
            .header("Content-Type", "application/json")
            .body(data)
            .send()?
            .error_for_status()?;
    } else {
        let metadata =
            json!({"name":own_name,"parents":["appDataFolder"],"mimeType":"application/json"});
        let boundary = format!("plico-{}", Uuid::new_v4());
        let body = format!("--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{metadata}\r\n--{boundary}\r\nContent-Type: application/json\r\n\r\n{data}\r\n--{boundary}--\r\n");
        http.post(format!("{UPLOAD}?uploadType=multipart"))
            .bearer_auth(&token)
            .header(
                "Content-Type",
                format!("multipart/related; boundary={boundary}"),
            )
            .body(body)
            .send()?
            .error_for_status()?;
    }
    let synced_at = now();
    {
        let _writes = WRITES.lock().map_err(|_| "Workspace lock failed")?;
        store.set_setting("last_sync", &synced_at.to_string())?;
    }
    Ok(json!({"ok": true, "syncedAt": synced_at, "peersMerged": merged_peers}))
}
