package com.hridpindo.app.data.cr

/**
 * Screening instruments (CR gap analysis, Tier 1 item 3).
 *
 * ### Why this exists
 * Psychosocial management is a core component of cardiac rehabilitation and the
 * system had one boolean for it — `patients.significant_depression`, ticked once
 * by a doctor as an input to risk stratification, never screened and never
 * repeated. Depression roughly doubles mortality after a cardiac event and is
 * the strongest single predictor of dropping out of rehabilitation, so a
 * programme that cannot see it cannot address the main cause of its own
 * attrition — and will read that attrition as the patient losing interest.
 *
 * ### Licensing, checked before anything was written
 * **PHQ-2, PHQ-8, PHQ-9 and GAD-7 are public domain.** Pfizer released them in
 * 2010 with no copyright restriction and no charge, which is why their item text
 * can appear in this file at all. **SF-12 and EQ-5D are NOT** — both require a
 * licence, so no quality-of-life instrument content ships here. [Instrument] is
 * deliberately generic so a licensed one can be added as data once obtained,
 * rather than this file growing a copyright problem.
 *
 * ### The line on scoring versus interpretation
 * Summing items is arithmetic and is implemented here. Deciding that a total of
 * 10 means "moderate depression, refer" is a **clinical cut-point**, and rule #1
 * says those are never seeded without a clinician's signature. So [Band] values
 * are configuration, they arrive from `instrument_bands` in the database, and
 * with none configured a score is reported as a **number with no interpretation
 * at all**. Nothing auto-alerts on a screening result until someone qualified
 * has said what the thresholds mean.
 */

/** One question. [options] are the ordered response choices, index = points. */
data class InstrumentItem(
    val key: String,
    val text: String,
    val textBn: String,
    val options: List<String>,
    val optionsBn: List<String>,
    /**
     * True for an item that must never be summarised away into a total —
     * currently only PHQ-9 item 9 (self-harm), which requires its own response
     * path regardless of the total score. See [Instrument.safetyItemKey].
     */
    val safetyCritical: Boolean = false,
)

/**
 * An interpretation band. **Comes from configuration, never from this file.**
 * `minScore`/`maxScore` are inclusive.
 */
data class Band(val minScore: Int, val maxScore: Int, val label: String)

data class Instrument(
    val code: String,
    val version: String,
    val title: String,
    val titleBn: String,
    /** The recall window the items ask about; printed with every result, because
     *  a score without its window is not comparable to another score. */
    val recallWindow: String,
    val items: List<InstrumentItem>,
) {
    val maxScore: Int get() = items.sumOf { it.options.size - 1 }
    val safetyItemKey: String? get() = items.firstOrNull { it.safetyCritical }?.key
}

/** A completed questionnaire, scored. */
data class InstrumentResult(
    val code: String,
    val version: String,
    /** item key → chosen option index (= points). */
    val responses: Map<String, Int>,
    val totalScore: Int,
    val maxScore: Int,
    /**
     * Null when no bands are configured — which is the default state and is
     * correct. A number the reader can see, with no judgement attached.
     */
    val band: String?,
    /**
     * Set when a safety-critical item was answered above zero. Carried
     * SEPARATELY from the total because a low total with a positive self-harm
     * item is the case a total score hides, and it is the case that matters most.
     */
    val safetyFlag: Boolean,
    val complete: Boolean,
)

object Instruments {

    const val PHQ2 = "PHQ-2"
    const val PHQ8 = "PHQ-8"
    const val PHQ9 = "PHQ-9"
    const val GAD7 = "GAD-7"

    private val FREQ = listOf(
        "Not at all", "Several days", "More than half the days", "Nearly every day",
    )
    private val FREQ_BN = listOf(
        "একদমই না", "কয়েক দিন", "অর্ধেকের বেশি দিন", "প্রায় প্রতিদিন",
    )

    private fun item(key: String, en: String, bn: String, safety: Boolean = false) =
        InstrumentItem(key, en, bn, FREQ, FREQ_BN, safety)

    /** The nine PHQ items in order. PHQ-2 is the first two, PHQ-8 the first
     *  eight, PHQ-9 all nine — one list, so the wording cannot drift between
     *  the variants. */
    private val PHQ_ITEMS = listOf(
        item("phq1", "Little interest or pleasure in doing things",
            "কাজকর্মে আগ্রহ বা আনন্দ কম পাওয়া"),
        item("phq2", "Feeling down, depressed, or hopeless",
            "মন খারাপ, বিষণ্ণ বা আশাহীন লাগা"),
        item("phq3", "Trouble falling or staying asleep, or sleeping too much",
            "ঘুমাতে অসুবিধা, ঘুম ভেঙে যাওয়া, বা অতিরিক্ত ঘুমানো"),
        item("phq4", "Feeling tired or having little energy",
            "ক্লান্ত লাগা বা শক্তি কম থাকা"),
        item("phq5", "Poor appetite or overeating",
            "খাওয়ার রুচি কমে যাওয়া বা বেশি খাওয়া"),
        item("phq6", "Feeling bad about yourself — or that you are a failure, or have let yourself or your family down",
            "নিজেকে খারাপ মনে হওয়া — বা নিজেকে ব্যর্থ মনে হওয়া, অথবা নিজের বা পরিবারের প্রত্যাশা পূরণ করতে না পারা"),
        item("phq7", "Trouble concentrating on things, such as reading or watching television",
            "কোনো কিছুতে মনোযোগ দিতে অসুবিধা, যেমন পড়া বা টিভি দেখা"),
        item("phq8", "Moving or speaking so slowly that other people could have noticed — or being so fidgety or restless that you have been moving a lot more than usual",
            "এত ধীরে নড়াচড়া বা কথা বলা যে অন্যরা লক্ষ্য করেছে — অথবা এত অস্থির থাকা যে স্বাভাবিকের চেয়ে অনেক বেশি নড়াচড়া করেছেন"),
        item("phq9", "Thoughts that you would be better off dead, or of hurting yourself in some way",
            "মরে গেলে ভালো হতো এমন চিন্তা, বা নিজের ক্ষতি করার চিন্তা", safety = true),
    )

