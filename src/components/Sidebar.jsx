import { NavLink, useNavigate } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { useT, LanguageToggle } from '../i18n';
import { ThemeToggle, SkinSwitcher } from '../context/ThemeContext';
import { HeartLogo, IconLogout } from './Icons';

export default function Sidebar({ links = [] }) {
  const { signOut, profile } = useAuth();
  const navigate = useNavigate();
  const t = useT();
  const isDoctor = profile?.role === 'doctor';

  const handleSignOut = async () => {
    await signOut();
    navigate('/');
  };

  return (
    <aside style={{
      width: 'var(--sidebar-width)', background: 'var(--bg-sidebar)',
      padding: '24px 16px', borderRight: '1px solid var(--border)',
      display: 'flex', flexDirection: 'column', minHeight: '100vh',
      position: 'fixed', left: 0, top: 0, bottom: 0, zIndex: 100,
    }}>
      {/* Logo */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 11, padding: '4px 8px 22px' }}>
        <HeartLogo size={30} color="var(--teal)" />
        <div style={{ display: 'flex', flexDirection: 'column', lineHeight: 1.05 }}>
          <span style={{ fontSize: 20, fontWeight: 700, letterSpacing: '-0.02em', color: 'var(--text)' }}>
            Hrid<span style={{ color: 'var(--teal)' }}>Pindo</span>
          </span>
          {isDoctor && <span style={{ fontSize: 11, color: 'var(--text-muted)', fontWeight: 600, letterSpacing: '0.02em', marginTop: 2 }}>{t('common.clinician') || 'Clinician'}</span>}
        </div>
      </div>

      {/* Nav */}
      <nav style={{ flex: 1 }}>
        <ul style={{ listStyle: 'none', display: 'flex', flexDirection: 'column', gap: 4 }}>
          {links.map(link => {
            const Icon = link.icon;
            return (
              <li key={link.to}>
                <NavLink
                  to={link.to}
                  end={link.end}
                  style={({ isActive }) => ({
                    display: 'flex', alignItems: 'center', gap: 13,
                    padding: '12px 14px', borderRadius: 13,
                    fontSize: 15, fontWeight: isActive ? 700 : 600, transition: 'all 0.15s',
                    textDecoration: 'none',
                    background: isActive ? 'var(--teal-light)' : 'transparent',
                    color: isActive ? 'var(--accent-ink)' : 'var(--text-secondary)',
                  })}
                >
                  {({ isActive }) => (
                    <>
                      {Icon && <Icon size={22} sw={isActive ? 2.3 : 2} />}
                      {link.labelKey ? t(link.labelKey) : link.label}
                    </>
                  )}
                </NavLink>
              </li>
            );
          })}
        </ul>
      </nav>

      {/* AI Button, Language & Sign Out */}
      <div style={{ display: 'flex', flexDirection: 'column', gap: 12, paddingTop: 14 }}>
        <NavLink
          to={isDoctor ? '/doctor/chat' : '/patient/chat'}
          style={{
            background: 'linear-gradient(135deg, var(--teal), var(--green))',
            color: 'var(--on-accent)', padding: 13, borderRadius: 14, border: 'none',
            fontWeight: 700, cursor: 'pointer', display: 'flex',
            alignItems: 'center', justifyContent: 'center', gap: 9,
            boxShadow: 'var(--shadow-accent)', textDecoration: 'none', fontSize: 14,
          }}
        >
          <HeartLogo size={18} color="var(--on-accent)" beat={false} />
          {isDoctor ? t('nav.doctorAssistant') : t('nav.patientAssistant')}
        </NavLink>

        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 8, flexWrap: 'wrap' }}>
          <SkinSwitcher />
          <ThemeToggle compact />
          <LanguageToggle compact />
        </div>

        <button
          onClick={handleSignOut}
          style={{
            background: 'none', border: '1px solid var(--border)',
            padding: '11px 16px', borderRadius: 12, cursor: 'pointer',
            color: 'var(--text-secondary)', fontSize: 13, fontWeight: 600,
            display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 8,
          }}
        >
          <IconLogout size={17} /> {t('common.signOut')}
        </button>
      </div>
    </aside>
  );
}
