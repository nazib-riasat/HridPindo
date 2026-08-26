package com.hridpindo.app.data

/** One camera-PPG frame sample: monotonic timestamp (ns) + mean red-channel intensity. */
data class PpgSample(val tNanos: Long, val red: Double)

/**
 * Result of analysing a camera-PPG capture window. Resting only, **wellness-grade**
 * (not diagnostic). `quality` is a 0..1 signal-quality index; `fftHrBpm` is the
 * periodogram cross-check on the peak-detected `hrBpm`.
 */
data class PpgResult(
    val hrBpm: Int,
    val fps: Double,
    val ibiMs: List<Double>,
    val rmssdMs: Double?,
    val fftHrBpm: Int,
    val quality: Double,
)
