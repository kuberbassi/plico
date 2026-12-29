<div align="center">
  <img src="desktop/public/plico.png" alt="Plico" width="112" />
  <h1>Plico</h1>
  <p><strong>Notes. Todos. Clarity.</strong></p>
  <p>A small, offline-first personal workspace for Windows and Android.</p>
  <p>
    <a href="https://plico.kuberbassi.com">Website</a> ·
    <a href="https://plico.kuberbassi.com/privacy/">Privacy</a> ·
    <a href="https://plico.kuberbassi.com/terms/">Terms</a> ·
    <a href="https://github.com/kuberbassi/plico/releases/latest">Releases</a> ·
    <a href="LICENSE">AGPL-3.0-only</a> ·
    <a href="SECURITY.md">Security</a>
  </p>
</div>

<p align="center"><img src="docs/plico-windows.png" alt="Plico Windows workspace with note cards and a todo list" width="900" /></p>

## Highlights

- **Write freely** — Notion-style rich block editor (Tiptap 3) with live Markdown auto-formatting (`#`, `##`, `###`, checklists, bullets, quotes, code, `**bold**`, `*italic*`, `~~strike~~`), slash commands, callouts, toggles, tables, smart Markdown paste, and local attachments.
- **Stay on top of things** — newest-first todos, quick deletion, custom reminders, and repeating tasks with native Android notifications and first-launch setup.
- **Keep everything close** — nested folders with long-press quick actions, cycle/orphan protection, favourites, recent notes, archive, a 15-day note bin, and instant offline FTS5 search.
- **Light footprint & fluid motion** — 120Hz Compose UI with warm reusable editor pooling, formatted transition previews, consistent rounded bottom sheets, light/dark/system themes, landscape support, and Windows tray lifecycle that frees WebView memory when closed.
- **Private sync & verified backups** — optional two-way Google Drive (`drive.appdata`) sync using per-device files, field-level LWW stamps, permanent tombstones, and atomic SQLite merges—plus SHA-256 verified JSON export/import (API keys and OAuth tokens are never included) and an in-app database integrity check. Android excludes local databases, attachments, and prefs from cloud backup and device-to-device transfer (`data_extraction_rules.xml`).
- **Verified updates** — built-in Windows (NSIS) and Android (`PackageInstaller`) updaters with Ed25519 manifest signatures and SHA-256 verification.

## Architecture

```mermaid
flowchart TB
  subgraph Clients["Client Apps"]
    WIN["Windows App\n(Tauri 2.13 + React 19 + Tiptap)"]
    AND["Android App\n(Kotlin + Jetpack Compose + M3)"]
  end

  subgraph Core["Shared Native Core (Rust)"]
    CORE["plico-core\n(Domain, Merge, Reminders, Bin)"]
    DB[("Local SQLite\n(Bundled, Offline-First)")]
    CORE --> DB
  end

  subgraph Optional["Optional Integrations"]
    GDRIVE["Google Drive API\n(Hidden appDataFolder)"]
    GEMINI["Gemini API\n(User BYOK Key)"]
  end

  subgraph Updates["Verified Release Pipeline"]
    GH["GitHub Releases\n(checksums-sha256.txt + .sig)"]
    UPD["Ed25519 + SHA-256\nIn-App Updaters"]
    GH --> UPD
  end

  WIN -->|Tauri IPC| CORE
  AND -->|JNI Bridge| CORE
  CORE -.->|Optional 2-Way Sync| GDRIVE
  CORE -.->|Optional Reformat| GEMINI
  WIN --> UPD
  AND --> UPD
```

### Release & Update Flow

```mermaid
flowchart LR
  MAIN["main branch"] -->|"git push origin main:release"| REL["release branch"]
  REL --> WINB["Windows NSIS\n(currentUser, /S /UPDATE /R)"]
  REL --> ANDB["Signed Android APK\n(arm64-v8a, 16KB aligned)"]
  WINB --> PUB["GitHub Release\nSHA-256 + Ed25519 .sig + Attestation"]
  ANDB --> PUB
  PUB --> STAMP["Stamp version back to main [skip ci]"]
```

## Project Layout

