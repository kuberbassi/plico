import {memo,type ReactNode} from "react";
import {CheckSquare,Square,Quotes} from "@phosphor-icons/react";
import {detectLinkSite,prettyLinkLabel,type LinkSite} from "./smartLinks";

type Line={kind:"heading"|"task"|"bullet"|"quote"|"code"|"embed"|"text";text:string;checked?:boolean;site?:LinkSite};

function firstLinkSite(text:string):LinkSite|undefined {
  const mdLink=/\[[^\]]+\]\(((?:https?:\/\/|attachment:)[^)]+)\)/.exec(text);
  if(mdLink)return detectLinkSite(mdLink[1]);
  const bareUrl=/https?:\/\/[^\s)]+/.exec(text);
  if(bareUrl)return detectLinkSite(bareUrl[0]);
  return undefined;
}

function previewLines(markdown:string):Line[] {
  const lines:Line[]=[];
  let fenced=false;
  for(const source of markdown.slice(0,2400).split(/\r?\n/)){
    const line=source.trim();
    const embedMatch=/^:::embed\s+\{([^}]*)\}\s*:::$/.exec(line);
    if(embedMatch){
      const titleMatch=/\btitle="([^"]+)"/.exec(embedMatch[1]);
      const urlMatch=/\burl="([^"]+)"/.exec(embedMatch[1]);
      const url=urlMatch?.[1]||"";
      const label=titleMatch?.[1]||(url?prettyLinkLabel(url):"Embedded link");
      lines.push({kind:"embed",text:label,site:url?detectLinkSite(url):"web"});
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
    else if(task)lines.push({kind:"task",text:task[2],checked:task[1].toLowerCase()==="x",site:firstLinkSite(task[2])});
    else if(heading)lines.push({kind:"heading",text:heading[1],site:firstLinkSite(heading[1])});
    else if(bullet)lines.push({kind:"bullet",text:bullet[1],site:firstLinkSite(bullet[1])});
    else if(quote)lines.push({kind:"quote",text:quote[1],site:firstLinkSite(quote[1])});
    else {
      const cleaned=line.replace(/^\||\|$/g,"").replace(/\s*\|\s*/g,"  \u00b7  ");
      lines.push({kind:"text",text:cleaned,site:firstLinkSite(cleaned)});
    }
    if(lines.length>=4)break;
  }
  return lines;
}

function cleanPreviewText(raw:string):string {
  return raw
    .replace(/&amp;/g,"&")
    .replace(/<\/?(?:span|mark|aside|div|u|sub|sup)\b[^>]*>/gi,"")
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
      {line.kind==="bullet"&&!line.site&&<span className="preview-bullet-dot"/>}
      {line.kind==="quote"&&!line.site&&<Quotes size={13}/>}
      {line.site&&<span className="link-popover-site preview-site-icon" data-link-site={line.site} aria-hidden="true"/>}
      <span>{inline(line.text)}</span>
    </span>)}
  </span>;
});
