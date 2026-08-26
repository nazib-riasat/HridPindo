package com.hridpindo.app

import com.hridpindo.app.data.MedSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Medication reminders — the parser.
 *
 * `medications.time_of_day` is free text a doctor types (schema line 184 says
 * only "e.g."), so the realistic inputs below are the specification. A strict
 * parser would silently skip rows and a patient would never learn why their
 * reminder never came — which is why unreadable text is *reported*, not dropped.
 */
class MedScheduleTest {

    private fun slots(s: String?) = MedSchedule.parse(s).slots.map { it.toString() }

    @Test
    fun reads_the_format_the_schema_documents() {
        assertEquals(listOf("08:00"), slots("08:00 AM"))
    }

    @Test
    fun reads_the_shapes_a_doctor_actually_types() {
        assertEquals(listOf("08:00"), slots("8 am"))
        assertEquals(listOf("20:00"), slots("8:00 PM"))
        assertEquals(listOf("20:00"), slots("20:00"))
        assertEquals(listOf("08:30"), slots("8.30 a.m."))
        assertEquals(listOf("00:15"), slots("12:15 AM"))     // midnight, not noon
        assertEquals(listOf("12:15"), slots("12:15 PM"))     // noon stays noon
    }

    @Test
    fun splits_multiple_times_in_one_field() {
        assertEquals(listOf("08:00", "20:00"), slots("8:00 AM, 8:00 PM"))
        assertEquals(listOf("08:00", "14:00", "20:00"), slots("8am / 2pm / 8pm"))
        assertEquals(listOf("09:00", "21:00"), slots("9 AM and 9 PM"))
    }

    @Test
    fun understands_named_times_including_bangla() {
        assertEquals(listOf("08:00"), slots("morning"))
        assertEquals(listOf("21:00"), slots("at night"))
        assertEquals(listOf("08:00"), slots("সকাল"))
        assertEquals(listOf("21:00"), slots("রাত"))
    }

    @Test
    fun the_same_time_twice_schedules_one_alarm_not_two() {
        assertEquals(listOf("08:00"), slots("8 AM, 08:00"))
    }

    /** The property that keeps a patient informed rather than silently unserved. */
    @Test
    fun text_it_cannot_read_is_reported_rather_than_dropped() {
        val p = MedSchedule.parse("with food")
        assertTrue(p.slots.isEmpty())
        assertEquals(listOf("with food"), p.unreadable)
    }

    @Test
    fun a_partly_readable_field_keeps_what_it_can_and_reports_the_rest() {
        val p = MedSchedule.parse("8 AM, after meals")
        assertEquals(listOf("08:00"), p.slots.map { it.toString() })
        assertEquals(listOf("after meals"), p.unreadable)
    }

    @Test
    fun an_empty_field_is_not_an_error() {
        assertTrue(MedSchedule.parse(null).slots.isEmpty())
        assertTrue(MedSchedule.parse("").unreadable.isEmpty())
    }

    // ── next-occurrence arithmetic ──────────────────────────────────────────

    @Test
    fun a_time_still_ahead_today_fires_today() {
        val eight = MedSchedule.Slot(8, 0)
        assertEquals(120, MedSchedule.minutesUntil(eight, 6 * 60))   // 06:00 → 2 h
    }

    /** The wrap that stops a reminder firing the instant it is scheduled. */
    @Test
    fun a_time_already_past_wraps_to_tomorrow() {
        val eight = MedSchedule.Slot(8, 0)
        assertEquals(23 * 60, MedSchedule.minutesUntil(eight, 9 * 60))  // 09:00 → 23 h
    }

    @Test
    fun exactly_now_waits_a_full_day_rather_than_firing_twice() {
        val eight = MedSchedule.Slot(8, 0)
        assertEquals(24 * 60, MedSchedule.minutesUntil(eight, 8 * 60))
    }

    /** Stable ids are what make rescheduling replace instead of stack — six
     *  duplicate alarms for one tablet is the classic bug here. */
    @Test
    fun request_codes_are_stable_and_unique_per_medicine_and_time() {
        val a = MedSchedule.requestCode(7, MedSchedule.Slot(8, 0))
        val b = MedSchedule.requestCode(7, MedSchedule.Slot(20, 0))
        val c = MedSchedule.requestCode(8, MedSchedule.Slot(8, 0))
        assertEquals(a, MedSchedule.requestCode(7, MedSchedule.Slot(8, 0)))  // stable
        assertTrue(a != b && b != c && a != c)                                // unique
    }
}
