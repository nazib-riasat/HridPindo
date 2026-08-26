import { Outlet, useNavigate } from 'react-router-dom';
import Sidebar from '../../components/Sidebar';
import MobileNav from '../../components/MobileNav';
import MobileHeader from '../../components/MobileHeader';
import { useAuth } from '../../context/AuthContext';
import { Button, Card, IconChip } from '../../components/UI';
import { IconHome, IconUsers, IconActivity, IconChart, IconCalendar, IconPill, IconChat, IconUser, IconShield } from '../../components/Icons';

const links = [
  { to: '/doctor', icon: IconHome, labelKey: 'nav.overview', mobileLabelKey: 'nav.overview_short', end: true },
  { to: '/doctor/patients', icon: IconUsers, labelKey: 'nav.patients', mobileLabelKey: 'nav.patients_short' },
  { to: '/doctor/exercise-plans', icon: IconActivity, labelKey: 'nav.exercisePlans', mobileLabelKey: 'nav.exercise_short' },
  { to: '/doctor/test-plans', icon: IconChart, labelKey: 'nav.testManagement', mobileLabelKey: 'nav.testManagement_short' },
  { to: '/doctor/consultations', icon: IconCalendar, labelKey: 'nav.consultations', mobileLabelKey: 'nav.consultations_short' },
  { to: '/doctor/medications', icon: IconPill, labelKey: 'nav.medicationsDiet', mobileLabelKey: 'nav.medication_short' },
  { to: '/doctor/chat', icon: IconChat, labelKey: 'nav.aiAssistant', mobileLabelKey: 'nav.aiAssistant_short' },
  { to: '/doctor/profile', icon: IconUser, labelKey: 'nav.profile', mobileLabelKey: 'nav.profile_short' },
];

export default function DoctorLayout() {
  const { profile, signOut } = useAuth();
  const navigate = useNavigate();

  // A5: self-registered doctors are NOT verified — hold them at a pending
  // screen until an admin flips doctors.verified (existing team accounts were
  // backfilled verified=TRUE in the 2026-06-13 migration).
  const docRow = profile?.doctors?.[0];
  if (profile?.role === 'doctor' && (!docRow || docRow.verified === false)) {
    return (
      <div style={{ minHeight: '100vh', background: 'var(--bg)', display: 'flex', alignItems: 'center', justifyContent: 'center', padding: 24 }}>
        <Card style={{ maxWidth: 460, textAlign: 'center' }}>
          <div style={{ display: 'flex', justifyContent: 'center', marginBottom: 14 }}>
            <IconChip icon={IconShield} tone="warn" size={54} r={16} />
          </div>
          <h1 style={{ fontSize: 21, fontWeight: 800, marginBottom: 10 }}>Account pending verification</h1>
          <p style={{ fontSize: 14, color: 'var(--text-secondary)', lineHeight: 1.6, marginBottom: 8 }}>
            Clinician accounts are verified by the HridPindo team before they can access patient data.
            You'll be able to sign in normally once your credentials have been confirmed.
          </p>
          <p style={{ fontSize: 12.5, color: 'var(--text-muted)', marginBottom: 20 }}>
            Signed in as {profile?.email}
          </p>
          <div style={{ display: 'flex', gap: 10, justifyContent: 'center' }}>
            <Button variant="outline" onClick={async () => { await signOut(); navigate('/'); }}>Sign out</Button>
          </div>
        </Card>
      </div>
    );
  }

  return (
    <div style={{ display: 'flex', minHeight: '100vh' }}>
      <MobileHeader />
      <div className="desktop-sidebar">
        <Sidebar links={links} />
      </div>
      <main className="main-with-sidebar appcontent" style={{
        flex: 1, marginLeft: 'var(--sidebar-width)', padding: '28px 32px 40px',
        paddingBottom: 100, minHeight: '100vh', background: 'var(--bg)',
      }}>
        <Outlet />
      </main>
      <MobileNav links={links} />
    </div>
  );
}
