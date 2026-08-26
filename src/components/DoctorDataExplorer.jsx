/**
 * Doctor data explorer — every series this platform records, on demand.
 *
 * The rest of the doctor interface answers questions we anticipated. This pane
 * exists for the ones we did not: it exposes the underlying series and lets the
 * clinician choose what to look at, rather than deciding for them which four
 * numbers matter.
 *
 * Three ways in, because clinicians differ:
 *   • **Browse** — pick a section, see its charts.
 *   • **Ask** — type a question; the existing `gemini-chat` function answers in
 *     prose and may return chart specifications, which render here.
 *   • **Export** — take the rows to a real statistics package. Nothing here is a
 *     substitute for that, and pretending otherwise would be the mistake this
 *     project keeps documenting.
 *
 * ### Two rules this file obeys
 * 1. **No clinical cut-point is hard-coded.** Charts show what was measured.
 *    Where a reference band exists it comes from the patient's own prescription
 *    or their own baseline, never from a constant invented here. Colour never
 *    says "abnormal".
 * 2. **A missing measurement is drawn as missing.** Never zero, never
 *    interpolated across a gap. A flat line at zero is a claim that the patient
 *    was still; an absent point is the truth, which is that we do not know.
 */
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { supabase } from '../lib/supabase';
import { humaneError } from '../lib/humaneError';
import { Card, Button, EmptyState } from './UI';
import { LineChart, BarChart, ActivityProfile } from './Charts';
import TrendChart from './TrendChart';

const DAY = 86400000;

const RANGES = [
  { id: 7, label: '7 days' },
  { id: 30, label: '30 days' },
  { id: 90, label: '90 days' },
  { id: 3650, label: 'All' },
];

const SECTIONS = [
  { id: 'heart', label: 'Heart rate', hint: 'Resting trend, session peaks, recovery' },
  { id: 'effort', label: 'Effort & activity', hint: 'Movement, detected bouts, what the classifier called them' },
  { id: 'adherence', label: 'Adherence', hint: 'Composite and each component that feeds it' },
  { id: 'vitals', label: 'Vitals', hint: 'Blood pressure, weight, glucose, HbA1c' },
  { id: 'tests', label: 'Functional tests', hint: 'Six-minute walk, sit-to-stand, timed up-and-go' },
  { id: 'coverage', label: 'Wear & data quality', hint: 'Hours worn, artefact rate, how much to trust the rest' },
  { id: 'ask', label: 'Ask', hint: 'Free-text question, answered with charts' },
];

/** hr_sessions records start and end, not a duration. One definition, here. */
const sessionSecs = (s) => (s?.ended_at && s?.started_at
  ? Math.round((new Date(s.ended_at) - new Date(s.started_at)) / 1000) : null);

const fmtDay = (ms) => new Date(ms).toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
const dayKey = (v) => new Date(v).toDateString();


