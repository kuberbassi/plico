import { useState } from "react";
import { motion, AnimatePresence } from "motion/react";
import {
  TextHOne,
  ListChecks,
  Info,
  CaretRight,
  Quotes,
  CodeBlock,
  CheckSquare,
  Square,
  Table,
  type Icon,
} from "@phosphor-icons/react";

type BlockKey = "heading" | "todo" | "callout" | "table" | "toggle" | "quote" | "code";

const commands: { key: BlockKey; slash: string; label: string; desc: string; icon: Icon }[] = [
  { key: "heading", slash: "/heading", label: "Heading", desc: "A clear section title", icon: TextHOne },
  { key: "todo", slash: "/todo", label: "To-do list", desc: "Inline checkable items", icon: ListChecks },
  { key: "callout", slash: "/callout", label: "Callout", desc: "Highlight a key thought", icon: Info },
  { key: "table", slash: "/table", label: "Table", desc: "Clean structured grids", icon: Table },
  { key: "toggle", slash: "/toggle", label: "Toggle", desc: "Collapsible section", icon: CaretRight },
  { key: "quote", slash: "/quote", label: "Quote", desc: "Set a passage apart", icon: Quotes },
  { key: "code", slash: "/code", label: "Code block", desc: "Clean monospace snippet", icon: CodeBlock },
];

export function SlashPlayground() {
  const [active, setActive] = useState<BlockKey>("callout");
  const [toggleOpen, setToggleOpen] = useState(true);
  const [items, setItems] = useState([
    { id: 1, text: "Design the folded P mark", done: true },
    { id: 2, text: "Ship Windows and Android builds", done: false },
  ]);

  return (
    <div className="slash-layout">
      <div className="slash-menu" role="tablist" aria-label="Slash command blocks">
        <div className="slash-menu-head">
          <span className="slash-trigger">/</span> Insert a block
        </div>
        {commands.map(({ key, slash, label, desc, icon: Icon }) => (
          <button
            key={key}
            type="button"
            role="tab"
            aria-selected={active === key}
            className={active === key ? "slash-option active" : "slash-option"}
            onClick={() => setActive(key)}
          >
            <span className="slash-icon">
              <Icon size={18} />
            </span>
            <span className="slash-text">
              <strong>{label}</strong>
              <small>{desc}</small>
            </span>
            <code>{slash}</code>
          </button>
        ))}
      </div>

      <div className="slash-canvas">
        <div className="slash-canvas-bar">
          <span className="slash-doc-name">Draft notes</span>
          <span className="slash-saved">Saved locally</span>
        </div>
        <div className="slash-stage">
          <AnimatePresence mode="wait">
            <motion.div
              key={active}
              initial={{ opacity: 0, y: 12, scale: 0.98 }}
              animate={{ opacity: 1, y: 0, scale: 1 }}
              exit={{ opacity: 0, y: -10, scale: 0.98 }}
              transition={{ type: "spring", stiffness: 360, damping: 30 }}
              className="slash-preview-block"
            >
              {active === "heading" && (
                <div>
                  <h3 className="sp-h1">Plan the week calmly</h3>
                  <p className="sp-p">
                    Start with one clear focus, add checklists directly beneath it, and fold away extra detail when you are done.
                  </p>
                </div>
              )}
              {active === "todo" && (
                <div className="sp-todos">
                  {items.map((item) => (
                    <button
                      key={item.id}
                      type="button"
                      className={item.done ? "sp-todo done" : "sp-todo"}
                      onClick={() =>
                        setItems((prev) =>
                          prev.map((x) => (x.id === item.id ? { ...x, done: !x.done } : x))
                        )
                      }
                    >
                      {item.done ? <CheckSquare size={19} /> : <Square size={19} />}
                      <span>{item.text}</span>
                    </button>
                  ))}
                </div>
              )}
              {active === "callout" && (
                <div className="sp-callout">
                  <Info size={22} weight="duotone" />
                  <div>
                    <strong>Offline by default</strong>
                    <p>
                      Everything stays on your device in SQLite. Connect Google Drive only when you want private sync across desktop and phone.
                    </p>
                  </div>
                </div>
              )}
              {active === "table" && (
                <div className="ws-editor-table" role="table" style={{ marginBottom: 0 }}>
                  {[
                    ["Item", "Cost", "Status"],
                    ["Train tickets", "$84", "Booked"],
                    ["Hotel (2 nights)", "$240", "Booked"],
                    ["Museum pass", "$32", "Planned"],
                  ].map((row, rIdx) => (
                    <div
                      key={rIdx}
                      role="row"
                      className={rIdx === 0 ? "ws-mini-row ws-mini-head" : "ws-mini-row"}
                      style={{ gridTemplateColumns: "1.45fr 1fr 0.85fr" }}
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
              {active === "toggle" && (
                <div className="sp-toggle">
                  <button
                    type="button"
                    className={toggleOpen ? "sp-toggle-btn open" : "sp-toggle-btn"}
                    onClick={() => setToggleOpen((v) => !v)}
                  >
                    <CaretRight size={16} />
                    <span>Meeting notes - Thursday check-in</span>
                  </button>
                  <AnimatePresence initial={false}>
                    {toggleOpen && (
                      <motion.div
                        initial={{ opacity: 0, height: 0 }}
                        animate={{ opacity: 1, height: "auto" }}
                        exit={{ opacity: 0, height: 0 }}
                        transition={{ duration: 0.22 }}
                        className="sp-toggle-body"
                      >
                        <p>Keep the toolbar quiet and let rich formatting happen right inline. Click the arrow to tuck details away.</p>
                      </motion.div>
                    )}
                  </AnimatePresence>
                </div>
              )}
              {active === "quote" && (
                <blockquote className="sp-quote">
                  Good tools disappear the moment you start thinking.
                  <cite>- Plico design principle</cite>
                </blockquote>
              )}
              {active === "code" && (
                <pre className="sp-code">
                  <code>{`# Shared Rust + SQLite core
cargo test -p plico-core --offline
# -> 27 passed; 0 failed`}</code>
                </pre>
              )}
            </motion.div>
          </AnimatePresence>
          <p className="slash-hint">
            Stored cleanly as Markdown, with rich copy, paste, and image attachments built in.
          </p>
        </div>
      </div>
    </div>
  );
}
