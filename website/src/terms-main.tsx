import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import "./fonts.css";
import "./styles.css";
import { LegalLayout } from "./LegalLayout";

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <LegalLayout
      kind="terms"
      title="Terms of Service"
      subtitle="Clear, straightforward terms for using Plico and its optional cloud integrations."
      updated="December 31, 2026"
    >
      <section>
        <h2>1. Acceptance of terms</h2>
        <p>
          By downloading, installing, or using <strong>Plico</strong> (Windows or Android) or visiting{" "}
          <code>plico.kuberbassi.com</code>, you agree to these Terms of Service. If you do not agree, do not use the
          software.
        </p>
      </section>

      <section>
        <h2>2. Open-source license</h2>
        <p>
          Plico is free, open-source software licensed under the{" "}
          <a href="https://github.com/kuberbassi/plico/blob/main/LICENSE" target="_blank" rel="noreferrer">
            GNU Affero General Public License v3.0 (AGPL-3.0-only)
          </a>
          . You may inspect, use, modify, and redistribute the source code in accordance with that license. Third-party
          libraries and assets retain their own respective licenses.
        </p>
      </section>

      <section>
        <h2>3. Your content &amp; backups</h2>
        <p>
          You retain full ownership of all notes, todos, attachments, and other content you create in Plico. Because
          Plico is local-first and stores no copy of your data on developer-operated servers, you are responsible for
          keeping backups of important information (for example via exported JSON backups or your connected Google
          Drive account).
        </p>
      </section>

      <section>
        <h2>4. Optional third-party services</h2>
        <p>
          Plico offers optional integrations with <strong>Google Drive</strong> (<code>drive.appdata</code> sync),{" "}
          <strong>Google Gemini</strong> (bring-your-own-key formatting and table organization), external link preview
          hosts, and <strong>GitHub Releases</strong> (software downloads and update checks). Your use of those services
          is also subject to their respective terms and privacy policies. You are responsible for any API usage or quota
          associated with your own Gemini API key.
        </p>
      </section>

      <section>
        <h2>5. Acceptable use</h2>
        <p>
          You agree to use Plico only in compliance with applicable laws and not to misuse optional third-party
          integrations, attempt unauthorized access to any external service, or distribute tampered builds claiming to
          be official Plico releases.
        </p>
      </section>

      <section>
        <h2>6. Disclaimer of warranties</h2>
        <p>
          Plico is provided <strong>&ldquo;AS IS&rdquo;</strong> and <strong>&ldquo;AS AVAILABLE&rdquo;</strong>,
          without warranties of any kind (express or implied), including merchantability, fitness for a particular purpose,
          availability, or uninterrupted/error-free operation.
        </p>
      </section>

      <section>
        <h2>7. Limitation of liability</h2>
        <p>
          To the fullest extent permitted by law, the developer (Kuber Bassi) shall not be liable for any indirect,
          incidental, consequential, or special damages, or for any loss of data, arising from your use of or inability
          to use Plico or any connected third-party service.
        </p>
      </section>

      <section>
        <h2>8. Updates &amp; contact</h2>
        <p>
          These terms may be updated as Plico evolves; continued use after updates take effect constitutes acceptance of
          the revised terms. For questions, contact{" "}
          <a href="mailto:me@kuberbassi.com">me@kuberbassi.com</a> or visit{" "}
          <a href="https://kuberbassi.com" target="_blank" rel="noreferrer">
            kuberbassi.com
          </a>
          .
        </p>
      </section>
    </LegalLayout>
  </StrictMode>
);
