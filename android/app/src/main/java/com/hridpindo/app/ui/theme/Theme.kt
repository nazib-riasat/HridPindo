package com.hridpindo.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Full semantic palette mirroring the web CSS tokens (calm-clinical design system).
 * Material3's ColorScheme can't hold all of these (surfaceAlt, sunk, ink2/3, good/warn/alert
 * + soft variants), so we carry our own and ALSO map the key ones onto a ColorScheme so
 * stock Material components look right.
 */
@Immutable
data class HpColors(
    val bg: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val sunk: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val border: Color,
    val accent: Color,
    val accentSoft: Color,
    val accentInk: Color,
    val onAccent: Color,
    val good: Color, val goodSoft: Color,
    val warn: Color, val warnSoft: Color,
    val alert: Color, val alertSoft: Color,
    val isDark: Boolean,
)

val DaylightLight = HpColors(
    bg = DayBg, surface = DaySurface, surfaceAlt = DaySurfaceAlt, sunk = DaySunk,
    ink = DayInk, ink2 = DayInk2, ink3 = DayInk3, border = DayBorder,
    accent = DayAccent, accentSoft = DayAccentSoft, accentInk = DayAccentInk, onAccent = DayOnAccent,
    good = DayGood, goodSoft = DayGoodSoft, warn = DayWarn, warnSoft = DayWarnSoft,
    alert = DayAlert, alertSoft = DayAlertSoft, isDark = false,
)

val DaylightDark = HpColors(
    bg = DayDarkBg, surface = DayDarkSurface, surfaceAlt = DayDarkSurfaceAlt, sunk = DayDarkSunk,
    ink = DayDarkInk, ink2 = DayDarkInk2, ink3 = DayDarkInk3, border = DayDarkBorder,
    accent = DayDarkAccent, accentSoft = DayDarkAccentSoft, accentInk = DayDarkAccentInk, onAccent = DayDarkOnAccent,
    good = DayDarkGood, goodSoft = DayDarkGoodSoft, warn = DayDarkWarn, warnSoft = DayDarkWarnSoft,
    alert = DayDarkAlert, alertSoft = DayDarkAlertSoft, isDark = true,
)

val QuietLight = HpColors(
    bg = QuietBg, surface = QuietSurface, surfaceAlt = QuietSurfaceAlt, sunk = QuietSunk,
    ink = QuietInk, ink2 = QuietInk2, ink3 = QuietInk3, border = QuietBorder,
    accent = QuietAccent, accentSoft = QuietAccentSoft, accentInk = QuietAccentInk, onAccent = QuietOnAccent,
    good = QuietGood, goodSoft = QuietGoodSoft, warn = QuietWarn, warnSoft = QuietWarnSoft,
    alert = QuietAlert, alertSoft = QuietAlertSoft, isDark = false,
)

val QuietDark = HpColors(
    bg = QuietDarkBg, surface = QuietDarkSurface, surfaceAlt = QuietDarkSurfaceAlt, sunk = QuietDarkSunk,
    ink = QuietDarkInk, ink2 = QuietDarkInk2, ink3 = QuietDarkInk3, border = QuietDarkBorder,
    accent = QuietDarkAccent, accentSoft = QuietDarkAccentSoft, accentInk = QuietDarkAccentInk, onAccent = QuietDarkOnAccent,
    good = QuietDarkGood, goodSoft = QuietDarkGoodSoft, warn = QuietDarkWarn, warnSoft = QuietDarkWarnSoft,
    alert = QuietDarkAlert, alertSoft = QuietDarkAlertSoft, isDark = true,
)

val HearthLight = HpColors(
    bg = HearthBg, surface = HearthSurface, surfaceAlt = HearthSurfaceAlt, sunk = HearthSunk,
    ink = HearthInk, ink2 = HearthInk2, ink3 = HearthInk3, border = HearthBorder,
    accent = HearthAccent, accentSoft = HearthAccentSoft, accentInk = HearthAccentInk, onAccent = HearthOnAccent,
    good = HearthGood, goodSoft = HearthGoodSoft, warn = HearthWarn, warnSoft = HearthWarnSoft,
    alert = HearthAlert, alertSoft = HearthAlertSoft, isDark = false,
)

val HearthDark = HpColors(
    bg = HearthDarkBg, surface = HearthDarkSurface, surfaceAlt = HearthDarkSurfaceAlt, sunk = HearthDarkSunk,
    ink = HearthDarkInk, ink2 = HearthDarkInk2, ink3 = HearthDarkInk3, border = HearthDarkBorder,
    accent = HearthDarkAccent, accentSoft = HearthDarkAccentSoft, accentInk = HearthDarkAccentInk, onAccent = HearthDarkOnAccent,
    good = HearthDarkGood, goodSoft = HearthDarkGoodSoft, warn = HearthDarkWarn, warnSoft = HearthDarkWarnSoft,
    alert = HearthDarkAlert, alertSoft = HearthDarkAlertSoft, isDark = true,
)

/** The three skins, mirroring the web SkinSwitcher. */
object HpSkins {
    const val DAYLIGHT = "daylight"
    const val QUIET = "quiet"
    const val HEARTH = "hearth"
    val all = listOf(DAYLIGHT, QUIET, HEARTH)

    /** The light-mode accent of each skin — the web picker's colored dot. */
    fun dot(skin: String) = when (skin) {
        DAYLIGHT -> DayAccent
        HEARTH -> HearthAccent
        else -> QuietAccent
    }

    fun colors(skin: String, dark: Boolean): HpColors = when (skin) {
        DAYLIGHT -> if (dark) DaylightDark else DaylightLight
        HEARTH -> if (dark) HearthDark else HearthLight
        else -> if (dark) QuietDark else QuietLight
    }
}

val LocalHpColors = staticCompositionLocalOf { QuietLight }

/** Ergonomic accessor: `HpTheme.colors.accent`, etc. */
object HpTheme {
    val colors: HpColors
        @Composable get() = LocalHpColors.current
}

private fun materialScheme(c: HpColors) = if (c.isDark) {
    darkColorScheme(
        primary = c.accent, onPrimary = c.onAccent,
        primaryContainer = c.accentSoft, onPrimaryContainer = c.accentInk,
        secondary = c.accentInk, onSecondary = c.onAccent,
        background = c.bg, onBackground = c.ink,
        surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.surfaceAlt, onSurfaceVariant = c.ink2,
        outline = c.border, outlineVariant = c.border,
        error = c.alert, onError = c.onAccent, errorContainer = c.alertSoft, onErrorContainer = c.alert,
    )
} else {
    lightColorScheme(
        primary = c.accent, onPrimary = c.onAccent,
        primaryContainer = c.accentSoft, onPrimaryContainer = c.accentInk,
        secondary = c.accentInk, onSecondary = c.onAccent,
        background = c.bg, onBackground = c.ink,
        surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.surfaceAlt, onSurfaceVariant = c.ink2,
        outline = c.border, outlineVariant = c.border,
        error = c.alert, onError = c.onAccent, errorContainer = c.alertSoft, onErrorContainer = c.alert,
    )
}

@Composable
fun HridPindoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    skin: String = HpSkins.QUIET,
    content: @Composable () -> Unit,
) {
    val colors = HpSkins.colors(skin, darkTheme)
    CompositionLocalProvider(LocalHpColors provides colors) {
        MaterialTheme(
            colorScheme = materialScheme(colors),
            typography = Typography,
            content = content,
        )
    }
}
