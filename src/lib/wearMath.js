/**
 * Block 3.7 / Block 4 — the arithmetic behind the continuous-wear report.
 *
 * Pure functions, unit-tested, deliberately separate from the React component:
 * a plotting bug in a clinical report is a wrong number on a doctor's screen,
 * and "it looked right" is not verification (the lesson of IMPROVEMENTS C12).
 *
 * ⚠️ Everything here is DESCRIPTIVE. Nothing classifies, thresholds or judges —
 * BLOCK3_CONTINUOUS §6. Flags arrive from the server already carrying the rule
 * that produced them; this module only positions and scales them.
 */

/** One int16 LE per beat, milliseconds — the wear's full R-R series (§2.5).
 *  The intervals ARE the timestamps, so there is no time column to decode. */
export function decodeRrBlob(buffer) {
  const view = new DataView(buffer);
  const n = Math.floor(buffer.byteLength / 2);
  const out = new Array(n);
  for (let i = 0; i < n; i++) out[i] = view.getInt16(i * 2, true);
  return out;
}

/** Beat times by cumulative sum from the wear start — the reason no time
 *  column is stored in the first place. */
export function beatTimes(rrMs, startMs) {
  let acc = startMs;
  return rrMs.map((rr) => (acc += rr));
}

/**
 * Holter-style HR envelope: min / mean / max per epoch across the whole wear.
 *
 * Binned rather than drawn per-minute because an 18-hour wear is 1 080 points
 * and an SVG path with 1 080 nodes per series renders slowly and reads as noise.
 * The envelope is what a cardiologist actually looks at — the spread, not the
 * individual minute.
 */
export function hrEnvelope(rollups, epochMinutes = 15) {
  if (!rollups?.length) return [];
  const bins = new Map();
  for (const r of rollups) {
    const t = new Date(r.minute).getTime();
    const key = Math.floor(t / (epochMinutes * 60000)) * epochMinutes * 60000;
    const b = bins.get(key) || { t: key, min: Infinity, max: -Infinity, sum: 0, n: 0, quality: 0, qn: 0 };
    if (r.hr_min != null) b.min = Math.min(b.min, r.hr_min);
    if (r.hr_max != null) b.max = Math.max(b.max, r.hr_max);
    if (r.hr_mean != null) { b.sum += r.hr_mean; b.n += 1; }
    if (r.quality != null) { b.quality += r.quality; b.qn += 1; }
    bins.set(key, b);
  }
  return [...bins.values()]
    .filter((b) => b.n > 0)
    .sort((a, b) => a.t - b.t)
    .map((b) => ({
      t: b.t,
      min: Number.isFinite(b.min) ? b.min : null,
      max: Number.isFinite(b.max) ? b.max : null,
      mean: b.sum / b.n,
      quality: b.qn ? b.quality / b.qn : null,
    }));
}

/**
 * Poincaré scatter: RR_n against RR_n+1 (§5.5 — instantly readable to anyone
 * who does HRV). Downsampled by stride because 75 000 points is more than an
 * SVG or a reader can use; the shape is preserved because the sampling is
 * uniform over the series rather than over a region.
 */
export function poincarePoints(rrMs, maxPoints = 3000) {
  if (!rrMs || rrMs.length < 2) return [];
  const pairs = rrMs.length - 1;
  const stride = Math.max(1, Math.ceil(pairs / maxPoints));
  const out = [];
  for (let i = 0; i + 1 < rrMs.length; i += stride) out.push({ x: rrMs[i], y: rrMs[i + 1] });
  return out;
}

/**
 * SD1 / SD2 from the series itself, so the plot's ellipse and the number in
 * the table cannot disagree. Same definitions as the phone's Hrv.kt:
 * SD1 = RMSSD/√2, SD2 = √(2·SDNN² − SD1²).
 */
export function poincareSd(rrMs) {
  if (!rrMs || rrMs.length < 3) return null;
  const n = rrMs.length;
  const mean = rrMs.reduce((a, b) => a + b, 0) / n;
  const sdnn = Math.sqrt(rrMs.reduce((a, v) => a + (v - mean) ** 2, 0) / (n - 1));
  let sq = 0;
  for (let i = 1; i < n; i++) sq += (rrMs[i] - rrMs[i - 1]) ** 2;
  const rmssd = Math.sqrt(sq / (n - 1));
  const sd1 = rmssd / Math.SQRT2;
  const sd2 = Math.sqrt(Math.max(0, 2 * sdnn * sdnn - sd1 * sd1));
  return { sd1, sd2, sdnn, rmssd };
}

/** Tachogram points (R-R against time-of-day), downsampled for the SVG. */
export function tachogramPoints(rrMs, startMs, maxPoints = 1200) {
  if (!rrMs?.length) return [];
  const times = beatTimes(rrMs, startMs);
  const stride = Math.max(1, Math.ceil(rrMs.length / maxPoints));
  const out = [];
  for (let i = 0; i < rrMs.length; i += stride) out.push({ t: times[i], rr: rrMs[i] });
  return out;
}

/** Local hour of an instant — day/night shading and the nocturnal split. */
export function hourOf(ms) {
  return new Date(ms).getHours();
}

