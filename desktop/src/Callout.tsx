import { useEffect, useRef, useState } from "react";
import { Node, createBlockMarkdownSpec, mergeAttributes } from "@tiptap/core";
import { NodeViewWrapper, NodeViewContent, ReactNodeViewRenderer, type NodeViewProps } from "@tiptap/react";
import { Info, Lightbulb, Warning, PushPin, MinusCircle, X, Check } from "@phosphor-icons/react";
import { detectCalloutKind } from "./liveMarkdown";

export const calloutKinds = [
  { id: "info", label: "Information", icon: Info, color: "#5478d2" },
  { id: "tip", label: "Tip", icon: Lightbulb, color: "#529b83" },
  { id: "warning", label: "Warning", icon: Warning, color: "#cf984c" },
  { id: "important", label: "Important", icon: PushPin, color: "#ce7283" },
  { id: "none", label: "No icon", icon: MinusCircle, color: "#8a90a2" },
];

function CalloutView({ node, updateAttributes, editor, getPos }: NodeViewProps) {
  const kind = calloutKinds.find((item) => item.id === node.attrs.kind) ?? calloutKinds[0];
  const Icon = kind.icon;
  const [pickerOpen, setPickerOpen] = useState(false);
  const pickerRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!pickerOpen) return;
    const onDown = (event: MouseEvent) => {
      if (pickerRef.current && !pickerRef.current.contains(event.target as globalThis.Node)) {
        setPickerOpen(false);
      }
    };
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") setPickerOpen(false);
    };
    document.addEventListener("mousedown", onDown);
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("mousedown", onDown);
      document.removeEventListener("keydown", onKey);
    };
  }, [pickerOpen]);

  const unwrap = (event?: React.MouseEvent) => {
    event?.preventDefault();
    event?.stopPropagation();
    setPickerOpen(false);
    const pos = typeof getPos === "function" ? getPos() : undefined;
    if (typeof pos === "number") {
      const tr = editor.state.tr.replaceWith(pos, pos + node.nodeSize, node.content);
      editor.view.dispatch(tr);
      editor.commands.focus();
    }
  };

  return (
    <NodeViewWrapper className="callout" data-type="callout" data-kind={kind.id}>
      <div ref={pickerRef} className="callout-icon-wrap" contentEditable={false}>
        <button
          className="callout-icon"
          type="button"
          title={`${kind.label} · Choose callout style`}
          aria-label="Choose callout style"
          aria-expanded={pickerOpen}
          onClick={(e) => {
            e.preventDefault();
            e.stopPropagation();
            setPickerOpen((open) => !open);
          }}
        >
          <Icon size={23} weight="duotone" />
        </button>
        {pickerOpen && (
          <div className="callout-picker" role="menu" aria-label="Callout style">
            {calloutKinds.map((opt) => (
              <button
                key={opt.id}
                type="button"
                role="menuitem"
                className={opt.id === kind.id ? "active" : ""}
                onClick={() => {
                  updateAttributes({ kind: opt.id });
                  setPickerOpen(false);
                }}
              >
                <span className="callout-picker-dot" style={{ color: opt.color }}>
                  <opt.icon size={17} weight="duotone" />
                </span>
                <span>{opt.label}</span>
                {opt.id === kind.id && <Check size={14} />}
              </button>
            ))}
            <button type="button" role="menuitem" className="callout-picker-remove" onClick={unwrap}>
              <span className="callout-picker-dot"><X size={15} /></span>
              <span>Remove callout</span>
            </button>
          </div>
        )}
      </div>
      <NodeViewContent className="callout-content" />
      <button
        className="callout-remove"
        type="button"
        contentEditable={false}
        title="Remove callout (keep text)"
        aria-label="Remove callout"
        onClick={unwrap}
      >
        <X size={14} />
      </button>
    </NodeViewWrapper>
  );
}

export const Callout = Node.create({
  name: "callout",
  group: "block",
  content: "block+",
  defining: true,
  addAttributes() {
    return {
      kind: {
        default: "info",
        parseHTML: (element) => element.getAttribute("data-kind") || detectCalloutKind(element.textContent || ""),
        renderHTML: (attrs) => ({ "data-kind": attrs.kind }),
      },
    };
  },
  parseHTML() {
    return [{ tag: 'div[data-type="callout"]' }, { tag: "aside" }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["div", mergeAttributes(HTMLAttributes, { "data-type": "callout", class: "callout" }), 0];
  },
  addKeyboardShortcuts() {
    return {
      Backspace: ({ editor }) => {
        const { $from, empty } = editor.state.selection;
        if (!empty || $from.parentOffset !== 0 || !editor.isActive("callout")) return false;
        if ($from.depth >= 2 && $from.index($from.depth - 1) === 0 && $from.node(-1).type.name === "callout") {
          return editor.commands.lift("callout");
        }
        return false;
      },
    };
  },
  addNodeView() {
    return ReactNodeViewRenderer(CalloutView);
  },
  ...createBlockMarkdownSpec({
    nodeName: "callout",
    content: "block",
    defaultAttributes: { kind: "info" },
    allowedAttributes: ["kind"],
  }),
});
