import { useState, type FormEvent } from "react";
import { motion, AnimatePresence } from "motion/react";
import {
  BookOpenText,
  FileText,
  ListChecks,
  CheckSquare,
  Square,
  Plus,
  Quotes,
  ArrowLeft,
  Star,
  Clock,
  Folder,
  DotsSixVertical,
  SquaresFour,
  Rows,
  CaretDown,
  YoutubeLogo,
  GithubLogo,
  LinkSimple,
} from "@phosphor-icons/react";

type PreviewLine =
  | { type: "text" | "heading" | "bullet" | "quote"; text: string }
  | { type: "task"; text: string; checked: boolean }
  | { type: "link"; site: "youtube" | "github" | "web"; label: string }
  | { type: "table"; rows: string[][] };

type DemoNote = {
  id: string;
  title: string;
  favorite?: boolean;
  date: string;
  preview: PreviewLine[];
  fullBody: string[];
  table?: string[][];
  links?: { site: "youtube" | "github" | "web"; label: string; domain: string }[];
};

const demoNotes: DemoNote[] = [
  {
    id: "wishlist",
    title: "Steam wishlist",
    favorite: true,
    date: "Dec 30",
    preview: [
      {
        type: "table",
        rows: [
          ["Game", "Price", "Priority"],
          ["Red Dead 2", "₹1,249", "High"],
          ["NieR:Automata", "₹532", "High"],
          ["RE4 Remake", "₹2,497", "Later"],
        ],
      },
    ],
    table: [
      ["Game", "Last price", "Priority"],
      ["Red Dead Redemption 2", "₹1,249", "High"],
      ["NieR:Automata", "₹532", "High"],
      ["Resident Evil 4 Remake", "₹2,497", "Later"],
    ],
    fullBody: [
      "Structured tables render as crisp mini-grids right on note cards and expand cleanly when opened.",
    ],
  },
  {
    id: "knowledge",
    title: "Knowledge gaps",
    date: "Dec 30",
    preview: [
      { type: "link", site: "youtube", label: "React state patterns" },
      { type: "link", site: "github", label: "plico-core workspace" },
      { type: "link", site: "web", label: "Foundations intro" },
      { type: "task", text: "Review notes", checked: true },
    ],
    links: [
      { site: "youtube", label: "React state patterns", domain: "youtube.com" },
      { site: "github", label: "plico-core workspace", domain: "github.com" },
      { site: "web", label: "Foundations intro", domain: "theodinproject.com" },
    ],
    fullBody: [
      "Links show crisp site badges and offline preview metadata automatically. Select any linked text to copy, open, edit, or unlink from the Notion-style strip.",
    ],
  },
  {
    id: "notebook",
    title: "Project notebook",
    date: "Dec 29",
    preview: [
      { type: "text", text: "Make room for what matters." },
      { type: "heading", text: "Next steps" },
      { type: "task", text: "Sketch the draft", checked: false },
      { type: "task", text: "Collect ideas", checked: true },
    ],
    fullBody: [
      "Keep ideas close, tidy, and easy to find without fighting nested menus.",
      "Every note lives in a fast local SQLite store and formats cleanly with / commands: headings, checklists, callouts, toggles, embeds, and tables.",
    ],
  },
  {
    id: "weekend",
    title: "Weekend ideas",
    date: "Dec 29",
    preview: [
      { type: "text", text: "A calm Saturday reset." },
      { type: "quote", text: "Slow mornings, good coffee." },
    ],
    fullBody: [
      "A calm Saturday reset.",
      "Take a long walk without headphones, cook something simple, and sketch the next week on paper before opening the laptop.",
    ],
  },
];

type DemoTodo = { id: string; text: string; done: boolean };

const initialTodos: DemoTodo[] = [
  { id: "t3", text: "Sketch the next steps", done: false },
  { id: "t2", text: "Share the draft", done: false },
  { id: "t1", text: "Gather first ideas", done: true },
];

function SiteBadge({ site }: { site: "youtube" | "github" | "web" }) {
  if (site === "youtube") {
    return (
      <span className="ws-site-icon yt" aria-hidden="true">
        <YoutubeLogo size={10} weight="fill" />
      </span>
    );
  }
  if (site === "github") {
    return (
      <span className="ws-site-icon gh" aria-hidden="true">
        <GithubLogo size={10} weight="fill" />
      </span>
    );
  }
  return (
    <span className="ws-site-icon web" aria-hidden="true">
      <LinkSimple size={10} weight="bold" />
    </span>
  );
}

