import { useEffect, useState } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Card, Badge, EmptyState, Button, PageHead, IconChip } from '../../components/UI';
import { IconDoc, IconUpload, IconChart, IconPill, IconPulse } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import { signedRecordUrl } from '../../lib/records';
import ParsedRecordModal from '../../components/ParsedRecordModal';
import { useT } from '../../i18n';

const BUCKET = 'medical-reports';
const MAX_SIZE = 10 * 1024 * 1024;

const recordIcon = (rec) => {
  if (rec.record_type === 'Lab Report') return IconChart;
  if (rec.record_type === 'Prescription') return IconPill;
  if (rec.record_type === 'Imaging') return IconPulse;
  return IconDoc;
};

export default function PatientRecords() {
  const { profile } = useAuth();
  const t = useT();
  const patientId = profile?.patients?.[0]?.user_id || profile?.id || null;

  const [records, setRecords] = useState([]);
  const [dragOver, setDragOver] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [error, setError] = useState('');
  const [ocrRec, setOcrRec] = useState(null); // record open in the parse modal

  async function refresh() {
    if (!patientId) return;
    const { data } = await supabase
      .from('medical_records')
      .select('*')
      .eq('patient_id', patientId)
      .order('uploaded_at', { ascending: false });
    setRecords(data || []);
  }

  useEffect(() => { refresh(); }, [patientId]);

  const handleUpload = async (fileList) => {
    if (!patientId || !fileList?.length) return;
    setError('');
    setUploading(true);

    try {
      const files = Array.from(fileList);
      let uploaded = 0;
      for (const file of files) {
        if (file.size > MAX_SIZE) {
          setError(`${file.name} is larger than 10MB and was skipped.`);
          continue;
        }
        const safeName = file.name.replace(/[^a-zA-Z0-9._-]/g, '_');
        const path = `${patientId}/${Date.now()}-${safeName}`;
        const { error: upErr } = await supabase.storage
          .from(BUCKET)
          .upload(path, file, { upsert: false, contentType: file.type || undefined });
        if (upErr) {
          console.error('storage upload error', upErr);
          // Match the RAW error: humaneError() deliberately destroys exactly the
          // detail this branch tests for, so sanitising first kills the recovery.
          const rawUp = upErr?.message || String(upErr);
          if (/not found|does not exist|Bucket/i.test(rawUp)) {
            throw new Error(`Storage bucket "${BUCKET}" is missing. Create it in Supabase → Storage.`);
          }
          throw upErr;
        }

        const ext = file.name.split('.').pop()?.toLowerCase();
        const fileType = ext === 'pdf' ? 'pdf'
          : ['jpg', 'jpeg', 'png', 'webp', 'gif'].includes(ext) ? 'image'
          : ext || 'other';

        const { error: insErr } = await supabase.from('medical_records').insert({
          patient_id: patientId,
          file_name: file.name,
          // PRIVATE bucket (A1): store the storage PATH; views mint signed URLs.
          file_url: path,
          file_type: fileType,
          record_type: 'Uploaded Document',
        });
        if (insErr) {
          console.error('medical_records insert error', insErr);
          throw new Error(`Uploaded to storage but DB insert failed: ${humaneError(insErr)}`);
        }
        uploaded += 1;
      }
      if (uploaded > 0) await refresh();
    } catch (err) {
      setError(humaneError(err, 'Upload failed.'));
    } finally {
      setUploading(false);
    }
  };

  return (
    <div>
      <PageHead title={t('records.title')} />

      {/* Upload Area */}
      <Card style={{ marginBottom: 18 }}>
        <h2 style={{ fontSize: 16, fontWeight: 800, marginBottom: 6 }}>{t('records.uploadTitle')}</h2>
        <p style={{ fontSize: 13, color: 'var(--text-muted)', marginBottom: 16 }}>
          {t('records.uploadBlurb')}
        </p>
        {error && (
          <div style={{ background: 'var(--danger-light)', border: '1px solid color-mix(in srgb, var(--danger) 28%, transparent)', borderRadius: 10, padding: '10px 14px', marginBottom: 12 }}>
            <span style={{ fontSize: 13, color: 'var(--danger)' }}>{error}</span>
          </div>
        )}
        <div
          onDragOver={e => { e.preventDefault(); setDragOver(true); }}
          onDragLeave={() => setDragOver(false)}
          onDrop={e => { e.preventDefault(); setDragOver(false); handleUpload(e.dataTransfer.files); }}
          onClick={() => document.getElementById('file-upload')?.click()}
          style={{
            border: `2px dashed ${dragOver ? 'var(--accent)' : 'var(--border)'}`,
            borderRadius: 18, padding: '38px 24px', textAlign: 'center',
            cursor: uploading ? 'wait' : 'pointer', transition: 'all 0.2s',
            background: dragOver ? 'var(--teal-light)' : 'var(--surface-alt)',
            opacity: uploading ? 0.7 : 1,
          }}
        >
          <input id="file-upload" type="file" multiple accept=".pdf,.jpg,.jpeg,.png,.webp" style={{ display: 'none' }} onChange={e => handleUpload(e.target.files)} />
          <IconChip icon={IconUpload} size={54} r={16} iconSize={28} style={{ margin: '0 auto 12px' }} />
          <p style={{ fontSize: 15, fontWeight: 700, color: 'var(--text)', marginTop: 12 }}>
            {uploading ? t('common.uploading') : t('records.dropZone')}
          </p>
          <p style={{ fontSize: 12.5, color: 'var(--text-muted)', marginTop: 4 }}>{t('records.fileTypes')}</p>
        </div>
      </Card>

      {/* Records List */}
      <Card>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 18 }}>
          <h2 style={{ fontSize: 18, fontWeight: 800 }}>{t('records.yourDocuments')}</h2>
          <span style={{ fontSize: 13, color: 'var(--text-muted)', fontWeight: 600 }}>{records.length} file{records.length === 1 ? '' : 's'}</span>
        </div>

        {records.length === 0 ? (
          <EmptyState icon={<IconDoc size={44} />} title={t('records.noRecords')} description={t('records.noRecordsSub')} />
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 11 }}>
            {records.map(rec => (
              <div key={rec.id} style={{
                display: 'flex', alignItems: 'center', gap: 15, padding: '15px 16px',
                borderRadius: 15, border: '1px solid var(--border)', background: 'var(--surface-alt)',
                flexWrap: 'wrap',
              }}>
                <IconChip icon={recordIcon(rec)} tone="neutral" size={46} r={12} />
                <div style={{ flex: 1, minWidth: 160 }}>
                  <div style={{ fontWeight: 700, fontSize: 14.5, color: 'var(--text)', marginBottom: 2, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{rec.file_name}</div>
                  <div style={{ fontSize: 12.5, color: 'var(--text-muted)' }}>{rec.record_type || 'Document'} · {new Date(rec.uploaded_at).toLocaleDateString()}</div>
                </div>
                <div style={{ display: 'flex', alignItems: 'center', gap: 9, flexWrap: 'wrap' }}>
                  {rec.parse_approved
                    ? <Badge tone="good">{t('records.approvedTag')}</Badge>
                    : <Badge tone={rec.ai_parsed ? 'accent' : 'warn'}>{rec.ai_parsed ? t('records.aiParsed') : t('records.pending')}</Badge>}
                  <Button size="sm" variant={rec.ai_parsed ? 'soft' : 'outline'} onClick={() => setOcrRec(rec)}>
                    {rec.ai_parsed ? t('records.viewAiData') : t('records.parseWithAi')}
                  </Button>
                  <button
                    onClick={async () => {
                      try {
                        const url = await signedRecordUrl(rec.file_url);
                        if (url) window.open(url, '_blank', 'noopener');
                      } catch (e) { setError(humaneError(e, 'Could not open file.')); }
                    }}
                    style={{
                      padding: '8px 14px', borderRadius: 12, border: '1.5px solid var(--border)',
                      background: 'var(--surface)', cursor: 'pointer', fontSize: 13.5, fontWeight: 700,
                      color: 'var(--accent-ink)', fontFamily: 'var(--font-sans)',
                    }}
                  >{t('common.view')}</button>
                </div>
              </div>
            ))}
          </div>
        )}
      </Card>

      <ParsedRecordModal record={ocrRec} onClose={() => setOcrRec(null)} onChange={refresh} />
    </div>
  );
}
