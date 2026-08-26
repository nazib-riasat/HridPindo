// ─────────────────────────────────────────────────────────────────────────
// seed-demo.mjs — HridPindo demo dataset
//
// Creates 2 doctors + 10 patients (5 per doctor: 1 critical + 2 moderate +
// 2 good) as REAL login accounts (password: "password"), then writes 14 days
// of correlated demo data: vitals, exercise sessions, medications + adherence
// logs, symptom reports, lab results, consultations, risk assessments,
// 6-minute-walk tests, uploaded PDF lab reports, and a consistent alert
// history. Timestamps are Asia/Dhaka daily rhythms. Deterministic RNG, so
// re-runs produce the same story.
//
// RE-RUNNABLE: existing seed accounts (matched by email) are deleted first
// (public.users delete cascades all their data), then recreated fresh.
//
// Usage:
//   node scripts/seed-demo.mjs
//
// Required env (from .env in the repo root, or the process environment):
//   VITE_SUPABASE_URL   (or SUPABASE_URL)
//   SUPABASE_SECRET_KEY (sb_secret_...)  or SUPABASE_SERVICE_ROLE_KEY (legacy)
// The secret key is privileged — NEVER commit it or ship it to a client.
// ─────────────────────────────────────────────────────────────────────────

import { createClient } from '@supabase/supabase-js';
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import path from 'node:path';

const DAYS = 14;          // history window (day index 13 = oldest … 0 = today)
const PASSWORD = 'password';
const TZ = 'Asia/Dhaka';

// ══════════════════════ pure helpers (unit-testable) ══════════════════════

