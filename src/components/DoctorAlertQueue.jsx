import { useEffect, useState } from 'react';
import { Card, Badge, Button, EmptyState } from './UI';
import { IconCheck } from './Icons';
import { supabase } from '../lib/supabase';
import { localizeAlert } from '../lib/alerts';
import { useI18n } from '../i18n';

const SEVERITY_ORDER = ['emergency', 'critical', 'warning', 'info'];
const SEVERITY_TONE = {
  emergency: 'alert',
  critical: 'alert',
  warning: 'warn',
  info: 'neutral',
};

function sourceLabel(a, t) {
  if (!a.source_table) return null;
  if (a.source_table === 'vitals') return t('alertQueue.sourceVitals');
  if (a.source_table === 'exercise_sessions') return t('alertQueue.sourceExerciseSession');
  return a.source_table;
}

export default function DoctorAlertQueue({ doctorId }) {
  const { t, fmtNum, fmtDate } = useI18n();
  const [alerts, setAlerts] = useState([]);
  const [loading, setLoading] = useState(true);
  const [acking, setAcking] = useState(null);

  const load = async () => {
    const { data: rows } = await supabase
      .from('alerts')
      .select('id, severity, rule_code, trigger_data, source_table, source_row_id, message, alert_type, created_at, doctor_id, patient_id, acknowledged')
      .eq('acknowledged', false)
      // Defense-in-depth on top of RLS (and lets the index work): the engine
      // routes every alert to the assigned doctor at insert time.
      .eq('doctor_id', doctorId)
      // Exclude doctor broadcasts (outbound patient messages) so they don't
      // clutter the doctor's own actionable queue. Keep engine alerts
      // (alert_type NULL) and any other system alert types.
      .or('alert_type.is.null,alert_type.neq.broadcast')
      .order('created_at', { ascending: false })
      .limit(50);

    const arr = rows || [];
    if (arr.length === 0) {
      setAlerts([]); setLoading(false); return;
    }

    const patientIds = [...new Set(arr.map(a => a.patient_id))];
    const { data: pats } = await supabase
      .from('users').select('id, full_name').in('id', patientIds);
    const nameById = new Map((pats || []).map(u => [u.id, u.full_name]));

    setAlerts(arr.map(a => ({
      ...a,
      patient_name: nameById.get(a.patient_id) || `Patient #${a.patient_id}`,
    })));
    setLoading(false);
  };

  // Live queue: refetch on every new alert for this doctor (Supabase Realtime;
  // the alerts table must be in the supabase_realtime publication — see the
  // 2026-06-13 schema block), with a 60 s polling fallback so the queue still
  // refreshes if Realtime is unavailable.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => {
    if (!doctorId) return undefined;
    setLoading(true);
    load();
    const channel = supabase
      .channel(`alerts-doctor-${doctorId}`)
      .on(
        'postgres_changes',
        { event: 'INSERT', schema: 'public', table: 'alerts', filter: `doctor_id=eq.${doctorId}` },
        () => load(),
      )
      .subscribe();
    const poll = setInterval(load, 60_000);
    return () => {
      supabase.removeChannel(channel);
      clearInterval(poll);
    };
  }, [doctorId]);

  const counts = SEVERITY_ORDER.reduce((acc, s) => {
    acc[s] = alerts.filter(a => a.severity === s).length;
    return acc;
  }, {});

  const acknowledge = async (id) => {
    setAcking(id);
    const { error } = await supabase
      .from('alerts')
      .update({ acknowledged: true, acknowledged_at: new Date().toISOString() })
      .eq('id', id);
    setAcking(null);
    if (!error) {
      setAlerts(prev => prev.filter(a => a.id !== id));
    }
  };

  return (
    <Card style={{ marginBottom: 32 }}>
      <div style={{
        display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start',
        marginBottom: 16, flexWrap: 'wrap', gap: 12,
      }}>
        <div>
          <h2 style={{ fontSize: 18, fontWeight: 700, marginBottom: 4 }}>{t('alertQueue.title')}</h2>
          {alerts.length > 0 && (
            <div style={{ fontSize: 12, color: 'var(--text-secondary)', display: 'flex', gap: 10, flexWrap: 'wrap' }}>
              {SEVERITY_ORDER.map(s => counts[s] > 0 && (
                <span key={s}>
                  {t(`alertQueue.count_${s}`, { n: fmtNum(counts[s]) })}
                </span>
              ))}
            </div>
          )}
        </div>
        <Badge tone={alerts.length > 0 ? 'alert' : 'neutral'}>
          {t('alertQueue.countLabel', { n: fmtNum(alerts.length) })}
        </Badge>
      </div>

      {loading ? (
        <div style={{ padding: 20, textAlign: 'center', color: 'var(--text-muted)', fontSize: 13 }}>{t('common.loading')}</div>
      ) : alerts.length === 0 ? (
        <EmptyState icon={<IconCheck size={44} />} title={t('alertQueue.noTitle')} description={t('alertQueue.noDesc')} />
      ) : (
        <div style={{
          display: 'flex', flexDirection: 'column', gap: 10,
          maxHeight: 420, overflowY: 'auto',
        }}>
          {alerts.map(a => {
            const isEmergency = a.severity === 'emergency';
            const src = sourceLabel(a, t);
            return (
              <div key={a.id} style={{
                display: 'flex', alignItems: 'flex-start', gap: 12, padding: 14,
                borderRadius: 14, background: 'var(--surface-alt)',
                border: `1.5px solid ${isEmergency ? 'var(--danger)' : 'var(--border)'}`,
                boxShadow: isEmergency ? '0 0 0 3px color-mix(in srgb, var(--danger) 12%, transparent)' : 'none',
              }}>
                <Badge tone={SEVERITY_TONE[a.severity] || 'neutral'}>
                  {t(`alertRule.severity_${a.severity}`)}
                </Badge>
                <div style={{ flex: 1, minWidth: 0 }}>
                  <div style={{ fontWeight: 700, fontSize: 14 }}>{a.patient_name}</div>
                  <div style={{ fontSize: 13, color: 'var(--text-secondary)', marginTop: 2 }}>
                    {localizeAlert(a, t)}
                  </div>
                  <div style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 4 }}>
                    {src ? `${src} · ` : ''}{fmtDate(a.created_at, { dateStyle: 'short', timeStyle: 'short' })}
                  </div>
                </div>
                <Button
                  size="sm"
                  variant={isEmergency ? 'danger' : 'outline'}
                  onClick={() => acknowledge(a.id)}
                  disabled={acking === a.id}
                >
                  {acking === a.id ? t('alertQueue.acknowledging') : t('alertQueue.acknowledge')}
                </Button>
              </div>
            );
          })}
        </div>
      )}
    </Card>
  );
}
