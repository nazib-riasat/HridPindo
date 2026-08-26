import SwiftUI
import Shared

/*
 Video consultation — Agora iOS SDK, the SAME channel/token contract as the
 web doctor and the Android app: channel `consult-<consultationId>`, uid =
 users.id, token + appId minted by the agora-token Edge Function (no Agora
 creds in the app).

 The Agora SDK arrives via Swift Package Manager (AgoraRtcEngine_iOS — the
 project references it; first build fetches it). The #if canImport guard
 keeps the app compiling even if the package is removed.
 */
#if canImport(AgoraRtcKit)
import AgoraRtcKit

struct VideoCallView: View {
    let consultationId: Int
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c
    @Environment(\.dismiss) private var dismiss
    @StateObject private var call = CallEngine()

    var body: some View {
        let t = settings.t
        ZStack {
            Color.black.ignoresSafeArea()
            if call.remoteUid != nil {
                AgoraVideoCanvas(engine: call.engine, uid: call.remoteUid, local: false)
                    .ignoresSafeArea()
            } else {
                Text(call.joined ? t.videoWaiting : t.videoConnecting)
                    .foregroundColor(.white)
            }
            VStack {
                HStack {
                    Spacer()
                    AgoraVideoCanvas(engine: call.engine, uid: nil, local: true)
                        .frame(width: 110, height: 150)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .padding()
                }
                Spacer()
                HStack(spacing: 24) {
                    controlButton(call.muted ? "mic.slash.fill" : "mic.fill") { call.toggleMute() }
                    Button {
                        call.leave()
                        dismiss()
                    } label: {
                        Image(systemName: "phone.down.fill")
                            .font(.title2).foregroundColor(.white)
                            .frame(width: 64, height: 64)
                            .background(Circle().fill(Color.red))
                    }
                    controlButton(call.cameraOff ? "video.slash.fill" : "video.fill") { call.toggleCamera() }
                }
                .padding(.bottom, 40)
            }
        }
        .task { await call.join(consultationId: consultationId) }
        .onDisappear { call.leave() }
    }

    private func controlButton(_ icon: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.title3).foregroundColor(.white)
                .frame(width: 52, height: 52)
                .background(Circle().fill(Color.white.opacity(0.2)))
        }
    }
}

@MainActor
final class CallEngine: NSObject, ObservableObject, AgoraRtcEngineDelegate {
    @Published var joined = false
    @Published var remoteUid: UInt?
    @Published var muted = false
    @Published var cameraOff = false

    private(set) var engine: AgoraRtcEngineKit?

    func join(consultationId: Int) async {
        do {
            guard let uid = try await PatientRepo.shared.appUserId() else { return }
            let channel = "consult-\(consultationId)"
            let resp = try await PatientRepo.shared.agoraToken(channel: channel, uid: uid.int32Value)
            guard let appId = resp.appId, let token = resp.token else { return }

            let eng = AgoraRtcEngineKit.sharedEngine(withAppId: appId, delegate: self)
            engine = eng
            eng.setChannelProfile(.communication)
            eng.enableVideo()
            eng.startPreview()
            eng.joinChannel(byToken: token, channelId: channel, info: nil, uid: UInt(truncating: uid)) { [weak self] _, _, _ in
                Task { @MainActor in self?.joined = true }
            }
        } catch {
            // Token fetch failed — the screen stays on "connecting"; back exits.
        }
    }

    func toggleMute() {
        muted.toggle()
        engine?.muteLocalAudioStream(muted)
    }

    func toggleCamera() {
        cameraOff.toggle()
        engine?.muteLocalVideoStream(cameraOff)
    }

    func leave() {
        engine?.leaveChannel(nil)
        AgoraRtcEngineKit.destroy()
        engine = nil
        joined = false
        remoteUid = nil
    }

    nonisolated func rtcEngine(_ engine: AgoraRtcEngineKit, didJoinedOfUid uid: UInt, elapsed: Int) {
        Task { @MainActor in self.remoteUid = uid }
    }

    nonisolated func rtcEngine(_ engine: AgoraRtcEngineKit, didOfflineOfUid uid: UInt, reason: AgoraUserOfflineReason) {
        Task { @MainActor in if self.remoteUid == uid { self.remoteUid = nil } }
    }

    nonisolated func rtcEngine(_ engine: AgoraRtcEngineKit, tokenPrivilegeWillExpire token: String) {
        // Long calls: refresh via the Edge Function (same as web/Android).
    }
}

struct AgoraVideoCanvas: UIViewRepresentable {
    let engine: AgoraRtcEngineKit?
    let uid: UInt?
    let local: Bool

    func makeUIView(context: Context) -> UIView { UIView() }

    func updateUIView(_ view: UIView, context: Context) {
        guard let engine else { return }
        let canvas = AgoraRtcVideoCanvas()
        canvas.view = view
        canvas.renderMode = .hidden
        if local {
            canvas.uid = 0
            engine.setupLocalVideo(canvas)
        } else if let uid {
            canvas.uid = uid
            engine.setupRemoteVideo(canvas)
        }
    }
}

#else

/// Placeholder when the Agora package hasn't been added yet — everything else
/// in the app still builds and runs.
struct VideoCallView: View {
    let consultationId: Int
    @EnvironmentObject var settings: AppSettings
    @Environment(\.hp) private var c

    var body: some View {
        VStack(spacing: 10) {
            Image(systemName: "video.slash").font(.largeTitle).foregroundColor(c.ink3)
            Text("Add the AgoraRtcEngine_iOS Swift package to enable video calls.")
                .font(.footnote).foregroundColor(c.ink2).multilineTextAlignment(.center)
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(c.bg)
    }
}
#endif
