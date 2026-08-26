import { useEffect, useMemo, useState } from 'react';
import { humaneError } from '../lib/humaneError';
import { Modal, Input, Select, Button, Badge, EmptyState, Spark, Panel, EmptyText } from './UI';
import TrendChart from './TrendChart';
import { IconUser, IconShield, IconCalendar, IconPill, IconActivity, IconWalk, IconChart, IconDoc, IconStethoscope, IconPulse } from './Icons';
import { supabase } from '../lib/supabase';
import WearReport from './WearReport';
import ProgrammePane from './ProgrammePane';
import DoctorDataExplorer from './DoctorDataExplorer';
import { signedRecordUrl } from '../lib/records';
import { localizeAlert, isCriticalSeverity } from '../lib/alerts';
import { useI18n } from '../i18n';
import PatientRiskEnrollment from './PatientRiskEnrollment';
import DoctorExercisePrescription from './DoctorExercisePrescription';
import DoctorAiSummary from './DoctorAiSummary';
import ParsedRecordModal from './ParsedRecordModal';

export default function DoctorPatientActions({ open, patient, doctorId, onClose, onChanged, initialTab = 'overview' }) {
  const { t } = useI18n();
  const [tab, setTab] = useState(initialTab);

  useEffect(() => { if (open) setTab(initialTab); }, [open, initialTab]);

  if (!open || !patient) return null;

  const TABS = [
    { id: 'overview',     label: t('manage.tabOverview'),       icon: IconUser },
    { id: 'activity',     label: t('manage.tabActivity'),       icon: IconPulse },
    { id: 'risk',         label: t('riskEnrollment.tabLabel'),  icon: IconShield },
    { id: 'programme',    label: t('programme.tab'),             icon: IconStethoscope },
    { id: 'consultation', label: t('manage.tabSchedule'),       icon: IconCalendar },
    { id: 'medication',   label: t('manage.tabMedication'),     icon: IconPill },
    { id: 'diet',         label: t('manage.tabDiet'),           icon: IconActivity },
    { id: 'exercise',     label: t('manage.tabExercise'),       icon: IconWalk },
    { id: 'test',         label: t('manage.tabTest'),           icon: IconChart },
    { id: 'records',      label: t('manage.tabRecords'),        icon: IconDoc },
    { id: 'data',         label: t('explorer.tab'),             icon: IconChart },
    { id: 'summary',      label: t('aiSummary.tab'),            icon: IconStethoscope },
  ];

  const patientName = patient.name || t('manage.fallbackName', { id: patient.id });

  return (
    <Modal open={open} onClose={onClose} title={t('manage.title', { name: patientName })} width={640}>
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, marginBottom: 20 }}>
        {TABS.map(tb => (
          <button
            key={tb.id}
            onClick={() => setTab(tb.id)}
            style={{
              padding: '8px 13px', borderRadius: 11, border: `1px solid ${tab === tb.id ? 'transparent' : 'var(--border)'}`,
              background: tab === tb.id ? 'var(--accent)' : 'var(--surface-alt)',
              color: tab === tb.id ? 'var(--on-accent)' : 'var(--text-secondary)',
              fontSize: 13, fontWeight: 700, cursor: 'pointer',
              display: 'inline-flex', alignItems: 'center', gap: 6, fontFamily: 'var(--font-sans)',
            }}
          >
            {tb.icon && <tb.icon size={15} />} {tb.label}
          </button>
        ))}
      </div>

      {tab === 'overview'     && <OverviewPane patient={patient} />}
      {tab === 'activity'     && <ActivityPane patient={patient} />}
      {tab === 'risk'         && <PatientRiskEnrollment patient={patient} doctorId={doctorId} onDone={() => onChanged?.()} />}
      {tab === 'programme'    && <ProgrammePane patient={patient} doctorId={doctorId} onDone={() => onChanged?.()} />}
      {tab === 'consultation' && <ConsultPane patient={patient} doctorId={doctorId} onDone={() => { onChanged?.(); }} />}
      {tab === 'medication'   && <MedicationPane patient={patient} doctorId={doctorId} onDone={() => onChanged?.()} />}
      {tab === 'diet'         && <DietPane patient={patient} doctorId={doctorId} onDone={() => onChanged?.()} />}
      {tab === 'exercise'     && <DoctorExercisePrescription patient={patient} doctorId={doctorId} onDone={() => onChanged?.()} />}
      {tab === 'test'         && <TestPane patient={patient} doctorId={doctorId} onDone={() => onChanged?.()} />}
      {tab === 'records'      && <RecordsPane patient={patient} />}
      {tab === 'data'         && <DoctorDataExplorer patient={patient} doctorId={doctorId} />}
      {tab === 'summary'      && <DoctorAiSummary patient={patient} doctorId={doctorId} />}
    </Modal>
  );
}

// Lab columns surfaced in the Overview (language-neutral clinical abbreviations).
const LAB_DISPLAY = [
  ['blood_glucose', 'Glucose', 'mg/dL'],
  ['total_cholesterol', 'Total chol', 'mg/dL'],
  ['ldl', 'LDL', 'mg/dL'],
  ['hdl', 'HDL', 'mg/dL'],
  ['triglycerides', 'Trig', 'mg/dL'],
  ['creatinine', 'Creatinine', 'mg/dL'],
  ['hemoglobin', 'Hb', 'g/dL'],
];

// Every vitals column (besides BP, shown separately) — so the doctor sees the
// SAME readings the patient logged, not just HR/BP.
const VITAL_DISPLAY = [
  ['heart_rate', 'HR', 'bpm'],
  ['o2_saturation', 'SpO₂', '%'],
  ['respiratory_rate', 'Resp', '/min'],
  ['temperature', 'Temp', '°C'],
  ['blood_glucose', 'Glucose', 'mg/dL'],
  ['weight', 'Weight', 'kg'],
  ['hrv', 'HRV', 'ms'],
];

// Exercise-session symptom flags (the alert engine fires on these too).
const SYMPTOMS = [
  ['symptom_chest_pain', 'manage.symptomChestPain'],
  ['symptom_shortness_of_breath', 'manage.symptomSob'],
  ['symptom_dizziness', 'manage.symptomDizziness'],
  ['symptom_palpitations', 'manage.symptomPalpitations'],
];

// Vitals given a 30-day mini-trend in the Overview (plan §4.3: trends and
// trajectories, not just point alarms). Direction is shown, never judged.
const TREND_FIELDS = [
  ['heart_rate', 'HR', 'bpm'],
  ['systolic_bp', 'Sys BP', 'mmHg'],
  ['o2_saturation', 'SpO₂', '%'],
  ['weight', 'Weight', 'kg'],
];

