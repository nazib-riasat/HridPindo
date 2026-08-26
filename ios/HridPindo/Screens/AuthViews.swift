import SwiftUI

struct LoginView: View {
    let onGoSignup: () -> Void
    @EnvironmentObject var session: SessionStore
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c
    @State private var email = ""
    @State private var password = ""

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(spacing: 16) {
                togglesRow
                VStack(spacing: 8) {
                    HeartLogo(size: 56)
                    HeartBrand(logoSize: 30)
                    Text(t.loginSubtitle).font(.footnote).foregroundColor(c.ink3)
                }
                .padding(.top, 32)

                HpCard {
                    VStack(spacing: 12) {
                        HpTextField(label: t.email, text: $email, keyboard: .emailAddress)
                        HpTextField(label: t.password, text: $password, secure: true)
                        if let err = session.error { ErrorBanner(message: err) }
                        HpButton(label: session.busy ? t.signingIn : t.signIn, loading: session.busy) {
                            session.signIn(email: email, password: password)
                        }
                        HpOutlineButton(label: "Google") { session.signInGoogle() }
                    }
                }
                .padding(.horizontal, 20)

                Button(t.noAccountQ) { onGoSignup() }
                    .font(.footnote).foregroundColor(c.accent)
            }
        }
        .background(c.bg.ignoresSafeArea())
    }

    private var togglesRow: some View {
        HStack {
            Spacer()
            Button(settings.lang == "en" ? "বাং" : "EN") { settings.toggleLang() }
                .fontWeight(.bold).foregroundColor(c.accent)
            Button { settings.dark.toggle() } label: {
                Image(systemName: settings.dark ? "sun.max" : "moon").foregroundColor(c.accent)
            }
        }
        .padding(.horizontal, 16).padding(.top, 8)
    }
}

struct SignupView: View {
    let onGoLogin: () -> Void
    @EnvironmentObject var session: SessionStore
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c
    @State private var fullName = ""
    @State private var email = ""
    @State private var password = ""

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(spacing: 16) {
                VStack(spacing: 8) {
                    HeartLogo(size: 56)
                    HeartBrand(logoSize: 30)
                    Text(t.signupSubtitle).font(.footnote).foregroundColor(c.ink3)
                }
                .padding(.top, 48)

                HpCard {
                    VStack(spacing: 12) {
                        HpTextField(label: t.fullName, text: $fullName)
                        HpTextField(label: t.email, text: $email, keyboard: .emailAddress)
                        HpTextField(label: t.password, text: $password, secure: true)
                        if let err = session.error { ErrorBanner(message: err) }
                        HpButton(label: session.busy ? t.creatingAccount : t.signUp, loading: session.busy) {
                            session.signUp(fullName: fullName, email: email, password: password)
                        }
                    }
                }
                .padding(.horizontal, 20)

                Button(t.haveAccountQ) { onGoLogin() }
                    .font(.footnote).foregroundColor(c.accent)
            }
        }
        .background(c.bg.ignoresSafeArea())
    }
}
