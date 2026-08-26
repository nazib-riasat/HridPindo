# generate-patient-summary

Server-side engine for **AI patient-summary reports**. Bundles a patient's
logs (vitals, meds, exercise sessions, symptoms, functional tests, parsed
uploaded reports, labs), asks Gemini for a **structured** summary, and writes
it to `ai_reports` as a **draft** for the assigned doctor to approve.

It is the single engine behind both triggers:

| Trigger    | Caller                                   | Auth                              |
|------------|------------------------------------------|-----------------------------------|
| On-demand  | doctor's browser (`functions.invoke`)    | doctor's JWT (must own the patient)|
| Weekly     | `pg_cron` → HTTP POST `{mode:'weekly'}`   | `CRON_SECRET` in the body         |

The bundle reads + the insert use the **service-role** client, so they bypass
the RLS read-gaps on `medications` / `medical_records` / `symptom_reports`.
The Gemini key stays here as a server secret — it is never shipped to browsers.

---

## 1. Prerequisites

- [Supabase CLI](https://supabase.com/docs/guides/cli) installed and logged in
  (`supabase login`), project linked (`supabase link --project-ref <ref>`).
- A Google Generative Language API key (same key family the in-app OCR/chat use).

## 2. Set the function secrets

```bash
supabase secrets set GEMINI_API_KEY=your_google_api_key
supabase secrets set CRON_SECRET=$(openssl rand -hex 24)   # save this value
# optional — defaults to gemini-flash-lite-latest
supabase secrets set GEMINI_MODEL=gemini-flash-lite-latest
```

`SUPABASE_URL`, `SUPABASE_ANON_KEY`, and `SUPABASE_SERVICE_ROLE_KEY` are
injected automatically — do **not** set them yourself.

## 3. Apply the DB migration

Make sure the `2026-06-05 — AI patient-summary reports` block at the end of
`supabase/schema.sql` has been run (adds `ai_reports` columns + RLS on
`ai_reports` / `feedback`).

## 4. Deploy

```bash
supabase functions deploy generate-patient-summary
```

## 5. Schedule the weekly batch

Edit `supabase/cron/weekly_summaries.sql` (fill in `<PROJECT_REF>`,
`<SERVICE_ROLE_KEY>`, `<CRON_SECRET>`) and run it once in the SQL editor.

---

## Local testing (no deploy)

```bash
# serve functions locally with your secrets
supabase functions serve generate-patient-summary --env-file ./supabase/.env.local

# on-demand path — needs a logged-in doctor's access token as the Bearer:
curl -i -X POST http://localhost:54321/functions/v1/generate-patient-summary \
  -H "Authorization: Bearer <DOCTOR_ACCESS_TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{"patient_id": 123, "lang": "en"}'

# weekly path — uses the shared secret instead of a user token:
curl -i -X POST http://localhost:54321/functions/v1/generate-patient-summary \
  -H "Authorization: Bearer <ANON_OR_SERVICE_KEY>" \
  -H "Content-Type: application/json" \
  -d '{"mode": "weekly", "secret": "<CRON_SECRET>"}'
```

A doctor access token is `supabase.auth.getSession()` → `access_token` while
logged in as a doctor in the running app.

## Request / response

**On-demand** `→ { "report": { ...ai_reports row... } }`
**Weekly** `→ { "mode": "weekly", "generated": n, "results": [...] }`

Errors return `{ "error": "..." }` with a 4xx/5xx status. The browser surfaces
the `error` string directly, so a missing deploy / secret reads clearly in the
doctor UI.
