import { useEffect, useMemo, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Card, Avatar, Button, EmptyState, Modal, Input, Badge, PageHead, SegTabs } from '../../components/UI';
import { IconPlus, IconSearch, IconShield, IconCalendar, IconPill, IconActivity, IconChart, IconDoc } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import DoctorPatientActions from '../../components/DoctorPatientActions';
import { useT } from '../../i18n';
import { exerciseAdherence, DAY_MS, pct } from '../../lib/adherence';

const RISK_META = {
  low: { labelKey: 'doctor.riskStable', tone: 'good' },
  moderate: { labelKey: 'doctor.riskMonitoring', tone: 'warn' },
  high: { labelKey: 'doctor.riskAtRisk', tone: 'alert' },
  // A patient nobody has classified yet. Deliberately its own entry rather than
  // borrowing 'moderate': the roster used to fall back to the moderate tier for
  // a null, so an unassessed patient sat in the list looking assessed, and the
  // patient's own app said Unknown for the very same row.
  unassessed: { labelKey: 'doctor.riskUnassessed', tone: undefined },
};

export default function DoctorPatients() {
  const { profile } = useAuth();
  const t = useT();
  const doctorId = profile?.doctors?.[0]?.user_id || profile?.id || null;

  const [patients, setPatients] = useState([]);
  const [search, setSearch] = useState('');
  const [sortBy, setSortBy] = useState('near');
  const [loading, setLoading] = useState(true);
  const [showAdd, setShowAdd] = useState(false);
  const [addEmail, setAddEmail] = useState('');
  const [addMsg, setAddMsg] = useState('');
  const [addErr, setAddErr] = useState('');
  const [adding, setAdding] = useState(false);

  const [selectedPatient, setSelectedPatient] = useState(null);
  const [actionsOpen, setActionsOpen] = useState(false);
  const [actionsTab, setActionsTab] = useState('overview');

  async function refresh() {
    if (!doctorId) return;
    setLoading(true);
    const { data } = await supabase
      .from('patients')
      .select('user_id, current_risk, users!patients_user_id_fkey(id, full_name, email)')
      .eq('assigned_doctor_id', doctorId);
    await buildPatientList(data || []);
  }

  async function buildPatientList(rows) {
    const userIds = rows.map(p => p.user_id);

    // ── adherence for the whole roster, in four queries rather than 4×N ──
    // `rehab_exercises` is programme-scoped and has no patient_id (defect C61),
    // so the programmes are resolved first and the prescriptions grouped back by
    // patient. Everything is computed through the shared builder, so the card,
    // the programme pane and the phone cannot drift apart.
    const PERIOD_DAYS = 30;
    const periodStart = Date.now() - PERIOD_DAYS * DAY_MS;
    const [{ data: progs }, { data: perf }] = await Promise.all([
      userIds.length
        ? supabase.from('patient_programs').select('patient_id, program_id').in('patient_id', userIds)
        : Promise.resolve({ data: [] }),
      userIds.length
        ? supabase.from('exercise_sessions')
            .select('patient_id, recorded_at, duration_min')
            .in('patient_id', userIds)
            .gte('recorded_at', new Date(periodStart).toISOString())
        : Promise.resolve({ data: [] }),
    ]);
    const programIds = [...new Set((progs || []).map(p => p.program_id).filter(Boolean))];
    const { data: rxRows } = programIds.length
      ? await supabase.from('rehab_exercises')
          .select('program_id, frequency_per_week, target_duration_min').in('program_id', programIds)
      : { data: [] };

    const rxByProgram = new Map();
    for (const r of rxRows || []) {
      if (!rxByProgram.has(r.program_id)) rxByProgram.set(r.program_id, []);
      rxByProgram.get(r.program_id).push(r);
    }
    const rxByPatient = new Map();
    for (const pp of progs || []) {
      const list = rxByProgram.get(pp.program_id) || [];
      if (!list.length) continue;
      rxByPatient.set(pp.patient_id, (rxByPatient.get(pp.patient_id) || []).concat(list));
    }
    const doneByPatient = new Map();
    for (const s of perf || []) {
      if (!doneByPatient.has(s.patient_id)) doneByPatient.set(s.patient_id, []);
      doneByPatient.get(s.patient_id).push({
        startedAtMs: new Date(s.recorded_at).getTime(),
        durationMin: s.duration_min,
        // Intensity and sensor verification need strap detail this list does not
        // load. They are left undefined so the builder drops those components as
        // unmeasurable, rather than counting them as zero.
        inZoneSec: null, sessionSeconds: null, meanActivity: null,
      });
    }
    const adhByPatient = new Map();
    for (const pid of userIds) {
      const rx = rxByPatient.get(pid) || [];
      if (!rx.length) continue;
      adhByPatient.set(pid, exerciseAdherence(rx, doneByPatient.get(pid) || [], periodStart, Date.now()));
    }

    const [{ data: consults }, { data: activeAlerts }] = await Promise.all([
      userIds.length
        ? supabase
            .from('consultations')
            .select('patient_id, scheduled_at, status')
            .in('patient_id', userIds)
            .order('scheduled_at', { ascending: true })
        : Promise.resolve({ data: [] }),
      // Unacknowledged engine alerts (excl. doctor broadcasts) → a "needs
      // attention" flag so a critical vital surfaces without opening the chart.
      userIds.length
        ? supabase
            .from('alerts')
            .select('patient_id, severity')
            .in('patient_id', userIds)
            .eq('acknowledged', false)
            .or('alert_type.is.null,alert_type.neq.broadcast')
        : Promise.resolve({ data: [] }),
    ]);

    const alertByPatient = new Map();
    for (const a of activeAlerts || []) {
      if (a.severity === 'emergency' || a.severity === 'critical') {
        alertByPatient.set(a.patient_id, (alertByPatient.get(a.patient_id) || 0) + 1);
      }
    }

    const nextByPatient = new Map();
    const lastByPatient = new Map();
    const now = Date.now();
    for (const c of consults || []) {
      const ts = new Date(c.scheduled_at).getTime();
      if (ts >= now && !nextByPatient.has(c.patient_id)) {
        nextByPatient.set(c.patient_id, c.scheduled_at);
      } else if (ts < now) {
        lastByPatient.set(c.patient_id, c.scheduled_at);
      }
    }

    setPatients(rows.map(p => ({
      id: p.user_id,
      name: p.users?.full_name,
      email: p.users?.email,
      risk: p.current_risk || 'unassessed',
      nextConsult: nextByPatient.get(p.user_id) || null,
      lastConsult: lastByPatient.get(p.user_id) || null,
      alertCount: alertByPatient.get(p.user_id) || 0,
      // null means "not measurable" (no prescription, or under the 7-day
      // minimum), never zero. The card must render those differently.
      adherence: adhByPatient.get(p.user_id)?.overall ?? null,
    })));
    setLoading(false);
  }

  const handleAddPatient = async () => {
    setAddErr('');
    setAddMsg('');
    const email = addEmail.trim().toLowerCase();
    if (!email || !/\S+@\S+\.\S+/.test(email)) { setAddErr(t('dashboardDoctor.enterValidEmail')); return; }
    setAdding(true);
    try {
      // SECURITY DEFINER lookup+assign (works under RLS; see Dashboard.jsx).
      const { data, error } = await supabase.rpc('assign_patient_by_email', { p_email: email });
      if (error) throw error;
      setAddMsg(t('dashboardDoctor.assignedToCare', { name: data?.[0]?.full_name || email }));
      setAddEmail('');
      await refresh();
    } catch (err) {
      setAddErr(humaneError(err, t('dashboardDoctor.couldNotAssign')));
    } finally {
      setAdding(false);
    }
  };

  useEffect(() => { refresh(); }, [doctorId]);

  const filtered = useMemo(() => patients.filter(p =>
    p.name?.toLowerCase().includes(search.toLowerCase()) || String(p.id).includes(search)
  ), [patients, search]);

  const sorted = useMemo(() => {
    const list = [...filtered];
    list.sort((a, b) => {
      // Patients with an active critical alert always float to the top.
      const aa = a.alertCount > 0 ? 1 : 0;
      const ba = b.alertCount > 0 ? 1 : 0;
      if (aa !== ba) return ba - aa;
      if (sortBy === 'near') return (new Date(a.nextConsult || 0)) - (new Date(b.nextConsult || 0));
      if (sortBy === 'far') return (new Date(b.nextConsult || 0)) - (new Date(a.nextConsult || 0));
      return 0;
    });
    return list;
  }, [filtered, sortBy]);

  const openPatient = (p, tab = 'overview') => {
    setSelectedPatient(p);
    setActionsTab(tab);
    setActionsOpen(true);
  };

  const actions = [
    { icon: IconShield, label: t('riskEnrollment.chipLabel'), tab: 'risk' },
    { icon: IconCalendar, label: t('doctor.chipSchedule'), tab: 'consultation' },
    { icon: IconPill, label: t('doctor.chipMeds'), tab: 'medication' },
    { icon: IconActivity, label: t('doctor.chipExercise'), tab: 'exercise' },
    { icon: IconChart, label: t('doctor.chipTest'), tab: 'test' },
    { icon: IconDoc, label: t('doctor.chipRecords'), tab: 'records' },
  ];

  return (
    <div>
      <PageHead title={t('doctor.patientsTitle')}>
        <Button size="sm" icon={IconPlus} onClick={() => { setShowAdd(true); setAddErr(''); setAddMsg(''); }}>{t('doctor.addNewPatient')}</Button>
      </PageHead>

      {/* Filter bar */}
      <Card pad={14} style={{ marginBottom: 18 }}>
        <div style={{ display: 'flex', gap: 12, alignItems: 'center', flexWrap: 'wrap' }}>
          <div style={{ flex: '1 1 220px', display: 'flex', alignItems: 'center', gap: 10, padding: '10px 14px', borderRadius: 11, background: 'var(--surface-alt)', border: '1px solid var(--border)' }}>
            <IconSearch size={19} style={{ color: 'var(--text-muted)' }} />
            <input
              type="text"
              placeholder={t('doctor.searchByNameId')}
              value={search}
              onChange={e => setSearch(e.target.value)}
              style={{ flex: 1, border: 'none', outline: 'none', background: 'transparent', fontFamily: 'var(--font-sans)', fontSize: 14, color: 'var(--text)' }}
            />
          </div>
          <SegTabs size="sm" active={sortBy} onChange={setSortBy} tabs={[{ id: 'near', label: t('doctor.sortNearest') }, { id: 'far', label: t('doctor.sortFarthest') }]} />
        </div>
      </Card>

      {loading ? (
        <Card><div style={{ padding: 40, textAlign: 'center', color: 'var(--text-muted)' }}>{t('doctor.loadingPatients')}</div></Card>
      ) : sorted.length === 0 ? (
        <Card><EmptyState icon={<IconShield size={44} />} title={t('doctor.noPatientsTitle')} description={t('doctor.noPatientsListDesc')} /></Card>
      ) : (
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(290px, 1fr))', gap: 16 }}>
          {sorted.map(p => {
            const meta = RISK_META[p.risk] || RISK_META.unassessed;
            return (
              <Card key={p.id} hover pad={18} onClick={() => openPatient(p, 'overview')}>
                <div style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 14 }}>
                  <Avatar name={p.name || ''} tone={p.alertCount > 0 ? 'alert' : meta.tone} size={44} />
                  <div style={{ flex: 1, minWidth: 0 }}>
                    <div style={{ fontWeight: 700, fontSize: 15, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{p.name || t('doctor.unnamedPatient')}</div>
                    <div style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>#{p.id} · {p.email || '—'}</div>
                  </div>
                  {/* Active emergency/critical alert overrides the static tier badge. */}
                  <Badge tone={p.alertCount > 0 ? 'alert' : meta.tone}>
                    {p.alertCount > 0 ? `⚠ ${t('doctor.riskCritical')}` : t(meta.labelKey)}
                  </Badge>
                </div>

                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr 1fr', gap: 9, marginBottom: 14 }}>
                  <MiniStat label={t('doctor.lastVisit')} value={p.lastConsult ? new Date(p.lastConsult).toLocaleDateString() : '—'} />
                  <MiniStat label={t('doctor.nextVisit')} value={p.nextConsult ? new Date(p.nextConsult).toLocaleDateString() : '—'} />
                  {/* Null is "not measurable" (no prescription, or under the
                      seven-day minimum), and must not look like zero adherence.
                      An em dash says nothing was measured; 0% would be a claim. */}
                  <MiniStat
                    label={t('programme.adherence')}
                    value={p.adherence == null ? '—' : `${pct(p.adherence)}%`}
                  />
                </div>

                <div style={{ display: 'flex', gap: 7, flexWrap: 'wrap' }}>
                  {actions.map(a => (
                    <ActionChip key={a.tab} icon={a.icon} label={a.label} onClick={(e) => { e.stopPropagation(); openPatient(p, a.tab); }} />
                  ))}
                </div>
              </Card>
            );
          })}
        </div>
      )}

      <Modal open={showAdd} onClose={() => setShowAdd(false)} title={t('dashboardDoctor.addPatientTitle')}>
        <p style={{ fontSize: 13, color: 'var(--text-secondary)', marginBottom: 12 }}>
          {t('dashboardDoctor.addPatientBody')}
        </p>
        <Input
          label={t('dashboardDoctor.patientEmail')}
          type="email"
          value={addEmail}
          onChange={e => setAddEmail(e.target.value)}
          placeholder={t('dashboardDoctor.patientEmailPh')}
        />
        {addErr && (
          <div style={{ background: 'var(--danger-light)', borderRadius: 10, padding: '10px 14px', marginTop: 10, fontSize: 13, color: 'var(--danger)' }}>{addErr}</div>
        )}
        {addMsg && (
          <div style={{ background: 'var(--teal-light)', borderRadius: 10, padding: '10px 14px', marginTop: 10, fontSize: 13, color: 'var(--accent-ink)' }}>{addMsg}</div>
        )}
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 8, marginTop: 20 }}>
          <Button variant="ghost" onClick={() => setShowAdd(false)} disabled={adding}>{t('common.cancel')}</Button>
          <Button onClick={handleAddPatient} disabled={adding}>{adding ? t('dashboardDoctor.assigning') : t('dashboardDoctor.assignPatient')}</Button>
        </div>
      </Modal>

      <DoctorPatientActions
        open={actionsOpen}
        patient={selectedPatient}
        doctorId={doctorId}
        initialTab={actionsTab}
        onClose={() => setActionsOpen(false)}
        onChanged={refresh}
      />
    </div>
  );
}

function MiniStat({ label, value }) {
  return (
    <div style={{ padding: '9px 11px', borderRadius: 11, background: 'var(--surface-alt)' }}>
      <div style={{ fontSize: 10.5, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.3 }}>{label}</div>
      <div style={{ fontSize: 13.5, fontWeight: 700, marginTop: 2 }}>{value}</div>
    </div>
  );
}

function ActionChip({ icon: Icon, label, onClick }) {
  return (
    <button
      onClick={onClick}
      style={{
        padding: '6px 10px', borderRadius: 10, border: '1px solid var(--border)',
        background: 'var(--surface)', color: 'var(--text-secondary)',
        fontSize: 12, fontWeight: 600, cursor: 'pointer',
        display: 'inline-flex', alignItems: 'center', gap: 5, fontFamily: 'var(--font-sans)',
      }}
    >
      <Icon size={15} /> {label}
    </button>
  );
}
