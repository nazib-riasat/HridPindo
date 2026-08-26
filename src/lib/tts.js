import { supabase } from './supabase';

/* Text-to-speech via the `tts` Edge Function (IMPROVEMENTS A2).
   The GCP service-account key used to be IMPORTED INTO THIS FILE and shipped
   to every browser — it now lives server-side as a function secret, and the
   client only ever receives synthesized MP3 audio. Voices (en-US Neural2 /
   bn-IN Wavenet) are pinned server-side. */

export async function synthesizeSpeech(text, { lang } = {}) {
  if (!text?.trim()) return null;
  const { data, error } = await supabase.functions.invoke('tts', {
    body: { text, lang: lang === 'bn' ? 'bn' : 'en' },
  });
  if (error) {
    let msg = error.message || 'TTS failed.';
    try {
      const body = await error.context?.json?.();
      if (body?.error) msg = body.error;
    } catch { /* keep msg */ }
    throw new Error(msg);
  }
  if (data?.error) throw new Error(data.error);
  if (!data?.audioContent) return null;
  return `data:audio/mp3;base64,${data.audioContent}`;
}

export async function speak(text, options) {
  const url = await synthesizeSpeech(text, options);
  if (!url) return null;
  const audio = new Audio(url);
  await audio.play();
  return audio;
}
