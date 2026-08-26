import { useEffect, useState } from 'react';
import { humaneError } from '../lib/humaneError';
import { Button, Badge, EmptyState, Input } from './UI';
import { IconDoc, IconCheck, IconX, IconChart } from './Icons';
import { supabase } from '../lib/supabase';
import { useI18n } from '../i18n';

const STATUS_TONE = { draft: 'warn', approved: 'good', dismissed: 'neutral' };
const RISK_TONE = { high: 'alert', moderate: 'warn', low: 'good' };
const SEVERITY_TONE = { high: 'alert', low: 'warn', watch: 'neutral' };

// supabase.functions.invoke surfaces non-2xx as an error whose body is on
// error.context (a Response). Pull the function's { error } string out of it.
async function invokeErrorMessage(error) {
  let msg = humaneError(error, 'Generation failed.');
  try {
    const body = await error?.context?.json?.();
    if (body?.error) msg = body.error;
  } catch { /* context not JSON — keep msg */ }
  return msg;
}

export default function DoctorAiSummary({ patient, doctorId }) {
  const { t, fmtDate } = useI18n();
  const [reports, setReports] = useState([]);
  const [loading, setLoading] = useState(true);
  const [lang, setLang] = useState('en');
  const [generating, setGenerating] = useState(false);
  const [genError, setGenError] = useState('');
  const [busyId, setBusyId] = useState(null);
  const [notes, setNotes] = useState({}); // reportId -> draft note text

  const patientId = patient?.id;

  const load = async () => {
    if (!patientId) return;
    setLoading(true);
    const { data } = await supabase
      .from('ai_reports')
      .select('id, report_type, content, risk_level, status, generated_by, lang, period_start, period_end, created_at, reviewed_at, feedback(note, approved, created_at)')
      .eq('patient_id', patientId)
      .order('created_at', { ascending: false })
      .limit(20);
    setReports(data || []);
    setLoading(false);
  };

  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { load(); }, [patientId]);

  const generate = async () => {
    setGenError('');
    setGenerating(true);
    const { data, error } = await supabase.functions.invoke('generate-patient-summary', {
      body: { patient_id: patientId, lang },
    });
    setGenerating(false);
    if (error) { setGenError(await invokeErrorMessage(error)); return; }
    if (data?.report) setReports(prev => [data.report, ...prev]);
    else await load();
  };

  const review = async (report, approved) => {
    setBusyId(report.id);
    const note = (notes[report.id] || '').trim();
    const { error: updErr } = await supabase
      .from('ai_reports')
      .update({
        status: approved ? 'approved' : 'dismissed',
        reviewed_by: doctorId,
        reviewed_at: new Date().toISOString(),
      })
      .eq('id', report.id);
    if (!updErr) {
      await supabase.from('feedback').insert({
        report_id: report.id,
        doctor_id: doctorId,
        note: note || null,
        approved,
      });
    }
    setBusyId(null);
    if (!updErr) {
      setNotes(n => { const c = { ...n }; delete c[report.id]; return c; });
      await load();
    }
  };

  return (
    <div>
      {/* Generate bar */}
      <div style={{
        display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap',
        padding: '12px 14px', borderRadius: 14, background: 'var(--surface-alt)',
        border: '1px solid var(--border)', marginBottom: 16,
      }}>
        <div style={{ flex: 1, minWidth: 180 }}>
          <div style={{ fontSize: 14, fontWeight: 800 }}>{t('aiSummary.title')}</div>
          <div style={{ fontSize: 12, color: 'var(--text-muted)', marginTop: 2 }}>{t('aiSummary.subtitle')}</div>
        </div>
        <div role="radiogroup" aria-label={t('aiSummary.language')} style={{ display: 'inline-flex', gap: 4, background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 999, padding: 3 }}>
          {[{ id: 'en', label: 'EN' }, { id: 'bn', label: 'বাং' }].map(o => (
            <button
              key={o.id}
              type="button"
              role="radio"
              aria-checked={lang === o.id}
              onClick={() => setLang(o.id)}
              style={{
                padding: '5px 12px', borderRadius: 999, fontSize: 12, fontWeight: 700,
                border: 'none', cursor: 'pointer', fontFamily: 'var(--font-sans)',
                background: lang === o.id ? 'var(--accent)' : 'transparent',
                color: lang === o.id ? 'var(--on-accent)' : 'var(--text-secondary)',
              }}
            >{o.label}</button>
          ))}
        </div>
        <Button size="sm" icon={IconChart} onClick={generate} disabled={generating}>
          {generating ? t('aiSummary.generating') : t('aiSummary.generate')}
        </Button>
      </div>

      {genError && (
        <div style={{ background: 'var(--danger-light)', border: '1px solid color-mix(in srgb, var(--danger) 28%, transparent)', borderRadius: 10, padding: '10px 14px', marginBottom: 14 }}>
          <span style={{ fontSize: 13, color: 'var(--danger)' }}>{genError}</span>
        </div>
      )}

      <div style={{
        fontSize: 11.5, color: 'var(--text-muted)', marginBottom: 14,
        display: 'flex', gap: 6, alignItems: 'flex-start',
      }}>
        <span aria-hidden style={{ marginTop: 1 }}>⚠</span>
        <span>{t('aiSummary.assistiveDisclaimer')}</span>
      </div>

      {loading ? (
        <div style={{ padding: 20, textAlign: 'center', color: 'var(--text-muted)', fontSize: 13 }}>{t('common.loading')}</div>
      ) : reports.length === 0 ? (
        <EmptyState icon={<IconDoc size={44} />} title={t('aiSummary.empty')} description={t('aiSummary.emptyDesc')} />
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          {reports.map(r => (
            <ReportCard
              key={r.id}
              report={r}
              t={t}
              fmtDate={fmtDate}
              busy={busyId === r.id}
              note={notes[r.id] || ''}
              onNote={(v) => setNotes(n => ({ ...n, [r.id]: v }))}
              onApprove={() => review(r, true)}
              onDismiss={() => review(r, false)}
            />
          ))}
        </div>
      )}
    </div>
  );
}

