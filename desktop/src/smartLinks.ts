import Link from "@tiptap/extension-link";
import { mergeAttributes } from "@tiptap/core";
import { Plugin, PluginKey } from "@tiptap/pm/state";
import { AddMarkStep, ReplaceStep } from "@tiptap/pm/transform";
import type { MarkType, ResolvedPos } from "@tiptap/pm/model";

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

const LINK_BOUNDARY_KEY = new PluginKey("plicoLinkBoundary");

function linkHrefAt($pos: ResolvedPos, side: "before" | "after", linkType: MarkType): string | null {
  const node = side === "before" ? $pos.nodeBefore : $pos.nodeAfter;
  if (!node?.isText) return null;
  const mark = node.marks.find((m) => m.type === linkType);
  const href = mark ? String(mark.attrs.href ?? "") : "";
  return href || null;
}

function deletedLinkHrefs(doc: import("@tiptap/pm/model").Node, from: number, to: number, linkType: MarkType): Set<string> {
  const hrefs = new Set<string>();
  const safeFrom = Math.max(0, Math.min(from, doc.content.size));
  const safeTo = Math.max(safeFrom, Math.min(to, doc.content.size));
  if (safeFrom === safeTo) return hrefs;
  doc.nodesBetween(safeFrom, safeTo, (node) => {
    if (!node.isText) return;
    const mark = node.marks.find((m) => m.type === linkType);
    if (mark?.attrs.href) hrefs.add(String(mark.attrs.href));
  });
  return hrefs;
}

function hasAdjacentSameHref($from: ResolvedPos, $to: ResolvedPos, hrefs: Set<string>, linkType: MarkType): boolean {
  const beforeHref = linkHrefAt($from, "before", linkType);
  const afterHref = linkHrefAt($to, "after", linkType);
  return Boolean((beforeHref && hrefs.has(beforeHref)) || (afterHref && hrefs.has(afterHref)));
}

/**
 * Prevents sticky link marks when deleting, backspacing, or replacing an entire
 * linked span (desktop & Android IME), while keeping edits inside an existing link intact.
 */
function createLinkBoundaryPlugin(linkType: MarkType) {
  return new Plugin({
    key: LINK_BOUNDARY_KEY,
    props: {
      handleTextInput(view, from, to, text) {
        if (from === to) return false;
        const { doc, schema, storedMarks } = view.state;
        const hrefs = deletedLinkHrefs(doc, from, to, linkType);
        if (!hrefs.size) return false;
        const $from = doc.resolve(from);
        const $to = doc.resolve(to);
        if (hasAdjacentSameHref($from, $to, hrefs, linkType)) return false;
        // Entire linked span is being replaced by fresh typed text -> strip stale link mark.
        const cleanMarks = (storedMarks ?? $from.marks()).filter((m) => m.type !== linkType);
        const tr = view.state.tr
          .replaceWith(from, to, schema.text(text, cleanMarks))
          .setStoredMarks(cleanMarks)
          .setMeta("preventAutolink", true)
          .setMeta("preventLinkCleanup", true);
        view.dispatch(tr);
        return true;
      },
    },
    appendTransaction(transactions, oldState, newState) {
      if (!transactions.some((t) => t.docChanged)) return null;
      if (
        transactions.some(
          (t) =>
            t.getMeta("history$") ||
            t.getMeta("preventLinkCleanup") ||
            t.getMeta("preventAutolink") ||
            t.steps.some((s) => s instanceof AddMarkStep && s.mark.type === linkType),
        )
      ) {
        return null;
      }

      let tr = newState.tr;
      let changed = false;

      // 1) Strip stale link mark from any replacement text inserted directly over a removed link (e.g. Android IME).
      let prevDoc = oldState.doc;
      for (const tx of transactions) {
        for (let i = 0; i < tx.steps.length; i++) {
          const step = tx.steps[i];
          if (!(step instanceof ReplaceStep)) {
            prevDoc = tx.docs[i + 1] ?? prevDoc;
            continue;
          }
          if (step.from < step.to) {
            const hrefs = deletedLinkHrefs(prevDoc, step.from, step.to, linkType);
            if (hrefs.size > 0 && step.slice.size > 0) {
              const stepDoc = tx.docs[i + 1] ?? newState.doc;
              const insEnd = Math.min(step.from + step.slice.size, stepDoc.content.size);
              const $before = prevDoc.resolve(Math.min(step.from, prevDoc.content.size));
              const $after = prevDoc.resolve(Math.min(step.to, prevDoc.content.size));
              if (!hasAdjacentSameHref($before, $after, hrefs, linkType)) {
                const map = tx.mapping.slice(i + 1);
                const mappedFrom = map.map(step.from);
                const mappedTo = map.map(insEnd);
                if (mappedFrom < mappedTo && tr.doc.rangeHasMark(mappedFrom, mappedTo, linkType)) {
                  tr = tr.removeMark(mappedFrom, mappedTo, linkType);
                  changed = true;
                }
              }
            }
          }
          prevDoc = tx.docs[i + 1] ?? prevDoc;
        }
      }

      // 2) Clear stale link from storedMarks after deleting/replacing linked text when no adjacent link remains.
      if (newState.selection.empty) {
        let deletedHrefs = new Set<string>();
        let d = oldState.doc;
        for (const tx of transactions) {
          for (let i = 0; i < tx.steps.length; i++) {
            const step = tx.steps[i];
            if (step instanceof ReplaceStep && step.from < step.to) {
              deletedLinkHrefs(d, step.from, step.to, linkType).forEach((h) => deletedHrefs.add(h));
            }
            d = tx.docs[i + 1] ?? d;
          }
        }
        if (deletedHrefs.size > 0) {
          const { $from } = tr.selection;
          if (!hasAdjacentSameHref($from, $from, deletedHrefs, linkType)) {
            const effective = tr.storedMarks ?? newState.storedMarks ?? $from.marks();
            if (effective.some((m) => m.type === linkType)) {
              tr = tr.setStoredMarks(effective.filter((m) => m.type !== linkType));
              changed = true;
            }
          }
        }
      }

      if (!changed) return null;
      return tr.setMeta("preventLinkCleanup", true).setMeta("preventAutolink", true);
    },
  });
}

export const SmartLink = Link.extend({
  inclusive() {
    // Keep typing at either boundary of a link as plain text instead of stretching the link.
    return false;
  },
  addProseMirrorPlugins() {
    const parentPlugins = this.parent?.() ?? [];
    return [...parentPlugins, createLinkBoundaryPlugin(this.type)];
  },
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
