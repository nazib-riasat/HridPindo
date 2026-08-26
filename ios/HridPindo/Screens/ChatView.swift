import SwiftUI
import Shared

/// AI chat — the gemini-chat AGENT (server-side tools, key server-side) with
/// the `{reply, charts}` contract: charts render natively via TrendChartView
/// (shared ChartMath does the layout — identical to web + Android). On-device
/// voice in/out via SpeechIos, no cloud keys (the Android decision).
struct ChatView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    @StateObject private var speech = SpeechIos()
    @State private var messages: [ChatMsg] = []
    @State private var input = ""
    @State private var sending = false
    @State private var speakReplies = false
    @State private var error: String?

    var body: some View {
        let t = settings.t
        VStack(spacing: 0) {
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 10) {
                        Text(t.chatDisclaimer).font(.caption2).foregroundColor(c.ink3)
                        if messages.isEmpty { EmptyCard(text: t.chatEmpty) }
                        ForEach(Array(messages.enumerated()), id: \.offset) { i, m in
                            bubble(m, t).id(i)
                        }
                        if sending { ProgressView().tint(c.accent) }
                        if let error { ErrorBanner(message: error) }
                        Text(t.chatPoweredBy).font(.caption2).foregroundColor(c.ink3)
                            .frame(maxWidth: .infinity, alignment: .center)
                    }
                    .padding(14)
                }
                .onChange(of: messages.count) { _ in
                    withAnimation { proxy.scrollTo(messages.count - 1, anchor: .bottom) }
                }
            }

            Divider().overlay(c.border)
            HStack(spacing: 8) {
                Button {
                    if speech.listening {
                        speech.stopListening()
                    } else {
                        speech.startListening(lang: settings.lang) { input = $0 }
                    }
                } label: {
                    Image(systemName: speech.listening ? "mic.fill" : "mic")
                        .foregroundColor(speech.listening ? c.alert : c.accent)
                }
                TextField(t.chatHint, text: $input, axis: .vertical)
                    .lineLimit(1...4)
                    .padding(.vertical, 9).padding(.horizontal, 12)
                    .background(RoundedRectangle(cornerRadius: 14).fill(c.sunk))
                Button { send() } label: {
                    Image(systemName: "paperplane.fill").foregroundColor(c.accent)
                }
                .disabled(sending || input.trimmingCharacters(in: .whitespaces).isEmpty)
                Toggle("", isOn: $speakReplies).labelsHidden().tint(c.accent)
                    .accessibilityLabel(t.speakResponses)
            }
            .padding(10)
            .background(c.surface)
        }
        .background(c.bg)
        .task { await loadHistory() }
    }

    @ViewBuilder
    private func bubble(_ m: ChatMsg, _ t: Strings) -> some View {
        let isUser = m.role == "user"
        VStack(alignment: .leading, spacing: 6) {
            if !isUser {
                HStack(spacing: 6) {
                    HeartLogo(size: 16, beating: false)
                    Text("HridPindo AI").font(.caption).fontWeight(.bold).foregroundColor(c.accentInk)
                }
            }
            Text(m.content).font(.subheadline)
                .foregroundColor(isUser ? c.onAccent : c.ink)
            ForEach(Array((m.charts as? [ChartSpec] ?? []).enumerated()), id: \.offset) { _, spec in
                TrendChartView(spec: spec)
            }
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 16)
                .fill(isUser ? c.accent : c.surface)
        )
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(isUser ? Color.clear : c.border, lineWidth: 1))
        .frame(maxWidth: .infinity, alignment: isUser ? .trailing : .leading)
    }

    private func send() {
        let text = input.trimmingCharacters(in: .whitespaces)
        guard !text.isEmpty, !sending else { return }
        input = ""
        error = nil
        let userMsg = ChatMsg(role: "user", content: text, charts: [])
        messages.append(userMsg)
        sending = true
        Task {
            do {
                try await PatientRepo.shared.saveChatMessage(role: "user", message: text)
                let resp = try await PatientRepo.shared.chat(messages: messages, lang: settings.lang)
                let reply = ChatMsg(role: "assistant", content: resp.reply, charts: resp.charts)
                messages.append(reply)
                try await PatientRepo.shared.saveChatMessage(role: "assistant", message: resp.reply)
                if speakReplies { speech.speak(resp.reply, lang: settings.lang) }
            } catch {
                self.error = error.localizedDescription
            }
            sending = false
        }
    }

    private func loadHistory() async {
        messages = (try? await PatientRepo.shared.chatHistory(limit: 50)) ?? []
    }
}

