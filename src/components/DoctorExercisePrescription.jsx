import { useEffect, useMemo, useState } from 'react';
import { humaneError } from '../lib/humaneError';
import { Button, Select } from './UI';
import { supabase } from '../lib/supabase';
import { useI18n } from '../i18n';

const emptyForm = () => ({
  exercise_id: '',
  duration_min: '',
  frequency: '3',
  method: 'hrr',
  hr_low_pct: '',
  hr_high_pct: '',
  hr_low_bpm: '',
  hr_high_bpm: '',
  rpe_low: '',
  rpe_high: '',
  monitored: false,
  notes: '',
});

// Karvonen: target_bpm = resting + pct% × (peak − resting)
function karvonenRange(restingHr, peakHr, lowPct, highPct) {
  const r = Number(restingHr), p = Number(peakHr);
  const lo = lowPct === '' || lowPct == null ? null : Number(lowPct);
  const hi = highPct === '' || highPct == null ? null : Number(highPct);
  if (!r || !p || p <= r) return null;
  if (lo == null && hi == null) return null;
  const reserve = p - r;
  return {
    low:  lo != null && !Number.isNaN(lo) ? Math.round(r + (lo / 100) * reserve) : null,
    high: hi != null && !Number.isNaN(hi) ? Math.round(r + (hi / 100) * reserve) : null,
  };
}

