import {useEffect, useMemo, useRef, useState, lazy, Suspense, type ReactNode, type MouseEvent} from "react";
import {motion, LayoutGroup, MotionConfig} from "motion/react";
import {FloatingPanel,type PopupAnchor} from "./FloatingPanel";
import {DateTimeField,SelectField} from "./ReminderFields";
import {NotePreview} from "./NotePreview";
import {ContextMenu,pasteFromClipboard,type ContextAction} from "./ContextMenu";
import {DesktopUpdateCard} from "./DesktopUpdateCard";
import {createRoot} from "react-dom/client";
import {invoke} from "@tauri-apps/api/core";
import {listen} from "@tauri-apps/api/event";
import {openUrl} from "@tauri-apps/plugin-opener";
import {
  Archive as ArchiveBox, ArrowLeft, ArrowSquareOut, Bell, BookOpenText, CaretDown, CaretRight,
  CheckCircle, CheckSquare, Clock, Cloud, DotsThree, DownloadSimple, EnvelopeSimple, FileText, Folder,
  FolderPlus, Gear, GithubLogo, Globe, ListChecks, MagnifyingGlass, Plus, ShieldCheck, SidebarSimple, Star, TextAlignLeft,
  TextAa, Trash, UploadSimple, X, Copy, Scissors, ClipboardText, SelectionAll, ArrowCounterClockwise, Monitor, Sun, Moon,
} from "@phosphor-icons/react";
import type {EditorServices} from "./RichEditor";
const RichEditor=lazy(()=>import("./RichEditor").then(module=>({default:module.RichEditor})));
import "./fonts.css";
import "./style.css";
import "./editor.css";
import "./theme.css";

type Kind = "note" | "todo" | "folder";
type Item = {
  id: string; kind: Kind; title: string; body: string; folderId: string | null;
  folderOrder?: number | null;
  favorite: boolean; archived: boolean; completed: boolean; reminderAt: number | null;
  repeatMinutes: number | null; repeatUntil: number | null; createdAt: number;
  updatedAt: number; openedAt: number | null; deleted?: boolean; trashedAt?: number | null;
};
type ThemeMode = "system" | "light" | "dark";
type SettingsData = {geminiConfigured: boolean; geminiModel: string; driveConnected: boolean; driveOAuthConfigured?:boolean; lastSync: string | null};
type ModalState = {kind: "settings" | "folder"} | {kind: "reminder" | "move" | "delete" | "rename"; id: string} |
  {kind: "revision"; id: string; original: string; proposed: string};
type MenuState = {kind: "add" | "item" | "ai"; id?: string; anchor:PopupAnchor};

async function core<T>(op: string, args: Record<string, unknown> = {}): Promise<T> {
  const response = await invoke<{ok:boolean;value:T;error:string}>("core_call", {request:{op,args}});
  if (!response.ok) throw new Error(response.error);
  return response.value;
}

const titleOf = (item:Item) => item.title.trim() || `Untitled ${item.kind}`;
const shortDate=new Intl.DateTimeFormat(undefined,{month:"short",day:"numeric"});
const dateLabel = (ms:number) => shortDate.format(ms);
const countLabel=(count:number,singular:string)=>`${count} ${singular}${count===1?"":"s"}`;
const formatDateTime = (ms:number) => {
  const date = new Date(ms);
  return new Date(ms-date.getTimezoneOffset()*60000).toISOString().slice(0,16);
};
const nav = [
  {id:"all", label:"All items", icon:BookOpenText},
  {id:"notes", label:"Notes", icon:FileText},
  {id:"todos", label:"Todos", icon:ListChecks},
  {id:"favorites", label:"Favourites", icon:Star},
  {id:"recent", label:"Recent", icon:Clock},
  {id:"archive", label:"Archive", icon:ArchiveBox},
  {id:"bin",label:"Bin",icon:Trash},
];

function download(name:string, blob:Blob) {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = name;
  anchor.click();
  setTimeout(()=>URL.revokeObjectURL(url),1000);
}

