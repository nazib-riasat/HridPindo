# HridPindo

**Remote cardiac rehabilitation, in Bangla and English.**

HridPindo (হৃদপিণ্ড — *the heart*) is a telehealth platform for **remote Phase II cardiac
rehabilitation**. Patients complete their 6–12-week outpatient rehab programme from home —
guided exercise, vitals and symptom logging, medication adherence, functional tests and
wearable ECG monitoring — while a clinical team supervises them remotely through a web
dashboard with risk stratification, exercise prescription and a realtime alert queue.

It was built for a Bangladesh pilot, where cardiovascular disease is the leading cause of
death yet structured cardiac rehab is largely unavailable. Everything is bilingual
(English / বাংলা), offline-tolerant, and designed around low-cost hardware: a phone and an
optional Bluetooth chest strap.

> ⚠️ **Not a medical device.** HridPindo is a research / capstone project. The AI is
> assistive only — it never makes clinical decisions — and every derived figure is a count,
> a duration, a rate or a quality index produced by inspectable, rule-based logic. It
> records an ECG; it never interprets one. Do not use it for patient care without
> qualified clinical oversight and the regulatory approvals required in your jurisdiction.

## Main features

**For patients** (web PWA, native Android, native iOS)
- Vitals and symptom logging with plausibility checks, trend charts and 30-day sparklines
- Exercise session logging against a prescribed %HRR target zone, with live in-zone guidance
- Medication list, dose reminders (on-device alarms — no network needed) and adherence tracking
- Medical record uploads with OCR parsing
- **Phone-only sensing:** camera photoplethysmography (resting heart rate), 6- and 2-minute
  walk tests, sit-to-stand / TUG / gait movement tests, Health Connect step history
- **Chest-strap telemetry** (vendor-neutral Bluetooth GATT; validated on a Polar H10):
  live heart rate, heart-rate recovery, HRV with artefact correction, offline-first sync
- **Continuous monitoring:** raw single-lead ECG at 130 Hz + accelerometry over Polar's PMD
  protocol, on-device feature extraction, encrypted on-phone archive, phoneless (strap-only)
  wears, EDF+ export
- Bilingual AI chat assistant with voice input/output and in-chat charts of the patient's own data

**For clinicians** (web dashboard)
- AACVPR-style risk stratification and exercise prescription as a %HRR zone
- Functional test assignment; server-side alert engine with a realtime alert queue
- Patient data explorer, wear reports (HR envelope, tachogram, Poincaré plot, actigraphy,
  ECG strip at standard calibration, print/PDF) and ranked "worth a look" segments
- AI-drafted patient summaries — always clinician-approved before anything is shown
- AI chat agent with server-side data tools and chart rendering for any assigned patient
- Video consultations (Agora) and secure messaging
- Push wake-up of a patient's phone via FCM with a content-free payload

**Platform**
- An activity classifier (logistic regression on 6 per-minute features, trained on 80
  independent cardiac patients, 93.3% leave-one-subject-out accuracy) labels detected
  movement bouts as ambulatory or not — sensor-verified adherence instead of self-report
- One Kotlin Multiplatform science core (DSP, statistics, parsers, i18n, data layer) shared
  by the Android and iOS apps
- PostgreSQL with row-level security on every table; 7 Deno Edge Functions

## Tech stack

| Layer | Technology |
|---|---|
| Web app | React 18, Vite 6, PWA (`vite-plugin-pwa`), Tesseract.js (OCR) |
| Android app | Kotlin 2.2, Jetpack Compose, WorkManager, CameraX, MediaPipe (pose) |
| iOS app | SwiftUI over the Kotlin Multiplatform shared core |
| Shared core | Kotlin Multiplatform (`android/shared`) |
| Backend | Supabase — PostgreSQL + RLS, Auth, Realtime, Storage, Deno Edge Functions |
| AI | Google Gemini (chat agent, OCR, summaries), Deepgram (speech-to-text), Google Cloud TTS |
| Video calls | Agora RTC |
| Push | Firebase Cloud Messaging (Android) |
| Wearable | Bluetooth LE GATT heart-rate profile + Polar PMD (raw ECG/ACC) |

## Requirements

- **Node.js 20+** and npm (web app, seed script)
- A **Supabase** project (free tier works) and the [Supabase CLI](https://supabase.com/docs/guides/cli) for deploying Edge Functions
- API keys as needed per feature: Google Gemini (AI), Deepgram (voice input), Agora (video), Firebase (push) — each feature degrades gracefully if its key is absent
- Android app: **Android Studio** (JDK 17+, Android SDK 34), a device on **Android 12+**, and a `google-services.json` from your own Firebase project
- iOS app: a Mac with **Xcode 16+**

## Installation

Full guide: [docs/installation.md](docs/installation.md)

```bash
git clone https://github.com/nazib-riasat/HridPindo.git
cd HridPindo
npm install
cp .env.example .env       # then fill in your Supabase URL + anon key
```

Backend (once per Supabase project):

1. Open the Supabase SQL editor and run [`supabase/schema.sql`](supabase/schema.sql)
2. Deploy the Edge Functions and set their secrets — see
   [docs/installation.md](docs/installation.md) and [docs/configuration.md](docs/configuration.md)

## Quick start

```bash
npm run dev                # web app at http://localhost:5173
```

Optionally seed a full demo dataset (2 doctors, 10 patients, 14 days of data):

```bash
# needs SUPABASE_SECRET_KEY in .env (server-side key — never ship it to a client)
npm run seed:demo
```

Then sign in as `dr.ayesha.rahman@hridpindo.demo` or `abdul.karim@hridpindo.demo`
(password for every demo account: `password`).

```bash
npm test                   # run the web unit test suite (Vitest)
npm run build              # production build to dist/
```

## Usage

See [docs/usage.md](docs/usage.md) for a walkthrough of both roles — the patient journey
(logging, tests, strap wears, AI chat) and the clinician workflow (risk stratification,
prescription, alerts, wear reports, AI summaries).

## Configuration

All environment variables, Supabase Edge Function secrets, Android `local.properties`
keys and the iOS `Supabase.plist` are documented in
[docs/configuration.md](docs/configuration.md).

## Project structure

```
HridPindo/
├── src/                 # React web app (pages, components, lib, i18n)
├── public/              # PWA icons and static assets
├── android/             # Native Android app
│   ├── app/             # Android application module (Compose UI, BLE, sensing)
│   └── shared/          # Kotlin Multiplatform core shared with iOS
├── ios/                 # Native iOS app (SwiftUI)
├── supabase/
│   ├── schema.sql       # Complete PostgreSQL schema incl. RLS policies
│   ├── config.toml      # Supabase CLI config
│   └── functions/       # Edge Functions: agora-token, gemini-chat, gemini-ocr,
│                        #   generate-patient-summary, push-send, stt, tts
├── scripts/
│   ├── seed-demo.mjs    # Demo dataset seeder (npm run seed:demo)
│   └── gen-icons.mjs    # PWA icon generator
├── docs/                # Installation, usage and configuration guides
├── index.html · vite.config.js · vercel.json
└── LICENSE              # Apache-2.0
```

## Contributors

- **Nazib Riasat** ([@nazib-riasat](https://github.com/nazib-riasat))

## License

Licensed under the [Apache License 2.0](LICENSE).
