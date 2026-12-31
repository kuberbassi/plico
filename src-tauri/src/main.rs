#![cfg_attr(target_os = "windows", windows_subsystem = "windows")]

mod updater;

use serde_json::{json, Value};
use std::{
    path::PathBuf,
    sync::{
        atomic::{AtomicBool, AtomicU64, Ordering},
        mpsc::{self, SyncSender},
        Mutex,
    },
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};
use tauri::{
    menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    AppHandle, Emitter, Manager, PhysicalPosition, PhysicalSize, RunEvent, State, WebviewWindow,
    WebviewWindowBuilder, Wry,
};

struct WindowGeometry {
    position: PhysicalPosition<i32>,
    size: PhysicalSize<u32>,
    maximized: bool,
}

const SYNC_DEBOUNCE: Duration = Duration::from_secs(12);
const SYNC_MAX_WAIT: Duration = Duration::from_secs(60);
const ADAPTIVE_POLL_SECS: [u64; 4] = [120, 300, 600, 900]; // 2m -> 5m -> 10m -> 15m idle
const BACKOFF_POLL_SECS: [u64; 6] = [30, 60, 120, 300, 900, 1800]; // 30s -> 30m cap
const SYNC_POLL_OFFLINE: Duration = Duration::from_secs(300);

fn apply_jitter(base: Duration, seed: u64) -> Duration {
    // Deterministic ±15% spread using splitmix64 hash (no extra crate needed).
    let mut x = seed.wrapping_add(0x9e3779b97f4a7c15);
    x = (x ^ (x >> 30)).wrapping_mul(0xbf58476d1ce4e5b9);
    x = (x ^ (x >> 27)).wrapping_mul(0x94d049bb133111eb);
    x ^= x >> 31;
    let unit = (x as f64) / (u64::MAX as f64); // 0.0..=1.0
    let factor = 0.85 + unit * 0.30; // 0.85..=1.15
    Duration::from_secs_f64((base.as_secs_f64() * factor).max(5.0))
}

fn parse_retry_after_from_err(err: &str) -> Option<u64> {
    err.split("retry_after=")
        .nth(1)
        .and_then(|s| s.split_whitespace().next())
        .and_then(|s| s.parse::<u64>().ok())
        .map(|s| s.clamp(5, 1800))
}

#[derive(Default)]
struct SyncSchedule {
    dirty_since: Option<Instant>,
    last_edit: Option<Instant>,
    force_now: bool,
    idle_step: usize,
    backoff_step: usize,
    retry_at: Option<Instant>,
}

impl SyncSchedule {
    fn mark_dirty(&mut self, now: Instant) {
        if self.dirty_since.is_none() {
            self.dirty_since = Some(now);
        }
        self.last_edit = Some(now);
        self.idle_step = 0;
    }

    fn request_immediate(&mut self) {
        self.force_now = true;
        self.idle_step = 0;
    }

    fn record_success(&mut self, had_activity: bool) {
        self.backoff_step = 0;
        self.retry_at = None;
        if had_activity {
            self.idle_step = 0;
        } else if self.idle_step + 1 < ADAPTIVE_POLL_SECS.len() {
            self.idle_step += 1;
        }
    }

    fn record_failure(&mut self, now: Instant, retry_after_secs: Option<u64>) {
        let base = BACKOFF_POLL_SECS[self.backoff_step.min(BACKOFF_POLL_SECS.len() - 1)];
        if self.backoff_step + 1 < BACKOFF_POLL_SECS.len() {
            self.backoff_step += 1;
        }
        let wait_secs = retry_after_secs
            .map(|s| s.clamp(5, 1800))
            .unwrap_or(base)
            .max(base.min(1800));
        self.retry_at = Some(now + Duration::from_secs(wait_secs));
    }

    fn current_poll_duration(&self) -> Duration {
        Duration::from_secs(ADAPTIVE_POLL_SECS[self.idle_step.min(ADAPTIVE_POLL_SECS.len() - 1)])
    }

    /// Returns `None` when a sync should run right now, or `Some(wait)` for how long to sleep.
    /// Edits during backoff keep `dirty_since` intact without starving/resetting `retry_at`.
    fn next_wait(&mut self, connected: bool, now: Instant) -> Option<Duration> {
        if !connected {
            self.dirty_since = None;
            self.last_edit = None;
            self.force_now = false;
            self.retry_at = None;
            return Some(SYNC_POLL_OFFLINE);
        }
        if self.force_now {
            self.force_now = false;
            self.dirty_since = None;
            self.last_edit = None;
            self.retry_at = None;
            return None;
        }
        if let Some(deadline) = self.retry_at {
            if now >= deadline {
                self.retry_at = None;
                self.dirty_since = None;
                self.last_edit = None;
                return None;
            }
            return Some(deadline.saturating_duration_since(now));
        }
        if let (Some(first), Some(last)) = (self.dirty_since, self.last_edit) {
            let quiet_elapsed = now.saturating_duration_since(last);
            let total_elapsed = now.saturating_duration_since(first);
            if quiet_elapsed >= SYNC_DEBOUNCE || total_elapsed >= SYNC_MAX_WAIT {
                self.dirty_since = None;
                self.last_edit = None;
                return None;
            }
            let wait_quiet = SYNC_DEBOUNCE.saturating_sub(quiet_elapsed);
            let wait_max = SYNC_MAX_WAIT.saturating_sub(total_elapsed);
            return Some(wait_quiet.min(wait_max));
        }
        Some(self.current_poll_duration())
    }
}

