package com.hridpindo.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Defect **C39** — "this strap does not expose PMD" was shown for a strap that
 * does, because availability was a two-state flag doing a three-state job.
 *
 * `_pmdAvailable` starts false and is only set true once the subscribe chain
 * completes, so during connection setup it is indistinguishable from "the strap
 * has no PMD service". A capture started in that window had its command
 * **dropped** and the user was told the hardware lacked a capability it has.
 *
 * The gate logic is reproduced here rather than driven through `HrBle`, which
 * needs a live `BluetoothGatt`. What is under test is the decision table, since
 * that is where the conflation lived.
 */
class PmdAvailabilityTest {

    /** Mirrors the guard at the top of `HrBle.enqueuePmd`. */
    private fun decide(probed: Boolean, available: Boolean): String =
        if (probed && !available) "error" else "queue"

    @Test
    fun before_discovery_a_command_is_queued_not_rejected() {
        assertEquals(
            "setup in progress must defer, never claim the strap lacks PMD",
            "queue", decide(probed = false, available = false),
        )
    }

    @Test
    fun after_discovery_finds_no_pmd_the_command_is_rejected() {
        assertEquals("error", decide(probed = true, available = false))
    }

    @Test
    fun after_discovery_finds_pmd_the_command_is_queued() {
        assertEquals("queue", decide(probed = true, available = true))
    }

    /**
     * The regression in one line: the old guard was `if (!available)`, which
     * rejects during setup. Every state where the two disagree is a bug the fix
     * closes.
     */
    @Test
    fun the_old_guard_rejected_a_capable_strap_during_setup() {
        fun old(available: Boolean) = if (!available) "error" else "queue"
        // The failing case, on real hardware: probed=false, available=false.
        assertEquals("error", old(false))
        assertEquals("queue", decide(probed = false, available = false))
    }
}
