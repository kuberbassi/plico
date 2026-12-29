import { Mark, getStyleProperty, isValidCSSStyleValue, mergeAttributes } from "@tiptap/core";
import Highlight from "@tiptap/extension-highlight";

export type ColorSwatch = { id: string; label: string; value: string };

export const TEXT_SWATCHES: ColorSwatch[] = [
  { id: "default", label: "Default text", value: "" },
  { id: "blue", label: "Blue", value: "blue" },
  { id: "green", label: "Green", value: "green" },
  { id: "amber", label: "Amber", value: "amber" },
  { id: "rose", label: "Rose", value: "rose" },
  { id: "violet", label: "Violet", value: "violet" },
];

export const HIGHLIGHT_SWATCHES: ColorSwatch[] = [
  { id: "none", label: "No highlight", value: "" },
  { id: "yellow", label: "Yellow", value: "#f1d98b" },
  { id: "blue", label: "Blue", value: "#b9d4ff" },
  { id: "green", label: "Green", value: "#b7ebd4" },
  { id: "rose", label: "Rose", value: "#f8c6cf" },
  { id: "violet", label: "Violet", value: "#d7c4f7" },
];

const HIGHLIGHT_ID_BY_HEX = new Map(
  HIGHLIGHT_SWATCHES.filter((s) => s.value).map((s) => [s.value.toLowerCase(), s.id]),
);

const ALLOWED_TEXT_COLORS = new Set(TEXT_SWATCHES.map((s) => s.value).filter(Boolean));

/**
 * Custom Highlight extension that intentionally omits TipTap's inline `color: inherit`
 * so theme-aware high-contrast ink always applies in both light and dark modes.
 */
export const PlicoHighlight = Highlight.extend({
  addAttributes() {
    if (!this.options.multicolor) return {};
    return {
      color: {
        default: null,
        parseHTML: (element: HTMLElement) =>
          element.getAttribute("data-color") ||
          getStyleProperty(element, "background-color") ||
          element.style.backgroundColor ||
          null,
        renderHTML: (attributes: Record<string, unknown>) => {
          const raw = String(attributes.color ?? "").trim();
          if (!raw || !isValidCSSStyleValue(raw)) return {};
          const hlId = HIGHLIGHT_ID_BY_HEX.get(raw.toLowerCase());
          return hlId
            ? { "data-color": raw.toLowerCase(), "data-hl": hlId }
            : { "data-color": raw, style: `background-color: ${raw}` };
        },
      },
    };
  },
});

declare module "@tiptap/core" {
  interface Commands<ReturnType> {
    plicoTextColor: {
      setTextColor: (color: string) => ReturnType;
      unsetTextColor: () => ReturnType;
    };
  }
}

export const TextColor = Mark.create({
  name: "textColor",
  addAttributes() {
    return {
      color: {
        default: null,
        parseHTML: (el: HTMLElement) => {
          const raw = el.getAttribute("data-text-color") || "";
          return ALLOWED_TEXT_COLORS.has(raw) ? raw : null;
        },
        renderHTML: (attrs: Record<string, unknown>) => {
          const raw = String(attrs.color ?? "");
          return ALLOWED_TEXT_COLORS.has(raw) ? { "data-text-color": raw } : {};
        },
      },
    };
  },
  parseHTML() {
    return [{ tag: "span[data-text-color]" }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["span", mergeAttributes(HTMLAttributes), 0];
  },
  addCommands() {
    return {
      setTextColor:
        (color: string) =>
        ({ commands }) => {
          if (!ALLOWED_TEXT_COLORS.has(color)) return commands.unsetMark(this.name);
          return commands.setMark(this.name, { color });
        },
      unsetTextColor:
        () =>
        ({ commands }) =>
          commands.unsetMark(this.name),
    };
  },
});
