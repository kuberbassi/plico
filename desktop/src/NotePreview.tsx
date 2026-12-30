import {memo,type ReactNode} from "react";
import {CheckSquare,Square,Quotes} from "@phosphor-icons/react";
import {detectLinkSite,prettyLinkLabel,type LinkSite} from "./smartLinks";

type Line={kind:"heading"|"task"|"bullet"|"quote"|"code"|"embed"|"text";text:string;checked?:boolean;site?:LinkSite};
type PreviewBlock={type:"line";line:Line}|{type:"table";headers:string[];rows:string[][]};

function firstLinkSite(text:string):LinkSite|undefined {
  const mdLink=/\[[^\]]+\]\(((?:https?:\/\/|attachment:)[^)]+)\)/.exec(text);
  if(mdLink)return detectLinkSite(mdLink[1]);
  const bareUrl=/https?:\/\/[^\s)]+/.exec(text);
  if(bareUrl)return detectLinkSite(bareUrl[0]);
  return undefined;
}

function splitTableRow(line:string):string[] {
  return line.trim().replace(/^\|/,"").replace(/\|$/,"").split("|").map(cell=>cell.trim());
}

function isTableSeparator(line:string):boolean {
  const t=line.trim();
  if(!t.includes("-"))return false;
  const cells=splitTableRow(t);
  return cells.length>=2 && cells.every(c=>/^:?-{2,}:?$/.test(c));
}

function previewBlocks(markdown:string):PreviewBlock[] {
  const blocks:PreviewBlock[]=[];
  const rawLines=markdown.slice(0,3000).split(/\r?\n/);
  let fenced=false;
  let lineCount=0;
  for(let i=0;i<rawLines.length;i++){
    if(lineCount>=4)break;
    const line=rawLines[i].trim();
    const embedMatch=/^:::embed\s+\{([^}]*)\}\s*:::$/.exec(line);
    if(embedMatch){
      const titleMatch=/\btitle="([^"]+)"/.exec(embedMatch[1]);
      const urlMatch=/\burl="([^"]+)"/.exec(embedMatch[1]);
      const url=urlMatch?.[1]||"";
      const label=titleMatch?.[1]||(url?prettyLinkLabel(url):"Embedded link");
      blocks.push({type:"line",line:{kind:"embed",text:label,site:url?detectLinkSite(url):"web"}});
      lineCount++;
      continue;
    }
    if(!line||/^<\/?aside\b[^>]*>$/i.test(line)||/^[-*_]{3,}$/.test(line))continue;
    if(line.startsWith(":::")){
      const singleLine=/^:::(?:info|information|tip|hint|warning|warn|caution|danger|alert|important|note|callout|none|plain)\s+(.+?)\s*:::$/i.exec(line);
      if(singleLine){
        blocks.push({type:"line",line:{kind:"quote",text:singleLine[1].trim(),site:firstLinkSite(singleLine[1])}});
        lineCount++;
      }
      continue;
    }
    if(/^(?:\u0060{3,}|~{3,})/.test(line)){fenced=!fenced;continue;}
    // Detect contiguous Markdown pipe table block
    if(!fenced && line.includes("|") && i+1<rawLines.length && isTableSeparator(rawLines[i+1])){
      const headers=splitTableRow(line).slice(0,4);
      if(headers.length>=2){
        const rows:string[][]=[];
        let j=i+2;
        while(j<rawLines.length && rows.length<3){
          const rowLine=rawLines[j].trim();
          if(!rowLine || !rowLine.includes("|"))break;
          const cells=splitTableRow(rowLine).slice(0,headers.length);
          while(cells.length<headers.length)cells.push("");
          rows.push(cells);
          j++;
        }
        blocks.push({type:"table",headers,rows});
        i=j-1;
        lineCount+=Math.min(4,1+rows.length);
        continue;
      }
    }
    if(/^\|?\s*:?-{3,}/.test(line))continue;
    const task=/^[-*+]\s+\[([ xX])\]\s*(.*)$/.exec(line);
    const heading=/^#{1,6}\s+(.+)$/.exec(line);
    const bullet=/^(?:[-*+]|\d+[.)])\s+(.+)$/.exec(line);
    const quote=/^>\s?(.*)$/.exec(line);
    if(fenced)blocks.push({type:"line",line:{kind:"code",text:line}});
    else if(task)blocks.push({type:"line",line:{kind:"task",text:task[2],checked:task[1].toLowerCase()==="x",site:firstLinkSite(task[2])}});
    else if(heading)blocks.push({type:"line",line:{kind:"heading",text:heading[1],site:firstLinkSite(heading[1])}});
    else if(bullet)blocks.push({type:"line",line:{kind:"bullet",text:bullet[1],site:firstLinkSite(bullet[1])}});
    else if(quote)blocks.push({type:"line",line:{kind:"quote",text:quote[1],site:firstLinkSite(quote[1])}});
    else {
      const cleaned=line.replace(/^\||\|$/g,"").replace(/\s*\|\s*/g,"  \u00b7  ");
      blocks.push({type:"line",line:{kind:"text",text:cleaned,site:firstLinkSite(cleaned)}});
    }
    lineCount++;
  }
  return blocks;
}

