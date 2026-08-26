/**
 * Risk evidence: what the strap has measured since the doctor classified the
 * patient.
 *
 * **Mirrors `RiskEvidence.kt`.** The Kotlin runs on the phone, this on the
 * clinician's screen, and the two must agree — same arrangement as
 * `adherence.js` / `Adherence.kt`.
 *
 * ### The line this holds
 * The AACVPR classification is a snapshot, taken once, from recalled
 * information, and no device data reaches it. This does not replace it and does
 * not produce a risk level. It answers exactly one question — *has anything
 * moved since that assessment was made?* — which a snapshot cannot answer.
 *
 * Published cut-points are **named so a clinician recognises them, and applied
 * only when configured**. With nothing in `risk_factor_targets`, a signal
 * reports its value and its direction and nothing else. Naming a boundary is
 * not applying it.
 */

export const DIRECTION = { WORSENING: 'worsening', IMPROVING: 'improving', STABLE: 'stable', UNKNOWN: 'unknown' };

// Movement smaller than this is noise, not a trend. Mirrors the Kotlin.
const MIN_DELTA = { resting_hr: 5, hrr_1min: 3, sdnn: 5, activity: 0 };

const SPEC = [
  {
    key: 'resting_hr', label: 'Resting heart rate', unit: 'bpm', higherIsWorse: true,
    literature: 'Population studies associate a resting rate above 90 bpm with roughly threefold '
      + 'mortality versus below 60. Not applied here unless configured.',
  },
  {
    key: 'hrr_1min', label: 'Heart-rate recovery (1 min)', unit: 'bpm', higherIsWorse: false,
    literature: 'A recovery of 12 bpm or less after symptom-limited exercise is a well-documented '
      + 'mortality predictor in coronary disease. Not applied here unless configured.',
  },
  {
    key: 'sdnn', label: 'Heart-rate variability (SDNN)', unit: 'ms', higherIsWorse: false,
    literature: 'Reduced variability after a cardiac event is an established prognostic marker. '
      + 'Not applied here unless configured.',
  },
  {
    key: 'activity', label: 'Daily activity', unit: '', higherIsWorse: false,
    literature: 'Falling activity is a behavioural signal, not a clinical threshold.',
  },
];

function direction(delta, minDelta, higherIsWorse) {
  if (Math.abs(delta) < minDelta) return DIRECTION.STABLE;
  return (delta > 0) === higherIsWorse ? DIRECTION.WORSENING : DIRECTION.IMPROVING;
}

/**
 * @param series     { resting_hr: number[], hrr_1min: [], sdnn: [], activity: [] } oldest first
 * @param thresholds { resting_hr: {min,max}, ... } from risk_factor_targets; empty by default
 */
export function buildEvidence(series = {}, thresholds = {}) {
  const signals = [];
  for (const spec of SPEC) {
    const values = (series[spec.key] || []).filter((v) => v != null);
    if (!values.length) continue;
    const current = values[values.length - 1];
    const baseline = values.length > 1 ? values[0] : null;

    // A configured target is what turns a number into a control status. Without
    // one, `crosses` stays false however extreme the value — that is the point.
    const t = thresholds[spec.key];
    let crosses = false;
    if (t) {
      if (t.max != null && current > t.max) crosses = true;
      if (t.min != null && current < t.min) crosses = true;
    }

    signals.push({
      ...spec,
      current,
      baseline,
      direction: baseline == null
        ? DIRECTION.UNKNOWN
        : direction(current - baseline, MIN_DELTA[spec.key] ?? 0, spec.higherIsWorse),
      crossesConfiguredThreshold: crosses,
      samples: values.length,
    });
  }
  return {
    signals,
    // Prompts a review. NOT a risk level, and no surface may render it as one.
    warrantsReview: signals.some(
      (s) => s.direction === DIRECTION.WORSENING || s.crossesConfiguredThreshold,
    ),
  };
}
