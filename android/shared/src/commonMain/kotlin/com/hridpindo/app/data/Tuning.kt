package com.hridpindo.app.data

import kotlin.math.PI

/**
 * One place for the Phase-1.5 sensing/detection TUNING parameters that were
 * previously scattered as inline constants (IMPROVEMENTS E3). These are
 * detection/signal-processing knobs the validation study tunes against real
 * device data — NOT clinical cut-points (those stay configurable + clinician-
 * signed in [ValidationDefaults]). Centralised so a tuning iteration is one
 * edit, and so the values are documented together with why they exist.
 */
object Tuning {
    // ── Sit-to-stand rep detection (camera/pose) ──
    /** Target reps for the 5×STS test. */
    const val STS_REPS = 5
    /** Knee angle (°) below which the patient is considered seated (arms the rep). */
    const val STS_SIT_DEG = 110.0
    /** Knee angle (°) above which a seated→standing transition counts as a stand. */
    const val STS_STAND_DEG = 160.0

    /** Seconds of on-screen countdown before solo camera STS starts counting —
     *  time for the patient to tap Start, step back into frame, and sit down. */
    const val STS_COUNTDOWN_S = 5

    // ── Sit-to-stand burst detection (phone-on-chest IMU, StsDetector) ──
    /** Minimum gap between counted motion bursts (each STS cycle = stand + sit burst). */
    const val STS_REFRACTORY_NS = 1_100_000_000L
    /** Floor on the adaptive magnitude threshold so quiet noise never counts. */
    const val STS_FLOOR_ACCEL = 1.5

    // ── Turn detection (gyro-yaw integration, TurnDetector) ──
    /** Accumulated yaw (rad) that flags one ~180° turn (0.85·π allows for under-rotation). */
    const val TURN_THRESHOLD_RAD = PI * 0.85

    // ── Camera-PPG capture (PpgCamera) ──
    /** Exposure compensation pulled this many EV stops to stop the red channel
     *  clipping at 255 (clipping = the pulsatile signal is lost). */
    const val PPG_EXPOSURE_EV = -2f

    // ── R-R artefact correction + HRV (Block 3.3) ──────────────────────────
    // These are SIGNAL-PLAUSIBILITY and DSP knobs, not clinical cut-points: they
    // decide which intervals the strap could physically have measured, never
    // anything about the patient. Nothing here judges a rhythm (BLOCK3 §6), and
    // no number derived from them is a diagnosis. Rule #1 is untouched.

    /** Shortest interval treated as a real beat — 300 ms ≈ 200 bpm, above any
     *  rate a chest strap sees in cardiac rehab; shorter means a doubled R-peak. */
    const val RR_PLAUSIBLE_MIN_MS = 300.0
    /** Longest interval treated as a real beat — 2000 ms = 30 bpm; longer is a
     *  dropout, and is counted as such rather than smoothed away silently. */
    const val RR_PLAUSIBLE_MAX_MS = 2000.0

    /** Relative filter (Malik-style): an interval differing from the local median
     *  by more than this fraction is treated as ectopic/misdetected and replaced.
     *  Relative — not absolute — so a regular 150 bpm exercise series is clean. */
    const val RR_RELATIVE_LIMIT = 0.20

    /** How many recent accepted intervals form the local median reference. */
    const val RR_MEDIAN_WINDOW = 5

    /** An interval that is ~k× the local median is one MISSED beat detection
     *  covering k beats; it is split into k equal parts. Capped at 3 — beyond
     *  that the segment is dropout, not a recoverable miss. */
    const val RR_MAX_SPLIT = 3
    /** How close to an exact integer multiple a split candidate must be. */
    const val RR_SPLIT_TOLERANCE = 0.20

    /** Fewer accepted beats than this and HRV is reported as null rather than as
     *  a number nobody should trust (Task Force short-term HRV assumes ≥ ~5 min;
     *  we still allow shorter windows but always publish windowSec alongside). */
    const val HRV_MIN_BEATS = 5

    /** Night window for the nocturnal/daytime split, [start, end) local hours.
     *  A Holter REPORTING convention, not a clinical judgement — and it is
     *  printed on the artefact so the reader knows which window produced it. */
    const val NIGHT_START_HOUR = 0
    const val NIGHT_END_HOUR = 6

    /** Window for the lowest-sustained-HR proxy that the resting-HR trend plots. */
    const val RESTING_HR_WINDOW_MIN = 5

    // ── Continuous capture: chunking, duty cycle, storage (Block 3.2) ───────
    // Device-resource knobs. Nothing here describes a patient, so rule #1 does
    // not apply — but each one is a real trade-off, recorded in
    // BLOCK3_CONTINUOUS §1.7/§2/§3.5 rather than chosen by convention.

