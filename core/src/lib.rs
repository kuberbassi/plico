use base64::{engine::general_purpose::STANDARD, Engine};
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    collections::BTreeMap,
    fs,
    path::{Path, PathBuf},
    sync::Mutex,
    time::Duration,
};
use uuid::Uuid;

mod online;

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error + Send + Sync>>;
pub(crate) static WRITES: Mutex<()> = Mutex::new(());
const BIN_RETENTION_MS: i64 = 15 * 24 * 60 * 60 * 1000;
const ACTIVE_TODO: &str = "json_extract(data,'$.kind')='todo' AND json_extract(data,'$.deleted')=0 AND json_extract(data,'$.archived')=0 AND json_extract(data,'$.completed')=0 AND json_extract(data,'$.reminderAt') IS NOT NULL";
const TRASHED_NOTE: &str = "json_extract(data,'$.kind')='note' AND json_extract(data,'$.deleted')=0 AND json_extract(data,'$.trashedAt') IS NOT NULL";

const FIELDS: [&str; 13] = [
    "title",
    "body",
    "folderId",
    "folderOrder",
    "favorite",
    "archived",
    "completed",
    "reminderAt",
    "repeatMinutes",
    "repeatUntil",
    "openedAt",
    "deleted",
    "trashedAt",
];

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, PartialOrd, Ord)]
#[serde(rename_all = "camelCase")]
struct Stamp {
    time: i64,
    revision: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct Item {
    pub id: String,
    pub kind: String,
    pub title: String,
    pub body: String,
    pub folder_id: Option<String>,
    #[serde(default)]
    pub folder_order: Option<i64>,
    pub favorite: bool,
    pub archived: bool,
    pub completed: bool,
    pub reminder_at: Option<i64>,
    pub repeat_minutes: Option<i64>,
    pub repeat_until: Option<i64>,
    pub created_at: i64,
    pub updated_at: i64,
    pub opened_at: Option<i64>,
    pub deleted: bool,
    #[serde(default)]
    pub trashed_at: Option<i64>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    purged_attachments: Vec<String>,
    pub revision: String,
    #[serde(default)]
    field_versions: BTreeMap<String, Stamp>,
}

impl Item {
    fn stamp(&self, key: &str) -> Stamp {
        self.field_versions
            .get(key)
            .cloned()
            .unwrap_or_else(|| Stamp {
                // Older clients have no ordering metadata. Their ordinary edits
                // must not erase an order established by a newer client.
                time: if key == "folderOrder" || key == "trashedAt" {
                    self.created_at
                } else {
                    self.updated_at
                },
                revision: if key == "folderOrder" || key == "trashedAt" {
                    String::new()
                } else {
                    self.revision.clone()
                },
            })
    }

