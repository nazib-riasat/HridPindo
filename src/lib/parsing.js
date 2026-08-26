import { supabase } from './supabase';

/* Shared helpers for the AI document-parse → approve → apply flow.
   Used by the patient Records page AND the doctor RecordsPane via the shared
   ParsedRecordModal. The persist + apply writes go through SECURITY DEFINER
   RPCs (save_parsed_record / apply_parsed_record, MIGRATION 2026-06-16 (B))
   so they work for whichever side runs/approves the parse, across the
   asymmetric RLS on vitals / lab_results / medical_records. */

// OCR JSON `vitals.*` key → vitals table column (+ label/unit for display).
export const VITAL_FIELDS = [
  { ocr: 'heart_rate_bpm', col: 'heart_rate', label: 'Heart Rate', unit: 'bpm' },
  { ocr: 'systolic_bp_mmhg', col: 'systolic_bp', label: 'Systolic BP', unit: 'mmHg' },
  { ocr: 'diastolic_bp_mmhg', col: 'diastolic_bp', label: 'Diastolic BP', unit: 'mmHg' },
  { ocr: 'spo2_percent', col: 'o2_saturation', label: 'SpO₂', unit: '%' },
  { ocr: 'respiratory_rate', col: 'respiratory_rate', label: 'Respiratory Rate', unit: '/min' },
  { ocr: 'blood_glucose_mgdl', col: 'blood_glucose', label: 'Blood Glucose', unit: 'mg/dL' },
  { ocr: 'weight_kg', col: 'weight', label: 'Weight', unit: 'kg' },
  { ocr: 'temperature_c', col: 'temperature', label: 'Temperature', unit: '°C' },
  { ocr: 'hrv_ms', col: 'hrv', label: 'HRV', unit: 'ms' },
];

// First numeric token in a value that may be a string like "180 mg/dL".
export function firstNumber(v) {
  if (v == null) return null;
  const m = String(v).match(/-?\d+(\.\d+)?/);
  return m ? Number(m[0]) : null;
}

// Map a lab line's name → a lab_results column. Specific names (LDL/HDL) are
// checked before the generic "cholesterol" so "LDL Cholesterol" maps to ldl.
export function mapLabColumn(name) {
  const n = (name || '').toLowerCase().trim();
  if (/ldl/.test(n)) return 'ldl';
  if (/hdl/.test(n)) return 'hdl';
  if (/triglyceride/.test(n)) return 'triglycerides';
  if (/creatinine/.test(n)) return 'creatinine';
  if (/ha?emoglobin|hgb/.test(n) || n === 'hb') return 'hemoglobin';
  if (/glucose|blood sugar|\bfbs\b|\brbs\b/.test(n)) return 'blood_glucose';
  if (/total\s*cholesterol/.test(n) || n === 'cholesterol') return 'total_cholesterol';
  return null;
}

function reportDateIso(ocrResult) {
  const d = ocrResult?.report_date;
  return d && /^\d{4}-\d{2}-\d{2}$/.test(d) ? new Date(`${d}T12:00:00Z`).toISOString() : null;
}

/** Column-keyed vitals object for apply_parsed_record (only `selected` keys;
 *  pass null to take every detected vital). Returns null when nothing applies. */
export function mapVitalsForApply(ocrResult, selected) {
  const out = {};
  for (const f of VITAL_FIELDS) {
    if (selected && !selected[f.ocr]) continue;
    const val = firstNumber(ocrResult?.vitals?.[f.ocr]);
    if (val != null) out[f.col] = val;
  }
  if (Object.keys(out).length === 0) return null;
  const iso = reportDateIso(ocrResult);
  if (iso) out.recorded_at = iso;
  return out;
}

/** Column-keyed labs object for apply_parsed_record. Recognised lab names go to
 *  their column; anything unmatched is preserved in `notes` so no value is lost.
 *  Returns null when the document has no lab values at all. */
export function mapLabsForApply(ocrResult) {
  const labs = ocrResult?.lab_values;
  if (!Array.isArray(labs) || labs.length === 0) return null;
  const out = {};
  const unmatched = [];
  for (const l of labs) {
    const col = mapLabColumn(l?.name);
    const num = firstNumber(l?.value);
    if (col && num != null && out[col] == null) {
      out[col] = num;
    } else {
      const flag = l?.flag && l.flag !== 'normal' ? ` (${l.flag})` : '';
      unmatched.push(`${l?.name ?? '?'}: ${l?.value ?? '?'}${l?.unit ? ` ${l.unit}` : ''}${flag}`);
    }
  }
  const noteParts = ['From AI document parse'];
  if (unmatched.length) noteParts.push(unmatched.join('; '));
  out.notes = noteParts.join(' — ');
  const iso = reportDateIso(ocrResult);
  if (iso) out.tested_at = iso;
  return out;
}

/** Persist a parse result (works for patient OR assigned doctor). */
export async function saveParsedRecord(recordId, parsed, recordType) {
  const { error } = await supabase.rpc('save_parsed_record', {
    p_record_id: recordId, p_parsed: parsed, p_record_type: recordType ?? null,
  });
  if (error) throw new Error(error.message);
}

/** Approve & apply — writes vitals + lab_results and marks the record approved.
 *  Returns the server summary { vitals_written, labs_written, approved_role }. */
export async function applyParsedRecord(recordId, vitals, labs) {
  const { data, error } = await supabase.rpc('apply_parsed_record', {
    p_record_id: recordId, p_vitals: vitals ?? null, p_labs: labs ?? null,
  });
  if (error) throw new Error(error.message);
  return data;
}

export function mapRecordType(docType) {
  switch ((docType || '').toLowerCase()) {
    case 'lab_report': return 'Lab Report';
    case 'prescription': return 'Prescription';
    case 'imaging': return 'Imaging';
    case 'discharge': return 'Discharge Summary';
    default: return 'Uploaded Document';
  }
}
