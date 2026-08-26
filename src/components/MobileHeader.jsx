import { HeartLogo } from './Icons';
import { ThemeToggle } from '../context/ThemeContext';
import { LanguageToggle } from '../i18n';

/* Mobile-only top brand bar (≤768px, where the desktop sidebar is hidden):
   the beating-heart mark + HridPindo wordmark, with compact theme/language
   toggles — the same controls the sidebar provides on desktop. Pairs with
   MobileNav (bottom tabs), which reserves the top content padding. */
export default function MobileHeader() {
  return (
    <>
      <style>{`
        .mobile-topbar { display: none; }
        @media (max-width: 768px) { .mobile-topbar { display: flex !important; } }
      `}</style>
      <header
        className="mobile-topbar"
        style={{
          position: 'fixed', top: 0, left: 0, right: 0, zIndex: 200,
          alignItems: 'center', justifyContent: 'space-between',
          padding: '9px 14px',
          paddingTop: 'calc(9px + env(safe-area-inset-top, 0px))',
          background: 'color-mix(in srgb, var(--surface) 90%, transparent)',
          backdropFilter: 'saturate(180%) blur(14px)',
          WebkitBackdropFilter: 'saturate(180%) blur(14px)',
          borderBottom: '1px solid var(--border)',
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: 9 }}>
          <HeartLogo size={26} color="var(--teal)" />
          <span style={{ fontSize: 18, fontWeight: 800, letterSpacing: '-0.02em', color: 'var(--text)' }}>
            Hrid<span style={{ color: 'var(--teal)' }}>Pindo</span>
          </span>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
          <ThemeToggle compact />
          <LanguageToggle compact />
        </div>
      </header>
    </>
  );
}
