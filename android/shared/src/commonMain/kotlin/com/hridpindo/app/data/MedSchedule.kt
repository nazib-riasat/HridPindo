package com.hridpindo.app.data

/**
 * Medication reminder scheduling — the pure part.
 *
 * ### Why reminders are LOCAL, not push
 * A reminder is knowable in advance: the schedule is already on the device. So
 * it needs no server, no Firebase, no network — it fires on a plane, in a
 * village with no signal, and on a phone that has not synced for a week. Sending
 * these through push would make the single most valuable patient notification in
 * the product depend on the single most fragile part of it.
 *
 * It is also the right privacy answer: a reminder that never leaves the phone
 * cannot leak what drug someone takes.
 *
 * ### The parsing problem this solves
 * `medications.time_of_day` is free text entered by a doctor — `'08:00 AM'`,
 * `'8 am'`, `'20:00'`, `'8:00 PM, 8:00 AM'`. It was never a structured field
 * (schema line 184 documents only "e.g."), and a reminder built on a strict
 * parser would silently skip every row a doctor typed differently. So the parser
 * is deliberately permissive and, crucially, **reports what it could not read**
 * rather than dropping it — an unparseable time means a patient gets no reminder
 * for that medicine, which they must be told about.
 */
object MedSchedule {

    /** One reminder to fire, as minutes since local midnight. */
    data class Slot(val hour: Int, val minute: Int) {
        val minutesOfDay: Int get() = hour * 60 + minute
        override fun toString(): String =
            "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"
    }

    data class Parsed(
        val slots: List<Slot>,
        /** Text we could not turn into a time — surfaced, never silently dropped. */
        val unreadable: List<String>,
    )

    private val TIME = Regex(
        """(\d{1,2})\s*[:.\s]?\s*(\d{2})?\s*(am|pm|a\.m\.|p\.m\.)?""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Accepts the shapes a doctor actually types. Multiple times per row are
     * common ("8 AM, 8 PM") and are split on commas, slashes, semicolons and the
     * words "and"/"&".
     */
    fun parse(timeOfDay: String?): Parsed {
        if (timeOfDay.isNullOrBlank()) return Parsed(emptyList(), emptyList())
        val parts = timeOfDay.split(',', ';', '/', '&')
            .flatMap { it.split(Regex("""\band\b""", RegexOption.IGNORE_CASE)) }
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val slots = mutableListOf<Slot>()
        val bad = mutableListOf<String>()
        for (p in parts) {
            val slot = parseOne(p)
            if (slot != null) slots.add(slot) else bad.add(p)
        }
        return Parsed(slots.distinctBy { it.minutesOfDay }.sortedBy { it.minutesOfDay }, bad)
    }

    private fun parseOne(text: String): Slot? {
        // Named times first — patients and doctors both write these.
        namedTime(text)?.let { return it }

        val m = TIME.find(text) ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        val marker = m.groupValues[3].lowercase().replace(".", "")

        if (minute !in 0..59) return null
        when {
            marker.startsWith("p") && hour < 12 -> hour += 12
            marker.startsWith("a") && hour == 12 -> hour = 0
        }
        if (hour !in 0..23) return null
        // A bare number with no marker and no minutes ("8") is ambiguous, but
        // refusing it would drop a very common entry. Morning is the safer
        // reading: an early reminder is a nuisance, a missed one is a missed dose.
        return Slot(hour, minute)
    }

    private fun namedTime(text: String): Slot? {
        val t = text.lowercase()
        return when {
            "morning" in t || "সকাল" in t -> Slot(8, 0)
            "noon" in t || "midday" in t || "দুপুর" in t -> Slot(13, 0)
            "afternoon" in t -> Slot(15, 0)
            "evening" in t || "বিকাল" in t -> Slot(18, 0)
            "night" in t || "bedtime" in t || "রাত" in t -> Slot(21, 0)
            else -> null
        }
    }

    /**
     * Next occurrence of [slot] strictly after [nowMinutesOfDay], as a delay in
     * minutes. Wraps to tomorrow — that wrap is why a reminder set for 08:00 and
     * scheduled at 09:00 fires tomorrow rather than immediately.
     */
    fun minutesUntil(slot: Slot, nowMinutesOfDay: Int): Int {
        val diff = slot.minutesOfDay - nowMinutesOfDay
        return if (diff > 0) diff else diff + 24 * 60
    }

    /** A stable id per (medication, slot) so rescheduling replaces rather than
     *  duplicates — the classic cause of a patient getting six identical alarms. */
    fun requestCode(medicationId: Int, slot: Slot): Int =
        medicationId * 10_000 + slot.minutesOfDay
}
