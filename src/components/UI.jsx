import { useState } from 'react';

/* ═══════════════════════════════════════════════════════════
   Shared UI primitives — calm-clinical (LocoHeartSync) treatments.
   All colors come from semantic CSS vars so light/dark both hold up.
   Tone helper maps a semantic tone → [soft background, ink/foreground].
   ═══════════════════════════════════════════════════════════ */
export const TONES = {
  accent:  ['var(--teal-light)', 'var(--accent-ink)'],
  good:    ['var(--success-light)', 'var(--success)'],
  warn:    ['var(--warning-light)', 'var(--warning)'],
  alert:   ['var(--danger-light)', 'var(--danger)'],
  neutral: ['var(--surface-alt)', 'var(--text-secondary)'],
};

/* ═══════ Button ═══════ */
export function Button({ children, variant = 'primary', size = 'md', icon: Icon, full, disabled, onClick, style, type = 'button', ...props }) {
  const base = {
    display: 'inline-flex', alignItems: 'center', justifyContent: 'center', gap: 8,
    fontFamily: 'var(--font-sans)', fontWeight: 700, cursor: disabled ? 'not-allowed' : 'pointer',
    border: '1px solid transparent', borderRadius: 13, transition: 'all 0.18s',
    whiteSpace: 'nowrap', width: full ? '100%' : 'auto', opacity: disabled ? 0.55 : 1,
  };
  const sizes = {
    sm: { padding: '9px 15px', fontSize: 13.5, ic: 18 },
    md: { padding: '12px 20px', fontSize: 14.5, ic: 20 },
    lg: { padding: '15px 26px', fontSize: 15.5, ic: 22 },
  };
  const variants = {
    primary: { background: 'var(--accent)', color: 'var(--on-accent)', boxShadow: 'var(--shadow-accent)' },
    soft: { background: 'var(--teal-light)', color: 'var(--accent-ink)' },
    outline: { background: 'transparent', color: 'var(--accent-ink)', border: '1.5px solid var(--border)' },
    ghost: { background: 'transparent', color: 'var(--text-secondary)' },
    danger: { background: 'var(--danger)', color: '#fff' },
    white: { background: 'var(--surface)', color: 'var(--accent-ink)' },
  };
  const sz = sizes[size] || sizes.md;
  return (
    <button
      type={type}
      disabled={disabled}
      onClick={onClick}
      style={{ ...base, padding: sz.padding, fontSize: sz.fontSize, ...variants[variant], ...style }}
      {...props}
    >
      {Icon && <Icon size={sz.ic} sw={2.3} />}
      {children}
    </button>
  );
}

/* ═══════ Input (filled) ═══════ */
export function Input({ label, error, hint, type = 'text', style, containerStyle, ...props }) {
  const [showPw, setShowPw] = useState(false);
  const isPassword = type === 'password';

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 7, ...containerStyle }}>
      {label && (
        <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>
          {label}
          {hint && <span style={{ fontWeight: 500, color: 'var(--text-muted)', marginLeft: 6, fontSize: 12 }}>{hint}</span>}
        </label>
      )}
      <div style={{ position: 'relative' }}>
        <input
          type={isPassword && showPw ? 'text' : type}
          style={{
            width: '100%', padding: '12px 14px', paddingRight: isPassword ? 60 : 14,
            border: `1.5px solid ${error ? 'var(--danger)' : 'var(--border)'}`,
            borderRadius: 'var(--radius-md)', fontSize: 15, color: 'var(--text)',
            background: 'var(--surface-alt)', outline: 'none', transition: 'border-color 0.15s, box-shadow 0.15s',
            ...style,
          }}
          onFocus={e => { if (!error) e.target.style.borderColor = 'var(--teal)'; e.target.style.boxShadow = '0 0 0 3px rgba(13,124,124,0.14)'; }}
          onBlur={e => { e.target.style.borderColor = error ? 'var(--danger)' : 'var(--border)'; e.target.style.boxShadow = 'none'; }}
          {...props}
        />
        {isPassword && (
          <button
            type="button"
            onClick={() => setShowPw(!showPw)}
            style={{ position: 'absolute', right: 12, top: '50%', transform: 'translateY(-50%)', background: 'none', border: 'none', cursor: 'pointer', color: 'var(--accent-ink)', padding: 0, fontSize: 12.5, fontWeight: 700, fontFamily: 'var(--font-sans)' }}
          >
            {showPw ? 'Hide' : 'Show'}
          </button>
        )}
      </div>
      {error && <span style={{ fontSize: 12, color: 'var(--danger)' }}>{error}</span>}
    </div>
  );
}

