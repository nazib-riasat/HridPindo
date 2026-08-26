import Foundation
import Shared

/*
 iOS strap-session recorder — the sibling of android/.../data/ble/HrRecorder.
 Samples accumulate in memory with running stats from the SHARED
 HrSessionStats; at close the session uploads through SwiftBridge's
 idempotent upserts (client-UUID session + (session,seq) samples — retries
 can never double-insert). Offline-first: a failed upload is persisted to
 Documents/pending_hr/ as JSON and retried on the next app start (v1 of the
 Android SQLite buffer; same zero-loss goal).
 */
final class HrSessionIos: ObservableObject {
    struct Sample: Codable {
        let seq: Int
        let tMs: Int64
        let hr: Int
        let rrJoined: String
    }

    struct Pending: Codable {
        let id: String
        let patientId: Int
        let context: String
        let deviceName: String?
        let startedMs: Int64
        let endedMs: Int64
        let hrMin: Int?
        let hrAvg: Double?
        let hrMax: Int?
        let rrCount: Int
        let hrPeak: Int?
        let hrr1Min: Int?
        let targetLow: Int?
        let targetHigh: Int?
        let inZoneSec: Int?
        let notes: String?
        let samples: [Sample]
    }

    private(set) var id = UUID().uuidString.lowercased()
    private(set) var startedMs: Int64 = 0
    private var samples: [Sample] = []
    private var stats: HrSessionStats!
    private var targetLow: Int?
    private var targetHigh: Int?
    private var context = "exercise"

    @Published private(set) var recording = false

    func start(context: String, targetLow: Int?, targetHigh: Int?) {
        id = UUID().uuidString.lowercased()
        self.context = context
        self.targetLow = targetLow
        self.targetHigh = targetHigh
        stats = HrSessionStats(
            targetLow: targetLow.map { KotlinInt(int: Int32($0)) },
            targetHigh: targetHigh.map { KotlinInt(int: Int32($0)) }
        )
        samples = []
        startedMs = Int64(Date().timeIntervalSince1970 * 1000)
        recording = true
    }

    func add(tMs: Int64, m: HrMeasurement) {
        guard recording else { return }
        let rr = m.rrMs as? [KotlinDouble] ?? []
        stats.add(tMs: tMs, hr: m.hr, rrCountInSample: Int32(rr.count))
        samples.append(Sample(
            seq: samples.count,
            tMs: tMs,
            hr: Int(m.hr),
            rrJoined: rr.map { String(format: "%.1f", $0.doubleValue) }.joined(separator: ";")
        ))
    }

    var summary: HrSessionStats.Summary? { recording ? stats.summary() : nil }
    var peakHr: Int? { stats?.currentMax?.intValue }

    /// Close + upload (or park for retry). Returns the summary for the UI.
    func stop(patientId: Int, deviceName: String?, hrr1Min: Int?, notes: String?) async -> HrSessionStats.Summary? {
        guard recording else { return nil }
        recording = false
        let sum = stats.summary()
        let pending = Pending(
            id: id, patientId: patientId, context: context, deviceName: deviceName,
            startedMs: startedMs, endedMs: Int64(Date().timeIntervalSince1970 * 1000),
            hrMin: sum.min?.intValue, hrAvg: sum.avg?.doubleValue, hrMax: sum.max?.intValue,
            rrCount: Int(sum.rrCount), hrPeak: sum.max?.intValue, hrr1Min: hrr1Min,
            targetLow: targetLow, targetHigh: targetHigh,
            inZoneSec: targetLow != nil ? Int(sum.inZoneSec) : nil,
            notes: notes, samples: samples
        )
        do {
            try await Self.upload(pending)
        } catch {
            Self.park(pending)
        }
        return sum
    }

    // MARK: offline-first parking

    private static var pendingDir: URL {
        let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("pending_hr", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private static func park(_ p: Pending) {
        let url = pendingDir.appendingPathComponent("\(p.id).json")
        try? JSONEncoder().encode(p).write(to: url)
    }

    private static func upload(_ p: Pending) async throws {
        try await SwiftBridge.shared.uploadHrSession(
            id: p.id, patientId: Int32(p.patientId), context: p.context, deviceName: p.deviceName,
            startedAtMs: p.startedMs, endedAtMs: p.endedMs, sampleCount: Int32(p.samples.count),
            hrMin: p.hrMin.map { KotlinInt(int: Int32($0)) },
            hrAvg: p.hrAvg.map { KotlinDouble(double: $0) },
            hrMax: p.hrMax.map { KotlinInt(int: Int32($0)) },
            rrCount: Int32(p.rrCount),
            hrPeak: p.hrPeak.map { KotlinInt(int: Int32($0)) },
            hrr1Min: p.hrr1Min.map { KotlinInt(int: Int32($0)) },
            targetLow: p.targetLow.map { KotlinInt(int: Int32($0)) },
            targetHigh: p.targetHigh.map { KotlinInt(int: Int32($0)) },
            inZoneSec: p.inZoneSec.map { KotlinInt(int: Int32($0)) },
            notes: p.notes
        )
        // 500-row batches, same as HrSyncWorker.
        for chunk in stride(from: 0, to: p.samples.count, by: 500) {
            let batch = Array(p.samples[chunk..<min(chunk + 500, p.samples.count)])
            try await SwiftBridge.shared.uploadHrSampleBatch(
                sessionId: p.id,
                seqs: batch.map { KotlinInt(int: Int32($0.seq)) },
                tMs: batch.map { KotlinLong(value: $0.tMs) },
                hrs: batch.map { KotlinInt(int: Int32($0.hr)) },
                rrJoined: batch.map { $0.rrJoined }
            )
        }
    }

    /// Drain parked sessions (call on app start / foreground with connectivity).
    static func retryPending() async {
        guard let files = try? FileManager.default.contentsOfDirectory(at: pendingDir, includingPropertiesForKeys: nil) else { return }
        for url in files where url.pathExtension == "json" {
            guard let data = try? Data(contentsOf: url),
                  let p = try? JSONDecoder().decode(Pending.self, from: data) else { continue }
            if (try? await upload(p)) != nil {
                try? FileManager.default.removeItem(at: url)
            }
        }
    }
}
