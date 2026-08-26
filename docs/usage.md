# Usage guide

HridPindo has two roles. A **patient** uses the web PWA or a native mobile app; a
**clinician** uses the web dashboard. The fastest way to explore both sides is the demo
dataset (`npm run seed:demo` — see [installation.md](installation.md)), which gives you:

- Doctors: `dr.ayesha.rahman@hridpindo.demo`, `dr.kamal.hossain@hridpindo.demo`
- Patients: `abdul.karim@hridpindo.demo`, `rahima.begum@hridpindo.demo`, and 8 more
- Password for every demo account: `password`

Everything below works identically in English and Bangla — the language toggle lives in
the header (web) and settings (mobile).

---

## The patient journey

### 1. Sign up and onboarding
Register with email + password (or Google). The signup flow creates the patient profile;
a clinician then enrols you, stratifies your risk and prescribes your programme.

### 2. Daily logging
- **Vitals** — heart rate, blood pressure, weight, SpO₂, glucose. Implausible entries are
  challenged before saving. Trends are charted per vital with 30-day sparklines.
- **Symptoms** — chest pain, breathlessness, dizziness etc., flagged on exercise sessions.
  Red-flag combinations raise clinician alerts automatically.
- **Medications** — the prescribed list with dose times; on-device reminders fire without
  any network. Each dose is logged as taken/skipped, feeding the adherence view.
- **Records** — photograph or upload a lab report / discharge letter; OCR extracts the
  values and a structured version is saved for the clinician.

### 3. Exercise
Your prescription is a **%HRR (heart-rate-reserve) target zone**. Log sessions manually,
or — with a chest strap paired — get **live in-zone guidance** while you exercise, plus
automatic heart-rate-recovery measurement afterwards.

### 4. Functional tests (phone-only)
When the clinician assigns one:
- **Resting heart rate** by camera PPG — fingertip on the rear camera
- **6- / 2-minute walk test** — GPS/step-fused distance, with live pacing feedback
- **Sit-to-stand, TUG, gait** — scored by the phone's motion sensors / camera pose tracking

### 5. Wearing the strap (Android)
Pair any Bluetooth LE heart-rate strap (validated end-to-end on a Polar H10):
- **Live sessions** — HR, zone guidance, HRR, HRV with artefact correction
- **Continuous wear** — all-day capture of raw 130 Hz ECG + accelerometry; data is chunked
  on-phone, synced opportunistically, and survives app kills and reboots
- **Phoneless wear** — the H10 records to its internal memory strap-only; the app imports
  it later as a normal wear (tachogram + HRV; the strap stores R-R intervals, not waveform)
- Detected movement bouts are classified *ambulatory or not*, giving the clinician
  sensor-verified adherence rather than self-report

### 6. AI assistant
The chat tab answers questions about **your own data only** (server-side tools run under
your row-level-security identity), renders charts inline, and speaks/hears both languages
(voice via Deepgram STT and Google TTS). It is assistive — it never diagnoses and refers
you to your clinician for anything clinical.

### 7. Consultations
Book video consultations; calls run in-app over Agora. Chat messaging with your clinician
is always available.

---

## The clinician workflow

### 1. Enrol and stratify
Dashboard → Patients → select or add a patient → **risk stratification** (AACVPR-style
low / moderate / high) with the evidence for each criterion recorded.

### 2. Prescribe
Set the exercise prescription as a %HRR zone (intensity, frequency, duration, modality)
and the medication list. Assign functional tests (walk tests, STS/TUG/gait) — the patient's
app runs them and returns scored results.

### 3. Monitor
- **Alert queue** (realtime) — red-flag symptoms, out-of-zone exertion, missed doses,
  deteriorating trends. The server-side alert engine names the rule behind every flag.
- **Patient explorer** — every vital, session, dose, test and message, filterable.
- **Wear report** — for strap wears: HR envelope, tachogram, Poincaré plot, actigraphy,
  ranked "worth a look" segments, and an on-demand ECG strip rendered at 25 mm/s ·
  10 mm/mV with a calibration pulse. Printable / exportable to PDF; raw data exports as EDF+.

### 4. AI assistance (always gated)
- **Draft summaries** — the AI drafts a patient summary; nothing is visible to anyone
  until you approve or edit it.
- **Chat agent** — ask questions across your assigned patients ("show Karim's BP trend
  this month"); the agent calls server-side tools and renders charts inline. It can only
  read patients assigned to you — enforced by row-level security, not by prompt.

### 5. Reach the patient
Message, book a video consultation, or send a **push wake-up** — a content-free FCM
payload that wakes the patient's Android app so it fetches instructions over its own
authenticated connection.

---

## Running the test suites

```bash
npm test                                   # web: Vitest unit tests
cd android
./gradlew :app:testDebugUnitTest :shared:testDebugUnitTest   # Android + shared core
```

## Notes on data protection

- Every table is under PostgreSQL **row-level security**; clients hold only the anon key.
- Continuous-wear data is stored encrypted on the phone and consent-gated before capture.
- Error messages shown to users are sanitised (`src/lib/humaneError.js`) so no key, UUID,
  token or database internal ever surfaces in the UI.
