# Releasing Plico

Releases are automated via [`.github/workflows/release.yml`](../.github/workflows/release.yml) when you push to the `release` branch (or trigger `workflow_dispatch`).

## How the pipeline works

1. **Trigger**: Push a copy of `main` to `release` (`git push origin main:release`), or run **Release** manually (`workflow_dispatch`) with `bump`: `patch` (default), `minor`, or `major`.
2. **`prepare`**: Runs `node scripts/release/next-version.mjs <bump>` against existing `vX.Y.Z` tags (`v1.0.0` for the first release). Skips if `HEAD` already has a `v*` tag.
3. **Parallel builds**:
   - `build-windows`: stamps versions via `scripts/release/set-version.mjs`, runs `cargo test` for `plico-core` and `plico`, builds the per-user NSIS installer (`installMode = "currentUser"`), and names it `Plico-X.Y.Z-windows-x64-setup.exe`.
   - `build-android`: stamps versions (`versionCode = X*1000000 + Y*1000 + Z`), builds `libplico_core.so` (`arm64-v8a`, 16 KB page alignment), builds & signs the release APK, verifies the SHA-256 signing certificate fingerprint, and names it `Plico-X.Y.Z-android-universal.apk`.
4. **`release`** (runs only after both builds succeed):
   - Verifies non-zero sizes and magic bytes (`MZ` / `PK`).
   - Generates `checksums-sha256.txt` and signs it with Ed25519 → `checksums-sha256.txt.sig` (when `UPDATE_SIGNING_PRIVATE_KEY` is set).
   - Attests build provenance via GitHub Artifact Attestations.
   - Explicitly pushes the `vX.Y.Z` tag, publishes the GitHub Release, and stamps version files back to `main` with `chore(release): vX.Y.Z [skip ci]`.

Code quality checks run separately in [`.github/workflows/quality.yml`](../.github/workflows/quality.yml) on PRs and pushes to `main`.

## Release artifacts

- `Plico-X.Y.Z-windows-x64-setup.exe` (per-user NSIS, silent auto-update via `/S /UPDATE /R`)
- `Plico-X.Y.Z-android-universal.apk` (release-signed, in-app `PackageInstaller` updater)
- `checksums-sha256.txt`
- `checksums-sha256.txt.sig` (detached Ed25519 signature)

## Required repository secrets

Configure these in **GitHub → Settings → Secrets and variables → Actions** before cutting the first release:

- `PLICO_GOOGLE_CLIENT_ID`
- `PLICO_GOOGLE_CLIENT_SECRET`
- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`
- `UPDATE_SIGNING_PRIVATE_KEY` (Ed25519 PKCS#8 DER base64)

The Android release build fails closed if any signing secret is missing (it never falls back to debug signing).

## Public fingerprints

- **Android signing certificate SHA-256:** `4c11ea22cee8b34e71274fdcc77a12ea0e002e2e152e05307a56be4a55b7d465`
- **Android signing certificate SHA-1 (for Google OAuth):** `9C:AD:65:A0:D1:17:D7:BA:BF:90:7E:10:F3:51:89:0E:AD:91:3B:55`
- **Ed25519 update-signing public key:** `MCowBQYDK2VwAyEA0fwaZP+PN0fFv4cPMoA2MmTURYs4n3Jxdq/q6s5AgB4=` (committed at [`keys/update-signing.pub`](../keys/update-signing.pub))

Verify a release checksum manifest manually:

```sh
node scripts/release/sign-checksums.mjs --verify checksums-sha256.txt checksums-sha256.txt.sig MCowBQYDK2VwAyEA0fwaZP+PN0fFv4cPMoA2MmTURYs4n3Jxdq/q6s5AgB4=
```

## Recovering the Android keystore from Base64

If `plico-release.jks` is ever lost locally, recreate it from the `ANDROID_KEYSTORE_BASE64` backup in Bitwarden:

```powershell
[IO.File]::WriteAllBytes("C:\Users\me\Documents\Dev\Android Dev\keystores\plico-release.jks", [Convert]::FromBase64String("<PASTE_ANDROID_KEYSTORE_BASE64>"))
```