function ReportCard({ report, t, fmtDate, busy, note, onNote, onApprove, onDismiss }) {
  const c = report.content || {};
  const isDraft = report.status === 'draft';
  const fb = Array.isArray(report.feedback) ? report.feedback[0] : null;

  return (
    <div style={{
      border: `1.5px solid ${isDraft ? 'color-mix(in srgb, var(--warning) 45%, var(--border))' : 'var(--border)'}`,
      borderRadius: 16, background: 'var(--surface)', padding: 16,
    }}>
      {/* header row */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap', marginBottom: 10 }}>
        <Badge tone={STATUS_TONE[report.status] || 'neutral'}>{t(`aiSummary.status_${report.status}`)}</Badge>
        <Badge tone="neutral">{t(`aiSummary.gen_${report.generated_by || 'on_demand'}`)}</Badge>
        {report.risk_level && (
          <Badge tone={RISK_TONE[report.risk_level] || 'neutral'}>{t(`aiSummary.risk_${report.risk_level}`)}</Badge>
        )}
        <span style={{ marginLeft: 'auto', fontSize: 11.5, color: 'var(--text-muted)' }}>
          {report.period_start && report.period_end
            ? `${report.period_start} → ${report.period_end}`
            : fmtDate(report.created_at, { dateStyle: 'medium' })}
        </span>
      </div>

      {/* summary */}
      {c.summary && <p style={{ fontSize: 13.5, lineHeight: 1.55, color: 'var(--text)', margin: '0 0 12px' }}>{c.summary}</p>}

      {/* highlights */}
      {Array.isArray(c.highlights) && c.highlights.length > 0 && (
        <Section title={t('aiSummary.highlights')}>
          <ul style={{ margin: 0, paddingLeft: 18, display: 'flex', flexDirection: 'column', gap: 4 }}>
            {c.highlights.map((h, i) => <li key={i} style={{ fontSize: 13, color: 'var(--text-secondary)' }}>{String(h)}</li>)}
          </ul>
        </Section>
      )}

      {/* flagged values */}
      {Array.isArray(c.flagged_values) && c.flagged_values.length > 0 && (
        <Section title={t('aiSummary.flagged')}>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            {c.flagged_values.map((f, i) => (
              <div key={i} style={{
                display: 'flex', justifyContent: 'space-between', gap: 12, alignItems: 'center',
                padding: '7px 10px', border: '1px solid var(--border)', borderRadius: 10, fontSize: 12.5,
              }}>
                <span style={{ fontWeight: 600 }}>{f.label}</span>
                <span style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <span>{f.value}{f.reference ? <span style={{ color: 'var(--text-muted)', marginLeft: 6 }}>(ref {f.reference})</span> : null}</span>
                  {f.severity && <Badge tone={SEVERITY_TONE[f.severity] || 'neutral'}>{f.severity}</Badge>}
                </span>
              </div>
            ))}
          </div>
        </Section>
      )}

      {/* adherence */}
      {c.adherence && (c.adherence.note || c.adherence.exercise_sessions != null) && (
        <Section title={t('aiSummary.adherence')}>
          <div style={{ fontSize: 12.5, color: 'var(--text-secondary)' }}>
            {c.adherence.note || ''}
            {c.adherence.exercise_sessions != null && (
              <span style={{ color: 'var(--text-muted)' }}> · {t('aiSummary.sessionsCount', { n: c.adherence.exercise_sessions })}</span>
            )}
          </div>
        </Section>
      )}

      {/* recommendation */}
      {c.recommendation && (
        <Section title={t('aiSummary.recommendation')}>
          <p style={{ fontSize: 13, color: 'var(--text)', margin: 0 }}>{c.recommendation}</p>
        </Section>
      )}

      {/* review footer */}
      {isDraft ? (
        <div style={{ borderTop: '1px solid var(--border)', marginTop: 14, paddingTop: 12 }}>
          <Input
            placeholder={t('aiSummary.notePlaceholder')}
            value={note}
            onChange={e => onNote(e.target.value)}
            containerStyle={{ marginBottom: 10 }}
          />
          <div style={{ display: 'flex', gap: 8, justifyContent: 'flex-end', flexWrap: 'wrap' }}>
            <Button size="sm" variant="ghost" icon={IconX} onClick={onDismiss} disabled={busy}>
              {t('aiSummary.dismiss')}
            </Button>
            <Button size="sm" icon={IconCheck} onClick={onApprove} disabled={busy}>
              {busy ? t('aiSummary.saving') : t('aiSummary.approve')}
            </Button>
          </div>
        </div>
      ) : fb ? (
        <div style={{ borderTop: '1px solid var(--border)', marginTop: 14, paddingTop: 10, fontSize: 12, color: 'var(--text-muted)' }}>
          {t(report.status === 'approved' ? 'aiSummary.approvedNote' : 'aiSummary.dismissedNote')}
          {report.reviewed_at ? ` · ${fmtDate(report.reviewed_at, { dateStyle: 'medium' })}` : ''}
          {fb.note ? <div style={{ marginTop: 4, color: 'var(--text-secondary)', fontStyle: 'italic' }}>“{fb.note}”</div> : null}
        </div>
      ) : null}
    </div>
  );
}

function Section({ title, children }) {
  return (
    <div style={{ marginBottom: 12 }}>
      <div style={{ fontSize: 11, fontWeight: 700, color: 'var(--text-muted)', textTransform: 'uppercase', letterSpacing: 0.4, marginBottom: 6 }}>{title}</div>
      {children}
    </div>
  );
}
