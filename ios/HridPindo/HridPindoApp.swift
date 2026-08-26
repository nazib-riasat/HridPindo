import SwiftUI
import Shared

/*
 HridPindo iOS — SwiftUI shell over the SAME KMP :shared core the Android app
 uses (android/shared): clinical formulas, camera-PPG DSP, movement DSP,
 pose-angle math, validation statistics, chart math, BLE HR parsing, study CSV
 builders, and the Supabase data layer. Native Swift supplies only what Kotlin
 cannot: AVFoundation, CoreMotion, Vision, CoreBluetooth, Speech, and the UI.

 Config: add a `Supabase.plist` (copy Config/Supabase.example.plist) with
 SUPABASE_URL + SUPABASE_ANON_KEY. The anon key is public by design — RLS
 enforces access — but the real plist stays out of git like local.properties.
 */
@main
struct HridPindoApp: App {
    @StateObject private var settings = AppSettings()
    @StateObject private var session = SessionStore()

    init() {
        // Same injection contract as Android's HpApp.onCreate: Supa.init +
        // AppInfo BEFORE anything touches Supa.client.
        let cfg = SupabaseConfig.load()
        Supa.shared.doInit(supabaseUrl: cfg.url, supabaseAnonKey: cfg.anonKey)
        AppInfo.shared.appVersion =
            (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String).map { "\($0)-ios" } ?? "ios"
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(settings)
                .environmentObject(session)
                .environment(\.hp, settings.theme)
                .preferredColorScheme(settings.dark ? .dark : .light)
                .onOpenURL { url in
                    // Completes the Google OAuth round-trip (hridpindo://login),
                    // same deep-link contract as Android.
                    Supa.shared.client.handleDeeplinks(url: url, onSessionSuccess: { _ in })
                }
        }
    }
}

struct SupabaseConfig {
    let url: String
    let anonKey: String

    static func load() -> SupabaseConfig {
        guard
            let path = Bundle.main.path(forResource: "Supabase", ofType: "plist"),
            let dict = NSDictionary(contentsOfFile: path),
            let url = dict["SUPABASE_URL"] as? String,
            let key = dict["SUPABASE_ANON_KEY"] as? String,
            !url.isEmpty, !key.isEmpty
        else {
            fatalError("Supabase.plist missing — copy Config/Supabase.example.plist and fill in the project URL + anon key.")
        }
        return SupabaseConfig(url: url, anonKey: key)
    }
}
