export type Kind = "note" | "todo" | "folder";

export type Item = {
  id: string;
  kind: Kind;
  title: string;
  body: string;
  folderId: string | null;
  folderOrder?: number | null;
  favorite: boolean;
  archived: boolean;
  completed: boolean;
  reminderAt: number | null;
  repeatMinutes: number | null;
  repeatUntil: number | null;
  createdAt: number;
  updatedAt: number;
  openedAt: number | null;
  deleted?: boolean;
  trashedAt?: number | null;
};

export type ThemeMode = "system" | "light" | "dark";

export type SettingsData = {
  geminiConfigured: boolean;
  geminiModel: string;
  driveConnected: boolean;
  driveOAuthConfigured?: boolean;
  lastSync: string | null;
  binRetentionDays?: number;
};

export const titleOf = (item: Item) => item.title.trim() || `Untitled ${item.kind}`;

export const formatDateTime = (ms: number) => {
  const date = new Date(ms);
  return new Date(ms - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
};