    fn touch(&mut self, previous: &Item, fields: impl IntoIterator<Item = String>) {
        let stamp = Stamp {
            time: now().max(previous.updated_at + 1),
            revision: Uuid::new_v4().to_string(),
        };
        for field in FIELDS {
            self.field_versions
                .entry(field.into())
                .or_insert_with(|| previous.stamp(field));
        }
        for field in fields {
            self.field_versions.insert(field, stamp.clone());
        }
        self.updated_at = stamp.time;
        self.revision = stamp.revision;
    }
}

#[derive(Serialize, Deserialize)]
pub(crate) struct Snapshot {
    pub items: Vec<Item>,
    pub attachments: Vec<Attachment>,
}

#[derive(Serialize, Deserialize)]
pub(crate) struct Attachment {
    name: String,
    data: String,
}

pub struct Store {
    db: Connection,
    root: PathBuf,
}

fn now() -> i64 {
    chrono::Utc::now().timestamp_millis()
}

fn require(value: &Value, key: &str) -> Result<String> {
    value
        .get(key)
        .and_then(Value::as_str)
        .map(str::to_owned)
        .ok_or_else(|| format!("Missing {key}").into())
}

fn tidy_markdown(text: &str) -> String {
    let normalized = text.replace("\r\n", "\n").replace('\r', "\n");
    let mut lines = Vec::new();
    let mut fence: Option<char> = None;
    let mut blanks = 0;
    for line in normalized.lines() {
        let trimmed = line.trim_start();
        let marker = if trimmed.starts_with("```") {
            Some('`')
        } else if trimmed.starts_with("~~~") {
            Some('~')
        } else {
            None
        };
        if let Some(active) = fence {
            lines.push(line.to_owned());
            if marker == Some(active) {
                fence = None;
            }
            continue;
        }
        if let Some(marker) = marker {
            fence = Some(marker);
            lines.push(line.to_owned());
            blanks = 0;
            continue;
        }
        if line.trim().is_empty() {
            blanks += 1;
            if blanks <= 2 {
                lines.push(String::new());
            }
            continue;
        }
        blanks = 0;
        let hashes = trimmed.chars().take_while(|&ch| ch == '#').count();
        let indentation = line.len() - trimmed.len();
        if indentation == 0
            && (1..=6).contains(&hashes)
            && trimmed.len() > hashes
            && !trimmed[hashes..].starts_with(' ')
        {
            lines.push(format!("{} {}", &trimmed[..hashes], &trimmed[hashes..]));
        } else if line.ends_with("  ") || indentation >= 4 {
            lines.push(line.to_owned());
        } else {
            lines.push(line.trim_end().to_owned());
        }
    }
    while lines.last().is_some_and(String::is_empty) {
        lines.pop();
    }
    lines.join("\n")
}

impl Store {
    pub fn open(root: &Path) -> Result<Self> {
        fs::create_dir_all(root.join("attachments"))?;
        let db = Connection::open(root.join("plico.sqlite"))?;
        db.busy_timeout(Duration::from_secs(10))?;
        db.execute_batch(
            "PRAGMA journal_mode=WAL;
             CREATE TABLE IF NOT EXISTS items (
                 id TEXT PRIMARY KEY, data TEXT NOT NULL, updated INTEGER NOT NULL, revision TEXT NOT NULL
             );
             CREATE VIRTUAL TABLE IF NOT EXISTS item_search USING fts5(id UNINDEXED, title, body);
             CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL);
             CREATE TABLE IF NOT EXISTS reminder_history (id TEXT PRIMARY KEY, due INTEGER NOT NULL);"
        )?;
        db.execute_batch(&format!(
            "CREATE INDEX IF NOT EXISTS items_due ON items(json_extract(data,'$.reminderAt')) WHERE {ACTIVE_TODO};
             CREATE INDEX IF NOT EXISTS items_bin ON items(json_extract(data,'$.trashedAt')) WHERE {TRASHED_NOTE};"
        ))?;
        Ok(Self {
            db,
            root: root.to_owned(),
        })
    }

    fn get(&self, id: &str) -> Result<Item> {
        let data: String = self
            .db
            .query_row("SELECT data FROM items WHERE id=?1", [id], |r| r.get(0))?;
        Ok(serde_json::from_str(&data)?)
    }

    pub fn items(&self) -> Result<Vec<Item>> {
        let mut statement = self
            .db
            .prepare("SELECT data FROM items ORDER BY updated DESC")?;
        let rows = statement.query_map([], |r| r.get::<_, String>(0))?;
        let mut items = Vec::new();
        for row in rows {
            items.push(serde_json::from_str(&row?)?);
        }
        Ok(items)
    }

