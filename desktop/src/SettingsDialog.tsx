import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { openUrl } from "@tauri-apps/plugin-opener";
import {
  ArrowSquareOut,
  Cloud,
  DownloadSimple,
  EnvelopeSimple,
  GithubLogo,
  Globe,
  Monitor,
  Moon,
  ShieldCheck,
  Sun,
  TextAlignLeft,
  UploadSimple,
} from "@phosphor-icons/react";
import { DesktopUpdateCard } from "./DesktopUpdateCard";
import { SelectField } from "./ReminderFields";
import type { SettingsData, ThemeMode } from "./types";

const GEMINI_MODELS = [
  { id: "gemini-3.1-flash-lite", label: "Gemini 3.1 Flash-Lite (Fastest)" },
  { id: "gemini-2.5-flash", label: "Gemini 2.5 Flash (Balanced)" },
  { id: "gemini-2.5-flash-lite", label: "Gemini 2.5 Flash-Lite" },
  { id: "gemini-2.5-pro", label: "Gemini 2.5 Pro (Best quality)" },
];

const BIN_RETENTION_OPTIONS = [15, 30, 60, 90];

export function formatLastSync(raw: string | null | undefined): string {
  if (!raw) return "Not synced yet";
  const ms = Number(raw);
  if (!Number.isFinite(ms) || ms <= 0) return "Not synced yet";
  const diffSec = Math.max(0, Math.floor((Date.now() - ms) / 1000));
  const absolute = new Date(ms).toLocaleString([], {
    month: "short",
    day: "numeric",
    hour: "numeric",
    minute: "2-digit",
  });
  if (diffSec < 60) return `Last synced just now · ${absolute}`;
  if (diffSec < 3600) return `Last synced ${Math.floor(diffSec / 60)}m ago · ${absolute}`;
  if (diffSec < 86400) return `Last synced ${Math.floor(diffSec / 3600)}h ago · ${absolute}`;
  return `Last synced ${absolute}`;
}

