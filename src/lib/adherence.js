/**
 * Adherence: what was prescribed, against what was actually done.
 *
 * **This mirrors `Adherence.kt` in the shared Kotlin core**, the same way
 * `chartMath.js` mirrors `ChartMath.kt` and `wearMath.js` mirrors the capture
 * maths. The Kotlin runs on the patient's phone, this runs on the clinician's
 * screen, and the two must agree — so the tests below are written against the
 * same properties as `AdherenceTest.kt`. If you change a rule here, change it
 * there, and vice versa.
 *
 * ### Why three numbers rather than one
 * A single percentage hides the thing a clinician most needs to know: **which
 * part failed**. A patient attending every session at half the prescribed
 * intensity and one attending half the sessions properly score identically and
 * need opposite interventions. So completion, dose and intensity are reported
 * separately and never averaged together.
 *
 * ### What this file will not do
 * It computes fractions. It does not label anyone adherent or non-adherent:
 * that is a judgement about a patient and needs a clinician's sign-off exactly
 * like every other cut-point. Every result carries the counts it came from, so
 * a reader can see how thin the evidence is.
 */

export const DAY_MS = 86400000;
/** Below this many days a rate is too noisy to be worth showing. */
export const MIN_MOVEMENT_SESSIONS = 3;
/** Equal by default — a placeholder for the medical director, not a finding. */
export const WEIGHT_COMPLETION = 1;
export const WEIGHT_DOSE = 1;
export const WEIGHT_VERIFIED = 1;
/** How far above their own rest a session must sit to count as device-verified. */
export const VERIFIED_ACTIVITY_RATIO = 2;
export const WEIGHT_INTENSITY = 1;

export const MIN_PERIOD_DAYS = 7;

const clamp01 = (x) => Math.max(0, Math.min(1, x));

/**
 * @param prescribed  [{ frequency_per_week, target_duration_min }]
 * @param performed   [{ startedAtMs, durationMin, inZoneSec, sessionSeconds }]
 * @returns null when the period is too short or nothing was prescribed
 */
