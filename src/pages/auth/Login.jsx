import { useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../../context/AuthContext';
import { Button, Input } from '../../components/UI';
import { HeartLogo, IconCheck } from '../../components/Icons';
import { useT, LanguageToggle } from '../../i18n';
import { ThemeToggle, SkinSwitcher } from '../../context/ThemeContext';

export default function Login() {
  const { signInWithPassword, sendPasswordReset, signInWithGoogle } = useAuth();
  const navigate = useNavigate();
  const t = useT();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);
  const [forgotMsg, setForgotMsg] = useState('');
  const [googleLoading, setGoogleLoading] = useState(false);

  const handleSubmit = async (e) => {
    e?.preventDefault();
    if (!email || !/\S+@\S+\.\S+/.test(email)) { setError(t('auth.invalidEmail')); return; }
    if (!password) { setError(t('auth.enterPassword')); return; }
    setError('');
    setLoading(true);
    try {
      await signInWithPassword({ email, password });
      navigate('/auth/callback');
    } catch (err) {
      setError(humaneError(err, t('auth.invalidCreds')));
    } finally {
      setLoading(false);
    }
  };

  const handleForgot = async () => {
    setError(''); setForgotMsg('');
    if (!email || !/\S+@\S+\.\S+/.test(email)) { setError(t('auth.enterEmailFirst')); return; }
    try {
      await sendPasswordReset(email);
      setForgotMsg(t('auth.resetEmailSent'));
    } catch (err) {
      setError(humaneError(err, t('auth.resetError')));
    }
  };

  const handleGoogle = async () => {
    setError(''); setForgotMsg('');
    setGoogleLoading(true);
    try {
      await signInWithGoogle();
      // On success the browser redirects to Google, so we don't reset
      // googleLoading here — the page is navigating away.
    } catch (err) {
      setError(humaneError(err, t('auth.invalidCreds')));
      setGoogleLoading(false);
    }
  };

  return (
    <div style={{ minHeight: '100vh', display: 'flex', background: 'var(--bg)' }}>
      {/* Left Panel */}
      <div style={{
        flex: '0 0 42%', background: 'linear-gradient(155deg, var(--accent), var(--accent-ink))',
        display: 'flex', flexDirection: 'column', justifyContent: 'space-between', padding: 48,
        position: 'relative', overflow: 'hidden', color: 'var(--on-accent)',
      }} className="auth-left-panel">
        <div style={{ display: 'flex', alignItems: 'center', gap: 10, position: 'relative', zIndex: 1 }}>
          <HeartLogo size={30} color="var(--on-accent)" />
          <span style={{ fontWeight: 700, fontSize: 18, letterSpacing: '-0.02em' }}>HridPindo</span>
        </div>
        <div style={{ position: 'relative', zIndex: 1 }}>
          <h2 style={{ fontFamily: 'var(--font-serif)', fontSize: 36, lineHeight: 1.2, marginBottom: 16 }}>{t('auth.welcomeBack1')}<br />{t('auth.welcomeBack2')}</h2>
          <p style={{ opacity: 0.85, fontSize: 15, lineHeight: 1.7, marginBottom: 36, maxWidth: 380 }}>{t('auth.welcomeSubtitle')}</p>
          {['Real-time vital sign monitoring', 'AI-powered risk assessment', 'Telemedicine consultations'].map(line => (
            <div key={line} style={{ display: 'flex', alignItems: 'center', gap: 11, marginBottom: 15 }}>
              <span style={{ width: 24, height: 24, borderRadius: 99, background: 'rgba(255,255,255,0.22)', display: 'flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0 }}>
                <IconCheck size={14} sw={2.6} />
              </span>
              <span style={{ opacity: 0.92, fontSize: 14.5 }}>{line}</span>
            </div>
          ))}
        </div>
        <p style={{ opacity: 0.6, fontSize: 12, position: 'relative', zIndex: 1 }}>© 2026 HridPindo · NSU CSE 499A</p>
      </div>

      {/* Right Panel */}
      <div style={{ flex: 1, display: 'flex', alignItems: 'center', justifyContent: 'center', background: 'var(--bg)', padding: '48px 24px' }}>
        <div style={{ width: '100%', maxWidth: 420 }}>
          <div style={{
            background: 'var(--surface)', borderRadius: 'var(--radius-xl)', border: '1px solid var(--border)',
            padding: 40, boxShadow: 'var(--shadow-lg)',
          }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10, marginBottom: 6, flexWrap: 'wrap' }}>
              <h1 style={{ fontSize: 26, fontWeight: 800 }}>{t('auth.signInTitle')}</h1>
              <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
                <SkinSwitcher />
                <ThemeToggle compact />
                <LanguageToggle compact />
              </div>
            </div>
            <p style={{ fontSize: 14, color: 'var(--text-secondary)', marginBottom: 26 }}>
              {t('auth.signInSwitch')} <Link to="/signup" style={{ color: 'var(--accent-ink)', fontWeight: 700 }}>{t('auth.signInSwitchCta')}</Link>
            </p>

            <button type="button" onClick={handleGoogle} disabled={googleLoading} style={{
              width: '100%', padding: 13, background: 'var(--surface)', color: 'var(--text)',
              border: '1.5px solid var(--border)', borderRadius: 'var(--radius-md)', fontSize: 15, fontWeight: 600,
              cursor: googleLoading ? 'not-allowed' : 'pointer', display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 10,
              marginBottom: 20, fontFamily: 'var(--font-sans)', opacity: googleLoading ? 0.6 : 1,
            }}>
              <svg width="18" height="18" viewBox="0 0 18 18" aria-hidden="true">
                <path fill="#4285F4" d="M17.64 9.2c0-.64-.06-1.25-.16-1.84H9v3.48h4.84a4.14 4.14 0 0 1-1.8 2.72v2.26h2.92c1.71-1.57 2.68-3.89 2.68-6.62z" />
                <path fill="#34A853" d="M9 18c2.43 0 4.47-.8 5.96-2.18l-2.92-2.26c-.81.54-1.84.86-3.04.86-2.34 0-4.32-1.58-5.03-3.7H.96v2.33A9 9 0 0 0 9 18z" />
                <path fill="#FBBC05" d="M3.97 10.72a5.41 5.41 0 0 1 0-3.44V4.95H.96a9 9 0 0 0 0 8.1l3.01-2.33z" />
                <path fill="#EA4335" d="M9 3.58c1.32 0 2.5.45 3.44 1.35l2.58-2.58C13.46.89 11.43 0 9 0A9 9 0 0 0 .96 4.95l3.01 2.33C4.68 5.16 6.66 3.58 9 3.58z" />
              </svg>
              {googleLoading ? t('common.loading') : t('auth.continueWithGoogle')}
            </button>

            <div style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 20 }}>
              <div style={{ flex: 1, height: 1, background: 'var(--border)' }} />
              <span style={{ fontSize: 12, color: 'var(--text-muted)', whiteSpace: 'nowrap' }}>{t('auth.orSignInWithEmail')}</span>
              <div style={{ flex: 1, height: 1, background: 'var(--border)' }} />
            </div>

            {error && (
              <div style={{ background: 'var(--danger-light)', border: '1px solid color-mix(in srgb, var(--danger) 28%, transparent)', borderRadius: 10, padding: '12px 14px', marginBottom: 16 }}>
                <span style={{ fontSize: 13, color: 'var(--danger)' }}>{error}</span>
              </div>
            )}

            <form onSubmit={handleSubmit}>
              <Input
                label={t('auth.emailLabel')}
                type="email"
                placeholder={t('common.emailPlaceholder')}
                value={email}
                onChange={e => setEmail(e.target.value)}
                containerStyle={{ marginBottom: 16 }}
              />
              <Input
                label={t('auth.password')}
                type="password"
                placeholder={t('auth.passwordPlaceholder')}
                value={password}
                onChange={e => setPassword(e.target.value)}
                containerStyle={{ marginBottom: 12 }}
              />
              {forgotMsg && (
                <div style={{ background: 'var(--teal-light)', borderRadius: 10, padding: '10px 14px', marginBottom: 12, fontSize: 13, color: 'var(--accent-ink)' }}>{forgotMsg}</div>
              )}
              <div style={{ textAlign: 'right', marginBottom: 18 }}>
                <button type="button" onClick={handleForgot} style={{ background: 'none', border: 'none', cursor: 'pointer', color: 'var(--accent-ink)', fontSize: 13, fontWeight: 700, padding: 0 }}>
                  {t('auth.forgotPassword')}
                </button>
              </div>
              <Button type="submit" disabled={loading} full size="lg">
                {loading ? t('auth.signingIn') : t('auth.signInTitle')}
              </Button>
            </form>
          </div>
        </div>
      </div>

      <style>{`
        @media (max-width: 768px) {
          .auth-left-panel { display: none !important; }
        }
      `}</style>
    </div>
  );
}
