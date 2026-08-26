import SwiftUI
import Shared

/// Profile — account info, the 3-skin switcher, language/theme, study mode
/// (reveals validation + research capture), sign out.
struct ProfileView: View {
    @EnvironmentObject var settings: AppSettings
    @EnvironmentObject var session: SessionStore
    @Environment(\.hp) private var c
    @Environment(\.dismiss) private var dismiss

    @State private var user: AppUser?
    @State private var patient: PatientRow?

    var body: some View {
        let t = settings.t
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    HpCard {
                        HStack(spacing: 12) {
                            ZStack {
                                Circle().fill(c.accentSoft).frame(width: 54, height: 54)
                                Text(String((user?.full_name ?? "?").prefix(1)))
                                    .font(.title2).fontWeight(.heavy).foregroundColor(c.accentInk)
                            }
                            VStack(alignment: .leading, spacing: 2) {
                                Text(user?.full_name ?? "—").font(.headline).foregroundColor(c.ink)
                                Text(user?.email ?? "").font(.caption).foregroundColor(c.ink3)
                            }
                        }
                        if let p = patient {
                            Spacer().frame(height: 10)
                            HStack {
                                if let a = p.age { infoCell(t.ageLabel, "\(a)") }
                                if let g = p.gender { infoCell(t.genderLabel, g) }
                                if let d = p.diagnosis { infoCell(t.diagnosis, d) }
                            }
                        }
                    }

                    SectionTitle(text: t.appearance)
                    HpCard {
                        HStack(spacing: 14) {
                            ForEach(HpSkin.allCases, id: \.self) { skin in
                                Button {
                                    settings.skin = skin
                                } label: {
                                    Circle().fill(skin.dot)
                                        .frame(width: 30, height: 30)
                                        .overlay(Circle().stroke(settings.skin == skin ? c.ink : Color.clear, lineWidth: 2.5))
                                }
                            }
                            Spacer()
                            Toggle("", isOn: $settings.dark).labelsHidden().tint(c.accent)
                            Image(systemName: "moon").foregroundColor(c.ink2)
                        }
                    }

                    SectionTitle(text: t.studyMode)
                    HpCard {
                        Toggle(t.studyMode, isOn: $settings.studyMode).tint(c.accent).foregroundColor(c.ink)
                        Text(t.studyModeDesc).font(.caption).foregroundColor(c.ink3)
                        if settings.studyMode {
                            Spacer().frame(height: 10)
                            NavigationLink(t.openValidation, destination: ValidationView())
                                .fontWeight(.bold).foregroundColor(c.accent)
                            Spacer().frame(height: 8)
                            NavigationLink(t.researchSessionEntry, destination: StudyCaptureView())
                                .fontWeight(.bold).foregroundColor(c.accent)
                        }
                    }

                    HpOutlineButton(label: t.signOut) {
                        session.signOut()
                        dismiss()
                    }
                }
                .padding(16)
            }
            .background(c.bg)
            .navigationTitle(t.navProfile)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(t.closeLabel) { dismiss() } }
            }
        }
        .task {
            user = try? await PatientRepo.shared.me()
            patient = try? await PatientRepo.shared.patient()
        }
    }

    private func infoCell(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(label).font(.caption2).foregroundColor(c.ink3)
            Text(value).font(.footnote).fontWeight(.bold).foregroundColor(c.ink)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
