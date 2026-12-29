import type {Icon} from "@phosphor-icons/react";
import {FloatingPanel,type PopupAnchor} from "./FloatingPanel";

export type ContextAction = {label:string;icon:Icon;run:()=>void;danger?:boolean;disabled?:boolean;shortcut?:string;divider?:boolean};

export function ContextMenu({x,y,anchor,actions,close}:{x:number;y:number;anchor?:PopupAnchor;actions:ContextAction[];close:()=>void}) {
  return <FloatingPanel anchor={anchor??{x,y}} label="Context actions" onClose={close} className="plico-context-menu" preserveFocus>
    {actions.map(action=><button key={action.label} type="button" role="menuitem" disabled={action.disabled} className={(action.danger?"danger ":"")+(action.divider?"context-divider":"")} onClick={()=>{close();action.run();}}>
      <action.icon size={18}/><span>{action.label}</span>{action.shortcut&&<kbd>{action.shortcut}</kbd>}
    </button>)}
  </FloatingPanel>;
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
