import { NavLink } from 'react-router-dom';
import { useT } from '../i18n';

export default function MobileNav({ links = [] }) {
  const t = useT();
  const tabBase = {
    flexShrink: 0, minWidth: 62,
    display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 2,
    padding: '8px 6px', textDecoration: 'none', borderRadius: 10,
    fontSize: 10, fontWeight: 500, color: 'var(--text-muted)',
    transition: 'color 0.15s, transform 0.15s',
    scrollSnapAlign: 'start',
  };

  return (
    <>
      <style>{`
        @media (max-width: 768px) {
          .mobile-nav { display: block !important; }
          .desktop-sidebar { display: none !important; }
          /* top padding clears the fixed MobileHeader brand bar */
          .main-with-sidebar { margin-left: 0 !important; padding: calc(64px + env(safe-area-inset-top, 0px)) 14px 92px !important; }
        }
        .mobile-nav-tab[aria-current="page"] { color: var(--teal) !important; font-weight: 700 !important; }
        .mobile-nav-tab[aria-current="page"] .mobile-nav-icon { transform: translateY(-2px); }
        .mobile-nav-tab:active { transform: scale(0.96); }
        .mobile-nav-scroller::-webkit-scrollbar { display: none; }
      `}</style>

      <nav
        className="mobile-nav"
        style={{
          position: 'fixed', bottom: 0, left: 0, right: 0, zIndex: 200,
          background: 'color-mix(in srgb, var(--surface) 90%, transparent)',
          backdropFilter: 'saturate(180%) blur(14px)',
          WebkitBackdropFilter: 'saturate(180%) blur(14px)',
          borderTop: '1px solid var(--border)',
          paddingBottom: 'env(safe-area-inset-bottom, 0px)',
          display: 'none',
        }}
      >
        <div
          className="mobile-nav-scroller"
          style={{
            display: 'flex',
            gap: 2,
            padding: '6px 8px',
            overflowX: 'auto',
            scrollbarWidth: 'none',
            scrollSnapType: 'x proximity',
            WebkitOverflowScrolling: 'touch',
          }}
        >
          {links.map(link => {
            const Icon = link.icon;
            return (
              <NavLink
                key={link.to}
                to={link.to}
                end={link.end}
                className="mobile-nav-tab"
                style={tabBase}
              >
                <span className="mobile-nav-icon" style={{ display: 'inline-flex', lineHeight: 1 }}>
                  {typeof Icon === 'function' ? <Icon size={23} /> : Icon}
                </span>
                <span>{link.mobileLabelKey ? t(link.mobileLabelKey) : (link.mobileLabel || (link.labelKey ? t(link.labelKey) : link.label))}</span>
              </NavLink>
            );
          })}
        </div>
      </nav>
    </>
  );
}
