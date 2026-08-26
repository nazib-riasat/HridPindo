package com.hridpindo.app

import com.hridpindo.app.data.PpgRawRow
import com.hridpindo.app.data.StudyCsv
import com.hridpindo.app.data.StudyGrid
import com.hridpindo.app.data.StudyMeta
import com.hridpindo.app.data.StudyPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyGridTest {

    private val meta = StudyMeta(
        subjectCode = "S01", cohort = "healthy", age = 24, sex = "m",
        fitzpatrick = "IV", betaBlocker = false, restingHr = 68,
        deviceModel = "Test Phone", appVersion = "1.0",
    )

    @Test
    fun aggregates_one_row_per_second_with_phase() {
        val g = StudyGrid()
        g.phase = StudyPhase.REST
        g.addH10(1_000, 70, listOf(850.0))
        g.addPpg(1_100, 120.0, beat = true, bpmLive = 71)
        g.addPpg(1_500, 122.0, beat = false, bpmLive = 71)
        g.phase = StudyPhase.WALK
        g.addH10(2_200, 95, emptyList())
        g.addAccelMag(2_300, 3.5)

        val rows = g.snapshot()
        assertEquals(2, rows.size)
        val r0 = rows[0]
        assertEquals("rest", r0.phase)
        assertEquals(70, r0.hrH10)
        assertEquals(listOf(850.0), r0.rrMs)
        assertEquals(121.0, r0.ppgRedMean!!, 0.001)
        assertEquals(1, r0.ppgBeats)
        assertEquals(71, r0.ppgBpmLive)
        val r1 = rows[1]
        assertEquals("walk", r1.phase)
        assertEquals(95, r1.hrH10)
        assertEquals(3.5, r1.motionMag!!, 0.001)
    }

    @Test
    fun cadence_from_step_deltas() {
        val g = StudyGrid()
        g.phase = StudyPhase.WALK
        g.addSteps(10_000, 100)
        g.addSteps(11_000, 102)   // +2 steps in 1 s → 120 spm
        g.addSteps(12_000, 104)
        val rows = g.snapshot()
        assertNull(rows[0].cadenceSpm) // no earlier reference
        assertEquals(120.0, rows[1].cadenceSpm!!, 0.001)
        assertEquals(120.0, rows[2].cadenceSpm!!, 0.001)
    }

    @Test
    fun csv_has_protocol_columns_and_marker() {
        val g = StudyGrid()
        g.phase = StudyPhase.REST
        g.addH10(5_000, 66, listOf(900.0, 910.0))
        g.mark(5_100)
        val csv = StudyCsv.gridCsv(meta, g.snapshot())
        val lines = csv.trim().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].startsWith("subject_code,cohort,phase,t_ms,hr_h10,rr_ms,"))
        assertTrue(lines[1].startsWith("S01,healthy,rest,5000,66,\"900.0;910.0\","))
        assertTrue(lines[1].contains(",1,IV,0,24,m,68,")) // marker=1 then covariates
    }

    @Test
    fun ppg_csv_streams_raw_frames() {
        val csv = StudyCsv.ppgCsv(meta, listOf(PpgRawRow(1_000, 120.55, "rest")))
        val lines = csv.trim().lines()
        assertEquals("subject_code,phase,t_ms,red", lines[0])
        assertEquals("S01,rest,1000,120.55", lines[1])
    }
}
