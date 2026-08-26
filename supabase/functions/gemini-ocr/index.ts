// ─────────────────────────────────────────────────────────────────────────
// gemini-ocr · HridPindo — server-side document OCR/structuring
//
// Replaces the web path that called Gemini directly with the browser-bundled
// VITE_GEMINI_API_KEY (IMPROVEMENTS A3). Two modes:
//   • { "path": "<patientId>/<file>" }  — downloads the document from the
//     PRIVATE medical-reports bucket (service role) and runs Gemini vision.
//     The caller must own the folder or be the patient's assigned doctor.
//   • { "text": "<raw OCR text>" }      — structures Tesseract output.
// Both return the same strict-JSON clinical extraction the apps already use.
//
// Response: { "parsed": { ...schema... } } | { "error": "..." }
// Secrets (shared with gemini-chat): GEMINI_API_KEY [, GEMINI_MODEL]
// ─────────────────────────────────────────────────────────────────────────

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const GEMINI_API_KEY = Deno.env.get("GEMINI_API_KEY") ?? "";
const GEMINI_MODEL = Deno.env.get("GEMINI_MODEL") ?? "gemini-flash-lite-latest";
const GEMINI_ENDPOINT =
  `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_MODEL}:generateContent`;

const BUCKET = "medical-reports";
const MAX_BYTES = 10 * 1024 * 1024;
const MIME_BY_EXT: Record<string, string> = {
  pdf: "application/pdf", jpg: "image/jpeg", jpeg: "image/jpeg",
  png: "image/png", webp: "image/webp", heic: "image/heic", heif: "image/heif",
};

const OCR_PROMPT = `You are extracting clinical information from a medical document
(lab report, prescription, discharge summary, imaging report, etc).

Return STRICT JSON matching this schema — no markdown, no code fences, no commentary.
If a value is missing or illegible, use null.

{
  "document_type": "lab_report" | "prescription" | "imaging" | "discharge" | "other",
  "report_date": "YYYY-MM-DD or null",
  "patient_name": "string or null",
  "vitals": {
    "heart_rate_bpm": number|null,
    "systolic_bp_mmhg": number|null,
    "diastolic_bp_mmhg": number|null,
    "spo2_percent": number|null,
    "respiratory_rate": number|null,
    "blood_glucose_mgdl": number|null,
    "weight_kg": number|null,
    "temperature_c": number|null,
    "hrv_ms": number|null
  },
  "lab_values": [
    { "name": "string", "value": "string", "unit": "string|null", "reference_range": "string|null", "flag": "high|low|normal|null" }
  ],
  "medications": [
    { "name": "string", "dosage": "string|null", "frequency": "string|null", "duration": "string|null", "notes": "string|null" }
  ],
  "diagnosis": "string or null",
  "findings": "string or null",
  "recommendations": "string or null",
  "raw_text": "string — the verbatim readable text on the document"
}

Return ONLY the JSON object. Do not wrap it in triple backticks.`;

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

function tryParseJson(text: string): Record<string, unknown> | null {
  if (!text) return null;
  let t = String(text).trim();
  t = t.replace(/^```(?:json)?\s*/i, "").replace(/```\s*$/i, "").trim();
  const start = t.indexOf("{");
  const end = t.lastIndexOf("}");
  if (start === -1 || end === -1 || end <= start) return null;
  try {
    return JSON.parse(t.slice(start, end + 1));
  } catch {
    return null;
  }
}

async function callGemini(parts: unknown[]): Promise<Record<string, unknown>> {
  const res = await fetch(GEMINI_ENDPOINT, {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-goog-api-key": GEMINI_API_KEY },
    body: JSON.stringify({
      contents: [{ role: "user", parts }],
      generationConfig: { temperature: 0.1, maxOutputTokens: 2048, responseMimeType: "application/json" },
    }),
  });
  if (!res.ok) throw new Error(`Gemini error ${res.status}: ${await res.text()}`);
  const data = await res.json();
  const text = data?.candidates?.[0]?.content?.parts
    ?.map((p: { text?: string }) => p.text).filter(Boolean).join("") ?? "";
  const parsed = tryParseJson(text);
  if (!parsed) throw new Error("Could not parse JSON from the OCR response.");
  return parsed;
}

function bytesToB64(bytes: Uint8Array): string {
  let bin = "";
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    bin += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(bin);
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  if (!GEMINI_API_KEY) return json({ error: "GEMINI_API_KEY is not set on the function." }, 500);

  const caller = createClient(SUPABASE_URL, ANON_KEY, {
    global: { headers: { Authorization: req.headers.get("Authorization") ?? "" } },
  });
  const { data: { user } } = await caller.auth.getUser();
  if (!user) return json({ error: "Not authenticated" }, 401);

  let body: { path?: string; text?: string } = {};
  try {
    body = await req.json();
  } catch {
    return json({ error: "Invalid JSON body" }, 400);
  }

  try {
    // ── Structure-only mode (Tesseract text) ────────────────────────────
    if (body.text) {
      const parsed = await callGemini([
        { text: `${OCR_PROMPT}\n\n--- Document text (from OCR) ---\n${String(body.text).slice(0, 60_000)}\n--- End text ---` },
      ]);
      return json({ parsed });
    }

    // ── Vision mode: fetch the document from the PRIVATE bucket ─────────
    const path = String(body.path ?? "").replace(/^\/+/, "");
    if (!path || path.includes("..")) return json({ error: "path required" }, 400);

    // Authorize: the storage download below uses the service role (bypasses
    // storage RLS), so re-implement the same rule here — own folder, or a
    // doctor assigned to that patient.
    const admin = createClient(SUPABASE_URL, SERVICE_ROLE);
    const { data: me } = await admin.from("users").select("id, role").eq("auth_id", user.id).maybeSingle();
    if (!me) return json({ error: "No app profile" }, 403);
    const folder = Number(path.split("/")[0]);
    let allowed = me.role === "admin" || folder === me.id;
    if (!allowed && me.role === "doctor") {
      const { data: pat } = await admin
        .from("patients").select("user_id").eq("user_id", folder)
        .eq("assigned_doctor_id", me.id).maybeSingle();
      allowed = !!pat;
    }
    if (!allowed) return json({ error: "Not allowed to read this document." }, 403);

    const { data: blob, error: dlErr } = await admin.storage.from(BUCKET).download(path);
    if (dlErr || !blob) return json({ error: dlErr?.message ?? "Download failed" }, 404);
    if (blob.size > MAX_BYTES) return json({ error: "Document too large for OCR" }, 413);

    const ext = path.split(".").pop()?.toLowerCase() ?? "";
    const mimeType = blob.type && blob.type !== "application/octet-stream"
      ? blob.type
      : (MIME_BY_EXT[ext] ?? "application/octet-stream");
    if (!Object.values(MIME_BY_EXT).includes(mimeType)) {
      return json({ error: `Unsupported file type for OCR: ${mimeType}` }, 415);
    }

    const bytes = new Uint8Array(await blob.arrayBuffer());
    const parsed = await callGemini([
      { text: OCR_PROMPT },
      { inlineData: { mimeType, data: bytesToB64(bytes) } },
    ]);
    return json({ parsed });
  } catch (e) {
    return json({ error: String((e as Error).message) }, 500);
  }
});