/* ═══════ Select (filled) ═══════ */
export function Select({ label, options = [], style, ...props }) {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 7 }}>
      {label && <label style={{ fontSize: 13, fontWeight: 600, color: 'var(--label)' }}>{label}</label>}
      <select
        style={{
          width: '100%', padding: '12px 14px', border: '1.5px solid var(--border)',
          borderRadius: 'var(--radius-md)', fontSize: 14, color: 'var(--text)',
          background: 'var(--surface-alt)', outline: 'none', cursor: 'pointer', ...style,
        }}
        {...props}
      >
        {options.map(o => (
          <option key={o.value} value={o.value}>{o.label}</option>
        ))}
      </select>
    </div>
  );
}

/* ═══════ Card ═══════ */
export function Card({ children, style, hover, onClick, pad = 22, ...props }) {
  const [hovered, setHovered] = useState(false);
  return (
    <div
      onClick={onClick}
      onMouseEnter={() => setHovered(true)}
      onMouseLeave={() => setHovered(false)}
      style={{
        background: 'var(--surface)', borderRadius: 'var(--radius-xl)',
        border: '1px solid var(--border)', padding: pad,
        boxShadow: hover && hovered ? 'var(--shadow-lg)' : 'var(--shadow-sm)',
        transform: hover && hovered ? 'translateY(-2px)' : 'none',
        transition: 'transform 0.2s, box-shadow 0.2s', cursor: onClick ? 'pointer' : 'default',
        ...style,
      }}
      {...props}
    >
      {children}
    </div>
  );
}

/* ═══════ Badge ═══════
   Back-compat `color` API (teal/green/red/yellow/gray) plus the new `tone`
   API (accent/good/warn/alert/neutral). */
export function Badge({ children, color, tone, style }) {
  const colorToTone = { teal: 'accent', green: 'good', red: 'alert', yellow: 'warn', gray: 'neutral' };
  const t = tone || colorToTone[color] || 'accent';
  const [bg, fg] = TONES[t] || TONES.accent;
  return (
    <span style={{
      display: 'inline-flex', alignItems: 'center', gap: 5,
      padding: '4px 11px', borderRadius: 'var(--radius-full)',
      fontSize: 12, fontWeight: 700, background: bg, color: fg, ...style,
    }}>
      {children}
    </span>
  );
}

/* ═══════ Icon chip — rounded-square tinted icon container ═══════ */
export function IconChip({ icon: Icon, tone = 'accent', size = 42, r = 13, iconSize, style }) {
  const [bg, fg] = TONES[tone] || TONES.accent;
  return (
    <div style={{
      width: size, height: size, borderRadius: r, background: bg, color: fg, flexShrink: 0,
      display: 'flex', alignItems: 'center', justifyContent: 'center', ...style,
    }}>
      {Icon && <Icon size={iconSize || Math.round(size * 0.52)} />}
    </div>
  );
}

/* ═══════ Progress Bar ═══════ */
export function ProgressBar({ value = 0, color, height = 8, style }) {
  return (
    <div style={{ width: '100%', height, background: 'var(--sunk)', borderRadius: 99, overflow: 'hidden', ...style }}>
      <div style={{ width: `${Math.min(100, Math.max(0, value))}%`, height: '100%', background: color || 'var(--teal)', borderRadius: 99, transition: 'width 0.5s ease' }} />
    </div>
  );
}

