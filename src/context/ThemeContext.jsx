import { createContext, useContext, useEffect, useState, useCallback } from 'react';
import { useI18n } from '../i18n';
import { IconSun, IconMoon } from '../components/Icons';

const THEME_KEY = 'hridpindo.theme';
const SKIN_KEY = 'hridpindo.skin';
const ThemeContext = createContext(null);

/* Three calm palettes — each with a light + dark mode. Dot = the light accent. */
export const SKINS = [
  { id: 'daylight', name: 'Daylight', dot: '#2C8295' },
  { id: 'quiet', name: 'Quiet', dot: '#5B6BB5' },
  { id: 'hearth', name: 'Hearth', dot: '#C06A4E' },
];
const SKIN_IDS = SKINS.map(s => s.id);

function getInitialTheme() {
  if (typeof window === 'undefined') return 'light';
  const stored = window.localStorage.getItem(THEME_KEY);
  if (stored === 'light' || stored === 'dark') return stored;
  return window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

function getInitialSkin() {
  if (typeof window === 'undefined') return 'daylight';
  const stored = window.localStorage.getItem(SKIN_KEY);
  return SKIN_IDS.includes(stored) ? stored : 'daylight';
}

function applyTheme(theme) {
  if (typeof document === 'undefined') return;
  document.documentElement.dataset.theme = theme;
}

function applySkin(skin) {
  if (typeof document === 'undefined') return;
  document.documentElement.dataset.skin = skin;
}

export function ThemeProvider({ children }) {
  const [theme, setThemeState] = useState(getInitialTheme);
  const [skin, setSkinState] = useState(getInitialSkin);

  useEffect(() => { applyTheme(theme); }, [theme]);
  useEffect(() => { applySkin(skin); }, [skin]);

  const setTheme = useCallback((next) => {
    if (next !== 'light' && next !== 'dark') return;
    setThemeState(next);
    try { window.localStorage.setItem(THEME_KEY, next); } catch {}
  }, []);

  const toggleTheme = useCallback(() => {
    setThemeState(prev => {
      const next = prev === 'dark' ? 'light' : 'dark';
      try { window.localStorage.setItem(THEME_KEY, next); } catch {}
      return next;
    });
  }, []);

  const setSkin = useCallback((next) => {
    if (!SKIN_IDS.includes(next)) return;
    setSkinState(next);
    try { window.localStorage.setItem(SKIN_KEY, next); } catch {}
  }, []);

  return (
    <ThemeContext.Provider value={{ theme, setTheme, toggleTheme, skin, setSkin, skins: SKINS }}>
      {children}
    </ThemeContext.Provider>
  );
}

export function useTheme() {
  const ctx = useContext(ThemeContext);
  if (!ctx) throw new Error('useTheme must be used within ThemeProvider');
  return ctx;
}

export function ThemeToggle({ compact = false, style }) {
  const { theme, toggleTheme } = useTheme();
  const { t } = useI18n();
  const isDark = theme === 'dark';
  return (
    <button
      type="button"
      onClick={toggleTheme}
      aria-label={isDark ? t('common.switchToLight') : t('common.switchToDark')}
      title={isDark ? t('common.switchToLight') : t('common.switchToDark')}
      style={{
        display: 'inline-flex', alignItems: 'center', justifyContent: 'center', gap: 7,
        padding: compact ? '7px 11px' : '9px 14px',
        borderRadius: 999, border: '1px solid var(--border)',
        background: 'var(--surface)', color: 'var(--text-secondary)',
        fontSize: compact ? 12 : 12.5, fontWeight: 700, cursor: 'pointer',
        transition: 'all 0.15s', ...style,
      }}
    >
      {isDark ? <IconSun size={16} /> : <IconMoon size={16} />}
      {!compact && <span>{isDark ? t('common.lightMode') : t('common.darkMode')}</span>}
    </button>
  );
}

/* Three-palette picker — sits beside the light/dark toggle. */
export function SkinSwitcher({ style }) {
  const { skin, setSkin } = useTheme();
  return (
    <div
      role="radiogroup"
      aria-label="Color palette"
      style={{
        display: 'inline-flex', alignItems: 'center', gap: 6,
        padding: '6px 9px', borderRadius: 999,
        border: '1px solid var(--border)', background: 'var(--surface)', ...style,
      }}
    >
      {SKINS.map(s => {
        const on = s.id === skin;
        return (
          <button
            key={s.id}
            type="button"
            role="radio"
            aria-checked={on}
            aria-label={s.name}
            title={s.name}
            onClick={() => setSkin(s.id)}
            style={{
              width: 18, height: 18, padding: 0, borderRadius: 999, cursor: 'pointer',
              background: s.dot, border: 'none',
              boxShadow: on ? '0 0 0 2px var(--surface), 0 0 0 3.5px var(--accent)' : 'none',
              transition: 'box-shadow 0.15s, transform 0.15s',
              transform: on ? 'scale(1.05)' : 'scale(1)',
            }}
          />
        );
      })}
    </div>
  );
}