struct AppState {
    root: PathBuf,
    reminder_wake: SyncSender<()>,
    sync_wake: SyncSender<()>,
    sync_schedule: Mutex<SyncSchedule>,
    drive_connected: AtomicBool,
    generation: AtomicU64,
    window_gate: Mutex<()>,
    geometry: Mutex<Option<WindowGeometry>>,
    pending_tray_action: Mutex<Option<String>>,
    tray_startup_item: Mutex<Option<CheckMenuItem<Wry>>>,
    tray_sync_item: Mutex<Option<MenuItem<Wry>>>,
    tray_check_update_item: Mutex<Option<MenuItem<Wry>>>,
}

fn update_tray_sync_state(app: &AppHandle, connected: bool) {
    if let Some(state) = app.try_state::<AppState>() {
        if let Ok(guard) = state.tray_sync_item.lock() {
            if let Some(item) = guard.as_ref() {
                let label = if connected {
                    "Sync Now"
                } else {
                    "Sync Now (Drive offline)"
                };
                let _ = item.set_text(label);
                let _ = item.set_enabled(connected);
            }
        }
    }
}

fn update_tray_startup_checked(app: &AppHandle, enabled: bool) {
    if let Some(state) = app.try_state::<AppState>() {
        if let Ok(guard) = state.tray_startup_item.lock() {
            if let Some(item) = guard.as_ref() {
                let _ = item.set_checked(enabled);
            }
        }
    }
}

fn dispatch_tray_action(app: &AppHandle, action: &str) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.emit("tray-action", action);
    } else if let Some(state) = app.try_state::<AppState>() {
        if let Ok(mut pending) = state.pending_tray_action.lock() {
            *pending = Some(action.to_string());
        }
    }
    show_main(app);
}

#[tauri::command]
fn take_pending_tray_action(state: State<'_, AppState>) -> Option<String> {
    state.pending_tray_action.lock().ok()?.take()
}

fn dispatch(root: &std::path::Path, request: Value) -> Value {
    serde_json::from_str(&plico_core::dispatch(root, &request.to_string())).unwrap_or_default()
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as i64
}

#[tauri::command]
async fn core_call(
    app: AppHandle,
    state: State<'_, AppState>,
    mut request: Value,
) -> Result<Value, String> {
    let root = state.root.clone();
    let op = request["op"].as_str().unwrap_or("").to_owned();
    let mutates_workspace = matches!(
        op.as_str(),
        "create"
            | "patch"
            | "reorder_folders"
            | "attach"
            | "import_backup"
            | "empty_bin"
            | "gemini_config"
    );
    let affects_deadline = op == "sync"
        || op == "purge_bin"
        || op == "empty_bin"
        || (op == "patch"
            && [
                "reminderAt",
                "repeatMinutes",
                "repeatUntil",
                "completed",
                "archived",
                "deleted",
                "trashedAt",
            ]
            .iter()
            .any(|field| request["args"]["patch"].get(*field).is_some()));
    let packaged_client = option_env!("PLICO_GOOGLE_CLIENT_ID").filter(|value| !value.is_empty());
    if op == "drive_connect" {
        // Desktop OAuth clients are compiled into the installed app; existing
        // connected accounts retain the credentials associated with their tokens.
        request["args"] = if let Some(client_id) = packaged_client {
            json!({"clientId":client_id,"clientSecret":option_env!("PLICO_GOOGLE_CLIENT_SECRET").unwrap_or("")})
        } else {
            json!({})
        };
    }
    let mut response = tauri::async_runtime::spawn_blocking(move || dispatch(&root, request))
        .await
        .map_err(|error| error.to_string())?;
    if response["ok"] == true {
        if affects_deadline {
            let _ = state.reminder_wake.try_send(());
        }
        if op == "settings" {
            if packaged_client.is_some() {
                response["value"]["driveOAuthConfigured"] = json!(true);
            }
            let connected = response["value"]["driveConnected"] == true;
            if state.drive_connected.swap(connected, Ordering::Relaxed) != connected {
                update_tray_sync_state(&app, connected);
                let _ = state.sync_wake.try_send(());
            }
        }
        if matches!(
            op.as_str(),
            "drive_connect" | "drive_config" | "drive_disconnect" | "drive_exchange"
        ) {
            if let Ok(mut sched) = state.sync_schedule.lock() {
                sched.request_immediate();
            }
            let _ = state.sync_wake.try_send(());
        } else if mutates_workspace && state.drive_connected.load(Ordering::Relaxed) {
            // Smart trailing debounce: batch rapid edits, sync once after quiet period.
            if let Ok(mut sched) = state.sync_schedule.lock() {
                sched.mark_dirty(Instant::now());
            }
            let _ = state.sync_wake.try_send(());
        }
    }
    Ok(response)
}

