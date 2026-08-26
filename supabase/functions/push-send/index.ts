// Block 3.4b — push wake-up sender (FCM HTTP v1).
//
// Called by the `signal_requests` trigger (MIGRATION 2026-07-27). Sends a
// CONTENT-FREE data message to every device registered to the patient, whose
// only job is to make the phone wake up and check Supabase for work.
//
// ⚠️ THE PAYLOAD MUST NEVER CARRY PATIENT DATA. Not a name, not a reading, not
// a session id, not a notification title. Google is a delivery pipe here and
// nothing more; that is what keeps the PDPO position intact and what makes an
// intercepted or logged push worthless to anyone. If a future caller wants to
// show a real notification (a medication reminder, say), the *text* must be
// resolved on the device from data it already holds — not sent through here.
//
// Auth: the service-account JSON arrives base64-encoded in FCM_SERVICE_ACCOUNT_B64.
// Raw multi-line JSON in a Supabase secret is stored EMPTY by the CLI, which
// cost a debugging round on 2026-07-26 — see RUN_CHECKLIST §18 A6.

import { createClient } from 'https://esm.sh/@supabase/supabase-js@2';

const FCM_SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
}

function serviceAccount(): ServiceAccount {
  const b64 = Deno.env.get('FCM_SERVICE_ACCOUNT_B64');
  if (!b64) throw new Error('FCM_SERVICE_ACCOUNT_B64 is not set');
  const json = new TextDecoder().decode(
    Uint8Array.from(atob(b64), (c) => c.charCodeAt(0)),
  );
  const sa = JSON.parse(json) as ServiceAccount;
  if (!sa.private_key || !sa.client_email || !sa.project_id) {
    throw new Error('FCM_SERVICE_ACCOUNT_B64 decoded but is not a service account');
  }
  return sa;
}

/** PEM → CryptoKey for RS256 JWT signing. */
async function importKey(pem: string): Promise<CryptoKey> {
  const body = pem
    .replace(/-----BEGIN PRIVATE KEY-----/, '')
    .replace(/-----END PRIVATE KEY-----/, '')
    .replace(/\s+/g, '');
  const der = Uint8Array.from(atob(body), (c) => c.charCodeAt(0));
  return crypto.subtle.importKey(
    'pkcs8', der, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign'],
  );
}

const b64url = (data: Uint8Array | string) => {
  const bytes = typeof data === 'string' ? new TextEncoder().encode(data) : data;
  return btoa(String.fromCharCode(...bytes))
    .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
};

/**
 * Mints an OAuth2 access token by signing a JWT with the service account.
 * Done by hand rather than with a Google SDK: one dependency fewer in an Edge
 * Function, and the whole exchange is ~20 lines.
 */
async function accessToken(sa: ServiceAccount): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const header = b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
  const claim = b64url(JSON.stringify({
    iss: sa.client_email,
    scope: FCM_SCOPE,
    aud: 'https://oauth2.googleapis.com/token',
    iat: now,
    exp: now + 3600,
  }));
  const key = await importKey(sa.private_key);
  const sig = new Uint8Array(
    await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(`${header}.${claim}`)),
  );
  const jwt = `${header}.${claim}.${b64url(sig)}`;

  const res = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
      assertion: jwt,
    }),
  });
  if (!res.ok) throw new Error(`token exchange failed: ${res.status} ${await res.text()}`);
  return (await res.json()).access_token;
}

/**
 * Only the service role may trigger a wake-up.
 *
 * Supabase verifies the JWT before we run, but verification only proves the
 * token is genuine — and the ANON key is a genuine, PUBLIC token. Without this
 * check anyone could POST arbitrary patient_ids and spam pushes at patients, or
 * probe which ids have registered devices. The claim is read rather than
 * re-verified because the platform has already done the cryptography.
 */
function isServiceRole(req: Request): boolean {
  const auth = req.headers.get('Authorization') ?? '';
  const jwt = auth.replace(/^Bearer\s+/i, '');
  const parts = jwt.split('.');
  if (parts.length !== 3) return false;
  try {
    const pad = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const payload = JSON.parse(atob(pad + '='.repeat((4 - pad.length % 4) % 4)));
    return payload.role === 'service_role';
  } catch {
    return false;
  }
}

Deno.serve(async (req) => {
  try {
    if (!isServiceRole(req)) {
      return new Response('service role required', { status: 403 });
    }
    const { patient_id, reason } = await req.json();
    if (!patient_id) return new Response('patient_id required', { status: 400 });

    // Service role: device tokens are deliberately unreadable by any client
    // role, since a token identifies a physical device.
    const supabase = createClient(
      Deno.env.get('SUPABASE_URL')!,
      Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!,
    );
    const { data: tokens, error } = await supabase
      .from('device_tokens')
      .select('id, token')
      .eq('patient_id', patient_id);
    if (error) throw error;
    if (!tokens?.length) {
      // Not an error: the patient may be on web only, or have not opened the
      // app since this shipped. The 15-minute poll still delivers.
      return Response.json({ sent: 0, note: 'no registered devices' });
    }

    const sa = serviceAccount();
    const token = await accessToken(sa);
    const url = `https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`;

    let sent = 0;
    const stale: number[] = [];
    for (const t of tokens) {
      const res = await fetch(url, {
        method: 'POST',
        headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          message: {
            token: t.token,
            // DATA-ONLY on purpose. A `notification` block would make Android
            // display it without waking our code, which is the opposite of what
            // we need — and it would put text on a lock screen.
            data: { reason: String(reason ?? 'sync') },
            android: {
              // HIGH so the message is delivered through Doze. Standard priority
              // is batched and can be delayed for hours, which for a clinician
              // waiting on a waveform is the same as not arriving.
              priority: 'HIGH',
              ttl: '3600s',
            },
          },
        }),
      });
      if (res.ok) {
        sent++;
      } else {
        const body = await res.text();
        // 404 UNREGISTERED / 400 INVALID_ARGUMENT = the token is dead. Reap it,
        // or every future send retries a device that no longer exists.
        if (res.status === 404 || body.includes('UNREGISTERED') || body.includes('INVALID_ARGUMENT')) {
          stale.push(t.id);
        } else {
          console.error('fcm send failed', res.status, body);
        }
      }
    }
    if (stale.length) await supabase.from('device_tokens').delete().in('id', stale);

    return Response.json({ sent, pruned: stale.length });
  } catch (e) {
    console.error('push-send error', e);
    return new Response(String(e), { status: 500 });
  }
});
