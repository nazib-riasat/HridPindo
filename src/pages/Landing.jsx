import { Link } from 'react-router-dom';
import { useAuth } from '../context/AuthContext';
import { useEffect, useState } from 'react';
import { useT, LanguageToggle } from '../i18n';
import {
  HeartLogo, IconPulse, IconShield, IconVideo, IconActivity, IconPill, IconPhone,
  IconCheck, IconHome, IconChart, IconGlobe, IconLock,
} from '../components/Icons';

// Claims rule (plan §3.4): every line below describes only what is actually built.
const features = [
  { icon: IconPulse, tone: 'accent', title: 'Vitals Tracking From Home', desc: 'Log heart rate, blood pressure, SpO₂, glucose, and weight — plus camera-based resting heart rate on the Android app (wellness-grade).' },
  { icon: IconShield, tone: 'good', title: 'Guideline-Based Risk Screening', desc: 'Your cardiologist completes an AACVPR-style structured assessment that classifies risk as Low, Moderate, or High — transparent rules, never a black box.' },
  { icon: IconVideo, tone: 'accent', title: 'Telemedicine Consultations', desc: 'Book and join HD video calls with cardiologists directly in the app — no hospital visit needed.' },
  { icon: IconActivity, tone: 'good', title: 'Prescribed Exercise Plans', desc: 'Your doctor prescribes intensity by heart-rate reserve or Borg RPE; phone-based walk and movement tests track your functional progress.' },
  { icon: IconPill, tone: 'accent', title: 'Medication & Diet Plans', desc: 'See the medications and diet your care team prescribes, and log every dose — so your doctor can see how treatment is going.' },
  { icon: IconPhone, tone: 'alert', title: 'Automatic Safety Alerts', desc: 'A server-side alert engine watches your logged vitals and symptoms and routes graded alerts straight to your cardiologist.' },
];

const steps = [
  { num: '01', title: 'Sign Up & Set Your Profile', desc: 'Register as a patient or cardiologist and complete your health profile in under 2 minutes.' },
  { num: '02', title: 'Log Your Health Data', desc: 'Enter vitals and complete rehab tests using just your phone — camera-based heart rate, walk tests, and movement tests (wellness-grade).' },
  { num: '03', title: 'Your Doctor Builds Your Plan', desc: 'Your cardiologist screens your risk and prescribes exercise, medication, and diet — with AI drafting progress summaries they review.' },
  { num: '04', title: 'Recover With Confidence', desc: 'Follow daily tasks, attend virtual consultations, and track your progress — all from your phone.' },
];

const aboutCards = [
  { icon: IconHome, title: 'Remote-First', desc: 'No hospital visits required for routine monitoring.' },
  { icon: IconChart, title: 'AI-Assisted', desc: 'Gemini handles document OCR, the patient chatbot, and draft summaries your doctor approves — never clinical decisions.' },
  { icon: IconGlobe, title: 'South Asia Focus', desc: 'Built with South Asian cardiovascular data context.' },
  { icon: IconLock, title: 'Privacy-First', desc: 'Health data encrypted in transit and at rest; designed toward PDPO 2025 compliance.' },
];

const trust = [
  { icon: IconLock, label: 'Designed for PDPO 2025' },
  { icon: IconGlobe, label: 'Bengali Language Support' },
  { icon: IconCheck, label: 'Web & Android' },
];

const previewVitals = [
  { label: 'HEART RATE', value: '72', unit: 'bpm', bars: 4 },
  { label: 'BLOOD PRESSURE', value: '120/80', unit: 'mmHg', bars: 3 },
  { label: 'SpO₂', value: '98', unit: '%', bars: 5 },
  { label: 'WEIGHT', value: '75', unit: 'kg', bars: 3 },
];

const navLinkBtn = {
  display: 'inline-flex', alignItems: 'center', justifyContent: 'center', gap: 8,
  borderRadius: 13, padding: '10px 18px', fontSize: 14, fontWeight: 700, transition: 'all 0.18s',
};