#[tauri::command]
fn startup_enabled() -> Result<bool, String> {
    use winreg::{
        enums::{HKEY_CURRENT_USER, KEY_READ},
        RegKey,
    };
    let key = RegKey::predef(HKEY_CURRENT_USER).open_subkey_with_flags(
        "Software\\Microsoft\\Windows\\CurrentVersion\\Run",
        KEY_READ,
    );
    match key {
        Ok(key) => match key.get_value::<String, _>("Plico") {
            Ok(value) => Ok(!value.is_empty()),
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(false),
            Err(error) => Err(error.to_string()),
        },
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(false),
        Err(error) => Err(error.to_string()),
    }
}

#[tauri::command]
fn set_startup(app: AppHandle, enabled: bool) -> Result<bool, String> {
    use winreg::{enums::HKEY_CURRENT_USER, RegKey};
    let (key, _) = RegKey::predef(HKEY_CURRENT_USER)
        .create_subkey("Software\\Microsoft\\Windows\\CurrentVersion\\Run")
        .map_err(|error| error.to_string())?;
    if enabled {
        let exe = std::env::current_exe().map_err(|error| error.to_string())?;
        key.set_value("Plico", &format!("\"{}\" --background", exe.display()))
            .map_err(|error| error.to_string())?;
    } else if let Err(error) = key.delete_value("Plico") {
        if error.kind() != std::io::ErrorKind::NotFound {
            return Err(error.to_string());
        }
    }
    let current = startup_enabled()?;
    update_tray_startup_checked(&app, current);
    Ok(current)
}

#[cfg(windows)]
fn apply_chrome(window: &WebviewWindow) {
    use windows::Win32::Graphics::Dwm::{
        DwmSetWindowAttribute, DWMWA_CAPTION_COLOR, DWMWA_TEXT_COLOR, DWMWA_USE_IMMERSIVE_DARK_MODE,
    };
    let dark = window
        .theme()
        .is_ok_and(|theme| theme == tauri::Theme::Dark);
    let caption: u32 = if dark { 0x00171414 } else { 0x00faf5f2 };
    let text: u32 = if dark { 0x00f6f4f4 } else { 0x00231914 };
    let dark_mode: i32 = i32::from(dark);
    if let Ok(hwnd) = window.hwnd() {
        unsafe {
            let _ = DwmSetWindowAttribute(
                hwnd,
                DWMWA_USE_IMMERSIVE_DARK_MODE,
                &dark_mode as *const _ as _,
                4,
            );
            let _ = DwmSetWindowAttribute(hwnd, DWMWA_CAPTION_COLOR, &caption as *const _ as _, 4);
            let _ = DwmSetWindowAttribute(hwnd, DWMWA_TEXT_COLOR, &text as *const _ as _, 4);
        }
    }
}

#[tauri::command]
fn set_window_theme(app: AppHandle, theme: String) {
    if let Some(window) = app.get_webview_window("main") {
        let next = match theme.as_str() {
            "dark" => Some(tauri::Theme::Dark),
            "light" => Some(tauri::Theme::Light),
            _ => None,
        };
        let _ = window.set_theme(next);
        #[cfg(windows)]
        apply_chrome(&window);
    }
}

fn configure_window(window: &WebviewWindow) {
    #[cfg(windows)]
    {
        apply_chrome(window);
        let _ = window.with_webview(|webview| unsafe {
            if let Ok(core) = webview.controller().CoreWebView2() {
                if let Ok(settings) = core.Settings() {
                    let _ = settings.SetAreDefaultContextMenusEnabled(false);
                }
            }
        });
    }
    if let Some(icon) = window.app_handle().default_window_icon() {
        let _ = window.set_icon(icon.clone());
    }
}

fn show_main(app: &AppHandle) {
    let Some(state) = app.try_state::<AppState>() else {
        return;
    };
    state.generation.fetch_add(1, Ordering::SeqCst);
    // Instant fast path: window stays hidden & warm after closing to tray.
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
        let _ = window.emit("workspace-changed", ());
        return;
    }
    let app = app.clone();
    // Cold creation (e.g. first open after --background startup) runs off event handlers.
    tauri::async_runtime::spawn_blocking(move || {
        let state = app.state::<AppState>();
        let Ok(_guard) = state.window_gate.lock() else {
            return;
        };
        if let Some(window) = app.get_webview_window("main") {
            let _ = window.unminimize();
            let _ = window.show();
            let _ = window.set_focus();
            let _ = window.emit("workspace-changed", ());
            return;
        }
        let Some(config) = app.config().app.windows.iter().find(|w| w.label == "main") else {
            return;
        };
        if let Ok(window) =
            WebviewWindowBuilder::from_config(&app, config).and_then(|builder| builder.build())
        {
            configure_window(&window);
            if let Ok(geometry) = state.geometry.lock() {
                if let Some(geometry) = geometry.as_ref() {
                    if geometry.maximized {
                        let _ = window.maximize();
                    } else {
                        let _ = window.set_position(geometry.position);
                        let _ = window.set_size(geometry.size);
                    }
                }
            }
            let _ = window.show();
            let _ = window.set_focus();
        }
    });
}

