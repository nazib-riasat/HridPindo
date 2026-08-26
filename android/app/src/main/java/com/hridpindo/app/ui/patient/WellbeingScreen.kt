package com.hridpindo.app.ui.patient

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hridpindo.app.data.EducationModule
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import com.hridpindo.app.data.cr.Instrument
import com.hridpindo.app.data.cr.Instruments
import com.hridpindo.app.ui.MarkdownText
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Wellbeing — the patient side of the programme layer (CR gap analysis Tier 1
 * items 2–3, Tier 2 item 7).
 *
 * Three things a cardiac rehabilitation programme must do that this product did
 * not do at all: ask how someone's mood is, ask about tobacco, and teach them
 * something. None of it is monitoring, and all of it is core.
 *
 * ### The questionnaire is answered by the patient, in their own language
 * A screening instrument administered by a doctor reading questions aloud is a
 * different measurement from one someone answers privately, and for mood the
 * private version is the more honest of the two. Both languages carry the full
 * item text; nothing is abbreviated for space.
 *
 * ### Nothing here tells the patient what their score means
 * The screen thanks them and stops. Interpretation belongs to the clinician —
 * and until bands are approved there is no interpretation to give anyone. A
 * patient told "your score suggests moderate depression" by an app has been
 * handed a diagnosis by software, which is precisely what this project does not
 * do (BLOCK3 §6, rule #1).
 */

data class WellbeingUi(
    val loading: Boolean = true,
    val tobaccoStatus: String? = null,
    val smokeless: Boolean = false,
    val modules: List<EducationModule> = emptyList(),
    /** True when the list came from cache because the network fetch failed.
     *  Shown to the patient, because a saved copy may be out of date. */
    val modulesFromCache: Boolean = false,
    /** True when we could not load AND had nothing cached. Distinct from an
     *  empty curriculum, which is a legitimate state. */
    val modulesUnavailable: Boolean = false,
    val completed: Set<Int> = emptySet(),
    val openModule: EducationModule? = null,
    val activeInstrument: Instrument? = null,
    val answers: Map<String, Int> = emptyMap(),
    val justSaved: Boolean = false,
    val error: String? = null,
)

class WellbeingViewModel(app: Application) : AndroidViewModel(app) {
    private val _s = MutableStateFlow(WellbeingUi())
    val s = _s.asStateFlow()
    private val store = SettingsStore(app)
    private val json = Json { ignoreUnknownKeys = true }

    init { load() }

    /**
     * Load the curriculum, falling back to the last good copy.
     *
     * A fetch failure and an empty curriculum are different facts and are now
     * reported as such. On failure we show the cached copy and say it is cached;
     * with no cache we say we could not load, rather than claiming there is
     * nothing to read.
     */
    fun load() {
        viewModelScope.launch {
            val fetched = PatientRepo.educationModules()
            val done = PatientRepo.completedModuleIds()
            if (fetched != null) {
                // Cache only a NON-EMPTY curriculum. Caching an empty list would
                // make a later offline load read the cache, find nothing, and
                // fall back to "nothing to read yet" — reintroducing exactly the
                // confusion this whole change exists to remove.
                if (fetched.isNotEmpty()) {
                    runCatching { store.setEduCache(json.encodeToString(fetched)) }
                }
                _s.value = _s.value.copy(
                    loading = false, modules = fetched, completed = done,
                    modulesFromCache = false, modulesUnavailable = false,
                )
            } else {
                val cached = runCatching {
                    store.eduCacheFlow.first()
                        ?.let { json.decodeFromString<List<EducationModule>>(it) }
                        ?.takeIf { it.isNotEmpty() }     // an empty cache is no cache
                }.getOrNull()
                _s.value = _s.value.copy(
                    loading = false,
                    modules = cached ?: emptyList(),
                    completed = done,
                    modulesFromCache = cached != null,
                    modulesUnavailable = cached == null,
                )
            }
        }
    }

    fun startInstrument(i: Instrument) {
        _s.value = _s.value.copy(activeInstrument = i, answers = emptyMap(), justSaved = false)
    }

    fun answer(key: String, value: Int) {
        _s.value = _s.value.copy(answers = _s.value.answers + (key to value))
    }

    fun cancelInstrument() { _s.value = _s.value.copy(activeInstrument = null, answers = emptyMap()) }

    /**
     * Save and stop. The result is scored here so the total and the safety flag
     * are computed from the same code the doctor's screen reads, but **no band
     * is requested and none is shown** — the patient is not the audience for an
     * interpretation.
     */
    fun submit() {
        val inst = _s.value.activeInstrument ?: return
        val result = Instruments.score(inst, _s.value.answers)
        viewModelScope.launch {
            val ok = PatientRepo.saveAssessment(result)
            _s.value = if (ok) {
                _s.value.copy(activeInstrument = null, answers = emptyMap(), justSaved = true, error = null)
            } else {
                // Do NOT clear the answers on failure — they would have to be
                // typed again, and a mood questionnaire is not something people
                // cheerfully repeat.
                _s.value.copy(error = "Could not send your answers. Please try again.")
            }
        }
    }

    fun setTobacco(status: String) {
        _s.value = _s.value.copy(tobaccoStatus = status)
        viewModelScope.launch { PatientRepo.setTobaccoStatus(status, _s.value.smokeless) }
    }

    fun setSmokeless(v: Boolean) {
        _s.value = _s.value.copy(smokeless = v)
        val st = _s.value.tobaccoStatus ?: return
        viewModelScope.launch { PatientRepo.setTobaccoStatus(st, v) }
    }

    fun openModule(m: EducationModule) { _s.value = _s.value.copy(openModule = m) }
    fun closeModule() { _s.value = _s.value.copy(openModule = null) }

    fun completeModule(m: EducationModule) {
        _s.value = _s.value.copy(completed = _s.value.completed + m.id, openModule = null)
        viewModelScope.launch { PatientRepo.markModuleComplete(m.id) }
    }
}

@Composable
fun WellbeingScreen(onBack: () -> Unit, vm: WellbeingViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    // Which catalog is active. Compared by reference rather than by a
    // language code, because `Strings` is an interface with two object
    // implementations and deliberately carries no code field.
    val bn = t === com.hridpindo.app.i18n.BnStrings

    Column(
        Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        TextButton(onClick = onBack, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Text("‹ ${t.navDashboard}", color = c.accent, fontWeight = FontWeight.Bold)
        }
        Text(t.wellbeingTitle, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(14.dp))

        s.error?.let {
            Text(it, color = c.warn, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(10.dp))
        }

        // ── An open questionnaire takes over the screen ──
        val active = s.activeInstrument
        if (active != null) {
            HpCard {
                Text(
                    if (bn) active.titleBn else active.title,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.ink,
                )
                Spacer(Modifier.height(2.dp))
                // The recall window travels with the questions: a score is not
                // comparable to another one taken over a different window.
                Text(t.wellbeingRecall, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(14.dp))

                active.items.forEach { item ->
                    Text(
                        if (bn) item.textBn else item.text,
                        color = c.ink, style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(6.dp))
                    val opts = if (bn) item.optionsBn else item.options
                    opts.forEachIndexed { idx, label ->
                        Row(
                            Modifier.fillMaxWidth()
                                .selectable(
                                    selected = s.answers[item.key] == idx,
                                    onClick = { vm.answer(item.key, idx) },
                                )
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = s.answers[item.key] == idx, onClick = { vm.answer(item.key, idx) })
                            Spacer(Modifier.width(6.dp))
                            Text(label, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                val done = s.answers.size == active.items.size
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HpButton(
                        t.wellbeingSubmit, onClick = { vm.submit() }, enabled = done,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { vm.cancelInstrument() }) {
                        Text(t.wellbeingCancel, color = c.ink2, style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (!done) {
                    Spacer(Modifier.height(6.dp))
                    Text(t.wellbeingAnswerAll, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                }
            }
            return@Column
        }

        // ── Mood / worry ──
        HpCard {
            Text(t.wellbeingCheckTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.ink)
            Spacer(Modifier.height(2.dp))
            Text(t.wellbeingCheckHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
            if (s.justSaved) {
                Spacer(Modifier.height(8.dp))
                // Thanks, and nothing else. No score, no meaning.
                Text(t.wellbeingThanks, color = c.good, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
            // HpButton fills its parent's width, so two of them in a Row need
            // explicit weights or the second is pushed off screen entirely.
            Row {
                HpButton(
                    t.wellbeingMood, onClick = { vm.startInstrument(Instruments.phq8) },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                HpButton(
                    t.wellbeingWorry, onClick = { vm.startInstrument(Instruments.gad7) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        // ── Tobacco ──
        HpCard {
            Text(t.tobaccoTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.ink)
            Spacer(Modifier.height(2.dp))
            Text(t.tobaccoHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(10.dp))
            listOf(
                "never" to t.tobaccoNever,
                "former" to t.tobaccoFormer,
                "current" to t.tobaccoCurrent,
            ).forEach { (key, label) ->
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = s.tobaccoStatus == key, onClick = { vm.setTobacco(key) })
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.tobaccoStatus == key, onClick = { vm.setTobacco(key) })
                    Spacer(Modifier.width(6.dp))
                    Text(label, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (s.tobaccoStatus == "current" || s.tobaccoStatus == "former") {
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = s.smokeless, onClick = { vm.setSmokeless(!s.smokeless) })
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.Checkbox(checked = s.smokeless, onCheckedChange = { vm.setSmokeless(it) })
                    Spacer(Modifier.width(6.dp))
                    Text(t.tobaccoSmokeless, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        // ── Education ──
        val open = s.openModule
        if (open != null) {
            HpCard {
                Text(
                    if (bn) open.title_bn ?: open.title else open.title,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.ink,
                )
                Spacer(Modifier.height(8.dp))
                // The modules are authored in Markdown; rendering the raw string
                // showed patients "## " and "**" in the emergency advice.
                MarkdownText(
                    source = if (bn) open.body_bn ?: open.body else open.body,
                    bodyColor = c.ink2,
                    headingColor = c.ink,
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HpButton(
                        t.eduDone, onClick = { vm.completeModule(open) },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { vm.closeModule() }) {
                        Text(t.wellbeingCancel, color = c.ink2, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        } else {
            HpCard {
                Text(t.eduTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.ink)
                Spacer(Modifier.height(2.dp))
                Text(t.eduHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(10.dp))
                if (s.modulesUnavailable) {
                    // NOT "nothing to read" — we simply could not ask.
                    Text(t.eduUnavailable, color = c.warn, style = MaterialTheme.typography.bodySmall)
                } else if (s.modules.isEmpty()) {
                    Text(t.eduEmpty, color = c.ink3, style = MaterialTheme.typography.bodySmall)
                } else {
                    if (s.modulesFromCache) {
                        Text(t.eduCached, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(6.dp))
                    }
                    s.modules.forEach { m ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (bn) m.title_bn ?: m.title else m.title,
                                    color = c.ink, style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                m.category?.let {
                                    Text(it, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (s.completed.contains(m.id)) {
                                Text("✓", color = c.good, style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.width(8.dp))
                            }
                            TextButton(onClick = { vm.openModule(m) }) {
                                Text(t.eduRead, color = c.accent, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
