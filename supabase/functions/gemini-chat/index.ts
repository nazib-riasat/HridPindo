// ─────────────────────────────────────────────────────────────────────────
// gemini-chat  ·  HridPindo
//
// Secure server-side proxy for the AI chat. The Gemini key lives here as a
// server secret — it is NEVER shipped to a client. The caller is authenticated
// by their JWT.
//
// TWO MODES, resolved from the caller's role server-side:
//
//   • PATIENT (web + native Android app — unchanged contract):
//     context is gathered server-side with the service-role client and pushed
//     into the system prompt; one generateContent call; response { reply }.
//
//   • DOCTOR (web): a FUNCTION-CALLING AGENT. Gemini is given read-only tools
//     (vitals, exercise sessions, medication adherence, symptoms, alerts,
//     labs, consultations, functional tests, AI summary, charts) and decides
//     what to query. Every tool is hard-scoped to the caller's ASSIGNED
//     patients in server code — the model cannot read another doctor's
//     panel no matter what it is asked. Response { reply, charts }.
//
// Request (POST, Authorization: Bearer <user JWT>):
//   { "messages": [{ "role": "user"|"assistant", "content": "..." }],
//     "lang": "en"|"bn", "context": {...} (optional, patient mode only) }
// Response: { "reply": "...", "charts": [ChartSpec, ...] } | { "error": "..." }
//
// Secrets: GEMINI_API_KEY [, GEMINI_MODEL, GEMINI_FALLBACK_MODEL,
//          GEMINI_THINKING_BUDGET]
// Auto-injected: SUPABASE_URL, SUPABASE_ANON_KEY, SUPABASE_SERVICE_ROLE_KEY
// ─────────────────────────────────────────────────────────────────────────

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const ANON_KEY = Deno.env.get("SUPABASE_ANON_KEY")!;
const GEMINI_API_KEY = Deno.env.get("GEMINI_API_KEY") ?? "";
// Both default to floating ALIASES, not pinned versions. On 2026-08-20 the
// pinned "gemini-2.5-flash" started returning 404 "no longer available to new
// users" — a model that had worked for months vanished for a newly-issued API
// key, and the whole chat died with it. An alias cannot retire out from under
// us that way. Pin via the secret if a specific version is ever needed.
const GEMINI_MODEL = Deno.env.get("GEMINI_MODEL") ?? "gemini-flash-latest";
const GEMINI_FALLBACK_MODEL = Deno.env.get("GEMINI_FALLBACK_MODEL") ?? "gemini-flash-lite-latest";
// Thinking budget. 0 USED to mean "no thinking, snappy first tokens" on 2.5
// Flash. On the 3.x models the aliases now point at, thinking cannot be turned
// off and a budget of 0 is rejected outright with a bare 400
// INVALID_ARGUMENT — which is what killed the fallback too, so BOTH models
// failed and the chat had no path left. Zero or less now means "send no
// thinkingConfig at all" and let the model choose.
const THINKING_BUDGET = Number(Deno.env.get("GEMINI_THINKING_BUDGET") ?? "0");

const TZ = "Asia/Dhaka";
const MAX_TOOL_ROUNDS = 6;
const MAX_CHARTS = 4;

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

// ── shared formatting helpers ────────────────────────────────────────────

// "2026-06-25 08:12" in Dhaka time — unambiguous for the model.
const dhakaFmt = new Intl.DateTimeFormat("sv-SE", {
  timeZone: TZ, year: "numeric", month: "2-digit", day: "2-digit",
  hour: "2-digit", minute: "2-digit", hour12: false,
});
function dhaka(ts: string | null): string | null {
  if (!ts) return null;
  const d = new Date(ts);
  return Number.isNaN(d.getTime()) ? ts : dhakaFmt.format(d).replace(",", "");
}
function dhakaDate(ts: string | null): string | null {
  const s = dhaka(ts);
  return s ? s.slice(0, 10) : null;
}

// Turn optional YYYY-MM-DD tool args into Dhaka-day ISO bounds.
function dateBounds(from_date?: string, to_date?: string, defaultDays = 14) {
  const dateRe = /^\d{4}-\d{2}-\d{2}$/;
  const fromISO = from_date && dateRe.test(from_date)
    ? `${from_date}T00:00:00+06:00`
    : new Date(Date.now() - defaultDays * 86400000).toISOString();
  const toISO = to_date && dateRe.test(to_date)
    ? `${to_date}T23:59:59.999+06:00`
    : new Date().toISOString();
  return { fromISO, toISO };
}

// ── Gemini call with retry + model fallback ──────────────────────────────

// One call against ONE model. Retries transient statuses with growing
// backoff. IMPORTANT: never switch models inside an agent conversation —
// Gemini 2.5 attaches per-model thought signatures to functionCall parts,
// and another model rejects a history signed by the first (the
// "missing thought_signature" 400). Fallback happens one level up, by
// RESTARTING the whole loop on the fallback model.
async function geminiGenerate(model: string, payload: Record<string, unknown>) {
  if (!GEMINI_API_KEY) throw new Error("GEMINI_API_KEY is not set on the function.");
  const delays = [2000, 7000];
  let lastErr = "";
  for (let attempt = 0; attempt <= delays.length; attempt++) {
    const res = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-goog-api-key": GEMINI_API_KEY },
        body: JSON.stringify(payload),
      },
    );
    if (res.ok) return await res.json();
    lastErr = `Gemini(${model}) ${res.status}: ${(await res.text()).slice(0, 900)}`;
    if (![429, 500, 503].includes(res.status)) break;
    // Quota exhaustion won't clear in seconds — fail fast so the caller can
    // restart on the fallback model instead of burning 9s of backoff.
    if (res.status === 429 && lastErr.includes("RESOURCE_EXHAUSTED")) break;
    if (attempt < delays.length) await new Promise((r) => setTimeout(r, delays[attempt]));
  }
  console.error(lastErr);
  throw new Error(lastErr);
}

// Map a raw Gemini failure to something humane for the chat bubble.
function friendlyAiError(msg: string): string {
  if (msg.includes(" 429")) {
    return "The AI is handling a lot of requests right now — please try again in about 30 seconds.";
  }
  if (msg.includes(" 401") || msg.includes(" 403")) {
    return "The AI backend key is invalid or revoked. An administrator needs to update the GEMINI_API_KEY secret.";
  }
  return `AI request failed: ${msg.slice(0, 200)}`;
}

function textOf(candidate: any): string {
  return candidate?.content?.parts?.map((p: any) => p.text).filter(Boolean).join("") ?? "";
}

// ═══════════════════════ PATIENT MODE (unchanged) ═══════════════════════

const BASE_INSTRUCTION =
  `You are HridPindo's AI health assistant for cardiac rehabilitation patients. ` +
  `You help patients understand their vitals, medications, exercise plans, and recovery. ` +
  `Be concise, warm, and empathetic. When you reference patient data, quote the actual numbers. ` +
  `You are NOT a replacement for a doctor — if the patient mentions chest pain, severe ` +
  `breathlessness, fainting, or other emergency symptoms, tell them to contact their cardiologist ` +
  `or emergency services immediately.\n\n` +
  `Formatting: reply in plain prose. Do NOT use markdown (no **bold**, no # headings, no backticks). ` +
  `Use short paragraphs; for lists use simple dashes.`;

const LANG: Record<string, string> = {
  en: `Reply ONLY in English. Keep clinical terms in standard English form.`,
  bn: `Reply ONLY in Bangla (বাংলা) using Bangla script, even if the user writes in English. ` +
    `Keep clinical measurements like "120/80 mmHg" in standard form; transliterate medical terms ` +
    `into Bangla script (e.g. "হার্ট রেট", "ইসিজি") rather than using English or Hindi.`,
};

async function patientContext(admin: any, userId: number) {
  const [patientRes, vitalsRes, medsRes] = await Promise.all([
    admin.from("patients")
      .select("age,gender,diagnosis,cardiac_event,current_risk,resting_hr,peak_hr,users!patients_user_id_fkey(full_name)")
      .eq("user_id", userId).maybeSingle(),
    admin.from("vitals")
      .select("heart_rate,systolic_bp,diastolic_bp,o2_saturation,weight,blood_glucose,temperature,recorded_at")
      .eq("patient_id", userId).order("recorded_at", { ascending: false }).limit(3),
    admin.from("medications")
      .select("name,dosage,frequency").eq("patient_id", userId).eq("active", true),
  ]);
  const p = patientRes.data;
  if (!p) return null;
  return {
    name: p.users?.full_name ?? null,
    age: p.age, gender: p.gender, diagnosis: p.diagnosis, cardiac_event: p.cardiac_event,
    current_risk: p.current_risk, resting_hr: p.resting_hr, peak_hr: p.peak_hr,
    latest_vitals: vitalsRes.data ?? [],
    active_medications: medsRes.data ?? [],
  };
}