    fn put(&mut self, item: &Item) -> Result<()> {
        let tx = self.db.transaction()?;
        tx.execute("INSERT INTO items VALUES (?1,?2,?3,?4)
            ON CONFLICT(id) DO UPDATE SET data=excluded.data,updated=excluded.updated,revision=excluded.revision",
            params![item.id, serde_json::to_string(item)?, item.updated_at, item.revision])?;
        tx.execute("DELETE FROM item_search WHERE id=?1", [&item.id])?;
        if !item.deleted && item.trashed_at.is_none() {
            tx.execute(
                "INSERT INTO item_search VALUES (?1,?2,?3)",
                params![item.id, item.title, item.body],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    fn validate_folder(&self, folder: &Option<String>, item_id: &str) -> Result<()> {
        let mut parent = folder.clone();
        let mut seen = std::collections::HashSet::new();
        while let Some(id) = parent {
            if id == item_id || !seen.insert(id.clone()) {
                return Err("A folder cannot contain itself".into());
            }
            let item = self.get(&id)?;
            if item.kind != "folder" || item.deleted {
                return Err("Invalid folder".into());
            }
            parent = item.folder_id;
        }
        Ok(())
    }

    fn create(&mut self, args: &Value) -> Result<Item> {
        let kind = require(args, "kind")?;
        if !["note", "todo", "folder"].contains(&kind.as_str()) {
            return Err("Unknown item type".into());
        }
        let id = Uuid::new_v4().to_string();
        let folder_id = args
            .get("folderId")
            .and_then(Value::as_str)
            .map(str::to_owned);
        self.validate_folder(&folder_id, &id)?;
        let timestamp = now();
        let item = Item {
            id,
            kind,
            title: args["title"].as_str().unwrap_or("").to_owned(),
            body: String::new(),
            folder_id,
            folder_order: None,
            favorite: false,
            archived: false,
            completed: false,
            reminder_at: None,
            repeat_minutes: None,
            repeat_until: None,
            created_at: timestamp,
            updated_at: timestamp,
            opened_at: None,
            deleted: false,
            trashed_at: None,
            purged_attachments: Vec::new(),
            revision: Uuid::new_v4().to_string(),
            field_versions: BTreeMap::new(),
        };
        self.put(&item)?;
        Ok(item)
    }

    fn patch(&mut self, args: &Value) -> Result<Item> {
        let id = require(args, "id")?;
        let original = self.get(&id)?;
        if original.deleted {
            return Err("Item was deleted".into());
        }
        let mut value = serde_json::to_value(&original)?;
        let patch = args["patch"].as_object().ok_or("Missing patch")?;
        let mut changed = Vec::new();
        for key in FIELDS {
            if let Some(field) = patch.get(key) {
                if value[key] != *field {
                    changed.push(key.to_owned());
                }
                value[key] = field.clone();
            }
        }
        let mut item: Item = serde_json::from_value(value)?;
        if item.folder_id != original.folder_id {
            self.validate_folder(&item.folder_id, &item.id)?;
            if item.kind == "folder" {
                item.folder_order = None;
                changed.push("folderOrder".into());
            }
        }
        if item.kind != "note" && item.trashed_at.is_some() {
            return Err("Only notes can be moved to the bin".into());
        }
        if item.kind != "folder" && item.folder_order.is_some() {
            return Err("Only folders can be reordered".into());
        }
        if item.repeat_minutes.is_some_and(|n| n <= 0) {
            return Err("Repeat interval must be positive".into());
        }
        if item == original {
            return Ok(item);
        }
        // Keep children accessible when a folder is removed.
        if item.kind == "folder" && item.deleted {
            for mut child in self
                .items()?
                .into_iter()
                .filter(|x| x.folder_id.as_deref() == Some(&id) && !x.deleted)
            {
                let previous = child.clone();
                child.folder_id = item.folder_id.clone();
                if child.kind == "folder" {
                    child.folder_order = None;
                    child.touch(&previous, ["folderId".into(), "folderOrder".into()]);
                } else {
                    child.touch(&previous, ["folderId".into()]);
                }
                self.put(&child)?;
            }
        }
        if item.kind == "note" && item.deleted {
            Self::clear_deleted_note(&mut item);
            changed.extend(["title".into(), "body".into(), "trashedAt".into()]);
        }
        item.touch(&original, changed);
        self.put(&item)?;
        if item.kind == "note" && item.deleted {
            self.cleanup_purged_attachments()?;
        }
        Ok(item)
    }

    fn clear_deleted_note(item: &mut Item) {
        for reference in item.body.split("attachment:").skip(1) {
            let name: String = reference
                .chars()
                .take_while(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '.')
                .collect();
            if Self::attachment_name(&name).is_ok() && !item.purged_attachments.contains(&name) {
                item.purged_attachments.push(name);
            }
        }
        item.title.clear();
        item.body.clear();
        item.trashed_at = None;
    }

    fn cleanup_purged_attachments(&self) -> Result<()> {
        let items = self.items()?;
        for name in items
            .iter()
            .filter(|item| item.deleted)
            .flat_map(|item| &item.purged_attachments)
        {
            if items
                .iter()
                .any(|item| !item.deleted && item.body.contains(&format!("attachment:{name}")))
            {
                continue;
            }
            let path = self
                .root
                .join("attachments")
                .join(Self::attachment_name(name)?);
            match fs::remove_file(path) {
                Ok(()) => (),
                Err(error) if error.kind() == std::io::ErrorKind::NotFound => (),
                Err(error) => return Err(error.into()),
            }
        }
        Ok(())
    }

    fn scheduled_items(&self, condition: &str, field: &str, timestamp: i64) -> Result<Vec<Item>> {
        let mut statement = self.db.prepare(&format!(
            "SELECT data FROM items WHERE {condition} AND json_extract(data,'$.{field}') <= ?1"
        ))?;
        let rows = statement.query_map([timestamp], |row| row.get::<_, String>(0))?;
        let mut items = Vec::new();
        for row in rows {
            items.push(serde_json::from_str(&row?)?);
        }
        Ok(items)
    }

    pub(crate) fn purge_bin(&mut self, timestamp: i64) -> Result<bool> {
        let mut purged = false;
        for mut item in
            self.scheduled_items(TRASHED_NOTE, "trashedAt", timestamp - BIN_RETENTION_MS)?
        {
            if item.kind != "note"
                || item.deleted
                || !item
                    .trashed_at
                    .is_some_and(|at| at <= timestamp - BIN_RETENTION_MS)
            {
                continue;
            }
            let previous = item.clone();
            item.deleted = true;
            Self::clear_deleted_note(&mut item);
            item.touch(
                &previous,
                [
                    "deleted".into(),
                    "title".into(),
                    "body".into(),
                    "trashedAt".into(),
                ],
            );
            self.put(&item)?;
            purged = true;
        }
        if purged {
            self.cleanup_purged_attachments()?;
        }
        Ok(purged)
    }

    fn reorder_folders(&mut self, args: &Value) -> Result<Vec<Item>> {
        let parent = args["folderId"].as_str().map(str::to_owned);
        let ids = args["ids"].as_array().ok_or("Missing folder IDs")?;
        let mut siblings: Vec<Item> = self
            .items()?
            .into_iter()
            .filter(|item| {
                item.kind == "folder" && !item.deleted && !item.archived && item.folder_id == parent
            })
            .collect();
        if ids.len() != siblings.len() {
            return Err("The folder list changed. Try reordering again.".into());
        }
        let mut ordered = Vec::with_capacity(ids.len());
        for (index, id) in ids.iter().enumerate() {
            let id = id.as_str().ok_or("Invalid folder ID")?;
            let position = siblings
                .iter()
                .position(|item| item.id == id)
                .ok_or("Folder order contains an invalid or duplicate ID")?;
            let mut item = siblings.remove(position);
            let previous = item.clone();
            item.folder_order = Some(index as i64);
            if item.folder_order != previous.folder_order {
                item.touch(&previous, ["folderOrder".into()]);
            }
            ordered.push(item);
        }
        let tx = self.db.transaction()?;
        for item in &ordered {
            tx.execute(
                "UPDATE items SET data=?1,updated=?2,revision=?3 WHERE id=?4",
                params![
                    serde_json::to_string(item)?,
                    item.updated_at,
                    item.revision,
                    item.id
                ],
            )?;
        }
        tx.commit()?;
        Ok(ordered)
    }

    fn search(&self, query: &str) -> Result<Vec<Item>> {
        let terms: Vec<String> = query
            .split_whitespace()
            .map(|s| format!("\"{}\"*", s.replace('"', "\"\"")))
            .collect();
        if terms.is_empty() {
            return Ok(vec![]);
        }
        let mut statement = self.db.prepare("SELECT items.data FROM item_search JOIN items ON items.id=item_search.id WHERE item_search MATCH ?1 ORDER BY rank")?;
        let rows = statement.query_map([terms.join(" AND ")], |r| r.get::<_, String>(0))?;
        let mut items = Vec::new();
        for row in rows {
            let item: Item = serde_json::from_str(&row?)?;
            if !item.deleted && item.trashed_at.is_none() {
                items.push(item);
            }
        }
        Ok(items)
    }

    pub(crate) fn setting(&self, key: &str) -> Result<Option<String>> {
        Ok(self
            .db
            .query_row("SELECT value FROM settings WHERE key=?1", [key], |r| {
                r.get(0)
            })
            .optional()?)
    }

    pub(crate) fn set_setting(&self, key: &str, value: &str) -> Result<()> {
        self.db.execute("INSERT INTO settings VALUES (?1,?2) ON CONFLICT(key) DO UPDATE SET value=excluded.value", params![key,value])?;
        Ok(())
    }

    fn attachment_name(name: &str) -> Result<&str> {
        if name.is_empty()
            || !name
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_' || c == '.')
            || name == "."
            || name == ".."
        {
            return Err("Invalid attachment name".into());
        }
        Ok(name)
    }

    fn save_attachment(&self, args: &Value) -> Result<String> {
        let original = require(args, "name")?;
        let extension = original
            .rsplit('.')
            .next()
            .unwrap_or("bin")
            .to_ascii_lowercase();
        let extension =
            if extension.len() <= 8 && extension.chars().all(|c| c.is_ascii_alphanumeric()) {
                extension
            } else {
                "bin".into()
            };
        let name = format!("{}.{}", Uuid::new_v4(), extension);
        let data = STANDARD.decode(require(args, "data")?)?;
        fs::write(self.root.join("attachments").join(&name), data)?;
        Ok(name)
    }

    pub(crate) fn snapshot(&self) -> Result<Snapshot> {
        let mut attachments = Vec::new();
        for entry in fs::read_dir(self.root.join("attachments"))? {
            let entry = entry?;
            if entry.file_type()?.is_file() {
                attachments.push(Attachment {
                    name: entry.file_name().to_string_lossy().into_owned(),
                    data: STANDARD.encode(fs::read(entry.path())?),
                });
            }
        }
        Ok(Snapshot {
            items: self.items()?,
            attachments,
        })
    }

    pub(crate) fn merge(&mut self, snapshot: Snapshot) -> Result<()> {
        for mut incoming in snapshot.items {
            if incoming.deleted && incoming.kind == "note" {
                Self::clear_deleted_note(&mut incoming);
            }
            let Ok(existing) = self.get(&incoming.id) else {
                self.put(&incoming)?;
                continue;
            };
            let mut merged = serde_json::to_value(&existing)?;
            let remote = serde_json::to_value(&incoming)?;
            let mut versions = BTreeMap::new();
            for key in FIELDS {
                let local = existing.stamp(key);
                let other = incoming.stamp(key);
                if other > local {
                    merged[key] = remote[key].clone();
                    versions.insert(key.to_owned(), other);
                } else {
                    versions.insert(key.to_owned(), local);
                }
            }
            // A tombstone is permanent. A stale edit cannot resurrect a deleted item.
            merged["deleted"] = json!(existing.deleted || incoming.deleted);
            let mut item: Item = serde_json::from_value(merged)?;
            if item.deleted && item.kind == "note" {
                for name in existing
                    .purged_attachments
                    .iter()
                    .chain(incoming.purged_attachments.iter())
                {
                    if !item.purged_attachments.contains(name) {
                        item.purged_attachments.push(name.clone());
                    }
                }
                Self::clear_deleted_note(&mut item);
                item.purged_attachments.sort();
            }
            item.field_versions = versions;
            if (incoming.updated_at, &incoming.revision) > (existing.updated_at, &existing.revision)
            {
                item.updated_at = incoming.updated_at;
                item.revision = incoming.revision;
            }
            if item != existing {
                self.put(&item)?;
            }
        }
        for attachment in snapshot.attachments {
            let path = self
                .root
                .join("attachments")
                .join(Self::attachment_name(&attachment.name)?);
            if !path.exists() {
                fs::write(path, STANDARD.decode(attachment.data)?)?;
            }
        }
        self.purge_bin(now())?;
        self.cleanup_purged_attachments()?;
        Ok(())
    }

    fn due_reminders(&mut self) -> Result<Vec<Item>> {
        let timestamp = now();
        let mut due = Vec::new();
        for mut item in self.scheduled_items(ACTIVE_TODO, "reminderAt", timestamp)? {
            let Some(at) = item.reminder_at else { continue };
            if item.deleted
                || item.archived
                || item.completed
                || item.kind != "todo"
                || at > timestamp
            {
                continue;
            }
            let previous: Option<i64> = self
                .db
                .query_row(
                    "SELECT due FROM reminder_history WHERE id=?1",
                    [&item.id],
                    |r| r.get(0),
                )
                .optional()?;
            if previous == Some(at) {
                continue;
            }
            self.db.execute("INSERT INTO reminder_history VALUES (?1,?2) ON CONFLICT(id) DO UPDATE SET due=excluded.due", params![item.id, at])?;
            due.push(item.clone());
            let next = item
                .repeat_minutes
                .and_then(|m| m.checked_mul(60_000))
                .filter(|m| *m > 0)
                .and_then(|m| at.checked_add(((timestamp - at) / m + 1).checked_mul(m)?));
            let previous = item.clone();
            item.reminder_at = next.filter(|next| item.repeat_until.is_none_or(|end| *next <= end));
            item.touch(&previous, ["reminderAt".into()]);
            self.put(&item)?;
        }
        Ok(due)
    }

    fn background_tick(&mut self) -> Result<Value> {
        let purged = self.purge_bin(now())?;
        let due = self.due_reminders()?;
        let reminder: Option<i64> = self.db.query_row(&format!(
            "SELECT MIN(json_extract(data,'$.reminderAt')) FROM items LEFT JOIN reminder_history ON items.id=reminder_history.id WHERE {ACTIVE_TODO} AND (reminder_history.due IS NULL OR reminder_history.due != json_extract(data,'$.reminderAt'))"
        ), [], |row| row.get(0))?;
        let trash: Option<i64> = self.db.query_row(
            &format!(
                "SELECT MIN(json_extract(data,'$.trashedAt')) FROM items WHERE {TRASHED_NOTE}"
            ),
            [],
            |row| row.get(0),
        )?;
        let next = reminder
            .into_iter()
            .chain(trash.map(|at| at.saturating_add(BIN_RETENTION_MS)))
            .min();
        Ok(json!({"due":due,"purged":purged,"nextWakeAt":next}))
    }

    pub fn call(&mut self, request: Value) -> Result<Value> {
        let args = &request["args"];
        let op = require(&request, "op")?;
        if matches!(
            op.as_str(),
            "list" | "search" | "due" | "patch" | "purge_bin"
        ) {
            self.purge_bin(now())?;
        }
        match op.as_str() {
            "list" => Ok(json!(self
                .items()?
                .into_iter()
                .filter(|x| !x.deleted)
                .collect::<Vec<_>>())),
            "purge_bin" => Ok(json!(true)),
            "create" => Ok(json!(self.create(args)?)),
            "patch" => Ok(json!(self.patch(args)?)),
            "reorder_folders" => Ok(json!(self.reorder_folders(args)?)),
            "search" => Ok(json!(self.search(&require(args, "query")?)?)),
            "attach" => Ok(json!(self.save_attachment(args)?)),
            "attachment" => Ok(json!(STANDARD.encode(fs::read(
                self.root
                    .join("attachments")
                    .join(Self::attachment_name(&require(args, "name")?)?)
            )?))),
            "due" => Ok(json!(self.due_reminders()?)),
            "background_tick" => self.background_tick(),
            "format" => Ok(json!(tidy_markdown(&require(args, "text")?))),
            "settings" => Ok(json!({
                "geminiConfigured": self.setting("gemini_key")?.is_some_and(|x| !x.is_empty()),
                "geminiModel": self.setting("gemini_model")?.unwrap_or_else(|| "gemini-3.1-flash-lite".into()),
                "driveConnected": self.setting("drive_refresh")?.is_some_and(|x| !x.is_empty()) || self.setting("drive_access")?.is_some_and(|x| !x.is_empty()),
                "lastSync": self.setting("last_sync")?,
            })),
            "gemini_config" => {
                if let Some(key) = args["key"].as_str() {
                    self.set_setting("gemini_key", key)?;
                }
                if let Some(model) = args["model"].as_str() {
                    self.set_setting("gemini_model", model)?;
                }
                Ok(json!(true))
            }
            "gemini" => online::gemini(self, args),
            "drive_config" => online::configure(self, args),
            "drive_connect" => online::connect(self, args),
            "drive_exchange" => online::exchange(self, args),
            "drive_disconnect" => {
                self.set_setting("drive_refresh", "")?;
                self.set_setting("drive_access", "")?;
                self.set_setting("last_sync", "")?;
                Ok(json!(true))
            }
            "sync" => online::sync(self),
            _ => Err("Unknown operation".into()),
        }
    }
}

pub fn dispatch(root: &Path, request: &str) -> String {
    let result = (|| {
        let request: Value = serde_json::from_str(request)?;
        let _guard = if matches!(
            request["op"].as_str(),
            Some("gemini" | "sync" | "drive_connect" | "drive_exchange")
        ) {
            None
        } else {
            Some(WRITES.lock().map_err(|_| "Workspace lock failed")?)
        };
        Store::open(root)?.call(request)
    })();
    match result {
        Ok(value) => json!({"ok":true,"value":value}).to_string(),
        Err(error) => json!({"ok":false,"error":error.to_string()}).to_string(),
    }
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_plico_app_NativeCore_call(
    mut env: jni::JNIEnv,
    _class: jni::objects::JObject,
    root: jni::objects::JString,
    request: jni::objects::JString,
) -> jni::sys::jstring {
    let output = (|| {
        let root: String = env.get_string(&root).ok()?.into();
        let request: String = env.get_string(&request).ok()?.into();
        Some(dispatch(Path::new(&root), &request))
    })()
    .unwrap_or_else(|| json!({"ok":false,"error":"Invalid request"}).to_string());
    env.new_string(output)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;

    struct TestData(PathBuf);
    impl TestData {
        fn new() -> Self {
            Self(std::env::temp_dir().join(format!("plico-test-{}", Uuid::new_v4())))
        }
        fn open(&self) -> Store {
            Store::open(&self.0).unwrap()
        }
    }
    impl Drop for TestData {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn persists_searchable_markdown_and_nested_folders() {
        let data = TestData::new();
        let mut store = data.open();
        let folder = store
            .create(&json!({"kind":"folder","title":"Personal"}))
            .unwrap();
        let child = store
            .create(&json!({"kind":"folder","title":"Ideas","folderId":folder.id}))
            .unwrap();
        let note = store
            .create(&json!({"kind":"note","title":"Garden","folderId":child.id}))
            .unwrap();
        store.patch(&json!({"id":note.id,"patch":{"body":"# Planting\n- [ ] Water basil","favorite":true}})).unwrap();
        assert!(store
            .patch(&json!({"id":folder.id,"patch":{"folderId":child.id}}))
            .is_err());
        drop(store);
        let mut store = data.open();
        let found = store.search("water bas").unwrap();
        assert_eq!(found[0].id, note.id);
        assert!(found[0].favorite);
        store
            .patch(&json!({"id":child.id,"patch":{"deleted":true}}))
            .unwrap();
        assert_eq!(store.get(&note.id).unwrap().folder_id, Some(folder.id));
        store
            .patch(&json!({"id":note.id,"patch":{"deleted":true}}))
            .unwrap();
        assert!(store.search("water").unwrap().is_empty());
    }

    #[test]
    fn independent_field_changes_and_attachments_merge_both_ways() {
        let a = TestData::new();
        let b = TestData::new();
        let mut a = a.open();
        let mut b = b.open();
        let note = a.create(&json!({"kind":"note","title":"Draft"})).unwrap();
        b.merge(a.snapshot().unwrap()).unwrap();
        a.patch(&json!({"id":note.id,"patch":{"body":"# Updated on Windows"}}))
            .unwrap();
        b.patch(&json!({"id":note.id,"patch":{"favorite":true,"openedAt":now()}}))
            .unwrap();
        let attachment = b
            .save_attachment(&json!({"name":"file.png","data":STANDARD.encode(b"image")}))
            .unwrap();
        a.merge(b.snapshot().unwrap()).unwrap();
        b.merge(a.snapshot().unwrap()).unwrap();
        let merged = a.get(&note.id).unwrap();
        assert_eq!(merged, b.get(&note.id).unwrap());
        assert!(merged.favorite);
        assert_eq!(merged.body, "# Updated on Windows");
        assert_eq!(
            fs::read(a.root.join("attachments").join(attachment)).unwrap(),
            b"image"
        );
        a.patch(&json!({"id":note.id,"patch":{"deleted":true}}))
            .unwrap();
        b.patch(&json!({"id":note.id,"patch":{"body":"Stale offline edit"}}))
            .unwrap();
        b.merge(a.snapshot().unwrap()).unwrap();
        assert!(b.get(&note.id).unwrap().deleted);
    }

    #[test]
    fn note_bin_restores_and_expires_without_resurrection() {
        let a = TestData::new();
        let b = TestData::new();
        let mut store = a.open();
        let mut peer = b.open();
        let note = store
            .create(&json!({"kind":"note","title":"Temporary"}))
            .unwrap();
        let file = store
            .save_attachment(&json!({"name":"note.txt","data":STANDARD.encode(b"attachment")}))
            .unwrap();
        store
            .patch(
                &json!({"id":note.id,"patch":{"body":format!("secret [file](attachment:{file})")}}),
            )
            .unwrap();
        peer.merge(store.snapshot().unwrap()).unwrap();
        let timestamp = now();
        store
            .patch(&json!({"id":note.id,"patch":{"trashedAt":timestamp}}))
            .unwrap();
        assert!(store.search("secret").unwrap().is_empty());
        assert!(!store.get(&note.id).unwrap().deleted);
        store.purge_bin(timestamp + BIN_RETENTION_MS - 1).unwrap();
        assert!(!store.get(&note.id).unwrap().deleted);
        store
            .patch(&json!({"id":note.id,"patch":{"trashedAt":null}}))
            .unwrap();
        assert_eq!(store.search("secret").unwrap().len(), 1);
        store
            .patch(&json!({"id":note.id,"patch":{"trashedAt":timestamp}}))
            .unwrap();
        store.purge_bin(timestamp + BIN_RETENTION_MS).unwrap();
        let expired = store.get(&note.id).unwrap();
        assert!(expired.deleted && expired.body.is_empty() && expired.title.is_empty());
        assert!(!store.root.join("attachments").join(&file).exists());
        peer.merge(store.snapshot().unwrap()).unwrap();
        store.merge(peer.snapshot().unwrap()).unwrap();
        assert!(store.get(&note.id).unwrap().deleted);
        assert!(!peer.root.join("attachments").join(&file).exists());
        let todo = store
            .create(&json!({"kind":"todo","title":"Task"}))
            .unwrap();
        assert!(store
            .patch(&json!({"id":todo.id,"patch":{"trashedAt":timestamp}}))
            .is_err());
    }

    #[test]
    fn background_scheduler_tracks_only_pending_reminders_and_bin() {
        let data = TestData::new();
        let mut store = data.open();
        assert_eq!(store.background_tick().unwrap()["nextWakeAt"], Value::Null);
        let note = store
            .create(&json!({"kind":"note","title":"Discarded"}))
            .unwrap();
        let task = store
            .create(&json!({"kind":"todo","title":"Reminder"}))
            .unwrap();
        let timestamp = now();
        store
            .patch(&json!({"id":note.id,"patch":{"trashedAt":timestamp}}))
            .unwrap();
        store
            .patch(&json!({"id":task.id,"patch":{"reminderAt":timestamp+60_000}}))
            .unwrap();
        assert_eq!(
            store.background_tick().unwrap()["nextWakeAt"],
            json!(timestamp + 60_000)
        );
        store
            .patch(&json!({"id":task.id,"patch":{"completed":true}}))
            .unwrap();
        assert_eq!(
            store.background_tick().unwrap()["nextWakeAt"],
            json!(timestamp + BIN_RETENTION_MS)
        );
        store
            .patch(&json!({"id":note.id,"patch":{"trashedAt":null}}))
            .unwrap();
        assert_eq!(store.background_tick().unwrap()["nextWakeAt"], Value::Null);
    }

    #[test]
    fn reminders_repeat_once_and_respect_completion() {
        let data = TestData::new();
        let mut store = data.open();
        let todo = store
            .create(&json!({"kind":"todo","title":"Water plants"}))
            .unwrap();
        store
            .patch(&json!({"id":todo.id,"patch":{"reminderAt":now()-1000,"repeatMinutes":60}}))
            .unwrap();
        assert_eq!(store.due_reminders().unwrap().len(), 1);
        assert!(store.due_reminders().unwrap().is_empty());
        assert!(store.get(&todo.id).unwrap().reminder_at.unwrap() > now());
        store
            .patch(&json!({"id":todo.id,"patch":{"reminderAt":now()-1000,"completed":true}}))
            .unwrap();
        assert!(store.due_reminders().unwrap().is_empty());
    }

    #[test]
    fn folder_order_is_persistent_validated_and_synced() {
        let first = TestData::new();
        let second = TestData::new();
        let mut a = first.open();
        let mut b = second.open();
        let alpha = a.create(&json!({"kind":"folder","title":"Alpha"})).unwrap();
        let beta = a.create(&json!({"kind":"folder","title":"Beta"})).unwrap();
        let child = a
            .create(&json!({"kind":"folder","title":"Child","folderId":alpha.id}))
            .unwrap();
        b.merge(a.snapshot().unwrap()).unwrap();
        let ordered = a
            .reorder_folders(&json!({"folderId":null,"ids":[beta.id,alpha.id]}))
            .unwrap();
        assert_eq!(ordered[0].folder_order, Some(0));
        assert_eq!(ordered[1].folder_order, Some(1));
        assert!(a
            .reorder_folders(&json!({"folderId":null,"ids":[beta.id,beta.id]}))
            .is_err());
        assert!(a
            .reorder_folders(&json!({"folderId":null,"ids":[beta.id,child.id]}))
            .is_err());
        b.merge(a.snapshot().unwrap()).unwrap();
        assert_eq!(b.get(&alpha.id).unwrap().folder_order, Some(1));
        a.patch(&json!({"id":beta.id,"patch":{"folderId":alpha.id}}))
            .unwrap();
        assert_eq!(a.get(&beta.id).unwrap().folder_order, None);
        drop(a);
        assert_eq!(first.open().get(&alpha.id).unwrap().folder_order, Some(1));
    }
}
