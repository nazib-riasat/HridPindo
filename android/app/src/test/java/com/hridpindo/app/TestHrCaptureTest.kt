package com.hridpindo.app

import com.hridpindo.app.data.TestHrCapture
import com.hridpindo.app.data.TestHrCapture.SessionPlan
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Heart-rate recording during a phone-run functional test (2026-08-20).
 *
 * ### What this protects
 * A 6MWT used to store distance and steps while the strap streamed beside it,
 * and the two halves of that event were never joined. Capture now opens an
 * `hr_sessions` row for the test window so the doctor can reach the tachogram
 * and not only a peak and a mean.
 *
 * The dangerous half is the decision of WHEN to open one. `HrRecorder.start`
 * closes any open session before beginning a new one, so opening a session
 * during a continuous wear would end that wear. A six-minute test must never be
 * able to truncate an 18-hour recording, which is what these cases pin down.
 *
 * `TestHrCapture` itself needs a live `HrBle` and an Android `Context`, so the
 * rule is exposed as a pure function and exercised directly here rather than
 * copied into the test.
 */
class TestHrCaptureTest {

    @Test
    fun no_strap_records_no_session() {
        assertEquals(
            "with no strap streaming there is nothing to record",
            SessionPlan.NONE,
            TestHrCapture.planFor(strapStreaming = false, activeSessionId = null, canOpen = true),
        )
    }

    @Test
    fun a_running_wear_is_adopted_never_replaced() {
        assertEquals(
            "an already-recording wear must be adopted; opening would end it",
            SessionPlan.ADOPT,
            TestHrCapture.planFor(strapStreaming = true, activeSessionId = "wear-1", canOpen = true),
        )
    }

    @Test
    fun adopt_wins_even_when_a_session_could_be_opened() {
        // The regression that matters: canOpen is true in the ordinary case, so
        // an implementation that checks it first would truncate every wear a
        // test is run during.
        assertEquals(
            SessionPlan.ADOPT,
            TestHrCapture.planFor(strapStreaming = true, activeSessionId = "wear-2", canOpen = true),
        )
    }

    @Test
    fun a_streaming_strap_with_nothing_recording_opens_a_session() {
        assertEquals(
            "beats were being watched and thrown away in this case",
            SessionPlan.OPEN,
            TestHrCapture.planFor(strapStreaming = true, activeSessionId = null, canOpen = true),
        )
    }

    @Test
    fun without_a_context_no_session_is_opened() {
        // No Context means no way to close the row or enqueue its upload. Opening
        // one anyway would leave a session open on the phone forever: recorded,
        // and invisible to the doctor.
        assertEquals(
            SessionPlan.NONE,
            TestHrCapture.planFor(strapStreaming = true, activeSessionId = null, canOpen = false),
        )
    }

    @Test
    fun a_test_without_a_strap_reports_not_measured_rather_than_zero() {
        val r = TestHrCapture(scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
            .result()
        assertEquals("no strap must not look like a measured zero", false, r.available)
        assertEquals(null, r.peakHr)
        assertEquals(null, r.meanHr)
        assertEquals("no session may be claimed when none was recorded", null, r.sessionId)
    }
}