#[tauri::command]
async fn release_hidden_window(app: AppHandle, generation: u64) -> Result<(), String> {
    let state = app.state::<AppState>();
    let _guard = state.window_gate.lock().map_err(|_| "Window lock failed")?;
    if state.generation.load(Ordering::SeqCst) != generation {
        return Ok(());
    }
    if let Some(window) = app.get_webview_window("main") {
        if window.is_visible().unwrap_or(true) {
            return Ok(());
        }
        if let (Ok(position), Ok(size), Ok(maximized)) = (
            window.outer_position(),
            window.inner_size(),
            window.is_maximized(),
        ) {
            if let Ok(mut geometry) = state.geometry.lock() {
                *geometry = Some(WindowGeometry {
                    position,
                    size,
                    maximized,
                });
            }
        }
        window.destroy().map_err(|error| error.to_string())?;
    }
    trim_process_tree();
    Ok(())
}

#[cfg(windows)]
fn trim_process_tree() {
    use std::collections::HashSet;
    use windows::Win32::Foundation::CloseHandle;
    use windows::Win32::System::Diagnostics::ToolHelp::{
        CreateToolhelp32Snapshot, Process32FirstW, Process32NextW, PROCESSENTRY32W,
        TH32CS_SNAPPROCESS,
    };
    use windows::Win32::System::Threading::{
        GetCurrentProcess, OpenProcess, SetProcessWorkingSetSize,
        PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SET_QUOTA,
    };
    unsafe {
        let _ = SetProcessWorkingSetSize(GetCurrentProcess(), usize::MAX, usize::MAX);
        let Ok(snap) = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0) else {
            return;
        };
        let mut entries: Vec<(u32, u32)> = Vec::with_capacity(256);
        let mut pe = PROCESSENTRY32W {
            dwSize: std::mem::size_of::<PROCESSENTRY32W>() as u32,
            ..Default::default()
        };
        if Process32FirstW(snap, &mut pe).is_ok() {
            loop {
                entries.push((pe.th32ProcessID, pe.th32ParentProcessID));
                if Process32NextW(snap, &mut pe).is_err() {
                    break;
                }
            }
        }
        let _ = CloseHandle(snap);

        let root_pid = std::process::id();
        let mut owned = HashSet::from([root_pid]);
        for _ in 0..3 {
            let mut added = false;
            for &(pid, ppid) in &entries {
                if owned.contains(&ppid) && owned.insert(pid) {
                    added = true;
                }
            }
            if !added {
                break;
            }
        }

        let access = PROCESS_SET_QUOTA | PROCESS_QUERY_LIMITED_INFORMATION;
        for pid in owned {
            if pid == root_pid {
                continue;
            }
            if let Ok(proc_handle) = OpenProcess(access, false, pid) {
                let _ = SetProcessWorkingSetSize(proc_handle, usize::MAX, usize::MAX);
                let _ = CloseHandle(proc_handle);
            }
        }
    }
}

#[cfg(not(windows))]
fn trim_process_tree() {}

#[tauri::command]
fn trim_memory() {
    std::thread::spawn(trim_process_tree);
}

#[tauri::command]
fn quit_plico(app: AppHandle) {
    app.exit(0);
}

#[tauri::command]
fn app_version(app: AppHandle) -> String {
    app.package_info().version.to_string()
}

#[tauri::command]
async fn check_for_update(app: AppHandle) -> Result<updater::UpdateInfo, String> {
    let version = app.package_info().version.to_string();
    let http = reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(15))
        .timeout(Duration::from_secs(20))
        .build()
        .map_err(|e| e.to_string())?;
    updater::check_for_update(&http, &version).await
}

#[tauri::command]
async fn download_and_install_update(
    app: AppHandle,
    info: updater::UpdateInfo,
) -> Result<(), String> {
    let version = app.package_info().version.to_string();
    if !updater::is_newer_version(&version, &info.latest_version) {
        return Err("Already up to date".into());
    }
    let data_dir = app.path().app_data_dir().map_err(|e| e.to_string())?;
    let installer = updater::download_installer(&app, &data_dir, &info, &version).await?;
    updater::spawn_installer(&installer)?;
    let exit_handle = app.clone();
    std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(600));
        exit_handle.exit(0);
    });
    Ok(())
}

#[tauri::command]
fn open_external_url(app: AppHandle, url: String) -> Result<(), String> {
    use tauri_plugin_opener::OpenerExt;
    let trimmed = url.trim();
    if !(trimmed.starts_with("https://") || trimmed.starts_with("mailto:")) {
        return Err("Only https:// and mailto: links are allowed".into());
    }
    app.opener()
        .open_url(trimmed, None::<&str>)
        .map_err(|e| e.to_string())
}

#[cfg(windows)]
fn toast_message(heading: &str, body: &str) -> windows::core::Result<()> {
    toast_with_options(heading, body, false)
}