/// Native render of the agent's ChartSpec — layout math from the SHARED
/// ChartMath (1:1 with web chartMath.js and Android TrendChart.kt).
struct TrendChartView: View {
    let spec: ChartSpec
    @Environment(\.hp) private var c

    var body: some View {
        let series = spec.series.filter { !$0.points.isEmpty }
        if series.isEmpty {
            EmptyView()
        } else {
            VStack(alignment: .leading, spacing: 4) {
                (Text(spec.title).fontWeight(.bold) +
                 Text(spec.y_label.map { "  (\($0))" } ?? "").font(.caption2).foregroundColor(c.ink3))
                    .font(.footnote).foregroundColor(c.ink)
                chartCanvas(series)
                    .frame(height: 180)
            }
            .padding(10)
            .background(RoundedRectangle(cornerRadius: 12).fill(c.surface))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(c.border, lineWidth: 1))
        }
    }

    private func chartCanvas(_ series: [ChartSeries]) -> some View {
        let labels = ChartMath.shared.unionXLabels(series: series)
        let xIndex = Dictionary(uniqueKeysWithValues: labels.enumerated().map { ($1, $0) })
        let allY = series.flatMap { $0.points.map { $0.y } }
        var yMin = allY.min() ?? 0
        let yMax = allY.max() ?? 1
        if spec.type == "bar" { yMin = min(0, yMin) }
        let ticks = ChartMath.shared.niceTicks(minIn: yMin, maxIn: yMax, count: 4).map { $0.doubleValue }
        let lo = ticks.first ?? 0
        let hi = ticks.last ?? 1
        let rng = hi - lo == 0 ? 1 : hi - lo
        let palette: [Color] = [c.accent, c.alert, c.warn, c.good, c.accentInk]

        return Canvas { ctx, size in
            let padL: CGFloat = 34, padR: CGFloat = 6, padT: CGFloat = 6, padB: CGFloat = 22
            let plotW = size.width - padL - padR
            let plotH = size.height - padT - padB
            let n = labels.count
            func yPos(_ v: Double) -> CGFloat { padT + plotH - CGFloat((v - lo) / rng) * plotH }
            func xPos(_ i: Int) -> CGFloat {
                n <= 1 ? padL + plotW / 2 : padL + CGFloat(i) / CGFloat(n - 1) * plotW
            }

            // gridlines + y labels
            for tval in ticks {
                let y = yPos(tval)
                ctx.stroke(Path { $0.move(to: CGPoint(x: padL, y: y)); $0.addLine(to: CGPoint(x: size.width - padR, y: y)) },
                           with: .color(c.border), lineWidth: 1)
                ctx.draw(
                    Text(ChartMath.shared.yLabel(v: tval)).font(.system(size: 8)).foregroundColor(c.ink3),
                    at: CGPoint(x: padL - 4, y: y), anchor: .trailing
                )
            }
            // x labels
            for iNum in ChartMath.shared.xTickIndices(n: Int32(n), maxTicks: 5) {
                let i = Int(truncating: iNum)
                ctx.draw(
                    Text(ChartMath.shared.shortLabel(x: labels[i])).font(.system(size: 8)).foregroundColor(c.ink3),
                    at: CGPoint(x: xPos(i), y: size.height - 8), anchor: .center
                )
            }
            // series
            for (si, s) in series.enumerated() {
                let color = palette[si % palette.count]
                let pts: [(Int, Double)] = s.points.compactMap { p in
                    xIndex[p.x].map { ($0, p.y) }
                }
                if spec.type == "bar" {
                    let slotW = plotW / CGFloat(max(n, 1))
                    let barW = max(2, slotW * 0.72 / CGFloat(series.count))
                    for (i, y) in pts {
                        let x = xPos(i) - slotW * 0.36 + CGFloat(si) * barW
                        let y0 = yPos(max(0, lo)), y1 = yPos(y)
                        ctx.fill(
                            Path(roundedRect: CGRect(x: x, y: min(y0, y1), width: barW - 1, height: max(1.5, abs(y0 - y1))), cornerRadius: 2),
                            with: .color(color.opacity(0.85))
                        )
                    }
                } else {
                    var path = Path()
                    for (j, (i, y)) in pts.enumerated() {
                        let pt = CGPoint(x: xPos(i), y: yPos(y))
                        if j == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
                    }
                    ctx.stroke(path, with: .color(color), style: StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round))
                    if pts.count <= 40 {
                        for (i, y) in pts {
                            ctx.fill(Path(ellipseIn: CGRect(x: xPos(i) - 3, y: yPos(y) - 3, width: 6, height: 6)), with: .color(color))
                        }
                    }
                }
            }
        }
    }
}
