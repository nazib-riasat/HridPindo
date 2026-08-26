import SwiftUI
import Shared

/// Session-gated root: splash → auth flow → the six-tab patient shell with the
/// web-style top brand bar (beating heart + wordmark + lang/theme toggles).
struct RootView: View {
    @EnvironmentObject var session: SessionStore
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        switch session.state {
        case .initializing:
            ZStack {
                settings.theme.bg.ignoresSafeArea()
                HeartLogo(size: 64)
            }
        case .signedOut:
            AuthFlowView()
        case .signedIn:
            MainShell()
        }
    }
}

struct MainShell: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c
    @State private var showProfile = false

    var body: some View {
        let t = settings.t
        NavigationStack {
            VStack(spacing: 0) {
                // Top brand bar (web/Android parity).
                HStack {
                    HeartBrand(logoSize: 26)
                    Spacer()
                    Button(settings.lang == "en" ? "বাং" : "EN") { settings.toggleLang() }
                        .fontWeight(.bold).foregroundColor(c.accent)
                    Button { settings.dark.toggle() } label: {
                        Image(systemName: settings.dark ? "sun.max" : "moon")
                            .foregroundColor(c.accent)
                    }
                    .padding(.leading, 6)
                    Button { showProfile = true } label: {
                        Image(systemName: "person.circle").font(.title3).foregroundColor(c.accentInk)
                    }
                    .padding(.leading, 6)
                }
                .padding(.horizontal, 16).padding(.vertical, 8)
                .background(c.surface)
                Divider().overlay(c.border)

                TabView {
                    DashboardView().tabItem { Label(t.navDashboard, systemImage: "house") }
                    VitalsView().tabItem { Label(t.navVitals, systemImage: "heart") }
                    ExerciseView().tabItem { Label(t.navExercise, systemImage: "figure.run") }
                    MedicationView().tabItem { Label(t.navMedication, systemImage: "pills") }
                    RecordsView().tabItem { Label(t.navRecords, systemImage: "doc.text") }
                    ChatView().tabItem { Label(t.navChat, systemImage: "bubble.left") }
                }
                .tint(c.accent)
            }
            .background(c.bg.ignoresSafeArea())
            .sheet(isPresented: $showProfile) { ProfileView() }
        }
    }
}

struct AuthFlowView: View {
    @State private var showSignup = false

    var body: some View {
        if showSignup {
            SignupView(onGoLogin: { showSignup = false })
        } else {
            LoginView(onGoSignup: { showSignup = true })
        }
    }
}
