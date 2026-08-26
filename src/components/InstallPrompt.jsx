import { useEffect, useState } from 'react';
import { subscribe, triggerInstall } from '../lib/installPWA';
import { HeartLogo, IconX } from './Icons';
import { useT } from '../i18n';

const DISMISS_KEY = 'hp.install.dismissed';
const DISMISS_DAYS = 3;

function recentlyDismissed() {
  try {
    const ts = Number(localStorage.getItem(DISMISS_KEY) || 0);
    if (!ts) return false;
    return Date.now() - ts < DISMISS_DAYS * 24 * 60 * 60 * 1000;
  } catch { return false; }
}

export default function InstallPrompt() {
  const t = useT();
  const [state, setState] = useState({ canPrompt: false, installed: false, isIOS: false });
  const [dismissed, setDismissed] = useState(() => recentlyDismissed());
  const [forceShowIOS, setForceShowIOS] = useState(false);

  useEffect(() => subscribe(setState), []);

  useEffect(() => {
    if (state.installed || dismissed) return;
    if (state.isIOS) {
      const t = setTimeout(() => setForceShowIOS(true), 2000);
      return () => clearTimeout(t);
    }
  }, [state.installed, state.isIOS, dismissed]);

  const visible = !state.installed && !dismissed && (state.canPrompt || (state.isIOS && forceShowIOS));
  if (!visible) return null;

  const dismiss = () => {
    try { localStorage.setItem(DISMISS_KEY, String(Date.now())); } catch {}
    setDismissed(true);
  };

  const install = async () => {
    const res = await triggerInstall();
    if (res?.outcome !== 'accepted') dismiss();
  };

  return (
    <div className="install-prompt" style={{
      position: 'fixed', left: 12, right: 12, zIndex: 400,
      bottom: 'calc(80px + env(safe-area-inset-bottom, 0px))',
      background: 'var(--surface)', borderRadius: 16, border: '1px solid var(--border)',
      boxShadow: 'var(--shadow-lg)',
      padding: 14, display: 'flex', gap: 12, alignItems: 'center',
    }}>
      <style>{`
        @media (min-width: 769px) {
          .install-prompt { left: auto; right: 24px; bottom: 24px; max-width: 380px; }
        }
      `}</style>
      <div style={{ width: 44, height: 44, borderRadius: 12, background: 'var(--accent)', color: 'var(--on-accent)', display: 'flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0 }}><HeartLogo size={24} color="var(--on-accent)" beat={false} /></div>
      <div style={{ flex: 1, minWidth: 0 }}>
        <div style={{ fontWeight: 700, fontSize: 14 }}>{t('install.title')}</div>
        <div style={{ fontSize: 12, color: 'var(--text-secondary)', lineHeight: 1.4 }}>
          {state.canPrompt ? t('install.body') : t('install.iosInstructions')}
        </div>
      </div>
      {state.canPrompt && (
        <button onClick={install} style={{
          padding: '9px 15px', borderRadius: 11, border: 'none',
          background: 'var(--accent)', color: 'var(--on-accent)', fontWeight: 700, fontSize: 13, cursor: 'pointer', fontFamily: 'var(--font-sans)',
        }}>{t('install.install')}</button>
      )}
      <button onClick={dismiss} aria-label="Dismiss" style={{
        width: 28, height: 28, borderRadius: 8, background: 'transparent',
        border: 'none', color: 'var(--text-muted)', cursor: 'pointer', flexShrink: 0, display: 'flex', alignItems: 'center', justifyContent: 'center',
      }}><IconX size={17} /></button>
    </div>
  );
}
