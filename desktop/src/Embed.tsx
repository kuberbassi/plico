import { useEffect, useState } from "react";
import { Node, createAtomBlockMarkdownSpec, mergeAttributes } from "@tiptap/core";
import { NodeViewWrapper, ReactNodeViewRenderer, type NodeViewProps } from "@tiptap/react";
import { ArrowSquareOut, ArrowClockwise, PencilSimple, Play, Trash, LinkSimple } from "@phosphor-icons/react";
import { detectLinkSite, isSingleHttpUrl, linkSiteLabel, prettyLinkLabel, shortHost } from "./smartLinks";

export type LinkPreviewData = {
  url: string;
  title?: string;
  description?: string;
  image?: string;
  site?: string;
};

const CACHE_KEY = "plico:embed-cache:v1";
const CACHE_LIMIT = 100;

function readPreviewCache(url: string): LinkPreviewData | null {
  try {
    const raw = localStorage.getItem(CACHE_KEY);
    if (!raw) return null;
    const map = JSON.parse(raw) as Record<string, LinkPreviewData>;
    return map[url] ?? null;
  } catch {
    return null;
  }
}

function writePreviewCache(url: string, data: LinkPreviewData) {
  try {
    const raw = localStorage.getItem(CACHE_KEY);
    const map = raw ? (JSON.parse(raw) as Record<string, LinkPreviewData>) : {};
    delete map[url];
    map[url] = data;
    const keys = Object.keys(map);
    while (keys.length > CACHE_LIMIT) {
      const oldest = keys.shift();
      if (oldest) delete map[oldest];
    }
    localStorage.setItem(CACHE_KEY, JSON.stringify(map));
  } catch {
    // Storage quota or restricted WebView — metadata is still saved in the note itself.
  }
}

function youtubeVideoId(href: string): string | null {
  try {
    const u = new URL(href);
    const host = u.hostname.toLowerCase().replace(/^www\./, "");
    if (host === "youtu.be") {
      const id = u.pathname.split("/").filter(Boolean)[0];
      return id && /^[A-Za-z0-9_-]{6,15}$/.test(id) ? id : null;
    }
    if (host.endsWith("youtube.com")) {
      const v = u.searchParams.get("v");
      if (v && /^[A-Za-z0-9_-]{6,15}$/.test(v)) return v;
      const parts = u.pathname.split("/").filter(Boolean);
      if ((parts[0] === "shorts" || parts[0] === "embed") && parts[1] && /^[A-Za-z0-9_-]{6,15}$/.test(parts[1])) {
        return parts[1];
      }
    }
  } catch {
    return null;
  }
  return null;
}

type EmbedOptions = {
  openLink?: (href: string, label?: string) => void | Promise<void>;
  fetchPreview?: (url: string) => Promise<LinkPreviewData>;
  readAttachment?: (name: string) => Promise<string>;
};

function thumbMime(name: string): string {
  const ext = name.split(".").pop()?.toLowerCase();
  return ext === "png" ? "image/png" : ext === "webp" ? "image/webp" : ext === "gif" ? "image/gif" : "image/jpeg";
}

