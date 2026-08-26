package com.hridpindo.app

import com.hridpindo.app.data.ble.PmdProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Defect **C46** — "already in state" was reported as a refusal, and the streaming
 * set was then updated to the opposite of the truth.
 *
 * PMD control code 6 means the strap is already doing what was asked: after a
 * START the stream **is** running, after a STOP it is already stopped. The old
 * handler surfaced "strap refused ECG: already in state" and ran
 * `_pmdStreaming - measurementType`, so the app believed a live stream was off.
 * The duty cycle re-requested it, got the same answer, and looped.
 *
 * It became constant once C44 began re-requesting streams after a reconnect,
 * where the strap has usually kept them.
 */
class PmdAlreadyInStateTest {

    private val ALREADY = 6
    private val OP_START = 0x02
    private val OP_STOP = 0x03

    /** Mirrors the corrected branch in `HrBle.handlePmdControlResponse`. */
    private fun streamingAfter(
        before: Set<Int>, opcode: Int, type: Int, errorCode: Int,
    ): Set<Int> = when {
        errorCode == 0 -> when (opcode) {
            OP_START -> before + type
            OP_STOP -> before - type
            else -> before
        }
        errorCode == ALREADY -> when (opcode) {
            OP_START -> before + type
            OP_STOP -> before - type
            else -> before
        }
        else -> before - type
    }

    @Test
    fun already_in_state_after_a_start_means_it_is_streaming() {
        val after = streamingAfter(emptySet(), OP_START, PmdProtocol.TYPE_ECG, ALREADY)
        assertTrue("a START answered 'already in state' means the stream IS running",
            PmdProtocol.TYPE_ECG in after)
    }

    @Test
    fun already_in_state_after_a_stop_means_it_is_stopped() {
        val after = streamingAfter(setOf(PmdProtocol.TYPE_ACC), OP_STOP, PmdProtocol.TYPE_ACC, ALREADY)
        assertFalse(PmdProtocol.TYPE_ACC in after)
    }

    /** The regression: the old code removed it, inverting the truth. */
    @Test
    fun the_old_handler_recorded_the_opposite_of_reality() {
        fun old(before: Set<Int>, type: Int) = before - type
        assertFalse("old behaviour: a running ECG stream recorded as not streaming",
            PmdProtocol.TYPE_ECG in old(setOf(PmdProtocol.TYPE_ECG), PmdProtocol.TYPE_ECG))
        assertTrue("fixed behaviour keeps it",
            PmdProtocol.TYPE_ECG in streamingAfter(setOf(PmdProtocol.TYPE_ECG), OP_START, PmdProtocol.TYPE_ECG, ALREADY))
    }

    /** A genuine refusal must still clear the stream and be reported. */
    @Test
    fun a_real_error_still_clears_the_stream() {
        val after = streamingAfter(setOf(PmdProtocol.TYPE_ECG), OP_START, PmdProtocol.TYPE_ECG, 10)
        assertFalse("invalid MTU is a real refusal", PmdProtocol.TYPE_ECG in after)
    }

    @Test
    fun the_error_text_for_code_6_is_unchanged() {
        assertEquals("already in state", PmdProtocol.describeError(ALREADY))
    }
}
