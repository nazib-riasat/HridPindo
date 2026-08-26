// ─────────────────────────────────────────────────────────────────────────
// stt · HridPindo — server-side Deepgram speech-to-text proxy
//
// Replaces the web path that shipped VITE_DEEPGRAM_API_KEY in the browser
// bundle (IMPROVEMENTS A3). The key lives here as a function secret.
//
// Request (POST, Authorization: Bearer <user JWT>):
//   { "audio": "<base64>", "mime": "audio/webm", "language": "en" | "bn" }
// Response: { "transcript": "..." } | { "error": "..." }
//
// Secrets: DEEPGRAM_API_KEY
//   supabase secrets set DEEPGRAM_API_KEY=...
// ─────────────────────────────────────────────────────────────────────────

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const DEEPGRAM_API_KEY = Deno.env.get("DEEPGRAM_API_KEY") ?? "";
const MAX_BYTES = 8 * 1024 * 1024; // short voice clips only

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

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  if (!DEEPGRAM_API_KEY) return json({ error: "DEEPGRAM_API_KEY is not set on the function." }, 500);

  const caller = createClient(SUPABASE_URL, ANON_KEY, {
    global: { headers: { Authorization: req.headers.get("Authorization") ?? "" } },
  });
  const { data: { user } } = await caller.auth.getUser();
  if (!user) return json({ error: "Not authenticated" }, 401);

  let body: { audio?: string; mime?: string; language?: string } = {};
  try {
    body = await req.json();
  } catch {
    return json({ error: "Invalid JSON body" }, 400);
  }
  if (!body.audio) return json({ error: "audio required" }, 400);

  let bytes: Uint8Array;
  try {
    const bin = atob(body.audio);
    if (bin.length > MAX_BYTES) return json({ error: "Audio too large" }, 413);
    bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  } catch {
    return json({ error: "audio must be base64" }, 400);
  }

  // nova-3 is the model with Bangla support; language forced explicitly so
  // Deepgram doesn't mis-classify Bangla as Hindi (same as the old client code).
  const params = new URLSearchParams({
    model: "nova-3",
    language: body.language === "bn" ? "bn" : "en",
    smart_format: "true",
    punctuate: "true",
    detect_language: "false",
  });

  const res = await fetch(`https://api.deepgram.com/v1/listen?${params}`, {
    method: "POST",
    headers: {
      Authorization: `Token ${DEEPGRAM_API_KEY}`,
      "Content-Type": body.mime || "audio/webm",
    },
    body: bytes,
  });
  if (!res.ok) return json({ error: `Deepgram error ${res.status}: ${await res.text()}` }, 502);

  const data = await res.json();
  const transcript = data?.results?.channels?.[0]?.alternatives?.[0]?.transcript ?? "";
  return json({ transcript });
});