function EmbedView({ node, updateAttributes, deleteNode, extension, selected, editor, getPos }: NodeViewProps) {
  const opts = extension.options as EmbedOptions;
  const url = String(node.attrs.url ?? "").trim();
  const title = String(node.attrs.title ?? "").trim();
  const description = String(node.attrs.description ?? "").trim();
  const image = String(node.attrs.image ?? "").trim();
  const siteAttr = String(node.attrs.site ?? "").trim();

  const [editing, setEditing] = useState(!url);
  const [draft, setDraft] = useState(url);
  const [loading, setLoading] = useState(false);
  const [offlineNote, setOfflineNote] = useState(false);
  const [imgFailed, setImgFailed] = useState(false);
  const [playing, setPlaying] = useState(false);
  const [resolvedImage, setResolvedImage] = useState(image.startsWith("attachment:") ? "" : image);

  useEffect(() => {
    setImgFailed(false);
    let live = true;
    if (image.startsWith("attachment:")) {
      const name = image.slice("attachment:".length);
      setResolvedImage("");
      opts.readAttachment?.(name)
        .then((data) => { if (live) setResolvedImage(`data:${thumbMime(name)};base64,${data}`); })
        .catch(() => { if (live) setImgFailed(true); });
    } else {
      setResolvedImage(image);
    }
    return () => { live = false; };
  }, [image, opts]);

  const turnIntoLink = () => {
    const pos = typeof getPos === "function" ? getPos() : undefined;
    if (typeof pos !== "number") return;
    const label = title || prettyLinkLabel(url);
    const linkMark = editor.schema.marks.link?.create({ href: url });
    const textNode = linkMark ? editor.schema.text(label, [linkMark]) : editor.schema.text(label);
    const para = editor.schema.nodes.paragraph.create(null, textNode);
    editor.view.dispatch(editor.state.tr.replaceWith(pos, pos + node.nodeSize, para));
    editor.commands.focus();
  };

  const fetchMeta = async (targetUrl: string) => {
    const clean = targetUrl.trim();
    if (!isSingleHttpUrl(clean)) return;
    setLoading(true);
    setOfflineNote(false);
    try {
      if (opts.fetchPreview) {
        const meta = await opts.fetchPreview(clean);
        const next: LinkPreviewData = {
          url: meta.url || clean,
          title: meta.title || "",
          description: meta.description || "",
          image: meta.image || "",
          site: meta.site || "",
        };
        writePreviewCache(clean, next);
        updateAttributes(next);
        return;
      }
      throw new Error("offline");
    } catch {
      const cached = readPreviewCache(clean);
      if (cached) {
        updateAttributes({
          url: clean,
          title: cached.title || "",
          description: cached.description || "",
          image: cached.image || "",
          site: cached.site || "",
        });
      } else {
        setOfflineNote(true);
      }
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (!url || title) return;
    const cached = readPreviewCache(url);
    if (cached && cached.title) {
      updateAttributes({
        title: cached.title,
        description: cached.description || "",
        image: cached.image || "",
        site: cached.site || "",
      });
      return;
    }
    void fetchMeta(url);
    // Only auto-fetch once when an embed URL has no cached title yet.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [url]);

  const submitUrl = (event: React.FormEvent) => {
    event.preventDefault();
    const trimmed = draft.trim();
    if (!trimmed) return;
    const normalized = /^https?:\/\//i.test(trimmed) ? trimmed : `https://${trimmed}`;
    if (!isSingleHttpUrl(normalized)) return;
    setEditing(false);
    setPlaying(false);
    setImgFailed(false);
    const cached = readPreviewCache(normalized);
    updateAttributes({
      url: normalized,
      title: cached?.title || "",
      description: cached?.description || "",
      image: cached?.image || "",
      site: cached?.site || "",
    });
    if (!cached?.title) void fetchMeta(normalized);
  };

  if (editing || !url) {
    return (
      <NodeViewWrapper className={`embed-card embed-editing ${selected ? "embed-selected" : ""}`} contentEditable={false}>
        <form className="embed-form" onSubmit={submitUrl}>
          <span className="link-popover-site" data-link-site={draft ? detectLinkSite(draft) : "web"} />
          <input
            autoFocus
            type="text"
            aria-label="Embed URL"
            placeholder="Paste a link (YouTube, GitHub, article, docs...)"
            value={draft}
            onChange={(e) => setDraft(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Escape") {
                if (url) {
                  setDraft(url);
                  setEditing(false);
                } else {
                  deleteNode();
                }
              }
            }}
          />
          <button type="submit" className="embed-submit">Embed</button>
          <button
            type="button"
            className="embed-icon-btn"
            aria-label="Cancel"
            onClick={() => (url ? (setDraft(url), setEditing(false)) : deleteNode())}
          >
            <Trash size={15} />
          </button>
        </form>
      </NodeViewWrapper>
    );
  }

  const site = detectLinkSite(url);
  const ytId = youtubeVideoId(url);
  const displayTitle = title || prettyLinkLabel(url);
  const displaySite = siteAttr || linkSiteLabel(site);
  const host = shortHost(url);
  const showImage = Boolean(resolvedImage) && !imgFailed;

  return (
    <NodeViewWrapper className={`embed-card ${selected ? "embed-selected" : ""}`} contentEditable={false}>
      {playing && ytId ? (
        <div className="embed-player">
          <iframe
            src={`https://www.youtube-nocookie.com/embed/${ytId}?autoplay=1`}
            title={displayTitle}
            allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture"
            allowFullScreen
            sandbox="allow-scripts allow-same-origin allow-presentation allow-popups"
          />
        </div>
      ) : (
        <div
          className="embed-body"
          role="button"
          tabIndex={0}
          onClick={() => {
            if (ytId && navigator.onLine) setPlaying(true);
            else void opts.openLink?.(url, displayTitle);
          }}
          onKeyDown={(e) => {
            if (e.key === "Enter" || e.key === " ") {
              e.preventDefault();
              if (ytId && navigator.onLine) setPlaying(true);
              else void opts.openLink?.(url, displayTitle);
            }
          }}
        >
          {showImage ? (
            <div className="embed-thumb">
              <img src={resolvedImage} alt="" loading="lazy" onError={() => setImgFailed(true)} />
              {ytId && (
                <span className="embed-play" aria-label="Play video">
                  <Play size={18} weight="fill" />
                </span>
              )}
            </div>
          ) : (
            <div className="embed-thumb embed-thumb-fallback" data-site={site}>
              <span className="link-popover-site" data-link-site={site} />
              {ytId && (
                <span className="embed-play" aria-label="Play video">
                  <Play size={16} weight="fill" />
                </span>
              )}
            </div>
          )}
          <div className="embed-meta">
            <strong>{displayTitle}</strong>
            {description ? <p>{description}</p> : offlineNote ? <p>Offline fallback preview (saved locally)</p> : null}
            <small>
              <span className="link-popover-site" data-link-site={site} />
              <span>{displaySite}</span>
              <span className="embed-dot">·</span>
              <span>{host}</span>
              {loading && <span className="embed-loading">Refreshing...</span>}
            </small>
          </div>
        </div>
      )}
      <div className="embed-actions">
        <button type="button" title="Open link" aria-label="Open link" onClick={() => void opts.openLink?.(url, displayTitle)}>
          <ArrowSquareOut size={14} />
        </button>
        <button type="button" title="Turn into inline link" aria-label="Turn into inline link" onClick={turnIntoLink}>
          <LinkSimple size={14} />
        </button>
        <button type="button" title="Refresh preview" aria-label="Refresh preview" disabled={loading} onClick={() => void fetchMeta(url)}>
          <ArrowClockwise size={14} className={loading ? "embed-spin" : ""} />
        </button>
        <button type="button" title="Edit URL" aria-label="Edit URL" onClick={() => { setDraft(url); setPlaying(false); setEditing(true); }}>
          <PencilSimple size={14} />
        </button>
        <button type="button" title="Remove embed" aria-label="Remove embed" onClick={deleteNode}>
          <Trash size={14} />
        </button>
      </div>
    </NodeViewWrapper>
  );
}

export const Embed = Node.create<EmbedOptions>({
  name: "embed",
  group: "block",
  atom: true,
  selectable: true,
  draggable: true,
  addOptions() {
    return {
      openLink: undefined,
      fetchPreview: undefined,
      readAttachment: undefined,
    };
  },
  addAttributes() {
    const strAttr = (key: string) => ({
      default: "",
      parseHTML: (el: HTMLElement) => el.getAttribute(`data-${key}`) || "",
      renderHTML: (attrs: Record<string, unknown>) => (attrs[key] ? { [`data-${key}`]: String(attrs[key]) } : {}),
    });
    return {
      url: strAttr("url"),
      title: strAttr("title"),
      description: strAttr("description"),
      image: strAttr("image"),
      site: strAttr("site"),
    };
  },
  parseHTML() {
    return [{ tag: 'div[data-type="embed"]' }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["div", mergeAttributes(HTMLAttributes, { "data-type": "embed", class: "embed-card" })];
  },
  addNodeView() {
    return ReactNodeViewRenderer(EmbedView);
  },
  ...createAtomBlockMarkdownSpec({
    nodeName: "embed",
    defaultAttributes: { url: "", title: "", description: "", image: "", site: "" },
    allowedAttributes: ["url", "title", "description", "image", "site"],
  }),
});
