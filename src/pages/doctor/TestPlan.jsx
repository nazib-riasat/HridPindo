import { useEffect, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Card, Button, Input, Select, Badge, EmptyState, PageHead, IconChip } from '../../components/UI';
import { IconClock, IconChart, IconLungs } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useT } from '../../i18n';

const CAT_ICONS = { 'Physical Performance': IconClock, 'Cardiac Function': IconChart, 'Respiratory': IconLungs };
const TEST_CAT_KEY = { 'Physical Performance': 'testPlan.catPhysical', 'Cardiac Function': 'testPlan.catCardiac', 'Respiratory': 'testPlan.catRespiratory' };

export default function DoctorTestPlan() {
  const t = useT();
  const catLabel = (v) => TEST_CAT_KEY[v] ? t(TEST_CAT_KEY[v]) : (v || '—');
  const [tests, setTests] = useState([]);
  const [sortBy, setSortBy] = useState('newest');
  const [newName, setNewName] = useState('');
  const [newCat, setNewCat] = useState('Physical Performance');
  const [newThreshold, setNewThreshold] = useState('');
  const [saving, setSaving] = useState(false);
  const [err, setErr] = useState('');

  async function refresh() {
    const { data } = await supabase
      .from('functional_tests')
      .select('*')
      .order('created_at', { ascending: false });
    setTests(data || []);
  }

  useEffect(() => { refresh(); }, []);

  const sorted = [...tests].sort((a, b) => {
    switch (sortBy) {
      case 'newest': return new Date(b.created_at) - new Date(a.created_at);
      case 'oldest': return new Date(a.created_at) - new Date(b.created_at);
      case 'name': return (a.test_type || '').localeCompare(b.test_type || '');
      default: return 0;
    }
  });

  const handleSave = async () => {
    if (!newName.trim()) return;
    setSaving(true);
    setErr('');
    const { error } = await supabase.from('functional_tests').insert({
      test_type: newName,
      category: newCat,
      target_threshold: newThreshold || null,
    });
    setSaving(false);
    if (error) { setErr(humaneError(error)); return; }
    setNewName(''); setNewThreshold('');
    refresh();
  };

  return (
    <div>
      <PageHead title={t('doctor.testPlansTitle')} />

      <Card style={{ marginBottom: 18 }}>
        <h2 style={{ fontSize: 16, fontWeight: 800, marginBottom: 16 }}>{t('testPlan.createNew')}</h2>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(4, 1fr)', gap: 14, alignItems: 'flex-end' }} className="test-form">
          <Input label={t('testPlan.name')} placeholder={t('testPlan.namePh')} value={newName} onChange={e => setNewName(e.target.value)} />
          <Select
            label={t('testPlan.category')}
            options={[
              { value: 'Physical Performance', label: t('testPlan.catPhysical') },
              { value: 'Cardiac Function', label: t('testPlan.catCardiac') },
              { value: 'Respiratory', label: t('testPlan.catRespiratory') },
            ]}
            value={newCat} onChange={e => setNewCat(e.target.value)}
          />
          <Input label={t('testPlan.threshold')} placeholder={t('testPlan.thresholdPh')} value={newThreshold} onChange={e => setNewThreshold(e.target.value)} />
          <Button onClick={handleSave} disabled={saving} full>{saving ? t('common.saving') : t('testPlan.save')}</Button>
        </div>
        {err && <div style={{ background: 'var(--danger-light)', color: 'var(--danger)', borderRadius: 10, padding: '10px 14px', fontSize: 13, marginTop: 12 }}>{err}</div>}
      </Card>

      <Card pad={0}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '18px 22px', flexWrap: 'wrap', gap: 12 }}>
          <h2 style={{ fontSize: 16, fontWeight: 800 }}>{t('testPlan.library')}</h2>
          <Select value={sortBy} onChange={e => setSortBy(e.target.value)} style={{ width: 'auto' }} options={[
            { value: 'newest', label: t('exPlan.sortNewest') },
            { value: 'oldest', label: t('exPlan.sortOldest') },
            { value: 'name', label: t('exPlan.sortName') },
          ]} />
        </div>
        {sorted.length === 0 ? (
          <div style={{ padding: '0 22px 8px' }}>
            <EmptyState icon={<IconChart size={44} />} title={t('testPlan.noneTitle')} description={t('testPlan.noneDesc')} />
          </div>
        ) : (
          <div style={{ overflowX: 'auto' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', textAlign: 'left', minWidth: 560 }}>
              <thead>
                <tr>
                  {[t('testPlan.colName'), t('testPlan.colCategory'), t('testPlan.colThreshold')].map((h, i) => (
                    <th key={i} style={{ padding: '14px 22px', fontSize: 11.5, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: '0.04em', background: 'var(--surface-alt)' }}>{h}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {sorted.map(test => (
                  <tr key={test.id}>
                    <td style={{ padding: '16px 22px', borderTop: '1px solid var(--border)' }}>
                      <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
                        <IconChip icon={CAT_ICONS[test.category] || IconChart} size={40} r={11} />
                        <span style={{ fontWeight: 700 }}>{test.test_type}</span>
                      </div>
                    </td>
                    <td style={{ padding: '16px 22px', fontSize: 14, color: 'var(--text-secondary)', borderTop: '1px solid var(--border)' }}>{test.category ? catLabel(test.category) : '—'}</td>
                    <td style={{ padding: '16px 22px', borderTop: '1px solid var(--border)' }}><Badge tone="neutral">{test.target_threshold || '—'}</Badge></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <style>{`@media (max-width: 768px) { .test-form { grid-template-columns: 1fr !important; } }`}</style>
    </div>
  );
}
