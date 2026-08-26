package com.hridpindo.app.ui.patient

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Bloodtype
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.DeviceThermostat
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.BroadcastAlert
import com.hridpindo.app.data.ConsultationRow
import com.hridpindo.app.data.Vital
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.EmptyCard
import com.hridpindo.app.ui.ErrorBox
import com.hridpindo.app.ui.HpBadge
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.IconChip
import com.hridpindo.app.ui.InfoCenter
import com.hridpindo.app.ui.SectionTitle
import com.hridpindo.app.ui.fmtNum
import com.hridpindo.app.ui.isoToLocal
import com.hridpindo.app.ui.theme.HpTheme

@Composable
fun DashboardScreen(
    onJoinCall: (Int) -> Unit = {},
    onWellbeing: () -> Unit = {},
    onOpenTest: (String) -> Unit = {},
    vm: DashboardViewModel = viewModel(),
) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors

    // Refresh doctor messages on every entry to the tab (the VM persists across
    // tab switches, so init-time load alone would go stale); Realtime keeps it
    // live while the dashboard is open.
    LaunchedEffect(Unit) { vm.loadBroadcasts() }

    Column(
        Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        when {
            s.loading -> InfoCenter(t.loading)
            s.error != null -> ErrorBox(s.error!!, t.retry, vm::load)
            else -> {
                GreetingHero(s.name, s.risk, t)
                Spacer(Modifier.height(20.dp))
                if (s.broadcasts.isNotEmpty()) {
                    DoctorMessages(s.broadcasts, vm::markRead, t)
                    Spacer(Modifier.height(20.dp))
                }
                SectionTitle(t.latestReadings)
                Spacer(Modifier.height(10.dp))
                val latest = s.latest
                if (latest == null) EmptyCard(t.noReadingsYet) else VitalsSummary(latest, t)
                Spacer(Modifier.height(20.dp))
                SectionTitle(t.nextConsultation)
                Spacer(Modifier.height(10.dp))
                ConsultationCard(s.nextConsultation, t, onJoinCall)
                Spacer(Modifier.height(20.dp))
                // Screening, tobacco and the education curriculum. On the
                // dashboard rather than buried in Profile because these are core
                // components of rehabilitation, not settings — and because a
                // mood questionnaire nobody can find is one nobody answers.
                com.hridpindo.app.ui.ActionCard(
                    Icons.Outlined.FavoriteBorder,
                    t.wellbeingTitle,
                    t.wellbeingCheckHint,
                    onClick = onWellbeing,
                )

                // ── tests the doctor asked for, still outstanding ─────────
                // A prescription the patient never sees is a prescription that
                // does not happen. Each row goes straight to the screen that
                // performs it rather than to a list the patient has to search.
                if (s.dueTests.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    com.hridpindo.app.ui.HpCard {
                        Text(
                            t.dueTestsTitle, style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold, color = c.ink,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(t.dueTestsHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(8.dp))
                        s.dueTests.forEach { a ->
                            val type = a.functional_tests?.test_type ?: "#${a.test_id}"
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { onOpenTest(routeForTest(type)) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        type, color = c.ink,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    a.functional_tests?.category?.let {
                                        Text(it, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                Text("›", color = c.ink3, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Doctor broadcasts inbox — the receive side of the doctor "Broadcast" button.
 *  Shown only when there are messages; unread ones get an accent border + a
 *  "Mark read" action. New messages arrive live via the VM's Realtime sub. */
@Composable
private fun DoctorMessages(items: List<BroadcastAlert>, onMarkRead: (Int) -> Unit, t: Strings) {
    val c = HpTheme.colors
    val unread = items.count { !it.acknowledged }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
        Icon(Icons.Outlined.Notifications, contentDescription = null, tint = c.accentInk)
        Spacer(Modifier.width(8.dp))
        Text(
            t.notificationsTitle,
            style = MaterialTheme.typography.titleMedium,
            color = c.ink,
            fontWeight = FontWeight.ExtraBold,
        )
        if (unread > 0) {
            Spacer(Modifier.width(10.dp))
            HpBadge(t.notificationsNew.replace("{n}", unread.toString()), c.accentSoft, c.accentInk)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (msg in items) {
            val read = msg.acknowledged
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.surface)
                    .border(if (read) 1.dp else 1.5.dp, if (read) c.border else c.accentInk, RoundedCornerShape(14.dp))
                    .padding(14.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HpBadge(t.notificationsFrom, c.accentSoft, c.accentInk)
                    msg.created_at?.let {
                        Text(isoToLocal(it), color = c.ink3, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(msg.message, color = c.ink, style = MaterialTheme.typography.bodyMedium)
                if (!read) {
                    TextButton(onClick = { onMarkRead(msg.id) }) {
                        Text(t.notificationsMarkRead, color = c.accentInk, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/** Gradient hero matching the web dashboard hero card (accent-soft → surface). */
@Composable
private fun GreetingHero(name: String?, risk: String?, t: Strings) {
    val c = HpTheme.colors
    val (riskLabel, riskBg, riskFg) = when (risk?.lowercase()) {
        "high" -> Triple(t.riskHigh, c.alertSoft, c.alert)
        "moderate" -> Triple(t.riskModerate, c.warnSoft, c.warn)
        "low" -> Triple(t.riskLow, c.goodSoft, c.good)
        else -> Triple(t.riskUnknown, c.sunk, c.ink3)
    }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(c.accentSoft, c.surface)))
            .border(1.dp, c.border, RoundedCornerShape(20.dp))
            .padding(20.dp),
    ) {
        Text(t.hello, color = c.ink2, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(2.dp))
        Text(
            name?.takeIf { it.isNotBlank() } ?: t.appName,
            style = MaterialTheme.typography.headlineSmall,
            color = c.ink,
        )
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t.riskProfile, color = c.ink3, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(10.dp))
            HpBadge(riskLabel, riskBg, riskFg)
        }
    }
}

private fun vitalIcon(key: String): ImageVector = when (key) {
    "hr" -> Icons.Outlined.MonitorHeart
    "bp" -> Icons.Outlined.WaterDrop
    "spo2" -> Icons.Outlined.Air
    "weight" -> Icons.Outlined.MonitorWeight
    "glucose" -> Icons.Outlined.Bloodtype
    else -> Icons.Outlined.DeviceThermostat
}

@Composable
private fun VitalsSummary(v: Vital, t: Strings) {
    data class Item(val key: String, val label: String, val value: String, val unit: String)
    val items = buildList {
        v.heart_rate?.let { add(Item("hr", t.heartRate, it.toString(), "bpm")) }
        if (v.systolic_bp != null && v.diastolic_bp != null) {
            add(Item("bp", t.bloodPressure, "${v.systolic_bp}/${v.diastolic_bp}", "mmHg"))
        }
        v.o2_saturation?.let { add(Item("spo2", t.spo2, fmtNum(it), "%")) }
        v.weight?.let { add(Item("weight", t.weightLabel, fmtNum(it), "kg")) }
        v.blood_glucose?.let { add(Item("glucose", t.glucose, fmtNum(it), "mg/dL")) }
        v.temperature?.let { add(Item("temp", t.temperature, fmtNum(it), "°C")) }
    }
    if (items.isEmpty()) {
        EmptyCard(t.noReadingsYet)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in items.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (item in row) {
                    StatCard(item.key, item.label, item.value, item.unit, Modifier.weight(1f))
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatCard(key: String, label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    val c = HpTheme.colors
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(c.surface)
            .border(1.dp, c.border, RoundedCornerShape(16.dp)).padding(14.dp),
    ) {
        IconChip(vitalIcon(key), c.accentSoft, c.accentInk, size = 38.dp, corner = 11.dp)
        Spacer(Modifier.height(10.dp))
        Text(label, color = c.ink2, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = c.ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
            Text(" $unit", color = c.ink3, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ConsultationCard(con: ConsultationRow?, t: Strings, onJoinCall: (Int) -> Unit) {
    val c = HpTheme.colors
    val at = con?.scheduled_at
    if (at == null) {
        EmptyCard(t.noUpcomingConsultation)
        return
    }
    HpCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(Icons.Outlined.CalendarMonth, c.accentSoft, c.accentInk)
            Spacer(Modifier.width(13.dp))
            Column {
                Text(isoToLocal(at), color = c.ink, style = MaterialTheme.typography.titleSmall)
                con.consultation_type?.let {
                    Spacer(Modifier.height(2.dp))
                    Text(it, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        val conId = con.id
        if (con.consultation_type == "video" && conId != null) {
            Spacer(Modifier.height(12.dp))
            HpButton(t.joinVideoCall, onClick = { onJoinCall(conId) })
        }
    }
}

/**
 * Which screen performs a given assigned test.
 *
 * Matched on the catalogue's free-text `test_type`, because that column is
 * clinician-entered and has no controlled vocabulary. Anything unrecognised
 * goes to the movement-test picker rather than nowhere: a wrong-but-close
 * destination the patient can correct beats a dead tap.
 */
fun routeForTest(testType: String): String {
    val t = testType.lowercase()
    return when {
        "6mwt" in t || "2mwt" in t || "walk" in t || "minute" in t -> "walk_test"
        "sit" in t || "sts" in t || "stand" in t || "tug" in t ||
            "timed" in t || "gait" in t -> "movement_test"
        "resting" in t || "heart rate" in t || "hr" in t -> "measure_hr"
        else -> "movement_test"
    }
}
