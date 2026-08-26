// ─────────────────────────────────────────────────────────────────────────
// generate-patient-summary  ·  HridPindo CDSS
//
// One engine, two triggers:
//   • On-demand  — the assigned doctor's browser calls
//       supabase.functions.invoke('generate-patient-summary',
//                                  { body: { patient_id, lang } })
//     The caller's JWT is verified; only the patient's assigned doctor
//     (or an admin) may generate.
//   • Weekly     — pg_cron POSTs { mode: 'weekly', secret: <CRON_SECRET> }
//     (see supabase/cron/weekly_summaries.sql). Runs for every eligible
//     patient that has an assigned doctor.
//
// In BOTH paths the heavy reads + the insert use the SERVICE-ROLE client,
// which bypasses RLS — this is why the bundle can read medications /
// medical_records / symptom_reports even though those tables deny the
// browser. The Gemini key lives here as a server secret, never shipped to
// the browser. Output is written to ai_reports as a DRAFT; a doctor must
// approve it before it counts (clinician-gated by design).
//
// Required function secrets (supabase secrets set ...):
//   GEMINI_API_KEY   — Google Generative Language API key
//   CRON_SECRET      — shared secret the weekly pg_cron job must present
// Auto-injected by the platform: SUPABASE_URL, SUPABASE_ANON_KEY,
//   SUPABASE_SERVICE_ROLE_KEY
// Optional: GEMINI_MODEL (default 'gemini-flash-lite-latest')
// ─────────────────────────────────────────────────────────────────────────

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const GEMINI_API_KEY = Deno.env.get("GEMINI_API_KEY") ?? "";
// A floating ALIAS, not a pinned version: on 2026-08-20 the pinned
// "gemini-2.5-flash" began returning 404 "no longer available to new users" and
// took this whole function down with it. Aliases do not retire underneath us.
const GEMINI_MODEL = Deno.env.get("GEMINI_MODEL") ?? "gemini-flash-latest";
const CRON_SECRET = Deno.env.get("CRON_SECRET") ?? "";

const GEMINI_ENDPOINT =
  `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_MODEL}:generateContent`;

const RISK_LEVELS = ["low", "moderate", "high"];

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers":
    "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

// ── helpers ───────────────────────────────────────────────────────────────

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

// Pull the structured fields the OCR parser already extracted from each
// uploaded document — we forward the labs/diagnosis, NOT the file.
function compactRecord(r: any) {
  const p = r?.parsed_data ?? {};
  return {
    record_type: r?.record_type ?? p?.document_type ?? null,
    report_date: p?.report_date ?? null,
    diagnosis: p?.diagnosis ?? null,
    findings: p?.findings ?? null,
    recommendations: p?.recommendations ?? null,
    lab_values: Array.isArray(p?.lab_values) ? p.lab_values : [],
    medications: Array.isArray(p?.medications) ? p.medications : [],
    uploaded_at: r?.uploaded_at ?? null,
  };
}

