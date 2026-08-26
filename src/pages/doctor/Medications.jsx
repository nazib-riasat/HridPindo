import { useEffect, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Card, Avatar, Badge, EmptyState, Input, Select, Button, PageHead, IconChip } from '../../components/UI';
import { IconShield, IconPill, IconActivity } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import { freqOptions, freqLabel, mealOptions, mealLabel } from '../../components/DoctorPatientActions';
import { useT } from '../../i18n';

export default function DoctorMedications() {
  const { profile } = useAuth();
  const t = useT();
  const doctorId = profile?.doctors?.[0]?.user_id || profile?.id || null;

  const [patients, setPatients] = useState([]);
  const [selectedId, setSelectedId] = useState(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    if (!doctorId) return;
    (async () => {
      setLoading(true);
      const { data } = await supabase
        .from('patients')
        .select('user_id, current_risk, users!patients_user_id_fkey(id, full_name, email)')
        .eq('assigned_doctor_id', doctorId);
      const list = (data || []).map(p => ({
        id: p.user_id,
        name: p.users?.full_name || 'Unnamed patient',
        email: p.users?.email,
        risk: p.current_risk || 'moderate',
      }));
      setPatients(list);
      setSelectedId(list[0]?.id || null);
      setLoading(false);
    })();
  }, [doctorId]);

  const selected = patients.find(p => p.id === selectedId);

  return (
    <div>
      <PageHead title={t('doctor.medsTitle')} />
      <p style={{ color: 'var(--text-secondary)', fontSize: 14, marginTop: -14, marginBottom: 20 }}>{t('manage.medsPageSubtitle')}</p>

      {loading ? (
        <Card><div style={{ padding: 40, textAlign: 'center', color: 'var(--text-muted)' }}>{t('doctor.loadingPatients')}</div></Card>
      ) : patients.length === 0 ? (
        <Card><EmptyState icon={<IconShield size={44} />} title={t('doctor.noPatientsTitle')} description={t('doctor.noPatientsMedsDesc')} /></Card>
      ) : (
        <div style={{ display: 'grid', gridTemplateColumns: '280px 1fr', gap: 18 }} className="meds-layout">
          {/* Patient picker */}
          <Card pad={12} style={{ maxHeight: 'calc(100vh - 200px)', overflowY: 'auto' }}>
            <div style={{ fontSize: 12, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4, padding: '4px 8px 10px' }}>
              {t('manage.yourPatients', { n: patients.length })}
            </div>
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              {patients.map(p => {
                const on = selectedId === p.id;
                return (
                  <button
                    key={p.id}
                    onClick={() => setSelectedId(p.id)}
                    style={{
                      display: 'flex', alignItems: 'center', gap: 10, padding: '10px',
                      borderRadius: 12, cursor: 'pointer', textAlign: 'left', border: 'none',
                      background: on ? 'var(--teal-light)' : 'transparent',
                      color: on ? 'var(--accent-ink)' : 'var(--text)',
                      fontWeight: on ? 700 : 600, fontFamily: 'var(--font-sans)',
                    }}
                  >
                    <Avatar name={p.name} size={32} />
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div style={{ fontSize: 13, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{p.name}</div>
                      <div style={{ fontSize: 10.5, color: 'var(--text-muted)' }}>#{p.id}</div>
                    </div>
                  </button>
                );
              })}
            </div>
          </Card>

          {/* Content */}
          <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
            {selected && (
              <>
                <Card>
                  <div style={{ display: 'flex', alignItems: 'center', gap: 14 }}>
                    <Avatar name={selected.name} size={48} />
                    <div>
                      <div style={{ fontSize: 18, fontWeight: 800 }}>{selected.name}</div>
                      <div style={{ fontSize: 12.5, color: 'var(--text-muted)' }}>#{selected.id} · {selected.email || '—'}</div>
                    </div>
                  </div>
                </Card>

                <MedicationSection key={`m-${selected.id}`} patientId={selected.id} doctorId={doctorId} />
                <DietSection key={`d-${selected.id}`} patientId={selected.id} doctorId={doctorId} />
              </>
            )}
          </div>
        </div>
      )}

      <style>{`@media (max-width: 768px) { .meds-layout { grid-template-columns: 1fr !important; } }`}</style>
    </div>
  );
}

function SectionHead({ icon, title }) {
  return (
    <div style={{ display: 'flex', alignItems: 'center', gap: 11, marginBottom: 16 }}>
      <IconChip icon={icon} size={40} r={12} />
      <h2 style={{ fontSize: 18, fontWeight: 800 }}>{title}</h2>
    </div>
  );
}

function MedicationSection({ patientId, doctorId }) {
  const t = useT();
  const [meds, setMeds] = useState([]);
  const [form, setForm] = useState({ name: '', dosage: '', frequency: 'Daily', time_of_day: '', category: '', notes: '' });
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');

  const refresh = async () => {
    const { data } = await supabase.from('medications').select('*').eq('patient_id', patientId).order('created_at', { ascending: false });
    setMeds(data || []);
  };
  useEffect(() => { refresh(); }, [patientId]);

  const add = async () => {
    setMsg('');
    if (!form.name.trim() || !form.dosage.trim()) return setMsg(t('manage.nameDosageRequired'));
    setSaving(true);
    const { error } = await supabase.from('medications').insert({
      patient_id: patientId, prescribed_by: doctorId,
      name: form.name.trim(), dosage: form.dosage.trim(),
      frequency: form.frequency, time_of_day: form.time_of_day || null,
      category: form.category || null, active: true,
      notes: form.notes || null,
      start_date: new Date().toISOString().slice(0, 10),
    });
    setSaving(false);
    if (error) return setMsg(humaneError(error));
    setForm({ name: '', dosage: '', frequency: 'Daily', time_of_day: '', category: '', notes: '' });
    refresh();
  };

  const toggle = async (id, active) => {
    await supabase.from('medications').update({ active: !active }).eq('id', id);
    refresh();
  };

  return (
    <Card>
      <SectionHead icon={IconPill} title={t('manage.medSectionTitle')} />

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: 10 }}>
        <Input label={t('manage.drugName')} placeholder={t('manage.drugNamePh')} value={form.name} onChange={e => setForm(f => ({ ...f, name: e.target.value }))} />
        <Input label={t('manage.dosage')} placeholder={t('manage.dosagePh')} value={form.dosage} onChange={e => setForm(f => ({ ...f, dosage: e.target.value }))} />
        <Select label={t('manage.frequency')} value={form.frequency} onChange={e => setForm(f => ({ ...f, frequency: e.target.value }))} options={freqOptions(t)} />
        <Input label={t('manage.timeOfDay')} placeholder={t('manage.timeOfDayPh')} value={form.time_of_day} onChange={e => setForm(f => ({ ...f, time_of_day: e.target.value }))} />
        <Input label={t('manage.category')} placeholder={t('manage.categoryPh')} value={form.category} onChange={e => setForm(f => ({ ...f, category: e.target.value }))} />
        <Input label={t('manage.notes')} placeholder={t('manage.notesMedPh')} value={form.notes} onChange={e => setForm(f => ({ ...f, notes: e.target.value }))} />
      </div>

      {msg && <div style={{ fontSize: 12, color: 'var(--text-secondary)', marginTop: 10 }}>{msg}</div>}

      <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 14 }}>
        <Button onClick={add} disabled={saving}>{saving ? t('common.saving') : t('manage.prescribe')}</Button>
      </div>

      <div style={{ borderTop: '1px solid var(--border)', margin: '18px 0 14px' }} />
      <h4 style={{ fontSize: 14, fontWeight: 800, marginBottom: 10 }}>{t('manage.currentMeds', { n: meds.length })}</h4>
      {meds.length === 0 ? (
        <div style={{ fontSize: 13, color: 'var(--text-muted)', textAlign: 'center', padding: '16px 0' }}>{t('manage.noMeds')}</div>
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          {meds.map(m => (
            <div key={m.id} style={{ display: 'flex', gap: 10, padding: 12, border: '1px solid var(--border)', borderRadius: 13, background: 'var(--surface-alt)', alignItems: 'center' }}>
              <div style={{ flex: 1, minWidth: 0 }}>
                <div style={{ fontWeight: 700, fontSize: 14 }}>{m.name} <span style={{ color: 'var(--text-muted)', fontWeight: 600 }}>· {m.dosage}</span></div>
                <div style={{ fontSize: 12.5, color: 'var(--text-secondary)' }}>{freqLabel(m.frequency, t)}{m.time_of_day ? ` ${t('manage.atTime', { time: m.time_of_day })}` : ''}{m.category ? ` · ${m.category}` : ''}</div>
                {m.notes && <div style={{ fontSize: 11.5, color: 'var(--text-muted)', marginTop: 2 }}>{m.notes}</div>}
              </div>
              <Badge tone={m.active ? 'good' : 'neutral'}>{m.active ? t('manage.active') : t('manage.stopped')}</Badge>
              <button
                onClick={() => toggle(m.id, m.active)}
                style={{ background: 'none', border: 'none', cursor: 'pointer', color: 'var(--accent-ink)', fontWeight: 700, fontSize: 13, fontFamily: 'var(--font-sans)' }}
              >
                {m.active ? t('manage.stop') : t('manage.resume')}
              </button>
            </div>
          ))}
        </div>
      )}
    </Card>
  );
}

