import { describe, it, expect } from 'vitest';
import { buildEvidence, DIRECTION } from './riskEvidence';

/** Mirrors the risk-evidence half of `ClinicalInsightsTest.kt`. */
describe('risk evidence', () => {
  it('reports movement with no threshold configured', () => {
    const e = buildEvidence({ resting_hr: [58, 63, 71] });
    const s = e.signals.find((x) => x.key === 'resting_hr');
    expect(s.direction).toBe(DIRECTION.WORSENING);
    expect(s.crossesConfiguredThreshold).toBe(false);
    expect(e.warrantsReview).toBe(true);
  });

  // THE rule-#1 property: the published boundary is named, never applied,
  // until a clinician has entered it.
  it('names published cut-points but does not apply them until configured', () => {
    const un = buildEvidence({ hrr_1min: [22, 14, 10] });
    const s = un.signals.find((x) => x.key === 'hrr_1min');
    expect(s.literature).toContain('12 bpm');
    expect(s.crossesConfiguredThreshold).toBe(false);

    const cfg = buildEvidence({ hrr_1min: [22, 14, 10] }, { hrr_1min: { min: 12 } });
    expect(cfg.signals.find((x) => x.key === 'hrr_1min').crossesConfiguredThreshold).toBe(true);
  });

  it('treats small changes as stable rather than movement', () => {
    const e = buildEvidence({ resting_hr: [60, 62] });
    expect(e.signals[0].direction).toBe(DIRECTION.STABLE);
    expect(e.warrantsReview).toBe(false);
  });

  it('a single measurement has no direction', () => {
    const s = buildEvidence({ sdnn: [42] }).signals[0];
    expect(s.direction).toBe(DIRECTION.UNKNOWN);
    expect(s.baseline).toBeNull();
  });

  it('knows which way is worse for each measure', () => {
    expect(buildEvidence({ sdnn: [50, 30] }).signals[0].direction).toBe(DIRECTION.WORSENING);
    expect(buildEvidence({ sdnn: [30, 50] }).signals[0].direction).toBe(DIRECTION.IMPROVING);
    expect(buildEvidence({ resting_hr: [70, 58] }).signals[0].direction).toBe(DIRECTION.IMPROVING);
  });

  it('no data means no signals and no review prompt', () => {
    const e = buildEvidence({});
    expect(e.signals).toHaveLength(0);
    expect(e.warrantsReview).toBe(false);
  });

  it('never emits anything resembling a risk level', () => {
    const e = buildEvidence({ resting_hr: [58, 80], hrr_1min: [22, 8], sdnn: [50, 20] });
    const blob = JSON.stringify(e).toLowerCase();
    ['high risk', 'moderate risk', 'low risk', 'severe', 'critical', 'abnormal']
      .forEach((w) => expect(blob).not.toContain(w));
  });
});
