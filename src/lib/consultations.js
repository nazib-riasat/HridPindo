// Minutes a consultation stays visible/joinable AFTER its scheduled time —
// patients (and doctors) run late, so the slot + Join button persist for a
// grace window instead of vanishing the instant the clock passes the time.
// Mirrors the Android PatientRepo.CONSULT_GRACE_MIN — keep the two in sync.
export const CONSULT_GRACE_MIN = 15;

// Lower bound for "current/upcoming" consultation queries: now − grace, so a
// slot that just started still shows (and still sorts before a far-future one).
export function consultGraceCutoffISO() {
  return new Date(Date.now() - CONSULT_GRACE_MIN * 60 * 1000).toISOString();
}
