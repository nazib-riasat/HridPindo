import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { Card, Badge, Button, EmptyState, PageHead, IconChip, Ring } from '../../components/UI';
import {
  IconPlus, IconPulse, IconDroplet, IconLungs, IconScale, IconShield,
  IconStethoscope, IconCalendar, IconVideo, IconDoc, IconChevron, IconCheck, HeartLogo,
} from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import VideoCall from '../../components/VideoCall';
import PatientNotifications from '../../components/PatientNotifications';
import { localizeAlert } from '../../lib/alerts';
import { consultGraceCutoffISO } from '../../lib/consultations';
import { useI18n } from '../../i18n';

export default function PatientDashboard() {
  const { profile } = useAuth();
  const { t, fmtNum, fmtDate, lang } = useI18n();
  const patient = profile?.patients?.[0];
  const patientId = patient?.user_id || profile?.id || null;

  const VITAL_CARDS = [
    { key: 'heart_rate', labelKey: 'vitals.heartRate', unitKey: 'vitals.unitBpm', icon: IconPulse, tone: 'accent' },
    { key: 'blood_pressure', labelKey: 'vitals.bloodPressure', unitKey: 'vitals.unitMmHg', icon: IconDroplet, tone: 'good' },
    { key: 'o2_saturation', labelKey: 'vitals.spo2', unitKey: 'vitals.unitPercent', icon: IconLungs, tone: 'accent' },
    { key: 'weight', labelKey: 'vitals.weight', unitKey: 'vitals.unitKg', icon: IconScale, tone: 'warn' },
  ];

  const [latestVital, setLatestVital] = useState(null);
  const [checklist, setChecklist] = useState([]);
  const [checklistId, setChecklistId] = useState(null);
  const [nextConsultation, setNextConsultation] = useState(null);
  const [doctorName, setDoctorName] = useState(null);
  const [call, setCall] = useState(null);
  const [criticalAlerts, setCriticalAlerts] = useState([]);

  useEffect(() => {
    if (!patientId) return;

    // Active emergency/critical alerts the engine raised on this patient's own
    // readings (alert_type NULL = engine, not a doctor broadcast). Read-only:
    // the patient can't acknowledge these (RLS), so the notice persists until
    // the doctor clears it. See MIGRATION 2026-06-16 (C).
    supabase
      .from('alerts')
      .select('id, severity, rule_code, trigger_data, message, alert_type, created_at')
      .eq('patient_id', patientId)
      .eq('acknowledged', false)
      .is('alert_type', null)
      .in('severity', ['emergency', 'critical'])
      .order('created_at', { ascending: false })
      .limit(5)
      .then(({ data }) => setCriticalAlerts(data || []));

    supabase
      .from('vitals')
      .select('*')
      .eq('patient_id', patientId)
      .order('recorded_at', { ascending: false })
      .limit(1)
      .maybeSingle()
      .then(({ data }) => setLatestVital(data));

    const today = new Date().toISOString().slice(0, 10);
    supabase
      .from('daily_checklists')
      .select('id, items')
      .eq('patient_id', patientId)
      .eq('checklist_date', today)
      .maybeSingle()
      .then(({ data }) => {
        if (data) {
          setChecklist(Array.isArray(data.items) ? data.items : []);
          setChecklistId(data.id);
        }
      });

    supabase
      .from('consultations')
      .select('id, scheduled_at, consultation_type, status, doctor_id')
      .eq('patient_id', patientId)
      // 15-min grace so a late join still shows (mirrors Android).
      .gte('scheduled_at', consultGraceCutoffISO())
      .order('scheduled_at')
      .limit(1)
      .maybeSingle()
      .then(async ({ data }) => {
        setNextConsultation(data);
        if (data?.doctor_id) {
          const { data: doctorUser } = await supabase
            .from('users')
            .select('full_name')
            .eq('id', data.doctor_id)
            .maybeSingle();
          setDoctorName(doctorUser?.full_name || null);
        }
      });
  }, [patientId]);

  const toggleTask = async (idx) => {
    const next = checklist.map((t, i) => i === idx ? { ...t, done: !t.done } : t);
    setChecklist(next);
    if (checklistId) {
      await supabase.from('daily_checklists').update({ items: next, updated_at: new Date().toISOString() }).eq('id', checklistId);
    }
  };

  const completedCount = checklist.filter(t => t.done).length;
  const progress = checklist.length ? Math.round((completedCount / checklist.length) * 100) : 0;

  const vitalValues = useMemo(() => {
    const bp = latestVital && (latestVital.systolic_bp || latestVital.diastolic_bp)
      ? `${latestVital.systolic_bp ?? '--'}/${latestVital.diastolic_bp ?? '--'}`
      : null;
    return {
      heart_rate: latestVital?.heart_rate ?? null,
      blood_pressure: bp,
      o2_saturation: latestVital?.o2_saturation ?? null,
      weight: latestVital?.weight ?? null,
    };
  }, [latestVital]);

  const greetingName = profile?.full_name || '';
  const riskKey = patient?.current_risk
    ? ({ low: 'dashboardPatient.riskLow', moderate: 'dashboardPatient.riskModerate', high: 'dashboardPatient.riskHigh' }[patient.current_risk] || 'dashboardPatient.riskUnknown')
    : 'dashboardPatient.riskUnknown';
  // An active critical alert overrides the static enrollment tier on the card.
  const hasCritical = criticalAlerts.length > 0;
  const riskLabel = hasCritical ? t('dashboardPatient.riskCritical') : t(riskKey);
  const baseTone = patient?.current_risk === 'high' ? 'alert' : patient?.current_risk === 'moderate' ? 'warn' : 'good';
  const riskTone = hasCritical ? 'alert' : baseTone;
  const riskTextColor = riskTone === 'alert' ? 'var(--danger)' : riskTone === 'warn' ? 'var(--warning)' : 'var(--success)';

  const nextConsultLabel = nextConsultation
    ? fmtDate(nextConsultation.scheduled_at, { dateStyle: 'medium', timeStyle: 'short' })
    : null;

  const consultTypeLabel = nextConsultation
    ? (nextConsultation.consultation_type === 'video'
      ? t('dashboardPatient.consultTypeVideo')
      : t('dashboardPatient.consultTypeInPerson'))
    : '';

  const taskTypeLabel = (type) => {
    if (type === 'medication') return t('dashboardPatient.typeMedication');
    if (type === 'exercise') return t('dashboardPatient.typeExercise');
    return t('dashboardPatient.typeOther');
  };

  const today = useMemo(() => fmtDate(new Date().toISOString(), { weekday: 'long', day: 'numeric', month: 'long' }), [lang]);

  return (
    <div>
      <PageHead eyebrow={today} title={greetingName ? `${t('dashboardPatient.welcomeBack')} ${greetingName}` : t('dashboardPatient.welcomeBack')}>
        <Link to="/patient/vitals" style={{ textDecoration: 'none' }}>
          <Button icon={IconPlus} size="sm">{t('dashboardPatient.logVitals')}</Button>
        </Link>
      </PageHead>

      {/* Critical-reading notice — a recent reading triggered an emergency alert. */}
      {hasCritical && (
        <div style={{
          border: '1.5px solid var(--danger)',
          background: 'color-mix(in srgb, var(--danger) 10%, transparent)',
          borderRadius: 16, padding: 16, marginBottom: 18,
        }}>
          <div style={{ fontSize: 15.5, fontWeight: 800, color: 'var(--danger)', marginBottom: 6 }}>
            ⚠ {t('dashboardPatient.criticalTitle')}
          </div>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 4, marginBottom: 8 }}>
            {criticalAlerts.map(a => (
              <div key={a.id} style={{ fontSize: 13.5, color: 'var(--text)' }}>{localizeAlert(a, t)}</div>
            ))}
          </div>
          <div style={{ fontSize: 13.5, color: 'var(--text-secondary)', fontWeight: 600 }}>
            {t('dashboardPatient.criticalBody')}
          </div>
        </div>
      )}

      {/* Hero: progress ring + risk */}
      <div className="grid-main-aside" style={{ marginBottom: 18 }}>
        <Card style={{ display: 'flex', alignItems: 'center', gap: 26, flexWrap: 'wrap', background: 'linear-gradient(135deg, var(--teal-light), var(--surface) 72%)' }}>
          <div style={{ position: 'relative', flexShrink: 0 }}>
            <Ring pct={progress} />
            <div style={{ position: 'absolute', inset: 0, display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center' }}>
              <span style={{ fontSize: 30, fontWeight: 800, color: 'var(--text)' }}>{fmtNum(progress)}%</span>
              <span style={{ fontSize: 12.5, color: 'var(--text-secondary)', fontWeight: 600 }}>{t('dashboardPatient.today')}</span>
            </div>
          </div>
          <div style={{ minWidth: 180, flex: 1 }}>
            <div style={{ display: 'inline-flex', alignItems: 'center', gap: 7, color: 'var(--accent-ink)', background: 'var(--surface)', padding: '6px 12px', borderRadius: 99, fontSize: 13, fontWeight: 700, marginBottom: 12 }}>
              <HeartLogo size={17} color="var(--teal)" /> {t('dashboardPatient.onTrack')}
            </div>
            <h2 style={{ fontSize: 22, fontWeight: 800, marginBottom: 6, letterSpacing: '-0.01em', color: 'var(--text)' }}>
              {t('dashboardPatient.stepsDone', { done: fmtNum(completedCount), total: fmtNum(checklist.length) })}
            </h2>
            <p style={{ fontSize: 15, color: 'var(--text-secondary)', lineHeight: 1.55, maxWidth: 340 }}>
              {checklist.length === 0 ? t('dashboardPatient.noTasksDesc') : t('dashboardPatient.heroEncourage')}
            </p>
          </div>
        </Card>

        <Card style={{ display: 'flex', flexDirection: 'column', justifyContent: 'center', gap: 14 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 13 }}>
            <IconChip icon={IconShield} tone={riskTone} size={52} r={16} iconSize={28} />
            <div>
              <div style={{ fontSize: 13.5, color: 'var(--text-secondary)', fontWeight: 600 }}>{t('dashboardPatient.riskProfile')}</div>
              <div style={{ fontSize: 22, fontWeight: 800, color: riskTextColor }}>{riskLabel}</div>
            </div>
          </div>
          <p style={{ fontSize: 13.5, color: 'var(--text-secondary)', lineHeight: 1.55 }}>
            {patient?.current_risk ? t('dashboardPatient.riskSet') : t('dashboardPatient.riskUnset')}
          </p>
          <Link to="/patient/records" style={{ display: 'flex', alignItems: 'center', gap: 8, color: 'var(--accent-ink)', fontWeight: 700, fontSize: 14 }}>
            {t('dashboardPatient.goToRecords')} <IconChevron size={17} />
          </Link>
        </Card>
      </div>

      {/* Vitals */}
      <div className="grid-vitals" style={{ marginBottom: 18 }}>
        {VITAL_CARDS.map(v => {
          const value = vitalValues[v.key];
          return (
            <Card key={v.labelKey} hover pad={18}>
              <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', marginBottom: 12 }}>
                <IconChip icon={v.icon} tone={v.tone} size={40} />
                <Badge tone={value != null ? 'good' : 'neutral'}>{value != null ? t('dashboardPatient.logged') : t('dashboardPatient.noData')}</Badge>
              </div>
              <div style={{ fontSize: 13, color: 'var(--text-secondary)', fontWeight: 600, marginBottom: 4 }}>{t(v.labelKey)}</div>
              <div style={{ display: 'flex', alignItems: 'baseline', gap: 5 }}>
                <span style={{ fontSize: 27, fontWeight: 800, letterSpacing: '-0.02em', color: value != null ? 'var(--text)' : 'var(--text-muted)' }}>
                  {value != null ? fmtNum(value) : '—'}
                </span>
                {value != null && <span style={{ fontSize: 13, color: 'var(--text-muted)', fontWeight: 600 }}>{t(v.unitKey)}</span>}
              </div>
            </Card>
          );
        })}
      </div>

      {/* Plan + aside */}
      <div className="grid-main-aside">
        {/* Daily Rehab Tasks */}
        <Card>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 18 }}>
            <h2 style={{ fontSize: 18, fontWeight: 800, color: 'var(--text)' }}>{t('dashboardPatient.todaysChecklist')}</h2>
            {checklist.length > 0 && (
              <span style={{ fontSize: 13.5, color: 'var(--accent-ink)', fontWeight: 700 }}>{t('dashboardPatient.percentDone', { pct: fmtNum(progress) })}</span>
            )}
          </div>
          {checklist.length === 0 ? (
            <EmptyState icon={<IconCheck size={44} />} title={t('dashboardPatient.noTasksTitle')} description={t('dashboardPatient.noTasksDesc')} />
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 11 }}>
              {checklist.map((task, idx) => (
                <div
                  key={idx}
                  onClick={() => toggleTask(idx)}
                  style={{
                    display: 'flex', alignItems: 'center', gap: 14, padding: '15px 16px',
                    borderRadius: 15, background: task.done ? 'var(--success-light)' : 'var(--surface-alt)',
                    border: `1px solid ${task.done ? 'transparent' : 'var(--border)'}`,
                    cursor: 'pointer', transition: 'all 0.2s',
                  }}
                >
                  <div style={{
                    width: 28, height: 28, borderRadius: 9, flexShrink: 0,
                    border: `2px solid ${task.done ? 'var(--success)' : 'var(--border)'}`,
                    background: task.done ? 'var(--success)' : 'var(--surface)',
                    display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff',
                    transition: 'all 0.2s',
                  }}>
                    {task.done && <IconCheck size={17} sw={2.6} />}
                  </div>
                  <div style={{ flex: 1, minWidth: 0 }}>
                    <span style={{ fontWeight: 700, fontSize: 15, color: task.done ? 'var(--text-secondary)' : 'var(--text)', textDecoration: task.done ? 'line-through' : 'none' }}>{task.name}</span>
                  </div>
                  {task.type && (
                    <Badge tone={task.type === 'medication' ? 'accent' : task.type === 'exercise' ? 'good' : 'neutral'}>
                      {taskTypeLabel(task.type)}
                    </Badge>
                  )}
                </div>
              ))}
            </div>
          )}
        </Card>

        {/* Right aside */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
          {/* Doctor messages (broadcasts) */}
          {patientId && <PatientNotifications patientId={patientId} />}

          {/* Next Consultation */}
          <Card>
            <h3 style={{ fontSize: 15.5, fontWeight: 800, marginBottom: 15, color: 'var(--text)' }}>{t('dashboardPatient.nextConsultation')}</h3>
            {nextConsultation ? (
              <>
                <div style={{ display: 'flex', alignItems: 'center', gap: 13, marginBottom: 14 }}>
                  <IconChip icon={IconStethoscope} size={48} r={14} iconSize={25} />
                  <div>
                    <div style={{ fontWeight: 700, fontSize: 15, color: 'var(--text)' }}>{doctorName || t('dashboardPatient.assignedCardiologist')}</div>
                    <div style={{ fontSize: 13, color: 'var(--text-muted)' }}>{t('dashboardPatient.cardiologist')}</div>
                  </div>
                </div>
                <div style={{ display: 'flex', alignItems: 'center', gap: 10, padding: '12px 14px', borderRadius: 13, background: 'var(--surface-alt)', fontSize: 14, fontWeight: 600, color: 'var(--text-secondary)', marginBottom: nextConsultation.consultation_type === 'video' ? 12 : 0 }}>
                  <IconCalendar size={19} style={{ color: 'var(--teal)' }} /> {nextConsultLabel} · {consultTypeLabel}
                </div>
                {nextConsultation.consultation_type === 'video' && (
                  <Button
                    icon={IconVideo}
                    full
                    onClick={() => setCall({ channel: `consult-${nextConsultation.id}`, uid: patientId, name: doctorName || t('dashboardPatient.cardiologist') })}
                  >
                    {t('dashboardPatient.joinVideoCall')}
                  </Button>
                )}
              </>
            ) : (
              <p style={{ fontSize: 13.5, color: 'var(--text-muted)' }}>{t('dashboardPatient.noUpcoming')}</p>
            )}
          </Card>

          {/* Upload Documents */}
          <Card>
            <h3 style={{ fontSize: 15.5, fontWeight: 800, marginBottom: 13, color: 'var(--text)' }}>{t('dashboardPatient.uploadDocs')}</h3>
            <Link to="/patient/records" style={{ textDecoration: 'none' }}>
              <div style={{
                border: '2px dashed var(--border)', borderRadius: 15, padding: '22px 16px',
                textAlign: 'center', cursor: 'pointer', transition: 'border-color 0.2s',
              }}>
                <IconChip icon={IconDoc} size={46} r={14} iconSize={24} style={{ margin: '0 auto 11px' }} />
                <p style={{ fontSize: 14, fontWeight: 700, color: 'var(--text)', marginTop: 11 }}>{t('dashboardPatient.goToRecords')}</p>
              </div>
            </Link>
          </Card>
        </div>
      </div>

      <VideoCall
        open={!!call}
        channel={call?.channel}
        uid={call?.uid}
        displayName={call?.name}
        onEnd={() => setCall(null)}
      />
    </div>
  );
}