export default function DoctorDataExplorer({ patient, doctorId }) {
  const [section, setSection] = useState('heart');
  const [days, setDays] = useState(30);
  const [data, setData] = useState({});
  const [loading, setLoading] = useState(true);
  const [err, setErr] = useState('');

  const since = useMemo(() => new Date(Date.now() - days * DAY).toISOString(), [days]);

  useEffect(() => {
    let live = true;
    (async () => {
      setLoading(true); setErr('');
      try {
        const pid = patient.id;
        // `rehab_exercises` is PROGRAMME-scoped: it has a `program_id` and has
        // never had a `patient_id` (defect C61). Selecting on `patient_id`
        // returned HTTP 400, and the `firstErr` throw below turned that into a
        // failure of the WHOLE tab — every section read "Could not load", which
        // is why the classifier's own output had no working surface anywhere in
        // the product. Resolve the programmes first, exactly as ProgrammePane
        // does, and scope by those.
        const { data: pps, error: ppErr } = await supabase
          .from('patient_programs').select('program_id').eq('patient_id', pid);
        if (ppErr) throw ppErr;
        const programIds = (pps || []).map((x) => x.program_id);
        const [vit, hs, det, tr, ex, rx] = await Promise.all([
          supabase.from('vitals').select('*').eq('patient_id', pid).gte('recorded_at', since).order('recorded_at'),
          supabase.from('hr_sessions')
            .select('id, started_at, ended_at, hr_min, hr_avg, hr_max, hr_peak, in_zone_sec, artefact_pct, context, capture_mode, continuous')
            .eq('patient_id', pid).gte('started_at', since).order('started_at'),
          supabase.from('detected_sessions')
            .select('*').eq('patient_id', pid).gte('started_at', since).order('started_at'),
          supabase.from('test_results').select('*').eq('patient_id', pid).gte('recorded_at', since).order('recorded_at'),
          supabase.from('exercise_sessions').select('*').eq('patient_id', pid).gte('recorded_at', since).order('recorded_at'),
          programIds.length
            ? supabase.from('rehab_exercises').select('*').in('program_id', programIds)
            : Promise.resolve({ data: [], error: null }),
        ]);
        const firstErr = [vit, hs, det, tr, ex, rx].find((r) => r.error);
        if (firstErr) throw firstErr.error;
        if (!live) return;
        setData({
          vitals: vit.data || [], sessions: hs.data || [], detected: det.data || [],
          tests: tr.data || [], exercises: ex.data || [], rx: rx.data || [],
        });
      } catch (e) {
        if (live) setErr(humaneError(e));
      } finally {
        if (live) setLoading(false);
      }
    })();
    return () => { live = false; };
  }, [patient.id, since]);

  const body = () => {
    if (loading) return <div style={{ padding: 40, textAlign: 'center', color: 'var(--text-muted)' }}>Loading…</div>;
    if (err) return <EmptyState title="Could not load" body={err} />;
    const p = { data, patient, days, doctorId };
    switch (section) {
      case 'heart': return <HeartSection {...p} />;
      case 'effort': return <EffortSection {...p} />;
      case 'adherence': return <AdherenceSection {...p} />;
      case 'vitals': return <VitalsSection {...p} />;
      case 'tests': return <TestsSection {...p} />;
      case 'coverage': return <CoverageSection {...p} />;
      case 'ask': return <AskSection {...p} />;
      default: return null;
    }
  };

  return (
    <div style={{ display: 'grid', gap: 14 }}>
      <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', alignItems: 'center' }}>
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', flex: 1 }}>
          {SECTIONS.map((s) => (
            <button key={s.id} onClick={() => setSection(s.id)} title={s.hint}
              style={{
                padding: '7px 13px', borderRadius: 11, cursor: 'pointer', fontSize: 12.5, fontWeight: 700,
                border: `1px solid ${section === s.id ? 'transparent' : 'var(--border)'}`,
                background: section === s.id ? 'var(--accent)' : 'var(--surface-alt)',
                color: section === s.id ? 'var(--on-accent)' : 'var(--text-secondary)',
              }}>
              {s.label}
            </button>
          ))}
        </div>
        {section !== 'ask' && (
          <div style={{ display: 'flex', gap: 4 }}>
            {RANGES.map((r) => (
              <button key={r.id} onClick={() => setDays(r.id)}
                style={{
                  padding: '6px 10px', borderRadius: 9, cursor: 'pointer', fontSize: 11.5, fontWeight: 700,
                  border: `1px solid ${days === r.id ? 'var(--accent)' : 'var(--border)'}`,
                  background: days === r.id ? 'var(--accent-soft)' : 'transparent',
                  color: days === r.id ? 'var(--accent-ink)' : 'var(--text-muted)',
                }}>
                {r.label}
              </button>
            ))}
          </div>
        )}
      </div>
      <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: -6 }}>
        {SECTIONS.find((s) => s.id === section)?.hint}
      </div>
      {body()}
    </div>
  );
}

