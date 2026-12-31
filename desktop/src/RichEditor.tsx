import {createPortal} from "react-dom";
import {useCallback, useEffect, useRef, useState} from "react";
import {Editor, EditorContent, NodeViewWrapper, ReactNodeViewRenderer, useEditor, type NodeViewProps} from "@tiptap/react";
import {TextSelection} from "@tiptap/pm/state";
import {Callout,calloutKinds} from "./Callout";
import {Embed, type LinkPreviewData} from "./Embed";
import {PlicoHighlight, TextColor, HIGHLIGHT_SWATCHES, TEXT_SWATCHES} from "./colorMarks";
import {buildTableJSON, moveTableCol, moveTableRow, parseTsvTable} from "./tableUtils";
import {ContextMenu, pasteFromClipboard, type ContextAction} from "./ContextMenu";
import {LiveMarkdown, normalizeIncomingMarkdown, shouldPreferMarkdownPaste} from "./liveMarkdown";
import {SmartLink, detectLinkSite, isSingleHttpUrl, linkSiteLabel, parseRawUrlLines, prettyLinkLabel, shortHost} from "./smartLinks";
import StarterKit from "@tiptap/starter-kit";
import {Markdown} from "@tiptap/markdown";
import TaskList from "@tiptap/extension-task-list";
import TaskItem from "@tiptap/extension-task-item";
import Image from "@tiptap/extension-image";
import {TableKit} from "@tiptap/extension-table";
import Placeholder from "@tiptap/extension-placeholder";
import {Details, DetailsContent, DetailsSummary} from "@tiptap/extension-details";
import {
  TextT, TextHOne, TextHTwo, TextHThree, ListBullets, ListNumbers, ListChecks,
  CodeBlock, Quotes, Table as TableIcon, TextB, TextItalic, TextStrikethrough,
  Code, LinkSimple, Image as ImageIcon, Paperclip, Plus, Minus, CaretRight,
  TextAlignLeft, X, Info, DotsThree, Highlighter, TextUnderline, DotsSixVertical, Copy, Scissors, ClipboardText, ArrowUp, ArrowDown, Trash, ArrowCounterClockwise, ArrowClockwise, ArrowSquareOut, Rows, Columns, SelectionAll, PencilSimple, LinkBreak, Check, type Icon,
} from "@phosphor-icons/react";
import DOMPurify from "dompurify";
import "./editor.css";

export type EditorServices = {
  attach: (name: string, data: string) => Promise<string>;
  attachment: (name: string) => Promise<string>;
  openLink: (href: string, label?: string) => void | Promise<void>;
  fetchPreview?: (url: string) => Promise<LinkPreviewData>;
  requestFile?: () => void;
  requestClipboardImage?: () => void;
  report: (error: unknown) => void;
};

export type EditorAction =
  | "blocks" | "heading" | "bold" | "italic" | "strike" | "code" | "quote" | "bullet" | "task"
  | "link" | "callout" | "embed" | "undo" | "redo" | "attachment"
  | "block-move-up" | "block-move-down" | "block-duplicate"
  | "highlight-yellow" | "highlight-blue" | "highlight-green" | "highlight-rose" | "highlight-violet" | "highlight-clear"
  | "text-default" | "text-blue" | "text-green" | "text-amber" | "text-rose" | "text-violet"
  | "table-row" | "table-column" | "table-row-before" | "table-column-before"
  | "table-header" | "table-move-row-up" | "table-move-row-down" | "table-move-col-left" | "table-move-col-right"
  | "table-delete-row" | "table-delete-column" | "table-delete";
export type ActiveMarks = { bold?: boolean; italic?: boolean; strike?: boolean; code?: boolean; heading?: boolean; bullet?: boolean; task?: boolean; quote?: boolean };
export type RichEditorApi = {
  insertAttachment: (name: string, mime: string, label: string) => void;
  command: (action: EditorAction) => void;
  getSelectionText: () => string;
  flush: () => void;
};

type Props = {
  value: string;
  onChange: (markdown: string) => void;
  services: EditorServices;
  onReformat?: () => void;
  autoFocus?: boolean;
  onReady?: (api: RichEditorApi) => void;
  onFocusChange?: (focused: boolean) => void;
  onTableChange?: (active:boolean)=>void;
  onMarksChange?: (marks: ActiveMarks) => void;
  onSelectionActiveChange?: (hasSelection: boolean) => void;
  onActiveLinkChange?: (info: { href: string; label: string; site: string } | null) => void;
};

type Range = {from: number; to: number};
type Position = {left: number; top: number};
type SlashState = Position & {range: Range; query: string};
type SelectionState = Position & {from: number; to: number};
type BlockCommand = {label: string; description: string; icon: Icon; keywords?: string; run: (editor: Editor) => void};

const blockCommands: BlockCommand[] = [
  {label:"Text",description:"A plain paragraph",icon:TextT,keywords:"paragraph",run:e=>e.chain().focus().setParagraph().run()},
  {label:"Heading 1",description:"A large section heading",icon:TextHOne,keywords:"h1 title",run:e=>e.chain().focus().toggleHeading({level:1}).run()},
  {label:"Heading 2",description:"A section heading",icon:TextHTwo,keywords:"h2",run:e=>e.chain().focus().toggleHeading({level:2}).run()},
  {label:"Heading 3",description:"A smaller heading",icon:TextHThree,keywords:"h3",run:e=>e.chain().focus().toggleHeading({level:3}).run()},
  {label:"Bulleted list",description:"A list with bullet points",icon:ListBullets,keywords:"unordered",run:e=>e.chain().focus().toggleBulletList().run()},
  {label:"Numbered list",description:"An ordered list",icon:ListNumbers,keywords:"ordered",run:e=>e.chain().focus().toggleOrderedList().run()},
  {label:"To-do list",description:"Check items off as you go",icon:ListChecks,keywords:"todo task checklist checkbox toggle",run:e=>e.chain().focus().toggleTaskList().run()},
  {label:"Toggle",description:"A collapsible section",icon:CaretRight,keywords:"details disclosure",run:e=>e.chain().focus().setDetails().run()},
  {label:"Callout",description:"Highlight a thought or important detail",icon:Info,keywords:"notice info tip warning callout",run:e=>e.chain().focus().wrapIn("callout").run()},
  {label:"Embed",description:"Link card or YouTube preview with offline cache",icon:LinkSimple,keywords:"embed bookmark card preview youtube video url link",run:e=>e.chain().focus().insertContent({type:"embed",attrs:{url:""}}).run()},
  {label:"Quote",description:"Set a passage apart",icon:Quotes,keywords:"blockquote",run:e=>e.chain().focus().toggleBlockquote().run()},
  {label:"Code block",description:"A block of monospaced text",icon:CodeBlock,keywords:"monospace programming",run:e=>e.chain().focus().toggleCodeBlock().run()},
  {label:"Table",description:"A simple three-column table",icon:TableIcon,run:e=>e.chain().focus().insertTable({rows:3,cols:3,withHeaderRow:true}).run()},
  {label:"Divider",description:"Separate two sections",icon:Minus,keywords:"horizontal rule",run:e=>e.chain().focus().setHorizontalRule().run()},
];

function matchesMarkdown(text: string) {
  return /^(?:\s{0,3}(?:#{1,6}\s|[-+*]\s|\d+\.\s|>\s|```|~~~)|\|.*\|\s*$)/m.test(text)
    || /(?:^|\n):::(?:callout|details|info|information|tip|hint|warning|warn|caution|danger|alert|important|note)\b/i.test(text)
    || /<aside\b[^>]*>[\s\S]*?<\/aside>/i.test(text)
    || /\*\*[^*\n]+\*\*|__[^_\n]+__|\[[^\]\n]+\]\([^)\n]+\)|!\[[^\]\n]*\]\([^)\n]+\)|~~[^~\n]+~~/.test(text);
}

const WORD_CHAR_RE = /[\p{L}\p{N}_]/u;
const SPACE_CHAR_RE = /\s/u;

function findTextblockBoundary(doc: Editor["state"]["doc"], pos: number, dir: -1 | 1): number | null {
  const $pos = doc.resolve(pos);
  if ($pos.depth < 1) return null;
  const edge = Math.max(0, Math.min(dir === 1 ? $pos.end() + 1 : $pos.start() - 1, doc.content.size));
  const next = TextSelection.findFrom(doc.resolve(edge), dir, true);
  if (!next) return null;
  return dir === 1 ? next.$to.end() : next.$from.start();
}