    /** Raw chunk length. Small enough to upload on a bad connection and to lose
     *  cheaply in a crash; large enough that an 18-h wear is ~1 080 files, not
     *  hundreds of thousands. */
    const val CHUNK_SECONDS = 60

    /** Ceiling on one session; a wear is a sequence of sessions (§1.7). Bounds
     *  what a single unfinished session can cost. */
    const val SESSION_MAX_MINUTES = 60

    /** ECG duty cycle for ambulatory wears: 30 s every 15 min ≈ 48 min of
     *  waveform per day for ~1.1 MB, versus 25 MB streaming continuously. */
    const val ECG_DUTY_WINDOW_SEC = 30
    const val ECG_DUTY_PERIOD_MIN = 15

    /** Accelerometer defaults — 200 Hz costs 78 MB per 18-h wear against 10 MB at
     *  25 Hz, and posture/activity context does not need the extra bandwidth;
     *  ±4 g doubles the resolution over the range a chest-worn rehab patient
     *  actually reaches (BLOCK3_CONTINUOUS §1.6). */
    const val ACC_RATE_HZ = 25
    const val ACC_RANGE_G = 4

    /** Never leave the phone with less than this free. Below ~512 MB Android
     *  itself starts degrading, and the phone is also holding the patient's
     *  six-month archive — running it dry would threaten data already collected,
     *  not just the wear in progress. */
    const val STORAGE_RESERVE_BYTES = 512L * 1024 * 1024

    /** Warn while the patient can still act on it. */
    const val STORAGE_WARN_BYTES = 1024L * 1024 * 1024

    // ── Patient archive + segments (Block 3.5 / 3.6) ───────────────────────

    /** Rolling raw-waveform window on the phone. Six months of raw would be
     *  ~4.5 GB and does not fit; ~14 days is ~350 MB and is the first thing
     *  sacrificed under pressure, because deleting raw never erases a finding. */
    const val ARCHIVE_RAW_DAYS = 14

    /** Never shrink the raw window below this — one day still lets a doctor ask
     *  for "this morning", which is the common case. */
    const val ARCHIVE_RAW_MIN_DAYS = 1

    /** The patient's own longitudinal record: R-R + events + activity, ~100 MB.
     *  This is what makes the phone archive a PDPO asset rather than a liability. */
    const val ARCHIVE_RECORD_MONTHS = 6

    /** Rollups covering less than this fraction of their minute are excluded from
     *  HR ranking — a one-sample minute can show a spurious extreme. They are
     *  still ranked AS low-quality segments, which is the honest way to show it. */
    const val SEGMENT_MIN_QUALITY = 0.5

    // ── Automatic detection from a wear (Block 3.11, WearInsights) ─────────
    // ACTIVITY-detection knobs. They decide "was this person moving and working",
    // never anything about the patient's heart, and every one of them is applied
    // RELATIVE to the same wear — against that person's own quiet minutes and
    // their own resting rate — so none of them is an absolute boundary. An
    // absolute "above X bpm = exercise" would be a clinical cut-point and rule #1
    // forbids seeding those; the same reasoning made SegmentDetector rank rather
    // than threshold (BLOCK3 §3.6).

    /** The wear's own QUIET level. A minute counts as *moving* when its activity
     *  is **strictly above** this quantile of that wear's minutes.
     *
     *  Two choices here were forced by a failing test, and both are worth keeping:
     *  the comparison is against the quiet **quarter** rather than the median, and
     *  it is **strict**. A wear in which the patient never moved has a FLAT
     *  activity distribution, and "above the median" is trivially true of a flat
     *  distribution — so a median test reads someone sitting still with a raised
     *  rate as exercising, which is the exact confusion this detector exists to
     *  prevent. Against the quiet level, a flat wear correctly yields no movement.
     *
     *  A quantile rather than a fixed count because accelerometer "counts" have no
     *  standard unit — they depend on rate, range and integration window — so a
     *  constant would mean different things on different firmware and would
     *  silently change meaning if ACC_RATE_HZ were retuned. */
    const val STILL_QUANTILE = 0.25

    /** Fewer accelerometer minutes than this and the wear cannot describe its own
     *  distribution; detection falls back to rate alone and SAYS so, rather than
     *  computing quantiles from a handful of points. */
    const val BOUT_MIN_ACTIVITY_MINUTES = 10

