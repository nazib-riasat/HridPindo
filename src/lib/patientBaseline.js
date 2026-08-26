/**
 * What is normal **for this patient**, learned from their own history.
 *
 * **Mirrors `PatientBaseline.kt`.** The Kotlin runs on the phone, this on the
 * clinician's screen, and the two must agree — same arrangement as
 * `adherence.js` / `Adherence.kt` and `riskEvidence.js` / `RiskEvidence.kt`.
 *
 * ### What it is for
 * Every other comparison in this product happens *within* one session: movement
 * is judged against that wear's quiet minutes, effort against that wear's
 * resting rate. Correct, but it means each wear starts from nothing and the
 * system can never say *"that was unusually hard for him."* This holds a rolling
 * per-patient reference so it can.
 *
 * ### A statistical statement, never a clinical one
 * "Unusual for this patient" describes their distribution, not their heart.
 * Nothing here is a cut-point in the rule #1 sense: no value is called high,
 * low, abnormal or dangerous, and the deviation threshold is a statistical
 * convention carried with every result.
 *
 * Median and MAD rather than mean and SD, because a rehab history is short and
 * contains real outliers — the day someone overreached, the wear that ended when
 * the strap slipped. One bad session must not redefine normal.
 */

export const DEPARTURE = { ABOVE: 'above_usual', BELOW: 'below_usual', TYPICAL: 'typical' };

/** Sessions required before a baseline is offered. Below this the median
 *  describes a handful of days, not a habit. */
export const MIN_SESSIONS = 5;

/** Distance from usual worth mentioning, in MAD units. A statistical convention
 *  (~3 SD for well-behaved data), NOT a clinical threshold. */
export const UNUSUAL_MAD_UNITS = 3.0;

/** Floor on spread, as a fraction of the usual value, so an identical history
 *  cannot turn a trivial difference into an infinite deviation. */
const MIN_RELATIVE_SPREAD = 0.05;

export const METRIC = {
  RESTING_HR: 'resting_hr',
  BOUT_MINUTES: 'bout_minutes',
  HR_RISE: 'hr_rise_bpm',
  HRR_1MIN: 'hrr_1min',
  ACTIVITY: 'activity_mean',
  SDNN: 'sdnn',
};

export function median(values) {
  if (!values || !values.length) return null;
  const s = [...values].sort((a, b) => a - b);
  const m = Math.floor(s.length / 2);
  return s.length % 2 === 1 ? s[m] : (s[m - 1] + s[m]) / 2;
}

/** Median absolute deviation, scaled ×1.4826 for comparability with an SD. */
export function mad(values) {
  const med = median(values);
  if (med == null) return null;
  const d = median(values.map((v) => Math.abs(v - med)));
  return d == null ? null : d * 1.4826;
}

/**
 * Build one metric from past observations.
 * **The current session must not be included** — it would drag the reference
 * toward the very thing being judged.
 */
export function buildMetric(key, label, unit, values) {
  const vals = (values || []).filter((v) => v != null && Number.isFinite(v));
  if (vals.length < MIN_SESSIONS) return null;
  return { key, label, unit, usual: median(vals), spread: mad(vals) ?? 0, n: vals.length };
}

const fmt = (v) => (Math.abs(v - Math.round(v)) < 0.05 ? String(Math.round(v)) : v.toFixed(1));
const sp = (u) => (u ? ` ${u}` : '');

/**
 * Compare a value against the patient's own history.
 * Returns null without enough history — deliberately, so no surface can render
 * "typical" for someone who has no baseline. No comparison and a finding of
 * normal are different facts.
 */
export function compare(current, m) {
  // NaN must be treated as absent, not as a value. It is not `== null`, so it
  // would flow through to `NaN >= UNUSUAL` (false) and report TYPICAL — i.e.
  // reassurance manufactured from a missing reading, which is precisely what
  // every other module here refuses to do.
  if (current == null || !Number.isFinite(Number(current))) return null;
  if (!m || m.n < MIN_SESSIONS || !Number.isFinite(Number(m.usual))) return null;
  const floor = Math.abs(m.usual) * MIN_RELATIVE_SPREAD;
  const spread = Math.max(m.spread, floor);
  const delta = current - m.usual;
  const madUnits = spread > 0 ? Math.abs(delta) / spread : null;
  const unusual = madUnits != null && madUnits >= UNUSUAL_MAD_UNITS;
  return {
    key: m.key,
    label: m.label,
    current,
    usual: m.usual,
    unit: m.unit,
    madUnits,
    departure: !unusual ? DEPARTURE.TYPICAL : delta > 0 ? DEPARTURE.ABOVE : DEPARTURE.BELOW,
    unusual,
    n: m.n,
    rule: `compared with this patient's own median of ${fmt(m.usual)}${sp(m.unit)} `
      + `across ${m.n} previous sessions`,
  };
}

/** Compare every metric the baseline knows about; silent on the rest. */
export function compareAll(current, baseline) {
  const out = [];
  for (const [k, v] of Object.entries(current || {})) {
    const d = compare(v, (baseline?.metrics || {})[k]);
    if (d) out.push(d);
  }
  return out;
}

/** One line for a list view. Departures only, always in the patient's own terms. */
export function summarise(devs) {
  if (!devs || !devs.length) return 'No baseline yet for this patient';
  const moved = devs.filter((d) => d.unusual);
  if (!moved.length) return "In line with this patient's usual";
  return moved
    .map((d) => {
      const dir = d.departure === DEPARTURE.ABOVE ? 'above' : 'below';
      return `${d.label} ${fmt(d.current)}${sp(d.unit)} (${dir} their usual ${fmt(d.usual)}${sp(d.unit)})`;
    })
    .join('; ');
}

/** Shape a `patient_baselines` row into the structure `compareAll` expects. */
export function fromRow(row) {
  if (!row) return { metrics: {}, windowDays: 90, computedAt: null };
  const defs = [
    [METRIC.RESTING_HR, 'Resting heart rate', 'bpm'],
    [METRIC.BOUT_MINUTES, 'Session length', 'min'],
    [METRIC.HR_RISE, 'Heart-rate rise', 'bpm'],
    [METRIC.HRR_1MIN, 'Recovery (1 min)', 'bpm'],
    [METRIC.ACTIVITY, 'Activity', ''],
    [METRIC.SDNN, 'Variability (SDNN)', 'ms'],
  ];
  const metrics = {};
  for (const [key, label, unit] of defs) {
    const usual = row[`${key}_median`];
    const spread = row[`${key}_mad`];
    const n = row[`${key}_n`];
    if (usual != null && n >= MIN_SESSIONS) {
      metrics[key] = { key, label, unit, usual: Number(usual), spread: Number(spread ?? 0), n: Number(n) };
    }
  }
  return { metrics, windowDays: row.window_days ?? 90, computedAt: row.computed_at ?? null };
}
