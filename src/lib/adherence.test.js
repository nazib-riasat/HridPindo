import { describe, it, expect } from 'vitest';
import { exerciseAdherence, testAdherence, pct, DAY_MS } from './adherence';

/**
 * Mirrors `AdherenceTest.kt`. Both implementations must agree, so these assert
 * the same properties — above all the refusals: one long session must not pay
 * for three missed ones, a hand-logged session must not score zero intensity,
 * and a few days of data must not produce a rate at all.
 */
describe('exercise adherence', () => {
  const start = 1_800_000_000_000;
  const fourWeeks = start + 28 * DAY_MS;
  const rx = (freq = 3, dur = 30) => [{ frequency_per_week: freq, target_duration_min: dur }];
  const sessions = (n, durationMin = 30, inZoneSec = null, sessionSeconds = null) =>
    Array.from({ length: n }, (_, i) => ({
      startedAtMs: start + i * DAY_MS, durationMin, inZoneSec, sessionSeconds,
    }));

  it('full attendance is full completion', () => {
    const a = exerciseAdherence(rx(), sessions(12), start, fourWeeks);
    expect(a.sessionsPrescribed).toBe(12);
    expect(a.completion).toBeCloseTo(1, 3);
  });

  it('half the sessions is half completion', () => {
    expect(exerciseAdherence(rx(), sessions(6), start, fourWeeks).completion).toBeCloseTo(0.5, 2);
  });

  it('doing more than prescribed caps at one', () => {
    expect(exerciseAdherence(rx(), sessions(20), start, fourWeeks).completion).toBeCloseTo(1, 3);
  });

  it('sessions outside the period are not counted', () => {
    const old = [{ startedAtMs: start - 10 * DAY_MS, durationMin: 30 }];
    expect(exerciseAdherence(rx(), [...old, ...sessions(3)], start, fourWeeks).sessionsPerformed).toBe(3);
  });

  // THE dose property. Without the per-session cap this returns full marks for
  // a patient who attended a twelfth of their sessions.
  it('one very long session does not pay for the ones never done', () => {
    const a = exerciseAdherence(rx(), [{ startedAtMs: start, durationMin: 360 }], start, fourWeeks);
    expect(a.minutesPrescribed).toBe(360);
    expect(a.minutesPerformed).toBe(30);
    expect(a.dose).toBeCloseTo(1 / 12, 2);
  });

  it('short sessions cut dose while completion stays high', () => {
    const a = exerciseAdherence(rx(), sessions(12, 15), start, fourWeeks);
    expect(a.completion).toBeCloseTo(1, 3);
    expect(a.dose).toBeCloseTo(0.5, 2);
  });

  // Absence of evidence is not evidence of absence.
  it('intensity is null, not zero, when nothing was measured', () => {
    const a = exerciseAdherence(rx(), sessions(12), start, fourWeeks);
    expect(a.intensity).toBeNull();
    expect(a.measuredSessions).toBe(0);
  });

  it('intensity is time in zone over measured time', () => {
    const a = exerciseAdherence(rx(), sessions(6, 30, 900, 1800), start, fourWeeks);
    expect(a.intensity).toBeCloseTo(0.5, 2);
  });

  it('unmeasured sessions are excluded from intensity, not counted against it', () => {
    const mixed = [...sessions(3, 30, 1800, 1800), ...sessions(3)];
    const a = exerciseAdherence(rx(), mixed, start, fourWeeks);
    expect(a.intensity).toBeCloseTo(1, 2);
    expect(a.measuredSessions).toBe(3);
    expect(a.sessionsPerformed).toBe(6);
  });

  it('refuses to produce a rate from too short a period', () => {
    expect(exerciseAdherence(rx(), sessions(2), start, start + 3 * DAY_MS)).toBeNull();
  });

  it('no prescription means no denominator and so no answer', () => {
    expect(exerciseAdherence([], sessions(5), start, fourWeeks)).toBeNull();
  });

  it('a prescription without a target duration still gives completion but no dose', () => {
    const a = exerciseAdherence(rx(3, null), sessions(6), start, fourWeeks);
    expect(a.completion).toBeCloseTo(0.5, 2);
    expect(a.dose).toBeNull();
  });

  // Timeliness: completion alone cannot separate steady work from cramming.
  it('separates spread-out sessions from a single crammed day', () => {
    const spread = exerciseAdherence(rx(), sessions(6), start, fourWeeks);
    const crammed = exerciseAdherence(
      rx(),
      Array.from({ length: 6 }, (_, i) => ({ startedAtMs: start + i * 60000, durationMin: 30 })),
      start, fourWeeks,
    );
    expect(spread.completion).toBeCloseTo(crammed.completion, 3);
    expect(spread.activeDays).toBe(6);
    expect(crammed.activeDays).toBe(1);
  });

  it('reports how long since the last session', () => {
    const a = exerciseAdherence(rx(), sessions(3), start, fourWeeks);
    expect(a.daysSinceLast).toBe(26);   // last session on day 2 of 28
  });
});

describe('test adherence', () => {
  const start = 1_800_000_000_000;

  it('counts results against assignments and reports median latency', () => {
    const r = testAdherence([
      { assignedAtMs: start, completedAtMs: start + 2 * DAY_MS },
      { assignedAtMs: start, completedAtMs: start + 4 * DAY_MS },
      { assignedAtMs: start, completedAtMs: null },
    ]);
    expect(r.completed).toBe(2);
    expect(r.outstanding).toBe(1);
    expect(r.completion).toBeCloseTo(2 / 3, 2);
    expect(r.medianLatencyDays).toBeCloseTo(3, 2);
  });

  // Two patients can both be at 100% and be very different.
  it('latency separates prompt completion from eventual completion', () => {
    const prompt = testAdherence([{ assignedAtMs: start, completedAtMs: start + DAY_MS }]);
    const late = testAdherence([{ assignedAtMs: start, completedAtMs: start + 42 * DAY_MS }]);
    expect(prompt.completion).toBeCloseTo(late.completion, 3);
    expect(late.medianLatencyDays).toBeGreaterThan(prompt.medianLatencyDays + 40);
  });

  it('nothing completed gives zero and a null latency rather than a crash', () => {
    const r = testAdherence([{ assignedAtMs: start, completedAtMs: null }]);
    expect(r.completion).toBe(0);
    expect(r.medianLatencyDays).toBeNull();
  });

  it('no assignments produces no answer', () => {
    expect(testAdherence([])).toBeNull();
  });
});

describe('display helper', () => {
  it('passes null through so "not measurable" stays visible', () => {
    expect(pct(null)).toBeNull();
    expect(pct(0.5)).toBe(50);
  });
});
