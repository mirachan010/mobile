// The point of a picture that stays visible where a timeline crops it, from -1 to 1 on each axis, with the middle at 0.
import CoreGraphics
import Foundation

public struct AttachmentFocus: Codable, Hashable, Sendable {
    public var x: Double = 0
    public var y: Double = 0
    public init() {}

    /// The point nearest to the given one that is on the picture.
    public init(x: Double, y: Double) {
        self.x = min(1, max(-1, x))
        self.y = min(1, max(-1, y))
    }

    /// The point at `location` from the top left of the picture as it is shown in `size`.
    public init?(at location: CGPoint, in size: CGSize) {
        guard size.width > 0, size.height > 0 else { return nil }
        self.init(x: location.x / size.width * 2 - 1, y: 1 - location.y / size.height * 2)
    }
}

public enum FocalCrop {
    /// How far a picture `length` long moves from the center of a `window`, so that `focus` (-1 to 1) is as near to
    /// the center as the picture's edges allow.
    public static func offset(length: CGFloat, window: CGFloat, focus: Double) -> CGFloat {
        let spare = max(0, (length - window) / 2)
        return min(spare, max(-spare, -focus * length / 2))
    }
}
