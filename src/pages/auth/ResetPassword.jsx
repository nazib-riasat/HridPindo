import { useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../../context/AuthContext';
import { Button, Input } from '../../components/UI';
import { useT, LanguageToggle } from '../../i18n';
import { ThemeToggle, SkinSwitcher } from '../../context/ThemeContext';

// Reached by clicking the password-recovery link in the reset email.
// The supabase client auto-detects the recovery token in the URL and
// establishes a temporary session, so updateUser({ password }) here
// just works. If the link is stale, updateUser errors and we surface it.
export default function ResetPassword() {
  const { updatePassword } = useAuth();
  const navigate = useNavigate();
  const t = useT();
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [error, setError] = useState('');
  const [done, setDone] = useState(false);
  const [loading, setLoading] = useState(false);

  const handleSubmit = async (e) => {
    e?.preventDefault();
    setError('');
    if (password.length < 6) { setError(t('auth.passwordTooShort')); return; }
    if (password !== confirm) { setError(t('auth.passwordsNoMatch')); return; }
    setLoading(true);
    try {
      await updatePassword(password);
      setDone(true);
      setTimeout(() => navigate('/auth/callback'), 1200);
    } catch (err) {
      setError(humaneError(err, t('auth.resetError')));
    } finally {
      setLoading(false);
    }
  };

  return (
    <div style={{ minHeight: '100vh', display: 'flex', alignItems: 'center', justifyContent: 'center', background: 'var(--bg)', padding: '48px 24px' }}>
      <div style={{ width: '100%', maxWidth: 420 }}>
        <div style={{ background: 'var(--surface)', borderRadius: 'var(--radius-xl)', border: '1px solid var(--border)', padding: 40, boxShadow: 'var(--shadow-lg)' }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10, marginBottom: 6, flexWrap: 'wrap' }}>
            <h1 style={{ fontSize: 24, fontWeight: 800 }}>{t('auth.resetTitle')}</h1>
            <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
              <SkinSwitcher />
              <ThemeToggle compact />
              <LanguageToggle compact />
            </div>
          </div>
          <p style={{ fontSize: 14, color: 'var(--text-secondary)', marginBottom: 24 }}>{t('auth.resetSubtitle')}</p>

          {error && (
            <div style={{ background: 'var(--danger-light)', border: '1px solid color-mix(in srgb, var(--danger) 28%, transparent)', borderRadius: 10, padding: '12px 14px', marginBottom: 16 }}>
              <span style={{ fontSize: 13, color: 'var(--danger)' }}>{error}</span>
            </div>
          )}

          {done ? (
            <div style={{ background: 'var(--teal-light)', borderRadius: 10, padding: '12px 14px', fontSize: 13, color: 'var(--accent-ink)' }}>
              {t('auth.passwordUpdated')}
            </div>
          ) : (
            <form onSubmit={handleSubmit}>
              <Input label={t('auth.newPassword')} type="password" placeholder={t('auth.passwordPlaceholder')} value={password} onChange={e => setPassword(e.target.value)} containerStyle={{ marginBottom: 16 }} />
              <Input label={t('auth.confirmNewPassword')} type="password" placeholder={t('auth.passwordPlaceholder')} value={confirm} onChange={e => setConfirm(e.target.value)} containerStyle={{ marginBottom: 20 }} />
              <Button type="submit" disabled={loading} style={{ width: '100%' }} size="lg">
                {loading ? t('auth.updatingPassword') : t('auth.updatePassword')}
              </Button>
            </form>
          )}
        </div>
      </div>
    </div>
  );
}