#[cfg(windows)]
fn toast_with_options(heading: &str, body: &str, reminder: bool) -> windows::core::Result<()> {
    use windows::{
        core::HSTRING,
        Data::Xml::Dom::XmlDocument,
        UI::Notifications::{ToastNotification, ToastNotificationManager},
    };
    let esc = |s: &str| {
        s.replace('&', "&amp;")
            .replace('<', "&lt;")
            .replace('>', "&gt;")
            .replace('"', "&quot;")
    };
    let xml = if reminder {
        format!(
            "<toast scenario=\"reminder\"><visual><binding template=\"ToastGeneric\"><text>{}</text><text>{}</text></binding></visual><audio src=\"ms-winsoundevent:Notification.Reminder\"/></toast>",
            esc(heading),
            esc(body),
        )
    } else {
        format!(
            "<toast><visual><binding template=\"ToastGeneric\"><text>{}</text><text>{}</text></binding></visual></toast>",
            esc(heading),
            esc(body),
        )
    };
    let doc = XmlDocument::new()?;
    doc.LoadXml(&HSTRING::from(xml))?;
    let notification = ToastNotification::CreateToastNotification(&doc)?;
    ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from("com.plico.app"))?
        .Show(&notification)?;
    Ok(())
}

#[cfg(windows)]
fn toast(title: &str) -> windows::core::Result<()> {
    toast_with_options("Plico reminder", title, true)
}

#[tauri::command]
fn test_notification() -> Result<(), String> {
    #[cfg(windows)]
    {
        unsafe {
            let _ = windows::Win32::System::Com::CoInitializeEx(
                None,
                windows::Win32::System::Com::COINIT_MULTITHREADED,
            );
        }
        toast_with_options(
            "Plico reminder test",
            "Desktop reminder notifications are working.",
            true,
        )
        .map_err(|e| format!("Couldn't show notification: {e}. Check Windows notification settings for Plico."))?;
    }
    Ok(())
}

#[cfg(windows)]
fn register_toast_identity() -> Result<(), Box<dyn std::error::Error>> {
    use windows::{core::w, Win32::UI::Shell::SetCurrentProcessExplicitAppUserModelID};
    use winreg::{enums::HKEY_CURRENT_USER, RegKey};
    if std::env::var_os("PLICO_DATA_DIR").is_none() {
        let hkcu = RegKey::predef(HKEY_CURRENT_USER);
        let (key, _) = hkcu.create_subkey("Software\\Classes\\AppUserModelId\\com.plico.app")?;
        key.set_value("DisplayName", &"Plico")?;
        // Windows Toast Action Center requires a PNG/ICO file for IconUri (not an .exe path).
        if let Some(local) = std::env::var_os("LOCALAPPDATA") {
            let icon_dir = PathBuf::from(local).join("Plico");
            let icon_path = icon_dir.join("toast-icon.png");
            if std::fs::create_dir_all(&icon_dir).is_ok() {
                let bytes = include_bytes!("../icons/icon.png");
                if !icon_path.exists() || std::fs::metadata(&icon_path).map(|m| m.len() != bytes.len() as u64).unwrap_or(true) {
                    let _ = std::fs::write(&icon_path, bytes);
                }
                if icon_path.exists() {
                    let _ = key.set_value("IconUri", &icon_path.display().to_string());
                }
            }
        }
    }
    unsafe {
        SetCurrentProcessExplicitAppUserModelID(w!("com.plico.app"))?;
    }
    Ok(())
}

