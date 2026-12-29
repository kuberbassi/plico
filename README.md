<div align="center">
  <img src="desktop/public/plico.png" alt="Plico" width="112" />
  <h1>plico</h1>
  <p><strong>Notes. Todos. Clarity.</strong></p>
  <p>A small, offline-first workspace for everything on your mind.</p>
  <p>Windows &amp; Android</p>
</div>

<p align="center"><img src="docs/plico-windows.png" alt="Plico Windows workspace with note cards and a todo list" width="900" /></p>

## Make room for your thoughts

- **Write freely** - a rich block editor with slash commands, callouts, quotes, headings, toggles, tables, code, checklists and attachments.
- **Stay on top of things** - newest-first todos, quick deletion, custom reminders, and repeating tasks.
- **Keep everything close** - nested folders, favourites, recent notes, archive, a 15-day note bin and offline search.
- **Feel at home** - tactile springs, animated note transitions, compact navigation and light/dark appearance.
- **Connect when you want** - optional private Google Drive sync and Gemini-assisted formatting.

Both apps use a shared Rust and SQLite core, the Tiptap editor and Phosphor icons. On Windows, closing the workspace releases its rendering processes while reminders and sync continue in the tray. Enable **Launch at sign-in** in Settings for quiet background startup.

## Build

On Windows, install Node.js, Rust with MSVC tooling and the WebView2 runtime.

```powershell
npm.cmd --prefix desktop ci
& .\desktop\node_modules\.bin\tauri.cmd build --bundles nsis
```

For Android, install Node.js, JDK 17 or later, Android SDK 36, NDK 27.2.12479018, and the two Rust targets.

```powershell
rustup target add aarch64-linux-android x86_64-linux-android
npm.cmd --prefix desktop ci
powershell -ExecutionPolicy Bypass -File scripts/build-android.ps1
```

The script generates the shared Rust libraries and Gradle builds the bundled rich editor before assembling the debug APK.
It supports `-Release` for release compilation. Configure an Android signing key for distribution builds.

```powershell
cargo test -p plico-core --locked
npm.cmd --prefix desktop run build
```

<details>
<summary>Optional integrations and reminders</summary>

### Connect Google Drive

Local functionality is immediately available. To enable cloud sync, create a Google Cloud project and enable the Drive API. Configure the OAuth consent screen and add the account as a test user if the project is in testing.

Register both clients under the same Google Cloud project.

- Windows uses a Desktop OAuth client. Enter its client ID and secret in Plico settings, then grant consent in the system browser.
- Android uses an Android OAuth client with package `com.plico.app` and the signing certificate's SHA-1 fingerprint. Run `./gradlew.bat :app:signingReport` from the Android project directory to obtain the fingerprint, and connect in Plico settings.

Plico uses the `drive.appdata` scope. The Windows app syncs periodically while running, including when minimised to the tray. Android syncs while open and schedules network-connected background work. Edits to independent fields merge, while concurrent changes to the same field resolve by the most recent revision. Deleted items are retained as tombstones so offline devices cannot restore stale copies.

[Google Drive app data](https://developers.google.com/workspace/drive/api/guides/appdata) · [Desktop OAuth](https://developers.google.com/identity/protocols/oauth2/native-app) · [Android authorization](https://developer.android.com/identity/authorization)

### Reminders and Gemini

Windows runs its reminder scheduler in the tray when the main window closes. Quit from the tray menu to stop Plico. Android uses native alarms and notifications. Grant notification access and exact alarm access if precise timing is required.

Gemini is optional. Add your own API key and an available text model in Settings to enable formatting, restructuring and snippet generation. Select a model supported by your account and free-tier quota. The local Markdown cleanup and formatting tools work offline.

</details>

## Credits

The Android motion and folder interactions draw inspiration from [GoodNotesCompose](https://github.com/xephosbot/GoodNotesCompose) and [Iris UI Kit](https://github.com/Markus-Q/ColorOS-17-Jetpack-Compose). License notices for adapted code are included in [the Android assets](android/app/src/main/assets/licenses).
