import { describe, it, expect } from 'vitest';
import { validate, coverage, summarise, byKey, isEndpoint, OUTCOME_TYPES } from './outcomes.js';

/**
 * The load-bearing tests are about observation, not about events.
 *
 * The failure mode this table exists to prevent is treating "nobody asked" as
 * "nothing happened" — which makes unmonitored patients look healthy and would
 * poison any model trained on the result.
 */
describe('outcomes', () => {
  const enrolled = '2026-01-01';
  const today = new Date('2026-04-01');   // 91 days

  const followUp = (from, to) => ({ outcome_type: 'follow_up_completed', covers_from: from, covers_to: to });
  const event = (type, on) => ({ outcome_type: type, occurred_on: on });

  // ── the distinction that matters ───────────────────────────────────────

  it('separates observed time from elapsed time', () => {
    const c = coverage([followUp('2026-01-01', '2026-01-31')], enrolled, today);
    expect(c.elapsedDays).toBe(91);
    expect(c.observedDays).toBe(31);
    expect(c.unobservedDays).toBe(60);
  });

  /** THE property. With no follow-up, an absence of events means nothing, and
   *  the module must refuse to let a caller present it as a rate. */
  it('refuses to call an unobserved period interpretable', () => {
    const c = coverage([event('readmission_cardiac', '2026-02-01')], enrolled, today);
    expect(c.observedDays).toBe(0);
    expect(c.interpretable).toBe(false);
    expect(summarise([event('readmission_cardiac', '2026-02-01')], enrolled, today))
      .toContain('cannot be read as none');
  });

  it('becomes interpretable once enough of the period is followed up', () => {
    const c = coverage([followUp('2026-01-01', '2026-03-15')], enrolled, today);
    expect(c.interpretable).toBe(true);
    expect(c.coveragePct).toBeGreaterThan(80);
  });

  /** Summing overlapping windows would report more observation than happened,
   *  which inflates confidence in exactly the wrong direction. */
  it('merges overlapping follow-up windows instead of summing them', () => {
    const c = coverage([
      followUp('2026-01-01', '2026-01-31'),
      followUp('2026-01-15', '2026-02-15'),
    ], enrolled, today);
    expect(c.observedDays).toBe(46);          // 1 Jan–15 Feb, not 31+32
  });

  it('joins adjacent windows with no gap', () => {
    const c = coverage([
      followUp('2026-01-01', '2026-01-31'),
      followUp('2026-02-01', '2026-02-28'),
    ], enrolled, today);
    expect(c.observedDays).toBe(59);
  });

  it('ignores superseded rows in every count', () => {
    const rows = [
      { ...event('readmission_cardiac', '2026-02-01'), superseded: true },
      event('emergency_visit', '2026-02-05'),
    ];
    expect(coverage(rows, enrolled, today).events).toBe(1);
  });

  it('counts clinical endpoints separately from programme milestones', () => {
    const rows = [event('readmission_cardiac', '2026-02-01'), event('programme_paused', '2026-02-02')];
    const c = coverage(rows, enrolled, today);
    expect(c.events).toBe(2);
    expect(c.endpoints).toBe(1);
  });

  it('does not count a follow-up as an event', () => {
    expect(coverage([followUp('2026-01-01', '2026-01-31')], enrolled, today).events).toBe(0);
  });

  // ── validation ─────────────────────────────────────────────────────────

  it('requires a follow-up to state the period it covers', () => {
    const errs = validate({ outcome_type: 'follow_up_completed', occurred_on: '2026-02-01' });
    expect(errs.join(' ')).toContain('which period it covers');
  });

  it('rejects a covered period that ends before it starts', () => {
    const errs = validate({
      outcome_type: 'follow_up_completed', occurred_on: '2026-02-01',
      covers_from: '2026-02-10', covers_to: '2026-02-01',
    });
    expect(errs.join(' ')).toContain('starts after it ends');
  });

  it('rejects a future date', () => {
    const future = new Date(Date.now() + 7 * 86400000).toISOString().slice(0, 10);
    expect(validate({ outcome_type: 'death', occurred_on: future }).join(' ')).toContain('future');
  });

  it('requires a type and a date', () => {
    expect(validate({}).length).toBeGreaterThanOrEqual(2);
    expect(validate({ outcome_type: 'stroke', occurred_on: '2026-02-01' })).toEqual([]);
  });

  it('rejects an unknown source', () => {
    expect(validate({ outcome_type: 'stroke', occurred_on: '2026-02-01', source: 'guessed' }).join(' '))
      .toContain('Unknown source');
  });

  // ── vocabulary ─────────────────────────────────────────────────────────

  it('keeps a fixed vocabulary so the data can be analysed at all', () => {
    expect(OUTCOME_TYPES.length).toBeGreaterThan(10);
    expect(new Set(OUTCOME_TYPES.map((t) => t.key)).size).toBe(OUTCOME_TYPES.length);
    expect(byKey('death')).toBeTruthy();
    expect(byKey('made_up')).toBeNull();
  });

  it('classifies the hard endpoints as endpoints', () => {
    for (const k of ['readmission_cardiac', 'myocardial_infarction', 'stroke', 'death']) {
      expect(isEndpoint(k)).toBe(true);
    }
    expect(isEndpoint('programme_paused')).toBe(false);
    expect(isEndpoint('follow_up_completed')).toBe(false);
  });

  /** Recording a fact is not judging it. No label may grade or score. */
  it('never grades or scores an outcome', () => {
    const text = OUTCOME_TYPES.map((t) => t.label).join(' ').toLowerCase();
    for (const w of ['severe', 'mild', 'good', 'bad', 'poor', 'failure', 'success', 'risk']) {
      expect(text).not.toContain(w);
    }
  });

  /** A patient can have outcomes recorded before an enrolment row exists (a
   *  readmission logged during assessment, say). Without a start date there is no
   *  denominator, and the summary must say that rather than printing "null days". */
  it('handles outcomes recorded with no enrolment date', () => {
    const s = summarise([event('readmission_cardiac', '2026-02-01')], null, today);
    expect(s).not.toContain('null');
    expect(s).not.toContain('NaN');
    expect(s.toLowerCase()).toContain('no enrolment');
  });

  it('reports coverage as unknown rather than zero when never enrolled', () => {
    const c = coverage([followUp('2026-01-01', '2026-01-31')], null, today);
    expect(c.elapsedDays).toBeNull();
    expect(c.coveragePct).toBeNull();
    expect(c.interpretable).toBe(false);
  });

  it('says so plainly when nothing has been recorded', () => {
    expect(summarise([], enrolled, today)).toBe('No outcomes recorded yet');
  });
});
