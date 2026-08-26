/* Pure intent detection for the doctor/patient AI chat — kept dependency-free
   so it's unit-testable (see chatIntents.test.js). Detects natural-language
   requests for a patient summary or for document links, and resolves which
   assigned patient is referred to from the roster the chat loads. */

const SUMMARY_STRONG = /\b(summar(?:y|ies|ise|ize|ising|izing)|overview|rundown|recap)\b/i;
const SUMMARY_WEAK = /\b(report|generate|brief(?:ing)?)\b/i;

// "Bring me the documents/files/lab report/etc." — distinct from summary so a
// request for FILES doesn't get turned into a generated summary.
const DOC_WORDS = /\b(documents?|docs?|files?|records?|attachments?|uploads?|uploaded|pdfs?|scans?|imaging|x-?rays?|prescriptions?|discharge|links?|reports)\b/i;
const DOC_QUALIFIED = /\b(lab|blood|medical|test|imaging|discharge|x-?ray)\s+(report|result|summary)s?\b/i;

const escapeRe = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * Resolve which roster patient a message refers to (by full name or a ≥3-char
 * first/last-name token on word boundaries). A single full-name match wins over
 * several first-name matches.
 * @returns {{kind:'one', patient} | {kind:'many', candidates} | {kind:'none'}}
 */
export function resolveRosterPatient(text, roster) {
  const lc = text.toLowerCase();
  const matches = (roster || []).filter(p => {
    const name = (p.file_name || '').toLowerCase().trim();
    if (!name) return false;
    if (lc.includes(name)) return true;
    return name.split(/\s+/).some(tok => tok.length >= 3 &&
      new RegExp(`(^|[^a-z])${escapeRe(tok)}([^a-z]|$)`, 'i').test(lc));
  });

  if (matches.length === 1) return { kind: 'one', patient: matches[0] };
  if (matches.length > 1) {
    const full = matches.filter(p => lc.includes((p.file_name || '').toLowerCase().trim()));
    if (full.length === 1) return { kind: 'one', patient: full[0] };
    return { kind: 'many', candidates: matches };
  }
  return { kind: 'none' };
}

/**
 * @returns {{kind:'chat'} | {kind:'summary', patient} | {kind:'ambiguous', candidates} | {kind:'need_patient'}}
 */
export function detectSummaryIntent(text, roster) {
  const strong = SUMMARY_STRONG.test(text);
  if (!strong && !SUMMARY_WEAK.test(text)) return { kind: 'chat' };

  const r = resolveRosterPatient(text, roster);
  if (r.kind === 'one') return { kind: 'summary', patient: r.patient };
  if (r.kind === 'many') return { kind: 'ambiguous', candidates: r.candidates };
  // a summary keyword but no patient → ask; a weak "report" with no patient → let Gemini handle
  return strong ? { kind: 'need_patient' } : { kind: 'chat' };
}

/**
 * Detects a "show me the documents/files" request and an optional type filter.
 * @returns {{kind:'none'} | {kind:'documents', typeFilter: 'lab'|'prescription'|'imaging'|'discharge'|null}}
 */
const DOC_EXPLAIN = /\b(explain|interpret|mean|means|meaning|understand|what does|tell me about)\b/i;

export function detectDocumentIntent(text) {
  if (!DOC_WORDS.test(text) && !DOC_QUALIFIED.test(text)) return { kind: 'none' };
  // They want the content interpreted, not the file fetched — let the model answer.
  if (DOC_EXPLAIN.test(text)) return { kind: 'none' };
  let typeFilter = null;
  if (/\b(lab|blood)\b/i.test(text)) typeFilter = 'lab';
  else if (/prescriptions?\b/i.test(text)) typeFilter = 'prescription';
  else if (/\b(imaging|x-?ray|scan|mri|ct|echo)\b/i.test(text)) typeFilter = 'imaging';
  else if (/discharge/i.test(text)) typeFilter = 'discharge';
  return { kind: 'documents', typeFilter };
}
