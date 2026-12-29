import {useEffect, useLayoutEffect, useRef, useState} from "react";
import {createPortal} from "react-dom";
import {motion} from "motion/react";
import type {Icon} from "@phosphor-icons/react";

export type ContextAction = {label:string;icon:Icon;run:()=>void;danger?:boolean;disabled?:boolean;shortcut?:string;divider?:boolean};

export function ContextMenu({x,y,actions,close}:{x:number;y:number;actions:ContextAction[];close:()=>void}) {
  const ref=useRef<HTMLDivElement>(null);
  const [position,setPosition]=useState({left:x,top:y});
  useLayoutEffect(()=>{
    if(!ref.current)return;
    const {offsetWidth,offsetHeight}=ref.current;
    setPosition({left:Math.max(8,Math.min(x,window.innerWidth-offsetWidth-8)),top:Math.max(8,Math.min(y,window.innerHeight-offsetHeight-8))});
  },[x,y,actions.length]);
  useEffect(()=>{
    const dismiss=(event:PointerEvent)=>{if(!ref.current?.contains(event.target as Node))close();};
    const key=(event:KeyboardEvent)=>{if(event.key==="Escape"){event.preventDefault();close();}};
    const resize=()=>close();
    document.addEventListener("pointerdown",dismiss,true);
    document.addEventListener("keydown",key);
    window.addEventListener("resize",resize);
    return()=>{document.removeEventListener("pointerdown",dismiss,true);document.removeEventListener("keydown",key);window.removeEventListener("resize",resize);};
  },[close]);
  return createPortal(<motion.div ref={ref} className="plico-context-menu" style={position} role="menu" aria-label="Context actions"
    initial={{opacity:0,scale:.94,y:-4}} animate={{opacity:1,scale:1,y:0}} transition={{type:"spring",stiffness:480,damping:31}}
    onContextMenu={event=>{event.preventDefault();event.stopPropagation();}} onMouseDown={event=>event.preventDefault()}>
    {actions.map(action=><button key={action.label} type="button" role="menuitem" disabled={action.disabled} className={(action.danger?"danger ":"")+(action.divider?"context-divider":"")} onClick={()=>{close();action.run();}}>
      <action.icon size={18}/><span>{action.label}</span>{action.shortcut&&<kbd>{action.shortcut}</kbd>}
    </button>)}
  </motion.div>,document.body);
}

export async function pasteFromClipboard(target:HTMLElement,plain=false) {
  const data=new DataTransfer();
  if(!plain&&navigator.clipboard.read){
    try{
      for(const item of await navigator.clipboard.read()){
        for(const type of item.types){
          if(type==="text/plain"||type==="text/html")data.setData(type,await (await item.getType(type)).text());
          else if(type.startsWith("image/"))data.items.add(new File([await item.getType(type)],"clipboard."+type.split("/")[1],{type}));
        }
      }
    }catch{data.setData("text/plain",await navigator.clipboard.readText());}
  }else data.setData("text/plain",await navigator.clipboard.readText());
  if(target instanceof HTMLInputElement||target instanceof HTMLTextAreaElement){
    target.focus();
    document.execCommand("insertText",false,data.getData("text/plain"));
  }else target.dispatchEvent(new ClipboardEvent("paste",{bubbles:true,cancelable:true,clipboardData:data}));
}
