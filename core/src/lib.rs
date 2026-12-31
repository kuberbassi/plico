use base64::{engine::general_purpose::STANDARD, Engine};
use flate2::{read::GzDecoder, write::GzEncoder, Compression};
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{
    collections::{BTreeMap, HashMap, HashSet},
    fs,
    io::{Read, Write},
    path::{Path, PathBuf},
    sync::Mutex,
    time::Duration,
};
use uuid::Uuid;

mod ai_safety;
mod online;

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error + Send + Sync>>;
pub(crate) static WRITES: Mutex<()> = Mutex::new(());
#[cfg(test)]
const BIN_RETENTION_MS: i64 = 15 * 24 * 60 * 60 * 1000;
const MAX_ATTACHMENT_BYTES: usize = 10 * 1024 * 1024;
const MAX_BACKUP_BYTES: usize = 25 * 1024 * 1024;
const MAX_DECOMPRESSED_BYTES: usize = 50 * 1024 * 1024;
const BACKUP_FORMAT: &str = "plico-backup";
const BACKUP_SCHEMA_VERSION: u32 = 1;
const ACTIVE_TODO: &str = "json_extract(data,'$.kind')='todo' AND json_extract(data,'$.deleted')=0 AND json_extract(data,'$.archived')=0 AND json_extract(data,'$.completed')=0 AND json_extract(data,'$.reminderAt') IS NOT NULL";
const TRASHED_NOTE: &str = "json_extract(data,'$.kind')='note' AND json_extract(data,'$.deleted')=0 AND json_extract(data,'$.trashedAt') IS NOT NULL";