function App() {
  const [items,setItems] = useState<Item[]>([]);
  const [view,setView] = useState(()=>localStorage.getItem("plico-view")||"all");
  const [selected,setSelected] = useState<string|null>(()=>localStorage.getItem("plico-selected")||null);
  const [query,setQuery] = useState("");
  const [results,setResults] = useState<Item[]>([]);
  const [settings,setSettings] = useState<SettingsData|null>(null);
  const [updateReady,setUpdateReady] = useState(false);
  const [modal,setModal] = useState<ModalState|null>(null);
  const [menu,setMenu] = useState<MenuState|null>(null);
  const [context,setContext]=useState<{x:number;y:number;actions:ContextAction[]}|null>(null);
  const [notice,setNotice] = useState("");
  const [showNav,setShowNav] = useState(()=>localStorage.getItem("plico-rail")!=="compact");
  const [themeMode,setThemeMode] = useState<ThemeMode>(()=>{const saved=localStorage.getItem("plico-theme");return saved==="light"||saved==="dark"?saved:"system";});
  const [systemDark,setSystemDark] = useState(()=>window.matchMedia("(prefers-color-scheme: dark)").matches);
  const effectiveTheme = themeMode==="system"?(systemDark?"dark":"light"):themeMode;
  useEffect(()=>{
    const media=window.matchMedia("(prefers-color-scheme: dark)");
    const listener=(event:MediaQueryListEvent)=>setSystemDark(event.matches);
    media.addEventListener("change",listener);
    return()=>media.removeEventListener("change",listener);
  },[]);
  useEffect(()=>{
    if(themeMode==="system"){delete document.documentElement.dataset.theme;localStorage.removeItem("plico-theme");}
    else{document.documentElement.dataset.theme=themeMode;localStorage.setItem("plico-theme",themeMode);}
    void invoke("set_window_theme",{theme:themeMode}).catch(()=>{});
  },[themeMode]);
  const [syncing,setSyncing] = useState(false);
  const [aiBusy,setAiBusy] = useState<string|null>(null);
  const [focusTodo,setFocusTodo] = useState<string|null>(null);
  const [focusTitle,setFocusTitle] = useState(false);
  const [collapsed,setCollapsed] = useState<Set<string>>(new Set());
  const search = useRef<HTMLInputElement>(null);
  const noteTitle = useRef<HTMLInputElement>(null);
  const todoInputs = useRef(new Map<string,HTMLInputElement>());
  const queue = useRef(Promise.resolve());
  const editGeneration=useRef(0);
  const pendingEdits=useRef(new Map<string,Partial<Item>>());
  const saveTimer=useRef<ReturnType<typeof setTimeout>|null>(null);
  const busy=useRef(0);
  const backgroundState=useRef({modal:false,busy:false});
  backgroundState.current={modal:!!modal,busy:!!aiBusy||syncing};
  const trayActionRef=useRef<(action:string)=>void>(()=>{});
  useEffect(()=>{
    localStorage.setItem("plico-view",view);
    localStorage.setItem("plico-selected",selected??"");
    localStorage.setItem("plico-rail",showNav?"expanded":"compact");
  },[view,selected,showNav]);
  const activeItem = items.find(item=>item.id===selected&&!item.trashedAt);
  const folders = useMemo(()=>items.filter(item=>item.kind==="folder"&&!item.archived)
    .sort((a,b)=>(a.folderOrder??a.createdAt)-(b.folderOrder??b.createdAt)||a.createdAt-b.createdAt||a.id.localeCompare(b.id)),[items]);
  const currentFolder = folders.find(folder=>folder.id===view);
  const modalItem = modal&&"id" in modal?items.find(item=>item.id===modal.id):undefined;
  const menuItem = items.find(item=>item.id===menu?.id);
  const report = (error:unknown) => setNotice(error instanceof Error?error.message:String(error));

  const enqueue=(id:string,patch:Partial<Item>)=>{
    queue.current=queue.current.then(async()=>{await core("patch",{id,patch});})
      .catch(async error=>{report(error);try{setItems(await core<Item[]>("list"));}catch(failure){report(failure);}});
  };
  const flushEdits=()=>{
    if(saveTimer.current){clearTimeout(saveTimer.current);saveTimer.current=null;}
    for(const [id,patch] of pendingEdits.current)enqueue(id,patch);
    pendingEdits.current.clear();
    return queue.current;
  };
  const refresh = async () => {
    const generation=editGeneration.current;
    await flushEdits();
    const [list,config] = await Promise.all([core<Item[]>("list"),core<SettingsData>("settings")]);
    if(generation===editGeneration.current)setItems(list);
    setSettings(config);
  };
  useEffect(()=>{
    refresh().catch(report);
    const reminder = listen<Item>("reminder",event=>{setNotice(`Reminder · ${titleOf(event.payload)}`);refresh().catch(report);});
    const changed = listen("workspace-changed",()=>{if(!document.hidden)refresh().catch(report);});
    const visibility=()=>{if(document.hidden)void flushEdits();else refresh().catch(report);};
    document.addEventListener("visibilitychange",visibility);
    const hidden=listen<number>("workspace-backgrounded",async event=>{
      // Complete any pending editor writes before releasing the renderer.
      await flushEdits();
      if(backgroundState.current.modal||backgroundState.current.busy||busy.current)return;
      await invoke("release_hidden_window",{generation:event.payload}).catch(report);
    });
    const quit=listen("workspace-quit",async()=>{await flushEdits();await invoke("quit_plico").catch(report);});
    const runTrayAction=(action:string|null)=>{
      if(!action)return;
      trayActionRef.current(action);
    };
    const trayEvent=listen<string>("tray-action",event=>{runTrayAction(event.payload);});
    invoke<string|null>("take_pending_tray_action").then(runTrayAction).catch(()=>{});
    return()=>{document.removeEventListener("visibilitychange",visibility);reminder.then(stop=>stop());changed.then(stop=>stop());hidden.then(stop=>stop());quit.then(stop=>stop());trayEvent.then(stop=>stop());};
  },[]);
  useEffect(()=>{
    const CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000;
    const LAST_CHECK_KEY = "plico-last-update-check-ms";
    const run = async () => {
      if (document.hidden) return;
      const last = Number(localStorage.getItem(LAST_CHECK_KEY) || "0");
      if (last && Date.now() - last < CHECK_INTERVAL_MS) return;
      try {
        const res = await invoke<{updateAvailable:boolean}>("check_for_update");
        localStorage.setItem(LAST_CHECK_KEY, String(Date.now()));
        setUpdateReady(res.updateAvailable);
      } catch {
        // Silent background check: ignore offline or unpublished releases.
      }
    };
    const first = setTimeout(()=>{void run();}, 10_000);
    const interval = setInterval(()=>{void run();}, CHECK_INTERVAL_MS);
    return()=>{clearTimeout(first);clearInterval(interval);};
  },[]);
  useEffect(()=>{
    if(!notice)return;
    const timeout = setTimeout(()=>setNotice(""),4500);
    return()=>clearTimeout(timeout);
  },[notice]);
  useEffect(()=>{
    let active = true;
    if(!query.trim()){setResults([]);return;}
    const timeout = setTimeout(async()=>{
      try {
        await flushEdits();
        const found = await core<Item[]>("search",{query});
        if(active)setResults(found);
      }catch(error){if(active)report(error);}
    },120);
    return()=>{active=false;clearTimeout(timeout);};
  },[query,items]);
  useEffect(()=>{
    if(modal?.kind!=="settings")return;
    const timer=setInterval(()=>{if(!document.hidden)core<SettingsData>("settings").then(setSettings).catch(report);},5000);
    return()=>clearInterval(timer);
  },[modal?.kind]);
  useEffect(()=>{
    const keys=(event:KeyboardEvent)=>{
      if((event.ctrlKey||event.metaKey)&&event.key==="k"){
        event.preventDefault();setShowNav(true);requestAnimationFrame(()=>search.current?.focus());
      }
      if(event.key==="Escape"){setMenu(null);setModal(null);}
    };
    window.addEventListener("keydown",keys);
    return()=>window.removeEventListener("keydown",keys);
  },[]);
  useEffect(()=>{
    if(focusTodo){todoInputs.current.get(focusTodo)?.focus();setFocusTodo(null);}
  },[focusTodo,items]);
  useEffect(()=>{
    if(focusTitle&&activeItem){noteTitle.current?.focus();setFocusTitle(false);}
  },[focusTitle,activeItem]);

  const update=(id:string,patch:Partial<Item>)=>{
    editGeneration.current++;
    setItems(previous=>previous.map(item=>item.id===id?{...item,...patch}:item).filter(item=>!item.deleted));
    if(Object.keys(patch).every(key=>key==="title"||key==="body")){
      pendingEdits.current.set(id,{...pendingEdits.current.get(id),...patch});
      if(saveTimer.current)clearTimeout(saveTimer.current);
      saveTimer.current=setTimeout(flushEdits,160);
    }else{void flushEdits();enqueue(id,patch);}
  };
  const changeView=(next:string)=>{void flushEdits();setView(next);setQuery("");setSelected(null);setMenu(null);};
  const select=(item:Item)=>{
    if(item.trashedAt)return;
    setSelected(item.id);setMenu(null);update(item.id,{openedAt:Date.now()});
  };
  const create=async(kind:Kind,title="",folderId=currentFolder?.id??null)=>{
    busy.current++;
    try {
      await flushEdits();
      const item=await core<Item>("create",{kind,title,folderId});
      editGeneration.current++;
      setItems(previous=>[...previous,item]);
      setQuery("");setMenu(null);setModal(null);
      if(kind==="todo"){
        setSelected(null);
        if(!currentFolder&&view!=="all"&&view!=="todos")setView("todos");
        setFocusTodo(item.id);
      }else if(kind==="folder"){
        setView(item.id);setSelected(null);
      }else{
        if(!currentFolder&&view!=="all"&&view!=="notes")setView("notes");
        select(item);setFocusTitle(true);
      }
    }catch(error){report(error);}finally{busy.current--;}
  };
  trayActionRef.current=(action:string)=>{
    if(action==="new-note")void create("note");
    else if(action==="new-todo")void create("todo");
    else if(action==="open-settings")setModal({kind:"settings"});
  };
  const openMenu=(kind:MenuState["kind"],event:MouseEvent<HTMLElement>,id?:string)=>{
    const box=event.currentTarget.getBoundingClientRect();
    setContext(null);setMenu({kind,id,anchor:{x:event.clientX,y:event.clientY,rect:box}});
  };
  const itemContext=(event:MouseEvent<HTMLElement>,id:string)=>{
    event.preventDefault();event.stopPropagation();setContext(null);
    setMenu({kind:"item",id,anchor:{x:event.clientX,y:event.clientY}});
  };
  const workspaceContext=(event:MouseEvent<HTMLElement>)=>{
    event.preventDefault();
    
    const target=event.target as HTMLElement;
    const input=target.closest("input:not([type=checkbox]),textarea") as HTMLInputElement|null;
    if(input){
      input.focus();
      const exec=(command:string)=>()=>{input.focus();document.execCommand(command);};
      setContext({x:event.clientX,y:event.clientY,actions:[
        {label:"Undo",icon:ArrowCounterClockwise,run:exec("undo")},
        {label:"Cut",icon:Scissors,run:exec("cut"),shortcut:"Ctrl X"},
        {label:"Copy",icon:Copy,run:exec("copy"),shortcut:"Ctrl C"},
        {label:"Paste",icon:ClipboardText,run:()=>void pasteFromClipboard(input,true).catch(report),shortcut:"Ctrl V"},
        {label:"Select all",icon:SelectionAll,run:()=>input.select()}
      ]});
    }else setContext({x:event.clientX,y:event.clientY,actions:[
      {label:"New note",icon:FileText,run:()=>void create("note")},
      {label:"New todo",icon:CheckSquare,run:()=>void create("todo")},
      {label:"New folder",icon:FolderPlus,run:()=>setModal({kind:"folder"})},
      {label:"Search",icon:MagnifyingGlass,run:()=>{setShowNav(true);requestAnimationFrame(()=>search.current?.focus());}}
    ]});
  };
  const add=(event:MouseEvent<HTMLButtonElement>)=>{
    if(view==="todos")void create("todo");
    else if(view==="notes")void create("note");
    else openMenu("add",event);
  };
  const sync=async()=>{
    if(syncing)return;
    setSyncing(true);
    try{await flushEdits();await core("sync");await refresh();}
    catch(error){report(error);}finally{setSyncing(false);}
  };
  const reformat=async(item:Item,mode:string)=>{
    setMenu(null);
    if(!settings?.geminiConfigured){setModal({kind:"settings"});return;}
    setAiBusy(item.id);
    try {
      const proposed=await core<string>("gemini",{text:item.body,mode});
      setModal({kind:"revision",id:item.id,original:item.body,proposed});
    }catch(error){report(error);}finally{setAiBusy(null);}
  };
  const tidy=async(item:Item)=>{
    setMenu(null);
    try{const body=await core<string>("format",{text:item.body});update(item.id,{body});}
    catch(error){report(error);}
  };
  const openLink=async(href:string,label?:string)=>{
    try{
      if(href.startsWith("attachment:")){
        const name=href.slice("attachment:".length);
        const data=await core<string>("attachment",{name});
        download(label||name,new Blob([Uint8Array.from(atob(data),char=>char.charCodeAt(0))]));
      }else if(/^(https?:|mailto:)/i.test(href))await openUrl(href);
    }catch(error){report(error);}
  };
  const services:EditorServices={
    attach:async(name,data)=>{busy.current++;try{return await core<string>("attach",{name,data});}finally{busy.current--;}} ,
    attachment:name=>core<string>("attachment",{name}),
    openLink,report,
  };
  const visible=useMemo(()=>(query.trim()&&view!=="bin"?results:items.filter(item=>{
    if(item.kind==="folder")return false;
    if(view==="bin")return !!item.trashedAt&&(!query.trim()||(item.title+" "+item.body).toLowerCase().includes(query.trim().toLowerCase()));
    if(item.trashedAt)return false;
    if(view==="archive")return item.archived;
    if(item.archived)return false;
    if(view==="notes")return item.kind==="note";
    if(view==="todos")return item.kind==="todo";
    if(view==="favorites")return item.favorite;
    if(view==="recent")return item.openedAt!==null;
    if(currentFolder)return item.folderId===currentFolder.id;
    return true;
  })).slice().sort((a,b)=>view==="recent"?(b.openedAt??0)-(a.openedAt??0):b.createdAt-a.createdAt||b.id.localeCompare(a.id)),[query,results,view,items,currentFolder]);
  const viewLabel=query.trim()?"Search results":currentFolder?titleOf(currentFolder):nav.find(entry=>entry.id===view)?.label??"All items";

  const renderFolders=(parent:string|null,depth=0,seen=new Set<string>()):ReactNode=>
    folders.filter(folder=>folder.folderId===parent&&!seen.has(folder.id)).map(folder=>{
      const next=new Set(seen);next.add(folder.id);
      const hasChildren=folders.some(item=>item.folderId===folder.id);
      return <div key={folder.id}>
        <div className={"folder-row "+(view===folder.id?"active":"")} onContextMenu={event=>itemContext(event,folder.id)} style={{paddingLeft:depth*12}}>
          <button className="tree-arrow" aria-label={collapsed.has(folder.id)?"Expand folder":"Collapse folder"} onClick={()=>{
            setCollapsed(old=>{const next=new Set(old);next.has(folder.id)?next.delete(folder.id):next.add(folder.id);return next;});
          }}>{hasChildren?(collapsed.has(folder.id)?<CaretRight size={12}/>:<CaretDown size={12}/>):null}</button>
          <button className="folder-name" title={titleOf(folder)} onClick={()=>changeView(folder.id)}><Folder size={17}/><span>{titleOf(folder)}</span></button>
          <button className="icon small row-options" aria-label="Folder options" onClick={event=>openMenu("item",event,folder.id)}><DotsThree size={19}/></button>
        </div>
        {!collapsed.has(folder.id)&&renderFolders(folder.id,depth+1,next)}
      </div>;
    });

  const renderItem=(item:Item)=>item.kind==="todo"?<motion.div layout="position" layoutId={"entry-"+item.id} initial={{opacity:0,y:-16,scale:.97}} animate={{opacity:1,y:0,scale:1}} transition={{type:"spring",stiffness:400,damping:28}} className={"stack-row todo-row "+(item.completed?"done":"")} key={item.id} onContextMenu={event=>{if(!(event.target instanceof HTMLInputElement)||event.target.type==="checkbox")itemContext(event,item.id);}}>
              <input type="checkbox" className="todo-checkbox" checked={item.completed} aria-label={`Complete ${titleOf(item)}`} onChange={event=>update(item.id,{completed:event.target.checked})}/>
              <input ref={element=>{if(element)todoInputs.current.set(item.id,element);else todoInputs.current.delete(item.id);}} className="todo-title" value={item.title} placeholder="New todo" aria-label="Todo title" onChange={event=>update(item.id,{title:event.target.value})}
                onKeyDown={event=>{if(event.key==="Enter"&&item.title.trim()&&!item.archived&&!query){event.preventDefault();void create("todo","",item.folderId);}}}/>
              {item.reminderAt&&<button className="icon row-action" title="Reminder" onClick={()=>setModal({kind:"reminder",id:item.id})}><Bell size={18} weight="fill"/></button>}
              {item.favorite&&<Star size={16} weight="fill" className="row-star"/>}
              {!!item.body.trim()&&<button className="icon row-action" title="Open todo details" onClick={()=>select(item)}><FileText size={18}/></button>}
              <button className="icon todo-delete" aria-label={`Delete ${titleOf(item)}`} title="Delete todo" onClick={()=>{update(item.id,{deleted:true});setNotice("Todo deleted");}}><Trash size={18}/></button>
              <button className="icon row-options" aria-label="Todo options" onClick={event=>openMenu("item",event,item.id)}><DotsThree size={23}/></button>
            </motion.div>:<motion.div layoutId={"entry-"+item.id} layout="position" whileHover={{y:-3}} whileTap={{scale:.96}} transition={{type:"spring",stiffness:360,damping:26}} key={item.id} className="stack-row note-row note-card" onContextMenu={event=>itemContext(event,item.id)}>
              <button className="note-open" onClick={()=>item.kind==="folder"?changeView(item.id):select(item)} disabled={!!item.trashedAt}><span className="note-card-icon">{item.kind==="folder"?<Folder size={23} weight="duotone"/>:<FileText size={23} weight="duotone"/>}</span><strong>{titleOf(item)}</strong><NotePreview body={item.body}/></button>
              {item.favorite&&<Star size={16} weight="fill" className="row-star"/>}
              <span className="row-date">{item.trashedAt?Math.max(0,Math.ceil((item.trashedAt+15*86400000-Date.now())/86400000))+" days left":dateLabel(item.updatedAt)}</span>
              <button className="icon row-options" aria-label="Item options" onClick={event=>openMenu("item",event,item.id)}><DotsThree size={23}/></button>
            </motion.div>;
  const notes=visible.filter(item=>item.kind==="note");
  const todos=visible.filter(item=>item.kind==="todo");
  const completedCount=todos.filter(item=>item.completed).length;
  const grouped=view==="all"||!!currentFolder||((query||view==="favorites"||view==="recent"||view==="archive")&&notes.length>0&&todos.length>0);
  const canAdd=view!=="archive"&&view!=="bin"&&!query;
  return <MotionConfig reducedMotion="user"><LayoutGroup><main className={"app "+(!showNav?"nav-compact":"")} onContextMenu={workspaceContext}>
    <aside className="sidebar">
      <button className="brand" title="All items" onClick={()=>changeView("all")}><img src="./plico-mark.svg" alt="Plico" width="34" height="34"/><span className="brand-text"><strong>Plico<span className="brand-dot">.</span></strong><span className="brand-tagline">Notes. Todos. Clarity.</span></span></button>
      <div className="sidebar-search">
        <button className="search-icon" aria-label="Search" title="Search (Ctrl K)" onClick={()=>{setShowNav(true);requestAnimationFrame(()=>search.current?.focus());}}><MagnifyingGlass size={19}/></button>
        <input ref={search} aria-label="Search notes and todos" placeholder="Search" value={query} onChange={event=>{setQuery(event.target.value);setSelected(null);}}/>
        {query?<button className="icon small" aria-label="Clear search" onClick={()=>setQuery("")}><X size={15}/></button>:<kbd>Ctrl K</kbd>}
      </div>
      <button className="new-button" title="New item" onClick={event=>openMenu("add",event)}><Plus size={20}/><span>New item</span><CaretDown size={13}/></button>
      <nav className="navigation">{nav.map(({id,label,icon:Icon})=>
        <button key={id} className={"nav-row "+(view===id&&!query?"active":"")} title={label} aria-label={label} onClick={()=>changeView(id)}>
          {view===id&&!query&&<motion.span layoutId="nav-selection" className="nav-selection" transition={{type:"spring",stiffness:420,damping:32}}/>}<Icon size={19}/><span>{label}</span>
          {id==="todos"&&<small>{items.filter(item=>item.kind==="todo"&&!item.archived&&!item.completed).length}</small>}
          {view===id&&!query&&<span className="nav-active-dot" aria-hidden="true"/>}
        </button>
      )}</nav>
      <div className="folder-heading"><span>Folders</span><button className="icon small" title="New folder" onClick={()=>setModal({kind:"folder"})}><FolderPlus size={17}/></button></div>
      <div className="folder-tree">{renderFolders(null)}</div>
      <div className="sidebar-bottom">
        <button className="nav-row" title="Settings" aria-label="Settings" onClick={()=>setModal({kind:"settings"})}><Gear size={19}/><span>Settings</span>{updateReady&&<span className="update-dot" aria-label="Update available"/>}</button>
        <div className="status"><span className="status-dot"/>{settings?.driveConnected?(syncing?"Syncing…":"Drive connected"):"Stored on this device"}</div>
      </div>
    </aside>
    <section className="workspace">
      <div className="workspace-grain" aria-hidden="true"/>
      <header className="topbar">
        <button className="icon" title={showNav?"Compact sidebar":"Expand sidebar"} aria-label="Toggle sidebar" aria-pressed={!showNav} onClick={()=>setShowNav(value=>!value)}><SidebarSimple size={21}/></button>
        {activeItem?<><button className="breadcrumb-button" onClick={()=>setSelected(null)}><ArrowLeft size={16}/>{viewLabel}</button><CaretRight size={13}/><span className="breadcrumb-current">{titleOf(activeItem)}</span></>:<span className="breadcrumb-current">{viewLabel}</span>}
        <div className="topbar-actions">
          {activeItem&&<>
            {activeItem.kind!=="folder"&&<button className="icon" title="Reformat" disabled={aiBusy===activeItem.id} onClick={event=>openMenu("ai",event,activeItem.id)}><TextAlignLeft size={21}/></button>}
            {activeItem.kind==="todo"&&<button className="icon" title="Set reminder" onClick={()=>setModal({kind:"reminder",id:activeItem.id})}><Bell size={20} weight={activeItem.reminderAt?"fill":"regular"}/></button>}
            <button className="icon" title="Favourite" aria-pressed={activeItem.favorite} onClick={()=>update(activeItem.id,{favorite:!activeItem.favorite})}><Star size={20} weight={activeItem.favorite?"fill":"regular"}/></button>
            <button className="icon" title="More actions" onClick={event=>openMenu("item",event,activeItem.id)}><DotsThree size={23}/></button>
          </>}
          {!activeItem&&currentFolder&&<button className="icon" title="Folder options" onClick={event=>openMenu("item",event,currentFolder.id)}><DotsThree size={23}/></button>}
          <button className="icon theme-toggle" title={effectiveTheme==="dark"?"Switch to light mode":"Switch to dark mode"} aria-label={effectiveTheme==="dark"?"Switch to light mode":"Switch to dark mode"} onClick={()=>setThemeMode(effectiveTheme==="dark"?"light":"dark")}>{effectiveTheme==="dark"?<Sun size={20}/>:<Moon size={20}/>}</button>
        </div>
      </header>
      <div className="workspace-scroll">
        {activeItem?<motion.article className="document-page" key={activeItem.id} layoutId={"entry-"+activeItem.id}
          transition={{layout:{type:"spring",stiffness:300,damping:31},opacity:{duration:.22}}} initial={{opacity:0}} animate={{opacity:1}}>
          <div className="document-header">
            {activeItem.kind==="todo"&&<input type="checkbox" className="todo-checkbox title-check" aria-label="Complete todo" checked={activeItem.completed} onChange={event=>update(activeItem.id,{completed:event.target.checked})}/>}
            <input ref={noteTitle} className={"document-title "+(activeItem.completed?"completed":"")} aria-label="Title" value={activeItem.title} placeholder={activeItem.kind==="todo"?"New todo":"Untitled"} onChange={event=>update(activeItem.id,{title:event.target.value})}/>
          </div>
          {activeItem.kind!=="folder"&&<>
            <div className="document-meta"><span>{dateLabel(activeItem.createdAt)}</span><span className="meta-dot"/><span>Saved locally</span>
              {activeItem.reminderAt&&<button onClick={()=>setModal({kind:"reminder",id:activeItem.id})}><Bell size={14}/>{new Date(activeItem.reminderAt).toLocaleString()}</button>}
              {aiBusy===activeItem.id&&<span>Reformatting…</span>}
            </div>
            <Suspense fallback={<div className="editor-loading"/>}><RichEditor key={activeItem.id} value={activeItem.body} onChange={body=>update(activeItem.id,{body})} services={services} onReformat={()=>reformat(activeItem,"format")}/></Suspense>
          </>}
        </motion.article>:<motion.section className={"collection-page "+(view==="todos"?"todos-page":"")} key={viewLabel} initial={{opacity:0,y:12}} animate={{opacity:1,y:0}} transition={{type:"spring",stiffness:340,damping:33}}>
          <div className="page-heading">
            <div><h1>{viewLabel}</h1><p>{grouped?`${countLabel(notes.length,"note")}, ${countLabel(todos.length,"todo")}`:`${visible.length} ${visible.length===1?"item":"items"}`}</p></div>
            {view!=="archive"&&view!=="bin"&&!query&&<button className="primary" onClick={add}><Plus size={18}/> Add</button>}
          </div>
          {currentFolder&&<div className="subfolders">{folders.filter(folder=>folder.folderId===currentFolder.id).map(folder=>
            <button key={folder.id} className="stack-row note-row" onClick={()=>changeView(folder.id)}><Folder size={19}/><span>{titleOf(folder)}</span><CaretRight size={16}/></button>
          )}</div>}
          {grouped?<div className="overview-grid">
            <section className="overview-notes">
              <div className="section-heading"><span className="section-icon notes-icon"><FileText size={20} weight="duotone"/></span><h2>Notes</h2><small>{notes.length}</small>{canAdd&&<button className="icon small" aria-label="Add note" title="Add note" onClick={()=>void create("note")}><Plus size={18}/></button>}</div>
              <div className="notes-grid">{notes.map(renderItem)}</div>
              {notes.length===0&&<button className="empty-card" disabled={!canAdd} onClick={()=>void create("note")}><FileText size={25} weight="duotone"/><strong>No notes yet</strong>{canAdd&&<span>Write a note <Plus size={14}/></span>}</button>}
            </section>
            <section className="overview-todos">
              <div className="section-heading"><span className="section-icon todos-icon"><ListChecks size={20} weight="duotone"/></span><h2>Todos</h2><small>{todos.length}</small>{canAdd&&<button className="icon small" aria-label="Add todo" title="Add todo" onClick={()=>void create("todo")}><Plus size={18}/></button>}</div>
              {todos.length>0&&<div className="task-progress"><div className="task-progress-label"><span>{completedCount} of {todos.length} complete</span><strong>{Math.round(completedCount/todos.length*100)}%</strong></div><div className="progress-track"><motion.div animate={{width:`${completedCount/todos.length*100}%`}} transition={{type:"spring",stiffness:340,damping:35}}/></div></div>}
              <div className="item-stack">{todos.map(renderItem)}</div>
              {canAdd&&<button className="stack-add" onClick={()=>void create("todo")}><Plus size={18}/>Add todo</button>}
              {!todos.length&&!canAdd&&<p className="empty-copy">No todos</p>}
            </section>
          </div>:<div className={"item-stack "+(visible.every(item=>item.kind==="note")&&view!=="todos"?"notes-grid":"")}>
            {visible.map(renderItem)}
            {visible.length===0&&query&&<p className="empty-copy">No matching items</p>}
            {visible.length===0&&view==="archive"&&<p className="empty-copy">Your archive is empty</p>}
            {view==="bin"&&<p className="empty-copy">{visible.length?"Notes are permanently deleted after 15 days.":"Your bin is empty. Deleted notes stay here for 15 days."}</p>}
            {view!=="archive"&&view!=="bin"&&!query&&<button className="stack-add" onClick={add}><Plus size={18}/>{view==="todos"?"Add todo":view==="notes"?"Add note":"Add item"}</button>}
          </div>}
        </motion.section>}
      </div>
    </section>
    {context&&<ContextMenu x={context.x} y={context.y} actions={context.actions} close={()=>setContext(null)}/>}
    {menu&&<FloatingPanel anchor={menu.anchor} onClose={()=>setMenu(null)} label="Workspace actions" className="popover">
        {menu.kind==="add"&&<>
          <button onClick={()=>create("note")}><FileText size={18}/>New note</button>
          <button onClick={()=>create("todo")}><CheckSquare size={18}/>New todo</button>
          <button onClick={()=>{setMenu(null);setModal({kind:"folder"});}}><FolderPlus size={18}/>New folder</button>
        </>}
        {menu.kind==="item"&&menuItem&&menuItem.trashedAt&&<>
          <button onClick={()=>{update(menuItem.id,{trashedAt:null});setMenu(null);}}><ArrowCounterClockwise size={18}/>Restore note</button>
          <button className="danger" onClick={()=>{setModal({kind:"delete",id:menuItem.id});setMenu(null);}}><Trash size={18}/>Delete permanently</button>
        </>}
        {menu.kind==="item"&&menuItem&&!menuItem.trashedAt&&<>
          {menuItem.kind==="note"&&<button onClick={()=>select(menuItem)}><FileText size={18}/>Open note</button>}
          {menuItem.kind==="todo"&&<button onClick={()=>select(menuItem)}><FileText size={18}/>Open details</button>}
          {menuItem.kind==="folder"&&<button onClick={()=>{setMenu(null);setModal({kind:"rename",id:menuItem.id});}}><TextAa size={18}/>Rename</button>}
          {menuItem.kind==="todo"&&<button onClick={()=>{setModal({kind:"reminder",id:menuItem.id});setMenu(null);}}><Bell size={18}/>Reminder</button>}
          <button onClick={()=>{update(menuItem.id,{favorite:!menuItem.favorite});setMenu(null);}}><Star size={18}/>{menuItem.favorite?"Remove favourite":"Favourite"}</button>
          <button onClick={()=>{setModal({kind:"move",id:menuItem.id});setMenu(null);}}><Folder size={18}/>Move to folder</button>
          <button onClick={()=>{update(menuItem.id,{archived:!menuItem.archived});if(selected===menuItem.id)setSelected(null);setMenu(null);}}><ArchiveBox size={18}/>{menuItem.archived?"Restore":"Archive"}</button>
          {menuItem.kind!=="folder"&&<button onClick={()=>{const md=formatMarkdownDoc(titleOf(menuItem),menuItem.body);void navigator.clipboard.writeText(md).then(()=>setNotice("Copied Markdown to clipboard")).catch(report);setMenu(null);}}><Copy size={18}/>Copy all</button>}
          {menuItem.kind!=="folder"&&<button onClick={()=>{const md=formatMarkdownDoc(titleOf(menuItem),menuItem.body);download(safeMdFilename(titleOf(menuItem))+".md",new Blob([md],{type:"text/markdown;charset=utf-8"}));setNotice("Exported Markdown");setMenu(null);}}><DownloadSimple size={18}/>Export Markdown</button>}
          <button className="danger" onClick={()=>{setModal({kind:"delete",id:menuItem.id});setMenu(null);}}><Trash size={18}/>Delete</button>
        </>}
        {menu.kind==="ai"&&menuItem&&<>
          <button onClick={()=>reformat(menuItem,"format")}><TextAlignLeft size={18}/>Reformat text</button>
          <button onClick={()=>reformat(menuItem,"restructure")}><ListChecks size={18}/>Organise text</button>
          <button onClick={()=>reformat(menuItem,"snippet")}><TextAa size={18}/>Generate snippet</button>
          <button onClick={()=>tidy(menuItem)}><TextAlignLeft size={18}/>Tidy spacing (offline)</button>
        </>}
    </FloatingPanel>}
    {notice&&<div className="toast">{notice}<button className="icon small" aria-label="Dismiss" onClick={()=>setNotice("")}><X size={17}/></button></div>}
    {modal&&<div className="modal-backdrop" onClick={()=>setModal(null)}><div className={"modal "+(modal.kind==="revision"?"wide":"")} role="dialog" aria-modal="true" onClick={event=>event.stopPropagation()}>
      <button className="modal-close icon" aria-label="Close dialog" onClick={()=>setModal(null)}><X size={21}/></button>
      {modal.kind==="settings"&&<SettingsDialog settings={settings} themeMode={themeMode} setThemeMode={setThemeMode} sync={sync} syncing={syncing} refresh={refresh} report={report}/>}
      {modal.kind==="folder"&&<FolderDialog onSave={name=>create("folder",name)}/>}
      {modal.kind==="rename"&&modalItem&&<FolderDialog initial={modalItem.title} onSave={name=>{update(modalItem.id,{title:name});setModal(null);}}/>}
      {modal.kind==="reminder"&&modalItem&&<ReminderDialog item={modalItem} onSave={patch=>{update(modalItem.id,patch);setModal(null);}}/>}
      {modal.kind==="move"&&modalItem&&(()=>{const excluded=new Set([modalItem.id]);const queue=[modalItem.id];while(queue.length){const id=queue.shift()!;for(const f of folders){if(f.folderId===id&&!excluded.has(f.id)){excluded.add(f.id);queue.push(f.id);}}}return <><h2>Move to folder</h2><button className="move-row" onClick={()=>{update(modalItem.id,{folderId:null});setModal(null);}}>Personal</button>
        {folders.filter(folder=>!excluded.has(folder.id)).map(folder=><button className="move-row" key={folder.id} onClick={()=>{update(modalItem.id,{folderId:folder.id});setModal(null);}}><Folder size={17}/>{titleOf(folder)}</button>)}</>;})()}
      {modal.kind==="delete"&&modalItem&&<><h2>{modalItem.trashedAt?"Delete permanently?":modalItem.kind==="note"?"Move note to bin?":`Delete ${modalItem.kind}?`}</h2><p>{titleOf(modalItem)}</p>{modalItem.kind==="note"&&!modalItem.trashedAt&&<p>You can restore this note for 15 days.</p>}<div className="modal-buttons"><button className="tonal" onClick={()=>setModal(null)}>Cancel</button><button className="primary danger-fill" onClick={()=>{update(modalItem.id,modalItem.kind==="note"&&!modalItem.trashedAt?{trashedAt:Date.now()}:{deleted:true});if(selected===modalItem.id)setSelected(null);setModal(null);}}>{modalItem.kind==="note"&&!modalItem.trashedAt?"Move to bin":"Delete"}</button></div></>}
      {modal.kind==="revision"&&modalItem&&<><h2>Review reformatting</h2><p>Review the revised text before applying it.</p><div className="revision-preview"><Suspense fallback={<div className="editor-loading"/>}><RichEditor value={modal.proposed} onChange={proposed=>setModal({...modal,proposed})} services={services}/></Suspense></div><div className="modal-buttons"><button className="tonal" onClick={()=>setModal(null)}>Discard</button><button className="primary" onClick={()=>{if(modal.original!==modalItem.body&&!window.confirm("The note changed while reformatting. Replace its current content?"))return;update(modal.id,{body:modal.proposed});setModal(null);}}>Apply revision</button></div></>}
    </div></div>}
  </main></LayoutGroup></MotionConfig>;
}