export function InteractiveWorkspace() {
  const [tab, setTab] = useState<"all" | "notes" | "todos">("all");
  const [layout, setLayout] = useState<"grid" | "list">("grid");
  const [todos, setTodos] = useState<DemoTodo[]>(initialTodos);
  const [draft, setDraft] = useState("");
  const [openNote, setOpenNote] = useState<DemoNote | null>(null);

  const completed = todos.filter((t) => t.done).length;
  const pct = todos.length ? Math.round((completed / todos.length) * 100) : 0;

  const toggleTodo = (id: string) =>
    setTodos((prev) => prev.map((t) => (t.id === id ? { ...t, done: !t.done } : t)));

  const addTodo = (e: FormEvent) => {
    e.preventDefault();
    const text = draft.trim();
    if (!text) return;
    setTodos((prev) => [{ id: `t-${Date.now()}`, text, done: false }, ...prev]);
    setDraft("");
  };

  return (
    <div className="ws-shell" role="region" aria-label="Interactive Plico workspace preview">
      <aside className="ws-sidebar">
        <div className="ws-brand">
          <img src="/plico-mark.svg" alt="" width="28" height="28" />
          <div>
            <strong>
              Plico<span>.</span>
            </strong>
            <small>Notes. Todos. Clarity.</small>
          </div>
        </div>
        <nav className="ws-nav">
          {[
            { id: "all" as const, label: "All items", icon: BookOpenText },
            { id: "notes" as const, label: "Notes", icon: FileText },
            { id: "todos" as const, label: "Todos", icon: ListChecks, count: todos.filter((t) => !t.done).length },
          ].map(({ id, label, icon: Icon, count }) => (
            <button
              key={id}
              type="button"
              className={tab === id && !openNote ? "ws-nav-row active" : "ws-nav-row"}
              onClick={() => {
                setOpenNote(null);
                setTab(id);
              }}
            >
              {tab === id && !openNote && (
                <motion.span
                  layoutId="ws-nav-pill"
                  className="ws-nav-pill"
                  transition={{ type: "spring", stiffness: 420, damping: 32 }}
                />
              )}
              <Icon size={16} />
              <span className="ws-nav-label">{label}</span>
              {typeof count === "number" && <small className="ws-nav-count">{count}</small>}
              {tab === id && !openNote && <span className="ws-dot" />}
            </button>
          ))}
        </nav>
        <div className="ws-folders">
          <span className="ws-group-label">Folders</span>
          <div className="ws-folder-item">
            <Folder size={15} weight="duotone" />
            <span>Personal</span>
          </div>
          <div className="ws-folder-item">
            <Folder size={15} weight="duotone" />
            <span>Studio</span>
          </div>
        </div>
        <div className="ws-local-badge">
          <span />
          Stored on this device
        </div>
      </aside>

      <div className="ws-main">
        <div className="ws-grain" aria-hidden="true" />
        <div className="ws-topbar">
          {openNote ? (
            <button type="button" className="ws-crumb" onClick={() => setOpenNote(null)}>
              <ArrowLeft size={14} /> Back to workspace
            </button>
          ) : (
            <span className="ws-crumb-title">
              {tab === "all" ? "All items" : tab === "notes" ? "Notes" : "Todos"}
            </span>
          )}
          <div className="ws-window-dots" aria-hidden="true">
            <span />
            <span />
            <span />
          </div>
        </div>

        <div className="ws-mobile-tabs" role="tablist" aria-label="Workspace views">
          {[
            { id: "all" as const, label: "All" },
            { id: "todos" as const, label: `Todos (${todos.filter((t) => !t.done).length})` },
            { id: "notes" as const, label: "Notes" },
          ].map(({ id, label }) => (
            <button
              key={id}
              type="button"
              role="tab"
              aria-selected={tab === id && !openNote}
              className={tab === id && !openNote ? "ws-mtab active" : "ws-mtab"}
              onClick={() => {
                setOpenNote(null);
                setTab(id);
              }}
            >
              {label}
            </button>
          ))}
        </div>

        <div className="ws-content">
          {!openNote && (
            <div className="ws-page-heading">
              <div>
                <h2>{tab === "all" ? "All items" : tab === "notes" ? "Notes" : "Todos"}</h2>
                <p>
                  {tab === "all"
                    ? `${demoNotes.length} notes, ${todos.length} todos`
                    : tab === "notes"
                      ? `${demoNotes.length} notes`
                      : `${todos.length} todos`}
                </p>
              </div>
              <div className="ws-page-controls">
                {(tab === "all" || tab === "notes") && (
                  <>
                    <span className="ws-sort-chip" aria-hidden="true">
                      Created <CaretDown size={11} />
                    </span>
                    <div className="ws-layout-toggle" role="group" aria-label="Notes layout">
                      <button
                        type="button"
                        className={layout === "grid" ? "active" : ""}
                        aria-label="Grid view"
                        onClick={() => setLayout("grid")}
                      >
                        <SquaresFour size={13} />
                      </button>
                      <button
                        type="button"
                        className={layout === "list" ? "active" : ""}
                        aria-label="List view"
                        onClick={() => setLayout("list")}
                      >
                        <Rows size={13} />
                      </button>
                    </div>
                  </>
                )}
                <button
                  type="button"
                  className="ws-add-pill"
                  onClick={() => {
                    const input = document.querySelector<HTMLInputElement>(".ws-add-form input");
                    if (input) input.focus();
                    else setTab("todos");
                  }}
                >
                  <Plus size={13} weight="bold" /> Add
                </button>
              </div>
            </div>
          )}

          <AnimatePresence mode="wait">
            {openNote ? (
              <motion.article
                key={openNote.id}
                className="ws-editor-sheet"
                initial={{ opacity: 0, y: 12, scale: 0.98 }}
                animate={{ opacity: 1, y: 0, scale: 1 }}
                exit={{ opacity: 0, y: -8, scale: 0.98 }}
                transition={{ type: "spring", stiffness: 360, damping: 30 }}
              >
                <div className="ws-editor-head">
                  <h3>{openNote.title}</h3>
                  {openNote.favorite && <Star size={16} weight="fill" className="ws-star" />}
                </div>
                <p className="ws-editor-meta">
                  <Clock size={12} /> {openNote.date} · Saved locally
                </p>
                {openNote.table && (
                  <div className="ws-editor-table" role="table">
                    {openNote.table.map((row, rIdx) => (
                      <div
                        key={rIdx}
                        role="row"
                        className={rIdx === 0 ? "ws-mini-row ws-mini-head" : "ws-mini-row"}
                        style={{ gridTemplateColumns: `1.5fr 1fr 0.75fr` }}
                      >
                        {row.map((cell, cIdx) => (
                          <span key={cIdx} role="cell" className="ws-mini-cell">
                            {cell}
                          </span>
                        ))}
                      </div>
                    ))}
                  </div>
                )}
                {openNote.links && (
                  <div className="ws-editor-links">
                    {openNote.links.map((lk, idx) => (
                      <div key={idx} className="ws-editor-link-chip">
                        <SiteBadge site={lk.site} />
                        <strong>{lk.label}</strong>
                        <small>{lk.domain}</small>
                      </div>
                    ))}
                  </div>
                )}
                {openNote.fullBody.map((p, i) => (
                  <p key={i} className="ws-editor-body">
                    {p}
                  </p>
                ))}
                {openNote.preview.some((l) => l.type === "task") && (
                  <div className="ws-editor-checklist">
                    {openNote.preview
                      .filter((l): l is { type: "task"; text: string; checked: boolean } => l.type === "task")
                      .map((task, idx) => (
                        <div key={idx} className={task.checked ? "ws-check done" : "ws-check"}>
                          {task.checked ? <CheckSquare size={15} /> : <Square size={15} />}
                          <span>{task.text}</span>
                        </div>
                      ))}
                  </div>
                )}
              </motion.article>
            ) : (
              <motion.div
                key={tab}
                className={tab === "all" ? "ws-grid" : "ws-single"}
                initial={{ opacity: 0, y: 8 }}
                animate={{ opacity: 1, y: 0 }}
                exit={{ opacity: 0, y: -6 }}
                transition={{ duration: 0.2 }}
              >
                {(tab === "all" || tab === "todos") && (
                  <div className="ws-col ws-col-todos">
                    <div className="ws-col-head">
                      <span className="ws-badge todos">
                        <ListChecks size={14} weight="duotone" />
                      </span>
                      <strong>Todos</strong>
                      <small>{todos.length}</small>
                    </div>
                    <div className="ws-progress">
                      <div>
                        <span>
                          {completed} of {todos.length} complete
                        </span>
                        <strong>{pct}%</strong>
                      </div>
                      <div className="ws-track">
                        <motion.span
                          animate={{ width: `${pct}%` }}
                          transition={{ type: "spring", stiffness: 320, damping: 32 }}
                        />
                      </div>
                    </div>
                    <form className="ws-add-form" onSubmit={addTodo}>
                      <input
                        value={draft}
                        onChange={(e) => setDraft(e.target.value)}
                        placeholder="Add a todo to the top..."
                        aria-label="Add demo todo"
                      />
                      <button type="submit" disabled={!draft.trim()} aria-label="Add todo">
                        <Plus size={15} />
                      </button>
                    </form>
                    <div className="ws-todo-list">
                      <AnimatePresence initial={false}>
                        {todos.map((todo) => (
                          <motion.button
                            key={todo.id}
                            type="button"
                            layout
                            initial={{ opacity: 0, y: -12, scale: 0.96 }}
                            animate={{ opacity: 1, y: 0, scale: 1 }}
                            exit={{ opacity: 0, scale: 0.95 }}
                            transition={{ type: "spring", stiffness: 420, damping: 30 }}
                            className={todo.done ? "ws-todo done" : "ws-todo"}
                            onClick={() => toggleTodo(todo.id)}
                          >
                            <DotsSixVertical size={13} className="ws-grip" aria-hidden="true" />
                            {todo.done ? (
                              <CheckSquare size={17} className="ws-check-icon checked" />
                            ) : (
                              <Square size={17} className="ws-check-icon" />
                            )}
                            <span>{todo.text}</span>
                          </motion.button>
                        ))}
                      </AnimatePresence>
                    </div>
                  </div>
                )}

                {(tab === "all" || tab === "notes") && (
                  <div className="ws-col ws-col-notes">
                    <div className="ws-col-head">
                      <span className="ws-badge notes">
                        <FileText size={14} weight="duotone" />
                      </span>
                      <strong>Notes</strong>
                      <small>{demoNotes.length}</small>
                    </div>
                    <div className={layout === "list" ? "ws-cards ws-cards-list" : "ws-cards"}>
                      {demoNotes.map((note) => (
                        <motion.button
                          key={note.id}
                          type="button"
                          className="ws-note-card"
                          whileHover={{ y: -3 }}
                          whileTap={{ scale: 0.97 }}
                          transition={{ type: "spring", stiffness: 380, damping: 24 }}
                          onClick={() => setOpenNote(note)}
                        >
                          <div className="ws-note-top">
                            <span className="ws-badge notes">
                              <FileText size={15} weight="duotone" />
                            </span>
                            {note.favorite && <Star size={13} weight="fill" className="ws-star" />}
                          </div>
                          <strong>{note.title}</strong>
                          <div className="ws-note-lines">
                            {note.preview.map((line, idx) =>
                              line.type === "table" ? (
                                <span key={idx} className="ws-mini-table">
                                  {line.rows.slice(0, layout === "list" ? 2 : 4).map((row, rIdx) => (
                                    <span
                                      key={rIdx}
                                      className={rIdx === 0 ? "ws-mini-row ws-mini-head" : "ws-mini-row"}
                                      style={{ gridTemplateColumns: `1.45fr 1fr 0.85fr` }}
                                    >
                                      {row.map((cell, cIdx) => (
                                        <span key={cIdx} className="ws-mini-cell">
                                          {cell}
                                        </span>
                                      ))}
                                    </span>
                                  ))}
                                </span>
                              ) : line.type === "link" ? (
                                <span key={idx} className="ws-line ws-line-link">
                                  <SiteBadge site={line.site} />
                                  <span>{line.label}</span>
                                </span>
                              ) : (
                                <span
                                  key={idx}
                                  className={`ws-line ws-line-${line.type} ${line.type === "task" && line.checked ? "done" : ""}`}
                                >
                                  {line.type === "task" &&
                                    (line.checked ? <CheckSquare size={12} /> : <Square size={12} />)}
                                  {line.type === "bullet" && <span className="ws-bullet" />}
                                  {line.type === "quote" && <Quotes size={11} />}
                                  <span>{line.text}</span>
                                </span>
                              )
                            )}
                          </div>
                          <small className="ws-note-date">{note.date}</small>
                        </motion.button>
                      ))}
                    </div>
                  </div>
                )}
              </motion.div>
            )}
          </AnimatePresence>
        </div>
      </div>
    </div>
  );
}
