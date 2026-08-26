import { useEffect, useMemo, useState } from 'react';
import { humaneError } from '../lib/humaneError';
import { Button, Badge } from './UI';
import { supabase } from '../lib/supabase';
import PatientClinicalSnapshot from './PatientClinicalSnapshot';
import { useI18n } from '../i18n';

// TRUE  = high-risk indicator present
// FALSE = low-risk indicator (criterion satisfied)
// null  = unknown (contributes to neither high nor low)
const HIGH_RISK_BOOL_KEYS = [
  'exercise_induced_ischemia',
  'complex_arrhythmias',
  'abnormal_hemodynamics',
  'angina_low_workload',
  'significant_depression',
  'cardiac_arrest_history',
  'complicated_event',
  'unstable_heart_failure',
  'recent_sustained_vt_vf',
];

const QUESTIONS = [
  { key: 'exercise_induced_ischemia', tKey: 'riskEnrollment.qIschemia' },
  { key: 'complex_arrhythmias',       tKey: 'riskEnrollment.qArrhythmia' },
  { key: 'abnormal_hemodynamics',     tKey: 'riskEnrollment.qHemodynamics' },
  { key: 'angina_low_workload',       tKey: 'riskEnrollment.qAnginaLow' },
  { key: 'significant_depression',    tKey: 'riskEnrollment.qDepression' },
  { key: 'cardiac_arrest_history',    tKey: 'riskEnrollment.qCardiacArrest' },
  { key: 'complicated_event',         tKey: 'riskEnrollment.qComplicatedEvent' },
  { key: 'unstable_heart_failure',    tKey: 'riskEnrollment.qUnstableHf' },
  { key: 'recent_sustained_vt_vf',    tKey: 'riskEnrollment.qVtVf' },
];

const RISK_BADGE_COLOR = { low: 'green', moderate: 'yellow', high: 'red' };
const ENROLLMENT_BADGE_COLOR = {
  pending: 'gray',
  eligible: 'green',
  requires_review: 'yellow',
  not_eligible_for_remote_pilot: 'red',
};

const emptyForm = () => ({
  ejection_fraction: '',
  functional_capacity_mets: '',
  exercise_induced_ischemia: null,
  complex_arrhythmias: null,
  abnormal_hemodynamics: null,
  angina_low_workload: null,
  significant_depression: null,
  cardiac_arrest_history: null,
  complicated_event: null,
  unstable_heart_failure: null,
  recent_sustained_vt_vf: null,
  notes: '',
});

function parseNumOrNull(s) {
  if (s === '' || s == null) return null;
  const n = Number(s);
  return Number.isNaN(n) ? null : n;
}

// Brief's classification rule: high if ANY high-risk criterion;
// low only if ALL low-risk criteria; moderate otherwise.
function computeClassification(form) {
  const ef = parseNumOrNull(form.ejection_fraction);
  const mets = parseNumOrNull(form.functional_capacity_mets);

  const highSignals = HIGH_RISK_BOOL_KEYS.map(k => form[k] === true);
  if (ef != null && ef < 40) highSignals.push(true);
  if (mets != null && mets < 5) highSignals.push(true);
  if (highSignals.some(Boolean)) return 'high';

  const lowSignals = HIGH_RISK_BOOL_KEYS.map(k => form[k] === false);
  lowSignals.push(ef != null && ef >= 50);
  lowSignals.push(mets != null && mets >= 7);
  if (lowSignals.every(Boolean)) return 'low';

  return 'moderate';
}

// EF<30 / unstable HF / recent VT-VF → 'requires_review' (specialist
// pathway), NOT exclusion. Brief STEP 2.
function computeBlockers(form) {
  const out = [];
  const ef = parseNumOrNull(form.ejection_fraction);
  if (ef != null && ef < 30) out.push('ef_below_30');
  if (form.unstable_heart_failure === true) out.push('unstable_hf');
  if (form.recent_sustained_vt_vf === true) out.push('recent_vt_vf');
  return out;
}