/* ═══════ Ring — circular progress ═══════ */
export function Ring({ pct = 0, size = 132, stroke = 11, color = 'var(--teal)', track = 'var(--sunk)', style }) {
  const r = (size - stroke) / 2, circ = 2 * Math.PI * r;
  return (
    <svg width={size} height={size} viewBox={`0 0 ${size} ${size}`} style={{ transform: 'rotate(-90deg)', ...style }}>
      <circle cx={size / 2} cy={size / 2} r={r} fill="none" stroke={track} strokeWidth={stroke} />
      <circle cx={size / 2} cy={size / 2} r={r} fill="none" stroke={color} strokeWidth={stroke}
        strokeDasharray={circ} strokeDashoffset={circ * (1 - Math.min(100, Math.max(0, pct)) / 100)} strokeLinecap="round"
        style={{ transition: 'stroke-dashoffset 0.6s ease' }} />
    </svg>
  );
}

/* ═══════ Spark — tiny sparkline ═══════ */
export function Spark({ pts = [], color = 'var(--teal)', w = 100, h = 32, fill = false }) {
  if (!pts.length) return null;
  const max = Math.max(...pts), min = Math.min(...pts), rng = max - min || 1;
  const xy = pts.map((p, i) => [(i / (pts.length - 1 || 1)) * w, h - ((p - min) / rng) * (h - 7) - 4]);
  const line = xy.map(p => p.join(',')).join(' ');
  const area = `${xy[0][0]},${h} ${line} ${xy[xy.length - 1][0]},${h}`;
  return (
    <svg width={w} height={h} viewBox={`0 0 ${w} ${h}`} style={{ display: 'block', overflow: 'visible' }}>
      {fill && <polygon points={area} fill={color} opacity="0.12" />}
      <polyline points={line} fill="none" stroke={color} strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round" opacity="0.9" />
    </svg>
  );
}

/* ═══════ Segmented tabs ═══════ */
export function SegTabs({ tabs = [], active, onChange, size = 'md', style }) {
  const pad = size === 'sm' ? '7px 14px' : '9px 18px';
  const fs = size === 'sm' ? 13 : 14;
  return (
    <div style={{ display: 'inline-flex', background: 'var(--sunk)', borderRadius: 12, padding: 4, gap: 2, ...style }}>
      {tabs.map(tb => {
        const on = tb.id === active;
        const Icon = tb.icon;
        return (
          <button key={tb.id} onClick={() => onChange && onChange(tb.id)} style={{
            display: 'inline-flex', alignItems: 'center', gap: 7, padding: pad, borderRadius: 9, border: 'none',
            fontFamily: 'var(--font-sans)', fontSize: fs, fontWeight: 700, cursor: 'pointer',
            background: on ? 'var(--surface)' : 'transparent', color: on ? 'var(--text)' : 'var(--text-secondary)',
            boxShadow: on ? '0 1px 3px rgba(0,0,0,0.12)' : 'none', transition: 'all 0.15s',
          }}>
            {Icon && <Icon size={17} />}{tb.label}
          </button>
        );
      })}
    </div>
  );
}

