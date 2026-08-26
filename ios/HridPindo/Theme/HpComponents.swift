import SwiftUI

/*
 The iOS component kit — SwiftUI ports of android/.../ui/Components.kt
 (HpCard, HpButton, HpOutlineButton, HpTextField, IconChip, SectionTitle,
 badges, ActionCard) so every screen composes from the same calm-clinical
 pieces as Android and the web.
 */

struct HpCard<Content: View>: View {
    @Environment(\.hp) private var c
    var pad: CGFloat = 16
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 0) { content }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(pad)
            .background(RoundedRectangle(cornerRadius: 16).fill(c.surface))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(c.border, lineWidth: 1))
    }
}

struct HpButton: View {
    @Environment(\.hp) private var c
    let label: String
    var loading: Bool = false
    var full: Bool = true
    let action: () -> Void

    var body: some View {
        Button(action: { if !loading { action() } }) {
            HStack(spacing: 8) {
                if loading { ProgressView().tint(c.onAccent) }
                Text(label).fontWeight(.bold)
            }
            .frame(maxWidth: full ? .infinity : nil)
            .padding(.vertical, 13)
            .padding(.horizontal, 18)
            .background(Capsule().fill(c.accent))
            .foregroundColor(c.onAccent)
        }
        .buttonStyle(.plain)
    }
}

struct HpOutlineButton: View {
    @Environment(\.hp) private var c
    let label: String
    var full: Bool = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .fontWeight(.bold)
                .frame(maxWidth: full ? .infinity : nil)
                .padding(.vertical, 12)
                .padding(.horizontal, 18)
                .overlay(Capsule().stroke(c.accent, lineWidth: 1.5))
                .foregroundColor(c.accent)
        }
        .buttonStyle(.plain)
    }
}

struct HpTextField: View {
    @Environment(\.hp) private var c
    let label: String
    @Binding var text: String
    var keyboard: UIKeyboardType = .default
    var secure: Bool = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).font(.caption).fontWeight(.semibold).foregroundColor(c.ink3)
            Group {
                if secure { SecureField("", text: $text) } else { TextField("", text: $text) }
            }
            .keyboardType(keyboard)
            .autocorrectionDisabled()
            .textInputAutocapitalization(.never)
            .padding(.vertical, 11)
            .padding(.horizontal, 13)
            .background(RoundedRectangle(cornerRadius: 12).fill(c.sunk))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(c.border, lineWidth: 1))
            .foregroundColor(c.ink)
        }
    }
}

struct IconChip: View {
    @Environment(\.hp) private var c
    let system: String
    var size: CGFloat = 42

    var body: some View {
        Image(systemName: system)
            .font(.system(size: size * 0.45, weight: .semibold))
            .foregroundColor(c.accentInk)
            .frame(width: size, height: size)
            .background(RoundedRectangle(cornerRadius: 13).fill(c.accentSoft))
    }
}

struct SectionTitle: View {
    @Environment(\.hp) private var c
    let text: String

    var body: some View {
        Text(text.uppercased())
            .font(.caption2).fontWeight(.bold)
            .kerning(0.4)
            .foregroundColor(c.ink3)
    }
}

struct HpBadge: View {
    @Environment(\.hp) private var c
    let text: String
    var tone: Tone = .accent
    enum Tone { case accent, good, warn, alert, neutral }

    var body: some View {
        let (fg, bg): (Color, Color) = {
            switch tone {
            case .accent: return (c.accentInk, c.accentSoft)
            case .good: return (c.good, c.goodSoft)
            case .warn: return (c.warn, c.warnSoft)
            case .alert: return (c.alert, c.alertSoft)
            case .neutral: return (c.ink2, c.sunk)
            }
        }()
        Text(text)
            .font(.caption2).fontWeight(.bold)
            .padding(.vertical, 4).padding(.horizontal, 9)
            .background(Capsule().fill(bg))
            .foregroundColor(fg)
    }
}

/// Icon-chip + title + subtitle + chevron row (Exercise/Vitals entry cards).
struct ActionCard: View {
    @Environment(\.hp) private var c
    let system: String
    let title: String
    let subtitle: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                IconChip(system: system)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).fontWeight(.bold).foregroundColor(c.ink)
                    Text(subtitle).font(.caption).foregroundColor(c.ink3).lineLimit(2)
                }
                Spacer()
                Image(systemName: "chevron.right").foregroundColor(c.ink3)
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 16).fill(c.surface))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(c.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

struct ErrorBanner: View {
    @Environment(\.hp) private var c
    let message: String

    var body: some View {
        Text(message)
            .font(.footnote)
            .foregroundColor(c.alert)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 12).fill(c.alertSoft))
    }
}

struct EmptyCard: View {
    @Environment(\.hp) private var c
    let text: String

    var body: some View {
        HpCard {
            Text(text).font(.footnote).foregroundColor(c.ink3)
                .frame(maxWidth: .infinity, alignment: .center)
                .padding(.vertical, 8)
        }
    }
}
