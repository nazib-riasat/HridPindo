# Installation guide

HridPindo has four installable pieces. You only need the ones you plan to use:

| Piece | Needed for |
|---|---|
| **Supabase backend** | everything — install this first |
| **Web app** | patient PWA + the clinician dashboard |
| **Android app** | native patient app incl. chest-strap ECG capture |
| **iOS app** | native patient app on iPhone |

---

## 1. Supabase backend

1. Create a project at [supabase.com](https://supabase.com) (free tier is fine).
2. In the **SQL editor**, paste and run the whole of [`supabase/schema.sql`](../supabase/schema.sql).
   It creates every table, index, enum and row-level-security policy the platform uses.
3. Install the [Supabase CLI](https://supabase.com/docs/guides/cli) and log in:

   ```bash
   supabase login
   supabase link --project-ref YOUR_PROJECT_REF   # run from the repo root
   ```

4. Set the Edge Function secrets for the features you want
   (full reference: [configuration.md](configuration.md)):

   ```bash
   supabase secrets set GEMINI_API_KEY=...          # AI chat, OCR, summaries
   supabase secrets set DEEPGRAM_API_KEY=...        # voice input (STT)
   supabase secrets set GCP_TTS_SERVICE_ACCOUNT=... # voice output (TTS) — service-account JSON
   supabase secrets set AGORA_APP_ID=... AGORA_APP_CERTIFICATE=...   # video calls
   supabase secrets set FCM_SERVICE_ACCOUNT_B64=... # push wake-up — base64 of the Firebase service-account JSON
   supabase secrets set CRON_SECRET=...             # protects the weekly-summary cron endpoint
   ```

5. Deploy the functions:

   ```bash
   supabase functions deploy agora-token gemini-chat gemini-ocr generate-patient-summary push-send stt tts
   ```

   > `agora-token` is configured with `verify_jwt = false` in
   > [`supabase/config.toml`](../supabase/config.toml); the CLI picks that up automatically.

6. **Auth settings** (Dashboard → Authentication): enable Email/password. Enable the
   Google provider too if you want Google sign-in. For production, configure an SMTP
   sender so signup-verification emails are delivered.

## 2. Web app

Prerequisite: **Node.js 20+**.

```bash
git clone https://github.com/nazib-riasat/HridPindo.git
cd HridPindo
npm install
cp .env.example .env
```

Edit `.env` and set at minimum:

```
VITE_SUPABASE_URL=https://YOUR_PROJECT.supabase.co
VITE_SUPABASE_ANON_KEY=eyJ...        # Dashboard → Settings → API
```

Run it:

```bash
npm run dev        # development server at http://localhost:5173
npm test           # unit tests (Vitest)
npm run build      # production build to dist/
npm run preview    # serve the production build locally
```

### Demo data (optional, recommended for a first look)

Add the server-side secret key to `.env` (`SUPABASE_SECRET_KEY=sb_secret_...`,
Dashboard → Settings → API keys → Secret keys), then:

```bash
npm run seed:demo
```

This creates 2 doctors and 10 patients (login password for all: `password`) with 14 days
of realistic vitals, sessions, medications and alerts. The script is idempotent — rerunning
it refreshes the same accounts.

### Deploying the web app

The repo ships a [`vercel.json`](../vercel.json) with the SPA rewrite — `vercel deploy`
works out of the box. Any static host works: `npm run build`, serve `dist/`, and rewrite
all routes to `/index.html`.

## 3. Android app

Prerequisites: **Android Studio** (with JDK 17+ and Android SDK 34), a device or emulator
on **Android 12+** (min SDK 31). Chest-strap features need a real device with Bluetooth LE.

1. Create `android/local.properties` (Android Studio creates the `sdk.dir` line for you)
   and add your Supabase credentials:

   ```properties
   sdk.dir=C\:\Users\you\AppData\Local\Android\Sdk
   SUPABASE_URL=https://YOUR_PROJECT.supabase.co
   SUPABASE_ANON_KEY=eyJ...
   ```

2. Add `android/app/google-services.json` from your own Firebase project
   (Firebase console → Project settings → Your apps → Android, package name
   `com.hridpindo.app`). **The build requires this file.** Push wake-up additionally
   needs the `FCM_SERVICE_ACCOUNT_B64` secret from step 1.4.

3. Build and install:

   ```bash
   cd android
   ./gradlew :app:installDebug     # or open android/ in Android Studio and press Run
   ./gradlew :app:testDebugUnitTest :shared:testDebugUnitTest   # unit tests
   ```

## 4. iOS app

Prerequisites: a Mac with **Xcode 16+**.

1. Copy the config template and fill in your values:

   ```bash
   cp ios/HridPindo/Config/Supabase.example.plist ios/HridPindo/Config/Supabase.plist
   ```

2. Open `ios/HridPindo.xcodeproj` in Xcode, select your team for signing, and run on a
   device or simulator. (Chest-strap and camera features need a real device.)

> The iOS app consumes the Kotlin Multiplatform core in `android/shared`; the Xcode build
> invokes Gradle to produce the shared framework, so JDK 17+ must also be installed on
> the Mac.

---

## Troubleshooting

- **Blank page / "YOUR_PROJECT" errors in the web app** — `.env` is missing or the dev
  server was started before you created it. Restart `npm run dev`.
- **`File google-services.json is missing` (Android)** — step 3.2 above.
- **Login works but every list is empty** — `schema.sql` ran but the account has no role
  row yet; sign up through the app's own signup flow (it creates the profile), or use the
  demo accounts from `npm run seed:demo`.
- **Video call fails to connect** — `VITE_AGORA_APP_ID` unset, or the `agora-token`
  function isn't deployed / lacks `AGORA_APP_ID` + `AGORA_APP_CERTIFICATE` secrets.
- **AI chat replies with an error** — `gemini-chat` function not deployed or
  `GEMINI_API_KEY` secret unset.
