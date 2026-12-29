import type { Editor } from "@tiptap/react";
import { TextSelection } from "@tiptap/pm/state";
import type { Node as PMNode } from "@tiptap/pm/model";

/**
 * Parses tab-separated clipboard text (Excel / Google Sheets / Notion TSV) into
 * rectangular rows. Returns null when text does not look like a spreadsheet table.
 */
export function parseTsvTable(text: string): string[][] | null {
  if (!text || !text.includes("\t")) return null;
  const rawLines = text.replace(/\r\n/g, "\n").split("\n");
  while (rawLines.length && rawLines[rawLines.length - 1] === "") rawLines.pop();
  if (rawLines.length < 2 || rawLines.length > 60) return null;
  const rows = rawLines.map((line) => line.split("\t").map((cell) => cell.trim()));
  const colCount = Math.max(...rows.map((r) => r.length));
  if (colCount < 2 || colCount > 15) return null;
  // At least half the lines must contain a tab so stray code snippets don't become tables.
  const tabLines = rawLines.filter((l) => l.includes("\t")).length;
  if (tabLines < Math.ceil(rawLines.length / 2)) return null;
  return rows.map((r) => {
    const padded = [...r];
    while (padded.length < colCount) padded.push("");
    return padded;
  });
}

export function buildTableJSON(rows: string[][]) {
  return {
    type: "table",
    content: rows.map((row, rowIndex) => ({
      type: "tableRow",
      content: row.map((cell) => ({
        type: rowIndex === 0 ? "tableHeader" : "tableCell",
        content: [
          {
            type: "paragraph",
            content: cell ? [{ type: "text", text: cell }] : [],
          },
        ],
      })),
    })),
  };
}

type TableContext = {
  tablePos: number;
  tableNode: PMNode;
  rowIdx: number;
  colIdx: number;
  rowCount: number;
  colCount: number;
};

function getTableContext(editor: Editor): TableContext | null {
  const { $from } = editor.state.selection;
  let tableDepth = -1;
  let rowDepth = -1;
  let cellDepth = -1;
  for (let d = $from.depth; d > 0; d--) {
    const name = $from.node(d).type.name;
    if (name === "tableCell" || name === "tableHeader") cellDepth = d;
    else if (name === "tableRow") rowDepth = d;
    else if (name === "table") {
      tableDepth = d;
      break;
    }
  }
  if (tableDepth < 0 || rowDepth < 0 || cellDepth < 0) return null;
  const tableNode = $from.node(tableDepth);
  const rowCount = tableNode.childCount;
  const rowIdx = $from.index(tableDepth);
  const colIdx = $from.index(rowDepth);
  const colCount = tableNode.firstChild?.childCount ?? 0;
  // Guard against merged cells (colspan/rowspan != 1) to avoid corrupting table geometry.
  for (let r = 0; r < rowCount; r++) {
    const row = tableNode.child(r);
    if (row.childCount !== colCount) return null;
    for (let c = 0; c < row.childCount; c++) {
      const cell = row.child(c);
      if ((cell.attrs.colspan ?? 1) !== 1 || (cell.attrs.rowspan ?? 1) !== 1) return null;
    }
  }
  return {
    tablePos: $from.before(tableDepth),
    tableNode,
    rowIdx,
    colIdx,
    rowCount,
    colCount,
  };
}

function posInsideCell(tablePos: number, tableNode: PMNode, targetRow: number, targetCol: number): number {
  let pos = tablePos + 1;
  for (let r = 0; r < tableNode.childCount; r++) {
    const row = tableNode.child(r);
    if (r === targetRow) {
      let cellPos = pos + 1;
      for (let c = 0; c < row.childCount; c++) {
        if (c === targetCol) return cellPos + 2;
        cellPos += row.child(c).nodeSize;
      }
      return pos + 3;
    }
    pos += row.nodeSize;
  }
  return tablePos + 3;
}

export function reorderTableRow(editor: Editor, fromIdx: number, toIdx: number): boolean {
  const ctx = getTableContext(editor);
  if (!ctx || fromIdx === toIdx || fromIdx < 0 || toIdx < 0 || fromIdx >= ctx.rowCount || toIdx >= ctx.rowCount) {
    return false;
  }
  const { schema } = editor.state;
  const rows: PMNode[] = [];
  for (let r = 0; r < ctx.rowCount; r++) rows.push(ctx.tableNode.child(r));
  const [moved] = rows.splice(fromIdx, 1);
  rows.splice(toIdx, 0, moved);

  // Preserve whether row 0 was a header row so header styling stays pinned to the top.
  const firstWasHeader = ctx.tableNode.child(0).firstChild?.type.name === "tableHeader";
  const normalizedRows = rows.map((row, rIdx) => {
    const wantHeader = firstWasHeader && rIdx === 0;
    const targetType = wantHeader ? schema.nodes.tableHeader : schema.nodes.tableCell;
    if (!targetType) return row;
    const cells: PMNode[] = [];
    for (let c = 0; c < row.childCount; c++) {
      const cell = row.child(c);
      cells.push(cell.type === targetType ? cell : targetType.create(cell.attrs, cell.content, cell.marks));
    }
    return row.type.create(row.attrs, cells, row.marks);
  });

  const nextTable = ctx.tableNode.type.create(ctx.tableNode.attrs, normalizedRows, ctx.tableNode.marks);
  const tr = editor.state.tr.replaceWith(ctx.tablePos, ctx.tablePos + ctx.tableNode.nodeSize, nextTable);
  const cursor = posInsideCell(ctx.tablePos, nextTable, toIdx, ctx.colIdx);
  tr.setSelection(TextSelection.near(tr.doc.resolve(Math.min(cursor, tr.doc.content.size))));
  editor.view.dispatch(tr);
  editor.commands.focus();
  return true;
}

export function reorderTableCol(editor: Editor, fromIdx: number, toIdx: number): boolean {
  const ctx = getTableContext(editor);
  if (!ctx || fromIdx === toIdx || fromIdx < 0 || toIdx < 0 || fromIdx >= ctx.colCount || toIdx >= ctx.colCount) {
    return false;
  }
  const normalizedRows: PMNode[] = [];
  for (let r = 0; r < ctx.rowCount; r++) {
    const row = ctx.tableNode.child(r);
    const cells: PMNode[] = [];
    for (let c = 0; c < row.childCount; c++) cells.push(row.child(c));
    const [moved] = cells.splice(fromIdx, 1);
    cells.splice(toIdx, 0, moved);
    normalizedRows.push(row.type.create(row.attrs, cells, row.marks));
  }
  const nextTable = ctx.tableNode.type.create(ctx.tableNode.attrs, normalizedRows, ctx.tableNode.marks);
  const tr = editor.state.tr.replaceWith(ctx.tablePos, ctx.tablePos + ctx.tableNode.nodeSize, nextTable);
  const cursor = posInsideCell(ctx.tablePos, nextTable, ctx.rowIdx, toIdx);
  tr.setSelection(TextSelection.near(tr.doc.resolve(Math.min(cursor, tr.doc.content.size))));
  editor.view.dispatch(tr);
  editor.commands.focus();
  return true;
}

export function moveTableRow(editor: Editor, direction: -1 | 1): boolean {
  const ctx = getTableContext(editor);
  if (!ctx) return false;
  return reorderTableRow(editor, ctx.rowIdx, ctx.rowIdx + direction);
}

export function moveTableCol(editor: Editor, direction: -1 | 1): boolean {
  const ctx = getTableContext(editor);
  if (!ctx) return false;
  return reorderTableCol(editor, ctx.colIdx, ctx.colIdx + direction);
}
