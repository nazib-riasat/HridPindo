package com.hridpindo.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.hridpindo.app.ui.theme.HpTheme

// The EXACT brand mark from the web app (src/components/Icons.jsx HeartLogo):
// a 24×24 stroked heart outline + an ECG pulse line drawn across it.
private const val HEART_PATH =
    "M12 20.5C12 20.5 3.5 15 3.5 8.8 3.5 6 5.6 4 8.1 4c1.7 0 3.1.9 3.9 2.3C12.8 4.9 14.2 4 15.9 4c2.5 0 4.6 2 4.6 4.8 0 6.2-8.5 11.7-8.5 11.7Z"
private const val PULSE_PATH = "M3.9 11.7h3.4l1.5-2.9 2 5.2 1.7-3.5 1.1 2h5"
private const val VIEWPORT = 24f
private const val STROKE = 2.1f

/**
 * Animated beating-heart brand mark — a 1:1 port of the web HeartLogo: the same
 * SVG paths, stroke weight, and the same double-thump motion (`hb` keyframes:
 * scale 1 → 1.14 → 1 → 1.08 → 1 over 1.6 s) with the ECG line breathing between
 * 45% and 100% opacity (`hbpulse`). Set [beat] = false for a static mark.
 */
@Composable
fun HeartLogo(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    tint: Color = HpTheme.colors.accent,
    beat: Boolean = true,
) {
    val heart = remember { PathParser().parsePathString(HEART_PATH).toPath() }
    val pulse = remember { PathParser().parsePathString(PULSE_PATH).toPath() }

    var scale = 1f
    var pulseAlpha = 1f
    if (beat) {
        val transition = rememberInfiniteTransition(label = "heartbeat")
        val s by transition.animateFloat(
            initialValue = 1f, targetValue = 1f,
            animationSpec = infiniteRepeatable(
                keyframes {
                    durationMillis = 1600
                    1f at 0
                    1.14f at 192      // 12%
                    1f at 384         // 24%
                    1.08f at 576      // 36%
                    1f at 800         // 50%
                    1f at 1600
                },
                RepeatMode.Restart,
            ),
            label = "hb",
        )
        val a by transition.animateFloat(
            initialValue = 1f, targetValue = 1f,
            animationSpec = infiniteRepeatable(
                keyframes {
                    durationMillis = 1600
                    0.45f at 0
                    1f at 288         // 18%
                    0.45f at 880      // 55%
                    0.45f at 1600
                },
                RepeatMode.Restart,
            ),
            label = "hbpulse",
        )
        scale = s
        pulseAlpha = a
    }

    Canvas(modifier.size(size).scale(scale)) {
        val sx = this.size.minDimension / VIEWPORT
        withTransform({ scale(sx, sx, pivot = androidx.compose.ui.geometry.Offset.Zero) }) {
            val stroke = Stroke(width = STROKE, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(heart, tint, style = stroke)
            drawPath(pulse, tint, alpha = pulseAlpha, style = stroke)
        }
    }
}

/**
 * The two-tone wordmark from the web sidebar: "Hrid" in ink + "Pindo" in accent.
 */
@Composable
fun BrandWordmark(fontSize: TextUnit = 20.sp, modifier: Modifier = Modifier) {
    val c = HpTheme.colors
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = c.ink)) { append("Hrid") }
            withStyle(SpanStyle(color = c.accent)) { append("Pindo") }
        },
        modifier = modifier,
        style = TextStyle(
            fontFamily = MaterialTheme.typography.titleLarge.fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = fontSize,
            letterSpacing = (-0.02).em,
        ),
    )
}

/** Logo + wordmark lockup (the brand row used in the top bar and auth screens). */
@Composable
fun HeartBrand(
    modifier: Modifier = Modifier,
    logoSize: Dp = 26.dp,
    fontSize: TextUnit = 20.sp,
    beat: Boolean = true,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        HeartLogo(size = logoSize, beat = beat)
        androidx.compose.foundation.layout.Spacer(Modifier.size(9.dp))
        BrandWordmark(fontSize = fontSize)
    }
}