async function gatherBundle(admin: any, patientId: number, sinceISO: string) {
  const [
    patientRow,
    riskRow,
    vitals,
    meds,
    sessions,
    symptoms,
    tests,
    records,
    labs,
    medLogs,
    strapSessions,
  ] = await Promise.all([
    admin.from("patients")
      .select("user_id, age, gender, diagnosis, cardiac_event, current_risk, enrollment_status, assigned_doctor_id, users!patients_user_id_fkey(full_name)")
      .eq("user_id", patientId).maybeSingle(),
    admin.from("patient_risk_assessments")
      .select("classification, ejection_fraction, functional_capacity_mets, notes, assessed_at")
      .eq("patient_id", patientId).order("assessed_at", { ascending: false }).limit(1).maybeSingle(),
    admin.from("vitals")
      .select("heart_rate, systolic_bp, diastolic_bp, respiratory_rate, o2_saturation, hrv, weight, blood_glucose, temperature, device_source, recorded_at")
      .eq("patient_id", patientId).gte("recorded_at", sinceISO).order("recorded_at", { ascending: false }).limit(60),
    admin.from("medications")
      .select("name, dosage, frequency, time_of_day, category, active, start_date")
      .eq("patient_id", patientId).eq("active", true),
    admin.from("exercise_sessions")
      .select("duration_min, distance_meters, steps, heart_rate_avg, heart_rate_max, notes, symptom_chest_pain, symptom_dizziness, symptom_palpitations, symptom_shortness_of_breath, recorded_at")
      .eq("patient_id", patientId).gte("recorded_at", sinceISO).order("recorded_at", { ascending: false }).limit(60),
    admin.from("symptom_reports")
      .select("fatigue_level, chest_pain, chest_pain_type, dizziness, shortness_of_breath, palpitations, nausea, swelling, severity, additional_notes, recorded_at")
      .eq("patient_id", patientId).gte("recorded_at", sinceISO).order("recorded_at", { ascending: false }).limit(40),
    admin.from("functional_test_reports")
      .select("result_value, result_unit, notes, recorded_at, functional_tests(test_type)")
      .eq("patient_id", patientId).order("recorded_at", { ascending: false }).limit(8),
    admin.from("medical_records")
      .select("record_type, parsed_data, uploaded_at")
      .eq("patient_id", patientId).eq("ai_parsed", true).order("uploaded_at", { ascending: false }).limit(8),
    admin.from("lab_results")
      .select("blood_glucose, total_cholesterol, ldl, hdl, triglycerides, creatinine, hemoglobin, notes, tested_at")
      .eq("patient_id", patientId).order("tested_at", { ascending: false }).limit(6),
    admin.from("medication_logs")
      .select("status, taken_at")
      .eq("patient_id", patientId).gte("taken_at", sinceISO).limit(400),
    // Block 2: BLE chest-strap sessions (summary rows only — no raw samples).
    // Table lands with MIGRATION 2026-07-07; tolerate its absence gracefully.
    admin.from("hr_sessions")
      .select("context, device_name, started_at, ended_at, sample_count, hr_min, hr_avg, hr_max, hr_peak, hrr_1min, target_low, target_high, in_zone_sec")
      .eq("patient_id", patientId).gte("started_at", sinceISO)
      .order("started_at", { ascending: false }).limit(40),
  ]);

  const patient = patientRow.data ?? null;
  const sessRows = sessions.data ?? [];
  const logRows = medLogs.data ?? [];

  const medAdherence = logRows.reduce(
    (acc: Record<string, number>, l: any) => {
      acc[l.status] = (acc[l.status] ?? 0) + 1;
      return acc;
    },
    {} as Record<string, number>,
  );

  const symptomSessions = sessRows.filter((s: any) =>
    s.symptom_chest_pain || s.symptom_dizziness ||
    s.symptom_palpitations || s.symptom_shortness_of_breath
  ).length;

  return {
    patient: patient && {
      name: patient.users?.full_name ?? null,
      age: patient.age,
      gender: patient.gender,
      diagnosis: patient.diagnosis,
      cardiac_event: patient.cardiac_event,
      current_risk: patient.current_risk,
      enrollment_status: patient.enrollment_status,
      assigned_doctor_id: patient.assigned_doctor_id,
    },
    latest_risk_assessment: riskRow.data ?? null,
    vitals: vitals.data ?? [],
    active_medications: meds.data ?? [],
    exercise_sessions: sessRows,
    symptom_reports: symptoms.data ?? [],
    functional_tests: (tests.data ?? []).map((r: any) => ({
      test_type: r.functional_tests?.test_type ?? null,
      result_value: r.result_value,
      result_unit: r.result_unit,
      notes: r.notes,
      recorded_at: r.recorded_at,
    })),
    uploaded_reports: (records.data ?? []).map(compactRecord),
    lab_results: labs.data ?? [],
    // Chest-strap (BLE) sessions: min/avg/max HR, prescribed zone + time-in-zone,
    // and 1-min heart-rate RECOVERY where measured. Numbers only — the model must
    // not grade them (no HRR cut-offs exist in this system without sign-off).
    strap_sessions: (strapSessions.data ?? []).map((s: any) => ({
      context: s.context,
      device: s.device_name,
      started_at: s.started_at,
      duration_min: s.started_at && s.ended_at
        ? Math.round((new Date(s.ended_at).getTime() - new Date(s.started_at).getTime()) / 60000)
        : null,
      hr_min: s.hr_min, hr_avg: s.hr_avg, hr_max: s.hr_max, hr_peak: s.hr_peak,
      hrr_1min_bpm: s.hrr_1min,
      target_zone: s.target_low != null && s.target_high != null ? `${s.target_low}-${s.target_high} bpm` : null,
      in_zone_sec: s.in_zone_sec,
    })),
    adherence: {
      exercise_sessions: sessRows.length,
      symptom_sessions: symptomSessions,
      meds_active: (meds.data ?? []).length,
      med_logs: medAdherence,
      strap_sessions: (strapSessions.data ?? []).length,
    },
  };
}

