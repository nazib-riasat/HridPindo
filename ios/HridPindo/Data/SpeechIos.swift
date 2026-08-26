import AVFoundation
import Foundation
import Speech

/*
 On-device voice — the iOS sibling of android/.../data/TtsSpeaker.kt +
 RecognizerIntent: AVSpeechSynthesizer for "speak responses" and
 SFSpeechRecognizer for mic input, bn-BD with en-US fallback. Deliberately
 NO cloud keys on the client (the same decision as Android).
 */
final class SpeechIos: NSObject, ObservableObject {
    private let synth = AVSpeechSynthesizer()
    private var recognizer: SFSpeechRecognizer?
    private let audioEngine = AVAudioEngine()
    private var recognitionTask: SFSpeechRecognitionTask?
    private var request: SFSpeechAudioBufferRecognitionRequest?

    @Published var listening = false

    func speak(_ text: String, lang: String) {
        let utter = AVSpeechUtterance(string: text)
        let voiceLang = lang == "bn" ? "bn-BD" : "en-US"
        utter.voice = AVSpeechSynthesisVoice(language: voiceLang)
            ?? AVSpeechSynthesisVoice(language: lang == "bn" ? "bn-IN" : "en-US")
        synth.speak(utter)
    }

    func stopSpeaking() { synth.stopSpeaking(at: .immediate) }

    /// One-shot dictation; partial + final transcripts via [onText].
    func startListening(lang: String, onText: @escaping (String) -> Void) {
        SFSpeechRecognizer.requestAuthorization { [weak self] status in
            DispatchQueue.main.async {
                guard status == .authorized, let self else { return }
                self.beginRecognition(lang: lang, onText: onText)
            }
        }
    }

    private func beginRecognition(lang: String, onText: @escaping (String) -> Void) {
        stopListening()
        let locale = Locale(identifier: lang == "bn" ? "bn-BD" : "en-US")
        recognizer = SFSpeechRecognizer(locale: locale) ?? SFSpeechRecognizer(locale: Locale(identifier: "en-US"))
        guard let recognizer, recognizer.isAvailable else { return }

        let req = SFSpeechAudioBufferRecognitionRequest()
        req.shouldReportPartialResults = true
        request = req

        let node = audioEngine.inputNode
        let format = node.outputFormat(forBus: 0)
        node.installTap(onBus: 0, bufferSize: 1024, format: format) { buffer, _ in
            req.append(buffer)
        }
        audioEngine.prepare()
        try? audioEngine.start()
        listening = true

        recognitionTask = recognizer.recognitionTask(with: req) { [weak self] result, error in
            if let result { onText(result.bestTranscription.formattedString) }
            if error != nil || (result?.isFinal ?? false) {
                DispatchQueue.main.async { self?.stopListening() }
            }
        }
    }

    func stopListening() {
        audioEngine.stop()
        audioEngine.inputNode.removeTap(onBus: 0)
        request?.endAudio()
        recognitionTask?.cancel()
        recognitionTask = nil
        request = nil
        listening = false
    }
}
