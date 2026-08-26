import { useEffect, useState } from 'react';
import { Badge } from './UI';
import { supabase } from '../lib/supabase';
import { localizeAlert, isCriticalSeverity } from '../lib/alerts';
import { useI18n } from '../i18n';

/**
 * Read-only consolidated clinical picture for a patient, pulled from EVERY
 * source: active engine alerts, latest vitals, recent labs, exercise sessions
 * (with symptom flags) and the latest AI-parsed report. Rendered inside the
 * risk-evaluation tab so the doctor assesses risk with the full picture in
 * front of them — not just the auto-triggered alerts. Purely informational;
 * it computes no risk and changes no thresholds.
 */

const VITAL_DISPLAY = [
  ['heart_rate', 'HR', 'bpm'],
  ['o2_saturation', 'SpO₂', '%'],
  ['respiratory_rate', 'Resp', '/min'],
  ['temperature', 'Temp', '°C'],
  ['blood_glucose', 'Glucose', 'mg/dL'],
  ['weight', 'Weight', 'kg'],
  ['hrv', 'HRV', 'ms'],
];
const LAB_DISPLAY = [
  ['blood_glucose', 'Glucose', 'mg/dL'],
  ['total_cholesterol', 'Total chol', 'mg/dL'],
  ['ldl', 'LDL', 'mg/dL'],
  ['hdl', 'HDL', 'mg/dL'],
  ['triglycerides', 'Trig', 'mg/dL'],
  ['creatinine', 'Creatinine', 'mg/dL'],
  ['hemoglobin', 'Hb', 'g/dL'],
];
const SYMPTOMS = [
  ['symptom_chest_pain', 'manage.symptomChestPain'],
  ['symptom_shortness_of_breath', 'manage.symptomSob'],
  ['symptom_dizziness', 'manage.symptomDizziness'],
  ['symptom_palpitations', 'manage.symptomPalpitations'],
];

