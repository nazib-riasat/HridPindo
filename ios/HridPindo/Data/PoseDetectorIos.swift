import AVFoundation
import Foundation
import Shared
import Vision

/*
 Apple Vision half of the pose pipeline — the iOS sibling of
 android/.../data/{PoseAnalyzer,PoseCamera}.kt. Runs
 VNDetectHumanBodyPoseRequest on live camera frames and maps the Vision
 joints onto the 33-slot MediaPipe layout the SHARED PoseFrame math expects
 (unmapped slots get visibility 0, and the shared code is visibility-gated,
 so joint angles only ever use real detections).

 §4.6 guardrails hold here exactly as on Android: on-device inference only,
 keypoints never frames are retained, and the caller enforces consent.
 */
final class PoseDetectorIos: NSObject, ObservableObject, AVCaptureVideoDataOutputSampleBufferDelegate {
    let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "hp.pose.camera")
    private var front = true

    /// Shared-typed pose frame per camera frame (Vision worker queue).
    var onFrame: ((PoseFrame) -> Void)?

    // MediaPipe landmark indices the shared math uses (PoseModel.kt PoseLm).
    private static let map: [(VNHumanBodyPoseObservation.JointName, Int)] = [
        (.nose, 0),
        (.leftShoulder, 11), (.rightShoulder, 12),
        (.leftElbow, 13), (.rightElbow, 14),
        (.leftWrist, 15), (.rightWrist, 16),
        (.leftHip, 23), (.rightHip, 24),
        (.leftKnee, 25), (.rightKnee, 26),
        (.leftAnkle, 27), (.rightAnkle, 28),
    ]

    func start(front: Bool) throws {
        self.front = front
        guard let cam = AVCaptureDevice.default(
            .builtInWideAngleCamera, for: .video, position: front ? .front : .back
        ) else {
            throw NSError(domain: "hp.pose", code: 1, userInfo: [NSLocalizedDescriptionKey: "No camera"])
        }
        session.beginConfiguration()
        session.sessionPreset = .vga640x480
        session.inputs.forEach(session.removeInput)
        session.outputs.forEach(session.removeOutput)
        let input = try AVCaptureDeviceInput(device: cam)
        if session.canAddInput(input) { session.addInput(input) }
        let out = AVCaptureVideoDataOutput()
        out.alwaysDiscardsLateVideoFrames = true
        out.setSampleBufferDelegate(self, queue: queue)
        if session.canAddOutput(out) { session.addOutput(out) }
        session.commitConfiguration()
        queue.async { self.session.startRunning() }
    }

    func stop() { queue.async { self.session.stopRunning() } }

    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        guard let buf = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        let request = VNDetectHumanBodyPoseRequest()
        let handler = VNImageRequestHandler(
            cvPixelBuffer: buf,
            orientation: front ? .leftMirrored : .right
        )
        guard (try? handler.perform([request])) != nil,
              let obs = request.results?.first,
              let joints = try? obs.recognizedPoints(.all)
        else {
            onFrame?(PoseFrame(points: [], timestampMs: nowMs()))
            return
        }

        // 33 slots; Vision y is bottom-up → flip to the image-plane top-down
        // convention the shared angle math (and the Android analyzer) uses.
        var pts = [Keypoint](
            repeating: Keypoint(x: 0, y: 0, z: 0, visibility: 0),
            count: Int(PoseLm.shared.COUNT)
        )
        for (joint, idx) in Self.map {
            guard let p = joints[joint], p.confidence > 0 else { continue }
            pts[idx] = Keypoint(
                x: Float(p.location.x),
                y: Float(1.0 - p.location.y),
                z: 0,
                visibility: Float(p.confidence)
            )
        }
        onFrame?(PoseFrame(points: pts, timestampMs: nowMs()))
    }

    private func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
}