function cleanPreviewText(raw:string):string {
  return raw
    .replace(/&amp;/g,"&")
    .replace(/<\/?(?:span|mark|aside|div|u|sub|sup)\b[^>]*>/gi,"")
    .replace(/\\([_*\[\]()~`#+\-|])/g,"$1")
    .replace(/!\[([^\]]*)\]\([^)]+\)/g,(_,label)=>label||"Image")
    .replace(/\[([^\]]+)\]\([^)]+\)/g,"$1")
    .replace(/https?:\/\/[^\s)]+/g,url=>prettyLinkLabel(url));
}

function inline(text:string):ReactNode[] {
  const stripped=cleanPreviewText(text);
  const pattern=/(\*\*[^*]+\*\*|__[^_]+__|~~[^~]+~~|==[^=]+==|\u0060[^\u0060]+\u0060|\*[^*]+\*|_[^_]+_)/g;
  return stripped.split(pattern).filter(Boolean).map((part,index)=>{
    if(/^(\*\*|__)/.test(part))return <b key={index}>{part.slice(2,-2)}</b>;
    if(part.startsWith("~~"))return <s key={index}>{part.slice(2,-2)}</s>;
    if(part.startsWith("=="))return <mark key={index}>{part.slice(2,-2)}</mark>;
    if(part.startsWith("\u0060"))return <code key={index}>{part.slice(1,-1)}</code>;
    if(part.startsWith("*")||part.startsWith("_"))return <i key={index}>{part.slice(1,-1)}</i>;
    return part;
  });
}

export const NotePreview=memo(function NotePreview({body}:{body:string}){
  const blocks=previewBlocks(body);
  if(!blocks.length)return <span className="note-preview-empty">Empty note</span>;
  return <span className="note-preview">
    {blocks.map((block,index)=>{
      if(block.type==="table"){
        const cols=`repeat(${block.headers.length}, minmax(0, 1fr))`;
        return <span key={index} className="preview-table" aria-label="Table preview">
          <span className="preview-table-row preview-table-header" style={{gridTemplateColumns:cols}}>
            {block.headers.map((h,ci)=><span key={ci} className="preview-table-cell">{cleanPreviewText(h)||"\u00a0"}</span>)}
          </span>
          {block.rows.map((row,ri)=><span key={ri} className="preview-table-row" style={{gridTemplateColumns:cols}}>
            {row.map((cell,ci)=><span key={ci} className="preview-table-cell">{cleanPreviewText(cell)||"\u00a0"}</span>)}
          </span>)}
        </span>;
      }
      const line=block.line;
      return <span key={index} className={`preview-line preview-${line.kind} ${line.checked?"preview-done":""}`}>
        {line.kind==="task"&&(line.checked?<CheckSquare size={14}/>:<Square size={14}/>)}
        {line.kind==="bullet"&&!line.site&&<span className="preview-bullet-dot"/>}
        {line.kind==="quote"&&!line.site&&<Quotes size={13}/>}
        {line.site&&<span className="link-popover-site preview-site-icon" data-link-site={line.site} aria-hidden="true"/>}
        <span>{inline(line.text)}</span>
      </span>;
    })}
  </span>;
});
