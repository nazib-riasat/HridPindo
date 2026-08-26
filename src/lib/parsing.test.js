import { describe, it, expect, vi } from 'vitest';

// parsing.js imports the Supabase client at module load; stub it so these pure
// functions can be tested without constructing a real client / reading env.
vi.mock('./supabase', () => ({ supabase: {} }));

const {
  mapLabColumn, firstNumber, mapVitalsForApply, mapLabsForApply, mapRecordType,
} = await import('./parsing');

/*
 * Mirrors the Android RecordParsingTest so the two platforms can't diverge
 * unnoticed (the lab-name → column mapping is duplicated in Kotlin + JS).
 */

describe('mapLabColumn — specific names beat the generic "cholesterol"', () => {
  it('maps LDL / HDL / total cholesterol / triglycerides / creatinine', () => {
    expect(mapLabColumn('LDL Cholesterol')).toBe('ldl');
    expect(mapLabColumn('HDL-C')).toBe('hdl');
    expect(mapLabColumn('Total Cholesterol')).toBe('total_cholesterol');
    expect(mapLabColumn('Cholesterol')).toBe('total_cholesterol');
    expect(mapLabColumn('Triglycerides')).toBe('triglycerides');
    expect(mapLabColumn('Serum Creatinine')).toBe('creatinine');
  });

  it('maps hemoglobin (incl. British spelling) and glucose variants', () => {
    expect(mapLabColumn('Hemoglobin')).toBe('hemoglobin');
    expect(mapLabColumn('Haemoglobin')).toBe('hemoglobin'); // British spelling — locks the ha?emoglobin fix
    expect(mapLabColumn('HGB')).toBe('hemoglobin');
    expect(mapLabColumn('Hb')).toBe('hemoglobin');
    expect(mapLabColumn('Fasting Blood Glucose')).toBe('blood_glucose');
    expect(mapLabColumn('FBS')).toBe('blood_glucose');
    expect(mapLabColumn('Glucose')).toBe('blood_glucose');
  });

  it('returns null for unknown / empty / null names', () => {
    expect(mapLabColumn('Sodium')).toBeNull();
    expect(mapLabColumn('HbA1c %')).toBeNull(); // not a glucose mg/dL column
    expect(mapLabColumn('')).toBeNull();
    expect(mapLabColumn(null)).toBeNull();
  });
});

describe('firstNumber', () => {
  it('extracts the leading number from a string', () => {
    expect(firstNumber('180 mg/dL')).toBe(180);
    expect(firstNumber('12.5')).toBe(12.5);
    expect(firstNumber('-3 units')).toBe(-3);
    expect(firstNumber(45)).toBe(45); // already a number
  });
  it('returns null when there is no number', () => {
    expect(firstNumber('no number here')).toBeNull();
    expect(firstNumber(null)).toBeNull();
    expect(firstNumber(undefined)).toBeNull();
  });
});

describe('mapVitalsForApply', () => {
  const ocr = {
    vitals: { heart_rate_bpm: 75, systolic_bp_mmhg: 120, spo2_percent: 98 },
    report_date: '2026-06-10',
  };

  it('includes only the selected OCR keys, mapped to columns, plus recorded_at', () => {
    const out = mapVitalsForApply(ocr, { heart_rate_bpm: true, spo2_percent: true });
    expect(out).toEqual({
      heart_rate: 75,
      o2_saturation: 98,
      recorded_at: '2026-06-10T12:00:00.000Z',
    });
    expect(out).not.toHaveProperty('systolic_bp');
  });

  it('takes every detected vital when selected is null', () => {
    const out = mapVitalsForApply(ocr, null);
    expect(out.heart_rate).toBe(75);
    expect(out.systolic_bp).toBe(120);
    expect(out.o2_saturation).toBe(98);
  });

  it('returns null when nothing is selected', () => {
    expect(mapVitalsForApply(ocr, {})).toBeNull();
  });

  it('omits recorded_at for a malformed report_date', () => {
    const out = mapVitalsForApply({ vitals: { heart_rate_bpm: 75 }, report_date: 'June 10' }, null);
    expect(out).not.toHaveProperty('recorded_at');
  });
});

describe('mapLabsForApply', () => {
  it('maps known columns and preserves unmatched values in notes', () => {
    const out = mapLabsForApply({
      report_date: '2026-06-10',
      lab_values: [
        { name: 'LDL Cholesterol', value: '130 mg/dL' },
        { name: 'HDL', value: 45 },
        { name: 'Fasting Glucose', value: '99' },
        { name: 'Sodium', value: '140', unit: 'mmol/L', flag: 'high' },
      ],
    });
    expect(out.ldl).toBe(130);
    expect(out.hdl).toBe(45);
    expect(out.blood_glucose).toBe(99);
    expect(out).not.toHaveProperty('total_cholesterol');
    expect(out.notes).toMatch(/^From AI document parse/);
    expect(out.notes).toContain('Sodium: 140 mmol/L (high)');
    expect(out.tested_at).toBe('2026-06-10T12:00:00.000Z');
  });

  it('returns null when there are no lab values', () => {
    expect(mapLabsForApply({})).toBeNull();
    expect(mapLabsForApply({ lab_values: [] })).toBeNull();
  });
});

describe('mapRecordType', () => {
  it('maps known document types and falls back', () => {
    expect(mapRecordType('lab_report')).toBe('Lab Report');
    expect(mapRecordType('prescription')).toBe('Prescription');
    expect(mapRecordType('imaging')).toBe('Imaging');
    expect(mapRecordType('discharge')).toBe('Discharge Summary');
    expect(mapRecordType('something_else')).toBe('Uploaded Document');
    expect(mapRecordType(null)).toBe('Uploaded Document');
  });
});
