import SwiftUI
import Shared

/// Medications — active list with Taken/Skip logging (medication_logs feeds
/// adherence stats, AI summaries, and the nightly missed-dose detector).
struct MedicationView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    @State private var meds: [Medication] = []
    @State private var loggedIds: Set<Int32> = []
    @State private var error: String?

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text(t.navMedication).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)
                if let error { ErrorBanner(message: error) }
                if meds.isEmpty {
                    EmptyCard(text: t.noMedications)
                }
                ForEach(meds, id: \.id) { m in
                    HpCard {
                        HStack(spacing: 12) {
                            IconChip(system: "pills")
                            VStack(alignment: .leading, spacing: 2) {
                                Text("\(m.name ?? "") · \(m.dosage ?? "")").fontWeight(.bold).foregroundColor(c.ink)
                                Text([m.frequency, m.time_of_day, m.category].compactMap { $0 }.joined(separator: " · "))
                                    .font(.caption).foregroundColor(c.ink3)
                            }
                        }
                        Spacer().frame(height: 10)
                        if let id = m.id?.int32Value, loggedIds.contains(id) {
                            Text(t.logged).font(.footnote).fontWeight(.bold).foregroundColor(c.good)
                        } else {
                            HStack(spacing: 10) {
                                HpButton(label: t.taken) { log(m, "taken") }
                                HpOutlineButton(label: t.skip) { log(m, "skipped") }
                            }
                        }
                    }
                }
            }
            .padding(16)
        }
        .background(c.bg)
        .task { await load() }
        .refreshable { await load() }
    }

    private func log(_ m: Medication, _ status: String) {
        guard let id = m.id?.int32Value else { return }
        Task {
            do {
                try await PatientRepo.shared.logMedication(medicationId: id, status: status)
                loggedIds.insert(id)
            } catch {
                self.error = error.localizedDescription
            }
        }
    }

    private func load() async {
        meds = ((try? await PatientRepo.shared.medications()) ?? []).filter { $0.active != false }
    }
}
