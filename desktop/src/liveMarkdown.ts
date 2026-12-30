import { Extension } from "@tiptap/core";
import { Plugin, PluginKey, TextSelection } from "@tiptap/pm/state";
import type { MarkType, NodeType } from "@tiptap/pm/model";

const LIVE_MD_KEY = new PluginKey("plicoLiveMarkdown");
const LIVE_MD_META = "plico-live-md";

export function detectCalloutKind(rawContent: string): "info" | "tip" | "warning" | "important" {
  const sample = rawContent.trimStart().slice(0, 32).toLowerCase();
  if (/^(?:💡|tip\b|hint\b|pro\s?tip\b)/.test(sample)) return "tip";
  if (/^(?:⚠|warning\b|caution\b)/.test(sample)) return "warning";
  if (/^(?:📌|❗|‼|important\b|note\b)/.test(sample)) return "important";
  return "info";
}

function convertAsideCallouts(markdown: string): string {
  if (!/<\/?aside\b/i.test(markdown)) return markdown;
  const parts: string[] = [];
  const fenceRegex = /(^|\n)(```|~~~)[\s\S]*?(?:\n\2[^\n]*|$)/g;
  let last = 0;
  const transformChunk = (chunk: string) =>
    chunk.replace(/<aside\b[^>]*>([\s\S]*?)<\/aside>/gi, (_match, inner: string) => {
      const body = inner.replace(/^\n+|\n+$/g, "").trim();
      const kind = detectCalloutKind(body);
      return `\n\n:::callout {kind="${kind}"}\n${body || " "}\n:::\n\n`;
    });

  let match: RegExpExecArray | null;
  while ((match = fenceRegex.exec(markdown)) !== null) {
    parts.push(transformChunk(markdown.slice(last, match.index)));
    parts.push(match[0]);
    last = match.index + match[0].length;
  }
  parts.push(transformChunk(markdown.slice(last)));
  return parts.join("").replace(/\n{3,}/g, "\n\n");
}

function mapCalloutDirectiveKind(raw: string): "info" | "tip" | "warning" | "important" | "none" | null {
  switch (raw.trim().toLowerCase()) {
    case "info":
    case "information":
    case "callout":
      return "info";
    case "tip":
    case "hint":
    case "protip":
    case "success":
      return "tip";
    case "warning":
    case "warn":
    case "caution":
    case "danger":
    case "alert":
      return "warning";
    case "important":
    case "note":
    case "pin":
    case "pinned":
      return "important";
    case "none":
    case "plain":
      return "none";
    default:
      return null;
  }
}

function normalizeCalloutDirectives(markdown: string): string {
  if (!/:::/i.test(markdown)) return markdown;
  const lines = markdown.split("\n");
  let fence: string | null = null;
  const out: string[] = [];
  for (const line of lines) {
    const trimmed = line.trim();
    const fenceMatch = /^(```|~~~)/.exec(trimmed);
    if (fenceMatch) {
      if (!fence) fence = fenceMatch[1];
      else if (trimmed === fence || (fenceMatch[1] === fence && trimmed.length === fence.length)) fence = null;
      out.push(line);
      continue;
    }
    if (fence) {
      out.push(line);
      continue;
    }
    if (
      trimmed.startsWith(":::embed ") ||
      trimmed.startsWith(":::details") ||
      trimmed.startsWith(":::callout {") ||
      trimmed === ":::"
    ) {
      out.push(line);
      continue;
    }
    if (trimmed.startsWith(":::")) {
      const rest = trimmed.slice(3).trim();
      // Single-line form: `:::info Some text :::`
      if (rest.endsWith(":::")) {
        const inner = rest.slice(0, -3).trim();
        const m = /^([A-Za-z]+)(?:\s+([\s\S]*))?$/.exec(inner);
        const kind = m ? mapCalloutDirectiveKind(m[1]) : null;
        if (m && kind) {
          out.push(`:::callout {kind="${kind}"}`);
          if (m[2]?.trim()) out.push(m[2].trim());
          out.push(":::");
          continue;
        }
      }
      // Opening line form: `:::info`, `::: warning`, `:::callout tip`, `:::info Title`
      const openMatch = /^([A-Za-z]+)(?:\s+(.*))?$/.exec(rest);
      const token = openMatch?.[1] ?? "";
      const extra = (openMatch?.[2] ?? "").trim();
      const baseKind = mapCalloutDirectiveKind(token);
      if (baseKind) {
        const isGeneric = token.toLowerCase() === "callout";
        const extraKind = isGeneric ? mapCalloutDirectiveKind(extra) : null;
        const resolved = extraKind ?? baseKind;
        out.push(`:::callout {kind="${resolved}"}`);
        if (extra && !extraKind) out.push(extra);
        continue;
      }
    }
    out.push(line);
  }
  return out.join("\n");
}