fn main() {
    let background = std::env::args().any(|arg| arg == "--background");
    #[cfg(windows)]
    {
        if std::env::var_os("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS").is_none() {
            std::env::set_var(
                "WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS",
                "--disable-features=msEdgeSidebarV2,msWebOOUI,msPdfOOUI,msSmartScreenProtection,Translate --disable-gpu-shader-disk-cache --js-flags=--max-old-space-size=160 --renderer-process-limit=1",
            );
        }
        let _ = register_toast_identity();
    }
    let app = tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, args, _| {
            if !args.iter().any(|arg| arg == "--background") {
                show_main(app);
            }
        }))
        .plugin(tauri_plugin_opener::init())
        .setup(move |app| {
            let root = std::env::var_os("PLICO_DATA_DIR")
                .map(PathBuf::from)
                .unwrap_or(app.path().app_data_dir()?);
            if let Ok(data_dir) = app.path().app_data_dir() {
                updater::cleanup_updates_dir(&data_dir);
            }
            plico_core::Store::open(&root).map_err(|error| error.to_string())?;
            let (reminder_wake, reminder_receiver) = mpsc::sync_channel(1);
            let (sync_wake, sync_receiver) = mpsc::sync_channel(1);
            let initial_settings = dispatch(&root, json!({"op":"settings"}));
            let initial_connected = initial_settings["value"]["driveConnected"] == true;
            let initial_startup = startup_enabled().unwrap_or(false);
            let version = app.package_info().version.to_string();

            let open = MenuItem::with_id(app, "open", "Open Plico", true, None::<&str>)?;
            let sep1 = PredefinedMenuItem::separator(app)?;
            let new_note = MenuItem::with_id(app, "new_note", "New Note", true, None::<&str>)?;
            let new_todo = MenuItem::with_id(app, "new_todo", "New Todo", true, None::<&str>)?;
            let sync_now = MenuItem::with_id(
                app,
                "sync_now",
                if initial_connected {
                    "Sync Now"
                } else {
                    "Sync Now (Drive offline)"
                },
                initial_connected,
                None::<&str>,
            )?;
            let sep2 = PredefinedMenuItem::separator(app)?;
            let startup_item = CheckMenuItem::with_id(
                app,
                "toggle_startup",
                "Start with Windows",
                true,
                initial_startup,
                None::<&str>,
            )?;
            let check_updates = MenuItem::with_id(
                app,
                "check_updates",
                "Check for Updates",
                true,
                None::<&str>,
            )?;
            let open_settings =
                MenuItem::with_id(app, "open_settings", "Settings", true, None::<&str>)?;
            let sep3 = PredefinedMenuItem::separator(app)?;
            let version_item = MenuItem::with_id(
                app,
                "version_info",
                format!("Plico v{version}"),
                false,
                None::<&str>,
            )?;
            let website_item =
                MenuItem::with_id(app, "open_website", "Website", true, None::<&str>)?;
            let github_item =
                MenuItem::with_id(app, "open_github", "GitHub Repository", true, None::<&str>)?;
            let sep4 = PredefinedMenuItem::separator(app)?;
            let quit = MenuItem::with_id(app, "quit", "Quit Plico", true, None::<&str>)?;

            app.manage(AppState {
                root: root.clone(),
                reminder_wake: reminder_wake.clone(),
                sync_wake,
                sync_schedule: Mutex::new(SyncSchedule::default()),
                drive_connected: AtomicBool::new(initial_connected),
                generation: AtomicU64::new(0),
                window_gate: Mutex::new(()),
                geometry: Mutex::new(None),
                pending_tray_action: Mutex::new(None),
                tray_startup_item: Mutex::new(Some(startup_item.clone())),
                tray_sync_item: Mutex::new(Some(sync_now.clone())),
                tray_check_update_item: Mutex::new(Some(check_updates.clone())),
            });

            let menu = Menu::with_items(
                app,
                &[
                    &open,
                    &sep1,
                    &new_note,
                    &new_todo,
                    &sync_now,
                    &sep2,
                    &startup_item,
                    &check_updates,
                    &open_settings,
                    &sep3,
                    &version_item,
                    &website_item,
                    &github_item,
                    &sep4,
                    &quit,
                ],
            )?;
            TrayIconBuilder::new()
                .icon(app.default_window_icon().unwrap().clone())
                .menu(&menu)
                .show_menu_on_left_click(false)
                .tooltip(format!("Plico v{version}"))
                .on_tray_icon_event(|tray, event| {
                    if matches!(
                        event,
                        TrayIconEvent::Click {
                            button: MouseButton::Left,
                            button_state: MouseButtonState::Up,
                            ..
                        }
                    ) {
                        show_main(tray.app_handle());
                    }
                })
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "open" => show_main(app),
                    "new_note" => dispatch_tray_action(app, "new-note"),
                    "new_todo" => dispatch_tray_action(app, "new-todo"),
                    "open_settings" => dispatch_tray_action(app, "open-settings"),
                    "sync_now" => {
                        if let Some(state) = app.try_state::<AppState>() {
                            if state.drive_connected.load(Ordering::Relaxed) {
                                if let Ok(mut sched) = state.sync_schedule.lock() {
                                    sched.request_immediate();
                                }
                                let _ = state.sync_wake.try_send(());
                                #[cfg(windows)]
                                let _ = toast_message("Plico", "Syncing with Google Drive...");
                            }
                        }
                    }
                    "toggle_startup" => {
                        let next = !startup_enabled().unwrap_or(false);
                        let _ = set_startup(app.clone(), next);
                    }
                    "check_updates" => {
                        let handle = app.clone();
                        tauri::async_runtime::spawn(async move {
                            if let Some(state) = handle.try_state::<AppState>() {
                                if let Ok(guard) = state.tray_check_update_item.lock() {
                                    if let Some(item) = guard.as_ref() {
                                        let _ = item.set_text("Checking for Updates...");
                                        let _ = item.set_enabled(false);
                                    }
                                }
                            }
                            let cur_ver = handle.package_info().version.to_string();
                            let result = match reqwest::Client::builder()
                                .connect_timeout(Duration::from_secs(15))
                                .timeout(Duration::from_secs(20))
                                .build()
                            {
                                Ok(http) => updater::check_for_update(&http, &cur_ver).await,
                                Err(e) => Err(e.to_string()),
                            };
                            if let Some(state) = handle.try_state::<AppState>() {
                                if let Ok(guard) = state.tray_check_update_item.lock() {
                                    if let Some(item) = guard.as_ref() {
                                        let _ = item.set_text("Check for Updates");
                                        let _ = item.set_enabled(true);
                                    }
                                }
                            }
                            match result {
                                Ok(info) if info.update_available => {
                                    #[cfg(windows)]
                                    let _ = toast_message(
                                        "Plico update available",
                                        &format!("Plico v{} is ready to install.", info.latest_version),
                                    );
                                    dispatch_tray_action(&handle, "open-settings");
                                }
                                Ok(info) => {
                                    #[cfg(windows)]
                                    let _ = toast_message(
                                        "Plico",
                                        &format!("You're on the latest version (v{}).", info.current_version),
                                    );
                                }
                                Err(err) => {
                                    #[cfg(windows)]
                                    let _ = toast_message("Plico update check failed", &err);
                                }
                            }
                        });
                    }
                    "open_website" => {
                        let _ = open_external_url(app.clone(), "https://plico.kuberbassi.com".into());
                    }
                    "open_github" => {
                        let _ = open_external_url(app.clone(), "https://github.com/kuberbassi/plico".into());
                    }
                    "quit" => {
                        if let Some(window) = app.get_webview_window("main") {
                            let _ = window.emit("workspace-quit", ());
                            let app = app.clone();
                            std::thread::spawn(move || {
                                std::thread::sleep(Duration::from_secs(8));
                                app.exit(0);
                            });
                        } else {
                            app.exit(0);
                        }
                    }
                    _ => {}
                })
                .build(app)?;
            let handle = app.handle().clone();
            let sync_handle = handle.clone();
            let sync_root = root.clone();
            std::thread::spawn(move || {
                // Initial remote pull on startup if Drive is already connected.
                let mut first_pass = true;
                loop {
                    let settings = dispatch(&sync_root, json!({"op":"settings"}));
                    let connected = settings["value"]["driveConnected"] == true;
                    let state = sync_handle.state::<AppState>();
                    if state.drive_connected.swap(connected, Ordering::Relaxed) != connected {
                        update_tray_sync_state(&sync_handle, connected);
                    }
                    let wait = if first_pass {
                        first_pass = false;
                        if connected {
                            None
                        } else {
                            Some(SYNC_POLL_OFFLINE)
                        }
                    } else if let Ok(mut sched) = state.sync_schedule.lock() {
                        sched
                            .next_wait(connected, Instant::now())
                            .map(|w| if w >= Duration::from_secs(30) { apply_jitter(w, now_ms() as u64) } else { w })
                    } else {
                        Some(if connected {
                            apply_jitter(Duration::from_secs(ADAPTIVE_POLL_SECS[0]), now_ms() as u64)
                        } else {
                            SYNC_POLL_OFFLINE
                        })
                    };
                    if let Some(timeout) = wait {
                        match sync_receiver.recv_timeout(timeout) {
                            Err(mpsc::RecvTimeoutError::Disconnected) => break,
                            Ok(()) => continue,
                            Err(mpsc::RecvTimeoutError::Timeout) => {
                                // Timer elapsed — fall through and sync if connected & due.
                                if !connected {
                                    continue;
                                }
                                if let Ok(mut sched) = state.sync_schedule.lock() {
                                    sched.dirty_since = None;
                                    sched.last_edit = None;
                                    sched.force_now = false;
                                }
                            }
                        }
                    }
                    if connected {
                        let response = dispatch(&sync_root, json!({"op":"sync"}));
                        if response["ok"] == true {
                            let val = &response["value"];
                            let had_activity = val["uploaded"] == true
                                || val["peersMerged"].as_u64().unwrap_or(0) > 0;
                            if let Ok(mut sched) = state.sync_schedule.lock() {
                                sched.record_success(had_activity);
                            }
                            let _ = reminder_wake.try_send(());
                            let _ = sync_handle.emit("workspace-changed", ());
                        } else {
                            let err = response["error"].as_str().unwrap_or("");
                            let retry = parse_retry_after_from_err(err);
                            if let Ok(mut sched) = state.sync_schedule.lock() {
                                sched.record_failure(Instant::now(), retry);
                            }
                        }
                    }
                }
            });
            std::thread::spawn(move || {
                #[cfg(windows)]
                unsafe {
                    let _ = windows::Win32::System::Com::CoInitializeEx(
                        None,
                        windows::Win32::System::Com::COINIT_MULTITHREADED,
                    );
                }
                loop {
                    let response = dispatch(&root, json!({"op":"background_tick"}));
                    let result = &response["value"];
                    let mut had_due = false;
                    if let Some(items) = result["due"].as_array() {
                        had_due = !items.is_empty();
                        for item in items {
                            let title = item["title"]
                                .as_str()
                                .filter(|s| !s.trim().is_empty())
                                .unwrap_or("Todo reminder");
                            #[cfg(windows)]
                            if let Err(err) = toast(title) {
                                eprintln!("Plico toast failed: {err}");
                            }
                            let _ = handle.emit("reminder", item);
                        }
                    }
                    if had_due || result["purged"] == true {
                        let _ = handle.emit("workspace-changed", ());
                    }
                    let delay = if response["ok"] != true {
                        30_000
                    } else {
                        result["nextWakeAt"]
                            .as_i64()
                            .map(|at| (at - now_ms()).clamp(50, 3_600_000))
                            .unwrap_or(3_600_000)
                    };
                    if matches!(
                        reminder_receiver.recv_timeout(Duration::from_millis(delay as u64)),
                        Err(mpsc::RecvTimeoutError::Disconnected)
                    ) {
                        break;
                    }
                }
            });
            if !background {
                show_main(app.handle());
            }
            Ok(())
        })
        .on_window_event(|window, event| match event {
            tauri::WindowEvent::CloseRequested { api, .. } => {
                api.prevent_close();
                let state = window.state::<AppState>();
                let generation = state.generation.fetch_add(1, Ordering::SeqCst) + 1;
                if let (Ok(position), Ok(size), Ok(maximized)) = (
                    window.outer_position(),
                    window.inner_size(),
                    window.is_maximized(),
                ) {
                    if let Ok(mut geometry) = state.geometry.lock() {
                        *geometry = Some(WindowGeometry {
                            position,
                            size,
                            maximized,
                        });
                    }
                }
                let _ = window.hide();
                let _ = window.emit("workspace-backgrounded", generation);
                std::thread::spawn(trim_process_tree);
            }
            tauri::WindowEvent::ThemeChanged(_) => {
                #[cfg(windows)]
                if let Some(webview) = window.app_handle().get_webview_window(window.label()) {
                    apply_chrome(&webview);
                }
            }
            _ => {}
        })
        .invoke_handler(tauri::generate_handler![
            core_call,
            startup_enabled,
            set_startup,
            release_hidden_window,
            trim_memory,
            take_pending_tray_action,
            quit_plico,
            test_notification,
            set_window_theme,
            app_version,
            check_for_update,
            download_and_install_update,
            open_external_url
        ])
        .build(tauri::generate_context!())
        .expect("Unable to launch Plico");
    app.run(|_, event| {
        // The last window can be destroyed while the lightweight tray process stays alive.
        if let RunEvent::ExitRequested {
            api, code: None, ..
        } = event
        {
            api.prevent_exit();
        }
    });
}