    /** How far above the patient's OWN resting rate (measured in the same wear)
     *  a minute must sit to count as effort. Not a target zone and not a clinical
     *  boundary — a movement-plus-rate filter. Prescribed zones remain the
     *  doctor's, set per patient in the prescription.
     *
     *  **Was 20.0. Retuned to 8.0 on 2026-08-10 against 98 real patient wears**
     *  (PhysioNet `wearable-exercise-frailty`, 253 h, 361 annotated tests — see
     *  IMPROVEMENTS C36 and `frailty_analysis/exp1_findings.md`).
     *
     *  20 bpm was set for a healthy population. In post-open-heart-surgery
     *  patients — largely beta-blocked and chronotropically limited — the median
     *  peak rise across 67 **maximal** six-minute walk tests is **22.5 bpm**, and
     *  40% never reach +20 bpm at all. The gate sat at the median of the very
     *  signal it existed to detect, which is why it behaved like a coin toss on
     *  the one test long enough to qualify. It is the same physiology that makes
     *  Tanaka overestimate HRmax by 64 bpm in this population (R² = 0.036).
     *
     *  8.0 is roughly a third of that median maximal rise. Measured effect on the
     *  path that now runs in production (rate **and** movement, since C35):
     *  recall 7.5% → **52.9%**. Going lower keeps buying recall (4 bpm → 76.7%)
     *  for few extra bouts, but that region cannot be validated here: only the
     *  five protocol tests are labelled in a 6.6-hour recording, so the
     *  unmatched-bout rate is a ceiling on precision and not a measurement of it.
     *  **We stopped where the evidence stops.** */
    const val BOUT_HR_RISE_BPM = 8.0

    /** Shortest run of qualifying minutes reported as a bout.
     *
     *  **Was 5. Retuned to 2 on 2026-08-10.** The old comment read "below this it
     *  is a flight of stairs, not a session" — but **in cardiac rehabilitation a
     *  flight of stairs is a prescribed test**. Applied to this population, a
     *  5-minute floor admits only the 6MWT: median durations are TUG 8.5 s,
     *  GAIT 30 s, STAIR ~45 s, VELO 2.4 min. Four of the five prescribed tests
     *  could never be reported at all.
     *
     *  2 keeps a real floor — one elevated minute is not a session — while
     *  admitting veloergometry, which these patients take to exhaustion in a
     *  median of 2.4 minutes.
     *
     *  ⚠️ This does NOT rescue the sub-minute tests. At minute-resolution rollups
     *  an 8.5-second TUG cannot be represented at any value of this constant;
     *  that needs sub-minute detection, which is a design change, not a retune.
     *
     *  **1 was measured and rejected (2026-08-12).** Over the same 98 wears, with
     *  the movement gate on, `min=1` gives recall 64.0% vs 63.4% and flags 43.7%
     *  of wear time vs 43.5% — both a wash. It does yield **218 heart-rate
     *  recoveries against 189**, +15% of the most clinically useful output the
     *  strap produces, at the cost of 32 one-minute bouts.
     *
     *  Kept at 2 on the project owner's decision: a single elevated minute is not
     *  a rehabilitation session, and proposing it as one asks the patient to
     *  dismiss noise. Recorded here with the number it costs so the trade is
     *  visible rather than rediscovered.
     *
     *  (An earlier argument for 2 — that a one-minute bout cannot produce a
     *  recovery measurement — was wrong: `WearInsights.recovery()` imposes no
     *  minimum bout length. The decision stands on the reason above, not that.) */
    const val BOUT_MIN_MINUTES = 2

    /** Quiet minutes tolerated inside a bout before it is closed — a pause at a
     *  kerb or one dropped notification must not split a single walk into three
     *  sessions in the doctor's adherence view.
     *
     *  **Was 2, now 3 (2026-08-10).** The weakest of the three changes: across the
     *  sweep this constant moved recall by ~3 points against the HR gate's 40, so
     *  it is set to the best measured value without much riding on it. */
    const val BOUT_GAP_MINUTES = 3

    // ── Exercise interpretation + rhythm screening (2026-08-07) ───────────
    // The rate and pause values below ARE clinical boundaries, and they are the
    // one place in this file that is true. They are taken from published
    // descriptions rather than invented, they are used only to raise a screening
    // finding for a clinician to look at, and every finding they produce carries
    // its rule and an explicit "not a diagnosis" caveat. They must never be used
    // to reassure, and nothing derived from them may be presented as a result.

    /** Mean red-channel value below which a fingertip is almost certainly NOT
     *  covering the lens. With the torch on, skin reads as a bright saturated
     *  red; a dark frame means the camera is looking at the room. A
     *  signal-presence check, not a measurement of the patient. */
    const val PPG_FINGER_MIN_RED = 90.0