export function exerciseAdherence(
  prescribed, performed, periodStartMs, periodEndMs,
  /** This patient's own resting activity level, from their wears. Null when they
   *  have never worn a strap quietly enough to establish one. */
  restingActivity = null,
) {
  const days = (periodEndMs - periodStartMs) / DAY_MS;
  if (days < MIN_PERIOD_DAYS || !prescribed || prescribed.length === 0) return null;
  const weeks = days / 7;

  const inPeriod = (performed || []).filter(
    (s) => s.startedAtMs >= periodStartMs && s.startedAtMs <= periodEndMs,
  );

  // ── completion ──
  const sessionsPrescribed = Math.round(
    prescribed.reduce((a, p) => a + (p.frequency_per_week ?? 0), 0) * weeks,
  );
  const completion = sessionsPrescribed <= 0
    ? 0
    : clamp01(inPeriod.length / sessionsPrescribed);

  // ── dose ──
  // Each session is capped at its own target before summing. Without the cap,
  // one very long session masks three that never happened, and the number ends
  // up rewarding exactly the behaviour rehabilitation exists to prevent.
  const targets = prescribed.map((p) => p.target_duration_min).filter((d) => d != null);
  const targetPerSession = targets.length ? targets.reduce((a, b) => a + b, 0) / targets.length : null;
  const minutesPrescribed = targetPerSession != null
    ? Math.round(targetPerSession * sessionsPrescribed) : 0;
  const minutesPerformed = targetPerSession != null
    ? inPeriod.reduce((a, s) => a + Math.min(s.durationMin ?? 0, Math.round(targetPerSession)), 0)
    : inPeriod.reduce((a, s) => a + (s.durationMin ?? 0), 0);
  const dose = minutesPrescribed > 0 ? clamp01(minutesPerformed / minutesPrescribed) : null;

  // ── intensity ──
  // NULL means "not measurable", never zero: a hand-logged session carries no
  // intensity evidence, and scoring it zero would penalise a patient for not
  // owning a strap.
  const measured = inPeriod.filter((s) => s.inZoneSec != null && (s.sessionSeconds ?? 0) > 0);
  let intensity = null;
  if (measured.length) {
    const inZone = measured.reduce((a, s) => a + (s.inZoneSec ?? 0), 0);
    const total = measured.reduce((a, s) => a + (s.sessionSeconds ?? 0), 0);
    intensity = total > 0 ? clamp01(inZone / total) : null;
  }

  // ── timeliness ──
  // Completion alone cannot tell a patient who exercises three times a week from
  // one who does all three on a Sunday, and those are different clinically.
  const sorted = [...inPeriod].sort((a, b) => a.startedAtMs - b.startedAtMs);
  const daysSinceLast = sorted.length
    ? Math.floor((periodEndMs - sorted[sorted.length - 1].startedAtMs) / DAY_MS) : null;
  const activeDays = new Set(sorted.map((s) => Math.floor(s.startedAtMs / DAY_MS))).size;

  // ── verification: how much of this is backed by the device? ──
  // NOT "how hard did they work" — "is this real". A session is verified when the
  // accelerometer says the patient moved clearly more than they do at rest. That
  // is the question self-reporting cannot answer.
  //
  // An earlier version scored against the median of the patient's own sessions,
  // which measured consistency rather than effort: uniformly negligible activity
  // scored 1.0. Comparing against their own REST fixes that.
  const verifiable = inPeriod.filter((s) => (s.meanActivity ?? 0) > 0);
  let verified = null;
  if (restingActivity != null && restingActivity > 0 && verifiable.length >= MIN_MOVEMENT_SESSIONS) {
    const floor = restingActivity * VERIFIED_ACTIVITY_RATIO;
    const backed = verifiable.filter((s) => (s.meanActivity ?? 0) >= floor).length;
    verified = Math.min(1, Math.max(0, backed / inPeriod.length));
  }

  // ── composite: measurable components only ──

  // A patient without a strap is scored on what they have, never penalised to

  // zero for hardware they do not own. Weights are equal by default and that

  // default is a placeholder: how much attendance matters against effort is a

  // clinical judgement for the medical director, not arithmetic (rule #1).

  const parts = [

    [completion, WEIGHT_COMPLETION],

    ...(dose != null ? [[dose, WEIGHT_DOSE]] : []),

    ...(verified != null ? [[verified, WEIGHT_VERIFIED]] : []),

    ...(intensity != null ? [[intensity, WEIGHT_INTENSITY]] : []),

  ];

  const wsum = parts.reduce((a, [, w]) => a + w, 0);

  const overall = wsum <= 0 ? 0

    : Math.min(1, Math.max(0, parts.reduce((a, [v, w]) => a + v * w, 0) / wsum));


  return {
    verified,
    verifiedSessions: verifiable.length,
    overall,
    overallComponents: parts.length,
    completion,
    sessionsPerformed: inPeriod.length,
    sessionsPrescribed,
    dose,
    minutesPerformed,
    minutesPrescribed,
    intensity,
    measuredSessions: measured.length,
    periodWeeks: weeks,
    daysSinceLast,
    activeDays,
  };
}

/**
 * Functional and movement tests. A different shape from exercise: tests are
 * discrete assignments, not weekly frequencies, so the useful pair is "how many
 * were done" and "how long did they take to happen".
 *
 * @param assigned [{ assignedAtMs, completedAtMs }]
 */
export function testAdherence(assigned) {
  if (!assigned || assigned.length === 0) return null;
  const done = assigned.filter((t) => t.completedAtMs != null);
  const latencies = done
    .map((t) => (t.completedAtMs - t.assignedAtMs) / DAY_MS)
    .filter((d) => d >= 0)
    .sort((a, b) => a - b);
  let median = null;
  if (latencies.length) {
    const m = Math.floor(latencies.length / 2);
    median = latencies.length % 2 === 1
      ? latencies[m]
      : (latencies[m - 1] + latencies[m]) / 2;
  }
  return {
    completion: done.length / assigned.length,
    completed: done.length,
    assigned: assigned.length,
    outstanding: assigned.length - done.length,
    medianLatencyDays: median,
  };
}

/** Percent for display. Returns null through, so "not measurable" stays visible. */
export const pct = (x) => (x == null ? null : Math.round(x * 100));