#[cfg(test)]
mod sync_tests {
    use super::*;

    #[test]
    fn sync_schedule_debounces_rapid_edits_and_caps_total_wait() {
        let mut sched = SyncSchedule::default();
        let t0 = Instant::now();

        // Idle connected starts at 2m.
        assert_eq!(sched.next_wait(true, t0), Some(Duration::from_secs(120)));

        // First edit schedules ~12s quiet debounce.
        sched.mark_dirty(t0);
        assert_eq!(sched.next_wait(true, t0), Some(SYNC_DEBOUNCE));

        // Edit 5s later resets quiet timer to 12s from last edit.
        let t5 = t0 + Duration::from_secs(5);
        sched.mark_dirty(t5);
        assert_eq!(sched.next_wait(true, t5), Some(SYNC_DEBOUNCE));

        // Quiet for 12s triggers immediate sync (None) and clears dirty state.
        let t17 = t5 + SYNC_DEBOUNCE;
        assert_eq!(sched.next_wait(true, t17), None);
        assert_eq!(sched.next_wait(true, t17), Some(Duration::from_secs(120)));

        // Continuous edits still flush at SYNC_MAX_WAIT.
        sched.mark_dirty(t17);
        let t_late = t17 + Duration::from_secs(55);
        sched.mark_dirty(t_late);
        assert_eq!(sched.next_wait(true, t_late), Some(Duration::from_secs(5)));
        assert_eq!(sched.next_wait(true, t17 + SYNC_MAX_WAIT), None);
    }

