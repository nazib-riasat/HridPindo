import SwiftUI
import Shared

/// Validation results — the SHARED ValidationStats (Bland-Altman LoA, ICC(2,1),
/// MAE/RMSE/MAPE) over the patient's phone-vs-reference pairs, grouped by
/// (test, method, unit), with CSV export. MCIDs stay configurable defaults
/// pending clinician sign-off — same contract as the Android screen.
struct ValidationView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    @State private var rows: [TestResultRow] = []
    @State private var shareUrl: URL?

    private struct Group: Identifiable {
        let id: String
        let testType: String
        let method: String
        let unit: String
        let pairs: [PairSample]
    }

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(t.validationTitle).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)
                Text(t.validationIntro).font(.caption).foregroundColor(c.ink3)
                Text(t.mcidPendingNote).font(.caption2).foregroundColor(c.warn)

                let groups = grouped()
                if groups.isEmpty { EmptyCard(text: t.noPairsYet) }
                ForEach(groups) { g in
                    HpCard {
                        Text("\(g.testType) · \(g.method)").font(.headline).foregroundColor(c.ink)
                        Text("\(g.pairs.count) \(t.pairsLabel) · \(Set(g.pairs.map { $0.subjectId }).count) \(t.subjectsLabel)")
                            .font(.caption).foregroundColor(c.ink3)
                        if let stats = ValidationStats.shared.compute(pairs: g.pairs) {
                            Spacer().frame(height: 8)
                            statLine(t.biasLabel, fmt(stats.bias, g.unit))
                            statLine(t.loaLabel, "\(fmt(stats.loaLow, "")) … \(fmt(stats.loaHigh, g.unit))")
                            if let icc = stats.icc { statLine(t.iccLabel, String(format: "%.3f", icc.doubleValue)) }
                            statLine(t.maeLabel, fmt(stats.mae, g.unit))
                            statLine(t.rmseLabel, fmt(stats.rmse, g.unit))
                        } else {
                            Text(t.notEnoughPairs).font(.footnote).foregroundColor(c.ink3)
                        }
                    }
                }

                if !rows.isEmpty {
                    HpOutlineButton(label: t.exportCsv) { exportCsv() }
                }
            }
            .padding(16)
        }
        .background(c.bg)
        .task { await load() }
        .sheet(item: $shareUrl) { url in
            ShareSheet(items: [url])
        }
    }

    private func statLine(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label).font(.caption).foregroundColor(c.ink3)
            Spacer()
            Text(value).font(.footnote).fontWeight(.bold).foregroundColor(c.ink)
        }
    }

    private func fmt(_ v: Double, _ unit: String) -> String {
        String(format: "%.2f", v) + (unit.isEmpty ? "" : " \(unit)")
    }

    private func grouped() -> [Group] {
        let paired = rows.filter { $0.gold_value != nil }
        let dict = Dictionary(grouping: paired) {
            "\($0.test_type)|\($0.method ?? "?")|\($0.unit)"
        }
        return dict.map { key, list in
            let parts = key.split(separator: "|", omittingEmptySubsequences: false).map(String.init)
            return Group(
                id: key,
                testType: parts[0],
                method: parts.count > 1 ? parts[1] : "?",
                unit: parts.count > 2 ? parts[2] : "",
                pairs: list.map {
                    PairSample(
                        phone: $0.primary_value,
                        gold: $0.gold_value?.doubleValue ?? 0,
                        subjectId: $0.patient_id?.int32Value ?? 0
                    )
                }
            )
        }
        .sorted { $0.id < $1.id }
    }

    private func exportCsv() {
        var csv = "test_type,method,primary_value,unit,gold_value,gold_method,device_model,app_version,recorded_at\n"
        for r in rows {
            csv += [
                r.test_type, r.method ?? "",
                "\(r.primary_value)", r.unit,
                r.gold_value.map { "\($0)" } ?? "", r.gold_method ?? "",
                "\"\(r.device_model ?? "")\"", r.app_version ?? "", r.recorded_at ?? "",
            ].joined(separator: ",") + "\n"
        }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("hridpindo_validation.csv")
        try? csv.data(using: .utf8)?.write(to: url)
        shareUrl = url
    }

    private func load() async {
        rows = (try? await PatientRepo.shared.myTestResults(limit: 1000)) ?? []
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }
    func updateUIViewController(_ vc: UIActivityViewController, context: Context) {}
}