function wordBoundaryPos(doc: Editor["state"]["doc"], pos: number, dir: -1 | 1): number {
  const $pos = doc.resolve(pos);
  if (!$pos.parent.isTextblock) {
    const next = TextSelection.findFrom($pos, dir, true);
    return next ? next.from : pos;
  }
  const blockStart = $pos.start();
  const offset = $pos.parentOffset;
  const text = $pos.parent.textBetween(0, $pos.parent.content.size, "\n", "\ufffc");
  if (dir === 1) {
    if (offset >= text.length) {
      const next = TextSelection.findFrom(doc.resolve(Math.min($pos.end() + 1, doc.content.size)), 1, true);
      return next ? next.from : pos;
    }
    let i = offset;
    while (i < text.length && SPACE_CHAR_RE.test(text[i])) i++;
    if (i < text.length) {
      const isWord = WORD_CHAR_RE.test(text[i]);
      while (i < text.length && !SPACE_CHAR_RE.test(text[i]) && WORD_CHAR_RE.test(text[i]) === isWord) i++;
    }
    return blockStart + i;
  }
  if (offset <= 0) {
    const prev = TextSelection.findFrom(doc.resolve(Math.max($pos.start() - 1, 0)), -1, true);
    return prev ? prev.to : pos;
  }
  let i = offset;
  while (i > 0 && SPACE_CHAR_RE.test(text[i - 1])) i--;
  if (i > 0) {
    const isWord = WORD_CHAR_RE.test(text[i - 1]);
    while (i > 0 && !SPACE_CHAR_RE.test(text[i - 1]) && WORD_CHAR_RE.test(text[i - 1]) === isWord) i--;
  }
  return blockStart + i;
}

function docEdgePos(doc: Editor["state"]["doc"], dir: -1 | 1): number {
  const edge = dir === -1 ? 0 : doc.content.size;
  const found = TextSelection.findFrom(doc.resolve(edge), dir === -1 ? 1 : -1, true);
  return found ? (dir === -1 ? found.from : found.to) : edge;
}

function mimeFor(name: string) {
  const extension = name.split(".").pop()?.toLowerCase();
  return extension === "jpg" || extension === "jpeg" ? "image/jpeg" :
    extension === "webp" ? "image/webp" : extension === "gif" ? "image/gif" :
    extension === "svg" ? "image/svg+xml" : "image/png";
}

function AttachmentImage({node, extension, selected}: NodeViewProps) {
  const raw = String(node.attrs.src ?? "");
  const [src,setSrc] = useState(raw.startsWith("attachment:") ? "" : raw);
  useEffect(()=>{
    let live = true;
    if(raw.startsWith("attachment:")){
      const name = raw.slice("attachment:".length);
      setSrc("");
      (extension.options as {readAttachment?:(name: string)=>Promise<string>}).readAttachment?.(name)
        .then(data=>{if(live)setSrc(`data:${mimeFor(name)};base64,${data}`);}).catch(()=>{});
    }else setSrc(raw);
    return ()=>{live=false;};
  },[raw,extension]);
  return <NodeViewWrapper className={"editor-image "+(selected?"image-selected":"")} contentEditable={false}>
    {src?<img src={src} alt={String(node.attrs.alt||"Image")} title={node.attrs.title||undefined}/>:<span className="image-placeholder"><ImageIcon size={20}/>Image attachment</span>}
  </NodeViewWrapper>;
}

function getHeaderBottom(): number {
  const topbar = document.querySelector(".topbar");
  if (!topbar) return 8;
  const bottom = topbar.getBoundingClientRect().bottom;
  return bottom > 0 ? bottom + 6 : 8;
}

function positionAt(editor: Editor, pos: number, above = false, estimatedWidth = 310, estimatedHeight = 44): Position {
  const box = editor.view.coordsAtPos(pos);
  const width = Math.min(estimatedWidth, window.innerWidth - 24);
  const topInset = getHeaderBottom();
  const bottomInset = document.documentElement.classList.contains("native-toolbar") ? 68 : 10;
  const availableHeight = Math.max(120, window.innerHeight - bottomInset - topInset - 4);
  const maxMenuHeight = Math.min(280, availableHeight);
  const spaceBelow = window.innerHeight - bottomInset - box.bottom;
  const spaceAbove = box.top - topInset;
  let top: number;
  if (above) {
    // Prefer above selection/link, flip below if too close to the topbar.
    top = spaceAbove >= estimatedHeight + 8
      ? box.top - estimatedHeight - 8
      : Math.min(box.bottom + 8, window.innerHeight - bottomInset - estimatedHeight);
  } else {
    const preferAbove = spaceBelow < 160 && spaceAbove > 110;
    top = preferAbove
      ? Math.max(topInset, box.top - Math.min(maxMenuHeight, Math.max(0, spaceAbove - 4)))
      : Math.max(topInset, Math.min(box.bottom + 8, window.innerHeight - bottomInset - maxMenuHeight));
  }
  return {
    left: Math.min(Math.max(12, box.left), window.innerWidth - width - 12),
    top: Math.max(topInset, Math.min(top, window.innerHeight - bottomInset - estimatedHeight)),
  };
}

/**
 * The editor is shared by the desktop WebView and the Android document surface.
 * Markdown remains the persistence format; edits happen against a rich document.
 */
