import SwiftUI
import Shared
import UniformTypeIdentifiers

/// Medical records — list, signed-URL viewing (private bucket), and upload
/// via the SAME storage path/insert contract as web + Android
/// (medical-reports/<pid>/<ts>-<name>; the shared repo handles both).
struct RecordsView: View {
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    @State private var records: [MedicalRecord] = []
    @State private var importing = false
    @State private var uploading = false
    @State private var error: String?
    @State private var viewUrl: URL?

    var body: some View {
        let t = settings.t
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text(t.navRecords).font(.title2).fontWeight(.heavy).foregroundColor(c.ink)
                HpButton(label: uploading ? t.uploadingLabel : t.uploadDoc, loading: uploading) { importing = true }
                if let error { ErrorBanner(message: error) }
                if records.isEmpty { EmptyCard(text: t.noRecords) }
                ForEach(records, id: \.id) { r in
                    Button { open(r) } label: {
                        HpCard {
                            HStack(spacing: 12) {
                                IconChip(system: "doc.text")
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(r.file_name ?? "—").fontWeight(.bold).foregroundColor(c.ink).lineLimit(1)
                                    Text("\(r.record_type ?? r.file_type ?? "—") · \(localDate(r.uploaded_at))")
                                        .font(.caption).foregroundColor(c.ink3)
                                }
                                Spacer()
                                if r.ai_parsed == true { HpBadge(text: t.parsed, tone: .accent) }
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(16)
        }
        .background(c.bg)
        .task { await load() }
        .refreshable { await load() }
        .fileImporter(
            isPresented: $importing,
            allowedContentTypes: [.pdf, .image],
            allowsMultipleSelection: false
        ) { result in
            if case let .success(urls) = result, let url = urls.first { upload(url) }
        }
        .sheet(item: $viewUrl) { url in
            SafariSheet(url: url)
        }
    }

    private func upload(_ url: URL) {
        error = nil
        uploading = true
        Task {
            defer { uploading = false }
            do {
                guard url.startAccessingSecurityScopedResource() else { throw HpError.notSignedIn }
                defer { url.stopAccessingSecurityScopedResource() }
                let data = try Data(contentsOf: url)
                guard data.count <= 10 * 1024 * 1024 else {
                    throw NSError(domain: "hp", code: 1, userInfo: [NSLocalizedDescriptionKey: settings.t.uploadFailed])
                }
                let mime = UTType(filenameExtension: url.pathExtension)?.preferredMIMEType
                try await IosUpload.shared.uploadMedicalRecord(
                    fileName: url.lastPathComponent,
                    mimeType: mime,
                    data: data as NSData
                )
                await load()
            } catch {
                self.error = error.localizedDescription
            }
        }
    }

    private func open(_ r: MedicalRecord) {
        Task {
            if let path = r.file_url,
               let signed = try? await PatientRepo.shared.signedRecordUrl(fileUrl: path, expiresInSec: 3600),
               let url = URL(string: signed) {
                viewUrl = url
            }
        }
    }

    private func load() async {
        records = (try? await PatientRepo.shared.medicalRecords()) ?? []
    }
}

extension URL: Identifiable {
    public var id: String { absoluteString }
}

import SafariServices

struct SafariSheet: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> SFSafariViewController { SFSafariViewController(url: url) }
    func updateUIViewController(_ vc: SFSafariViewController, context: Context) {}
}