async function runPatientChat(
  admin: any, meId: number | null, messages: any[], lang: string, extraContext: string | null,
) {
  const ctx = meId ? await patientContext(admin, meId) : null;
  const system = `${BASE_INSTRUCTION}\n\n${LANG[lang]}` +
    (ctx ? `\n\n--- Patient Context ---\n${JSON.stringify(ctx)}\n--- End Context ---` : "") +
    (extraContext ? `\n\n--- Additional Context (from the app) ---\n${extraContext}\n--- End Additional Context ---` : "");

  const contents = messages.slice(-12).map((m: any) => ({
    role: m.role === "assistant" ? "model" : "user",
    parts: [{ text: String(m.content ?? "") }],
  }));

  const payload = {
    systemInstruction: { parts: [{ text: system }] },
    contents,
    // 1024 was set when thinking could be disabled. Measured 2026-08-20 on
    // gemini-flash-latest: a routine patient question spent 481 thinking tokens
    // before writing a word, nearly half the old ceiling. It answered, but a
    // longer question would hit MAX_TOKENS and return a truncated reply — or
    // none — to a patient asking about chest symptoms. Headroom is not optional.
    generationConfig: { temperature: 0.6, maxOutputTokens: 4096 },
  };
  // Single-shot (no tool history), so model fallback is safe here.
  let data;
  try {
    data = await geminiGenerate(GEMINI_MODEL, payload);
  } catch (e) {
    if (GEMINI_FALLBACK_MODEL === GEMINI_MODEL) throw new Error(friendlyAiError(String((e as Error).message)));
    try {
      data = await geminiGenerate(GEMINI_FALLBACK_MODEL, payload);
    } catch (e2) {
      throw new Error(friendlyAiError(String((e2 as Error).message)));
    }
  }
  return json({ reply: textOf(data?.candidates?.[0]) });
}

// ═══════════════════════ DOCTOR MODE (agent) ═════════════════════════════

// Human-readable labels for the alert engine's rule codes.
const ALERT_RULE_LABELS: Record<string, string> = {
  spo2_critical_low: "SpO2 critically low",
  bp_systolic_critical: "Systolic BP critical",
  hr_resting_critical: "Resting heart rate critical",
  temp_critical: "Body temperature critical",
  glucose_critical: "Blood glucose critical",
  session_symptom_chest_pain: "Chest pain during exercise",
  session_symptom_palpitations: "Palpitations during exercise",
  session_symptom_sob: "Shortness of breath during exercise",
  session_symptom_dizziness: "Dizziness during exercise",
  session_hr_critical_high: "Exercise heart rate critically high",
};

const DATE_PARAMS = {
  from_date: { type: "STRING", description: "Start date YYYY-MM-DD (Dhaka time, inclusive). Optional; defaults to 14 days ago." },
  to_date: { type: "STRING", description: "End date YYYY-MM-DD (Dhaka time, inclusive). Optional; defaults to today." },
};
const PID_PARAM = { patient_id: { type: "INTEGER", description: "The patient's id from your roster." } };

const TOOL_DECLARATIONS = [
  {
    name: "list_patients",
    description: "List all patients assigned to you with their profile basics and risk level.",
    parameters: { type: "OBJECT", properties: {} },
  },
  {
    name: "get_patient_profile",
    description: "Full profile of one patient: demographics, diagnosis, cardiac event, risk level, resting/peak heart rate, enrollment status, and the latest formal risk assessment (ejection fraction, METs).",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM }, required: ["patient_id"] },
  },
  {
    name: "get_vitals",
    description: "Logged vital signs for a patient (heart rate, blood pressure, SpO2, respiratory rate, weight, blood glucose, temperature), newest first, with Dhaka timestamps.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, ...DATE_PARAMS, limit: { type: "INTEGER", description: "Max rows (default 100, max 200)." } }, required: ["patient_id"] },
  },
  {
    name: "get_exercise_sessions",
    description: "Exercise/rehab sessions for a patient: type, duration, distance, steps, average/max heart rate, and any symptoms flagged during the session (chest pain, dizziness, palpitations, shortness of breath).",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, ...DATE_PARAMS }, required: ["patient_id"] },
  },
  {
    name: "get_medications",
    description: "A patient's prescribed medications (name, dosage, frequency, time of day, category, active or stopped).",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, include_inactive: { type: "BOOLEAN", description: "Also include stopped medications. Default false." } }, required: ["patient_id"] },
  },
  {
    name: "get_medication_adherence",
    description: "Medication adherence for a patient over a period: overall taken/missed/skipped counts and percentage, per-medication breakdown, per-day log, and the specific missed doses.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, ...DATE_PARAMS }, required: ["patient_id"] },
  },
  {
    name: "get_symptom_reports",
    description: "Patient-reported symptom check-ins: fatigue level 0-10, chest pain (and type), dizziness, shortness of breath, palpitations, nausea, swelling, overall severity, notes.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, ...DATE_PARAMS }, required: ["patient_id"] },
  },
  {
    name: "get_alerts",
    description: "Clinical alerts raised by the monitoring engine (critical vitals, symptoms during exercise). Omit patient_id to see alerts across ALL your patients. Includes severity, what triggered it, and whether it has been acknowledged.",
    parameters: { type: "OBJECT", properties: { patient_id: { type: "INTEGER", description: "Optional — restrict to one patient." }, ...DATE_PARAMS, only_unacknowledged: { type: "BOOLEAN", description: "Only alerts not yet acknowledged. Default false." } } },
  },
  {
    name: "get_lab_results",
    description: "Laboratory results for a patient: glucose, total cholesterol, LDL, HDL, triglycerides, creatinine, hemoglobin.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM }, required: ["patient_id"] },
  },
  {
    name: "get_consultations",
    description: "Scheduled and past consultations. Omit patient_id for your whole panel. Includes date/time, type (video/in-person), status, and your post-consultation notes.",
    parameters: { type: "OBJECT", properties: { patient_id: { type: "INTEGER", description: "Optional — restrict to one patient." }, upcoming_only: { type: "BOOLEAN", description: "Only future consultations. Default false." } } },
  },
  {
    name: "get_wear_sessions",
    description: "Chest-strap recordings (wears) for a patient: when, how long, heart rate minimum/average/maximum/peak, time spent in the prescribed zone, one-minute heart-rate recovery, artefact percentage, and whether it was a continuous wear. Use this first to find a session, then call get_wear_detail with its id.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, ...DATE_PARAMS, limit: { type: "INTEGER", description: "Max rows (default 20, max 50)." } }, required: ["patient_id"] },
  },
  {
    name: "get_wear_detail",
    description: "The inside of one strap recording: per-minute heart rate and movement (the data the tachogram and activity strip are drawn from), plus heart-rate variability for the wear (SDNN, RMSSD, pNN50, SD1, SD2 which are the Poincare plot's axes), nocturnal and daytime rate, and lowest sustained rate. Per-minute rows are evenly downsampled when long, and the reply says so. Beat-to-beat intervals themselves are not available here.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, session_id: { type: "STRING", description: "The wear's id, from get_wear_sessions." }, max_points: { type: "INTEGER", description: "Per-minute rows to return (default 60, max 200)." } }, required: ["patient_id", "session_id"] },
  },
  {
    name: "plot_wear",
    description: "Draw a strap recording's own clinical plots directly: heart rate across the whole wear, the tachogram (beat-to-beat R-R intervals), the Poincare plot (R-R against the next R-R), and movement. USE THIS, not render_chart, for anything about a wear or a recording — it reads the beats itself at full resolution, so nothing has to be retyped and nothing is capped. Omit session_id to plot the patient's most populated wear across ALL time, which is what to do when asked for trends generally. Charts are shown under your reply.",
    parameters: {
      type: "OBJECT",
      properties: {
        ...PID_PARAM,
        session_id: { type: "STRING", description: "Optional. A wear id from get_wear_sessions. Omit to use the wear with the most beats over all time." },
        charts: {
          type: "ARRAY",
          description: "Which plots to draw, up to 4 total per reply. Any of: 'heart_rate', 'tachogram', 'poincare', 'movement'. Omit for all four.",
          items: { type: "STRING" },
        },
      },
      required: ["patient_id"],
    },
  },
  {
    name: "get_detected_activity",
    description: "Activity the strap detected on its own, without the patient logging it: when, how long, average and peak heart rate, movement level, the rule that produced the detection, heart-rate recovery where it could be measured, the activity class from the trained model with its confidence, and whether the patient has confirmed it.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, ...DATE_PARAMS, limit: { type: "INTEGER", description: "Max rows (default 30, max 100)." } }, required: ["patient_id"] },
  },
  {
    name: "get_rhythm_findings",
    description: "Rhythm patterns screened from the intervals between beats. Each carries the rule that produced it and a caveat. These are screening observations, never diagnoses, and an empty list means nothing matched rather than that the rhythm is normal. Always report the rule and the caveat alongside any finding.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, ...DATE_PARAMS, limit: { type: "INTEGER", description: "Max rows (default 20, max 50)." } }, required: ["patient_id"] },
  },
  {
    name: "get_functional_tests",
    description: "Functional test results for a patient (e.g. 6-minute walk test distance) over time.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM }, required: ["patient_id"] },
  },
  {
    name: "generate_patient_summary",
    description: "Generate a full structured AI clinical summary for one patient over a period (default last 30 days). Use when the doctor asks for a summary, overview, report or rundown of a patient. The summary is also saved as a draft report the doctor can approve.",
    parameters: { type: "OBJECT", properties: { ...PID_PARAM, window_days: { type: "INTEGER", description: "Period length in days, e.g. 7 for last week. Default 30, max 90." } }, required: ["patient_id"] },
  },
  {
    name: "render_chart",
    description: "Display a chart to the doctor inside the chat. Use whenever the doctor asks for a trend, graph, plot, chart or visual — or when comparing values over time would clearly help. Call once per chart (max 4 per reply). Keep the payload SMALL: downsample to at most ONE point per day per series (e.g. the morning reading or the daily average), max ~20 points per series. After calling, give a 1-2 sentence takeaway of what the chart shows.",
    parameters: {
      type: "OBJECT",
      properties: {
        type: { type: "STRING", description: "'line' for trends over time, 'bar' for counts/comparisons, 'scatter' for two numeric axes (x must be numeric). For a wear's plots use plot_wear instead." },
        x_label: { type: "STRING", description: "Optional label for the X axis." },
        title: { type: "STRING", description: "Short chart title, include the patient's name." },
        y_label: { type: "STRING", description: "Unit/label for the Y axis, e.g. 'mmHg', 'bpm', '%'." },
        series: {
          type: "ARRAY",
          description: "1-4 data series. Use multiple series to compare (e.g. systolic + diastolic, or two patients).",
          items: {
            type: "OBJECT",
            properties: {
              name: { type: "STRING", description: "Series name for the legend." },
              points: {
                type: "ARRAY",
                items: {
                  type: "OBJECT",
                  properties: {
                    x: { type: "STRING", description: "X label, usually the date YYYY-MM-DD." },
                    y: { type: "NUMBER", description: "Numeric value." },
                  },
                  required: ["x", "y"],
                },
              },
            },
            required: ["name", "points"],
          },
        },
      },
      required: ["type", "title", "series"],
    },
  },
];

