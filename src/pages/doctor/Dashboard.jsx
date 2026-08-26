import { useEffect, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { useNavigate } from 'react-router-dom';
import { Card, Avatar, Badge, Button, EmptyState, Modal, Input, Select, PageHead } from '../../components/UI';
import { IconPlus, IconUser, IconBell, IconCalendar, IconVideo } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import VideoCall from '../../components/VideoCall';
import DoctorAlertQueue from '../../components/DoctorAlertQueue';
import { useI18n } from '../../i18n';

export default function DoctorDashboard() {
  const { profile } = useAuth();
  const { t, fmtNum, fmtDate } = useI18n();
  const navigate = useNavigate();
  const doctorId = profile?.doctors?.[0]?.user_id || profile?.id || null;

  const [todayAppointments, setTodayAppointments] = useState([]);
  const [patientCount, setPatientCount] = useState(0);

  const [showAdd, setShowAdd] = useState(false);
  const [addEmail, setAddEmail] = useState('');
  const [addMsg, setAddMsg] = useState('');
  const [addErr, setAddErr] = useState('');
  const [adding, setAdding] = useState(false);

  const [showBroadcast, setShowBroadcast] = useState(false);
  const [bMsg, setBMsg] = useState('');
  const [bSeverity, setBSeverity] = useState('info');
  const [bStatus, setBStatus] = useState('');
  const [broadcasting, setBroadcasting] = useState(false);

  const [call, setCall] = useState(null);

  const refresh = async () => {
    if (!doctorId) return;
    const start = new Date(); start.setHours(0, 0, 0, 0);
    const end = new Date(); end.setHours(23, 59, 59, 999);

    const { data: consults } = await supabase
      .from('consultations')
      .select('id, scheduled_at, consultation_type, status, patient_id')
      .eq('doctor_id', doctorId)
      .gte('scheduled_at', start.toISOString())
      .lte('scheduled_at', end.toISOString())
      .order('scheduled_at', { ascending: true });

    if (consults?.length) {
      const patientIds = consults.map(c => c.patient_id);
      const { data: patientUsers } = await supabase
        .from('users')
        .select('id, full_name')
        .in('id', patientIds);
      const byId = new Map((patientUsers || []).map(u => [u.id, u.full_name]));
      setTodayAppointments(consults.map(c => ({ ...c, patient_name: byId.get(c.patient_id) || t('consult.fallbackName') })));
    } else {
      setTodayAppointments([]);
    }

    const { count } = await supabase
      .from('patients')
      .select('user_id', { count: 'exact', head: true })
      .eq('assigned_doctor_id', doctorId);
    setPatientCount(count || 0);
  };

  useEffect(() => { refresh(); }, [doctorId]);

  const handleAddPatient = async () => {
    setAddErr(''); setAddMsg('');
    const email = addEmail.trim().toLowerCase();
    if (!email || !/\S+@\S+\.\S+/.test(email)) { setAddErr(t('dashboardDoctor.enterValidEmail')); return; }
    setAdding(true);
    try {
      // SECURITY DEFINER lookup+assign: under RLS a doctor can't read an
      // unassigned user's row by email (anti-enumeration), nor update a
      // patients row they aren't assigned to yet.
      const { data, error } = await supabase.rpc('assign_patient_by_email', { p_email: email });
      if (error) {
        // The RAW message, not the display one: these branches match on server
        // wording that humaneError() is designed to strip.
        const m = error?.message || String(error);
        if (m.includes('No user found')) { setAddErr(t('dashboardDoctor.noUserFound')); return; }
        if (m.includes('not registered as a patient')) { setAddErr(t('dashboardDoctor.notPatientAccount')); return; }
        throw error;
      }
      setAddMsg(t('dashboardDoctor.assignedToCare', { name: data?.[0]?.full_name || email }));
      setAddEmail('');
      refresh();
    } catch (err) {
      setAddErr(humaneError(err, t('dashboardDoctor.couldNotAssign')));
    } finally {
      setAdding(false);
    }
  };

  const handleBroadcast = async () => {
    setBStatus('');
    if (!bMsg.trim()) { setBStatus(t('dashboardDoctor.enterMessage')); return; }
    setBroadcasting(true);
    try {
      const { data: rows } = await supabase
        .from('patients').select('user_id').eq('assigned_doctor_id', doctorId);
      const ids = (rows || []).map(r => r.user_id);
      if (ids.length === 0) { setBStatus(t('dashboardDoctor.noBroadcastTargets')); setBroadcasting(false); return; }
      const payload = ids.map(pid => ({
        patient_id: pid, doctor_id: doctorId,
        severity: bSeverity, alert_type: 'broadcast',
        message: bMsg.trim(),
      }));
      const { error } = await supabase.from('alerts').insert(payload);
      if (error) throw error;
      setBStatus(t('dashboardDoctor.sentTo', { n: fmtNum(ids.length) }));
      setBMsg('');
    } catch (err) {
      setBStatus(humaneError(err, t('dashboardDoctor.broadcastFailed')));
    } finally {
      setBroadcasting(false);
    }
  };

  return (
    <div>
      <PageHead eyebrow={t('dashboardDoctor.welcomeBack')} title={profile?.full_name ? (/^(dr\.?|ডা\.?|ডাঃ)\s/i.test(profile.full_name) ? profile.full_name : t('dashboardDoctor.drPrefix', { name: profile.full_name })) : t('dashboardDoctor.fallback')}>
        <Badge tone="good"><span style={{ width: 6, height: 6, borderRadius: 99, background: 'var(--success)' }} /> {t('dashboardDoctor.systemLive')}</Badge>
        <Button size="sm" icon={IconPlus} onClick={() => { setShowAdd(true); setAddErr(''); setAddMsg(''); }}>{t('dashboardDoctor.addPatientBtn')}</Button>
      </PageHead>

      <DoctorAlertQueue doctorId={doctorId} />

      <div className="grid-main-aside">
        {/* Schedule */}
        <Card pad={0}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '20px 22px 14px' }}>
            <h2 style={{ fontSize: 18, fontWeight: 800 }}>{t('dashboardDoctor.upcomingSchedule')}</h2>
            <span style={{ fontSize: 13, color: 'var(--text-muted)', fontWeight: 600 }}>
              {t(todayAppointments.length === 1 ? 'dashboardDoctor.appts' : 'dashboardDoctor.appts_plural', { n: fmtNum(todayAppointments.length) })}
            </span>
          </div>
          {todayAppointments.length === 0 ? (
            <div style={{ padding: '0 22px 8px' }}>
              <EmptyState icon={<IconCalendar size={44} />} title={t('dashboardDoctor.nothingToday')} description={t('dashboardDoctor.nothingTodayDesc')} />
            </div>
          ) : (
            todayAppointments.map((apt) => {
              const consultLabel = apt.consultation_type === 'video' ? t('doctor.typeVideo') : t('doctor.typeInPerson');
              const statusLabel = apt.status === 'confirmed'
                ? t('dashboardDoctor.statusConfirmed')
                : apt.status === 'completed'
                ? t('dashboardDoctor.statusCompleted')
                : t('dashboardDoctor.statusScheduled');
              return (
                <div key={apt.id} style={{
                  display: 'flex', alignItems: 'center', gap: 15, padding: '14px 22px',
                  borderTop: '1px solid var(--border)',
                }}>
                  <span style={{ minWidth: 56, fontWeight: 800, color: 'var(--accent-ink)', fontSize: 14.5 }}>
                    {fmtDate(apt.scheduled_at, { hour: '2-digit', minute: '2-digit' })}
                  </span>
                  <Avatar name={apt.patient_name} size={42} />
                  <div style={{ flex: 1, minWidth: 0 }}>
                    <h4 style={{ fontSize: 15, fontWeight: 700, marginBottom: 2 }}>{apt.patient_name}</h4>
                    <p style={{ fontSize: 12.5, color: 'var(--text-muted)' }}>{consultLabel}</p>
                  </div>
                  <Badge tone={apt.status === 'confirmed' ? 'good' : apt.status === 'completed' ? 'neutral' : 'accent'}>
                    {statusLabel}
                  </Badge>
                  {apt.consultation_type === 'video' && (
                    <Button size="sm" variant="soft" icon={IconVideo} onClick={() => setCall({ channel: `consult-${apt.id}`, uid: doctorId, name: apt.patient_name })}>
                      {t('dashboardDoctor.join')}
                    </Button>
                  )}
                </div>
              );
            })
          )}
        </Card>

        {/* Right sidebar */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
          <Card hover style={{ textAlign: 'center' }} onClick={() => navigate('/doctor/patients')}>
            <h3 style={{ fontSize: 15.5, fontWeight: 800, marginBottom: 14 }}>{t('dashboardDoctor.assignedPatients')}</h3>
            <div style={{ fontSize: 52, fontWeight: 800, color: 'var(--accent)', lineHeight: 1 }}>{fmtNum(patientCount)}</div>
            <p style={{ fontSize: 13, color: 'var(--text-muted)', marginTop: 10 }}>
              {patientCount === 0 ? t('dashboardDoctor.noPatientsAssigned') : t('dashboardDoctor.activeInCare')}
            </p>
          </Card>

          <Card>
            <h4 style={{ fontSize: 14.5, fontWeight: 800, marginBottom: 14 }}>{t('dashboardDoctor.quickActions')}</h4>
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10 }}>
              <Button variant="outline" size="sm" icon={IconUser} full onClick={() => { setShowAdd(true); setAddErr(''); setAddMsg(''); }}>{t('dashboardDoctor.addPatientBtn')}</Button>
              <Button variant="outline" size="sm" icon={IconBell} full onClick={() => { setShowBroadcast(true); setBStatus(''); }}>{t('dashboardDoctor.broadcastBtn')}</Button>
            </div>
          </Card>
        </div>
      </div>

      <Modal open={showAdd} onClose={() => setShowAdd(false)} title={t('dashboardDoctor.addPatientTitle')}>
        <p style={{ fontSize: 13, color: 'var(--text-secondary)', marginBottom: 12 }}>
          {t('dashboardDoctor.addPatientBody')}
        </p>
        <Input label={t('dashboardDoctor.patientEmail')} type="email" value={addEmail} onChange={e => setAddEmail(e.target.value)} placeholder={t('dashboardDoctor.patientEmailPh')} />
        {addErr && <div style={{ background: 'var(--danger-light)', borderRadius: 10, padding: '10px 14px', marginTop: 10, fontSize: 13, color: 'var(--danger)' }}>{addErr}</div>}
        {addMsg && <div style={{ background: 'var(--teal-light)', borderRadius: 10, padding: '10px 14px', marginTop: 10, fontSize: 13, color: 'var(--accent-ink)' }}>{addMsg}</div>}
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 20 }}>
          <Button variant="ghost" onClick={() => setShowAdd(false)} disabled={adding}>{t('common.cancel')}</Button>
          <Button onClick={handleAddPatient} disabled={adding}>{adding ? t('dashboardDoctor.assigning') : t('dashboardDoctor.assignPatient')}</Button>
        </div>
      </Modal>

      <Modal open={showBroadcast} onClose={() => setShowBroadcast(false)} title={t('dashboardDoctor.broadcastTitle')}>
        <p style={{ fontSize: 13, color: 'var(--text-secondary)', marginBottom: 12 }}>
          {t('dashboardDoctor.broadcastBody', { n: fmtNum(patientCount) })}
        </p>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <Select
            label={t('dashboardDoctor.severity')}
            value={bSeverity}
            onChange={e => setBSeverity(e.target.value)}
            options={[
              { value: 'info', label: t('dashboardDoctor.severityInfo') },
              { value: 'warning', label: t('dashboardDoctor.severityWarning') },
              { value: 'critical', label: t('dashboardDoctor.severityCritical') },
            ]}
          />
          <div style={{ display: 'flex', flexDirection: 'column', gap: 7 }}>
            <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>{t('dashboardDoctor.message')}</label>
            <textarea
              value={bMsg}
              onChange={e => setBMsg(e.target.value)}
              rows={4}
              placeholder={t('dashboardDoctor.msgPh')}
              style={{
                width: '100%', padding: '12px 14px',
                border: '1.5px solid var(--border)', borderRadius: 'var(--radius-md)',
                fontSize: 14, fontFamily: 'var(--font-sans)', resize: 'vertical', outline: 'none',
                background: 'var(--surface-alt)', color: 'var(--text)',
              }}
            />
          </div>
        </div>
        {bStatus && <div style={{ fontSize: 13, color: 'var(--text-secondary)', marginTop: 10 }}>{bStatus}</div>}
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 20 }}>
          <Button variant="ghost" onClick={() => setShowBroadcast(false)} disabled={broadcasting}>{t('common.cancel')}</Button>
          <Button onClick={handleBroadcast} disabled={broadcasting}>{broadcasting ? t('dashboardDoctor.sending') : t('dashboardDoctor.sendBroadcast')}</Button>
        </div>
      </Modal>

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
