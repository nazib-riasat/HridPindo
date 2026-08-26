import { useEffect, useState } from 'react';
import { humaneError } from '../lib/humaneError';
import { Badge, Button, Modal } from './UI';
import { IconCheck } from './Icons';
import { parseDocumentWithGemini, parseDocumentWithTesseract } from '../lib/ai';
import { recordPath, signedRecordUrl } from '../lib/records';
import {
  VITAL_FIELDS, mapVitalsForApply, mapLabsForApply,
  saveParsedRecord, applyParsedRecord, mapRecordType,
} from '../lib/parsing';
import { useT } from '../i18n';

/**
 * Shared "parse a medical document with AI, then approve & apply" modal.
 * Rendered by BOTH the patient Records page and the doctor RecordsPane, so
 * either side can run the parse and either side's approval writes the
 * structured results (vitals + lab_results) to the canonical tables via the
 * SECURITY DEFINER RPCs. Medications are surfaced for review only.
 *
 * Props: record (medical_records row | null), onClose(), onChange() — called
 * after a persist/apply so the parent list refreshes.
 */
export default function ParsedRecordModal({ record, onClose, onChange }) {
  const t = useT();

  const [engine, setEngine] = useState('gemini'); // 'gemini' | 'tesseract'
  const [loading, setLoading] = useState(false);
  const [progress, setProgress] = useState(0);     // 0..1 for tesseract
  const [result, setResult] = useState(null);      // parsed JSON
  const [error, setError] = useState('');
  const [selectedVitals, setSelectedVitals] = useState({});
  const [applying, setApplying] = useState(false);
  const [applyMsg, setApplyMsg] = useState('');
  const [approved, setApproved] = useState(false);
  const [approvedRole, setApprovedRole] = useState(null);

  // (Re)initialise whenever a different record opens.
  useEffect(() => {
    if (!record) return;
    setError(''); setApplyMsg(''); setProgress(0); setSelectedVitals({});
    setApproved(!!record.parse_approved);
    setApprovedRole(record.parse_approved_role || null);
    if (record.ai_parsed && record.parsed_data) {
      setResult(record.parsed_data); // show cached without re-calling the engine
    } else {
      setResult(null);
      runParser(record, engine);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [record?.id]);

  // Default every detected vital to checked when a result loads.
  useEffect(() => {
    if (!result) return;
    const all = {};
    VITAL_FIELDS.forEach(f => { if (result.vitals?.[f.ocr] != null) all[f.ocr] = true; });
    setSelectedVitals(all);
  }, [result]);

  async function runParser(rec, eng) {
    setLoading(true); setError(''); setProgress(0);
    try {
      let parsed;
      if (eng === 'tesseract') {
        const url = await signedRecordUrl(rec.file_url);
        parsed = await parseDocumentWithTesseract({ url }, {
          onProgress: m => { if (m.progress != null) setProgress(m.progress); },
        });
      } else {
        parsed = await parseDocumentWithGemini({ path: recordPath(rec.file_url) });
      }
      setResult(parsed);
      // Persist via RPC so it works for the doctor too (doctors can't UPDATE
      // medical_records under RLS).
      try {
        await saveParsedRecord(rec.id, parsed, mapRecordType(parsed.document_type));
        onChange?.();
      } catch (e) { console.warn('parsed_data persist failed', e); }
    } catch (e) {
      setError(humaneError(e, 'OCR failed.'));
    } finally {
      setLoading(false);
    }
  }

  const reparseWith = (eng) => { setEngine(eng); setResult(null); runParser(record, eng); };
  const toggleVital = (k) => setSelectedVitals(s => ({ ...s, [k]: !s[k] }));

  async function approveAndApply() {
    if (!record || !result) return;
    setApplying(true); setApplyMsg('');
    try {
      const vitals = mapVitalsForApply(result, selectedVitals);
      const labs = mapLabsForApply(result);
      const summary = await applyParsedRecord(record.id, vitals, labs);
      setApproved(true);
      setApprovedRole(summary?.approved_role || null);
      const v = summary?.vitals_written, l = summary?.labs_written;
      setApplyMsg(v && l ? t('records.addedVitalsLabs') : v ? t('records.addedVitals') : l ? t('records.addedLabs') : t('records.approvedNoData'));
      onChange?.();
    } catch (e) {
      setApplyMsg(humaneError(e, 'Apply failed.'));
    } finally {
      setApplying(false);
    }
  }

  const approvedLabel = approvedRole === 'doctor' ? t('records.approvedByDoctor') : t('records.approvedByPatient');

  return (
    <Modal open={!!record} onClose={onClose} title={record?.file_name || 'Parsed Document'} width={640}>
      {/* Engine picker */}
      <div style={{
        display: 'flex', gap: 8, alignItems: 'center', marginBottom: 14,
        padding: '10px 12px', background: 'var(--surface-alt)', borderRadius: 12, border: '1px solid var(--border)',
        flexWrap: 'wrap',
      }}>
        <span style={{ fontSize: 12, fontWeight: 700, color: 'var(--text-muted)' }}>{t('records.engine')}</span>
        {[{ id: 'gemini', label: t('records.engineGemini') }, { id: 'tesseract', label: t('records.engineTesseract') }].map(opt => (
          <button
            key={opt.id}
            onClick={() => reparseWith(opt.id)}
            disabled={loading}
            style={{
              padding: '6px 13px', borderRadius: 999, fontSize: 12, fontWeight: 700,
              border: `1px solid ${engine === opt.id ? 'transparent' : 'var(--border)'}`,
              background: engine === opt.id ? 'var(--accent)' : 'var(--surface)',
              color: engine === opt.id ? 'var(--on-accent)' : 'var(--text-secondary)',
              cursor: loading ? 'wait' : 'pointer', fontFamily: 'var(--font-sans)',
            }}
          >
            {opt.label}
          </button>
        ))}
        <span style={{ fontSize: 11, color: 'var(--text-muted)', marginLeft: 'auto' }}>{t('records.engineNote')}</span>
      </div>

      {loading && (
        <div style={{ padding: 16, textAlign: 'center', color: 'var(--text-secondary)' }}>
          <div>{engine === 'tesseract' ? t('records.ocrReadingTesseract') : t('records.ocrReading')}</div>
          {engine === 'tesseract' && progress > 0 && (
            <div style={{ maxWidth: 240, margin: '10px auto 0' }}>
              <div style={{ height: 6, background: 'var(--sunk)', borderRadius: 99, overflow: 'hidden' }}>
                <div style={{ width: `${Math.round(progress * 100)}%`, height: '100%', background: 'var(--accent)', transition: 'width 0.2s' }} />
              </div>
              <div style={{ fontSize: 11, marginTop: 4, color: 'var(--text-muted)' }}>{Math.round(progress * 100)}%</div>
            </div>
          )}
        </div>
      )}
      {error && (
        <div style={{ background: 'var(--danger-light)', border: '1px solid color-mix(in srgb, var(--danger) 28%, transparent)', borderRadius: 10, padding: '10px 14px', marginBottom: 12 }}>
          <span style={{ fontSize: 13, color: 'var(--danger)' }}>{error}</span>
        </div>
      )}

      {result && !loading && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 18, fontSize: 13 }}>
          <MetaRow label={t('records.ocrDocumentType')} value={result.document_type} />
          <MetaRow label={t('records.ocrReportDate')} value={result.report_date} />
          <MetaRow label={t('records.ocrPatient')} value={result.patient_name} />

          {/* Vitals */}
          <Section title={t('records.ocrVitalsDetected')}>
            {hasAny(result.vitals) ? (
              <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(200px, 1fr))', gap: 8 }}>
                {VITAL_FIELDS.map(f => {
                  const v = result.vitals?.[f.ocr];
                  if (v == null) return null;
                  const checked = !!selectedVitals[f.ocr];
                  return (
                    <label key={f.ocr} style={{
                      display: 'flex', alignItems: 'center', gap: 8, padding: '8px 10px',
                      border: `1px solid ${checked ? 'var(--accent)' : 'var(--border)'}`,
                      borderRadius: 11, cursor: 'pointer', background: checked ? 'var(--teal-light)' : 'var(--surface-alt)',
                    }}>
                      <input type="checkbox" checked={checked} onChange={() => toggleVital(f.ocr)} />
                      <div>
                        <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>{f.label}</div>
                        <div style={{ fontWeight: 700 }}>{String(v)} <span style={{ fontSize: 11, fontWeight: 500, color: 'var(--text-muted)' }}>{f.unit}</span></div>
                      </div>
                    </label>
                  );
                })}
              </div>
            ) : (
              <div style={{ fontSize: 12, color: 'var(--text-muted)' }}>{t('records.ocrNoVitals')}</div>
            )}
          </Section>

          {/* Lab values */}
          {Array.isArray(result.lab_values) && result.lab_values.length > 0 && (
            <Section title={t('records.ocrLabValues')}>
              <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
                {result.lab_values.map((l, i) => (
                  <div key={i} style={{ display: 'flex', justifyContent: 'space-between', gap: 12, padding: '8px 10px', border: '1px solid var(--border)', borderRadius: 11, fontSize: 12 }}>
                    <span style={{ fontWeight: 600 }}>{l.name}</span>
                    <span>
                      {l.value}{l.unit ? ` ${l.unit}` : ''}
                      {l.reference_range && <span style={{ color: 'var(--text-muted)', marginLeft: 6 }}>(ref {l.reference_range})</span>}
                      {l.flag && l.flag !== 'normal' && <Badge tone={l.flag === 'high' ? 'alert' : 'warn'} style={{ marginLeft: 8 }}>{l.flag}</Badge>}
                    </span>
                  </div>
                ))}
              </div>
            </Section>
          )}

          {/* Medications — review only */}
          {Array.isArray(result.medications) && result.medications.length > 0 && (
            <Section title={t('records.ocrMedications')}>
              <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
                {result.medications.map((m, i) => (
                  <div key={i} style={{ padding: '8px 10px', border: '1px solid var(--border)', borderRadius: 11, fontSize: 12 }}>
                    <div style={{ fontWeight: 600 }}>{m.name} {m.dosage && <span style={{ fontWeight: 500, color: 'var(--text-secondary)' }}>· {m.dosage}</span>}</div>
                    <div style={{ color: 'var(--text-muted)' }}>{[m.frequency, m.duration].filter(Boolean).join(' · ') || '—'}</div>
                    {m.notes && <div style={{ color: 'var(--text-secondary)', marginTop: 4 }}>{m.notes}</div>}
                  </div>
                ))}
              </div>
              <div style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 6 }}>{t('records.medsReviewNote')}</div>
            </Section>
          )}

          {result.diagnosis && <Section title={t('records.ocrDiagnosis')}><p style={{ fontSize: 13 }}>{result.diagnosis}</p></Section>}
          {result.findings && <Section title={t('records.ocrFindings')}><p style={{ fontSize: 13 }}>{result.findings}</p></Section>}
          {result.recommendations && <Section title={t('records.ocrRecommendations')}><p style={{ fontSize: 13 }}>{result.recommendations}</p></Section>}

          {/* Approve & apply */}
          <div style={{ borderTop: '1px solid var(--border)', paddingTop: 14, display: 'flex', flexDirection: 'column', gap: 8 }}>
            {approved ? (
              <Badge tone="good"><IconCheck size={13} /> {approvedLabel}</Badge>
            ) : (
              <p style={{ fontSize: 12, color: 'var(--text-muted)' }}>{t('records.approveHint')}</p>
            )}
            <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap' }}>
              <Button size="sm" icon={IconCheck} onClick={approveAndApply} disabled={applying}>
                {applying ? t('records.approving') : approved ? t('records.approveAgain') : t('records.approveApply')}
              </Button>
              {applyMsg && <span style={{ fontSize: 12, color: 'var(--text-secondary)' }}>{applyMsg}</span>}
            </div>
          </div>
        </div>
      )}
    </Modal>
  );
}

function MetaRow({ label, value }) {
  if (value == null || value === '') return null;
  return (
    <div style={{ display: 'flex', gap: 10, fontSize: 13 }}>
      <span style={{ color: 'var(--text-muted)', minWidth: 110 }}>{label}</span>
      <span style={{ fontWeight: 600 }}>{String(value)}</span>
    </div>
  );
}

function Section({ title, children }) {
  return (
    <div>
      <div style={{ fontSize: 12, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4, marginBottom: 8 }}>{title}</div>
      {children}
    </div>
  );
}

function hasAny(obj) {
  if (!obj || typeof obj !== 'object') return false;
  return Object.values(obj).some(v => v != null && v !== '');
}
