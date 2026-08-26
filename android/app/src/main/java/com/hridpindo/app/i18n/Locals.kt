package com.hridpindo.app.i18n

import androidx.compose.runtime.staticCompositionLocalOf

// Compose-side plumbing for the shared bilingual catalog (the Strings data
// class + EnStrings/BnStrings live in :shared so the iOS app renders the
// exact same wording; composition locals are Compose-only, so they stay here).
val LocalStrings = staticCompositionLocalOf { EnStrings }
val LocalLang = staticCompositionLocalOf { Lang.EN }
