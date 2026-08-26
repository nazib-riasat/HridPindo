# Configuration reference

Every configurable value in HridPindo, by surface. **No real credential is ever committed** —
the repo ships templates only (`.env.example`, `Supabase.example.plist`).

## Web app — `.env` (repo root)

Copy `.env.example` → `.env`. Read by Vite at build/dev time; `VITE_`-prefixed values are
embedded in the client bundle (they are publishable — RLS enforces all access control).

| Variable | Required | Purpose |
|---|---|---|
| `VITE_SUPABASE_URL` | yes | Your Supabase project URL |
| `VITE_SUPABASE_ANON_KEY` | yes | Supabase anon (public) key |
| `VITE_AGORA_APP_ID` | for video calls | Agora App ID (console.agora.io) |
| `SUPABASE_SECRET_KEY` | for `npm run seed:demo` only | Server-side secret key. Never shipped to a client; the legacy `SUPABASE_SERVICE_ROLE_KEY` name also works |

## Supabase Edge Function secrets

Set with `supabase secrets set NAME=value`. (`SUPABASE_URL`, `SUPABASE_ANON_KEY` and
`SUPABASE_SERVICE_ROLE_KEY` are injected by Supabase automatically — don't set them.)

| Secret | Used by | Purpose |
|---|---|---|
| `GEMINI_API_KEY` | `gemini-chat`, `gemini-ocr`, `generate-patient-summary` | Google AI Studio key |
| `GEMINI_MODEL` | same | Primary model (optional; sensible default in code) |
| `GEMINI_FALLBACK_MODEL` | `gemini-chat`, `generate-patient-summary` | Fallback when the primary is overloaded (optional) |
| `GEMINI_THINKING_BUDGET` | `gemini-chat` | Thinking-token budget (optional) |
| `DEEPGRAM_API_KEY` | `stt` | Speech-to-text (Nova-3 multilingual) |
| `GCP_TTS_SERVICE_ACCOUNT` | `tts` | Google Cloud TTS service-account JSON (the raw JSON string) |
| `AGORA_APP_ID`, `AGORA_APP_CERTIFICATE` | `agora-token` | Signs short-lived RTC tokens server-side |
| `FCM_SERVICE_ACCOUNT_B64` | `push-send` | Base64-encoded Firebase service-account JSON, for push wake-up |
| `CRON_SECRET` | `generate-patient-summary` | Shared secret protecting the scheduled weekly-summary invocation |

Each feature degrades gracefully when its secret is absent — the platform runs without AI,
voice, video or push; those buttons simply report the feature as unavailable.

## Android — `android/local.properties` (untracked)

| Key | Required | Purpose |
|---|---|---|
| `sdk.dir` | yes | Android SDK path (Android Studio writes this) |
| `SUPABASE_URL` | yes | Injected into `BuildConfig` at compile time |
| `SUPABASE_ANON_KEY` | yes | Injected into `BuildConfig` at compile time |

Values may alternatively come from environment variables of the same names (useful in CI).

**Also required:** `android/app/google-services.json` from your own Firebase project
(package `com.hridpindo.app`). The Google Services Gradle plugin fails the build without it.

## iOS — `ios/HridPindo/Config/Supabase.plist` (untracked)

Copy `Supabase.example.plist` → `Supabase.plist` in the same folder and fill in:

| Key | Purpose |
|---|---|
| `SUPABASE_URL` | Your Supabase project URL |
| `SUPABASE_ANON_KEY` | Supabase anon (public) key |

## Supabase Auth (dashboard, not code)

- **Email/password** must be enabled (Authentication → Providers).
- **Google OAuth** is optional; add your OAuth client if you want it.
- **SMTP**: configure a real sender for production so verification emails deliver.
- Redirect URLs: add your deployed web origin (and `http://localhost:5173` for dev).

## Feature ↔ credential matrix

| Feature | Needs |
|---|---|
| Sign-in, logging, dashboards, alerts | Supabase URL + anon key only |
| Demo dataset | `SUPABASE_SECRET_KEY` (run locally, once) |
| AI chat / OCR / summaries | `GEMINI_API_KEY` |
| Voice input in chat | `DEEPGRAM_API_KEY` |
| Voice output in chat | `GCP_TTS_SERVICE_ACCOUNT` |
| Video consultations | `VITE_AGORA_APP_ID` + `AGORA_APP_ID` + `AGORA_APP_CERTIFICATE` |
| Push wake-up (Android) | `google-services.json` + `FCM_SERVICE_ACCOUNT_B64` |
| Chest-strap / continuous ECG | no keys — Bluetooth LE on the Android device |