function formatBytes(bytes: number) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function SettingsDialog({
  core,
  settings,
  themeMode,
  setThemeMode,
  sync,
  refresh,
  report,
  syncing,
}: {
  core: <T>(op: string, args?: Record<string, unknown>) => Promise<T>;
  settings: SettingsData | null;
  themeMode: ThemeMode;
  setThemeMode: (mode: ThemeMode) => void;
  sync: () => void;
  refresh: () => Promise<void>;
  report: (error: unknown) => void;
  syncing: boolean;
}) {
  const [key, setKey] = useState("");
  const [backupNotice, setBackupNotice] = useState("");
  const [driveNotice, setDriveNotice] = useState("");
  const [driveBusy, setDriveBusy] = useState(false);
  const [driveLatest, setDriveLatest] = useState<{ fileId: string; name: string; size: number; modifiedTime: string; isOwnDevice?: boolean } | null>(null);
  const [driveHint, setDriveHint] = useState(false);
  const [backupBusy, setBackupBusy] = useState(false);
  const backupInput = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (!settings?.driveConnected) {
      setDriveLatest(null);
      return;
    }
    let active = true;
    core<{ fileId: string; name: string; size: number; modifiedTime: string; isOwnDevice?: boolean } | null>("drive_latest")
      .then((res) => { if (active) setDriveLatest(res); })
      .catch(() => { if (active) setDriveLatest(null); });
    return () => { active = false; };
  }, [settings?.driveConnected, settings?.lastSync]);

  const downloadDriveLatest = async () => {
    setDriveBusy(true);
    setDriveNotice("");
    try {
      const res = await core<{ name: string; data: string }>("drive_download", { fileId: driveLatest?.fileId ?? "" });
      const blob = new Blob([res.data], { type: "application/json" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = res.name || "plico-cloud-snapshot.json";
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
      setDriveNotice(`Downloaded ${res.name || "latest cloud snapshot"}.`);
    } catch (error) {
      report(error);
    } finally {
      setDriveBusy(false);
    }
  };

  const restoreDriveLatest = async () => {
    if (!window.confirm("Merge the latest Google Drive snapshot into your local workspace? Newer local edits and deletions are kept.")) return;
    setDriveBusy(true);
    setDriveNotice("");
    try {
      const res = await core<{ mergedItems: number; mergedAttachments?: number }>("drive_restore", { fileId: driveLatest?.fileId ?? "" });
      await refresh();
      const att = res.mergedAttachments ?? 0;
      setDriveNotice(
        res.mergedItems === 0 && att === 0
          ? "Already up to date with Drive snapshot."
          : `Merged ${res.mergedItems} updated item${res.mergedItems === 1 ? "" : "s"}${att > 0 ? ` and ${att} file${att === 1 ? "" : "s"}` : ""} from Drive.`,
      );
    } catch (error) {
      report(error);
    } finally {
      setDriveBusy(false);
    }
  };

  const [startup, setStartup] = useState(false);
  const [startupReady, setStartupReady] = useState(false);

  useEffect(() => {
    invoke<boolean>("startup_enabled")
      .then((value) => { setStartup(value); setStartupReady(true); })
      .catch(report);
  }, []);

  const toggleStartup = async () => {
    try { setStartup(await invoke<boolean>("set_startup", { enabled: !startup })); }
    catch (error) { report(error); }
  };

  async function connect() {
    try { const url = await core<string>("drive_connect"); await openUrl(url); }
    catch (error) { report(error); }
  }

  async function exportBackup() {
    setBackupBusy(true); setBackupNotice(""); setDriveHint(false);
    try {
      const res = await core<{ data: string; rawBytes: number; compressedBytes: number; savedPercent: number }>(
        "export_backup_compressed",
      );
      const binary = Uint8Array.from(atob(res.data), (ch) => ch.charCodeAt(0));
      const blob = new Blob([binary], { type: "application/gzip" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `plico-backup-${new Date().toISOString().slice(0, 10)}.plico.gz`;
      document.body.appendChild(a); a.click(); a.remove(); URL.revokeObjectURL(url);
      setBackupNotice(
        `Exported ${formatBytes(res.compressedBytes)} (${res.savedPercent}% smaller than ${formatBytes(res.rawBytes)}). Secrets excluded.`,
      );
    } catch (error) {
      report(error);
    } finally {
      setBackupBusy(false);
    }
  }

  async function importBackup(file: File) {
    setBackupBusy(true); setBackupNotice(""); setDriveHint(false);
    try {
      const buf = new Uint8Array(await file.arrayBuffer());
      const isGzip = buf.length >= 2 && buf[0] === 0x1f && buf[1] === 0x8b;
      let payload: string;
      if (isGzip) {
        let bin = "";
        for (let i = 0; i < buf.length; i += 8192) bin += String.fromCharCode(...buf.subarray(i, i + 8192));
        payload = btoa(bin);
      } else {
        payload = new TextDecoder("utf-8").decode(buf);
      }
      const res = await core<{
        importedItems: number;
        importedAttachments: number;
        driveWasConnected?: boolean;
        compressed?: boolean;
      }>("import_backup", { data: payload });
      await refresh();
      setBackupNotice(
        `Merged ${res.importedItems} item${res.importedItems === 1 ? "" : "s"} and ${res.importedAttachments} attachment${res.importedAttachments === 1 ? "" : "s"}${res.compressed ? " (compressed)" : ""}.`,
      );
      if (res.driveWasConnected && !settings?.driveConnected) setDriveHint(true);
    } catch (error) {
      report(error);
    } finally {
      setBackupBusy(false);
    }
  }

  async function checkDatabase() {
    setBackupBusy(true); setBackupNotice("");
    try {
      const res = await core<{ ok: boolean; items: number; trashed: number; tombstones: number; attachments: number }>(
        "integrity_check",
      );
      setBackupNotice(
        res.ok
          ? `Healthy · ${res.items} active, ${res.trashed} in bin, ${res.tombstones} tombstones, ${res.attachments} files.`
          : "Integrity check reported an issue.",
      );
    } catch (error) {
      report(error);
    } finally {
      setBackupBusy(false);
    }
  }

  return (
    <>
      <h2>Settings</h2>
      <div className="settings-grid">
        <div className="settings-section">
          <div className="setting-section-title">
            <span className="settings-icon">
              {themeMode === "dark" ? <Moon size={20} /> : themeMode === "light" ? <Sun size={20} /> : <Monitor size={20} />}
            </span>
            <div>
              <h3>Appearance</h3>
              <p>Choose light, dark, or match Windows</p>
            </div>
          </div>
          <div className="theme-segmented" role="group" aria-label="Appearance">
            <button type="button" aria-pressed={themeMode === "light"} onClick={() => setThemeMode("light")}>
              <Sun size={16} />Light
            </button>
            <button type="button" aria-pressed={themeMode === "dark"} onClick={() => setThemeMode("dark")}>
              <Moon size={16} />Dark
            </button>
            <button type="button" aria-pressed={themeMode === "system"} onClick={() => setThemeMode("system")}>
              <Monitor size={16} />System
            </button>
          </div>
        </div>

        <div className="settings-section settings-account">
          <div className="setting-section-title">
            <span className="settings-icon"><Cloud size={21} /></span>
            <div>
              <h3>Google Drive</h3>
              <p>
                {settings?.driveConnected
                  ? formatLastSync(settings.lastSync)
                  : "Sync notes and todos across your devices"}
              </p>
            </div>
          </div>
          {settings?.driveConnected ? (
            <>
              <div className="setting-actions">
                <button className="text-button" onClick={() => core("drive_disconnect").then(refresh).catch(report)}>
                  Disconnect
                </button>
                <button className="tonal" onClick={sync} disabled={syncing || driveBusy}>
                  {syncing ? "Syncing..." : "Sync now"}
                </button>
              </div>
              {driveLatest && (
                <div className="backup-retention" style={{ marginTop: 12 }}>
                  <div className="backup-retention-head">
                    <strong>{driveLatest.isOwnDevice ? "Latest cloud snapshot (this device)" : "Latest cloud snapshot"}</strong>
                    <span>
                      {driveLatest.modifiedTime ? new Date(driveLatest.modifiedTime).toLocaleString([], { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" }) : driveLatest.name}
                      {driveLatest.size > 0 ? ` · ${formatBytes(driveLatest.size)}` : ""}
                    </span>
                  </div>
                  <div className="backup-actions">
                    <button type="button" className="tonal" disabled={driveBusy || syncing} onClick={() => void downloadDriveLatest()}>
                      <DownloadSimple size={15} />Download
                    </button>
                    <button type="button" className="primary" disabled={driveBusy || syncing} onClick={() => void restoreDriveLatest()}>
                      <UploadSimple size={15} />Restore
                    </button>
                  </div>
                </div>
              )}
              {driveNotice && <p className="setting-hint">{driveNotice}</p>}
            </>
          ) : (
            <button className="tonal connect-drive" disabled={!settings?.driveOAuthConfigured} onClick={connect}>
              Connect Google Drive <ArrowSquareOut size={16} />
            </button>
          )}
          {!settings?.driveConnected && !settings?.driveOAuthConfigured && (
            <p className="setting-hint">Drive sign-in is available in configured builds.</p>
          )}
        </div>

        <div className="settings-section">
          <div className="setting-section-title">
            <span className="settings-icon"><TextAlignLeft size={21} /></span>
            <div>
              <h3>Gemini</h3>
              <p>Optional text reformatting and organisation</p>
            </div>
          </div>
          <label>
            API key
            <input
              type="password"
              autoComplete="off"
              value={key}
              placeholder={settings?.geminiConfigured ? "API key saved" : "Enter Gemini API key"}
              onChange={(event) => setKey(event.target.value)}
            />
          </label>
          <label style={{ marginTop: 10 }}>
            Model
            <SelectField
              label="Gemini model"
              className="settings-select-trigger"
              value={settings?.geminiModel || "gemini-3.1-flash-lite"}
              options={GEMINI_MODELS.map((m) => ({ value: m.id, label: m.label }))}
              onChange={(model) => void core("gemini_config", { model }).then(refresh).catch(report)}
            />
          </label>
          <div className="setting-actions">
            <button
              type="button"
              className="text-button"
              onClick={() => invoke("open_external_url", { url: "https://aistudio.google.com/apikey" }).catch(report)}
            >
              Get API key <ArrowSquareOut size={14} />
            </button>
            {settings?.geminiConfigured && (
              <button className="text-button" onClick={() => core("gemini_config", { key: "" }).then(refresh).catch(report)}>
                Remove
              </button>
            )}
            <button
              className="primary"
              disabled={!key.trim()}
              onClick={() => core("gemini_config", { key: key.trim() }).then(() => { setKey(""); return refresh(); }).catch(report)}
            >
              Save key
            </button>
          </div>
        </div>

        <div className="settings-section">
          <div className="setting-section-title">
            <span className="settings-icon"><ShieldCheck size={20} /></span>
            <div>
              <h3>Backup &amp; storage</h3>
              <p>Compressed local backups. API keys and tokens are excluded.</p>
            </div>
          </div>
          <div className="backup-actions">
            <button type="button" className="tonal" disabled={backupBusy} onClick={exportBackup}>
              <DownloadSimple size={16} />Export
            </button>
            <button type="button" className="tonal" disabled={backupBusy} onClick={() => backupInput.current?.click()}>
              <UploadSimple size={16} />Import
            </button>
            <button type="button" className="text-button backup-check-btn" disabled={backupBusy} onClick={checkDatabase}>
              Check data
            </button>
          </div>
          <input
            ref={backupInput}
            type="file"
            hidden
            accept=".gz,.plico,.json,application/gzip,application/json"
            onChange={(event) => {
              const f = event.target.files?.[0];
              if (f) void importBackup(f);
              event.target.value = "";
            }}
          />
          <div className="backup-retention">
            <div className="backup-retention-head">
              <strong>Keep deleted notes in bin</strong>
              <span>Auto-removes after {settings?.binRetentionDays ?? 15} days</span>
            </div>
            <div className="bin-segmented">
              {BIN_RETENTION_OPTIONS.map((days) => (
                <button
                  key={days}
                  type="button"
                  aria-pressed={(settings?.binRetentionDays ?? 15) === days}
                  onClick={() => core("bin_config", { days }).then(refresh).catch(report)}
                >
                  {days}d
                </button>
              ))}
            </div>
          </div>
          {backupNotice && <p className="setting-hint">{backupNotice}</p>}
          {driveHint && !settings?.driveConnected && (
            <button
              type="button"
              className="tonal connect-drive"
              style={{ marginTop: 10 }}
              disabled={!settings?.driveOAuthConfigured}
              onClick={connect}
            >
              Reconnect Google Drive <ArrowSquareOut size={16} />
            </button>
          )}
        </div>

        <div className="settings-section">
          <div className="setting-section-title">
            <span className="settings-icon"><Monitor size={21} /></span>
            <div>
              <h3>Windows</h3>
              <p>Background &amp; tray</p>
            </div>
          </div>
          <div className="setting-row">
            <div>
              <strong>Launch at sign-in</strong>
              <p>Start quietly in the system tray</p>
            </div>
            <button
              type="button"
              className="toggle-switch"
              role="switch"
              aria-label="Launch at sign-in"
              aria-checked={startup}
              disabled={!startupReady}
              onClick={toggleStartup}
            >
              <span />
            </button>
          </div>
          <div className="setting-actions" style={{ marginTop: 12 }}>
            <button
              type="button"
              className="text-button"
              onClick={() => invoke("test_notification").catch(report)}
            >
              Test notification
            </button>
          </div>
        </div>

        <DesktopUpdateCard />
      </div>

      <div className="settings-credits">
        <button
          type="button"
          className="credits-author"
          onClick={() => invoke("open_external_url", { url: "https://kuberbassi.com" }).catch(report)}
        >
          © Kuber Bassi
        </button>
        <div className="credits-links">
          <button
            type="button"
            className="credits-icon"
            title="Plico website"
            aria-label="Plico website"
            onClick={() => invoke("open_external_url", { url: "https://plico.kuberbassi.com" }).catch(report)}
          >
            <Globe size={16} />
          </button>
          <button
            type="button"
            className="credits-icon"
            title="GitHub repository"
            aria-label="GitHub repository"
            onClick={() => invoke("open_external_url", { url: "https://github.com/kuberbassi/plico" }).catch(report)}
          >
            <GithubLogo size={16} />
          </button>
          <button
            type="button"
            className="credits-icon"
            title="Email Kuber Bassi"
            aria-label="Email Kuber Bassi"
            onClick={() => invoke("open_external_url", { url: "mailto:me@kuberbassi.com" }).catch(report)}
          >
            <EnvelopeSimple size={16} />
          </button>
        </div>
      </div>
    </>
  );
}
