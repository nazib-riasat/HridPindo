/**
 * Scientific chart primitives — pure SVG, no charting library.
 *
 * ### Why hand-rolled
 * The one charting dependency this project ever carried (recharts) was pruned as
 * unused (IMPROVEMENTS F4). These are a few hundred lines, they theme correctly
 * because they use the same CSS variables as everything else, and they print.
 *
 * ### Colour
 * Series colours come from `--series-1..7`, the Okabe-Ito colourblind-safe set,
 * redefined per theme so a series keeps its hue in light and dark. Never encode
 * meaning in colour alone: every series carries a label, and the legend repeats
 * the colour beside the name.
 *
 * ### Conventions
 * Axes are labelled with units. Gridlines are behind the data. Nothing is drawn
 * outside the plot rectangle. A chart with no data says so rather than rendering
 * an empty frame, because an empty frame reads as "zero" and zero is a claim.
 */
import { useId, useMemo, useState } from 'react';

export const SERIES = [
  'var(--series-1)', 'var(--series-2)', 'var(--series-3)', 'var(--series-4)',
  'var(--series-5)', 'var(--series-6)', 'var(--series-7)',
];

const PAD = { l: 58, r: 18, t: 14, b: 40 };

function niceTicks(lo, hi, n = 5) {
  if (!(hi > lo)) return [lo];
  const raw = (hi - lo) / n;
  const mag = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * mag).find((v) => v >= raw) ?? mag * 10;
  const out = [];
  for (let v = Math.ceil(lo / step) * step; v <= hi + step * 0.001; v += step) out.push(+v.toFixed(6));
  return out.length ? out : [lo, hi];
}

function Frame({ title, subtitle, unit, children, legend, empty, height = 260 }) {
  return (
    <figure style={{
      margin: 0, background: 'var(--surface)', border: '1px solid var(--border)',
      borderRadius: 'var(--radius-lg, 12px)', padding: '14px 14px 8px',
    }}>
      <figcaption style={{ marginBottom: 8 }}>
        <div style={{ fontSize: 14, fontWeight: 700, color: 'var(--text)' }}>
          {title}
          {unit && (
            <span style={{ fontWeight: 600, fontSize: 11.5, color: 'var(--text-muted)', marginLeft: 6 }}>
              ({unit})
            </span>
          )}
        </div>
        {subtitle && (
          <div style={{ fontSize: 11.5, color: 'var(--text-muted)', marginTop: 2, lineHeight: 1.35 }}>
            {subtitle}
          </div>
        )}
      </figcaption>
      {legend?.length > 1 && (
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12, marginBottom: 6 }}>
          {legend.map((l, i) => (
            <span key={l} style={{
              display: 'inline-flex', alignItems: 'center', gap: 5, fontSize: 11.5,
              color: 'var(--text-secondary)', fontWeight: 600,
            }}>
              <span style={{
                width: 11, height: 11, borderRadius: 3, background: SERIES[i % SERIES.length],
                flex: '0 0 auto',
              }} />
              {l}
            </span>
          ))}
        </div>
      )}
      {empty
        ? <div style={{
            height, display: 'grid', placeItems: 'center', color: 'var(--text-muted)',
            fontSize: 12.5, textAlign: 'center', padding: '0 20px', lineHeight: 1.5,
          }}>{empty}</div>
        : <div style={{ overflowX: 'auto' }}>{children}</div>}
    </figure>
  );
}

