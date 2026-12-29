import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { ArrowClockwise, ArrowSquareOut, DownloadSimple } from "@phosphor-icons/react";

export type UpdateInfo = {
  currentVersion: string;
  latestVersion: string;
  updateAvailable: boolean;
  releaseUrl: string;
  downloadUrl: string | null;
  assetName: string | null;
  assetSize: number;
  sha256Digest: string | null;
  checksumsUrl?: string | null;
  checksumsSigUrl?: string | null;
  notes: string;
};

type UpdateProgress = {
  stage: string;
  downloadedBytes: number;
  totalBytes: number;
  percent: number;
};

const CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000;
const LAST_CHECK_KEY = "plico-last-update-check-ms";
const MANUAL_COOLDOWN_MS = 2500;

function cleanReleaseNotes(raw: string): string {
  const lines = raw
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(
      (line) =>
        line.length > 0 &&
        !/^#{1,6}\s*(what's changed|full changelog|new contributors)/i.test(line) &&
        !/^\*\*full changelog\*\*/i.test(line),
    )
    .map((line) =>
      line
        .replace(/^[-*]\s+/, "")
        .replace(/\s+by\s+@\S+\s+in\s+https?:\/\/\S+/gi, "")
        .replace(/\[([^\]]+)\]\(https?:\/\/[^)]+\)/g, "$1")
        .trim(),
    )
    .filter(Boolean);
  return lines.slice(0, 4).join(" • ");
}

export function DesktopUpdateCard() {
  const [version, setVersion] = useState("...");
  const [info, setInfo] = useState<UpdateInfo | null>(null);
  const [checking, setChecking] = useState(false);
  const [installing, setInstalling] = useState(false);
  const [progress, setProgress] = useState<UpdateProgress | null>(null);
  const [message, setMessage] = useState(
    "Checks GitHub Releases automatically on launch and every 6 hours.",
  );
  const [isError, setIsError] = useState(false);
  const inFlightRef = useRef(false);
  const lastManualRef = useRef(0);

  useEffect(() => {
    invoke<string>("app_version").then(setVersion).catch(() => {});
    const unlistenPromise = listen<UpdateProgress>("update-progress", (event) => {
      setProgress(event.payload);
    });
    return () => {
      unlistenPromise.then((unlisten) => unlisten());
    };
  }, []);

  const checkNow = async (manual: boolean) => {
    const now = Date.now();
    if (inFlightRef.current || installing) return;
    if (manual && now - lastManualRef.current < MANUAL_COOLDOWN_MS) return;
    inFlightRef.current = true;
    if (manual) lastManualRef.current = now;
    setChecking(true);
    setIsError(false);
    if (manual) setMessage("Checking GitHub Releases...");
    try {
      const result = await invoke<UpdateInfo>("check_for_update");
      setInfo(result);
      setVersion(result.currentVersion);
      localStorage.setItem(LAST_CHECK_KEY, String(Date.now()));
      if (result.updateAvailable) {
        setMessage(`Plico v${result.latestVersion} is ready to install.`);
      } else {
        setMessage(`You're on the latest version (v${result.currentVersion}).`);
      }
    } catch (error) {
      const text = error instanceof Error ? error.message : String(error);
      setIsError(!text.includes("No public release"));
      setMessage(
        text.includes("No public release")
          ? "No public release published yet."
          : text,
      );
    } finally {
      inFlightRef.current = false;
      setChecking(false);
    }
  };

  useEffect(() => {
    const last = Number(localStorage.getItem(LAST_CHECK_KEY) || "0");
    if (!last || Date.now() - last >= CHECK_INTERVAL_MS) {
      const timer = setTimeout(() => {
        void checkNow(false);
      }, 2500);
      return () => clearTimeout(timer);
    }
  }, []);

  const install = async () => {
    if (!info || inFlightRef.current || installing) return;
    inFlightRef.current = true;
    setInstalling(true);
    setIsError(false);
    setMessage("Downloading & verifying update...");
    try {
      await invoke("download_and_install_update", { info });
      setMessage("Launching installer...");
    } catch (error) {
      setIsError(true);
      setMessage(error instanceof Error ? error.message : String(error));
      setInstalling(false);
    } finally {
      inFlightRef.current = false;
    }
  };

  const openRelease = () => {
    const target = info?.releaseUrl || "https://github.com/kuberbassi/plico/releases/latest";
    invoke("open_external_url", { url: target }).catch(() => {});
  };

  const cleanedNotes = info?.updateAvailable ? cleanReleaseNotes(info.notes) : "";

  return (
    <div className="settings-section">
      <div className="setting-section-title">
        <span className="settings-icon">
          <DownloadSimple size={20} />
        </span>
        <div>
          <h3>Updates</h3>
          <p>
            Version v{version} &bull; Ed25519 + SHA-256 verified
          </p>
        </div>
      </div>
      <p className={`setting-hint ${isError ? "update-error" : ""}`}>{message}</p>
      {cleanedNotes && <p className="update-notes">{cleanedNotes}</p>}
      {installing && progress && (
        <div className="update-progress" aria-label="Update progress">
          <div className="update-progress-bar" style={{ width: `${progress.percent}%` }} />
        </div>
      )}
      <div className="setting-actions" style={{ marginTop: 10 }}>
        {info?.updateAvailable && (
          <button type="button" className="text-button" onClick={openRelease}>
            Notes <ArrowSquareOut size={14} />
          </button>
        )}
        <button
          type="button"
          className="tonal"
          disabled={checking || installing}
          onClick={() => void checkNow(true)}
        >
          <ArrowClockwise size={15} /> {checking ? "Checking..." : "Check now"}
        </button>
        {info?.updateAvailable && info.downloadUrl && (
          <button
            type="button"
            className="primary"
            disabled={installing}
            onClick={() => void install()}
          >
            {installing
              ? progress?.stage === "verifying"
                ? "Verifying..."
                : `${progress?.percent ?? 0}%`
              : `Install v${info.latestVersion}`}
          </button>
        )}
      </div>
    </div>
  );
}
