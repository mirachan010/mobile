import AVFoundation
import Domain
import SwiftUI

/// The one audio file of a post that plays in its place (#319), in whichever window it is. It keeps its position while
/// it is paused, until another one plays.
@Observable final class AudioPlayback {
    /// The file that plays, or that was paused last.
    private(set) var url: URL?
    private(set) var isPlaying = false
    /// Whether it should sound but waits for its data.
    private(set) var isWaiting = false
    private(set) var didFail = false
    /// Where it is, in seconds.
    private(set) var position: Double = 0
    /// How long it is in seconds, once that is known.
    private(set) var duration: Double?

    /// The post that the reader started it from, until it is stopped: another post with the same file does not stop it.
    @ObservationIgnored private var owner: UUID?
    @ObservationIgnored private let isInCall: () -> Bool
    @ObservationIgnored private let player = AVPlayer()
    @ObservationIgnored private var observations: [NSKeyValueObservation] = []
    @ObservationIgnored private var end: (any NSObjectProtocol)?
    @ObservationIgnored private var clock: Any?
    /// The seeks that have not arrived: the clock still tells the time before them.
    @ObservationIgnored private var seeks = 0

    init(isInCall: @escaping () -> Bool) { self.isInCall = isInCall }

    /// Plays the file at `url` from where it was, or pauses it, for the post `owner`.
    func toggle(_ url: URL, for owner: UUID) {
        if self.url == url, isPlaying {
            pause()
        } else {
            play(url, for: owner)
        }
    }

    private func play(_ url: URL, for owner: UUID) {
        if self.url != url || didFail { load(url) }
        self.owner = owner
        if !isInCall() { MediaSound.prepare(for: .audio) }
        player.play()
        refresh()
    }

    /// Pauses what plays, and gives the audio back to the other apps, which a pause of the reader does not.
    func stop() {
        guard owner != nil else { return }
        owner = nil
        pause()
        if !isInCall() { MediaSound.release() }
    }

    /// Stops the file at `url` when it was started from the post `owner`, whose player leaves the screen.
    func leave(_ url: URL, of owner: UUID) {
        if self.url == url, self.owner == owner { stop() }
    }

    func seek(to seconds: Double) {
        // A player refuses a seek that reports back before its file is ready.
        guard player.currentItem?.status == .readyToPlay else { return }
        position = seconds
        seeks += 1
        let time = CMTime(seconds: seconds, preferredTimescale: 600)
        player.seek(to: time, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            Task { @MainActor in self?.seeks -= 1 }
        }
    }

    /// Where the file at `url` was left, in seconds.
    func position(of url: URL) -> Double { self.url == url ? position : 0 }

    private func pause() {
        player.pause()
        refresh()
    }

    private func load(_ url: URL) {
        let item = AVPlayerItem(url: url)
        self.url = url
        position = 0
        duration = nil
        player.replaceCurrentItem(with: item)
        observe(item)
    }

    private func observe(_ item: AVPlayerItem) {
        // The system pauses the player too: for a call, or when headphones are pulled out.
        observations = [
            player.observe(\.timeControlStatus) { [weak self] _, _ in Task { @MainActor in self?.refresh() } },
            item.observe(\.status) { [weak self] _, _ in Task { @MainActor in self?.refresh() } },
            item.observe(\.duration) { [weak self] _, _ in Task { @MainActor in self?.refresh() } },
        ]
        if let end { NotificationCenter.default.removeObserver(end) }
        end = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.ended() }
        }
        guard clock == nil else { return }
        let interval = CMTime(value: 1, timescale: 4)
        clock = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            MainActor.assumeIsolated {
                guard let self, self.seeks == 0, self.isPlaying, time.isNumeric else { return }
                self.position = time.seconds
            }
        }
    }

    private func ended() {
        seek(to: 0)
        stop()
    }

    private func refresh() {
        let item = player.currentItem
        didFail = item?.status == .failed
        isPlaying = !didFail && player.timeControlStatus != .paused
        isWaiting = !didFail && player.timeControlStatus == .waitingToPlayAtSpecifiedRate
        if let length = item?.duration, length.isNumeric, length.seconds > 0 { duration = length.seconds }
    }
}

