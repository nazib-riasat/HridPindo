package com.hridpindo.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WalkWindowTest {

    @Test fun `too few minutes returns sentinel`() {
        assertEquals(0 to -1, WalkWindow.peak(intArrayOf(10, 20, 30), 6))
        assertEquals(0 to -1, WalkWindow.peak(intArrayOf(), 1))
    }

    @Test fun `non-positive window returns sentinel`() {
        assertEquals(0 to -1, WalkWindow.peak(intArrayOf(1, 2, 3), 0))
        assertEquals(0 to -1, WalkWindow.peak(intArrayOf(1, 2, 3), -2))
    }

    @Test fun `exact window length sums the whole array`() {
        assertEquals(60 to 0, WalkWindow.peak(intArrayOf(10, 20, 30), 3))
    }

    @Test fun `finds the best contiguous window and its start index`() {
        // minutes: 0 0 [50 60 55 40 45 50] 0 0  → best 6-min block starts at index 2
        val perMin = intArrayOf(0, 0, 50, 60, 55, 40, 45, 50, 0, 0)
        val (peak, start) = WalkWindow.peak(perMin, 6)
        assertEquals(300, peak)
        assertEquals(2, start)
    }

    @Test fun `prefers the earliest window on a tie`() {
        // two equal 2-min sums (30) — the earliest start wins
        val (peak, start) = WalkWindow.peak(intArrayOf(20, 10, 20, 10, 20), 2)
        assertEquals(30, peak)
        assertEquals(0, start)
    }

    @Test fun `all-zero history yields a zero peak at the start`() {
        val (peak, start) = WalkWindow.peak(IntArray(10) { 0 }, 6)
        assertEquals(0, peak)
        assertEquals(0, start) // a real all-zero window; caller treats peak<=0 as "no walking"
    }

    @Test fun `single dominant minute inside a longer window`() {
        // a burst of 100 steps in one minute, window 6 spanning it
        val perMin = intArrayOf(0, 0, 0, 100, 0, 0, 0, 0)
        val (peak, _) = WalkWindow.peak(perMin, 6)
        assertEquals(100, peak)
    }
}