function OverviewPane({ patient }) {
  const { t } = useI18n();
  const [summary, setSummary] = useState({ lastVital: null, activeMeds: 0, upcoming: null });
  const [labs, setLabs] = useState(null);
  const [alerts, setAlerts] = useState([]);
  const [trendVitals, setTrendVitals] = useState([]);

  useEffect(() => {
    (async () => {
      const monthAgo = new Date(Date.now() - 30 * 86400000).toISOString();
      const [{ data: v }, { count: m }, { data: c }, { data: l }, { data: al }, { data: tv }] = await Promise.all([
        supabase.from('vitals').select('*').eq('patient_id', patient.id).order('recorded_at', { ascending: false }).limit(1).maybeSingle(),
        supabase.from('medications').select('id', { count: 'exact', head: true }).eq('patient_id', patient.id).eq('active', true),
        supabase.from('consultations').select('scheduled_at, status').eq('patient_id', patient.id).gte('scheduled_at', new Date().toISOString()).order('scheduled_at').limit(1).maybeSingle(),
        supabase.from('lab_results').select('*').eq('patient_id', patient.id).order('tested_at', { ascending: false }).limit(1).maybeSingle(),
        // Active (unacknowledged) alerts from the engine — excludes outbound
        // doctor broadcasts. This is how a critical vital (e.g. SpO₂ 82%)
        // surfaces in the patient view, independent of the static risk tier.
        supabase.from('alerts').select('id, severity, rule_code, trigger_data, message, alert_type, created_at')
          .eq('patient_id', patient.id).eq('acknowledged', false)
          .or('alert_type.is.null,alert_type.neq.broadcast')
          .order('created_at', { ascending: false }).limit(6),
        supabase.from('vitals').select('heart_rate, systolic_bp, o2_saturation, weight, recorded_at')
          .eq('patient_id', patient.id).gte('recorded_at', monthAgo)
          .order('recorded_at', { ascending: true }).limit(120),
      ]);
      setSummary({ lastVital: v, activeMeds: m || 0, upcoming: c });
      setLabs(l);
      setAlerts(al || []);
      setTrendVitals(tv || []);
    })();
  }, [patient.id]);

  const trends = TREND_FIELDS
    .map(([k, label, unit]) => {
      const pts = trendVitals.map(r => r[k]).filter(x => x != null && Number.isFinite(Number(x))).map(Number);
      return { k, label, unit, pts, last: pts.length ? pts[pts.length - 1] : null };
    })
    .filter(x => x.pts.length >= 3);

  const v = summary.lastVital;
  const labFields = labs ? LAB_DISPLAY.filter(([k]) => labs[k] != null) : [];
  const vitalFields = v ? VITAL_DISPLAY.filter(([k]) => v[k] != null) : [];
  const hasBp = v && (v.systolic_bp != null || v.diastolic_bp != null);
  // Active emergency/critical alert overrides the static enrollment tier here.
  const critical = alerts.some(a => isCriticalSeverity(a.severity));

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      {alerts.length > 0 && <AlertBanner alerts={alerts} t={t} />}

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 12 }}>
        <Stat label={t('manage.riskLevel')} value={critical ? `⚠ ${t('doctor.riskCritical')}` : (patient.risk || '—')} />
        <Stat label={t('manage.activeMeds')} value={summary.activeMeds} />
        <Stat label={t('manage.nextAppt')} value={summary.upcoming ? new Date(summary.upcoming.scheduled_at).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }) : '—'} wide />
      </div>

      <Panel title={t('manage.latestVitals')} right={v ? new Date(v.recorded_at).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' }) : null}>
        {v ? (
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(110px, 1fr))', gap: 10 }}>
            {hasBp && <VitalCell label="BP" value={`${v.systolic_bp ?? '—'}/${v.diastolic_bp ?? '—'}`} unit="mmHg" />}
            {vitalFields.map(([k, label, unit]) => <VitalCell key={k} label={label} value={v[k]} unit={unit} />)}
          </div>
        ) : <EmptyText text={t('manage.noActivity')} />}
      </Panel>

      {trends.length > 0 && (
        <Panel title={t('manage.trends')}>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(150px, 1fr))', gap: 12 }}>
            {trends.map(tr => (
              <div key={tr.k}>
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'baseline' }}>
                  <span style={{ fontSize: 11, color: 'var(--text-muted)' }}>{tr.label}</span>
                  <span style={{ fontSize: 13, fontWeight: 700 }}>{tr.last}<span style={{ fontSize: 10, fontWeight: 500, color: 'var(--text-muted)', marginLeft: 3 }}>{tr.unit}</span></span>
                </div>
                <Spark pts={tr.pts} w={150} h={34} fill />
              </div>
            ))}
          </div>
        </Panel>
      )}

      {labFields.length > 0 && (
        <Panel title={t('manage.recentLabs')} right={new Date(labs.tested_at).toLocaleDateString()}>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(110px, 1fr))', gap: 10 }}>
            {labFields.map(([k, label, unit]) => <VitalCell key={k} label={label} value={labs[k]} unit={unit} />)}
          </div>
        </Panel>
      )}
    </div>
  );
}