export function RichEditor({value,onChange,services,onReformat,onReady,onFocusChange,onTableChange,onMarksChange,onSelectionActiveChange,onActiveLinkChange,autoFocus}:Props) {
  const latest = useRef({onChange,services,onReformat,onReady,onFocusChange,onTableChange,onMarksChange,onSelectionActiveChange,onActiveLinkChange});
  latest.current = {onChange,services,onReformat,onReady,onFocusChange,onTableChange,onMarksChange,onSelectionActiveChange,onActiveLinkChange};
  const initialContent = normalizeIncomingMarkdown(value);
  const lastEmitted = useRef(value);
  const lastMarksJson = useRef("");
  const lastHasSelection = useRef(false);
  const lastActiveLinkJson = useRef("");
  const bubbleTimer = useRef<number | null>(null);
  const editorRef = useRef<Editor|null>(null);
  const [slash,setSlash] = useState<SlashState|null>(null);
  const slashRef = useRef<SlashState|null>(null);
  const [selection,setSelection] = useState<SelectionState|null>(null);
  const [selectionLink,setSelectionLink] = useState<{href:string;label:string;from:number;to:number}|null>(null);
  const [activeIndex,setActiveIndex] = useState(0);
  const indexRef = useRef(0);
  const dismissed = useRef<Range|null>(null);
  const [link,setLink] = useState<{value:string;label:string;range:Range;position:Position;mode:"view"|"edit"}|null>(null);
  const [linkCopied,setLinkCopied] = useState(false);
  const [context,setContext]=useState<{x:number;y:number;actions:ContextAction[]}|null>(null);
  const [tableTools,setTableTools]=useState<Position|null>(null);
  const tableActive=useRef(false);
  const [gutter,setGutter]=useState<{from:number;top:number;left:number;dom:HTMLElement;isTask?:boolean;isCard?:boolean}|null>(null);
  const [dropLine,setDropLine]=useState<{top:number;left:number;width:number}|null>(null);
  const [colorMenu,setColorMenu]=useState<"highlight"|"text"|null>(null);
  const gutterTimer = useRef<number | null>(null);
  const cancelGutterHide = () => {
    if (gutterTimer.current !== null) {
      window.clearTimeout(gutterTimer.current);
      gutterTimer.current = null;
    }
  };
  const scheduleGutterHide = () => {
    cancelGutterHide();
    gutterTimer.current = window.setTimeout(() => setGutter(null), 320);
  };
  const fileInput = useRef<HTMLInputElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);

  const findCommands = useCallback((query:string) => {
    const files:BlockCommand[] = [{
      label:"Image or file",description:"Insert a local attachment",icon:Paperclip,keywords:"photo upload image attachment",
      run:()=>latest.current.services.requestFile?latest.current.services.requestFile():fileInput.current?.click(),
    }];
    if(latest.current.services.requestClipboardImage) files.push({
      label:"Paste image",description:"Insert an image from the clipboard",icon:ImageIcon,keywords:"paste clipboard",
      run:()=>latest.current.services.requestClipboardImage?.(),
    });
    const commands:BlockCommand[] = [...blockCommands,{
      label:"Link",description:"Insert a link with optional display text",icon:LinkSimple,keywords:"link url href web anchor",
      run:e=>{
        const range={from:e.state.selection.from,to:e.state.selection.to};
        setLinkCopied(false);
        setLink({value:"",label:e.state.doc.textBetween(range.from,range.to),range,position:positionAt(e,range.from,true),mode:"edit"});
      },
    },...files];
    if(latest.current.onReformat)commands.push({
      label:"Reformat",description:"Review a suggested text revision",icon:TextAlignLeft,keywords:"ai clean organize organise",
      run:()=>latest.current.onReformat?.(),
    });
    const term = query.toLowerCase().trim();
    return commands.filter(command=>`${command.label} ${command.keywords??""}`.toLowerCase().includes(term));
  },[]);

  const hideSlash = () => {
    setSlash(null);
    slashRef.current = null;
  };

  const refreshTable=(editor:Editor)=>{
    const active=editor.isFocused&&editor.isActive("table");
    if(active!==tableActive.current){tableActive.current=active;latest.current.onTableChange?.(active);}
    if(!active||latest.current.onTableChange){setTableTools(null);return;}
    const dom=editor.view.domAtPos(editor.state.selection.from).node;
    const element=dom instanceof HTMLElement?dom:dom.parentElement;
    const cell=element?.closest("td,th");
    const table=element?.closest("table");
    if(!table){setTableTools(null);return;}
    const topInset=getHeaderBottom();
    const anchor=(cell??table).getBoundingClientRect();
    if(anchor.bottom<topInset||anchor.top>window.innerHeight){setTableTools(null);return;}
    const barWidth=Math.min(272,window.innerWidth-24);
    const barHeight=40;
    const preferTop=anchor.top-barHeight-6;
    const top=preferTop>=topInset?preferTop:Math.min(table.getBoundingClientRect().bottom+8,window.innerHeight-barHeight-10);
    const next={
      left:Math.max(12,Math.min(anchor.left,window.innerWidth-barWidth-12)),
      top:Math.max(topInset,top),
    };
    setTableTools(previous=>previous?.left===next.left&&previous.top===next.top?previous:next);
  };
  const findLinkInSelection=(editor:Editor)=>{
    const {from,to,empty}=editor.state.selection;
    const linkType=editor.state.schema.marks.link;
    if(!linkType)return null;
    if(empty){
      const href=String(editor.getAttributes("link").href??"");
      if(!href)return null;
      return {href,label:prettyLinkLabel(href),from,to};
    }
    let found:{href:string;label:string;from:number;to:number}|null=null;
    editor.state.doc.nodesBetween(from,to,(node,pos)=>{
      if(found||!node.isText)return;
      const mark=node.marks.find(m=>m.type===linkType);
      if(mark&&mark.attrs.href){
        found={href:String(mark.attrs.href),label:node.text??prettyLinkLabel(String(mark.attrs.href)),from:pos,to:pos+node.nodeSize};
      }
    });
    return found;
  };
  const refreshMenus = (editor:Editor) => {
    const activeLink=editor.isFocused?findLinkInSelection(editor):null;
    const nextLinkInfo=activeLink?{href:activeLink.href,label:activeLink.label,site:detectLinkSite(activeLink.href)}:null;
    const nextLinkJson=nextLinkInfo?JSON.stringify(nextLinkInfo):"";
    if(nextLinkJson!==lastActiveLinkJson.current){
      lastActiveLinkJson.current=nextLinkJson;
      latest.current.onActiveLinkChange?.(nextLinkInfo);
    }
    setSelectionLink(activeLink);
    if (latest.current.onMarksChange) {
      const marks: ActiveMarks = {
        bold: editor.isActive("bold"),
        italic: editor.isActive("italic"),
        strike: editor.isActive("strike"),
        code: editor.isActive("code"),
        heading: editor.isActive("heading"),
        bullet: editor.isActive("bulletList"),
        task: editor.isActive("taskList"),
        quote: editor.isActive("blockquote"),
      };
      const serialized = JSON.stringify(marks);
      if (serialized !== lastMarksJson.current) {
        lastMarksJson.current = serialized;
        latest.current.onMarksChange(marks);
      }
    }
    refreshTable(editor);
    const {selection:current, doc} = editor.state;
    // On Android (native-toolbar), keep the compact drag handle anchored to the active block/taskItem inside the left margin.
    if (document.documentElement.classList.contains("native-toolbar") && editor.isFocused) {
      const domNode = editor.view.domAtPos(current.from).node;
      const el = domNode instanceof HTMLElement ? domNode : domNode.parentElement;
      const blk = el ? blockAt(el, editor) : null;
      if (blk) {
        const rect = blk.element.getBoundingClientRect();
        const isCard = blk.element.classList.contains("embed-card") || blk.element.classList.contains("callout") || !!blk.element.querySelector(":scope > .embed-card, :scope > .callout");
        setGutter(prev => prev?.from === blk.from && prev.top === rect.top && prev.left === rect.left && prev.isCard === isCard ? prev : { from: blk.from, top: rect.top, left: rect.left, dom: blk.element, isTask: blk.isTask, isCard });
      }
    }
    const nativeToolbar = document.documentElement.classList.contains("native-toolbar");
    const hasSelection = !current.empty && editor.isFocused;
    document.body.classList.toggle("has-native-selection", nativeToolbar && hasSelection);
    if (hasSelection !== lastHasSelection.current) {
      lastHasSelection.current = hasSelection;
      latest.current.onSelectionActiveChange?.(hasSelection);
    }
    if (!current.empty) {
      hideSlash();
      // On Android, dismiss the link popover if the user drags selection handles so nothing overlaps.
      if (nativeToolbar) {
        setLink(null);
      }
      // On Android, the native pill bar handles formatting without colliding with Android's Copy/Paste menu.
      if (nativeToolbar || !editor.isFocused || editor.isActive("codeBlock")) {
        setSelection(null);
        setColorMenu(null);
      } else {
        if (bubbleTimer.current !== null) window.clearTimeout(bubbleTimer.current);
        bubbleTimer.current = window.setTimeout(() => {
          if (!editor.isDestroyed && !editor.state.selection.empty && editor.isFocused) {
            const hasLink = !!findLinkInSelection(editor);
            setSelection({...positionAt(editor,editor.state.selection.from,true,292,hasLink?80:42),from:editor.state.selection.from,to:editor.state.selection.to});
          }
        }, 45);
      }
      return;
    }
    if (bubbleTimer.current !== null) {
      window.clearTimeout(bubbleTimer.current);
      bubbleTimer.current = null;
    }
    setSelection(null);
    setColorMenu(null);
    if (!editor.isFocused || editor.isActive("codeBlock")) { hideSlash(); return; }
    const $from = current.$from;
    const preceding = $from.parent.textBetween(0,$from.parentOffset,"\n","\ufffc");
    const match = /(?:^|\s)\/([\w -]*)$/.exec(preceding);
    if(!match){dismissed.current=null;hideSlash();return;}
    const from=current.from-match[1].length-1;
    const range={from,to:current.to};
    if(dismissed.current?.from===range.from&&dismissed.current.to===range.to)return;
    const next={...positionAt(editor,current.from),range,query:match[1]};
    if(doc.resolve(from).parent!==$from.parent)return;
    if(slashRef.current?.query!==next.query){indexRef.current=0;setActiveIndex(0);}
    setLink(null);
    setColorMenu(null);
    slashRef.current=next;setSlash(next);
  };

  const execute = (editor:Editor,command:BlockCommand) => {
    const state=slashRef.current;
    if(state)editor.chain().focus().deleteRange(state.range).run();
    hideSlash();
    command.run(editor);
  };

  const insertAttachment = (editor:Editor,name:string,mime:string,label:string) => {
    if(editor.isDestroyed)return;
    if(mime.startsWith("image/"))editor.chain().focus().setImage({src:`attachment:${name}`,alt:label}).run();
    else editor.chain().focus().insertContent({type:"text",text:label||name,marks:[{type:"link",attrs:{href:`attachment:${name}`}}]}).run();
  };
  const insertFiles = async (files:File[]) => {
    for(const file of files){
      try {
        const data=await new Promise<string>((resolve,reject)=>{
          const reader=new FileReader();
          reader.onload=()=>resolve(String(reader.result).split(",")[1]);
          reader.onerror=()=>reject(reader.error);
          reader.readAsDataURL(file);
        });
        const name=await latest.current.services.attach(file.name||"image.png",data);
        if(editorRef.current)insertAttachment(editorRef.current,name,file.type,file.name||"Image");
      }catch(error){latest.current.services.report(error);}
    }
  };

  const addBlockTo = (editor: Editor) => {
    dismissed.current=null;
    const last=editor.state.doc.lastChild;
    if(last?.type.name==="paragraph"&&last.content.size===0){
      editor.chain().focus("end").insertContent("/").run();
    }else{
      editor.chain().insertContentAt(editor.state.doc.content.size,{type:"paragraph",content:[{type:"text",text:"/"}]},{updateSelection:true}).focus("end").run();
    }
  };
  const emitTimer = useRef<number | null>(null);
  const pendingEmit = useRef(false);
  const flushChange = useCallback(() => {
    if (emitTimer.current !== null) {
      window.clearTimeout(emitTimer.current);
      emitTimer.current = null;
    }
    const current = editorRef.current;
    if (!pendingEmit.current || !current || current.isDestroyed) return;
    pendingEmit.current = false;
    const markdown = current.getMarkdown();
    if (markdown !== lastEmitted.current) {
      lastEmitted.current = markdown;
      latest.current.onChange(markdown);
    }
  }, []);
  const scheduleChange = useCallback(() => {
    pendingEmit.current = true;
    if (emitTimer.current !== null) window.clearTimeout(emitTimer.current);
    // Coalesce rapid keystrokes so Markdown serialization & host bridge sync never block 120Hz typing.
    emitTimer.current = window.setTimeout(flushChange, 160);
  }, [flushChange]);
  const performAction = (editor:Editor, action:EditorAction) => {
    const chain = () => (editor.view.hasFocus() ? editor.chain() : editor.chain().focus());
    switch(action){
      case "blocks": if (!editor.view.hasFocus()) editor.view.focus(); addBlockTo(editor); break;
      case "heading":
        if (editor.isActive("heading", { level: 1 })) chain().setHeading({ level: 2 }).run();
        else if (editor.isActive("heading", { level: 2 })) chain().setHeading({ level: 3 }).run();
        else if (editor.isActive("heading", { level: 3 })) chain().setParagraph().run();
        else chain().setHeading({ level: 2 }).run();
        break;
      case "bold": chain().toggleBold().run(); break;
      case "italic": chain().toggleItalic().run(); break;
      case "strike": chain().toggleStrike().run(); break;
      case "code": chain().toggleCode().run(); break;
      case "quote": chain().toggleBlockquote().run(); break;
      case "bullet": chain().toggleBulletList().run(); break;
      case "task": chain().toggleTaskList().run(); break;
      case "link": {
        const range={from:editor.state.selection.from,to:editor.state.selection.to};
        setLinkCopied(false);
        setLink({value:String(editor.getAttributes("link").href??""),label:editor.state.doc.textBetween(range.from,range.to),range,position:positionAt(editor,range.from,true),mode:"edit"});
        return;
      }
      case "callout": chain().wrapIn("callout").run(); break;
      case "embed": chain().insertContent({type:"embed",attrs:{url:""}}).run(); break;
      case "block-move-up":
      case "block-move-down": {
        const $from=editor.state.selection.$from;
        if($from.depth<1)break;
        const idx=$from.index(0);
        const dir=action==="block-move-up"?-1:1;
        const doc=editor.state.doc;
        const other=doc.maybeChild(idx+dir);
        if(!other)break;
        const from=$from.before(1);
        const node=doc.child(idx);
        const tr=editor.state.tr.delete(from,from+node.nodeSize);
        const target=dir<0?from-other.nodeSize:from+other.nodeSize;
        tr.insert(Math.max(0,Math.min(target,tr.doc.content.size)),node);
        editor.view.dispatch(tr);
        break;
      }
      case "block-duplicate": {
        const $from=editor.state.selection.$from;
        if($from.depth>=1){
          const from=$from.before(1);
          const node=$from.node(1);
          chain().insertContentAt(from+node.nodeSize,node.toJSON()).run();
        }
        break;
      }
      case "highlight-yellow": chain().toggleHighlight({color:"#f1d98b"}).run(); break;
      case "highlight-blue": chain().toggleHighlight({color:"#b9d4ff"}).run(); break;
      case "highlight-green": chain().toggleHighlight({color:"#b7ebd4"}).run(); break;
      case "highlight-rose": chain().toggleHighlight({color:"#f8c6cf"}).run(); break;
      case "highlight-violet": chain().toggleHighlight({color:"#d7c4f7"}).run(); break;
      case "highlight-clear": chain().unsetHighlight().run(); break;
      case "text-default": chain().unsetTextColor().run(); break;
      case "text-blue": chain().setTextColor("blue").run(); break;
      case "text-green": chain().setTextColor("green").run(); break;
      case "text-amber": chain().setTextColor("amber").run(); break;
      case "text-rose": chain().setTextColor("rose").run(); break;
      case "text-violet": chain().setTextColor("violet").run(); break;
      case "undo": chain().undo().run(); break;
      case "redo": chain().redo().run(); break;
      case "attachment": if(latest.current.services.requestFile)latest.current.services.requestFile();else fileInput.current?.click(); break;
      case "table-row": chain().addRowAfter().run(); break;
      case "table-column": chain().addColumnAfter().run(); break;
      case "table-row-before": chain().addRowBefore().run(); break;
      case "table-column-before": chain().addColumnBefore().run(); break;
      case "table-header": chain().toggleHeaderRow().run(); break;
      case "table-move-row-up": moveTableRow(editor,-1); break;
      case "table-move-row-down": moveTableRow(editor,1); break;
      case "table-move-col-left": moveTableCol(editor,-1); break;
      case "table-move-col-right": moveTableCol(editor,1); break;
      case "table-delete-row": chain().deleteRow().run(); break;
      case "table-delete-column": chain().deleteColumn().run(); break;
      case "table-delete": chain().deleteTable().run(); break;
    }
    refreshMenus(editor);
    flushChange();
  };

  const editor = useEditor({
    extensions:[
      StarterKit.configure({link:false}),
      SmartLink,
      Markdown.configure({markedOptions:{gfm:true}}),
      TaskList, TaskItem.configure({nested:true}), Callout, PlicoHighlight.configure({multicolor:true}), TextColor,
      Embed.configure({
        openLink:(href,label)=>latest.current.services.openLink(href,label),
        fetchPreview:url=>latest.current.services.fetchPreview?latest.current.services.fetchPreview(url):Promise.reject(new Error("offline")),
        readAttachment:(name:string)=>latest.current.services.attachment(name),
      }),
      Image.extend({addNodeView(){return ReactNodeViewRenderer(AttachmentImage);}}).configure({
        allowBase64:true,
        readAttachment:(name:string)=>latest.current.services.attachment(name),
      } as Parameters<typeof Image.configure>[0]),
      TableKit.configure({table:{resizable:true}}),
      Details.configure({persist:true}),DetailsSummary,DetailsContent,
      LiveMarkdown,
      Placeholder.configure({placeholder:"Write something, or type / for blocks…",showOnlyCurrent:true}),
    ],
    content:initialContent,
    contentType:"markdown",
    autofocus:autoFocus?"start":false,
    immediatelyRender:false,
    editorProps:{
      attributes:{class:"document-content","aria-label":"Note content","data-testid":"rich-editor",spellcheck:"true"},
      transformPastedHTML:html=>DOMPurify.sanitize(html,{
        ADD_TAGS:["details","summary","aside"],
        ADD_ATTR:["data-type","data-checked","data-open","data-language","data-kind","data-link-site","data-text-color","data-color","data-hl","data-url","data-title","data-description","data-image","data-site","title"],
        ALLOWED_URI_REGEXP:/^(?:(?:https?|mailto|attachment):|[^a-z]|[a-z+.-]+(?:[^a-z+.\-:]|$))/i,
      }),
      handlePaste:(_view,event)=>{
        const clipboard=event.clipboardData;
        if(!clipboard)return false;
        const files=Array.from(clipboard.files);
        if(files.length){void insertFiles(files);return true;}
        const text=clipboard.getData("text/plain");
        const html=clipboard.getData("text/html");
        const current=editorRef.current;
        // Notion-style link paste: wrap selected text in URL (desktop & mobile), or prettify raw URL lines.
        const trimmedText=(text||"").trim();
        if(current&&trimmedText&&isSingleHttpUrl(trimmedText)&&!current.state.selection.empty){
          current.chain().focus().extendMarkRange("link").setLink({href:trimmedText}).run();
          return true;
        }
        const rawUrls=text&&(!html||!/<a\b[^>]*>[^<]*[a-z]/i.test(html)||new RegExp("^\\s*https?://","i").test(trimmedText))?parseRawUrlLines(text):null;
        if(current&&rawUrls&&!html.includes("<a")){
          if(rawUrls.length===1){
            const url=rawUrls[0];
            current.chain().focus().insertContent({type:"text",text:prettyLinkLabel(url),marks:[{type:"link",attrs:{href:url}}]}).command(({tr})=>{
              const linkType=tr.doc.type.schema.marks.link;
              if(linkType)tr.setStoredMarks((tr.storedMarks??tr.selection.$from.marks()).filter(m=>m.type!==linkType));
              return true;
            }).run();
            return true;
          }
          current.chain().focus().insertContent(rawUrls.map(url=>({
            type:"paragraph",
            content:[{type:"text",text:prettyLinkLabel(url),marks:[{type:"link",attrs:{href:url}}]}],
          }))).run();
          return true;
        }
        // Spreadsheet / Google Sheets TSV paste -> structured table (only when HTML lacks <table>).
        if(current&&text&&!/<table\b/i.test(html||"")){
          const tsv=parseTsvTable(text);
          if(tsv){
            current.chain().focus().insertContent(buildTableJSON(tsv)).run();
            return true;
          }
        }
        if(shouldPreferMarkdownPaste(text, html) || (text&&matchesMarkdown(text)&&(!html||!/<(?:h[1-6]|strong|b|em|i|ul|ol|li|table|blockquote|pre|code|a|img|aside)\b/i.test(html)))){
          return current?.commands.insertContent(normalizeIncomingMarkdown(text),{contentType:"markdown"})??false;
        }
        return false;
      },
      handleClick:(_view,pos,event)=>{
        const target=(event.target as HTMLElement).closest("a");
        if(!target){setLink(null);return false;}
        const href=target.getAttribute("href")||"";
        if(href.startsWith("attachment:")||((event.ctrlKey||event.metaKey)&&/^https?:/i.test(href))){
          event.preventDefault();void latest.current.services.openLink(href,target.textContent||undefined);return true;
        }
        const current=editorRef.current;
        if(current&&href){
          event.preventDefault();
          const nativeToolbar=document.documentElement.classList.contains("native-toolbar");
          // Compute exact mark range without leaving an active selection on Android, which would
          // trigger teardrop handles + native Define/Cut/Copy/Paste bar right on top of the link card.
          let from=pos, to=pos;
          try {
            const $p=current.state.doc.resolve(Math.min(pos,current.state.doc.content.size));
            const linkMark=current.state.schema.marks.link;
            const after=$p.parent.childAfter($p.parentOffset);
            const before=$p.parent.childBefore($p.parentOffset);
            const hit=after.node&&linkMark&&after.node.marks.some(m=>m.type===linkMark)?after
              :before.node&&linkMark&&before.node.marks.some(m=>m.type===linkMark)?before:null;
            if(hit?.node){
              from=$p.start()+hit.offset;
              to=from+hit.node.nodeSize;
            }
          } catch { /* fall back to click pos */ }
          if(from===to){
            current.chain().setTextSelection(pos).extendMarkRange("link").run();
            from=current.state.selection.from;
            to=current.state.selection.to;
            if(nativeToolbar) current.chain().setTextSelection(from).run();
          } else if(nativeToolbar) {
            current.chain().setTextSelection(from).run();
          } else {
            current.chain().setTextSelection({from,to}).run();
          }
          setLinkCopied(false);
          setSelection(null);
          setColorMenu(null);
          const linkLabel=current.state.doc.textBetween(from,to)||target.textContent||"";
          if(nativeToolbar){
            latest.current.onActiveLinkChange?.({href,label:linkLabel,site:detectLinkSite(href)});
            return true;
          }
          setLink({value:href,label:linkLabel,range:{from,to},position:positionAt(current,from,true,340,56),mode:"view"});
          return true;
        }
        return false;
      },
      handleKeyDown:(view,event)=>{
        const current=editorRef.current;
        if(event.isComposing)return false;
        const slashState=slashRef.current;
        if(slashState&&current){
          const commands=findCommands(slashState.query);
          if(event.key==="Escape"){dismissed.current=slashState.range;hideSlash();return true;}
          if(event.key==="ArrowDown"||event.key==="ArrowUp"){
            if(commands.length){indexRef.current=(indexRef.current+(event.key==="ArrowDown"?1:-1)+commands.length)%commands.length;setActiveIndex(indexRef.current);}
            return true;
          }
          if(event.key==="Enter"&&commands.length){execute(current,commands[indexRef.current%commands.length]);return true;}
        }
        if(current){
          const mod=event.ctrlKey||event.metaKey;
          const k=event.key.toLowerCase();
          // Native word/block/document navigation and selection shortcuts.
          if(mod&&!event.altKey&&(event.key==="ArrowLeft"||event.key==="ArrowRight")){
            event.preventDefault();
            const dir=event.key==="ArrowRight"?1:-1;
            const {doc,selection}=view.state;
            const nextHead=wordBoundaryPos(doc,selection.head,dir);
            const anchor=event.shiftKey?selection.anchor:nextHead;
            const tr=view.state.tr.setSelection(TextSelection.create(doc,anchor,nextHead)).scrollIntoView();
            view.dispatch(tr);
            return true;
          }
          if(mod&&event.shiftKey&&!event.altKey&&(event.key==="ArrowUp"||event.key==="ArrowDown")){
            event.preventDefault();
            const dir=event.key==="ArrowDown"?1:-1;
            const {doc,selection}=view.state;
            const $head=doc.resolve(selection.head);
            const edge=$head.parent.isTextblock?(dir===1?$head.end():$head.start()):selection.head;
            const nextHead=edge!==selection.head?edge:(findTextblockBoundary(doc,selection.head,dir)??edge);
            const tr=view.state.tr.setSelection(TextSelection.create(doc,selection.anchor,nextHead)).scrollIntoView();
            view.dispatch(tr);
            return true;
          }
          if(mod&&event.shiftKey&&!event.altKey&&(event.key==="Home"||event.key==="End")){
            event.preventDefault();
            const dir=event.key==="End"?1:-1;
            const {doc,selection}=view.state;
            const nextHead=docEdgePos(doc,dir);
            const tr=view.state.tr.setSelection(TextSelection.create(doc,selection.anchor,nextHead)).scrollIntoView();
            view.dispatch(tr);
            return true;
          }
          if(mod&&!event.shiftKey&&!event.altKey){
            if(k==="k"){
              event.preventDefault();
              event.stopPropagation();
              const sel=current.state.selection;
              const range={from:sel.from,to:sel.to};
              const existingHref=String(current.getAttributes("link").href??"");
              const existingLabel=current.state.doc.textBetween(range.from,range.to);
              setLinkCopied(false);
              setSelection(null);
              setLink({value:existingHref,label:existingLabel,range,position:positionAt(current,range.from,true),mode:"edit"});
              return true;
            }
            if(k==="d"){
              event.preventDefault();
              event.stopPropagation();
              const $from=current.state.selection.$from;
              if($from.depth>=1){
                const from=$from.before(1);
                const node=$from.node(1);
                current.chain().insertContentAt(from+node.nodeSize,node.toJSON()).focus().run();
              }
              return true;
            }
            if(k==="e"){
              event.preventDefault();
              event.stopPropagation();
              current.chain().focus().toggleCode().run();
              return true;
            }
          }
          if(mod&&event.shiftKey&&!event.altKey){
            if(k==="x"){event.preventDefault();event.stopPropagation();current.chain().focus().toggleStrike().run();return true;}
            if(k==="h"){event.preventDefault();event.stopPropagation();current.chain().focus().toggleHighlight({color:"yellow"}).run();return true;}
          }
          if(mod&&event.altKey&&!event.shiftKey){
            if(k==="0"){event.preventDefault();event.stopPropagation();current.chain().focus().setParagraph().run();return true;}
            if(k==="1"||k==="2"||k==="3"){event.preventDefault();event.stopPropagation();current.chain().focus().toggleHeading({level:Number(k) as 1|2|3}).run();return true;}
          }
        }
        return false;
      },
    },
    onCreate:({editor})=>{lastEmitted.current=value;editorRef.current=editor;latest.current.onReady?.({
      insertAttachment:(name,mime,label)=>insertAttachment(editor,name,mime,label),
      command:action=>performAction(editor,action),
      getSelectionText:()=>{
        const {from,to,empty}=editor.state.selection;
        if(empty)return "";
        return editor.state.doc.textBetween(from,to,"\n");
      },
      flush:flushChange,
    });},
    onUpdate:({editor})=>{
      scheduleChange();
      refreshMenus(editor);
    },
    onSelectionUpdate:({editor})=>refreshMenus(editor),
    onFocus:({editor})=>{refreshMenus(editor);latest.current.onFocusChange?.(true);},
    onBlur:()=>{flushChange();setSelection(null);hideSlash();setTableTools(null);tableActive.current=false;latest.current.onTableChange?.(false);latest.current.onFocusChange?.(false);},
  },[]);
  editorRef.current=editor;

  useEffect(()=>{
    const onHidden=()=>{if(document.hidden)flushChange();};
    document.addEventListener("visibilitychange",onHidden);
    window.addEventListener("pagehide",flushChange);
    return()=>{flushChange();cancelGutterHide();if(bubbleTimer.current!==null){window.clearTimeout(bubbleTimer.current);bubbleTimer.current=null;}document.removeEventListener("visibilitychange",onHidden);window.removeEventListener("pagehide",flushChange);};
  },[flushChange]);
  useEffect(()=>{
    if(!editor||value===lastEmitted.current)return;
    lastEmitted.current=value;
    const normalized=normalizeIncomingMarkdown(value);
    if(normalized!==editor.getMarkdown())editor.commands.setContent(normalized,{contentType:"markdown",emitUpdate:false});
  },[editor,value]);
  useEffect(()=>{
    menuRef.current?.querySelector(".command-active")?.scrollIntoView({block:"nearest"});
  },[activeIndex]);
  useEffect(()=>{
    const reposition=()=>{setGutter(null);if(editor){if(slashRef.current)refreshMenus(editor);else if(tableActive.current)refreshTable(editor);}};
    window.addEventListener("resize",reposition);
    window.addEventListener("scroll",reposition,true);
    return()=>{window.removeEventListener("resize",reposition);window.removeEventListener("scroll",reposition,true);};
  },[editor]);

  const blockAt=(element:HTMLElement, current:Editor)=>{
    // Prefer individual checklist items inside task lists so users can reorder single todos in notes.
    const taskLi=element.closest('li[data-type="taskItem"]');
    if(taskLi instanceof HTMLElement && current.view.dom.contains(taskLi)){
      const pos=current.view.posAtDOM(taskLi,0);
      if(pos>0){
        const $pos=current.state.doc.resolve(pos);
        for(let d=$pos.depth;d>0;d--){
          if($pos.node(d).type.name==="taskItem"){
            return {from:$pos.before(d),node:$pos.node(d),index:$pos.index(d-1),element:taskLi,isTask:true};
          }
        }
      }
    }
    const direct=Array.from(current.view.dom.children).find(child=>child===element||child.contains(element));
    if(!direct)return null;
    const index=Array.from(current.view.dom.children).indexOf(direct);
    if(index>=current.state.doc.childCount)return null;
    let offset=0;
    for(let n=0;n<index;n++)offset+=current.state.doc.child(n).nodeSize;
    return {from:offset,node:current.state.doc.child(index),index,element:direct as HTMLElement,isTask:false};
  };
  const showContext=(x:number,y:number,element:HTMLElement,blockOnly=false)=>{
    if(!editor)return;
    const block=blockAt(element,editor);
    const actions:ContextAction[]=[];
    const refocus=()=>editor.commands.focus();
    const clip=(command:string)=>{refocus();document.execCommand(command);};
    const paste=(plain=false)=>{refocus();if(plain){void navigator.clipboard.readText().then(text=>{editor.view.pasteText(text);}).catch(latest.current.services.report);}else void pasteFromClipboard(editor.view.dom).catch(latest.current.services.report);};
    const href=element.closest("a")?.getAttribute("href");
    if(href){
      actions.push({label:href.startsWith("attachment:")?"Save attachment":"Open link",icon:ArrowSquareOut,run:()=>void latest.current.services.openLink(href,element.textContent||undefined)},
        {label:"Copy link",icon:LinkSimple,run:()=>void navigator.clipboard.writeText(href).catch(latest.current.services.report)});
    }
    if(!blockOnly)actions.push(
      {label:"Undo",icon:ArrowCounterClockwise,run:()=>{editor.chain().focus().undo().run();},shortcut:"Ctrl Z"},
      {label:"Redo",icon:ArrowClockwise,run:()=>{editor.chain().focus().redo().run();}},
      {label:"Cut",icon:Scissors,run:()=>clip("cut"),divider:true,disabled:editor.state.selection.empty,shortcut:"Ctrl X"},
      {label:"Copy",icon:Copy,run:()=>clip("copy"),disabled:editor.state.selection.empty,shortcut:"Ctrl C"},
      {label:"Paste",icon:ClipboardText,run:()=>paste(),shortcut:"Ctrl V"},
      {label:"Paste as plain text",icon:ClipboardText,run:()=>paste(true)},
      {label:"Select all",icon:SelectionAll,run:()=>{editor.chain().focus().selectAll().run();}}
    );
    if(block){
      const {from,node,index}=block;
      const selectBlock=()=>editor.chain().focus().setTextSelection(Math.min(from+1,editor.state.doc.content.size)).run();
      const move=(direction:number)=>{
        const doc=editor.state.doc;
        const other=doc.maybeChild(index+direction);
        if(!other)return;
        const tr=editor.state.tr.delete(from,from+node.nodeSize);
        const target=direction<0?from-other.nodeSize:from+other.nodeSize;
        tr.insert(target,node);editor.view.dispatch(tr);refocus();
      };
      actions.push(
        {label:"Insert block below",icon:Plus,divider:true,run:()=>{editor.chain().insertContentAt(from+node.nodeSize,{type:"paragraph",content:[{type:"text",text:"/"}]},{updateSelection:true}).focus().run();}},
        {label:"Duplicate block",icon:Copy,run:()=>{editor.commands.insertContentAt(from+node.nodeSize,node.toJSON());refocus();}},
        {label:"Move up",icon:ArrowUp,disabled:index===0,run:()=>move(-1)},
        {label:"Move down",icon:ArrowDown,disabled:index===editor.state.doc.childCount-1,run:()=>move(1)}
      );
      if(node.type.name==="callout")for(const kind of calloutKinds)actions.push({label:kind.label+" callout",icon:kind.icon,run:()=>{editor.view.dispatch(editor.state.tr.setNodeMarkup(from,undefined,{...node.attrs,kind:kind.id}));}});
      if(editor.isActive("callout"))actions.push({label:"Remove callout (keep text)",icon:X,run:()=>{editor.chain().focus().lift("callout").run();}});
      if(node.isTextblock||node.type.name==="bulletList"||node.type.name==="orderedList"||node.type.name==="taskList"||node.type.name==="blockquote")actions.push(
        {label:"Turn into text",icon:TextT,divider:true,run:()=>{selectBlock();editor.chain().focus().setParagraph().run();}},
        {label:"Turn into heading 1",icon:TextHOne,run:()=>{selectBlock();editor.chain().focus().setHeading({level:1}).run();}},
        {label:"Turn into heading 2",icon:TextHTwo,run:()=>{selectBlock();editor.chain().focus().setHeading({level:2}).run();}},
        {label:"Turn into heading 3",icon:TextHThree,run:()=>{selectBlock();editor.chain().focus().setHeading({level:3}).run();}},
        {label:"Turn into bullet list",icon:ListBullets,run:()=>{selectBlock();editor.chain().focus().toggleBulletList().run();}},
        {label:"Turn into numbered list",icon:ListNumbers,run:()=>{selectBlock();editor.chain().focus().toggleOrderedList().run();}},
        {label:"Turn into checklist",icon:ListChecks,run:()=>{selectBlock();editor.chain().focus().toggleTaskList().run();}},
        {label:"Turn into quote",icon:Quotes,run:()=>{selectBlock();editor.chain().focus().toggleBlockquote().run();}},
        {label:"Turn into code block",icon:CodeBlock,run:()=>{selectBlock();editor.chain().focus().toggleCodeBlock().run();}},
        {label:"Turn into toggle",icon:CaretRight,run:()=>{selectBlock();editor.chain().focus().setDetails().run();}},
        {label:"Wrap in callout",icon:Info,run:()=>{selectBlock();editor.chain().focus().wrapIn("callout").run();}}
      );
      if(editor.isActive("table"))actions.push(
        {label:"Toggle header row",icon:TableIcon,divider:true,run:()=>{editor.chain().focus().toggleHeaderRow().run();}},
        {label:"Move row up",icon:ArrowUp,run:()=>{moveTableRow(editor,-1);}},
        {label:"Move row down",icon:ArrowDown,run:()=>{moveTableRow(editor,1);}},
        {label:"Move column left",icon:Rows,run:()=>{moveTableCol(editor,-1);}},
        {label:"Move column right",icon:Columns,run:()=>{moveTableCol(editor,1);}},
        {label:"Insert row above",icon:Rows,divider:true,run:()=>{editor.chain().focus().addRowBefore().run();}},
        {label:"Insert row below",icon:Rows,run:()=>{editor.chain().focus().addRowAfter().run();}},
        {label:"Insert column left",icon:Columns,run:()=>{editor.chain().focus().addColumnBefore().run();}},
        {label:"Insert column right",icon:Columns,run:()=>{editor.chain().focus().addColumnAfter().run();}},
        {label:"Delete row",icon:Trash,divider:true,run:()=>{editor.chain().focus().deleteRow().run();}},
        {label:"Delete column",icon:Trash,run:()=>{editor.chain().focus().deleteColumn().run();}}
      );
      actions.push({label:"Delete block",icon:Trash,danger:true,divider:true,run:()=>{editor.commands.deleteRange({from,to:from+node.nodeSize});refocus();}});
    }
    setSelection(null);setColorMenu(null);setLink(null);hideSlash();setContext({x,y,actions});
  };
  const addBlock=()=>{if(editor)addBlockTo(editor);};
  const beginLink=()=>{
    if(!editor)return;
    const range={from:editor.state.selection.from,to:editor.state.selection.to};
    const existingHref=String(editor.getAttributes("link").href??"");
    const existingLabel=editor.state.doc.textBetween(range.from,range.to);
    setLinkCopied(false);
    setSelection(null);
    setColorMenu(null);
    setLink({value:existingHref,label:existingLabel,range,position:positionAt(editor,range.from,true,300,118),mode:"edit"});
  };
  const saveLink=()=>{
    if(!editor||!link)return;
    let href=link.value.trim();
    if(href&&!/^(?:https?:|mailto:|attachment:)/i.test(href)&&/^[a-z0-9-]+(?:\.[a-z0-9-]+)+/i.test(href)){
      href="https://"+href;
    }
    if(href&&!/^(?:https?:|mailto:|attachment:)/i.test(href)){latest.current.services.report("Enter a valid web address.");return;}
    const chain=editor.chain().focus().setTextSelection(link.range);
    if(!href){chain.extendMarkRange("link").unsetLink().run();setLink(null);return;}
    const nextLabel=link.label.trim()||prettyLinkLabel(href);
    const oldLabel=editor.state.doc.textBetween(link.range.from,link.range.to);
    const clearStoredLink=({tr}:{tr:import("@tiptap/pm/state").Transaction})=>{
      const linkType=tr.doc.type.schema.marks.link;
      if(linkType)tr.setStoredMarks((tr.storedMarks??tr.selection.$from.marks()).filter(m=>m.type!==linkType));
      return true;
    };
    if(nextLabel&&nextLabel!==oldLabel){
      const base=link.range.from===link.range.to&&editor.isActive("link")?chain.extendMarkRange("link"):chain;
      base.insertContent({type:"text",text:nextLabel,marks:[{type:"link",attrs:{href}}]}).command(clearStoredLink).run();
    }else{
      chain.extendMarkRange("link").setLink({href}).command(clearStoredLink).run();
    }
    setLink(null);
  };
  const unlinkActive=()=>{
    if(!editor||!link)return;
    editor.chain().focus().setTextSelection(link.range).extendMarkRange("link").unsetLink().run();
    setLink(null);
  };

  const startHandleDrag=(downEvent:React.PointerEvent<HTMLButtonElement>)=>{
    if(!editor||!gutter||downEvent.button!==0)return;
    downEvent.preventDefault();
    downEvent.stopPropagation();
    const startX=downEvent.clientX;
    const startY=downEvent.clientY;
    const handleFrom=gutter.from;
    const handleDom=gutter.dom;
    const isTask=Boolean(gutter.isTask);
    const parentList=isTask?handleDom.parentElement:editor.view.dom;
    if(!parentList)return;
    const siblings=Array.from(parentList.children).filter(el=>!isTask||el.getAttribute("data-type")==="taskItem") as HTMLElement[];
    const fromIdx=siblings.indexOf(handleDom);
    let dragging=false;
    let targetIdx:number|null=null;

    const cleanup=()=>{
      window.removeEventListener("pointermove",onMove);
      window.removeEventListener("pointerup",onUp);
      window.removeEventListener("pointercancel",onUp);
      document.body.classList.remove("is-dragging-block");
      handleDom.classList.remove("block-is-dragging");
      setDropLine(null);
    };

    const onMove=(moveEvent:PointerEvent)=>{
      const dist=Math.hypot(moveEvent.clientX-startX,moveEvent.clientY-startY);
      if(!dragging&&dist>=5){
        dragging=true;
        document.body.classList.add("is-dragging-block");
        handleDom.classList.add("block-is-dragging");
        cancelGutterHide();
      }
      if(!dragging||fromIdx<0||!siblings.length)return;
      const y=moveEvent.clientY;
      let nextIdx=siblings.length;
      let lineTop=siblings[siblings.length-1].getBoundingClientRect().bottom+2;
      for(let i=0;i<siblings.length;i++){
        const r=siblings[i].getBoundingClientRect();
        if(y<r.top+r.height/2){
          nextIdx=i;
          lineTop=r.top-2;
          break;
        }
      }
      targetIdx=nextIdx;
      const rect=parentList.getBoundingClientRect();
      setDropLine({top:lineTop,left:rect.left,width:rect.width});
    };

    const onUp=(upEvent:PointerEvent)=>{
      const wasDragging=dragging;
      const finalTarget=targetIdx;
      cleanup();
      if(!wasDragging){
        showContext(upEvent.clientX,upEvent.clientY,handleDom,true);
        return;
      }
      if(finalTarget===null||fromIdx<0||finalTarget===fromIdx||finalTarget===fromIdx+1)return;
      if(isTask){
        const $resolved=editor.state.doc.resolve(handleFrom+1);
        for(let d=$resolved.depth;d>0;d--){
          if($resolved.node(d).type.name==="taskList"){
            const listNode=$resolved.node(d);
            const listPos=$resolved.before(d);
            if(fromIdx>=listNode.childCount)return;
            const moved=listNode.child(fromIdx);
            let delPos=listPos+1;
            for(let i=0;i<fromIdx;i++)delPos+=listNode.child(i).nodeSize;
            let insPos=listPos+1;
            for(let i=0;i<Math.min(finalTarget,listNode.childCount);i++)insPos+=listNode.child(i).nodeSize;
            const tr=editor.state.tr.delete(delPos,delPos+moved.nodeSize);
            const mapped=finalTarget>fromIdx?insPos-moved.nodeSize:insPos;
            tr.insert(Math.max(listPos+1,Math.min(mapped,tr.doc.content.size)),moved);
            editor.view.dispatch(tr);
            editor.commands.focus();
            setGutter(null);
            return;
          }
        }
        return;
      }
      const doc=editor.state.doc;
      if(fromIdx>=doc.childCount)return;
      const moved=doc.child(fromIdx);
      let delPos=0;
      for(let i=0;i<fromIdx;i++)delPos+=doc.child(i).nodeSize;
      let insPos=0;
      for(let i=0;i<Math.min(finalTarget,doc.childCount);i++)insPos+=doc.child(i).nodeSize;
      const tr=editor.state.tr.delete(delPos,delPos+moved.nodeSize);
      const mapped=finalTarget>fromIdx?insPos-moved.nodeSize:insPos;
      tr.insert(Math.max(0,Math.min(mapped,tr.doc.content.size)),moved);
      editor.view.dispatch(tr);
      editor.commands.focus();
      setGutter(null);
    };

    window.addEventListener("pointermove",onMove);
    window.addEventListener("pointerup",onUp);
    window.addEventListener("pointercancel",onUp);
  };

  return <div className="rich-editor" onContextMenu={event=>{
      if (!window.matchMedia("(pointer:fine)").matches) return;
      event.preventDefault();event.stopPropagation();
      if(editor&&editor.state.selection.empty){
        const pos=editor.view.posAtCoords({left:event.clientX,top:event.clientY});
        if(pos)editor.commands.setTextSelection(pos.pos);
      }
      showContext(event.clientX,event.clientY,event.target as HTMLElement);
    }} onMouseMove={event=>{
      if(!editor||context||event.buttons)return;
      cancelGutterHide();
      const block=blockAt(event.target as HTMLElement,editor);
      if(block){const rect=block.element.getBoundingClientRect();setGutter(previous=>previous?.from===block.from&&previous.top===rect.top&&previous.left===rect.left?previous:{from:block.from,top:rect.top,left:rect.left,dom:block.element,isTask:block.isTask});}
    }} onMouseLeave={()=>{scheduleGutterHide();}}>
    {dropLine&&createPortal(<div className="block-drop-line" style={{top:dropLine.top,left:dropLine.left,width:dropLine.width}}/>,document.body)}
    {editor&&gutter&&!link&&!selection&&!slash&&!context&&gutter.top>=getHeaderBottom()-4&&gutter.top<=window.innerHeight-28&&(gutter.left>=56||document.documentElement.classList.contains("native-toolbar"))&&createPortal(<div className="block-gutter" style={{top:gutter.top+(gutter.isCard?12:0),left:document.documentElement.classList.contains("native-toolbar")?4:(gutter.left-60)}} onMouseEnter={cancelGutterHide} onMouseLeave={scheduleGutterHide}>
      <button className="gutter-add-btn" title="Insert block below" aria-label="Insert block below" onMouseDown={e=>e.preventDefault()} onClick={()=>{const node=editor.state.doc.nodeAt(gutter.from);if(node)editor.chain().insertContentAt(gutter.from+node.nodeSize,{type:"paragraph",content:[{type:"text",text:"/"}]},{updateSelection:true}).focus().run();}}><Plus size={17}/></button>
      <button
        type="button"
        className="gutter-drag-handle"
        title="Drag to reorder · Click for block actions"
        aria-label="Block actions"
        onPointerDown={startHandleDrag}
      ><DotsSixVertical size={19}/></button>
    </div>,document.body)}
    {editor&&tableTools&&!selection&&!link&&!slash&&!context&&createPortal(<div className="table-tools" role="toolbar" aria-label="Table tools" style={{left:tableTools.left,top:tableTools.top}} onMouseDown={event=>event.preventDefault()}>
      <button aria-label="Insert row above" title="Insert row above current row" onClick={()=>performAction(editor,"table-row-before")}><Rows size={15}/><span>↑</span></button>
      <button aria-label="Insert row below" title="Insert row below current row" onClick={()=>performAction(editor,"table-row")}><Rows size={15}/><span>↓</span></button>
      <button aria-label="Insert column left" title="Insert column left of current column" onClick={()=>performAction(editor,"table-column-before")}><Columns size={15}/><span>←</span></button>
      <button aria-label="Insert column right" title="Insert column right of current column" onClick={()=>performAction(editor,"table-column")}><Columns size={15}/><span>→</span></button>
      <button aria-label="Toggle header row" title="Toggle header row" onClick={()=>editor.chain().focus().toggleHeaderRow().run()}><TableIcon size={15}/></button>
      <button aria-label="Table options" title="Table options" onClick={event=>setContext({x:event.clientX,y:event.clientY,actions:[
        {label:"Toggle header row",icon:TableIcon,run:()=>editor.chain().focus().toggleHeaderRow().run()},
        {label:"Move row up",icon:ArrowUp,divider:true,run:()=>moveTableRow(editor,-1)},
        {label:"Move row down",icon:ArrowDown,run:()=>moveTableRow(editor,1)},
        {label:"Move column left",icon:Rows,run:()=>moveTableCol(editor,-1)},
        {label:"Move column right",icon:Columns,run:()=>moveTableCol(editor,1)},
        {label:"Insert row above",icon:Rows,divider:true,run:()=>performAction(editor,"table-row-before")},
        {label:"Insert row below",icon:Rows,run:()=>performAction(editor,"table-row")},
        {label:"Insert column left",icon:Columns,run:()=>performAction(editor,"table-column-before")},
        {label:"Insert column right",icon:Columns,run:()=>performAction(editor,"table-column")},
        {label:"Delete row",icon:Trash,divider:true,run:()=>performAction(editor,"table-delete-row")},
        {label:"Delete column",icon:Trash,run:()=>performAction(editor,"table-delete-column")},
        {label:"Delete table",icon:Trash,danger:true,divider:true,run:()=>performAction(editor,"table-delete")},
      ]})}><DotsThree size={19}/></button>
    </div>,document.body)}
    {context&&<ContextMenu x={context.x} y={context.y} actions={context.actions} close={()=>setContext(null)}/>}
    <EditorContent editor={editor}/>
    <button className="add-block" onClick={addBlock}><Plus size={17}/> Add block</button>
    <input type="file" hidden multiple ref={fileInput} onChange={event=>{void insertFiles(Array.from(event.target.files??[]));event.target.value="";}}/>
    {editor&&slash&&!context&&createPortal(<div className="command-menu" ref={menuRef} role="listbox" aria-label="Insert a block" style={{left:slash.left,top:slash.top}} onMouseDown={event=>event.preventDefault()}>
      <div className="command-heading">Insert a block</div>
      {findCommands(slash.query).map((command,index)=><button key={command.label} role="option" aria-selected={index===activeIndex} className={index===activeIndex?"command-active":""} onMouseEnter={()=>{indexRef.current=index;setActiveIndex(index);}} onClick={()=>execute(editor,command)}>
        <span className="command-icon"><command.icon size={22} weight="regular"/></span>
        <span><strong>{command.label}</strong><small>{command.description}</small></span>
      </button>)}
      {!findCommands(slash.query).length&&<p className="command-empty">No matching blocks</p>}
      <footer><kbd>↑</kbd><kbd>↓</kbd> Navigate <kbd>Enter</kbd> Insert</footer>
    </div>,document.body)}
    {editor&&selection&&!link&&!slash&&!context&&createPortal(<div role="toolbar" aria-label="Text formatting" className="format-bubble" style={{left:selection.left,top:selection.top}} onMouseDown={e=>e.preventDefault()}>
      <div className="format-bubble-row">
      {[
        {label:"Bold",icon:TextB,active:editor.isActive("bold"),run:()=>editor.chain().focus().toggleBold().run()},
        {label:"Italic",icon:TextItalic,active:editor.isActive("italic"),run:()=>editor.chain().focus().toggleItalic().run()},
        {label:"Strike through",icon:TextStrikethrough,active:editor.isActive("strike"),run:()=>editor.chain().focus().toggleStrike().run()},
        {label:"Underline",icon:TextUnderline,active:editor.isActive("underline"),run:()=>editor.chain().focus().toggleUnderline().run()},
        {label:"Text color",icon:TextT,active:editor.isActive("textColor"),run:()=>setColorMenu(m=>m==="text"?null:"text")},
        {label:"Highlight",icon:Highlighter,active:editor.isActive("highlight"),run:()=>setColorMenu(m=>m==="highlight"?null:"highlight")},
        {label:"Inline code",icon:Code,active:editor.isActive("code"),run:()=>editor.chain().focus().toggleCode().run()},
        {label:"Link",icon:LinkSimple,active:editor.isActive("link"),run:beginLink},
      ].map(mark=><button key={mark.label} title={mark.label} aria-label={mark.label} aria-pressed={mark.active} className={mark.active?"mark-active":""} onClick={mark.run}><mark.icon size={19}/></button>)}
      </div>
      {selectionLink&&<div className="format-bubble-link-strip">
        <button type="button" className="format-bubble-link-open" title={selectionLink.href} onClick={()=>void latest.current.services.openLink(selectionLink.href,selectionLink.label)}>
          <span className="link-popover-site" data-link-site={detectLinkSite(selectionLink.href)} aria-hidden="true"/>
          <span className="format-bubble-link-url">{shortHost(selectionLink.href)}</span>
          <ArrowSquareOut size={13}/>
        </button>
        <button type="button" className={`link-copy-btn${linkCopied?" copied":""}`} title="Copy URL" aria-label="Copy URL" onClick={()=>{void navigator.clipboard.writeText(selectionLink.href).then(()=>{setLinkCopied(true);window.setTimeout(()=>setLinkCopied(false),1500);}).catch(latest.current.services.report);}}>
          {linkCopied?<><Check size={13}/><span>Copied</span></>:<Copy size={14}/>}
        </button>
        <button type="button" title="Edit link" aria-label="Edit link" onClick={()=>{
          setLinkCopied(false);
          setLink({value:selectionLink.href,label:editor.state.doc.textBetween(selectionLink.from,selectionLink.to)||selectionLink.label,range:{from:selectionLink.from,to:selectionLink.to},position:positionAt(editor,selectionLink.from,true,300,118),mode:"edit"});
          setSelection(null);
        }}><PencilSimple size={14}/></button>
        <button type="button" title="Remove link" aria-label="Remove link" onClick={()=>{editor.chain().focus().setTextSelection({from:selectionLink.from,to:selectionLink.to}).extendMarkRange("link").unsetLink().run();setSelectionLink(null);}}><LinkBreak size={14}/></button>
      </div>}
      {colorMenu&&<div className={`color-popover${selection.top>window.innerHeight-110?" above":""}`} role="menu" aria-label={colorMenu==="highlight"?"Highlight color":"Text color"}>
        {(colorMenu==="highlight"?HIGHLIGHT_SWATCHES:TEXT_SWATCHES).map(sw=><button
          key={sw.id}
          type="button"
          title={sw.label}
          aria-label={sw.label}
          className={`color-swatch color-swatch-${colorMenu} color-${sw.id}`}
          style={colorMenu==="highlight"&&sw.value?{backgroundColor:sw.value}:undefined}
          onClick={()=>{
            if(colorMenu==="highlight"){
              if(sw.value)editor.chain().focus().toggleHighlight({color:sw.value}).run();
              else editor.chain().focus().unsetHighlight().run();
            }else{
              if(sw.value)editor.chain().focus().setTextColor(sw.value).run();
              else editor.chain().focus().unsetTextColor().run();
            }
            setColorMenu(null);
          }}
        >{sw.id==="none"||sw.id==="default"?"×":colorMenu==="text"?"A":""}</button>)}
      </div>}
    </div>,document.body)}
    {editor&&link&&link.mode==="view"&&!slash&&!context&&createPortal(<div className="link-popover" role="dialog" aria-label="Link actions" style={{left:link.position.left,top:link.position.top}} onMouseDown={e=>e.stopPropagation()}>
      <button type="button" className="link-popover-main" title={link.value} onClick={()=>{void latest.current.services.openLink(link.value,link.label);setLink(null);}}>
        <span className="link-popover-site" data-link-site={detectLinkSite(link.value)}/>
        <span className="link-popover-meta">
          <strong>{link.label||prettyLinkLabel(link.value)}</strong>
          <small>{linkSiteLabel(detectLinkSite(link.value))} · {shortHost(link.value)}</small>
        </span>
        <ArrowSquareOut size={15}/>
      </button>
      <div className="link-popover-actions">
        {/^https?:\/\//i.test(link.value)&&<button type="button" title="Turn into embed card" aria-label="Turn into embed card" onClick={()=>{
          const href=link.value;
          const label=link.label||prettyLinkLabel(href);
          const $pos=editor.state.doc.resolve(link.range.from);
          const afterPos=$pos.depth>=1?$pos.after(1):editor.state.doc.content.size;
          const embedNode={type:"embed",attrs:{url:href,title:label===href?"":label}};
          editor.chain().focus().setTextSelection(link.range).extendMarkRange("link").unsetLink().insertContentAt(Math.min(afterPos,editor.state.doc.content.size),embedNode).run();
          setLink(null);
        }}>
          <Rows size={15}/>
        </button>}
        <button type="button" className={`link-copy-pill${linkCopied?" copied":""}`} title="Copy URL" aria-label="Copy URL" onClick={()=>{void navigator.clipboard.writeText(link.value).then(()=>{setLinkCopied(true);window.setTimeout(()=>setLinkCopied(false),1500);}).catch(latest.current.services.report);}}>
          {linkCopied?<><Check size={14}/><span>Copied</span></>:<Copy size={15}/>}
        </button>
        <button type="button" title="Edit link & label" aria-label="Edit link" onClick={()=>setLink({...link,mode:"edit"})}>
          <PencilSimple size={15}/>
        </button>
        <button type="button" title="Remove link" aria-label="Remove link" onClick={unlinkActive}>
          <LinkBreak size={15}/>
        </button>
        <button type="button" title="Close" aria-label="Close" onClick={()=>setLink(null)}>
          <X size={15}/>
        </button>
      </div>
    </div>,document.body)}
    {editor&&link&&link.mode==="edit"&&!slash&&!context&&createPortal(<form className="link-form" style={{left:link.position.left,top:link.position.top}} onSubmit={event=>{event.preventDefault();saveLink();}}>
      <div className="link-form-fields">
        <input autoFocus aria-label="Link address" placeholder="https://" value={link.value} onChange={event=>setLink({...link,value:event.target.value})}/>
        <input aria-label="Display text" placeholder="Display text (optional)" value={link.label} onChange={event=>setLink({...link,label:event.target.value})}/>
      </div>
      <div className="link-form-actions">
        <button type="submit" className="link-form-apply">Apply</button>
        {link.value&&<button type="button" title="Remove link" aria-label="Remove link" onClick={unlinkActive}><LinkBreak size={16}/></button>}
        <button type="button" aria-label="Close" onClick={()=>setLink(null)}><X size={16}/></button>
      </div>
    </form>,document.body)}
  </div>;
}
