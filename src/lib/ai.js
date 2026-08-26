import { supabase } from './supabase';

/* AI access layer — ALL model calls go through Edge Functions (gemini-chat /
   gemini-ocr) so no Gemini key ships in the browser bundle (IMPROVEMENTS A3).
   The prompts and the OCR JSON schema live server-side with the key. */

// Pull the function's { error } string out of a non-2xx functions.invoke result.
async function invokeError(error, fallback) {
  let msg = error?.message || fallback;
  try {
    const body = await error?.context?.json?.();
    if (body?.error) msg = body.error;
  } catch { /* context not JSON — keep msg */ }
  return new Error(msg);
}

// Remove common markdown noise so the chat bubble reads cleanly (belt-and-
// braces — the server already instructs plain prose).
// Keeps list dashes / numbered markers.
export function stripMarkdown(text) {
  if (!text) return '';
  let out = String(text);

  // Remove fenced code blocks and inline code markers, keeping content.
  out = out.replace(/```[a-zA-Z]*\n?/g, '').replace(/```/g, '');
  out = out.replace(/`([^`]+)`/g, '$1');

  // Bold: **x** or __x__
  out = out.replace(/\*\*([^*]+)\*\*/g, '$1');
  out = out.replace(/__([^_]+)__/g, '$1');

  // Italic: *x* or _x_  (avoid touching * at bullet starts)
  out = out.replace(/(^|[\s(])\*(?!\s)([^*\n]+?)\*(?=[\s.,;:!?)]|$)/g, '$1$2');
  out = out.replace(/(^|[\s(])_(?!\s)([^_\n]+?)_(?=[\s.,;:!?)]|$)/g, '$1$2');

  // Headings: leading #, ##, ### … up to 6
  out = out.replace(/^\s{0,3}#{1,6}\s+/gm, '');

  // Blockquote markers
  out = out.replace(/^\s{0,3}>\s?/gm, '');

  // Markdown links [text](url) → text (url)
  out = out.replace(/\[([^\]]+)\]\(([^)]+)\)/g, '$1 ($2)');

  // Convert "* item" bullets to "- item" (dash is easier on the eye)
  out = out.replace(/^(\s*)\*\s+/gm, '$1- ');

  // Horizontal rules
  out = out.replace(/^\s*([-*_])\1{2,}\s*$/gm, '');

  // Collapse any remaining stray asterisks that weren't part of emphasis
  out = out.replace(/\*+/g, '');

  // Tidy whitespace
  out = out.replace(/\n{3,}/g, '\n\n').trim();
  return out;
}

/** Chat via the gemini-chat Edge Function (server builds the core patient
 *  context; `patientContext` rides along as additional app-side context).
 *  Returns { text, charts } — charts is the doctor-mode agent's chart specs
 *  (always [] in patient mode). */
export async function chatWithGemini(messages, { patientContext, lang = 'en' } = {}) {
  const { data, error } = await supabase.functions.invoke('gemini-chat', {
    body: { messages, lang, context: patientContext ?? null },
  });
  if (error) throw await invokeError(error, 'AI request failed.');
  if (data?.error) throw new Error(data.error);
  return {
    text: stripMarkdown(data?.reply || ''),
    charts: Array.isArray(data?.charts) ? data.charts : [],
  };
}

export async function summarizeReport(reportText, { lang = 'en' } = {}) {
  const { text } = await chatWithGemini([
    { role: 'user', content: `Summarize the following medical report for a cardiac patient in 4-6 bullet points. Highlight abnormal values and what they mean. Report:\n\n${reportText}` },
  ], { lang });
  return text;
}

// ─────────────────────────────────────────────────────────────
// OCR — structured JSON extraction, server-side via gemini-ocr.
// ─────────────────────────────────────────────────────────────

/**
 * Parse a stored medical document via the gemini-ocr Edge Function.
 * Takes the STORAGE PATH (private bucket); the function authorizes the
 * caller, downloads the file server-side, and runs Gemini vision there.
 */
export async function parseDocumentWithGemini({ path }) {
  if (!path) throw new Error('parseDocumentWithGemini expects { path }');
  const { data, error } = await supabase.functions.invoke('gemini-ocr', { body: { path } });
  if (error) throw await invokeError(error, 'OCR failed.');
  if (data?.error) throw new Error(data.error);
  const parsed = data?.parsed;
  if (!parsed) throw new Error('Could not parse JSON from OCR response.');
  parsed._engine = 'gemini';
  return parsed;
}

// Structure raw OCR text (from Tesseract) via the same Edge Function.
async function structureOcrTextWithGemini(rawText) {
  const { data, error } = await supabase.functions.invoke('gemini-ocr', { body: { text: rawText } });
  if (error) throw await invokeError(error, 'OCR structuring failed.');
  if (data?.error) throw new Error(data.error);
  const parsed = data?.parsed;
  if (!parsed) throw new Error('Could not parse JSON from OCR response.');
  return parsed;
}

/**
 * Parse a medical document using Tesseract.js in the browser (on-device text
 * extraction), then structure the text server-side. Images only — PDFs use
 * the Gemini engine. `url` should be a SIGNED url (see src/lib/records.js).
 */
export async function parseDocumentWithTesseract(input, { onProgress } = {}) {
  let file, mimeType;
  if (input instanceof Blob || (typeof File !== 'undefined' && input instanceof File)) {
    file = input;
    mimeType = input.type || 'application/octet-stream';
  } else if (input && input.url) {
    const res = await fetch(input.url);
    if (!res.ok) throw new Error(`Could not download file (${res.status})`);
    file = await res.blob();
    mimeType = input.mimeType || file.type || 'application/octet-stream';
  } else {
    throw new Error('parseDocumentWithTesseract expects a File/Blob or { url }');
  }
  if (mimeType === 'application/pdf') {
    throw new Error('Tesseract does not support PDFs in this build. Use the Gemini engine for PDFs.');
  }

  const { createWorker } = await import('tesseract.js');
  // eng+ben covers our two supported languages.
  const worker = await createWorker(['eng', 'ben'], 1, {
    logger: m => { if (onProgress) onProgress(m); },
  });

  try {
    const { data } = await worker.recognize(file);
    const raw = (data?.text || '').trim();
    if (!raw) throw new Error('Tesseract could not read any text from this image.');

    const structured = await structureOcrTextWithGemini(raw);
    structured._rawText = raw;
    structured._engine = 'tesseract';
    return structured;
  } finally {
    await worker.terminate();
  }
}
