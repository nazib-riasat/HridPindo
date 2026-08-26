import { useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../../context/AuthContext';
import { Button, Input, IconChip } from '../../components/UI';
import { HeartLogo, IconHeart, IconStethoscope, IconMail } from '../../components/Icons';
import { useT, LanguageToggle } from '../../i18n';
import { ThemeToggle, SkinSwitcher } from '../../context/ThemeContext';

export default function Signup() {
  const { signUpWithPassword, verifySignupOtp, resendSignupOtp, finishSignup } = useAuth();
  const navigate = useNavigate();
  const t = useT();
  const [step, setStep] = useState(1);
  const [role, setRole] = useState('patient');
  const [form, setForm] = useState({ name: '', email: '', password: '', confirm: '' });
  const [otp, setOtp] = useState(['', '', '', '', '', '']);
  const [error, setError] = useState('');
  const [info, setInfo] = useState('');
  const [loading, setLoading] = useState(false);

  const set = (key, val) => setForm(prev => ({ ...prev, [key]: val }));

  const goToOtp = async () => {
    if (!form.name.trim()) { setError(t('signup.errFullName')); return; }
    if (!form.email || !/\S+@\S+\.\S+/.test(form.email)) { setError(t('signup.errEmail')); return; }
    if (!form.password || form.password.length < 6) { setError(t('signup.errPassword')); return; }
    if (form.password !== form.confirm) { setError(t('signup.errMatch')); return; }
    setError('');
    setInfo('');
    setLoading(true);
    try {
      await signUpWithPassword({ email: form.email, password: form.password, role, fullName: form.name });
      setInfo(t('signup.codeSent', { email: form.email }));
      setStep(2);
    } catch (err) {
      setError(humaneError(err, t('signup.errCreate')));
    } finally {
      setLoading(false);
    }
  };

  const handleVerify = async () => {
    const code = otp.join('');
    if (code.length !== 6) { setError(t('signup.errCode')); return; }
    setLoading(true);
    setError('');
    try {
      await verifySignupOtp({ email: form.email, token: code });
      await finishSignup();
      navigate(role === 'doctor' ? '/doctor' : '/patient');
    } catch (err) {
      setError(humaneError(err, t('signup.errInvalidCode')));
    } finally {
      setLoading(false);
    }
  };

  const handleOtpChange = (idx, val) => {
    const digit = val.replace(/\D/g, '');
    const newOtp = [...otp];
    newOtp[idx] = digit ? digit[0] : '';
    setOtp(newOtp);
    if (digit && idx < 5) document.getElementById(`signup-otp-${idx + 1}`)?.focus();
  };

  const handleOtpKeyDown = (idx, e) => {
    if (e.key === 'Backspace' && !otp[idx] && idx > 0) document.getElementById(`signup-otp-${idx - 1}`)?.focus();
  };

  const handleResend = async () => {
    setError('');
    setInfo('');
    setLoading(true);
    try {
      await resendSignupOtp({ email: form.email });
      setInfo(t('signup.codeResent'));
    } catch (err) {
      setError(humaneError(err, t('signup.errResend')));
    } finally {
      setLoading(false);
    }
  };

  const heroTitleLines = t('signup.heroTitle').split('\n');
  const errorBox = (msg) => (
    <div style={{ background: 'var(--danger-light)', border: '1px solid color-mix(in srgb, var(--danger) 28%, transparent)', borderRadius: 10, padding: '12px 14px', marginBottom: 16 }}>
      <span style={{ fontSize: 13, color: 'var(--danger)' }}>{msg}</span>
    </div>
  );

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
          <h2 style={{ fontFamily: 'var(--font-serif)', fontSize: 36, lineHeight: 1.2, marginBottom: 16 }}>
            {heroTitleLines.map((line, i) => (<span key={i}>{line}{i < heroTitleLines.length - 1 && <br />}</span>))}
          </h2>
          <p style={{ opacity: 0.85, fontSize: 15, lineHeight: 1.7, marginBottom: 36 }}>{t('signup.heroSubtitle')}</p>
          {[
            { num: '01', title: t('signup.step1Title'), desc: t('signup.step1Desc'), active: step === 1 },
            { num: '02', title: t('signup.step2Title'), desc: t('signup.step2Desc'), active: step === 2 },
            { num: '03', title: t('signup.step3Title'), desc: t('signup.step3Desc'), active: false },
          ].map(s => (
            <div key={s.num} style={{ display: 'flex', alignItems: 'center', gap: 14, marginBottom: 20, opacity: s.active ? 1 : 0.55 }}>
              <div style={{
                width: 36, height: 36, borderRadius: 11,
                background: s.active ? 'var(--on-accent)' : 'rgba(255,255,255,0.2)',
                display: 'flex', alignItems: 'center', justifyContent: 'center',
              }}>
                <span style={{ fontSize: 13, fontWeight: 800, color: s.active ? 'var(--accent-ink)' : 'var(--on-accent)' }}>{s.num}</span>
              </div>
              <div>
                <div style={{ fontSize: 14, fontWeight: 700 }}>{s.title}</div>
                <div style={{ fontSize: 12, opacity: 0.7 }}>{s.desc}</div>
              </div>
            </div>
          ))}
        </div>
        <p style={{ opacity: 0.6, fontSize: 12, position: 'relative', zIndex: 1 }}>{t('landing.footer')}</p>
      </div>

      {/* Right Panel */}
      <div style={{ flex: 1, display: 'flex', alignItems: 'center', justifyContent: 'center', background: 'var(--bg)', padding: '48px 24px', overflowY: 'auto' }}>
        <div style={{ width: '100%', maxWidth: 440 }}>
          <div style={{ background: 'var(--surface)', borderRadius: 'var(--radius-xl)', border: '1px solid var(--border)', padding: 40, boxShadow: 'var(--shadow-lg)' }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 10, marginBottom: 24, flexWrap: 'wrap' }}>
              <div style={{ display: 'flex', gap: 8 }}>
                <div style={{ width: step === 1 ? 24 : 8, height: 8, borderRadius: 4, background: step >= 1 ? 'var(--accent)' : 'var(--border)', transition: 'all 0.3s' }} />
                <div style={{ width: step === 2 ? 24 : 8, height: 8, borderRadius: 4, background: step >= 2 ? 'var(--accent)' : 'var(--border)', transition: 'all 0.3s' }} />
              </div>
              <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
                <SkinSwitcher />
                <ThemeToggle compact />
                <LanguageToggle compact />
              </div>
            </div>

            {step === 1 && (
              <>
                <h1 style={{ fontSize: 24, fontWeight: 800, marginBottom: 6 }}>{t('signup.createAccount')}</h1>
                <p style={{ fontSize: 14, color: 'var(--text-secondary)', marginBottom: 24 }}>
                  {t('signup.alreadyHave')} <Link to="/login" style={{ color: 'var(--accent-ink)', fontWeight: 700 }}>{t('signup.signIn')}</Link>
                </p>

                <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)', marginBottom: 8, display: 'block' }}>{t('signup.iAmA')}</label>
                <div style={{ display: 'flex', gap: 10, marginBottom: 20 }}>
                  {[
                    { id: 'patient', icon: IconHeart, title: t('signup.patient'), desc: t('signup.patientDesc') },
                    { id: 'doctor', icon: IconStethoscope, title: t('signup.doctor'), desc: t('signup.doctorDesc') },
                  ].map(r => (
                    <div
                      key={r.id}
                      onClick={() => setRole(r.id)}
                      style={{
                        flex: 1, padding: 16, border: `2px solid ${role === r.id ? 'var(--accent)' : 'var(--border)'}`,
                        borderRadius: 14, cursor: 'pointer', textAlign: 'center',
                        background: role === r.id ? 'var(--teal-light)' : 'var(--surface)', transition: 'all 0.2s',
                      }}
                    >
                      <IconChip icon={r.icon} tone={role === r.id ? 'accent' : 'neutral'} size={42} r={12} style={{ margin: '0 auto 8px' }} />
                      <div style={{ fontSize: 14, fontWeight: 700, color: role === r.id ? 'var(--accent-ink)' : 'var(--text)' }}>{r.title}</div>
                      <div style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 2 }}>{r.desc}</div>
                    </div>
                  ))}
                </div>

                {error && errorBox(error)}

                <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
                  <Input label={t('signup.fullName')} placeholder={t('signup.fullNamePlaceholder')} value={form.name} onChange={e => set('name', e.target.value)} />
                  <Input label={t('auth.emailLabel')} hint={t('signup.emailHint')} type="email" placeholder={t('common.emailPlaceholder')} value={form.email} onChange={e => set('email', e.target.value)} />
                  <Input label={t('signup.password')} type="password" placeholder={t('signup.passwordPlaceholder')} value={form.password} onChange={e => set('password', e.target.value)} />
                  <Input label={t('signup.confirmPassword')} type="password" placeholder={t('signup.confirmPlaceholder')} value={form.confirm} onChange={e => set('confirm', e.target.value)} />
                </div>

                <Button onClick={goToOtp} disabled={loading} full size="lg" style={{ marginTop: 24 }}>
                  {loading ? t('signup.sendingCode') : t('signup.continueArrow')}
                </Button>
              </>
            )}

            {step === 2 && (
              <>
                <button onClick={() => { setStep(1); setError(''); setInfo(''); setOtp(['', '', '', '', '', '']); }} style={{ display: 'flex', alignItems: 'center', gap: 6, background: 'none', border: 'none', cursor: 'pointer', color: 'var(--text-secondary)', fontSize: 13, padding: 0, marginBottom: 24, fontFamily: 'var(--font-sans)', fontWeight: 600 }}>
                  {t('signup.back')}
                </button>
                <IconChip icon={IconMail} tone="accent" size={52} r={14} iconSize={26} style={{ marginBottom: 16 }} />
                <h2 style={{ fontSize: 22, fontWeight: 800, marginBottom: 6 }}>{t('signup.verifyTitle')}</h2>
                <p style={{ fontSize: 14, color: 'var(--text-secondary)', lineHeight: 1.6, marginBottom: 20 }}>
                  {t('signup.codeSentTo')}<br /><strong style={{ color: 'var(--text)' }}>{form.email}</strong>
                </p>

                {info && (
                  <div style={{ background: 'var(--teal-light)', borderRadius: 10, padding: '10px 14px', marginBottom: 12 }}>
                    <span style={{ fontSize: 13, color: 'var(--accent-ink)' }}>{info}</span>
                  </div>
                )}
                {error && errorBox(error)}

                <div style={{ display: 'flex', gap: 8, justifyContent: 'center', marginBottom: 20 }}>
                  {otp.map((digit, idx) => (
                    <input
                      key={idx}
                      id={`signup-otp-${idx}`}
                      type="text"
                      inputMode="numeric"
                      maxLength={1}
                      value={digit}
                      onChange={e => handleOtpChange(idx, e.target.value)}
                      onKeyDown={e => handleOtpKeyDown(idx, e)}
                      style={{
                        width: 46, height: 54, border: `2px solid ${digit ? 'var(--accent)' : 'var(--border)'}`,
                        borderRadius: 12, fontSize: 22, fontWeight: 700, textAlign: 'center',
                        color: 'var(--text)', outline: 'none', transition: 'all 0.2s',
                        background: digit ? 'var(--teal-light)' : 'var(--surface-alt)',
                      }}
                    />
                  ))}
                </div>

                <Button onClick={handleVerify} disabled={loading || otp.join('').length !== 6} full size="lg">
                  {loading ? t('signup.creatingAccount') : t('signup.verifyCreate')}
                </Button>

                <div style={{ textAlign: 'center', marginTop: 16 }}>
                  <button onClick={handleResend} disabled={loading} style={{ background: 'none', border: 'none', color: 'var(--accent-ink)', fontSize: 13, fontWeight: 700, cursor: loading ? 'not-allowed' : 'pointer' }}>
                    {t('signup.didntGet')}
                  </button>
                </div>
              </>
            )}
          </div>
          <p style={{ textAlign: 'center', marginTop: 16, fontSize: 12, color: 'var(--text-muted)' }}>
            {t('signup.termsNote')}
          </p>
        </div>
      </div>

      <style>{`@media (max-width: 768px) { .auth-left-panel { display: none !important; } }`}</style>
    </div>
  );
}