    #[test]
    fn sync_schedule_adaptive_backoff_and_jitter() {
        let mut sched = SyncSchedule::default();
        let t0 = Instant::now();

        // Idle steps up 2m -> 5m -> 10m -> 15m cap.
        sched.record_success(false);
        assert_eq!(sched.next_wait(true, t0), Some(Duration::from_secs(300)));
        sched.record_success(false);
        assert_eq!(sched.next_wait(true, t0), Some(Duration::from_secs(600)));
        sched.record_success(false);
        assert_eq!(sched.next_wait(true, t0), Some(Duration::from_secs(900)));
        sched.record_success(false);
        assert_eq!(sched.next_wait(true, t0), Some(Duration::from_secs(900)));

        // Activity resets idle back to active 2m.
        sched.record_success(true);
        assert_eq!(sched.next_wait(true, t0), Some(Duration::from_secs(120)));

        // Backoff progression + Retry-After clamp (and edits during backoff never starve retry_at).
        sched.record_failure(t0, None);
        assert_eq!(sched.next_wait(true, t0), Some(Duration::from_secs(30)));
        sched.mark_dirty(t0 + Duration::from_secs(10));
        assert_eq!(sched.next_wait(true, t0 + Duration::from_secs(10)), Some(Duration::from_secs(20)));
        assert_eq!(sched.next_wait(true, t0 + Duration::from_secs(30)), None);
        sched.record_failure(t0, Some(240));
        assert_eq!(sched.next_wait(true, t0), Some(Duration::from_secs(240)));
        assert_eq!(
            parse_retry_after_from_err("Google Drive rate limit reached (HTTP 429). retry_after=90"),
            Some(90)
        );
        sched.record_success(false);
        assert_eq!(sched.next_wait(true, t0), Some(Duration::from_secs(300)));

        // Jitter stays within ±15% bounds.
        for seed in 0..32u64 {
            let d = apply_jitter(Duration::from_secs(100), seed).as_secs();
            assert!((85..=115).contains(&d), "jitter out of range: {d}");
        }
    }

    #[test]
    fn sync_schedule_honors_manual_force_and_offline_mode() {
        let mut sched = SyncSchedule::default();
        let t0 = Instant::now();
        sched.mark_dirty(t0);
        sched.request_immediate();
        assert_eq!(sched.next_wait(true, t0), None);
        assert_eq!(sched.next_wait(false, t0), Some(SYNC_POLL_OFFLINE));
    }
}
