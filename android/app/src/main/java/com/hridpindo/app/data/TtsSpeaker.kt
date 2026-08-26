package com.hridpindo.app.data

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Thin wrapper around Android's ON-DEVICE TextToSpeech engine for the AI chat's
 * "speak responses" mode. No cloud keys involved (unlike the web's Google-TTS
 * path) — the system engine handles both English and Bangla (bn-BD, falling
 * back to bn-IN where the BD voice isn't installed). Wellness UX, not clinical.
 */
class TtsSpeaker(context: Context) {
    private var tts: TextToSpeech? = null

    @Volatile private var ready = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
        }
    }

    /** Speaks [text] in [lang] ("en" | "bn"), replacing anything already speaking. */
    fun speak(text: String, lang: String) {
        val engine = tts ?: return
        if (!ready || text.isBlank()) return
        val primary = if (lang == "bn") Locale("bn", "BD") else Locale.US
        var result = engine.setLanguage(primary)
        if (lang == "bn" &&
            (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED)
        ) {
            result = engine.setLanguage(Locale("bn", "IN"))
        }
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) return
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hridpindo-chat")
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
