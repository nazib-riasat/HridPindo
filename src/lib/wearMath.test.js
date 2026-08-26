import { describe, it, expect } from 'vitest';
import {
  decodeRrBlob, beatTimes, hrEnvelope, poincarePoints, poincareSd,
  tachogramPoints, isNight, nightBands, ecgPxPerSec, ecgUvToPx,
  calibrationPulse, decodeEcgChunk, ECG_DEFAULTS, ecgBaseline, ecgOverflowMv,
} from './wearMath';

/**
 * The report is what a cardiologist reads. A scaling or decoding error here is
 * a wrong number on a clinical screen that looks entirely plausible — the worst
 * failure mode available, and the one C12 was.
 */

function rrBuffer(values) {
  const buf = new ArrayBuffer(values.length * 2);
  const view = new DataView(buf);
  values.forEach((v, i) => view.setInt16(i * 2, v, true));
  return buf;
}

describe('R-R blob', () => {
  it('decodes one int16 LE per beat', () => {
    expect(decodeRrBlob(rrBuffer([800, 1000, 333]))).toEqual([800, 1000, 333]);
  });

  it('matches the phone encoder byte for byte', () => {
    // RrBlob.encode writes lo,hi — 800 = 0x0320 → [0x20, 0x03]
    const bytes = new Uint8Array(rrBuffer([800]));
    expect([...bytes]).toEqual([0x20, 0x03]);
  });

  it('reconstructs beat times by cumulative sum, needing no time column', () => {
    expect(beatTimes([800, 800, 1000], 10000)).toEqual([10800, 11600, 12600]);
  });

  it('handles an empty series', () => {
    expect(decodeRrBlob(new ArrayBuffer(0))).toEqual([]);
    expect(beatTimes([], 0)).toEqual([]);
  });
});

describe('HR envelope', () => {
  const minute = (i, min, mean, max, quality = 1) => ({
    minute: new Date(1700000000000 + i * 60000).toISOString(),
    hr_min: min, hr_mean: mean, hr_max: max, quality,
  });

  it('bins minutes into epochs and keeps min/mean/max', () => {
    const rollups = [minute(0, 60, 70, 80), minute(1, 55, 65, 90), minute(20, 70, 75, 82)];
    const env = hrEnvelope(rollups, 15);
    expect(env).toHaveLength(2);
    expect(env[0].min).toBe(55);
    expect(env[0].max).toBe(90);
    expect(env[0].mean).toBeCloseTo(67.5, 5);
  });

  it('skips epochs with no usable mean rather than plotting a zero', () => {
    const env = hrEnvelope([{ minute: new Date().toISOString(), hr_min: null, hr_mean: null, hr_max: null }], 15);
    expect(env).toEqual([]);
  });

  it('returns nothing for no data', () => {
    expect(hrEnvelope([], 15)).toEqual([]);
    expect(hrEnvelope(null, 15)).toEqual([]);
  });
});

describe('Poincaré', () => {
  it('pairs each interval with the next', () => {
    expect(poincarePoints([800, 900, 1000])).toEqual([
      { x: 800, y: 900 }, { x: 900, y: 1000 },
    ]);
  });

  it('downsamples uniformly so the shape survives', () => {
    const rr = Array.from({ length: 10000 }, (_, i) => 800 + (i % 20));
    const pts = poincarePoints(rr, 500);
    expect(pts.length).toBeLessThanOrEqual(500);
    expect(pts.length).toBeGreaterThan(400);
  });

  /**
   * Hand-computed against the same definitions the phone uses, so the ellipse
   * on screen and the number in the table can never disagree:
   * rr = 800,860,800,860,800 → RMSSD 60, SDNN √1080, SD1 60/√2, SD2 √360.
   */
  it('computes SD1/SD2 identically to the phone', () => {
    const s = poincareSd([800, 860, 800, 860, 800]);
    expect(s.rmssd).toBeCloseTo(60, 9);
    expect(s.sdnn).toBeCloseTo(Math.sqrt(1080), 9);
    expect(s.sd1).toBeCloseTo(60 / Math.SQRT2, 9);
    expect(s.sd2).toBeCloseTo(Math.sqrt(360), 9);
  });

  it('is null when there is not enough series to describe', () => {
    expect(poincareSd([800, 900])).toBeNull();
  });
});

describe('tachogram', () => {
  it('plots R-R against wall-clock time', () => {
    const pts = tachogramPoints([1000, 1000], 5000);
    expect(pts[0]).toEqual({ t: 6000, rr: 1000 });
    expect(pts[1]).toEqual({ t: 7000, rr: 1000 });
  });

  it('caps the point count', () => {
    const pts = tachogramPoints(Array.from({ length: 50000 }, () => 800), 0, 1000);
    expect(pts.length).toBeLessThanOrEqual(1000);
  });
});

