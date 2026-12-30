import { useEffect, useState } from "react";

export const REPO_URL = "https://github.com/kuberbassi/plico";
export const RELEASES_LATEST_URL = `${REPO_URL}/releases/latest`;
const LATEST_RELEASE_API = "https://api.github.com/repos/kuberbassi/plico/releases/latest";
const RELEASE_CACHE_KEY = "plico-latest-release-v1";
const RELEASE_CACHE_TTL_MS = 5 * 60 * 1000;

const ALLOWED_DOWNLOAD_PREFIXES = [
  "https://github.com/kuberbassi/plico/releases/download/",
  "https://objects.githubusercontent.com/",
  "https://release-assets.githubusercontent.com/",
];

export type LatestReleaseState = {
  status: "loading" | "ready" | "unpublished" | "unavailable";
  tag: string | null;
  releaseUrl: string;
  windowsUrl: string;
  windowsName: string | null;
  windowsSize: string | null;
  androidUrl: string;
  androidName: string | null;
  androidSize: string | null;
  hasWindowsAsset: boolean;
  hasAndroidAsset: boolean;
  preferredPlatform: "windows" | "android";
};

function isTrustedDownloadUrl(url: string): boolean {
  const trimmed = String(url || "").trim();
  return ALLOWED_DOWNLOAD_PREFIXES.some((prefix) => trimmed.startsWith(prefix));
}

function formatSize(bytes: unknown): string | null {
  const n = Number(bytes);
  if (!Number.isFinite(n) || n <= 0) return null;
  if (n >= 1024 * 1024) return `${(n / (1024 * 1024)).toFixed(1)} MB`;
  return `${Math.max(1, Math.round(n / 1024))} KB`;
}

function detectPreferredPlatform(): "windows" | "android" {
  if (typeof navigator === "undefined") return "windows";
  return /android/i.test(navigator.userAgent) ? "android" : "windows";
}

type GitHubAsset = {
  name?: string;
  browser_download_url?: string;
  size?: number;
};

type GitHubReleasePayload = {
  tag_name?: string;
  html_url?: string;
  assets?: GitHubAsset[];
};

type CachedRelease = {
  ts: number;
  status: "ready" | "unpublished";
  data?: Partial<LatestReleaseState>;
};

function readCachedRelease(): CachedRelease | null {
  try {
    const raw = sessionStorage.getItem(RELEASE_CACHE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as CachedRelease;
    if (!parsed || typeof parsed.ts !== "number" || Date.now() - parsed.ts > RELEASE_CACHE_TTL_MS) {
      return null;
    }
    return parsed;
  } catch {
    return null;
  }
}

function writeCachedRelease(entry: CachedRelease): void {
  try {
    sessionStorage.setItem(RELEASE_CACHE_KEY, JSON.stringify(entry));
  } catch {
    // Ignore storage quota or private browsing errors.
  }
}

export function useLatestRelease(): LatestReleaseState {
  const [state, setState] = useState<LatestReleaseState>(() => {
    const base: LatestReleaseState = {
      status: "loading",
      tag: null,
      releaseUrl: RELEASES_LATEST_URL,
      windowsUrl: RELEASES_LATEST_URL,
      windowsName: null,
      windowsSize: null,
      androidUrl: RELEASES_LATEST_URL,
      androidName: null,
      androidSize: null,
      hasWindowsAsset: false,
      hasAndroidAsset: false,
      preferredPlatform: detectPreferredPlatform(),
    };
    const cached = typeof window !== "undefined" ? readCachedRelease() : null;
    if (!cached) return base;
    if (cached.status === "unpublished") return { ...base, status: "unpublished" };
    return { ...base, ...cached.data, status: "ready", preferredPlatform: base.preferredPlatform };
  });

  useEffect(() => {
    if (readCachedRelease()) return;
    let active = true;
    const controller = new AbortController();

    fetch(LATEST_RELEASE_API, {
      headers: { Accept: "application/vnd.github+json" },
      signal: controller.signal,
    })
      .then(async (res) => {
        if (!active) return;
        if (res.status === 404) {
          writeCachedRelease({ ts: Date.now(), status: "unpublished" });
          setState((prev) => ({ ...prev, status: "unpublished" }));
          return;
        }
        if (!res.ok) {
          setState((prev) => ({ ...prev, status: "unavailable" }));
          return;
        }
        const data = (await res.json()) as GitHubReleasePayload;
        if (!active) return;

        const tag = typeof data.tag_name === "string" && data.tag_name.trim() ? data.tag_name.trim() : null;
        const releaseUrl =
          typeof data.html_url === "string" && data.html_url.startsWith("https://github.com/kuberbassi/plico/releases/")
            ? data.html_url
            : RELEASES_LATEST_URL;
        const assets = Array.isArray(data.assets) ? data.assets : [];

        const winAsset =
          assets.find((a) => /-windows-x64-setup\.exe$/i.test(a.name || "")) ||
          assets.find((a) => /-setup\.exe$/i.test(a.name || "")) ||
          assets.find((a) => /\.exe$/i.test(a.name || ""));
        const androidAsset =
          assets.find((a) => /-android-universal\.apk$/i.test(a.name || "")) ||
          assets.find((a) => /\.apk$/i.test(a.name || ""));

        const validWinUrl =
          winAsset?.browser_download_url && isTrustedDownloadUrl(winAsset.browser_download_url)
            ? winAsset.browser_download_url
            : null;

        const nextData: Partial<LatestReleaseState> = {
          tag,
          releaseUrl,
          windowsUrl: validWinUrl || releaseUrl,
          windowsName: validWinUrl ? winAsset?.name || null : null,
          windowsSize: validWinUrl ? formatSize(winAsset?.size) : null,
          // Per workspace release standard, Android links to the release page to avoid mobile browser CDN stalls at 100%.
          androidUrl: releaseUrl,
          androidName: androidAsset?.name || null,
          androidSize: formatSize(androidAsset?.size),
          hasWindowsAsset: Boolean(validWinUrl),
          hasAndroidAsset: Boolean(androidAsset),
        };
        writeCachedRelease({ ts: Date.now(), status: "ready", data: nextData });
        setState((prev) => ({ ...prev, status: "ready", ...nextData }));
      })
      .catch(() => {
        if (!active) return;
        setState((prev) => ({ ...prev, status: "unavailable" }));
      });

    return () => {
      active = false;
      controller.abort();
    };
  }, []);

  return state;
}
