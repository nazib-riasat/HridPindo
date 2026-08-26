package com.hridpindo.app.ui.patient

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.ChatMsg
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.TtsSpeaker
import com.hridpindo.app.i18n.LocalLang
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.ui.HeartLogo
import com.hridpindo.app.ui.HpTextField
import com.hridpindo.app.ui.InfoCenter
import com.hridpindo.app.ui.TrendChart
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ChatUi(
    val messages: List<ChatMsg> = emptyList(),
    val input: String = "",
    val sending: Boolean = false,
    val speakOn: Boolean = false,
    val error: String? = null,
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val tts = TtsSpeaker(app)
    private val _s = MutableStateFlow(ChatUi())
    val s = _s.asStateFlow()

    init {
        // Restore the persisted conversation (shared with the web chat via ai_chats).
        viewModelScope.launch {
            runCatching { PatientRepo.chatHistory() }.getOrNull()?.let { history ->
                if (history.isNotEmpty() && _s.value.messages.isEmpty()) {
                    _s.value = _s.value.copy(messages = history)
                }
            }
        }
    }

    fun onInput(v: String) { _s.value = _s.value.copy(input = v) }

    /** Append a speech-recognition transcript into the input field for review. */
    fun onVoiceTranscript(text: String) {
        val merged = (_s.value.input + " " + text).trim()
        _s.value = _s.value.copy(input = merged, error = null)
    }

    fun toggleSpeak() {
        val next = !_s.value.speakOn
        if (!next) tts.stop()
        _s.value = _s.value.copy(speakOn = next)
    }

    fun onError(msg: String) { _s.value = _s.value.copy(error = msg) }

    fun send(lang: String) {
        val text = _s.value.input.trim()
        if (text.isEmpty() || _s.value.sending) return
        val history = _s.value.messages + ChatMsg("user", text)
        _s.value = _s.value.copy(messages = history, input = "", sending = true, error = null)
        viewModelScope.launch {
            try {
                PatientRepo.saveChatMessage("user", text)
                // The gemini-chat agent gathers the caller's data server-side (scoped
                // tools) and trims history to the last 12 turns; replies can carry
                // chart specs, rendered inline. Only the text persists to ai_chats.
                val resp = PatientRepo.chat(history.takeLast(12), lang)
                val reply = resp.reply ?: ""
                _s.value = _s.value.copy(
                    messages = _s.value.messages + ChatMsg("assistant", reply, charts = resp.charts),
                    sending = false,
                )
                PatientRepo.saveChatMessage("assistant", reply)
                if (_s.value.speakOn) tts.speak(reply, lang)
            } catch (e: Exception) {
                _s.value = _s.value.copy(sending = false, error = e.message ?: "Chat failed.")
            }
        }
    }

    override fun onCleared() { tts.shutdown() }
}

@Composable
fun ChatScreen(vm: ChatViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val lang = LocalLang.current
    val c = HpTheme.colors
    val listState = rememberLazyListState()

    LaunchedEffect(s.messages.size) {
        if (s.messages.isNotEmpty()) listState.animateScrollToItem(s.messages.size - 1)
    }

    // System speech-recognition (on-device UI; no cloud keys). Transcript lands in the
    // input field so the patient can review before sending.
    val sttLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) vm.onVoiceTranscript(text)
    }
    fun startVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (lang.code == "bn") "bn-BD" else "en-US")
        }
        try {
            sttLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            vm.onError(t.voiceUnavailable)
        }
    }

    Column(Modifier.fillMaxSize().background(c.bg).padding(horizontal = 16.dp).padding(top = 12.dp).imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.navChat, style = MaterialTheme.typography.headlineSmall, color = c.ink)
                Text(t.chatPoweredBy, color = c.ink3, style = MaterialTheme.typography.labelSmall)
            }
            // "Speak responses" toggle (web parity) — on-device TTS, EN/বাং.
            Text(t.speakResponses, color = c.ink2, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.width(6.dp))
            Switch(
                checked = s.speakOn,
                onCheckedChange = { vm.toggleSpeak() },
                colors = SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(t.chatDisclaimer, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (s.messages.isEmpty()) {
                InfoCenter(t.chatEmpty)
            } else {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(s.messages) { m -> Bubble(m) }
                }
            }
        }

        if (s.error != null) {
            Text(s.error!!, color = c.alert, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
        }

        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { startVoiceInput() },
                enabled = !s.sending,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.surfaceAlt)
                    .border(1.dp, c.border, RoundedCornerShape(12.dp)),
            ) {
                Icon(Icons.Outlined.Mic, contentDescription = t.speakResponses, tint = c.accentInk)
            }
            Spacer(Modifier.width(8.dp))
            HpTextField(s.input, vm::onInput, t.chatHint, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { vm.send(lang.code) },
                enabled = !s.sending && s.input.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
            ) {
                if (s.sending) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.onAccent)
                } else {
                    Text(t.send, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun Bubble(m: ChatMsg) {
    val c = HpTheme.colors
    val isUser = m.role == "user"
    val hasCharts = m.charts.isNotEmpty()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            // Chart bubbles stretch to the full width so the plot stays readable (web parity).
            (if (hasCharts) Modifier.fillMaxWidth() else Modifier.widthIn(max = 300.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(if (isUser) c.accent else c.surface)
                .then(if (isUser) Modifier else Modifier.border(1.dp, c.border, RoundedCornerShape(16.dp)))
                .padding(12.dp),
        ) {
            if (!isUser) {
                // Assistant attribution row, matching the web chat bubble header.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HeartLogo(size = 15.dp, beat = false)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "HridPindo AI",
                        color = c.accentInk,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(6.dp))
            }
            if (m.content.isNotBlank()) {
                Text(
                    m.content,
                    color = if (isUser) c.onAccent else c.ink,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            m.charts.forEach { spec -> TrendChart(spec) }
        }
    }
}