describe('day/night', () => {
  it('wraps a window past midnight, matching the phone', () => {
    expect(isNight(23, 22, 6)).toBe(true);
    expect(isNight(0, 22, 6)).toBe(true);
    expect(isNight(6, 22, 6)).toBe(false); // end hour exclusive
    expect(isNight(3, 0, 6)).toBe(true);
  });

  it('produces contiguous shading bands', () => {
    const start = new Date(2026, 0, 1, 22, 0, 0).getTime();
    const end = new Date(2026, 0, 2, 9, 0, 0).getTime();
    const bands = nightBands(start, end, 0, 6);
    expect(bands).toHaveLength(1);
    expect(new Date(bands[0].from).getHours()).toBe(0);
    expect(new Date(bands[0].to).getHours()).toBe(6);
  });

  it('returns no bands for a daytime-only wear', () => {
    const start = new Date(2026, 0, 1, 9, 0, 0).getTime();
    const end = new Date(2026, 0, 1, 17, 0, 0).getTime();
    expect(nightBands(start, end, 0, 6)).toEqual([]);
  });
});

describe('ECG display conventions (§5.5)', () => {
  it('uses 25 mm/s and 10 mm/mV by default', () => {
    expect(ECG_DEFAULTS.mmPerSec).toBe(25);
    expect(ECG_DEFAULTS.mmPerMv).toBe(10);
  });

  it('scales one second to 25 mm', () => {
    expect(ecgPxPerSec(ECG_DEFAULTS)).toBe(25 * ECG_DEFAULTS.pxPerMm);
  });

  it('deflects 1 mV upward by 10 mm', () => {
    const px = ecgUvToPx(1000, ECG_DEFAULTS);
    expect(px).toBe(-10 * ECG_DEFAULTS.pxPerMm); // negative = up in SVG
    expect(ecgUvToPx(-1000, ECG_DEFAULTS)).toBe(10 * ECG_DEFAULTS.pxPerMm);
  });

  it('always emits a 1 mV calibration pulse — its absence is what a cardiologist notices first', () => {
    const d = calibrationPulse(ECG_DEFAULTS);
    expect(d.startsWith('M 0 0')).toBe(true);
    expect(d).toContain(`${-10 * ECG_DEFAULTS.pxPerMm}`); // the 1 mV step height
  });

  it('decodes 3-byte signed LE microvolts past the 48-byte header', () => {
    const buf = new ArrayBuffer(48 + 9);
    const b = new Uint8Array(buf);
    b.set([0x01, 0x00, 0x00, 0xff, 0xff, 0xff, 0x10, 0x27, 0x00], 48);
    expect(decodeEcgChunk(buf)).toEqual([1, -1, 10000]);
  });

  it('returns nothing for a header-only chunk', () => {
    expect(decodeEcgChunk(new ArrayBuffer(48))).toEqual([]);
  });
});

/**
 * The strip is 40 mm tall at 10 mm/mV, so it can show exactly +/-2 mV. Raw ECG
 * carries a DC offset and artefact spikes well past that, and until 2026-08-19
 * nothing subtracted the offset or bounded the trace, so it drew outside the
 * SVG and over the rest of the report.
 */
describe('ecg baseline and overflow', () => {
  it('takes the median, so spikes cannot drag the centre off-screen', () => {
    // Mean would be ~1900 uV and push a 0 uV signal clean off the strip.
    const withSpikes = [0, 0, 0, 0, 0, 0, 0, 0, 0, 19000];
    expect(ecgBaseline(withSpikes)).toBe(0);
  });

  it('centres an offset trace on zero', () => {
    const offset = [4900, 5000, 5100];
    expect(ecgBaseline(offset)).toBe(5000);
    // After subtraction the middle sample sits exactly on the mid-line.
    // toBeCloseTo, not toBe: the converter negates, so zero comes back as -0.
    expect(ecgUvToPx(5000 - ecgBaseline(offset), ECG_DEFAULTS)).toBeCloseTo(0, 10);
  });

  it('reports nothing to clip when the signal fits', () => {
    // +/-1.5 mV about the baseline, inside the +/-2 mV the strip can show.
    expect(ecgOverflowMv([-1500, 0, 1500])).toBe(0);
  });

  it('reports how far a spike exceeds the strip rather than hiding it', () => {
    // Baseline 0, peak 3.5 mV, limit 2 mV, so 1.5 mV of overflow.
    expect(ecgOverflowMv([0, 0, 0, 3500, 0])).toBeCloseTo(1.5, 6);
  });

  it('is safe on an empty window', () => {
    expect(ecgBaseline([])).toBe(0);
    expect(ecgOverflowMv([])).toBe(0);
  });
});
