import { useEffect, useState, type ReactNode } from "react";
import { MotionConfig, motion } from "motion/react";
import { Sun, Moon, ArrowLeft, GithubLogo, EnvelopeSimple, ShieldCheck, Scroll } from "@phosphor-icons/react";
import { REPO_URL, RELEASES_LATEST_URL } from "./useLatestRelease";

const LICENSE_URL = `${REPO_URL}/blob/main/LICENSE`;
const SECURITY_URL = `${REPO_URL}/blob/main/SECURITY.md`;
const CREATOR_URL = "https://kuberbassi.com";
const MAIL_URL = "mailto:me@kuberbassi.com";

export function LegalLayout({
  kind,
  title,
  subtitle,
  updated,
  children,
}: {
  kind: "privacy" | "terms";
  title: string;
  subtitle: string;
  updated: string;
  children: ReactNode;
}) {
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

  const year = new Date().getFullYear();

  return (
    <MotionConfig reducedMotion="user">
      <div className="site">
        <div className="site-gradient" aria-hidden="true" />
        <div className="site-grain" aria-hidden="true" />

        <header className="nav-wrap">
          <nav className="nav-pill" aria-label="Primary navigation">
            <a href="/" className="nav-brand">
              <img src="/plico-mark.svg" alt="Plico" width="28" height="28" />
              <strong>
                Plico<span>.</span>
              </strong>
            </a>
            <div className="nav-links">
              <a href="/">Home</a>
              <a href="/privacy/" aria-current={kind === "privacy" ? "page" : undefined}>
                Privacy
              </a>
              <a href="/terms/" aria-current={kind === "terms" ? "page" : undefined}>
                Terms
              </a>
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

        <main className="legal-main">
          <motion.article
            className="surface-card legal-card"
            initial={{ opacity: 0, y: 18 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ type: "spring", stiffness: 280, damping: 28 }}
          >
            <a href="/" className="legal-back">
              <ArrowLeft size={15} /> Back to Plico
            </a>

            <div className="legal-head">
              <span className="bento-icon blue">
                {kind === "privacy" ? <ShieldCheck size={22} weight="duotone" /> : <Scroll size={22} weight="duotone" />}
              </span>
              <h1>{title}</h1>
              <p className="legal-sub">{subtitle}</p>
              <span className="legal-updated">Effective date: {updated}</span>
            </div>

            <div className="legal-body">{children}</div>
          </motion.article>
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
            <a href="/">Home</a>
            <a href="/privacy/">Privacy</a>
            <a href="/terms/">Terms</a>
            <a href={RELEASES_LATEST_URL} target="_blank" rel="noreferrer">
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
