import { useEffect, useMemo, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Card, Button, Input, Modal, Badge, EmptyState, PageHead, IconChip } from '../../components/UI';
import { IconPlus, IconPulse, IconDroplet, IconLungs, IconActivity, IconThermo, IconScale, IconChart } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import { useI18n } from '../../i18n';

// The `normal` strings below are DISPLAY-ONLY textbook reference ranges (never
// used in any logic or alerting — the alert engine reads alert_thresholds).
// They go on the clinician threshold sheet for sign-off like every other
// clinical number (standing rule #1).
const vitalTypes = [
  { key: 'heart_rate', labelKey: 'vitals.heartRate', unitKey: 'vitals.unitBpm', icon: IconPulse, tone: 'accent', normal: '60-100', placeholder: '72' },
  { key: 'blood_pressure', labelKey: 'vitals.bloodPressure', unitKey: 'vitals.unitMmHg', icon: IconDroplet, tone: 'good', normal: '90/60-120/80' },
  { key: 'o2_saturation', labelKey: 'vitals.spo2', unitKey: 'vitals.unitPercent', icon: IconLungs, tone: 'accent', normal: '95-100', placeholder: '98' },
  { key: 'respiratory_rate', labelKey: 'vitals.respiratory', unitKey: 'vitals.unitPerMin', icon: IconActivity, tone: 'accent', normal: '12-20', placeholder: '16' },
  { key: 'blood_glucose', labelKey: 'vitals.glucose', unitKey: 'vitals.unitMgDl', icon: IconThermo, tone: 'warn', normal: '70-140', placeholder: '95' },
  { key: 'weight', labelKey: 'vitals.weight', unitKey: 'vitals.unitKg', icon: IconScale, tone: 'good', normal: '—', placeholder: '70' },
  { key: 'hrv', labelKey: 'vitals.hrv', unitKey: 'vitals.unitMs', icon: IconChart, tone: 'good', normal: '20-200', placeholder: '45' },
];

const emptyForm = () => ({
  heart_rate: '', systolic_bp: '', diastolic_bp: '',
  o2_saturation: '', respiratory_rate: '', blood_glucose: '',
  weight: '', hrv: '',
});

// Plausible data-entry bands (NOT clinical cut-offs — generous, just catching
// typos like SpO₂ "9.8" or HR "720" that would fire a false emergency alert or
// pollute trends). Ranges flagged for clinician review per rule #1. IMPROVEMENTS C3.
const SOFT_BOUNDS = {
  heart_rate: [30, 220],
  systolic_bp: [60, 260],
  diastolic_bp: [30, 160],
  o2_saturation: [50, 100],
  respiratory_rate: [5, 60],
  blood_glucose: [20, 600],
  weight: [20, 300],
};
const SOFT_LABEL_KEY = {
  heart_rate: 'vitals.heartRate',
  systolic_bp: 'vitals.bloodPressure',
  diastolic_bp: 'vitals.bloodPressure',
  o2_saturation: 'vitals.spo2',
  respiratory_rate: 'vitals.respiratory',
  blood_glucose: 'vitals.glucose',
  weight: 'vitals.weight',
};

// Produces localized "X minutes/hours/days older" text.
function makeRelativeAge(t, fmtNum) {
  return (olderTs, newerTs) => {
    if (!olderTs || !newerTs) return null;
    const diff = new Date(newerTs).getTime() - new Date(olderTs).getTime();
    if (diff <= 0) return null;
    const minutes = Math.floor(diff / 60000);
    if (minutes < 1) return t('vitals.justNow');
    if (minutes < 60) return t('vitals.ageMin', { n: fmtNum(minutes) });
    const hours = Math.floor(minutes / 60);
    if (hours < 24) return t(hours === 1 ? 'vitals.ageHour' : 'vitals.ageHours', { n: fmtNum(hours) });
    const days = Math.floor(hours / 24);
    if (days < 7) return t(days === 1 ? 'vitals.ageDay' : 'vitals.ageDays', { n: fmtNum(days) });
    const weeks = Math.floor(days / 7);
    if (weeks < 5) return t(weeks === 1 ? 'vitals.ageWeek' : 'vitals.ageWeeks', { n: fmtNum(weeks) });
    const months = Math.floor(days / 30);
    if (months < 12) return t(months === 1 ? 'vitals.ageMonth' : 'vitals.ageMonths', { n: fmtNum(months) });
    const years = Math.floor(days / 365);
    return t(years === 1 ? 'vitals.ageYear' : 'vitals.ageYears', { n: fmtNum(years) });
  };
}

