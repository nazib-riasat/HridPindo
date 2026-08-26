import { useEffect, useState, useCallback } from 'react';
import { humaneError } from '../lib/humaneError';
import { Panel, Input, Select, Button, Badge, EmptyText } from './UI';
import { supabase } from '../lib/supabase';
import { useI18n } from '../i18n';
import { exerciseAdherence, testAdherence, pct } from '../lib/adherence';
import { buildEvidence, DIRECTION } from '../lib/riskEvidence';
import { chronotropic, zoneAttainment, trend } from '../lib/exerciseInsights';
import { OUTCOME_TYPES, SOURCES, validate as validateOutcome, summarise as summariseOutcomes } from '../lib/outcomes';
import { fromRow as baselineFromRow, compareAll as compareToBaseline, summarise as summariseBaseline, MIN_SESSIONS } from '../lib/patientBaseline';

/**
 * The programme layer, doctor side (CR_GAP_ANALYSIS Tier 1 + 2).
 *
 * Everything before this treated a patient as an open-ended monitoring
 * relationship. Cardiac rehabilitation is a *course* — enrolled, worked through,
 * graduated from — and without one there is no adherence denominator, no
 * completion, and no way to answer whether the programme works.
 *
 * Four things live here, and they are together because a clinician does them in
 * one sitting at enrolment:
 *   1. the home-based eligibility checklist (which did not exist — anyone could
 *      be enrolled),
 *   2. the enrolment itself and its progress,
 *   3. risk-factor targets, which turn measurements into managed numbers,
 *   4. the contact cadence and its log — the scheduled human that every remote
 *      CR programme with outcome data has.
 *
 * Screening results are shown but not administered here: the questionnaires are
 * patient-facing and live in the app.
 *
 * **No clinical cut-point is defaulted anywhere on this screen.** Targets are
 * blank until typed, and a screening score renders as a number with no
 * interpretation unless bands have been approved.
 */

// The checklist mirrors HbcrEligibility in :shared. Kept as data so the question
// wording is identical on both sides of the enrolment conversation.
const ELIGIBILITY = [
  ['clinicallyStable', 'Clinically stable', true],
  ['emergencyServicesReachable', 'Emergency help can reach them', true],
  ['uncontrolledHypoxaemia', 'Poorly controlled hypoxaemia', false],
  ['severePulmonaryHypertension', 'Severe pulmonary hypertension', false],
  ['fallRisk', 'Fall risk', false],
  ['cognitiveBarrier', 'Cognitive barrier', false],
  ['hasSupportAtHome', 'Someone at home if they become unwell', true],
  ['reliableConnectivity', 'Reliable connectivity', true],
  ['canUseTheApp', 'Can use the app', true],
];
// Answering these YES is the concern (the rest are concerning when NO).
const CONCERN_WHEN_YES = new Set([
  'uncontrolledHypoxaemia', 'severePulmonaryHypertension', 'fallRisk', 'cognitiveBarrier',
]);
const BLOCKING = new Set([
  'clinicallyStable', 'emergencyServicesReachable',
  'uncontrolledHypoxaemia', 'severePulmonaryHypertension',
]);

const FACTORS = [
  ['systolic_bp', 'Systolic BP', 'mmHg'],
  ['diastolic_bp', 'Diastolic BP', 'mmHg'],
  ['ldl', 'LDL', 'mmol/L'],
  ['hba1c', 'HbA1c', '%'],
  ['weight', 'Weight', 'kg'],
  ['waist', 'Waist', 'cm'],
];

const DAY = 86400000;

