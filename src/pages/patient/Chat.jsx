import { useState, useRef, useEffect } from 'react';
import { humaneError } from '../../lib/humaneError';
import { Button, EmptyState, Card, IconChip } from '../../components/UI';
import { IconChat, IconMic, IconSend, IconDoc, IconX, HeartLogo } from '../../components/Icons';
import { supabase } from '../../lib/supabase';
import { useAuth } from '../../context/AuthContext';
import { chatWithGemini } from '../../lib/ai';
import { signedRecordUrl } from '../../lib/records';
import { createRecorder, transcribeAudio } from '../../lib/stt';
import { speak } from '../../lib/tts';
import { detectDocumentIntent, resolveRosterPatient } from '../../lib/chatIntents';
import TrendChart from '../../components/TrendChart';
import { useI18n } from '../../i18n';

export default function PatientChat() {
  const { profile } = useAuth();
  const { t, lang } = useI18n();
  const isDoctor = profile?.role === 'doctor';
  const patientId = !isDoctor ? (profile?.patients?.[0]?.user_id || profile?.id || null) : null;

  const [messages, setMessages] = useState([]);
  const [input, setInput] = useState('');
  const [loading, setLoading] = useState(false);
  const [records, setRecords] = useState([]);
  const [showMention, setShowMention] = useState(false);
  const [recording, setRecording] = useState(false);
  const [transcribing, setTranscribing] = useState(false);
  const [voiceMode, setVoiceMode] = useState(false);
  const [error, setError] = useState('');
  const recorderRef = useRef(null);
  const bottomRef = useRef(null);
  const audioRef = useRef(null);

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages]);

  useEffect(() => {
    if (isDoctor) {
      supabase
        .from('patients')
        .select('user_id, diagnosis, users!patients_user_id_fkey(full_name)')
        .eq('assigned_doctor_id', profile?.id)
        .limit(50)
        .then(({ data }) => setRecords((data || []).map(p => ({
          id: p.user_id,
          file_name: p.users?.full_name || `Patient #${p.user_id}`,
          record_type: p.diagnosis || 'patient',
        }))));
      return;
    }
    if (!patientId) return;

    supabase
      .from('ai_chats')
      .select('role, message, created_at')
      .eq('patient_id', patientId)
      .order('created_at', { ascending: true })
      .limit(50)
      .then(({ data }) => {
        if (data) setMessages(data.map(d => ({ role: d.role, content: d.message })));
      });

    supabase
      .from('medical_records')
      .select('id, file_name, record_type, parsed_data')
      .eq('patient_id', patientId)
      .order('uploaded_at', { ascending: false })
      .then(({ data }) => setRecords(data || []));
  }, [patientId, isDoctor, profile?.id]);

  async function persistMessage(role, message) {
    if (isDoctor || !patientId) return;
    await supabase.from('ai_chats').insert({ patient_id: patientId, role, message });
  }

  // Both chat modes are server-side agents now (gemini-chat gathers the
  // caller's data through scoped tools), so the client sends no context.
  async function buildPatientContext() {
    return null;
  }

  // Private bucket: mint a short-lived signed URL on click, then open it.
  const openRecord = async (rec) => {
    try {
      const url = await signedRecordUrl(rec.file_url);
      if (url) window.open(url, '_blank', 'noopener');
    } catch (e) { setError(humaneError(e, 'Could not open document.')); }
  };

  // "Show me the documents / lab report / files" → fetch the relevant records
  // and render them as clickable links (doctor: for a named patient).
  const runDocuments = async (text, typeFilter) => {
    const pushAssistant = (content, extra = {}) => setMessages(prev => [...prev, { role: 'assistant', content, ...extra }]);
    let pid = patientId;
    let who = '';
    if (isDoctor) {
      const r = resolveRosterPatient(text, records);
      if (r.kind === 'none') { pushAssistant(t('chat.docsNeedPatient', { names: records.slice(0, 5).map(x => x.file_name).join(', ') || '—' })); return; }
      if (r.kind === 'many') { pushAssistant(t('chat.summaryAmbiguous', { names: r.candidates.map(c => c.file_name).join(', ') })); return; }
      pid = r.patient.id;
      who = r.patient.file_name;
    }
    if (!pid) { pushAssistant(t('chat.docsNone')); return; }

    const { data } = await supabase
      .from('medical_records')
      .select('id, file_name, record_type, file_type, file_url, uploaded_at')
      .eq('patient_id', pid)
      .order('uploaded_at', { ascending: false })
      .limit(40);
    const all = data || [];
    let docs = typeFilter ? all.filter(d => (d.record_type || '').toLowerCase().includes(typeFilter)) : all;
    if (docs.length === 0 && typeFilter && all.length > 0) docs = all; // no type match → show all
    if (docs.length === 0) { pushAssistant(t('chat.docsNone')); return; }

    // Pre-mint signed URLs (1 h) so image reports render inline in the chat.
    const IMG_EXT = ['jpg', 'jpeg', 'png', 'webp', 'gif', 'heic', 'heif'];
    const withUrls = await Promise.all(docs.map(async (d) => {
      let url = null;
      try { url = await signedRecordUrl(d.file_url); } catch { /* keep null → falls back to a link */ }
      const ext = (d.file_name || '').split('.').pop()?.toLowerCase();
      const isImage = d.file_type === 'image' || IMG_EXT.includes(ext);
      return { ...d, url, isImage };
    }));

    const header = who
      ? t('chat.docsHeaderDoctor', { name: who, n: withUrls.length })
      : t('chat.docsHeader', { n: withUrls.length });
    pushAssistant(header, { kind: 'documents', docs: withUrls });
  };

  const sendText = async (text) => {
    const userMsg = { role: 'user', content: text };
    const nextMessages = [...messages, userMsg];
    setMessages(nextMessages);
    setInput('');
    setLoading(true);
    setError('');

    try {
      await persistMessage('user', userMsg.content);

      // Tool: "show me the documents/lab report/files" → clickable record links.
      // (Doctor data questions — summaries, trends, charts — are handled by the
      // gemini-chat agent server-side; only the signed-URL document flow stays
      // client-side because the browser mints the URLs.)
      const docIntent = detectDocumentIntent(text);
      if (docIntent.kind === 'documents') { await runDocuments(text, docIntent.typeFilter); return; }

      const patientContext = await buildPatientContext();
      // Cap the history sent to the model (the gemini-chat Edge Function does the
      // same) — otherwise a long conversation grows the payload without bound.
      const { text: reply, charts } = await chatWithGemini(nextMessages.slice(-12), { patientContext, lang });
      const assistantMsg = { role: 'assistant', content: reply, ...(charts.length ? { charts } : {}) };
      setMessages(prev => [...prev, assistantMsg]);
      await persistMessage('assistant', reply);

      if (voiceMode) {
        try {
          audioRef.current?.pause();
          audioRef.current = await speak(reply, { lang });
        } catch (ttsErr) {
          console.error('TTS error', ttsErr);
          setError(`TTS failed: ${humaneError(ttsErr)}`);
        }
      }
    } catch (err) {
      console.error('Gemini error', err);
      setError(humaneError(err, 'AI request failed.'));
    } finally {
      setLoading(false);
    }
  };

  const handleSend = async () => {
    if (!input.trim() || loading) return;
    await sendText(input);
  };

  const handleKeyDown = (e) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      handleSend();
    }
    if (e.key === '@') setShowMention(true);
  };

  const insertMention = (fileName) => {
    setInput(prev => prev + `@${fileName} `);
    setShowMention(false);
  };

  const startRecording = async () => {
    setError('');
    try {
      recorderRef.current = createRecorder();
      await recorderRef.current.start();
      setRecording(true);
    } catch (err) {
      setError('Microphone permission denied.');
    }
  };

  const stopRecording = async () => {
    if (!recorderRef.current) return;
    setRecording(false);
    setTranscribing(true);
    setError('');
    try {
      const blob = await recorderRef.current.stop();
      recorderRef.current = null;
      if (!blob || blob.size === 0) {
        setError('No audio captured. Please try again.');
        return;
      }
      const transcript = await transcribeAudio(blob, { language: lang });
      if (!transcript) {
        setError("Couldn't understand audio. Try speaking louder or closer to the mic.");
        return;
      }
      await sendText(transcript);
    } catch (err) {
      console.error('STT error', err);
      setError(humaneError(err, 'Transcription failed.'));
    } finally {
      setTranscribing(false);
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', height: 'calc(100vh - 110px)' }}>
      {/* Header */}
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 16, flexWrap: 'wrap', gap: 12 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
          <IconChip icon={IconChat} size={46} r={14} iconSize={24} />
          <div>
            <h1 style={{ fontSize: 21, fontWeight: 800 }}>{isDoctor ? t('chat.titleDoctor') : t('chat.title')}</h1>
            <div style={{ fontSize: 13, color: 'var(--text-muted)' }}>{t('chat.poweredBy')}</div>
          </div>
        </div>
        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 9, fontSize: 13.5, color: 'var(--text-secondary)', fontWeight: 600, cursor: 'pointer' }}>
          <span
            onClick={() => setVoiceMode(v => !v)}
            style={{ width: 42, height: 25, borderRadius: 99, background: voiceMode ? 'var(--accent)' : 'var(--sunk)', position: 'relative', transition: 'background 0.2s' }}
          >
            <span style={{ position: 'absolute', top: 3, left: voiceMode ? 20 : 3, width: 19, height: 19, borderRadius: 99, background: '#fff', transition: 'left 0.2s', boxShadow: '0 1px 2px rgba(0,0,0,0.3)' }} />
          </span>
          {t('chat.speakResponses')}
        </label>
      </div>

      {error && (
        <div style={{ background: 'var(--danger-light)', border: '1px solid color-mix(in srgb, var(--danger) 28%, transparent)', borderRadius: 10, padding: '10px 14px', marginBottom: 12 }}>
          <span style={{ fontSize: 13, color: 'var(--danger)' }}>{error}</span>
        </div>
      )}

      {/* Conversation card */}
      <Card pad={0} style={{ flex: 1, display: 'flex', flexDirection: 'column', overflow: 'hidden', minHeight: 360 }}>
        <div style={{ flex: 1, overflowY: 'auto', padding: '22px', display: 'flex', flexDirection: 'column', gap: 16 }}>
          {messages.length === 0 && !loading && (
            <EmptyState
              icon={<IconChat size={44} />}
              title={isDoctor ? t('chat.emptyDoctorTitle') : t('chat.emptyPatientTitle')}
              description={isDoctor ? t('chat.emptyDoctorDesc') : t('chat.emptyPatientDesc')}
            />
          )}
          {messages.map((msg, i) => (
            <div key={i} style={{ display: 'flex', justifyContent: msg.role === 'user' ? 'flex-end' : 'flex-start' }}>
              <div style={{
                maxWidth: Array.isArray(msg.charts) && msg.charts.length ? 'min(560px, 96%)' : '74%',
                width: Array.isArray(msg.charts) && msg.charts.length ? '100%' : undefined,
                padding: '14px 17px', borderRadius: 18,
                background: msg.role === 'user' ? 'var(--accent)' : 'var(--surface-alt)',
                color: msg.role === 'user' ? 'var(--on-accent)' : 'var(--text)',
                border: msg.role === 'assistant' ? '1px solid var(--border)' : 'none',
                borderBottomRightRadius: msg.role === 'user' ? 6 : 18,
                borderBottomLeftRadius: msg.role === 'assistant' ? 6 : 18,
                fontSize: 14.5, lineHeight: 1.6, whiteSpace: 'pre-wrap',
              }}>
                {msg.role === 'assistant' && (
                  <div style={{ display: 'flex', alignItems: 'center', gap: 7, marginBottom: 8 }}>
                    <HeartLogo size={16} color="var(--accent)" beat={false} />
                    <span style={{ fontSize: 12, fontWeight: 700, color: 'var(--accent-ink)' }}>HridPindo AI</span>
                  </div>
                )}
                {msg.content}
                {Array.isArray(msg.charts) && msg.charts.map((c, ci) => (
                  <TrendChart key={ci} spec={c} />
                ))}
                {msg.kind === 'documents' && Array.isArray(msg.docs) && (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: 12, marginTop: 10 }}>
                    {msg.docs.map(d => (
                      d.isImage && d.url ? (
                        // Image report → show it inline; tap to open full size.
                        <div key={d.id} style={{ display: 'flex', flexDirection: 'column', gap: 5 }}>
                          <img
                            src={d.url}
                            alt={d.file_name}
                            onClick={() => window.open(d.url, '_blank', 'noopener')}
                            style={{
                              maxWidth: '100%', maxHeight: 360, borderRadius: 12, cursor: 'zoom-in',
                              border: '1px solid var(--border)', objectFit: 'contain', background: 'var(--surface)',
                            }}
                          />
                          <span style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>
                            {d.file_name}{d.record_type ? ` · ${d.record_type}` : ''}
                          </span>
                        </div>
                      ) : (
                        // PDF / other → a link that mints a fresh signed URL on click.
                        <button
                          key={d.id}
                          type="button"
                          onClick={() => openRecord(d)}
                          style={{
                            display: 'flex', alignItems: 'center', gap: 10, textAlign: 'left',
                            padding: '10px 12px', borderRadius: 12, border: '1px solid var(--border)',
                            background: 'var(--surface)', cursor: 'pointer', fontFamily: 'var(--font-sans)', width: '100%',
                          }}
                        >
                          <IconDoc size={17} style={{ color: 'var(--accent-ink)', flexShrink: 0 }} />
                          <span style={{ flex: 1, minWidth: 0 }}>
                            <span style={{ display: 'block', fontSize: 13.5, fontWeight: 700, color: 'var(--text)', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{d.file_name}</span>
                            <span style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>{d.record_type || t('chat.docGeneric')}{d.uploaded_at ? ` · ${new Date(d.uploaded_at).toLocaleDateString()}` : ''}</span>
                          </span>
                          <span style={{ fontSize: 12, fontWeight: 700, color: 'var(--accent-ink)', flexShrink: 0 }}>{t('chat.docOpen')}</span>
                        </button>
                      )
                    ))}
                  </div>
                )}
              </div>
            </div>
          ))}
          {loading && (
            <div style={{ display: 'flex', justifyContent: 'flex-start' }}>
              <div style={{ padding: '14px 18px', borderRadius: 18, background: 'var(--surface-alt)', border: '1px solid var(--border)' }}>
                <div style={{ display: 'flex', gap: 6 }}>
                  {[0, 1, 2].map(i => (
                    <div key={i} style={{
                      width: 8, height: 8, borderRadius: '50%', background: 'var(--accent)',
                      animation: `bounce 1.2s ease-in-out ${i * 0.2}s infinite`,
                    }} />
                  ))}
                </div>
              </div>
            </div>
          )}
          <div ref={bottomRef} />
        </div>

        {/* @Mention Dropdown */}
        {showMention && (
          <div style={{
            background: 'var(--surface)', borderTop: '1px solid var(--border)',
            padding: 10, maxHeight: 220, overflowY: 'auto',
          }}>
            <div style={{ fontSize: 12, fontWeight: 700, color: 'var(--text-muted)', padding: '4px 8px', marginBottom: 4 }}>Reference a document</div>
            {records.length === 0 && (
              <div style={{ padding: '8px 12px', fontSize: 13, color: 'var(--text-muted)' }}>No uploaded records yet.</div>
            )}
            {records.map(f => (
              <div
                key={f.id}
                onClick={() => insertMention(f.file_name)}
                style={{
                  padding: '8px 12px', borderRadius: 10, cursor: 'pointer', display: 'flex', gap: 9, alignItems: 'center',
                  fontSize: 13, transition: 'background 0.15s',
                }}
                onMouseEnter={e => e.currentTarget.style.background = 'var(--surface-alt)'}
                onMouseLeave={e => e.currentTarget.style.background = 'transparent'}
              >
                <IconDoc size={16} style={{ color: 'var(--text-muted)' }} /> {f.file_name} <span style={{ fontSize: 11, color: 'var(--text-muted)' }}>({f.record_type || 'Document'})</span>
              </div>
            ))}
            <div style={{ padding: '4px 12px' }}>
              <button onClick={() => setShowMention(false)} style={{ fontSize: 12, color: 'var(--text-muted)', background: 'none', border: 'none', cursor: 'pointer' }}>Cancel</button>
            </div>
          </div>
        )}

        {/* Input Area */}
        <div style={{ display: 'flex', gap: 11, padding: '14px 16px', borderTop: '1px solid var(--border)', alignItems: 'center' }}>
          <button
            type="button"
            onClick={recording ? stopRecording : startRecording}
            disabled={transcribing || loading}
            aria-label={recording ? 'Stop recording' : 'Start recording'}
            style={{
              width: 46, height: 46, borderRadius: 13, border: `1.5px solid ${recording ? 'transparent' : 'var(--border)'}`,
              background: recording ? 'var(--danger)' : 'var(--surface-alt)',
              color: recording ? '#fff' : 'var(--accent-ink)', cursor: transcribing || loading ? 'not-allowed' : 'pointer',
              flexShrink: 0, display: 'flex', alignItems: 'center', justifyContent: 'center', transition: 'all 0.2s',
              fontSize: 16, fontWeight: 700,
            }}
            title={recording ? 'Stop & transcribe' : 'Record voice'}
          >
            {transcribing ? '…' : recording ? '■' : <IconMic size={20} />}
          </button>

          <input
            value={input}
            onChange={e => setInput(e.target.value)}
            onKeyDown={handleKeyDown}
            placeholder={recording ? t('chat.listening') : (isDoctor ? t('chat.placeholderDoctor') : t('chat.placeholder'))}
            style={{
              flex: 1, padding: '13px 17px', border: '1.5px solid var(--border)',
              borderRadius: 13, fontSize: 14.5, outline: 'none', background: 'var(--surface-alt)', color: 'var(--text)',
              transition: 'border-color 0.2s',
            }}
            onFocus={e => e.target.style.borderColor = 'var(--accent)'}
            onBlur={e => e.target.style.borderColor = 'var(--border)'}
          />
          <Button icon={IconSend} onClick={handleSend} disabled={!input.trim() || loading}>
            {loading ? t('common.sending') : t('common.send')}
          </Button>
        </div>
      </Card>

      <style>{`
        @keyframes bounce {
          0%, 80%, 100% { transform: translateY(0); }
          40% { transform: translateY(-8px); }
        }
      `}</style>
    </div>
  );
}