// Deterministic PRNG so every run tells the same story.
export function mulberry32(seed) {
  let a = seed >>> 0;
  return function () {
    a |= 0; a = (a + 0x6D2B79F5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

// Linear trend from start→end across the window + bounded noise.
// dayIdx: DAYS-1 (oldest) … 0 (today).
export function trendValue(start, end, dayIdx, days, noise, rnd) {
  const t = (days - 1 - dayIdx) / Math.max(days - 1, 1); // 0 at oldest → 1 today
  return start + (end - start) * t + (rnd() * 2 - 1) * noise;
}

export const round1 = (v) => Math.round(v * 10) / 10;

// Minimal valid single-page PDF (Helvetica, ASCII text) — enough for the
// records viewer to open something real. Hand-rolled so the seed script
// needs no PDF dependency.
export function makeSimplePdf(title, lines) {
  const esc = (s) => String(s).replace(/\\/g, '\\\\').replace(/\(/g, '\\(').replace(/\)/g, '\\)');
  const body = [
    `BT /F1 16 Tf 50 780 Td (${esc(title)}) Tj ET`,
    ...lines.map((l, i) => `BT /F1 10 Tf 50 ${748 - i * 16} Td (${esc(l)}) Tj ET`),
  ].join('\n');
  const objs = [];
  objs[1] = '<< /Type /Catalog /Pages 2 0 R >>';
  objs[2] = '<< /Type /Pages /Kids [3 0 R] /Count 1 >>';
  objs[3] = '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>';
  objs[4] = '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>';
  objs[5] = `<< /Length ${body.length} >>\nstream\n${body}\nendstream`;
  let pdf = '%PDF-1.4\n';
  const offsets = [0];
  for (let i = 1; i <= 5; i++) {
    offsets[i] = pdf.length;
    pdf += `${i} 0 obj\n${objs[i]}\nendobj\n`;
  }
  const xref = pdf.length;
  pdf += 'xref\n0 6\n0000000000 65535 f \n';
  for (let i = 1; i <= 5; i++) pdf += `${String(offsets[i]).padStart(10, '0')} 00000 n \n`;
  pdf += `trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF`;
  return Buffer.from(pdf, 'latin1');
}

// The same universal emergency floor the DB alert engine uses (schema STEP 5)
// — used to derive a CONSISTENT backdated alert history from the seeded rows.
export const VITAL_FLOORS = [
  { rule: 'spo2_critical_low', field: 'o2_saturation', min: 85, max: null, severity: 'emergency' },
  { rule: 'bp_systolic_critical', field: 'systolic_bp', min: 80, max: 220, severity: 'emergency' },
  { rule: 'hr_resting_critical', field: 'heart_rate', min: 35, max: 200, severity: 'emergency' },
  { rule: 'temp_critical', field: 'temperature', min: 35, max: 39.5, severity: 'critical' },
  { rule: 'glucose_critical', field: 'blood_glucose', min: 50, max: 400, severity: 'critical' },
];
export const SESSION_FLAG_RULES = [
  { rule: 'session_symptom_chest_pain', field: 'symptom_chest_pain', severity: 'emergency' },
  { rule: 'session_symptom_palpitations', field: 'symptom_palpitations', severity: 'critical' },
  { rule: 'session_symptom_sob', field: 'symptom_shortness_of_breath', severity: 'critical' },
  { rule: 'session_symptom_dizziness', field: 'symptom_dizziness', severity: 'warning' },
];

// Derive alert rows from generated vitals + sessions (max one per rule per
// Dhaka day per patient) so chat answers about alerts always match the logs.
export function deriveAlerts(vitalRows, sessionRows, dhakaDateOf) {
  const seen = new Set();
  const out = [];
  for (const v of vitalRows) {
    for (const f of VITAL_FLOORS) {
      const val = v[f.field];
      if (val == null) continue;
      const breach = (f.min != null && val < f.min) || (f.max != null && val > f.max);
      if (!breach) continue;
      const key = `${f.rule}|${dhakaDateOf(v.recorded_at)}`;
      if (seen.has(key)) continue;
      seen.add(key);
      const trigger = { [f.field]: val };
      if (f.rule === 'bp_systolic_critical') trigger.diastolic_bp = v.diastolic_bp;
      out.push({ rule_code: f.rule, severity: f.severity, source_table: 'vitals', trigger_data: trigger, created_at: v.recorded_at });
    }
  }
  for (const s of sessionRows) {
    for (const f of SESSION_FLAG_RULES) {
      if (!s[f.field]) continue;
      const key = `${f.rule}|${dhakaDateOf(s.recorded_at)}`;
      if (seen.has(key)) continue;
      seen.add(key);
      out.push({
        rule_code: f.rule, severity: f.severity, source_table: 'exercise_sessions',
        trigger_data: { duration_min: s.duration_min, heart_rate_max: s.heart_rate_max },
        created_at: s.recorded_at,
      });
    }
    if (s.heart_rate_max != null && s.heart_rate_max > 200) {
      const key = `session_hr_critical_high|${dhakaDateOf(s.recorded_at)}`;
      if (!seen.has(key)) {
        seen.add(key);
        out.push({
          rule_code: 'session_hr_critical_high', severity: 'emergency', source_table: 'exercise_sessions',
          trigger_data: { heart_rate_max: s.heart_rate_max }, created_at: s.recorded_at,
        });
      }
    }
  }
  return out;
}

// ══════════════════════ Dhaka time helpers ══════════════════════

const dhakaDayFmt = new Intl.DateTimeFormat('sv-SE', { timeZone: TZ });
export function dhakaDateOf(iso) { return dhakaDayFmt.format(new Date(iso)); }

// ISO timestamp for `daysAgo` days back at hour:min Dhaka time (daysAgo may
// be negative → future, for upcoming consultations).
export function atDhaka(daysAgo, hour, min = 0) {
  const ref = new Date(Date.now() - daysAgo * 86400000);
  const [y, m, d] = dhakaDayFmt.format(ref).split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d, hour - 6, min)).toISOString();
}

// ══════════════════════ demo cast ══════════════════════

const DOCTORS = [
  {
    email: 'dr.ayesha.rahman@hridpindo.demo', name: 'Dr. Ayesha Rahman',
    hospital: 'National Heart Foundation, Dhaka', specialization: 'Interventional Cardiology',
    license: 'BMDC-A-45210', phone: '+8801711000001',
  },
  {
    email: 'dr.kamal.hossain@hridpindo.demo', name: 'Dr. Kamal Hossain',
    hospital: 'United Hospital, Dhaka', specialization: 'Cardiology',
    license: 'BMDC-A-38977', phone: '+8801711000002',
  },
];

// Archetype defaults; per-patient overrides below refine each story.
const ARCH = {
  critical: {
    risk: 'high',
    vit: { hr: [86, 106], sys: [148, 184], dia: [88, 100], spo2: [93.5, 86.5], rr: [18, 24], temp: [36.6, 37.1], wDelta: 2.2 },
    adherence: [0.72, 0.45],
    sessions: { perWeek: [3, 1.5], min: [16, 9], pace: [42, 34], hrAvg: [108, 122] },
    ef: 31, mets: 3.4,
    labs: { chol: 236, ldl: 156, hdl: 34, trig: 214, creat: 1.25, hgb: 12.4, glu: 118 },
    walk: [300, 246],
  },
  moderate: {
    risk: 'moderate',
    vit: { hr: [80, 77], sys: [142, 136], dia: [88, 85], spo2: [95.5, 96.5], rr: [16, 16], temp: [36.6, 36.8], wDelta: -0.3 },
    adherence: [0.88, 0.82],
    sessions: { perWeek: [4, 4.5], min: [18, 24], pace: [52, 58], hrAvg: [102, 108] },
    ef: 45, mets: 5.4,
    labs: { chol: 208, ldl: 132, hdl: 40, trig: 182, creat: 1.1, hgb: 13.2, glu: 104 },
    walk: [352, 371],
  },
  good: {
    risk: 'low',
    vit: { hr: [72, 64], sys: [128, 118], dia: [82, 76], spo2: [97, 98], rr: [15, 14], temp: [36.5, 36.7], wDelta: -0.6 },
    adherence: [0.97, 0.96],
    sessions: { perWeek: [5.5, 6], min: [22, 34], pace: [62, 72], hrAvg: [96, 106] },
    ef: 57, mets: 7.8,
    labs: { chol: 176, ldl: 96, hdl: 47, trig: 142, creat: 0.95, hgb: 13.9, glu: 93 },
    walk: [412, 456],
  },
};

const PATIENTS = [
  // ── Dr. Ayesha Rahman's panel ──
  {
    key: 'karim', email: 'abdul.karim@hridpindo.demo', name: 'Abdul Karim Sheikh',
    doctor: 0, arch: 'critical', age: 61, gender: 'male', height: 165, weight: 74,
    diagnosis: 'Ischemic heart disease with reduced EF (HFrEF, EF ~30%)', cardiac_event: 'MI',
    phone: '+8801812000101', lang: 'bn', emgName: 'Salma Khatun (wife)', emgPhone: '+8801812000102',
    meds: ['aspirin', 'clopidogrel', 'atorvastatin40', 'bisoprolol5', 'ramipril', 'furosemide'],
    forceMissed: { Furosemide: [2, 1, 0] },   // skipped diuretic → weight up → SpO2 down
    story: { chestPainSessionDay: 3, sobSessionsFromDay: 5, bpSpikeDay1Evening: true, spo2Day0: 84 },
  },
  {
    key: 'rahima', email: 'rahima.begum@hridpindo.demo', name: 'Rahima Begum',
    doctor: 0, arch: 'moderate', age: 58, gender: 'female', height: 152, weight: 63,
    diagnosis: 'Triple-vessel disease, post-revascularization', cardiac_event: 'CABG',
    phone: '+8801812000103', lang: 'bn', emgName: 'Hasan Mahmud (son)', emgPhone: '+8801812000104',
    meds: ['aspirin', 'atorvastatin40', 'bisoprolol2', 'ramipril'],
    story: { feverDay: 6 },  // one 38.1°C evening — below the 39.5 alert floor
  },
  {
    key: 'selim', email: 'selim.reza@hridpindo.demo', name: 'Mohammad Selim Reza',
    doctor: 0, arch: 'moderate', age: 52, gender: 'male', height: 170, weight: 82,
    diagnosis: 'Stable angina with type 2 diabetes', cardiac_event: 'Angina',
    phone: '+8801812000105', lang: 'en', emgName: 'Nusrat Jahan (wife)', emgPhone: '+8801812000106',
    meds: ['aspirin', 'atorvastatin20', 'bisoprolol2', 'metformin'],
    glucose: [148, 176],  // mg/dL, drifting up — a talking point, not an alert
  },
  {
    key: 'farida', email: 'farida.yasmin@hridpindo.demo', name: 'Farida Yasmin',
    doctor: 0, arch: 'good', age: 49, gender: 'female', height: 158, weight: 60,
    diagnosis: 'NSTEMI, single stent to RCA, recovering well', cardiac_event: 'MI',
    phone: '+8801812000107', lang: 'en', emgName: 'Rafiq Islam (husband)', emgPhone: '+8801812000108',
    meds: ['aspirin', 'clopidogrel', 'atorvastatin40', 'bisoprolol2'],
  },
  {
    key: 'tanvir', email: 'tanvir.chowdhury@hridpindo.demo', name: 'Tanvir Ahmed Chowdhury',
    doctor: 0, arch: 'good', age: 45, gender: 'male', height: 173, weight: 71,
    diagnosis: 'Mitral valve repair, excellent functional recovery', cardiac_event: 'Valve Repair',
    phone: '+8801812000109', lang: 'bn', emgName: 'Sadia Chowdhury (wife)', emgPhone: '+8801812000110',
    meds: ['aspirin', 'bisoprolol2'],
  },

  // ── Dr. Kamal Hossain's panel ──
  {
    key: 'nasrin', email: 'nasrin.akter@hridpindo.demo', name: 'Nasrin Akter',
    doctor: 1, arch: 'critical', age: 63, gender: 'female', height: 150, weight: 68,
    diagnosis: 'Post-MI heart failure (HFrEF, EF ~33%), fluid overload', cardiac_event: 'Heart Failure',
    phone: '+8801813000201', lang: 'bn', emgName: 'Rubel Hossain (son)', emgPhone: '+8801813000202',
    meds: ['aspirin', 'atorvastatin40', 'bisoprolol5', 'ramipril', 'furosemide', 'spironolactone'],
    forceMissed: { Spironolactone: [3, 1], Furosemide: [1] },
    story: { dizzySessionDay: 4, sobSessionsFromDay: 6, spo2Day0: 84.5, swellingHeavy: true },
  },
  {
    key: 'mostafa', email: 'golam.mostafa@hridpindo.demo', name: 'Golam Mostafa',
    doctor: 1, arch: 'moderate', age: 60, gender: 'male', height: 168, weight: 79,
    diagnosis: 'Post-CABG with poorly controlled hypertension', cardiac_event: 'CABG',
    phone: '+8801813000203', lang: 'en', emgName: 'Rina Mostafa (wife)', emgPhone: '+8801813000204',
    meds: ['aspirin', 'atorvastatin20', 'bisoprolol5', 'ramipril'],
    vitOverride: { sys: [154, 148], dia: [96, 92] },
    story: { dizzySessionDay: 6 },
  },
  {
    key: 'shirin', email: 'shirin.sultana@hridpindo.demo', name: 'Shirin Sultana',
    doctor: 1, arch: 'moderate', age: 55, gender: 'female', height: 155, weight: 66,
    diagnosis: 'Post-PCI with hyperlipidemia', cardiac_event: 'MI',
    phone: '+8801813000205', lang: 'bn', emgName: 'Kamrul Sultan (husband)', emgPhone: '+8801813000206',
    meds: ['aspirin', 'clopidogrel', 'atorvastatin40', 'ramipril'],
  },
  {
    key: 'jahangir', email: 'jahangir.alam@hridpindo.demo', name: 'Jahangir Alam',
    doctor: 1, arch: 'good', age: 50, gender: 'male', height: 171, weight: 75,
    diagnosis: 'Inferior MI, complete revascularization, strong recovery', cardiac_event: 'MI',
    phone: '+8801813000207', lang: 'en', emgName: 'Salma Alam (wife)', emgPhone: '+8801813000208',
    meds: ['aspirin', 'clopidogrel', 'atorvastatin40', 'bisoprolol2'],
  },
  {
    key: 'mousumi', email: 'mousumi.das@hridpindo.demo', name: 'Mousumi Das',
    doctor: 1, arch: 'good', age: 47, gender: 'female', height: 157, weight: 58,
    diagnosis: 'Resolved myocarditis, low-risk maintenance phase', cardiac_event: 'Myocarditis',
    phone: '+8801813000209', lang: 'bn', emgName: 'Apurbo Das (husband)', emgPhone: '+8801813000210',
    meds: ['bisoprolol2', 'ramipril'],
  },
];

const MED_DEFS = {
  aspirin: { name: 'Aspirin', dosage: '75mg', frequency: 'Once daily', time_of_day: '08:00 AM', category: 'Antiplatelet', times: [[8, 0]] },
  clopidogrel: { name: 'Clopidogrel', dosage: '75mg', frequency: 'Once daily', time_of_day: '08:00 AM', category: 'Antiplatelet', times: [[8, 0]] },
  atorvastatin20: { name: 'Atorvastatin', dosage: '20mg', frequency: 'Once daily', time_of_day: '09:00 PM', category: 'Statin', times: [[21, 0]] },
  atorvastatin40: { name: 'Atorvastatin', dosage: '40mg', frequency: 'Once daily', time_of_day: '09:00 PM', category: 'Statin', times: [[21, 0]] },
  bisoprolol2: { name: 'Bisoprolol', dosage: '2.5mg', frequency: 'Once daily', time_of_day: '08:00 AM', category: 'Beta Blocker', times: [[8, 0]] },
  bisoprolol5: { name: 'Bisoprolol', dosage: '5mg', frequency: 'Once daily', time_of_day: '08:00 AM', category: 'Beta Blocker', times: [[8, 0]] },
  ramipril: { name: 'Ramipril', dosage: '2.5mg', frequency: 'Once daily', time_of_day: '08:00 AM', category: 'ACE Inhibitor', times: [[8, 0]] },
  furosemide: { name: 'Furosemide', dosage: '40mg', frequency: 'Once daily', time_of_day: '08:00 AM', category: 'Diuretic', times: [[8, 0]] },
  spironolactone: { name: 'Spironolactone', dosage: '25mg', frequency: 'Once daily', time_of_day: '08:00 AM', category: 'Aldosterone Antagonist', times: [[8, 0]] },
  metformin: { name: 'Metformin', dosage: '500mg', frequency: 'Twice daily', time_of_day: '08:00 AM / 08:00 PM', category: 'Antidiabetic', times: [[8, 0], [20, 0]] },
};

// ══════════════════════ per-patient data builders ══════════════════════

// Two vitals per day (morning ~08:00, evening ~19:30). Day 0 uses now-5h /
// now-45m so readings are never in the future regardless of run time.
export function buildVitals(p, rnd) {
  const a = ARCH[p.arch];
  const vit = { ...a.vit, ...(p.vitOverride || {}) };
  const rows = [];
  for (let day = DAYS - 1; day >= 0; day--) {
    const times = day === 0
      ? [new Date(Date.now() - 5 * 3600000).toISOString(), new Date(Date.now() - 45 * 60000).toISOString()]
      : [atDhaka(day, 8, Math.floor(rnd() * 45)), atDhaka(day, 19, 30 + Math.floor(rnd() * 25))];
    times.forEach((ts, slot) => {
      const eveBump = slot === 1 ? 1 : 0;
      const row = {
        patient_id: p.id,
        heart_rate: Math.round(trendValue(vit.hr[0], vit.hr[1], day, DAYS, 3, rnd) + eveBump * 3),
        systolic_bp: Math.round(trendValue(vit.sys[0], vit.sys[1], day, DAYS, 5, rnd) + eveBump * 5),
        diastolic_bp: Math.round(trendValue(vit.dia[0], vit.dia[1], day, DAYS, 3, rnd) + eveBump * 3),
        respiratory_rate: Math.round(trendValue(vit.rr[0], vit.rr[1], day, DAYS, 1, rnd)),
        o2_saturation: round1(Math.min(99, trendValue(vit.spo2[0], vit.spo2[1], day, DAYS, 0.6, rnd))),
        hrv: round1(trendValue(p.arch === 'good' ? 38 : 26, p.arch === 'good' ? 46 : (p.arch === 'critical' ? 20 : 30), day, DAYS, 3, rnd)),
        weight: round1(p.weight + (vit.wDelta * (DAYS - 1 - day)) / (DAYS - 1)),
        blood_glucose: p.glucose ? Math.round(trendValue(p.glucose[0], p.glucose[1], day, DAYS, 9, rnd)) : null,
        temperature: round1(trendValue(vit.temp[0], vit.temp[1], day, DAYS, 0.2, rnd)),
        device_source: 'manual',
        recorded_at: ts,
      };
      rows.push(row);
    });
  }
  // Story beats (kept consistent with the alert engine's floors).
  const s = p.story || {};
  if (s.feverDay != null) {
    const r = rows.find(x => dhakaDateOf(x.recorded_at) === dhakaDateOf(atDhaka(s.feverDay, 20)) && new Date(x.recorded_at).getUTCHours() >= 12);
    if (r) r.temperature = 38.1;
  }
  if (s.bpSpikeDay1Evening) {
    const r = [...rows].reverse().find(x => dhakaDateOf(x.recorded_at) === dhakaDateOf(atDhaka(1, 20)));
    if (r) { r.systolic_bp = 222; r.diastolic_bp = 112; }  // crosses the 220 emergency floor
  }
  if (s.spo2Day0 != null) {
    rows[rows.length - 1].o2_saturation = s.spo2Day0;      // latest reading, crosses the 85 floor
    rows[rows.length - 1].respiratory_rate = 25;
  }
  return rows;
}

export function buildSessions(p, rnd, exerciseIds) {
  const a = ARCH[p.arch].sessions;
  const rows = [];
  for (let day = DAYS - 1; day >= 1; day--) {
    const perWeek = trendValue(a.perWeek[0], a.perWeek[1], day, DAYS, 0, rnd);
    if (rnd() > perWeek / 7) continue;
    const dur = Math.max(6, Math.round(trendValue(a.min[0], a.min[1], day, DAYS, 3, rnd)));
    const pace = trendValue(a.pace[0], a.pace[1], day, DAYS, 4, rnd);
    const dist = Math.round(dur * pace);
    const hrAvg = Math.round(trendValue(a.hrAvg[0], a.hrAvg[1], day, DAYS, 4, rnd));
    rows.push({
      patient_id: p.id,
      exercise_id: exerciseIds['Walking'] ?? null,
      duration_min: dur,
      distance_meters: dist,
      steps: Math.round(dist * 1.35),
      heart_rate_avg: hrAvg,
      heart_rate_max: hrAvg + 12 + Math.round(rnd() * 10),
      notes: null,
      device_source: 'manual',
      symptom_chest_pain: false, symptom_dizziness: false,
      symptom_palpitations: false, symptom_shortness_of_breath: false,
      recorded_at: atDhaka(day, rnd() > 0.5 ? 7 : 17, 10 + Math.floor(rnd() * 40)),
      _day: day,
    });
  }
  const s = p.story || {};
  const onDay = (d) => rows.find(r => r._day === d) || rows.reduce((best, r) => (Math.abs(r._day - d) < Math.abs((best?._day ?? 99) - d) ? r : best), null);
  if (s.chestPainSessionDay != null) {
    const r = onDay(s.chestPainSessionDay);
    if (r) { r.symptom_chest_pain = true; r.notes = 'Stopped early — tightness in chest'; r.duration_min = Math.min(r.duration_min, 8); }
  }
  if (s.dizzySessionDay != null) {
    const r = onDay(s.dizzySessionDay);
    if (r) { r.symptom_dizziness = true; r.notes = 'Felt light-headed after walking'; }
  }
  if (s.sobSessionsFromDay != null) {
    rows.filter(r => r._day <= s.sobSessionsFromDay).forEach(r => { r.symptom_shortness_of_breath = true; });
  }
  rows.forEach(r => delete r._day);
  return rows;
}

export function buildMedLogs(p, rnd, meds) {
  const [aStart, aEnd] = ARCH[p.arch].adherence;
  const rows = [];
  for (const med of meds) {
    const def = Object.values(MED_DEFS).find(d => d.name === med.name && d.dosage === med.dosage) ||
      { times: [[8, 0]] };
    const forced = (p.forceMissed || {})[med.name] || [];
    for (let day = DAYS - 1; day >= 0; day--) {
      for (const [h, m] of def.times) {
        const ts = atDhaka(day, h, m + Math.floor(rnd() * 40) - 20);
        if (new Date(ts).getTime() > Date.now()) continue; // today's later doses not due yet
        const adh = trendValue(aStart, aEnd, day, DAYS, 0.04, rnd);
        let status = rnd() < adh ? 'taken' : (rnd() < 0.75 ? 'missed' : 'skipped');
        if (forced.includes(day)) status = 'missed';
        rows.push({ medication_id: med.id, patient_id: p.id, status, taken_at: ts });
      }
    }
  }
  return rows;
}

export function buildSymptoms(p, rnd) {
  const rows = [];
  const push = (day, fields) => rows.push({
    patient_id: p.id,
    fatigue_level: 3, chest_pain: false, chest_pain_type: null, dizziness: false,
    shortness_of_breath: false, palpitations: false, nausea: false, swelling: 'none',
    severity: 'low', additional_notes: null,
    recorded_at: atDhaka(day, 20, Math.floor(rnd() * 50)),
    ...fields,
  });
  if (p.arch === 'critical') {
    const heavy = p.story?.swellingHeavy;
    push(11, { fatigue_level: 5, severity: 'low' });
    push(8, { fatigue_level: 6, severity: 'medium', swelling: 'mild' });
    push(6, { fatigue_level: 6, shortness_of_breath: true, severity: 'medium', swelling: 'mild' });
    push(4, { fatigue_level: 7, shortness_of_breath: true, palpitations: true, severity: 'medium', swelling: 'moderate' });
    push(3, {
      fatigue_level: 8, chest_pain: true, chest_pain_type: 'typical', shortness_of_breath: true,
      severity: 'high', swelling: 'moderate', additional_notes: 'Chest tightness during the walk, eased with rest',
    });
    push(1, {
      fatigue_level: 8, shortness_of_breath: true, nausea: !!heavy, severity: 'high',
      swelling: heavy ? 'severe' : 'moderate',
      additional_notes: heavy ? 'Ankles visibly swollen, slept propped up' : 'Breathless climbing stairs',
    });
  } else if (p.arch === 'moderate') {
    push(9, { fatigue_level: 4 });
    push(3, { fatigue_level: 5, dizziness: p.story?.dizzySessionDay != null, severity: 'medium' });
  } else {
    push(10, { fatigue_level: 2 });
  }
  return rows;
}

export function buildLabs(p, rnd) {
  const L = ARCH[p.arch].labs;
  const j = (v, pct = 0.04) => round1(v * (1 + (rnd() * 2 - 1) * pct));
  const rows = [{
    patient_id: p.id,
    blood_glucose: p.glucose ? Math.round(p.glucose[0]) : j(L.glu),
    total_cholesterol: j(L.chol), ldl: j(L.ldl), hdl: j(L.hdl), triglycerides: j(L.trig),
    creatinine: j(L.creat), hemoglobin: j(L.hgb),
    notes: 'Baseline panel at rehab enrollment', tested_at: atDhaka(12, 10),
  }];
  if (p.arch === 'critical') {
    rows.push({
      patient_id: p.id,
      blood_glucose: j(L.glu * 1.05), total_cholesterol: j(L.chol * 0.98), ldl: j(L.ldl * 0.97),
      hdl: j(L.hdl), triglycerides: j(L.trig), creatinine: round1(L.creat + 0.28), hemoglobin: j(L.hgb * 0.97),
      notes: 'Repeat panel — creatinine rising, review diuretic/ACEi balance', tested_at: atDhaka(2, 9, 30),
    });
  }
  return rows;
}

// ══════════════════════ main ══════════════════════

function loadEnv() {
  const env = { ...process.env };
  try {
    const raw = readFileSync(path.join(process.cwd(), '.env'), 'utf8');
    for (const line of raw.split(/\r?\n/)) {
      const m = /^([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$/.exec(line.trim());
      if (m && env[m[1]] === undefined) env[m[1]] = m[2].replace(/^["']|["']$/g, '');
    }
  } catch { /* no .env — rely on process env */ }
  return env;
}

async function chunkInsert(admin, table, rows, chunk = 400) {
  for (let i = 0; i < rows.length; i += chunk) {
    const { error } = await admin.from(table).insert(rows.slice(i, i + chunk));
    if (error) throw new Error(`insert ${table}: ${error.message}`);
  }
}

async function ensureCatalog(admin, table, nameCol, rows) {
  const ids = {};
  for (const row of rows) {
    const { data: existing } = await admin.from(table).select('id').eq(nameCol, row[nameCol]).limit(1).maybeSingle();
    if (existing) { ids[row[nameCol]] = existing.id; continue; }
    const { data, error } = await admin.from(table).insert(row).select('id').single();
    if (error) throw new Error(`insert ${table}: ${error.message}`);
    ids[row[nameCol]] = data.id;
  }
  return ids;
}

async function deleteExisting(admin, emails) {
  // Patients first (their rows cascade, incl. alerts that reference the
  // doctor via a NO ACTION FK), doctors after.
  const ordered = [...emails].sort((a, b) => Number(a.startsWith('dr.')) - Number(b.startsWith('dr.')));
  for (const email of ordered) {
    const { data: u } = await admin.from('users').select('id, auth_id, role').eq('email', email).maybeSingle();
    if (!u) continue;
    if (u.role === 'patient') {
      const { data: files } = await admin.storage.from('medical-reports').list(String(u.id), { limit: 100 });
      if (files?.length) {
        await admin.storage.from('medical-reports').remove(files.map(f => `${u.id}/${f.name}`));
      }
    }
    const { error } = await admin.from('users').delete().eq('id', u.id);
    if (error) throw new Error(`delete user ${email}: ${error.message}`);
    if (u.auth_id) await admin.auth.admin.deleteUser(u.auth_id).catch(() => { });
    console.log(`  cleaned up existing ${email}`);
  }
}

async function createAccount(admin, { email, name, role }) {
  const { data, error } = await admin.auth.admin.createUser({
    email, password: PASSWORD, email_confirm: true,
    user_metadata: { full_name: name, role },
  });
  if (error) throw new Error(`createUser ${email}: ${error.message}`);
  // handle_new_user() trigger created the public rows; fetch the app user id.
  const { data: u, error: e2 } = await admin.from('users').select('id').eq('auth_id', data.user.id).single();
  if (e2) throw new Error(`users row missing for ${email}: ${e2.message} — is the handle_new_user trigger installed?`);
  return u.id;
}

export async function main() {
  const env = loadEnv();
  const url = env.SUPABASE_URL || env.VITE_SUPABASE_URL;
  const key = env.SUPABASE_SECRET_KEY || env.SUPABASE_SERVICE_ROLE_KEY || env.SERVICE_ROLE_KEY;
  if (!url || !key) {
    console.error(
      'Missing configuration. Add to .env (repo root):\n' +
      '  VITE_SUPABASE_URL=... (already present)\n' +
      '  SUPABASE_SECRET_KEY=sb_secret_...   ← Dashboard → Settings → API keys → Secret keys\n' +
      'The secret key must NEVER be committed or shipped to a client.');
    process.exit(1);
  }
  const admin = createClient(url, key, { auth: { persistSession: false } });
  const rnd = mulberry32(42);
  const seedStart = new Date().toISOString();

  console.log('── HridPindo demo seed ──');
  console.log('1/7 Removing any previous seed accounts…');
  await deleteExisting(admin, [...DOCTORS.map(d => d.email), ...PATIENTS.map(p => p.email)]);

  console.log('2/7 Creating doctor accounts…');
  for (const d of DOCTORS) {
    d.id = await createAccount(admin, { email: d.email, name: d.name, role: 'doctor' });
    await admin.from('users').update({ phone: d.phone, language: 'en' }).eq('id', d.id);
    const { error } = await admin.from('doctors').update({
      hospital_name: d.hospital, specialization: d.specialization,
      license_number: d.license, verified: true, verified_at: seedStart,
    }).eq('user_id', d.id);
    if (error) throw new Error(`doctors update: ${error.message}`);
    console.log(`  ${d.name} (id ${d.id})`);
  }

  console.log('3/7 Creating patient accounts + profiles…');
  for (const p of PATIENTS) {
    p.id = await createAccount(admin, { email: p.email, name: p.name, role: 'patient' });
    const a = ARCH[p.arch];
    await admin.from('users').update({ phone: p.phone, language: p.lang }).eq('id', p.id);
    const { error } = await admin.from('patients').update({
      age: p.age, gender: p.gender, height: p.height,
      weight: round1(p.weight + a.vit.wDelta),
      diagnosis: p.diagnosis, cardiac_event: p.cardiac_event,
      emergency_contact_name: p.emgName, emergency_contact_phone: p.emgPhone,
      current_risk: a.risk, assigned_doctor_id: DOCTORS[p.doctor].id,
      enrollment_status: 'eligible',
      enrollment_reviewed_by: DOCTORS[p.doctor].id, enrollment_reviewed_at: atDhaka(13, 12),
      resting_hr: Math.round(a.vit.hr[0]), peak_hr: 220 - p.age, peak_hr_source: 'estimated',
    }).eq('user_id', p.id);
    if (error) throw new Error(`patients update: ${error.message}`);
    console.log(`  ${p.name} (id ${p.id}) → ${DOCTORS[p.doctor].name} [${p.arch}]`);
  }

  console.log('4/7 Catalogs + risk assessments…');
  const exerciseIds = await ensureCatalog(admin, 'exercises', 'exercise_type', [
    { exercise_type: 'Walking', category: 'Aerobic', description: 'Self-paced outdoor or indoor walking', default_duration_min: 30, intensity: 'Moderate' },
    { exercise_type: 'Stationary Cycling', category: 'Aerobic', description: 'Low-impact cycling', default_duration_min: 20, intensity: 'Moderate' },
  ]);
  const testIds = await ensureCatalog(admin, 'functional_tests', 'test_type', [
    { test_type: '6-Minute Walk Test', category: 'Physical Performance', description: 'Distance walked in 6 minutes', target_threshold: '>400m' },
  ]);

  const riskRows = PATIENTS.map(p => {
    const a = ARCH[p.arch];
    return {
      patient_id: p.id, assessed_by: DOCTORS[p.doctor].id, classification: a.risk,
      ejection_fraction: a.ef, functional_capacity_mets: a.mets,
      exercise_induced_ischemia: p.arch === 'critical', complex_arrhythmias: false,
      abnormal_hemodynamics: p.arch === 'critical', angina_low_workload: p.key === 'selim',
      significant_depression: false, cardiac_arrest_history: false,
      complicated_event: p.arch === 'critical', unstable_heart_failure: false, recent_sustained_vt_vf: false,
      notes: `AACVPR screening at enrollment — ${a.risk} risk`,
      enrollment_status: 'eligible', assessed_at: atDhaka(13, 11),
    };
  });
  await chunkInsert(admin, 'patient_risk_assessments', riskRows);

  console.log('5/7 Writing 14 days of logs…');
  const allAlerts = [];
  for (const p of PATIENTS) {
    const vitals = buildVitals(p, rnd);
    await chunkInsert(admin, 'vitals', vitals);

    const sessions = buildSessions(p, rnd, exerciseIds);
    await chunkInsert(admin, 'exercise_sessions', sessions);

    const medRows = p.meds.map(k => ({
      patient_id: p.id, prescribed_by: DOCTORS[p.doctor].id,
      name: MED_DEFS[k].name, dosage: MED_DEFS[k].dosage, frequency: MED_DEFS[k].frequency,
      time_of_day: MED_DEFS[k].time_of_day, category: MED_DEFS[k].category,
      start_date: dhakaDateOf(atDhaka(45, 9)), active: true,
    }));
    const { data: meds, error: medErr } = await admin.from('medications').insert(medRows).select('id,name,dosage');
    if (medErr) throw new Error(`medications: ${medErr.message}`);
    await chunkInsert(admin, 'medication_logs', buildMedLogs(p, rnd, meds));

    await chunkInsert(admin, 'symptom_reports', buildSymptoms(p, rnd));
    await chunkInsert(admin, 'lab_results', buildLabs(p, rnd));

    // Per-patient offset so two same-archetype patients never share identical
    // test values (identical numbers read as fake data).
    const walk = ARCH[p.arch].walk;
    const walkJit = ((p.id * 7) % 13) - 6;
    await chunkInsert(admin, 'functional_test_reports', [
      { patient_id: p.id, test_id: testIds['6-Minute Walk Test'], result_value: walk[0] + walkJit, result_unit: 'm', notes: 'Enrollment baseline', recorded_at: atDhaka(13, 10) },
      { patient_id: p.id, test_id: testIds['6-Minute Walk Test'], result_value: walk[1] + walkJit + (p.id % 3), result_unit: 'm', notes: null, recorded_at: atDhaka(1, 10) },
    ]);

    // Consultations: one completed, one upcoming (critical patients tomorrow).
    const upcomingDays = p.arch === 'critical' ? -1 : (p.arch === 'moderate' ? -3 : -6);
    await chunkInsert(admin, 'consultations', [
      {
        doctor_id: DOCTORS[p.doctor].id, patient_id: p.id, scheduled_at: atDhaka(8, 11),
        duration_min: 25, consultation_type: 'video', status: 'completed',
        notes: p.arch === 'critical'
          ? 'Reviewed early fatigue trend; reinforced diuretic adherence and daily weights. Follow up in one week.'
          : 'Progress on track. Continue current prescription and walking plan.',
      },
      {
        doctor_id: DOCTORS[p.doctor].id, patient_id: p.id, scheduled_at: atDhaka(upcomingDays, 10 + (p.id % 3)),
        duration_min: p.arch === 'critical' ? 30 : 20, consultation_type: 'video', status: 'scheduled', notes: null,
      },
    ]);

    // Uploaded PDF report(s) + parsed_data (feeds "show documents" + summaries).
    const L = ARCH[p.arch].labs;
    const reportDate = dhakaDateOf(atDhaka(12, 10));
    const lipidLines = [
      `Patient: ${p.name}   Age: ${p.age}   Sex: ${p.gender}`,
      `Date: ${reportDate}   Ref: HridPindo Rehab Program`,
      '',
      `Total Cholesterol : ${L.chol} mg/dL   (ref < 200)`,
      `LDL Cholesterol   : ${L.ldl} mg/dL   (ref < 100)`,
      `HDL Cholesterol   : ${L.hdl} mg/dL   (ref > 40)`,
      `Triglycerides     : ${L.trig} mg/dL   (ref < 150)`,
      `Creatinine        : ${L.creat} mg/dL  (ref 0.7 - 1.3)`,
      `Hemoglobin        : ${L.hgb} g/dL   (ref 12 - 16)`,
      '',
      'Comment: correlate clinically.',
    ];
    const pdf = makeSimplePdf('Lipid Profile & Chemistry', lipidLines);
    const storagePath = `${p.id}/${Date.now()}-lipid-profile.pdf`;
    const { error: upErr } = await admin.storage.from('medical-reports')
      .upload(storagePath, pdf, { contentType: 'application/pdf', upsert: true });
    if (upErr) throw new Error(`storage upload: ${upErr.message}`);
    const flag = (v, lo, hi) => (v < lo ? 'low' : v > hi ? 'high' : 'normal');
    await chunkInsert(admin, 'medical_records', [{
      patient_id: p.id, file_name: 'lipid-profile.pdf', file_url: storagePath, file_type: 'pdf',
      record_type: 'Lab Report', ai_parsed: true, uploaded_at: atDhaka(11, 12),
      parsed_data: {
        document_type: 'Lab Report', report_date: reportDate, patient_name: p.name,
        diagnosis: p.diagnosis, findings: 'Lipid panel with chemistry — see values',
        recommendations: 'Continue statin; recheck in 8-12 weeks',
        lab_values: [
          { name: 'Total Cholesterol', value: String(L.chol), unit: 'mg/dL', reference_range: '< 200', flag: flag(L.chol, 0, 200) },
          { name: 'LDL', value: String(L.ldl), unit: 'mg/dL', reference_range: '< 100', flag: flag(L.ldl, 0, 100) },
          { name: 'HDL', value: String(L.hdl), unit: 'mg/dL', reference_range: '> 40', flag: L.hdl < 40 ? 'low' : 'normal' },
          { name: 'Triglycerides', value: String(L.trig), unit: 'mg/dL', reference_range: '< 150', flag: flag(L.trig, 0, 150) },
          { name: 'Creatinine', value: String(L.creat), unit: 'mg/dL', reference_range: '0.7 - 1.3', flag: flag(L.creat, 0.7, 1.3) },
        ],
        medications: [],
      },
    }]);

    // Consistent, backdated alert history derived from the data itself.
    const derived = deriveAlerts(vitals, sessions, dhakaDateOf);
    for (const al of derived) {
      const ageHrs = (Date.now() - new Date(al.created_at).getTime()) / 3600000;
      allAlerts.push({
        patient_id: p.id, doctor_id: DOCTORS[p.doctor].id, severity: al.severity,
        rule_code: al.rule_code,
        alert_type: al.source_table === 'vitals' ? 'vital_spike' : 'symptom_report',
        source_table: al.source_table,
        trigger_data: al.trigger_data,
        acknowledged: ageHrs > 48,
        acknowledged_at: ageHrs > 48 ? new Date(new Date(al.created_at).getTime() + 3 * 3600000).toISOString() : null,
        created_at: al.created_at,
      });
    }
    console.log(`  ${p.name}: ${vitals.length} vitals, ${sessions.length} sessions, ${derived.length} alerts`);
  }

  console.log('6/7 Replacing trigger-noise alerts with the curated history…');
  // The vitals/session insert triggers fired during seeding (created_at = now,
  // deduped by cooldown). Remove that noise, then insert the derived history.
  const patientIds = PATIENTS.map(p => p.id);
  const { error: delErr } = await admin.from('alerts')
    .delete().in('patient_id', patientIds).gte('created_at', seedStart);
  if (delErr) throw new Error(`alerts cleanup: ${delErr.message}`);
  await chunkInsert(admin, 'alerts', allAlerts);

  console.log('7/7 Done.\n');
  console.log('══ LOGINS (password for every account: "password") ══');
  for (const d of DOCTORS) {
    console.log(`\n${d.name} — ${d.email}`);
    for (const p of PATIENTS.filter(x => x.doctor === DOCTORS.indexOf(d))) {
      console.log(`   • ${p.name} <${p.email}> [${p.arch}]`);
    }
  }
  console.log(`\nAlerts seeded: ${allAlerts.length} (recent ones unacknowledged → doctor dashboard queue)`);
}

const isDirectRun = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isDirectRun) {
  main().catch((e) => { console.error('\nSEED FAILED:', e.message); process.exit(1); });
}
