import AVFoundation
import SwiftUI
import Shared

/// Movement tests (STS / TUG / gait) — the same state machine, guardrails,
/// and honesty rules as the Android screen: STS via camera-pose (Vision →
/// shared PoseFrame angles, consent-gated, decline falls back to motion),
/// phone-on-chest motion (shared StsDetector), or manual; TUG & gait are
/// stopwatch over a measured course; results are editable numbers with NO
/// clinical verdict. Solo camera STS gets the same get-ready countdown.
struct MovementTestView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    enum Kind { case sts, tug, gait }
    enum Method { case camera, motion, manual }
    enum Phase { case pick, method, consent, setup, running, result }

    @StateObject private var motion = MotionIos()
    @StateObject private var pose = PoseDetectorIos()
    @State private var phase: Phase = .pick
    @State private var kind: Kind = .sts
    @State private var method: Method = .manual
    @State private var countdown = 0
    @State private var elapsed: Double = 0
    @State private var reps = 0
    @State private var kneeAngle: Double?
    @State private var hasPose = false
    @State private var courseText = "4"
    @State private var editable = ""
    @State private var resultUnit = "s"
    @State private var resultDuration: Double = 0
    @State private var resultReps: Int?
    @State private var goldText = ""
    @State private var saved = false
    @State private var error: String?
    @State private var timer: Timer?
    @State private var startAt = Date()
    @State private var stsDetector = StsDetector(refractoryNs: Tuning.shared.STS_REFRACTORY_NS, floorAccel: Tuning.shared.STS_FLOOR_ACCEL)
    @State private var stsArmed = false
    @AppStorage("hp.poseConsent") private var poseConsent = false

    private let stsReps = Int(Tuning.shared.STS_REPS)

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(t.movementTests).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)
                Text(t.movementWellness).font(.caption).foregroundColor(c.ink3)

                switch phase {
                case .pick: pickContent(t)
                case .method: methodContent(t)
                case .consent: consentContent(t)
                case .setup: setupContent(t)
                case .running: runningContent(t)
                case .result: resultContent(t)
                }
            }
            .padding(16)
        }
        .background(c.bg)
        .onDisappear { stopAll() }
    }

    // MARK: phases

    private func pickContent(_ t: Strings) -> some View {
        VStack(spacing: 10) {
            pickCard(t.stsTitle, t.stsDesc) { kind = .sts; phase = .method }
            pickCard(t.tugTitle, t.tugDesc) { kind = .tug; method = .manual; phase = .setup }
            pickCard(t.gaitTitle, t.gaitDesc) { kind = .gait; method = .manual; phase = .setup }
        }
    }

    private func pickCard(_ title: String, _ desc: String, _ tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            HpCard {
                Text(title).font(.headline).foregroundColor(c.ink)
                Text(desc).font(.caption).foregroundColor(c.ink2)
            }
        }
        .buttonStyle(.plain)
    }

    private func methodContent(_ t: Strings) -> some View {
        VStack(spacing: 10) {
            Text(t.chooseMethod).font(.subheadline).fontWeight(.bold).foregroundColor(c.ink2)
            HpButton(label: t.methodCamera) {
                method = .camera
                phase = poseConsent ? .setup : .consent
            }
            HpButton(label: t.methodMotion) { method = .motion; phase = .setup }
            HpButton(label: t.methodManual) { method = .manual; phase = .setup }
        }
    }

    private func consentContent(_ t: Strings) -> some View {
        VStack(spacing: 12) {
            HpCard {
                Text(t.poseConsentTitle).font(.headline).foregroundColor(c.ink)
                Spacer().frame(height: 6)
                Text(t.poseConsentBody).font(.footnote).foregroundColor(c.ink2)
                Spacer().frame(height: 6)
                Text(t.poseConsentPdpo).font(.caption2).foregroundColor(c.ink3)
            }
            HpButton(label: t.poseConsentAgree) { poseConsent = true; phase = .setup }
            Button(t.poseConsentDecline) { method = .motion; phase = .setup }
                .font(.footnote).foregroundColor(c.ink2)
        }
    }

    @ViewBuilder
    private func setupContent(_ t: Strings) -> some View {
        switch (kind, method) {
        case (.sts, .camera):
            VStack(spacing: 10) {
                Text(t.frameGuide).font(.footnote).foregroundColor(c.ink2)
                CameraPreview(session: pose.session).frame(height: 300).clipShape(RoundedRectangle(cornerRadius: 16))
                Text(hasPose ? t.inFrameLabel : t.stepIntoView)
                    .font(.footnote).foregroundColor(hasPose ? c.good : c.warn)
                if countdown > 0 {
                    Text("\(countdown)").font(.system(size: 56, weight: .bold)).foregroundColor(c.accent)
                    Text(t.getReady).font(.footnote).foregroundColor(c.ink2)
                } else {
                    HpButton(label: t.start) { startCountdownThenRun() }
                }
            }
            .onAppear { startPoseCamera() }
        case (.sts, .motion):
            simpleSetup(t.holdChestGuide, t)
        case (.sts, .manual):
            simpleSetup(t.manualStsGuide, t)
        case (.tug, _):
            simpleSetup(t.tugGuide, t)
        case (.gait, _):
            VStack(spacing: 10) {
                HpTextField(label: t.distanceMeters, text: $courseText, keyboard: .decimalPad)
                Text(t.gaitGuide).font(.footnote).foregroundColor(c.ink2)
                HpButton(label: t.start) { beginRun() }
            }
        }
    }

    private func simpleSetup(_ guide: String, _ t: Strings) -> some View {
        VStack(spacing: 12) {
            Text(guide).font(.footnote).foregroundColor(c.ink2)
            HpButton(label: t.start) { beginRun() }
        }
    }

    @ViewBuilder
    private func runningContent(_ t: Strings) -> some View {
        VStack(spacing: 10) {
            if kind == .sts && method == .camera {
                CameraPreview(session: pose.session).frame(height: 300).clipShape(RoundedRectangle(cornerRadius: 16))
                if let kneeAngle {
                    Text("\(t.kneeAngleLabel): \(Int(kneeAngle))°").font(.caption).foregroundColor(c.ink2)
                }
            }
            if kind == .sts && method != .manual {
                Text("\(reps) / \(stsReps)").font(.system(size: 56, weight: .bold)).foregroundColor(c.accent)
                Text(t.standsLabel).font(.caption).foregroundColor(c.ink3)
                Text(String(format: "%.1f s", elapsed)).font(.headline).foregroundColor(c.ink2)
            } else {
                Text(String(format: "%.1f s", elapsed)).font(.system(size: 56, weight: .bold)).foregroundColor(c.accent)
            }
            HpButton(label: t.stopBtn) { finish() }
        }
    }

    private func resultContent(_ t: Strings) -> some View {
        VStack(spacing: 12) {
            HpCard {
                Text(t.confirmAdjust).font(.footnote).fontWeight(.bold).foregroundColor(c.warn)
                Spacer().frame(height: 8)
                HpTextField(
                    label: kind == .gait ? "\(t.gaitSpeedLabel) (m/s)" : "\(t.timeLabel) (s)",
                    text: $editable, keyboard: .decimalPad
                )
                if let r = resultReps {
                    Spacer().frame(height: 6)
                    Text("\(r) \(t.standsLabel.lowercased()) · \(String(format: "%.1f", resultDuration)) s")
                        .font(.caption).foregroundColor(c.ink3)
                }
            }
            if settings.studyMode && !saved {
                HpCard {
                    HpTextField(label: t.refSecondsLabel, text: $goldText, keyboard: .decimalPad)
                    Spacer().frame(height: 4)
                    Text(t.refOptionalHint).font(.caption2).foregroundColor(c.ink3)
                }
            }
            if let error { ErrorBanner(message: error) }
            if saved {
                Text(t.resultsSavedLabel).fontWeight(.bold).foregroundColor(c.good)
                HpOutlineButton(label: t.again) { phase = .setup; saved = false }
                Button(t.done) { phase = .pick }.foregroundColor(c.accent)
            } else {
                HpButton(label: t.save) { save() }
            }
        }
    }

    // MARK: engine

    private func startPoseCamera() {
        pose.onFrame = { frame in
            DispatchQueue.main.async { onPose(frame) }
        }
        try? pose.start(front: true)
    }

    private func startCountdownThenRun() {
        // Solo aid: time to step back and SIT before counting starts.
        countdown = Int(Tuning.shared.STS_COUNTDOWN_S)
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
            countdown -= 1
            if countdown <= 0 { timer?.invalidate(); beginRun() }
        }
    }

    private func beginRun() {
        error = nil
        reps = 0
        elapsed = 0
        stsArmed = false
        stsDetector = StsDetector(refractoryNs: Tuning.shared.STS_REFRACTORY_NS, floorAccel: Tuning.shared.STS_FLOOR_ACCEL)
        startAt = Date()
        phase = .running
        UIApplication.shared.isIdleTimerDisabled = true
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { _ in
            elapsed = Date().timeIntervalSince(startAt)
        }
        if kind == .sts && method == .motion {
            motion.startAccel { tNanos, ax, ay, az in
                stsDetector.onAccel(tNanos: tNanos, ax: ax, ay: ay, az: az)
                let r = Int(stsDetector.reps)
                if r != reps {
                    reps = r
                    if r >= stsReps { finish() }
                }
            }
        }
    }

    private func onPose(_ frame: PoseFrame) {
        guard method == .camera else { return }
        hasPose = frame.hasPose
        kneeAngle = frame.kneeAngle()?.doubleValue
        guard phase == .running, let knee = kneeAngle else { return }
        if knee <= Tuning.shared.STS_SIT_DEG { stsArmed = true }
        if knee >= Tuning.shared.STS_STAND_DEG && stsArmed {
            stsArmed = false
            reps += 1
            if reps >= stsReps { finish() }
        }
    }

    private func finish() {
        guard phase == .running else { return }
        stopAll()
        resultDuration = (Date().timeIntervalSince(startAt) * 10).rounded() / 10
        switch kind {
        case .sts:
            resultReps = method == .manual ? stsReps : reps
            resultUnit = "s"
            editable = trimNum(resultDuration)
        case .tug:
            resultReps = nil
            resultUnit = "s"
            editable = trimNum(resultDuration)
        case .gait:
            resultReps = nil
            resultUnit = "m/s"
            let dist = Double(courseText) ?? 0
            editable = resultDuration > 0 ? trimNum(((dist / resultDuration) * 100).rounded() / 100) : "0"
        }
        phase = .result
    }

    private func stopAll() {
        timer?.invalidate()
        timer = nil
        motion.stopAccel()
        pose.stop()
        UIApplication.shared.isIdleTimerDisabled = false
        countdown = 0
    }

    private func save() {
        guard let v = Double(editable), v > 0 else { error = settings.t.confirmAdjust; return }
        let (testType, methodKey): (String, String) = {
            switch kind {
            case .sts:
                let m = method == .camera ? ValidationDefaults.shared.METHOD_POSE
                    : method == .motion ? ValidationDefaults.shared.METHOD_MOTION
                    : ValidationDefaults.shared.METHOD_MANUAL
                return (ValidationDefaults.shared.TEST_STS5, m)
            case .tug: return (ValidationDefaults.shared.TEST_TUG, ValidationDefaults.shared.METHOD_MANUAL)
            case .gait: return (ValidationDefaults.shared.TEST_GAIT, ValidationDefaults.shared.METHOD_MANUAL)
            }
        }()
        let dist = kind == .gait ? Double(courseText) : nil
        let goldSec = Double(goldText)
        let gold: Double? = {
            guard settings.studyMode, let g = goldSec, g > 0 else { return nil }
            if kind == .gait, let d = dist, d > 0 { return ((d / g) * 100).rounded() / 100 }
            return g
        }()
        let note = "\(testType) (iPhone, wellness): \(editable) \(resultUnit)"
        Task {
            do {
                try await PatientRepo.shared.logMovementTest(
                    value: v, unit: resultUnit, note: note,
                    testType: testType, method: methodKey,
                    durationSec: resultDuration,
                    reps: resultReps.map { KotlinInt(int: Int32($0)) },
                    distanceM: dist.map { KotlinDouble(double: $0) },
                    goldValue: gold.map { KotlinDouble(double: $0) },
                    goldMethod: gold != nil ? ValidationDefaults.shared.GOLD_STOPWATCH : nil
                )
                saved = true
                error = nil
            } catch {
                self.error = error.localizedDescription
            }
        }
    }

    private func trimNum(_ x: Double) -> String {
        x.truncatingRemainder(dividingBy: 1) == 0 ? "\(Int(x))" : "\(x)"
    }
}

/// UIKit camera preview host (AVCaptureVideoPreviewLayer).
struct CameraPreview: UIViewRepresentable {
    let session: AVCaptureSession

    final class PreviewHost: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        var previewLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
    }

    func makeUIView(context: Context) -> PreviewHost {
        let v = PreviewHost()
        v.previewLayer.session = session
        v.previewLayer.videoGravity = .resizeAspectFill
        return v
    }

    func updateUIView(_ uiView: PreviewHost, context: Context) {}
}
