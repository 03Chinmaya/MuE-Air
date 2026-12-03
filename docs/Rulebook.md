# MuE-Air Rulebook
> Standing rules. Follow on every phase. No exceptions without explicit user approval.

## 1. Secrets & Credentials (NEVER)
- NEVER hardcode API keys, tokens, passwords, JWTs, OAuth secrets, DB URLs, or private keys in any committed source, gradle file, resource, manifest, test fixture, or doc.
- NEVER commit `local.properties`, `server/.env`, keystores, or `.p12`. Verify via `git status -s` and `git ls-files` before every phase close.
- ALWAYS read secrets via:
  1. `local.properties` → `BuildConfig.<NAME>` (client).
  2. `process.env` → validated at boot (server).
  3. A documented placeholder (`.env.example`, `local.properties.example`) with empty/example values only.
- ALWAYS add a graceful runtime guard: if the key is missing or `< 30` chars, fail fast with a clear error — NEVER silently fall back to a bundled value.
- If a secret is ever found in code, gradle, docs, tests, or git history:
  1. STOP.
  2. Rotate the credential at the source console immediately (Google Cloud, Supabase, Upstash, OAuth provider, etc.).
  3. Move the literal to env / `BuildConfig`.
  4. If the repo is or will be public and the literal remains in git history → recommend `git filter-repo` (needs user approval).
- Reference: `docs/Rulebook.md` MUST be cited in any phase prompt that touches network, auth, or storage.

## 2. Build & Config Wiring
- Client secrets flow: `local.properties` → Gradle `buildConfigField` → `BuildConfig.<NAME>` → provider code.
- Server secrets flow: `server/.env` (untracked) → `dotenv` → validated config module → routes.
- All example files (`*.example`) contain placeholders only, never real values.
- `buildConfig = true` in any module that reads `BuildConfig.*`.

## 3. Verification Discipline (every phase)
- Before closing a phase:
  - `git status -s` pasted.
  - `git ls-files | findstr /i "env|keystore|p12"` pasted (must show only `.example` files).
  - `python tools/verify_all_features.py --device <id>` pasted (≥ threshold).
  - `tar -tf` release APK for `traceharbor|measure` pasted (0 hits).
  - `adb logcat -d | findstr AndroidRuntime:E` pasted (0 crashes).
- Never claim DONE without pasted evidence.
- Never claim a secret is "safe" because it is untracked — treat untracked `.env` as a live secret and rotate on any exposure event (public repo, shared zip, screenshot, log paste).

## 4. Dependency & Library Hygiene
- No new dependency without a written audit + user approval.
- Prefer existing libraries (Media3, Ktor, Room, Hilt, Compose, Kotlinx).
- Never run arbitrary code from a dependency install hook.

## 5. Logging & Telemetry
- Never log secrets, tokens, full URLs with query strings containing `key=` / `token=` / `sig=`, or user PII.
- Redact to first 4 + last 2 + length when debugging.
- No third-party analytics SDKs (F-Droid / GPL constraint).

## 6. Data & Privacy
- Audio cache, image cache, Room DB, DataStore persist locally only.
- No silent network calls that exfiltrate library, history, or playback state without user action.
- Secure storage (`EncryptedSharedPreferences`) for any auth token.

## 7. Network & Hosts
- No hardcoded production hosts in client; all via `BuildConfig` / `NetworkConfig`.
- Loopback `10.0.2.2` / `127.0.0.1` allowed only in debug manifest / test fixtures.
- TLS required for all production endpoints; SPKI pin deferred but must not regress.

## 8. Release & Distribution
- GPL-3.0; GitHub releases only.
- Release APK: 0 `traceharbor|measure`; 0 Google Play Services.
- No commit / push / tag / deploy without user approval.

## 9. Incident Response
- On any suspected leak:
  1. Rotate first, ask questions later.
  2. Purge from git history (user-approved `git filter-repo`).
  3. Add a rule to this file if the leak reveals a new class of risk.
  4. Document the incident in `docs/SECURITY_LOG.md` (create if absent — minimal entry: date, class, rotation status, prevention rule).

## 10. Enforcement
- Every phase execution prompt MUST cite `docs/Rulebook.md` in its `GLOBAL RULES`.
- Any deviation requires explicit user approval recorded in the phase prompt's `DO NOT` section.

## 11. History Hygiene
- Public repo means history is public forever until rewritten. Treat every commit as permanent.
- On any secret finding:
  1. Rotate the credential at source FIRST.
  2. Record incident in `docs/SECURITY_LOG.md`.
  3. Schedule `git filter-repo` purge (requires user approval; take a backup bundle first).
  4. Force-push sanitized history; notify any collaborators to re-clone.
- Enable GitHub Secret Scanning + Push Protection on the remote (user action).
- Pre-commit hook (local): run `tools/secret_scan.py` against staged files; block commit on `MUST-ROTATE` hits.