function ActivityPane({ patient }) {
  const { t } = useI18n();
  const [data, setData] = useState({ vitals: [], sessions: [], logs: [], strap: [], detected: [] });
  const [reviewing, setReviewing] = useState(null);
  const [reviewError, setReviewError] = useState(null);
  const [report, setReport] = useState(null);

  useEffect(() => {
    (async () => {
      const [{ data: vt }, { data: ss }, { data: lg }, { data: hs }, { data: ds }] = await Promise.all([
        supabase.from('vitals').select('*').eq('patient_id', patient.id).order('recorded_at', { ascending: false }).limit(8),
        supabase.from('exercise_sessions').select('*').eq('patient_id', patient.id).order('recorded_at', { ascending: false }).limit(6),
        supabase.from('medication_logs').select('id, status, taken_at, medication_id, medications(name)').eq('patient_id', patient.id).order('taken_at', { ascending: false }).limit(10),
        // Block 2: BLE chest-strap sessions synced from the Android app. Errors
        // (e.g. the 2026-07-07 migration not applied yet) just leave this empty.
        supabase.from('hr_sessions').select('*').eq('patient_id', patient.id).order('started_at', { ascending: false }).limit(6),
        // Block 3.11: activity the strap detected on its own. Unreviewed rows
        // only — a reviewed one has already become (or been excluded from) the
        // exercise sessions above, so showing it again would double-count it to
        // the eye even though it does not in the data.
        supabase.from('detected_sessions').select('*').eq('patient_id', patient.id)
          .eq('review', 'new').order('started_at', { ascending: false }).limit(10),
      ]);
      setData({ vitals: vt || [], sessions: ss || [], logs: lg || [], strap: hs || [], detected: ds || [] });
    })();
  }, [patient.id]);

  const medTone = (s) => (s === 'taken' ? 'good' : s === 'skipped' ? 'warn' : 'alert');

  /**
   * Delete a detection or a whole wear (MIGRATION 2026-08-20 (B)).
   *
   * Chains .select('id') and checks what came back rather than assuming. A
   * DELETE that matches no RLS policy is reported by PostgREST as a SUCCESS
   * with zero rows affected, so an optimistic UI would strike the row off the
   * screen, the doctor would believe it gone, and it would still be there on
   * the next load. This distinguishes "deleted" from "the database refused",
   * and only touches local state on proof.
   */
  const [deleting, setDeleting] = useState(null);
  const [deleteError, setDeleteError] = useState(null);

  const removeRow = async (table, id, key) => {
    setDeleteError(null);
    setDeleting(id);
    try {
      const { data: gone, error } = await supabase.from(table).delete().eq('id', id).select('id');
      if (error) throw error;
      if (!gone || gone.length === 0) {
        setDeleteError(t('manage.deleteRefused'));
        return;
      }
      setData(d => ({ ...d, [key]: d[key].filter(r => r.id !== id) }));
      // A deleted wear may have been the one open in the report pane.
      setReport(r => (r && r.id === id ? null : r));
    } catch (e) {
      setDeleteError(humaneError(e));
    } finally {
      setDeleting(null);
    }
  };

  // Confirming a detection promotes it to a real exercise session; rejecting
  // keeps the row (the detector must stay auditable against what it got wrong)
  // but excludes it from every clinical surface.
  //
  // Done through an RPC rather than two client writes, for two reasons. It has
  // to be atomic — a session created without the detection being marked, or the
  // reverse, is a mess nobody would notice. And a doctor CANNOT insert into
  // exercise_sessions at all: es_doctor_select grants SELECT only, so the
  // straightforward client-side version would be refused by RLS and, if the
  // error were ignored, would mark the detection confirmed with nothing behind
  // it. The function authorises the caller explicitly instead.
  const reviewDetection = async (d, confirmed) => {
    setReviewing(d.id);
    try {
      const { error } = await supabase.rpc('app_review_detected_session', {
        p_id: d.id,
        p_confirmed: confirmed,
      });
      // Surface the failure instead of optimistically removing the row: a
      // review that silently did nothing is the worst outcome here, because the
      // reviewer walks away believing they answered.
      if (error) { setReviewError(humaneError(error)); return; }
      setReviewError(null);
      setData(prev => ({ ...prev, detected: prev.detected.filter(x => x.id !== d.id) }));
    } finally {
      setReviewing(null);
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <Panel title={t('manage.recentVitals')}>
        {data.vitals.length === 0 ? <EmptyText text={t('manage.noActivity')} /> : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 7 }}>
            {data.vitals.map(v => (
              <div key={v.id} style={{ display: 'flex', justifyContent: 'space-between', gap: 10, fontSize: 12.5, borderBottom: '1px solid var(--border)', paddingBottom: 6 }}>
                <span style={{ color: 'var(--text-muted)', minWidth: 96, flexShrink: 0 }}>{new Date(v.recorded_at).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' })}</span>
                <span style={{ flex: 1, textAlign: 'right' }}>{vitalsLine(v)}</span>
              </div>
            ))}
          </div>
        )}
      </Panel>

      <Panel title={t('manage.exerciseSessions')}>
        {data.sessions.length === 0 ? <EmptyText text={t('manage.noActivity')} /> : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 9 }}>
            {data.sessions.map(s => {
              const sy = SYMPTOMS.filter(([k]) => s[k]).map(([, key]) => t(key));
              return (
                <div key={s.id} style={{ fontSize: 12.5, borderBottom: '1px solid var(--border)', paddingBottom: 7 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8 }}>
                    <span style={{ color: 'var(--text-muted)' }}>{new Date(s.recorded_at).toLocaleDateString()}</span>
                    <span>{[s.duration_min ? `${s.duration_min} min` : null, s.distance_meters ? `${Math.round(s.distance_meters)} m` : null, s.heart_rate_avg ? `${s.heart_rate_avg} bpm` : null].filter(Boolean).join(' · ') || '—'}</span>
                  </div>
                  {sy.length > 0 && (
                    <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginTop: 5 }}>
                      {sy.map(label => <Badge key={label} tone="alert">{label}</Badge>)}
                    </div>
                  )}
                  {s.notes && <div style={{ color: 'var(--text-secondary)', marginTop: 4 }}>{s.notes}</div>}
                </div>
              );
            })}
          </div>
        )}
      </Panel>

      {/* Block 3.11 — activity the strap detected without anyone pressing a
          button. Deliberately its own panel, ABOVE the exercise sessions it can
          become: these are candidates, not results, and merging them into the
          session list would let an unreviewed guess read as a performed session. */}
      {data.detected.length > 0 && (
        <Panel title={t('manage.detectedTitle')}>
          <div style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 9 }}>
            {t('manage.detectedHint')}
          </div>
          {reviewError && (
            <div style={{ fontSize: 12, color: 'var(--danger)', marginBottom: 9 }}>{reviewError}</div>
          )}
          {deleteError && (
            <div style={{ fontSize: 12, color: 'var(--danger)', marginBottom: 9 }}>{deleteError}</div>
          )}
          <div style={{ display: 'flex', flexDirection: 'column', gap: 11 }}>
            {data.detected.map(d => (
              <div key={d.id} style={{ fontSize: 12.5, borderBottom: '1px solid var(--border)', paddingBottom: 9 }}>
                <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8, flexWrap: 'wrap' }}>
                  <span style={{ color: 'var(--text-muted)' }}>
                    {new Date(d.started_at).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' })}
                  </span>
                  <span>
                    {[
                      `${d.duration_min} min`,
                      d.hr_mean ? `avg ${d.hr_mean} bpm` : null,
                      d.hr_peak ? `peak ${d.hr_peak} bpm` : null,
                      // Null means the recovery window was unusable (the patient
                      // did not actually stop), NOT that recovery was poor — so it
                      // renders as absent rather than as a dash or a zero.
                      d.hrr_bpm != null ? `recovery −${d.hrr_bpm} bpm @${d.hrr_window_s}s` : null,
                    ].filter(Boolean).join(' · ')}
                  </span>
                </div>
                {/* Every detection states the rule that produced it (BLOCK3 §6).
                    A clinician being asked to confirm a guess is owed the guess's
                    basis, and the schema enforces the rule being present. */}
                <div style={{ color: 'var(--text-secondary)', marginTop: 5, fontSize: 11.5 }}>{d.rule}</div>
                {d.hrr_rule && <div style={{ color: 'var(--text-muted)', marginTop: 3, fontSize: 11 }}>{d.hrr_rule}</div>}
                <div style={{ display: 'flex', gap: 8, marginTop: 8 }}>
                  <Button size="sm" disabled={reviewing === d.id} onClick={() => reviewDetection(d, true)}>
                    {t('manage.detectedConfirm')}
                  </Button>
                  <Button size="sm" variant="ghost" disabled={reviewing === d.id} onClick={() => reviewDetection(d, false)}>
                    {t('manage.detectedReject')}
                  </Button>
                  {/* Reject KEEPS the row so the detector stays auditable against
                      what it got wrong; delete removes it outright. Two different
                      acts, so two different buttons. */}
                  <Button
                    size="sm" variant="danger"
                    disabled={deleting === d.id || reviewing === d.id}
                    onClick={() => {
                      if (!window.confirm(t('manage.deleteDetectedConfirm'))) return;
                      removeRow('detected_sessions', d.id, 'detected');
                    }}
                  >
                    {deleting === d.id ? t('manage.deleting') : t('manage.delete')}
                  </Button>
                </div>
              </div>
            ))}
          </div>
        </Panel>
      )}

      <Panel title={t('manage.strapSessions')}>
        {deleteError && (
          <div style={{ fontSize: 12, color: 'var(--danger)', marginBottom: 9 }}>{deleteError}</div>
        )}
        {data.strap.length === 0 ? <EmptyText text={t('manage.strapNone')} /> : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 9 }}>
            {/* A continuous wear and an exercise session are different artefacts and
                get different surfaces: the exercise row is the Block 2 summary +
                HR curve (unchanged), a continuous wear opens the full report —
                envelope, tachogram, activity, Poincaré, segments, waveform. */}
            {data.strap.map(s => {
              const onDelete = () => {
                // Names the cascade in the prompt. "Delete this recording" hides
                // that the rollups, features, segments and waveform go too, and
                // that any in-zone figure computed from it will change.
                if (!window.confirm(t('manage.deleteWearConfirm'))) return;
                removeRow('hr_sessions', s.id, 'strap');
              };
              return s.continuous
                ? <ContinuousWearRow key={s.id} s={s} patient={patient} t={t}
                    onOpen={() => setReport(s)} onDelete={onDelete} deleting={deleting === s.id} />
                : <StrapSessionRow key={s.id} s={s} t={t}
                    onDelete={onDelete} deleting={deleting === s.id} />;
            })}
          </div>
        )}
      </Panel>

      {report && (
        <Panel title="Recording report">
          <WearReport session={report} patient={patient} onClose={() => setReport(null)} />
        </Panel>
      )}

      <Panel title={t('manage.adherence')}>
        {data.logs.length === 0 ? <EmptyText text={t('manage.noActivity')} /> : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            {data.logs.map(l => (
              <div key={l.id} style={{ display: 'flex', justifyContent: 'space-between', gap: 10, alignItems: 'center', fontSize: 12.5 }}>
                <span style={{ flex: 1, minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{l.medications?.name || `#${l.medication_id}`}</span>
                <Badge tone={medTone(l.status)}>{t(`manage.med_${l.status}`)}</Badge>
                <span style={{ color: 'var(--text-muted)', minWidth: 96, textAlign: 'right', flexShrink: 0 }}>{new Date(l.taken_at).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' })}</span>
              </div>
            ))}
          </div>
        )}
      </Panel>
    </div>
  );
}