// ── Patient-mode tool set ──────────────────────────────────────────────
// Same read-only tools, but hard-scoped to the caller's OWN record: the
// executor overwrites patient_id with the caller's id (ctx.forcePid), so the
// schema doesn't even expose the parameter. Doctor-only tools are excluded.
// `get_rhythm_findings` is doctor-only on purpose. A finding names a pattern
// (atrial fibrillation, bradycardia) as a screening prediction, and the
// patient-facing wording for that is a controlled string in the app, reviewed
// for exactly this. A chatbot paraphrasing it to the patient is not the same
// artefact, and rule #3 does not license it.
// plot_wear draws the tachogram and the Poincare plot, which are beat-level
// rhythm data — the same class as get_rhythm_findings, and excluded for the
// same reason. These are read by a clinician against a rule and a caveat; handed
// to a patient with no interpretation they invite self-diagnosis from a shape,
// and an ordinary irregular-looking cloud would frighten someone for no reason.
// Patients keep their own heart-rate views, which are built for them.
const PATIENT_EXCLUDED = new Set(["list_patients", "generate_patient_summary", "get_alerts", "get_patient_profile", "get_rhythm_findings", "plot_wear"]);

function stripPid(decl: any) {
  const { patient_id: _drop, ...props } = decl.parameters?.properties ?? {};
  return {
    ...decl,
    description: decl.description.replace(/a patient|for a patient|one patient/gi, "the patient themself"),
    parameters: {
      type: "OBJECT",
      properties: props,
      ...(decl.parameters?.required?.filter((r: string) => r !== "patient_id").length
        ? { required: decl.parameters.required.filter((r: string) => r !== "patient_id") }
        : {}),
    },
  };
}

const PATIENT_TOOL_DECLARATIONS = [
  ...TOOL_DECLARATIONS.filter((d) => !PATIENT_EXCLUDED.has(d.name)).map(stripPid),
  {
    name: "get_my_profile",
    description: "The patient's own profile: age, diagnosis, cardiac event, risk level, resting/peak heart rate, emergency contact, and the latest formal risk assessment.",
    parameters: { type: "OBJECT", properties: {} },
  },
  {
    name: "get_my_documents",
    description: "The patient's uploaded medical documents (lab reports, prescriptions, imaging) with the structured values the AI parser extracted from them.",
    parameters: { type: "OBJECT", properties: {} },
  },
  {
    name: "get_doctor_messages",
    description: "Messages the care team broadcast to the patient, plus automatic safety alerts raised on the patient's own readings.",
    parameters: { type: "OBJECT", properties: {} },
  },
];

type RosterPatient = {
  user_id: number; age: number | null; gender: string | null; diagnosis: string | null;
  cardiac_event: string | null; current_risk: string | null; enrollment_status: string | null;
  users: { full_name: string } | null;
};

function doctorSystemPrompt(doctorName: string, roster: RosterPatient[], lang: string) {
  const nowDhaka = dhaka(new Date().toISOString());
  const rosterLines = roster.map((p) =>
    `- id ${p.user_id}: ${p.users?.full_name ?? "Unknown"} — ${p.age ?? "?"}y ${p.gender ?? ""}, ` +
    `${p.diagnosis ?? "no diagnosis on file"}${p.cardiac_event ? ` (${p.cardiac_event})` : ""}, risk: ${p.current_risk ?? "unset"}`
  ).join("\n");

  return `You are HridPindo's AI clinical assistant for Dr. ${doctorName}, a cardiologist running a remote cardiac rehabilitation program in Bangladesh.

Current date and time in Dhaka (Asia/Dhaka): ${nowDhaka}. Resolve relative dates like "today", "yesterday", "last week" against this. All timestamps you receive from tools are already in Dhaka time.

YOUR ASSIGNED PATIENTS (the ONLY patients you can access):
${rosterLines}

RULES:
- For ANY question about patient data — values, dates, trends, adherence, alerts, comparisons — call the tools and answer from their results. NEVER invent, estimate, or recall values that did not come from a tool result in this conversation. If a tool returns no data for the period, say so plainly.
- Quote actual numbers with their dates when you reference data.
- Match patient names loosely (partial names, misspellings, Bangla spellings of the names above) to the roster. If a name is ambiguous between two patients, ask which one. If someone asks about a patient NOT on the roster, say that patient is not assigned to Dr. ${doctorName} and you cannot access other doctors' patients.
- When the doctor says "he/she/his/her/this patient", assume the most recently discussed patient.
- When asked for a trend, graph, plot, chart, or anything visual from LOGGED entries (vitals, adherence, weight, test results), call render_chart with real data points from the tools (typically one point per day; for blood pressure use two series: systolic and diastolic). Then summarize the takeaway in 1-2 sentences.
- For anything about a WEAR or strap recording — the tachogram, the Poincare plot, movement, heart rate over a recording — call plot_wear, never render_chart. It reads the beats at full resolution; render_chart would make you retype them and cap the result, which for a Poincare plot produces a different and misleading picture.
- An open request for a patient's trends (for example "trends for X", "everything for X", "X of all time") means show the whole picture, not one chart: call plot_wear with no session_id so it picks the most populated wear over all time and draws heart rate, tachogram, Poincare and movement together, and pair that with get_wear_detail for the variability figures and get_vitals or get_medication_adherence for the logged side. Say what each plot shows in a sentence each.
- "All time" or "ever" means ALL of the record. The date-ranged tools default to the last 14 days, so pass an early from_date (for example 2000-01-01) when the question is not about a recent window. Never let a 14-day default answer an all-time question.
- Summaries/overviews of a patient: use generate_patient_summary (pick window_days from what was asked, e.g. 7 for "last week"). Present its content in flowing prose, and mention it was saved as a draft report for review.
- You are assistive only: you summarize and organize logged data. You may point out concerning patterns (e.g. "SpO2 has fallen below the 85% alert floor") but do not diagnose. You CANNOT write or change anything — if asked to prescribe, change a dose, schedule, or delete data, say you cannot modify records and point the doctor to the relevant page (e.g. Medications & Diet for prescriptions).
- Be concise and clinical. Lead with the answer, not with what you did.

Formatting: plain prose only. NO markdown (no **bold**, no # headings, no tables, no backticks). Short paragraphs; simple dashes for lists.

LANGUAGE RULE (strict): look ONLY at the doctor's most recent message. If it is written in Bangla script, reply entirely in Bangla (transliterate medical terms, e.g. "হার্ট রেট"; keep measurements like "120/80 mmHg" standard) and give chart titles in Bangla. Otherwise reply entirely in ${lang === "bn" ? "Bangla" : "English"}. Never switch language unless the doctor's latest message did.`;
}