function buildPrompt(bundle: any, lang: "en" | "bn", periodLabel: string) {
  const langRule = lang === "bn"
    ? `Write every human-readable string (summary, highlights, flagged_values.label/reference, recommendation) in Bangla (বাংলা) using Bangla script. Keep clinical measurements like "120/80 mmHg" in standard form. The JSON KEYS stay in English exactly as specified.`
    : `Write every human-readable string in clear, professional English suitable for a cardiologist.`;

  return `You are a clinical decision-support assistant for HridPindo, a remote cardiac-rehabilitation platform. You are writing a concise summary OF ONE PATIENT FOR THEIR CARDIOLOGIST, covering the period: ${periodLabel}.

You are assistive only. You are NOT making the clinical decision. Do not diagnose, do not prescribe, do not give the patient instructions. Summarize what the logged data shows so the doctor can review it quickly.

STRICT RULES:
- Use ONLY the data provided below. Do not invent values, trends, or events that are not present.
- When flagging an abnormal value, use the reference range that is ALREADY PRESENT in the source data (uploaded lab reports carry reference_range and flag per value). Do NOT invent your own numeric cut-offs or clinical thresholds.
- For "risk_level", echo the patient's current_risk unless the logged data clearly contradicts it; if you change it, say why in "recommendation". Allowed values: "low", "moderate", "high".
- Quote actual numbers when you reference them.
- ${langRule}

Return STRICT JSON matching this schema — no markdown, no code fences, no commentary:
{
  "summary": "one short paragraph (3-5 sentences) overview of the patient's status this period",
  "highlights": ["short bullet of a notable change, trend, or adherence point", "..."],
  "flagged_values": [
    { "label": "what it is", "value": "the measured value", "reference": "the reference range from the source, or null", "severity": "high" | "low" | "watch" }
  ],
  "adherence": { "exercise_sessions": number, "symptom_sessions": number, "note": "one short line on adherence" },
  "recommendation": "one short assistive note for the doctor (e.g. what to review or ask about). Not an order.",
  "risk_level": "low" | "moderate" | "high"
}

--- PATIENT DATA (JSON) ---
${JSON.stringify(bundle)}
--- END DATA ---

Return ONLY the JSON object.`;
}

const GEMINI_FALLBACK_MODEL = Deno.env.get("GEMINI_FALLBACK_MODEL") ?? "gemini-flash-lite-latest";

async function callGemini(prompt: string) {
  if (!GEMINI_API_KEY) throw new Error("GEMINI_API_KEY is not set on the function.");
  const body = JSON.stringify({
    contents: [{ role: "user", parts: [{ text: prompt }] }],
    generationConfig: {
      temperature: 0.2,
      // Generous on purpose. Thinking tokens are charged against this budget
      // and cannot be turned off on the current models, so a tight ceiling
      // lets thinking consume the whole allowance and return EMPTY JSON — a
      // call that succeeds and produces nothing. Headroom is the fix.
      maxOutputTokens: 8192,
      responseMimeType: "application/json",
      // No thinkingConfig. Setting a budget of 0 used to be how thinking was
      // suppressed here; on 2026-08-20 the fallback model began rejecting that
      // outright with a bare 400 INVALID_ARGUMENT. Letting the model decide
      // works on every model tried; pinning the budget to 0 does not.
    },
  });
  // Try the primary model, then the fallback (free-tier quota on the primary
  // is small; a single-shot call is safe to switch models).
  let lastErr = "";
  for (const model of [...new Set([GEMINI_MODEL, GEMINI_FALLBACK_MODEL])]) {
    const res = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-goog-api-key": GEMINI_API_KEY },
        body,
      },
    );
    if (!res.ok) {
      lastErr = `Gemini(${model}) ${res.status}: ${(await res.text()).slice(0, 300)}`;
      console.error(lastErr);
      continue;
    }
    const data = await res.json();
    const text = data?.candidates?.[0]?.content?.parts
      ?.map((p: any) => p.text).filter(Boolean).join("") ?? "";
    const parsed = tryParseJson(text);
    if (parsed) return parsed;
    lastErr = `Could not parse JSON from ${model} response.`;
  }
  throw new Error(lastErr || "Gemini request failed.");
}

async function generateForPatient(
  admin: any,
  patientId: number,
  opts: { lang: "en" | "bn"; generatedBy: "on_demand" | "weekly_auto"; windowDays: number },
) {
  const now = new Date();
  const since = new Date(now.getTime() - opts.windowDays * 86400000);
  const sinceISO = since.toISOString();
  const periodStart = sinceISO.slice(0, 10);
  const periodEnd = now.toISOString().slice(0, 10);
  const periodLabel = `${periodStart} to ${periodEnd} (last ${opts.windowDays} days)`;

  const bundle = await gatherBundle(admin, patientId, sinceISO);
  if (!bundle.patient) throw new Error(`Patient ${patientId} not found.`);

  const parsed = await callGemini(buildPrompt(bundle, opts.lang, periodLabel));

  const rawRisk = String(parsed.risk_level ?? "").toLowerCase();
  const riskLevel = RISK_LEVELS.includes(rawRisk)
    ? rawRisk
    : (bundle.patient.current_risk ?? null);

  const content = {
    ...parsed,
    inputs: {
      vitals: bundle.vitals.length,
      exercise_sessions: bundle.exercise_sessions.length,
      symptom_reports: bundle.symptom_reports.length,
      uploaded_reports: bundle.uploaded_reports.length,
      lab_results: bundle.lab_results.length,
      active_medications: bundle.active_medications.length,
      strap_sessions: bundle.strap_sessions.length,
    },
    lang: opts.lang,
  };

  const { data: inserted, error } = await admin.from("ai_reports").insert({
    patient_id: patientId,
    doctor_id: bundle.patient.assigned_doctor_id ?? null,
    report_type: opts.generatedBy === "weekly_auto" ? "weekly_summary" : "doctor_summary",
    content,
    risk_level: riskLevel,
    status: "draft",
    generated_by: opts.generatedBy,
    lang: opts.lang,
    model: GEMINI_MODEL,
    period_start: periodStart,
    period_end: periodEnd,
  }).select("*").single();

  if (error) throw new Error(`Insert failed: ${error.message}`);
  return inserted;
}

