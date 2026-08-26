import SwiftUI
import Shared

/// Live strap session — prescription target zone, color-coded live HR,
/// time-in-zone, then a 60-s recovery countdown → 1-min HRR → logs to
/// exercise_sessions (STEP-4 parity) + hr_sessions/hr_samples + a
/// test_results hrr_1min row. Numbers only, no clinical verdicts.
struct HrLiveView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c
    @StateObject private var ble = HrBleIos.shared
    @StateObject private var recorder = HrSessionIos()

    enum Phase { case pick, running, recovery, done }

    @State private var phase: Phase = .pick
    @State private var rxs: [RehabExercise] = []
    @State private var rx: RehabExercise?
    @State private var elapsed = 0
    @State private var recoverySecondsLeft = 60
    @State private var peakHr: Int?
    @State private var hrr: Int?
    @State private var summary: HrSessionStats.Summary?
    @State private var chestPain = false
    @State private var sob = false
    @State private var saved = false
    @State private var error: String?
    @State private var timer: Timer?

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(t.hrLiveTitle).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)

                if ble.state != .streaming && phase == .pick {
                    HpCard {
                        Text(t.strapNeeded).font(.footnote).foregroundColor(c.warn)
                        Spacer().frame(height: 8)
                        NavigationLink(t.openDeviceManager, destination: DeviceView())
                            .fontWeight(.bold).foregroundColor(c.accent)
                    }
                }

                switch phase {
                case .pick: pickContent(t)
                case .running: runningContent(t)
                case .recovery: recoveryContent(t)
                case .done: doneContent(t)
                }
            }
            .padding(16)
        }
        .background(c.bg)
        .task { rxs = (try? await PatientRepo.shared.prescribedExercises()) ?? [] }
        .onDisappear { timer?.invalidate() }
    }

    private var zone: (Int, Int)? {
        guard let lo = rx?.target_hr_low_bpm?.int32Value, let hi = rx?.target_hr_high_bpm?.int32Value else { return nil }
        return (Int(lo), Int(hi))
    }

    @ViewBuilder
    private func pickContent(_ t: Strings) -> some View {
        SectionTitle(text: t.pickExercise)
        ForEach(rxs, id: \.id) { r in
            Button {
                rx = r
            } label: {
                HpCard(pad: 12) {
                    HStack {
                        Text(r.exercises?.exercise_type ?? "—").fontWeight(.bold)
                            .foregroundColor(rx?.id == r.id ? c.accent : c.ink)
                        Spacer()
                        if let lo = r.target_hr_low_bpm, let hi = r.target_hr_high_bpm {
                            Text("\(lo)–\(hi) bpm").font(.caption).foregroundColor(c.ink3)
                        }
                    }
                }
            }
            .buttonStyle(.plain)
        }
        Button(t.freeSession) { rx = nil }.font(.footnote).foregroundColor(c.accent)
        HpCard {
            Text(zone.map { "\(t.targetZone): \($0.0)–\($0.1) bpm" } ?? t.noTargetZone)
                .font(.footnote).foregroundColor(c.ink2)
        }
        if ble.state == .streaming {
            HpButton(label: t.startSession) { startSession() }
        }
    }

    @ViewBuilder
    private func runningContent(_ t: Strings) -> some View {
        let hr = ble.latest.map { Int($0.hr) }
        let zoneColor: Color = {
            guard let hr, let z = zone else { return c.accent }
            if hr < z.0 { return c.warn }
            if hr > z.1 { return c.alert }
            return c.good
        }()
        HpCard {
            VStack(spacing: 4) {
                Text(hr.map { "\($0)" } ?? "—")
                    .font(.system(size: 64, weight: .bold)).foregroundColor(zoneColor)
                Text(t.bpmUnit).font(.caption).foregroundColor(c.ink3)
                if let hr, let z = zone {
                    Text(hr < z.0 ? t.zoneBelow : hr > z.1 ? t.zoneAbove : t.zoneIn)
                        .fontWeight(.bold).foregroundColor(zoneColor)
                }
                if ble.latest?.sensorContact == false {
                    Text(t.strapContactLost).font(.caption).foregroundColor(c.warn)
                }
                Spacer().frame(height: 8)
                Text("\(t.elapsed): \(timeString(elapsed))").font(.footnote).foregroundColor(c.ink2)
                if let s = recorder.summary, zone != nil {
                    Text("\(t.inZoneTime): \(timeString(Int(s.inZoneSec)))").font(.footnote).foregroundColor(c.ink2)
                }
            }
            .frame(maxWidth: .infinity)
        }
        HpButton(label: t.stopSession) { startRecovery() }
    }

    @ViewBuilder
    private func recoveryContent(_ t: Strings) -> some View {
        HpCard {
            VStack(spacing: 6) {
                Text(t.recoveryTitle).font(.headline).foregroundColor(c.ink)
                Text(t.recoveryDesc).font(.caption).foregroundColor(c.ink3)
                Text("\(recoverySecondsLeft)s").font(.system(size: 48, weight: .bold)).foregroundColor(c.accent)
                Text(ble.latest.map { "\($0.hr) \(t.bpmUnit)" } ?? "—").foregroundColor(c.ink2)
            }
            .frame(maxWidth: .infinity)
        }
        Button(t.recoverySkip) { finishRecovery(skipped: true) }.font(.footnote).foregroundColor(c.ink3)
    }

    @ViewBuilder
    private func doneContent(_ t: Strings) -> some View {
        HpCard {
            if let s = summary {
                statRow(t.avgHr, s.avg.map { "\(Int($0.doubleValue.rounded())) \(t.bpmUnit)" } ?? "—")
                statRow(t.maxHr, s.max.map { "\($0) \(t.bpmUnit)" } ?? "—")
                if zone != nil { statRow(t.inZoneTime, timeString(Int(s.inZoneSec))) }
                if let hrr { statRow(t.hrrLabel, "\(hrr) \(t.bpmUnit)") }
            }
        }
        if !saved {
            Toggle(t.symChestPain, isOn: $chestPain).tint(c.accent).foregroundColor(c.ink)
            Toggle(t.symSob, isOn: $sob).tint(c.accent).foregroundColor(c.ink)
            if let error { ErrorBanner(message: error) }
            HpButton(label: t.logRehabSession) { logSession() }
        } else {
            Text(t.strapSessionSaved).fontWeight(.bold).foregroundColor(c.good)
            HpOutlineButton(label: t.done) { reset() }
        }
    }

    private func statRow(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label).font(.caption).foregroundColor(c.ink3)
            Spacer()
            Text(value).fontWeight(.bold).foregroundColor(c.ink)
        }
        .padding(.vertical, 2)
    }

    // MARK: engine

    private func startSession() {
        elapsed = 0
        peakHr = nil
        hrr = nil
        saved = false
        recorder.start(context: "exercise", targetLow: zone?.0, targetHigh: zone?.1)
        ble.onSample = { tMs, m in recorder.add(tMs: tMs, m: m) }
        UIApplication.shared.isIdleTimerDisabled = true
        phase = .running
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in elapsed += 1 }
    }

    private func startRecovery() {
        peakHr = recorder.peakHr
        recoverySecondsLeft = 60
        phase = .recovery
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
            recoverySecondsLeft -= 1
            if recoverySecondsLeft <= 0 { finishRecovery(skipped: false) }
        }
    }

    private func finishRecovery(skipped: Bool) {
        timer?.invalidate()
        UIApplication.shared.isIdleTimerDisabled = false
        if !skipped, let peak = peakHr, let now = ble.latest.map({ Int($0.hr) }) {
            hrr = peak - now
        }
        ble.onSample = nil
        Task {
            guard let pid = try? await PatientRepo.shared.appUserId() else { return }
            summary = await recorder.stop(
                patientId: Int(pid.int32Value),
                deviceName: ble.deviceName,
                hrr1Min: hrr,
                notes: nil
            )
            phase = .done
        }
    }

    private func logSession() {
        guard let s = summary else { return }
        Task {
            do {
                guard let pid = try await PatientRepo.shared.appUserId() else { throw HpError.notSignedIn }
                try await SwiftBridge.shared.logSession(
                    patientId: pid.int32Value,
                    exerciseId: rx?.exercise_id,
                    rehabExerciseId: rx?.id,
                    durationMin: Int32(max(1, elapsed / 60)),
                    heartRateAvg: s.avg.map { KotlinInt(int: Int32($0.doubleValue.rounded())) },
                    heartRateMax: s.max,
                    chestPain: chestPain,
                    dizziness: false,
                    palpitations: false,
                    shortnessOfBreath: sob,
                    deviceSource: "ble_strap",
                    notes: nil
                )
                if let hrr {
                    try await PatientRepo.shared.logTestResult(
                        testType: "hrr_1min",
                        method: "ble_strap",
                        primaryValue: Double(hrr),
                        unit: "bpm",
                        secondary: nil,
                        goldValue: nil,
                        goldMethod: nil
                    )
                }
                saved = true
                error = nil
            } catch {
                self.error = error.localizedDescription
            }
        }
    }

    private func reset() {
        phase = .pick
        summary = nil
        hrr = nil
        chestPain = false
        sob = false
        saved = false
    }

    private func timeString(_ s: Int) -> String { String(format: "%d:%02d", s / 60, s % 60) }
}