```text
core/                 Shared Rust + SQLite core (plico-core, sync, SHA-256 gzip backups)
src-tauri/            Windows Tauri 2.13 shell, tray lifecycle, updater, external URL guard
desktop/              React 19 + Tiptap 3 + live Markdown + Vite 7 frontend (shared with Android)
android/              Kotlin + Jetpack Compose app, onboarding, JNI wrapper, sync & updater
website/              Landing page (https://plico.kuberbassi.com), /privacy/, /terms/, SEO/LLM files
scripts/release/      SemVer bump, multi-manifest stamper, Ed25519 checksum signer
keys/                 Public Ed25519 verification key (private key stored outside git)
.github/workflows/    CI (quality.yml) and automated release pipeline (release.yml)
docs/RELEASING.md     Release instructions, public fingerprints, and recovery commands
SECURITY.md           Vulnerability reporting and release integrity policy
```

## Build

### Windows

Install Node.js 22+, Rust (MSVC toolchain), and the WebView2 runtime.

```powershell
npm.cmd --prefix desktop ci
& .\desktop\node_modules\.bin\tauri.cmd build --bundles nsis
```

### Android

Install Node.js 22+, JDK 17+, Android SDK 36, NDK `27.2.12479018`, and Rust Android targets.

```powershell
rustup target add aarch64-linux-android x86_64-linux-android
npm.cmd --prefix desktop ci
powershell -ExecutionPolicy Bypass -File scripts/build-android.ps1
```

Pass `-Release` for a release-signed APK (requires `android/keystore.properties` or `ANDROID_KEYSTORE_*` environment variables).

### Checks

```powershell
cargo test -p plico-core --locked
cargo test -p plico --bin plico
npm.cmd --prefix desktop run build
```

<details>
<summary>Optional integrations and reminders</summary>

### Connect Google Drive

Local functionality works immediately offline. To enable cloud sync, create a Google Cloud project, enable the **Google Drive API**, configure the OAuth consent screen with scope `https://www.googleapis.com/auth/drive.appdata`, and register both clients in the same project:

- **Windows:** Desktop OAuth client (`PLICO_GOOGLE_CLIENT_ID` and `PLICO_GOOGLE_CLIENT_SECRET`).
- **Android:** Android OAuth client with package `com.plico.app` and your signing certificate's SHA-1 fingerprint (see [docs/RELEASING.md](docs/RELEASING.md) for the release SHA-1, or run `./gradlew.bat :app:signingReport` inside `android/` for debug).

Edits to independent fields merge automatically; concurrent edits to the same field resolve by the most recent revision. Deleted items stay as tombstones so offline devices cannot resurrect stale copies.

[Google Drive appDataFolder](https://developers.google.com/workspace/drive/api/guides/appdata) · [Desktop OAuth](https://developers.google.com/identity/protocols/oauth2/native-app) · [Android authorization](https://developer.android.com/identity/authorization)

### Reminders and Gemini

- **Windows:** Runs its reminder scheduler in the system tray when the window closes; quit from the tray menu to exit completely.
- **Android:** Uses native alarms and notifications (`POST_NOTIFICATIONS` and `SCHEDULE_EXACT_ALARM`).
- **Gemini (optional):** Add your own API key in Settings for formatting, restructuring, and snippet generation. Local Markdown cleanup tools work fully offline.

</details>

## Recovering the Android keystore

If `plico-release.jks` is lost locally, restore it from the `ANDROID_KEYSTORE_BASE64` backup in Bitwarden:

```powershell
[IO.File]::WriteAllBytes("C:\Users\me\Documents\Dev\Android Dev\keystores\plico-release.jks", [Convert]::FromBase64String("<PASTE_ANDROID_KEYSTORE_BASE64>"))
```

See [docs/RELEASING.md](docs/RELEASING.md) for the release pipeline and [SECURITY.md](SECURITY.md) for security reporting and integrity verification.

## License & Notices

Plico is licensed under the **[GNU Affero General Public License v3.0 (AGPL-3.0-only)](LICENSE)**.

Bundled third-party notices are located in [android/app/src/main/assets/licenses](android/app/src/main/assets/licenses).

## Author

Built by **Kuber Bassi** · [kuberbassi.com](https://kuberbassi.com) · [me@kuberbassi.com](mailto:me@kuberbassi.com)
