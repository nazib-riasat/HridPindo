# push-send

Wakes a patient's phone so it checks Supabase for work. Called by the
`signal_requests` AFTER INSERT trigger (`MIGRATION 2026-07-27`).

**The payload never contains patient data** — it is `{reason}` and nothing else.
The device then fetches over its own authenticated connection. Keep it that way.

## Deploy
```bash
supabase functions deploy push-send
```

## Secrets it needs
- `FCM_SERVICE_ACCOUNT_B64` — the Firebase service-account JSON, **base64**.
  Raw multi-line JSON is stored EMPTY by the CLI (RUN_CHECKLIST §18 A6).
  ```bash
  supabase secrets set FCM_SERVICE_ACCOUNT_B64="$(base64 -w0 service-account.json)"
  ```
- `SUPABASE_URL` / `SUPABASE_SERVICE_ROLE_KEY` — injected automatically.

## Test without a doctor
```bash
curl -X POST "$SUPABASE_URL/functions/v1/push-send" \
  -H "Authorization: Bearer $SERVICE_ROLE_KEY" \
  -H "Content-Type: application/json" \
  -d '{"patient_id": 2, "reason": "test"}'
```
Expect `{"sent":1,"pruned":0}` with a phone registered. `{"sent":0,"note":"no registered devices"}`
means the app has not registered a token yet — open it once while signed in.
