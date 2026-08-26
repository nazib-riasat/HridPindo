/**
 * Interpreting what the strap saw during exercise.
 *
 * **Mirrors `ExerciseInsights.kt`.** Every function returns a number *and its
 * rule*; none assigns a band or a verdict. Where the literature has a well-known
 * boundary it is named in the documentation so a clinician recognises it, and it
 * is not applied — that is configuration, pending sign-off.
 */

/**
 * Age-predicted maximum heart rate, Tanaka (2001): 208 − 0.7 × age.
 * Tanaka rather than the older 220 − age, which systematically underestimates in
 * older adults — precisely this population, so the difference is not academic.
 * It estimates a population mean and carries real individual scatter; used only
 * as the denominator of a ratio, never as a target.
 */
export const maxPredictedHr = (age) => Math.round(208 - 0.7 * age);

/**
 * Chronotropic index = (peak − resting) / (age-predicted max − resting).
 * A low value means the rate failed to rise as expected for the effort. The
 * commonly quoted boundary is 0.80; beta-blockers depress it, which is why
 * `betaBlocker` travels with the result rather than being silently ignored.
 */
export function chronotropic(peakHr, restingHr, age, betaBlocker = null) {
  if (peakHr == null || restingHr == null || age == null) return null;
  const max = maxPredictedHr(age);
  const reserve = max - restingHr;
  // Non-positive reserve means the inputs are inconsistent; a ratio here would
  // be arithmetic operating on nonsense.
  if (reserve <= 0 || peakHr < restingHr) return null;
  return {
    index: (peakHr - restingHr) / reserve,
    peakHr, restingHr, maxPredictedHr: max, betaBlocker,
    rule: `(peak ${peakHr} − resting ${restingHr}) ÷ (age-predicted max ${max} − resting ${restingHr}), `
      + 'maximum from Tanaka 2001 (208 − 0.7 × age)'
      + (betaBlocker === true ? '; patient recorded as taking a beta-blocker, which lowers this'
        : betaBlocker === null ? '; beta-blocker status not recorded' : ''),
  };
}

export function zoneAttainment(secondsInZone, secondsTotal, lowBpm, highBpm) {
  if (secondsInZone == null || !secondsTotal || lowBpm == null || highBpm == null) return null;
  return {
    fractionInZone: Math.max(0, Math.min(1, secondsInZone / secondsTotal)),
    secondsInZone, secondsTotal, lowBpm, highBpm,
    rule: `seconds with heart rate between ${lowBpm} and ${highBpm} bpm (the prescribed zone) ÷ session length`,
  };
}

/** Fewest points before a change is worth showing. Two is a line through noise. */
export const TREND_MIN = 3;

/**
 * First versus last, deliberately not a fitted slope: with the handful of
 * sessions a rehabilitation programme produces, a regression implies a precision
 * the data does not support, and a clinician can check two numbers by eye.
 */
export function trend(values, label, higherIsBetter = true) {
  const v = (values || []).filter((x) => x != null);
  if (v.length < TREND_MIN) return null;
  const first = v[0];
  const last = v[v.length - 1];
  const delta = higherIsBetter ? last - first : first - last;
  return {
    first, last, changeAbsolute: delta, n: v.length, improving: delta > 0,
    rule: `${label}: first of ${v.length} sessions compared with the most recent`,
  };
}