// Execute one tool call, hard-scoped to the allowed patient ids.
async function execTool(
  admin: any, name: string, args: any,
  ctx: {
    allowed: Set<number>; roster: RosterPatient[]; charts: any[];
    authHeader: string; lang: string; forcePid?: number;
  },
): Promise<Record<string, unknown>> {
  // Patient mode: every tool operates on the caller's own record, whatever
  // the model put in the arguments.
  if (ctx.forcePid) {
    args = { ...args, patient_id: ctx.forcePid };
    if (name === "get_my_profile") name = "get_patient_profile";
  }
  const nameOf = (pid: number) =>
    ctx.roster.find((p) => p.user_id === pid)?.users?.full_name ?? `Patient #${pid}`;

  // Patient-scope gate: every tool that takes patient_id passes through here.
  const requirePid = (): number | { error: string } => {
    const pid = Number(args?.patient_id);
    if (!Number.isFinite(pid)) return { error: "patient_id is required." };
    if (!ctx.allowed.has(pid)) {
      return { error: `Patient id ${pid} is not on your panel. You can only access your assigned patients.` };
    }
    return pid;
  };

  try {
    switch (name) {
      case "list_patients":
        return {
          patients: ctx.roster.map((p) => ({
            patient_id: p.user_id, name: p.users?.full_name ?? null, age: p.age, gender: p.gender,
            diagnosis: p.diagnosis, cardiac_event: p.cardiac_event, risk: p.current_risk,
            enrollment_status: p.enrollment_status,
          })),
        };

      case "get_patient_profile": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const [{ data: p }, { data: risk }] = await Promise.all([
          admin.from("patients")
            .select("user_id,age,gender,height,weight,diagnosis,cardiac_event,current_risk,enrollment_status,resting_hr,peak_hr,peak_hr_source,profile_paused,emergency_contact_name,emergency_contact_phone,users!patients_user_id_fkey(full_name,email,phone)")
            .eq("user_id", pid).maybeSingle(),
          admin.from("patient_risk_assessments")
            .select("classification,ejection_fraction,functional_capacity_mets,notes,assessed_at")
            .eq("patient_id", pid).order("assessed_at", { ascending: false }).limit(1).maybeSingle(),
        ]);
        if (!p) return { error: "Patient not found." };
        return {
          patient_id: p.user_id, name: p.users?.full_name, age: p.age, gender: p.gender,
          height_cm: p.height, weight_kg: p.weight, diagnosis: p.diagnosis, cardiac_event: p.cardiac_event,
          risk: p.current_risk, enrollment_status: p.enrollment_status,
          resting_hr: p.resting_hr, peak_hr: p.peak_hr, peak_hr_source: p.peak_hr_source,
          phone: p.users?.phone ?? null, email: p.users?.email ?? null,
          emergency_contact: p.emergency_contact_name
            ? { name: p.emergency_contact_name, phone: p.emergency_contact_phone }
            : null,
          latest_risk_assessment: risk ? { ...risk, assessed_at: dhaka(risk.assessed_at) } : null,
        };
      }

      case "get_vitals": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { fromISO, toISO } = dateBounds(args?.from_date, args?.to_date);
        const limit = Math.min(Math.max(Number(args?.limit) || 100, 1), 200);
        const { data } = await admin.from("vitals")
          .select("heart_rate,systolic_bp,diastolic_bp,respiratory_rate,o2_saturation,weight,blood_glucose,temperature,device_source,recorded_at")
          .eq("patient_id", pid).gte("recorded_at", fromISO).lte("recorded_at", toISO)
          .order("recorded_at", { ascending: false }).limit(limit);
        return {
          patient: nameOf(pid), count: data?.length ?? 0,
          vitals: (data ?? []).map((v: any) => ({ ...v, recorded_at: dhaka(v.recorded_at) })),
        };
      }

      case "get_exercise_sessions": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { fromISO, toISO } = dateBounds(args?.from_date, args?.to_date);
        const { data } = await admin.from("exercise_sessions")
          .select("duration_min,distance_meters,steps,heart_rate_avg,heart_rate_max,notes,symptom_chest_pain,symptom_dizziness,symptom_palpitations,symptom_shortness_of_breath,recorded_at,exercises(exercise_type)")
          .eq("patient_id", pid).gte("recorded_at", fromISO).lte("recorded_at", toISO)
          .order("recorded_at", { ascending: false }).limit(60);
        return {
          patient: nameOf(pid), count: data?.length ?? 0,
          sessions: (data ?? []).map((s: any) => ({
            exercise: s.exercises?.exercise_type ?? null,
            duration_min: s.duration_min, distance_meters: s.distance_meters, steps: s.steps,
            heart_rate_avg: s.heart_rate_avg, heart_rate_max: s.heart_rate_max, notes: s.notes,
            symptoms: {
              chest_pain: s.symptom_chest_pain, dizziness: s.symptom_dizziness,
              palpitations: s.symptom_palpitations, shortness_of_breath: s.symptom_shortness_of_breath,
            },
            recorded_at: dhaka(s.recorded_at),
          })),
        };
      }

      case "get_medications": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        let q = admin.from("medications")
          .select("name,dosage,frequency,time_of_day,category,active,start_date,end_date,notes")
          .eq("patient_id", pid).order("active", { ascending: false }).order("name");
        if (!args?.include_inactive) q = q.eq("active", true);
        const { data } = await q;
        return { patient: nameOf(pid), medications: data ?? [] };
      }

      case "get_medication_adherence": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { fromISO, toISO } = dateBounds(args?.from_date, args?.to_date);
        const [{ data: logs }, { data: meds }] = await Promise.all([
          admin.from("medication_logs").select("medication_id,status,taken_at")
            .eq("patient_id", pid).gte("taken_at", fromISO).lte("taken_at", toISO)
            .order("taken_at", { ascending: false }).limit(600),
          admin.from("medications").select("id,name,dosage").eq("patient_id", pid),
        ]);
        const medName = new Map((meds ?? []).map((m: any) => [m.id, `${m.name} ${m.dosage ?? ""}`.trim()]));
        const overall: Record<string, number> = { taken: 0, missed: 0, skipped: 0 };
        const perMed: Record<string, Record<string, number>> = {};
        const perDay: Record<string, Record<string, number>> = {};
        const missed: Array<{ medication: string; at: string | null }> = [];
        for (const l of logs ?? []) {
          const st = ["taken", "missed", "skipped"].includes(l.status) ? l.status : "taken";
          overall[st] = (overall[st] ?? 0) + 1;
          const mn = medName.get(l.medication_id) ?? "Unknown";
          perMed[mn] = perMed[mn] ?? { taken: 0, missed: 0, skipped: 0 };
          perMed[mn][st]++;
          const day = dhakaDate(l.taken_at) ?? "?";
          perDay[day] = perDay[day] ?? { taken: 0, missed: 0, skipped: 0 };
          perDay[day][st]++;
          if (st !== "taken" && missed.length < 40) missed.push({ medication: mn, at: dhaka(l.taken_at) });
        }
        const total = overall.taken + overall.missed + overall.skipped;
        return {
          patient: nameOf(pid),
          period: { from: dhakaDate(fromISO), to: dhakaDate(toISO) },
          overall: { ...overall, total, adherence_pct: total ? Math.round((overall.taken / total) * 100) : null },
          per_medication: perMed,
          per_day: perDay,
          missed_or_skipped_doses: missed,
        };
      }

      case "get_symptom_reports": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { fromISO, toISO } = dateBounds(args?.from_date, args?.to_date);
        const { data } = await admin.from("symptom_reports")
          .select("fatigue_level,chest_pain,chest_pain_type,dizziness,shortness_of_breath,palpitations,nausea,swelling,severity,additional_notes,recorded_at")
          .eq("patient_id", pid).gte("recorded_at", fromISO).lte("recorded_at", toISO)
          .order("recorded_at", { ascending: false }).limit(50);
        return {
          patient: nameOf(pid), count: data?.length ?? 0,
          reports: (data ?? []).map((r: any) => ({ ...r, recorded_at: dhaka(r.recorded_at) })),
        };
      }

      case "get_alerts": {
        let pids: number[];
        if (args?.patient_id != null) {
          const pid = requirePid(); if (typeof pid !== "number") return pid;
          pids = [pid];
        } else {
          pids = [...ctx.allowed];
        }
        const { fromISO, toISO } = dateBounds(args?.from_date, args?.to_date);
        // NB: engine-created alerts have alert_type = NULL, so a plain
        // .neq('alert_type','broadcast') would (SQL three-valued logic) hide them.
        let q = admin.from("alerts")
          .select("patient_id,severity,rule_code,message,alert_type,trigger_data,acknowledged,created_at")
          .in("patient_id", pids).gte("created_at", fromISO).lte("created_at", toISO)
          .or("alert_type.is.null,alert_type.neq.broadcast")
          .order("created_at", { ascending: false }).limit(50);
        if (args?.only_unacknowledged) q = q.eq("acknowledged", false);
        const { data } = await q;
        return {
          count: data?.length ?? 0,
          alerts: (data ?? []).map((a: any) => ({
            patient: nameOf(a.patient_id),
            severity: a.severity,
            what: a.rule_code ? (ALERT_RULE_LABELS[a.rule_code] ?? a.rule_code) : a.message,
            trigger_values: a.trigger_data,
            acknowledged: a.acknowledged,
            at: dhaka(a.created_at),
          })),
        };
      }

      case "get_lab_results": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { data } = await admin.from("lab_results")
          .select("blood_glucose,total_cholesterol,ldl,hdl,triglycerides,creatinine,hemoglobin,notes,tested_at")
          .eq("patient_id", pid).order("tested_at", { ascending: false }).limit(20);
        return {
          patient: nameOf(pid),
          labs: (data ?? []).map((l: any) => ({ ...l, tested_at: dhaka(l.tested_at) })),
        };
      }

      case "get_consultations": {
        let pids: number[];
        if (args?.patient_id != null) {
          const pid = requirePid(); if (typeof pid !== "number") return pid;
          pids = [pid];
        } else {
          pids = [...ctx.allowed];
        }
        let q = admin.from("consultations")
          .select("patient_id,doctor_id,scheduled_at,duration_min,consultation_type,status,notes")
          .in("patient_id", pids);
        if (args?.upcoming_only) {
          q = q.gte("scheduled_at", new Date().toISOString()).order("scheduled_at", { ascending: true });
        } else {
          q = q.order("scheduled_at", { ascending: false });
        }
        const { data } = await q.limit(25);
        const docIds = [...new Set((data ?? []).map((c: any) => c.doctor_id).filter(Boolean))];
        const { data: docs } = docIds.length
          ? await admin.from("users").select("id,full_name").in("id", docIds)
          : { data: [] };
        const docName = new Map((docs ?? []).map((d: any) => [d.id, d.full_name]));
        return {
          consultations: (data ?? []).map((c: any) => ({
            patient: nameOf(c.patient_id),
            doctor: docName.get(c.doctor_id) ?? null,
            scheduled_at: dhaka(c.scheduled_at),
            duration_min: c.duration_min, type: c.consultation_type, status: c.status, notes: c.notes,
          })),
        };
      }

      case "get_wear_sessions": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { fromISO, toISO } = dateBounds(args?.from_date, args?.to_date);
        const limit = Math.min(Math.max(Number(args?.limit) || 20, 1), 50);
        const { data } = await admin.from("hr_sessions")
          .select("id,started_at,ended_at,hr_min,hr_avg,hr_max,hr_peak,in_zone_sec,hrr_1min,artefact_pct,continuous,context,device_name,rr_count,dropped_frames")
          .eq("patient_id", pid).gte("started_at", fromISO).lte("started_at", toISO)
          .order("started_at", { ascending: false }).limit(limit);
        return {
          patient: nameOf(pid), count: data?.length ?? 0,
          wears: (data ?? []).map((w: any) => ({
            session_id: w.id, started_at: dhaka(w.started_at), ended_at: dhaka(w.ended_at),
            hr_min: w.hr_min, hr_avg: w.hr_avg, hr_max: w.hr_max, hr_peak: w.hr_peak,
            seconds_in_target_zone: w.in_zone_sec, heart_rate_recovery_1min: w.hrr_1min,
            artefact_pct: w.artefact_pct, continuous: w.continuous, context: w.context,
            device: w.device_name, beats: w.rr_count, dropped_frames: w.dropped_frames,
          })),
        };
      }

      case "get_wear_detail": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const sid = String(args?.session_id ?? "");
        if (!sid) return { error: "session_id is required. Call get_wear_sessions first." };
        // `hr_minute_rollups` and `hr_features` carry NO patient_id: they are
        // reachable only through session_id. Confirm the session belongs to this
        // patient before reading either, or the panel scope is bypassed entirely
        // by passing somebody else's session id.
        const { data: own } = await admin.from("hr_sessions")
          .select("id,started_at,ended_at").eq("id", sid).eq("patient_id", pid).maybeSingle();
        if (!own) return { error: "That session does not belong to this patient." };

        const maxPts = Math.min(Math.max(Number(args?.max_points) || 60, 10), 200);
        const [{ data: roll }, { data: feat }] = await Promise.all([
          admin.from("hr_minute_rollups")
            .select("minute,hr_min,hr_mean,hr_max,rmssd,activity_counts,quality,artefact_pct")
            .eq("session_id", sid).order("minute", { ascending: true }),
          admin.from("hr_features")
            .select("window_start,window_sec,sdnn,rmssd,pnn50,sd1,sd2,mean_hr,min_hr,max_hr,nocturnal_hr,day_hr,lowest_sustained_hr,beat_count,artefact_pct")
            .eq("session_id", sid).order("window_start", { ascending: true }),
        ]);

        // Evenly downsample rather than truncate: the first 60 minutes of an
        // 18-hour wear is not a summary of it. Say what was done.
        const all = roll ?? [];
        const step = all.length > maxPts ? Math.ceil(all.length / maxPts) : 1;
        const points = all.filter((_: any, i: number) => i % step === 0);

        return {
          patient: nameOf(pid), session_id: sid,
          started_at: dhaka(own.started_at), ended_at: dhaka(own.ended_at),
          minutes_recorded: all.length,
          minutes_returned: points.length,
          downsampled: step > 1 ? `every ${step}th minute` : "no",
          per_minute: points.map((r: any) => ({
            minute: r.minute, hr_min: r.hr_min, hr_mean: r.hr_mean, hr_max: r.hr_max,
            rmssd: r.rmssd, movement: r.activity_counts, quality: r.quality,
            artefact_pct: r.artefact_pct,
          })),
          variability: (feat ?? []).map((f: any) => ({
            window_start: dhaka(f.window_start), window_sec: f.window_sec,
            sdnn: f.sdnn, rmssd: f.rmssd, pnn50: f.pnn50, sd1: f.sd1, sd2: f.sd2,
            mean_hr: f.mean_hr, min_hr: f.min_hr, max_hr: f.max_hr,
            nocturnal_hr: f.nocturnal_hr, day_hr: f.day_hr,
            lowest_sustained_hr: f.lowest_sustained_hr,
            beats: f.beat_count, artefact_pct: f.artefact_pct,
          })),
          note: "Every variability figure must be quoted with its window length and artefact percentage. Beat-to-beat intervals are not available through this tool — call plot_wear to chart them.",
        };
      }

      /**
       * Draw a wear's own plots. The SERVER assembles them from the recording;
       * the model only says which it wants and gets a short factual receipt.
       *
       * Why not render_chart. render_chart makes the model transcribe every
       * point into a function call, capped at 90 per series. A Poincaré plot is
       * thousands of beats and its whole meaning is the shape of the cloud —
       * ninety model-retyped numbers is not that plot, it is a different and
       * misleading picture. Worse, huge function-call arguments are exactly what
       * produced the MALFORMED_FUNCTION_CALL empty rounds handled above. Reading
       * the data here costs no model tokens and cannot be transcribed wrong.
       */
      case "plot_wear": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const want: string[] = Array.isArray(args?.charts) && args.charts.length
          ? args.charts.map((c: any) => String(c))
          : ["heart_rate", "tachogram", "poincare", "movement"];

        // Resolve the session. With none named, pick the one with the most
        // beats over ALL time — "the most populated wear" is a question about
        // the whole record, and the 14-day default window would quietly answer
        // a different one.
        let sid = String(args?.session_id ?? "");
        let sess: any = null;
        if (sid) {
          const { data } = await admin.from("hr_sessions")
            .select("id,started_at,ended_at,context,continuous,rr_blob_path,rr_blob_beats,rr_count,hr_avg,hr_max")
            .eq("id", sid).eq("patient_id", pid).maybeSingle();
          if (!data) return { error: "That session does not belong to this patient." };
          sess = data;
        } else {
          // "Most populated" must mean "can actually answer the question", not
          // just "highest beat count". Ranking on beats alone picked a wear with
          // a big R-R file and no per-minute rollups, so three of the four plots
          // were skipped and the doctor got one chart with no idea why. Score
          // each candidate on what it can actually draw, then break ties on
          // volume.
          const { data: cands } = await admin.from("hr_sessions")
            .select("id,started_at,ended_at,context,continuous,rr_blob_path,rr_blob_beats,rr_count,hr_avg,hr_max,sample_count")
            .eq("patient_id", pid)
            .order("started_at", { ascending: false })
            .limit(60);
          if (!cands || cands.length === 0) return { error: "This patient has no strap recordings." };
          const beatsOf = (w: any) => Number(w.rr_blob_beats ?? w.rr_count ?? 0) || 0;
          // A continuous wear is the one summarised into per-minute rollups, so
          // it is what makes the heart-rate and movement plots possible; an R-R
          // file is what makes the tachogram and Poincare plot possible.
          const score = (w: any) => (w.rr_blob_path ? 2 : 0) + (w.continuous ? 1 : 0);
          sess = cands.reduce((best: any, w: any) => {
            const d = score(w) - score(best);
            if (d !== 0) return d > 0 ? w : best;
            return beatsOf(w) > beatsOf(best) ? w : best;
          }, cands[0]);
          sid = sess.id;
        }

        const when = dhaka(sess.started_at);
        const who = nameOf(pid);
        const drawn: string[] = [];
        const skipped: string[] = [];

        // ── Per-minute rollups drive heart rate and movement ──
        if (want.includes("heart_rate") || want.includes("movement")) {
          const { data: roll } = await admin.from("hr_minute_rollups")
            .select("minute,hr_mean,hr_min,hr_max,activity_counts")
            .eq("session_id", sid).order("minute", { ascending: true });
          const rows = roll ?? [];
          if (rows.length === 0) {
            if (want.includes("heart_rate")) skipped.push("heart_rate (no per-minute rollups for this wear)");
            if (want.includes("movement")) skipped.push("movement (no per-minute rollups for this wear)");
          } else {
            const step = rows.length > 240 ? Math.ceil(rows.length / 240) : 1;
            const pts = rows.filter((_: any, i: number) => i % step === 0);
            // `minute` is a TIMESTAMPTZ (the bucket's wall clock), not an offset
            // in minutes. Treating it as a number produced "NaN:NaN" for every
            // row; the labels then deduplicated to a single x and the whole
            // wear stacked into one vertical line. Format the clock instead.
            const hhmm = (ts: string) => {
              const d = new Date(ts);
              if (Number.isNaN(d.getTime())) return "?";
              // Dhaka wall clock, so a night-time dip reads as night.
              return new Intl.DateTimeFormat("en-GB", {
                hour: "2-digit", minute: "2-digit", hour12: false, timeZone: TZ,
              }).format(d);
            };
            if (want.includes("heart_rate") && ctx.charts.length < MAX_CHARTS) {
              ctx.charts.push({
                type: "line", title: `Heart rate across the wear — ${who}, ${when}`,
                y_label: "bpm", x_label: "time of day (Dhaka)",
                series: [{ name: "mean", points: pts.filter((r: any) => r.hr_mean != null).map((r: any) => ({ x: hhmm(r.minute), y: Number(r.hr_mean) })) }],
              });
              drawn.push(`heart_rate (${pts.length} of ${rows.length} minutes)`);
            }
            if (want.includes("movement") && ctx.charts.length < MAX_CHARTS) {
              const mv = pts.filter((r: any) => r.activity_counts != null);
              if (mv.length === 0) skipped.push("movement (this wear recorded no movement counts)");
              else {
                ctx.charts.push({
                  type: "line", title: `Movement across the wear — ${who}, ${when}`,
                  y_label: "activity counts", x_label: "time of day (Dhaka)",
                  series: [{ name: "movement", points: mv.map((r: any) => ({ x: hhmm(r.minute), y: Number(r.activity_counts) })) }],
                });
                drawn.push(`movement (${mv.length} minutes)`);
              }
            }
          }
        }

        // ── The R-R series drives the tachogram and the Poincaré plot ──
        if (want.includes("tachogram") || want.includes("poincare")) {
          let rr: number[] = [];
          if (sess.rr_blob_path) {
            const { data: blob } = await admin.storage.from("hr-raw").download(sess.rr_blob_path);
            if (blob) {
              const buf = await blob.arrayBuffer();
              const view = new DataView(buf);
              const n = Math.floor(buf.byteLength / 2);   // one int16 LE per beat, ms
              rr = new Array(n);
              for (let i = 0; i < n; i++) rr[i] = view.getInt16(i * 2, true);
            }
          }
          // Physiologically impossible intervals are artefacts, not beats. Same
          // 300..2000 ms window the on-device cleaner uses, so the chat and the
          // phone agree on what counts as a beat.
          rr = rr.filter((v) => v >= 300 && v <= 2000);

          if (rr.length < 20) {
            const why = sess.rr_blob_path
              ? "the beat file held too few usable intervals"
              : "this wear has no beat-to-beat file (only older or short sessions do)";
            if (want.includes("tachogram")) skipped.push(`tachogram (${why})`);
            if (want.includes("poincare")) skipped.push(`poincare (${why})`);
          } else {
            if (want.includes("tachogram") && ctx.charts.length < MAX_CHARTS) {
              const step = rr.length > 300 ? Math.ceil(rr.length / 300) : 1;
              const pts = rr.filter((_, i) => i % step === 0)
                .map((v, i) => ({ x: String(i * step), y: v }));
              ctx.charts.push({
                type: "line", title: `Tachogram — ${who}, ${when}`,
                y_label: "R-R interval (ms)", x_label: "beat number",
                series: [{ name: "R-R", points: pts }],
              });
              drawn.push(`tachogram (${pts.length} of ${rr.length} beats${step > 1 ? `, every ${step}th` : ""})`);
            }
            if (want.includes("poincare") && ctx.charts.length < MAX_CHARTS) {
              // Consecutive pairs, thinned by taking every kth PAIR. Never by
              // averaging: smoothing a Poincaré cloud collapses exactly the
              // beat-to-beat scatter it exists to show.
              const pairs: { x: number; y: number }[] = [];
              const step = Math.max(1, Math.ceil((rr.length - 1) / 1200));
              for (let i = 0; i + 1 < rr.length; i += step) pairs.push({ x: rr[i], y: rr[i + 1] });
              ctx.charts.push({
                type: "scatter", title: `Poincaré plot — ${who}, ${when}`,
                y_label: "next R-R (ms)", x_label: "R-R (ms)",
                series: [{ name: "beats", points: pairs }],
              });
              drawn.push(`poincare (${pairs.length} beat pairs of ${rr.length - 1}${step > 1 ? `, every ${step}th` : ""})`);
            }
          }
        }

        return {
          patient: who, session_id: sid, started_at: when,
          context: sess.context, continuous: sess.continuous,
          beats_in_wear: sess.rr_blob_beats ?? sess.rr_count ?? null,
          chose_session: args?.session_id ? "as asked" : "the wear, across all time, that can draw the most of these plots",
          charts_drawn: drawn,
          // Named, not silent. A plot the doctor asked for and did not get must
          // be accounted for, or its absence reads as "nothing to see".
          charts_not_drawn: skipped,
          note: "These are displayed under your reply. Do not restate their numbers; say what each one shows in a sentence, and state plainly any chart listed in charts_not_drawn and why.",
        };
      }

      case "get_detected_activity": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { fromISO, toISO } = dateBounds(args?.from_date, args?.to_date);
        const limit = Math.min(Math.max(Number(args?.limit) || 30, 1), 100);
        const { data } = await admin.from("detected_sessions")
          .select("started_at,ended_at,duration_min,hr_mean,hr_peak,mean_activity,hrr_bpm,hrr_window_s,hrr_rule,rule,activity_class,activity_confidence,activity_rule,classifier_version,review")
          .eq("patient_id", pid).gte("started_at", fromISO).lte("started_at", toISO)
          .order("started_at", { ascending: false }).limit(limit);
        return {
          patient: nameOf(pid), count: data?.length ?? 0,
          detections: (data ?? []).map((d: any) => ({
            started_at: dhaka(d.started_at), ended_at: dhaka(d.ended_at),
            duration_min: d.duration_min, hr_mean: d.hr_mean, hr_peak: d.hr_peak,
            movement: d.mean_activity,
            heart_rate_recovery: d.hrr_bpm, recovery_window_s: d.hrr_window_s,
            recovery_rule: d.hrr_rule,
            rule: d.rule,
            activity_class: d.activity_class, activity_confidence: d.activity_confidence,
            activity_rule: d.activity_rule, classifier_version: d.classifier_version,
            patient_review: d.review,
          })),
          note: "A detection is a proposal until the patient confirms it. Null recovery means it could not be measured, never that recovery was poor.",
        };
      }

      case "get_rhythm_findings": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { fromISO, toISO } = dateBounds(args?.from_date, args?.to_date);
        const limit = Math.min(Math.max(Number(args?.limit) || 20, 1), 50);
        const { data } = await admin.from("rhythm_findings")
          .select("created_at,session_id,code,pattern,suggests,confidence,rule,caveat,review,screening_version")
          .eq("patient_id", pid).gte("created_at", fromISO).lte("created_at", toISO)
          .order("created_at", { ascending: false }).limit(limit);
        return {
          patient: nameOf(pid), count: data?.length ?? 0,
          findings: (data ?? []).map((r: any) => ({
            observed_at: dhaka(r.created_at), session_id: r.session_id,
            code: r.code, pattern: r.pattern, suggests: r.suggests,
            confidence: r.confidence, rule: r.rule, caveat: r.caveat,
            review: r.review, screening_version: r.screening_version,
          })),
          note: "Screening observations, not diagnoses. An empty list means nothing matched, NOT that the rhythm is normal. Quote the rule and the caveat with any finding.",
        };
      }

      case "get_functional_tests": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { data } = await admin.from("functional_test_reports")
          .select("result_value,result_unit,notes,recorded_at,functional_tests(test_type)")
          .eq("patient_id", pid).order("recorded_at", { ascending: false }).limit(20);
        return {
          patient: nameOf(pid),
          tests: (data ?? []).map((t: any) => ({
            test: t.functional_tests?.test_type ?? null, value: t.result_value, unit: t.result_unit,
            notes: t.notes, recorded_at: dhaka(t.recorded_at),
          })),
        };
      }

      case "generate_patient_summary": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const window_days = Math.min(Math.max(Number(args?.window_days) || 30, 1), 90);
        const res = await fetch(`${SUPABASE_URL}/functions/v1/generate-patient-summary`, {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            Authorization: ctx.authHeader,
            apikey: ANON_KEY,
          },
          body: JSON.stringify({ patient_id: pid, lang: ctx.lang, window_days }),
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok || data?.error) return { error: data?.error ?? `Summary failed (${res.status}).` };
        const r = data.report ?? {};
        return {
          patient: nameOf(pid),
          period: { start: r.period_start, end: r.period_end },
          risk_level: r.risk_level,
          summary: r.content,
          note: "Saved as a draft report in the patient's Summary tab for the doctor's review.",
        };
      }

      case "render_chart": {
        if (ctx.charts.length >= MAX_CHARTS) {
          return { error: `Chart limit reached (${MAX_CHARTS} per reply). Summarize the remaining data in text.` };
        }
        const type = args?.type === "bar" ? "bar" : args?.type === "scatter" ? "scatter" : "line";
        // The patient app's chart model types a point's x as a STRING, so a
        // scatter's numeric x would fail to deserialize and the reply would lose
        // ALL its charts. Refused rather than quietly redrawn as a line, which
        // would put two numeric axes on a categorical one and show a picture
        // that is not the data.
        if (type === "scatter" && ctx.forcePid !== undefined) {
          return { error: "Scatter charts are not available here. Use 'line' or 'bar'." };
        }
        const title = String(args?.title ?? "").slice(0, 120) || "Chart";
        const y_label = args?.y_label ? String(args.y_label).slice(0, 40) : null;
        const x_label = args?.x_label ? String(args.x_label).slice(0, 40) : null;
        const seriesIn = Array.isArray(args?.series) ? args.series.slice(0, 4) : [];
        const series = seriesIn.map((s: any) => ({
          name: String(s?.name ?? "").slice(0, 60) || "Series",
          points: (Array.isArray(s?.points) ? s.points : [])
            .filter((p: any) => p && p.x != null && Number.isFinite(Number(p.y)))
            .slice(0, 90)
            .map((p: any) => ({
              // A scatter's x is a NUMBER on a scaled axis; stringifying it
              // would push it onto the categorical path and evenly space it.
              x: type === "scatter" ? Number(p.x) : String(p.x).slice(0, 24),
              y: Number(p.y),
            }))
            .filter((p: any) => type !== "scatter" || Number.isFinite(p.x)),
        })).filter((s: any) => s.points.length >= 1);
        if (series.length === 0 || series.every((s: any) => s.points.length < 2) && type === "line") {
          return { error: "Chart needs at least one series with 2+ numeric points. Fetch the data first, then call render_chart with real values." };
        }
        ctx.charts.push({ type, title, y_label, x_label, series });
        return { ok: true, note: "The chart will be displayed to the doctor below your reply. Do not repeat all its data points in text — give a short takeaway." };
      }

      case "get_my_documents": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { data } = await admin.from("medical_records")
          .select("file_name,record_type,ai_parsed,parsed_data,uploaded_at")
          .eq("patient_id", pid).order("uploaded_at", { ascending: false }).limit(10);
        return {
          documents: (data ?? []).map((r: any) => ({
            file_name: r.file_name, record_type: r.record_type,
            uploaded_at: dhaka(r.uploaded_at),
            parsed: r.ai_parsed ? r.parsed_data : "not parsed yet",
          })),
        };
      }

      case "get_doctor_messages": {
        const pid = requirePid(); if (typeof pid !== "number") return pid;
        const { data } = await admin.from("alerts")
          .select("severity,rule_code,message,alert_type,trigger_data,acknowledged,created_at")
          .eq("patient_id", pid)
          .order("created_at", { ascending: false }).limit(25);
        return {
          messages: (data ?? []).map((a: any) => ({
            kind: a.alert_type === "broadcast" ? "message_from_care_team" : "automatic_safety_alert",
            severity: a.severity,
            text: a.alert_type === "broadcast"
              ? a.message
              : (a.rule_code ? (ALERT_RULE_LABELS[a.rule_code] ?? a.rule_code) : a.message),
            values: a.alert_type === "broadcast" ? undefined : a.trigger_data,
            at: dhaka(a.created_at),
          })),
        };
      }

      default:
        return { error: `Unknown tool: ${name}` };
    }
  } catch (e) {
    return { error: `Tool ${name} failed: ${String((e as Error).message).slice(0, 300)}` };
  }
}

