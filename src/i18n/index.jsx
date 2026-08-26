import { createContext, useContext, useEffect, useState, useCallback } from 'react';
import { en } from './en';
import { bn } from './bn';

const DICTS = { en, bn };
const STORAGE_KEY = 'hridpindo.lang';

const I18nContext = createContext(null);

function pick(dict, key) {
  if (!dict) return undefined;
  const parts = key.split('.');
  let v = dict;
  for (const p of parts) {
    if (v == null) return undefined;
    v = v[p];
  }
  return v;
}

function interpolate(str, params) {
  if (!params) return str;
  return String(str).replace(/\{(\w+)\}/g, (_, k) => (params[k] != null ? String(params[k]) : `{${k}}`));
}

export function LanguageProvider({ children }) {
  const [lang, setLangState] = useState(() => {
    if (typeof window === 'undefined') return 'en';
    const stored = window.localStorage.getItem(STORAGE_KEY);
    if (stored === 'en' || stored === 'bn') return stored;
    const nav = (window.navigator?.language || '').toLowerCase();
    return nav.startsWith('bn') ? 'bn' : 'en';
  });

  const setLang = useCallback((next) => {
    if (next !== 'en' && next !== 'bn') return;
    setLangState(next);
    try { window.localStorage.setItem(STORAGE_KEY, next); } catch {}
    if (typeof document !== 'undefined') {
      document.documentElement.lang = next === 'bn' ? 'bn' : 'en';
    }
  }, []);

  useEffect(() => {
    if (typeof document !== 'undefined') {
      document.documentElement.lang = lang === 'bn' ? 'bn' : 'en';
    }
  }, [lang]);

  const t = useCallback((key, params) => {
    const dict = DICTS[lang] || DICTS.en;
    const val = pick(dict, key);
    if (val == null) {
      const fallback = pick(DICTS.en, key);
      if (fallback == null) return key;
      return interpolate(fallback, params);
    }
    return interpolate(val, params);
  }, [lang]);

  const fmtNum = useCallback((val) => formatNumber(val, lang), [lang]);
  const fmtDate = useCallback((input, opts) => formatDate(input, lang, opts), [lang]);

  return (
    <I18nContext.Provider value={{ lang, setLang, t, fmtNum, fmtDate }}>
      {children}
    </I18nContext.Provider>
  );
}

// ─────────────────────────────────────────────────────────────
// Number / date formatting
// ─────────────────────────────────────────────────────────────

const BANGLA_DIGITS = ['০','১','২','৩','৪','৫','৬','৭','৮','৯'];

export function toBanglaDigits(str) {
  return String(str).replace(/[0-9]/g, d => BANGLA_DIGITS[Number(d)]);
}

export function formatNumber(val, lang) {
  if (val == null || val === '') return '';
  const s = String(val);
  return lang === 'bn' ? toBanglaDigits(s) : s;
}

export function formatDate(input, lang, opts = {}) {
  if (!input) return '';
  const d = input instanceof Date ? input : new Date(input);
  if (isNaN(d.getTime())) return '';
  const locale = lang === 'bn' ? 'bn-BD' : 'en-US';
  // If caller passed time options, use toLocaleString so the time part renders.
  const hasTime = 'hour' in opts || 'minute' in opts || 'second' in opts || 'timeStyle' in opts;
  try {
    return hasTime ? d.toLocaleString(locale, opts) : d.toLocaleDateString(locale, opts);
  } catch {
    return hasTime ? d.toLocaleString('en-US', opts) : d.toLocaleDateString('en-US', opts);
  }
}

export function useI18n() {
  const ctx = useContext(I18nContext);
  if (!ctx) throw new Error('useI18n must be used inside LanguageProvider');
  return ctx;
}

export function useT() {
  return useI18n().t;
}

export function LanguageToggle({ compact = false, style }) {
  const { lang, setLang } = useI18n();
  const next = lang === 'en' ? 'bn' : 'en';
  const base = {
    display: 'inline-flex', alignItems: 'center', gap: 6,
    padding: compact ? '4px 10px' : '8px 14px',
    borderRadius: 999, border: '1px solid var(--border)',
    background: 'var(--surface)', color: 'var(--text-secondary)',
    fontSize: compact ? 11 : 12, fontWeight: 600, cursor: 'pointer',
    transition: 'all 0.15s',
  };
  return (
    <button
      type="button"
      onClick={() => setLang(next)}
      aria-label="Toggle language"
      title={next === 'bn' ? 'বাংলায় দেখুন' : 'View in English'}
      style={{ ...base, ...style }}
    >
      <span style={{ opacity: lang === 'en' ? 1 : 0.45 }}>EN</span>
      <span style={{ color: 'var(--border)' }}>|</span>
      <span style={{ opacity: lang === 'bn' ? 1 : 0.45 }}>বাং</span>
    </button>
  );
}