function DietSection({ patientId, doctorId }) {
  const t = useT();
  const [items, setItems] = useState([]);
  const [form, setForm] = useState({ food_name: '', calories: '', nutrients: '', meal_time: 'breakfast', notes: '' });
  const [saving, setSaving] = useState(false);
  const [msg, setMsg] = useState('');

  const refresh = async () => {
    const { data } = await supabase.from('diet_recommendations').select('*').eq('patient_id', patientId).order('created_at', { ascending: false });
    setItems(data || []);
  };
  useEffect(() => { refresh(); }, [patientId]);

  const add = async () => {
    setMsg('');
    if (!form.food_name.trim()) return setMsg(t('manage.foodRequired'));
    setSaving(true);
    const { error } = await supabase.from('diet_recommendations').insert({
      patient_id: patientId, prescribed_by: doctorId,
      food_name: form.food_name.trim(),
      calories: form.calories ? parseInt(form.calories, 10) : null,
      nutrients: form.nutrients || null, meal_time: form.meal_time, notes: form.notes || null,
    });
    setSaving(false);
    if (error) return setMsg(humaneError(error));
    setForm({ food_name: '', calories: '', nutrients: '', meal_time: 'breakfast', notes: '' });
    refresh();
  };

  const remove = async (id) => { await supabase.from('diet_recommendations').delete().eq('id', id); refresh(); };

  return (
    <Card>
      <SectionHead icon={IconActivity} title={t('manage.dietSectionTitle')} />

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: 10 }}>
        <Input label={t('manage.food')} placeholder={t('manage.foodPh')} value={form.food_name} onChange={e => setForm(f => ({ ...f, food_name: e.target.value }))} />
        <Input label={t('manage.calories')} type="number" placeholder={t('manage.caloriesPh')} value={form.calories} onChange={e => setForm(f => ({ ...f, calories: e.target.value }))} />
        <Select label={t('manage.meal')} value={form.meal_time} onChange={e => setForm(f => ({ ...f, meal_time: e.target.value }))} options={mealOptions(t)} />
        <Input label={t('manage.nutrients')} placeholder={t('manage.nutrientsPh')} value={form.nutrients} onChange={e => setForm(f => ({ ...f, nutrients: e.target.value }))} />
        <Input label={t('manage.notes')} placeholder={t('manage.notesDietPh')} value={form.notes} onChange={e => setForm(f => ({ ...f, notes: e.target.value }))} />
      </div>

      {msg && <div style={{ fontSize: 12, color: 'var(--text-secondary)', marginTop: 10 }}>{msg}</div>}

      <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 14 }}>
        <Button onClick={add} disabled={saving}>{saving ? t('common.saving') : t('manage.addToPlan')}</Button>
      </div>

      <div style={{ borderTop: '1px solid var(--border)', margin: '18px 0 14px' }} />
      <h4 style={{ fontSize: 14, fontWeight: 800, marginBottom: 10 }}>{t('manage.currentPlan', { n: items.length })}</h4>
      {items.length === 0 ? (
        <div style={{ fontSize: 13, color: 'var(--text-muted)', textAlign: 'center', padding: '16px 0' }}>{t('manage.noDiet')}</div>
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          {items.map(d => (
            <div key={d.id} style={{ display: 'flex', gap: 10, padding: 12, border: '1px solid var(--border)', borderRadius: 13, background: 'var(--surface-alt)', alignItems: 'center' }}>
              <div style={{ flex: 1, minWidth: 0 }}>
                <div style={{ fontWeight: 700, fontSize: 14 }}>{d.food_name} <span style={{ color: 'var(--text-muted)', fontWeight: 600 }}>· {mealLabel(d.meal_time, t)}</span></div>
                <div style={{ fontSize: 12.5, color: 'var(--text-secondary)' }}>{d.calories ? t('manage.kcal', { n: d.calories }) : '—'}{d.nutrients ? ` · ${d.nutrients}` : ''}{d.notes ? ` · ${d.notes}` : ''}</div>
              </div>
              <button onClick={() => remove(d.id)} style={{ background: 'none', border: 'none', cursor: 'pointer', color: 'var(--danger)', fontWeight: 700, fontSize: 13, fontFamily: 'var(--font-sans)' }}>{t('manage.remove')}</button>
            </div>
          ))}
        </div>
      )}
    </Card>
  );
}
