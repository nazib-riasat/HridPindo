/**
 * Outcomes: what actually happened to a patient.
 *
 * Everything else this product stores is *process* — sessions attended, heart
 * rates reached, doses logged. This is the only place that records a *result*,
 * and it exists because three questions are otherwise unanswerable: did the
 * programme work, is a patient deteriorating, and could a model ever be trained.
 *
 * ### The rule that makes the data usable
 * An absence of adverse-event rows is ambiguous: it means either *nothing
 * happened* or *nobody asked*. Those are different facts, and treating the second
 * as the first is how observational data quietly lies — unmonitored patients look
 * healthy. So follow-up contact is itself an outcome, carrying the window it
 * covers, and [coverage] reports observed time separately from elapsed time.
 * **Never compute a rate without it.**
 *
 * Nothing here scores, grades or classifies. Recording that a readmission
 * happened is a fact; deciding what it means is the clinician's.
 */

/** Fixed vocabulary — mirrors the CHECK constraint on `patient_outcomes`. */
export const OUTCOME_TYPES = [
  { key: 'programme_completed', label: 'Completed the programme', group: 'programme' },
  { key: 'programme_withdrawn', label: 'Withdrew from the programme', group: 'programme' },
  { key: 'programme_paused', label: 'Programme paused', group: 'programme' },
  { key: 'programme_resumed', label: 'Programme resumed', group: 'programme' },

  { key: 'readmission_cardiac', label: 'Readmitted — cardiac', group: 'endpoint' },
  { key: 'readmission_other', label: 'Readmitted — other cause', group: 'endpoint' },
  { key: 'emergency_visit', label: 'Emergency department visit', group: 'endpoint' },
  { key: 'myocardial_infarction', label: 'Myocardial infarction', group: 'endpoint' },
  { key: 'revascularisation', label: 'Revascularisation', group: 'endpoint' },
  { key: 'stroke', label: 'Stroke', group: 'endpoint' },
  { key: 'death', label: 'Death', group: 'endpoint' },

  { key: 'functional_capacity', label: 'Functional capacity measured', group: 'capability', numeric: true, unit: 'm' },
  { key: 'return_to_work', label: 'Returned to work', group: 'capability' },
  { key: 'smoking_quit', label: 'Stopped using tobacco', group: 'capability' },
  { key: 'smoking_relapse', label: 'Resumed tobacco use', group: 'capability' },

  { key: 'follow_up_completed', label: 'Follow-up contact completed', group: 'coverage', needsWindow: true },
];

export const SOURCES = ['clinician', 'patient_reported', 'hospital_record', 'family_reported'];

export const byKey = (k) => OUTCOME_TYPES.find((t) => t.key === k) || null;
export const isEndpoint = (k) => byKey(k)?.group === 'endpoint';
export const isCoverage = (k) => byKey(k)?.group === 'coverage';

/**
 * Validate before writing. Returns an array of problems; empty means valid.
 * Mirrors the database CHECKs so a user is told at the form rather than by a
 * constraint violation.
 */
export function validate(row) {
  const errs = [];
  const t = byKey(row?.outcome_type);
  if (!t) errs.push('Choose what happened.');
  if (!row?.occurred_on) errs.push('Enter the date it happened.');
  else {
    const d = new Date(row.occurred_on);
    if (Number.isNaN(d.getTime())) errs.push('That date is not valid.');
    else if (d > new Date(Date.now() + 86400000)) errs.push('The date cannot be in the future.');
  }
  if (row?.source && !SOURCES.includes(row.source)) errs.push('Unknown source.');
  if (t?.needsWindow) {
    if (!row.covers_from || !row.covers_to) {
      errs.push('A follow-up must say which period it covers, otherwise an absence of events cannot be interpreted.');
    } else if (new Date(row.covers_from) > new Date(row.covers_to)) {
      errs.push('The covered period starts after it ends.');
    }
  }
  if (t?.numeric && row.value_num != null && !Number.isFinite(Number(row.value_num))) {
    errs.push('That measurement is not a number.');
  }
  return errs;
}

const days = (a, b) => Math.round((new Date(b) - new Date(a)) / 86400000) + 1;

/**
 * How much of a patient's time is actually observed.
 *
 * `observedDays` counts only days inside a completed follow-up window. The gap
 * between it and `elapsedDays` is unobserved time, and any rate computed over
 * elapsed rather than observed days silently assumes nothing happened while
 * nobody was looking.
 *
 * Overlapping windows are merged rather than summed — double-counting would
 * report more observation than occurred.
 */
export function coverage(rows, enrolledOn, today = new Date()) {
  const live = (rows || []).filter((r) => !r.superseded);
  const elapsedDays = enrolledOn ? Math.max(1, days(enrolledOn, today)) : null;

  const windows = live
    .filter((r) => isCoverage(r.outcome_type) && r.covers_from && r.covers_to)
    .map((r) => [new Date(r.covers_from).getTime(), new Date(r.covers_to).getTime()])
    // An unparseable date yields NaN, which propagates silently through the merge
    // and reports coverage as null. Drop it: a window we cannot read is not a
    // window we observed.
    .filter(([a, b]) => Number.isFinite(a) && Number.isFinite(b) && a <= b)
    .sort((a, b) => a[0] - b[0]);

  const merged = [];
  for (const w of windows) {
    const last = merged[merged.length - 1];
    if (last && w[0] <= last[1] + 86400000) last[1] = Math.max(last[1], w[1]);
    else merged.push([...w]);
  }
  const observedDays = merged.reduce((n, [a, b]) => n + Math.round((b - a) / 86400000) + 1, 0);

  const events = live.filter((r) => !isCoverage(r.outcome_type));
  return {
    elapsedDays,
    observedDays,
    unobservedDays: elapsedDays == null ? null : Math.max(0, elapsedDays - observedDays),
    coveragePct: elapsedDays ? Math.min(100, Math.round((observedDays / elapsedDays) * 1000) / 10) : null,
    events: events.length,
    endpoints: events.filter((r) => isEndpoint(r.outcome_type)).length,
    /** False when too little time is observed for an absence of events to mean
     *  anything. A caller must not present a rate when this is false. */
    interpretable: elapsedDays != null && observedDays / elapsedDays >= 0.5,
  };
}

/** One line for a list view. States observation explicitly — never a rate. */
export function summarise(rows, enrolledOn, today = new Date()) {
  const c = coverage(rows, enrolledOn, today);
  if (!rows || !rows.length) return 'No outcomes recorded yet';
  // Outcomes can precede enrolment (a readmission logged during assessment).
  // With no start date there is no denominator at all, which is a different
  // statement from "poorly followed up" and must not be printed as one.
  if (c.elapsedDays == null) {
    return `${c.events} recorded · no enrolment date yet, so coverage cannot be measured`;
  }
  if (!c.interpretable) {
    return `${c.events} recorded · only ${c.observedDays} of ${c.elapsedDays} days followed up, so an absence of events cannot be read as none`;
  }
  return `${c.events} recorded (${c.endpoints} clinical endpoint${c.endpoints === 1 ? '' : 's'}) · `
    + `${c.coveragePct}% of the programme followed up`;
}