/**
 * Unescapes Markdown delimiters that were previously persisted as literal
 * backslash-escaped tokens (e.g. `\*\*bold\*\*`) and converts Notion `<aside>`
 * and non-standard `:::info`/`:::tip`/`:::warning`/`:::note` callouts into
 * Plico's canonical `:::callout {kind="..."}` blocks outside code blocks/inline code.
 */
export function normalizeIncomingMarkdown(markdown: string): string {
  // Normalize CRLF and non-breaking spaces from Notion/web clipboards so block prefixes always parse.
  const normalizedSpaces = markdown.replace(/\r\n/g, "\n").replace(/\u00a0/g, " ");
  const withCallouts = normalizeCalloutDirectives(convertAsideCallouts(normalizedSpaces));
  if (!withCallouts.includes("\\")) return withCallouts;
  const lines = withCallouts.split("\n");
  let fence: string | null = null;
  return lines
    .map((line) => {
      const trimmed = line.trimStart();
      const fenceMatch = /^(```|~~~)/.exec(trimmed);
      if (fenceMatch) {
        if (!fence) fence = fenceMatch[1];
        else if (fenceMatch[1] === fence) fence = null;
        return line;
      }
      if (fence) return line;
      // Preserve inline code spans verbatim
      return line
        .split(/(`[^`\n]*`)/g)
        .map((segment, index) => {
          if (index % 2 === 1) return segment;
          return segment
            .replace(/\\\*\\\*([^\n*]+?)\\\*\\\*/g, "**$1**")
            .replace(/\\_\\_([^\n_]+?)\\_\\_/g, "__$1__")
            .replace(/\\~\\~([^\n~]+?)\\~\\~/g, "~~$1~~")
            .replace(/\\\*([^\n*\s](?:[^\n*]*[^\n*\s])?)\\\*/g, "*$1*")
            .replace(/\\([#>\-+])/g, "$1");
        })
        .join("");
    })
    .join("\n");
}

/**
 * Detects when clipboard plain text contains Markdown syntax that is NOT
 * already represented by semantic HTML tags (e.g., copying Markdown from chat
 * apps or Notion `<aside>` / `<p>` wrappers containing literal Markdown symbols).
 */
export function shouldPreferMarkdownPaste(plain: string, html: string): boolean {
  if (!plain) return false;
  const cleaned = plain.replace(/\u00a0/g, " ");
  const hasAside = /<aside\b[^>]*>[\s\S]*?<\/aside>/i.test(cleaned);
  if (hasAside && !/<aside\b/i.test(html || "")) return true;
  if (/^\s*:::(?:info|information|tip|hint|warning|warn|caution|danger|alert|important|note|callout)\b/im.test(cleaned)) return true;
  const hasBlockMd = /^(?:\s{0,3}(?:#{1,6}\s|[-+*]\s+\[[ xX]\]\s|[-+*]\s|\d+\.\s|>\s|```|~~~)|\|.*\|\s*$)/m.test(cleaned);
  const hasInlineMd = /\*\*[^*\n]+\*\*|__[^_\n]+__|(?<!\*)\*[^\s*](?:[^*\n]*[^\s*])?\*(?!\*)|~~[^~\n]+~~|==[^=\n]+==|\[[^\]\n]+\]\((?:https?:|mailto:|attachment:)[^)\n]+\)|!\[[^\]\n]*\]\([^)\n]+\)|`[^`\n]+`/.test(cleaned);
  if (!hasBlockMd && !hasInlineMd) return false;
  if (!html) return true;

  // Check whether the HTML actually rendered the corresponding markdown constructs.
  const missingBold = /\*\*[^*\n]+\*\*|__[^_\n]+__/.test(cleaned) && !/<(?:strong|b)\b/i.test(html);
  const missingItalic = /(?<!\*)\*[^\s*](?:[^*\n]*[^\s*])?\*(?!\*)/.test(cleaned) && !/<(?:em|i)\b/i.test(html);
  const missingHeading = /^\s{0,3}#{1,6}\s/m.test(cleaned) && !/<h[1-6]\b/i.test(html);
  const missingTask = /^\s{0,3}[-+*]\s+\[[ xX]\]\s/m.test(cleaned) && !/<input\b[^>]*type=["']?checkbox/i.test(html);
  const missingCode = /```|~~~/.test(cleaned) && !/<pre\b/i.test(html);
  const missingInlineCode = /`[^`\n]+`/.test(cleaned) && !/<code\b/i.test(html);
  const missingStrike = /~~[^~\n]+~~/.test(cleaned) && !/<(?:s|del|strike)\b/i.test(html);
  const missingQuote = /^\s{0,3}>\s/m.test(cleaned) && !/<blockquote\b/i.test(html);
  const missingLink = /\[[^\]\n]+\]\((?:https?:|mailto:|attachment:)[^)\n]+\)/.test(cleaned) && !/<a\b/i.test(html);
  const missingList = /^\s{0,3}(?:[-+*]|\d+\.)\s/m.test(cleaned) && !/<(?:ul|ol)\b/i.test(html);
  const missingTable = /^\|.*\|\s*$/m.test(cleaned) && !/<table\b/i.test(html);

  return (
    missingBold ||
    missingItalic ||
    missingHeading ||
    missingTask ||
    missingCode ||
    missingInlineCode ||
    missingStrike ||
    missingQuote ||
    missingLink ||
    missingList ||
    missingTable
  );
}

type InlineRule = {
  regex: RegExp;
  apply: (
    tr: ReturnType<import("@tiptap/pm/state").EditorState["tr"]["insertText"]>,
    from: number,
    to: number,
    match: RegExpExecArray,
    schema: import("@tiptap/pm/model").Schema,
  ) => boolean;
};

function makeMarkRule(regex: RegExp, markName: string): InlineRule {
  return {
    regex,
    apply(tr, from, to, match, schema) {
      const markType: MarkType | undefined = schema.marks[markName];
      const text = match[1];
      if (!markType || !text) return false;
      tr.replaceWith(from, to, schema.text(text, [markType.create()]));
      return true;
    },
  };
}

const inlineRules: InlineRule[] = [
  // Link: [label](url)
  {
    regex: /\[([^\]\n]+)\]\(((?:https?:|mailto:|attachment:)[^\s)]+)\)/,
    apply(tr, from, to, match, schema) {
      const markType = schema.marks.link;
      if (!markType) return false;
      tr.replaceWith(from, to, schema.text(match[1], [markType.create({ href: match[2] })]));
      return true;
    },
  },
  // Bold: **text** or __text__
  makeMarkRule(/\*\*([^\s*](?:[^*\n]*[^\s*])?)\*\*/, "bold"),
  makeMarkRule(/(?<![A-Za-z0-9])__([^\s_](?:[^_\n]*[^\s_])?)__(?![A-Za-z0-9])/, "bold"),
  // Strikethrough: ~~text~~
  makeMarkRule(/~~([^\s~](?:[^~\n]*[^\s~])?)~~/, "strike"),
  // Highlight: ==text==
  makeMarkRule(/==([^\s=](?:[^=\n]*[^\s=])?)==/, "highlight"),
  // Inline code: `code`
  makeMarkRule(/`([^`\n]+)`/, "code"),
  // Italic: *text* (not touching **) or _text_ (not inside snake_case)
  makeMarkRule(/(?<!\*)\*([^\s*](?:[^*\n]*[^\s*])?)\*(?!\*)/, "italic"),
  makeMarkRule(/(?<![A-Za-z0-9_])_([^\s_](?:[^_\n]*[^\s_])?)_(?![A-Za-z0-9_])/, "italic"),
];

