package com.hridpindo.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.hridpindo.app.R

/**
 * DM Sans — the LocoHeartSync brand font (same as the web app + the design mockup).
 * Bundled as a single variable TTF (res/font/dm_sans.ttf, wght axis); each weight is
 * instantiated via FontVariation so bold really is DM Sans Bold, not faux-bold.
 * Bangla glyphs are not in DM Sans — the system font fills in automatically, which
 * matches the web's `font-family: 'DM Sans', system-ui` fallback behaviour.
 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun dmSans(weight: FontWeight) = Font(
    R.font.dm_sans,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val DmSans = FontFamily(
    dmSans(FontWeight.Normal),
    dmSans(FontWeight.Medium),
    dmSans(FontWeight.SemiBold),
    dmSans(FontWeight.Bold),
    dmSans(FontWeight.ExtraBold),
)

/**
 * Type scale mirroring the web design system: heavy (700–800) tight-tracked headings,
 * relaxed readable body, small bold labels (SectionTitle uppercases labelMedium).
 */
val Typography = Typography(
    displayMedium = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.ExtraBold,
        fontSize = 44.sp, letterSpacing = (-0.02).em,
    ),
    displaySmall = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.ExtraBold,
        fontSize = 34.sp, letterSpacing = (-0.02).em,
    ),
    headlineMedium = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.ExtraBold,
        fontSize = 27.sp, letterSpacing = (-0.02).em,
    ),
    headlineSmall = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.ExtraBold,
        fontSize = 23.sp, letterSpacing = (-0.02).em,
    ),
    titleLarge = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.Bold,
        fontSize = 19.sp, letterSpacing = (-0.01).em,
    ),
    titleMedium = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.Bold,
        fontSize = 16.sp, letterSpacing = (-0.01).em,
    ),
    titleSmall = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.Bold,
        fontSize = 14.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.Normal,
        fontSize = 16.sp, lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.Normal,
        fontSize = 14.5.sp, lineHeight = 22.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp, lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.Bold,
        fontSize = 14.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.Bold,
        fontSize = 11.5.sp, letterSpacing = 0.04.em,
    ),
    labelSmall = TextStyle(
        fontFamily = DmSans, fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp, letterSpacing = 0.02.em,
    ),
)