const recommendEnrollment = (blockers) => (blockers.length > 0 ? 'requires_review' : 'eligible');

// Vitals safety floor → risk suggestion. Maps the EXISTING alert_thresholds
// severities (no new numbers) to a risk level used only to RAISE the suggestion.
const RISK_ORDER = { low: 0, moderate: 1, high: 2 };
function riskMax(a, b) {
  if (!a) return b || null;
  if (!b) return a;
  return RISK_ORDER[a] >= RISK_ORDER[b] ? a : b;
}
function floorRiskFromSeverity(sev) {
  if (sev === 'emergency' || sev === 'critical') return 'high';
  if (sev === 'warning') return 'moderate';
  return null;
}
const FLOOR_LABEL = {
  spo2_critical_low: 'SpO₂',
  bp_systolic_critical: 'Systolic BP',
  hr_resting_critical: 'HR',
  temp_critical: 'Temp',
  glucose_critical: 'Glucose',
};
function breachText(b) {
  const label = FLOOR_LABEL[b.rule_code] || b.rule_code;
  const bound = b.min != null && Number(b.value) < Number(b.min) ? `min ${b.min}`
    : b.max != null ? `max ${b.max}` : '';
  return `${label} ${b.value}${bound ? ` · ${bound}` : ''}`;
}

