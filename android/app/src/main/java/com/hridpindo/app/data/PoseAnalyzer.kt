package com.hridpindo.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult

/**
 * On-device MediaPipe Pose Landmarker (LIVE_STREAM) wrapped as a CameraX [ImageAnalysis.Analyzer].
 * Turns each camera frame into a [PoseFrame] (33 BlazePose keypoints) delivered via [onResult].
 *
 * **§4.6 (privacy):** this is the ONLY place a camera frame is read, and nothing leaves it but
 * keypoints — the frame/bitmap is never retained, uploaded, or persisted, and the model
 * (`pose_landmarker_lite.task`, bundled in assets) runs fully offline. The caller (task 19) is
 * responsible for gating this behind the patient's pose-consent opt-in
 * ([SettingsStore.poseConsentFlow], default-off) and the consent UI.
 *
 * **Threading:** [onResult]/[onError] fire on a MediaPipe worker thread — hop to main for UI.
 */
class PoseAnalyzer(
    context: Context,
    private val mirror: Boolean,
    private val onResult: (PoseFrame) -> Unit,
    private val onError: (String) -> Unit = {},
) : ImageAnalysis.Analyzer {

    private var landmarker: PoseLandmarker? = null
    private var srcBitmap: Bitmap? = null
    // Double-buffered output so we never mutate a bitmap that MediaPipe's async
    // detect may still be reading from the previous frame, while still avoiding a
    // fresh allocation every frame (IMPROVEMENTS F7).
    private val rotated = arrayOfNulls<Bitmap>(2)
    private var rotIdx = 0
    private val drawMatrix = Matrix()
    private var lastTimestampMs = 0L

    init {
        // GPU delegate is faster but absent on some devices/emulators — fall back to CPU.
        landmarker = runCatching { create(context, Delegate.GPU) }
            .recoverCatching { create(context, Delegate.CPU) }
            .getOrElse { e -> onError(e.message ?: "pose landmarker init failed"); null }
    }

    private fun create(context: Context, delegate: Delegate): PoseLandmarker {
        val base = BaseOptions.builder()
            .setModelAssetPath(MODEL_ASSET)
            .setDelegate(delegate)
            .build()
        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.5f)
            .setMinPosePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { result, _ -> onResult(result.toPoseFrame()) }
            .setErrorListener { e -> onError(e.message ?: "pose inference error") }
            .build()
        return PoseLandmarker.createFromOptions(context, options)
    }

    /** CameraX hands us a frame (expects RGBA_8888); we copy pixels, run async inference, then close it. */
    override fun analyze(image: ImageProxy) {
        val lm = landmarker
        if (lm == null) { image.close(); return }
        try {
            val tsMs = image.imageInfo.timestamp / 1_000_000L
            if (tsMs <= lastTimestampMs) return            // LIVE_STREAM needs strictly increasing ts
            lastTimestampMs = tsMs
            val w = image.width
            val h = image.height
            // (Re)create the input copy if the analysis resolution changed — the old
            // guard returned forever once dimensions drifted (IMPROVEMENTS F7).
            var src = srcBitmap
            if (src == null || src.width != w || src.height != h) {
                src?.recycle()
                src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                srcBitmap = src
            }
            // Assumes a tightly packed RGBA buffer (rowStride == width*4) — the common case for
            // ImageAnalysis output; PoseCamera selects an analysis resolution that honours it.
            image.planes[0].buffer.rewind()
            src.copyPixelsFromBuffer(image.planes[0].buffer)

            // Rotate the frame UPRIGHT (and mirror the front camera) BEFORE inference so the
            // landmarks come back in the same orientation as the preview. Feeding the raw
            // sensor-landscape buffer is what makes the skeleton look rotated 90°.
            val rot = image.imageInfo.rotationDegrees
            val swap = rot == 90 || rot == 270
            val outW = if (swap) h else w
            val outH = if (swap) w else h
            // Pick the next ping-pong buffer; (re)allocate it only when its size is wrong.
            rotIdx = rotIdx xor 1
            var out = rotated[rotIdx]
            if (out == null || out.width != outW || out.height != outH) {
                out?.recycle()
                out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                rotated[rotIdx] = out
            }
            drawMatrix.reset()
            drawMatrix.postTranslate(-w / 2f, -h / 2f)
            if (mirror) drawMatrix.postScale(-1f, 1f)
            drawMatrix.postRotate(rot.toFloat())
            drawMatrix.postTranslate(outW / 2f, outH / 2f)
            Canvas(out).drawBitmap(src, drawMatrix, null)
            lm.detectAsync(BitmapImageBuilder(out).build(), tsMs)
        } catch (e: Exception) {
            onError(e.message ?: "pose detect failed")
        } finally {
            image.close()
        }
    }

    fun close() {
        runCatching { landmarker?.close() }
        landmarker = null
        srcBitmap?.recycle(); srcBitmap = null
        rotated[0]?.recycle(); rotated[1]?.recycle()
        rotated[0] = null; rotated[1] = null
    }

    companion object {
        const val MODEL_ASSET = "pose_landmarker_lite.task"
    }
}

/** Maps the MediaPipe result (first pose only) into a keypoints-only [PoseFrame]. */
private fun PoseLandmarkerResult.toPoseFrame(): PoseFrame {
    val poses = landmarks()
    val pts = if (poses.isEmpty()) emptyList() else poses[0].map { lm ->
        Keypoint(lm.x(), lm.y(), lm.z(), lm.visibility().orElse(0f))
    }
    return PoseFrame(pts, timestampMs())
}