export default function ProgrammePane({ patient, doctorId, onDone }) {
  const { t } = useI18n();
  const [enrol, setEnrol] = useState(null);
  const [answers, setAnswers] = useState({});
  const [override, setOverride] = useState('');
  const [targets, setTargets] = useState({});
  const [contacts, setContacts] = useState([]);
  const [assessments, setAssessments] = useState([]);
  const [bands, setBands] = useState([]);
  const [tobacco, setTobacco] = useState({});
  const [edu, setEdu] = useState({ done: 0, total: 0 });
  const [adh, setAdh] = useState({ exercise: null, tests: null });
  const [rhythm, setRhythm] = useState([]);
  const [evidence, setEvidence] = useState({ signals: [], warrantsReview: false });
  const [outcomes, setOutcomes] = useState([]);
  const [oForm, setOForm] = useState({ outcome_type: '', occurred_on: '', source: 'clinician', value_num: '', covers_from: '', covers_to: '', notes: '' });
  const [oErrs, setOErrs] = useState([]);
  const [baseline, setBaseline] = useState(null);
  const [baseDevs, setBaseDevs] = useState([]);
  const [psy, setPsy] = useState({ rows: [], lives_alone: null, social_support: '', financial_strain: '' });
  const [exIns, setExIns] = useState(null);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState(null);
  const [note, setNote] = useState('');

  const load = useCallback(async () => {
    const [{ data: en }, { data: tg }, { data: cc }, { data: asmt }, { data: bd }, { data: pt },
           { count: eduTotal }, { count: eduDone }] =
      await Promise.all([
        supabase.from('cr_enrollments').select('*').eq('patient_id', patient.id)
          .order('created_at', { ascending: false }).limit(1),
        supabase.from('risk_factor_targets').select('*').eq('patient_id', patient.id),
        supabase.from('care_contacts').select('*').eq('patient_id', patient.id)
          .order('occurred_at', { ascending: false }).limit(5),
        supabase.from('assessments').select('*').eq('patient_id', patient.id)
          .order('recorded_at', { ascending: false }).limit(6),
        supabase.from('instrument_bands').select('*'),
        supabase.from('patients')
          .select('tobacco_status, tobacco_smokeless, tobacco_quit_date, waist_cm')
          .eq('user_id', patient.id).maybeSingle(),
        // Education completion. Recorded by the patient app since 2026-08-03 and,
        // until now, read by nothing — which made the whole point of tracking it
        // (an auditable record of what a patient was actually taught, as opposed
        // to a chatbot transcript) impossible to act on.
        supabase.from('education_modules').select('id', { count: 'exact', head: true }).eq('active', true),
        supabase.from('education_progress').select('id', { count: 'exact', head: true }).eq('patient_id', patient.id),
      ]);
    const e = en?.[0] || null;
    setEnrol(e);
    setAnswers(e?.eligibility || {});
    setTargets(Object.fromEntries((tg || []).map(r => [r.factor, r])));
    setContacts(cc || []);
    setAssessments(asmt || []);
    setBands(bd || []);
    setTobacco(pt || {});
    setEdu({ done: eduDone ?? 0, total: eduTotal ?? 0 });

    // ── rhythm screening + risk evidence (2026-08-07) ──
    // `hr_features` has NO patient_id column — it is scoped only through
    // `session_id` (defect C60). An unfiltered select was therefore returning
    // whichever 50 rows came first by id ACROSS EVERY PATIENT, and feeding them
    // into THIS patient's SDNN signal, baseline and warrantsReview. Ordering
    // ascending compounded it: the pane froze on the oldest 50 rows ever
    // written the moment the table passed 50. Scope by this patient's own
    // sessions, newest first, then restore chronological order for the builder.
    const { data: hsIds } = await supabase.from('hr_sessions')
      .select('id').eq('patient_id', patient.id);
    const sessionIds = (hsIds || []).map((s) => s.id);
    const [{ data: rf }, { data: featDesc }] = await Promise.all([
      supabase.from('rhythm_findings').select('*').eq('patient_id', patient.id)
        .order('created_at', { ascending: false }).limit(10),
      sessionIds.length
        ? supabase.from('hr_features').select('sdnn, rmssd, mean_hr, session_id')
            .in('session_id', sessionIds).order('id', { ascending: false }).limit(50)
        : Promise.resolve({ data: [] }),
    ]);
    const feat = (featDesc || []).slice().reverse();
    setRhythm(rf || []);

    // Real risk evidence, oldest first, through the shared builder rather than
    // computed inline — so the doctor's screen and the phone agree, and so the
    // configured-threshold rule is applied in exactly one place.
    const [{ data: dets }, { data: vit }, { data: psyRows }, { data: pRow }] = await Promise.all([
      // Select every column the readers below actually use. This asked for two
      // and then read four more (`duration_min`, `hr_peak`, `hr_mean`,
      // `mean_activity`), so they were all `undefined` — which silently emptied
      // the baseline panel and made the chronotropic index permanently null
      // (defect C82). Same class as C54/C55, one step further along: the
      // columns exist, the query just never asked for them.
      supabase.from('detected_sessions')
        .select('hrr_bpm, started_at, duration_min, hr_mean, hr_peak, mean_activity')
        .eq('patient_id', patient.id).order('started_at', { ascending: true }),
      supabase.from('vitals').select('heart_rate, recorded_at')
        .eq('patient_id', patient.id).eq('device_source', 'ble_strap')
        .order('recorded_at', { ascending: true }),
      supabase.from('psychosocial_care').select('*').eq('patient_id', patient.id)
        .order('created_at', { ascending: false }).limit(5),
      supabase.from('patients').select('age, lives_alone, social_support, financial_strain')
        .eq('user_id', patient.id).maybeSingle(),
    ]);
    // Targets a clinician has actually set. Empty means nothing is applied.
    const thr = {};
    (tg || []).forEach(r => {
      const k = r.factor === 'systolic_bp' ? 'systolic_bp' : r.factor;
      thr[k] = { min: r.target_min, max: r.target_max };
    });
    setEvidence(buildEvidence({
      resting_hr: (vit || []).map(v => v.heart_rate),
      hrr_1min: (dets || []).map(d => d.hrr_bpm),
      sdnn: (feat || []).map(f => f.sdnn),
    }, thr));

    // ── outcomes: what actually happened (2026-08-08) ──
    const { data: outRows } = await supabase
      .from('patient_outcomes').select('*').eq('patient_id', patient.id)
      .order('occurred_on', { ascending: false });
    setOutcomes(outRows || []);

    // ── what is usual for THIS patient (2026-08-08) ──
    // Compares the most recent session against the patient's own rolling median
    // rather than against any population figure. Silent below MIN_SESSIONS: no
    // baseline and "typical" are different facts and must not look alike.
    const { data: bRow } = await supabase
      .from('patient_baselines').select('*').eq('patient_id', patient.id).maybeSingle();
    const base = baselineFromRow(bRow);
    setBaseline(base);
    // `dets` and `vit` are both ordered ASCENDING for the evidence builder, so
    // index 0 is the OLDEST row, not the newest (defect C83). The comment above
    // says "most recent session" and the code was comparing the patient's
    // first-ever bout against their rolling median, forever.
    const latest = (dets || [])[(dets || []).length - 1];
    const latestVital = (vit || [])[(vit || []).length - 1];
    setBaseDevs(latest ? compareToBaseline({
      bout_minutes: latest.duration_min,
      hr_rise_bpm: (latest.hr_peak != null && latest.hr_mean != null) ? latest.hr_peak - latest.hr_mean : null,
      hrr_1min: latest.hrr_bpm,
      activity_mean: latest.mean_activity,
      resting_hr: latestVital?.heart_rate ?? null,
    }, base) : []);

    setPsy({
      rows: psyRows || [],
      lives_alone: pRow?.lives_alone ?? null,
      social_support: pRow?.social_support ?? '',
      financial_strain: pRow?.financial_strain ?? '',
    });

    // ── exercise interpretation ──
    // Chronotropic response needs age; without it the ratio has no denominator,
    // so it is simply not shown rather than guessed at.
    const peaks = (dets || []).map(d => d.hr_peak).filter(v => v != null);
    const hrrs = (dets || []).map(d => d.hrr_bpm).filter(v => v != null);
    const restings = (vit || []).map(v => v.heart_rate).filter(v => v != null);
    setExIns({
      chrono: chronotropic(
        peaks.length ? Math.max(...peaks) : null,
        restings.length ? Math.min(...restings) : null,
        pRow?.age ?? null,
      ),
      hrrTrend: trend(hrrs, '1-minute heart-rate recovery', true),
      restingTrend: trend(restings, 'resting heart rate', false),
    });

    // ── adherence (CR_GAP_ANALYSIS Tier 1 #4) ──
    // Needs three things: what was prescribed, what was performed, and the
    // period to divide by. The period is the enrolment, which is why adherence
    // could not be computed before `cr_enrollments` existed.
    const { data: pps } = await supabase.from('patient_programs')
      .select('program_id').eq('patient_id', patient.id);
    const programIds = (pps || []).map(x => x.program_id);
    const [{ data: rx }, { data: sess }, { data: rft }, { data: rep }] = await Promise.all([
      programIds.length
        ? supabase.from('rehab_exercises')
            .select('id, frequency_per_week, target_duration_min').in('program_id', programIds)
        : Promise.resolve({ data: [] }),
      supabase.from('exercise_sessions')
        .select('recorded_at, duration_min, device_source').eq('patient_id', patient.id),
      programIds.length
        ? supabase.from('rehab_functional_tests').select('id, test_id, created_at').in('program_id', programIds)
        : Promise.resolve({ data: [] }),
      supabase.from('functional_test_reports')
        .select('test_id, recorded_at').eq('patient_id', patient.id),
    ]);
    // Strap sessions carry the in-zone evidence a hand-logged one cannot.
    // `duration_sec` is not a column on hr_sessions and never was (defect C54):
    // PostgREST answered 400, the error was discarded by destructuring only
    // `data`, and so `zoneByDay` was always empty and the intensity component of
    // adherence silently never computed. Duration comes from the timestamps.
    const { data: hs, error: hsErr } = await supabase.from('hr_sessions')
      .select('started_at, ended_at, in_zone_sec').eq('patient_id', patient.id);
    if (hsErr) throw hsErr;

    // Device-measured movement, so adherence does not rest entirely on what the
    // patient says they did. `mean_activity` comes from the accelerometer via
    // detected_sessions; `restingActivity` is this patient's own quiet level,
    // taken as the 25th percentile of their minute rollups — the same quantile
    // WearInsights uses for stillness, so "at rest" means the same thing in both.
    const { data: det } = await supabase.from('detected_sessions')
      .select('started_at, mean_activity').eq('patient_id', patient.id)
      .not('mean_activity', 'is', null);
    const { data: rollAct } = await supabase.from('hr_minute_rollups')
      .select('activity_counts, hr_sessions!inner(patient_id)')
      .eq('hr_sessions.patient_id', patient.id)
      .not('activity_counts', 'is', null)
      .limit(5000);
    let restingActivity = null;
    const acts = (rollAct || []).map(r => r.activity_counts).filter(v => v != null).sort((a, b) => a - b);
    if (acts.length >= 20) restingActivity = acts[Math.floor((acts.length - 1) * 0.25)];
    const zoneByDay = new Map();
    (hs || []).forEach(h => {
      if (h.in_zone_sec == null) return;
      zoneByDay.set(new Date(h.started_at).toDateString(), h);
    });

    const periodStart = e?.started_at ? new Date(e.started_at).getTime() : null;
    if (periodStart) {
      const actByDay = new Map();
      (det || []).forEach(d => {
        const k = new Date(d.started_at).toDateString();
        // Keep the busiest bout of the day: a session is one effort, and a quiet
        // bout earlier that day should not dilute the evidence that it happened.
        if (!actByDay.has(k) || d.mean_activity > actByDay.get(k)) {
          actByDay.set(k, d.mean_activity);
        }
      });
      const performed = (sess || []).map(x => {
        const t = new Date(x.recorded_at).getTime();
        const day = new Date(x.recorded_at).toDateString();
        const h = zoneByDay.get(day);
        return {
          startedAtMs: t,
          durationMin: x.duration_min,
          inZoneSec: h?.in_zone_sec ?? null,
          sessionSeconds: (h?.ended_at && h?.started_at)
            ? Math.round((new Date(h.ended_at) - new Date(h.started_at)) / 1000)
            : null,
          meanActivity: actByDay.get(day) ?? null,
        };
      });
      const doneByTest = new Map();
      (rep || []).forEach(r => {
        const t = new Date(r.recorded_at).getTime();
        if (!doneByTest.has(r.test_id) || t < doneByTest.get(r.test_id)) doneByTest.set(r.test_id, t);
      });
      const assignedTests = (rft || []).map(a => ({
        // `created_at` was added by MIGRATION 2026-08-12 (defect C55); the
        // previous fallback referenced an `e` that does not exist in this scope
        // and would have thrown had the query ever succeeded.
        assignedAtMs: a.created_at ? new Date(a.created_at).getTime() : null,
        completedAtMs: doneByTest.get(a.test_id) ?? null,
      }));
      setAdh({
        exercise: exerciseAdherence(rx || [], performed, periodStart, Date.now(), restingActivity),
        tests: testAdherence(assignedTests),
      });
    } else {
      setAdh({ exercise: null, tests: null });
    }
  }, [patient.id]);

  useEffect(() => { load(); }, [load]);

  // Mirrors HbcrEligibility.review — concerns are reported, never a verdict.
  // "Nothing blocking was recorded" is not "eligible": the clinician enrols, and
  // this screen only makes sure they saw what the guidance asks them to weigh.
  const concerns = ELIGIBILITY.filter(([k]) => {
    const v = answers[k];
    if (v === undefined || v === null) return false;
    return CONCERN_WHEN_YES.has(k) ? v === true : v === false;
  });
  const unanswered = ELIGIBILITY.filter(([k]) => answers[k] === undefined || answers[k] === null);
  const blocking = concerns.filter(([k]) => BLOCKING.has(k));
  const canEnrol = unanswered.length === 0 && (blocking.length === 0 || override.trim().length > 0);

  const save = async (fn) => {
    setBusy(true); setErr(null);
    try { await fn(); await load(); onDone?.(); }
    catch (e) { setErr(humaneError(e)); }
    finally { setBusy(false); }
  };

  const enrolNow = () => save(async () => {
    const { error } = await supabase.from('cr_enrollments').insert({
      patient_id: patient.id,
      status: 'active',
      started_at: new Date().toISOString(),
      enrolled_by: doctorId,
      eligibility: answers,
      eligibility_override_reason: blocking.length > 0 ? override.trim() : null,
    });
    if (error) throw error;
  });

  const setStatus = (status, extra = {}) => save(async () => {
    const { error } = await supabase.from('cr_enrollments')
      .update({ status, ...extra }).eq('id', enrol.id);
    if (error) throw error;
  });

  const saveTarget = (factor, unit, min, max) => save(async () => {
    const body = {
      patient_id: patient.id, factor, unit,
      target_min: min === '' ? null : Number(min),
      target_max: max === '' ? null : Number(max),
      set_by: doctorId, set_at: new Date().toISOString(),
    };
    const { error } = await supabase.from('risk_factor_targets')
      .upsert(body, { onConflict: 'patient_id,factor' });
    if (error) throw error;
  });

  const logContact = (method) => save(async () => {
    const { error } = await supabase.from('care_contacts').insert({
      patient_id: patient.id,
      enrollment_id: enrol?.id ?? null,
      contacted_by: doctorId,
      method,
      notes: note.trim() || null,
    });
    if (error) throw error;
    setNote('');
  });

  const savePsyField = (patch) => save(async () => {
    setPsy(p => ({ ...p, ...patch }));
    const { error } = await supabase.from('patients')
      .update({ ...patch, psychosocial_updated_at: new Date().toISOString() })
      .eq('user_id', patient.id);
    if (error) throw error;
  });

  // Re-screening in six weeks is the intervention for a mild score, and without
  // a date nobody ever does it.
  const logPsyAction = (action) => save(async () => {
    const due = new Date(); due.setDate(due.getDate() + 42);
    const { error } = await supabase.from('psychosocial_care').insert({
      patient_id: patient.id,
      action,
      rescreen_due: action === 'declined' ? null : due.toISOString().slice(0, 10),
      recorded_by: doctorId,
    });
    if (error) throw error;
  });

  const saveTobacco = (patch) => save(async () => {
    const { error } = await supabase.from('patients')
      .update({ ...patch, tobacco_status_updated_at: new Date().toISOString() })
      .eq('user_id', patient.id);
    if (error) throw error;
  });

  // ── progress ──
  const startedMs = enrol?.started_at ? new Date(enrol.started_at).getTime() : null;
  const weeksElapsed = startedMs ? Math.floor((Date.now() - startedMs) / (7 * DAY)) : 0;
  const lastContactMs = contacts[0] ? new Date(contacts[0].occurred_at).getTime() : startedMs;
  // A patient enrolled and never contacted counts from enrolment, not from
  // never — otherwise the forgotten patient is the one who never looks overdue.
  const overdueDays = (enrol && ['active', 'enrolled'].includes(enrol.status) && lastContactMs)
    ? Math.max(0, Math.floor((Date.now() - lastContactMs) / DAY) - (enrol.contact_interval_days ?? 7))
    : 0;

  const bandFor = (a) => {
    if (!a.complete) return null;
    const b = bands.find(x => x.instrument === a.instrument
      && a.total_score >= x.min_score && a.total_score <= x.max_score);
    return b?.label ?? null;
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      {err && <div style={{ color: 'var(--danger)', fontSize: 12.5 }}>{err}</div>}

      {/* ── Enrolment + progress ── */}
      <Panel title={t('programme.title')}>
        {!enrol || ['completed', 'withdrawn'].includes(enrol.status) ? (
          <>
            <div style={{ fontSize: 12.5, color: 'var(--text-secondary)', marginBottom: 10 }}>
              {t('programme.eligibilityIntro')}
            </div>
            <div style={{ display: 'flex', flexDirection: 'column', gap: 7 }}>
              {ELIGIBILITY.map(([k, label]) => (
                <div key={k} style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 12.5 }}>
                  <span style={{ flex: 1 }}>{label}</span>
                  {['yes', 'no'].map(v => (
                    <button
                      key={v}
                      onClick={() => setAnswers(a => ({ ...a, [k]: v === 'yes' }))}
                      style={{
                        padding: '4px 11px', borderRadius: 9, cursor: 'pointer', fontWeight: 700, fontSize: 12,
                        border: '1px solid var(--border)',
                        background: answers[k] === (v === 'yes') ? 'var(--accent)' : 'var(--surface-alt)',
                        color: answers[k] === (v === 'yes') ? 'var(--on-accent)' : 'var(--text-secondary)',
                      }}
                    >{v === 'yes' ? t('common.yes') : t('common.no')}</button>
                  ))}
                </div>
              ))}
            </div>

            {concerns.length > 0 && (
              <div style={{ marginTop: 12, display: 'flex', flexDirection: 'column', gap: 5 }}>
                {concerns.map(([k, label]) => (
                  <div key={k} style={{ fontSize: 12, display: 'flex', gap: 7, alignItems: 'center' }}>
                    <Badge tone={BLOCKING.has(k) ? 'alert' : 'warn'}>
                      {BLOCKING.has(k) ? t('programme.blocking') : t('programme.concern')}
                    </Badge>
                    <span>{label}</span>
                  </div>
                ))}
              </div>
            )}

            {blocking.length > 0 && (
              <div style={{ marginTop: 11 }}>
                {/* An override is allowed — the clinician decides, not this screen —
                    but it cannot be silent. The reason is the audit trail. */}
                <Input
                  label={t('programme.overrideLabel')}
                  value={override}
                  onChange={e => setOverride(e.target.value)}
                  placeholder={t('programme.overridePlaceholder')}
                />
              </div>
            )}

            <div style={{ marginTop: 12, display: 'flex', gap: 9, alignItems: 'center' }}>
              <Button size="sm" disabled={!canEnrol || busy} onClick={enrolNow}>
                {t('programme.enrol')}
              </Button>
              {unanswered.length > 0 && (
                <span style={{ fontSize: 12, color: 'var(--text-muted)' }}>
                  {t('programme.unanswered', { n: unanswered.length })}
                </span>
              )}
            </div>
          </>
        ) : (
          <>
            <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
              <Badge tone={enrol.status === 'active' ? 'good' : 'warn'}>{enrol.status}</Badge>
              <span style={{ fontSize: 12.5 }}>
                {t('programme.weekOf', { n: weeksElapsed, total: enrol.target_weeks })}
              </span>
              {overdueDays > 0 && (
                <Badge tone="alert">{t('programme.contactOverdue', { n: overdueDays })}</Badge>
              )}
            </div>
            {enrol.eligibility_override_reason && (
              <div style={{ fontSize: 11.5, color: 'var(--text-muted)', marginTop: 7 }}>
                {t('programme.enrolledOverride')}: {enrol.eligibility_override_reason}
              </div>
            )}
            <div style={{ display: 'flex', gap: 8, marginTop: 11 }}>
              <Button size="sm" variant="outline" disabled={busy}
                onClick={() => setStatus('completed', { completed_at: new Date().toISOString() })}>
                {t('programme.complete')}
              </Button>
              <Button size="sm" variant="ghost" disabled={busy}
                onClick={() => setStatus('withdrawn', { withdrawn_at: new Date().toISOString() })}>
                {t('programme.withdraw')}
              </Button>
            </div>
          </>
        )}
      </Panel>

      {/* ── Tobacco (Tier 1 item 2) ── */}
      <Panel title={t('programme.tobacco')}>
        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 9 }}>
          {t('programme.tobaccoHint')}
        </div>
        <Select
          label={t('programme.tobaccoStatus')}
          value={tobacco.tobacco_status || ''}
          onChange={e => { setTobacco(x => ({ ...x, tobacco_status: e.target.value })); saveTobacco({ tobacco_status: e.target.value }); }}
          options={[
            { value: '', label: '—' },
            { value: 'never', label: t('programme.tobaccoNever') },
            { value: 'former', label: t('programme.tobaccoFormer') },
            { value: 'current', label: t('programme.tobaccoCurrent') },
            { value: 'unknown', label: t('programme.tobaccoUnknown') },
          ]}
        />
        <label style={{ display: 'flex', alignItems: 'center', gap: 8, marginTop: 9, fontSize: 12.5, cursor: 'pointer' }}>
          <input
            type="checkbox"
            checked={!!tobacco.tobacco_smokeless}
            onChange={e => { setTobacco(x => ({ ...x, tobacco_smokeless: e.target.checked })); saveTobacco({ tobacco_smokeless: e.target.checked }); }}
          />
          {t('programme.tobaccoSmokeless')}
        </label>
      </Panel>

      {/* ── Risk-factor targets (Tier 2 item 8) ── */}
      <Panel title={t('programme.targets')}>
        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 9 }}>
          {t('programme.targetsHint')}
        </div>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          {FACTORS.map(([key, label, unit]) => {
            const cur = targets[key] || {};
            return (
              <div key={key} style={{ display: 'flex', gap: 7, alignItems: 'flex-end' }}>
                <span style={{ flex: 1, fontSize: 12.5 }}>{label} <span style={{ color: 'var(--text-muted)' }}>({unit})</span></span>
                <input
                  defaultValue={cur.target_min ?? ''} placeholder="min" id={`min-${key}`}
                  style={{ width: 62, padding: '6px 8px', borderRadius: 8, border: '1px solid var(--border)', background: 'var(--surface)', color: 'var(--text-primary)', fontSize: 12.5 }}
                />
                <input
                  defaultValue={cur.target_max ?? ''} placeholder="max" id={`max-${key}`}
                  style={{ width: 62, padding: '6px 8px', borderRadius: 8, border: '1px solid var(--border)', background: 'var(--surface)', color: 'var(--text-primary)', fontSize: 12.5 }}
                />
                <Button size="sm" variant="outline" disabled={busy} onClick={() => saveTarget(
                  key, unit,
                  document.getElementById(`min-${key}`).value,
                  document.getElementById(`max-${key}`).value,
                )}>{t('common.save')}</Button>
              </div>
            );
          })}
        </div>
      </Panel>

      {/* ── Screening results (Tier 1 item 3) ── */}
      <Panel title={t('programme.screening')}>
        {assessments.length === 0 ? <EmptyText text={t('programme.noScreening')} /> : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            {assessments.map(a => (
              <div key={a.id} style={{ fontSize: 12.5, borderBottom: '1px solid var(--border)', paddingBottom: 7 }}>
                <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8, alignItems: 'center' }}>
                  <span>
                    <strong>{a.instrument}</strong>{' '}
                    <span style={{ color: 'var(--text-muted)' }}>
                      {new Date(a.recorded_at).toLocaleDateString()}
                    </span>
                  </span>
                  <span>
                    {a.total_score} / {a.max_score}
                    {/* A band appears ONLY if a clinician approved one. With none
                        configured the score stands alone, uninterpreted. */}
                    {bandFor(a) && <> · <Badge tone="warn">{bandFor(a)}</Badge></>}
                  </span>
                </div>
                {!a.complete && (
                  <div style={{ color: 'var(--text-muted)', fontSize: 11.5, marginTop: 3 }}>
                    {t('programme.incomplete')}
                  </div>
                )}
                {/* The one thing on this screen that must never be buried. */}
                {a.safety_flag && (
                  <div style={{ marginTop: 5 }}>
                    <Badge tone="alert">{t('programme.safetyFlag')}</Badge>
                  </div>
                )}
              </div>
            ))}
          </div>
        )}
        {bands.length === 0 && assessments.length > 0 && (
          <div style={{ fontSize: 11.5, color: 'var(--text-muted)', marginTop: 9 }}>
            {t('programme.noBands')}
          </div>
        )}
      </Panel>

      {/* ── Rhythm screening (2026-08-07) ── */}
      {/* Screening predictions from interval statistics. Every row shows the
          rule that produced it and the caveat that bounds it, because the schema
          makes both NOT NULL precisely so neither can be dropped in rendering. */}
      {rhythm.length > 0 && (
        <Panel title={t('programme.rhythm')}>
          <div style={{ fontSize: 12, color: 'var(--danger)', marginBottom: 10, fontWeight: 600 }}>
            {t('programme.rhythmWarning')}
          </div>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 11 }}>
            {rhythm.map(f => (
              <div key={f.id} style={{ fontSize: 12.5, borderBottom: '1px solid var(--border)', paddingBottom: 9 }}>
                <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8, flexWrap: 'wrap' }}>
                  <strong>{f.pattern}</strong>
                  <span style={{ color: 'var(--text-muted)' }}>
                    {new Date(f.created_at).toLocaleDateString()}
                  </span>
                </div>
                {f.suggests && (
                  <div style={{ marginTop: 5 }}>
                    <Badge tone="warn">{t('programme.rhythmSuggests')}: {f.suggests}</Badge>
                  </div>
                )}
                <div style={{ color: 'var(--text-secondary)', marginTop: 5, fontSize: 11.5 }}>{f.rule}</div>
                <div style={{ color: 'var(--text-muted)', marginTop: 3, fontSize: 11 }}>{f.caveat}</div>
              </div>
            ))}
          </div>
        </Panel>
      )}

      {/* ── Outcomes: what actually happened (2026-08-08) ── */}
      {/* The only place this product records a RESULT rather than a process. It
          is also the only source of labels any future model could learn from,
          and outcomes cannot be reconstructed after the fact — so the cost of
          not recording one is permanent. Follow-up contact is itself an outcome:
          without it, "no readmission" and "nobody asked" look identical. */}
      <Panel title={t('programme.outcomes')}>
        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 10 }}>
          {t('programme.outcomesHint')}
        </div>

        <div style={{ fontSize: 12.5, marginBottom: 12, color: 'var(--text)' }}>
          {summariseOutcomes(outcomes, enrol?.started_at)}
        </div>

        {outcomes.filter(o => !o.superseded).slice(0, 8).map(o => {
          const meta = OUTCOME_TYPES.find(x => x.key === o.outcome_type);
          return (
            <div key={o.id} style={{ display: 'flex', justifyContent: 'space-between', gap: 10, fontSize: 12.5, padding: '5px 0', borderBottom: '1px solid var(--border-subtle, var(--border))' }}>
              <span>{meta?.label || o.outcome_type}{o.value_num != null && <strong> · {o.value_num} {o.value_unit || ''}</strong>}</span>
              <span style={{ color: 'var(--text-muted)', whiteSpace: 'nowrap' }}>
                {o.occurred_on}{o.source !== 'clinician' && ` · ${o.source.replace('_', ' ')}`}
              </span>
            </div>
          );
        })}

        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, marginTop: 12 }}>
          <select value={oForm.outcome_type} onChange={e => setOForm({ ...oForm, outcome_type: e.target.value })}
                  style={{ flex: '1 1 200px', padding: 7, borderRadius: 6, border: '1px solid var(--border)', background: 'var(--surface)', color: 'var(--text)' }}>
            <option value="">{t('programme.outcomeWhat')}</option>
            {OUTCOME_TYPES.map(x => <option key={x.key} value={x.key}>{x.label}</option>)}
          </select>
          <input type="date" value={oForm.occurred_on} onChange={e => setOForm({ ...oForm, occurred_on: e.target.value })}
                 style={{ padding: 7, borderRadius: 6, border: '1px solid var(--border)', background: 'var(--surface)', color: 'var(--text)' }} />
          {OUTCOME_TYPES.find(x => x.key === oForm.outcome_type)?.needsWindow && (
            <>
              <input type="date" value={oForm.covers_from} onChange={e => setOForm({ ...oForm, covers_from: e.target.value })} title={t('programme.outcomeCovers')}
                     style={{ padding: 7, borderRadius: 6, border: '1px solid var(--border)', background: 'var(--surface)', color: 'var(--text)' }} />
              <input type="date" value={oForm.covers_to} onChange={e => setOForm({ ...oForm, covers_to: e.target.value })}
                     style={{ padding: 7, borderRadius: 6, border: '1px solid var(--border)', background: 'var(--surface)', color: 'var(--text)' }} />
            </>
          )}
          {OUTCOME_TYPES.find(x => x.key === oForm.outcome_type)?.numeric && (
            <input type="number" placeholder="metres" value={oForm.value_num} onChange={e => setOForm({ ...oForm, value_num: e.target.value })}
                   style={{ width: 100, padding: 7, borderRadius: 6, border: '1px solid var(--border)', background: 'var(--surface)', color: 'var(--text)' }} />
          )}
          <select value={oForm.source} onChange={e => setOForm({ ...oForm, source: e.target.value })}
                  style={{ padding: 7, borderRadius: 6, border: '1px solid var(--border)', background: 'var(--surface)', color: 'var(--text)' }}>
            {SOURCES.map(x => <option key={x} value={x}>{x.replace('_', ' ')}</option>)}
          </select>
          <Button onClick={async () => {
            const errs = validateOutcome(oForm);
            setOErrs(errs);
            if (errs.length) return;
            await save(async () => {
              const { error } = await supabase.from('patient_outcomes').insert({
                patient_id: patient.id,
                outcome_type: oForm.outcome_type,
                occurred_on: oForm.occurred_on,
                source: oForm.source,
                value_num: oForm.value_num === '' ? null : Number(oForm.value_num),
                value_unit: OUTCOME_TYPES.find(x => x.key === oForm.outcome_type)?.unit ?? null,
                covers_from: oForm.covers_from || null,
                covers_to: oForm.covers_to || null,
                notes: oForm.notes || null,
                recorded_by: doctorId,
              });
              if (error) throw error;
              setOForm({ outcome_type: '', occurred_on: '', source: 'clinician', value_num: '', covers_from: '', covers_to: '', notes: '' });
              // save() reloads on success — do not call load() again here.
            });
          }}>{t('programme.outcomeRecord')}</Button>
        </div>
        {oErrs.length > 0 && (
          <div style={{ fontSize: 12, color: 'var(--danger)', marginTop: 8 }}>{oErrs.join(' ')}</div>
        )}
      </Panel>

      {/* ── What is usual for THIS patient (2026-08-08) ── */}
      {/* The one comparison the rest of the product could not make: this session
          against this person's own history, not against anybody's normal. It
          states departures only, in the patient's own units, and never calls a
          value high, low or abnormal — that judgement stays the doctor's. */}
      {baseline && (
        <Panel title={t('programme.baseline')}>
          <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 10 }}>
            {t('programme.baselineHint')}
          </div>
          {baseDevs.length === 0 ? (
            <div style={{ fontSize: 12.5, color: 'var(--text-muted)' }}>
              {t('programme.baselineNone').replace('{n}', MIN_SESSIONS)}
            </div>
          ) : (
            <>
              {baseDevs.map(d => (
                <div key={d.key} style={{ marginBottom: 10 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', gap: 10, fontSize: 12.5 }}>
                    <span>{d.label}</span>
                    <span>
                      <strong>{Math.round(d.current)}</strong> {d.unit}
                      <span style={{ color: 'var(--text-muted)' }}>
                        {' '}· {t('programme.baselineUsual')} {Math.round(d.usual)} {d.unit}
                      </span>
                      {d.unusual && (
                        <span style={{ color: 'var(--warn, var(--danger))', marginLeft: 6 }}>
                          {d.departure === 'above_usual' ? '▲' : '▼'} {t('programme.baselineUnusual')}
                        </span>
                      )}
                    </span>
                  </div>
                  <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>{d.rule}</div>
                </div>
              ))}
              <div style={{ fontSize: 11.5, color: 'var(--text-muted)', marginTop: 8 }}>
                {summariseBaseline(baseDevs)}
              </div>
            </>
          )}
        </Panel>
      )}

      {/* ── Risk evidence + exercise interpretation (2026-08-07) ── */}
      {/* What the strap has measured since the assessment was made. Answers
          "has anything moved?", which a one-time classification cannot. States
          no risk level: that remains the doctor's. Published boundaries are
          named for recognition and applied only where a target is configured. */}
      {(evidence.signals.length > 0 || exIns?.chrono) && (
        <Panel title={t('programme.evidence')}>
          <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 10 }}>
            {t('programme.evidenceHint')}
          </div>

          {evidence.signals.map(sig => (
            <div key={sig.key} style={{ marginBottom: 10 }}>
              <div style={{ display: 'flex', justifyContent: 'space-between', gap: 10, fontSize: 12.5 }}>
                <span>{sig.label}</span>
                <span>
                  {sig.baseline != null && (
                    <span style={{ color: 'var(--text-muted)' }}>{Math.round(sig.baseline)} → </span>
                  )}
                  <strong>{Math.round(sig.current)}</strong> {sig.unit}
                  {sig.direction === DIRECTION.WORSENING && (
                    <span style={{ color: 'var(--danger)', marginLeft: 6 }}>▼ {t('programme.evWorse')}</span>
                  )}
                  {sig.direction === DIRECTION.IMPROVING && (
                    <span style={{ color: 'var(--success, var(--accent))', marginLeft: 6 }}>▲ {t('programme.evBetter')}</span>
                  )}
                  <span style={{ color: 'var(--text-muted)' }}> · n={sig.samples}</span>
                </span>
              </div>
              {sig.crossesConfiguredThreshold && (
                <div style={{ marginTop: 3 }}><Badge tone="alert">{t('programme.evCrosses')}</Badge></div>
              )}
              <div style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 2 }}>{sig.literature}</div>
            </div>
          ))}

          {exIns?.chrono && (
            <div style={{ marginTop: 12, paddingTop: 10, borderTop: '1px solid var(--border)' }}>
              <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 12.5 }}>
                <span>{t('programme.chronotropic')}</span>
                <strong>{exIns.chrono.index.toFixed(2)}</strong>
              </div>
              <div style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 2 }}>{exIns.chrono.rule}</div>
            </div>
          )}
          {exIns?.hrrTrend && (
            <div style={{ fontSize: 12, marginTop: 8, color: 'var(--text-secondary)' }}>
              {t('programme.hrrTrend')}: {Math.round(exIns.hrrTrend.first)} → {Math.round(exIns.hrrTrend.last)} bpm
              <span style={{ color: 'var(--text-muted)' }}> · {exIns.hrrTrend.rule}</span>
            </div>
          )}
        </Panel>
      )}

      {/* ── Adherence (CR_GAP_ANALYSIS Tier 1 #4) ── */}
      {/* Three numbers, never averaged into one. A patient who attends every
          session at half intensity and one who attends half the sessions
          properly would score identically as a single percentage, and they need
          opposite interventions. Nothing here labels the patient: the fractions
          and the counts behind them are shown, and the meaning is the
          clinician's to supply. */}
      {(adh.exercise || adh.tests) && (
        <Panel title={t('programme.adherence')}>
          {adh.exercise && (
            <>
              <div style={{ display: 'flex', gap: 18, flexWrap: 'wrap' }}>
                <AdhStat
                  label={t('programme.adhCompletion')}
                  value={pct(adh.exercise.completion)}
                  sub={`${adh.exercise.sessionsPerformed}/${adh.exercise.sessionsPrescribed} ${t('programme.adhSessions')}`}
                />
                <AdhStat
                  label={t('programme.adhDose')}
                  value={pct(adh.exercise.dose)}
                  sub={adh.exercise.minutesPrescribed
                    ? `${adh.exercise.minutesPerformed}/${adh.exercise.minutesPrescribed} min`
                    : t('programme.adhNoTarget')}
                />
                <AdhStat
                  label={t('programme.adhIntensity')}
                  value={pct(adh.exercise.intensity)}
                  sub={adh.exercise.measuredSessions
                    ? `${adh.exercise.measuredSessions} ${t('programme.adhMeasured')}`
                    : t('programme.adhNotMeasured')}
                />
              </div>
              <div style={{ fontSize: 12, color: 'var(--text-secondary)', marginTop: 10 }}>
                {t('programme.adhTimeliness', {
                  days: adh.exercise.daysSinceLast ?? '—',
                  active: adh.exercise.activeDays,
                  weeks: adh.exercise.periodWeeks.toFixed(1),
                })}
              </div>
            </>
          )}
          {adh.tests && (
            <div style={{ marginTop: 12, paddingTop: 10, borderTop: '1px solid var(--border)' }}>
              <div style={{ display: 'flex', gap: 18, flexWrap: 'wrap' }}>
                <AdhStat
                  label={t('programme.adhTests')}
                  value={pct(adh.tests.completion)}
                  sub={`${adh.tests.completed}/${adh.tests.assigned}`}
                />
                <AdhStat
                  label={t('programme.adhLatency')}
                  value={adh.tests.medianLatencyDays == null ? null : Math.round(adh.tests.medianLatencyDays)}
                  unit="d"
                  sub={adh.tests.outstanding
                    ? `${adh.tests.outstanding} ${t('programme.adhOutstanding')}`
                    : t('programme.adhAllDone')}
                />
              </div>
            </div>
          )}
          <div style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 10 }}>
            {t('programme.adhFootnote')}
          </div>
        </Panel>
      )}

      {/* ── Education (Tier 2 item 7) ── */}
      {edu.total > 0 && (
        <Panel title={t('programme.education')}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <span style={{ fontSize: 20, fontWeight: 700 }}>{edu.done}/{edu.total}</span>
            <span style={{ fontSize: 12.5, color: 'var(--text-secondary)' }}>
              {t('programme.educationHint')}
            </span>
          </div>
        </Panel>
      )}

      {/* ── Psychosocial management (2026-08-07) ── */}
      {/* Screening existed since 2026-08-03; nothing happened with a score. This
          is the half that acts: what was done, and when to ask again. */}
      <Panel title={t('programme.psychosocial')}>
        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 9 }}>
          {t('programme.psyHint')}
        </div>
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          <Select
            label={t('programme.psySupport')}
            value={psy.social_support}
            onChange={e => savePsyField({ social_support: e.target.value })}
            options={[{ value: '', label: '—' },
              { value: 'good', label: t('programme.psyGood') },
              { value: 'limited', label: t('programme.psyLimited') },
              { value: 'none', label: t('programme.psyNone') },
              { value: 'unknown', label: t('programme.psyUnknown') }]}
          />
          <Select
            label={t('programme.psyStrain')}
            value={psy.financial_strain}
            onChange={e => savePsyField({ financial_strain: e.target.value })}
            options={[{ value: '', label: '—' },
              { value: 'none', label: t('programme.psyStrainNone') },
              { value: 'some', label: t('programme.psyStrainSome') },
              { value: 'severe', label: t('programme.psyStrainSevere') },
              { value: 'unknown', label: t('programme.psyUnknown') }]}
          />
        </div>
        <label style={{ display: 'flex', alignItems: 'center', gap: 8, marginTop: 9, fontSize: 12.5, cursor: 'pointer' }}>
          <input type="checkbox" checked={!!psy.lives_alone}
            onChange={e => savePsyField({ lives_alone: e.target.checked })} />
          {t('programme.psyAlone')}
        </label>

        <div style={{ display: 'flex', gap: 7, marginTop: 12, flexWrap: 'wrap' }}>
          {['discussed', 'referred', 'counselling', 'watchful_waiting', 'declined'].map(a => (
            <Button key={a} size="sm" variant="outline" disabled={busy} onClick={() => logPsyAction(a)}>
              {t(`programme.psyAct_${a}`)}
            </Button>
          ))}
        </div>
        {psy.rows.length > 0 && (
          <div style={{ marginTop: 11, display: 'flex', flexDirection: 'column', gap: 5 }}>
            {psy.rows.map(r => (
              <div key={r.id} style={{ fontSize: 12, display: 'flex', justifyContent: 'space-between', gap: 8 }}>
                <span style={{ color: 'var(--text-muted)' }}>{new Date(r.created_at).toLocaleDateString()}</span>
                <span style={{ flex: 1 }}>
                  {t(`programme.psyAct_${r.action}`)}
                  {r.rescreen_due && ` · ${t('programme.psyRescreen')} ${new Date(r.rescreen_due).toLocaleDateString()}`}
                </span>
              </div>
            ))}
          </div>
        )}
      </Panel>

      {/* ── Contact log (Tier 2 item 6) ── */}
      <Panel title={t('programme.contact')}>
        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 9 }}>
          {t('programme.contactHint')}
        </div>
        <Input value={note} onChange={e => setNote(e.target.value)} placeholder={t('programme.contactNote')} />
        <div style={{ display: 'flex', gap: 7, marginTop: 9, flexWrap: 'wrap' }}>
          {['call', 'video', 'message', 'in_person'].map(m => (
            <Button key={m} size="sm" variant="outline" disabled={busy || !enrol} onClick={() => logContact(m)}>
              {t(`programme.method_${m}`)}
            </Button>
          ))}
        </div>
        {contacts.length > 0 && (
          <div style={{ marginTop: 11, display: 'flex', flexDirection: 'column', gap: 5 }}>
            {contacts.map(c => (
              <div key={c.id} style={{ fontSize: 12, display: 'flex', justifyContent: 'space-between', gap: 8 }}>
                <span style={{ color: 'var(--text-muted)' }}>{new Date(c.occurred_at).toLocaleDateString()}</span>
                <span style={{ flex: 1 }}>{t(`programme.method_${c.method}`)}{c.notes ? ` — ${c.notes}` : ''}</span>
              </div>
            ))}
          </div>
        )}
      </Panel>
    </div>
  );
}

/**
 * One adherence figure. A null value renders as an em dash, never as 0 —
 * "we could not measure this" and "they scored nothing" are different facts and
 * must not look the same on a clinician's screen.
 */
function AdhStat({ label, value, sub, unit = '%' }) {
  return (
    <div style={{ minWidth: 96 }}>
      <div style={{ fontSize: 11, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.3 }}>{label}</div>
      <div style={{ fontSize: 22, fontWeight: 700, lineHeight: 1.2 }}>
        {value == null ? '—' : `${value}${unit}`}
      </div>
      {sub && <div style={{ fontSize: 11.5, color: 'var(--text-secondary)' }}>{sub}</div>}
    </div>
  );
}