export default function PatientRiskEnrollment({ patient, doctorId, onDone }) {
  const { t, fmtDate } = useI18n();

  const [snapshot, setSnapshot] = useState(null);
  const [history, setHistory] = useState([]);
  const [form, setForm] = useState(emptyForm());
  const [enrollmentChoice, setEnrollmentChoice] = useState('eligible');
  const [overrideReason, setOverrideReason] = useState('');
  // The doctor's own risk call (defaults to the suggested risk, overridable).
  const [riskChoice, setRiskChoice] = useState('moderate');
  const [classificationReason, setClassificationReason] = useState('');
  const [vitalsRisk, setVitalsRisk] = useState(null); // { severity, breaches:[] }
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');
  const [msgKind, setMsgKind] = useState(''); // 'ok' | 'err'

  const refresh = async () => {
    const { data: snap } = await supabase
      .from('patients')
      .select('current_risk, enrollment_status, enrollment_blockers, enrollment_override_reason, enrollment_reviewed_by, enrollment_reviewed_at, resting_hr, peak_hr, peak_hr_source')
      .eq('user_id', patient.id)
      .maybeSingle();
    setSnapshot(snap || null);

    const { data: hist } = await supabase
      .from('patient_risk_assessments')
      .select('id, classification, enrollment_status, enrollment_blockers, enrollment_override_reason, notes, criteria, assessed_by, assessed_at')
      .eq('patient_id', patient.id)
      .order('assessed_at', { ascending: false })
      .limit(10);
    setHistory(hist || []);

    // Durable vitals safety floor — the latest vitals vs the SAME thresholds
    // the alert engine uses (not the acknowledgeable alert rows). See
    // latest_vitals_risk (MIGRATION 2026-06-16 (D)).
    const { data: vr } = await supabase.rpc('latest_vitals_risk', { p_patient_id: patient.id });
    setVitalsRisk(vr || null);
  };
  useEffect(() => { refresh(); /* eslint-disable-next-line react-hooks/exhaustive-deps */ }, [patient.id]);

  const classification = useMemo(() => computeClassification(form), [form]);
  const blockers       = useMemo(() => computeBlockers(form),       [form]);
  const recommended    = useMemo(() => recommendEnrollment(blockers), [blockers]);

  // The vitals floor raises the suggestion: suggested = max(AACVPR, floor).
  const vitalsFloorRisk = floorRiskFromSeverity(vitalsRisk?.severity);
  const suggestedRisk   = riskMax(classification, vitalsFloorRisk) || classification;
  const floorEscalates  = vitalsFloorRisk && RISK_ORDER[vitalsFloorRisk] > RISK_ORDER[classification];
  const breaches        = Array.isArray(vitalsRisk?.breaches) ? vitalsRisk.breaches : [];

  // Whenever the recommendation changes (because the form changed),
  // re-seed the decision to the new recommendation. The doctor can
  // still override after the form is final.
  useEffect(() => { setEnrollmentChoice(recommended); }, [recommended]);
  // Seed the doctor's risk call to the SUGGESTED risk (AACVPR escalated by the
  // vitals floor) — so a critical vital doesn't default to a low call.
  useEffect(() => { setRiskChoice(suggestedRisk); }, [suggestedRisk]);

  const isOverride = enrollmentChoice !== recommended;
  const overrideRequired = isOverride || enrollmentChoice === 'not_eligible_for_remote_pilot';
  const classificationOverride = riskChoice !== suggestedRisk;

  const handleSave = async () => {
    setMsg(''); setMsgKind('');
    if (overrideRequired && !overrideReason.trim()) {
      setMsg(t('riskEnrollment.overrideReasonRequired')); setMsgKind('err'); return;
    }
    if (classificationOverride && !classificationReason.trim()) {
      setMsg(t('riskEnrollment.riskReasonRequired')); setMsgKind('err'); return;
    }
    setSaving(true);

    const efNum = parseNumOrNull(form.ejection_fraction);
    const metsNum = parseNumOrNull(form.functional_capacity_mets);
    const reasonOrNull = overrideRequired ? overrideReason.trim() : null;

    const payload = {
      patient_id: patient.id,
      // The doctor's final risk call (their evaluation of the data + criteria),
      // not just the computed value — this becomes patients.current_risk.
      classification: riskChoice,
      ejection_fraction: efNum,
      functional_capacity_mets: metsNum,
      exercise_induced_ischemia: form.exercise_induced_ischemia,
      complex_arrhythmias: form.complex_arrhythmias,
      abnormal_hemodynamics: form.abnormal_hemodynamics,
      angina_low_workload: form.angina_low_workload,
      significant_depression: form.significant_depression,
      cardiac_arrest_history: form.cardiac_arrest_history,
      complicated_event: form.complicated_event,
      unstable_heart_failure: form.unstable_heart_failure,
      recent_sustained_vt_vf: form.recent_sustained_vt_vf,
      criteria: {
        ...form, ejection_fraction: efNum, functional_capacity_mets: metsNum,
        // Audit: keep what the algorithm suggested alongside the doctor's call.
        computed_classification: classification,
        classification_override: classificationOverride,
        classification_override_reason: classificationOverride ? classificationReason.trim() : null,
      },
      notes: form.notes ? form.notes.trim() : null,
      enrollment_status: enrollmentChoice,
      enrollment_blockers: blockers,
      enrollment_override_reason: reasonOrNull,
    };

    // Atomic: the append-only audit row + the patients snapshot land in ONE
    // transaction (save_risk_assessment, SECURITY DEFINER) so clinical history
    // and gating state can never diverge. The assessing doctor comes from the
    // JWT server-side, not from the client.
    const { error: rpcErr } = await supabase.rpc('save_risk_assessment', { p: payload });
    setSaving(false);
    if (rpcErr) { setMsg(humaneError(rpcErr)); setMsgKind('err'); return; }

    setMsg(t('riskEnrollment.saved')); setMsgKind('ok');
    setForm(emptyForm()); setOverrideReason(''); setClassificationReason('');
    refresh();
    onDone?.();
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      <div style={{
        background: 'var(--teal-light)', color: 'var(--teal)', padding: '10px 14px',
        borderRadius: 10, fontSize: 12, fontWeight: 500,
      }}>
        <strong>{t('riskEnrollment.toolLabel')}</strong> · {t('riskEnrollment.disclaimer')}
      </div>

      <Section title={t('riskEnrollment.currentSnapshot')}>
        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10 }}>
          <SnapshotBox
            label={t('riskEnrollment.currentRisk')}
            badge={
              /* No fallback to 'moderate'. A patient nobody has classified is
                 NOT a moderate-risk patient; printing a tier for a null
                 invented a clinical judgement and disagreed with both patient
                 apps, which correctly said Unknown for the same row. */
              <Badge color={RISK_BADGE_COLOR[snapshot?.current_risk] || 'gray'}>
                {snapshot?.current_risk
                  ? t(`riskEnrollment.classification${cap(snapshot.current_risk)}`)
                  : t('riskEnrollment.classificationUnassessed')}
              </Badge>
            }
            meta={snapshot?.enrollment_reviewed_at
              ? t('riskEnrollment.reviewedOn', { date: fmtDate(snapshot.enrollment_reviewed_at, { dateStyle: 'medium' }) })
              : t('riskEnrollment.noAssessment')}
          />
          <SnapshotBox
            label={t('riskEnrollment.currentEnrollment')}
            badge={
              <Badge color={ENROLLMENT_BADGE_COLOR[snapshot?.enrollment_status] || 'gray'}>
                {t(`riskEnrollment.status${enrollmentSuffix(snapshot?.enrollment_status)}`)}
              </Badge>
            }
            meta={blockerListText(snapshot?.enrollment_blockers, t)}
          />
        </div>
        <p style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 8 }}>
          {t('riskEnrollment.patientFooter')}
        </p>
      </Section>

      <Section title={t('riskEnrollment.clinicalData')}>
        <p style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: -4, marginBottom: 10 }}>
          {t('riskEnrollment.clinicalDataHelp')}
        </p>
        <PatientClinicalSnapshot patientId={patient.id} />
      </Section>

      <HrBaselineEditor patient={patient} snapshot={snapshot} onSaved={refresh} />

      <Section title={t('riskEnrollment.newAssessment')}>
        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10, marginBottom: 12 }}>
          <NumericField
            label={t('riskEnrollment.ejectionFraction')}
            hint={t('riskEnrollment.efHint')}
            value={form.ejection_fraction}
            onChange={v => setForm(f => ({ ...f, ejection_fraction: v }))}
            min={0} max={80} step="0.1"
          />
          <NumericField
            label={t('riskEnrollment.functionalCapacity')}
            hint={t('riskEnrollment.metsHint')}
            value={form.functional_capacity_mets}
            onChange={v => setForm(f => ({ ...f, functional_capacity_mets: v }))}
            min={0} max={20} step="0.1"
          />
        </div>

        <div style={{ fontSize: 12, fontWeight: 700, textTransform: 'uppercase', color: 'var(--text-muted)', letterSpacing: 0.4, marginBottom: 4 }}>
          {t('riskEnrollment.criteriaHeader')}
        </div>
        <p style={{ fontSize: 11, color: 'var(--text-muted)', marginBottom: 10 }}>
          {t('riskEnrollment.criteriaHelp')}
        </p>
        <div style={{ display: 'flex', flexDirection: 'column' }}>
          {QUESTIONS.map(q => (
            <CriterionRow
              key={q.key}
              label={t(q.tKey)}
              value={form[q.key]}
              onChange={v => setForm(f => ({ ...f, [q.key]: v }))}
              t={t}
            />
          ))}
        </div>

        <div style={{ marginTop: 12 }}>
          <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>{t('riskEnrollment.notesLabel')}</label>
          <textarea
            value={form.notes}
            onChange={e => setForm(f => ({ ...f, notes: e.target.value }))}
            placeholder={t('riskEnrollment.notesPh')}
            rows={2}
            style={textareaStyle}
          />
        </div>

        <div style={{
          marginTop: 14, padding: 12, borderRadius: 12,
          border: '1px solid var(--border)', background: 'var(--bg-subtle)',
        }}>
          <div style={{ fontSize: 11, fontWeight: 700, textTransform: 'uppercase', color: 'var(--text-muted)', letterSpacing: 0.4, marginBottom: 8 }}>
            {t('riskEnrollment.recommendation')}
          </div>
          <div style={{ display: 'flex', gap: 18, flexWrap: 'wrap', alignItems: 'flex-start' }}>
            <RecLine label={t('riskEnrollment.computedClassification')}>
              <Badge color={RISK_BADGE_COLOR[classification]}>
                {t(`riskEnrollment.classification${cap(classification)}`)}
              </Badge>
            </RecLine>
            <RecLine label={t('riskEnrollment.vitalsFloor')}>
              {breaches.length > 0 ? (
                <span style={{ fontSize: 12.5, color: 'var(--danger)', fontWeight: 600 }}>
                  {breaches.map(breachText).join(' · ')}
                </span>
              ) : (
                <span style={{ fontSize: 13, color: 'var(--text-secondary)' }}>{t('riskEnrollment.vitalsWithinRange')}</span>
              )}
            </RecLine>
            <RecLine label={t('riskEnrollment.suggestedRisk')}>
              <Badge color={RISK_BADGE_COLOR[suggestedRisk]}>
                {t(`riskEnrollment.classification${cap(suggestedRisk)}`)}
              </Badge>
            </RecLine>
            <RecLine label={t('riskEnrollment.enrollmentRecommendation')}>
              <Badge color={ENROLLMENT_BADGE_COLOR[recommended]}>
                {t(`riskEnrollment.status${enrollmentSuffix(recommended)}`)}
              </Badge>
            </RecLine>
            <RecLine label={t('riskEnrollment.blockers')}>
              <span style={{ fontSize: 13, color: blockers.length ? 'var(--danger)' : 'var(--text-secondary)' }}>
                {blockers.length
                  ? blockers.map(b => t(`riskEnrollment.${blockerKey(b)}`)).join(' · ')
                  : t('riskEnrollment.noBlockers')}
              </span>
            </RecLine>
          </div>
          {floorEscalates && (
            <p style={{ fontSize: 11, color: 'var(--danger)', marginTop: 8, fontWeight: 600 }}>
              {t('riskEnrollment.floorEscalatedNote')}
            </p>
          )}
          {blockers.length > 0 && (
            <p style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 8 }}>
              {t('riskEnrollment.blockerInfo')}
            </p>
          )}
        </div>

        <div style={{ marginTop: 12 }}>
          <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>{t('riskEnrollment.riskEvaluationLabel')}</label>
          <p style={{ fontSize: 11, color: 'var(--text-muted)', margin: '2px 0 6px' }}>{t('riskEnrollment.riskEvaluationHelp')}</p>
          <select
            value={riskChoice}
            onChange={e => setRiskChoice(e.target.value)}
            style={{
              width: '100%', padding: '12px 16px',
              border: `1.5px solid ${classificationOverride ? 'var(--warning)' : 'var(--border)'}`,
              borderRadius: 'var(--radius-md)', fontSize: 14, background: 'var(--surface)', cursor: 'pointer', outline: 'none',
            }}
          >
            <option value="low">{t('riskEnrollment.classificationLow')}</option>
            <option value="moderate">{t('riskEnrollment.classificationModerate')}</option>
            <option value="high">{t('riskEnrollment.classificationHigh')}</option>
          </select>
          {classificationOverride && (
            <p style={{ fontSize: 11, color: 'var(--warning)', marginTop: 6 }}>
              {t('riskEnrollment.riskDiffersNote', { computed: t(`riskEnrollment.classification${cap(suggestedRisk)}`) })}
            </p>
          )}
        </div>

        {classificationOverride && (
          <div style={{ marginTop: 12 }}>
            <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--danger)' }}>
              {t('riskEnrollment.riskOverrideReason')} <span style={{ fontWeight: 400 }}>({t('common.required')})</span>
            </label>
            <textarea
              value={classificationReason}
              onChange={e => setClassificationReason(e.target.value)}
              placeholder={t('riskEnrollment.riskOverrideReasonPh')}
              rows={2}
              style={textareaStyle}
            />
          </div>
        )}

        <div style={{ marginTop: 12 }}>
          <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>{t('riskEnrollment.enrollmentDecisionLabel')}</label>
          <select
            value={enrollmentChoice}
            onChange={e => setEnrollmentChoice(e.target.value)}
            style={{
              width: '100%', marginTop: 6, padding: '12px 16px',
              border: '1.5px solid var(--border)', borderRadius: 'var(--radius-md)',
              fontSize: 14, background: 'var(--surface)', cursor: 'pointer', outline: 'none',
            }}
          >
            <option value="eligible">{t('riskEnrollment.statusEligible')}</option>
            <option value="requires_review">{t('riskEnrollment.statusRequiresReview')}</option>
            <option value="not_eligible_for_remote_pilot">{t('riskEnrollment.statusNotEligible')}</option>
          </select>
        </div>

        {overrideRequired && (
          <div style={{ marginTop: 12 }}>
            <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--danger)' }}>
              {t('riskEnrollment.overrideReason')} <span style={{ fontWeight: 400 }}>({t('common.required')})</span>
            </label>
            <textarea
              value={overrideReason}
              onChange={e => setOverrideReason(e.target.value)}
              placeholder={t('riskEnrollment.overrideReasonPh')}
              rows={2}
              style={textareaStyle}
            />
          </div>
        )}

        {msg && (
          <div style={{
            fontSize: 12, marginTop: 10,
            color: msgKind === 'ok' ? 'var(--success)' : 'var(--danger)',
          }}>{msg}</div>
        )}

        <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 12 }}>
          <Button onClick={handleSave} disabled={saving}>
            {saving ? t('common.saving') : t('riskEnrollment.saveAssessment')}
          </Button>
        </div>
      </Section>

      <Section title={t('riskEnrollment.historyTitle')}>
        {history.length === 0 ? (
          <EmptyText text={t('riskEnrollment.noHistory')} />
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            {history.map(h => (
              <div key={h.id} style={{ padding: 10, border: '1px solid var(--border)', borderRadius: 10, background: 'var(--surface)', fontSize: 12 }}>
                <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                  <Badge color={RISK_BADGE_COLOR[h.classification] || 'gray'}>
                    {t(`riskEnrollment.classification${cap(h.classification)}`)}
                  </Badge>
                  <Badge color={ENROLLMENT_BADGE_COLOR[h.enrollment_status] || 'gray'}>
                    {t(`riskEnrollment.status${enrollmentSuffix(h.enrollment_status)}`)}
                  </Badge>
                  <span style={{ color: 'var(--text-secondary)' }}>
                    {fmtDate(h.assessed_at, { dateStyle: 'medium', timeStyle: 'short' })}
                  </span>
                </div>
                {h.enrollment_blockers?.length > 0 && (
                  <div style={{ marginTop: 4, color: 'var(--text-muted)' }}>
                    {t('riskEnrollment.blockers')}: {h.enrollment_blockers.map(b => t(`riskEnrollment.${blockerKey(b)}`)).join(' · ')}
                  </div>
                )}
                {h.notes && <div style={{ marginTop: 4, color: 'var(--text-secondary)' }}>{h.notes}</div>}
                {h.enrollment_override_reason && (
                  <div style={{ marginTop: 4, color: 'var(--text-muted)', fontStyle: 'italic' }}>
                    {t('riskEnrollment.overrideReason')}: {h.enrollment_override_reason}
                  </div>
                )}
                {h.criteria?.classification_override && h.criteria?.classification_override_reason && (
                  <div style={{ marginTop: 4, color: 'var(--text-muted)', fontStyle: 'italic' }}>
                    {t('riskEnrollment.riskOverrideReason')}: {h.criteria.classification_override_reason}
                  </div>
                )}
              </div>
            ))}
          </div>
        )}
      </Section>
    </div>
  );
}

