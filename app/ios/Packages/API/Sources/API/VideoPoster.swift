import AVFoundation
import Foundation
import ImageIO
import Synchronization
import UniformTypeIdentifiers

/// The still that a video shows before it plays, which the client sends with the upload.
enum VideoPoster {
    /// A larger poster is left out, so that a staged upload can find its file without reading far.
    static let maximumBytes = 4 * 1024 * 1024
    /// The longest side in pixels.
    private static let side: CGFloat = 1920

    /// The first frame of `file`, upright, as a JPEG, or nil when this device cannot read the video. It waits for the
    /// frame, since the share sheet's file is gone once the callback that gave it returns.
    static func jpeg(of file: URL, mimeType: String) -> Data? {
        let asset = AVURLAsset(url: file, options: [AVURLAssetOverrideMIMETypeKey: mimeType])
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.maximumSize = CGSize(width: side, height: side)
        let frame = Mutex<CGImage?>(nil)
        let finished = DispatchSemaphore(value: 0)
        generator.generateCGImageAsynchronously(for: .zero) { image, _, _ in
            frame.withLock { $0 = image }
            finished.signal()
        }
        guard finished.wait(timeout: .now() + 10) == .success else {
            generator.cancelAllCGImageGeneration()
            return nil
        }
        guard let image = frame.withLock({ $0 }), let data = encode(image), data.count <= maximumBytes else {
            return nil
        }
        return data
    }

    private static func encode(_ image: CGImage) -> Data? {
        let data = NSMutableData()
        guard
            let destination = CGImageDestinationCreateWithData(data, UTType.jpeg.identifier as CFString, 1, nil)
        else { return nil }
        let options = [kCGImageDestinationLossyCompressionQuality: 0.85] as CFDictionary
        CGImageDestinationAddImage(destination, image, options)
        return CGImageDestinationFinalize(destination) ? data as Data : nil
    }
}
