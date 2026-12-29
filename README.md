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

- **Notion-style rich block editor (shared identically on Windows & Android)** — Tiptap 3 with live Markdown auto-formatting (`#`, `##`, `###`, checklists, bullets, quotes, code, `**bold**`, `*italic*`, `~~strike~~`, `==highlight==`), slash commands (`/link`, `/callout`, `/embed`, `/toggle`, `/table`, `/code`), `<aside>` callouts with style picker & `No icon` mode, multi-color text & theme-aware highlights, smart offline site badges (YouTube, GitHub, Notion, Google, Udemy, Reddit, X, Discord, Figma, Spotify) in links and note preview cards, `/embed` cards with offline cached thumbnails & YouTube click-to-play, pointer drag-and-drop block/checklist reordering with drag ghost feedback, table header toggle + TSV paste + row/column reorder, and local attachments.
- **Zero-data-loss Gemini AI formatting (optional BYOK)** — `Reformat`, `Organise`, `Simplify & clarify`, `Generate snippet`, and offline `Tidy spacing` powered by a Rust integrity verifier (`core/src/ai_safety.rs`) with XML prompt-injection isolation, low temperature defaults, automatic restoration of dropped embeds/attachments/code blocks, catastrophic truncation blocking, word/link/file/embed/code counts, `Revised / Original` comparison, and `Insert below` vs `Replace`.
- **Full Android ↔ Windows parity** — newest-first todos with `⋮⋮` drag reordering, Grid/List layout toggle, ascending/descending sorting (`Date created`, `Last edited`, `Title`), editable note creation dates with fast year picker (custom themed desktop calendar & Material 3 Android pickers), `Empty bin` action, custom themed dropdowns, and full mobile formatting/table toolbar with color/highlight trays.
- **Calm, atmospheric design & instant responsiveness** — rich grainy cobalt/indigo gradients in both light and dark modes, 120Hz Compose UI with warm reusable editor pooling, formatted frame-0 transition previews with brand icons, context-aware Android status/navigation bars, and instant Windows tray reopen (keeps WebView2 warm in the background).
- **Private sync & compressed backups** — optional two-way Google Drive (`drive.appdata`) sync using per-device files, field-level LWW stamps, permanent tombstones, atomic SQLite merges, and optional Gemini API key & model sync (strictly excluded from manual `.plico.gz` backups). Both Windows and Android share the RFC 8252 localhost loopback OAuth2 PKCE flow.
- **Verified updates** — built-in Windows (NSIS) and Android (`PackageInstaller`) updaters with fail-closed Ed25519 manifest signatures and SHA-256 verification under the hood.

## Architecture

```mermaid
flowchart TB
  subgraph Clients["Client Apps"]
    WIN["Windows App\n(Tauri 2.13 + React 19 + Tiptap 3)"]
    AND["Android App\n(Kotlin + Jetpack Compose M3 + Shared Editor)"]
  end

  subgraph Core["Shared Native Core (Rust)"]
    CORE["plico-core\n(Domain, Merge, Reminders, Bin)"]
    AI["ai_safety.rs\n(Zero-Data-Loss AI Verifier)"]
    DB[("Local SQLite\n(Bundled, FTS5, Offline-First)")]
    CORE --> DB
    CORE --> AI
  end

  subgraph Optional["Optional Integrations"]
    GDRIVE["Google Drive API\n(Hidden appDataFolder + PKCE)"]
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
  AI -.->|Optional Review & Format| GEMINI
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
core/                 Shared Rust + SQLite core (plico-core, ai_safety, sync, gzip backups)
src-tauri/            Windows Tauri 2.13 shell, warm tray lifecycle, updater, external URL guard
desktop/              React 19 + Tiptap 3 + live Markdown + Vite 7 frontend (shared with Android)
android/              Kotlin + Jetpack Compose app, onboarding, M3 pickers, JNI wrapper, sync & updater
website/              Landing page (https://plico.kuberbassi.com), /privacy/, /terms/, SEO/LLM files
scripts/release/      SemVer bump, multi-manifest stamper, Ed25519 checksum signer
keys/                 Public Ed25519 verification key (private key stored outside git)
.github/workflows/    CI (quality.yml), website deploy (pages.yml), release pipeline (release.yml)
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
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace --locked
npm.cmd --prefix desktop run build
```

<details>
<summary>Optional integrations and reminders</summary>

### Connect Google Drive

Local functionality works immediately offline. To enable cloud sync, create a Google Cloud project, enable the **Google Drive API**, configure the OAuth consent screen with scope `https://www.googleapis.com/auth/drive.appdata`, and configure a single Desktop OAuth client (`PLICO_GOOGLE_CLIENT_ID` and `PLICO_GOOGLE_CLIENT_SECRET`). Both Windows and Android use RFC 8252 localhost loopback OAuth2 PKCE (Chrome Custom Tabs on Android), so they share the exact same private `appDataFolder` without Play Services SHA-1 mismatches.

Edits to independent fields merge automatically; concurrent edits to the same field resolve by the most recent revision. Deleted items stay as tombstones so offline devices cannot resurrect stale copies. Your optional Gemini API key and model sync across connected devices through this private Drive snapshot, while manual `.plico.gz` backups always exclude secrets.

[Google Drive appDataFolder](https://developers.google.com/workspace/drive/api/guides/appdata) · [OAuth 2.0 for Native Apps (RFC 8252)](https://developers.google.com/identity/protocols/oauth2/native-app)

### Reminders and Gemini

- **Windows:** Runs its reminder scheduler in the system tray with the WebView2 window kept warm for instant reopen; quit from the tray menu to exit completely.
- **Android:** Uses native alarms and notifications (`POST_NOTIFICATIONS` and `SCHEDULE_EXACT_ALARM`).
- **Gemini (optional):** Add your own API key in Settings for `Reformat`, `Organise`, `Simplify & clarify`, and `Generate snippet`. Every AI run goes through `core/src/ai_safety.rs` (zero-data-loss checks, automatic embed/attachment/code restoration, and `Revised / Original` review) before touching your note. Local `Tidy spacing` works completely offline.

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