/** A continuous (all-day) wear. Summarised into per-minute rollups rather than
    row-per-second samples, so the row shows what the summary knows and defers the
    detail to the full report. */
function ContinuousWearRow({ s, t, onOpen, onDelete, deleting }) {
  const start = new Date(s.started_at);
  const hours = s.ended_at ? ((new Date(s.ended_at) - start) / 3600000).toFixed(1) : null;
  return (
    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10, fontSize: 12.5, borderBottom: '1px solid var(--border)', paddingBottom: 7 }}>
      <div>
        <div style={{ fontWeight: 600, color: 'var(--text)' }}>
          {start.toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })}
          {hours ? ` · ${hours} h` : ''}
        </div>
        <div style={{ color: 'var(--text-muted)', marginTop: 2 }}>
          Continuous recording
          {s.hr_avg != null ? ` · avg ${Math.round(s.hr_avg)} bpm` : ''}
          {s.artefact_pct != null ? ` · ${Number(s.artefact_pct).toFixed(1)}% corrected` : ''}
        </div>
      </div>
      <button onClick={onOpen} style={{
        fontSize: 12, padding: '5px 11px', borderRadius: 8, cursor: 'pointer',
        border: '1px solid var(--border)', background: 'var(--surface-alt)',
        color: 'var(--text)', fontFamily: 'var(--font-sans)', flexShrink: 0,
      }}>Open report</button>
      {onDelete && (
        <button onClick={onDelete} disabled={deleting} style={{
          fontSize: 12, padding: '5px 11px', borderRadius: 8, cursor: 'pointer',
          border: '1px solid var(--border)', background: 'var(--surface-alt)',
          color: 'var(--danger)', fontFamily: 'var(--font-sans)', flexShrink: 0,
        }}>{deleting ? t('manage.deleting') : t('manage.delete')}</button>
      )}
    </div>
  );
}

/** One synced chest-strap session: summary line + an on-demand HR curve
    rebuilt from hr_samples (paged reads — PostgREST caps a request at 1000
    rows — then downsampled to ≤240 points for the SVG). Numbers only; no
    clinical verdicts (standing rule #1). */
/**
 * The beat-by-beat heart-rate curve of one strap session, from `hr_samples`.
 *
 * Shared by the activity feed and by a functional test's strap link so both draw
 * the same curve from the same source. Returns null when the session holds no
 * samples, which the callers render as "nothing recorded" rather than an empty
 * chart frame.
 *
 * Note this reads `hr_samples`, NOT `hr_minute_rollups`: a short session stores
 * a row per second, and only a continuous all-day wear is summarised into
 * minute rollups. Reading rollups here would draw an empty chart for every
 * exercise and test session.
 */
async function loadSessionCurve(s, t) {
  const rows = [];
  for (let page = 0; page < 6; page++) {
    const { data, error } = await supabase.from('hr_samples')
      .select('seq, t, hr').eq('session_id', s.id)
      .order('seq', { ascending: true }).range(page * 1000, page * 1000 + 999);
    if (error || !data?.length) break;
    rows.push(...data);
    if (data.length < 1000) break;
  }
  if (rows.length === 0) return null;
  const t0 = new Date(rows[0].t).getTime();
  const stride = Math.max(1, Math.ceil(rows.length / 240));
  const points = rows.filter((_, i) => i % stride === 0).map(r => {
    const sec = Math.max(0, Math.round((new Date(r.t).getTime() - t0) / 1000));
    return { x: `${Math.floor(sec / 60)}:${String(sec % 60).padStart(2, '0')}`, y: r.hr };
  });
  return {
    type: 'line',
    title: t('manage.strapCurveTitle', { date: new Date(s.started_at).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }) }),
    y_label: 'bpm',
    series: [{ name: 'HR', points }],
  };
}

function StrapSessionRow({ s, t, onDelete, deleting }) {
  const [open, setOpen] = useState(false);
  const [spec, setSpec] = useState(null);
  const [loading, setLoading] = useState(false);

  const durMin = s.started_at && s.ended_at
    ? Math.max(1, Math.round((new Date(s.ended_at).getTime() - new Date(s.started_at).getTime()) / 60000))
    : null;
  const inZonePct = s.in_zone_sec != null && durMin
    ? Math.min(100, Math.round((s.in_zone_sec / (durMin * 60)) * 100))
    : null;
  const ctxLabel = ['exercise', 'rest', 'study', 'test', 'ambulatory', 'research'].includes(s.context) ? t(`manage.ctx_${s.context}`) : s.context;

  const toggle = async () => {
    if (open) return setOpen(false);
    setOpen(true);
    if (spec || loading) return;
    setLoading(true);
    try {
      setSpec(await loadSessionCurve(s, t));
    } finally {
      setLoading(false);
    }
  };

  return (
    <div style={{ fontSize: 12.5, borderBottom: '1px solid var(--border)', paddingBottom: 7 }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
        <span style={{ color: 'var(--text-muted)' }}>{new Date(s.started_at).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' })}</span>
        <Badge tone={s.context === 'exercise' ? 'good' : undefined}>{ctxLabel}</Badge>
        <span style={{ flex: 1, textAlign: 'right' }}>
          {[
            durMin ? t('manage.strapMinutes', { n: durMin }) : null,
            s.hr_avg != null && s.hr_max != null ? t('manage.strapAvgMax', { avg: Math.round(s.hr_avg), max: s.hr_max }) : null,
          ].filter(Boolean).join(' · ') || '—'}
        </span>
      </div>
      <div style={{ display: 'flex', gap: 10, alignItems: 'center', marginTop: 4, flexWrap: 'wrap', color: 'var(--text-secondary)' }}>
        {s.target_low != null && s.target_high != null && <span>{t('manage.strapZone', { lo: s.target_low, hi: s.target_high })}</span>}
        {inZonePct != null && <span>{t('manage.strapInZone', { pct: inZonePct })}</span>}
        {s.hrr_1min != null && <span>{t('manage.strapHrr', { n: s.hrr_1min })}</span>}
        {s.device_name && <span style={{ color: 'var(--text-muted)' }}>{s.device_name}</span>}
        <button onClick={toggle} style={{ ...linkBtn, padding: 0, marginLeft: 'auto' }}>
          {open ? t('manage.strapHideCurve') : t('manage.strapShowCurve')}
        </button>
        {onDelete && (
          <button onClick={onDelete} disabled={deleting}
            style={{ ...linkBtn, padding: 0, color: 'var(--danger)' }}>
            {deleting ? t('manage.deleting') : t('manage.delete')}
          </button>
        )}
      </div>
      {open && (
        loading
          ? <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 6 }}>{t('common.loading')}</div>
          : spec
            ? <TrendChart spec={spec} />
            : <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 6 }}>{t('manage.strapSamples', { n: 0 })}</div>
      )}
    </div>
  );
}

