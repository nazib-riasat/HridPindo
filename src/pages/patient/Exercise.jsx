import { useEffect, useMemo, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Card, Badge, ProgressBar, EmptyState, Modal, Button, PageHead, IconChip } from '../../components/UI';
import { IconActivity, IconWalk, IconCheck } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import { useI18n } from '../../i18n';

const SYMPTOM_KEYS = [
  { col: 'symptom_chest_pain',          tKey: 'sessionComplete.symptomChestPain' },
  { col: 'symptom_dizziness',           tKey: 'sessionComplete.symptomDizziness' },
  { col: 'symptom_palpitations',        tKey: 'sessionComplete.symptomPalpitations' },
  { col: 'symptom_shortness_of_breath', tKey: 'sessionComplete.symptomShortnessOfBreath' },
];

// Karvonen: target = resting + pct% × (peak − resting)
function karvonenRange(restingHr, peakHr, lowPct, highPct) {
  const r = Number(restingHr), p = Number(peakHr);
  if (!r || !p || p <= r) return null;
  const lo = lowPct == null ? null : Number(lowPct);
  const hi = highPct == null ? null : Number(highPct);
  if (lo == null && hi == null) return null;
  const reserve = p - r;
  return {
    low:  lo != null && !Number.isNaN(lo) ? Math.round(r + (lo / 100) * reserve) : null,
    high: hi != null && !Number.isNaN(hi) ? Math.round(r + (hi / 100) * reserve) : null,
  };
}

function describeTarget(rx, hrBaseline, t, fmtNum) {
  const m = rx.prescription_method;
  if (m === 'hrr') {
    const lo = rx.target_hr_low_pct_hrr, hi = rx.target_hr_high_pct_hrr;
    if (lo == null && hi == null) return t('sessionComplete.noTarget');
    const range = t('sessionComplete.targetHrr', { low: lo ?? '?', high: hi ?? '?' });
    const k = karvonenRange(hrBaseline?.resting_hr, hrBaseline?.peak_hr, lo, hi);
    if (k && (k.low != null || k.high != null)) {
      const bpm = t('sessionComplete.targetKarvonen', { low: fmtNum(k.low ?? '?'), high: fmtNum(k.high ?? '?') });
      return `${range} (${bpm})`;
    }
    return range;
  }
  if (m === 'rpe') {
    const lo = rx.target_rpe_low, hi = rx.target_rpe_high;
    if (lo == null && hi == null) return t('sessionComplete.noTarget');
    return t('sessionComplete.targetRpe', { low: lo ?? '?', high: hi ?? '?' });
  }
  if (m === 'absolute_bpm') {
    const lo = rx.target_hr_low_bpm, hi = rx.target_hr_high_bpm;
    if (lo == null && hi == null) return t('sessionComplete.noTarget');
    return t('sessionComplete.targetBpm', { low: fmtNum(lo ?? '?'), high: fmtNum(hi ?? '?') });
  }
  return t('sessionComplete.noTarget');
}

const emptySessionForm = () => ({
  duration_min: '',
  heart_rate_avg: '',
  heart_rate_max: '',
  symptoms: {
    symptom_chest_pain: false,
    symptom_dizziness: false,
    symptom_palpitations: false,
    symptom_shortness_of_breath: false,
  },
});