    private val GAD_ITEMS = listOf(
        item("gad1", "Feeling nervous, anxious, or on edge", "উদ্বিগ্ন, দুশ্চিন্তাগ্রস্ত বা অস্থির লাগা"),
        item("gad2", "Not being able to stop or control worrying", "দুশ্চিন্তা থামাতে বা নিয়ন্ত্রণ করতে না পারা"),
        item("gad3", "Worrying too much about different things", "নানা বিষয়ে অতিরিক্ত দুশ্চিন্তা করা"),
        item("gad4", "Trouble relaxing", "স্বস্তি পেতে বা শিথিল হতে অসুবিধা"),
        item("gad5", "Being so restless that it is hard to sit still", "এত অস্থির লাগা যে চুপ করে বসে থাকা কঠিন"),
        item("gad6", "Becoming easily annoyed or irritable", "সহজেই বিরক্ত বা খিটখিটে হয়ে যাওয়া"),
        item("gad7", "Feeling afraid as if something awful might happen", "ভয় লাগা, যেন খারাপ কিছু ঘটতে চলেছে"),
    )

    private const val RECALL = "over the last 2 weeks"

    val phq2 = Instrument(PHQ2, "1.0", "Mood — quick check", "মন — সংক্ষিপ্ত পরীক্ষা", RECALL, PHQ_ITEMS.take(2))

    /**
     * **PHQ-8 is the default full screen, not PHQ-9 — a deliberate safety
     * decision.**
     *
     * PHQ-9's ninth item asks about thoughts of self-harm. Asking that question
     * creates a duty to respond to the answer, and this system has no crisis
     * pathway: no on-call clinician, no defined response time, no local crisis
     * line configured. PHQ-8 is a validated eight-item variant used precisely in
     * settings that cannot guarantee that response, and it performs comparably
     * for detecting depression.
     *
     * Asking someone whether they want to die and then doing nothing with the
     * answer is worse than not asking. [phq9] therefore exists and is switched on
     * only when a crisis pathway is configured — see `CrConfig.phq9Enabled`.
     */
    val phq8 = Instrument(PHQ8, "1.0", "Mood", "মন", RECALL, PHQ_ITEMS.take(8))

    /** Full PHQ-9 including the self-harm item. Enable only with a crisis pathway. */
    val phq9 = Instrument(PHQ9, "1.0", "Mood", "মন", RECALL, PHQ_ITEMS)

    val gad7 = Instrument(GAD7, "1.0", "Worry", "দুশ্চিন্তা", RECALL, GAD_ITEMS)

    val all = listOf(phq2, phq8, phq9, gad7)

    fun byCode(code: String): Instrument? = all.firstOrNull { it.code == code }

    /**
     * Score a set of responses.
     *
     * Unanswered items are **not** treated as zero. A partially completed
     * questionnaire scored as though the blanks were "not at all" reads as a
     * healthier patient than one who answered nothing, which is the wrong
     * direction to be wrong in; [InstrumentResult.complete] carries the truth and
     * surfaces must respect it.
     */
    fun score(
        instrument: Instrument,
        responses: Map<String, Int>,
        bands: List<Band> = emptyList(),
    ): InstrumentResult {
        val clean = responses.filterKeys { k -> instrument.items.any { it.key == k } }
            .mapValues { (k, v) ->
                val item = instrument.items.first { it.key == k }
                v.coerceIn(0, item.options.size - 1)
            }
        val total = clean.values.sum()
        val complete = clean.size == instrument.items.size
        val safety = instrument.safetyItemKey?.let { (clean[it] ?: 0) > 0 } ?: false
        // Only interpret a COMPLETE questionnaire: a band derived from a partial
        // total is a judgement about data that does not exist.
        val band = if (complete) bands.firstOrNull { total in it.minScore..it.maxScore }?.label else null
        return InstrumentResult(
            code = instrument.code,
            version = instrument.version,
            responses = clean,
            totalScore = total,
            maxScore = instrument.maxScore,
            band = band,
            safetyFlag = safety,
            complete = complete,
        )
    }

    /**
     * The AHA's recommended sequence: PHQ-2 for everyone, escalate to the full
     * screen only when it is positive. Returns the instrument to administer
     * next, or null when the screen is finished.
     *
     * [escalateAtOrAbove] is a **clinical cut-point** and therefore has no
     * default here. With none configured this returns null — the PHQ-2 score is
     * recorded and shown, and nothing escalates automatically. That is the
     * intended behaviour before sign-off, not a gap.
     */
    fun nextAfterPhq2(
        phq2Result: InstrumentResult,
        escalateAtOrAbove: Int?,
        phq9Enabled: Boolean,
    ): Instrument? {
        if (!phq2Result.complete) return null
        val cut = escalateAtOrAbove ?: return null
        if (phq2Result.totalScore < cut) return null
        return if (phq9Enabled) phq9 else phq8
    }
}
