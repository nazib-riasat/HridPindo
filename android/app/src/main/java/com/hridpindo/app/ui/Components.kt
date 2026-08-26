package com.hridpindo.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hridpindo.app.data.ble.HrConnState
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.theme.HpTheme

/** Primary calm-clinical button: flat accent fill, white label, optional spinner. */
@Composable
fun HpButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val c = HpTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = c.onAccent)
        } else {
            Text(text, fontWeight = FontWeight.Bold)
        }
    }
}

/** Outlined text field themed to the active palette. */
@Composable
fun HpTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isPassword: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val c = HpTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (isPassword) KeyboardType.Password else keyboardType),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.accent,
            unfocusedBorderColor = c.border,
            focusedLabelColor = c.accent,
            unfocusedLabelColor = c.ink3,
            cursorColor = c.accent,
            focusedTextColor = c.ink,
            unfocusedTextColor = c.ink,
        ),
    )
}

/** Surface card: rounded, bordered, padded — the calm-clinical container. */
@Composable
fun HpCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = HpTheme.colors
    Column(
        modifier = modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface)
            .border(1.dp, c.border, RoundedCornerShape(16.dp))
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        color = HpTheme.colors.ink3,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
fun EmptyCard(message: String) {
    HpCard { Text(message, color = HpTheme.colors.ink3) }
}

/**
 * Whether a chest strap is streaming, shown on a screen that is about to run a
 * test.
 *
 * ### Why a patient needs to be told
 * Heart-rate capture during a phone test was silently opportunistic: it
 * attached if a strap happened to be streaming and recorded nothing if not,
 * and the patient was never told which had happened. So the useful case —
 * distance *and* the heart's response to it — occurred only by luck, and a
 * patient who owned a strap and left it in a drawer had no way to know they
 * were handing their doctor half a result.
 *
 * ### Deliberately not a blocker
 * The absent state is a plain statement, not a warning or an error, and nothing
 * here prevents starting the test. A phone-only test is a valid test; this only
 * says what will and will not be in the record.
 */
@Composable
fun StrapStatusNote(state: HrConnState, t: Strings) {
    val (label, fg, bg) = when (state) {
        HrConnState.STREAMING ->
            Triple(t.testStrapOn, HpTheme.colors.good, HpTheme.colors.goodSoft)
        HrConnState.CONNECTING, HrConnState.RECONNECTING, HrConnState.SCANNING ->
            Triple(t.testStrapWaiting, HpTheme.colors.accentInk, HpTheme.colors.accentSoft)
        HrConnState.DISCONNECTED ->
            Triple(t.testStrapOff, HpTheme.colors.ink3, HpTheme.colors.sunk)
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = fg, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun InfoCenter(message: String) {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(message, color = HpTheme.colors.ink3)
    }
}

/**
 * Turn whatever a failure produced into something a patient can read.
 *
 * Found on device 2026-08-04: with no network the dashboard rendered the raw
 * exception, which meant a patient saw the project's Supabase hostname, their
 * own auth UUID and the full query string. Incomprehensible to them, and it
 * discloses infrastructure detail that has no business on a patient's screen.
 *
 * The raw text is not lost, it is simply not shown: callers log it, and logcat
 * keeps it for whoever is debugging.
 */
private fun humaneMessage(raw: String): String {
    val r = raw.lowercase()
    val networkish = listOf(
        "unable to resolve host", "failed to connect", "timeout", "timed out",
        "no address associated", "network is unreachable", "connection reset",
        "httprequestexception", "unknownhost",
    )
    if (networkish.any { it in r }) {
        return "Could not reach the server. Check your connection and try again."
    }
    // Anything carrying a URL, a bare UUID or a stack-trace class name is
    // internal detail rather than a message written for a person.
    val technical = raw.contains("http", ignoreCase = true) ||
        Regex("[0-9a-f]{8}-[0-9a-f]{4}-").containsMatchIn(raw) ||
        Regex("""\b[a-z]+\.[a-z]+\.[A-Za-z]+Exception""").containsMatchIn(raw)
    return if (technical) "Something went wrong. Please try again." else raw
}

@Composable
fun ErrorBox(message: String, retryLabel: String, onRetry: () -> Unit) {
    val c = HpTheme.colors
    HpCard {
        Text(humaneMessage(message), color = c.alert)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onRetry) { Text(retryLabel, color = c.accent) }
    }
}

/**
 * Placeholder bottom-nav icon (initial letter in a rounded square) so we don't pull in
 * the Material icons dependency yet. Replaced by the real line-icon set in a later pass.
 */
@Composable
fun InitialIcon(label: String, selected: Boolean) {
    val c = HpTheme.colors
    Box(
        modifier = Modifier.size(26.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) c.accent else c.accentSoft),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.take(1).uppercase(),
            color = if (selected) c.onAccent else c.accentInk,
            fontWeight = FontWeight.Bold,
        )
    }
}

/* ════════ Calm-clinical primitives ported from the web design system ════════
   (UI.jsx equivalents: IconChip, Badge, Avatar, outline Button, hoverable card rows) */

/** Rounded-square tinted icon container — the web `IconChip`. */
@Composable
fun IconChip(
    icon: ImageVector,
    bg: Color,
    fg: Color,
    size: Dp = 42.dp,
    corner: Dp = 13.dp,
) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(corner)).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(size * 0.52f))
    }
}

/** Soft pill badge — the web `Badge` (soft background + matching ink). */
@Composable
fun HpBadge(text: String, bg: Color, fg: Color) {
    Text(
        text,
        color = fg,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** Initials avatar in a rounded square — the web `Avatar`. */
@Composable
fun HpAvatar(name: String?, size: Dp = 44.dp) {
    val c = HpTheme.colors
    val initials = (name ?: "")
        .split(" ").filter { it.isNotBlank() }.take(2)
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }
        .joinToString("")
        .ifEmpty { "•" }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(c.accentSoft),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials, color = c.accentInk, fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleSmall)
    }
}

/** Outline-variant button matching the web `outline` treatment. */
@Composable
fun HpOutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = HpTheme.colors
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.5.dp, c.border),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.accentInk),
    ) {
        Text(text, fontWeight = FontWeight.Bold, color = c.accentInk)
    }
}

/** Tappable card row: tinted icon chip + title/subtitle + chevron — web action rows. */
@Composable
fun ActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
) {
    val c = HpTheme.colors
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface)
            .border(1.dp, c.border, RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconChip(icon, c.accentSoft, c.accentInk)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = c.ink, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = c.ink3, style = MaterialTheme.typography.bodySmall)
            }
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = c.ink3)
    }
}

/** Trim a trailing .0 from whole-number doubles (e.g. 98.0 -> "98", 36.6 -> "36.6"). */
fun fmtNum(d: Double): String =
    if (d % 1.0 == 0.0) d.toLong().toString() else (kotlin.math.round(d * 10) / 10).toString()

/** Postgres timestamptz (ISO-8601 with offset) → the device's LOCAL date-time, readably. */
fun isoToLocal(iso: String): String = try {
    java.time.OffsetDateTime.parse(iso)
        .atZoneSameInstant(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a"))
} catch (_: Exception) {
    iso.take(16).replace("T", " ")
}

/** Keeps the screen awake while [active] — e.g. during a measurement, so a pocketed phone keeps counting. */
@Composable
fun KeepScreenOn(active: Boolean) {
    val view = LocalView.current
    DisposableEffect(active) {
        view.keepScreenOn = active
        onDispose { view.keepScreenOn = false }
    }
}