const FIELDS: [&str; 14] = [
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
    "createdAt",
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

fn default_schema_version() -> u32 {
    BACKUP_SCHEMA_VERSION
}

fn sha256_hex(bytes: &[u8]) -> String {
    Sha256::digest(bytes)
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect()
}

pub(crate) fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (&x, &y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

fn write_atomic(path: &Path, bytes: &[u8]) -> Result<()> {
    let parent = path.parent().ok_or("Invalid destination path")?;
    let tmp = parent.join(format!(".{}.tmp", Uuid::new_v4()));
    fs::write(&tmp, bytes)?;
    if let Err(err) = fs::rename(&tmp, path) {
        let _ = fs::remove_file(&tmp);
        return Err(err.into());
    }
    Ok(())
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct SyncedGemini {
    pub key: String,
    pub model: String,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Snapshot {
    #[serde(default = "default_schema_version")]
    pub schema_version: u32,
    pub items: Vec<Item>,
    pub attachments: Vec<Attachment>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sync_gemini: Option<SyncedGemini>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub(crate) struct Attachment {
    name: String,
    data: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct BackupPreferences {
    #[serde(default)]
    drive_was_connected: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    gemini_model: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct BackupBundle {
    format: String,
    schema_version: u32,
    exported_at: i64,
    sha256: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    preferences: Option<BackupPreferences>,
    items: Vec<Item>,
    attachments: Vec<Attachment>,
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
             PRAGMA synchronous=NORMAL;
             PRAGMA foreign_keys=ON;
             PRAGMA temp_store=MEMORY;
             PRAGMA wal_autocheckpoint=1000;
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
        if item.created_at <= 0 {
            return Err("Date must be valid".into());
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

    fn tombstone_trashed_note(&mut self, mut item: Item) -> Result<()> {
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
        self.put(&item)
    }

    pub(crate) fn bin_retention_days(&self) -> Result<i64> {
        let parsed = self
            .setting("bin_retention_days")?
            .and_then(|s| s.trim().parse::<i64>().ok())
            .unwrap_or(15);
        Ok(match parsed {
            15 | 30 | 60 | 90 => parsed,
            _ => 15,
        })
    }

    pub(crate) fn bin_retention_ms(&self) -> Result<i64> {
        Ok(self.bin_retention_days()? * 24 * 60 * 60 * 1000)
    }

    pub(crate) fn purge_bin(&mut self, timestamp: i64) -> Result<bool> {
        let retention_ms = self.bin_retention_ms()?;
        let mut purged = false;
        for item in self.scheduled_items(TRASHED_NOTE, "trashedAt", timestamp - retention_ms)? {
            if item.kind != "note"
                || item.deleted
                || !item
                    .trashed_at
                    .is_some_and(|at| at <= timestamp - retention_ms)
            {
                continue;
            }
            self.tombstone_trashed_note(item)?;
            purged = true;
        }
        if purged {
            self.cleanup_purged_attachments()?;
        }
        Ok(purged)
    }

    pub(crate) fn empty_bin(&mut self) -> Result<usize> {
        let mut deleted = 0usize;
        for item in self.items()? {
            if item.kind != "note" || item.deleted || item.trashed_at.is_none() {
                continue;
            }
            self.tombstone_trashed_note(item)?;
            deleted += 1;
        }
        if deleted > 0 {
            self.cleanup_purged_attachments()?;
        }
        Ok(deleted)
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
        let trimmed = query.trim();
        if trimmed.is_empty() {
            return Ok(vec![]);
        }
        let terms: Vec<String> = trimmed
            .split_whitespace()
            .filter(|s| !s.is_empty())
            .map(|s| format!("\"{}\"*", s.replace('"', "\"\"")))
            .collect();
        let mut items = Vec::new();
        let mut seen = std::collections::HashSet::new();
        if !terms.is_empty() {
            if let Ok(mut statement) = self.db.prepare("SELECT items.data FROM item_search JOIN items ON items.id=item_search.id WHERE item_search MATCH ?1 ORDER BY rank") {
                if let Ok(rows) = statement.query_map([terms.join(" AND ")], |r| r.get::<_, String>(0)) {
                    for row in rows.flatten() {
                        if let Ok(item) = serde_json::from_str::<Item>(&row) {
                            if !item.deleted && item.trashed_at.is_none() && seen.insert(item.id.clone()) {
                                items.push(item);
                            }
                        }
                    }
                }
            }
        }
        // Fallback substring match so punctuation, URLs, symbols (e.g. C++, v1.0, partial words)
        // always return accurate results even when FTS5 tokenization skips them.
        if items.is_empty() {
            let needle = trimmed.to_lowercase();
            let mut tokens: Vec<&str> = needle.split_whitespace().collect();
            tokens.retain(|t| !t.is_empty());
            for item in self.items()? {
                if item.deleted || item.trashed_at.is_some() || seen.contains(&item.id) {
                    continue;
                }
                let haystack = format!("{}\n{}", item.title.to_lowercase(), item.body.to_lowercase());
                if tokens.iter().all(|t| haystack.contains(t)) {
                    seen.insert(item.id.clone());
                    items.push(item);
                }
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
            || name.len() > 128
            || name.starts_with('.')
            || !name
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_' || c == '.')
            || name.contains("..")
        {
            return Err("Invalid attachment name".into());
        }
        Ok(name)
    }

    pub(crate) fn save_attachment_bytes(&self, extension: &str, data: &[u8]) -> Result<String> {
        let ext = extension.to_ascii_lowercase();
        let ext = if !ext.is_empty() && ext.len() <= 8 && ext.chars().all(|c| c.is_ascii_alphanumeric()) {
            ext
        } else {
            "bin".into()
        };
        if data.len() > MAX_ATTACHMENT_BYTES {
            return Err("Attachment exceeds 10 MB limit".into());
        }
        let name = format!("{}.{}", Uuid::new_v4(), ext);
        write_atomic(&self.root.join("attachments").join(&name), data)?;
        Ok(name)
    }

    fn save_attachment(&self, args: &Value) -> Result<String> {
        let original = require(args, "name")?;
        let extension = original
            .rsplit('.')
            .next()
            .unwrap_or("bin")
            .to_ascii_lowercase();
        let data = STANDARD.decode(require(args, "data")?)?;
        self.save_attachment_bytes(&extension, &data)
    }

    pub(crate) fn snapshot(&self) -> Result<Snapshot> {
        let mut items = self.items()?;
        items.sort_by(|a, b| a.id.cmp(&b.id));
        let mut attachments = Vec::new();
        for entry in fs::read_dir(self.root.join("attachments"))? {
            let entry = entry?;
            if !entry.file_type()?.is_file() {
                continue;
            }
            let name = entry.file_name().to_string_lossy().into_owned();
            if Self::attachment_name(&name).is_err() {
                continue;
            }
            let bytes = fs::read(entry.path())?;
            if bytes.len() > MAX_ATTACHMENT_BYTES {
                continue;
            }
            attachments.push(Attachment {
                name,
                data: STANDARD.encode(bytes),
            });
        }
        attachments.sort_by(|a, b| a.name.cmp(&b.name));
        Ok(Snapshot {
            schema_version: BACKUP_SCHEMA_VERSION,
            items,
            attachments,
            sync_gemini: None,
        })
    }

    pub(crate) fn sync_snapshot(&self) -> Result<Snapshot> {
        let mut snap = self.snapshot()?;
        let key = self.setting("gemini_key")?.unwrap_or_default();
        let model = self
            .setting("gemini_model")?
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "gemini-3.1-flash-lite".into());
        let ts = self
            .setting("gemini_updated_at")?
            .and_then(|s| s.parse::<i64>().ok())
            .unwrap_or(0);
        // Existing pre-sync keys without a timestamp still propagate (ts=1) to devices without one.
        let effective_ts = if ts > 0 {
            ts
        } else if !key.is_empty() {
            1
        } else {
            0
        };
        if effective_ts > 0 {
            snap.sync_gemini = Some(SyncedGemini {
                key,
                model,
                updated_at: effective_ts,
            });
        }
        Ok(snap)
    }

    fn repair_orphaned_folders(&mut self) -> Result<usize> {
        let all = self.items()?;
        let live_folders: HashMap<String, Option<String>> = all
            .iter()
            .filter(|i| i.kind == "folder" && !i.deleted)
            .map(|i| (i.id.clone(), i.folder_id.clone()))
            .collect();
        let mut repairs: Vec<Item> = Vec::new();
        for item in &all {
            if item.deleted {
                continue;
            }
            let Some(ref target_folder) = item.folder_id else {
                continue;
            };
            // Check orphan (missing or deleted parent) OR cycle (concurrent offline cross-move)
            let mut cursor = Some(target_folder.clone());
            let mut seen = HashSet::new();
            let mut needs_repair = false;
            if item.kind == "folder" {
                seen.insert(item.id.clone());
            }
            while let Some(current) = cursor {
                if !seen.insert(current.clone()) {
                    needs_repair = true;
                    break;
                }
                match live_folders.get(&current) {
                    Some(next) => cursor = next.clone(),
                    None => {
                        needs_repair = true;
                        break;
                    }
                }
            }
            if needs_repair {
                let mut fixed = item.clone();
                fixed.folder_id = None;
                let mut changed = vec!["folderId".to_owned()];
                if fixed.kind == "folder" {
                    fixed.folder_order = None;
                    changed.push("folderOrder".to_owned());
                }
                fixed.touch(item, changed);
                repairs.push(fixed);
            }
        }
        if !repairs.is_empty() {
            let tx = self.db.transaction()?;
            for item in &repairs {
                tx.execute(
                    "INSERT INTO items VALUES (?1,?2,?3,?4)
                     ON CONFLICT(id) DO UPDATE SET data=excluded.data,updated=excluded.updated,revision=excluded.revision",
                    params![item.id, serde_json::to_string(item)?, item.updated_at, item.revision],
                )?;
            }
            tx.commit()?;
        }
        Ok(repairs.len())
    }

    pub(crate) fn merge(&mut self, snapshot: Snapshot) -> Result<(usize, usize)> {
        if snapshot.schema_version > BACKUP_SCHEMA_VERSION {
            return Err("Backup or sync snapshot requires a newer version of Plico".into());
        }
        // Validate every attachment before mutating SQLite so merge stays atomic/fail-closed.
        let mut decoded_attachments: Vec<(String, Vec<u8>)> = Vec::with_capacity(snapshot.attachments.len());
        for attachment in snapshot.attachments {
            let name = Self::attachment_name(&attachment.name)?.to_owned();
            let bytes = STANDARD.decode(attachment.data)?;
            if bytes.len() > MAX_ATTACHMENT_BYTES {
                return Err("Incoming attachment exceeds 10 MB limit".into());
            }
            decoded_attachments.push((name, bytes));
        }

        // Compute merged items in memory first, then commit in a single SQLite transaction.
        let mut updates: Vec<Item> = Vec::new();
        for mut incoming in snapshot.items {
            if !["note", "todo", "folder"].contains(&incoming.kind.as_str()) {
                return Err("Invalid item kind in snapshot".into());
            }
            if incoming.deleted && incoming.kind == "note" {
                Self::clear_deleted_note(&mut incoming);
            }
            let Ok(existing) = self.get(&incoming.id) else {
                updates.push(incoming);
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
                updates.push(item);
            }
        }

        let item_count = updates.len();
        if !updates.is_empty() {
            let tx = self.db.transaction()?;
            for item in &updates {
                tx.execute(
                    "INSERT INTO items VALUES (?1,?2,?3,?4)
                     ON CONFLICT(id) DO UPDATE SET data=excluded.data,updated=excluded.updated,revision=excluded.revision",
                    params![item.id, serde_json::to_string(item)?, item.updated_at, item.revision],
                )?;
                tx.execute("DELETE FROM item_search WHERE id=?1", [&item.id])?;
                if !item.deleted && item.trashed_at.is_none() {
                    tx.execute(
                        "INSERT INTO item_search VALUES (?1,?2,?3)",
                        params![item.id, item.title, item.body],
                    )?;
                }
            }
            tx.commit()?;
        }

        let mut written_attachments = 0usize;
        for (name, bytes) in decoded_attachments {
            let path = self.root.join("attachments").join(&name);
            if !path.exists() {
                write_atomic(&path, &bytes)?;
                written_attachments += 1;
            }
        }
        self.repair_orphaned_folders()?;
        // Sync Gemini key & model only from Drive appDataFolder snapshots (never exported in .plico.gz backups).
        if let Some(remote_g) = snapshot.sync_gemini {
            let local_ts = self
                .setting("gemini_updated_at")?
                .and_then(|s| s.parse::<i64>().ok())
                .unwrap_or(0);
            let local_key = self.setting("gemini_key")?.unwrap_or_default();
            let effective_local_ts = if local_ts > 0 {
                local_ts
            } else if !local_key.is_empty() {
                1
            } else {
                0
            };
            let model_ok = remote_g
                .model
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '.');
            if remote_g.updated_at > effective_local_ts {
                self.set_setting("gemini_key", &remote_g.key)?;
                if model_ok && !remote_g.model.is_empty() {
                    self.set_setting("gemini_model", &remote_g.model)?;
                }
                self.set_setting("gemini_updated_at", &remote_g.updated_at.to_string())?;
            }
        }
        self.purge_bin(now())?;
        self.cleanup_purged_attachments()?;
        Ok((item_count, written_attachments))
    }

    fn build_backup_json(&self) -> Result<(String, String)> {
        // Ensure committed WAL frames are checkpointed before snapshotting.
        let _ = self.db.execute_batch("PRAGMA wal_checkpoint(PASSIVE);");
        let snap = self.snapshot()?;
        let payload = serde_json::to_vec(&json!({
            "items": snap.items,
            "attachments": snap.attachments,
        }))?;
        let digest = sha256_hex(&payload);
        let drive_was_connected = self
            .setting("drive_refresh")?
            .is_some_and(|s| !s.is_empty())
            || self
                .setting("drive_access")?
                .is_some_and(|s| !s.is_empty());
        let gemini_model = self.setting("gemini_model")?.filter(|s| !s.is_empty());
        let bundle = BackupBundle {
            format: BACKUP_FORMAT.into(),
            schema_version: BACKUP_SCHEMA_VERSION,
            exported_at: now(),
            sha256: digest.clone(),
            // Non-sensitive setup hints only — never OAuth tokens or API keys.
            preferences: Some(BackupPreferences {
                drive_was_connected,
                gemini_model,
            }),
            items: snap.items,
            attachments: snap.attachments,
        };
        Ok((serde_json::to_string(&bundle)?, digest))
    }

    fn export_backup(&self) -> Result<String> {
        Ok(self.build_backup_json()?.0)
    }

    fn export_backup_compressed(&self) -> Result<Value> {
        let (json_text, digest) = self.build_backup_json()?;
        let raw_bytes = json_text.len();
        let mut encoder = GzEncoder::new(Vec::new(), Compression::default());
        encoder.write_all(json_text.as_bytes())?;
        let compressed = encoder.finish()?;
        let compressed_bytes = compressed.len();
        let saved_pct = if raw_bytes > 0 {
            (((raw_bytes as f64 - compressed_bytes as f64) / raw_bytes as f64) * 100.0)
                .round()
                .clamp(0.0, 99.0) as u32
        } else {
            0
        };
        Ok(json!({
            "data": STANDARD.encode(&compressed),
            "rawBytes": raw_bytes,
            "compressedBytes": compressed_bytes,
            "savedPercent": saved_pct,
            "sha256": digest,
        }))
    }

    fn import_backup(&mut self, input: &str) -> Result<Value> {
        let trimmed = input.trim();
        let (json_text, was_compressed, input_bytes) = if trimmed.starts_with('{') {
            if trimmed.len() > MAX_DECOMPRESSED_BYTES {
                return Err("Backup file exceeds 50 MB limit".into());
            }
            (trimmed.to_owned(), false, trimmed.len())
        } else {
            let decoded = STANDARD.decode(trimmed)?;
            if decoded.len() > MAX_BACKUP_BYTES {
                return Err("Compressed backup exceeds 25 MB limit".into());
            }
            if decoded.len() >= 2 && decoded[0] == 0x1f && decoded[1] == 0x8b {
                let decoder = GzDecoder::new(&decoded[..]);
                let mut out = Vec::new();
                decoder
                    .take((MAX_DECOMPRESSED_BYTES + 1) as u64)
                    .read_to_end(&mut out)?;
                if out.len() > MAX_DECOMPRESSED_BYTES {
                    return Err("Decompressed backup exceeds 50 MB safety limit".into());
                }
                (String::from_utf8(out)?, true, decoded.len())
            } else {
                return Err("Not a valid Plico backup file".into());
            }
        };
        let bundle: BackupBundle = serde_json::from_str(&json_text)?;
        if bundle.format != BACKUP_FORMAT {
            return Err("Not a valid Plico backup file".into());
        }
        if bundle.schema_version != BACKUP_SCHEMA_VERSION {
            return Err("Unsupported backup schema version".into());
        }
        let payload = serde_json::to_vec(&json!({
            "items": bundle.items,
            "attachments": bundle.attachments,
        }))?;
        let computed = sha256_hex(&payload);
        if !constant_time_eq(computed.as_bytes(), bundle.sha256.trim().to_ascii_lowercase().as_bytes()) {
            return Err("Backup integrity check failed (file may be corrupted or modified)".into());
        }
        let prefs = bundle.preferences.unwrap_or_default();
        let (items, attachments) = self.merge(Snapshot {
            schema_version: bundle.schema_version,
            items: bundle.items,
            attachments: bundle.attachments,
            sync_gemini: None,
        })?;
        // Restore non-sensitive model preference if none is already configured.
        if let Some(ref model) = prefs.gemini_model {
            if self.setting("gemini_model")?.is_none()
                && model
                    .chars()
                    .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '.')
            {
                self.set_setting("gemini_model", model)?;
            }
        }
        Ok(json!({
            "importedItems": items,
            "importedAttachments": attachments,
            "driveWasConnected": prefs.drive_was_connected,
            "geminiModel": prefs.gemini_model,
            "compressed": was_compressed,
            "inputBytes": input_bytes,
            "rawBytes": json_text.len(),
        }))
    }

    fn integrity_check(&self) -> Result<Value> {
        let pragma: String = self
            .db
            .query_row("PRAGMA integrity_check", [], |r| r.get(0))?;
        let items = self.items()?;
        let live_searchable = items.iter().filter(|i| !i.deleted && i.trashed_at.is_none()).count();
        let fts_count: i64 = self
            .db
            .query_row("SELECT COUNT(*) FROM item_search", [], |r| r.get(0))?;
        let attachment_count = fs::read_dir(self.root.join("attachments"))?
            .filter_map(|e| e.ok())
            .filter(|e| e.file_type().map(|t| t.is_file()).unwrap_or(false))
            .count();
        Ok(json!({
            "ok": pragma == "ok" && fts_count as usize == live_searchable,
            "sqlite": pragma,
            "items": live_searchable,
            "trashed": items.iter().filter(|i| !i.deleted && i.trashed_at.is_some()).count(),
            "tombstones": items.iter().filter(|i| i.deleted).count(),
            "ftsRows": fts_count,
            "attachments": attachment_count,
        }))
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
        let retention_ms = self.bin_retention_ms()?;
        let next = reminder
            .into_iter()
            .chain(trash.map(|at| at.saturating_add(retention_ms)))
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
            "empty_bin" => Ok(json!({ "deleted": self.empty_bin()? })),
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
            "export_backup" => Ok(json!(self.export_backup()?)),
            "export_backup_compressed" => self.export_backup_compressed(),
            "import_backup" => self.import_backup(&require(args, "data")?),
            "integrity_check" => self.integrity_check(),
            "format" => Ok(json!(tidy_markdown(&require(args, "text")?))),
            "table_offline" => Ok(json!(ai_safety::text_to_table_offline(&require(args, "text")?)?)),
            "settings" => Ok(json!({
                "geminiConfigured": self.setting("gemini_key")?.is_some_and(|x| !x.is_empty()),
                "geminiModel": self.setting("gemini_model")?.unwrap_or_else(|| "gemini-3.1-flash-lite".into()),
                "driveOAuthConfigured": self.setting("drive_client_id")?.is_some_and(|x| !x.is_empty()),
                "driveConnected": self.setting("drive_refresh")?.is_some_and(|x| !x.is_empty()) || self.setting("drive_access")?.is_some_and(|x| !x.is_empty()),
                "lastSync": self.setting("last_sync")?,
                "binRetentionDays": self.bin_retention_days()?,
            })),
            "bin_config" => {
                let days = args["days"].as_i64().unwrap_or(15);
                let safe = match days {
                    15 | 30 | 60 | 90 => days,
                    _ => return Err("Bin retention must be 15, 30, 60, or 90 days".into()),
                };
                self.set_setting("bin_retention_days", &safe.to_string())?;
                Ok(json!({ "binRetentionDays": safe }))
            }
            "gemini_config" => {
                let mut touched = false;
                if let Some(key) = args["key"].as_str() {
                    self.set_setting("gemini_key", key)?;
                    touched = true;
                }
                if let Some(model) = args["model"].as_str() {
                    self.set_setting("gemini_model", model)?;
                    touched = true;
                }
                if touched {
                    self.set_setting("gemini_updated_at", &now().to_string())?;
                }
                Ok(json!(true))
            }
            "gemini" => online::gemini(self, args),
            "gemini_review" => online::gemini_review(self, args),
            "link_preview" => online::link_preview(self, args),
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
            "drive_latest" => online::latest_snapshot(self),
            "drive_download" => online::download_snapshot(self, args),
            "drive_restore" => online::restore_snapshot(self, args),
            _ => Err("Unknown operation".into()),
        }
    }
}

pub fn dispatch(root: &Path, request: &str) -> String {
    let result = (|| {
        let request: Value = serde_json::from_str(request)?;
        let _guard = if matches!(
            request["op"].as_str(),
            Some(
                "gemini"
                    | "gemini_review"
                    | "link_preview"
                    | "sync"
                    | "drive_connect"
                    | "drive_exchange"
                    | "drive_latest"
                    | "drive_download"
                    | "drive_restore"
            )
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
        store.patch(&json!({"id":note.id,"patch":{"body":"# Planting\n- [ ] Water basil\nRef: https://youtu.be/abc123 C++ v1.0","favorite":true}})).unwrap();
        assert!(store
            .patch(&json!({"id":folder.id,"patch":{"folderId":child.id}}))
            .is_err());
        drop(store);
        let mut store = data.open();
        let found = store.search("water bas").unwrap();
        assert_eq!(found[0].id, note.id);
        assert!(found[0].favorite);
        assert_eq!(store.search("youtu.be/abc").unwrap()[0].id, note.id);
        assert_eq!(store.search("C++").unwrap()[0].id, note.id);
        assert_eq!(store.search("v1.0").unwrap()[0].id, note.id);
        assert!(store.search("nonexistent_token_xyz").unwrap().is_empty());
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

    #[test]
    fn backup_export_import_verifies_sha256_excludes_secrets_and_merges() {
        let src_dir = TestData::new();
        let dst_dir = TestData::new();
        let mut src = src_dir.open();
        let mut dst = dst_dir.open();

        src.set_setting("gemini_key", "super-secret-gemini-key").unwrap();
        src.set_setting("drive_refresh", "super-secret-refresh-token").unwrap();
        src.set_setting("drive_access", "super-secret-access-token").unwrap();

        let folder = src.create(&json!({"kind":"folder","title":"Work"})).unwrap();
        let note = src
            .create(&json!({"kind":"note","title":"Roadmap","folderId":folder.id}))
            .unwrap();
        let file = src
            .save_attachment(&json!({"name":"spec.txt","data":STANDARD.encode(b"spec-bytes")}))
            .unwrap();
        src.patch(&json!({"id":note.id,"patch":{"body":format!("## Q1 Plan\n\n[spec](attachment:{file})")}}))
            .unwrap();

        let exported = src.export_backup().unwrap();
        assert!(!exported.contains("super-secret-gemini-key"));
        assert!(!exported.contains("super-secret-refresh-token"));
        assert!(!exported.contains("super-secret-access-token"));

        // Tampering must fail closed.
        let tampered = exported.replace("Q1 Plan", "Hacked!");
        assert!(dst.import_backup(&tampered).is_err());
        assert!(dst.items().unwrap().is_empty());

        // Wrong format must fail closed.
        assert!(dst.import_backup(r#"{"format":"other","schemaVersion":1,"exportedAt":0,"sha256":"","items":[],"attachments":[]}"#).is_err());

        // Valid import restores items, search index, and attachments atomically.
        let summary = dst.import_backup(&exported).unwrap();
        assert_eq!(summary["importedItems"], json!(2));
        assert_eq!(summary["importedAttachments"], json!(1));
        assert_eq!(dst.search("Roadmap").unwrap().len(), 1);
        assert_eq!(
            fs::read(dst.root.join("attachments").join(&file)).unwrap(),
            b"spec-bytes"
        );
        assert_eq!(dst.integrity_check().unwrap()["ok"], json!(true));
    }

    #[test]
    fn merge_repairs_orphaned_items_in_deleted_folder_and_cross_move_cycles() {
        let a_dir = TestData::new();
        let b_dir = TestData::new();
        let mut a = a_dir.open();
        let mut b = b_dir.open();

        // Scenario 1: A deletes folder while offline B creates a note inside it.
        let temp = a.create(&json!({"kind":"folder","title":"Temp"})).unwrap();
        b.merge(a.snapshot().unwrap()).unwrap();
        let orphan = b
            .create(&json!({"kind":"note","title":"Saved note","folderId":temp.id}))
            .unwrap();
        a.patch(&json!({"id":temp.id,"patch":{"deleted":true}}))
            .unwrap();
        a.merge(b.snapshot().unwrap()).unwrap();
        assert!(a.get(&temp.id).unwrap().deleted);
        assert_eq!(a.get(&orphan.id).unwrap().folder_id, None);

        // Scenario 2: Concurrent offline cross-move cycle P->Q and Q->P.
        let p = a.create(&json!({"kind":"folder","title":"P"})).unwrap();
        let q = a.create(&json!({"kind":"folder","title":"Q"})).unwrap();
        b.merge(a.snapshot().unwrap()).unwrap();
        a.patch(&json!({"id":p.id,"patch":{"folderId":q.id}})).unwrap();
        b.patch(&json!({"id":q.id,"patch":{"folderId":p.id}})).unwrap();
        a.merge(b.snapshot().unwrap()).unwrap();
        // Cycle must be broken so at least one folder is back at root.
        let p_after = a.get(&p.id).unwrap().folder_id;
        let q_after = a.get(&q.id).unwrap().folder_id;
        assert!(p_after.is_none() || q_after.is_none());
        assert_eq!(a.integrity_check().unwrap()["ok"], json!(true));
    }

    #[test]
    fn attachment_validation_rejects_traversal_and_oversized_payloads() {
        let dir = TestData::new();
        let store = dir.open();
        for bad in ["", ".", "..", ".hidden", "../evil.png", "a/b.png", "a\\b.png", "foo..bar.png"] {
            assert!(Store::attachment_name(bad).is_err(), "should reject {bad:?}");
        }
        let long_name = format!("{}.png", "a".repeat(130));
        assert!(Store::attachment_name(&long_name).is_err());
        let oversized = vec![0u8; MAX_ATTACHMENT_BYTES + 1];
        assert!(store
            .save_attachment(&json!({"name":"big.bin","data":STANDARD.encode(oversized)}))
            .is_err());
    }

    #[test]
    fn atomic_merge_leaves_db_unchanged_on_invalid_incoming_snapshot() {
        let a_dir = TestData::new();
        let b_dir = TestData::new();
        let mut a = a_dir.open();
        let mut b = b_dir.open();
        let note = a.create(&json!({"kind":"note","title":"ShouldNotPersist"})).unwrap();
        let mut snap = a.snapshot().unwrap();
        snap.attachments.push(Attachment {
            name: "../escape.txt".into(),
            data: STANDARD.encode(b"bad"),
        });
        assert!(b.merge(snap).is_err());
        assert!(b.get(&note.id).is_err());
    }

    #[test]
    fn two_way_sync_convergence_and_idempotency() {
        let a_dir = TestData::new();
        let b_dir = TestData::new();
        let mut a = a_dir.open();
        let mut b = b_dir.open();
        let n = a.create(&json!({"kind":"note","title":"Shared"})).unwrap();
        b.merge(a.snapshot().unwrap()).unwrap();
        // Conflicting edits on same field converge deterministically on both sides.
        a.patch(&json!({"id":n.id,"patch":{"title":"From A","body":"Body A"}})).unwrap();
        b.patch(&json!({"id":n.id,"patch":{"title":"From B","favorite":true}})).unwrap();
        let sa = a.snapshot().unwrap();
        let sb = b.snapshot().unwrap();
        a.merge(sb).unwrap();
        b.merge(sa).unwrap();
        assert_eq!(a.get(&n.id).unwrap(), b.get(&n.id).unwrap());
        assert!(a.get(&n.id).unwrap().favorite);
        assert_eq!(a.get(&n.id).unwrap().body, "Body A");
        // Re-merging identical snapshot is a no-op.
        let (items_changed, files_changed) = a.merge(b.snapshot().unwrap()).unwrap();
        assert_eq!(items_changed, 0);
        assert_eq!(files_changed, 0);
        // Schema version from the future is rejected.
        let mut future = b.snapshot().unwrap();
        future.schema_version = BACKUP_SCHEMA_VERSION + 1;
        assert!(a.merge(future).is_err());
    }

    #[test]
    fn sync_snapshot_propagates_gemini_key_and_removal_while_backups_exclude_it() {
        let dir = std::env::temp_dir().join(format!("plico-gemini-sync-{}", Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        let mut b = Store::open(&dir.join("b")).unwrap();
        dispatch(
            &dir.join("a"),
            &json!({"op":"gemini_config","args":{"key":"AIzaTESTSYNC12345","model":"gemini-3.1-flash-lite"}}).to_string(),
        );
        // Open store handle reading latest SQLite state.
        let a = Store::open(&dir.join("a")).unwrap();
        let sync_a = a.sync_snapshot().unwrap();
        assert!(sync_a.sync_gemini.is_some());
        b.merge(sync_a).unwrap();
        assert_eq!(b.setting("gemini_key").unwrap().as_deref(), Some("AIzaTESTSYNC12345"));

        // Manual backup must still strictly exclude gemini_key.
        let backup_json = a.export_backup().unwrap();
        assert!(!backup_json.contains("AIzaTESTSYNC12345"));
        drop(a);

        // Removing key on A propagates to B on next sync.
        std::thread::sleep(Duration::from_millis(5));
        dispatch(
            &dir.join("a"),
            &json!({"op":"gemini_config","args":{"key":""}}).to_string(),
        );
        let a = Store::open(&dir.join("a")).unwrap();
        b.merge(a.sync_snapshot().unwrap()).unwrap();
        assert_eq!(b.setting("gemini_key").unwrap().as_deref(), Some(""));
        drop(a);
        drop(b);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn stress_500_items_integrity_and_fts_consistency() {
        let dir = TestData::new();
        let peer_dir = TestData::new();
        let mut store = dir.open();
        let mut peer = peer_dir.open();
        let ts = now();
        for i in 0..500 {
            let kind = if i % 3 == 0 { "todo" } else { "note" };
            let item = store
                .create(&json!({"kind":kind,"title":format!("Item {i}")}))
                .unwrap();
            if kind == "note" {
                store
                    .patch(&json!({"id":item.id,"patch":{"body":format!("SearchToken{i} **bold**")}}))
                    .unwrap();
                if i < 50 {
                    store.patch(&json!({"id":item.id,"patch":{"trashedAt":ts}})).unwrap();
                } else if i < 100 {
                    store.patch(&json!({"id":item.id,"patch":{"deleted":true}})).unwrap();
                }
            }
        }
        assert_eq!(store.search("SearchToken250").unwrap().len(), 1);
        let check = store.integrity_check().unwrap();
        assert_eq!(check["ok"], json!(true));
        let backup = store.export_backup().unwrap();
        peer.import_backup(&backup).unwrap();
        assert_eq!(peer.integrity_check().unwrap()["ok"], json!(true));
        assert_eq!(peer.search("SearchToken250").unwrap().len(), 1);
    }

    #[test]
    fn compressed_backup_shrinks_payload_preserves_drive_hint_and_blocks_bad_gzip() {
        let src_dir = TestData::new();
        let dst_dir = TestData::new();
        let mut src = src_dir.open();
        let mut dst = dst_dir.open();

        src.set_setting("drive_refresh", "NEVER_EXPORT_ME").unwrap();
        src.set_setting("gemini_key", "NEVER_EXPORT_KEY").unwrap();
        src.set_setting("gemini_model", "gemini-3.1-flash-lite").unwrap();
        for i in 0..40 {
            let n = src.create(&json!({"kind":"note","title":format!("Journal {i}")})).unwrap();
            src.patch(&json!({"id":n.id,"patch":{"body":"Consistent offline-first notes with gzip backup compression. ".repeat(12)}})).unwrap();
        }

        let gz = src.export_backup_compressed().unwrap();
        let raw = gz["rawBytes"].as_u64().unwrap();
        let comp = gz["compressedBytes"].as_u64().unwrap();
        assert!(comp < raw / 2, "expected gzip >50% savings, got {comp} vs {raw}");
        let encoded = gz["data"].as_str().unwrap();

        let imported = dst.import_backup(encoded).unwrap();
        assert_eq!(imported["compressed"], json!(true));
        assert_eq!(imported["driveWasConnected"], json!(true));
        assert_eq!(imported["geminiModel"], json!("gemini-3.1-flash-lite"));
        assert_eq!(imported["importedItems"], json!(40));
        // Secrets must NEVER be present in imported DB.
        assert!(dst.setting("drive_refresh").unwrap().is_none());
        assert!(dst.setting("gemini_key").unwrap().is_none());
        // Corrupt gzip/non-JSON must fail closed.
        assert!(dst.import_backup(&STANDARD.encode(b"not-gzip-data")).is_err());
        assert!(dst.import_backup(&STANDARD.encode([0x1f, 0x8b, 0x00, 0x00])).is_err());
    }

    #[test]
    fn empty_bin_permanently_deletes_only_trashed_notes() {
        let dir = TestData::new();
        let mut store = dir.open();
        let keep = store.create(&json!({"kind":"note","title":"Keep me"})).unwrap();
        let bin1 = store.create(&json!({"kind":"note","title":"Old draft"})).unwrap();
        let bin2 = store.create(&json!({"kind":"note","title":"Scratch"})).unwrap();
        let todo = store.create(&json!({"kind":"todo","title":"Active task"})).unwrap();

        let ts = now();
        store.patch(&json!({"id":bin1.id,"patch":{"trashedAt":ts}})).unwrap();
        store.patch(&json!({"id":bin2.id,"patch":{"trashedAt":ts}})).unwrap();

        let result = store.call(json!({"op":"empty_bin"})).unwrap();
        assert_eq!(result["deleted"], json!(2));

        let remaining: Vec<Item> = store.items().unwrap().into_iter().filter(|i| !i.deleted).collect();
        assert_eq!(remaining.len(), 2);
        assert!(remaining.iter().any(|i| i.id == keep.id));
        assert!(remaining.iter().any(|i| i.id == todo.id));

        // Second call is idempotent.
        let second = store.call(json!({"op":"empty_bin"})).unwrap();
        assert_eq!(second["deleted"], json!(0));
    }
}
