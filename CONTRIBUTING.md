# Contributing to MuE-Air

Thank you for considering a contribution! MuE-Air is GPL-3.0 and welcomes PRs, bug reports, and feature suggestions.

## Before You Start

1. Read `DOCUMENTATION.md` — architecture, modules, build, test commands.
2. Read `AGENTS.md` — Gravitas protocol (read before write, declare scope, evidence-based completion).
3. Check open issues — avoid duplicate work.

## Development Setup

### Android
```powershell
./gradlew :app:assembleDebug
```

### Server
```bash
cd server && pnpm install && pnpm run dev
```

### Sidecar
```bash
cd ytmusic-sidecar
python -m venv .venv
.venv\Scripts\activate  # Windows
pip install -r requirements.txt
python main.py
```

## Contribution Rules

- **One feature per PR** — no unrelated changes.
- **Tests required** for logic changes.
- **Screenshots required** for UI changes (light + dark).
- **Build must pass** — `./gradlew :app:assembleDebug`.
- **No new dependencies** without justification in PR.
- **Room migration** must bump version + add migration class.
- **No secrets** in code (use `.env.example` for docs).
- **No `runBlocking`** on main thread.

## PR Process

1. Fork + branch: `feature/<name>` or `fix/<name>`.
2. Commit style: `<type>(<scope>): <summary>` (e.g. `feat(search): parallel autocomplete`).
3. Open PR with:
   - Description of change
   - Screenshots (if UI)
   - Test evidence (build / `verify_all_features.py` output)
4. Wait for maintainer review.
5. Squash merge on approval.

## Testing Before PR

```powershell
./gradlew :app:assembleDebug
./gradlew :core:providers:testDebugUnitTest :core:datastore:testDebugUnitTest
python tools/verify_all_features.py --device emulator-5556
```

## Code Style

- Kotlin: ktlint (`./gradlew ktlintCheck`)
- Compose: no hardcoded colors — use `MaterialTheme.colorScheme`
- Server: TypeScript strict mode, Zod validation

## Reporting Bugs

Use GitHub Issues with:
- MuE-Air version
- Android version + device
- Steps to reproduce
- Logcat (`adb logcat -s AndroidRuntime:E`)

## License

By contributing, you agree your code is licensed under GPL-3.0 (see `LICENSE`).
