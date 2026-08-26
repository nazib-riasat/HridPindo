import { useEffect, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Card, Button, Input, Select, Badge, EmptyState, PageHead, IconChip } from '../../components/UI';
import { IconActivity, IconWalk } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useT } from '../../i18n';

const CAT_ICONS = { Aerobic: IconActivity, Strength: IconActivity, Flexibility: IconWalk };
// DB value → label key (stored value stays English; only the label is localized).
const CAT_KEY = { Aerobic: 'exPlan.catAerobic', Strength: 'exPlan.catStrength', Flexibility: 'exPlan.catFlexibility' };
const INT_KEY = { Low: 'exPlan.intLow', Moderate: 'exPlan.intModerate', High: 'exPlan.intHigh' };

export default function DoctorExercisePlan() {
  const t = useT();
  const catLabel = (v) => CAT_KEY[v] ? t(CAT_KEY[v]) : (v || '—');
  const intLabel = (v) => INT_KEY[v] ? t(INT_KEY[v]) : t('exPlan.intUnset');
  const [exercises, setExercises] = useState([]);
  const [sortBy, setSortBy] = useState('newest');
  const [newName, setNewName] = useState('');
  const [newCat, setNewCat] = useState('Aerobic');
  const [newDuration, setNewDuration] = useState('');
  const [newIntensity, setNewIntensity] = useState('Moderate');
  const [saving, setSaving] = useState(false);
  const [err, setErr] = useState('');

  async function refresh() {
    const { data } = await supabase
      .from('exercises')
      .select('*')
      .order('created_at', { ascending: false });
    setExercises(data || []);
  }

  useEffect(() => { refresh(); }, []);

  const sorted = [...exercises].sort((a, b) => {
    switch (sortBy) {
      case 'newest': return new Date(b.created_at) - new Date(a.created_at);
      case 'oldest': return new Date(a.created_at) - new Date(b.created_at);
      case 'name': return (a.exercise_type || '').localeCompare(b.exercise_type || '');
      default: return 0;
    }
  });

  const handleSave = async () => {
    if (!newName.trim()) return;
    setSaving(true);
    setErr('');
    const { error } = await supabase.from('exercises').insert({
      exercise_type: newName,
      category: newCat,
      default_duration_min: newDuration ? parseInt(newDuration, 10) : null,
      intensity: newIntensity || null,
    });
    setSaving(false);
    if (error) { setErr(humaneError(error)); return; }
    setNewName(''); setNewDuration(''); setNewIntensity('Moderate');
    refresh();
  };

  const intensityTone = (i) => i === 'High' ? 'alert' : i === 'Moderate' ? 'warn' : i === 'Low' ? 'good' : 'neutral';

  return (
    <div>
      <PageHead title={t('doctor.exercisePlansTitle')} />

      <Card style={{ marginBottom: 18 }}>
        <h2 style={{ fontSize: 16, fontWeight: 800, marginBottom: 16 }}>{t('exPlan.createNew')}</h2>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(5, 1fr)', gap: 14, alignItems: 'flex-end' }} className="ex-form">
          <Input label={t('exPlan.name')} placeholder={t('exPlan.namePh')} value={newName} onChange={e => setNewName(e.target.value)} />
          <Select
            label={t('exPlan.category')}
            options={[{ value: 'Aerobic', label: t('exPlan.catAerobic') }, { value: 'Strength', label: t('exPlan.catStrength') }, { value: 'Flexibility', label: t('exPlan.catFlexibility') }]}
            value={newCat}
            onChange={e => setNewCat(e.target.value)}
          />
          <Input label={t('exPlan.duration')} type="number" placeholder={t('exPlan.durationPh')} value={newDuration} onChange={e => setNewDuration(e.target.value)} />
          <Select
            label={t('exPlan.intensity')}
            options={[{ value: 'Low', label: t('exPlan.intLow') }, { value: 'Moderate', label: t('exPlan.intModerate') }, { value: 'High', label: t('exPlan.intHigh') }]}
            value={newIntensity}
            onChange={e => setNewIntensity(e.target.value)}
          />
          <Button onClick={handleSave} disabled={saving} full>{saving ? t('common.saving') : t('exPlan.save')}</Button>
        </div>
        {err && <div style={{ background: 'var(--danger-light)', color: 'var(--danger)', borderRadius: 10, padding: '10px 14px', fontSize: 13, marginTop: 12 }}>{err}</div>}
      </Card>

      <Card pad={0}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '18px 22px', flexWrap: 'wrap', gap: 12 }}>
          <h2 style={{ fontSize: 16, fontWeight: 800 }}>{t('exPlan.library')}</h2>
          <Select value={sortBy} onChange={e => setSortBy(e.target.value)} style={{ width: 'auto' }} options={[
            { value: 'newest', label: t('exPlan.sortNewest') },
            { value: 'oldest', label: t('exPlan.sortOldest') },
            { value: 'name', label: t('exPlan.sortName') },
          ]} />
        </div>
        {sorted.length === 0 ? (
          <div style={{ padding: '0 22px 8px' }}>
            <EmptyState icon={<IconActivity size={44} />} title={t('exPlan.noneTitle')} description={t('exPlan.noneDesc')} />
          </div>
        ) : (
          <div style={{ overflowX: 'auto' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', textAlign: 'left', minWidth: 620 }}>
              <thead>
                <tr>
                  {[t('exPlan.colName'), t('exPlan.colCategory'), t('exPlan.colDuration'), t('exPlan.colIntensity')].map((h, i) => (
                    <th key={i} style={{ padding: '14px 22px', fontSize: 11.5, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: '0.04em', background: 'var(--surface-alt)' }}>{h}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {sorted.map(ex => (
                  <tr key={ex.id}>
                    <td style={{ padding: '16px 22px', borderTop: '1px solid var(--border)' }}>
                      <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                        <IconChip icon={CAT_ICONS[ex.category] || IconActivity} size={40} r={11} />
                        <span style={{ fontWeight: 700 }}>{ex.exercise_type}</span>
                      </div>
                    </td>
                    <td style={{ padding: '16px 22px', fontSize: 14, color: 'var(--text-secondary)', borderTop: '1px solid var(--border)' }}>{ex.category ? catLabel(ex.category) : '—'}</td>
                    <td style={{ padding: '16px 22px', fontSize: 14, color: 'var(--text-secondary)', borderTop: '1px solid var(--border)' }}>{ex.default_duration_min ? `${ex.default_duration_min} ${t('exPlan.minSuffix')}` : '—'}</td>
                    <td style={{ padding: '16px 22px', borderTop: '1px solid var(--border)' }}>
                      <Badge tone={intensityTone(ex.intensity)}>{intLabel(ex.intensity)}</Badge>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <style>{`@media (max-width: 768px) { .ex-form { grid-template-columns: 1fr !important; } }`}</style>
    </div>
  );
}
