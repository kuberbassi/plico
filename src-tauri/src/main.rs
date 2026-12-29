#![cfg_attr(target_os = "windows", windows_subsystem = "windows")]

use serde_json::{json, Value};
use std::{path::PathBuf, time::Duration};
use tauri::{
    menu::{Menu, MenuItem},
    tray::TrayIconBuilder,
    Emitter, Manager, State,
};

struct AppState {
    root: PathBuf,
}

#[tauri::command]
async fn core_call(state: State<'_, AppState>, request: Value) -> Result<Value, String> {
    let root = state.root.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let response = plico_core::dispatch(&root, &request.to_string());
        serde_json::from_str(&response).map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[cfg(windows)]
fn toast(title: &str) -> windows::core::Result<()> {
    use windows::{
        core::HSTRING,
        Data::Xml::Dom::XmlDocument,
        UI::Notifications::{ToastNotification, ToastNotificationManager},
    };
    let title = title
        .replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;");
    let doc = XmlDocument::new()?;
    doc.LoadXml(&HSTRING::from(format!("<toast><visual><binding template=\"ToastGeneric\"><text>Plico reminder</text><text>{title}</text></binding></visual></toast>")))?;
    let notification = ToastNotification::CreateToastNotification(&doc)?;
    ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from("com.plico.app"))?
        .Show(&notification)?;
    Ok(())
}

#[cfg(windows)]
fn register_toast_identity() -> Result<(), Box<dyn std::error::Error>> {
    use windows::{core::w, Win32::UI::Shell::SetCurrentProcessExplicitAppUserModelID};
    use winreg::{enums::HKEY_CURRENT_USER, RegKey};
    let hkcu = RegKey::predef(HKEY_CURRENT_USER);
    let (key, _) = hkcu.create_subkey("Software\\Classes\\AppUserModelId\\com.plico.app")?;
    key.set_value("DisplayName", &"Plico")?;
    unsafe {
        SetCurrentProcessExplicitAppUserModelID(w!("com.plico.app"))?;
    }
    Ok(())
}

fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .setup(|app| {
            #[cfg(windows)]
            if let Some(window) = app.get_webview_window("main") {
                window.with_webview(|webview| unsafe {
                    if let Ok(core) = webview.controller().CoreWebView2() {
                        if let Ok(settings) = core.Settings() {
                            let _ = settings.SetAreDefaultContextMenusEnabled(false);
                        }
                    }
                })?;
            }
            let root = std::env::var_os("PLICO_DATA_DIR")
                .map(PathBuf::from)
                .unwrap_or(app.path().app_data_dir()?);
            plico_core::Store::open(&root).map_err(|e| e.to_string())?;
            app.manage(AppState { root: root.clone() });
            #[cfg(windows)]
            let _ = register_toast_identity();
            let open = MenuItem::with_id(app, "open", "Open Plico", true, None::<&str>)?;
            let quit = MenuItem::with_id(app, "quit", "Quit Plico", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&open, &quit])?;
            TrayIconBuilder::new()
                .icon(app.default_window_icon().unwrap().clone())
                .menu(&menu)
                .tooltip("Plico")
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "open" => {
                        if let Some(w) = app.get_webview_window("main") {
                            let _ = w.show();
                            let _ = w.set_focus();
                        }
                    }
                    "quit" => app.exit(0),
                    _ => {}
                })
                .build(app)?;
            let handle = app.handle().clone();
            let sync_handle = handle.clone();
            let sync_root = root.clone();
            std::thread::spawn(move || loop {
                let settings: Value = serde_json::from_str(&plico_core::dispatch(
                    &sync_root,
                    &json!({"op":"settings"}).to_string(),
                ))
                .unwrap_or_default();
                if settings["value"]["driveConnected"] == true {
                    let response: Value = serde_json::from_str(&plico_core::dispatch(
                        &sync_root,
                        &json!({"op":"sync"}).to_string(),
                    ))
                    .unwrap_or_default();
                    if response["ok"] == true {
                        let _ = sync_handle.emit("workspace-changed", ());
                    }
                    std::thread::sleep(Duration::from_secs(120));
                } else {
                    std::thread::sleep(Duration::from_secs(10));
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
                    {
                        let response: Value = serde_json::from_str(&plico_core::dispatch(
                            &root,
                            &json!({"op":"due"}).to_string(),
                        ))
                        .unwrap_or_default();
                        if let Some(items) = response["value"].as_array() {
                            for item in items {
                                let title = item["title"].as_str().unwrap_or("Todo");
                                #[cfg(windows)]
                                let _ = toast(title);
                                let _ = handle.emit("reminder", item);
                            }
                        }
                    }
                    std::thread::sleep(Duration::from_secs(10));
                }
            });
            Ok(())
        })
        .on_window_event(|window, event| {
            if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                let _ = window.hide();
            }
        })
        .invoke_handler(tauri::generate_handler![core_call])
        .run(tauri::generate_context!())
        .expect("Unable to launch Plico");
}
