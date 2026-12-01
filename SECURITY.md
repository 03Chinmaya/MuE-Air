# Security Policy

## Supported Versions

| Version | Supported |
| ------- | --------- |
| 1.0.x   | Yes       |

## Reporting a Vulnerability

Please **do not** open a public GitHub issue for security vulnerabilities.

Report privately via:
- GitHub Security Advisories (preferred):
  https://github.com/03Chinmaya/MuE-Air/security/advisories/new

Include:
- Affected version
- Steps to reproduce
- Impact assessment
- Suggested fix (optional)

Response target: 72 hours acknowledgment, 7 days triage, 30 days fix for HIGH/CRITICAL.

## Scope

In-scope:
- Android app (`com.mueair.app`)
- Hono server (`server/`)
- Python sidecar (`ytmusic-sidecar/`)

Out-of-scope:
- YouTube Music / Spotify upstream APIs
- Third-party library vulnerabilities (report upstream)
- Issues requiring physical device access
- Self-XSS / social engineering

## Known Limitations

- TLS pinning: SPKI pin-set for `mue-air-api.onrender.com` is currently TODO (fail-open).
- `REQUEST_INSTALL_PACKAGES` permission is required for OTA self-update (GitHub releases only, no Play Store).
- Sidecar rate limit: 20/min per IP.
- Guest import limit: 5 per device.

## Disclosure Policy

Coordinated disclosure. We will credit reporters unless anonymity is requested.
