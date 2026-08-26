import { useEffect, useMemo, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Card, Button, Badge, Modal, Input, Select, EmptyState, PageHead, SegTabs } from '../../components/UI';
import { IconPlus, IconDoc, IconCalendar } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import DoctorPatientActions from '../../components/DoctorPatientActions';
import VideoCall from '../../components/VideoCall';
import { useT } from '../../i18n';

const WEEKDAY_KEYS = ['consult.wdSun', 'consult.wdMon', 'consult.wdTue', 'consult.wdWed', 'consult.wdThu', 'consult.wdFri', 'consult.wdSat'];
const CONSULT_TYPE_KEY = { video: 'consult.typeVideoCall', in_person: 'consult.typeInPerson', chat: 'consult.typeChat' };
const CONSULT_STATUS_KEY = {
  scheduled: 'dashboardDoctor.statusScheduled', confirmed: 'dashboardDoctor.statusConfirmed',
  completed: 'dashboardDoctor.statusCompleted', cancelled: 'doctor.statusCancelled',
};

export default function DoctorConsultations() {
  const { profile } = useAuth();
  const t = useT();
  const doctorId = profile?.doctors?.[0]?.user_id || profile?.id || null;
  const typeLabel = (v) => CONSULT_TYPE_KEY[v] ? t(CONSULT_TYPE_KEY[v]) : (v || '').replace('_', ' ');
  const statusLabel = (v) => CONSULT_STATUS_KEY[v] ? t(CONSULT_STATUS_KEY[v]) : v;

  const [view, setView] = useState('list');
  const [consultations, setConsultations] = useState([]);
  const [patients, setPatients] = useState([]);
  const [showAdd, setShowAdd] = useState(false);
  const [form, setForm] = useState({ patient_id: '', date: '', time: '', type: 'video' });
  const [saving, setSaving] = useState(false);
  const [currentMonth, setCurrentMonth] = useState(() => {
    const d = new Date(); d.setDate(1); return d;
  });
  const [selectedDay, setSelectedDay] = useState(null);
  const [confirmDelete, setConfirmDelete] = useState(null); // consultation id pending delete
  const [createErr, setCreateErr] = useState('');
  const [actionsOpen, setActionsOpen] = useState(false);
  const [actionsTab, setActionsTab] = useState('overview');
  const [actionsPatient, setActionsPatient] = useState(null);
  const [call, setCall] = useState(null);

  const openManage = (patientId, patientName, tab = 'overview') => {
    setActionsPatient({ id: patientId, name: patientName });
    setActionsTab(tab);
    setActionsOpen(true);
  };

  async function refresh() {
    if (!doctorId) return;
    const { data: consults } = await supabase
      .from('consultations')
      .select('*')
      .eq('doctor_id', doctorId)
      .order('scheduled_at', { ascending: true });

    const patientIds = [...new Set((consults || []).map(c => c.patient_id))];
    let nameMap = new Map();
    if (patientIds.length) {
      const { data: users } = await supabase.from('users').select('id, full_name').in('id', patientIds);
      nameMap = new Map((users || []).map(u => [u.id, u.full_name]));
    }

    setConsultations((consults || []).map(c => ({ ...c, patient_name: nameMap.get(c.patient_id) || t('consult.fallbackName') })));
  }

  useEffect(() => { refresh(); }, [doctorId]);

  useEffect(() => {
    if (!doctorId) return;
    (async () => {
      const { data } = await supabase
        .from('patients')
        .select('user_id, users!patients_user_id_fkey(full_name)')
        .eq('assigned_doctor_id', doctorId);
      setPatients((data || []).map(p => ({ id: p.user_id, name: p.users?.full_name || `Patient #${p.user_id}` })));
    })();
  }, [doctorId]);

  const doDelete = async () => {
    const id = confirmDelete;
    setConfirmDelete(null);
    if (id == null) return;
    await supabase.from('consultations').delete().eq('id', id);
    refresh();
  };

  const createConsultation = async () => {
    if (!form.patient_id || !form.date || !form.time) return;
    setSaving(true);
    setCreateErr('');
    const scheduledAt = new Date(`${form.date}T${form.time}`).toISOString();
    const { error } = await supabase.from('consultations').insert({
      doctor_id: doctorId,
      patient_id: parseInt(form.patient_id, 10),
      scheduled_at: scheduledAt,
      consultation_type: form.type,
      status: 'scheduled',
    });
    setSaving(false);
    if (error) { setCreateErr(humaneError(error)); return; }
    setShowAdd(false);
    setForm({ patient_id: '', date: '', time: '', type: 'video' });
    refresh();
  };

  const year = currentMonth.getFullYear();
  const month = currentMonth.getMonth();
  const monthName = currentMonth.toLocaleDateString('default', { month: 'long', year: 'numeric' });
  const firstDay = new Date(year, month, 1).getDay();
  const daysInMonth = new Date(year, month + 1, 0).getDate();

  const changeMonth = (offset) => {
    const d = new Date(currentMonth);
    d.setMonth(d.getMonth() + offset);
    setCurrentMonth(d);
    setSelectedDay(null);
  };

  const eventsByDay = useMemo(() => {
    const map = new Map();
    for (const c of consultations) {
      const d = new Date(c.scheduled_at);
      if (d.getFullYear() !== year || d.getMonth() !== month) continue;
      const day = d.getDate();
      if (!map.has(day)) map.set(day, []);
      map.get(day).push(c);
    }
    return map;
  }, [consultations, year, month]);

  const navBtn = { width: 34, height: 34, borderRadius: 10, border: '1px solid var(--border)', background: 'var(--surface-alt)', color: 'var(--text-secondary)', cursor: 'pointer', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: 16 };

  return (
    <div>
      <PageHead title={t('doctor.consultationsTitle')}>
        <Button size="sm" icon={IconPlus} onClick={() => setShowAdd(true)}>{t('consult.add')}</Button>
      </PageHead>

      <div style={{ marginBottom: 18 }}>
        <SegTabs
          active={view}
          onChange={(v) => { setView(v); setSelectedDay(null); }}
          tabs={[{ id: 'list', label: t('consult.viewList'), icon: IconDoc }, { id: 'calendar', label: t('consult.viewCalendar'), icon: IconCalendar }]}
        />
      </div>

      {/* List View */}
      {view === 'list' && (
        <Card pad={0}>
          {consultations.length === 0 ? (
            <div style={{ padding: '8px 22px' }}>
              <EmptyState icon={<IconCalendar size={44} />} title={t('consult.noneTitle')} description={t('consult.noneDesc')} />
            </div>
          ) : (
            <div style={{ overflowX: 'auto' }}>
              <table style={{ width: '100%', borderCollapse: 'collapse', minWidth: 620 }}>
                <thead>
                  <tr>
                    {[t('consult.colPatient'), t('consult.colDateTime'), t('consult.colType'), t('consult.colStatus'), t('consult.colActions')].map(h => (
                      <th key={h} style={{ padding: '16px 22px', fontSize: 11.5, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: '0.04em', textAlign: 'left', background: 'var(--surface-alt)' }}>{h}</th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {consultations.map(c => (
                    <tr key={c.id}>
                      <td style={{ padding: '15px 22px', fontWeight: 700, fontSize: 14, borderTop: '1px solid var(--border)' }}>{c.patient_name}</td>
                      <td style={{ padding: '15px 22px', fontSize: 14, color: 'var(--text-secondary)', fontWeight: 600, borderTop: '1px solid var(--border)' }}>{new Date(c.scheduled_at).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })}</td>
                      <td style={{ padding: '15px 22px', borderTop: '1px solid var(--border)' }}><Badge tone="neutral">{typeLabel(c.consultation_type)}</Badge></td>
                      <td style={{ padding: '15px 22px', borderTop: '1px solid var(--border)' }}>
                        <Badge tone={c.status === 'confirmed' || c.status === 'completed' ? 'good' : c.status === 'cancelled' ? 'alert' : 'warn'}>{statusLabel(c.status)}</Badge>
                      </td>
                      <td style={{ padding: '15px 22px', borderTop: '1px solid var(--border)' }}>
                        <div style={{ display: 'flex', gap: 12 }}>
                          {c.consultation_type === 'video' && (
                            <button onClick={() => setCall({ channel: `consult-${c.id}`, uid: doctorId, name: c.patient_name })} style={{ background: 'none', border: 'none', color: 'var(--success)', fontWeight: 700, cursor: 'pointer', fontSize: 13, fontFamily: 'var(--font-sans)' }}>{t('consult.join')}</button>
                          )}
                          <button onClick={() => openManage(c.patient_id, c.patient_name)} style={{ background: 'none', border: 'none', color: 'var(--accent-ink)', fontWeight: 700, cursor: 'pointer', fontSize: 13, fontFamily: 'var(--font-sans)' }}>{t('consult.manage')}</button>
                          <button onClick={() => setConfirmDelete(c.id)} style={{ background: 'none', border: 'none', color: 'var(--danger)', fontWeight: 700, cursor: 'pointer', fontSize: 13, fontFamily: 'var(--font-sans)' }}>{t('consult.delete')}</button>
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </Card>
      )}

      {/* Calendar View */}
      {view === 'calendar' && !selectedDay && (
        <Card pad={0}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '18px 22px' }}>
            <h2 style={{ fontSize: 18, fontWeight: 800 }}>{monthName}</h2>
            <div style={{ display: 'flex', gap: 8 }}>
              <button onClick={() => changeMonth(-1)} style={navBtn}>‹</button>
              <button onClick={() => changeMonth(1)} style={navBtn}>›</button>
            </div>
          </div>

          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(7, 1fr)' }}>
            {WEEKDAY_KEYS.map(k => (
              <div key={k} style={{ padding: '10px 0', textAlign: 'center', fontSize: 12, fontWeight: 700, color: 'var(--text-muted)', background: 'var(--surface-alt)' }}>{t(k)}</div>
            ))}
            {Array.from({ length: firstDay }).map((_, i) => (
              <div key={`empty-${i}`} style={{ minHeight: 92, background: 'var(--surface-alt)', borderRight: '1px solid var(--border)', borderBottom: '1px solid var(--border)' }} />
            ))}
            {Array.from({ length: daysInMonth }).map((_, i) => {
              const day = i + 1;
              const events = eventsByDay.get(day) || [];
              const today = new Date();
              const isToday = day === today.getDate() && month === today.getMonth() && year === today.getFullYear();
              return (
                <div
                  key={day}
                  onClick={() => setSelectedDay(day)}
                  style={{
                    minHeight: 92, padding: 9, cursor: 'pointer',
                    background: isToday ? 'var(--teal-light)' : 'var(--surface)',
                    borderRight: '1px solid var(--border)', borderBottom: '1px solid var(--border)',
                    transition: 'background 0.15s',
                  }}
                >
                  <div style={{ fontWeight: 700, fontSize: 13, marginBottom: 5, color: isToday ? 'var(--accent-ink)' : 'var(--text-secondary)' }}>{day}</div>
                  {events.map(ev => (
                    <div key={ev.id} style={{
                      fontSize: 10.5, padding: '2px 6px', background: 'var(--accent)', color: 'var(--on-accent)',
                      borderRadius: 5, marginBottom: 3, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis',
                    }}>
                      {new Date(ev.scheduled_at).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })} {ev.patient_name?.split(' ')[0]}
                    </div>
                  ))}
                </div>
              );
            })}
          </div>
        </Card>
      )}

      {view === 'calendar' && selectedDay && (
        <Card>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 18 }}>
            <h3 style={{ fontSize: 18, fontWeight: 800 }}>
              {new Date(year, month, selectedDay).toLocaleDateString('default', { month: 'long', day: 'numeric', year: 'numeric' })}
            </h3>
            <button onClick={() => setSelectedDay(null)} style={{ background: 'none', border: 'none', color: 'var(--accent-ink)', fontWeight: 700, cursor: 'pointer', fontSize: 13, fontFamily: 'var(--font-sans)' }}>{t('consult.backToCalendar')}</button>
          </div>
          {(eventsByDay.get(selectedDay) || []).length === 0 ? (
            <p style={{ color: 'var(--text-muted)', padding: 20, textAlign: 'center' }}>{t('consult.noneThisDay')}</p>
          ) : (
            (eventsByDay.get(selectedDay) || []).map(ev => (
              <div key={ev.id} style={{ background: 'var(--surface-alt)', padding: 16, borderLeft: '4px solid var(--accent)', borderRadius: 12, marginBottom: 12 }}>
                <p style={{ fontWeight: 700 }}>{new Date(ev.scheduled_at).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })} — {ev.patient_name}</p>
                <p style={{ color: 'var(--text-secondary)', fontSize: 13 }}>{t('consult.typeStatusLine', { type: typeLabel(ev.consultation_type), status: statusLabel(ev.status) })}</p>
              </div>
            ))
          )}
        </Card>
      )}

      <Modal open={showAdd} onClose={() => setShowAdd(false)} title={t('consult.scheduleTitle')}>
        <Select
          label={t('consult.patient')}
          value={form.patient_id}
          onChange={e => setForm({ ...form, patient_id: e.target.value })}
          options={[{ value: '', label: t('consult.selectPatient') }, ...patients.map(p => ({ value: String(p.id), label: p.name }))]}
          style={{ marginBottom: 12 }}
        />
        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 12, marginBottom: 12 }}>
          <Input label={t('common.date')} type="date" value={form.date} onChange={e => setForm({ ...form, date: e.target.value })} />
          <Input label={t('common.time')} type="time" value={form.time} onChange={e => setForm({ ...form, time: e.target.value })} />
        </div>
        <Select
          label={t('consult.typeLabel')}
          value={form.type}
          onChange={e => setForm({ ...form, type: e.target.value })}
          options={[{ value: 'video', label: t('consult.typeVideoCall') }, { value: 'in_person', label: t('consult.typeInPerson') }, { value: 'chat', label: t('consult.typeChat') }]}
          style={{ marginBottom: 20 }}
        />
        {createErr && (
          <div style={{ background: 'var(--danger-light)', color: 'var(--danger)', borderRadius: 10, padding: '10px 14px', fontSize: 13, marginBottom: 12 }}>{createErr}</div>
        )}
        <div style={{ display: 'flex', gap: 12 }}>
          <Button variant="ghost" onClick={() => setShowAdd(false)} full>{t('common.cancel')}</Button>
          <Button onClick={createConsultation} disabled={saving} full>{saving ? t('consult.scheduling') : t('consult.schedule')}</Button>
        </div>
      </Modal>

      <Modal open={confirmDelete != null} onClose={() => setConfirmDelete(null)} title={t('consult.delete')}>
        <p style={{ fontSize: 14, color: 'var(--text-secondary)', marginBottom: 20 }}>{t('consult.deleteConfirm')}</p>
        <div style={{ display: 'flex', gap: 12, justifyContent: 'flex-end' }}>
          <Button variant="ghost" onClick={() => setConfirmDelete(null)}>{t('common.cancel')}</Button>
          <Button variant="danger" onClick={doDelete}>{t('consult.delete')}</Button>
        </div>
      </Modal>

      <DoctorPatientActions
        open={actionsOpen}
        patient={actionsPatient}
        doctorId={doctorId}
        initialTab={actionsTab}
        onClose={() => setActionsOpen(false)}
        onChanged={refresh}
      />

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
