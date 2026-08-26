import AVFoundation
import SwiftUI
import Shared

/// Camera-PPG resting heart rate — AVFoundation capture feeding the SHARED
/// PpgProcessor (batch DSP) + LiveBeatDetector (live BPM), with the Android
/// screen's permissive contract: a completed capture is never discarded, the
/// result is an EDITABLE bpm the patient confirms, and study mode adds the
/// manual-pulse gold field. Wellness-grade, not diagnostic.
struct MeasureHrView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    enum Phase { case idle, running, result }

    @StateObject private var camera = PpgCameraIos()
    @State private var phase: Phase = .idle
    @State private var secondsLeft = 30
    @State private var liveBpm: Int?
    @State private var editableBpm = ""
    @State private var lowConfidence = false
    @State private var goldText = ""
    @State private var saved = false
    @State private var error: String?
    @State private var cameraAllowed = AVCaptureDevice.authorizationStatus(for: .video) == .authorized

    @State private var samples: [PpgSample] = []
    @State private var detector = LiveBeatDetector()
    @State private var timer: Timer?

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(t.measureHr).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)
                Text(t.ppgGuide).font(.footnote).foregroundColor(c.ink2)

                switch phase {
                case .idle:
                    if cameraAllowed {
                        HpButton(label: t.start) { startCapture() }
                    } else {
                        HpCard {
                            Text(t.cameraNeeded).font(.footnote).foregroundColor(c.ink2)
                            Spacer().frame(height: 10)
                            HpButton(label: t.grantPermission) {
                                AVCaptureDevice.requestAccess(for: .video) { ok in
                                    DispatchQueue.main.async { cameraAllowed = ok }
                                }
                            }
                        }
                    }
                case .running:
                    HpCard {
                        HStack {
                            ProgressView().tint(c.accent)
                            Text("\(t.measuring) \(secondsLeft)s").foregroundColor(c.ink2)
                            Spacer()
                            Button(t.cancel) { stopCapture(discard: true) }.foregroundColor(c.accent)
                        }
                        Spacer().frame(height: 12)
                        HStack(spacing: 10) {
                            Circle().fill(liveBpm != nil ? c.good : c.warn).frame(width: 12, height: 12)
                            Text(liveBpm.map { "\(t.livePulse): \($0) \(t.bpmUnit)" } ?? t.signalWeak)
                                .font(.footnote).foregroundColor(c.ink2)
                        }
                    }
                case .result:
                    HpCard {
                        if lowConfidence {
                            Text(t.lowConfidence).font(.footnote).fontWeight(.bold).foregroundColor(c.warn)
                            Spacer().frame(height: 8)
                        }
                        HpTextField(label: "\(t.heartRate) (\(t.bpmUnit))", text: $editableBpm, keyboard: .numberPad)
                        if settings.studyMode && !saved {
                            Spacer().frame(height: 10)
                            HpTextField(label: t.refPulseLabel, text: $goldText, keyboard: .numberPad)
                        }
                        if let error { Spacer().frame(height: 8); ErrorBanner(message: error) }
                        Spacer().frame(height: 12)
                        if saved {
                            Text(t.savedLabel).fontWeight(.bold).foregroundColor(c.good)
                            Spacer().frame(height: 8)
                            HpOutlineButton(label: t.measureAgain) { phase = .idle; saved = false }
                        } else {
                            HpButton(label: t.saveToVitals) { save() }
                        }
                    }
                }
                Text(t.wellnessHr).font(.caption2).foregroundColor(c.ink3)
            }
            .padding(16)
        }
        .background(c.bg)
        .onDisappear { stopCapture(discard: true) }
    }

    private func startCapture() {
        samples = []
        detector = LiveBeatDetector()
        liveBpm = nil
        error = nil
        saved = false
        secondsLeft = 30
        camera.onSample = { tNanos, red in
            DispatchQueue.main.async {
                samples.append(PpgSample(tNanos: tNanos, red: red))
                _ = detector.feed(tMs: tNanos / 1_000_000, red: red)
                liveBpm = detector.bpm?.intValue
            }
        }
        do {
            try camera.start()
        } catch {
            self.error = error.localizedDescription
            return
        }
        UIApplication.shared.isIdleTimerDisabled = true
        phase = .running
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
            secondsLeft -= 1
            if secondsLeft <= 0 { finishCapture() }
        }
    }

    private func finishCapture() {
        stopCamera()
        // Permissive result: clean batch DSP result if quality allows, else the
        // live detector's BPM, else empty — but the capture is never discarded.
        let batch = PpgProcessor.shared.analyze(samples: samples)
        if let batch, batch.quality >= 0.30 {
            editableBpm = "\(batch.hrBpm)"
            lowConfidence = false
        } else if let live = detector.bpm?.intValue {
            editableBpm = "\(live)"
            lowConfidence = true
        } else {
            editableBpm = ""
            lowConfidence = true
        }
        phase = .result
    }

    private func stopCapture(discard: Bool) {
        stopCamera()
        if discard { phase = .idle }
    }

    private func stopCamera() {
        timer?.invalidate()
        timer = nil
        camera.stop()
        UIApplication.shared.isIdleTimerDisabled = false
    }

    private func save() {
        guard let bpm = Int(editableBpm), (25...250).contains(bpm) else {
            error = settings.t.enterAtLeastOne
            return
        }
        error = nil
        Task {
            do {
                guard let pid = try await PatientRepo.shared.appUserId() else { throw HpError.notSignedIn }
                try await SwiftBridge.shared.logVital(
                    patientId: pid.int32Value,
                    heartRate: KotlinInt(int: Int32(bpm)),
                    systolicBp: nil, diastolicBp: nil, o2Saturation: nil,
                    respiratoryRate: nil, temperature: nil, bloodGlucose: nil,
                    weight: nil, hrv: nil,
                    deviceSource: "camera_ppg"
                )
                try await PatientRepo.shared.logTestResult(
                    testType: ValidationDefaults.shared.TEST_RESTING_HR,
                    method: ValidationDefaults.shared.METHOD_CAMERA_PPG,
                    primaryValue: Double(bpm),
                    unit: "bpm",
                    secondary: nil,
                    goldValue: Int(goldText).map { KotlinDouble(double: Double($0)) },
                    goldMethod: goldText.isEmpty ? nil : ValidationDefaults.shared.GOLD_MANUAL_PULSE
                )
                saved = true
            } catch {
                self.error = error.localizedDescription
            }
        }
    }
}
