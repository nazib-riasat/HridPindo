import SwiftUI
import Shared

/// Exercise — walk/movement/live-session entries, doctor-assigned tests, the
/// prescribed plan, and the STEP-4 session-completion sheet (symptom flags
/// feed the server-side alert engine).
struct ExerciseView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    @State private var items: [RehabExercise] = []
    @State private var assigned: [AssignedTest] = []
    @State private var logFor: RehabExercise?

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text(t.navExercise).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)

                NavigationLink(destination: WalkTestView()) {
                    entry(icon: "figure.walk", title: t.walkTests, sub: "\(t.sixMinWalk) · \(t.twoMinWalk)")
                }
                NavigationLink(destination: MovementTestView()) {
                    entry(icon: "figure.cross.training", title: t.movementTests, sub: "\(t.stsTitle) · \(t.tugTitle) · \(t.gaitTitle)")
                }
                NavigationLink(destination: HrLiveView()) {
                    entry(icon: "waveform.path.ecg", title: t.hrLiveTitle, sub: t.hrLiveDesc)
                }

                if !assigned.isEmpty {
                    HpCard {
                        Text(t.assignedTestsTitle).fontWeight(.bold).foregroundColor(c.ink)
                        Text(t.assignedTestsHint).font(.caption).foregroundColor(c.ink3)
                        Spacer().frame(height: 8)
                        ForEach(assigned, id: \.id) { a in
                            HStack {
                                Text(a.functional_tests?.test_type ?? "#\(a.test_id.map { "\($0)" } ?? "")")
                                    .font(.subheadline).fontWeight(.bold).foregroundColor(c.ink)
                                Spacer()
                                Text(a.functional_tests?.category ?? "").font(.caption2).foregroundColor(c.ink3)
                            }
                            .padding(.vertical, 3)
                        }
                    }
                }

                if items.isEmpty {
                    EmptyCard(text: t.noExercises)
                } else {
                    ForEach(items, id: \.id) { rx in
                        HpCard {
                            Text(rx.exercises?.exercise_type ?? t.navExercise)
                                .font(.headline).foregroundColor(c.ink)
                            if let cat = rx.exercises?.category {
                                Text(cat).font(.caption).foregroundColor(c.ink2)
                            }
                            let meta = metaLine(rx, t)
                            if !meta.isEmpty {
                                Spacer().frame(height: 6)
                                Text(meta).font(.caption).foregroundColor(c.ink2)
                            }
                            Spacer().frame(height: 10)
                            HpButton(label: t.logSession) { logFor = rx }
                        }
                    }
                }
            }
            .padding(16)
        }
        .background(c.bg)
        .task { await load() }
        .refreshable { await load() }
        .sheet(item: $logFor) { rx in
            LogSessionSheet(rx: rx)
        }
    }

    private func entry(icon: String, title: String, sub: String) -> some View {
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

    private func metaLine(_ rx: RehabExercise, _ t: Strings) -> String {
        var parts: [String] = []
        if let d = rx.target_duration_min { parts.append("\(t.target): \(d) \(t.minUnit)") }
        if let lo = rx.target_hr_low_bpm, let hi = rx.target_hr_high_bpm {
            parts.append("\(t.targetHr): \(lo)–\(hi) bpm")
        }
        return parts.joined(separator: "   ·   ")
    }

    private func load() async {
        items = (try? await PatientRepo.shared.prescribedExercises()) ?? []
        assigned = (try? await PatientRepo.shared.assignedTests()) ?? []
    }
}

extension RehabExercise: Identifiable {}

struct LogSessionSheet: View {
    let rx: RehabExercise
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c
    @Environment(\.dismiss) private var dismiss

    @State private var duration = ""
    @State private var avg = ""
    @State private var max = ""
    @State private var chestPain = false
    @State private var dizziness = false
    @State private var palpitations = false
    @State private var sob = false
    @State private var saving = false
    @State private var error: String?

    var body: some View {
        let t = settings.t
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    HpTextField(label: t.durationMin, text: $duration, keyboard: .numberPad)
                    HStack(spacing: 10) {
                        HpTextField(label: t.avgHr, text: $avg, keyboard: .numberPad)
                        HpTextField(label: t.maxHr, text: $max, keyboard: .numberPad)
                    }
                    Text(t.anySymptoms).font(.subheadline).fontWeight(.bold).foregroundColor(c.ink2)
                    Toggle(t.symChestPain, isOn: $chestPain)
                    Toggle(t.symDizziness, isOn: $dizziness)
                    Toggle(t.symPalpitations, isOn: $palpitations)
                    Toggle(t.symSob, isOn: $sob)
                    if let error { ErrorBanner(message: error) }
                    HpButton(label: t.save, loading: saving) { save() }
                }
                .padding(16)
                .tint(c.accent)
            }
            .background(c.bg)
            .navigationTitle(t.sessionTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(t.cancel) { dismiss() } }
            }
            .onAppear {
                if duration.isEmpty, let d = rx.target_duration_min { duration = "\(d)" }
            }
        }
    }

    private func save() {
        guard let dur = Int(duration), dur > 0 else {
            error = settings.t.durationMin
            return
        }
        saving = true
        Task {
            do {
                guard let pid = try await PatientRepo.shared.appUserId() else { throw HpError.notSignedIn }
                try await SwiftBridge.shared.logSession(
                    patientId: pid.int32Value,
                    exerciseId: rx.exercise_id,
                    rehabExerciseId: rx.id,
                    durationMin: Int32(dur),
                    heartRateAvg: Int(avg).map { KotlinInt(int: Int32($0)) },
                    heartRateMax: Int(max).map { KotlinInt(int: Int32($0)) },
                    chestPain: chestPain,
                    dizziness: dizziness,
                    palpitations: palpitations,
                    shortnessOfBreath: sob,
                    deviceSource: "manual",
                    notes: nil
                )
                dismiss()
            } catch {
                self.error = error.localizedDescription
            }
            saving = false
        }
    }
}