export default function Landing() {
  const { user, profile } = useAuth();
  const t = useT();
  const [scrolled, setScrolled] = useState(false);

  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 20);
    window.addEventListener('scroll', onScroll);
    return () => window.removeEventListener('scroll', onScroll);
  }, []);

  const dashboardLink = profile?.role === 'doctor' ? '/doctor' : '/patient';

  return (
    <div className="appcontent" style={{ background: 'var(--bg)', minHeight: '100vh', color: 'var(--text)' }}>
      {/* Navbar */}
      <nav style={{
        position: 'fixed', top: 0, left: 0, right: 0, zIndex: 50,
        background: 'color-mix(in srgb, var(--surface) 88%, transparent)',
        backdropFilter: 'blur(12px)', WebkitBackdropFilter: 'blur(12px)',
        borderBottom: `1px solid ${scrolled ? 'var(--border)' : 'transparent'}`,
        boxShadow: scrolled ? 'var(--shadow-sm)' : 'none', transition: 'box-shadow 0.3s, border-color 0.3s',
      }}>
        <div style={{
          maxWidth: 1180, margin: '0 auto', padding: '0 24px',
          height: 70, display: 'flex', alignItems: 'center', justifyContent: 'space-between',
        }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <HeartLogo size={30} color="var(--teal)" />
            <span style={{ fontSize: 20, fontWeight: 700, letterSpacing: '-0.02em' }}>
              Hrid<span style={{ color: 'var(--teal)' }}>Pindo</span>
            </span>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 32 }} className="nav-desktop-links">
            <a href="#features" style={{ color: 'var(--text-secondary)', fontSize: 14, fontWeight: 600 }}>{t('landing.features')}</a>
            <a href="#how-it-works" style={{ color: 'var(--text-secondary)', fontSize: 14, fontWeight: 600 }}>{t('landing.howItWorks')}</a>
            <a href="#about" style={{ color: 'var(--text-secondary)', fontSize: 14, fontWeight: 600 }}>{t('landing.about')}</a>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
            <LanguageToggle compact />
            {user ? (
              <Link to={dashboardLink} style={{ ...navLinkBtn, background: 'linear-gradient(135deg, var(--teal), var(--green))', color: 'var(--on-accent)', boxShadow: 'var(--shadow-accent)' }}>
                {t('landing.dashboard')}
              </Link>
            ) : (
              <>
                <Link to="/login" style={{ ...navLinkBtn, background: 'transparent', color: 'var(--accent-ink)', border: '1.5px solid var(--border)' }}>{t('landing.login')}</Link>
                <Link to="/signup" style={{ ...navLinkBtn, background: 'linear-gradient(135deg, var(--teal), var(--green))', color: 'var(--on-accent)', boxShadow: 'var(--shadow-accent)' }}>{t('landing.getStarted')}</Link>
              </>
            )}
          </div>
        </div>
      </nav>

      {/* Hero */}
      <section style={{ paddingTop: 130, paddingBottom: 80, position: 'relative', overflow: 'hidden' }}>
        <div style={{ position: 'absolute', width: 500, height: 500, borderRadius: '50%', background: 'var(--teal)', top: -120, right: -120, filter: 'blur(90px)', opacity: 0.12, pointerEvents: 'none' }} />
        <div className="grid-hero" style={{ maxWidth: 1180, margin: '0 auto', padding: '0 24px' }}>
          <div>
            <div style={{ display: 'inline-flex', alignItems: 'center', gap: 8, background: 'var(--teal-light)', borderRadius: 100, padding: '7px 15px', marginBottom: 22 }}>
              <HeartLogo size={16} color="var(--teal)" />
              <span style={{ fontSize: 13, fontWeight: 700, color: 'var(--accent-ink)' }}>{t('landing.heroBadge')}</span>
            </div>
            <h1 style={{ fontFamily: 'var(--font-serif)', fontSize: 54, lineHeight: 1.08, marginBottom: 20 }}>
              {t('landing.heroTitle1')}<br /><span style={{ color: 'var(--teal)' }}>{t('landing.heroTitle2')}</span>
            </h1>
            <p style={{ fontSize: 18, color: 'var(--text-secondary)', lineHeight: 1.7, marginBottom: 34, maxWidth: 480 }}>
              {t('landing.heroSubtitle')}
            </p>
            <div style={{ display: 'flex', gap: 12, marginBottom: 40, flexWrap: 'wrap' }}>
              <Link to="/signup" style={{ ...navLinkBtn, padding: '15px 28px', fontSize: 15.5, background: 'linear-gradient(135deg, var(--teal), var(--green))', color: 'var(--on-accent)', boxShadow: 'var(--shadow-accent)' }}>{t('landing.ctaPatient')}</Link>
              <Link to="/login" style={{ ...navLinkBtn, padding: '15px 28px', fontSize: 15.5, background: 'transparent', color: 'var(--accent-ink)', border: '1.5px solid var(--border)' }}>{t('landing.ctaDoctor')}</Link>
            </div>
            <div style={{ display: 'flex', gap: 22, flexWrap: 'wrap' }}>
              {trust.map(({ icon: Icon, label }) => (
                <span key={label} style={{ display: 'inline-flex', alignItems: 'center', gap: 7, fontSize: 13.5, color: 'var(--text-secondary)', fontWeight: 600 }}>
                  <Icon size={16} style={{ color: 'var(--success)' }} /> {label}
                </span>
              ))}
            </div>
          </div>

          {/* Dashboard preview card */}
          <div style={{
            background: 'var(--surface)', borderRadius: 'var(--radius-xl)', border: '1px solid var(--border)',
            boxShadow: 'var(--shadow-lg)', padding: 24,
          }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 18 }}>
              <div>
                <div style={{ fontSize: 13, color: 'var(--text-muted)' }}>Good morning,</div>
                <div style={{ fontSize: 16, fontWeight: 800 }}>Rahim Uddin</div>
              </div>
              <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, background: 'var(--success-light)', color: 'var(--success)', borderRadius: 99, padding: '5px 11px', fontSize: 12, fontWeight: 700 }}>
                <span style={{ width: 6, height: 6, borderRadius: '50%', background: 'var(--success)' }} /> Up to date
              </span>
            </div>
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 11, marginBottom: 14 }}>
              {previewVitals.map(v => (
                <div key={v.label} style={{ background: 'var(--surface-alt)', borderRadius: 13, padding: '13px 15px' }}>
                  <div style={{ fontSize: 9.5, fontWeight: 700, color: 'var(--text-muted)', letterSpacing: 0.5, marginBottom: 5 }}>{v.label}</div>
                  <div><span style={{ fontSize: 21, fontWeight: 800 }}>{v.value}</span><span style={{ fontSize: 11, color: 'var(--text-muted)', marginLeft: 4 }}>{v.unit}</span></div>
                  <div style={{ display: 'flex', gap: 3, marginTop: 8 }}>
                    {[1, 2, 3, 4, 5].map(i => (
                      <div key={i} style={{ width: 15, height: 6, borderRadius: 3, background: i <= v.bars ? 'var(--teal)' : 'var(--sunk)' }} />
                    ))}
                  </div>
                </div>
              ))}
            </div>
            <div style={{ display: 'flex', alignItems: 'center', gap: 12, background: 'var(--teal-light)', borderRadius: 13, padding: '13px 15px' }}>
              <div style={{ width: 38, height: 38, borderRadius: 11, background: 'var(--success-light)', color: 'var(--success)', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
                <IconShield size={20} />
              </div>
              <div style={{ flex: 1 }}>
                <div style={{ fontSize: 11.5, color: 'var(--text-secondary)' }}>Risk Profile</div>
                <div style={{ fontSize: 15, fontWeight: 800, color: 'var(--success)' }}>Low — Stable</div>
              </div>
              <HeartLogo size={26} color="var(--teal)" />
            </div>
          </div>
        </div>
      </section>

      {/* Stats */}
      <section style={{ background: 'linear-gradient(135deg, var(--teal), var(--green))' }}>
        <div className="grid-4" style={{ maxWidth: 1180, margin: '0 auto', padding: '44px 24px' }}>
          {[
            { value: '16+', label: 'Platform Features' },
            { value: '6', label: 'Phone-Based Rehab Tests' },
            { value: 'EN · বাং', label: 'Fully Bilingual' },
            { value: '10', label: 'Always-On Safety Rules' },
          ].map(s => (
            <div key={s.label} style={{ textAlign: 'center' }}>
              <div style={{ fontSize: 36, fontWeight: 800, color: 'var(--on-accent)', fontFamily: 'var(--font-serif)' }}>{s.value}</div>
              <div style={{ fontSize: 13.5, color: 'var(--on-accent)', opacity: 0.82, marginTop: 4 }}>{s.label}</div>
            </div>
          ))}
        </div>
      </section>

      {/* Features */}
      <section id="features" style={{ padding: '90px 24px' }}>
        <div style={{ maxWidth: 1180, margin: '0 auto' }}>
          <div style={{ textAlign: 'center', marginBottom: 52 }}>
            <h2 style={{ fontFamily: 'var(--font-serif)', fontSize: 40, marginBottom: 12 }}>{t('landing.featuresTitle')}</h2>
            <p style={{ fontSize: 16, color: 'var(--text-secondary)', maxWidth: 520, margin: '0 auto' }}>{t('landing.featuresSubtitle')}</p>
          </div>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(320px, 1fr))', gap: 18 }}>
            {features.map(f => {
              const [bg, fg] = ({ accent: ['var(--teal-light)', 'var(--accent-ink)'], good: ['var(--success-light)', 'var(--success)'], alert: ['var(--danger-light)', 'var(--danger)'] })[f.tone];
              const Icon = f.icon;
              return (
                <div key={f.title} style={{
                  background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 'var(--radius-xl)',
                  padding: 26, boxShadow: 'var(--shadow-sm)',
                }}>
                  <div style={{ width: 48, height: 48, borderRadius: 14, background: bg, color: fg, display: 'flex', alignItems: 'center', justifyContent: 'center', marginBottom: 16 }}>
                    <Icon size={26} />
                  </div>
                  <div style={{ fontSize: 16.5, fontWeight: 800, marginBottom: 8 }}>{f.title}</div>
                  <div style={{ fontSize: 14, color: 'var(--text-secondary)', lineHeight: 1.6 }}>{f.desc}</div>
                </div>
              );
            })}
          </div>
        </div>
      </section>

      {/* How it works */}
      <section id="how-it-works" style={{ padding: '90px 24px', background: 'var(--surface)', borderTop: '1px solid var(--border)', borderBottom: '1px solid var(--border)' }}>
        <div style={{ maxWidth: 1180, margin: '0 auto' }}>
          <div style={{ textAlign: 'center', marginBottom: 52 }}>
            <h2 style={{ fontFamily: 'var(--font-serif)', fontSize: 40, marginBottom: 12 }}>{t('landing.stepsTitle')}</h2>
            <p style={{ fontSize: 16, color: 'var(--text-secondary)' }}>{t('landing.stepsSubtitle')}</p>
          </div>
          <div className="grid-4">
            {steps.map(s => (
              <div key={s.num} style={{ textAlign: 'center' }}>
                <div style={{
                  width: 54, height: 54, borderRadius: 16, background: 'var(--teal-light)', color: 'var(--accent-ink)',
                  display: 'flex', alignItems: 'center', justifyContent: 'center', margin: '0 auto 16px', fontSize: 16, fontWeight: 800,
                }}>{s.num}</div>
                <div style={{ fontSize: 15.5, fontWeight: 800, marginBottom: 8 }}>{s.title}</div>
                <div style={{ fontSize: 13.5, color: 'var(--text-secondary)', lineHeight: 1.6 }}>{s.desc}</div>
              </div>
            ))}
          </div>
        </div>
      </section>

      {/* About */}
      <section id="about" style={{ padding: '90px 24px' }}>
        <div className="grid-hero" style={{ maxWidth: 1180, margin: '0 auto' }}>
          <div>
            <h2 style={{ fontFamily: 'var(--font-serif)', fontSize: 40, lineHeight: 1.2, marginBottom: 16 }}>
              {t('landing.aboutTitle1')}<br /><span style={{ color: 'var(--teal)' }}>{t('landing.aboutTitle2')}</span>
            </h2>
            <p style={{ fontSize: 16, color: 'var(--text-secondary)', lineHeight: 1.75, marginBottom: 20 }}>{t('landing.aboutPara1')}</p>
            <p style={{ fontSize: 16, color: 'var(--text-secondary)', lineHeight: 1.75 }}>{t('landing.aboutPara2')}</p>
          </div>
          <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 16 }}>
            {aboutCards.map(c => {
              const Icon = c.icon;
              return (
                <div key={c.title} style={{ background: 'var(--surface)', borderRadius: 'var(--radius-lg)', padding: 20, border: '1px solid var(--border)', boxShadow: 'var(--shadow-sm)' }}>
                  <div style={{ width: 42, height: 42, borderRadius: 12, background: 'var(--teal-light)', color: 'var(--accent-ink)', display: 'flex', alignItems: 'center', justifyContent: 'center', marginBottom: 12 }}>
                    <Icon size={22} />
                  </div>
                  <div style={{ fontSize: 14.5, fontWeight: 800, marginBottom: 6 }}>{c.title}</div>
                  <div style={{ fontSize: 13, color: 'var(--text-secondary)', lineHeight: 1.6 }}>{c.desc}</div>
                </div>
              );
            })}
          </div>
        </div>
      </section>

      {/* CTA */}
      <section style={{ padding: '0 24px 90px' }}>
        <div style={{
          maxWidth: 1180, margin: '0 auto', borderRadius: 24, padding: '60px 32px', textAlign: 'center',
          background: 'linear-gradient(135deg, var(--teal), var(--green))', position: 'relative', overflow: 'hidden',
        }}>
          <HeartLogo size={48} color="var(--on-accent)" />
          <h2 style={{ fontFamily: 'var(--font-serif)', fontSize: 40, color: 'var(--on-accent)', margin: '16px 0 14px', lineHeight: 1.15 }}>
            {t('landing.finalCtaTitle1')}<br />{t('landing.finalCtaTitle2')}
          </h2>
          <p style={{ fontSize: 17, color: 'var(--on-accent)', opacity: 0.85, marginBottom: 32, lineHeight: 1.7, maxWidth: 520, marginLeft: 'auto', marginRight: 'auto' }}>
            {t('landing.finalCtaSubtitle')}
          </p>
          <div style={{ display: 'flex', gap: 12, justifyContent: 'center', flexWrap: 'wrap' }}>
            <Link to="/signup" style={{ ...navLinkBtn, padding: '15px 30px', fontSize: 15.5, background: 'var(--surface)', color: 'var(--accent-ink)' }}>{t('landing.ctaSignupPatient')}</Link>
            <Link to="/signup" style={{ ...navLinkBtn, padding: '15px 30px', fontSize: 15.5, background: 'rgba(255,255,255,0.15)', color: 'var(--on-accent)', border: '1.5px solid rgba(255,255,255,0.45)' }}>{t('landing.ctaSignupDoctor')}</Link>
          </div>
        </div>
      </section>

      {/* Footer */}
      <footer style={{ padding: '0 24px 56px', textAlign: 'center' }}>
        <div style={{ display: 'inline-flex', alignItems: 'center', gap: 8, marginBottom: 12 }}>
          <HeartLogo size={24} color="var(--teal)" beat={false} />
          <span style={{ fontWeight: 700, fontSize: 17 }}>Hrid<span style={{ color: 'var(--teal)' }}>Pindo</span></span>
        </div>
        <p style={{ color: 'var(--text-muted)', fontSize: 13 }}>{t('landing.footer')}</p>
      </footer>

      <style>{`
        @media (max-width: 768px) {
          .nav-desktop-links { display: none !important; }
        }
      `}</style>
    </div>
  );
}
