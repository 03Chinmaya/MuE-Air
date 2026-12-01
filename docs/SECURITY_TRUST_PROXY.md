# `TRUST_PROXY` Configuration

## Purpose
`TRUST_PROXY` controls whether `getClientIp(c)` in `server/src/lib/rateLimit.ts` trusts `X-Forwarded-For` headers for rate-limiting and IP-based security checks.

## Behavior
- **`TRUST_PROXY=false` (default):** `X-Forwarded-For` is ignored so clients cannot spoof rotating IPs to bypass rate limits. `getClientIp` falls back to `X-Real-IP`, socket peer IP (`remoteAddress`), or `'unknown'`.
- **`TRUST_PROXY=true`:** `getClientIp` reads the **last** (rightmost) IP in `X-Forwarded-For` — the hop appended by the trusted reverse proxy, rather than client-controlled leftmost entries.

## Deployment (Render)
Render sits behind a trusted reverse proxy that appends the client's real IP to `X-Forwarded-For`. Set:
```env
TRUST_PROXY=true
```
in the Render service environment variables. Keep `TRUST_PROXY=false` for local development or direct-to-origin deployments.
