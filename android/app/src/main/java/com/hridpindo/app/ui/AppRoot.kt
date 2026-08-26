package com.hridpindo.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.compose.rememberNavController
import com.hridpindo.app.data.Supa
import com.hridpindo.app.i18n.Lang
import com.hridpindo.app.i18n.LocalLang
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.ui.auth.AuthViewModel
import com.hridpindo.app.ui.auth.LoginScreen
import com.hridpindo.app.ui.auth.SignupScreen
import com.hridpindo.app.ui.patient.ChatScreen
import com.hridpindo.app.ui.patient.DashboardScreen
import com.hridpindo.app.ui.patient.DeviceScreen
import com.hridpindo.app.ui.patient.ExerciseScreen
import com.hridpindo.app.ui.patient.HrLiveScreen
import com.hridpindo.app.ui.patient.MeasureHrScreen
import com.hridpindo.app.ui.patient.MyRecordScreen
import com.hridpindo.app.ui.patient.MedicationScreen
import com.hridpindo.app.ui.patient.MovementTestScreen
import com.hridpindo.app.ui.patient.ProfileScreen
import com.hridpindo.app.ui.patient.RecordsScreen
import com.hridpindo.app.ui.patient.WellbeingScreen
import com.hridpindo.app.ui.patient.StudyCaptureScreen
import com.hridpindo.app.ui.patient.ValidationScreen
import com.hridpindo.app.ui.patient.VideoCallScreen
import com.hridpindo.app.ui.patient.VitalsScreen
import com.hridpindo.app.ui.patient.WalkTestScreen
import com.hridpindo.app.ui.theme.HpTheme
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus

/** Root: observes the Supabase session and shows the auth flow or the patient app. */
@Composable
fun AppRoot(
    /** Screen a notification asked to open, or null. */
    pendingRoute: String? = null,
    onRouteConsumed: () -> Unit = {},
    dark: Boolean,
    onToggleDark: () -> Unit,
    onToggleLang: () -> Unit,
) {
    val status by Supa.client.auth.sessionStatus.collectAsStateWithLifecycle()
    val toggles: @Composable () -> Unit = { TogglesRow(dark, onToggleDark, onToggleLang) }

    when (status) {
        is SessionStatus.Authenticated -> MainShell(toggles, pendingRoute, onRouteConsumed)
        is SessionStatus.Initializing -> SplashLoading()
        else -> AuthFlow(toggles)
    }
}