/* ── Heart rate ──────────────────────────────────────────────────────────── */

function HeartSection({ data, patient }) {
  const { sessions, detected, vitals } = data;

  // Resting heart rate: the lowest minute of each wear. This is the sensor's
  // own answer, not a self-report, and it is the variable that dominated every
  // demographic predictor in the cohort regression (experiment 6).
  const resting = sessions.filter((s) => s.hr_min != null)
    .map((s) => ({ x: new Date(s.started_at).getTime(), y: s.hr_min }));
  const peaks = sessions.filter((s) => s.hr_peak != null)
    .map((s) => ({ x: new Date(s.started_at).getTime(), y: s.hr_peak }));
  const hrr = detected.filter((d) => d.hrr_bpm != null)
    .map((d) => ({ x: new Date(d.started_at).getTime(), y: d.hrr_bpm, note: d.hrr_rule }));
  const hrv = vitals.filter((v) => v.hrv != null)
    .map((v) => ({ x: new Date(v.recorded_at).getTime(), y: v.hrv }));

  return (
    <div style={{ display: 'grid', gap: 14 }}>
      <LineChart
        title="Resting and peak heart rate per wear" unit="bpm" xLabel="date" xFormat={fmtDay}
        subtitle="Resting is the lowest recorded minute of each wear; peak is the highest. Both are sensor-derived. No band is drawn — a normal range for this patient is the prescribing clinician's judgement, not a constant in this file."
        series={[{ label: 'resting (lowest minute)', points: resting }, { label: 'peak', points: peaks }]}
      />
      <LineChart
        title="Heart-rate recovery after detected effort" unit="bpm" xLabel="date" xFormat={fmtDay}
        subtitle="Fall in heart rate over the recovery window following an automatically detected exercise bout. Hover a point for the rule that produced it. Before the activity detector was re-tuned on cohort evidence this series was empty for every patient — the gate that produced it was unreachable."
        series={[{ label: 'HRR', points: hrr }]}
      />
      {hrv.length > 0 && (
        <LineChart
          title="Heart-rate variability" unit="ms (RMSSD)" xLabel="date" xFormat={fmtDay}
          subtitle="Recorded from R-R intervals after artefact correction. Sensitive to posture, time of day and recent activity, so read the trend rather than any single value."
          series={[{ label: 'RMSSD', points: hrv }]}
        />
      )}
    </div>
  );
}

/* ── Effort & activity ───────────────────────────────────────────────────── */

