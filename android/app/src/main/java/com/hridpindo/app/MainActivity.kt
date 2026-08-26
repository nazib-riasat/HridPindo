package com.hridpindo.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hridpindo.app.data.SettingsStore
import com.hridpindo.app.data.Supa
import com.hridpindo.app.data.ble.HrSyncWorker
import com.hridpindo.app.data.MedReminders
import com.hridpindo.app.data.ble.PushService
import com.hridpindo.app.data.ble.RawUploadWorker
import com.hridpindo.app.data.ble.SignalRequestWatcher
import com.hridpindo.app.i18n.Lang
import com.hridpindo.app.i18n.LocalLang
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.stringsFor
import com.hridpindo.app.ui.AppRoot
import com.hridpindo.app.ui.HcPrivacyScreen
import com.hridpindo.app.ui.theme.HridPindoTheme
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import com.hridpindo.app.data.TestReminders
import io.github.jan.supabase.auth.handleDeeplinks
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Screen a reminder tap asked for, consumed once by AppRoot. Compose state
     *  rather than a plain field so a tap that arrives while the activity is
     *  already running (onNewIntent) still moves the navigator. */
    private var pendingRoute by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Complete an OAuth redirect if this launch came from one.
        Supa.client.handleDeeplinks(intent)
        // A reminder tap carries the screen that performs the test.
        pendingRoute = intent?.getStringExtra(TestReminders.EXTRA_ROUTE) ?: pendingRoute

        // Offline-first strap buffer (Block 2): drain anything pending + a periodic net.
        HrSyncWorker.enqueueNow(applicationContext)
        HrSyncWorker.schedulePeriodic(applicationContext)
        // Raw waveform + doctor pull-on-demand ride a SEPARATE schedule so a stuck
        // 25 MB upload can never delay the ~90 KB clinical summary (BLOCK3 §3.5).
        RawUploadWorker.schedulePeriodic(applicationContext)

        val settings = SettingsStore(applicationContext)

        // Health Connect opened us to show the privacy rationale (manifest
        // intent-filters). Render it standalone — no auth/nav shell behind it.
        val showHcPrivacy = intent?.action == "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE" ||
            intent?.action == Intent.ACTION_VIEW_PERMISSION_USAGE

        setContent {
            val scope = rememberCoroutineScope()
            val systemDark = isSystemInDarkTheme()
            val darkPref by settings.darkFlow.collectAsStateWithLifecycle(initialValue = null)
            val skinPref by settings.skinFlow.collectAsStateWithLifecycle(initialValue = "quiet")
            val langPref by settings.langFlow.collectAsStateWithLifecycle(initialValue = "en")
            val dark = darkPref ?: systemDark
            val lang = Lang.from(langPref)

            HridPindoTheme(darkTheme = dark, skin = skinPref) {
                CompositionLocalProvider(
                    LocalLang provides lang,
                    LocalStrings provides stringsFor(lang),
                ) {
                    if (showHcPrivacy) {
                        HcPrivacyScreen(onClose = { finish() })
                    } else {
                        AppRoot(
                            pendingRoute = pendingRoute,
                            onRouteConsumed = { pendingRoute = null },
                            dark = dark,
                            onToggleDark = { scope.launch { settings.setDark(!dark) } },
                            onToggleLang = { scope.launch { settings.setLang(if (lang == Lang.EN) "bn" else "en") } },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Supa.client.handleDeeplinks(intent)
        intent.getStringExtra(TestReminders.EXTRA_ROUTE)?.let { pendingRoute = it }
    }

    /**
     * Sync whenever the patient opens the app (2026-07-26). A patient should never
     * have to think about syncing, and a doctor's pull-on-demand request should be
     * answered the next time the phone is in their hand rather than on a background
     * schedule. Both workers use KEEP, so returning to the app repeatedly cannot
     * cancel an upload that is already running.
     */
    override fun onResume() {
        super.onResume()
        HrSyncWorker.enqueueOnAppOpen(applicationContext)
        RawUploadWorker.enqueueOnAppOpen(applicationContext)
        // While the app is open, answer a doctor's request the second it is made
        // rather than on the next poll.
        SignalRequestWatcher.start(applicationContext)
        // Keep the push token current. Cheap, idempotent, and a stale token is a
        // phone that silently stops being reachable.
        PushService.registerCurrentToken(applicationContext)
        // Re-arm medication reminders. Idempotent (stable request code per
        // medicine+time), so this refreshes the schedule after a doctor changes
        // a prescription without ever stacking duplicate alarms.
        MedReminders.rescheduleAll(applicationContext)
        // Same idempotent re-arm for assigned-test reminders: a doctor may have
        // set or moved a due date since the app was last open.
        TestReminders.rescheduleAll(applicationContext)
    }

}