@Composable
private fun AuthFlow(toggles: @Composable () -> Unit) {
    val vm: AuthViewModel = viewModel()
    var screen by rememberSaveable { mutableStateOf("login") }
    when (screen) {
        "signup" -> SignupScreen(vm, onGoLogin = { screen = "login" }, header = toggles)
        else -> LoginScreen(vm, onGoSignup = { screen = "signup" }, header = toggles)
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

@Composable
private fun MainShell(
    toggles: @Composable () -> Unit,
    pendingRoute: String? = null,
    onRouteConsumed: () -> Unit = {},
) {
    val nav = rememberNavController()

    // A reminder tap lands here, not on the tab it was opened from. Navigating
    // inside the authenticated shell (rather than from the activity) means a
    // tap that arrives before the session is restored simply waits for it,
    // instead of being dropped on the sign-in screen.
    LaunchedEffect(pendingRoute) {
        val route = pendingRoute ?: return@LaunchedEffect
        runCatching { nav.navigate(route) }
        onRouteConsumed()
    }
    val t = LocalStrings.current
    val c = HpTheme.colors

    val tabs = remember(t) {
        listOf(
            Tab("dashboard", t.navDashboard, Icons.Outlined.Home),
            Tab("vitals", t.navVitals, Icons.Outlined.FavoriteBorder),
            Tab("exercise", t.navExercise, Icons.AutoMirrored.Outlined.DirectionsRun),
            Tab("medication", t.navMedication, Icons.Outlined.Medication),
            Tab("records", t.navRecords, Icons.Outlined.Description),
            Tab("chat", t.navChat, Icons.Outlined.ChatBubbleOutline),
        )
    }

    Scaffold(
        containerColor = c.bg,
        topBar = {
            // Brand bar matching the web header: beating heart + two-tone wordmark,
            // quick language/theme toggles, profile.
            Column(Modifier.background(c.surface).statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HeartBrand(logoSize = 26.dp)
                    Spacer(Modifier.weight(1f))
                    toggles()
                    // Profile is a PEER of the tabs, not a child of whichever tab
                    // happens to be open.
                    //
                    // ⚠️ Found on device: with a bare navigate("profile"), Profile was
                    // pushed onto the CURRENT tab's back stack. The bottom nav saves
                    // that stack (`saveState`) and later restores it (`restoreState`),
                    // so a tab visited while Profile was open would thereafter reopen
                    // *Profile* instead of itself — permanently, because the state
                    // survives process death. Two tabs were stuck this way.
                    //
                    // Popping to the start destination first keeps Profile out of any
                    // tab's saved stack, so every tab restores to itself.
                    IconButton(onClick = {
                        nav.navigate("profile") {
                            popUpTo(nav.graph.startDestinationId) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }) {
                        Icon(Icons.Outlined.Person, contentDescription = t.navProfile, tint = c.accentInk)
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
            }
        },
        bottomBar = {
            val backStack by nav.currentBackStackEntryAsState()
            val current = backStack?.destination?.route
            // Web-style bottom nav: flat surface + hairline top border, accent-tinted
            // active tab (no Material pill indicator).
            Column(Modifier.background(c.surface)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 6.dp)) {
                    tabs.forEach { tab ->
                        val active = current == tab.route
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.weight(1f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    nav.navigate(tab.route) {
                                        popUpTo(nav.graph.startDestinationId) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                                .padding(vertical = 4.dp),
                        ) {
                            Icon(
                                tab.icon, contentDescription = tab.label,
                                tint = if (active) c.accent else c.ink3,
                                modifier = Modifier.size(23.dp),
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                tab.label,
                                color = if (active) c.accent else c.ink3,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        },
    ) { pad ->
        NavHost(
            navController = nav,
            startDestination = "dashboard",
            modifier = Modifier.padding(pad),
        ) {
            composable("dashboard") {
                DashboardScreen(
                    onJoinCall = { id -> nav.navigate("call/$id") },
                    onWellbeing = { nav.navigate("wellbeing") },
                    onOpenTest = { route -> nav.navigate(route) },
                )
            }
            composable("vitals") {
                VitalsScreen(
                    onMeasure = { nav.navigate("measure_hr") },
                    onDevice = { nav.navigate("device") },
                )
            }
            composable("exercise") {
                ExerciseScreen(
                    onWalkTest = { nav.navigate("walk_test") },
                    onMovementTests = { nav.navigate("movement_test") },
                    onLiveSession = { nav.navigate("hr_live") },
                )
            }
            composable("medication") { MedicationScreen() }
            composable("records") { RecordsScreen() }
            composable("chat") { ChatScreen() }
            composable("profile") {
                ProfileScreen(
                    onOpenValidation = { nav.navigate("validation") },
                    onOpenStudyCapture = { nav.navigate("study_capture") },
                    onOpenMyRecord = { nav.navigate("my_record") },
                )
            }
            composable("my_record") { MyRecordScreen(onBack = { nav.popBackStack() }) }
            // Screening, tobacco and the education curriculum (CR gap analysis
            // Tier 1 items 2-3, Tier 2 item 7).
            composable("wellbeing") { WellbeingScreen(onBack = { nav.popBackStack() }) }
            composable("measure_hr") { MeasureHrScreen(onBack = { nav.popBackStack() }) }
            composable("walk_test") { WalkTestScreen(onBack = { nav.popBackStack() }) }
            composable("movement_test") { MovementTestScreen(onBack = { nav.popBackStack() }) }
            composable("validation") { ValidationScreen(onBack = { nav.popBackStack() }) }
            composable("device") { DeviceScreen(onBack = { nav.popBackStack() }) }
            composable("hr_live") {
                HrLiveScreen(onBack = { nav.popBackStack() }, onOpenDevice = { nav.navigate("device") })
            }
            composable("study_capture") {
                StudyCaptureScreen(onBack = { nav.popBackStack() }, onOpenDevice = { nav.navigate("device") })
            }
            composable("call/{cid}") { entry ->
                val cid = entry.arguments?.getString("cid")?.toIntOrNull()
                if (cid != null) VideoCallScreen(cid, onEnd = { nav.popBackStack() })
            }
        }
    }
}

@Composable
private fun TogglesRow(dark: Boolean, onToggleDark: () -> Unit, onToggleLang: () -> Unit) {
    val c = HpTheme.colors
    val lang = LocalLang.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onToggleLang) {
            Text(if (lang == Lang.EN) "বাং" else "EN", color = c.accent, fontWeight = FontWeight.Bold)
        }
        IconButton(onClick = onToggleDark) {
            Icon(
                if (dark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                contentDescription = "theme",
                tint = c.accent,
            )
        }
    }
}

@Composable
private fun SplashLoading() {
    val c = HpTheme.colors
    Box(Modifier.fillMaxSize().background(c.bg), contentAlignment = Alignment.Center) {
        HeartLogo(size = 64.dp)
    }
}
