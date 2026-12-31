import { useEffect, useLayoutEffect, useMemo, useRef, useState, lazy, Suspense, type ReactNode, type MouseEvent } from "react";
import { createPortal } from "react-dom";
import { motion, LayoutGroup, MotionConfig } from "motion/react";
import { FloatingPanel, type PopupAnchor } from "./FloatingPanel";
import { NotePreview } from "./NotePreview";
import { ContextMenu, pasteFromClipboard, type ContextAction } from "./ContextMenu";
import { FolderDialog, ReminderDialog } from "./Dialogs";
import { DateOnlyField, SelectField } from "./ReminderFields";
import { SettingsDialog } from "./SettingsDialog";
import { titleOf, type Item, type Kind, type SettingsData, type ThemeMode } from "./types";
import { createRoot } from "react-dom/client";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { openUrl } from "@tauri-apps/plugin-opener";
import {
  Archive as ArchiveBox, ArrowLeft, Bell, BookOpenText, CaretDown, CaretRight,
  CheckSquare, Clock, DotsThree, DownloadSimple, FileText, Folder,
  FolderPlus, Gear, ListChecks, MagnifyingGlass, Plus, SidebarSimple, Star, TextAlignLeft,
  TextAa, Trash, X, Copy, Scissors, ClipboardText, SelectionAll, ArrowCounterClockwise, Sun, Moon, SquaresFour, Rows, DotsSixVertical, Table as TableIcon,
} from "@phosphor-icons/react";
import type { EditorServices, RichEditorApi } from "./RichEditor";
const RichEditor = lazy(() => import("./RichEditor").then(module => ({ default: module.RichEditor })));
import "./fonts.css";
import "./tokens.css";
import "./layout.css";
import "./components.css";
import "./editor.css";

type AiReviewReport = {
  markdown: string;
  mode: string;
  originalWords: number;
  revisedWords: number;
  preservedAttachments: number;
  totalAttachments: number;
  preservedEmbeds: number;
  totalEmbeds: number;
  preservedUrls: number;
  totalUrls: number;
  preservedCodeBlocks: number;
  totalCodeBlocks: number;
  autoRestored: number;
  warnings: string[];
};
type ModalState =
  | { kind: "settings" | "folder" | "empty_bin" }
  | { kind: "reminder" | "move" | "delete" | "rename"; id: string }
  | { kind: "revision"; id: string; original: string; proposed: string; report?: AiReviewReport; tab?: "revised" | "original" };
type MenuState = { kind: "add" | "item" | "ai"; id?: string; anchor: PopupAnchor };

async function core<T>(op: string, args: Record<string, unknown> = {}): Promise<T> {
  const response = await invoke<{ ok: boolean; value: T; error: string }>("core_call", { request: { op, args } });
  if (!response.ok) throw new Error(response.error);
  return response.value;
}

const shortDate = new Intl.DateTimeFormat(undefined, { month: "short", day: "numeric" });
const fullYearDate = new Intl.DateTimeFormat(undefined, { month: "short", day: "numeric", year: "numeric" });
const dateLabel = (ms: number) => {
  const d = new Date(ms);
  return d.getFullYear() === new Date().getFullYear() ? shortDate.format(d) : fullYearDate.format(d);
};
const countLabel = (count: number, singular: string) => `${count} ${singular}${count === 1 ? "" : "s"}`;

type SortOption = "created-desc" | "created-asc" | "updated-desc" | "updated-asc" | "title-asc" | "title-desc";
const SORT_OPTIONS: { value: SortOption; label: string; short: string }[] = [
  { value: "created-desc", label: "Date created (newest)", short: "Created ↓" },
  { value: "created-asc", label: "Date created (oldest)", short: "Created ↑" },
  { value: "updated-desc", label: "Last edited (newest)", short: "Edited ↓" },
  { value: "updated-asc", label: "Last edited (oldest)", short: "Edited ↑" },
  { value: "title-asc", label: "Title (A–Z)", short: "Title A–Z" },
  { value: "title-desc", label: "Title (Z–A)", short: "Title Z–A" },
];
function normalizeSort(raw: string | null): SortOption {
  if (raw === "updated") return "updated-desc";
  if (raw === "title") return "title-asc";
  if (SORT_OPTIONS.some(o => o.value === raw)) return raw as SortOption;
  return "created-desc";
}

const nav = [
  { id: "all", label: "All items", icon: BookOpenText },
  { id: "notes", label: "Notes", icon: FileText },
  { id: "todos", label: "Todos", icon: ListChecks },
  { id: "favorites", label: "Favourites", icon: Star },
  { id: "recent", label: "Recent", icon: Clock },
  { id: "archive", label: "Archive", icon: ArchiveBox },
  { id: "bin", label: "Bin", icon: Trash },
];

