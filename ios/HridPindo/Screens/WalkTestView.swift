import SwiftUI
import Shared

/// 6MWT / 2MWT + step-length calibration — CMPedometer instead of Android's
/// hardware step counter, the same #1 rule: distance = steps × calibrated L,
/// never GPS or double-integration. Dual-writes through the shared repo
/// (functional_test_reports prose + structured test_results).
struct WalkTestView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    enum Mode { case idle, calibrating, testing }

    @StateObject private var motion = MotionIos()
    @State private var mode: Mode = .idle
    @State private var testSeconds = 360
    @State private var secondsLeft = 0
    @State private var steps = 0
    @State private var courseText = "30"
    @State private var goldText = ""
    @State private var message: String?
    @State private var timer: Timer?
    @State private var startDate = Date()

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(t.walkTests).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)

                if !MotionIos.stepsAvailable {
                    HpCard { Text(t.stepCounterUnavailable).foregroundColor(c.warn).font(.footnote) }
                }

                // Calibration: walk a measured course → L = course / steps.
                HpCard {
                    Text(t.calibrate).fontWeight(.bold).foregroundColor(c.ink)
                    Text(t.calibrateDesc).font(.caption).foregroundColor(c.ink3)
                    Spacer().frame(height: 8)
                    Text(settings.stepLengthM > 0
                         ? "\(t.stepLength): \(String(format: "%.2f", settings.stepLengthM)) m"
                         : t.notCalibrated)
                        .font(.footnote).foregroundColor(c.ink2)
                    Spacer().frame(height: 8)
                    if mode == .calibrating {
                        runningRow(t, label: "\(steps) \(t.stepsLabel)") { finishCalibration() }
                    } else if mode == .idle {
                        HpTextField(label: t.courseLengthM, text: $courseText, keyboard: .decimalPad)
                        Spacer().frame(height: 8)
                        HpOutlineButton(label: t.startCalibration) { start(.calibrating) }
                    }
                }

                // Timed tests.
                HpCard {
                    Text("\(t.sixMinWalk) / \(t.twoMinWalk)").fontWeight(.bold).foregroundColor(c.ink)
                    Text(t.walkGuide).font(.caption).foregroundColor(c.ink3)
                    Spacer().frame(height: 10)
                    if mode == .testing {
                        Text(timeString(secondsLeft)).font(.system(size: 44, weight: .bold)).foregroundColor(c.accent)
                        Text("\(steps) \(t.stepsLabel) · \(distanceText())").foregroundColor(c.ink2)
                        Spacer().frame(height: 10)
                        HpOutlineButton(label: t.stopBtn) { finishTest() }
                    } else if mode == .idle {
                        HStack(spacing: 10) {
                            HpOutlineButton(label: t.sixMinWalk) { testSeconds = 360; start(.testing) }
                            HpOutlineButton(label: t.twoMinWalk) { testSeconds = 120; start(.testing) }
                        }
                    }
                    if settings.studyMode && mode == .idle {
                        Spacer().frame(height: 10)
                        HpTextField(label: t.refDistanceLabel, text: $goldText, keyboard: .decimalPad)
                    }
                }

                if let message {
                    Text(message).font(.footnote).fontWeight(.bold).foregroundColor(c.good)
                }
                Text(t.walkWellness).font(.caption2).foregroundColor(c.ink3)
            }
            .padding(16)
        }
        .background(c.bg)
        .onDisappear { stopAll() }
    }

    private func runningRow(_ t: Strings, label: String, stop: @escaping () -> Void) -> some View {
        HStack {
            ProgressView().tint(c.accent)
            Text(label).foregroundColor(c.ink2)
            Spacer()
            Button(t.stopBtn) { stop() }.foregroundColor(c.accent).fontWeight(.bold)
        }
    }

    private func start(_ m: Mode) {
        message = nil
        steps = 0
        startDate = Date()
        mode = m
        UIApplication.shared.isIdleTimerDisabled = true
        motion.startSteps(from: startDate) { steps = $0 }
        if m == .testing {
            secondsLeft = testSeconds
            timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
                secondsLeft -= 1
                if secondsLeft <= 0 { finishTest() }
            }
        }
    }

    private func finishCalibration() {
        stopAll()
        guard steps > 0, let course = Double(courseText), course > 0 else { mode = .idle; return }
        settings.stepLengthM = course / Double(steps)
        message = settings.t.savedLabel
        mode = .idle
    }

    private func finishTest() {
        stopAll()
        let dur = testSeconds
        let n = steps
        let L = settings.stepLengthM
        let dist: Double? = L > 0 ? Double(n) * L : nil
        // The repo expects the display key ("6MWT"/"2MWT") and maps it to the
        // canonical test_results keys itself.
        let type = dur >= 300 ? "6MWT" : "2MWT"
        Task {
            do {
                try await PatientRepo.shared.logWalkTest(
                    testType: type,
                    steps: Int32(n),
                    durationSec: Int32(dur),
                    distanceM: dist.map { KotlinDouble(double: $0) },
                    stepLengthM: L > 0 ? KotlinDouble(double: L) : nil,
                    goldDistanceM: Double(goldText).map { KotlinDouble(double: $0) }
                )
                message = settings.t.savedLabel
            } catch {
                message = error.localizedDescription
            }
            goldText = ""
        }
        mode = .idle
    }

    private func stopAll() {
        timer?.invalidate()
        timer = nil
        motion.stopSteps()
        UIApplication.shared.isIdleTimerDisabled = false
    }

    private func distanceText() -> String {
        guard settings.stepLengthM > 0 else { return settings.t.needCalibration }
        return "≈\(Int(Double(steps) * settings.stepLengthM)) m"
    }

    private func timeString(_ s: Int) -> String { String(format: "%d:%02d", s / 60, s % 60) }
}