export default function PatientClinicalSnapshot({ patientId }) {
  const { t } = useI18n();
  const [data, setData] = useState({ alerts: [], vital: null, labs: null, sessions: [], parsed: null });

  useEffect(() => {
    if (!patientId) return;
    (async () => {
      const [{ data: al }, { data: v }, { data: l }, { data: ss }, { data: rec }] = await Promise.all([
        supabase.from('alerts').select('id, severity, rule_code, trigger_data, message, alert_type, created_at')
          .eq('patient_id', patientId).eq('acknowledged', false)
          .or('alert_type.is.null,alert_type.neq.broadcast')
          .order('created_at', { ascending: false }).limit(6),
        supabase.from('vitals').select('*').eq('patient_id', patientId).order('recorded_at', { ascending: false }).limit(1).maybeSingle(),
        supabase.from('lab_results').select('*').eq('patient_id', patientId).order('tested_at', { ascending: false }).limit(1).maybeSingle(),
        supabase.from('exercise_sessions').select('*').eq('patient_id', patientId).order('recorded_at', { ascending: false }).limit(4),
        supabase.from('medical_records').select('file_name, record_type, parsed_data, parse_approved, uploaded_at')
          .eq('patient_id', patientId).eq('ai_parsed', true)
          .order('uploaded_at', { ascending: false }).limit(1).maybeSingle(),
      ]);
      setData({ alerts: al || [], vital: v, labs: l, sessions: ss || [], parsed: rec });
    })();
  }, [patientId]);

  const { alerts, vital, labs, sessions, parsed } = data;
  const vitalFields = vital ? VITAL_DISPLAY.filter(([k]) => vital[k] != null) : [];
  const hasBp = vital && (vital.systolic_bp != null || vital.diastolic_bp != null);
  const labFields = labs ? LAB_DISPLAY.filter(([k]) => labs[k] != null) : [];
  const pd = parsed?.parsed_data || null;
  const pdLabs = Array.isArray(pd?.lab_values) ? pd.lab_values : [];

  const empty = alerts.length === 0 && !vital && !labs && sessions.length === 0 && !pd;
  if (empty) return <EmptyText text={t('riskEnrollment.snapshotEmpty')} />;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
      {alerts.length > 0 && (
        <Panel title={t('manage.activeAlerts')} accent={alerts.some(a => isCriticalSeverity(a.severity)) ? 'var(--danger)' : 'var(--warning)'}>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 7 }}>
            {alerts.map(a => (
              <div key={a.id} style={{ display: 'flex', gap: 8, alignItems: 'baseline', fontSize: 12.5, flexWrap: 'wrap' }}>
                <Badge tone={isCriticalSeverity(a.severity) ? 'alert' : 'warn'}>{t(`alertRule.severity_${a.severity}`)}</Badge>
                <span style={{ flex: 1, minWidth: 130, color: 'var(--text)' }}>{localizeAlert(a, t)}</span>
                <span style={{ fontSize: 11, color: 'var(--text-muted)' }}>{new Date(a.created_at).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' })}</span>
              </div>
            ))}
          </div>
        </Panel>
      )}

      {vital && (
        <Panel title={t('manage.latestVitals')} right={new Date(vital.recorded_at).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' })}>
          <Cells>
            {hasBp && <Cell label="BP" value={`${vital.systolic_bp ?? '—'}/${vital.diastolic_bp ?? '—'}`} unit="mmHg" />}
            {vitalFields.map(([k, label, unit]) => <Cell key={k} label={label} value={vital[k]} unit={unit} />)}
          </Cells>
        </Panel>
      )}

      {labFields.length > 0 && (
        <Panel title={t('manage.recentLabs')} right={new Date(labs.tested_at).toLocaleDateString()}>
          <Cells>
            {labFields.map(([k, label, unit]) => <Cell key={k} label={label} value={labs[k]} unit={unit} />)}
          </Cells>
        </Panel>
      )}

      {sessions.length > 0 && (
        <Panel title={t('manage.exerciseSessions')}>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            {sessions.map(s => {
              const sy = SYMPTOMS.filter(([k]) => s[k]).map(([, key]) => t(key));
              return (
                <div key={s.id} style={{ fontSize: 12.5 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8 }}>
                    <span style={{ color: 'var(--text-muted)' }}>{new Date(s.recorded_at).toLocaleDateString()}</span>
                    <span>{[s.duration_min ? `${s.duration_min} min` : null, s.distance_meters ? `${Math.round(s.distance_meters)} m` : null, s.heart_rate_avg ? `${s.heart_rate_avg} bpm` : null].filter(Boolean).join(' · ') || '—'}</span>
                  </div>
                  {sy.length > 0 && (
                    <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginTop: 5 }}>
                      {sy.map(label => <Badge key={label} tone="alert">{label}</Badge>)}
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </Panel>
      )}

      {pd && (
        <Panel
          title={t('riskEnrollment.parsedReport')}
          right={<Badge tone={parsed.parse_approved ? 'good' : 'neutral'}>{parsed.parse_approved ? t('records.approvedTag') : t('records.aiParsed')}</Badge>}
        >
          <div style={{ fontSize: 12.5, fontWeight: 600, color: 'var(--text)', marginBottom: 6 }}>
            {parsed.file_name}{parsed.record_type ? ` · ${parsed.record_type}` : ''}{pd.report_date ? ` · ${pd.report_date}` : ''}
          </div>
          {pdLabs.length > 0 && (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4, marginBottom: 8 }}>
              {pdLabs.slice(0, 8).map((l, i) => (
                <div key={i} style={{ display: 'flex', justifyContent: 'space-between', gap: 10, fontSize: 12 }}>
                  <span style={{ color: 'var(--text-secondary)' }}>{l.name}</span>
                  <span>
                    {l.value}{l.unit ? ` ${l.unit}` : ''}
                    {l.flag && l.flag !== 'normal' && <Badge tone={l.flag === 'high' ? 'alert' : 'warn'} style={{ marginLeft: 6 }}>{l.flag}</Badge>}
                  </span>
                </div>
              ))}
            </div>
          )}
          {pd.diagnosis && <ReportLine label={t('records.ocrDiagnosis')} text={pd.diagnosis} />}
          {pd.findings && <ReportLine label={t('records.ocrFindings')} text={pd.findings} />}
          {pd.recommendations && <ReportLine label={t('records.ocrRecommendations')} text={pd.recommendations} />}
        </Panel>
      )}
    </div>
  );
}

function Panel({ title, right, accent, children }) {
  return (
    <div style={{
      padding: 12, borderRadius: 12,
      border: `1px solid ${accent || 'var(--border)'}`,
      background: accent ? `color-mix(in srgb, ${accent} 8%, transparent)` : 'var(--surface)',
    }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 9, gap: 8 }}>
        <div style={{ fontSize: 11, fontWeight: 700, color: accent || 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4 }}>{title}</div>
        {right && (typeof right === 'string' ? <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>{right}</div> : right)}
      </div>
      {children}
    </div>
  );
}

function Cells({ children }) {
  return <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(96px, 1fr))', gap: 9 }}>{children}</div>;
}

function Cell({ label, value, unit }) {
  return (
    <div>
      <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>{label}</div>
      <div style={{ fontSize: 14.5, fontWeight: 700 }}>{value}{unit ? <span style={{ fontSize: 11, fontWeight: 500, color: 'var(--text-muted)', marginLeft: 3 }}>{unit}</span> : null}</div>
    </div>
  );
}

function ReportLine({ label, text }) {
  return (
    <div style={{ marginTop: 6 }}>
      <span style={{ fontSize: 10.5, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4 }}>{label}</span>
      <div style={{ fontSize: 12.5, color: 'var(--text)' }}>{text}</div>
    </div>
  );
}

function EmptyText({ text }) {
  return <div style={{ fontSize: 13, color: 'var(--text-muted)', textAlign: 'center', padding: '12px 0' }}>{text}</div>;
}
