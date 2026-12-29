import {useEffect, useLayoutEffect, useRef, useState, type ReactNode, type KeyboardEvent} from "react";
import {createPortal} from "react-dom";
import "./floating.css";

export type PopupAnchor = {x:number;y:number;rect?:DOMRect};

export function FloatingPanel({anchor,children,onClose,className="",width=240,role="menu",label,keyboard=true,preserveFocus=false}:{
  anchor:PopupAnchor;children:ReactNode;onClose:()=>void;className?:string;width?:number;role?:string;label:string;keyboard?:boolean;preserveFocus?:boolean;
}) {
  const ref=useRef<HTMLDivElement>(null);
  const closeRef=useRef(onClose);
  closeRef.current=onClose;
  const [style,setStyle]=useState({left:0,top:0,maxHeight:0,visibility:"hidden" as "hidden"|"visible"});
  useLayoutEffect(()=>{
    const place=()=>{
      const panel=ref.current;
      if(!panel)return;
      const margin=10,gap=6;
      const viewportWidth=document.documentElement.clientWidth;
      const viewportHeight=document.documentElement.clientHeight;
      const rect=anchor.rect;
      const naturalHeight=panel.scrollHeight+2;
      const below=viewportHeight-(rect?.bottom??anchor.y)-gap-margin;
      const above=(rect?.top??anchor.y)-gap-margin;
      const opensAbove=below<naturalHeight&&above>below;
      const sideSpace=opensAbove?above:below;
      const available=role==="dialog"?viewportHeight-margin*2:Math.max(64,Math.min(viewportHeight-margin*2,sideSpace));
      const height=Math.min(naturalHeight,available);
      const actualWidth=panel.offsetWidth;
      const preferredLeft=rect&&rect.right+actualWidth>viewportWidth?rect.right-actualWidth:rect?.left??anchor.x;
      setStyle({left:Math.max(margin,Math.min(preferredLeft,viewportWidth-actualWidth-margin)),
        top:Math.max(margin,Math.min(opensAbove?(rect?.top??anchor.y)-gap-height:(rect?.bottom??anchor.y)+gap,viewportHeight-height-margin)),
        maxHeight:available,visibility:"visible"});
    };
    place();
    const dismiss=()=>closeRef.current();
    window.addEventListener("resize",dismiss);
    return()=>window.removeEventListener("resize",dismiss);
  },[anchor,width,role]);
  useEffect(()=>{
    if(keyboard&&!preserveFocus)ref.current?.querySelector<HTMLButtonElement>('button[aria-selected="true"],button:not(:disabled)')?.focus({preventScroll:true});
    const pointer=(event:PointerEvent)=>{
      if(!ref.current?.contains(event.target as Node))closeRef.current();
    };
    const esc=(event:globalThis.KeyboardEvent)=>{
      if(event.key==="Escape"){event.preventDefault();event.stopImmediatePropagation();closeRef.current();}
    };
    const scroll=(event:Event)=>{
      if(!ref.current?.contains(event.target as Node))closeRef.current();
    };
    document.addEventListener("pointerdown",pointer,true);
    document.addEventListener("keydown",esc,true);
    document.addEventListener("scroll",scroll,true);
    return()=>{document.removeEventListener("pointerdown",pointer,true);document.removeEventListener("keydown",esc,true);document.removeEventListener("scroll",scroll,true);};
  },[]);
  const navigate=(event:KeyboardEvent<HTMLDivElement>)=>{
    if(!keyboard||!["ArrowDown","ArrowUp","Home","End"].includes(event.key))return;
    const buttons=Array.from(ref.current?.querySelectorAll<HTMLButtonElement>('button:not(:disabled)')??[]);
    if(!buttons.length)return;
    event.preventDefault();event.stopPropagation();
    const index=buttons.indexOf(document.activeElement as HTMLButtonElement);
    const next=event.key==="Home"?0:event.key==="End"?buttons.length-1:event.key==="ArrowDown"?(index+1)%buttons.length:(index<=0?buttons.length-1:index-1);
    buttons[next].focus();
  };
  return createPortal(<div ref={ref} role={role} aria-label={label} className={"floating-panel "+className} style={{...style,width,maxWidth:"calc(100vw - 20px)"}}
    onKeyDown={navigate} onContextMenu={event=>{event.preventDefault();event.stopPropagation();}} onMouseDown={preserveFocus?event=>event.preventDefault():undefined}>
    {children}
  </div>,document.body);
}
