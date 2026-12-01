# Server Test Suites

## Pure Unit / App-Level Tests (no live DB required)
- `constant-time.test.ts`
- `contentQualityService.test.ts`
- `health.test.ts`
- `observabilityLogging.test.ts`
- `rateLimitingProtection.test.ts`
- `search.test.ts`
- `settings.test.ts`
- `trackMatcher.test.ts`
- `updates.test.ts`
- `usernameValidation.test.ts`

## Integration / DB-Dependent Tests (require `.env` with `SUPABASE_URL` & `DATABASE_URL*`)
- `auth.test.ts`, `chat.test.ts`, `devices.test.ts`, `e2eKeyDirectory.test.ts`, `guestMerge.test.ts`, `handoff.test.ts`, `listen.test.ts`, `notifications.test.ts`, `phase6-integration.test.ts`, `playlistImportRouting.test.ts`, `playlistPreviewAndUnified.test.ts`, `playlistReorderServer.test.ts`, `profile.test.ts`, `pushService.test.ts`, `rate-limit.test.ts`, `rateLimit.test.ts`, `realtime.test.ts`, `refresh-rotation.test.ts`, `rls*.test.ts`, `social.test.ts`, `spotify*.test.ts`, `sync*.test.ts`, `tokenCrypto.test.ts`, `youtubeImport.test.ts`