const textareaStyle = {
  width: '100%', marginTop: 6, padding: '10px 14px',
  border: '1.5px solid var(--border)', borderRadius: 'var(--radius-md)',
  fontSize: 14, color: 'var(--text)', background: 'var(--surface)',
  fontFamily: 'inherit', resize: 'vertical', outline: 'none',
};

function cap(s) {
  if (!s) return '';
  return s.charAt(0).toUpperCase() + s.slice(1);
}

function enrollmentSuffix(s) {
  switch (s) {
    case 'eligible': return 'Eligible';
    case 'requires_review': return 'RequiresReview';
    case 'not_eligible_for_remote_pilot': return 'NotEligible';
    case 'pending':
    default: return 'Pending';
  }
}

function blockerKey(code) {
  switch (code) {
    case 'ef_below_30':  return 'blockerEfBelow30';
    case 'unstable_hf':  return 'blockerUnstableHf';
    case 'recent_vt_vf': return 'blockerRecentVtVf';
    default: return code;
  }
}

function blockerListText(blockers, t) {
  if (!blockers || blockers.length === 0) return t('riskEnrollment.noBlockers');
  return blockers.map(b => t(`riskEnrollment.${blockerKey(b)}`)).join(' · ');
}

function Section({ title, children }) {
  return (
    <div>
      <h4 style={{ fontSize: 14, fontWeight: 700, marginBottom: 10 }}>{title}</h4>
      {children}
    </div>
  );
}