/** [startHour, endHour) with wrap, matching the phone's Diurnal.isNight. */
export function isNight(hour, startHour, endHour) {
  return startHour <= endHour
    ? hour >= startHour && hour < endHour
    : hour >= startHour || hour < endHour;
}

/**
 * Night bands for shading, as [startMs, endMs] pairs across the wear window.
 * Computed hour by hour so a wear crossing midnight shades correctly.
 */
export function nightBands(startMs, endMs, nightStart = 0, nightEnd = 6) {
  const bands = [];
  const HOUR = 3600000;
  let cur = null;
  for (let t = Math.floor(startMs / HOUR) * HOUR; t < endMs; t += HOUR) {
    const night = isNight(hourOf(t), nightStart, nightEnd);
    if (night && !cur) cur = { from: Math.max(t, startMs), to: t + HOUR };
    else if (night && cur) cur.to = t + HOUR;
    else if (!night && cur) { bands.push({ from: cur.from, to: Math.min(cur.to, endMs) }); cur = null; }
  }
  if (cur) bands.push({ from: cur.from, to: Math.min(cur.to, endMs) });
  return bands;
}

// ── ECG strip (§5.5 display conventions) ─────────────────────────────────

/**
 * The universal defaults a cardiologist expects: **25 mm/s** sweep, **10 mm/mV**
 * gain. We follow the display *conventions*; we do not claim conformance to any
 * standard — that is a regulatory word (§6).
 */
export const ECG_DEFAULTS = { mmPerSec: 25, mmPerMv: 10, pxPerMm: 4 };

/** Pixels per second at the chosen sweep speed. */
export function ecgPxPerSec({ mmPerSec, pxPerMm } = ECG_DEFAULTS) {
  return mmPerSec * pxPerMm;
}

/** Microvolts → pixel offset (positive µV deflects UP, hence the negation). */
export function ecgUvToPx(uv, { mmPerMv, pxPerMm } = ECG_DEFAULTS) {
  return -(uv / 1000) * mmPerMv * pxPerMm;
}

/**
 * The DC offset to subtract before drawing a strip.
 *
 * Raw ECG from the strap is not centred on zero: it carries a standing offset
 * that varies with electrode contact, and at 10 mm/mV a strip 40 mm tall can
 * only show ±2 mV. Drawn uncorrected, an offset trace leaves the viewport
 * entirely and paints over the rest of the report.
 *
 * The MEDIAN, not the mean: a handful of artefact spikes of several millivolts
 * would drag a mean far enough to push the real signal off-screen, which is the
 * failure this exists to prevent.
 *
 * Returns 0 for an empty window so the caller can subtract unconditionally.
 */
export function ecgBaseline(values) {
  if (!values || values.length === 0) return 0;
  const s = Array.from(values).sort((a, b) => a - b);
  const m = s.length >> 1;
  return s.length % 2 ? s[m] : (s[m - 1] + s[m]) / 2;
}

/**
 * How far, in millivolts, a window reaches beyond what the strip can display.
 * Zero when everything fits. Published rather than silently trimmed: a clipped
 * waveform that does not say it was clipped is a lie about the recording.
 */
export function ecgOverflowMv(values, heightMm = 40, opts = ECG_DEFAULTS) {
  if (!values || values.length === 0) return 0;
  const base = ecgBaseline(values);
  const limitMv = heightMm / 2 / opts.mmPerMv;
  let worst = 0;
  for (const uv of values) {
    const mv = Math.abs((uv - base) / 1000);
    if (mv > limitMv) worst = Math.max(worst, mv - limitMv);
  }
  return worst;
}

/**
 * The 1 mV calibration pulse that opens every strip. Its ABSENCE is the first
 * thing a cardiologist notices, so it is generated rather than optional:
 * 200 ms baseline, a 200 ms square 1 mV step, 200 ms baseline.
 */
export function calibrationPulse(opts = ECG_DEFAULTS) {
  const pxs = ecgPxPerSec(opts);
  const h = ecgUvToPx(1000, opts); // 1 mV
  const seg = 0.2 * pxs;
  return `M 0 0 L ${seg} 0 L ${seg} ${h} L ${seg * 2} ${h} L ${seg * 2} 0 L ${seg * 3} 0`;
}

/** ECG grid spacing in px: fine 1 mm = 0.04 s / 0.1 mV, bold 5 mm. */
export function ecgGrid(opts = ECG_DEFAULTS) {
  return { fine: opts.pxPerMm, bold: opts.pxPerMm * 5 };
}

/** 3-byte signed LE microvolts — the strap's own encoding, archived unchanged. */
export function decodeEcgChunk(buffer, headerBytes = 48) {
  const bytes = new Uint8Array(buffer);
  const n = Math.floor((bytes.length - headerBytes) / 3);
  if (n <= 0) return [];
  const out = new Array(n);
  let o = headerBytes;
  for (let i = 0; i < n; i++) {
    let v = bytes[o] | (bytes[o + 1] << 8) | (bytes[o + 2] << 16);
    if (v & 0x800000) v |= ~0xffffff; // sign-extend 24 → 32 bit
    out[i] = v;
    o += 3;
  }
  return out;
}

/** Time-of-day axis label. Never elapsed seconds — §5.5 is explicit. */
export function timeLabel(ms) {
  return new Date(ms).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}