function EffortSection({ data }) {
  const { detected, sessions } = data;
  const [open, setOpen] = useState(null);
  const [minutes, setMinutes] = useState(null);
  const [busy, setBusy] = useState(false);

  const loadProfile = useCallback(async (sid) => {
    setOpen(sid); setMinutes(null); setBusy(true);
    const { data: rows } = await supabase.from('hr_minute_rollups')
      .select('minute, hr_mean, activity_counts, quality').eq('session_id', sid).order('minute');
    setMinutes((rows || []).map((r) => ({ activity: r.activity_counts, hr: r.hr_mean, q: r.quality })));
    setBusy(false);
  }, []);

  const act = detected.filter((d) => d.mean_activity != null)
    .map((d) => ({ x: new Date(d.started_at).getTime(), y: d.mean_activity, note: d.activity_class }));

  // How the shipped classifier labelled each bout. Counts, not a rate: with a
  // handful of bouts a percentage would imply precision that is not there.
  const byClass = {};
  detected.forEach((d) => { const k = d.activity_class || 'unclassified'; byClass[k] = (byClass[k] || 0) + 1; });

  const boutsOf = open ? detected.filter((d) => d.session_id === open) : [];

  return (
    <div style={{ display: 'grid', gap: 14 }}>
      <LineChart
        title="Mean movement during each detected bout" unit="g" xLabel="date" xFormat={fmtDay}
        subtitle="Accelerometer counts, defined as the mean absolute deviation from gravity across the bout. Hover for the class the on-device model assigned. Stationary cycling is invisible to a chest-worn sensor, so a low value does not mean the patient did nothing."
        series={[{ label: 'mean activity', points: act }]}
      />
      <BarChart
        title="How the on-device classifier labelled each bout" unit="bouts"
        subtitle="Binary ambulatory-exercise model, version 1, cross-validated by patient at 93.3% on a cohort of 80 patients it was not fitted to. It labels movement; it does not judge whether the exercise was adequate."
        bars={Object.entries(byClass).sort((a, b) => b[1] - a[1]).map(([k, v]) => ({ label: k, value: v }))}
      />
      <Card>
        <div style={{ fontSize: 13.5, fontWeight: 700, marginBottom: 8, color: 'var(--text)' }}>
          Minute-by-minute profile of one wear
        </div>
        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 10, lineHeight: 1.5 }}>
          Pick a wear to see every minute of it, with automatically detected bouts shaded. This is the raw
          series the detector reads — the place to look when a detection seems wrong.
        </div>
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 12 }}>
          {sessions.slice().reverse().slice(0, 12).map((s) => (
            <button key={s.id} onClick={() => loadProfile(s.id)}
              style={{
                padding: '6px 10px', borderRadius: 9, cursor: 'pointer', fontSize: 11.5, fontWeight: 600,
                border: `1px solid ${open === s.id ? 'var(--accent)' : 'var(--border)'}`,
                background: open === s.id ? 'var(--accent-soft)' : 'var(--surface-alt)',
                color: open === s.id ? 'var(--accent-ink)' : 'var(--text-secondary)',
              }}>
              {fmtDay(new Date(s.started_at).getTime())}
              {sessionSecs(s) ? ` · ${Math.round(sessionSecs(s) / 60)} min` : ''}
            </button>
          ))}
          {sessions.length === 0 && <span style={{ fontSize: 12, color: 'var(--text-muted)' }}>No wears in this period.</span>}
        </div>
        {busy && <div style={{ color: 'var(--text-muted)', fontSize: 12 }}>Loading minutes…</div>}
        {minutes && (
          <ActivityProfile
            title="Movement across the wear"
            subtitle={`${minutes.length} minutes. Shaded spans are automatically detected bouts. Gaps in the trace are minutes with no usable data, drawn as gaps rather than zeroes.`}
            minutes={minutes}
            bouts={boutsOf.map((b) => {
              const s = sessions.find((x) => x.id === open);
              const base = s ? new Date(s.started_at).getTime() : 0;
              return {
                from: Math.max(0, Math.round((new Date(b.started_at).getTime() - base) / 60000)),
                to: Math.round((new Date(b.ended_at || b.started_at).getTime() - base) / 60000),
                label: `${b.activity_class || 'bout'} · ${b.rule || ''}`,
              };
            })}
          />
        )}
      </Card>
    </div>
  );
}

/* ── Adherence ───────────────────────────────────────────────────────────── */