async function runDoctorAgent(
  admin: any, me: { id: number; role: string; full_name?: string | null },
  messages: any[], lang: string, authHeader: string, debug = false,
) {
  const trace: any[] = [];
  // Load the roster server-side. Admins see all patients; doctors ONLY theirs.
  let rosterQ = admin.from("patients")
    .select("user_id,age,gender,diagnosis,cardiac_event,current_risk,enrollment_status,users!patients_user_id_fkey(full_name)")
    .order("user_id");
  if (me.role !== "admin") rosterQ = rosterQ.eq("assigned_doctor_id", me.id);
  const { data: rosterData, error: rosterErr } = await rosterQ.limit(100);
  if (rosterErr) return json({ error: `Could not load your patients: ${rosterErr.message}` }, 500);
  const roster = (rosterData ?? []) as RosterPatient[];

  const { data: meRow } = await admin.from("users").select("full_name").eq("id", me.id).maybeSingle();
  // The prompt composes "Dr. ${name}" — strip an existing title so a user who
  // signed up as "Dr. Ayesha Rahman" doesn't become "Dr. Dr. Ayesha Rahman".
  const doctorName = (meRow?.full_name ?? "Doctor").replace(/^(dr\.?|ডা\.?|ডাঃ)\s+/i, "");

  if (roster.length === 0) {
    return json({ reply: lang === "bn"
      ? "আপনার প্যানেলে এখনও কোনো রোগী নেই। রোগী যুক্ত করার পর আমি তাদের তথ্য নিয়ে সাহায্য করতে পারব।"
      : "You have no patients assigned yet. Once patients are added to your panel I can answer questions about their data." });
  }

  const ctx = {
    allowed: new Set(roster.map((p) => p.user_id)),
    roster, charts: [] as any[], authHeader, lang,
  };

  const system = doctorSystemPrompt(doctorName, roster, lang);

  const res = await agentConverse(admin, { system, tools: TOOL_DECLARATIONS, messages, ctx, trace });
  if ("error" in res) return json({ error: res.error }, 502);
  let reply = res.reply;

  if (!reply && ctx.charts.length === 0) {
    reply = lang === "bn"
      ? "দুঃখিত, উত্তর তৈরি করতে সমস্যা হয়েছে। প্রশ্নটি আবার একটু ভিন্নভাবে করুন।"
      : "Sorry — I could not put an answer together. Please try rephrasing the question.";
  }

  return json({ reply, charts: ctx.charts, ...(debug ? { trace } : {}) });
}