function vitalsLine(v) {
  const parts = [];
  if (v.heart_rate != null) parts.push(`HR ${v.heart_rate}`);
  if (v.systolic_bp != null || v.diastolic_bp != null) parts.push(`BP ${v.systolic_bp ?? '—'}/${v.diastolic_bp ?? '—'}`);
  if (v.o2_saturation != null) parts.push(`SpO₂ ${v.o2_saturation}%`);
  if (v.respiratory_rate != null) parts.push(`RR ${v.respiratory_rate}`);
  if (v.temperature != null) parts.push(`T ${v.temperature}°`);
  if (v.blood_glucose != null) parts.push(`Glu ${v.blood_glucose}`);
  if (v.weight != null) parts.push(`Wt ${v.weight}`);
  return parts.join('  ·  ') || '—';
}

function AlertBanner({ alerts, t }) {
  const critical = alerts.some(a => a.severity === 'emergency' || a.severity === 'critical');
  const accent = critical ? 'var(--danger)' : 'var(--warning)';
  return (
    <div style={{ border: `1.5px solid ${accent}`, background: `color-mix(in srgb, ${accent} 10%, transparent)`, borderRadius: 14, padding: 14 }}>
      <div style={{ fontSize: 11, fontWeight: 800, color: accent, textTransform: 'uppercase', letterSpacing: 0.4, marginBottom: 9 }}>{t('manage.activeAlerts')}</div>
      <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
        {alerts.map(a => (
          <div key={a.id} style={{ display: 'flex', gap: 9, alignItems: 'baseline', fontSize: 13, flexWrap: 'wrap' }}>
            <Badge tone={a.severity === 'emergency' || a.severity === 'critical' ? 'alert' : 'warn'}>{t(`alertRule.severity_${a.severity}`)}</Badge>
            <span style={{ flex: 1, minWidth: 140, color: 'var(--text)' }}>{localizeAlert(a, t)}</span>
            <span style={{ fontSize: 11, color: 'var(--text-muted)' }}>{new Date(a.created_at).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' })}</span>
          </div>
        ))}
      </div>
    </div>
  );
}

function VitalCell({ label, value, unit }) {
  return (
    <div>
      <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>{label}</div>
      <div style={{ fontSize: 15, fontWeight: 700 }}>{value}{unit ? <span style={{ fontSize: 11, fontWeight: 500, color: 'var(--text-muted)', marginLeft: 3 }}>{unit}</span> : null}</div>
    </div>
  );
}

function Stat({ label, value, unit, wide }) {
  return (
    <div style={{ padding: 14, borderRadius: 14, border: '1px solid var(--border)', background: 'var(--bg-subtle)', gridColumn: wide ? 'span 2' : undefined }}>
      <div style={{ fontSize: 11, fontWeight: 600, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4 }}>{label}</div>
      <div style={{ fontSize: 18, fontWeight: 700, marginTop: 4 }}>{value}{unit ? <span style={{ fontSize: 12, color: 'var(--text-muted)', marginLeft: 4 }}>{unit}</span> : null}</div>
    </div>
  );
}

function ConsultPane({ patient, doctorId, onDone }) {
  const { t } = useI18n();
  const [form, setForm] = useState({ date: '', time: '', type: 'video' });
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');

  const save = async () => {
    setMsg('');
    if (!form.date || !form.time) return setMsg(t('manage.pickDateTime'));
    setSaving(true);
    const scheduledAt = new Date(`${form.date}T${form.time}`).toISOString();
    const { error } = await supabase.from('consultations').insert({
      doctor_id: doctorId, patient_id: patient.id,
      scheduled_at: scheduledAt, consultation_type: form.type, status: 'scheduled',
    });
    setSaving(false);
    if (error) return setMsg(humaneError(error));
    setMsg(t('manage.scheduledOk')); setForm({ date: '', time: '', type: 'video' }); onDone?.();
  };

  return (
    <div>
      <p style={{ fontSize: 13, color: 'var(--text-secondary)', marginBottom: 12 }}>{t('manage.scheduleWith', { name: patient.name })}</p>
      <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 12, marginBottom: 12 }}>
        <Input label={t('common.date')} type="date" value={form.date} onChange={e => setForm(f => ({ ...f, date: e.target.value }))} />
        <Input label={t('common.time')} type="time" value={form.time} onChange={e => setForm(f => ({ ...f, time: e.target.value }))} />
      </div>
      <Select label={t('manage.tabSchedule')} value={form.type} onChange={e => setForm(f => ({ ...f, type: e.target.value }))}
        options={[{ value: 'video', label: t('manage.typeVideo') }, { value: 'in_person', label: t('manage.typeInPerson') }, { value: 'chat', label: t('manage.typeChat') }]} />
      {msg && <Note text={msg} />}
      <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 14 }}>
        <Button onClick={save} disabled={saving}>{saving ? t('manage.scheduling') : t('manage.schedule')}</Button>
      </div>
    </div>
  );
}

