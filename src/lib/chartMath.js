/* Pure math/layout helpers for TrendChart — kept dependency-free and
   separate from the component so they are unit-testable. */

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

// Round a rough step up to a "nice" 1/2/5×10ⁿ value.
export function niceStep(rough) {
  if (!Number.isFinite(rough) || rough <= 0) return 1;
  const pow = Math.pow(10, Math.floor(Math.log10(rough)));
  const r = rough / pow;
  const f = r <= 1 ? 1 : r <= 2 ? 2 : r <= 5 ? 5 : 10;
  return f * pow;
}

// Nice-rounded tick values spanning [min, max] (inclusive of padded bounds).
export function niceTicks(min, max, count = 4) {
  if (!Number.isFinite(min) || !Number.isFinite(max)) return [0, 1];
  if (min > max) [min, max] = [max, min];
  if (min === max) { min -= 1; max += 1; }
  const step = niceStep((max - min) / count);
  const lo = Math.floor(min / step) * step;
  const hi = Math.ceil(max / step) * step;
  const ticks = [];
  for (let v = lo; v <= hi + step / 2; v += step) ticks.push(Math.round(v * 1000) / 1000);
  return ticks;
}

// Ordered union of every series' x labels, preserving first-seen order.
export function unionXLabels(series) {
  const seen = new Set();
  const out = [];
  for (const s of series || []) {
    for (const p of s?.points || []) {
      const x = String(p?.x ?? '');
      if (!seen.has(x)) { seen.add(x); out.push(x); }
    }
  }
  return out;
}

// Which x indices get an axis label (first + last always included).
export function xTickIndices(n, maxTicks = 6) {
  if (n <= 0) return [];
  if (n <= maxTicks) return Array.from({ length: n }, (_, i) => i);
  const step = Math.ceil((n - 1) / (maxTicks - 1));
  const idx = [];
  for (let i = 0; i < n - 1; i += step) idx.push(i);
  idx.push(n - 1);
  return idx;
}

// "2026-06-25..." → "25 Jun"; other labels pass through (truncated).
export function shortLabel(x) {
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(String(x));
  if (m) {
    const mon = MONTHS[Number(m[2]) - 1];
    if (mon) return `${Number(m[3])} ${mon}`;
  }
  const s = String(x);
  return s.length > 11 ? `${s.slice(0, 10)}…` : s;
}
