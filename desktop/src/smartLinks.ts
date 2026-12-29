import Link from "@tiptap/extension-link";
import { mergeAttributes } from "@tiptap/core";

export type LinkSite =
  | "youtube"
  | "github"
  | "notion"
  | "google"
  | "udemy"
  | "reddit"
  | "x"
  | "discord"
  | "figma"
  | "spotify"
  | "attachment"
  | "web";

const SITE_LABELS: Record<LinkSite, string> = {
  youtube: "YouTube",
  github: "GitHub",
  notion: "Notion",
  google: "Google",
  udemy: "Udemy",
  reddit: "Reddit",
  x: "X",
  discord: "Discord",
  figma: "Figma",
  spotify: "Spotify",
  attachment: "Attachment",
  web: "Link",
};

export function linkSiteLabel(site: LinkSite): string {
  return SITE_LABELS[site];
}

export function detectLinkSite(href: string): LinkSite {
  const raw = (href || "").trim();
  if (raw.startsWith("attachment:")) return "attachment";
  try {
    const host = new URL(raw).hostname.toLowerCase().replace(/^www\./, "");
    if (host === "youtu.be" || host.endsWith("youtube.com")) return "youtube";
    if (host === "github.com" || host === "gist.github.com") return "github";
    if (host.endsWith("notion.so") || host.endsWith("notion.site")) return "notion";
    if (host === "google.com" || host.endsWith(".google.com") || host === "goo.gl") return "google";
    if (host.endsWith("udemy.com")) return "udemy";
    if (host === "redd.it" || host.endsWith("reddit.com")) return "reddit";
    if (host === "x.com" || host === "twitter.com") return "x";
    if (host === "discord.gg" || host.endsWith("discord.com")) return "discord";
    if (host.endsWith("figma.com")) return "figma";
    if (host === "open.spotify.com" || host.endsWith("spotify.com")) return "spotify";
  } catch {
    // Non-URL / relative link falls back to generic web icon.
  }
  return "web";
}

function titleFromSlug(slug: string): string {
  let clean = slug;
  try {
    clean = decodeURIComponent(clean);
  } catch {
    // Keep raw segment if percent-encoding is malformed.
  }
  clean = clean
    .replace(/\.[a-z0-9]{1,5}$/i, "")
    .replace(/[-_]+/g, " ")
    .replace(/\s+/g, " ")
    .trim();
  if (!clean) return "";
  const formatted = clean.charAt(0).toUpperCase() + clean.slice(1);
  return formatted.length > 56 ? `${formatted.slice(0, 53).trimEnd()}...` : formatted;
}

export function shortHost(href: string): string {
  try {
    return new URL(href.trim()).hostname.replace(/^www\./i, "");
  } catch {
    return href.trim();
  }
}

export function prettyLinkLabel(href: string): string {
  const raw = href.trim();
  if (!/^https?:\/\//i.test(raw)) return raw;
  try {
    const url = new URL(raw);
    const host = url.hostname.toLowerCase().replace(/^www\./, "");
    const parts = url.pathname.split("/").filter(Boolean);

    if (host === "youtu.be" && parts[0]) {
      return `YouTube · ${parts[0]}`;
    }
    if (host.endsWith("youtube.com")) {
      const vid = url.searchParams.get("v");
      const list = url.searchParams.get("list");
      if (vid && list) return `YouTube · ${vid} (playlist)`;
      if (vid) return `YouTube · ${vid}`;
      if (list) return "YouTube playlist";
      if (parts[0] === "shorts" && parts[1]) return `YouTube Short · ${parts[1]}`;
      if (parts[0]?.startsWith("@")) return `YouTube · ${parts[0]}`;
      return "YouTube";
    }
    if (host === "github.com" && parts.length >= 2) {
      return `${parts[0]}/${parts[1]}${parts.length > 2 ? ` · ${parts[parts.length - 1]}` : ""}`;
    }
    if (host.endsWith("udemy.com") && parts[0] === "course" && parts[1]) {
      return `${titleFromSlug(parts[1])} · udemy.com`;
    }
    if (parts.length > 0) {
      const candidate = [...parts].reverse().find((seg) => seg.length > 3 && !/^\d+$/.test(seg) && !/^(learn|lecture|overview|index|home|watch)$/i.test(seg));
      if (candidate) {
        const pretty = titleFromSlug(candidate);
        if (pretty.length >= 4) return `${pretty} · ${host}`;
      }
      const joined = `${host}/${parts.join("/")}`;
      return joined.length > 54 ? `${joined.slice(0, 51)}...` : joined;
    }
    return host;
  } catch {
    return raw.length > 54 ? `${raw.slice(0, 51)}...` : raw;
  }
}

export function isSingleHttpUrl(text: string): boolean {
  const trimmed = text.trim();
  if (!trimmed || /\s/.test(trimmed)) return false;
  try {
    const parsed = new URL(trimmed);
    return parsed.protocol === "http:" || parsed.protocol === "https:";
  } catch {
    return false;
  }
}

/**
 * Returns true if every non-empty line in `text` is a standalone HTTP(S) URL.
 * Used to turn pasted lists of raw links into clean Notion-style titled links.
 */
export function parseRawUrlLines(text: string): string[] | null {
  const lines = text.replace(/\r\n/g, "\n").split("\n").map((l) => l.trim()).filter(Boolean);
  if (!lines.length || lines.length > 25) return null;
  if (!lines.every(isSingleHttpUrl)) return null;
  return lines;
}

export const SmartLink = Link.extend({
  renderHTML({ HTMLAttributes }) {
    const href = String(HTMLAttributes.href ?? "");
    const site = detectLinkSite(href);
    return [
      "a",
      mergeAttributes(this.options.HTMLAttributes, HTMLAttributes, {
        "data-link-site": site,
        title: href || undefined,
      }),
      0,
    ];
  },
}).configure({
  openOnClick: false,
  protocols: ["attachment"],
  autolink: true,
  linkOnPaste: true,
});