export default function DoctorExercisePrescription({ patient, doctorId, onDone }) {
  const { t, fmtNum } = useI18n();

  const [hrVitals, setHrVitals] = useState(null);          // {resting_hr, peak_hr, peak_hr_source}
  const [exercises, setExercises] = useState([]);
  const [activeProgram, setActiveProgram] = useState(null); // {id, program_name}
  const [prescriptions, setPrescriptions] = useState([]);

  const [form, setForm] = useState(emptyForm());
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');
  const [msgKind, setMsgKind] = useState('');

  const refresh = async () => {
    const { data: pat } = await supabase
      .from('patients')
      .select('resting_hr, peak_hr, peak_hr_source')
      .eq('user_id', patient.id)
      .maybeSingle();
    setHrVitals(pat || null);

    const { data: pps } = await supabase
      .from('patient_programs')
      .select('program_id, rehab_programs(id, program_name, doctor_id)')
      .eq('patient_id', patient.id)
      .eq('status', 'active')
      .order('start_date', { ascending: false })
      .limit(1);
    const prog = pps?.[0]?.rehab_programs || null;
    setActiveProgram(prog ? { id: prog.id, program_name: prog.program_name } : null);

    if (prog?.id) {
      const { data: rx } = await supabase
        .from('rehab_exercises')
        .select(`
          id, target_duration_min, frequency_per_week, prescription_method,
          target_hr_low_pct_hrr, target_hr_high_pct_hrr,
          target_hr_low_bpm, target_hr_high_bpm,
          target_rpe_low, target_rpe_high,
          monitored_session_required, notes,
          exercises(id, exercise_type, category, intensity)
        `)
        .eq('program_id', prog.id)
        .order('id', { ascending: false });
      setPrescriptions(rx || []);
    } else {
      setPrescriptions([]);
    }

    const { data: exes } = await supabase
      .from('exercises')
      .select('id, exercise_type, category, intensity, default_duration_min')
      .order('exercise_type', { ascending: true });
    setExercises(exes || []);
  };

  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { refresh(); }, [patient.id]);

  const peakHrEstimated = hrVitals?.peak_hr_source === 'estimated';
  const peakHrUnknown   = !hrVitals?.peak_hr || !hrVitals?.peak_hr_source;
  const recommendRpe    = peakHrUnknown || peakHrEstimated;

  const karvonen = useMemo(() => {
    if (form.method !== 'hrr') return null;
    return karvonenRange(hrVitals?.resting_hr, hrVitals?.peak_hr, form.hr_low_pct, form.hr_high_pct);
  }, [form.method, form.hr_low_pct, form.hr_high_pct, hrVitals]);

  const setF = (k, v) => setForm(f => ({ ...f, [k]: v }));

  const validate = () => {
    if (!form.exercise_id) return t('rxExercise.errPickExercise');
    if (form.method === 'hrr') {
      if (form.hr_low_pct === '' || form.hr_high_pct === '') return t('rxExercise.errHrrRequired');
      const lo = Number(form.hr_low_pct), hi = Number(form.hr_high_pct);
      if (lo < 0 || hi > 100) return t('rxExercise.errHrrRange');
      if (lo >= hi) return t('rxExercise.errRangeInverted');
    } else if (form.method === 'rpe') {
      if (form.rpe_low === '' || form.rpe_high === '') return t('rxExercise.errRpeRequired');
      const lo = Number(form.rpe_low), hi = Number(form.rpe_high);
      if (lo < 6 || hi > 20) return t('rxExercise.errRpeRange');
      if (lo >= hi) return t('rxExercise.errRangeInverted');
    } else if (form.method === 'absolute_bpm') {
      if (form.hr_low_bpm === '' || form.hr_high_bpm === '') return t('rxExercise.errBpmRequired');
      const lo = Number(form.hr_low_bpm), hi = Number(form.hr_high_bpm);
      if (lo < 40 || hi > 220) return t('rxExercise.errBpmRange');
      if (lo >= hi) return t('rxExercise.errRangeInverted');
    }
    return null;
  };

  const ensureProgram = async () => {
    if (activeProgram?.id) return activeProgram.id;
    const { data: prog, error: progErr } = await supabase
      .from('rehab_programs')
      .insert({
        doctor_id: doctorId,
        program_name: `Cardiac rehab — ${patient.name || `Patient #${patient.id}`}`,
        description: 'Auto-created at first prescription',
        duration_weeks: 12,
      })
      .select('id, program_name')
      .single();
    if (progErr) throw progErr;
    const { error: ppErr } = await supabase.from('patient_programs').insert({
      patient_id: patient.id,
      program_id: prog.id,
      start_date: new Date().toISOString().slice(0, 10),
      status: 'active',
    });
    if (ppErr) throw ppErr;
    setActiveProgram({ id: prog.id, program_name: prog.program_name });
    return prog.id;
  };

  const prescribe = async () => {
    setMsg(''); setMsgKind('');
    const err = validate();
    if (err) { setMsg(err); setMsgKind('err'); return; }
    setSaving(true);
    try {
      const programId = await ensureProgram();
      const payload = {
        program_id: programId,
        exercise_id: parseInt(form.exercise_id, 10),
        target_duration_min: form.duration_min ? parseInt(form.duration_min, 10) : null,
        frequency_per_week: form.frequency ? parseInt(form.frequency, 10) : 3,
        prescription_method: form.method,
        target_hr_low_pct_hrr:  form.method === 'hrr' ? parseInt(form.hr_low_pct, 10)  : null,
        target_hr_high_pct_hrr: form.method === 'hrr' ? parseInt(form.hr_high_pct, 10) : null,
        target_hr_low_bpm:      form.method === 'absolute_bpm' ? parseInt(form.hr_low_bpm, 10)  : null,
        target_hr_high_bpm:     form.method === 'absolute_bpm' ? parseInt(form.hr_high_bpm, 10) : null,
        target_rpe_low:         form.method === 'rpe' ? parseInt(form.rpe_low, 10)  : null,
        target_rpe_high:        form.method === 'rpe' ? parseInt(form.rpe_high, 10) : null,
        monitored_session_required: !!form.monitored,
        notes: form.notes ? form.notes.trim() : null,
      };
      const { error: rxErr } = await supabase.from('rehab_exercises').insert(payload);
      if (rxErr) throw rxErr;
      setForm(emptyForm());
      setMsg(t('rxExercise.savedPrescription')); setMsgKind('ok');
      await refresh();
      onDone?.();
    } catch (e) {
      setMsg(humaneError(e, 'Could not save prescription'));
      setMsgKind('err');
    } finally {
      setSaving(false);
    }
  };

  const removeRx = async (id) => {
    const { error } = await supabase.from('rehab_exercises').delete().eq('id', id);
    if (error) { setMsg(humaneError(error)); setMsgKind('err'); return; }
    refresh();
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      <div style={{
        background: 'var(--teal-light)', color: 'var(--teal)', padding: '10px 14px',
        borderRadius: 10, fontSize: 12, fontWeight: 500,
      }}>
        <strong>{t('rxExercise.paneTitle')}</strong> · {t('rxExercise.paneSubtitle')}
      </div>

      {recommendRpe && (
        <div style={{
          background: 'var(--warning-light)', color: 'var(--warning)',
          border: '1px solid color-mix(in srgb, var(--warning) 35%, transparent)', borderRadius: 10,
          padding: '10px 14px', fontSize: 12,
        }}>
          {peakHrEstimated ? t('rxExercise.warnEstimated') : t('rxExercise.warnUnknown')}
        </div>
      )}

      <Section title={t('rxExercise.hrBaseline')}>
        <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
          <Pill label={t('rxExercise.restingHr')} value={hrVitals?.resting_hr != null ? `${fmtNum(hrVitals.resting_hr)} bpm` : '—'} />
          <Pill label={t('rxExercise.peakHr')}    value={hrVitals?.peak_hr     != null ? `${fmtNum(hrVitals.peak_hr)} bpm` : '—'} />
          <Pill label={t('rxExercise.peakHrSource')} value={hrVitals?.peak_hr_source ? t(`rxExercise.source_${hrVitals.peak_hr_source}`) : '—'} />
        </div>
        <p style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 6 }}>{t('rxExercise.hrBaselineHelp')}</p>
      </Section>

      <Section title={t('rxExercise.newPrescription')}>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(2, 1fr)', gap: 10 }}>
          <Select
            label={t('rxExercise.exercise')}
            value={form.exercise_id}
            onChange={e => setF('exercise_id', e.target.value)}
            options={[
              { value: '', label: t('rxExercise.selectExercise') },
              ...exercises.map(x => ({ value: String(x.id), label: `${x.exercise_type}${x.category ? ` (${x.category})` : ''}` })),
            ]}
          />
          <Select
            label={t('rxExercise.method')}
            value={form.method}
            onChange={e => setF('method', e.target.value)}
            options={[
              { value: 'hrr',          label: t('rxExercise.methodHrr') },
              { value: 'rpe',          label: t('rxExercise.methodRpe') },
              { value: 'absolute_bpm', label: t('rxExercise.methodBpm') },
            ]}
          />

          {form.method === 'hrr' && (
            <>
              <NumField label={t('rxExercise.hrrLowLabel')}  placeholder="40" value={form.hr_low_pct}  onChange={v => setF('hr_low_pct', v)}  min={0} max={100} suffix="%" />
              <NumField label={t('rxExercise.hrrHighLabel')} placeholder="60" value={form.hr_high_pct} onChange={v => setF('hr_high_pct', v)} min={0} max={100} suffix="%" />
            </>
          )}
          {form.method === 'rpe' && (
            <>
              <NumField label={t('rxExercise.rpeLowLabel')}  placeholder="11" value={form.rpe_low}  onChange={v => setF('rpe_low', v)}  min={6} max={20} />
              <NumField label={t('rxExercise.rpeHighLabel')} placeholder="13" value={form.rpe_high} onChange={v => setF('rpe_high', v)} min={6} max={20} />
            </>
          )}
          {form.method === 'absolute_bpm' && (
            <>
              <NumField label={t('rxExercise.bpmLowLabel')}  placeholder="95"  value={form.hr_low_bpm}  onChange={v => setF('hr_low_bpm', v)}  min={40} max={220} suffix="bpm" />
              <NumField label={t('rxExercise.bpmHighLabel')} placeholder="130" value={form.hr_high_bpm} onChange={v => setF('hr_high_bpm', v)} min={40} max={220} suffix="bpm" />
            </>
          )}

          <NumField label={t('rxExercise.duration')}  placeholder="20" value={form.duration_min} onChange={v => setF('duration_min', v)} min={1} max={120} suffix="min" />
          <NumField label={t('rxExercise.frequency')} placeholder="3"  value={form.frequency}    onChange={v => setF('frequency', v)}    min={1} max={7}   suffix="/wk" />
        </div>

        {form.method === 'hrr' && karvonen && (karvonen.low != null || karvonen.high != null) && (
          <div style={{ marginTop: 8, fontSize: 12, color: 'var(--text-secondary)' }}>
            {t('rxExercise.karvonenPreview', {
              low:  karvonen.low  != null ? fmtNum(karvonen.low)  : '—',
              high: karvonen.high != null ? fmtNum(karvonen.high) : '—',
            })}
            {peakHrEstimated && (
              <span style={{ color: 'var(--warning)' }}> · {t('rxExercise.karvonenEstimatedTag')}</span>
            )}
          </div>
        )}
        {form.method === 'hrr' && !karvonen && (
          <div style={{ marginTop: 8, fontSize: 12, color: 'var(--text-muted)' }}>
            {t('rxExercise.karvonenNoData')}
          </div>
        )}

        <label style={{ display: 'flex', alignItems: 'center', gap: 8, marginTop: 12, fontSize: 13, cursor: 'pointer' }}>
          <input type="checkbox" checked={form.monitored} onChange={e => setF('monitored', e.target.checked)} />
          {t('rxExercise.monitored')}
        </label>

        <div style={{ marginTop: 12 }}>
          <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>{t('rxExercise.notesLabel')}</label>
          <textarea
            value={form.notes}
            onChange={e => setF('notes', e.target.value)}
            placeholder={t('rxExercise.notesPh')}
            rows={2}
            style={textareaStyle}
          />
        </div>

        {msg && (
          <div style={{
            fontSize: 12, marginTop: 10,
            color: msgKind === 'ok' ? 'var(--success)' : 'var(--danger)',
          }}>{msg}</div>
        )}

        <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 12 }}>
          <Button onClick={prescribe} disabled={saving}>
            {saving ? t('common.saving') : t('rxExercise.savePrescription')}
          </Button>
        </div>
      </Section>

      <Section title={`${t('rxExercise.currentPlan')} (${fmtNum(prescriptions.length)})`}>
        {activeProgram && (
          <div style={{ fontSize: 11, color: 'var(--text-muted)', marginBottom: 8 }}>
            {t('rxExercise.programLabel')}: {activeProgram.program_name}
          </div>
        )}
        {prescriptions.length === 0 ? (
          <EmptyText text={t('rxExercise.noPrescriptions')} />
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            {prescriptions.map(rx => (
              <PrescriptionRow
                key={rx.id}
                rx={rx}
                hrVitals={hrVitals}
                t={t}
                fmtNum={fmtNum}
                onRemove={() => removeRx(rx.id)}
              />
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

function Section({ title, children }) {
  return (
    <div>
      <h4 style={{ fontSize: 14, fontWeight: 700, marginBottom: 10 }}>{title}</h4>
      {children}
    </div>
  );
}

function EmptyText({ text }) {
  return <div style={{ fontSize: 13, color: 'var(--text-muted)', textAlign: 'center', padding: '12px 0' }}>{text}</div>;
}

function Pill({ label, value }) {
  return (
    <div style={{ padding: '8px 12px', background: 'var(--bg-subtle)', border: '1px solid var(--border)', borderRadius: 10 }}>
      <div style={{ fontSize: 10, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4 }}>{label}</div>
      <div style={{ fontSize: 14, fontWeight: 700, marginTop: 2 }}>{value}</div>
    </div>
  );
}

function NumField({ label, value, onChange, suffix, ...rest }) {
  return (
    <div>
      <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>{label}</label>
      <div style={{ display: 'flex', alignItems: 'center', gap: 6, marginTop: 6 }}>
        <input
          type="number"
          value={value}
          onChange={e => onChange(e.target.value)}
          {...rest}
          style={{
            flex: 1, padding: '10px 14px',
            border: '1.5px solid var(--border)', borderRadius: 'var(--radius-md)',
            fontSize: 14, color: 'var(--text)', background: 'var(--surface)', outline: 'none',
          }}
        />
        {suffix && <span style={{ fontSize: 12, color: 'var(--text-muted)' }}>{suffix}</span>}
      </div>
    </div>
  );
}

function PrescriptionRow({ rx, hrVitals, t, fmtNum, onRemove }) {
  const method = rx.prescription_method || 'hrr';
  const target = describeTarget(rx, hrVitals, fmtNum);
  return (
    <div style={{ padding: 10, border: '1px solid var(--border)', borderRadius: 10, background: 'var(--surface)' }}>
      <div style={{ display: 'flex', alignItems: 'flex-start', gap: 10 }}>
        <div style={{ flex: 1 }}>
          <div style={{ fontWeight: 700, fontSize: 14 }}>
            {rx.exercises?.exercise_type || `Exercise #${rx.id}`}
            {rx.monitored_session_required && (
              <span style={{ marginLeft: 8, fontSize: 11, color: 'var(--warning)', fontWeight: 600 }}>
                · {t('rxExercise.monitoredTag')}
              </span>
            )}
          </div>
          <div style={{ fontSize: 12, color: 'var(--text-secondary)', marginTop: 2 }}>
            {rx.target_duration_min ? `${fmtNum(rx.target_duration_min)} ${t('rxExercise.minShort')} · ` : ''}
            {fmtNum(rx.frequency_per_week || 3)}{t('rxExercise.perWeekShort')}
            {rx.exercises?.category ? ` · ${rx.exercises.category}` : ''}
          </div>
          <div style={{ fontSize: 12, fontWeight: 600, color: 'var(--teal)', marginTop: 4 }}>
            {t(`rxExercise.methodShort_${method}`)}: {target}
          </div>
          {rx.notes && (
            <div style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 4 }}>{rx.notes}</div>
          )}
        </div>
        <button
          type="button"
          onClick={onRemove}
          style={{
            background: 'none', border: 'none', color: 'var(--danger)',
            fontSize: 12, fontWeight: 600, cursor: 'pointer', padding: '4px 6px',
          }}
        >{t('rxExercise.remove')}</button>
      </div>
    </div>
  );
}

function describeTarget(rx, hrVitals, fmtNum) {
  const m = rx.prescription_method || 'hrr';
  if (m === 'hrr') {
    const lo = rx.target_hr_low_pct_hrr, hi = rx.target_hr_high_pct_hrr;
    if (lo == null && hi == null) return '—';
    const range = `${lo ?? '?'}–${hi ?? '?'}% HRR`;
    const k = karvonenRange(hrVitals?.resting_hr, hrVitals?.peak_hr, lo, hi);
    if (k && (k.low != null || k.high != null)) {
      return `${range} (≈ ${fmtNum(k.low ?? '?')}–${fmtNum(k.high ?? '?')} bpm)`;
    }
    return range;
  }
  if (m === 'rpe') {
    return `Borg ${rx.target_rpe_low ?? '?'}–${rx.target_rpe_high ?? '?'}`;
  }
  if (m === 'absolute_bpm') {
    return `${fmtNum(rx.target_hr_low_bpm ?? '?')}–${fmtNum(rx.target_hr_high_bpm ?? '?')} bpm`;
  }
  return '—';
}
