# ytmusic-sidecar Setup Guide

The `ytmusic-sidecar` service wraps `ytmusicapi` in a FastAPI app on port `8000` (or `7860` in Docker).

## 1. Create & Activate Virtual Environment

### Windows (PowerShell)
```powershell
cd ytmusic-sidecar
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
```

### Linux / macOS
```bash
cd ytmusic-sidecar
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
```

## 2. Environment Variables
Create `ytmusic-sidecar/.env` (see `ytmusic-sidecar/.env.example`):
- `SIDECAR_SECRET` — shared HMAC/bearer secret verified against `server/` requests
- `ENV` — `dev` (local) or `prod` (enforces strict secret validation)
- `GOOGLE_CLIENT_ID` — OAuth client ID (if using YouTube Music OAuth flows)
- `GOOGLE_CLIENT_SECRET` — OAuth client secret

## 3. Run Locally
```powershell
.\.venv\Scripts\python.exe main.py
# Health check: http://localhost:8000/health
```

## 4. Run Tests
```powershell
.\.venv\Scripts\python.exe -m pytest -q
```
