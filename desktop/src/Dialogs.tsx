import { useState } from "react";
import { DateTimeField, SelectField } from "./ReminderFields";
import { formatDateTime, titleOf, type Item } from "./types";

export function FolderDialog({ onSave, initial }: { onSave: (name: string) => void; initial?: string }) {
  const [name, setName] = useState(initial ?? "");
  return (
    <form onSubmit={(event) => { event.preventDefault(); if (name.trim()) onSave(name.trim()); }}>
      <h2>{initial === undefined ? "New folder" : "Rename folder"}</h2>
      <label>
        Folder name
        <input autoFocus value={name} placeholder="Personal" onChange={(event) => setName(event.target.value)} />
      </label>
      <div className="modal-buttons">
        <button className="primary modal-submit" disabled={!name.trim()}>
          {initial === undefined ? "Create folder" : "Rename"}
        </button>
      </div>
    </form>
  );
}

export function ReminderDialog({ item, onSave }: { item: Item; onSave: (patch: Partial<Item>) => void }) {
  const [when, setWhen] = useState(formatDateTime(item.reminderAt ?? Date.now() + 3600000));
  const [repeat, setRepeat] = useState(String(item.repeatMinutes ?? 0));
  const [until, setUntil] = useState(item.repeatUntil ? formatDateTime(item.repeatUntil) : "");
  const invalid =
    !Number.isFinite(new Date(when).getTime()) ||
    (repeat !== "0" && (!Number.isFinite(Number(repeat)) || Number(repeat) <= 0)) ||
    (!!until && new Date(until) < new Date(when));

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        onSave({
          reminderAt: new Date(when).getTime(),
          repeatMinutes: Number(repeat) || null,
          repeatUntil: until ? new Date(until).getTime() : null,
        });
      }}
    >
      <h2>Set a reminder</h2>
      <p>{titleOf(item)}</p>
      <div className="quick-dates">
        {([["In an hour", 3600000], ["Tomorrow", 86400000], ["Next week", 604800000]] as const).map(([label, ms]) => (
          <button type="button" className="tonal" key={label} onClick={() => setWhen(formatDateTime(Date.now() + ms))}>
            {label}
          </button>
        ))}
      </div>
      <label>
        Date and time
        <DateTimeField label="Date and time" value={when} onChange={setWhen} />
      </label>
      <label>
        Repeat every
        <SelectField
          label="Repeat every"
          value={repeat}
          onChange={setRepeat}
          options={[
            { value: "0", label: "Never" },
            { value: "60", label: "Every hour" },
            { value: "1440", label: "Every day" },
            { value: "10080", label: "Every week" },
            { value: "43200", label: "Every 30 days" },
            ...(!["0", "60", "1440", "10080", "43200"].includes(repeat)
              ? [{ value: repeat, label: `${repeat} minutes` }]
              : []),
          ]}
        />
      </label>
      {repeat !== "0" && (
        <>
          <label>
            Custom frequency (minutes)
            <input type="number" min="1" value={repeat} onChange={(event) => setRepeat(event.target.value)} />
          </label>
          <label>
            End date (optional)
            <DateTimeField label="End date" value={until} onChange={setUntil} optional />
          </label>
        </>
      )}
      <div className="modal-buttons">
        {item.reminderAt && (
          <button
            type="button"
            className="text-button"
            onClick={() => onSave({ reminderAt: null, repeatMinutes: null, repeatUntil: null })}
          >
            Remove
          </button>
        )}
        <button className="primary" disabled={invalid}>
          Save reminder
        </button>
      </div>
    </form>
  );
}
