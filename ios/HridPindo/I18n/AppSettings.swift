import SwiftUI
import Shared

/*
 Settings + i18n bridge. The STRINGS come from the shared module's
 Strings.kt (EnStrings/BnStrings) — the exact same bilingual catalog the
 Android app renders, so wording stays identical across platforms and the
 user's Bangla review covers both apps at once.

 Persistence: UserDefaults (the iOS analogue of the Android DataStore keys —
 dark / lang / skin / study mode / saved strap / step length).
 */
final class AppSettings: ObservableObject {
    @AppStorage("hp.dark") var dark: Bool = false { willSet { objectWillChange.send() } }
    @AppStorage("hp.lang") var lang: String = "en" { willSet { objectWillChange.send() } }
    @AppStorage("hp.skin") var skinRaw: String = HpSkin.quiet.rawValue { willSet { objectWillChange.send() } }
    @AppStorage("hp.studyMode") var studyMode: Bool = false { willSet { objectWillChange.send() } }
    @AppStorage("hp.stepLength") var stepLengthM: Double = 0 { willSet { objectWillChange.send() } }
    @AppStorage("hp.hrDeviceId") var hrDeviceId: String = "" { willSet { objectWillChange.send() } }
    @AppStorage("hp.hrDeviceName") var hrDeviceName: String = "" { willSet { objectWillChange.send() } }

    var skin: HpSkin {
        get { HpSkin(rawValue: skinRaw) ?? .quiet }
        set { skinRaw = newValue.rawValue }
    }

    var theme: HpColors { skin.colors(dark: dark) }

    /// The shared bilingual string catalog (same object the Android app uses).
    var t: Strings { lang == "bn" ? StringsKt.BnStrings : StringsKt.EnStrings }

    func toggleLang() { lang = (lang == "en") ? "bn" : "en" }
}
