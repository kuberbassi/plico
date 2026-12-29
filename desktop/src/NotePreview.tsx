import {memo,type ReactNode} from "react";
import {CheckSquare,Square,Quotes} from "@phosphor-icons/react";
import {prettyLinkLabel} from "./smartLinks";

type Line={kind:"heading"|"task"|"bullet"|"quote"|"code"|"text";text:string;checked?:boolean};

function previewLines(markdown:string):Line[] {
  const lines:Line[]=[];
  let fenced=false;
  for(const source of markdown.slice(0,2400).split(/\r?\n/)){
    const line=source.trim();
    const embedMatch=/^:::embed\s+\{([^}]*)\}\s*:::$/.exec(line);
    if(embedMatch){
      const titleMatch=/\btitle="([^"]+)"/.exec(embedMatch[1]);
      const urlMatch=/\burl="([^"]+)"/.exec(embedMatch[1]);
      const label=titleMatch?.[1]||(urlMatch?.[1]?prettyLinkLabel(urlMatch[1]):"Embedded link");
      lines.push({kind:"text",text:label});
      if(lines.length>=4)break;
      continue;
    }
    if(!line||/^:::[\w-]*/.test(line)||/^<\/?aside\b[^>]*>$/i.test(line)||/^[-*_]{3,}$/.test(line))continue;
    if(/^(?:\u0060{3,}|~{3,})/.test(line)){fenced=!fenced;continue;}
    if(/^\|?\s*:?-{3,}/.test(line))continue;
    const task=/^[-*+]\s+\[([ xX])\]\s*(.*)$/.exec(line);
    const heading=/^#{1,6}\s+(.+)$/.exec(line);
    const bullet=/^(?:[-*+]|\d+[.)])\s+(.+)$/.exec(line);
    const quote=/^>\s?(.*)$/.exec(line);
    if(fenced)lines.push({kind:"code",text:line});
    else if(task)lines.push({kind:"task",text:task[2],checked:task[1].toLowerCase()==="x"});
    else if(heading)lines.push({kind:"heading",text:heading[1]});
    else if(bullet)lines.push({kind:"bullet",text:bullet[1]});
    else if(quote)lines.push({kind:"quote",text:quote[1]});
    else lines.push({kind:"text",text:line.replace(/^\||\|$/g,"").replace(/\s*\|\s*/g,"  \u00b7  ")});
    if(lines.length>=4)break;
  }
  return lines;
}

function cleanPreviewText(raw:string):string {
  return raw
    .replace(/&amp;/g,"&")
    .replace(/\\([_*\[\]()~`#+\-])/g,"$1")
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
  const lines=previewLines(body);
  if(!lines.length)return <span className="note-preview-empty">Empty note</span>;
  return <span className="note-preview">
    {lines.map((line,index)=><span key={index} className={`preview-line preview-${line.kind} ${line.checked?"preview-done":""}`}>
      {line.kind==="task"&&(line.checked?<CheckSquare size={14}/>:<Square size={14}/>)}
      {line.kind==="bullet"&&<span className="preview-bullet-dot"/>}
      {line.kind==="quote"&&<Quotes size={13}/>}
      <span>{inline(line.text)}</span>
    </span>)}
  </span>;
});
