package com.hridpindo.app.data

import android.content.Context
import android.hardware.camera2.CaptureRequest
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Binds the CameraX rear camera (RGBA frames + torch ON) and streams the mean red-channel
 * intensity of a central ROI per frame to [onSample] — the input to [PpgProcessor].
 * Fingertip-over-lens transmission PPG (see mobile_only_CR.md Part 2). No preview is bound;
 * the finger covers the lens anyway.
 */
class PpgCamera(private val context: Context) {
    private var provider: ProcessCameraProvider? = null
    private val executor = Executors.newSingleThreadExecutor()

    /** Resolves once the camera is bound + torch enabled; keeps streaming until [stop]. */
    suspend fun start(
        owner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider?,
        onSample: (Long, Double, Double) -> Unit,
    ) =
        suspendCancellableCoroutine { cont ->
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    val p = future.get()
                    provider = p
                    val builder = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    // A fingertip on the lens can't be focused — stop autofocus hunting.
                    Camera2Interop.Extender(builder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                    val analysis = builder.build()
                    analysis.setAnalyzer(executor) { image ->
                        val (red, green) = redGreenMean(image)
                        onSample(image.imageInfo.timestamp, red, green)
                        image.close()
                    }
                    val preview = surfaceProvider?.let {
                        Preview.Builder().build().also { pv -> pv.setSurfaceProvider(it) }
                    }
                    p.unbindAll()
                    val camera = if (preview != null) {
                        p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    } else {
                        p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
                    }
                    if (camera.cameraInfo.hasFlashUnit()) camera.cameraControl.enableTorch(true)
                    // Pull exposure down so the bright red of finger+flash doesn't clip
                    // at 255 (clipping = the heartbeat modulation is lost = no readable pulse).
                    // EV amount lives in Tuning (IMPROVEMENTS E3).
                    val es = camera.cameraInfo.exposureState
                    if (es.isExposureCompensationSupported) {
                        val stepEv = es.exposureCompensationStep.toFloat()
                        if (stepEv > 0f) {
                            val idx = (Tuning.PPG_EXPOSURE_EV / stepEv).toInt()
                                .coerceIn(es.exposureCompensationRange.lower, es.exposureCompensationRange.upper)
                            camera.cameraControl.setExposureCompensationIndex(idx)
                        }
                    }
                    cont.resume(Unit)
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            }, ContextCompat.getMainExecutor(context))
        }

    fun stop() {
        provider?.unbindAll()
        provider = null
    }

    fun shutdown() {
        stop()
        if (!executor.isShutdown) executor.shutdown()
    }

    /** Mean R and G bytes (RGBA bytes 0,1) over a central, downsampled ROI. */
    private fun redGreenMean(image: ImageProxy): Pair<Double, Double> {
        val plane = image.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val w = image.width
        val h = image.height
        val x0 = w / 4; val x1 = w * 3 / 4
        val y0 = h / 4; val y1 = h * 3 / 4
        var rSum = 0L
        var gSum = 0L
        var count = 0L
        val step = 4
        var y = y0
        while (y < y1) {
            val rowStart = y * rowStride
            var x = x0
            while (x < x1) {
                val idx = rowStart + x * pixelStride
                if (idx + 1 < buf.limit()) {
                    rSum += (buf.get(idx).toInt() and 0xFF)
                    gSum += (buf.get(idx + 1).toInt() and 0xFF)
                    count++
                }
                x += step
            }
            y += step
        }
        return if (count > 0) Pair(rSum.toDouble() / count, gSum.toDouble() / count) else Pair(0.0, 0.0)
    }
}
