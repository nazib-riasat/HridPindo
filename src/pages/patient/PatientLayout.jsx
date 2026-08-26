import { Outlet } from 'react-router-dom';
import Sidebar from '../../components/Sidebar';
import MobileNav from '../../components/MobileNav';
import MobileHeader from '../../components/MobileHeader';
import { IconHome, IconPulse, IconActivity, IconPill, IconDoc, IconChat, IconUser } from '../../components/Icons';

const links = [
  { to: '/patient', icon: IconHome, labelKey: 'nav.overview', mobileLabelKey: 'nav.overview_short', end: true },
  { to: '/patient/vitals', icon: IconPulse, labelKey: 'nav.vitals', mobileLabelKey: 'nav.vitals_short' },
  { to: '/patient/exercise', icon: IconActivity, labelKey: 'nav.exercise', mobileLabelKey: 'nav.exercise_short' },
  { to: '/patient/medication', icon: IconPill, labelKey: 'nav.medication', mobileLabelKey: 'nav.medication_short' },
  { to: '/patient/records', icon: IconDoc, labelKey: 'nav.records', mobileLabelKey: 'nav.records_short' },
  { to: '/patient/chat', icon: IconChat, labelKey: 'nav.aiChat', mobileLabelKey: 'nav.aiChat_short' },
  { to: '/patient/profile', icon: IconUser, labelKey: 'nav.profile', mobileLabelKey: 'nav.profile_short' },
];

export default function PatientLayout() {
  return (
    <div style={{ display: 'flex', minHeight: '100vh' }}>
      <MobileHeader />
      <div className="desktop-sidebar">
        <Sidebar links={links} />
      </div>
      <main className="main-with-sidebar appcontent" style={{
        flex: 1, marginLeft: 'var(--sidebar-width)', padding: '28px 32px 40px',
        paddingBottom: 100, // Space for mobile nav
        minHeight: '100vh', background: 'var(--bg)',
      }}>
        <Outlet />
      </main>
      <MobileNav links={links} />
    </div>
  );
}