function latestValue(history, key) {
  if (key === 'blood_pressure') {
    const row = history.find(r => r.systolic_bp != null || r.diastolic_bp != null);
    if (!row) return null;
    return { value: `${row.systolic_bp ?? '--'}/${row.diastolic_bp ?? '--'}`, at: row.recorded_at };
  }
  const row = history.find(r => r[key] != null);
  if (!row) return null;
  return { value: row[key], at: row.recorded_at };
}

export default function PatientVitals() {
  const { profile } = useAuth();
  const { t, fmtNum, fmtDate } = useI18n();
  const patientId = profile?.patients?.[0]?.user_id || profile?.id || null;
  const relativeAgeBetween = useMemo(() => makeRelativeAge(t, fmtNum), [t, fmtNum]);

  const [showModal, setShowModal] = useState(false);
  const [form, setForm] = useState(emptyForm());
  const [history, setHistory] = useState([]);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');
  const [warnNames, setWarnNames] = useState('');  // C3: plausibility-confirm prompt

  async function refreshHistory() {
    if (!patientId) return;
    const { data } = await supabase
      .from('vitals')
      .select('*')
      .eq('patient_id', patientId)
      .order('recorded_at', { ascending: false })
      .limit(1000);
    setHistory(data || []);
  }

  useEffect(() => { refreshHistory(); }, [patientId]);

  const newestRecord = history[0];
  const newestAt = newestRecord?.recorded_at;

  const perVital = useMemo(() => {
    return vitalTypes.map(v => {
      const latest = latestValue(history, v.key);
      const fromNewest = newestRecord && (v.key === 'blood_pressure'
        ? newestRecord.systolic_bp != null || newestRecord.diastolic_bp != null
        : newestRecord[v.key] != null);
      return {
        ...v,
        latest,
        fromNewest,
        staleAgainstNewest: !fromNewest && latest?.at && newestAt
          ? relativeAgeBetween(latest.at, newestAt)
          : null,
      };
    });
  }, [history, newestRecord, newestAt, relativeAgeBetween]);

  const openBatch = () => {
    setForm(emptyForm());
    setError('');
    setWarnNames('');
    setShowModal(true);
  };

  const openFocused = (type) => {
    const f = emptyForm();
    setForm(f);
    setError('');
    setWarnNames('');
    setShowModal(true);
    setTimeout(() => {
      const el = document.getElementById(`vital-field-${type.key}`);
      el?.focus();
      el?.scrollIntoView?.({ block: 'center', behavior: 'smooth' });
    }, 50);
  };

  const handleSave = async (force = false) => {
    if (!patientId) return;
    setError('');

    const payload = { patient_id: patientId, device_source: 'manual' };
    const numericKeys = ['heart_rate', 'systolic_bp', 'diastolic_bp', 'o2_saturation', 'respiratory_rate', 'blood_glucose', 'weight', 'hrv'];
    let anyProvided = false;
    for (const k of numericKeys) {
      const raw = form[k];
      if (raw === '' || raw == null) continue;
      const num = Number(raw);
      if (Number.isNaN(num)) { setError(t('vitals.enterValue')); return; }
      payload[k] = num;
      anyProvided = true;
    }
    if (!anyProvided) { setError(t('vitals.enterValue')); return; }

    // Soft plausibility check unless the patient already confirmed (C3).
    if (!force) {
      const flagged = Object.keys(SOFT_BOUNDS).filter(k => {
        const v = payload[k];
        return v != null && (v < SOFT_BOUNDS[k][0] || v > SOFT_BOUNDS[k][1]);
      });
      if (flagged.length) {
        const names = [...new Set(flagged.map(k => t(SOFT_LABEL_KEY[k])))].join(', ');
        setWarnNames(names);
        return;
      }
    }

    setSaving(true);
    const { error: insErr } = await supabase.from('vitals').insert(payload);
    setSaving(false);
    if (insErr) { setError(humaneError(insErr)); return; }
    setWarnNames('');
    setShowModal(false);
    refreshHistory();
  };

  const cols = [
    t('common.date') + ' / ' + t('common.time'),
    t('vitals.heartRate'), t('vitals.bloodPressure'), t('vitals.spo2'),
    t('vitals.respiratory'), t('vitals.glucose'), t('vitals.weight'), t('vitals.hrv'),
  ];

  return (
    <div>
      <PageHead title={t('vitals.title')}>
        <Button size="sm" icon={IconPlus} onClick={openBatch}>{t('vitals.logVitals')}</Button>
      </PageHead>

      {/* Current Readings */}
      <div className="grid-vitals" style={{ marginBottom: 22 }}>
        {perVital.map(v => {
          const hasAny = v.latest != null;
          const stale = v.staleAgainstNewest;
          return (
            <Card key={v.key} hover pad={18} onClick={() => openFocused(v)}>
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', marginBottom: 12 }}>
                <IconChip icon={v.icon} tone={v.tone} size={40} />
                <Badge tone={!hasAny ? 'neutral' : stale ? 'warn' : 'good'}>
                  {!hasAny ? t('dashboardPatient.noData') : stale ? t('dashboardPatient.olderEntry') : t('dashboardPatient.current')}
                </Badge>
              </div>
              <div style={{ fontSize: 13, color: 'var(--text-secondary)', fontWeight: 600, marginBottom: 4 }}>{t(v.labelKey)}</div>
              <div style={{ display: 'flex', alignItems: 'baseline', gap: 5 }}>
                <span style={{ fontSize: 27, fontWeight: 800, letterSpacing: '-0.02em', color: hasAny ? 'var(--text)' : 'var(--text-muted)' }}>
                  {hasAny ? fmtNum(v.latest.value) : '—'}
                </span>
                {hasAny && <span style={{ fontSize: 13, color: 'var(--text-muted)', fontWeight: 600 }}>{t(v.unitKey)}</span>}
              </div>
              <div style={{ fontSize: 11.5, color: stale ? 'var(--warning)' : 'var(--text-muted)', marginTop: 8, minHeight: 14 }}>
                {stale
                  ? t('vitals.lastLogged', { age: stale })
                  : t('vitals.normalRange', { range: fmtNum(v.normal) })}
              </div>
            </Card>
          );
        })}
      </div>

      {/* History */}
      <Card pad={0}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '20px 22px 14px' }}>
          <h2 style={{ fontSize: 18, fontWeight: 800, color: 'var(--text)' }}>{t('vitals.history')}</h2>
          <span style={{ fontSize: 13, color: 'var(--text-muted)', fontWeight: 600 }}>{fmtNum(history.length)}</span>
        </div>

        {history.length === 0 ? (
          <div style={{ padding: '0 22px 22px' }}>
            <EmptyState icon={<IconChart size={44} />} title={t('vitals.noData')} description={t('vitals.logBlurb')} />
          </div>
        ) : (
          <div style={{ overflowX: 'auto' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', textAlign: 'left', minWidth: 680 }}>
              <thead>
                <tr>
                  {cols.map(h => (
                    <th key={h} style={{ padding: '10px 16px', fontSize: 11.5, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: '0.04em', background: 'var(--surface-alt)' }}>{h}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {history.map((row) => (
                  <tr key={row.id}>
                    <td style={{ padding: '14px 16px', fontSize: 13, fontWeight: 600, color: 'var(--text-secondary)', borderTop: '1px solid var(--border)' }}>{fmtDate(row.recorded_at, { dateStyle: 'medium', timeStyle: 'short' })}</td>
                    {[
                      row.heart_rate != null ? fmtNum(row.heart_rate) : '—',
                      row.systolic_bp || row.diastolic_bp ? `${fmtNum(row.systolic_bp ?? '--')}/${fmtNum(row.diastolic_bp ?? '--')}` : '—',
                      row.o2_saturation != null ? `${fmtNum(row.o2_saturation)}%` : '—',
                      row.respiratory_rate != null ? fmtNum(row.respiratory_rate) : '—',
                      row.blood_glucose != null ? fmtNum(row.blood_glucose) : '—',
                      row.weight != null ? fmtNum(row.weight) : '—',
                      row.hrv != null ? fmtNum(row.hrv) : '—',
                    ].map((val, i) => (
                      <td key={i} style={{ padding: '14px 16px', fontSize: 14, fontWeight: 700, color: 'var(--text)', borderTop: '1px solid var(--border)' }}>{val}</td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      {/* Batch Log Modal */}
      <Modal open={showModal} onClose={() => setShowModal(false)} title={t('vitals.logTitle')} width={560}>
        <p style={{ fontSize: 13.5, color: 'var(--text-secondary)', marginBottom: 16, lineHeight: 1.5 }}>
          {t('vitals.logBlurb')}
        </p>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(150px, 1fr))', gap: 12 }}>
          <Input id="vital-field-heart_rate" label={`${t('vitals.heartRate')} (${t('vitals.unitBpm')})`} type="number" placeholder="72" value={form.heart_rate} onChange={e => setForm(f => ({ ...f, heart_rate: e.target.value }))} />
          <Input id="vital-field-o2_saturation" label={`${t('vitals.spo2')} (%)`} type="number" placeholder="98" value={form.o2_saturation} onChange={e => setForm(f => ({ ...f, o2_saturation: e.target.value }))} />
          <Input id="vital-field-blood_pressure" label={`${t('vitals.systolic')} (${t('vitals.unitMmHg')})`} type="number" placeholder="120" value={form.systolic_bp} onChange={e => setForm(f => ({ ...f, systolic_bp: e.target.value }))} />
          <Input label={`${t('vitals.diastolic')} (${t('vitals.unitMmHg')})`} type="number" placeholder="80" value={form.diastolic_bp} onChange={e => setForm(f => ({ ...f, diastolic_bp: e.target.value }))} />
          <Input id="vital-field-respiratory_rate" label={`${t('vitals.respiratory')} (${t('vitals.unitPerMin')})`} type="number" placeholder="16" value={form.respiratory_rate} onChange={e => setForm(f => ({ ...f, respiratory_rate: e.target.value }))} />
          <Input id="vital-field-blood_glucose" label={`${t('vitals.glucose')} (${t('vitals.unitMgDl')})`} type="number" placeholder="95" value={form.blood_glucose} onChange={e => setForm(f => ({ ...f, blood_glucose: e.target.value }))} />
          <Input id="vital-field-weight" label={`${t('vitals.weight')} (${t('vitals.unitKg')})`} type="number" placeholder="70" value={form.weight} onChange={e => setForm(f => ({ ...f, weight: e.target.value }))} />
          <Input id="vital-field-hrv" label={`${t('vitals.hrv')} (${t('vitals.unitMs')})`} type="number" placeholder="45" value={form.hrv} onChange={e => setForm(f => ({ ...f, hrv: e.target.value }))} />
        </div>
        {error && (
          <div style={{ background: 'var(--danger-light)', color: 'var(--danger)', borderRadius: 10, padding: '10px 14px', fontSize: 13, marginTop: 14 }}>{error}</div>
        )}
        {warnNames && (
          <div style={{ background: 'var(--warning-light)', color: 'var(--warning)', borderRadius: 10, padding: '10px 14px', fontSize: 13, marginTop: 14, fontWeight: 600 }}>
            {t('vitals.unusualWarn', { names: warnNames })}
          </div>
        )}
        <div style={{ display: 'flex', gap: 12, marginTop: 20 }}>
          <Button variant="ghost" onClick={() => setShowModal(false)} full>{t('common.cancel')}</Button>
          <Button onClick={() => handleSave(!!warnNames)} disabled={saving} full>
            {saving ? t('common.saving') : warnNames ? t('vitals.saveAnyway') : t('common.save')}
          </Button>
        </div>
      </Modal>
    </div>
  );
}