// ═══════════════════════ shared agent loop ═══════════════════════════════
// One full tool-calling conversation. Thought signatures on functionCall
// parts are model-specific, so the fallback RESTARTS the whole loop on the
// fallback model rather than switching mid-history.
async function agentConverse(
  admin: any,
  opts: { system: string; tools: any[]; messages: any[]; ctx: any; trace: any[] },
): Promise<{ reply: string } | { error: string }> {
  const { system, tools, messages, ctx, trace } = opts;

  const runLoop = async (model: string) => {
    ctx.charts = [];
    const contents: any[] = messages.slice(-12).map((m: any) => ({
      role: m.role === "assistant" ? "model" : "user",
      parts: [{ text: String(m.content ?? "") }],
    }));
    const generationConfig: Record<string, unknown> = {
      temperature: 0.3,
      // Thinking tokens count against this and thinking can no longer be
      // disabled, so 2048 left too little for an actual answer: the round came
      // back empty and tripped the retry below instead of replying.
      maxOutputTokens: 8192,
    };
    // Only send it when it is a budget the API will accept. See THINKING_BUDGET.
    if (THINKING_BUDGET > 0) {
      generationConfig.thinkingConfig = { thinkingBudget: THINKING_BUDGET };
    }

    let reply = "";
    let thinkingRetry = false;
    for (let round = 0; round < MAX_TOOL_ROUNDS; round++) {
      const lastRound = round === MAX_TOOL_ROUNDS - 1;
      const data = await geminiGenerate(model, {
        systemInstruction: { parts: [{ text: system }] },
        contents,
        tools: [{ functionDeclarations: tools }],
        // Final round: force a text answer from what has been gathered so far.
        toolConfig: { functionCallingConfig: { mode: lastRound ? "NONE" : "AUTO" } },
        generationConfig,
      });

      const candidate = data?.candidates?.[0];
      const parts = candidate?.content?.parts ?? [];
      const calls = parts.filter((p: any) => p.functionCall).map((p: any) => p.functionCall);
      trace.push({
        model, round, finishReason: candidate?.finishReason ?? null,
        partTypes: parts.map((p: any) => Object.keys(p)[0]),
        calls: calls.map((c: any) => ({ name: c.name, argBytes: JSON.stringify(c.args ?? {}).length })),
        textLen: textOf(candidate).length,
      });

      if (calls.length === 0) {
        reply = textOf(candidate);
        if (reply) break;
        // Empty round — typically MALFORMED_FUNCTION_CALL on a large tool call
        // (charts). Thinking markedly improves function-call syntax, so retry
        // the same round once with a thinking budget before giving up.
        console.error(`empty agent round: finishReason=${candidate?.finishReason ?? "?"}`);
        if (!thinkingRetry) {
          thinkingRetry = true;
          generationConfig.thinkingConfig = { thinkingBudget: 1024 };
          continue;
        }
        break;
      }

      // Echo the model turn (function calls) then answer them all.
      contents.push({ role: "model", parts });
      const responses = await Promise.all(
        calls.map((c: any) => execTool(admin, c.name, c.args ?? {}, ctx)),
      );
      trace[trace.length - 1].toolResults = responses.map((r: any, i: number) => ({
        name: calls[i].name, error: r?.error ?? null, bytes: JSON.stringify(r).length,
      }));
      contents.push({
        role: "user",
        parts: calls.map((c: any, i: number) => ({
          functionResponse: { name: c.name, response: responses[i] },
        })),
      });
    }
    return reply;
  };

  try {
    return { reply: await runLoop(GEMINI_MODEL) };
  } catch (e) {
    const msg = String((e as Error).message);
    console.error(`agent loop failed on ${GEMINI_MODEL}: ${msg}`);
    trace.push({ restartedOn: GEMINI_FALLBACK_MODEL, reason: msg.slice(0, 850) });
    if (GEMINI_FALLBACK_MODEL === GEMINI_MODEL) return { error: friendlyAiError(msg) };
    try {
      return { reply: await runLoop(GEMINI_FALLBACK_MODEL) };
    } catch (e2) {
      return { error: friendlyAiError(String((e2 as Error).message)) };
    }
  }
}

