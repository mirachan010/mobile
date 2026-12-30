import AVFoundation
import Domain

/// The audio session while media play. A voice chat owns the session: nobody calls this during one.
enum MediaSound {
    /// Lets a video or an audio file sound even when the Ring/Silent switch is set to silent, before it plays. A gifv
    /// and an image leave the audio of the other apps alone.
    static func prepare(for kind: MediaKind) {
        switch kind {
        case .video: set(.playback, .moviePlayback)
        case .audio: set(.playback, .default)
        case .image, .gifv, .unknown: set(.ambient, .default)
        }
    }

    /// Gives the audio back to the other apps, once what played is paused.
    static func release() {
        let session = AVAudioSession.sharedInstance()
        guard session.category == .playback else { return }
        try? session.setActive(false, options: .notifyOthersOnDeactivation)
        set(.ambient, .default)
    }

    private static func set(_ category: AVAudioSession.Category, _ mode: AVAudioSession.Mode) {
        let session = AVAudioSession.sharedInstance()
        guard session.category != category || session.mode != mode else { return }
        try? session.setCategory(category, mode: mode)
    }
}
