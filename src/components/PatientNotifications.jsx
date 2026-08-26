import { useEffect, useState } from 'react';
import { Card, Badge, Button, EmptyState } from './UI';
import { IconBell, IconCheck } from './Icons';
import { supabase } from '../lib/supabase';
import { useI18n } from '../i18n';

const SEVERITY_TONE = {
  emergency: 'alert',
  critical: 'alert',
  warning: 'warn',
  info: 'neutral',
};

/**
 * Patient inbox for doctor broadcasts (alert_type='broadcast'). The doctor's
 * "Broadcast" button writes one alerts row per assigned patient; this is the
 * receive side. RLS (alerts_patient_broadcast_select, 2026-06-16) scopes a
 * patient to their own broadcast rows only — never raw clinical alerts. New
 * broadcasts arrive live via Supabase Realtime (alerts is in the
 * supabase_realtime publication), with a 60 s polling fallback.
 */
export default function PatientNotifications({ patientId }) {
  const { t, fmtDate, fmtNum } = useI18n();
  const [items, setItems] = useState([]);
  const [loading, setLoading] = useState(true);
  const [acking, setAcking] = useState(null);

  const load = async () => {
    const { data } = await supabase
      .from('alerts')
      .select('id, severity, message, alert_type, acknowledged, created_at')
      .eq('patient_id', patientId)
      .eq('alert_type', 'broadcast')
      .order('created_at', { ascending: false })
      .limit(30);
    setItems(data || []);
    setLoading(false);
  };

  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => {
    if (!patientId) return undefined;
    setLoading(true);
    load();
    const channel = supabase
      .channel(`broadcasts-patient-${patientId}`)
      .on(
        'postgres_changes',
        { event: 'INSERT', schema: 'public', table: 'alerts', filter: `patient_id=eq.${patientId}` },
        () => load(),
      )
      .subscribe();
    const poll = setInterval(load, 60_000);
    return () => {
      supabase.removeChannel(channel);
      clearInterval(poll);
    };
  }, [patientId]);

  const markRead = async (id) => {
    setAcking(id);
    const { error } = await supabase
      .from('alerts')
      .update({ acknowledged: true, acknowledged_at: new Date().toISOString() })
      .eq('id', id);
    setAcking(null);
    if (!error) {
      setItems(prev => prev.map(a => (a.id === id ? { ...a, acknowledged: true } : a)));
    }
  };

  const unread = items.filter(a => !a.acknowledged).length;

  return (
    <Card>
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 14 }}>
        <h3 style={{ fontSize: 15.5, fontWeight: 800, color: 'var(--text)', display: 'flex', alignItems: 'center', gap: 8 }}>
          <IconBell size={18} style={{ color: 'var(--teal)' }} /> {t('notifications.title')}
        </h3>
        {unread > 0 && <Badge tone="accent">{t('notifications.unread', { n: fmtNum(unread) })}</Badge>}
      </div>

      {loading ? (
        <div style={{ padding: 14, textAlign: 'center', color: 'var(--text-muted)', fontSize: 13 }}>{t('common.loading')}</div>
      ) : items.length === 0 ? (
        <EmptyState icon={<IconBell size={40} />} title={t('notifications.noneTitle')} description={t('notifications.noneDesc')} />
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 10, maxHeight: 340, overflowY: 'auto' }}>
          {items.map(a => (
            <div
              key={a.id}
              style={{
                display: 'flex', flexDirection: 'column', gap: 6, padding: '12px 14px',
                borderRadius: 13,
                background: a.acknowledged ? 'var(--surface-alt)' : 'var(--teal-light)',
                border: `1px solid ${a.acknowledged ? 'var(--border)' : 'transparent'}`,
              }}
            >
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
                <Badge tone={SEVERITY_TONE[a.severity] || 'neutral'}>{t('notifications.fromDoctor')}</Badge>
                <span style={{ fontSize: 11, color: 'var(--text-muted)' }}>
                  {fmtDate(a.created_at, { dateStyle: 'short', timeStyle: 'short' })}
                </span>
              </div>
              <div style={{ fontSize: 14, color: 'var(--text)', lineHeight: 1.5 }}>{a.message}</div>
              {!a.acknowledged && (
                <div>
                  <Button size="sm" variant="outline" icon={IconCheck} onClick={() => markRead(a.id)} disabled={acking === a.id}>
                    {acking === a.id ? t('notifications.marking') : t('notifications.markRead')}
                  </Button>
                </div>
              )}
            </div>
          ))}
        </div>
      )}
    </Card>
  );
}
