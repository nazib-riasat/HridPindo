import { niceTicks, unionXLabels, xTickIndices, shortLabel } from '../lib/chartMath';

/* TrendChart — hand-rolled, theme-aware SVG chart for the AI chat.
   Renders a ChartSpec emitted by the gemini-chat agent's render_chart tool:
     { type: 'line'|'bar'|'scatter', title, y_label?, x_label?,
       series: [{ name, points: [{x, y}] }] }
   Same zero-dependency approach as Spark/Ring in components/UI.jsx.

   'line' and 'bar' treat x as a CATEGORY (a date label, usually), which is
   right for a trend over days. 'scatter' treats x as a NUMBER and gives it its
   own scaled axis — required for a Poincaré plot, where both axes are
   milliseconds and the shape of the cloud is the whole point. Plotting one of
   those on a categorical axis would space the beats evenly and destroy the
   very shape a clinician reads. */

const COLORS = ['var(--accent)', 'var(--danger)', 'var(--warning)', 'var(--success)', 'var(--accent-ink)'];

const W = 560, H = 280;
const PAD = { l: 48, r: 14, t: 12, b: 40 };

export default function TrendChart({ spec }) {
  const series = (spec?.series || []).filter(s => Array.isArray(s?.points) && s.points.length > 0);
  if (series.length === 0) return null;

  const isBar = spec?.type === 'bar';
  const isScatter = spec?.type === 'scatter';
  const labels = isScatter ? [] : unionXLabels(series);
  const xIndex = new Map(labels.map((x, i) => [x, i]));
  const n = labels.length;

  const allY = series.flatMap(s => s.points.map(p => Number(p.y))).filter(Number.isFinite);
  let yMin = Math.min(...allY), yMax = Math.max(...allY);
  if (isBar) yMin = Math.min(0, yMin); // bars grow from zero
  const ticks = niceTicks(yMin, yMax, 4);
  const lo = ticks[0], hi = ticks[ticks.length - 1], rng = hi - lo || 1;

  const plotW = W - PAD.l - PAD.r, plotH = H - PAD.t - PAD.b;
  const yPos = v => PAD.t + plotH - ((v - lo) / rng) * plotH;

  // Numeric x axis, scatter only. Built from the same niceTicks helper so the
  // two axes are labelled consistently.
  const allX = isScatter
    ? series.flatMap(s => s.points.map(p => Number(p.x))).filter(Number.isFinite)
    : [];
  const xTicks = isScatter ? niceTicks(Math.min(...allX), Math.max(...allX), 4) : [];
  const xLo = isScatter ? xTicks[0] : 0;
  const xRng = isScatter ? (xTicks[xTicks.length - 1] - xLo) || 1 : 1;

  const xPos = isScatter
    ? v => PAD.l + ((v - xLo) / xRng) * plotW
    : i => n === 1 ? PAD.l + plotW / 2 : PAD.l + (i / (n - 1)) * plotW;

  // Grouped bar geometry.
  const slotW = plotW / Math.max(n, 1);
  const groupW = slotW * 0.72;
  const barW = Math.max(2, groupW / series.length);

  const tickIdx = xTickIndices(n, 6);

  return (
    <div style={{ marginTop: 10, background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 12, padding: '12px 12px 6px' }}>
      <div style={{ fontSize: 13, fontWeight: 700, color: 'var(--text)', marginBottom: 2 }}>
        {spec.title}
        {spec.y_label && <span style={{ fontWeight: 600, fontSize: 11.5, color: 'var(--text-muted)', marginLeft: 6 }}>({spec.y_label})</span>}
      </div>
      {series.length > 1 && (
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12, margin: '4px 0 2px' }}>
          {series.map((s, i) => (
            <span key={i} style={{ display: 'inline-flex', alignItems: 'center', gap: 5, fontSize: 11.5, color: 'var(--text-secondary)', fontWeight: 600 }}>
              <span style={{ width: 10, height: 10, borderRadius: 3, background: COLORS[i % COLORS.length], display: 'inline-block' }} />
              {s.name}
            </span>
          ))}
        </div>
      )}
      <svg viewBox={`0 0 ${W} ${H}`} style={{ width: '100%', height: 'auto', display: 'block' }} role="img" aria-label={spec.title}>
        {/* horizontal gridlines + y labels */}
        {ticks.map((t, i) => (
          <g key={i}>
            <line x1={PAD.l} y1={yPos(t)} x2={W - PAD.r} y2={yPos(t)} stroke="var(--border)" strokeWidth="1" opacity={t === lo ? 1 : 0.6} />
            <text x={PAD.l - 7} y={yPos(t) + 3.5} textAnchor="end" fontSize="10" fill="var(--text-muted)" fontFamily="var(--font-sans)">
              {/* A scatter's axes usually share a unit (a Poincaré plot is ms
                  on both), so abbreviating one and not the other reads as two
                  different scales. Keep them literal there. */}
              {!isScatter && Math.abs(t) >= 1000 ? `${Math.round(t / 100) / 10}k` : t}
            </text>
          </g>
        ))}
        {/* x labels — numeric ticks for scatter, category labels otherwise */}
        {isScatter
          ? xTicks.map((tv, i) => (
              <text key={i} x={xPos(tv)} y={H - PAD.b + 16} textAnchor="middle" fontSize="10" fill="var(--text-muted)" fontFamily="var(--font-sans)">
                {tv}
              </text>
            ))
          : tickIdx.map(i => (
              <text key={i} x={xPos(i)} y={H - PAD.b + 16} textAnchor="middle" fontSize="10" fill="var(--text-muted)" fontFamily="var(--font-sans)">
                {shortLabel(labels[i])}
              </text>
            ))}
        {spec.x_label && (
          <text x={PAD.l + plotW / 2} y={H - 4} textAnchor="middle" fontSize="10.5" fill="var(--text-muted)" fontFamily="var(--font-sans)">
            {spec.x_label}
          </text>
        )}

        {isScatter
          ? series.map((s, si) => (
              <g key={si}>
                {s.points.map((p, pi) => {
                  const x = Number(p.x), y = Number(p.y);
                  if (!Number.isFinite(x) || !Number.isFinite(y)) return null;
                  // Small and semi-transparent on purpose: a Poincaré cloud is
                  // thousands of overlapping beats, and opaque dots would read
                  // as one solid blob instead of a density.
                  return (
                    <circle key={pi} cx={xPos(x)} cy={yPos(y)} r="1.8"
                      fill={COLORS[si % COLORS.length]} opacity="0.5" />
                  );
                })}
              </g>
            ))
          : isBar
          ? series.map((s, si) => (
              <g key={si}>
                {s.points.map((p, pi) => {
                  const i = xIndex.get(String(p.x));
                  if (i == null || !Number.isFinite(Number(p.y))) return null;
                  const cx = xPos(i) - groupW / 2 + si * barW;
                  const y0 = yPos(Math.max(0, lo)), y1 = yPos(Number(p.y));
                  return (
                    <rect key={pi} x={cx} y={Math.min(y0, y1)} width={barW - 1} height={Math.max(1.5, Math.abs(y0 - y1))}
                      rx="2" fill={COLORS[si % COLORS.length]} opacity="0.85">
                      <title>{`${s.name} · ${p.x}: ${p.y}`}</title>
                    </rect>
                  );
                })}
              </g>
            ))
          : series.map((s, si) => {
              const pts = s.points
                .map(p => ({ i: xIndex.get(String(p.x)), y: Number(p.y) }))
                .filter(p => p.i != null && Number.isFinite(p.y));
              const line = pts.map(p => `${xPos(p.i)},${yPos(p.y)}`).join(' ');
              const showDots = pts.length <= 40;
              return (
                <g key={si}>
                  {pts.length > 1 && (
                    <polyline points={line} fill="none" stroke={COLORS[si % COLORS.length]} strokeWidth="2.2"
                      strokeLinecap="round" strokeLinejoin="round" />
                  )}
                  {showDots && pts.map((p, pi) => (
                    <circle key={pi} cx={xPos(p.i)} cy={yPos(p.y)} r="3" fill={COLORS[si % COLORS.length]}>
                      <title>{`${s.name} · ${labels[p.i]}: ${p.y}`}</title>
                    </circle>
                  ))}
                </g>
              );
            })}
      </svg>
    </div>
  );
}
