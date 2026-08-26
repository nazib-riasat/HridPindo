import { supabase } from './supabase';

/* Speech-to-text via the `stt` Edge Function (IMPROVEMENTS A3).
   The Deepgram key used to ship in the browser bundle (VITE_DEEPGRAM_API_KEY);
   it now lives server-side. Language is forced (en|bn) because Deepgram
   mis-classifies Bangla as Hindi when left to auto-detect. */

function blobToBase64(blob) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const result = reader.result;
      const idx = typeof result === 'string' ? result.indexOf(',') : -1;
      resolve(idx >= 0 ? result.slice(idx + 1) : result);
    };
    reader.onerror = () => reject(reader.error || new Error('Audio read failed'));
    reader.readAsDataURL(blob);
  });
}

export async function transcribeAudio(blob, { language = 'en' } = {}) {
  if (!blob || blob.size === 0) throw new Error('Empty audio — nothing to transcribe.');

  const audio = await blobToBase64(blob);
  const { data, error } = await supabase.functions.invoke('stt', {
    body: { audio, mime: blob.type || 'audio/webm', language: language === 'bn' ? 'bn' : 'en' },
  });
  if (error) {
    let msg = error.message || 'Transcription failed.';
    try {
      const body = await error.context?.json?.();
      if (body?.error) msg = body.error;
    } catch { /* keep msg */ }
    throw new Error(msg);
  }
  if (data?.error) throw new Error(data.error);
  return data?.transcript || '';
}

export function createRecorder() {
  let mediaRecorder = null;
  let chunks = [];
  let stream = null;

  const start = async () => {
    stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    const mime = MediaRecorder.isTypeSupported('audio/webm;codecs=opus')
      ? 'audio/webm;codecs=opus'
      : 'audio/webm';
    mediaRecorder = new MediaRecorder(stream, { mimeType: mime });
    chunks = [];
    mediaRecorder.ondataavailable = e => { if (e.data.size > 0) chunks.push(e.data); };
    mediaRecorder.start();
  };

  const stop = () => new Promise((resolve) => {
    if (!mediaRecorder) return resolve(null);
    mediaRecorder.onstop = () => {
      const blob = new Blob(chunks, { type: mediaRecorder.mimeType });
      stream?.getTracks().forEach(t => t.stop());
      stream = null;
      mediaRecorder = null;
      resolve(blob);
    };
    mediaRecorder.stop();
  });

  return { start, stop };
}