function MedicationPane({ patient, doctorId, onDone }) {
  const { t } = useI18n();
  const [meds, setMeds] = useState([]);
  const [form, setForm] = useState({ name: '', dosage: '', frequency: 'Daily', time_of_day: '', category: '' });
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');

  const refresh = async () => {
    const { data } = await supabase.from('medications').select('*').eq('patient_id', patient.id).order('created_at', { ascending: false });
    setMeds(data || []);
  };
  useEffect(() => { refresh(); }, [patient.id]);

  const add = async () => {
    setMsg('');
    if (!form.name.trim() || !form.dosage.trim()) return setMsg(t('manage.nameDosageRequired'));
    setSaving(true);
    const { error } = await supabase.from('medications').insert({
      patient_id: patient.id, prescribed_by: doctorId,
      name: form.name.trim(), dosage: form.dosage.trim(),
      frequency: form.frequency, time_of_day: form.time_of_day || null,
      category: form.category || null, active: true,
      start_date: new Date().toISOString().slice(0, 10),
    });
    setSaving(false);
    if (error) return setMsg(humaneError(error));
    setForm({ name: '', dosage: '', frequency: 'Daily', time_of_day: '', category: '' });
    await refresh(); onDone?.();
  };

  const toggle = async (id, active) => {
    await supabase.from('medications').update({ active: !active }).eq('id', id);
    refresh();
  };

  return (
    <div>
      <h4 style={{ fontSize: 14, fontWeight: 700, marginBottom: 10 }}>{t('manage.prescribeMedication')}</h4>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(2, 1fr)', gap: 10 }}>
        <Input label={t('manage.drugName')} placeholder={t('manage.drugNamePh')} value={form.name} onChange={e => setForm(f => ({ ...f, name: e.target.value }))} />
        <Input label={t('manage.dosage')} placeholder={t('manage.dosagePh')} value={form.dosage} onChange={e => setForm(f => ({ ...f, dosage: e.target.value }))} />
        <Select label={t('manage.frequency')} value={form.frequency} onChange={e => setForm(f => ({ ...f, frequency: e.target.value }))}
          options={freqOptions(t)} />
        <Input label={t('manage.timeOfDay')} placeholder={t('manage.timeOfDayPh')} value={form.time_of_day} onChange={e => setForm(f => ({ ...f, time_of_day: e.target.value }))} />
        <Input label={t('manage.category')} placeholder={t('manage.categoryPh')} value={form.category} onChange={e => setForm(f => ({ ...f, category: e.target.value }))} />
      </div>
      {msg && <Note text={msg} />}
      <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 10 }}>
        <Button onClick={add} disabled={saving}>{saving ? t('common.saving') : t('manage.prescribe')}</Button>
      </div>

      <div style={{ borderTop: '1px solid var(--border)', margin: '18px 0 12px' }} />
      <h4 style={{ fontSize: 14, fontWeight: 700, marginBottom: 10 }}>{t('manage.currentMeds', { n: meds.length })}</h4>
      {meds.length === 0 ? (
        <EmptyText text={t('manage.noMedsShort')} />
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          {meds.map(m => (
            <div key={m.id} style={{ display: 'flex', gap: 10, padding: 10, border: '1px solid var(--border)', borderRadius: 10, background: 'var(--surface)', alignItems: 'center' }}>
              <div style={{ flex: 1 }}>
                <div style={{ fontWeight: 600, fontSize: 14 }}>{m.name} <span style={{ color: 'var(--text-muted)', fontWeight: 500 }}>· {m.dosage}</span></div>
                <div style={{ fontSize: 12, color: 'var(--text-secondary)' }}>{freqLabel(m.frequency, t)}{m.time_of_day ? ` ${t('manage.atTime', { time: m.time_of_day })}` : ''}{m.category ? ` · ${m.category}` : ''}</div>
              </div>
              <Badge color={m.active ? 'green' : 'gray'}>{m.active ? t('manage.active') : t('manage.stopped')}</Badge>
              <button onClick={() => toggle(m.id, m.active)} style={linkBtn}>{m.active ? t('manage.stop') : t('manage.resume')}</button>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

function DietPane({ patient, doctorId, onDone }) {
  const { t } = useI18n();
  const [items, setItems] = useState([]);
  const [form, setForm] = useState({ food_name: '', calories: '', nutrients: '', meal_time: 'breakfast', notes: '' });
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');

  const refresh = async () => {
    const { data } = await supabase.from('diet_recommendations').select('*').eq('patient_id', patient.id).order('created_at', { ascending: false });
    setItems(data || []);
  };
  useEffect(() => { refresh(); }, [patient.id]);

  const add = async () => {
    setMsg('');
    if (!form.food_name.trim()) return setMsg(t('manage.foodRequired'));
    setSaving(true);
    const { error } = await supabase.from('diet_recommendations').insert({
      patient_id: patient.id, prescribed_by: doctorId,
      food_name: form.food_name.trim(),
      calories: form.calories ? parseInt(form.calories, 10) : null,
      nutrients: form.nutrients || null, meal_time: form.meal_time, notes: form.notes || null,
    });
    setSaving(false);
    if (error) return setMsg(humaneError(error));
    setForm({ food_name: '', calories: '', nutrients: '', meal_time: 'breakfast', notes: '' });
    refresh(); onDone?.();
  };

  const remove = async (id) => { await supabase.from('diet_recommendations').delete().eq('id', id); refresh(); };

  return (
    <div>
      <h4 style={{ fontSize: 14, fontWeight: 700, marginBottom: 10 }}>{t('manage.recommendDiet')}</h4>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(2, 1fr)', gap: 10 }}>
        <Input label={t('manage.food')} placeholder={t('manage.foodPh')} value={form.food_name} onChange={e => setForm(f => ({ ...f, food_name: e.target.value }))} />
        <Input label={t('manage.calories')} type="number" placeholder={t('manage.caloriesPh')} value={form.calories} onChange={e => setForm(f => ({ ...f, calories: e.target.value }))} />
        <Select label={t('manage.meal')} value={form.meal_time} onChange={e => setForm(f => ({ ...f, meal_time: e.target.value }))}
          options={mealOptions(t)} />
        <Input label={t('manage.nutrients')} placeholder={t('manage.nutrientsPh')} value={form.nutrients} onChange={e => setForm(f => ({ ...f, nutrients: e.target.value }))} />
        <Input label={t('manage.notes')} placeholder={t('manage.notesDietPh')} value={form.notes} onChange={e => setForm(f => ({ ...f, notes: e.target.value }))} containerStyle={{ gridColumn: 'span 2' }} />
      </div>
      {msg && <Note text={msg} />}
      <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 10 }}>
        <Button onClick={add} disabled={saving}>{saving ? t('common.saving') : t('manage.addToPlan')}</Button>
      </div>

      <div style={{ borderTop: '1px solid var(--border)', margin: '18px 0 12px' }} />
      <h4 style={{ fontSize: 14, fontWeight: 700, marginBottom: 10 }}>{t('manage.currentDiet', { n: items.length })}</h4>
      {items.length === 0 ? (
        <EmptyText text={t('manage.noDiet')} />
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          {items.map(d => (
            <div key={d.id} style={{ display: 'flex', gap: 10, padding: 10, border: '1px solid var(--border)', borderRadius: 10, background: 'var(--surface)', alignItems: 'center' }}>
              <div style={{ flex: 1 }}>
                <div style={{ fontWeight: 600, fontSize: 14 }}>{d.food_name} <span style={{ color: 'var(--text-muted)', fontWeight: 500 }}>· {mealLabel(d.meal_time, t)}</span></div>
                <div style={{ fontSize: 12, color: 'var(--text-secondary)' }}>{d.calories ? t('manage.kcal', { n: d.calories }) : '—'}{d.nutrients ? ` · ${d.nutrients}` : ''}{d.notes ? ` · ${d.notes}` : ''}</div>
              </div>
              <button onClick={() => remove(d.id)} style={{ ...linkBtn, color: 'var(--danger)' }}>{t('manage.remove')}</button>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

/** Assignment and results are now SEPARATE (IMPROVEMENTS E1 leftover):
    assigning puts the test on the patient's rehab program via
    rehab_functional_tests (auto-creating the program, same as the exercise
    prescription flow), while functional_test_reports only ever receives rows
    WITH a result — so the measurement dataset is no longer polluted with
    empty doctor-assignment rows. */
function TestPane({ patient, doctorId, onDone }) {
  const { t } = useI18n();
  const [tests, setTests] = useState([]);
  const [assigned, setAssigned] = useState([]);
  const [reports, setReports] = useState([]);
  const [assignId, setAssignId] = useState('');
  const [form, setForm] = useState({ test_id: '', result_value: '', result_unit: '', notes: '' });
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');
  const [assignMsg, setAssignMsg] = useState('');

  const loadTests = async () => {
    const { data } = await supabase.from('functional_tests').select('*').order('created_at', { ascending: false });
    setTests(data || []);
  };
  const [assignDue, setAssignDue] = useState('');

  const loadAssigned = async () => {
    const { data: pps } = await supabase.from('patient_programs').select('program_id').eq('patient_id', patient.id);
    const programIds = (pps || []).map(p => p.program_id);
    if (programIds.length === 0) return setAssigned([]);
    const { data } = await supabase.from('rehab_functional_tests')
      .select('id, test_id, program_id, due_on, functional_tests(test_type, category)')
      .in('program_id', programIds);
    setAssigned(data || []);
  };
  const loadReports = async () => {
    const { data } = await supabase.from('functional_test_reports').select('*, functional_tests(test_type)').eq('patient_id', patient.id).order('recorded_at', { ascending: false }).limit(10);
    setReports(data || []);
  };
  useEffect(() => { loadTests(); loadAssigned(); loadReports(); }, [patient.id]);

  // Same auto-create pattern as DoctorExercisePrescription.ensureProgram.
  const ensureProgram = async () => {
    const { data: pps } = await supabase.from('patient_programs').select('program_id').eq('patient_id', patient.id).limit(1);
    if (pps?.[0]?.program_id) return pps[0].program_id;
    const { data: prog, error: progErr } = await supabase.from('rehab_programs').insert({
      doctor_id: doctorId,
      program_name: `Cardiac rehab — ${patient.name || `Patient #${patient.id}`}`,
      description: 'Auto-created at first prescription',
      duration_weeks: 12,
    }).select('id').single();
    if (progErr) throw progErr;
    const { error: ppErr } = await supabase.from('patient_programs').insert({
      patient_id: patient.id, program_id: prog.id,
      start_date: new Date().toISOString().slice(0, 10), status: 'active',
    });
    if (ppErr) throw ppErr;
    return prog.id;
  };

  const assign = async () => {
    setAssignMsg('');
    if (!assignId) return setAssignMsg(t('manage.pickTest'));
    if (assigned.some(a => String(a.test_id) === assignId)) return setAssignMsg(t('manage.alreadyAssigned'));
    setSaving(true);
    try {
      const programId = await ensureProgram();
      const { error } = await supabase.from('rehab_functional_tests').insert({
        program_id: programId, test_id: parseInt(assignId, 10),
        // Optional. No date is a valid assignment meaning "at the next
        // opportunity": the phone lists it but schedules no reminder and never
        // calls it overdue.
        due_on: assignDue || null,
      });
      if (error) throw error;
      setAssignId(''); setAssignDue('');
      setAssignMsg(t('manage.assignedOk'));
      await loadAssigned(); onDone?.();
    } catch (e) {
      setAssignMsg(humaneError(e));
    } finally {
      setSaving(false);
    }
  };

  const unassign = async (id) => {
    await supabase.from('rehab_functional_tests').delete().eq('id', id);
    loadAssigned();
  };

  const record = async () => {
    setMsg('');
    if (!form.test_id) return setMsg(t('manage.pickTest'));
    if (form.result_value === '' || !Number.isFinite(parseFloat(form.result_value))) return setMsg(t('manage.resultRequired'));
    setSaving(true);
    const { error } = await supabase.from('functional_test_reports').insert({
      patient_id: patient.id,
      test_id: parseInt(form.test_id, 10),
      result_value: parseFloat(form.result_value),
      result_unit: form.result_unit || null,
      notes: form.notes || null,
    });
    setSaving(false);
    if (error) return setMsg(humaneError(error));
    setMsg(t('manage.recordedOk'));
    setForm({ test_id: '', result_value: '', result_unit: '', notes: '' });
    loadReports(); onDone?.();
  };

  const testOptions = [{ value: '', label: t('manage.selectEllipsis') }, ...tests.map(x => ({ value: String(x.id), label: `${x.test_type} (${x.category || '—'})` }))];

  return (
    <div>
      <h4 style={{ fontSize: 14, fontWeight: 700, marginBottom: 4 }}>{t('manage.assignTest')}</h4>
      <p style={{ fontSize: 12, color: 'var(--text-secondary)', marginBottom: 10 }}>{t('manage.assignHint')}</p>
      <div style={{ display: 'flex', gap: 10, alignItems: 'flex-end' }}>
        <div style={{ flex: 1 }}>
          <Select label={t('manage.test')} value={assignId} onChange={e => setAssignId(e.target.value)} options={testOptions} />
        </div>
        <div style={{ width: 170 }}>
          <Input type="date" label={t('manage.dueOn')} value={assignDue}
                 onChange={e => setAssignDue(e.target.value)} />
        </div>
        <Button onClick={assign} disabled={saving}>{saving ? t('common.saving') : t('manage.assignTest')}</Button>
      </div>
      {assignMsg && <Note text={assignMsg} />}
      {assigned.length > 0 && (
        <>
          <h4 style={{ fontSize: 13, fontWeight: 700, margin: '14px 0 8px' }}>{t('manage.assignedProgramTests', { n: assigned.length })}</h4>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            {assigned.map(a => (
              <div key={a.id} style={{ display: 'flex', gap: 10, alignItems: 'center', padding: '8px 10px', border: '1px solid var(--border)', borderRadius: 10, background: 'var(--surface)', fontSize: 13 }}>
                <span style={{ flex: 1, fontWeight: 600 }}>{a.functional_tests?.test_type || `Test #${a.test_id}`}</span>
                <span style={{ fontSize: 12, color: 'var(--text-muted)' }}>{a.functional_tests?.category || ''}</span>
                {/* No due date is not "overdue" and not an error: it renders as
                    nothing at all, matching how the phone treats it. */}
                {a.due_on && (
                  <span style={{ fontSize: 12, color: 'var(--text-secondary)' }}>
                    {t('manage.dueOn')}: {new Date(a.due_on).toLocaleDateString()}
                  </span>
                )}
                <button onClick={() => unassign(a.id)} style={{ ...linkBtn, color: 'var(--danger)' }}>{t('manage.unassign')}</button>
              </div>
            ))}
          </div>
        </>
      )}

      <div style={{ borderTop: '1px solid var(--border)', margin: '18px 0 12px' }} />
      <h4 style={{ fontSize: 14, fontWeight: 700, marginBottom: 10 }}>{t('manage.recordResult')}</h4>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(2, 1fr)', gap: 10 }}>
        <Select label={t('manage.test')} value={form.test_id} onChange={e => setForm(f => ({ ...f, test_id: e.target.value }))} options={testOptions} />
        <Input label={t('manage.resultValue')} type="number" placeholder="420" value={form.result_value} onChange={e => setForm(f => ({ ...f, result_value: e.target.value }))} />
        <Input label={t('manage.resultUnit')} placeholder={t('manage.resultUnitPh')} value={form.result_unit} onChange={e => setForm(f => ({ ...f, result_unit: e.target.value }))} />
        <Input label={t('manage.notes')} placeholder={t('manage.notesTestPh')} value={form.notes} onChange={e => setForm(f => ({ ...f, notes: e.target.value }))} />
      </div>
      {msg && <Note text={msg} />}
      <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 10 }}>
        <Button onClick={record} disabled={saving}>{saving ? t('common.saving') : t('common.save')}</Button>
      </div>

      <div style={{ borderTop: '1px solid var(--border)', margin: '18px 0 12px' }} />
      <h4 style={{ fontSize: 14, fontWeight: 700, marginBottom: 10 }}>{t('manage.recentReports', { n: reports.length })}</h4>
      {reports.length === 0 ? <EmptyText text={t('manage.noReports')} /> : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          {reports.map(r => <TestReportRow key={r.id} r={r} patient={patient} t={t} />)}
        </div>
      )}
    </div>
  );
}

/**
 * One completed functional test, with a route to the strap recording taken
 * while it ran.
 *
 * ### What was missing
 * The row used to show the test name, the value and the date. The heart-rate
 * response was already being written by the phone — as prose into `notes`, and
 * as `peak_hr`/`mean_hr` into `test_results.secondary` — and none of it was
 * rendered anywhere. So a 6MWT read "412 m" and a doctor had no way to learn
 * what that distance cost the patient, which is the half the effort is judged
 * on. The notes are shown now, and MIGRATION 2026-08-20's `hr_session_id`
 * opens the recording itself: tachogram, R-R, activity, waveform.
 *
 * ### Why a miss is not an error
 * The link is a soft reference by design (no FK — see the migration note): the
 * result is inserted when the test ends, the session uploads later. A lookup
 * that finds nothing therefore means "not uploaded yet", and says so. Calling
 * that a failure would train a doctor to distrust a link that is merely early.
 */
function TestReportRow({ r, patient, t }) {
  const [open, setOpen] = useState(false);
  const [session, setSession] = useState(null);
  const [spec, setSpec] = useState(null);
  const [state, setState] = useState('idle');   // idle | loading | ready | absent | error

  const toggle = async () => {
    if (open) return setOpen(false);
    setOpen(true);
    if (state !== 'idle') return;
    setState('loading');
    const { data, error } = await supabase.from('hr_sessions')
      .select('*').eq('id', r.hr_session_id).maybeSingle();
    if (error) return setState('error');
    if (!data) return setState('absent');
    setSession(data);
    // Which surface depends on what the session actually holds. A continuous
    // wear has minute rollups, features, segments and waveform chunks, which is
    // what WearReport reads. A session opened just for the test has a row per
    // second in hr_samples and none of those, so WearReport would render an
    // empty report — success, and nothing on screen.
    if (!data.continuous) setSpec(await loadSessionCurve(data, t));
    setState('ready');
  };

  const durMin = session?.started_at && session?.ended_at
    ? Math.max(1, Math.round((new Date(session.ended_at).getTime() - new Date(session.started_at).getTime()) / 60000))
    : null;

  return (
    <div style={{ padding: 10, border: '1px solid var(--border)', borderRadius: 10, background: 'var(--surface)', fontSize: 13 }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 8 }}>
        <div style={{ minWidth: 0 }}>
          <div style={{ fontWeight: 600 }}>{r.functional_tests?.test_type || `Test #${r.test_id}`}</div>
          <div style={{ color: 'var(--text-secondary)', fontSize: 12 }}>
            {r.result_value ?? '—'} {r.result_unit || ''} · {new Date(r.recorded_at).toLocaleDateString()}
          </div>
          {r.notes && (
            <div style={{ color: 'var(--text-secondary)', fontSize: 12, marginTop: 4 }}>{r.notes}</div>
          )}
        </div>
        {r.hr_session_id && (
          <Button variant="ghost" onClick={toggle} style={{ flexShrink: 0 }}>
            {open ? t('manage.hideStrapData') : t('manage.viewStrapData')}
          </Button>
        )}
      </div>

      {open && (
        <div style={{ marginTop: 10 }}>
          {state === 'loading' && <EmptyText text={t('manage.loading')} />}
          {/* Recorded on the phone, not yet synced. Distinct from "no strap was
              worn", which is the absence of hr_session_id entirely. */}
          {state === 'absent' && <EmptyText text={t('manage.strapNotSynced')} />}
          {state === 'error' && <EmptyText text={t('manage.strapLoadFailed')} />}
          {state === 'ready' && session && (session.continuous ? (
            <WearReport session={session} patient={patient} onClose={() => setOpen(false)} />
          ) : (
            <div>
              <div style={{ fontSize: 12, color: 'var(--text-secondary)', marginBottom: 8 }}>
                {[
                  durMin ? t('manage.strapMinutes', { n: durMin }) : null,
                  session.hr_avg != null && session.hr_max != null
                    ? t('manage.strapAvgMax', { avg: Math.round(session.hr_avg), max: session.hr_max })
                    : null,
                  session.rr_count != null ? t('manage.strapSamples', { n: session.rr_count }) : null,
                ].filter(Boolean).join(' · ') || '—'}
              </div>
              {/* Null means the session carries no samples yet, which is a
                  different thing from a flat curve and must not draw as one. */}
              {spec ? <TrendChart spec={spec} /> : <EmptyText text={t('manage.strapNoSamples')} />}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

function RecordsPane({ patient }) {
  const { t } = useI18n();
  const [records, setRecords] = useState([]);
  const [ocrRec, setOcrRec] = useState(null);

  const refresh = async () => {
    const { data } = await supabase.from('medical_records').select('*').eq('patient_id', patient.id).order('uploaded_at', { ascending: false });
    setRecords(data || []);
  };
  useEffect(() => { refresh(); /* eslint-disable-next-line */ }, [patient.id]);

  if (records.length === 0) return <EmptyState icon={<IconDoc size={44} />} title={t('manage.noRecordsTitle')} description={t('manage.noRecordsDesc')} />;

  // PRIVATE bucket (A1): mint a short-lived signed URL per view.
  const openRecord = async (r) => {
    try {
      const url = await signedRecordUrl(r.file_url);
      if (url) window.open(url, '_blank', 'noopener');
    } catch { /* doctor lacks access or storage error — nothing to open */ }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
      {records.map(r => (
        <div key={r.id} style={{
          display: 'flex', gap: 10, padding: 12, border: '1px solid var(--border)', borderRadius: 12,
          background: 'var(--surface)', alignItems: 'center', flexWrap: 'wrap',
        }}>
          <div onClick={() => openRecord(r)} style={{ width: 40, height: 40, borderRadius: 11, background: 'var(--teal-light)', color: 'var(--accent-ink)', display: 'flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0, cursor: 'pointer' }}><IconDoc size={20} /></div>
          <div onClick={() => openRecord(r)} style={{ flex: 1, minWidth: 0, cursor: 'pointer' }}>
            <div style={{ fontWeight: 600, fontSize: 14, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>{r.file_name}</div>
            <div style={{ fontSize: 12, color: 'var(--text-secondary)' }}>{r.record_type || r.file_type || '—'} · {new Date(r.uploaded_at).toLocaleDateString()}</div>
          </div>
          {r.parse_approved
            ? <Badge color="green">{t('records.approvedTag')}</Badge>
            : r.ai_parsed && <Badge color="teal">{t('manage.aiParsed')}</Badge>}
          <Button size="sm" variant={r.ai_parsed ? 'soft' : 'outline'} onClick={() => setOcrRec(r)}>
            {r.ai_parsed ? t('records.viewAiData') : t('records.parseWithAi')}
          </Button>
        </div>
      ))}
      <ParsedRecordModal record={ocrRec} onClose={() => setOcrRec(null)} onChange={refresh} />
    </div>
  );
}

const linkBtn = { background: 'none', border: 'none', cursor: 'pointer', color: 'var(--teal)', fontWeight: 600, fontSize: 13, padding: '4px 6px' };

// Frequency/meal: the DB value stays the canonical English string; only the
// label shown to the user is localized. Exported so the doctor Medications page
// reuses the exact same mapping.
export const FREQ_VALUES = [
  ['Daily', 'manage.freqDaily'],
  ['Twice daily', 'manage.freqTwiceDaily'],
  ['Three times daily', 'manage.freqThriceDaily'],
  ['Weekly', 'manage.freqWeekly'],
  ['As needed', 'manage.freqAsNeeded'],
];
export const MEAL_VALUES = [
  ['breakfast', 'manage.mealBreakfast'],
  ['lunch', 'manage.mealLunch'],
  ['dinner', 'manage.mealDinner'],
  ['snack', 'manage.mealSnack'],
];
export const freqOptions = (t) => FREQ_VALUES.map(([v, k]) => ({ value: v, label: t(k) }));
export const mealOptions = (t) => MEAL_VALUES.map(([v, k]) => ({ value: v, label: t(k) }));
export const freqLabel = (v, t) => { const m = FREQ_VALUES.find(x => x[0] === v); return m ? t(m[1]) : (v || ''); };
export const mealLabel = (v, t) => { const m = MEAL_VALUES.find(x => x[0] === v); return m ? t(m[1]) : (v || ''); };

function Note({ text }) {
  return <div style={{ fontSize: 12, color: 'var(--text-secondary)', marginTop: 10 }}>{text}</div>;
}
