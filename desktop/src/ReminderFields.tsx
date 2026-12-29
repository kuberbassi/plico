import {useState, type MouseEvent} from "react";
import {CalendarBlank, CaretDown, CaretLeft, CaretRight, Check, Clock, X} from "@phosphor-icons/react";
import {FloatingPanel,type PopupAnchor} from "./FloatingPanel";

const pad=(n:number)=>String(n).padStart(2,"0");
const format=(date:Date)=>`${date.getFullYear()}-${pad(date.getMonth()+1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
const dateDisplay=new Intl.DateTimeFormat(undefined,{dateStyle:"medium",timeStyle:"short"});
const monthDisplay=new Intl.DateTimeFormat(undefined,{month:"long",year:"numeric"});
const fullDate=new Intl.DateTimeFormat(undefined,{dateStyle:"full"});
const getAnchor=(event:MouseEvent<HTMLButtonElement>):PopupAnchor=>({x:event.clientX,y:event.clientY,rect:event.currentTarget.getBoundingClientRect()});

export function SelectField({value,onChange,options,label}:{value:string;onChange:(value:string)=>void;options:{value:string;label:string}[];label:string}){
  const [anchor,setAnchor]=useState<PopupAnchor|null>(null);
  return <>
    <button type="button" className="field-control" aria-label={label} aria-haspopup="listbox" aria-expanded={!!anchor} onClick={event=>setAnchor(getAnchor(event))}>
      <span>{options.find(option=>option.value===value)?.label??value}</span><CaretDown size={17}/>
    </button>
    {anchor&&<FloatingPanel anchor={anchor} onClose={()=>setAnchor(null)} label={label} role="listbox" width={anchor.rect?.width??240} className="select-popup">
      {options.map(option=><button type="button" key={option.value} role="option" aria-selected={option.value===value} className={"select-option "+(option.value===value?"chosen":"")} onClick={()=>{onChange(option.value);setAnchor(null);}}><span>{option.label}</span>{option.value===value&&<Check size={17} weight="bold"/>}</button>)}
    </FloatingPanel>}
  </>;
}

export function DateTimeField({value,onChange,label,optional=false}:{value:string;onChange:(value:string)=>void;label:string;optional?:boolean}){
  const [anchor,setAnchor]=useState<PopupAnchor|null>(null);
  const [draft,setDraft]=useState(new Date());
  const [month,setMonth]=useState(new Date());
  const [hour,setHour]=useState("12");
  const [minute,setMinute]=useState("00");
  const valid=value&&Number.isFinite(new Date(value).getTime());
  const open=(event:MouseEvent<HTMLButtonElement>)=>{
    const date=valid?new Date(value):new Date(Date.now()+3600000);
    setDraft(date);setMonth(new Date(date.getFullYear(),date.getMonth(),1));
    setHour(pad(date.getHours()));setMinute(pad(date.getMinutes()));setAnchor(getAnchor(event));
  };
  const shiftMonth=(delta:number)=>setMonth(previous=>new Date(previous.getFullYear(),previous.getMonth()+delta,1));
  const start=new Date(month.getFullYear(),month.getMonth(),1);
  const offset=(start.getDay()+6)%7;
  const days=Array.from({length:42},(_,i)=>new Date(start.getFullYear(),start.getMonth(),i-offset+1));
  const sameDate=(a:Date,b:Date)=>a.getFullYear()===b.getFullYear()&&a.getMonth()===b.getMonth()&&a.getDate()===b.getDate();
  const timeValid=/^\d{1,2}$/.test(hour)&&Number(hour)<24&&/^\d{1,2}$/.test(minute)&&Number(minute)<60;
  return <>
    <button type="button" className="field-control date-control" aria-label={label} aria-haspopup="dialog" aria-expanded={!!anchor} onClick={open}>
      <CalendarBlank size={18}/><span>{valid?dateDisplay.format(new Date(value)):"Choose date and time"}</span><CaretDown size={16}/>
    </button>
    {anchor&&<FloatingPanel anchor={anchor} onClose={()=>setAnchor(null)} label={label} role="dialog" keyboard={false} width={328} className="calendar-popup">
      <div className="calendar-header"><strong>{monthDisplay.format(month)}</strong><button type="button" className="icon small" aria-label="Previous month" onClick={()=>shiftMonth(-1)}><CaretLeft size={17}/></button><button type="button" className="icon small" aria-label="Next month" onClick={()=>shiftMonth(1)}><CaretRight size={17}/></button></div>
      <div className="calendar-grid">
        {["Mo","Tu","We","Th","Fr","Sa","Su"].map(day=><span className="calendar-weekday" key={day}>{day}</span>)}
        {days.map(day=><button type="button" key={day.toDateString()} aria-label={fullDate.format(day)} aria-pressed={sameDate(day,draft)}
          className={["calendar-day",day.getMonth()!==month.getMonth()?"outside":"",sameDate(day,new Date())?"today":"",sameDate(day,draft)?"chosen":""].join(" ")} onClick={()=>{setDraft(day);if(day.getMonth()!==month.getMonth())setMonth(new Date(day.getFullYear(),day.getMonth(),1));}}>{day.getDate()}</button>)}
      </div>
      <div className="calendar-time"><Clock size={20}/><span>Time</span><input aria-label="Hour (24-hour)" inputMode="numeric" maxLength={2} value={hour} onChange={event=>setHour(event.target.value.replace(/\D/g,""))} onBlur={()=>{if(hour&&Number(hour)<24)setHour(pad(Number(hour)));}}/><b>:</b><input aria-label="Minute" inputMode="numeric" maxLength={2} value={minute} onChange={event=>setMinute(event.target.value.replace(/\D/g,""))} onBlur={()=>{if(minute&&Number(minute)<60)setMinute(pad(Number(minute)));}}/><small>24h</small></div>
      <div className="calendar-footer">
        {optional&&<button type="button" className="icon small" title="Clear date" onClick={()=>{onChange("");setAnchor(null);}}><X size={18}/></button>}
        <button type="button" className="text-button" onClick={()=>{const now=new Date();setDraft(now);setMonth(new Date(now.getFullYear(),now.getMonth(),1));}}>Today</button>
        <button type="button" className="primary" disabled={!timeValid} onClick={()=>{const selected=new Date(draft);selected.setHours(Number(hour),Number(minute),0,0);onChange(format(selected));setAnchor(null);}}>Apply</button>
      </div>
    </FloatingPanel>}
  </>;
}