/**
 * Reliable Notion-style Markdown auto-formatting that works identically across
 * desktop keyboards AND Android soft keyboards (Gboard/IME composition commits).
 */
export const LiveMarkdown = Extension.create({
  name: "plicoLiveMarkdown",

  addProseMirrorPlugins() {
    return [
      new Plugin({
        key: LIVE_MD_KEY,
        appendTransaction(transactions, _oldState, newState) {
          if (!transactions.some((t) => t.docChanged && !t.getMeta(LIVE_MD_META))) return null;
          const { schema, doc, selection } = newState;
          if (!selection.empty) return null;
          const $from = selection.$from;
          const parent = $from.parent;
          if (!parent.isTextblock || parent.type.name === "codeBlock") return null;

          const blockStart = $from.before();
          const contentStart = $from.start();

          // Fast path: skip regex scans if the active text doesn't even contain markdown trigger chars.
          const textBefore = parent.textBetween(0, $from.parentOffset, "\n", "\ufffc");
          const hasBlockTrigger = parent.type.name === "paragraph" && /^[\s#\-*+>\d\[`~_!]/.test(parent.textContent);
          const hasInlineTrigger = /[*_~`=\)]/.test(textBefore);
          if (!hasBlockTrigger && !hasInlineTrigger) return null;

          // 1) Block-level prefixes (paragraphs only; works with IME composition commits)
          if (parent.type.name === "paragraph") {
            const text = parent.textContent;

            // Horizontal rule: --- / *** / ___
            if (/^(?:---|\*\*\*|___)$/.test(text) && schema.nodes.horizontalRule) {
              const tr = newState.tr.setMeta(LIVE_MD_META, true);
              const hr = schema.nodes.horizontalRule.create();
              const emptyPara = schema.nodes.paragraph.create();
              tr.replaceWith(blockStart, blockStart + parent.nodeSize, [hr, emptyPara]);
              tr.setSelection(TextSelection.near(tr.doc.resolve(blockStart + hr.nodeSize + 1)));
              return tr;
            }

            // Code block: ``` or ```lang
            const codeFence = /^```([A-Za-z0-9_-]*)$/.exec(text);
            if (codeFence && schema.nodes.codeBlock) {
              const tr = newState.tr.setMeta(LIVE_MD_META, true);
              const node = schema.nodes.codeBlock.create(codeFence[1] ? { language: codeFence[1] } : null);
              tr.replaceWith(blockStart, blockStart + parent.nodeSize, node);
              tr.setSelection(TextSelection.near(tr.doc.resolve(blockStart + 1)));
              return tr;
            }

            // Heading: # , ## , ### , ... (level 1-3 in Plico styling, 4-6 map cleanly to H3)
            const headingMatch = /^(#{1,6})\s/.exec(text);
            if (headingMatch && schema.nodes.heading) {
              const level = Math.min(headingMatch[1].length, 3);
              const prefixLen = headingMatch[0].length;
              const tr = newState.tr.setMeta(LIVE_MD_META, true);
              tr.delete(contentStart, contentStart + prefixLen);
              tr.setBlockType(contentStart, contentStart, schema.nodes.heading, { level });
              return tr;
            }

            // Checklist: - [ ] , * [ ] , [ ] , - [x] , [x]
            const taskMatch = /^(?:[-*+]\s+)?\[([ xX])\]\s/.exec(text);
            if (taskMatch && schema.nodes.taskList && schema.nodes.taskItem) {
              const checked = taskMatch[1].toLowerCase() === "x";
              const prefixLen = taskMatch[0].length;
              const tr = newState.tr.setMeta(LIVE_MD_META, true);
              const remaining = parent.content.cut(prefixLen);
              const taskItem = schema.nodes.taskItem.create(
                { checked },
                schema.nodes.paragraph.create(null, remaining),
              );
              const taskList = schema.nodes.taskList.create(null, taskItem);
              tr.replaceWith(blockStart, blockStart + parent.nodeSize, taskList);
              tr.setSelection(TextSelection.near(tr.doc.resolve(blockStart + 2)));
              return tr;
            }

            // Bulleted list: - , * , +
            const bulletMatch = /^[-*+]\s/.exec(text);
            if (bulletMatch && schema.nodes.bulletList && schema.nodes.listItem) {
              return wrapList(newState, blockStart, parent, bulletMatch[0].length, schema.nodes.bulletList, schema.nodes.listItem);
            }

            // Ordered list: 1.
            const orderedMatch = /^\d+\.\s/.exec(text);
            if (orderedMatch && schema.nodes.orderedList && schema.nodes.listItem) {
              return wrapList(newState, blockStart, parent, orderedMatch[0].length, schema.nodes.orderedList, schema.nodes.listItem);
            }

            // Callout: > ! or !>
            const calloutMatch = /^(?:>\s*!|!>)\s/.exec(text);
            if (calloutMatch && schema.nodes.callout) {
              const prefixLen = calloutMatch[0].length;
              const tr = newState.tr.setMeta(LIVE_MD_META, true);
              const remaining = parent.content.cut(prefixLen);
              const para = schema.nodes.paragraph.create(null, remaining);
              const callout = schema.nodes.callout.create({ kind: "info" }, para);
              tr.replaceWith(blockStart, blockStart + parent.nodeSize, callout);
              tr.setSelection(TextSelection.near(tr.doc.resolve(blockStart + 2)));
              return tr;
            }

            // Blockquote: >
            const quoteMatch = /^>\s/.exec(text);
            if (quoteMatch && schema.nodes.blockquote) {
              const prefixLen = quoteMatch[0].length;
              const tr = newState.tr.setMeta(LIVE_MD_META, true);
              const remaining = parent.content.cut(prefixLen);
              const quote = schema.nodes.blockquote.create(null, schema.nodes.paragraph.create(null, remaining));
              tr.replaceWith(blockStart, blockStart + parent.nodeSize, quote);
              tr.setSelection(TextSelection.near(tr.doc.resolve(blockStart + 2)));
              return tr;
            }
          }

          // 2) Inline Markdown rules inside the active paragraph (skip code marks)
          const beforeCursor = parent.textBetween(0, $from.parentOffset, "\n", "\ufffc");
          if (beforeCursor.length < 3) return null;

          // Map text offset inside current paragraph to absolute doc position
          for (const rule of inlineRules) {
            const m = rule.regex.exec(beforeCursor);
            if (!m || m.index === undefined) continue;
            const matchStart = contentStart + m.index;
            const matchEnd = matchStart + m[0].length;
            // Only convert once the cursor is at or past the closing delimiter
            if ($from.pos < matchEnd) continue;
            // Do not convert inside an existing code mark
            if (doc.rangeHasMark(matchStart, matchEnd, schema.marks.code)) continue;
            const tr = newState.tr.setMeta(LIVE_MD_META, true);
            if (rule.apply(tr, matchStart, matchEnd, m, schema)) {
              const delta = m[0].length - m[1].length;
              const afterPos = Math.max(matchStart + m[1].length, $from.pos - delta);
              // IMPORTANT: setSelection resets storedMarks to null (inheriting previous mark).
              // Call setSelection FIRST, then explicitly clear storedMarks so typing continues plain!
              tr.setSelection(TextSelection.near(tr.doc.resolve(Math.min(afterPos, tr.doc.content.size))));
              tr.setStoredMarks([]);
              return tr;
            }
          }

          return null;
        },
      }),
    ];
  },
});

function wrapList(
  state: import("@tiptap/pm/state").EditorState,
  blockStart: number,
  parent: import("@tiptap/pm/model").Node,
  prefixLen: number,
  listType: NodeType,
  itemType: NodeType,
) {
  const tr = state.tr.setMeta(LIVE_MD_META, true);
  const remaining = parent.content.cut(prefixLen);
  const item = itemType.create(null, state.schema.nodes.paragraph.create(null, remaining));
  const list = listType.create(null, item);
  tr.replaceWith(blockStart, blockStart + parent.nodeSize, list);
  tr.setSelection(TextSelection.near(tr.doc.resolve(blockStart + 2)));
  return tr;
}
