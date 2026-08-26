import AVFoundation
import Foundation
import Shared
import UIKit

/*
 AVFoundation half of the fingertip camera-PPG capture — the iOS sibling of
 android/.../data/PpgCamera.kt: back camera, torch ON, 30 fps, exposure bias
 pulled to Tuning.PPG_EXPOSURE_EV (−2 EV — clipping at 255 kills the pulse,
 the tuning lesson from the Android device iterations), central-ROI mean of
 the RED channel per frame. Feeds (tNanos, red) to the SHARED PpgProcessor /
 LiveBeatDetector, so the DSP is byte-identical across platforms.
 */
final class PpgCameraIos: NSObject, ObservableObject, AVCaptureVideoDataOutputSampleBufferDelegate {
    let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "hp.ppg.camera")
    private var device: AVCaptureDevice?

    /// Called on the capture queue with (monotonic ns, mean red 0..255).
    var onSample: ((Int64, Double) -> Void)?

    func start() throws {
        guard let cam = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back) else {
            throw NSError(domain: "hp.ppg", code: 1, userInfo: [NSLocalizedDescriptionKey: "No back camera"])
        }
        device = cam
        session.beginConfiguration()
        session.sessionPreset = .vga640x480
        session.inputs.forEach(session.removeInput)
        session.outputs.forEach(session.removeOutput)
        let input = try AVCaptureDeviceInput(device: cam)
        if session.canAddInput(input) { session.addInput(input) }

        let out = AVCaptureVideoDataOutput()
        out.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA]
        out.alwaysDiscardsLateVideoFrames = true
        out.setSampleBufferDelegate(self, queue: queue)
        if session.canAddOutput(out) { session.addOutput(out) }
        session.commitConfiguration()

        try cam.lockForConfiguration()
        cam.activeVideoMinFrameDuration = CMTime(value: 1, timescale: 30)
        cam.activeVideoMaxFrameDuration = CMTime(value: 1, timescale: 30)
        if cam.isTorchAvailable { try? cam.setTorchModeOn(level: 1.0) }
        // Same EV pull as Android (Tuning.PPG_EXPOSURE_EV) to stop red clipping.
        let ev = max(cam.minExposureTargetBias, Tuning.shared.PPG_EXPOSURE_EV)
        cam.setExposureTargetBias(ev)
        if cam.isFocusModeSupported(.locked) { cam.focusMode = .locked }
        cam.unlockForConfiguration()

        queue.async { self.session.startRunning() }
    }

    func stop() {
        queue.async {
            self.session.stopRunning()
            if let cam = self.device, cam.hasTorch {
                try? cam.lockForConfiguration()
                cam.torchMode = .off
                cam.unlockForConfiguration()
            }
        }
    }

    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        guard let buf = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        CVPixelBufferLockBaseAddress(buf, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(buf, .readOnly) }
        guard let base = CVPixelBufferGetBaseAddress(buf) else { return }

        let w = CVPixelBufferGetWidth(buf)
        let h = CVPixelBufferGetHeight(buf)
        let stride = CVPixelBufferGetBytesPerRow(buf)
        let ptr = base.assumingMemoryBound(to: UInt8.self)

        // Central ROI (half width/height), red = BGRA offset 2, sampled every
        // 2nd pixel — same spirit as the Android analyzer.
        var sum = 0.0
        var n = 0
        let x0 = w / 4, x1 = 3 * w / 4
        let y0 = h / 4, y1 = 3 * h / 4
        var y = y0
        while y < y1 {
            var x = x0
            let row = y * stride
            while x < x1 {
                sum += Double(ptr[row + x * 4 + 2])
                n += 1
                x += 2
            }
            y += 2
        }
        guard n > 0 else { return }
        let tNanos = Int64(CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sampleBuffer)) * 1_000_000_000)
        onSample?(tNanos, sum / Double(n))
    }
}
