import {useEffect, useRef, useState} from "react";
import {createRoot} from "react-dom/client";
import {RichEditor, type EditorServices, type RichEditorApi, type EditorAction} from "./RichEditor";
import "./fonts.css";
import "./embedded.css";

type NativeBridge = {
  ready: () => void;
  changed: (markdown: string) => void;
  attach: (name: string, data: string) => string;
  attachment: (name: string) => string;
  linkPreview?: (url: string) => string;
  requestFile: () => void;
  requestClipboardImage: () => void;
  openLink: (href: string, label: string) => void;
  reformat: () => void;
  report: (message: string) => void;
  focusChanged: (focused: boolean) => void;
  rendered: () => void;
  tableChanged?: (active:boolean)=>void;
  marksChanged?: (marksJson:string)=>void;
  selectionChanged?: (hasSelection:boolean)=>void;
  activeLinkChanged?: (linkJson:string)=>void;
};
type EmbeddedApi = {
  receive: (markdown: string, dark: boolean, docId?: string) => void;
  insertAttachment: (name: string, mime: string, label: string) => void;
  command: (action: EditorAction) => void;
  toolbarVisible: (visible: boolean) => void;
  getSelectionText: () => string;
  flush: () => void;
};
declare global {
  interface Window { PlicoNative?: NativeBridge; plicoEditor?: EmbeddedApi }
}
const bridge=window.PlicoNative;
function unwrap(response:string) {
  const data=JSON.parse(response) as {ok:boolean;value:string;error?:string};
  if(!data.ok)throw new Error(data.error??"Attachment unavailable");
  return data.value;
}
const services:EditorServices={
  attach:async(name,data)=>unwrap(bridge!.attach(name,data)),
  attachment:async name=>unwrap(bridge!.attachment(name)),
  fetchPreview:async url=>JSON.parse(unwrap(bridge!.linkPreview!(url))),
  requestFile:()=>bridge?.requestFile(),
  requestClipboardImage:()=>bridge?.requestClipboardImage(),
  openLink:(href,label)=>bridge?.openLink(href,label??""),
  report:error=>bridge?.report(error instanceof Error?error.message:String(error)),
};

function EmbeddedEditor() {
  const [documentState,setDocumentState]=useState({docId:"__init__",value:"",revision:0});
  const [editorReady,setEditorReady]=useState(false);
  const editorApi=useRef<RichEditorApi|null>(null);
  useEffect(()=>{
    window.plicoEditor={
      receive:(markdown,dark,docId)=>{
        document.documentElement.classList.toggle("dark",dark);
        document.documentElement.classList.toggle("light",!dark);
        setDocumentState(previous=>{
          const nextId=docId??previous.docId;
          if(nextId!==previous.docId){
            // Switching notes: flush previous, scroll cleanly to top, then remount with fresh history.
            editorApi.current?.flush();
            window.scrollTo(0, 0);
            document.documentElement.scrollTop = 0;
            document.body.scrollTop = 0;
            return {docId:nextId,value:markdown,revision:previous.revision+1};
          }
          return {docId:nextId,value:markdown,revision:previous.revision+1};
        });
      },
      insertAttachment:(name,mime,label)=>editorApi.current?.insertAttachment(name,mime,label),
      command:action=>editorApi.current?.command(action),
      toolbarVisible:visible=>document.documentElement.classList.toggle("native-toolbar",visible),
      getSelectionText:()=>editorApi.current?.getSelectionText()??"",
      flush:()=>editorApi.current?.flush(),
    };
    bridge?.ready();
    return()=>{delete window.plicoEditor;};
  },[]);
  useEffect(()=>{
    window.scrollTo(0, 0);
  },[documentState.docId]);
  useEffect(()=>{
    if(!editorReady||documentState.revision===0)return;
    let second:number|undefined;
    const first=requestAnimationFrame(()=>{second=requestAnimationFrame(()=>bridge?.rendered?.());});
    return()=>{cancelAnimationFrame(first);if(second!==undefined)cancelAnimationFrame(second);};
  },[editorReady,documentState.revision]);
  return <RichEditor key={documentState.docId} value={documentState.value} services={services} onChange={markdown=>{
    setDocumentState(previous=>({...previous,value:markdown}));bridge?.changed(markdown);
  }} onReady={api=>{editorApi.current=api;setEditorReady(true);}} onFocusChange={focused=>bridge?.focusChanged?.(focused)} onTableChange={active=>bridge?.tableChanged?.(active)} onMarksChange={marks=>bridge?.marksChanged?.(JSON.stringify(marks))} onSelectionActiveChange={active=>bridge?.selectionChanged?.(active)} onActiveLinkChange={info=>bridge?.activeLinkChanged?.(info?JSON.stringify(info):"")} onReformat={()=>bridge?.reformat()}/>;
}

createRoot(document.getElementById("root")!).render(<EmbeddedEditor/>);