function download(name: string, blob: Blob) {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = name;
  anchor.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function formatMarkdownDoc(title: string, body: string) {
  const clean = body.replace(/\r\n/g, "\n").replace(/^:::[^\n]*\n?/gm, "").trim();
  const heading = title.trim();
  if (!heading) return clean;
  if (/^#\s+/.test(clean)) return clean;
  return clean ? `# ${heading}\n\n${clean}` : `# ${heading}`;
}

function safeMdFilename(title: string) {
  return (title.trim() || "Untitled").replace(/[<>:"/\\|?*]+/g, "-").slice(0, 80);
}

function App() {
  const [items, setItems] = useState<Item[]>([]);
  const [view, setView] = useState(() => localStorage.getItem("plico-view") || "all");
  const [selected, setSelected] = useState<string | null>(() => localStorage.getItem("plico-selected") || null);
  const [query, setQuery] = useState("");
  const [results, setResults] = useState<Item[]>([]);
  const [settings, setSettings] = useState<SettingsData | null>(null);
  const [updateReady, setUpdateReady] = useState(false);
  const [updatePrompt, setUpdatePrompt] = useState<{ version: string; notes: string } | null>(null);
  const [modal, setModal] = useState<ModalState | null>(null);
  const [menu, setMenu] = useState<MenuState | null>(null);
  const [context, setContext] = useState<{ x: number; y: number; actions: ContextAction[] } | null>(null);
  const [notice, setNotice] = useState("");
  const [showNav, setShowNav] = useState(() => localStorage.getItem("plico-rail") !== "compact");
  const [notesLayout, setNotesLayout] = useState<"grid" | "list">(() => (localStorage.getItem("plico-notes-layout") === "list" ? "list" : "grid"));
  const [sortBy, setSortBy] = useState<SortOption>(() => normalizeSort(localStorage.getItem("plico-notes-sort")));
  const noteCardRefs = useRef<Map<string, HTMLElement>>(new Map());
  const noteFlipRects = useRef<Map<string, DOMRect> | null>(null);
  const [todoDropLine, setTodoDropLine] = useState<{ top: number; left: number; width: number } | null>(null);
  const setLayoutMode = (next: "grid" | "list") => {
    if (next !== notesLayout && !window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
      const snapshot = new Map<string, DOMRect>();
      noteCardRefs.current.forEach((el, id) => {
        if (!el.isConnected) return;
        const rect = el.getBoundingClientRect();
        if (rect.width > 0 && rect.height > 0 && rect.bottom >= -120 && rect.top <= window.innerHeight + 120) {
          snapshot.set(id, rect);
        }
      });
      noteFlipRects.current = snapshot;
    }
    setNotesLayout(next);
    localStorage.setItem("plico-notes-layout", next);
  };
  useLayoutEffect(() => {
    const prev = noteFlipRects.current;
    if (!prev || prev.size === 0) return;
    noteFlipRects.current = null;
    noteCardRefs.current.forEach((el, id) => {
      const oldRect = prev.get(id);
      if (!oldRect || !el.isConnected) return;
      const newRect = el.getBoundingClientRect();
      if (newRect.width <= 0 || newRect.height <= 0) return;
      const dx = oldRect.left - newRect.left;
      const dy = oldRect.top - newRect.top;
      if (Math.abs(dx) < 1 && Math.abs(dy) < 1) return;
      el.animate(
        [
          { transform: `translate3d(${dx}px, ${dy}px, 0) scale(0.97)`, opacity: 0.9 },
          { transform: "translate3d(0, 0, 0) scale(1)", opacity: 1 },
        ],
        { duration: 380, easing: "cubic-bezier(0.22, 1.18, 0.36, 1)" },
      );
    });
  }, [notesLayout]);
  const setSortMode = (next: SortOption) => { setSortBy(next); localStorage.setItem("plico-notes-sort", next); };
  const [themeMode, setThemeMode] = useState<ThemeMode>(() => {
    const saved = localStorage.getItem("plico-theme");
    return saved === "light" || saved === "dark" ? saved : "system";
  });
  const [systemDark, setSystemDark] = useState(() => window.matchMedia("(prefers-color-scheme: dark)").matches);
  const effectiveTheme = themeMode === "system" ? (systemDark ? "dark" : "light") : themeMode;

  useEffect(() => {
    const media = window.matchMedia("(prefers-color-scheme: dark)");
    const listener = (event: MediaQueryListEvent) => setSystemDark(event.matches);
    media.addEventListener("change", listener);
    return () => media.removeEventListener("change", listener);
  }, []);

  useEffect(() => {
    if (themeMode === "system") { delete document.documentElement.dataset.theme; localStorage.removeItem("plico-theme"); }
    else { document.documentElement.dataset.theme = themeMode; localStorage.setItem("plico-theme", themeMode); }
    void invoke("set_window_theme", { theme: themeMode }).catch(() => {});
  }, [themeMode]);

  const [syncing, setSyncing] = useState(false);
  const [aiBusy, setAiBusy] = useState<string | null>(null);
  const [focusTodo, setFocusTodo] = useState<string | null>(null);
  const [focusTitle, setFocusTitle] = useState(false);
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const search = useRef<HTMLInputElement>(null);
  const noteTitle = useRef<HTMLInputElement>(null);
  const workspaceScroll = useRef<HTMLDivElement>(null);
  const editorApi = useRef<RichEditorApi | null>(null);
  const todoInputs = useRef(new Map<string, HTMLInputElement>());
  const queue = useRef(Promise.resolve());
  const editGeneration = useRef(0);
  const pendingEdits = useRef(new Map<string, Partial<Item>>());
  const saveTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const busy = useRef(0);
  const backgroundState = useRef({ modal: false, busy: false });
  backgroundState.current = { modal: !!modal, busy: !!aiBusy || syncing };
  const trayActionRef = useRef<(action: string) => void>(() => {});

  useEffect(() => {
    localStorage.setItem("plico-view", view);
    localStorage.setItem("plico-selected", selected ?? "");
    localStorage.setItem("plico-rail", showNav ? "expanded" : "compact");
  }, [view, selected, showNav]);

  const activeItem = items.find(item => item.id === selected && !item.trashedAt);
  const folders = useMemo(
    () =>
      items
        .filter(item => item.kind === "folder" && !item.archived)
        .sort((a, b) => (a.folderOrder ?? a.createdAt) - (b.folderOrder ?? b.createdAt) || a.createdAt - b.createdAt || a.id.localeCompare(b.id)),
    [items],
  );
  const currentFolder = folders.find(folder => folder.id === view);
  const modalItem = modal && "id" in modal ? items.find(item => item.id === modal.id) : undefined;
  const menuItem = items.find(item => item.id === menu?.id);
  const report = (error: unknown) => setNotice(error instanceof Error ? error.message : String(error));

  const enqueue = (id: string, patch: Partial<Item>) => {
    queue.current = queue.current
      .then(async () => { await core("patch", { id, patch }); })
      .catch(async error => {
        report(error);
        try { setItems(await core<Item[]>("list")); } catch (failure) { report(failure); }
      });
  };
  const flushEdits = () => {
    if (saveTimer.current) { clearTimeout(saveTimer.current); saveTimer.current = null; }
    for (const [id, patch] of pendingEdits.current) enqueue(id, patch);
    pendingEdits.current.clear();
    return queue.current;
  };
  const refresh = async () => {
    const generation = editGeneration.current;
    await flushEdits();
    const [list, config] = await Promise.all([core<Item[]>("list"), core<SettingsData>("settings")]);
    if (generation === editGeneration.current) setItems(list);
    setSettings(config);
  };

  useEffect(() => {
    refresh().catch(report);
    const reminder = listen<Item>("reminder", event => { setNotice(`Reminder · ${titleOf(event.payload)}`); refresh().catch(report); });
    const changed = listen("workspace-changed", () => { if (!document.hidden) refresh().catch(report); });
    let trimTimer: ReturnType<typeof setTimeout> | null = null;
    const cancelTrim = () => { if (trimTimer !== null) { clearTimeout(trimTimer); trimTimer = null; } };
    const visibility = () => {
      if (document.hidden) void flushEdits();
      else { cancelTrim(); refresh().catch(report); }
    };
    document.addEventListener("visibilitychange", visibility);
    const hidden = listen("workspace-backgrounded", async () => {
      // Keep the WebView2 window hidden & warm so reopening from the tray is instant.
      await flushEdits();
      cancelTrim();
      trimTimer = setTimeout(() => { if (document.hidden) void invoke("trim_memory").catch(() => {}); }, 8_000);
    });
    const quit = listen("workspace-quit", async () => { cancelTrim(); await flushEdits(); await invoke("quit_plico").catch(report); });
    const runTrayAction = (action: string | null) => { if (action) trayActionRef.current(action); };
    const trayEvent = listen<string>("tray-action", event => { runTrayAction(event.payload); });
    invoke<string | null>("take_pending_tray_action").then(runTrayAction).catch(() => {});
    return () => {
      cancelTrim();
      document.removeEventListener("visibilitychange", visibility);
      reminder.then(stop => stop());
      changed.then(stop => stop());
      hidden.then(stop => stop());
      quit.then(stop => stop());
      trayEvent.then(stop => stop());
    };
  }, []);

  useEffect(() => {
    const CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000;
    const LAST_CHECK_KEY = "plico-last-update-check-ms";
    const run = async (forceColdStart = false) => {
      if (document.hidden && !forceColdStart) return;
      const last = Number(localStorage.getItem(LAST_CHECK_KEY) || "0");
      if (!forceColdStart && last && Date.now() - last < CHECK_INTERVAL_MS) return;
      try {
        const res = await invoke<{ updateAvailable: boolean; latestVersion?: string; notes?: string }>("check_for_update");
        localStorage.setItem(LAST_CHECK_KEY, String(Date.now()));
        setUpdateReady(res.updateAvailable);
        if (res.updateAvailable && res.latestVersion) {
          const shortNotes = (res.notes || "")
            .split(/\r?\n/)
            .map(l => l.trim().replace(/^[-*]\s+/, ""))
            .find(l => l.length > 0 && !l.startsWith("#")) || "A newer version is ready to install.";
          setUpdatePrompt({ version: res.latestVersion, notes: shortNotes.slice(0, 120) });
        }
      } catch {
        // Silent background check: ignore offline or unpublished releases.
      }
    };
    // Always check once on every cold start (after UI settles), then every 6 hours.
    const first = setTimeout(() => { void run(true); }, 2_500);
    const interval = setInterval(() => { void run(false); }, CHECK_INTERVAL_MS);
    return () => { clearTimeout(first); clearInterval(interval); };
  }, []);

  useEffect(() => {
    if (!notice) return;
    const timeout = setTimeout(() => setNotice(""), 5000);
    return () => clearTimeout(timeout);
  }, [notice]);

  useEffect(() => {
    let active = true;
    if (!query.trim()) { setResults([]); return; }
    const timeout = setTimeout(async () => {
      try {
        await flushEdits();
        const found = await core<Item[]>("search", { query });
        if (active) setResults(found);
      } catch (error) { if (active) report(error); }
    }, 120);
    return () => { active = false; clearTimeout(timeout); };
  }, [query, items]);

  useEffect(() => {
    if (modal?.kind !== "settings") return;
    const timer = setInterval(() => { if (!document.hidden) core<SettingsData>("settings").then(setSettings).catch(report); }, 5000);
    return () => clearInterval(timer);
  }, [modal?.kind]);

  useEffect(() => {
    const keys = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
        event.preventDefault(); setShowNav(true); requestAnimationFrame(() => search.current?.focus());
      }
      if (event.key === "Escape") { setMenu(null); setModal(null); }
    };
    window.addEventListener("keydown", keys);
    return () => window.removeEventListener("keydown", keys);
  }, []);

  useEffect(() => { if (focusTodo) { todoInputs.current.get(focusTodo)?.focus(); setFocusTodo(null); } }, [focusTodo, items]);
  useEffect(() => { if (focusTitle && activeItem) { noteTitle.current?.focus(); setFocusTitle(false); } }, [focusTitle, activeItem]);

  const update = (id: string, patch: Partial<Item>) => {
    editGeneration.current++;
    setItems(previous => previous.map(item => (item.id === id ? { ...item, ...patch } : item)).filter(item => !item.deleted));
    if (Object.keys(patch).every(key => key === "title" || key === "body")) {
      pendingEdits.current.set(id, { ...pendingEdits.current.get(id), ...patch });
      if (saveTimer.current) clearTimeout(saveTimer.current);
      saveTimer.current = setTimeout(flushEdits, 160);
    } else { void flushEdits(); enqueue(id, patch); }
  };

  const changeView = (next: string) => { void flushEdits(); setView(next); setQuery(""); setResults([]); setSelected(null); setMenu(null); };
  const select = (item: Item) => {
    if (item.trashedAt) return;
    setSelected(item.id); setMenu(null); update(item.id, { openedAt: Date.now() });
    requestAnimationFrame(() => { if (workspaceScroll.current) workspaceScroll.current.scrollTop = 0; });
  };
  const create = async (kind: Kind, title = "", folderId = currentFolder?.id ?? null) => {
    busy.current++;
    try {
      await flushEdits();
      const item = await core<Item>("create", { kind, title, folderId });
      editGeneration.current++;
      setItems(previous => [...previous, item]);
      setQuery(""); setMenu(null); setModal(null);
      if (kind === "todo") {
        setSelected(null);
        if (!currentFolder && view !== "all" && view !== "todos") setView("todos");
        setFocusTodo(item.id);
      } else if (kind === "folder") {
        setView(item.id); setSelected(null);
      } else {
        if (!currentFolder && view !== "all" && view !== "notes") setView("notes");
        select(item); setFocusTitle(true);
      }
    } catch (error) { report(error); } finally { busy.current--; }
  };

  const emptyBin = async () => {
    busy.current++;
    try {
      await flushEdits();
      const res = await core<{ deleted: number }>("empty_bin");
      await refresh();
      setModal(null);
      setNotice(res.deleted === 1 ? "Emptied 1 note from bin." : `Emptied ${res.deleted} notes from bin.`);
    } catch (error) { report(error); } finally { busy.current--; }
  };

  trayActionRef.current = (action: string) => {
    if (action === "new-note") void create("note");
    else if (action === "new-todo") void create("todo");
    else if (action === "open-settings") setModal({ kind: "settings" });
  };

  const openMenu = (kind: MenuState["kind"], event: MouseEvent<HTMLElement>, id?: string) => {
    const box = event.currentTarget.getBoundingClientRect();
    setContext(null); setMenu({ kind, id, anchor: { x: event.clientX, y: event.clientY, rect: box } });
  };
  const itemContext = (event: MouseEvent<HTMLElement>, id: string) => {
    event.preventDefault(); event.stopPropagation(); setContext(null);
    setMenu({ kind: "item", id, anchor: { x: event.clientX, y: event.clientY } });
  };
  const workspaceContext = (event: MouseEvent<HTMLElement>) => {
    event.preventDefault();
    const target = event.target as HTMLElement;
    const input = target.closest("input:not([type=checkbox]),textarea") as HTMLInputElement | null;
    if (input) {
      input.focus();
      const exec = (command: string) => () => { input.focus(); document.execCommand(command); };
      setContext({
        x: event.clientX,
        y: event.clientY,
        actions: [
          { label: "Undo", icon: ArrowCounterClockwise, run: exec("undo") },
          { label: "Cut", icon: Scissors, run: exec("cut"), shortcut: "Ctrl X" },
          { label: "Copy", icon: Copy, run: exec("copy"), shortcut: "Ctrl C" },
          { label: "Paste", icon: ClipboardText, run: () => void pasteFromClipboard(input, true).catch(report), shortcut: "Ctrl V" },
          { label: "Select all", icon: SelectionAll, run: () => input.select() },
        ],
      });
    } else {
      setContext({
        x: event.clientX,
        y: event.clientY,
        actions: [
          { label: "New note", icon: FileText, run: () => void create("note") },
          { label: "New todo", icon: CheckSquare, run: () => void create("todo") },
          { label: "New folder", icon: FolderPlus, run: () => setModal({ kind: "folder" }) },
          { label: "Search", icon: MagnifyingGlass, run: () => { setShowNav(true); requestAnimationFrame(() => search.current?.focus()); } },
        ],
      });
    }
  };

  const add = (event: MouseEvent<HTMLButtonElement>) => {
    if (view === "todos") void create("todo");
    else if (view === "notes") void create("note");
    else openMenu("add", event);
  };
  const sync = async () => {
    if (syncing) return;
    setSyncing(true);
    try { await flushEdits(); await core("sync"); await refresh(); }
    catch (error) { report(error); } finally { setSyncing(false); }
  };
  const reformat = async (item: Item, mode: string) => {
    setMenu(null);
    const selectedText = editorApi.current?.getSelectionText?.().trim() ?? "";
    const targetText = mode === "table" && selectedText.length > 0 ? selectedText : item.body;
    if (!targetText.trim()) { report("Write some note content before running AI formatting."); return; }
    if (!settings?.geminiConfigured) {
      if (mode === "table") {
        setAiBusy(item.id);
        try {
          const tableMd = await core<string>("table_offline", { text: targetText });
          const nextProposed = selectedText ? item.body.replace(selectedText, tableMd) : tableMd;
          setModal({
            kind: "revision",
            id: item.id,
            original: item.body,
            proposed: nextProposed,
            report: {
              markdown: nextProposed,
              mode: "table",
              originalWords: item.body.trim().split(/\s+/).filter(Boolean).length,
              revisedWords: nextProposed.trim().split(/\s+/).filter(Boolean).length,
              preservedAttachments: 0, totalAttachments: 0,
              preservedEmbeds: 0, totalEmbeds: 0,
              preservedUrls: 0, totalUrls: 0,
              preservedCodeBlocks: 0, totalCodeBlocks: 0,
              autoRestored: 0,
              warnings: ["Generated offline without Gemini. Add a Gemini API key in Settings for smart table extraction from mixed notes."],
            },
            tab: "revised",
          });
        } catch (error) { report(error); } finally { setAiBusy(null); }
        return;
      }
      setModal({ kind: "settings" });
      return;
    }
    setAiBusy(item.id);
    try {
      const result = await core<AiReviewReport>("gemini_review", { text: targetText, mode });
      const proposed = mode === "table" && selectedText ? item.body.replace(selectedText, result.markdown) : result.markdown;
      setModal({ kind: "revision", id: item.id, original: item.body, proposed, report: { ...result, markdown: proposed }, tab: "revised" });
    } catch (error) { report(error); } finally { setAiBusy(null); }
  };
  const tidy = async (item: Item) => {
    setMenu(null);
    try { const body = await core<string>("format", { text: item.body }); update(item.id, { body }); }
    catch (error) { report(error); }
  };
  const openLink = async (href: string, label?: string) => {
    try {
      if (href.startsWith("attachment:")) {
        const name = href.slice("attachment:".length);
        const data = await core<string>("attachment", { name });
        download(label || name, new Blob([Uint8Array.from(atob(data), char => char.charCodeAt(0))]));
      } else if (/^(https?:|mailto:)/i.test(href)) await openUrl(href);
    } catch (error) { report(error); }
  };
  const services: EditorServices = {
    attach: async (name, data) => { busy.current++; try { return await core<string>("attach", { name, data }); } finally { busy.current--; } },
    attachment: name => core<string>("attachment", { name }),
    fetchPreview: url => core("link_preview", { url }),
    openLink, report,
  };

  const visible = useMemo(
    () =>
      (query.trim() && view !== "bin"
        ? results
        : items.filter(item => {
            if (item.kind === "folder") return false;
            if (view === "bin") {
              return !!item.trashedAt && (!query.trim() || (item.title + " " + item.body).toLowerCase().includes(query.trim().toLowerCase()));
            }
            if (item.trashedAt) return false;
            if (view === "archive") return item.archived;
            if (item.archived) return false;
            if (view === "notes") return item.kind === "note";
            if (view === "todos") return item.kind === "todo";
            if (view === "favorites") return item.favorite;
            if (view === "recent") return item.openedAt !== null;
            if (currentFolder) return item.folderId === currentFolder.id;
            return true;
          })
      )
        .slice()
        .sort((a, b) => {
          if (view === "recent") return (b.openedAt ?? 0) - (a.openedAt ?? 0);
          // Todos always stay in newest-first order regardless of Notes sort filter.
          if (view === "todos" || (a.kind === "todo" && b.kind === "todo")) {
            return b.createdAt - a.createdAt || b.id.localeCompare(a.id);
          }
          if (sortBy === "created-asc") return a.createdAt - b.createdAt || a.id.localeCompare(b.id);
          if (sortBy === "updated-desc") return b.updatedAt - a.updatedAt || b.id.localeCompare(a.id);
          if (sortBy === "updated-asc") return a.updatedAt - b.updatedAt || a.id.localeCompare(b.id);
          if (sortBy === "title-asc") return titleOf(a).localeCompare(titleOf(b), undefined, { sensitivity: "base" }) || b.createdAt - a.createdAt;
          if (sortBy === "title-desc") return titleOf(b).localeCompare(titleOf(a), undefined, { sensitivity: "base" }) || b.createdAt - a.createdAt;
          return b.createdAt - a.createdAt || b.id.localeCompare(a.id);
        }),
    [query, results, view, items, currentFolder, sortBy],
  );
  const viewLabel = query.trim() ? "Search results" : currentFolder ? titleOf(currentFolder) : nav.find(entry => entry.id === view)?.label ?? "All items";

  const renderFolders = (parent: string | null, depth = 0, seen = new Set<string>()): ReactNode =>
    folders
      .filter(folder => folder.folderId === parent && !seen.has(folder.id))
      .map(folder => {
        const next = new Set(seen); next.add(folder.id);
        const hasChildren = folders.some(item => item.folderId === folder.id);
        return (
          <div key={folder.id}>
            <div className={"folder-row " + (view === folder.id ? "active" : "")} onContextMenu={event => itemContext(event, folder.id)} style={{ paddingLeft: depth * 12 }}>
              <button
                className="tree-arrow"
                aria-label={collapsed.has(folder.id) ? "Expand folder" : "Collapse folder"}
                onClick={() => { setCollapsed(old => { const copy = new Set(old); copy.has(folder.id) ? copy.delete(folder.id) : copy.add(folder.id); return copy; }); }}
              >
                {hasChildren ? (collapsed.has(folder.id) ? <CaretRight size={12} /> : <CaretDown size={12} />) : null}
              </button>
              <button className="folder-name" title={titleOf(folder)} onClick={() => changeView(folder.id)}><Folder size={17} /><span>{titleOf(folder)}</span></button>
              <button className="icon small row-options" aria-label="Folder options" onClick={event => openMenu("item", event, folder.id)}><DotsThree size={19} /></button>
            </div>
            {!collapsed.has(folder.id) && renderFolders(folder.id, depth + 1, next)}
          </div>
        );
      });

  const todoRowRefs = useRef<Map<string, HTMLElement>>(new Map());
  const startTodoDrag = (downEvent: React.PointerEvent<HTMLButtonElement>, itemId: string, list: Item[]) => {
    if (downEvent.button !== 0 || query.trim() || view === "recent") return;
    downEvent.preventDefault();
    downEvent.stopPropagation();
    const fromIdx = list.findIndex(t => t.id === itemId);
    if (fromIdx < 0) return;
    const draggedEl = todoRowRefs.current.get(itemId);
    draggedEl?.classList.add("todo-is-dragging");
    let targetIdx = fromIdx;
    let lastDropKey = "";
    document.body.classList.add("is-dragging-block");
    const onMove = (ev: PointerEvent) => {
      const y = ev.clientY;
      let nextIdx = list.length;
      for (let i = 0; i < list.length; i++) {
        const el = todoRowRefs.current.get(list[i].id);
        if (!el) continue;
        const r = el.getBoundingClientRect();
        if (y < r.top + r.height / 2) { nextIdx = i; break; }
      }
      targetIdx = nextIdx;
      if (nextIdx === fromIdx || nextIdx === fromIdx + 1) {
        if (lastDropKey !== "") { lastDropKey = ""; setTodoDropLine(null); }
        return;
      }
      const anchorEl = todoRowRefs.current.get(list[Math.min(nextIdx, list.length - 1)].id);
      if (!anchorEl) {
        if (lastDropKey !== "") { lastDropKey = ""; setTodoDropLine(null); }
        return;
      }
      const rect = anchorEl.getBoundingClientRect();
      const lineTop = nextIdx < list.length ? rect.top - 5 : rect.bottom + 3;
      const key = `${nextIdx}:${Math.round(lineTop)}`;
      if (key !== lastDropKey) {
        lastDropKey = key;
        setTodoDropLine({ top: lineTop, left: rect.left, width: rect.width });
      }
    };
    const onUp = () => {
      window.removeEventListener("pointermove", onMove);
      window.removeEventListener("pointerup", onUp);
      window.removeEventListener("pointercancel", onUp);
      document.body.classList.remove("is-dragging-block");
      draggedEl?.classList.remove("todo-is-dragging");
      setTodoDropLine(null);
      if (targetIdx === fromIdx || targetIdx === fromIdx + 1) return;
      const reordered = list.slice();
      const [moved] = reordered.splice(fromIdx, 1);
      reordered.splice(targetIdx > fromIdx ? targetIdx - 1 : targetIdx, 0, moved);
      const topStamp = Math.max(...reordered.map(t => t.createdAt), Date.now());
      reordered.forEach((todo, index) => {
        const nextCreated = topStamp - index;
        if (todo.createdAt !== nextCreated) update(todo.id, { createdAt: nextCreated });
      });
    };
    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp);
    window.addEventListener("pointercancel", onUp);
  };

  const renderItem = (item: Item, todoSiblings?: Item[]) =>
    item.kind === "todo" ? (
      <motion.div
        ref={el => { if (el) todoRowRefs.current.set(item.id, el); else todoRowRefs.current.delete(item.id); }}
        initial={{ opacity: 0, y: -12 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ type: "spring", stiffness: 400, damping: 28 }}
        className={"stack-row todo-row " + (item.completed ? "done" : "")}
        key={item.id}
        onContextMenu={event => { if (!(event.target instanceof HTMLInputElement) || event.target.type === "checkbox") itemContext(event, item.id); }}
      >
        {todoSiblings && !query.trim() && view !== "recent" && (
          <button
            type="button"
            className="todo-drag-handle"
            title="Drag to reorder todo"
            aria-label="Drag to reorder todo"
            onPointerDown={event => startTodoDrag(event, item.id, todoSiblings)}
          >
            <DotsSixVertical size={16} />
          </button>
        )}
        <input type="checkbox" className="todo-checkbox" checked={item.completed} aria-label={`Complete ${titleOf(item)}`} onChange={event => update(item.id, { completed: event.target.checked })} />
        <input
          ref={element => { if (element) todoInputs.current.set(item.id, element); else todoInputs.current.delete(item.id); }}
          className="todo-title"
          value={item.title}
          placeholder="New todo"
          aria-label="Todo title"
          onChange={event => update(item.id, { title: event.target.value })}
          onKeyDown={event => { if (event.key === "Enter" && item.title.trim() && !item.archived && !query) { event.preventDefault(); void create("todo", "", item.folderId); } }}
        />
        {item.reminderAt && <button className="icon row-action" aria-label="Edit reminder" title="Reminder" onClick={() => setModal({ kind: "reminder", id: item.id })}><Bell size={18} weight="fill" /></button>}
        {item.favorite && <Star size={16} weight="fill" className="row-star" />}
        {!!item.body.trim() && <button className="icon row-action" aria-label="Open todo details" title="Open todo details" onClick={() => select(item)}><FileText size={18} /></button>}
        <button className="icon todo-delete" aria-label={`Delete ${titleOf(item)}`} title="Delete todo" onClick={() => { update(item.id, { deleted: true }); setNotice("Todo deleted"); }}><Trash size={18} /></button>
        <button className="icon row-options" aria-label="Todo options" onClick={event => openMenu("item", event, item.id)}><DotsThree size={23} /></button>
      </motion.div>
    ) : (
      <motion.div
        ref={el => { if (el) noteCardRefs.current.set(item.id, el); else noteCardRefs.current.delete(item.id); }}
        whileHover={{ y: -3 }}
        whileTap={{ scale: 0.97 }}
        transition={{ type: "spring", stiffness: 360, damping: 26 }}
        key={item.id}
        className="stack-row note-row note-card"
        onContextMenu={event => itemContext(event, item.id)}
      >
        <button className="note-open" onClick={() => (item.kind === "folder" ? changeView(item.id) : select(item))} disabled={!!item.trashedAt}>
          <span className="note-card-icon">{item.kind === "folder" ? <Folder size={23} weight="duotone" /> : <FileText size={23} weight="duotone" />}</span>
          <strong>{titleOf(item)}</strong>
          <NotePreview body={item.body} />
        </button>
        {item.favorite && <Star size={16} weight="fill" className="row-star" />}
        <span className="row-date">{item.trashedAt ? Math.max(0, Math.ceil((item.trashedAt + 15 * 86400000 - Date.now()) / 86400000)) + " days left" : dateLabel(item.updatedAt)}</span>
        <button className="icon row-options" aria-label="Item options" onClick={event => openMenu("item", event, item.id)}><DotsThree size={23} /></button>
      </motion.div>
    );

  const notes = visible.filter(item => item.kind === "note");
  // On All items / grouped views, keep Todos in their manual/created order so sort filters only affect Notes.
  const todos = useMemo(
    () =>
      visible
        .filter(item => item.kind === "todo")
        .slice()
        .sort((a, b) => (view === "recent" ? (b.openedAt ?? 0) - (a.openedAt ?? 0) : b.createdAt - a.createdAt || b.id.localeCompare(a.id))),
    [visible, view],
  );
  const completedCount = todos.filter(item => item.completed).length;
  const grouped = view === "all" || !!currentFolder || ((query || view === "favorites" || view === "recent" || view === "archive") && notes.length > 0 && todos.length > 0);
  const canAdd = view !== "archive" && view !== "bin" && !query;
  const binCount = items.filter(item => item.kind === "note" && !!item.trashedAt).length;

  return (
    <MotionConfig reducedMotion="user">
      <LayoutGroup>
        <main className={"app " + (!showNav ? "nav-compact" : "")} onContextMenu={workspaceContext}>
          <aside className="sidebar">
            <button className="brand" title="All items" onClick={() => changeView("all")}>
              <img src="./plico-mark.svg" alt="Plico" width="34" height="34" />
              <span className="brand-text">
                <strong>Plico<span className="brand-dot">.</span></strong>
                <span className="brand-tagline">Notes. Todos. Clarity.</span>
              </span>
            </button>
            <div className="sidebar-search">
              <button className="search-icon" aria-label="Search" title="Search (Ctrl K)" onClick={() => { setShowNav(true); requestAnimationFrame(() => search.current?.focus()); }}>
                <MagnifyingGlass size={19} />
              </button>
              <input ref={search} aria-label="Search notes and todos" placeholder="Search" value={query} onChange={event => { setQuery(event.target.value); setSelected(null); }} />
              {query ? <button className="icon small" aria-label="Clear search" onClick={() => { setQuery(""); setResults([]); }}><X size={15} /></button> : <kbd>Ctrl K</kbd>}
            </div>
            <button className="new-button" title="New item" onClick={event => openMenu("add", event)}>
              <Plus size={20} /><span>New item</span><CaretDown size={13} />
            </button>
            <nav className="navigation">
              {nav.map(({ id, label, icon: Icon }) => (
                <button key={id} className={"nav-row " + (view === id && !query ? "active" : "")} title={label} aria-label={label} onClick={() => changeView(id)}>
                  {view === id && !query && <motion.span layoutId="nav-selection" className="nav-selection" transition={{ type: "spring", stiffness: 420, damping: 32 }} />}
                  <Icon size={19} />
                  <span>{label}</span>
                  {id === "todos" && <small>{items.filter(item => item.kind === "todo" && !item.archived && !item.completed).length}</small>}
                  {id === "bin" && binCount > 0 && <small>{binCount}</small>}
                  {view === id && !query && <span className="nav-active-dot" aria-hidden="true" />}
                </button>
              ))}
            </nav>
            <div className="folder-heading">
              <span>Folders</span>
              <button className="icon small" aria-label="New folder" title="New folder" onClick={() => setModal({ kind: "folder" })}><FolderPlus size={17} /></button>
            </div>
            <div className="folder-tree">{renderFolders(null)}</div>
            <div className="sidebar-bottom">
              <button className="nav-row" title="Settings" aria-label="Settings" onClick={() => setModal({ kind: "settings" })}>
                <Gear size={19} /><span>Settings</span>{updateReady && <span className="update-dot" aria-label="Update available" />}
              </button>
              <div className="status">
                <span className="status-dot" />
                {settings?.driveConnected
                  ? syncing
                    ? "Syncing..."
                    : (() => {
                        const ms = Number(settings.lastSync || "0");
                        if (!Number.isFinite(ms) || ms <= 0) return "Drive connected";
                        const mins = Math.floor((Date.now() - ms) / 60000);
                        if (mins < 1) return "Synced just now";
                        if (mins < 60) return `Synced ${mins}m ago`;
                        return `Synced ${new Date(ms).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" })}`;
                      })()
                  : "Stored on this device"}
              </div>
            </div>
          </aside>

          <section className="workspace">
            <div className="workspace-grain" aria-hidden="true" />
            <header className="topbar">
              <button className="icon" title={showNav ? "Compact sidebar" : "Expand sidebar"} aria-label="Toggle sidebar" aria-pressed={!showNav} onClick={() => setShowNav(value => !value)}>
                <SidebarSimple size={21} />
              </button>
              {activeItem ? (
                <>
                  <button className="breadcrumb-button" onClick={() => setSelected(null)}><ArrowLeft size={16} />{viewLabel}</button>
                  <CaretRight size={13} />
                  <span className="breadcrumb-current">{titleOf(activeItem)}</span>
                </>
              ) : (
                <span className="breadcrumb-current">{viewLabel}</span>
              )}
              <div className="topbar-actions">
                {activeItem && (
                  <>
                    {activeItem.kind !== "folder" && (
                      <button className="icon" aria-label="AI formatting and clean-up" title="Reformat" disabled={aiBusy === activeItem.id} onClick={event => openMenu("ai", event, activeItem.id)}>
                        <TextAlignLeft size={21} />
                      </button>
                    )}
                    {activeItem.kind === "todo" && (
                      <button className="icon" aria-label="Set reminder" title="Set reminder" onClick={() => setModal({ kind: "reminder", id: activeItem.id })}>
                        <Bell size={20} weight={activeItem.reminderAt ? "fill" : "regular"} />
                      </button>
                    )}
                    <button className="icon" aria-label={activeItem.favorite ? "Remove from favourites" : "Add to favourites"} title="Favourite" aria-pressed={activeItem.favorite} onClick={() => update(activeItem.id, { favorite: !activeItem.favorite })}>
                      <Star size={20} weight={activeItem.favorite ? "fill" : "regular"} />
                    </button>
                    <button className="icon" aria-label="More actions" title="More actions" onClick={event => openMenu("item", event, activeItem.id)}>
                      <DotsThree size={23} />
                    </button>
                  </>
                )}
                {!activeItem && currentFolder && (
                  <button className="icon" aria-label="Folder options" title="Folder options" onClick={event => openMenu("item", event, currentFolder.id)}>
                    <DotsThree size={23} />
                  </button>
                )}
                <button
                  className="icon theme-toggle"
                  title={effectiveTheme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
                  aria-label={effectiveTheme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
                  onClick={() => setThemeMode(effectiveTheme === "dark" ? "light" : "dark")}
                >
                  {effectiveTheme === "dark" ? <Sun size={20} /> : <Moon size={20} />}
                </button>
              </div>
            </header>

            <div className="workspace-scroll" ref={workspaceScroll}>
              {activeItem ? (
                <motion.article
                  className="document-page"
                  key={activeItem.id}
                  transition={{ opacity: { duration: 0.16 }, y: { type: "spring", stiffness: 380, damping: 34 } }}
                  initial={{ opacity: 0, y: 8 }}
                  animate={{ opacity: 1, y: 0 }}
                >
                  <div className="document-header">
                    {activeItem.kind === "todo" && (
                      <input type="checkbox" className="todo-checkbox title-check" aria-label="Complete todo" checked={activeItem.completed} onChange={event => update(activeItem.id, { completed: event.target.checked })} />
                    )}
                    <input
                      ref={noteTitle}
                      className={"document-title " + (activeItem.completed ? "completed" : "")}
                      aria-label="Title"
                      value={activeItem.title}
                      placeholder={activeItem.kind === "todo" ? "New todo" : "Untitled"}
                      onChange={event => update(activeItem.id, { title: event.target.value })}
                    />
                  </div>
                  {activeItem.kind !== "folder" && (
                    <>
                      <div className="document-meta">
                        <DateOnlyField
                          value={activeItem.createdAt}
                          label="Change created date"
                          triggerText={`Created ${dateLabel(activeItem.createdAt)}`}
                          className="meta-date-chip"
                          onChange={createdAt => update(activeItem.id, { createdAt })}
                        />
                        <span className="meta-dot" />
                        <span>Updated {dateLabel(activeItem.updatedAt)}</span>
                        <span className="meta-dot" />
                        <span>Saved locally</span>
                        {activeItem.reminderAt && (
                          <button onClick={() => setModal({ kind: "reminder", id: activeItem.id })}>
                            <Bell size={14} />{new Date(activeItem.reminderAt).toLocaleString()}
                          </button>
                        )}
                        {aiBusy === activeItem.id && <span>Reformatting...</span>}
                      </div>
                      <Suspense fallback={<div className="editor-loading" />}>
                        <RichEditor key={activeItem.id} value={activeItem.body} onChange={body => update(activeItem.id, { body })} services={services} onReady={api => { editorApi.current = api; }} onReformat={() => reformat(activeItem, "restructure")} />
                      </Suspense>
                    </>
                  )}
                </motion.article>
              ) : (
                <motion.section
                  className={"collection-page " + (view === "todos" ? "todos-page" : "")}
                  key={viewLabel}
                  initial={{ opacity: 0, y: 12 }}
                  animate={{ opacity: 1, y: 0 }}
                  transition={{ type: "spring", stiffness: 340, damping: 33 }}
                >
                  <div className="page-heading">
                    <div>
                      <h1>{viewLabel}</h1>
                      <p>{grouped ? `${countLabel(notes.length, "note")}, ${countLabel(todos.length, "todo")}` : `${visible.length} ${visible.length === 1 ? "item" : "items"}`}</p>
                    </div>
                    <div className="page-controls">
                      {view !== "bin" && view !== "todos" && (
                        <>
                          <SelectField
                            value={sortBy}
                            label="Sort items"
                            className="sort-control"
                            displayLabel={SORT_OPTIONS.find(o => o.value === sortBy)?.short ?? "Created ↓"}
                            menuWidth={218}
                            options={SORT_OPTIONS.map(o => ({ value: o.value, label: o.label }))}
                            onChange={next => setSortMode(next as SortOption)}
                          />
                          <div className="layout-toggle" role="group" aria-label="Notes layout">
                            <button type="button" className={notesLayout === "grid" ? "active" : ""} title="Grid view" aria-label="Grid view" aria-pressed={notesLayout === "grid"} onClick={() => setLayoutMode("grid")}><SquaresFour size={16} /></button>
                            <button type="button" className={notesLayout === "list" ? "active" : ""} title="List view" aria-label="List view" aria-pressed={notesLayout === "list"} onClick={() => setLayoutMode("list")}><Rows size={16} /></button>
                          </div>
                        </>
                      )}
                      {canAdd && <button className="primary" onClick={add}><Plus size={18} /> Add</button>}
                      {view === "bin" && binCount > 0 && (
                        <button className="primary danger-fill" onClick={() => setModal({ kind: "empty_bin" })}>
                          <Trash size={17} /> Empty bin
                        </button>
                      )}
                    </div>
                  </div>

                  {currentFolder && (
                    <div className="subfolders">
                      {folders.filter(folder => folder.folderId === currentFolder.id).map(folder => (
                        <button key={folder.id} className="stack-row note-row" onClick={() => changeView(folder.id)}>
                          <Folder size={19} /><span>{titleOf(folder)}</span><CaretRight size={16} />
                        </button>
                      ))}
                    </div>
                  )}

                  {grouped ? (
                    <div className="overview-grid">
                      <section className="overview-todos">
                        <div className="section-heading">
                          <span className="section-icon todos-icon"><ListChecks size={20} weight="duotone" /></span>
                          <h2>Todos</h2>
                          <small>{todos.length}</small>
                          {canAdd && <button className="icon small" aria-label="Add todo" title="Add todo" onClick={() => void create("todo")}><Plus size={18} /></button>}
                        </div>
                        {todos.length > 0 && (
                          <div className="task-progress">
                            <div className="task-progress-label">
                              <span>{completedCount} of {todos.length} complete</span>
                              <strong>{Math.round((completedCount / todos.length) * 100)}%</strong>
                            </div>
                            <div className="progress-track">
                              <motion.div animate={{ width: `${(completedCount / todos.length) * 100}%` }} transition={{ type: "spring", stiffness: 380, damping: 36 }} />
                            </div>
                          </div>
                        )}
                        <div className="item-stack">{todos.map(item => renderItem(item, todos))}</div>
                        {canAdd && <button className="stack-add" onClick={() => void create("todo")}><Plus size={18} />Add todo</button>}
                        {!todos.length && !canAdd && <p className="empty-copy">No todos</p>}
                      </section>
                      <section className="overview-notes">
                        <div className="section-heading">
                          <span className="section-icon notes-icon"><FileText size={20} weight="duotone" /></span>
                          <h2>Notes</h2>
                          <small>{notes.length}</small>
                          {canAdd && <button className="icon small" aria-label="Add note" title="Add note" onClick={() => void create("note")}><Plus size={18} /></button>}
                        </div>
                        <div className={notesLayout === "grid" ? "notes-grid" : "notes-list"}>{notes.map(item => renderItem(item))}</div>
                        {notes.length === 0 && (
                          <button className="empty-card" disabled={!canAdd} onClick={() => void create("note")}>
                            <FileText size={25} weight="duotone" />
                            <strong>No notes yet</strong>
                            {canAdd && <span>Write a note <Plus size={14} /></span>}
                          </button>
                        )}
                      </section>
                    </div>
                  ) : (
                    <div className={visible.length > 0 && visible.every(item => item.kind === "note") && view !== "todos" ? (notesLayout === "grid" ? "notes-grid" : "notes-list") : "item-stack"}>
                      {(view === "todos" ? todos : visible).map(item => renderItem(item, view === "todos" ? todos : undefined))}
                      {visible.length === 0 && query && <p className="empty-copy">No matching items</p>}
                      {visible.length === 0 && view === "archive" && <p className="empty-copy">Your archive is empty</p>}
                      {view === "bin" && (
                        <p className="empty-copy">
                          {visible.length
                            ? `Notes are permanently deleted after ${settings?.binRetentionDays ?? 15} days.`
                            : `Your bin is empty. Deleted notes stay here for ${settings?.binRetentionDays ?? 15} days.`}
                        </p>
                      )}
                      {canAdd && <button className="stack-add" onClick={add}><Plus size={18} />{view === "todos" ? "Add todo" : view === "notes" ? "Add note" : "Add item"}</button>}
                    </div>
                  )}
                </motion.section>
              )}
            </div>
          </section>

          {todoDropLine && createPortal(<div className="block-drop-line" style={{ top: todoDropLine.top, left: todoDropLine.left, width: todoDropLine.width }} />, document.body)}
          {context && <ContextMenu x={context.x} y={context.y} actions={context.actions} close={() => setContext(null)} />}

          {menu && (
            <FloatingPanel anchor={menu.anchor} onClose={() => setMenu(null)} label="Workspace actions" className="popover">
              {menu.kind === "add" && (
                <>
                  <button onClick={() => create("note")}><FileText size={18} />New note</button>
                  <button onClick={() => create("todo")}><CheckSquare size={18} />New todo</button>
                  <button onClick={() => { setMenu(null); setModal({ kind: "folder" }); }}><FolderPlus size={18} />New folder</button>
                </>
              )}
              {menu.kind === "item" && menuItem && menuItem.trashedAt && (
                <>
                  <button onClick={() => { update(menuItem.id, { trashedAt: null }); setMenu(null); }}><ArrowCounterClockwise size={18} />Restore note</button>
                  <button className="danger" onClick={() => { setModal({ kind: "delete", id: menuItem.id }); setMenu(null); }}><Trash size={18} />Delete permanently</button>
                </>
              )}
              {menu.kind === "item" && menuItem && !menuItem.trashedAt && (
                <>
                  {menuItem.kind === "note" && <button onClick={() => select(menuItem)}><FileText size={18} />Open note</button>}
                  {menuItem.kind === "todo" && <button onClick={() => select(menuItem)}><FileText size={18} />Open details</button>}
                  {menuItem.kind === "folder" && <button onClick={() => { setMenu(null); setModal({ kind: "rename", id: menuItem.id }); }}><TextAa size={18} />Rename</button>}
                  {menuItem.kind === "todo" && <button onClick={() => { setModal({ kind: "reminder", id: menuItem.id }); setMenu(null); }}><Bell size={18} />Reminder</button>}
                  <button onClick={() => { update(menuItem.id, { favorite: !menuItem.favorite }); setMenu(null); }}><Star size={18} />{menuItem.favorite ? "Remove favourite" : "Favourite"}</button>
                  <button onClick={() => { setModal({ kind: "move", id: menuItem.id }); setMenu(null); }}><Folder size={18} />Move to folder</button>
                  <button onClick={() => { update(menuItem.id, { archived: !menuItem.archived }); if (selected === menuItem.id) setSelected(null); setMenu(null); }}><ArchiveBox size={18} />{menuItem.archived ? "Restore" : "Archive"}</button>
                  {menuItem.kind !== "folder" && (
                    <button
                      onClick={() => {
                        const md = formatMarkdownDoc(titleOf(menuItem), menuItem.body);
                        void navigator.clipboard.writeText(md).then(() => setNotice("Copied Markdown to clipboard")).catch(report);
                        setMenu(null);
                      }}
                    >
                      <Copy size={18} />Copy all
                    </button>
                  )}
                  {menuItem.kind !== "folder" && (
                    <button
                      onClick={() => {
                        const md = formatMarkdownDoc(titleOf(menuItem), menuItem.body);
                        download(safeMdFilename(titleOf(menuItem)) + ".md", new Blob([md], { type: "text/markdown;charset=utf-8" }));
                        setNotice("Exported Markdown");
                        setMenu(null);
                      }}
                    >
                      <DownloadSimple size={18} />Export Markdown
                    </button>
                  )}
                  <button className="danger" onClick={() => { setModal({ kind: "delete", id: menuItem.id }); setMenu(null); }}><Trash size={18} />Delete</button>
                </>
              )}
              {menu.kind === "ai" && menuItem && (
                <>
                  <button onClick={() => reformat(menuItem, "restructure")}><ListChecks size={18} />Clean &amp; organize</button>
                  <button onClick={() => reformat(menuItem, "table")}><TableIcon size={18} />Make table</button>
                  <button onClick={() => reformat(menuItem, "snippet")}><FileText size={18} />Summarize</button>
                  <button onClick={() => tidy(menuItem)}><TextAlignLeft size={18} />Tidy spacing (offline)</button>
                </>
              )}
            </FloatingPanel>
          )}

          {updatePrompt && modal?.kind !== "settings" && (
            <div className="update-popup" role="dialog" aria-label="Update available">
              <div className="update-popup-copy">
                <strong>Plico v{updatePrompt.version} available</strong>
                <span>{updatePrompt.notes}</span>
              </div>
              <div className="update-popup-actions">
                <button type="button" className="text-button" onClick={() => setUpdatePrompt(null)}>Later</button>
                <button
                  type="button"
                  className="primary"
                  onClick={() => {
                    setUpdatePrompt(null);
                    setModal({ kind: "settings" });
                  }}
                >
                  Update
                </button>
              </div>
            </div>
          )}

          {notice && (
            <div className="toast">
              {notice}
              <button className="icon small" aria-label="Dismiss" onClick={() => setNotice("")}><X size={17} /></button>
            </div>
          )}

          {modal && (
            <div className="modal-backdrop" onClick={() => setModal(null)}>
              <div
                className={
                  "modal " +
                  (modal.kind === "settings" ? "settings-modal" : modal.kind === "revision" ? "wide" : "")
                }
                role="dialog"
                aria-modal="true"
                onClick={event => event.stopPropagation()}
              >
                <button className="modal-close icon" aria-label="Close dialog" onClick={() => setModal(null)}><X size={21} /></button>
                {modal.kind === "settings" && (
                  <SettingsDialog core={core} settings={settings} themeMode={themeMode} setThemeMode={setThemeMode} sync={sync} syncing={syncing} refresh={refresh} report={report} />
                )}
                {modal.kind === "folder" && <FolderDialog onSave={name => create("folder", name)} />}
                {modal.kind === "rename" && modalItem && <FolderDialog initial={modalItem.title} onSave={name => { update(modalItem.id, { title: name }); setModal(null); }} />}
                {modal.kind === "reminder" && modalItem && <ReminderDialog item={modalItem} onSave={patch => { update(modalItem.id, patch); setModal(null); }} />}
                {modal.kind === "move" && modalItem && (() => {
                  const excluded = new Set([modalItem.id]);
                  const q = [modalItem.id];
                  while (q.length) {
                    const id = q.shift()!;
                    for (const f of folders) { if (f.folderId === id && !excluded.has(f.id)) { excluded.add(f.id); q.push(f.id); } }
                  }
                  return (
                    <>
                      <h2>Move to folder</h2>
                      <div className="move-list">
                        <button className="move-row" onClick={() => { update(modalItem.id, { folderId: null }); setModal(null); }}>Personal</button>
                        {folders.filter(folder => !excluded.has(folder.id)).map(folder => (
                          <button className="move-row" key={folder.id} onClick={() => { update(modalItem.id, { folderId: folder.id }); setModal(null); }}>
                            <Folder size={17} />{titleOf(folder)}
                          </button>
                        ))}
                      </div>
                    </>
                  );
                })()}
                {modal.kind === "empty_bin" && (
                  <>
                    <h2>Empty bin?</h2>
                    <p>Permanently delete {countLabel(binCount, "note")} from the bin? This cannot be undone.</p>
                    <div className="modal-buttons">
                      <button className="tonal" onClick={() => setModal(null)}>Cancel</button>
                      <button className="primary danger-fill" onClick={() => void emptyBin()}>Empty bin</button>
                    </div>
                  </>
                )}
                {modal.kind === "delete" && modalItem && (
                  <>
                    <h2>{modalItem.trashedAt ? "Delete permanently?" : modalItem.kind === "note" ? "Move note to bin?" : `Delete ${modalItem.kind}?`}</h2>
                    <p>{titleOf(modalItem)}</p>
                    {modalItem.kind === "note" && !modalItem.trashedAt && <p>You can restore this note for {settings?.binRetentionDays ?? 15} days.</p>}
                    <div className="modal-buttons">
                      <button className="tonal" onClick={() => setModal(null)}>Cancel</button>
                      <button
                        className="primary danger-fill"
                        onClick={() => {
                          update(modalItem.id, modalItem.kind === "note" && !modalItem.trashedAt ? { trashedAt: Date.now() } : { deleted: true });
                          if (selected === modalItem.id) setSelected(null);
                          setModal(null);
                        }}
                      >
                        {modalItem.kind === "note" && !modalItem.trashedAt ? "Move to bin" : "Delete"}
                      </button>
                    </div>
                  </>
                )}
                {modal.kind === "revision" && modalItem && (() => {
                  const r = modal.report;
                  const tab = modal.tab ?? "revised";
                  const hasWarnings = !!r && r.warnings.length > 0;
                  return (
                    <>
                      <h2>{r?.mode === "snippet" ? "Review summary" : r?.mode === "table" ? "Review table" : "Review revision"}</h2>
                      {r && (
                        <div className="revision-meta">
                          <span className={`revision-badge ${hasWarnings ? "warn" : "ok"}`}>
                            {hasWarnings ? "Review warnings" : "All data preserved"}
                          </span>
                          <span className="revision-stat">{r.originalWords} → {r.revisedWords} words</span>
                          {r.totalUrls > 0 && <span className="revision-stat">{r.preservedUrls}/{r.totalUrls} links</span>}
                          {r.totalAttachments > 0 && <span className="revision-stat">{r.preservedAttachments}/{r.totalAttachments} files</span>}
                          {r.totalEmbeds > 0 && <span className="revision-stat">{r.preservedEmbeds}/{r.totalEmbeds} embeds</span>}
                          {r.totalCodeBlocks > 0 && <span className="revision-stat">{r.preservedCodeBlocks}/{r.totalCodeBlocks} code</span>}
                        </div>
                      )}
                      {hasWarnings && (
                        <ul className="revision-warnings">
                          {r.warnings.map((w, i) => <li key={i}>{w}</li>)}
                        </ul>
                      )}
                      <div className="revision-tabs" role="tablist" aria-label="Compare note">
                        <button type="button" role="tab" aria-selected={tab === "revised"} className={tab === "revised" ? "active" : ""} onClick={() => setModal({ ...modal, tab: "revised" })}>Revised</button>
                        <button type="button" role="tab" aria-selected={tab === "original"} className={tab === "original" ? "active" : ""} onClick={() => setModal({ ...modal, tab: "original" })}>Original</button>
                      </div>
                      <div className="revision-preview">
                        {tab === "revised" ? (
                          <Suspense fallback={<div className="editor-loading" />}>
                            <RichEditor key={`rev-${modal.id}`} value={modal.proposed} onChange={proposed => setModal({ ...modal, proposed })} services={services} />
                          </Suspense>
                        ) : (
                          <pre className="revision-original">{modal.original}</pre>
                        )}
                      </div>
                      <div className="modal-buttons">
                        <button className="tonal" onClick={() => setModal(null)}>Discard</button>
                        <button
                          className="tonal"
                          onClick={() => {
                            if (modal.original !== modalItem.body && !window.confirm("The note changed while reformatting. Append below its current content?")) return;
                            const joined = `${modalItem.body.trimEnd()}\n\n---\n\n${modal.proposed.trimStart()}`;
                            update(modal.id, { body: joined });
                            setModal(null);
                          }}
                        >
                          Insert below
                        </button>
                        <button
                          className="primary"
                          onClick={() => {
                            if (modal.original !== modalItem.body && !window.confirm("The note changed while reformatting. Replace its current content?")) return;
                            update(modal.id, { body: modal.proposed });
                            setModal(null);
                          }}
                        >
                          Replace note
                        </button>
                      </div>
                    </>
                  );
                })()}
              </div>
            </div>
          )}
        </main>
      </LayoutGroup>
    </MotionConfig>
  );
}

createRoot(document.getElementById("root")!).render(<App />);

document.addEventListener("contextmenu", event => event.preventDefault());