export default function PatientExercise() {
  const { profile } = useAuth();
  const { t, fmtNum } = useI18n();
  const patientId = profile?.patients?.[0]?.user_id || profile?.id || null;

  const [rehabExercises, setRehabExercises] = useState([]);
  const [assignedTests, setAssignedTests] = useState([]);
  const [todaySessions, setTodaySessions] = useState([]);
  const [weekSessions, setWeekSessions] = useState([]);
  const [hrBaseline, setHrBaseline] = useState(null);

  const [modalRx, setModalRx] = useState(null);
  const [form, setForm] = useState(emptySessionForm());
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');

  const reloadTodaySessions = async (pid) => {
    const startOfDay = new Date(); startOfDay.setHours(0, 0, 0, 0);
    const { data } = await supabase
      .from('exercise_sessions')
      .select('id, exercise_id, rehab_exercise_id, duration_min, recorded_at')
      .eq('patient_id', pid)
      .gte('recorded_at', startOfDay.toISOString());
    setTodaySessions(data || []);
  };

  const reloadWeekSessions = async (pid) => {
    const weekAgo = new Date(); weekAgo.setDate(weekAgo.getDate() - 7);
    const { data } = await supabase
      .from('exercise_sessions')
      .select('id, duration_min, recorded_at')
      .eq('patient_id', pid)
      .gte('recorded_at', weekAgo.toISOString());
    setWeekSessions(data || []);
  };

  useEffect(() => {
    if (!patientId) return;

    (async () => {
      const { data: programs } = await supabase
        .from('patient_programs')
        .select('program_id')
        .eq('patient_id', patientId)
        .eq('status', 'active');

      const programIds = (programs || []).map(p => p.program_id);
      if (programIds.length) {
        const { data: rx } = await supabase
          .from('rehab_exercises')
          .select(`
            id, target_duration_min, frequency_per_week, notes,
            prescription_method,
            target_hr_low_pct_hrr, target_hr_high_pct_hrr,
            target_hr_low_bpm, target_hr_high_bpm,
            target_rpe_low, target_rpe_high,
            monitored_session_required,
            exercises(*)
          `)
          .in('program_id', programIds);
        setRehabExercises(rx || []);

        // Doctor-assigned functional tests on the program. Needs the
        // rft_patient_select policy (MIGRATION 2026-07-17); until it runs
        // this read returns empty and the card simply hides.
        const { data: at } = await supabase
          .from('rehab_functional_tests')
          .select('id, functional_tests(test_type, category, description)')
          .in('program_id', programIds);
        setAssignedTests(at || []);
      }

      await reloadTodaySessions(patientId);
      await reloadWeekSessions(patientId);

      const { data: pat } = await supabase
        .from('patients')
        .select('resting_hr, peak_hr, peak_hr_source')
        .eq('user_id', patientId)
        .maybeSingle();
      setHrBaseline(pat || null);
    })();
  }, [patientId]);

  const openLogModal = (rx) => {
    setError('');
    const defaultDur = rx.target_duration_min || rx.exercises?.default_duration_min || '';
    setForm({
      ...emptySessionForm(),
      duration_min: defaultDur ? String(defaultDur) : '',
    });
    setModalRx(rx);
  };

  const closeModal = () => {
    setModalRx(null);
    setForm(emptySessionForm());
    setError('');
    setSaving(false);
  };

  const toggleSymptom = (col) => {
    setForm(f => ({ ...f, symptoms: { ...f.symptoms, [col]: !f.symptoms[col] } }));
  };

  const handleSave = async () => {
    setError('');
    if (!modalRx || !patientId) return;
    const dur = Number(form.duration_min);
    if (!dur || dur <= 0) { setError(t('sessionComplete.errDurationRequired')); return; }

    const avg = form.heart_rate_avg === '' ? null : Number(form.heart_rate_avg);
    const max = form.heart_rate_max === '' ? null : Number(form.heart_rate_max);
    if (avg != null && (Number.isNaN(avg) || avg < 30 || avg > 250)) {
      setError(t('sessionComplete.errHrRange')); return;
    }
    if (max != null && (Number.isNaN(max) || max < 30 || max > 250)) {
      setError(t('sessionComplete.errHrRange')); return;
    }

    setSaving(true);
    const { error: insErr } = await supabase.from('exercise_sessions').insert({
      patient_id: patientId,
      exercise_id: modalRx.exercises?.id || null,
      rehab_exercise_id: modalRx.id,
      duration_min: dur,
      heart_rate_avg: avg,
      heart_rate_max: max,
      device_source: 'manual',
      symptom_chest_pain:          form.symptoms.symptom_chest_pain,
      symptom_dizziness:           form.symptoms.symptom_dizziness,
      symptom_palpitations:        form.symptoms.symptom_palpitations,
      symptom_shortness_of_breath: form.symptoms.symptom_shortness_of_breath,
    });
    if (insErr) { setSaving(false); setError(humaneError(insErr)); return; }

    closeModal();
    await reloadTodaySessions(patientId);
    await reloadWeekSessions(patientId);
  };

  const totalWeekMin = weekSessions.reduce((sum, s) => sum + (s.duration_min || 0), 0);
  const workoutsDone = weekSessions.length;
  // C6: the weekly target comes from the doctor's actual prescription
  // (Σ duration × frequency), not a hardcoded guideline number.
  const weeklyTargetMin = rehabExercises.reduce(
    (sum, rx) => sum + (rx.target_duration_min || rx.exercises?.default_duration_min || 0) * (rx.frequency_per_week || 3),
    0,
  );

  const doneRehabExerciseIds = useMemo(
    () => new Set(todaySessions.map(s => s.rehab_exercise_id).filter(Boolean)),
    [todaySessions]
  );

  const intensityLabel = (i) => {
    if (i === 'High') return t('exercise.intensityHigh');
    if (i === 'Moderate') return t('exercise.intensityModerate');
    if (i === 'Low') return t('exercise.intensityLow');
    return '—';
  };
  const intensityTone = (i) => i === 'High' ? 'alert' : i === 'Moderate' ? 'warn' : 'good';

  const stats = [
    { label: t('exercise.assignedExercises'), value: rehabExercises.length, sub: t('exercise.statTotal'), icon: IconActivity, tone: 'accent' },
    { label: t('exercise.weeklyMinutes'), value: totalWeekMin, sub: t('exercise.statMin'), icon: IconWalk, tone: 'good' },
    { label: t('exercise.workoutsThisWeek'), value: workoutsDone, sub: t('exercise.statSessions'), icon: IconCheck, tone: 'accent' },
  ];

  return (
    <div>
      <PageHead title={t('exercise.title')} />

      {/* Stats */}
      <div className="grid-3" style={{ marginBottom: 18 }}>
        {stats.map(s => (
          <Card key={s.label} pad={18} style={{ display: 'flex', alignItems: 'center', gap: 14 }}>
            <IconChip icon={s.icon} tone={s.tone} size={46} r={13} />
            <div>
              <div style={{ fontSize: 26, fontWeight: 800, color: 'var(--text)', lineHeight: 1 }}>{fmtNum(s.value)}<span style={{ fontSize: 13, color: 'var(--text-muted)', fontWeight: 600, marginLeft: 5 }}>{s.sub}</span></div>
              <div style={{ fontSize: 12.5, color: 'var(--text-secondary)', fontWeight: 600, marginTop: 5 }}>{s.label}</div>
            </div>
          </Card>
        ))}
      </div>

      <div className="grid-main-aside">
        {/* Assigned plan */}
        <Card>
          <h2 style={{ fontSize: 18, fontWeight: 800, marginBottom: 18 }}>{t('exercise.assignedPlan')}</h2>
          {rehabExercises.length === 0 ? (
            <EmptyState icon={<IconActivity size={44} />} title={t('exercise.noExercisesTitle')} description={t('exercise.noExercisesDesc')} />
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 11 }}>
              {rehabExercises.map(rx => {
                const dur = rx.target_duration_min || rx.exercises?.default_duration_min || 0;
                const freq = rx.frequency_per_week || 3;
                return (
                  <div key={rx.id} style={{
                    display: 'flex', alignItems: 'center', gap: 15, padding: '15px 16px',
                    borderRadius: 15, background: 'var(--surface-alt)', border: '1px solid var(--border)',
                  }}>
                    <IconChip icon={IconActivity} tone="neutral" size={42} r={12} />
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div style={{ fontWeight: 700, fontSize: 15, color: 'var(--text)' }}>{rx.exercises?.exercise_type}</div>
                      <div style={{ fontSize: 12.5, color: 'var(--text-muted)', marginTop: 2 }}>
                        {t('exercise.minutes', { n: fmtNum(dur) })} · {t('exercise.perWeek', { n: fmtNum(freq) })} · {rx.exercises?.category || '—'}
                      </div>
                    </div>
                    <Badge tone={intensityTone(rx.exercises?.intensity)}>
                      {intensityLabel(rx.exercises?.intensity)}
                    </Badge>
                  </div>
                );
              })}
            </div>
          )}
          {assignedTests.length > 0 && (
            <div style={{ marginTop: 18, paddingTop: 16, borderTop: '1px solid var(--border)' }}>
              <h3 style={{ fontSize: 15, fontWeight: 800, marginBottom: 4 }}>{t('exercise.assignedTests')}</h3>
              <p style={{ fontSize: 12, color: 'var(--text-muted)', marginBottom: 10 }}>{t('exercise.assignedTestsHint')}</p>
              <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                {assignedTests.map(a => (
                  <div key={a.id} style={{
                    display: 'flex', alignItems: 'center', gap: 12, padding: '10px 14px',
                    borderRadius: 12, background: 'var(--surface-alt)', border: '1px solid var(--border)',
                  }}>
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div style={{ fontWeight: 700, fontSize: 14, color: 'var(--text)' }}>{a.functional_tests?.test_type}</div>
                      {a.functional_tests?.description && (
                        <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 2 }}>{a.functional_tests.description}</div>
                      )}
                    </div>
                    {a.functional_tests?.category && <Badge>{a.functional_tests.category}</Badge>}
                  </div>
                ))}
              </div>
            </div>
          )}
        </Card>

        {/* Today's Workout + progress */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
          <Card>
            <h3 style={{ fontSize: 16, fontWeight: 800, marginBottom: 14 }}>{t('exercise.todaysWorkout')}</h3>
            {rehabExercises.length === 0 ? (
              <p style={{ fontSize: 13, color: 'var(--text-muted)' }}>{t('exercise.noWorkouts')}</p>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                {rehabExercises.map(rx => {
                  const done = doneRehabExerciseIds.has(rx.id);
                  const dur = rx.target_duration_min || rx.exercises?.default_duration_min || 0;
                  return (
                    <div
                      key={rx.id}
                      onClick={() => !done && openLogModal(rx)}
                      style={{
                        display: 'flex', alignItems: 'center', gap: 12, padding: '12px 13px',
                        borderRadius: 12, border: `1px solid ${done ? 'transparent' : 'var(--border)'}`,
                        background: done ? 'var(--success-light)' : 'var(--surface)', cursor: done ? 'default' : 'pointer', transition: 'all 0.2s',
                      }}
                    >
                      <div style={{
                        width: 24, height: 24, borderRadius: 7, flexShrink: 0,
                        border: `2px solid ${done ? 'var(--success)' : 'var(--border)'}`,
                        background: done ? 'var(--success)' : 'var(--surface)',
                        display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff',
                      }}>
                        {done && <IconCheck size={15} sw={2.6} />}
                      </div>
                      <div style={{ flex: 1, minWidth: 0 }}>
                        <div style={{ fontWeight: 700, fontSize: 13.5, textDecoration: done ? 'line-through' : 'none', color: done ? 'var(--text-secondary)' : 'var(--text)' }}>{rx.exercises?.exercise_type}</div>
                        <div style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>{t('exercise.minutes', { n: fmtNum(dur) })} · {rx.exercises?.category || '—'}</div>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </Card>

          <Card>
            <h3 style={{ fontSize: 15, fontWeight: 800, marginBottom: 12 }}>{t('exercise.weeklyProgress')}</h3>
            <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 12.5, color: 'var(--text-muted)', marginBottom: 9, fontWeight: 600 }}>
              <span>{t('exercise.sessionsPlural', { n: fmtNum(workoutsDone) })}</span>
              <span>
                {t('exercise.minutes', {
                  n: weeklyTargetMin > 0 ? `${fmtNum(totalWeekMin)} / ${fmtNum(weeklyTargetMin)}` : fmtNum(totalWeekMin),
                })}
              </span>
            </div>
            {weeklyTargetMin > 0 && (
              <ProgressBar value={Math.min(100, totalWeekMin / weeklyTargetMin * 100)} height={9} />
            )}
          </Card>
        </div>
      </div>

      {/* Completion modal */}
      <Modal
        open={!!modalRx}
        onClose={closeModal}
        title={t('sessionComplete.modalTitle', { name: modalRx?.exercises?.exercise_type || '' })}
        width={520}
      >
        {modalRx && (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
            <div style={{ background: 'var(--teal-light)', color: 'var(--accent-ink)', padding: '10px 12px', borderRadius: 10, fontSize: 12.5 }}>
              <strong>{t('sessionComplete.targetLabel')}:</strong> {describeTarget(modalRx, hrBaseline, t, fmtNum)}
            </div>

            {modalRx.monitored_session_required && (
              <div style={{
                background: 'var(--warning-light)', color: 'var(--warning)',
                border: '1px solid color-mix(in srgb, var(--warning) 32%, transparent)', borderRadius: 10,
                padding: '10px 12px', fontSize: 12.5,
              }}>
                {t('sessionComplete.monitoredNote')}
              </div>
            )}

            <div>
              <label style={fieldLabelStyle}>{t('sessionComplete.durationLabel')}</label>
              <input
                type="number" inputMode="numeric"
                min={1} max={240}
                value={form.duration_min}
                onChange={e => setForm(f => ({ ...f, duration_min: e.target.value }))}
                style={fieldInputStyle}
              />
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10 }}>
              <div>
                <label style={fieldLabelStyle}>{t('sessionComplete.avgHrLabel')}</label>
                <input
                  type="number" inputMode="numeric"
                  placeholder="—"
                  value={form.heart_rate_avg}
                  onChange={e => setForm(f => ({ ...f, heart_rate_avg: e.target.value }))}
                  style={fieldInputStyle}
                />
              </div>
              <div>
                <label style={fieldLabelStyle}>{t('sessionComplete.maxHrLabel')}</label>
                <input
                  type="number" inputMode="numeric"
                  placeholder="—"
                  value={form.heart_rate_max}
                  onChange={e => setForm(f => ({ ...f, heart_rate_max: e.target.value }))}
                  style={fieldInputStyle}
                />
              </div>
            </div>

            <div>
              <label style={fieldLabelStyle}>{t('sessionComplete.symptomsLabel')}</label>
              <div style={{ fontSize: 11.5, color: 'var(--text-muted)', marginTop: 2, marginBottom: 8 }}>
                {t('sessionComplete.symptomsNote')}
              </div>
              <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
                {SYMPTOM_KEYS.map(s => {
                  const active = form.symptoms[s.col];
                  return (
                    <button
                      key={s.col}
                      type="button"
                      onClick={() => toggleSymptom(s.col)}
                      style={{
                        padding: '8px 14px', borderRadius: 999,
                        border: `1px solid ${active ? 'var(--danger)' : 'var(--border)'}`,
                        background: active ? 'var(--danger-light)' : 'var(--surface-alt)',
                        color: active ? 'var(--danger)' : 'var(--text-secondary)',
                        fontSize: 13, fontWeight: 700, cursor: 'pointer', fontFamily: 'var(--font-sans)',
                      }}
                    >
                      {t(s.tKey)}
                    </button>
                  );
                })}
              </div>
            </div>

            {error && (
              <div style={{ background: 'var(--danger-light)', color: 'var(--danger)', borderRadius: 10, padding: '10px 14px', fontSize: 13 }}>{error}</div>
            )}

            <div style={{ display: 'flex', gap: 10 }}>
              <Button variant="ghost" onClick={closeModal} full>{t('common.cancel')}</Button>
              <Button onClick={handleSave} disabled={saving} full>
                {saving ? t('common.saving') : t('sessionComplete.saveSession')}
              </Button>
            </div>
          </div>
        )}
      </Modal>
    </div>
  );
}

const fieldLabelStyle = { fontSize: 13, fontWeight: 600, color: 'var(--label)' };
const fieldInputStyle = {
  width: '100%', marginTop: 6, padding: '12px 14px',
  border: '1.5px solid var(--border)', borderRadius: 'var(--radius-md)',
  fontSize: 15, color: 'var(--text)', background: 'var(--surface-alt)', outline: 'none',
};
