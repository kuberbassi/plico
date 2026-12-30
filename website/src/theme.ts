const THEME_STORAGE_KEY = "plico-site-theme";
const LIGHT_THEME_COLOR = "#5273f2";
const DARK_THEME_COLOR = "#162354";

export function getInitialDark(): boolean {
  if (typeof window === "undefined") return false;
  const saved = document.documentElement.dataset.theme;
  if (saved === "dark") return true;
  if (saved === "light") return false;
  return window.matchMedia("(prefers-color-scheme: dark)").matches;
}

export function applySiteTheme(dark: boolean): void {
  const theme = dark ? "dark" : "light";
  const color = dark ? DARK_THEME_COLOR : LIGHT_THEME_COLOR;
  document.documentElement.dataset.theme = theme;
  try {
    localStorage.setItem(THEME_STORAGE_KEY, theme);
  } catch {
    // Storage unavailable (private mode / blocked); keep visual theme applied.
  }

  // Update theme-color meta tags so mobile status bars match manual theme toggles.
  const metas = document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]');
  if (metas.length === 0) {
    const meta = document.createElement("meta");
    meta.name = "theme-color";
    meta.content = color;
    document.head.appendChild(meta);
    return;
  }
  metas.forEach((meta) => {
    meta.removeAttribute("media");
    meta.content = color;
  });
}
