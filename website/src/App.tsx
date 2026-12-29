import { useEffect, useRef, useState } from "react";
import { motion, MotionConfig, useScroll, useTransform } from "motion/react";
import {
  Sun,
  Moon,
  WindowsLogo,
  AndroidLogo,
  GithubLogo,
  EnvelopeSimple,
  ArrowUpRight,
  DownloadSimple,
  Database,
  CloudCheck,
  ShieldCheck,
  ListChecks,
  DeviceMobile,
  Desktop,
  FolderSimple,
  FileText,
} from "@phosphor-icons/react";
import { InteractiveWorkspace } from "./components/InteractiveWorkspace";
import { SlashPlayground } from "./components/SlashPlayground";
import { REPO_URL, useLatestRelease } from "./useLatestRelease";

const SECURITY_URL = `${REPO_URL}/blob/main/SECURITY.md`;
const LICENSE_URL = `${REPO_URL}/blob/main/LICENSE`;
const CREATOR_URL = "https://kuberbassi.com";
const MAIL_URL = "mailto:me@kuberbassi.com";

export function App() {
  const [dark, setDark] = useState<boolean>(() => {
    const saved = document.documentElement.dataset.theme;
    if (saved === "dark") return true;
    if (saved === "light") return false;
    return window.matchMedia("(prefers-color-scheme: dark)").matches;
  });

  useEffect(() => {
    const theme = dark ? "dark" : "light";
    document.documentElement.dataset.theme = theme;
    localStorage.setItem("plico-site-theme", theme);
  }, [dark]);

  const release = useLatestRelease();
  const isAndroid = release.preferredPlatform === "android";

  const heroRef = useRef<HTMLElement>(null);
  const { scrollYProgress } = useScroll({
    target: heroRef,
    offset: ["start start", "end start"],
  });
  const previewY = useTransform(scrollYProgress, [0, 1], [0, 48]);
  const previewScale = useTransform(scrollYProgress, [0, 1], [1, 0.96]);

  const releaseSummary = (() => {
    if (release.status === "ready" && release.tag) {
      return `Latest release ${release.tag} · Free, offline-first, and open source (AGPL-3.0).`;
    }
    if (release.status === "unpublished") {
      return "First public release coming soon · Free, offline-first, and open source (AGPL-3.0).";
    }
    if (release.status === "unavailable") {
      return "Free, offline-first, and open source (AGPL-3.0). Check GitHub Releases for the latest builds.";
    }
    return "Checking GitHub Releases for the latest Windows and Android builds…";
  })();

  const windowsMeta = release.hasWindowsAsset
    ? [release.windowsName, release.windowsSize].filter(Boolean).join(" · ")
    : release.status === "unpublished"
      ? "First Windows x64 installer coming soon"
      : "Windows 10 / 11 (x64) per-user NSIS installer";

  const androidMeta = release.hasAndroidAsset
    ? [release.androidName, release.androidSize, "opens release page"].filter(Boolean).join(" · ")
    : release.status === "unpublished"
      ? "First signed Android APK coming soon"
      : "Android 8.0+ (arm64-v8a) · opens release page";

  const year = new Date().getFullYear();

  const windowsButton = (label: string, variant: "primary" | "secondary") => (
    <a
      href={release.windowsUrl}
      {...(release.hasWindowsAsset ? {} : { target: "_blank", rel: "noreferrer" })}
      className={`btn btn-${variant}`}
    >
      <WindowsLogo size={18} weight="fill" />
      {label}
      {release.hasWindowsAsset ? <DownloadSimple size={15} /> : <ArrowUpRight size={15} />}
    </a>
  );

  const androidButton = (label: string, variant: "primary" | "secondary") => (
    <a href={release.androidUrl} target="_blank" rel="noreferrer" className={`btn btn-${variant}`}>
      <AndroidLogo size={18} weight="fill" />
      {label}
      <ArrowUpRight size={15} />
    </a>
  );

  return (
    <MotionConfig reducedMotion="user">
      <div className="site">
        <div className="site-gradient" aria-hidden="true" />
        <div className="site-grain" aria-hidden="true" />

        {/* Floating pill navigation */}
        <header className="nav-wrap">
          <nav className="nav-pill" aria-label="Primary navigation">
            <a href="#top" className="nav-brand">
              <img src="/plico-mark.svg" alt="Plico" width="28" height="28" />
              <strong>
                Plico<span>.</span>
              </strong>
            </a>
            <div className="nav-links">
              <a href="#features">Features</a>
              <a href="#editor">Editor</a>
              <a href="#download">Download</a>
            </div>
            <div className="nav-actions">
              <button
                type="button"
                className="theme-pill"
                aria-label={dark ? "Switch to light mode" : "Switch to dark mode"}
                onClick={() => setDark((d) => !d)}
              >
                {dark ? <Sun size={17} /> : <Moon size={17} />}
              </button>
            </div>
          </nav>
        </header>

        <main id="top">
          {/* Hero section */}
          <section className="hero" ref={heroRef}>
            <motion.div
              className="hero-copy"
              initial={{ opacity: 0, y: 18 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ type: "spring", stiffness: 280, damping: 28 }}
            >
              <span className="hero-chip">
                <span className="chip-dot" />
                {release.tag ? `${release.tag} · ` : ""}Windows &amp; Android · Offline-first
              </span>
              <h1>
                Notes. Todos.
                <br />
                <span>Clarity.</span>
              </h1>
              <p className="hero-lead">
                A minimal, playful personal workspace that keeps your writing and daily tasks fast, calm, and right on your device.
              </p>
              <div className="hero-cta">
                {isAndroid ? (
                  <>
                    {androidButton(release.tag ? `Get Android ${release.tag}` : "Get Android APK", "primary")}
                    {windowsButton("Download for Windows", "secondary")}
                  </>
                ) : (
                  <>
                    {windowsButton(release.tag ? `Download ${release.tag} for Windows` : "Download for Windows", "primary")}
                    {androidButton("Get Android APK", "secondary")}
                  </>
                )}
              </div>
            </motion.div>

            <motion.div
              className="hero-preview-wrap"
              style={{ y: previewY, scale: previewScale }}
              initial={{ opacity: 0, y: 34 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ type: "spring", stiffness: 220, damping: 28, delay: 0.12 }}
            >
              <InteractiveWorkspace />
              <p className="preview-caption">
                Try it right here — switch views, check off a todo, add one to the top, or open a note.
              </p>
            </motion.div>
          </section>

          {/* Features bento section */}
          <section className="section" id="features">
            <motion.div
              className="section-head"
              initial={{ opacity: 0, y: 16 }}
              whileInView={{ opacity: 1, y: 0 }}
              viewport={{ once: true, amount: 0.3 }}
              transition={{ type: "spring", stiffness: 280, damping: 28 }}
            >
              <h2>Built to stay out of your way</h2>
              <p>Thoughtful defaults, fast local storage, and zero clutter between you and the page.</p>
            </motion.div>

            <div className="bento">
              <motion.div
                className="bento-card bento-wide"
                initial={{ opacity: 0, y: 20 }}
                whileInView={{ opacity: 1, y: 0 }}
                viewport={{ once: true, amount: 0.2 }}
                transition={{ type: "spring", stiffness: 280, damping: 28 }}
              >
                <span className="bento-icon blue">
                  <FileText size={22} weight="duotone" />
                </span>
                <h3>Live Markdown, zero raw syntax</h3>
                <p>
                  No split preview panes needed. Type <code>###</code>, <code>**bold**</code>, <code>- [ ]</code>, or <code>/</code> for headings, checklists, toggles, callouts, quotes, code blocks, and tables—works identically on desktop and Android keyboards.
                </p>
                <div className="bento-pills">
                  <span>/heading</span>
                  <span>/todo</span>
                  <span>/callout</span>
                  <span>/toggle</span>
                  <span>/table</span>
                  <span>/code</span>
                </div>
              </motion.div>

              <motion.div
                className="bento-card"
                initial={{ opacity: 0, y: 20 }}
                whileInView={{ opacity: 1, y: 0 }}
                viewport={{ once: true, amount: 0.2 }}
                transition={{ type: "spring", stiffness: 280, damping: 28, delay: 0.05 }}
              >
                <span className="bento-icon mint">
                  <ListChecks size={22} weight="duotone" />
                </span>
                <h3>Newest-first todos</h3>
                <p>Hit Enter and the next task lands right at the top where your focus already is, with repeating reminders ready when you need them.</p>
              </motion.div>

              <motion.div
                className="bento-card"
                initial={{ opacity: 0, y: 20 }}
                whileInView={{ opacity: 1, y: 0 }}
                viewport={{ once: true, amount: 0.2 }}
                transition={{ type: "spring", stiffness: 280, damping: 28, delay: 0.08 }}
              >
                <span className="bento-icon blue">
                  <Database size={22} weight="duotone" />
                </span>
                <h3>Local-first SQLite core</h3>
                <p>Instant offline search, nested folders, favourites, and a 15-day note bin powered by a single shared Rust engine.</p>
              </motion.div>

              <motion.div
                className="bento-card bento-wide"
                initial={{ opacity: 0, y: 20 }}
                whileInView={{ opacity: 1, y: 0 }}
                viewport={{ once: true, amount: 0.2 }}
                transition={{ type: "spring", stiffness: 280, damping: 28, delay: 0.12 }}
              >
                <span className="bento-icon mint">
                  <CloudCheck size={22} weight="duotone" />
                </span>
                <h3>Private sync &amp; verified backups</h3>
                <p>
                  Connect your own Google Drive <code>appDataFolder</code> for two-way per-device sync with field-level merges and permanent tombstones—or export/import SHA-256 verified JSON backups anytime (secrets are never included).
                </p>
                <div className="bento-meta">
                  <span><Desktop size={15} /> Quiet tray lifecycle</span>
                  <span><DeviceMobile size={15} /> 120Hz warm Compose editor</span>
                  <span><ShieldCheck size={15} /> Ed25519 + SHA-256 updates</span>
                </div>
              </motion.div>
            </div>
          </section>

          {/* Interactive Slash Playground */}
          <section className="section" id="editor">
            <motion.div
              className="section-head"
              initial={{ opacity: 0, y: 16 }}
              whileInView={{ opacity: 1, y: 0 }}
              viewport={{ once: true, amount: 0.3 }}
              transition={{ type: "spring", stiffness: 280, damping: 28 }}
            >
              <h2>One canvas, every block</h2>
              <p>Pick a command below to see how Plico turns simple keystrokes into structured, readable notes.</p>
            </motion.div>
            <motion.div
              initial={{ opacity: 0, y: 24 }}
              whileInView={{ opacity: 1, y: 0 }}
              viewport={{ once: true, amount: 0.15 }}
              transition={{ type: "spring", stiffness: 240, damping: 28 }}
            >
              <SlashPlayground />
            </motion.div>
          </section>

          {/* Theme showcase strip */}
          <section className="section section-compact">
            <motion.div
              className="surface-card theme-strip"
              initial={{ opacity: 0, y: 20 }}
              whileInView={{ opacity: 1, y: 0 }}
              viewport={{ once: true, amount: 0.25 }}
              transition={{ type: "spring", stiffness: 260, damping: 28 }}
            >
              <div>
                <span className="strip-label">
                  <FolderSimple size={16} weight="duotone" /> Light &amp; Dark
                </span>
                <h3>Tuned for long writing sessions</h3>
                <p>
                  Light by day, dark by night—paired with <strong>Bricolage Grotesque</strong> headings, <strong>DM Sans</strong> body copy, and restrained cobalt accents.
                </p>
              </div>
              <div className="theme-strip-actions">
                <button
                  type="button"
                  className={!dark ? "btn btn-primary" : "btn btn-secondary"}
                  onClick={() => setDark(false)}
                >
                  <Sun size={17} /> Light
                </button>
                <button
                  type="button"
                  className={dark ? "btn btn-primary" : "btn btn-secondary"}
                  onClick={() => setDark(true)}
                >
                  <Moon size={17} /> Dark
                </button>
              </div>
            </motion.div>
          </section>

          {/* Download section */}
          <section className="section" id="download">
            <motion.div
              className="surface-card download-card"
              initial={{ opacity: 0, y: 24 }}
              whileInView={{ opacity: 1, y: 0 }}
              viewport={{ once: true, amount: 0.25 }}
              transition={{ type: "spring", stiffness: 260, damping: 28 }}
            >
              <img src="/plico-mark.svg" alt="Plico" width="68" height="68" className="dl-logo" />
              <h2>Ready for Windows &amp; Android</h2>
              <p>{releaseSummary}</p>

              <div className="dl-grid">
                <div className="dl-tile">
                  <div className="dl-tile-head">
                    <WindowsLogo size={20} weight="fill" />
                    <strong>Windows</strong>
                    {release.tag && release.hasWindowsAsset && <span className="dl-tag">{release.tag}</span>}
                  </div>
                  <p className="dl-tile-meta">{windowsMeta}</p>
                  {windowsButton(release.hasWindowsAsset ? "Download installer" : "Open Releases", "primary")}
                </div>
                <div className="dl-tile">
                  <div className="dl-tile-head">
                    <AndroidLogo size={20} weight="fill" />
                    <strong>Android</strong>
                    {release.tag && release.hasAndroidAsset && <span className="dl-tag">{release.tag}</span>}
                  </div>
                  <p className="dl-tile-meta">{androidMeta}</p>
                  {androidButton(release.hasAndroidAsset ? "Get APK on GitHub" : "Open Releases", "secondary")}
                </div>
              </div>

              <p className="dl-note">
                Every release ships with <code>checksums-sha256.txt</code>, Ed25519 manifest signature, and GitHub build attestations. Windows installers are currently unsigned (SmartScreen may show a prompt — click <em>More info → Run anyway</em> after verifying checksums).
              </p>

              <a href={release.releaseUrl} target="_blank" rel="noreferrer" className="dl-repo">
                <GithubLogo size={16} /> View all releases &amp; checksums on GitHub
              </a>
            </motion.div>
          </section>
        </main>

        <footer className="footer">
          <div className="footer-brand">
            <img src="/plico-mark.svg" alt="" width="20" height="20" />
            <strong>
              Plico<span>.</span>
            </strong>
            <span className="footer-sep" aria-hidden="true">·</span>
            <a href={CREATOR_URL} target="_blank" rel="noreferrer" className="footer-author">
              © {year} Kuber Bassi
            </a>
          </div>
          <div className="footer-links">
            <a href="#features">Features</a>
            <a href="#editor">Editor</a>
            <a href="/privacy/">Privacy</a>
            <a href="/terms/">Terms</a>
            <a href={release.releaseUrl} target="_blank" rel="noreferrer">
              Releases
            </a>
            <a href={SECURITY_URL} target="_blank" rel="noreferrer">
              Security
            </a>
            <a href={LICENSE_URL} target="_blank" rel="noreferrer">
              AGPL-3.0
            </a>
            <div className="footer-icons">
              <a
                href={REPO_URL}
                target="_blank"
                rel="noreferrer"
                className="footer-icon-btn"
                aria-label="GitHub repository"
                title="GitHub repository"
              >
                <GithubLogo size={16} />
              </a>
              <a
                href={MAIL_URL}
                className="footer-icon-btn"
                aria-label="Email Kuber Bassi"
                title="Email Kuber Bassi"
              >
                <EnvelopeSimple size={16} />
              </a>
            </div>
          </div>
        </footer>
      </div>
    </MotionConfig>
  );
}
