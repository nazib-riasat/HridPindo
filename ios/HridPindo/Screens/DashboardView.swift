import SwiftUI
import Shared

struct DashboardView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    @State private var user: AppUser?
    @State private var patient: PatientRow?
    @State private var vitals: [Vital] = []
    @State private var consultation: ConsultationRow?
    @State private var broadcasts: [BroadcastAlert] = []

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                // Gradient hero: greeting + risk badge.
                VStack(alignment: .leading, spacing: 6) {
                    Text("\(t.hello) \(user?.full_name ?? "")")
                        .font(.title2).fontWeight(.heavy).foregroundColor(c.ink)
                    HpBadge(text: riskLabel(t), tone: riskTone)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(18)
                .background(
                    RoundedRectangle(cornerRadius: 18)
                        .fill(LinearGradient(colors: [c.accentSoft, c.surface], startPoint: .topLeading, endPoint: .bottomTrailing))
                )

                // Doctor broadcasts (patient inbox).
                if !broadcasts.isEmpty {
                    SectionTitle(text: t.notificationsTitle)
                    ForEach(broadcasts, id: \.id) { b in
                        HpCard {
                            Text(b.message ?? "").foregroundColor(c.ink).font(.subheadline)
                            if b.acknowledged != true {
                                HStack {
                                    Spacer()
                                    Button(t.notificationsMarkRead) {
                                        Task {
                                            if let id = b.id { try? await PatientRepo.shared.markBroadcastRead(alertId: id.int32Value) }
                                            await load()
                                        }
                                    }
                                    .font(.caption).foregroundColor(c.accent)
                                }
                            }
                        }
                    }
                }

                // Latest readings.
                SectionTitle(text: t.latestReadings)
                if let v = vitals.first {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110))], spacing: 10) {
                        statCell("heart.fill", "HR", v.heart_rate.map { "\($0)" }, "bpm")
                        statCell("waveform.path.ecg", "BP", bpText(v), "mmHg")
                        statCell("lungs.fill", "SpO₂", v.o2_saturation.map { "\($0)" }, "%")
                        statCell("scalemass.fill", t.weightLabel, v.weight.map { "\($0)" }, "kg")
                    }
                } else {
                    EmptyCard(text: t.noReadingsYet)
                }

                // Next consultation + video join (same channel contract as web/Android).
                if let con = consultation {
                    SectionTitle(text: t.nextConsultation)
                    HpCard {
                        HStack(spacing: 12) {
                            IconChip(system: "calendar")
                            VStack(alignment: .leading, spacing: 2) {
                                Text(localDate(con.scheduled_at)).fontWeight(.bold).foregroundColor(c.ink)
                                Text(con.consultation_type ?? "").font(.caption).foregroundColor(c.ink3)
                            }
                        }
                        if con.consultation_type == "video", let cid = con.id {
                            Spacer().frame(height: 12)
                            NavigationLink(destination: VideoCallView(consultationId: Int(truncating: cid))) {
                                Text(t.joinVideoCall).fontWeight(.bold)
                                    .frame(maxWidth: .infinity).padding(.vertical, 12)
                                    .background(Capsule().fill(c.accent)).foregroundColor(c.onAccent)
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

    private func statCell(_ icon: String, _ label: String, _ value: String?, _ unit: String) -> some View {
        HpCard(pad: 12) {
            HStack(spacing: 10) {
                IconChip(system: icon, size: 36)
                VStack(alignment: .leading, spacing: 1) {
                    Text(label).font(.caption2).foregroundColor(c.ink3)
                    Text(value ?? "—").fontWeight(.bold).foregroundColor(c.ink) +
                        Text(" \(unit)").font(.caption2).foregroundColor(c.ink3)
                }
            }
        }
    }

    private func bpText(_ v: Vital) -> String? {
        guard v.systolic_bp != nil || v.diastolic_bp != nil else { return nil }
        return "\(v.systolic_bp.map { "\($0)" } ?? "—")/\(v.diastolic_bp.map { "\($0)" } ?? "—")"
    }

    private var riskTone: HpBadge.Tone {
        switch patient?.current_risk {
        case "low": return .good
        case "moderate": return .warn
        case "high": return .alert
        default: return .neutral
        }
    }

    private func riskLabel(_ t: Strings) -> String {
        switch patient?.current_risk {
        case "low": return t.riskLow
        case "moderate": return t.riskModerate
        case "high": return t.riskHigh
        default: return t.riskUnknown
        }
    }

    private func load() async {
        user = try? await PatientRepo.shared.me()
        patient = try? await PatientRepo.shared.patient()
        vitals = (try? await PatientRepo.shared.latestVitals(limit: 5)) ?? []
        consultation = try? await PatientRepo.shared.nextConsultation()
        broadcasts = (try? await PatientRepo.shared.broadcasts(limit: 10)) ?? []
    }
}

/// "2026-07-17T09:30:00Z" → device-local medium date/short time.
func localDate(_ iso: String?) -> String {
    guard let iso, let date = parseIso(iso) else { return iso ?? "—" }
    let f = DateFormatter()
    f.dateStyle = .medium
    f.timeStyle = .short
    return f.string(from: date)
}

func parseIso(_ iso: String) -> Date? {
    let f = ISO8601DateFormatter()
    f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    if let d = f.date(from: iso) { return d }
    f.formatOptions = [.withInternetDateTime]
    return f.date(from: iso)
}
