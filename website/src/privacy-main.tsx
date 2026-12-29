import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import "./fonts.css";
import "./styles.css";
import { LegalLayout } from "./LegalLayout";

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <LegalLayout
      kind="privacy"
      title="Privacy Policy"
      subtitle="Plico is built to stay on your device. No Plico servers, no accounts, no ads, and no tracking."
      updated="December 29, 2026"
    >
      <section>
        <h2>1. Who we are</h2>
        <p>
          Plico is an open-source, offline-first notes and todos application for Windows and Android developed by{" "}
          <strong>Kuber Bassi</strong> (
          <a href="https://kuberbassi.com" target="_blank" rel="noreferrer">
            kuberbassi.com
          </a>
          ). Questions about privacy can be sent to{" "}
          <a href="mailto:me@kuberbassi.com">me@kuberbassi.com</a>.
        </p>
      </section>

      <section>
        <h2>2. Local-first data storage</h2>
        <p>
          By default, everything you create in Plico (notes, todos, folders, reminders, attachments, and settings) is
          stored solely on your own device in a local SQLite database. Plico does <strong>not</strong> run a central
          backend server, does not collect analytics or telemetry, and does not sell, rent, or share personal data with
          advertisers or third parties.
        </p>
      </section>

      <section>
        <h2>3. Optional Google Drive sync &amp; Google API data</h2>
        <p>
          Connecting Google Drive is completely optional. When you choose to connect your Google account, Plico
          requests only the narrow <code>https://www.googleapis.com/auth/drive.appdata</code> scope.
        </p>
        <ul>
          <li>
            <strong>What is accessed:</strong> Only Plico&apos;s own hidden application data folder (
            <code>appDataFolder</code>) inside your Google Drive. Plico cannot view, read, modify, or delete any other
            files or folders in your Google Drive.
          </li>
          <li>
            <strong>How it is used:</strong> Solely to synchronize your own Plico notes, todos, folders, reminders, and
            attachments directly between your Windows and Android devices. No Plico server receives or proxies this data.
          </li>
          <li>
            <strong>No third-party sharing or ads:</strong> Google user data is never sold, used for advertising, used
            to train AI models, or transferred to any third party.
          </li>
          <li>
            <strong>Limited Use compliance:</strong> Plico&apos;s use and transfer of information received from Google
            APIs adheres to the{" "}
            <a
              href="https://developers.google.com/terms/api-services-user-data-policy"
              target="_blank"
              rel="noreferrer"
            >
              Google API Services User Data Policy
            </a>
            , including the Limited Use requirements.
          </li>
          <li>
            <strong>Revoking access &amp; deletion:</strong> You can disconnect Google Drive anytime inside Plico
            Settings, and you can revoke Plico&apos;s access at{" "}
            <a href="https://myaccount.google.com/permissions" target="_blank" rel="noreferrer">
              myaccount.google.com/permissions
            </a>
            . You can also remove Plico&apos;s stored app data from Google Drive → Settings → Manage apps.
          </li>
        </ul>
      </section>

      <section>
        <h2>4. Optional Gemini API formatting (bring your own key)</h2>
        <p>
          If you enter your own Google Gemini API key in Settings and explicitly invoke a text-reformatting action, the
          selected note content is sent directly from your device to Google&apos;s Gemini API using your key. Plico
          never stores your API key on any remote server and sends nothing unless you trigger formatting.
        </p>
      </section>

      <section>
        <h2>5. Automatic update checks</h2>
        <p>
          Plico periodically checks GitHub Releases (<code>api.github.com/repos/kuberbassi/plico/releases/latest</code>)
          for newer app versions and verifies downloaded updates with SHA-256 and Ed25519 signatures. No notes, todos,
          or personal identifiers are included in update requests.
        </p>
      </section>

      <section>
        <h2>6. Website storage</h2>
        <p>
          This website stores only your light/dark theme preference in browser <code>localStorage</code>. It sets no
          tracking cookies and loads no third-party analytics scripts. The download buttons query GitHub&apos;s public
          Releases API directly from your browser to show the latest version.
        </p>
      </section>

      <section>
        <h2>7. Data deletion &amp; retention</h2>
        <p>
          Because Plico stores data locally (and optionally in your own Google Drive <code>appDataFolder</code>), you
          retain full control. Trashed notes remain in the local bin for 15 days before automatic purge, or you can
          delete them immediately. Uninstalling Plico or clearing its app data removes local copies; revoking and
          deleting Plico&apos;s hidden Drive app data removes synced copies.
        </p>
      </section>

      <section>
        <h2>8. Children&apos;s privacy &amp; policy updates</h2>
        <p>
          Plico is a general-purpose productivity tool and does not knowingly collect personal information from children
          under 13. Material changes to this policy will be published on this page with an updated effective date.
        </p>
      </section>
    </LegalLayout>
  </StrictMode>
);
