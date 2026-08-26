import { describe, it, expect } from 'vitest';
import { detectSummaryIntent, detectDocumentIntent } from './chatIntents';

// roster items mirror the doctor chat shape: { id, file_name (= patient name) }
const roster = (...names) => names.map((n, i) => ({ id: i + 1, file_name: n }));

describe('detectSummaryIntent — falls through to normal chat', () => {
  it('returns chat when there is no summary/report keyword', () => {
    expect(detectSummaryIntent('how is the weather today', roster('Sakib Zaman'))).toEqual({ kind: 'chat' });
    expect(detectSummaryIntent('Sakib Zaman', roster('Sakib Zaman'))).toEqual({ kind: 'chat' }); // name only, no intent
  });

  it('returns chat for a weak "report" keyword with no patient match', () => {
    // e.g. "what does this report say" should go to Gemini, not trigger a summary
    expect(detectSummaryIntent('what does this report say', roster('Sakib Zaman'))).toEqual({ kind: 'chat' });
    expect(detectSummaryIntent('generate the report', roster('Sakib Zaman'))).toEqual({ kind: 'chat' });
  });
});

describe('detectSummaryIntent — resolves a single patient', () => {
  it('matches a full name', () => {
    const r = roster('Sakib Zaman', 'Karim Ali');
    expect(detectSummaryIntent('summarize Sakib Zaman', r)).toEqual({ kind: 'summary', patient: r[0] });
  });

  it('matches on a first/last name token', () => {
    const r = roster('Sakib Zaman');
    expect(detectSummaryIntent('give me a rundown on Sakib', r)).toEqual({ kind: 'summary', patient: r[0] });
    expect(detectSummaryIntent('overview of Zaman please', r)).toEqual({ kind: 'summary', patient: r[0] });
  });

  it('triggers on a weak keyword when a patient IS named', () => {
    const r = roster('Sakib Zaman');
    expect(detectSummaryIntent('report on Sakib Zaman', r)).toEqual({ kind: 'summary', patient: r[0] });
  });

  it('is case-insensitive', () => {
    const r = roster('Sakib Zaman');
    expect(detectSummaryIntent('SUMMARIZE sakib zaman', r)).toEqual({ kind: 'summary', patient: r[0] });
  });
});

describe('detectSummaryIntent — needs a patient', () => {
  it('asks which patient for a summary request with no name', () => {
    expect(detectSummaryIntent('give me a summary', roster('Sakib Zaman'))).toEqual({ kind: 'need_patient' });
    expect(detectSummaryIntent('summary please', roster('Sakib Zaman'))).toEqual({ kind: 'need_patient' });
  });

  it('handles a null / empty roster', () => {
    expect(detectSummaryIntent('summarize someone', null)).toEqual({ kind: 'need_patient' });
    expect(detectSummaryIntent('hello there', [])).toEqual({ kind: 'chat' });
  });
});

describe('detectSummaryIntent — ambiguity', () => {
  it('asks to disambiguate when only a shared first name is given', () => {
    const r = roster('Sakib Rahman', 'Sakib Khan');
    const res = detectSummaryIntent('summarize Sakib', r);
    expect(res.kind).toBe('ambiguous');
    expect(res.candidates).toHaveLength(2);
  });

  it('a full-name match disambiguates two same-first-name patients', () => {
    const r = roster('Sakib Rahman', 'Sakib Khan');
    expect(detectSummaryIntent('summarize Sakib Khan', r)).toEqual({ kind: 'summary', patient: r[1] });
  });
});

describe('detectSummaryIntent — token matching respects word boundaries', () => {
  it('does not match a short (<3 char) name token like "Al" inside "all"', () => {
    // 'al' token is skipped (len < 3); 'noor' is not present → no false match
    expect(detectSummaryIntent('summarize all the things', roster('Al Noor'))).toEqual({ kind: 'need_patient' });
  });

  it('does not match a name token embedded mid-word ("Eva" in "evaluation")', () => {
    expect(detectSummaryIntent('summarize every evaluation', roster('Eva Lee'))).toEqual({ kind: 'need_patient' });
  });
});

describe('detectDocumentIntent', () => {
  it('detects explicit document/file/record requests', () => {
    expect(detectDocumentIntent('show me my documents')).toEqual({ kind: 'documents', typeFilter: null });
    expect(detectDocumentIntent('open the files')).toEqual({ kind: 'documents', typeFilter: null });
    expect(detectDocumentIntent('link to my records')).toEqual({ kind: 'documents', typeFilter: null });
    expect(detectDocumentIntent('show Sakib’s reports')).toEqual({ kind: 'documents', typeFilter: null });
  });

  it('extracts a type filter', () => {
    expect(detectDocumentIntent('show me the lab report')).toEqual({ kind: 'documents', typeFilter: 'lab' });
    expect(detectDocumentIntent('open the prescription')).toEqual({ kind: 'documents', typeFilter: 'prescription' });
    expect(detectDocumentIntent('pull up the imaging')).toEqual({ kind: 'documents', typeFilter: 'imaging' });
    expect(detectDocumentIntent('link the discharge summary')).toEqual({ kind: 'documents', typeFilter: 'discharge' });
  });

  it('ignores non-document messages (incl. bare "summarize")', () => {
    expect(detectDocumentIntent('how are my vitals?')).toEqual({ kind: 'none' });
    expect(detectDocumentIntent('summarize Sakib Zaman')).toEqual({ kind: 'none' });
    expect(detectDocumentIntent('give me a summary')).toEqual({ kind: 'none' });
  });

  it('does not fire on bare singular "report" (leaves it to the summary tool)', () => {
    expect(detectDocumentIntent('give me a report on Sakib')).toEqual({ kind: 'none' });
  });

  it('defers to the model when the user wants the content explained, not the file', () => {
    expect(detectDocumentIntent('what does my lab report mean?')).toEqual({ kind: 'none' });
    expect(detectDocumentIntent('explain my discharge summary')).toEqual({ kind: 'none' });
    // but a plain fetch still returns links
    expect(detectDocumentIntent('show me my lab report')).toEqual({ kind: 'documents', typeFilter: 'lab' });
  });
});