function AdherenceSection({ data, patient }) {
  const { exercises, rx, detected, sessions } = data;
  const [ad, setAd] = useState(null);

  useEffect(() => {
    (async () => {
      const mod = await import('../lib/adherence');
      const actByDay = new Map();
      detected.forEach((d) => {
        if (d.mean_activity == null) return;
        const k = dayKey(d.started_at);
        if (!actByDay.has(k) || d.mean_activity > actByDay.get(k)) actByDay.set(k, d.mean_activity);
      });
      const zoneByDay = new Map();
      sessions.forEach((s) => zoneByDay.set(dayKey(s.started_at), s));
      const performed = exercises.map((x) => {
        const day = dayKey(x.recorded_at);
        const h = zoneByDay.get(day);
        return {
          startedAtMs: new Date(x.recorded_at).getTime(),
          durationMin: x.duration_min,
          inZoneSec: h?.in_zone_sec ?? null,
          sessionSeconds: sessionSecs(h),
          meanActivity: actByDay.get(day) ?? null,
        };
      });
      // The patient's own quiet level, so "they actually moved" is judged
      // against this patient rather than against a population constant.
      const { data: roll } = await supabase.from('hr_minute_rollups')
        .select('activity_counts, hr_sessions!inner(patient_id)')
        .eq('hr_sessions.patient_id', patient.id)
        .not('activity_counts', 'is', null).limit(5000);
      const acts = (roll || []).map((r) => r.activity_counts).filter((v) => v != null).sort((a, b) => a - b);
      const restingActivity = acts.length >= 20 ? acts[Math.floor((acts.length - 1) * 0.25)] : null;
      setAd(mod.exerciseAdherence(rx || [], performed, Date.now() - 30 * DAY, Date.now(), restingActivity));
    })();
  }, [exercises, rx, detected, sessions, patient.id]);

  if (!ad) return <div style={{ padding: 30, color: 'var(--text-muted)' }}>Computing…</div>;

  const bars = [
    { label: 'Completion', value: ad.completion, note: 'sessions done ÷ sessions prescribed' },
    { label: 'Dose', value: ad.dose, note: 'minutes done ÷ minutes prescribed' },
    { label: 'Verified by sensor', value: ad.verified, note: 'sessions the accelerometer agrees happened' },
    { label: 'In target zone', value: ad.intensity, note: 'time inside the prescribed heart-rate band' },
  ];

  return (
    <div style={{ display: 'grid', gap: 14 }}>
      <Card>
        <div style={{ display: 'flex', alignItems: 'baseline', gap: 12, flexWrap: 'wrap' }}>
          <div style={{ fontSize: 40, fontWeight: 800, color: 'var(--accent-ink)', lineHeight: 1 }}>
            {ad.overall == null ? '—' : `${Math.round(ad.overall * 100)}%`}
          </div>
          <div style={{ fontSize: 13, color: 'var(--text-secondary)', fontWeight: 600 }}>
            overall adherence, last 30 days
          </div>
        </div>
        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 10, lineHeight: 1.55 }}>
          The unweighted mean of whichever components could be measured. A component that cannot be
          measured is left out rather than scored zero, so a patient is never penalised for a sensor they
          do not own. This number says how much of the prescription was carried out — it does not say
          whether the prescription is working, and it carries no threshold: what counts as too low, and
          what to do about it, is yours to decide.
        </div>
      </Card>
      <BarChart
        title="What the score is made of" asPercent max={1}
        subtitle="Each component independently. 'Verified by sensor' is the one that does not rely on self-report: it counts sessions where measured movement exceeded this patient's own resting level, and needs at least three movement-bearing sessions before it will report at all."
        bars={bars}
      />
    </div>
  );
}

/* ── Vitals ──────────────────────────────────────────────────────────────── */

function VitalsSection({ data }) {
  const { vitals } = data;
  const at = (v) => new Date(v.recorded_at).getTime();
  const pick = (k) => vitals.filter((v) => v[k] != null).map((v) => ({ x: at(v), y: v[k] }));

  const charts = [
    { title: 'Blood pressure', unit: 'mmHg', series: [
      { label: 'systolic', points: pick('systolic_bp') }, { label: 'diastolic', points: pick('diastolic_bp') }],
      subtitle: 'Both limbs on one axis so the pulse pressure — the gap between them — is visible as a gap.' },
    { title: 'Weight', unit: 'kg', series: [{ label: 'weight', points: pick('weight') }],
      subtitle: 'In heart failure a rapid rise matters more than the absolute value; the trend is the signal.' },
    { title: 'Blood glucose', unit: 'mmol/L', series: [{ label: 'glucose', points: pick('blood_glucose') }] },
    { title: 'HbA1c', unit: '%', series: [{ label: 'HbA1c', points: pick('hba1c') }],
      subtitle: 'Reflects roughly the preceding three months, so consecutive points closer than that are not independent.' },
    { title: 'Respiratory rate', unit: 'breaths/min', series: [{ label: 'rate', points: pick('respiratory_rate') }] },
    { title: 'Temperature', unit: '°C', series: [{ label: 'temperature', points: pick('temperature') }] },
  ].filter((c) => c.series.some((s) => s.points.length > 0));

  if (!charts.length) return <EmptyState title="No vitals recorded" body="Nothing was logged in this period." />;

  return (
    <div style={{ display: 'grid', gap: 14 }}>
      {charts.map((c) => (
        <LineChart key={c.title} {...c} xLabel="date" xFormat={fmtDay} />
      ))}
    </div>
  );
}