function SnapshotBox({ label, badge, meta }) {
  return (
    <div style={{ padding: 12, border: '1px solid var(--border)', borderRadius: 12, background: 'var(--surface)' }}>
      <div style={{ fontSize: 11, fontWeight: 600, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4 }}>{label}</div>
      <div style={{ marginTop: 6 }}>{badge}</div>
      {meta && <div style={{ marginTop: 6, fontSize: 11, color: 'var(--text-secondary)' }}>{meta}</div>}
    </div>
  );
}

function NumericField({ label, hint, value, onChange, ...rest }) {
  return (
    <div>
      <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>{label}</label>
      {hint && <div style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 2 }}>{hint}</div>}
      <input
        type="number"
        value={value}
        onChange={e => onChange(e.target.value)}
        {...rest}
        style={{
          width: '100%', marginTop: 6, padding: '10px 14px',
          border: '1.5px solid var(--border)', borderRadius: 'var(--radius-md)',
          fontSize: 14, color: 'var(--text)', background: 'var(--surface)', outline: 'none',
        }}
      />
    </div>
  );
}

function CriterionRow({ label, value, onChange, t }) {
  return (
    <div style={{
      display: 'grid', gridTemplateColumns: '1fr 180px', gap: 12,
      alignItems: 'center', padding: '8px 0', borderBottom: '1px dashed var(--border)',
    }}>
      <span style={{ fontSize: 13, color: 'var(--text)' }}>{label}</span>
      <TriState value={value} onChange={onChange} t={t} />
    </div>
  );
}

