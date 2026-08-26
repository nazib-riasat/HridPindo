package com.hridpindo.app

import com.hridpindo.app.data.Clinical
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The validated cardiac formulas (math only — cut-points are deliberately not
 * encoded in Clinical). Expected values hand-computed from the cited equations.
 */
class ClinicalTest {

    @Test
    fun tanakaHrMax() {
        assertEquals(166, Clinical.tanakaHrMax(60)) // 208 − 0.7·60 = 166
        assertEquals(173, Clinical.tanakaHrMax(50)) // 208 − 35 = 173
        assertEquals(194, Clinical.tanakaHrMax(20)) // 208 − 14 = 194
    }

    @Test
    fun karvonenTarget() {
        // rest 70, max 166, 50% → 70 + 0.5·96 = 118 (the worked example in plan §3.5.4)
        assertEquals(118, Clinical.karvonenTarget(70, 166, 0.5))
        assertEquals(70, Clinical.karvonenTarget(70, 166, 0.0))
        assertEquals(166, Clinical.karvonenTarget(70, 166, 1.0))
    }

    @Test
    fun rmssd_handComputed() {
        // IBIs 800,820,805,825 → diffs 20,−15,20 → √((400+225+400)/3) = 18.4842
        val r = Clinical.rmssd(listOf(800.0, 820.0, 805.0, 825.0))!!
        assertEquals(18.4842, r, 1e-3)
    }

    @Test
    fun rmssd_needsTwoIntervals() {
        assertNull(Clinical.rmssd(listOf(800.0)))
        assertNull(Clinical.rmssd(emptyList()))
    }

    @Test
    fun sdnn_handComputed() {
        // mean 812.5; devs ±12.5/±7.5 → √(425/3) = 11.9024
        val s = Clinical.sdnn(listOf(800.0, 820.0, 805.0, 825.0))!!
        assertEquals(11.9024, s, 1e-3)
    }

    @Test
    fun chronotropicIndex() {
        // (150−70)/(166−70) = 80/96 = 0.8333
        assertEquals(0.8333, Clinical.chronotropicIndex(150, 70, 166)!!, 1e-3)
        // Degenerate reserve → undefined, not a crash or division blow-up.
        assertNull(Clinical.chronotropicIndex(150, 166, 166))
        assertNull(Clinical.chronotropicIndex(150, 170, 166))
    }
}