    /** Fewest sessions before a trend is worth showing. Two points is a line
     *  through noise; below this the change is reported as unavailable. */
    const val TREND_MIN_SESSIONS = 3

    /** Fewest beats before rhythm statistics mean anything. */
    const val RHYTHM_MIN_BEATS = 60

    /** Histogram bin for interval entropy. Wide enough that ordinary beat-to-beat
     *  jitter does not spread across bins, narrow enough to separate genuinely
     *  different interval lengths. */
    const val RHYTHM_ENTROPY_BIN_MS = 25.0

    /** Proportion of successive intervals that must differ, AND the minimum
     *  normalised spread, before an irregular pattern is raised. Both are
     *  required: respiratory variation raises the first alone. */
    const val RHYTHM_IRREGULAR_FRACTION = 0.35
    const val RHYTHM_ENTROPY_MIN = 0.80

    /** Mean-rate boundaries for a screening finding. The conventional resting
     *  definitions of bradycardia and tachycardia. */
    const val RHYTHM_LOW_RATE_BPM = 50.0
    const val RHYTHM_HIGH_RATE_BPM = 120.0

    /** Interval length that counts as a pause worth flagging. */
    const val RHYTHM_PAUSE_MS = 2500.0

    /** Recovery window after effort stops. 60 s is the interval the manual HRR
     *  flow already uses and the one the prescription screen reports against;
     *  automatic detection changes only WHEN it is measured, never how. */
    const val HRR_WINDOW_SEC = 60

    /**
     * How long a heart-rate reading stays displayable after it arrives.
     *
     * The strap sends roughly once a second, so silence this long means the
     * signal is gone — the pod detached from the belt, the electrodes dried out,
     * or the link stalled without dropping.
     *
     * **Why this constant exists (C42, found on the strap 2026-08-11.)** The pod
     * carries its own battery and radio; the belt is only electrodes. Detaching
     * the pod therefore does NOT disconnect it — it stays linked with no ECG
     * input. `HrBle.latest` held the last sample forever, so the app displayed a
     * real heart rate, frozen at the moment of detachment, indefinitely. A stale
     * number that looks live is worse than no number, which is the same argument
     * that makes `WearInsights.recovery()` return null rather than guess.
     *
     * Not a clinical threshold: it describes the transport, not the patient.
     */
    const val HR_STALE_AFTER_SEC = 10

    /**
     * How long a continuous wear may go with no usable heart rate before the
     * capture ends itself, in minutes.
     *
     * Exists because of defect C58: removing the strap did not end a wear. The
     * accelerometer and the ECG stream do not care whether the strap is on a
     * body, so capture continued indefinitely — and because the summary
     * pipeline only processes sessions with `closed = 1`, no detection, HRV,
     * recovery or rhythm screening was ever produced. A wear that cannot end
     * cannot be reported on.
     *
     * Not a clinical threshold: it describes the hardware, not the patient.
     * Chosen well above [HR_STALE_AFTER_SEC] so that a dry electrode, a
     * readjustment mid-walk or a brief reconnect does not truncate a real
     * session; ending a wear is destructive of nothing, but ending it early
     * would split one session into two and understate its duration.
     */
    const val WEAR_END_AFTER_QUIET_MIN = 5

    /**
     * How far movement must fall, relative to the effort itself, for the minute
     * after a bout to count as recovery.
     *
     * **Why this replaced an absolute quiet test (C47, 2026-08-11.)**
     * `recovery()` used to require the recovery minute to sit inside the wear's
     * own quietest quarter ([STILL_QUANTILE]). Measured on a purpose-run wear —
     * 10 min seated rest, 5 min walk, 12 min seated recovery — that bar was
     * 0.0106 g, set by the deliberately still opening; sitting *after* the walk
     * measured 0.020–0.028 g. **Sitting after exercise is busier than sitting
     * before it** — breathing harder, shifting — so post-exercise rest could
     * never qualify, and automatic heart-rate recovery was unreachable in exactly
     * the situation it exists for. Zero recoveries from a textbook recovery.
     *
     * Complete stillness is not achievable for a real patient, so the test is now
     * relative to the effort: movement must have fallen to this fraction of the
     * bout's own mean activity. That still refuses a "recovery" measured while the
     * patient kept walking, which is the case the guard exists for, without
     * demanding an idleness nobody reaches.
     *
     * Not a clinical threshold — it decides whether a measurement is admissible,
     * not what the number means.
     */
    const val RECOVERY_MAX_ACTIVITY_FRACTION = 0.5
}