function TriState({ value, onChange, t }) {
  const cell = (active, kind, side) => ({
    flex: 1, padding: '6px 6px',
    border: '1px solid var(--border)',
    borderTopLeftRadius:     side === 'l' ? 8 : 0,
    borderBottomLeftRadius:  side === 'l' ? 8 : 0,
    borderTopRightRadius:    side === 'r' ? 8 : 0,
    borderBottomRightRadius: side === 'r' ? 8 : 0,
    borderRightWidth: side === 'r' ? 1 : 0,
    background: active
      ? (kind === 'yes' ? 'var(--danger-light)' : kind === 'no' ? 'var(--success-light)' : 'var(--bg-muted)')
      : 'var(--surface)',
    color: active
      ? (kind === 'yes' ? 'var(--danger)' : kind === 'no' ? 'var(--success)' : 'var(--text-secondary)')
      : 'var(--text-muted)',
    fontSize: 12, fontWeight: 600, cursor: 'pointer',
  });
  return (
    <div style={{ display: 'flex' }}>
      <button type="button" onClick={() => onChange(false)} style={cell(value === false, 'no', 'l')}>{t('riskEnrollment.no')}</button>
      <button type="button" onClick={() => onChange(null)}  style={cell(value == null, 'unknown', 'm')}>{t('riskEnrollment.unknown')}</button>
      <button type="button" onClick={() => onChange(true)}  style={cell(value === true, 'yes', 'r')}>{t('riskEnrollment.yes')}</button>
    </div>
  );
}

