import SwiftUI
import Shared

/// Strap manager — scan/connect/battery/contact + the 60-s resting-HR capture
/// (editable → vitals `ble_strap` + test_results, study-mode gold), plus a
/// pending-upload card that drains the offline-parked sessions. Mirrors the
/// Android DeviceScreen.
struct DeviceView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c
    @StateObject private var ble = HrBleIos.shared

    @State private var restingRunning = false
    @State private var secondsLeft = 60
    @State private var restingSamples: [Int] = []
    @State private var editable = ""
    @State private var goldText = ""
    @State private var saved = false
    @State private var error: String?
    @State private var timer: Timer?

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(t.deviceTitle).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)
                Text(t.deviceIntro).font(.footnote).foregroundColor(c.ink2)

                if !ble.bluetoothOn {
                    HpCard { Text(t.btOff).foregroundColor(c.warn).font(.footnote) }
                }

                // Connection status.
                HpCard {
                    HStack(spacing: 12) {
                        IconChip(system: "heart.text.square")
                        VStack(alignment: .leading, spacing: 2) {
                            Text(ble.deviceName ?? settings.hrDeviceName.isEmpty ? (ble.deviceName ?? t.deviceTitle) : settings.hrDeviceName)
                                .fontWeight(.bold).foregroundColor(c.ink)
                            Text(stateLabel(t)).font(.caption)
                                .foregroundColor(ble.state == .streaming ? c.good : c.ink3)
                        }
                        Spacer()
                        if let b = ble.battery {
                            Image(systemName: "battery.75").foregroundColor(c.ink3)
                            Text("\(b)%").font(.caption).foregroundColor(c.ink2)
                        }
                    }
                    if ble.state == .streaming {
                        Spacer().frame(height: 10)
                        HStack(spacing: 8) {
                            Circle().fill(ble.latest?.sensorContact == false ? c.warn : c.good)
                                .frame(width: 10, height: 10)
                            Text(ble.latest.map { "\($0.hr) \(t.bpmUnit)" } ?? "—")
                                .font(.title).fontWeight(.bold).foregroundColor(c.ink)
                            Text(t.liveHr).font(.caption).foregroundColor(c.ink3)
                        }
                        if ble.latest?.sensorContact == false {
                            Text(t.strapContactLost).font(.caption).foregroundColor(c.warn)
                        }
                        Spacer().frame(height: 8)
                        HStack(spacing: 10) {
                            HpOutlineButton(label: t.disconnect) { ble.disconnect() }
                            HpOutlineButton(label: t.forgetDevice) {
                                ble.disconnect()
                                settings.hrDeviceId = ""
                                settings.hrDeviceName = ""
                            }
                        }
                    }
                }

                // Scan / pick.
                if ble.state != .streaming {
                    SectionTitle(text: t.scan)
                    HpCard {
                        Text(t.strapWearHint).font(.caption).foregroundColor(c.ink3)
                        Spacer().frame(height: 8)
                        if ble.state == .scanning {
                            HStack {
                                ProgressView().tint(c.accent)
                                Text(t.scanningLabel).font(.footnote).foregroundColor(c.ink2)
                                Spacer()
                                Button(t.cancel) { ble.stopScan() }.foregroundColor(c.accent)
                            }
                        } else {
                            HpButton(label: t.scan) { ble.startScan() }
                        }
                        ForEach(ble.scanHits) { hit in
                            HStack {
                                Image(systemName: "dot.radiowaves.left.and.right").foregroundColor(c.accentInk)
                                VStack(alignment: .leading) {
                                    Text(hit.name ?? hit.id.uuidString).font(.subheadline).foregroundColor(c.ink)
                                    Text("\(hit.rssi) dBm").font(.caption2).foregroundColor(c.ink3)
                                }
                                Spacer()
                                Button(t.connect) {
                                    ble.connect(id: hit.id)
                                    settings.hrDeviceId = hit.id.uuidString
                                    settings.hrDeviceName = hit.name ?? ""
                                }
                                .fontWeight(.bold).foregroundColor(c.accent)
                            }
                            .padding(.vertical, 4)
                        }
                    }
                }

                // Resting HR capture.
                if ble.state == .streaming {
                    SectionTitle(text: t.strapRestingTitle)
                    HpCard {
                        Text(t.strapRestingDesc).font(.footnote).foregroundColor(c.ink2)
                        Spacer().frame(height: 8)
                        if restingRunning {
                            HStack {
                                ProgressView().tint(c.accent)
                                Text("\(t.strapRestingRunning) \(secondsLeft)s").foregroundColor(c.ink2)
                                Spacer()
                                Button(t.cancel) { cancelResting() }.foregroundColor(c.accent)
                            }
                        } else if !editable.isEmpty || saved {
                            if saved {
                                Text(t.strapRestingSaved).fontWeight(.bold).foregroundColor(c.good)
                                Spacer().frame(height: 8)
                                HpOutlineButton(label: t.strapRestingStart) { startResting() }
                            } else {
                                HpTextField(label: "\(t.heartRate) (\(t.bpmUnit))", text: $editable, keyboard: .numberPad)
                                if settings.studyMode {
                                    Spacer().frame(height: 8)
                                    HpTextField(label: t.refPulseLabel, text: $goldText, keyboard: .numberPad)
                                }
                                Spacer().frame(height: 10)
                                HpButton(label: t.save) { saveResting() }
                            }
                        } else {
                            HpButton(label: t.strapRestingStart) { startResting() }
                        }
                        if let error {
                            Spacer().frame(height: 6)
                            ErrorBanner(message: error)
                        }
                    }
                }
            }
            .padding(16)
        }
        .background(c.bg)
        .onAppear {
            if !settings.hrDeviceId.isEmpty { ble.reconnectSaved(idString: settings.hrDeviceId) }
            Task { await HrSessionIos.retryPending() }
        }
    }

    private func stateLabel(_ t: Strings) -> String {
        switch ble.state {
        case .streaming: return t.stateConnected
        case .connecting: return t.stateConnecting
        case .reconnecting: return t.stateReconnecting
        case .scanning: return t.scanningLabel
        case .disconnected: return t.stateDisconnected
        }
    }

    private func startResting() {
        restingRunning = true
        saved = false
        error = nil
        editable = ""
        restingSamples = []
        secondsLeft = 60
        ble.onSample = { _, m in restingSamples.append(Int(m.hr)) }
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in
            secondsLeft -= 1
            if secondsLeft <= 0 { finishResting() }
        }
    }

    private func finishResting() {
        timer?.invalidate()
        restingRunning = false
        ble.onSample = nil
        if restingSamples.isEmpty {
            error = settings.t.strapContactLost
        } else {
            editable = "\(Int(Double(restingSamples.reduce(0, +)) / Double(restingSamples.count) + 0.5))"
        }
    }

    private func cancelResting() {
        timer?.invalidate()
        restingRunning = false
        ble.onSample = nil
    }

    private func saveResting() {
        guard let bpm = Int(editable), (25...250).contains(bpm) else {
            error = settings.t.enterAtLeastOne
            return
        }
        Task {
            do {
                guard let pid = try await PatientRepo.shared.appUserId() else { throw HpError.notSignedIn }
                try await SwiftBridge.shared.logVital(
                    patientId: pid.int32Value,
                    heartRate: KotlinInt(int: Int32(bpm)),
                    systolicBp: nil, diastolicBp: nil, o2Saturation: nil,
                    respiratoryRate: nil, temperature: nil, bloodGlucose: nil,
                    weight: nil, hrv: nil,
                    deviceSource: "ble_strap"
                )
                try await PatientRepo.shared.logTestResult(
                    testType: ValidationDefaults.shared.TEST_RESTING_HR,
                    method: "ble_strap",
                    primaryValue: Double(bpm),
                    unit: "bpm",
                    secondary: nil,
                    goldValue: Int(goldText).map { KotlinDouble(double: Double($0)) },
                    goldMethod: goldText.isEmpty ? nil : ValidationDefaults.shared.GOLD_MANUAL_PULSE
                )
                saved = true
                goldText = ""
                error = nil
            } catch {
                self.error = error.localizedDescription
            }
        }
    }
}
