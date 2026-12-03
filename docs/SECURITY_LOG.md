# Security Log

## 2026-12-03 — InnerTube API key exposure
- Class: hardcoded API key in client source.
- Exposure: committed to public GitHub history in commits `cd1bb614`, `5213f361`.
- Impact: key usable by anyone with repo access.
- Rotation: done on 2026-12-03 (user rotated at Google Cloud Console).
- Purge: rewritten on 2026-12-03 using `git filter-repo --replace-text`; backup bundle at `..\mueair-backup-20261203-1308.bundle`.
- Prevention: `docs/Rulebook.md` §1 + §11; `BuildConfig` wiring in `core/providers`; `.gitignore` hardened.
- Follow-up: monitor Google Cloud API usage for unexpected requests for 30 days.

## Standing log
- (Append future incidents here, newest first.)
