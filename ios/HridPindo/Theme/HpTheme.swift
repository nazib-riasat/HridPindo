import SwiftUI

/*
 Calm-clinical palettes — a 1:1 port of android/.../ui/theme/Color.kt, which
 itself mirrors src/styles/global.css: 3 skins (Daylight teal · Quiet
 periwinkle · Hearth terracotta) × light/dark = the same 6 themes as the web
 and Android apps. Quiet is the default skin. NEVER hardcode hex in screens —
 always go through HpColors (the standing theming rule).
 */
struct HpColors {
    let bg, surface, surfaceAlt, sunk: Color
    let ink, ink2, ink3, border: Color
    let accent, accentSoft, accentInk, onAccent: Color
    let good, goodSoft, warn, warnSoft, alert, alertSoft: Color
}

enum HpSkin: String, CaseIterable {
    case daylight, quiet, hearth

    func colors(dark: Bool) -> HpColors {
        switch (self, dark) {
        case (.daylight, false): return .daylightLight
        case (.daylight, true):  return .daylightDark
        case (.quiet, false):    return .quietLight
        case (.quiet, true):     return .quietDark
        case (.hearth, false):   return .hearthLight
        case (.hearth, true):    return .hearthDark
        }
    }

    /** Swatch color for the Profile skin-switcher dots. */
    var dot: Color { colors(dark: false).accent }
}

private extension Color {
    init(hex: UInt32) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255.0,
            green: Double((hex >> 8) & 0xFF) / 255.0,
            blue: Double(hex & 0xFF) / 255.0,
            opacity: 1.0
        )
    }
}

extension HpColors {
    static let daylightLight = HpColors(
        bg: Color(hex: 0xEEF2F4), surface: Color(hex: 0xFFFFFF), surfaceAlt: Color(hex: 0xF4F8F9), sunk: Color(hex: 0xEAF0F2),
        ink: Color(hex: 0x16252B), ink2: Color(hex: 0x52666E), ink3: Color(hex: 0x8499A0), border: Color(hex: 0xDCE6E9),
        accent: Color(hex: 0x2C8295), accentSoft: Color(hex: 0xE1EEF1), accentInk: Color(hex: 0x1C6072), onAccent: Color(hex: 0xFFFFFF),
        good: Color(hex: 0x2E8A6A), goodSoft: Color(hex: 0xE0F0EA),
        warn: Color(hex: 0xC98A2E), warnSoft: Color(hex: 0xF6EBD8),
        alert: Color(hex: 0xC8584E), alertSoft: Color(hex: 0xF6E4E2)
    )
    static let daylightDark = HpColors(
        bg: Color(hex: 0x0C1417), surface: Color(hex: 0x13201F), surfaceAlt: Color(hex: 0x172726), sunk: Color(hex: 0x0F1B1C),
        ink: Color(hex: 0xE7F0F1), ink2: Color(hex: 0x9CB0B4), ink3: Color(hex: 0x67807F), border: Color(hex: 0x23332F),
        accent: Color(hex: 0x56B7C9), accentSoft: Color(hex: 0x16302E), accentInk: Color(hex: 0x9FE0EB), onAccent: Color(hex: 0x06201F),
        good: Color(hex: 0x5CC79A), goodSoft: Color(hex: 0x142A24),
        warn: Color(hex: 0xE0AE5E), warnSoft: Color(hex: 0x2A2316),
        alert: Color(hex: 0xE08178), alertSoft: Color(hex: 0x2C1A18)
    )
    static let quietLight = HpColors(
        bg: Color(hex: 0xF1F0EE), surface: Color(hex: 0xFBFAF8), surfaceAlt: Color(hex: 0xF4F3F0), sunk: Color(hex: 0xECEAE6),
        ink: Color(hex: 0x211F1C), ink2: Color(hex: 0x605C55), ink3: Color(hex: 0x938E85), border: Color(hex: 0xE2DFD9),
        accent: Color(hex: 0x5B6BB5), accentSoft: Color(hex: 0xE7E8F4), accentInk: Color(hex: 0x414F95), onAccent: Color(hex: 0xFFFFFF),
        good: Color(hex: 0x4F7E5C), goodSoft: Color(hex: 0xE6EEE7),
        warn: Color(hex: 0xB0823A), warnSoft: Color(hex: 0xF1E8D6),
        alert: Color(hex: 0xB65A52), alertSoft: Color(hex: 0xF2E2E0)
    )
    static let quietDark = HpColors(
        bg: Color(hex: 0x15140F), surface: Color(hex: 0x1F1E19), surfaceAlt: Color(hex: 0x26241E), sunk: Color(hex: 0x1A1914),
        ink: Color(hex: 0xEDEAE2), ink2: Color(hex: 0xA6A199), ink3: Color(hex: 0x736E66), border: Color(hex: 0x312E27),
        accent: Color(hex: 0x929DE0), accentSoft: Color(hex: 0x22243A), accentInk: Color(hex: 0xC2C8F2), onAccent: Color(hex: 0x12152B),
        good: Color(hex: 0x7FB089), goodSoft: Color(hex: 0x1C271D),
        warn: Color(hex: 0xD4A862), warnSoft: Color(hex: 0x272015),
        alert: Color(hex: 0xD78981), alertSoft: Color(hex: 0x2A1B19)
    )
    static let hearthLight = HpColors(
        bg: Color(hex: 0xF0E9DF), surface: Color(hex: 0xFBF6EF), surfaceAlt: Color(hex: 0xF4EDE2), sunk: Color(hex: 0xEBE2D5),
        ink: Color(hex: 0x2E2820), ink2: Color(hex: 0x6B6055), ink3: Color(hex: 0x9C9082), border: Color(hex: 0xE4D9C9),
        accent: Color(hex: 0xC06A4E), accentSoft: Color(hex: 0xF3E2DA), accentInk: Color(hex: 0x9A4F36), onAccent: Color(hex: 0xFFFFFF),
        good: Color(hex: 0x6E8A5A), goodSoft: Color(hex: 0xE9EEDF),
        warn: Color(hex: 0xC2913C), warnSoft: Color(hex: 0xF4EAD3),
        alert: Color(hex: 0xBC5848), alertSoft: Color(hex: 0xF4E0DB)
    )
    static let hearthDark = HpColors(
        bg: Color(hex: 0x171108), surface: Color(hex: 0x221B11), surfaceAlt: Color(hex: 0x2A2115), sunk: Color(hex: 0x1C150C),
        ink: Color(hex: 0xEFE7DA), ink2: Color(hex: 0xAC9F8C), ink3: Color(hex: 0x7A6E5C), border: Color(hex: 0x352A1B),
        accent: Color(hex: 0xE08D6E), accentSoft: Color(hex: 0x2E2014), accentInk: Color(hex: 0xF2B79E), onAccent: Color(hex: 0x2A1408),
        good: Color(hex: 0x9DB87F), goodSoft: Color(hex: 0x212818),
        warn: Color(hex: 0xDCAE5C), warnSoft: Color(hex: 0x2A2114),
        alert: Color(hex: 0xE0887A), alertSoft: Color(hex: 0x2C1A14)
    )
}

// Environment plumbing: screens read `@Environment(\.hp) var c` exactly like
// Compose's HpTheme.colors.
private struct HpColorsKey: EnvironmentKey {
    static let defaultValue: HpColors = .quietLight
}

extension EnvironmentValues {
    var hp: HpColors {
        get { self[HpColorsKey.self] }
        set { self[HpColorsKey.self] = newValue }
    }
}
