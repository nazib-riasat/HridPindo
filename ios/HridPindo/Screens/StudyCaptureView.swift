import SwiftUI
import Shared

/// Research study capture (RESEARCH_PROTOCOL.md §6) — covariate intake, the
/// rest → walk → recovery phase machine, and ONE phone-clock timeline of
/// camera-PPG + IMU/steps + strap HR/RR into the SHARED StudyGrid; export =
/// the §8 `_grid.csv` + raw `_ppg.csv` (shared StudyCsv builds both, so the
/// column contract is identical to Android's exports). De-identified: rows
/// carry only the subject code.
struct StudyCaptureView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c
    @StateObject private var ble = HrBleIos.shared
    @StateObject private var camera = PpgCameraIos()
    @StateObject private var motion = MotionIos()

    enum Stage { case intake, running, done }

    @State private var stage: Stage = .intake
    @State private var subjectCode = ""
    @State private var cohort = "healthy"
    @State private var age = ""
    @State private var sex = "m"
    @State private var fitzpatrick = ""
    @State private var betaBlocker = false
    @State private var restingHr = ""
    @State private var restMin = "3"
    @State private var walkMin = "6"
    @State private var recoveryMin = "3"

    @State private var grid = StudyGrid()
    @State private var detector = LiveBeatDetector()
    @State private var ppgRaw: [PpgRawRow] = []
    @State private var phaseSecondsLeft = 0
    @State private var error: String?
    @State private var files: [URL] = []
    @State private var shareItems: [URL]?
    @State private var timer: Timer?
    @State private var startedSteps = Date()

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(t.studyCaptureTitle).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)
                Text(t.studyCaptureIntro).font(.caption).foregroundColor(c.ink3)

                switch stage {
                case .intake: intakeContent(t)
                case .running: runningContent(t)
                case .done: doneContent(t)
                }
            }
            .padding(16)
        }
        .background(c.bg)
        .onDisappear { stopAll() }
        .sheet(item: Binding(
            get: { shareItems.map { ShareBox(urls: $0) } },
            set: { _ in shareItems = nil }
        )) { box in
            ShareSheet(items: box.urls)
        }
    }

    private struct ShareBox: Identifiable {
        let urls: [URL]
        var id: String { urls.map(\.absoluteString).joined() }
    }

    @ViewBuilder
    private func intakeContent(_ t: Strings) -> some View {
        HpCard {
            HpTextField(label: t.subjectCode, text: $subjectCode)
            Spacer().frame(height: 8)
            Picker(t.cohortLabel, selection: $cohort) {
                Text(t.cohortHealthy).tag("healthy")
                Text(t.cohortCardiac).tag("cardiac")
            }
            .pickerStyle(.segmented)
            Spacer().frame(height: 8)
            HStack(spacing: 10) {
                HpTextField(label: t.ageLabel, text: $age, keyboard: .numberPad)
                HpTextField(label: t.fitzpatrickLabel, text: $fitzpatrick)
            }
            Spacer().frame(height: 8)
            Picker(t.sexLabel, selection: $sex) {
                Text(t.sexM).tag("m")
                Text(t.sexF).tag("f")
            }
            .pickerStyle(.segmented)
            Spacer().frame(height: 8)
            Toggle(t.betaBlockerLabel, isOn: $betaBlocker).tint(c.accent).foregroundColor(c.ink)
            HpTextField(label: t.restingHrOptional, text: $restingHr, keyboard: .numberPad)
            Spacer().frame(height: 8)
            Text(t.phaseDurations).font(.caption).foregroundColor(c.ink3)
            HStack(spacing: 10) {
                HpTextField(label: t.restMinLabel, text: $restMin, keyboard: .numberPad)
                HpTextField(label: t.walkMinLabel, text: $walkMin, keyboard: .numberPad)
                HpTextField(label: t.recoveryMinLabel, text: $recoveryMin, keyboard: .numberPad)
            }
        }
        if ble.state != .streaming {
            HpCard {
                Text(t.studyStrapFirst).font(.footnote).foregroundColor(c.warn)
                Spacer().frame(height: 8)
                NavigationLink(t.openDeviceManager, destination: DeviceView())
                    .fontWeight(.bold).foregroundColor(c.accent)
            }
        }
        if let error { ErrorBanner(message: error) }
        HpButton(label: t.beginStudySession) { begin() }
    }

    @ViewBuilder
    private func runningContent(_ t: Strings) -> some View {
        let phase = grid.phase
        HpCard {
            VStack(spacing: 6) {
                Text(phaseLabel(phase, t)).font(.headline).foregroundColor(c.accent)
                Text(timeString(phaseSecondsLeft)).font(.system(size: 48, weight: .bold)).foregroundColor(c.ink)
                Text(phase == .walk ? t.pocketPhone : t.fingerOnCamera)
                    .font(.footnote).foregroundColor(c.ink2)
                HStack(spacing: 16) {
                    Text("H10: \(ble.latest.map { "\($0.hr)" } ?? "—")").foregroundColor(c.ink2)
                    Text("PPG: \(detector.bpm.map { "\($0)" } ?? "—")").foregroundColor(c.ink2)
                    Text("\(grid.size) \(t.gridRowsLabel)").foregroundColor(c.ink3)
                }
                .font(.caption)
            }
            .frame(maxWidth: .infinity)
        }
        HStack(spacing: 10) {
            HpOutlineButton(label: t.tapMarker) { grid.mark(tMs: nowMs()) }
            HpOutlineButton(label: t.nextPhase) { advancePhase() }
        }
    }

    @ViewBuilder
    private func doneContent(_ t: Strings) -> some View {
        Text(t.studySaved).fontWeight(.bold).foregroundColor(c.good)
        HpCard {
            Text(t.sessionFiles).font(.headline).foregroundColor(c.ink)
            ForEach(files, id: \.absoluteString) { f in
                Text(f.lastPathComponent).font(.caption).foregroundColor(c.ink2)
            }
            Spacer().frame(height: 10)
            HpButton(label: t.shareFiles) { shareItems = files }
        }
        HpOutlineButton(label: t.done) { stage = .intake }
    }

    // MARK: capture engine

    private func begin() {
        let t = settings.t
        guard !subjectCode.trimmingCharacters(in: .whitespaces).isEmpty else {
            error = t.subjectCodeRequired
            return
        }
        guard ble.state == .streaming else {
            error = t.studyStrapFirst
            return
        }
        error = nil
        grid = StudyGrid()
        detector = LiveBeatDetector()
        ppgRaw = []
        grid.phase = .rest
        phaseSecondsLeft = (Int(restMin) ?? 3) * 60

        // H10 → grid (also mirrored into hr_sessions by the strap recorder on Android;
        // iOS keeps the CSV as the research artifact).
        ble.onSample = { tMs, m in
            let rr = (m.rrMs as? [KotlinDouble] ?? []).map { KotlinDouble(double: $0.doubleValue) }
            grid.addH10(tMs: tMs, hr: m.hr, rr: rr)
        }
        // Camera-PPG in seated phases.
        camera.onSample = { tNanos, red in
            let tMs = nowMs()
            let beat = detector.feed(tMs: tNanos / 1_000_000, red: red)
            grid.addPpg(tMs: tMs, red: red, beat: beat, bpmLive: detector.bpm)
            let phase = grid.phase.name.lowercased()
            ppgRaw.append(PpgRawRow(tMs: tMs, red: red, phase: phase))
        }
        try? camera.start()
        // IMU + steps throughout.
        motion.startAccel { _, ax, ay, az in
            let mag = (ax * ax + ay * ay + az * az).squareRoot()
            grid.addAccelMag(tMs: nowMs(), mag: mag)
        }
        startedSteps = Date()
        motion.startSteps(from: startedSteps) { n in
            grid.addSteps(tMs: nowMs(), cumulative: Int32(n))
        }

        UIApplication.shared.isIdleTimerDisabled = true
        stage = .running
        grid.mark(tMs: nowMs())   // auto phase-boundary marker (§6 time-sync check)
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
            phaseSecondsLeft -= 1
            if phaseSecondsLeft <= 0 { advancePhase() }
        }
    }

    private func advancePhase() {
        grid.mark(tMs: nowMs())
        // Kotlin enums cross the bridge as classes — compare, don't switch.
        if grid.phase == StudyPhase.rest {
            grid.phase = StudyPhase.walk
            phaseSecondsLeft = (Int(walkMin) ?? 6) * 60
            camera.stop()   // pocketed during the walk
        } else if grid.phase == StudyPhase.walk {
            grid.phase = StudyPhase.recovery
            phaseSecondsLeft = (Int(recoveryMin) ?? 3) * 60
            try? camera.start()
        } else {
            finishSession()
        }
    }

    private func finishSession() {
        stopAll()
        grid.phase = .done
        let meta = StudyMeta(
            subjectCode: subjectCode.trimmingCharacters(in: .whitespaces),
            cohort: cohort,
            age: Int(age).map { KotlinInt(int: Int32($0)) },
            sex: sex,
            fitzpatrick: fitzpatrick.isEmpty ? nil : fitzpatrick,
            betaBlocker: betaBlocker,
            restingHr: Int(restingHr).map { KotlinInt(int: Int32($0)) },
            deviceModel: Shared.Platform.shared.deviceModel(),
            appVersion: AppInfo.shared.appVersion
        )
        let fmt = DateFormatter()
        fmt.dateFormat = "yyyyMMdd-HHmmss"
        fmt.locale = Locale(identifier: "en_US_POSIX")
        let stem = StudyCsv.shared.fileStem(meta: meta, timestamp: fmt.string(from: Date()))

        let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("study", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let gridUrl = dir.appendingPathComponent("\(stem)_grid.csv")
        let ppgUrl = dir.appendingPathComponent("\(stem)_ppg.csv")
        let rows = grid.snapshot() as? [StudyGrid.RowOut] ?? []
        try? StudyCsv.shared.gridCsv(meta: meta, rows: rows).data(using: .utf8)?.write(to: gridUrl)
        try? StudyCsv.shared.ppgCsv(meta: meta, rows: ppgRaw).data(using: .utf8)?.write(to: ppgUrl)
        files = [gridUrl, ppgUrl]
        stage = .done
    }

    private func stopAll() {
        timer?.invalidate()
        timer = nil
        camera.stop()
        motion.stopAccel()
        motion.stopSteps()
        ble.onSample = nil
        UIApplication.shared.isIdleTimerDisabled = false
    }

    private func phaseLabel(_ p: StudyPhase, _ t: Strings) -> String {
        if p == StudyPhase.rest { return t.phaseRest }
        if p == StudyPhase.walk { return t.phaseWalk }
        if p == StudyPhase.recovery { return t.phaseRecovery }
        return t.phaseDone
    }

    private func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
    private func timeString(_ s: Int) -> String { String(format: "%d:%02d", max(0, s) / 60, max(0, s) % 60) }
}
