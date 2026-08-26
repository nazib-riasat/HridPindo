package com.hridpindo.app.data

import android.content.Context
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Binds the FRONT camera with a live preview + an [ImageAnalysis] feeding [analyzer] (a
 * [PoseAnalyzer]) — the phone is propped facing the patient for the pose movement tests.
 * RGBA_8888 at a modest ~480p (fast pose inference + tightly-packed rows for the bitmap copy).
 *
 * §4.6: this only wires the camera to the analyzer; the frames never leave [PoseAnalyzer],
 * which emits keypoints only.
 */
class PoseCamera(private val context: Context) {
    private var provider: ProcessCameraProvider? = null
    private val executor = Executors.newSingleThreadExecutor()

    /** Resolves once bound; keeps streaming to [analyzer] until [stop]. */
    suspend fun start(
        owner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        analyzer: ImageAnalysis.Analyzer,
        front: Boolean = true,
    ) = suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val resSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    ).build()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setResolutionSelector(resSelector)
                    .build()
                analysis.setAnalyzer(executor, analyzer)
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(surfaceProvider) }
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                p.unbindAll()
                p.bindToLifecycle(owner, selector, preview, analysis)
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
}