function RecLine({ label, children }) {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
      <span style={{ fontSize: 10, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4 }}>{label}</span>
      <span>{children}</span>
    </div>
  );
}

// Clinician-entered HR baseline. Lives here (the clinical-assessment
// surface) because %HRR prescription targets can't be translated to a
// BPM zone without it. Writes patients.resting_hr/peak_hr/peak_hr_source
// — clinician-only columns guarded by patients_guard_clinical_cols.
function HrBaselineEditor({ patient, snapshot, onSaved }) {
  const { t } = useI18n();
  const [resting, setResting] = useState('');
  const [peak, setPeak] = useState('');
  const [source, setSource] = useState('');
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');
  const [msgKind, setMsgKind] = useState('');

  useEffect(() => {
    setResting(snapshot?.resting_hr != null ? String(snapshot.resting_hr) : '');
    setPeak(snapshot?.peak_hr != null ? String(snapshot.peak_hr) : '');
    setSource(snapshot?.peak_hr_source || '');
  }, [snapshot?.resting_hr, snapshot?.peak_hr, snapshot?.peak_hr_source]);

  const save = async () => {
    setMsg(''); setMsgKind('');
    const r = resting === '' ? null : Number(resting);
    const p = peak === '' ? null : Number(peak);
    if (r != null && (Number.isNaN(r) || r < 30 || r > 150)) { setMsg(t('riskEnrollment.errRestingRange')); setMsgKind('err'); return; }
    if (p != null && (Number.isNaN(p) || p < 60 || p > 250)) { setMsg(t('riskEnrollment.errPeakRange')); setMsgKind('err'); return; }
    if (r != null && p != null && p <= r) { setMsg(t('riskEnrollment.errPeakOverResting')); setMsgKind('err'); return; }
    setSaving(true);
    const { error } = await supabase
      .from('patients')
      .update({ resting_hr: r, peak_hr: p, peak_hr_source: source || null })
      .eq('user_id', patient.id);
    setSaving(false);
    if (error) { setMsg(humaneError(error)); setMsgKind('err'); return; }
    setMsg(t('riskEnrollment.hrBaselineSaved')); setMsgKind('ok');
    onSaved?.();
  };

  return (
    <Section title={t('riskEnrollment.hrBaselineTitle')}>
      <p style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: -4, marginBottom: 10 }}>
        {t('riskEnrollment.hrBaselineHelp')}
      </p>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: 10 }}>
        <NumericField label={t('riskEnrollment.restingHr')} value={resting} onChange={setResting} min={30} max={150} />
        <NumericField label={t('riskEnrollment.peakHr')} value={peak} onChange={setPeak} min={60} max={250} />
        <div>
          <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>{t('riskEnrollment.peakHrSource')}</label>
          <select
            value={source}
            onChange={e => setSource(e.target.value)}
            style={{
              width: '100%', marginTop: 6, padding: '10px 14px',
              border: '1.5px solid var(--border)', borderRadius: 'var(--radius-md)',
              fontSize: 14, background: 'var(--surface)', cursor: 'pointer', outline: 'none',
            }}
          >
            <option value="">{t('riskEnrollment.sourceSelect')}</option>
            <option value="cpet">{t('riskEnrollment.sourceCpet')}</option>
            <option value="estimated">{t('riskEnrollment.sourceEstimated')}</option>
            <option value="physician_set">{t('riskEnrollment.sourcePhysicianSet')}</option>
          </select>
        </div>
      </div>
      {msg && <div style={{ fontSize: 12, marginTop: 8, color: msgKind === 'ok' ? 'var(--success)' : 'var(--danger)' }}>{msg}</div>}
      <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 10 }}>
        <Button onClick={save} disabled={saving}>{saving ? t('common.saving') : t('riskEnrollment.saveHrBaseline')}</Button>
      </div>
    </Section>
  );
}

function EmptyText({ text }) {
  return <div style={{ fontSize: 13, color: 'var(--text-muted)', textAlign: 'center', padding: '12px 0' }}>{text}</div>;
}