function FolderDialog({onSave,initial}:{onSave:(name:string)=>void;initial?:string}) {
  const [name,setName]=useState(initial??"");
  return <form onSubmit={event=>{event.preventDefault();if(name.trim())onSave(name.trim());}}>
    <h2>{initial===undefined?"New folder":"Rename folder"}</h2><label>Folder name<input autoFocus value={name} placeholder="Personal" onChange={event=>setName(event.target.value)}/></label>
    <button className="primary modal-submit" disabled={!name.trim()}>{initial===undefined?"Create folder":"Rename"}</button>
  </form>;
}

function ReminderDialog({item,onSave}:{item:Item;onSave:(patch:Partial<Item>)=>void}) {
  const [when,setWhen]=useState(formatDateTime(item.reminderAt??Date.now()+3600000));
  const [repeat,setRepeat]=useState(String(item.repeatMinutes??0));
  const [until,setUntil]=useState(item.repeatUntil?formatDateTime(item.repeatUntil):"");
  return <form onSubmit={event=>{event.preventDefault();onSave({reminderAt:new Date(when).getTime(),repeatMinutes:Number(repeat)||null,repeatUntil:until?new Date(until).getTime():null});}}>
    <h2>Set a reminder</h2><p>{titleOf(item)}</p>
    <div className="quick-dates">{[["In an hour",3600000],["Tomorrow",86400000],["Next week",604800000]].map(([label,ms])=><button type="button" className="tonal" key={label} onClick={()=>setWhen(formatDateTime(Date.now()+Number(ms)))}>{label}</button>)}</div>
    <label>Date and time<DateTimeField label="Date and time" value={when} onChange={setWhen}/></label>
    <label>Repeat every<SelectField label="Repeat every" value={repeat} onChange={setRepeat} options={[
    {value:"0",label:"Never"},{value:"60",label:"Every hour"},{value:"1440",label:"Every day"},{value:"10080",label:"Every week"},{value:"43200",label:"Every 30 days"},
    ...(!["0","60","1440","10080","43200"].includes(repeat)?[{value:repeat,label:`${repeat} minutes`}]:[])
    ]}/></label>
    {repeat!=="0"&&<><label>Custom frequency (minutes)<input type="number" min="1" value={repeat} onChange={event=>setRepeat(event.target.value)}/></label><label>End date (optional)<DateTimeField label="End date" value={until} onChange={setUntil} optional/></label></>}
    <div className="modal-buttons">{item.reminderAt&&<button type="button" className="text-button" onClick={()=>onSave({reminderAt:null,repeatMinutes:null,repeatUntil:null})}>Remove</button>}<button className="primary" disabled={!Number.isFinite(new Date(when).getTime())||(repeat!=="0"&&(!Number.isFinite(Number(repeat))||Number(repeat)<=0))||(!!until&&new Date(until)<new Date(when))}>Save reminder</button></div>
  </form>;
}

