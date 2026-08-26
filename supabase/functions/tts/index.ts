// ─────────────────────────────────────────────────────────────────────────
// tts · HridPindo — server-side Google Cloud Text-to-Speech proxy
//
// Replaces the OLD web path that bundled the GCP service-account PRIVATE KEY
// into the browser JS (IMPROVEMENTS A2). The key now lives here as a function
// secret; the browser only ever sees synthesized audio.
//
// Request (POST, Authorization: Bearer <user JWT>):
//   { "text": "...", "lang": "en" | "bn" }
// Response: { "audioContent": "<base64 mp3>" } | { "error": "..." }
//
// Secrets:
//   GCP_TTS_SERVICE_ACCOUNT — the FULL service-account JSON, as one string:
//     supabase secrets set GCP_TTS_SERVICE_ACCOUNT="$(cat src/lib/gcp-tts-sa.json)"
//   (Set the secret, deploy, verify speech works, THEN rotate the service
//    account and delete the local JSON — rotation order matters.)
// ─────────────────────────────────────────────────────────────────────────

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const SA = (() => {
  try {
    return JSON.parse(Deno.env.get("GCP_TTS_SERVICE_ACCOUNT") ?? "null");
  } catch {
    return null;
  }
})();

const TTS_ENDPOINT = "https://texttospeech.googleapis.com/v1/text:synthesize";
const SCOPE = "https://www.googleapis.com/auth/cloud-platform";
const VOICES: Record<string, { languageCode: string; name: string }> = {
  en: { languageCode: "en-US", name: "en-US-Neural2-F" },
  bn: { languageCode: "bn-IN", name: "bn-IN-Wavenet-A" },
};
const MAX_CHARS = 4000;

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

// ── GCP service-account OAuth (RS256 JWT → access token), cached ──────────
let cachedToken: string | null = null;
let tokenExp = 0;

function b64url(bytes: Uint8Array): string {
  let bin = "";
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin).replace(/=+$/, "").replace(/\+/g, "-").replace(/\//g, "_");
}
const encText = (s: string) => b64url(new TextEncoder().encode(s));

function pemToBuf(pem: string): ArrayBuffer {
  const clean = pem.replace(/-----[A-Z ]+-----/g, "").replace(/\s+/g, "");
  const bin = atob(clean);
  const buf = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) buf[i] = bin.charCodeAt(i);
  return buf.buffer;
}

async function accessToken(): Promise<string> {
  if (cachedToken && Date.now() < tokenExp - 60_000) return cachedToken;
  const now = Math.floor(Date.now() / 1000);
  const header = { alg: "RS256", typ: "JWT", kid: SA.private_key_id };
  const claim = { iss: SA.client_email, scope: SCOPE, aud: SA.token_uri, iat: now, exp: now + 3600 };
  const unsigned = `${encText(JSON.stringify(header))}.${encText(JSON.stringify(claim))}`;
  const key = await crypto.subtle.importKey(
    "pkcs8", pemToBuf(SA.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"],
  );
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned));
  const jwt = `${unsigned}.${b64url(new Uint8Array(sig))}`;
  const res = await fetch(SA.token_uri, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: jwt }),
  });
  if (!res.ok) throw new Error(`Google token exchange failed: ${await res.text()}`);
  const data = await res.json();
  cachedToken = data.access_token;
  tokenExp = Date.now() + data.expires_in * 1000;
  return cachedToken!;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  if (!SA?.private_key) return json({ error: "GCP_TTS_SERVICE_ACCOUNT is not set on the function." }, 500);

  // Signed-in users only.
  const caller = createClient(SUPABASE_URL, ANON_KEY, {
    global: { headers: { Authorization: req.headers.get("Authorization") ?? "" } },
  });
  const { data: { user } } = await caller.auth.getUser();
  if (!user) return json({ error: "Not authenticated" }, 401);

  let body: { text?: string; lang?: string } = {};
  try {
    body = await req.json();
  } catch {
    return json({ error: "Invalid JSON body" }, 400);
  }
  const text = String(body.text ?? "").slice(0, MAX_CHARS).trim();
  if (!text) return json({ error: "text required" }, 400);
  const voice = VOICES[body.lang === "bn" ? "bn" : "en"];

  try {
    const token = await accessToken();
    const res = await fetch(TTS_ENDPOINT, {
      method: "POST",
      headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      body: JSON.stringify({
        input: { text },
        voice,
        audioConfig: { audioEncoding: "MP3", speakingRate: 1.0 },
      }),
    });
    if (!res.ok) return json({ error: `Google TTS error ${res.status}: ${await res.text()}` }, 502);
    const data = await res.json();
    return json({ audioContent: data.audioContent });
  } catch (e) {
    return json({ error: String((e as Error).message) }, 500);
  }
});
