import Foundation
import Shared

/*
 Session observation + auth actions, over the shared SwiftBridge (which wraps
 supabase-kt auth — the same session machinery, deep-link contract, and signup
 metadata as the Android app; handle_new_user() on the server builds the
 users/patients rows for fresh signups).
 */
@MainActor
final class SessionStore: ObservableObject {
    enum State { case initializing, signedOut, signedIn }

    @Published var state: State = .initializing
    @Published var busy = false
    @Published var error: String?

    private var watchJob: Kotlinx_coroutines_coreJob?

    init() {
        watchJob = SwiftBridge.shared.watchAuth { [weak self] status in
            Task { @MainActor in
                switch status {
                case "authenticated": self?.state = .signedIn
                case "initializing": self?.state = .initializing
                default: self?.state = .signedOut
                }
            }
        }
    }

    deinit { watchJob?.cancel(cause: nil) }

    func signIn(email: String, password: String) {
        run { try await SwiftBridge.shared.signInEmail(email: email, password: password) }
    }

    func signUp(fullName: String, email: String, password: String) {
        run { try await SwiftBridge.shared.signUpEmail(fullName: fullName, email: email, password: password) }
    }

    func signInGoogle() {
        run { try await SwiftBridge.shared.signInGoogle() }
    }

    func signOut() {
        run { try await SwiftBridge.shared.signOut() }
    }

    private func run(_ op: @escaping () async throws -> Void) {
        error = nil
        busy = true
        Task {
            do { try await op() } catch { self.error = error.localizedDescription }
            self.busy = false
        }
    }
}
