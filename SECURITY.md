# Security Policy

## Supported Versions

Security fixes are delivered on the latest published release from `https://github.com/kuberbassi/plico/releases/latest`.

## Reporting a Vulnerability

Please report security issues privately by emailing **me@kuberbassi.com** (or via [kuberbassi.com](https://kuberbassi.com)) rather than opening a public GitHub issue.

Include:
- Affected version and platform (Windows / Android).
- Clear steps to reproduce or proof of concept.
- Potential impact.

You will receive an initial response as quickly as possible. Please allow reasonable time to investigate and release a fix before public disclosure.

## Release Integrity & Verification

- Every release publishes `checksums-sha256.txt`, detached Ed25519 signature `checksums-sha256.txt.sig` (when `UPDATE_SIGNING_PRIVATE_KEY` is configured), and GitHub Artifact Attestations.
- The public Ed25519 verification key is committed at [`keys/update-signing.pub`](keys/update-signing.pub).
- In-app updaters restrict downloads to official GitHub release hosts, verify Ed25519 manifest signatures and SHA-256 digests before installing, and refuse unverified or downgraded builds.
- Windows installers are currently unsigned (no paid Authenticode certificate); verify downloaded installers via `checksums-sha256.txt` and GitHub build attestations.
