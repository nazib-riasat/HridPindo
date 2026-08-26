import SwiftUI

/*
 The HridPindo beating-heart brand mark — the same 24×24 SVG paths, stroke
 weight, and `hb` double-thump keyframes (1 → 1.14 @12% → 1 @24% → 1.08 @36%
 → 1 over 1.6 s) as the web HeartLogo and the Android ui/HeartLogo.kt port,
 with the ECG line breathing opacity.
 */
struct HeartLogo: View {
    var size: CGFloat = 28
    var beating: Bool = true

    @Environment(\.hp) private var c
    @State private var t: CGFloat = 0

    var body: some View {
        ZStack {
            HeartOutline()
                .stroke(c.accent, style: StrokeStyle(lineWidth: 2.1 * size / 24, lineCap: .round, lineJoin: .round))
            PulseLine()
                .stroke(c.accentInk, style: StrokeStyle(lineWidth: 2.1 * size / 24, lineCap: .round, lineJoin: .round))
                .opacity(beating ? Double(0.55 + 0.45 * sin(t * .pi * 2)) : 1)
        }
        .frame(width: size, height: size)
        .scaleEffect(beating ? heartbeatScale(t) : 1)
        .onAppear {
            guard beating else { return }
            withAnimation(.linear(duration: 1.6).repeatForever(autoreverses: false)) { t = 1 }
        }
    }

    /// The web `hb` keyframes over a 0…1 cycle.
    private func heartbeatScale(_ x: CGFloat) -> CGFloat {
        let p = x.truncatingRemainder(dividingBy: 1)
        switch p {
        case ..<0.12: return 1 + 0.14 * (p / 0.12)
        case ..<0.24: return 1.14 - 0.14 * ((p - 0.12) / 0.12)
        case ..<0.36: return 1 + 0.08 * ((p - 0.24) / 0.12)
        case ..<0.48: return 1.08 - 0.08 * ((p - 0.36) / 0.12)
        default: return 1
        }
    }
}

/// M12 20.5C12 20.5 3.5 15 3.5 8.8 3.5 6 5.6 4 8.1 4c1.7 0 3.1.9 3.9 2.3
/// C12.8 4.9 14.2 4 15.9 4c2.5 0 4.6 2 4.6 4.8 0 6.2-8.5 11.7-8.5 11.7Z
struct HeartOutline: Shape {
    func path(in rect: CGRect) -> Path {
        let s = rect.width / 24
        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: x * s, y: y * s) }
        var p = Path()
        p.move(to: pt(12, 20.5))
        p.addCurve(to: pt(3.5, 8.8), control1: pt(12, 20.5), control2: pt(3.5, 15))
        p.addCurve(to: pt(8.1, 4), control1: pt(3.5, 6), control2: pt(5.6, 4))
        p.addCurve(to: pt(12, 6.3), control1: pt(9.8, 4), control2: pt(11.2, 4.9))
        p.addCurve(to: pt(15.9, 4), control1: pt(12.8, 4.9), control2: pt(14.2, 4))
        p.addCurve(to: pt(20.5, 8.8), control1: pt(18.4, 4), control2: pt(20.5, 6))
        p.addCurve(to: pt(12, 20.5), control1: pt(20.5, 15), control2: pt(12, 20.5))
        p.closeSubpath()
        return p
    }
}

/// M3.9 11.7h3.4l1.5-2.9 2 5.2 1.7-3.5 1.1 2h5
struct PulseLine: Shape {
    func path(in rect: CGRect) -> Path {
        let s = rect.width / 24
        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: x * s, y: y * s) }
        var p = Path()
        p.move(to: pt(3.9, 11.7))
        p.addLine(to: pt(7.3, 11.7))
        p.addLine(to: pt(8.8, 8.8))
        p.addLine(to: pt(10.8, 14.0))
        p.addLine(to: pt(12.5, 10.5))
        p.addLine(to: pt(13.6, 12.5))
        p.addLine(to: pt(18.6, 12.5))
        return p
    }
}

/// "Hrid" (ink) + "Pindo" (accent) wordmark next to the beating heart.
struct HeartBrand: View {
    var logoSize: CGFloat = 26
    @Environment(\.hp) private var c

    var body: some View {
        HStack(spacing: 8) {
            HeartLogo(size: logoSize)
            (Text("Hrid").foregroundColor(c.ink) + Text("Pindo").foregroundColor(c.accent))
                .font(.system(size: logoSize * 0.72, weight: .heavy, design: .default))
                .kerning(-0.5)
        }
    }
}
