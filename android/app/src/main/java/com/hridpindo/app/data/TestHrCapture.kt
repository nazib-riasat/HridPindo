package com.hridpindo.app.data

import android.content.Context
import com.hridpindo.app.data.ble.HrBle
import com.hridpindo.app.data.ble.HrConnState
import com.hridpindo.app.data.ble.HrRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * Heart rate captured during a phone-run test, when a strap happens to be on.
 *
 * ### Why this exists
 * The phone-only tests were built before the strap did, and never met it. A
 * patient could run a 6-minute walk test wearing an H10 and the record would
 * hold distance and steps and no heart rate at all, while the strap streamed
 * beside it. For a walk test that is a real loss: the distance says how far
 * someone got, and the **heart-rate response says what it cost them**, which is
 * the half a clinician reasons with. The same walk at 95 bpm and at 140 bpm are
 * different findings.
 *
 * ### Deliberately optional
 * Every phone test must keep working with no strap present. This attaches if a
 * strap is streaming and reports nothing if it is not — [Result.available] is
 * false rather than the numbers being zero, because "we did not measure this"
 * and "it measured zero" must never look the same.
 *
 * ### Why it also starts a recording
 * Two numbers are not a recovery curve. A peak and a mean say what the effort
 * cost at its worst and on average; the tachogram, the R-R series and the
 * waveform say *how* the heart got there and how fast it came back, and those
 * are what a clinician reads. So when a strap is streaming but nothing is
 * recording — connected from the device screen, say — this opens an
 * `hr_sessions` row for the test window and closes it at the end, and the test
 * result carries that id. Without this the beats were watched and thrown away.
 *
 * ### Why it never stops a session it did not start
 * A continuous all-day wear is usually already recording. Ending that here
 * would cut the wear in half and lose the rest of the day. In that case the id
 * is simply adopted: the doctor gets the same window, sliced out of the wear.
 */
class TestHrCapture(
    private val scope: CoroutineScope,
    /** Application context, used to open/close the session and enqueue its upload. */
    private val appContext: Context? = null,
) {

    data class Result(
        val available: Boolean,
        val peakHr: Int? = null,
        val meanHr: Int? = null,
        val restHr: Int? = null,
        val samples: Int = 0,
        /**
         * `hr_sessions.id` covering this test, when one was recording. Null means
         * no session is known — not that no strap was worn, which [available]
         * answers separately.
         */
        val sessionId: String? = null,
    )

    private var job: Job? = null
    private val values = mutableListOf<Int>()
    private var baseline: Int? = null
    private var sessionId: String? = null

    /** True only when this capture opened the session, and so must close it. */
    private var ownsSession = false

    /** True when a strap is connected and streaming right now. */
    fun strapAvailable(): Boolean = HrBle.state.value == HrConnState.STREAMING

    /** The session covering this test, once one is known. */
    fun sessionId(): String? = sessionId

    /**
     * Begin collecting. [baselineHr] is the rate before the effort started, used
     * later for recovery; pass the last resting value if one is known.
     */
    fun start(baselineHr: Int? = null) {
        stop()
        values.clear()
        sessionId = null
        baseline = baselineHr ?: HrBle.latest.value?.hr
        if (!strapAvailable()) return
        job = HrBle.samples
            .onEach { s -> if (s.hr > 0) values.add(s.hr) }
            .launchIn(scope)

        val running = HrRecorder.active.value
        when (planFor(strapStreaming = true, activeSessionId = running?.uuid, canOpen = appContext != null)) {
            SessionPlan.ADOPT -> sessionId = running?.uuid
            SessionPlan.OPEN -> {
                val ctx = appContext ?: return
                scope.launch {
                    val pid = PatientRepo.appUserId() ?: return@launch
                    // Re-check: a wear may have begun while the id was resolving.
                    // Without this the new session would evict it (HrRecorder.start
                    // stops any open session first) and the wear would end here.
                    HrRecorder.active.value?.let { sessionId = it.uuid; return@launch }
                    sessionId = HrRecorder.start(ctx, pid, CONTEXT_TEST)
                    ownsSession = true
                }
            }
            SessionPlan.NONE -> Unit
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        if (ownsSession) {
            // Passing the context is what closes the local row and enqueues the
            // upload. Without it the session stays open on the phone and the
            // doctor never sees it — recorded, and invisible.
            HrRecorder.stop(appContext, notes = NOTE_TEST)
            ownsSession = false
        }
    }

    /**
     * Peak and mean over the test.
     *
     * A single spurious sample can set a peak, so the peak is the highest value
     * that appears at least twice where enough samples exist. One beat's
     * artefact should not become the number a clinician reads.
     */
    fun result(): Result {
        // The session is reported even with no usable beats: it was opened, it
        // holds whatever the strap did send, and hiding it would tell the doctor
        // nothing was recorded when something was.
        if (values.isEmpty()) return Result(available = false, sessionId = sessionId)
        val peak = if (values.size >= 10) {
            values.groupingBy { it }.eachCount().filterValues { it >= 2 }.keys.maxOrNull()
                ?: values.max()
        } else {
            values.max()
        }
        return Result(
            available = true,
            peakHr = peak,
            meanHr = values.average().toInt(),
            restHr = baseline,
            samples = values.size,
            sessionId = sessionId,
        )
    }

    /** What a starting test should do about heart-rate recording. */
    enum class SessionPlan {
        /** A recording is already running: use its id, and leave it alone. */
        ADOPT,

        /** Nothing is recording: open a session for the test window and own it. */
        OPEN,

        /** No strap, or nowhere to open a session from. Record no session. */
        NONE,
    }

    companion object {
        /**
         * The adopt-or-open rule, kept pure so it can be tested.
         *
         * ADOPT must win over OPEN whenever anything is already recording. That
         * is not a preference: [HrRecorder.start] closes any open session before
         * beginning a new one, so opening here during a continuous wear would
         * silently end that wear and lose the rest of the day. A test lasting
         * six minutes must never be able to truncate an 18-hour recording.
         */
        fun planFor(strapStreaming: Boolean, activeSessionId: String?, canOpen: Boolean): SessionPlan =
            when {
                !strapStreaming -> SessionPlan.NONE
                activeSessionId != null -> SessionPlan.ADOPT
                canOpen -> SessionPlan.OPEN
                else -> SessionPlan.NONE
            }

        /**
         * A distinct `hr_sessions.context`. Not 'exercise': a timed test is a
         * measurement, and letting it into the exercise feed would inflate
         * training minutes with test time. No CHECK constrains this column, and
         * no doctor view filters on it, so the session still shows up everywhere
         * strap sessions are listed.
         */
        internal const val CONTEXT_TEST = "test"
        private const val NOTE_TEST = "recorded during a functional test"
    }

    /** A short human summary for the note field. Empty when no strap was on. */
    fun summary(): String {
        val r = result()
        if (!r.available) return ""
        return buildString {
            append("strap: peak ").append(r.peakHr).append(" bpm")
            r.meanHr?.let { append(", mean ").append(it).append(" bpm") }
            r.restHr?.let { append(", from ").append(it).append(" bpm at rest") }
        }
    }
}
