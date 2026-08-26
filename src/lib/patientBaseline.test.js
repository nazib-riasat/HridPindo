import { describe, it, expect } from 'vitest';
import {
  median, mad, buildMetric, compare, compareAll, summarise, fromRow,
  DEPARTURE, MIN_SESSIONS, METRIC,
} from './patientBaseline.js';

/**
 * The web mirror must agree with `PatientBaseline.kt` exactly — a doctor and a
 * patient looking at the same session must not read different numbers. These
 * cases mirror `PatientBaselineTest.kt` one for one.
 */
describe('patient baselines', () => {
  const build = (values, unit = 'bpm') => ({
    metrics: { x: buildMetric('x', 'Test metric', unit, values) },
  });

  it('offers no baseline below the minimum session count', () => {
    expect(buildMetric('x', 'X', 'bpm', [60, 62, 61, 63])).toBeNull();
    expect(compare(90, null)).toBeNull();
  });

  it('offers a baseline exactly at the minimum', () => {
    const m = buildMetric('x', 'X', 'bpm', Array.from({ length: MIN_SESSIONS }, (_, i) => 60 + i));
    expect(m).not.toBeNull();
    expect(m.n).toBe(MIN_SESSIONS);
  });

  it('does not let a single outlier redefine normal', () => {
    const steady = [18, 19, 17, 18, 20, 18, 19];
    const withOutlier = [...steady, 300];
    const a = buildMetric('d', 'Duration', 'min', steady);
    const b = buildMetric('d', 'Duration', 'min', withOutlier);
    expect(Math.abs(a.usual - b.usual)).toBeLessThanOrEqual(1);
  });

  it('computes median and MAD as documented', () => {
    expect(median([1, 3, 5])).toBe(3);
    expect(median([1, 3, 4, 5])).toBe(3.5);
    expect(mad([1, 3, 5])).toBeCloseTo(2 * 1.4826, 6);
  });

  it('reads an ordinary session as typical', () => {
    const d = compare(19, build([18, 19, 17, 18, 20, 18], 'min').metrics.x);
    expect(d.departure).toBe(DEPARTURE.TYPICAL);
    expect(d.unusual).toBe(false);
  });

  it('flags a far departure with its direction', () => {
    const b = build([18, 19, 17, 18, 20, 18], 'min').metrics.x;
    expect(compare(48, b).departure).toBe(DEPARTURE.ABOVE);
    expect(compare(2, b).departure).toBe(DEPARTURE.BELOW);
    expect(compare(48, b).unusual).toBe(true);
  });

  it('does not make every difference infinite on a flat history', () => {
    const d = compare(61, build(Array(8).fill(60)).metrics.x);
    expect(d.madUnits).not.toBeNull();
    expect(d.unusual).toBe(false);
  });

  /** NaN is not `== null`, so without an explicit guard it reaches `NaN >= 3`
   *  (false) and reports TYPICAL — reassurance manufactured from a missing
   *  reading. Found by fuzzing the module after it was written. */
  it('treats a NaN or infinite reading as absent, never as typical', () => {
    const m = build(Array(8).fill(60)).metrics.x;
    expect(compare(NaN, m)).toBeNull();
    expect(compare(Infinity, m)).toBeNull();
    expect(summarise(compareAll({ x: NaN }, build(Array(8).fill(60)))))
      .toBe('No baseline yet for this patient');
  });

  it('carries the comparison it made', () => {
    const d = compare(85, build([58, 60, 62, 59, 61, 60]).metrics.x);
    expect(d.rule).toContain("this patient's own median");
    expect(d.rule).toContain('6 previous sessions');
  });

  it('skips metrics with no history rather than guessing', () => {
    const out = compareAll({ x: 61, hrr_1min: 12 }, build(Array(8).fill(60)));
    expect(out).toHaveLength(1);
    expect(out[0].key).toBe('x');
  });

  it('never uses clinical language in the summary', () => {
    const text = summarise(compareAll({ x: 95 }, build([58, 60, 62, 59, 61, 60]))).toLowerCase();
    for (const w of ['abnormal', 'high risk', 'dangerous', 'elevated', 'poor', 'severe', 'concerning']) {
      expect(text).not.toContain(w);
    }
    expect(text).toContain('usual');
  });

  it('says there is no baseline rather than saying normal', () => {
    const s = summarise([]).toLowerCase();
    expect(s).toContain('no baseline');
    expect(s).not.toContain('normal');
  });

  it('summarises an ordinary session as in line, not as healthy', () => {
    expect(summarise(compareAll({ x: 60 }, build([58, 60, 62, 59, 61, 60]))))
      .toBe("In line with this patient's usual");
  });

  it('shapes a database row and drops metrics with too little history', () => {
    const b = fromRow({
      resting_hr_median: 60, resting_hr_mad: 2.5, resting_hr_n: 9,
      bout_minutes_median: 18, bout_minutes_mad: 1.5, bout_minutes_n: 3,   // below minimum
      window_days: 90,
    });
    expect(b.metrics[METRIC.RESTING_HR]).toBeTruthy();
    expect(b.metrics[METRIC.BOUT_MINUTES]).toBeUndefined();
  });
});