// ── request handler ─────────────────────────────────────────────────────────

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);

  let body: any = {};
  try {
    body = await req.json();
  } catch {
    return json({ error: "Invalid JSON body" }, 400);
  }

  const admin = createClient(SUPABASE_URL, SERVICE_ROLE);

  // ── Weekly batch (pg_cron) ────────────────────────────────────────────────
  if (body.mode === "weekly") {
    if (!CRON_SECRET || body.secret !== CRON_SECRET) {
      return json({ error: "Unauthorized" }, 401);
    }
    const lang = body.lang === "bn" ? "bn" : "en";

    const { data: patients, error } = await admin
      .from("patients")
      .select("user_id, assigned_doctor_id")
      .eq("enrollment_status", "eligible")
      .not("assigned_doctor_id", "is", null);
    if (error) return json({ error: error.message }, 500);

    const results: Array<{ patient_id: number; ok: boolean; error?: string }> = [];
    for (const p of patients ?? []) {
      // Dedup: skip if a weekly_auto report already exists for this patient
      // in the past 6 days (one per week).
      const sixDaysAgo = new Date(Date.now() - 6 * 86400000).toISOString();
      const { count } = await admin
        .from("ai_reports")
        .select("id", { count: "exact", head: true })
        .eq("patient_id", p.user_id)
        .eq("generated_by", "weekly_auto")
        .gte("created_at", sixDaysAgo);
      if ((count ?? 0) > 0) {
        results.push({ patient_id: p.user_id, ok: true, error: "skipped (recent)" });
        continue;
      }
      try {
        await generateForPatient(admin, p.user_id, {
          lang, generatedBy: "weekly_auto", windowDays: 7,
        });
        results.push({ patient_id: p.user_id, ok: true });
      } catch (e) {
        results.push({ patient_id: p.user_id, ok: false, error: String((e as Error).message) });
      }
    }
    return json({ mode: "weekly", generated: results.filter((r) => r.ok && !r.error).length, results });
  }

  // ── On-demand (doctor button) ─────────────────────────────────────────────
  const patientId = Number(body.patient_id);
  if (!Number.isFinite(patientId)) return json({ error: "patient_id is required" }, 400);
  const lang = body.lang === "bn" ? "bn" : "en";
  // Optional period override (e.g. 7 = "last week"); the AI-chat agent passes
  // this through. Clamped so a caller can't request an unbounded scan.
  const windowDays = Math.min(Math.max(Number(body.window_days) || 30, 1), 90);

  // Authenticate the caller from their JWT.
  const authHeader = req.headers.get("Authorization") ?? "";
  const caller = createClient(SUPABASE_URL, ANON_KEY, {
    global: { headers: { Authorization: authHeader } },
  });
  const { data: { user }, error: userErr } = await caller.auth.getUser();
  if (userErr || !user) return json({ error: "Not authenticated" }, 401);

  // Resolve the caller's app user row + role, and verify they own this patient.
  const { data: me } = await admin
    .from("users").select("id, role").eq("auth_id", user.id).maybeSingle();
  if (!me || (me.role !== "doctor" && me.role !== "admin")) {
    return json({ error: "Only doctors can generate summaries." }, 403);
  }
  if (me.role !== "admin") {
    const { data: pat } = await admin
      .from("patients").select("assigned_doctor_id").eq("user_id", patientId).maybeSingle();
    if (!pat || pat.assigned_doctor_id !== me.id) {
      return json({ error: "This patient is not assigned to you." }, 403);
    }
  }

  try {
    const report = await generateForPatient(admin, patientId, {
      lang, generatedBy: "on_demand", windowDays: windowDays,
    });
    return json({ report });
  } catch (e) {
    return json({ error: String((e as Error).message) }, 500);
  }
});
