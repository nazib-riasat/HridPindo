import { useEffect, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Card, Badge, Button, Modal, Input, Select, EmptyState, PageHead, IconChip, Ring } from '../../components/UI';
import { IconPlus, IconPill } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import { useI18n } from '../../i18n';

export default function PatientMedication() {
  const { profile } = useAuth();
  const { t, fmtNum } = useI18n();
  const patientId = profile?.patients?.[0]?.user_id || profile?.id || null;

  const [meds, setMeds] = useState([]);
  const [todayLogs, setTodayLogs] = useState([]);
  const [diet, setDiet] = useState([]);
  const [showDietLog, setShowDietLog] = useState(false);
  const [dietForm, setDietForm] = useState({ food: '', calories: '', meal_time: 'breakfast' });
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState('');

  async function loadAll() {
    if (!patientId) return;
    const [{ data: meds }, { data: logs }, { data: diet }] = await Promise.all([
      supabase.from('medications').select('*').eq('patient_id', patientId).eq('active', true).order('time_of_day', { ascending: true }),
      supabase.from('medication_logs').select('*').eq('patient_id', patientId).gte('taken_at', new Date(new Date().setHours(0,0,0,0)).toISOString()),
      supabase.from('diet_recommendations').select('*').eq('patient_id', patientId).order('created_at', { ascending: false }),
    ]);
    setMeds(meds || []);
    setTodayLogs(logs || []);
    setDiet(diet || []);
  }

  useEffect(() => { loadAll(); }, [patientId]);

  const statusFor = (medId) => {
    const log = todayLogs.find(l => l.medication_id === medId);
    return log?.status || 'upcoming';
  };

  // C5: both outcomes are loggable — adherence metrics were "taken"-only
  // before, which inflated them by construction.
  const logDose = async (medId, status) => {
    if (!patientId) return;
    setError('');
    const { error } = await supabase.from('medication_logs').insert({
      medication_id: medId,
      patient_id: patientId,
      status,
    });
    if (error) { setError(humaneError(error)); return; }
    loadAll();
  };

  const saveDietLog = async () => {
    if (!patientId || !dietForm.food.trim()) return;
    setSaving(true);
    setError('');
    const { error } = await supabase.from('diet_logs').insert({
      patient_id: patientId,
      food_description: dietForm.food,
      calories_estimate: dietForm.calories ? parseInt(dietForm.calories, 10) : null,
      meal_time: dietForm.meal_time,
      is_alternate: true,
    });
    setSaving(false);
    if (error) { setError(humaneError(error)); return; }
    setShowDietLog(false);
    setDietForm({ food: '', calories: '', meal_time: 'breakfast' });
  };

  const takenCount = meds.filter(m => statusFor(m.id) === 'taken').length;
  const takenPct = meds.length ? Math.round((takenCount / meds.length) * 100) : 0;

  const mealLabel = (m) => ({
    breakfast: t('medication.mealBreakfast'),
    lunch: t('medication.mealLunch'),
    dinner: t('medication.mealDinner'),
    snack: t('medication.mealSnack'),
  })[m] || m;

  return (
    <div>
      <PageHead title={t('medication.title')}>
        <Button variant="outline" size="sm" icon={IconPlus} onClick={() => setShowDietLog(true)}>{t('medication.logAlternate')}</Button>
      </PageHead>

      {error && (
        <div style={{ background: 'var(--danger-light)', color: 'var(--danger)', borderRadius: 10, padding: '10px 14px', fontSize: 13, marginBottom: 14 }}>{error}</div>
      )}

      {/* Today's Schedule Banner */}
      <Card style={{ background: 'linear-gradient(135deg, var(--accent), var(--accent-ink))', color: 'var(--on-accent)', border: 'none', marginBottom: 18 }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 16 }}>
          <div>
            <div style={{ fontSize: 14, opacity: 0.85, fontWeight: 600 }}>{t('medication.todaysSchedule')}</div>
            <div style={{ fontSize: 26, fontWeight: 800, marginTop: 3 }}>{t('medication.takenOf', { taken: fmtNum(takenCount), total: fmtNum(meds.length) })}</div>
          </div>
          <div style={{ position: 'relative' }}>
            <Ring pct={takenPct} size={76} stroke={8} color="var(--on-accent)" track="color-mix(in srgb, var(--on-accent) 28%, transparent)" />
            <div style={{ position: 'absolute', inset: 0, display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: 16, fontWeight: 800 }}>{fmtNum(takenPct)}%</div>
          </div>
        </div>
      </Card>

      <div className="grid-main-aside">
        {/* Active Medications */}
        <Card>
          <h2 style={{ fontSize: 16.5, fontWeight: 800, marginBottom: 3 }}>{t('medication.activeMeds')}</h2>
          <p style={{ fontSize: 13, color: 'var(--text-muted)', marginBottom: 18 }}>{t('medication.prescribedBy')}</p>

          {meds.length === 0 ? (
            <EmptyState icon={<IconPill size={44} />} title={t('medication.noMedsTitle')} description={t('medication.noMedsDesc')} />
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 11 }}>
              {meds.map(med => {
                const status = statusFor(med.id);
                return (
                  <div key={med.id} style={{
                    display: 'flex', alignItems: 'center', gap: 15, padding: '15px 16px',
                    borderRadius: 15, border: '1px solid var(--border)', background: 'var(--surface-alt)',
                  }}>
                    <IconChip icon={IconPill} tone={status === 'taken' ? 'good' : status === 'missed' ? 'alert' : 'accent'} size={44} r={12} />
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div style={{ fontWeight: 700, fontSize: 15, color: 'var(--text)' }}>{med.name} <span style={{ color: 'var(--text-muted)', fontWeight: 600, fontSize: 13.5 }}>· {med.dosage}</span></div>
                      <div style={{ fontSize: 12.5, color: 'var(--text-muted)', marginTop: 2 }}>{med.frequency}{med.time_of_day ? ` · ${med.time_of_day}` : ''}{med.category ? ` · ${med.category}` : ''}</div>
                    </div>
                    <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'flex-end', gap: 7 }}>
                      <Badge tone={status === 'taken' ? 'good' : status === 'missed' ? 'alert' : 'neutral'}>
                        {status === 'taken' ? t('medication.statusTaken')
                          : status === 'missed' ? t('medication.statusMissed')
                          : status === 'skipped' ? t('medication.statusSkipped')
                          : t('medication.statusUpcoming')}
                      </Badge>
                      {status !== 'taken' && status !== 'skipped' && (
                        <div style={{ display: 'flex', gap: 6 }}>
                          <button
                            onClick={() => logDose(med.id, 'taken')}
                            style={{
                              padding: '5px 12px', borderRadius: 8, border: '1.5px solid var(--border)',
                              background: 'var(--surface)', color: 'var(--accent-ink)', fontSize: 11.5, fontWeight: 700,
                              cursor: 'pointer', fontFamily: 'var(--font-sans)',
                            }}
                          >{t('medication.markTaken')}</button>
                          <button
                            onClick={() => logDose(med.id, 'skipped')}
                            style={{
                              padding: '5px 12px', borderRadius: 8, border: 'none',
                              background: 'transparent', color: 'var(--text-muted)', fontSize: 11.5, fontWeight: 700,
                              cursor: 'pointer', fontFamily: 'var(--font-sans)',
                            }}
                          >{t('medication.markSkipped')}</button>
                        </div>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </Card>

        {/* Diet Recommendations */}
        <Card>
          <h3 style={{ fontSize: 16, fontWeight: 800, marginBottom: 16 }}>{t('medication.dietRecs')}</h3>
          {diet.length === 0 ? (
            <p style={{ fontSize: 13, color: 'var(--text-muted)' }}>{t('medication.noDiet')}</p>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 11 }}>
              {diet.map(d => (
                <div key={d.id} style={{ padding: '13px 14px', borderRadius: 13, border: '1px solid var(--border)' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 4 }}>
                    <span style={{ fontWeight: 700, fontSize: 14, color: 'var(--text)' }}>{d.food_name}</span>
                    {d.meal_time && <Badge tone="neutral">{mealLabel(d.meal_time)}</Badge>}
                  </div>
                  <div style={{ fontSize: 12.5, color: 'var(--text-muted)' }}>
                    {d.calories ? t('medication.cal', { n: fmtNum(d.calories) }) : ''}{d.calories && d.nutrients ? ' · ' : ''}{d.nutrients || ''}
                  </div>
                </div>
              ))}
            </div>
          )}
        </Card>
      </div>

      {/* Diet Log Modal */}
      <Modal open={showDietLog} onClose={() => setShowDietLog(false)} title={t('medication.logAlternate')}>
        <Input label={t('medication.foodWhat')} placeholder={t('medication.foodPh')} value={dietForm.food} onChange={e => setDietForm({ ...dietForm, food: e.target.value })} containerStyle={{ marginBottom: 12 }} />
        <Input label={t('medication.approxCal')} type="number" placeholder={t('medication.approxCalPh')} value={dietForm.calories} onChange={e => setDietForm({ ...dietForm, calories: e.target.value })} containerStyle={{ marginBottom: 12 }} />
        <Select
          label={t('medication.mealTime')}
          value={dietForm.meal_time}
          onChange={e => setDietForm({ ...dietForm, meal_time: e.target.value })}
          options={[
            { value: 'breakfast', label: t('medication.mealBreakfast') },
            { value: 'lunch', label: t('medication.mealLunch') },
            { value: 'dinner', label: t('medication.mealDinner') },
            { value: 'snack', label: t('medication.mealSnack') },
          ]}
          style={{ marginBottom: 20 }}
        />
        <div style={{ display: 'flex', gap: 12 }}>
          <Button variant="ghost" onClick={() => setShowDietLog(false)} full>{t('common.cancel')}</Button>
          <Button onClick={saveDietLog} disabled={saving} full>{saving ? t('common.saving') : t('common.save')}</Button>
        </div>
      </Modal>
    </div>
  );
}
