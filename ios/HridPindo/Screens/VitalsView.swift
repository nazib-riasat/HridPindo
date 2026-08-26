import SwiftUI
import Shared

/// Vitals — Current | History tabs, a log sheet with the soft plausibility
/// bounds (typo-catching bands, NOT clinical cut-offs; second save forces),
/// plus entries to camera-PPG measure and the BLE strap manager.
struct VitalsView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    @State private var vitals: [Vital] = []
    @State private var tab = 0
    @State private var showLog = false

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(t.navVitals).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)

                NavigationLink(destination: MeasureHrView()) {
                    actionRow(icon: "camera.viewfinder", title: t.measureWithCamera, sub: t.ppgGuide)
                }
                NavigationLink(destination: DeviceView()) {
                    actionRow(icon: "dot.radiowaves.left.and.right", title: t.deviceTitle, sub: t.deviceIntro)
                }

                Picker("", selection: $tab) {
                    Text(t.vitalsCurrent).tag(0)
                    Text(t.vitalsHistory).tag(1)
                }
                .pickerStyle(.segmented)

                if tab == 0 { currentGrid(t) } else { historyList(t) }

                HpButton(label: t.logVitals) { showLog = true }
            }
            .padding(16)
        }
        .background(c.bg)
        .task { await load() }
        .refreshable { await load() }
        .sheet(isPresented: $showLog) {
            LogVitalsSheet { await load() }
        }
    }

    private func actionRow(icon: String, title: String, sub: String) -> some View {
        HStack(spacing: 12) {
            IconChip(system: icon)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).fontWeight(.bold).foregroundColor(c.ink)
                Text(sub).font(.caption).foregroundColor(c.ink3).lineLimit(2).multilineTextAlignment(.leading)
            }
            Spacer()
            Image(systemName: "chevron.right").foregroundColor(c.ink3)
        }
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 16).fill(c.surface))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(c.border, lineWidth: 1))
    }

    /// Current = per-vital latest value, falling back to the most recent
    /// record that has it (Android currentReadings() parity).
    private func currentGrid(_ t: Strings) -> some View {
        let fields: [(String, String, (Vital) -> String?)] = [
            ("HR", "bpm", { $0.heart_rate.map { "\($0)" } }),
            ("BP", "mmHg", { v in (v.systolic_bp != nil || v.diastolic_bp != nil)
                ? "\(v.systolic_bp.map { "\($0)" } ?? "—")/\(v.diastolic_bp.map { "\($0)" } ?? "—")" : nil }),
            ("SpO₂", "%", { $0.o2_saturation.map { "\($0)" } }),
            (t.weightLabel, "kg", { $0.weight.map { "\($0)" } }),
            ("Glu", "mg/dL", { $0.blood_glucose.map { "\($0)" } }),
            ("HRV", "ms", { $0.hrv.map { "\($0)" } }),
        ]
        return LazyVGrid(columns: [GridItem(.adaptive(minimum: 110))], spacing: 10) {
            ForEach(fields, id: \.0) { (label, unit, get) in
                let hit = vitals.first(where: { get($0) != nil })
                HpCard(pad: 12) {
                    Text(label).font(.caption2).foregroundColor(c.ink3)
                    Text(hit.flatMap(get) ?? "—").font(.headline).foregroundColor(c.ink) +
                        Text(" \(unit)").font(.caption2).foregroundColor(c.ink3)
                    if let hit {
                        Text(localDate(hit.recorded_at)).font(.caption2).foregroundColor(c.ink3)
                    }
                }
            }
        }
    }

    private func historyList(_ t: Strings) -> some View {
        VStack(spacing: 8) {
            if vitals.isEmpty { EmptyCard(text: t.noReadingsYet) }
            ForEach(vitals, id: \.id) { v in
                HpCard(pad: 12) {
                    Text(localDate(v.recorded_at)).font(.caption).foregroundColor(c.ink3)
                    Text(vitalLine(v)).font(.subheadline).foregroundColor(c.ink)
                }
            }
        }
    }

    private func vitalLine(_ v: Vital) -> String {
        var parts: [String] = []
        if let x = v.heart_rate { parts.append("HR \(x)") }
        if v.systolic_bp != nil || v.diastolic_bp != nil {
            parts.append("BP \(v.systolic_bp.map { "\($0)" } ?? "—")/\(v.diastolic_bp.map { "\($0)" } ?? "—")")
        }
        if let x = v.o2_saturation { parts.append("SpO₂ \(x)%") }
        if let x = v.weight { parts.append("Wt \(x)") }
        if let x = v.blood_glucose { parts.append("Glu \(x)") }
        return parts.isEmpty ? "—" : parts.joined(separator: "  ·  ")
    }

    private func load() async {
        vitals = (try? await PatientRepo.shared.latestVitals(limit: 40)) ?? []
    }
}