/* ═══════ Page header ═══════ */
export function PageHead({ eyebrow, title, children, serif = false, style }) {
  return (
    <div style={{ display: 'flex', alignItems: 'flex-end', justifyContent: 'space-between', gap: 16, flexWrap: 'wrap', marginBottom: 22, ...style }}>
      <div>
        {eyebrow && <div style={{ fontSize: 14, color: 'var(--text-secondary)', fontWeight: 600, marginBottom: 4 }}>{eyebrow}</div>}
        <h1 style={{ fontSize: 26, fontWeight: 800, letterSpacing: '-0.02em', color: 'var(--text)', fontFamily: serif ? 'var(--font-serif)' : 'var(--font-sans)' }}>{title}</h1>
      </div>
      {children && <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap' }}>{children}</div>}
    </div>
  );
}

/* ═══════ Avatar ═══════ */
export function Avatar({ name = '', size = 42, color, tone = 'accent', style }) {
  const [toneBg, toneFg] = TONES[tone] || TONES.accent;
  const initials = name.split(' ').map(n => n[0]).join('').toUpperCase().slice(0, 2);
  const bg = color || toneBg;
  const textColor = color ? 'var(--on-accent)' : toneFg;
  return (
    <div style={{
      width: size, height: size, borderRadius: Math.round(size * 0.3),
      background: bg, color: textColor,
      display: 'flex', alignItems: 'center', justifyContent: 'center',
      fontWeight: 700, fontSize: size * 0.34, flexShrink: 0, ...style,
    }}>
      {initials}
    </div>
  );
}

/* ═══════ Empty State ═══════ */
export function EmptyState({ icon, title, description }) {
  return (
    <div style={{ textAlign: 'center', padding: '60px 24px' }}>
      {icon && (
        <div style={{ display: 'inline-flex', marginBottom: 16, color: 'var(--text-muted)', fontSize: 44 }}>
          {typeof icon === 'string' ? icon : icon}
        </div>
      )}
      <h3 style={{ fontSize: 18, fontWeight: 800, color: 'var(--text)', marginBottom: 8 }}>{title}</h3>
      <p style={{ fontSize: 14, color: 'var(--text-secondary)', maxWidth: 320, margin: '0 auto', lineHeight: 1.55 }}>{description}</p>
    </div>
  );
}

/* ═══════ Modal ═══════ */
export function Modal({ open, onClose, title, children, width = 480 }) {
  if (!open) return null;
  return (
    <div
      onClick={onClose}
      style={{
        position: 'fixed', inset: 0, zIndex: 1000,
        background: 'rgba(8,14,18,0.55)', backdropFilter: 'blur(5px)',
        display: 'flex', alignItems: 'center', justifyContent: 'center',
        padding: 24, animation: 'fadeIn 0.2s ease',
      }}
    >
      <style>{`@keyframes fadeIn { from { opacity: 0; } to { opacity: 1; } }`}</style>
      <div
        onClick={e => e.stopPropagation()}
        style={{
          background: 'var(--surface)', borderRadius: 'var(--radius-xl)',
          border: '1px solid var(--border)',
          width: '100%', maxWidth: width, maxHeight: '90vh',
          overflow: 'auto', boxShadow: 'var(--shadow-lg)',
        }}
      >
        {title && (
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', padding: '20px 24px', borderBottom: '1px solid var(--border)' }}>
            <h3 style={{ fontSize: 18, fontWeight: 800, color: 'var(--text)' }}>{title}</h3>
            <button onClick={onClose} aria-label="Close" style={{ width: 36, height: 36, borderRadius: 10, border: '1px solid var(--border)', background: 'var(--surface-alt)', color: 'var(--text-secondary)', cursor: 'pointer', fontSize: 16, display: 'flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0 }}>✕</button>
          </div>
        )}
        <div style={{ padding: 24 }}>{children}</div>
      </div>
    </div>
  );
}

/**
 * Section panel used across the doctor's patient panes. Lived as a private
 * helper inside DoctorPatientActions until ProgrammePane needed it too;
 * duplicating a styled component is how two surfaces quietly drift apart.
 */
export function Panel({ title, right, children }) {
  return (
    <div style={{ padding: 14, borderRadius: 14, border: '1px solid var(--border)', background: 'var(--bg-subtle)' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 10 }}>
        <div style={{ fontSize: 11, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4 }}>{title}</div>
        {right && <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>{right}</div>}
      </div>
      {children}
    </div>
  );
}

export function EmptyText({ text }) {
  return <div style={{ fontSize: 13, color: 'var(--text-muted)', textAlign: 'center', padding: '12px 0' }}>{text}</div>;
}