function formatMarkdownDoc(title:string,body:string) {
  const clean=body.replace(/\r\n/g,"\n").replace(/^:::[^\n]*\n?/gm,"").trim();
  const heading=title.trim();
  if(!heading)return clean;
  if(/^#\s+/.test(clean))return clean;
  return clean?`# ${heading}\n\n${clean}`:`# ${heading}`;
}
function safeMdFilename(title:string) {
  return (title.trim()||"Untitled").replace(/[<>:"/\\|?*]+/g,"-").slice(0,80);
}
function formatBytes(bytes:number) {
  if(bytes<1024)return `${bytes} B`;
  if(bytes<1024*1024)return `${(bytes/1024).toFixed(1)} KB`;
  return `${(bytes/(1024*1024)).toFixed(2)} MB`;
}

function SettingsDialog({settings,themeMode,setThemeMode,sync,refresh,report,syncing}:{settings:SettingsData|null;themeMode:ThemeMode;setThemeMode:(mode:ThemeMode)=>void;sync:()=>void;refresh:()=>Promise<void>;report:(error:unknown)=>void;syncing:boolean}) {
  const [key,setKey]=useState("");
  const [backupNotice,setBackupNotice]=useState("");
  const [driveHint,setDriveHint]=useState(false);
  const [backupBusy,setBackupBusy]=useState(false);
  const backupInput=useRef<HTMLInputElement>(null);

  const [startup,setStartup]=useState(false);
  const [startupReady,setStartupReady]=useState(false);
  useEffect(()=>{invoke<boolean>("startup_enabled").then(value=>{setStartup(value);setStartupReady(true);}).catch(report);},[]);
  const toggleStartup=async()=>{
    try{setStartup(await invoke<boolean>("set_startup",{enabled:!startup}));}catch(error){report(error);}
  };
  async function connect(){
    try{const url=await core<string>("drive_connect");await openUrl(url);}
    catch(error){report(error);}
  }
  async function exportBackup(){
    setBackupBusy(true);setBackupNotice("");setDriveHint(false);
    try{
      const res=await core<{data:string;rawBytes:number;compressedBytes:number;savedPercent:number}>("export_backup_compressed");
      const binary=Uint8Array.from(atob(res.data),ch=>ch.charCodeAt(0));
      const blob=new Blob([binary],{type:"application/gzip"});
      const url=URL.createObjectURL(blob);
      const a=document.createElement("a");
      a.href=url;a.download=`plico-backup-${new Date().toISOString().slice(0,10)}.plico.gz`;
      document.body.appendChild(a);a.click();a.remove();URL.revokeObjectURL(url);
      setBackupNotice(`Exported ${formatBytes(res.compressedBytes)} (${res.savedPercent}% smaller than ${formatBytes(res.rawBytes)}). SHA-256 verified, secrets excluded.`);
    }catch(error){report(error);}finally{setBackupBusy(false);}
  }
  async function importBackup(file:File){
    setBackupBusy(true);setBackupNotice("");setDriveHint(false);
    try{
      const buf=new Uint8Array(await file.arrayBuffer());
      const isGzip=buf.length>=2&&buf[0]===0x1f&&buf[1]===0x8b;
      let payload:string;
      if(isGzip){
        let bin="";
        for(let i=0;i<buf.length;i+=8192)bin+=String.fromCharCode(...buf.subarray(i,i+8192));
        payload=btoa(bin);
      }else{
        payload=new TextDecoder("utf-8").decode(buf);
      }
      const res=await core<{importedItems:number;importedAttachments:number;driveWasConnected?:boolean;compressed?:boolean}>("import_backup",{data:payload});
      await refresh();
      setBackupNotice(`Merged ${res.importedItems} item${res.importedItems===1?"":"s"} and ${res.importedAttachments} attachment${res.importedAttachments===1?"":"s"}${res.compressed?" (compressed)":""}.`);
      if(res.driveWasConnected&&!settings?.driveConnected)setDriveHint(true);
    }catch(error){report(error);}finally{setBackupBusy(false);}
  }
  async function checkDatabase(){
    setBackupBusy(true);setBackupNotice("");
    try{
      const res=await core<{ok:boolean;items:number;trashed:number;tombstones:number;attachments:number}>("integrity_check");
      setBackupNotice(res.ok?`Healthy · ${res.items} active, ${res.trashed} in bin, ${res.tombstones} tombstones, ${res.attachments} files.`:`Integrity check reported an issue.`);
    }catch(error){report(error);}finally{setBackupBusy(false);}
  }
  return <><h2>Settings</h2>
    <div className="settings-section">
      <div className="setting-section-title"><span className="settings-icon">{themeMode==="dark"?<Moon size={20}/>:themeMode==="light"?<Sun size={20}/>:<Monitor size={20}/>}</span><div><h3>Appearance</h3><p>Choose light, dark, or match Windows</p></div></div>
      <div className="theme-segmented" role="group" aria-label="Appearance">
        <button type="button" aria-pressed={themeMode==="light"} onClick={()=>setThemeMode("light")}><Sun size={16}/>Light</button>
        <button type="button" aria-pressed={themeMode==="dark"} onClick={()=>setThemeMode("dark")}><Moon size={16}/>Dark</button>
        <button type="button" aria-pressed={themeMode==="system"} onClick={()=>setThemeMode("system")}><Monitor size={16}/>System</button>
      </div>
    </div>
    <div className="settings-section settings-account">
      <div className="setting-section-title"><span className="settings-icon"><Cloud size={21}/></span><div><h3>Google Drive</h3><p>{settings?.driveConnected?"Workspace sync connected":"Sync notes and todos across your devices"}</p></div></div>
      {settings?.driveConnected?<div className="setting-actions"><button className="text-button" onClick={()=>core("drive_disconnect").then(refresh).catch(report)}>Disconnect</button><button className="tonal" onClick={sync} disabled={syncing}>{syncing?"Syncing...":"Sync now"}</button></div>:<button className="tonal connect-drive" disabled={!settings?.driveOAuthConfigured} onClick={connect}>Connect Google Drive <ArrowSquareOut size={16}/></button>}
      {!settings?.driveConnected&&!settings?.driveOAuthConfigured&&<p className="setting-hint">Drive sign-in is available in configured builds.</p>}
    </div>
    <div className="settings-section">
      <div className="setting-section-title"><span className="settings-icon"><TextAlignLeft size={21}/></span><div><h3>Gemini</h3><p>Optional text reformatting and organisation</p></div></div>
      <label>API key<input type="password" autoComplete="off" value={key} placeholder={settings?.geminiConfigured?"API key saved":"Enter Gemini API key"} onChange={event=>setKey(event.target.value)}/></label>
      <div className="setting-actions">
        <button type="button" className="text-button" onClick={()=>invoke("open_external_url",{url:"https://aistudio.google.com/apikey"}).catch(report)}>Get free API key <ArrowSquareOut size={14}/></button>
        {settings?.geminiConfigured&&<button className="text-button" onClick={()=>core("gemini_config",{key:""}).then(refresh).catch(report)}>Remove key</button>}
        <button className="primary" disabled={!key.trim()} onClick={()=>core("gemini_config",{key:key.trim()}).then(()=>{setKey("");return refresh();}).catch(report)}>Save key</button>
      </div>
    </div>
    <div className="settings-section">
      <div className="setting-section-title"><span className="settings-icon"><ShieldCheck size={20}/></span><div><h3>Backup &amp; storage</h3><p>Gzip-compressed, SHA-256 verified backups — API keys and tokens are never included</p></div></div>
      <div className="setting-actions">
        <button type="button" className="tonal" disabled={backupBusy} onClick={exportBackup}><DownloadSimple size={16}/>Export backup</button>
        <button type="button" className="tonal" disabled={backupBusy} onClick={()=>backupInput.current?.click()}><UploadSimple size={16}/>Import backup</button>
        <button type="button" className="text-button" disabled={backupBusy} onClick={checkDatabase}>Check database</button>
      </div>
      <input ref={backupInput} type="file" hidden accept=".gz,.plico,.json,application/gzip,application/json" onChange={event=>{const f=event.target.files?.[0];if(f)void importBackup(f);event.target.value="";}}/>
      {backupNotice&&<p className="setting-hint">{backupNotice}</p>}
      {driveHint&&!settings?.driveConnected&&<button type="button" className="tonal connect-drive" disabled={!settings?.driveOAuthConfigured} onClick={connect}>Reconnect Google Drive <ArrowSquareOut size={16}/></button>}
    </div>
    <div className="settings-section">
      <div className="setting-section-title"><span className="settings-icon"><Monitor size={21}/></span><div><h3>Windows</h3><p>Keep Plico close</p></div></div>
      <div className="setting-row"><div><strong>Launch at sign-in</strong><p>Start quietly in the system tray</p></div><button type="button" className="toggle-switch" role="switch" aria-label="Launch at sign-in" aria-checked={startup} disabled={!startupReady} onClick={toggleStartup}><span/></button></div>
    </div>
    <DesktopUpdateCard />
    <div className="settings-section settings-credits">
      <button type="button" className="credits-author" onClick={()=>invoke("open_external_url",{url:"https://kuberbassi.com"}).catch(report)}>© Kuber Bassi</button>
      <div className="credits-links">
        <button type="button" className="credits-icon" title="Plico website" aria-label="Plico website" onClick={()=>invoke("open_external_url",{url:"https://plico.kuberbassi.com"}).catch(report)}><Globe size={16}/></button>
        <button type="button" className="credits-icon" title="GitHub repository" aria-label="GitHub repository" onClick={()=>invoke("open_external_url",{url:"https://github.com/kuberbassi/plico"}).catch(report)}><GithubLogo size={16}/></button>
        <button type="button" className="credits-icon" title="Email Kuber Bassi" aria-label="Email Kuber Bassi" onClick={()=>invoke("open_external_url",{url:"mailto:me@kuberbassi.com"}).catch(report)}><EnvelopeSimple size={16}/></button>
      </div>
    </div>
  </>;
}

createRoot(document.getElementById("root")!).render(<App/>);

document.addEventListener("contextmenu",event=>event.preventDefault());