/** Line / scatter over time or an index. `series` = [{ label, points: [{x,y}] }]. */
export function LineChart({ title, subtitle, unit, series = [], xLabel, xFormat, height = 260, showDots = true, area = false }) {
  const uid = useId();
  const [hover, setHover] = useState(null);
  const W = 720, H = height;

  const pts = series.flatMap((s) => s.points || []);
  const empty = pts.length === 0
    ? 'No data in this period. Nothing is drawn rather than showing an empty axis, because an empty chart reads as zero and zero is a claim.'
    : null;

  const { xs, ys, xTicks, yTicks } = useMemo(() => {
    if (!pts.length) return { xs: [0, 1], ys: [0, 1], xTicks: [], yTicks: [] };
    const xa = pts.map((p) => p.x), ya = pts.map((p) => p.y);
    let lo = Math.min(...ya), hi = Math.max(...ya);
    if (lo === hi) { lo -= 1; hi += 1; }
    const padY = (hi - lo) * 0.08;
    const yl = lo - padY, yh = hi + padY;
    return {
      xs: [Math.min(...xa), Math.max(...xa)],
      ys: [yl, yh],
      xTicks: niceTicks(Math.min(...xa), Math.max(...xa), 5),
      yTicks: niceTicks(yl, yh, 5),
    };
  }, [pts]);

  const px = (x) => PAD.l + ((x - xs[0]) / (xs[1] - xs[0] || 1)) * (W - PAD.l - PAD.r);
  const py = (y) => H - PAD.b - ((y - ys[0]) / (ys[1] - ys[0] || 1)) * (H - PAD.t - PAD.b);

  return (
    <Frame title={title} subtitle={subtitle} unit={unit} legend={series.map((s) => s.label)} empty={empty} height={height}>
      <svg viewBox={`0 0 ${W} ${H}`} width="100%" height={H} role="img" aria-label={title}>
        {yTicks.map((t) => (
          <g key={`y${t}`}>
            <line x1={PAD.l} y1={py(t)} x2={W - PAD.r} y2={py(t)} stroke="var(--grid-line)" strokeWidth="1" />
            <text x={PAD.l - 8} y={py(t) + 3.5} textAnchor="end" fontSize="10.5"
              fill="var(--text-muted)" fontFamily="var(--font-sans)">{t}</text>
          </g>
        ))}
        {xTicks.map((t) => (
          <text key={`x${t}`} x={px(t)} y={H - PAD.b + 16} textAnchor="middle" fontSize="10.5"
            fill="var(--text-muted)" fontFamily="var(--font-sans)">
            {xFormat ? xFormat(t) : t}
          </text>
        ))}
        <line x1={PAD.l} y1={H - PAD.b} x2={W - PAD.r} y2={H - PAD.b} stroke="var(--border-strong, var(--border))" strokeWidth="1.2" />
        <line x1={PAD.l} y1={PAD.t} x2={PAD.l} y2={H - PAD.b} stroke="var(--border-strong, var(--border))" strokeWidth="1.2" />
        {xLabel && (
          <text x={(PAD.l + W - PAD.r) / 2} y={H - 6} textAnchor="middle" fontSize="11"
            fill="var(--text-muted)" fontFamily="var(--font-sans)">{xLabel}</text>
        )}

        {series.map((s, si) => {
          const p = (s.points || []).slice().sort((a, b) => a.x - b.x);
          if (!p.length) return null;
          const colour = SERIES[si % SERIES.length];
          const path = p.map((q) => `${px(q.x)},${py(q.y)}`).join(' ');
          return (
            <g key={s.label}>
              {area && p.length > 1 && (
                <polygon
                  points={`${px(p[0].x)},${py(ys[0])} ${path} ${px(p[p.length - 1].x)},${py(ys[0])}`}
                  fill={colour} opacity="0.10" />
              )}
              <polyline points={path} fill="none" stroke={colour} strokeWidth="2.2"
                strokeLinejoin="round" strokeLinecap="round" />
              {showDots && p.length <= 90 && p.map((q, qi) => (
                <circle key={qi} cx={px(q.x)} cy={py(q.y)} r={hover === `${si}-${qi}` ? 5 : 3}
                  fill={colour} stroke="var(--surface)" strokeWidth="1.2"
                  onMouseEnter={() => setHover(`${si}-${qi}`)} onMouseLeave={() => setHover(null)}>
                  <title>{`${s.label}: ${q.y}${unit ? ` ${unit}` : ''}${q.note ? ` — ${q.note}` : ''}`}</title>
                </circle>
              ))}
            </g>
          );
        })}
      </svg>
    </Frame>
  );
}

