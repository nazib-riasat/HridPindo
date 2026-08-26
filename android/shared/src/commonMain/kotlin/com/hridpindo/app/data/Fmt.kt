package com.hridpindo.app.data

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Locale-independent fixed-decimal formatting — the multiplatform stand-in for
 * `String.format(Locale.US, "%.Nf", v)` (String.format is JVM-only). Used by
 * the study-capture CSV builders, where the column format is part of the
 * research-protocol contract.
 */
fun fmtFixed(v: Double, decimals: Int): String {
    if (v.isNaN() || v.isInfinite()) return v.toString()
    var factor = 1L
    repeat(decimals) { factor *= 10 }
    val scaled = (abs(v) * factor).roundToLong()
    val sign = if (v < 0 && scaled > 0) "-" else ""
    val intPart = scaled / factor
    val fracPart = scaled % factor
    return if (decimals == 0) "$sign$intPart"
    else "$sign$intPart.${fracPart.toString().padStart(decimals, '0')}"
}