/* ── Functional tests ────────────────────────────────────────────────────── */

function TestsSection({ data }) {
  const { tests } = data;
  const byType = {};
  tests.forEach((r) => {
    if (r.primary_value == null) return;
    (byType[r.test_type] ||= []).push(r);
  });

  const entries = Object.entries(byType);
  if (!entries.length) return <EmptyState title="No test results" body="No functional test has been recorded in this period." />;

  return (
    <div style={{ display: 'grid', gap: 14 }}>
      {entries.map(([type, rows]) => {
        const byMethod = {};
        rows.forEach((r) => (byMethod[r.method || 'unspecified'] ||= []).push(r));
        return (
          <LineChart key={type}
            title={type} unit={rows[0].unit || ''} xLabel="date" xFormat={fmtDay}
            subtitle={
              Object.keys(byMethod).length > 1
                ? 'Split by how it was measured. Phone-derived and clinically measured values are separate series on purpose: they are not interchangeable, and the platform treats phone-derived distance as wellness-grade.'
                : 'Change over time. No minimal clinically important difference is drawn — that value is configurable and awaits sign-off, so this chart shows the measurement and leaves the interpretation to you.'
            }
            series={Object.entries(byMethod).map(([m, rs]) => ({
              label: m,
              points: rs.map((r) => ({ x: new Date(r.recorded_at).getTime(), y: r.primary_value })),
            }))}
          />
        );
      })}
    </div>
  );
}

/* ── Wear & data quality ─────────────────────────────────────────────────── */

function CoverageSection({ data, days }) {
  const { sessions } = data;

  const perDay = new Map();
  sessions.forEach((s) => {
    const d = sessionSecs(s);
    if (!d) return;
    const k = new Date(s.started_at).setHours(0, 0, 0, 0);
    perDay.set(k, (perDay.get(k) || 0) + d / 3600);
  });
  const hours = [...perDay.entries()].sort((a, b) => a[0] - b[0]).map(([x, y]) => ({ x, y: +y.toFixed(2) }));
  const artefact = sessions.filter((s) => s.artefact_pct != null)
    .map((s) => ({ x: new Date(s.started_at).getTime(), y: s.artefact_pct }));

  const worn = perDay.size;
  const span = Math.min(days, 90);

  return (
    <div style={{ display: 'grid', gap: 14 }}>
      <Card>
        <div style={{ fontSize: 13, color: 'var(--text-secondary)', lineHeight: 1.6 }}>
          The strap was worn on <b>{worn}</b> of the last {span} days, for{' '}
          <b>{hours.reduce((a, b) => a + b.y, 0).toFixed(1)}</b> hours in total.
          Every other chart in this pane inherits this coverage: a trend computed
          from three wears is three points, however smooth the line looks.
        </div>
      </Card>
      <LineChart
        title="Hours worn per day" unit="hours" xLabel="date" xFormat={fmtDay} area
        subtitle="Days with no wear are absent from this series rather than plotted at zero — the sensor cannot distinguish 'did not wear it' from 'wore it and did not move'."
        series={[{ label: 'hours', points: hours }]}
      />
      <LineChart
        title="Artefact rate per wear" unit="% of beats" xLabel="date" xFormat={fmtDay}
        subtitle="Proportion of R-R intervals the correction stage rejected, using the Lipponen–Tarvainen method. High values mean poor electrode contact; heart-rate variability from such a wear is unreliable even though the average heart rate usually survives."
        series={[{ label: 'artefact', points: artefact }]}
      />
    </div>
  );
}