/** Horizontal bars — adherence components, counts by category. */
export function BarChart({ title, subtitle, unit, bars = [], max, height, asPercent = false }) {
  const empty = bars.length === 0 ? 'Nothing to show for this patient yet.' : null;
  const top = max ?? Math.max(1, ...bars.map((b) => b.value ?? 0));
  const rowH = 34;
  const H = height ?? Math.max(90, bars.length * rowH + 26);
  const W = 720;
  const labelW = 150;

  return (
    <Frame title={title} subtitle={subtitle} unit={unit} empty={empty} height={H}>
      <svg viewBox={`0 0 ${W} ${H}`} width="100%" height={H} role="img" aria-label={title}>
        {bars.map((b, i) => {
          const y = 14 + i * rowH;
          const w = b.value == null ? 0 : (b.value / top) * (W - labelW - 90);
          const colour = b.colour ?? SERIES[i % SERIES.length];
          return (
            <g key={b.label}>
              <text x={labelW - 10} y={y + 15} textAnchor="end" fontSize="12"
                fill="var(--text-secondary)" fontFamily="var(--font-sans)" fontWeight="600">{b.label}</text>
              <rect x={labelW} y={y} width={W - labelW - 90} height={20} rx="4" fill="var(--grid-line)" />
              {b.value != null && <rect x={labelW} y={y} width={Math.max(2, w)} height={20} rx="4" fill={colour} />}
              <text x={labelW + Math.max(2, w) + 10} y={y + 15} fontSize="12" fontWeight="700"
                fill={b.value == null ? 'var(--text-muted)' : 'var(--text)'} fontFamily="var(--font-sans)">
                {b.value == null
                  ? 'not measurable'
                  : asPercent ? `${Math.round(b.value * 100)}%` : b.value}
              </text>
              {b.note && (
                <text x={labelW} y={y + 30} fontSize="10" fill="var(--text-muted)"
                  fontFamily="var(--font-sans)">{b.note}</text>
              )}
            </g>
          );
        })}
      </svg>
    </Frame>
  );
}

/** Minute-by-minute activity profile of one wear, with detected bouts shaded. */
export function ActivityProfile({ title, subtitle, minutes = [], bouts = [], height = 230 }) {
  const empty = minutes.length === 0 ? 'This wear carries no accelerometer minutes.' : null;
  const W = 720, H = height;
  const vals = minutes.map((m) => m.activity ?? 0);
  const hi = Math.max(0.02, ...vals);
  const px = (i) => PAD.l + (i / Math.max(1, minutes.length - 1)) * (W - PAD.l - PAD.r);
  const py = (v) => H - PAD.b - (v / hi) * (H - PAD.t - PAD.b);
  const yTicks = niceTicks(0, hi, 4);

  return (
    <Frame title={title} subtitle={subtitle} unit="g" empty={empty} height={H}>
      <svg viewBox={`0 0 ${W} ${H}`} width="100%" height={H} role="img" aria-label={title}>
        {bouts.map((b, i) => (
          <rect key={i} x={px(b.from)} y={PAD.t} width={Math.max(2, px(b.to) - px(b.from))}
            height={H - PAD.t - PAD.b} fill="var(--series-3)" opacity="0.13">
            <title>{b.label ?? 'detected bout'}</title>
          </rect>
        ))}
        {yTicks.map((t) => (
          <g key={t}>
            <line x1={PAD.l} y1={py(t)} x2={W - PAD.r} y2={py(t)} stroke="var(--grid-line)" strokeWidth="1" />
            <text x={PAD.l - 8} y={py(t) + 3.5} textAnchor="end" fontSize="10.5"
              fill="var(--text-muted)" fontFamily="var(--font-sans)">{t.toFixed(2)}</text>
          </g>
        ))}
        <polyline points={minutes.map((m, i) => `${px(i)},${py(m.activity ?? 0)}`).join(' ')}
          fill="none" stroke="var(--series-1)" strokeWidth="2" strokeLinejoin="round" />
        <line x1={PAD.l} y1={H - PAD.b} x2={W - PAD.r} y2={H - PAD.b} stroke="var(--border-strong, var(--border))" strokeWidth="1.2" />
        <line x1={PAD.l} y1={PAD.t} x2={PAD.l} y2={H - PAD.b} stroke="var(--border-strong, var(--border))" strokeWidth="1.2" />
        <text x={(PAD.l + W - PAD.r) / 2} y={H - 6} textAnchor="middle" fontSize="11"
          fill="var(--text-muted)" fontFamily="var(--font-sans)">minutes into the wear</text>
      </svg>
    </Frame>
  );
}