struct LogVitalsSheet: View {
    let onSaved: () async -> Void
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c
    @Environment(\.dismiss) private var dismiss

    @State private var hr = ""
    @State private var sys = ""
    @State private var dia = ""
    @State private var spo2 = ""
    @State private var weight = ""
    @State private var glucose = ""
    @State private var saving = false
    @State private var error: String?
    @State private var warned = false

    // Soft typo-catching bands — generous data-entry plausibility bounds, NOT
    // clinical cut-offs (IMPROVEMENTS C3; flagged for clinician review like the
    // web/Android copies). Second save forces.
    private let bounds: [(String, ClosedRange<Double>)] = [
        ("hr", 25...250), ("sys", 60...260), ("dia", 30...160),
        ("spo2", 50...100), ("weight", 20...300), ("glucose", 30...600),
    ]

    var body: some View {
        let t = settings.t
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    HpTextField(label: "HR (bpm)", text: $hr, keyboard: .numberPad)
                    HStack(spacing: 10) {
                        HpTextField(label: "Sys (mmHg)", text: $sys, keyboard: .numberPad)
                        HpTextField(label: "Dia (mmHg)", text: $dia, keyboard: .numberPad)
                    }
                    HpTextField(label: "SpO₂ (%)", text: $spo2, keyboard: .decimalPad)
                    HpTextField(label: "\(settings.t.weightLabel) (kg)", text: $weight, keyboard: .decimalPad)
                    HpTextField(label: "Glucose (mg/dL)", text: $glucose, keyboard: .decimalPad)
                    if let error { ErrorBanner(message: error) }
                    HpButton(label: saving ? t.loading : t.save, loading: saving) { save() }
                }
                .padding(16)
            }
            .background(c.bg)
            .navigationTitle(t.logVitals)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(t.cancel) { dismiss() }
                }
            }
        }
    }

    private func save() {
        error = nil
        let vals: [String: Double?] = [
            "hr": Double(hr), "sys": Double(sys), "dia": Double(dia),
            "spo2": Double(spo2), "weight": Double(weight), "glucose": Double(glucose),
        ]
        guard vals.values.contains(where: { $0 != nil }) else { return }

        let outOfBand = bounds.filter { key, range in
            if let v = vals[key] ?? nil { return !range.contains(v) }
            return false
        }
        if !outOfBand.isEmpty && !warned {
            warned = true
            error = settings.t.unusualValueWarn
            return
        }

        saving = true
        Task {
            do {
                guard let pid = try await PatientRepo.shared.appUserId() else { throw HpError.notSignedIn }
                try await SwiftBridge.shared.logVital(
                    patientId: pid.int32Value,
                    heartRate: Double(hr).map { KotlinInt(int: Int32($0)) },
                    systolicBp: Double(sys).map { KotlinInt(int: Int32($0)) },
                    diastolicBp: Double(dia).map { KotlinInt(int: Int32($0)) },
                    o2Saturation: Double(spo2).map { KotlinDouble(double: $0) },
                    respiratoryRate: nil,
                    temperature: nil,
                    bloodGlucose: Double(glucose).map { KotlinDouble(double: $0) },
                    weight: Double(weight).map { KotlinDouble(double: $0) },
                    hrv: nil,
                    deviceSource: "manual"
                )
                await onSaved()
                dismiss()
            } catch {
                self.error = error.localizedDescription
            }
            saving = false
        }
    }
}

enum HpError: LocalizedError {
    case notSignedIn
    var errorDescription: String? { "Not signed in." }
}