/* ── Ask ─────────────────────────────────────────────────────────────────── */

function AskSection({ patient, doctorId }) {
  const [q, setQ] = useState('');
  const [log, setLog] = useState([]);
  const [busy, setBusy] = useState(false);
  const boxRef = useRef(null);

  const suggestions = [
    'Show heart-rate recovery against session length over the last month.',
    'Has resting heart rate changed since enrolment?',
    'Which weeks had the lowest adherence, and what was different about them?',
    'Summarise every automatically detected bout and how confident the classifier was.',
  ];

  const ask = async (text) => {
    const question = (text ?? q).trim();
    if (!question || busy) return;
    setQ(''); setBusy(true);
    setLog((l) => [...l, { role: 'user', text: question }]);
    try {
      const { data, error } = await supabase.functions.invoke('gemini-chat', {
        body: { message: question, patientId: patient.id, doctorId, role: 'doctor' },
      });
      if (error) throw error;
      setLog((l) => [...l, { role: 'assistant', text: data?.reply || '', charts: data?.charts || [] }]);
    } catch (e) {
      setLog((l) => [...l, { role: 'assistant', text: `Could not answer: ${humaneError(e)}`, charts: [] }]);
    } finally {
      setBusy(false);
      requestAnimationFrame(() => boxRef.current?.scrollTo({ top: 1e9, behavior: 'smooth' }));
    }
  };

  return (
    <Card>
      <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 12, lineHeight: 1.55 }}>
        Answers are generated from this patient's own recorded data and may be wrong. Treat them as a
        starting point for a question, never as a finding — anything that would change management should
        be checked against the underlying charts, which is why they are one tab away.
      </div>
      <div ref={boxRef} style={{ maxHeight: 460, overflowY: 'auto', display: 'grid', gap: 12, marginBottom: 12 }}>
        {log.length === 0 && (
          <div style={{ display: 'grid', gap: 6 }}>
            {suggestions.map((s) => (
              <button key={s} onClick={() => ask(s)}
                style={{
                  textAlign: 'left', padding: '9px 12px', borderRadius: 10, cursor: 'pointer',
                  border: '1px solid var(--border)', background: 'var(--surface-alt)',
                  color: 'var(--text-secondary)', fontSize: 12.5, fontWeight: 600,
                }}>
                {s}
              </button>
            ))}
          </div>
        )}
        {log.map((m, i) => (
          <div key={i} style={{
            justifySelf: m.role === 'user' ? 'end' : 'start', maxWidth: '92%',
            background: m.role === 'user' ? 'var(--accent-soft)' : 'var(--surface-alt)',
            color: 'var(--text)', border: '1px solid var(--border)',
            borderRadius: 12, padding: '10px 13px', fontSize: 13, lineHeight: 1.55, whiteSpace: 'pre-wrap',
          }}>
            {m.text}
            {(m.charts || []).map((c, ci) => <TrendChart key={ci} spec={c} />)}
          </div>
        ))}
        {busy && <div style={{ color: 'var(--text-muted)', fontSize: 12.5 }}>Thinking…</div>}
      </div>
      <div style={{ display: 'flex', gap: 8 }}>
        <input
          value={q} onChange={(e) => setQ(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter') ask(); }}
          placeholder="Ask about this patient's data…"
          style={{
            flex: 1, padding: '10px 13px', borderRadius: 10, fontSize: 13,
            border: '1px solid var(--border)', background: 'var(--surface)', color: 'var(--text)',
          }} />
        <Button onClick={() => ask()} disabled={busy || !q.trim()}>Ask</Button>
      </div>
    </Card>
  );
}