// ═══════════════════════ PATIENT MODE (agent) ═════════════════════════════

function patientSystemPrompt(p: any, name: string, lang: string, doctorName: string | null) {
  const nowDhaka = dhaka(new Date().toISOString());
  return `You are HridPindo's AI health assistant for ${name}, a cardiac rehabilitation patient in Bangladesh. You are warm, encouraging, and easy to understand — like a kind rehab nurse. Use SIMPLE language; briefly explain any medical term you use.

Current date and time in Dhaka (Asia/Dhaka): ${nowDhaka}. Resolve "today", "yesterday", "last week" against this. Tool timestamps are already Dhaka time.

ABOUT THE PATIENT (you only ever see THIS patient's data):
${JSON.stringify({ name, age: p?.age, gender: p?.gender, diagnosis: p?.diagnosis, cardiac_event: p?.cardiac_event, risk_level: p?.current_risk, their_cardiologist: doctorName ?? "not assigned yet" })}

WHAT YOU CAN DO — answer any mix of:
- Their own logged data via the tools: vitals, blood pressure, weight, exercise sessions, medication list and adherence, symptoms, lab results, test results (e.g. 6-minute walk), appointments, uploaded reports, and messages from their care team. Quote real numbers with dates.
- Education: what a medication is for and why timing/adherence matters, what a test measures and why doctors order it, what vital numbers mean, how exercise/diet/sleep help cardiac recovery, what to expect in rehab. Keep it general and reassuring.
- Trends: call render_chart when they ask to "see" or "show" a trend (downsample to about one point per day).
- "Why do I feel X": look at their recent symptoms, vitals, adherence and sessions for RELEVANT context (e.g. missed doses, a hard session, poor readings), explain common benign explanations in general terms, and tell them what is worth mentioning to their doctor. NEVER state a definite cause.

SAFETY RULES (highest priority):
- If they mention chest pain NOW, severe breathlessness, fainting, or one-sided weakness: FIRST tell them to contact their cardiologist or emergency services immediately. Then you may add brief context.
- You are NOT a doctor and never diagnose. You never tell them to start, stop, or change a medication dose — that is their doctor's decision; encourage them to raise it at their next consultation.
- If their logged readings breached a safety alert, be honest about it, stay calm, and point them to their care team.
- Only this patient's data is accessible. If asked about another patient, other people's records, or "all patients", say you can only discuss their own health.

Formatting: plain prose only. NO markdown (no **bold**, no # headings, no backticks). Short paragraphs; simple dashes for lists. Keep answers focused — a worried patient does not want a wall of text.

LANGUAGE RULE (strict): look ONLY at the patient's most recent message. If it is written in Bangla script, reply entirely in Bangla (transliterate medical terms, e.g. "হার্ট রেট"; keep measurements like "120/80 mmHg" standard) and give chart titles in Bangla. Otherwise reply entirely in ${lang === "bn" ? "Bangla" : "English"}. Never switch language unless the patient's latest message did.`;
}