extension EnvironmentValues {
    /// Plays the audio files of posts in their place, or nil where they only show.
    @Entry var audioPlayback: AudioPlayback?
}

/// The player of an audio file in its post: play and pause, where it is, how long it is, and the way to the media
/// viewer, which shares the file.
struct AudioCard: View {
    let attachment: MediaAttachment
    let url: URL
    let audio: AudioPlayback
    /// Names the post for `audio`.
    let post: UUID
    var open: (() -> Void)?

    @Environment(\.scenePhase) private var scenePhase
    /// Where the reader's finger holds the slider.
    @State private var held: Double?
    @ScaledMetric(relativeTo: .body) private var buttonSize: CGFloat = 48
    @ScaledMetric(relativeTo: .body) private var hitTarget: CGFloat = 44

    private var isCurrent: Bool { audio.url == url }
    private var isPlaying: Bool { isCurrent && audio.isPlaying }
    private var didFail: Bool { isCurrent && audio.didFail }
    private var duration: Double? { isCurrent ? audio.duration : nil }
    private var position: Double { held ?? audio.position(of: url) }

    var body: some View {
        HStack(spacing: 12) {
            Button {
                audio.toggle(url, for: post)
            } label: {
                playLabel
            }
            .buttonStyle(.plain)
            VStack(alignment: .leading, spacing: 0) {
                title
                    .font(.subheadline)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                    .onTapGesture { audio.toggle(url, for: post) }
                Slider(value: Binding(get: { position }, set: { held = $0 }), in: 0...max(duration ?? 1, position, 0.1))
                {
                    editing in
                    guard !editing, let target = held else { return }
                    audio.seek(to: target)
                    held = nil
                }
                .controlSize(.mini)
                .disabled(duration == nil)
                .slidesInPost()
                HStack {
                    Text(verbatim: Self.time(position))
                    Spacer()
                    if let duration { Text(verbatim: Self.time(duration)) }
                }
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
            }
            if let open {
                Button(action: open) {
                    Image(systemName: "arrow.up.left.and.arrow.down.right")
                        .foregroundStyle(.secondary)
                        .frame(minWidth: hitTarget, minHeight: hitTarget)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(8)
        .background(.fill.tertiary, in: RoundedRectangle(cornerRadius: 12))
        // A tap that misses the controls does not open the post.
        .contentShape(Rectangle())
        .onTapGesture {}
        // The post is one element, with playing among its actions.
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .onScrollVisibilityChange(threshold: 0.05) { if !$0 { audio.leave(url, of: post) } }
        .onDisappear { audio.leave(url, of: post) }
        .onChange(of: scenePhase) { if scenePhase == .background { audio.leave(url, of: post) } }
    }

    private var playLabel: some View {
        ZStack {
            if let preview = attachment.preview {
                MotionImage(url: preview, pixels: 200) { Color.clear }
                    .frame(width: buttonSize, height: buttonSize)
                    .overlay(.black.opacity(0.35))
            } else {
                Rectangle().fill(.tint)
            }
            if isPlaying, audio.isWaiting {
                ProgressView().tint(.white)
            } else {
                Image(systemName: didFail ? "arrow.clockwise" : isPlaying ? "pause.fill" : "play.fill")
                    .font(.title3)
                    .foregroundStyle(.white)
            }
        }
        .frame(width: buttonSize, height: buttonSize)
        .clipShape(RoundedRectangle(cornerRadius: 8))
        .contentShape(Rectangle())
    }

    private var title: Text {
        if didFail { return Text("Could Not Play the Audio") }
        return attachment.description.map { Text(verbatim: $0) } ?? Text("Audio")
    }

    private var label: Text {
        if didFail { return Text("Could Not Play the Audio") }
        return attachment.description.map { Text("\(Text("Audio")): \($0)") } ?? Text("Audio")
    }

    static func time(_ seconds: Double) -> String {
        let length = Duration.seconds(seconds.rounded(.down))
        return length.formatted(.time(pattern: seconds < 3600 ? .minuteSecond : .hourMinuteSecond))
    }
}