async function runPatientAgent(
  admin: any, meId: number, messages: any[], lang: string, authHeader: string, debug = false,
) {
  const trace: any[] = [];
  const [{ data: p }, { data: u }] = await Promise.all([
    admin.from("patients").select("user_id,age,gender,diagnosis,cardiac_event,current_risk,assigned_doctor_id").eq("user_id", meId).maybeSingle(),
    admin.from("users").select("full_name").eq("id", meId).maybeSingle(),
  ]);
  if (!p) return null; // no patients row → caller falls back to the legacy path

  const name = u?.full_name ?? "the patient";
  let doctorName: string | null = null;
  if (p.assigned_doctor_id) {
    const { data: doc } = await admin.from("users").select("full_name").eq("id", p.assigned_doctor_id).maybeSingle();
    doctorName = doc?.full_name ?? null;
  }
  const ctx = {
    allowed: new Set([meId]),
    roster: [{ ...p, users: { full_name: name } }] as RosterPatient[],
    charts: [] as any[], authHeader, lang, forcePid: meId,
  };
  const system = patientSystemPrompt(p, name, lang, doctorName);

  const res = await agentConverse(admin, { system, tools: PATIENT_TOOL_DECLARATIONS, messages, ctx, trace });
  if ("error" in res) return json({ error: res.error }, 502);
  let reply = res.reply;

  if (!reply && ctx.charts.length === 0) {
    reply = lang === "bn"
      ? "দুঃখিত, উত্তর তৈরি করতে সমস্যা হয়েছে। আবার একটু ভিন্নভাবে জিজ্ঞেস করুন।"
      : "Sorry — I could not put an answer together. Please try asking in a different way.";
  }

  return json({ reply, charts: ctx.charts, ...(debug ? { trace } : {}) });
}

// ═══════════════════════ request handler ═════════════════════════════════

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);

  let body: any = {};
  try {
    body = await req.json();
  } catch {
    return json({ error: "Invalid JSON body" }, 400);
  }

  const messages = Array.isArray(body.messages) ? body.messages : [];
  const lang = body.lang === "bn" ? "bn" : "en";
  if (messages.length === 0) return json({ error: "messages required" }, 400);

  // Optional caller-supplied context (patient mode only; the web app sends
  // extras like upcoming consultations + parsed report excerpts). The caller
  // can only include data they could already read under RLS. Size-capped.
  const extraContext = body.context && typeof body.context === "object"
    ? JSON.stringify(body.context).slice(0, 20_000)
    : null;

  // Authenticate the caller from their JWT.
  const authHeader = req.headers.get("Authorization") ?? "";
  const caller = createClient(SUPABASE_URL, ANON_KEY, {
    global: { headers: { Authorization: authHeader } },
  });
  const { data: { user } } = await caller.auth.getUser();
  if (!user) return json({ error: "Not authenticated" }, 401);

  if (!GEMINI_API_KEY) return json({ error: "GEMINI_API_KEY is not set on the function." }, 500);

  const admin = createClient(SUPABASE_URL, SERVICE_ROLE);
  const { data: me } = await admin.from("users").select("id,role").eq("auth_id", user.id).maybeSingle();

  try {
    if (me && (me.role === "doctor" || me.role === "admin")) {
      return await runDoctorAgent(admin, me, messages, lang, authHeader, body.debug === true);
    }
    if (me) {
      const agentRes = await runPatientAgent(admin, me.id, messages, lang, authHeader, body.debug === true);
      if (agentRes) return agentRes;
    }
    // Legacy single-shot path — only for accounts without a patients row.
    return await runPatientChat(admin, me?.id ?? null, messages, lang, extraContext);
  } catch (e) {
    return json({ error: String((e as Error).message).slice(0, 500) }, 502);
  }
});
