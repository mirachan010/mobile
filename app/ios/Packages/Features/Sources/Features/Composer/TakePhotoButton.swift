import AVFoundation
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// The system camera returns a confirmed still. Nothing is saved to the photo library.
struct TakePhotoButton: View {
    let usePhoto: (Data) -> Void
    @State private var requested = false

    var body: some View {
        if TakesPhoto.isAvailable {
            Button("Take Photo", systemImage: "camera") { requested = true }
                .disabled(requested)
                .modifier(TakesPhoto(isRequested: $requested, usePhoto: usePhoto))
        }
    }
}

/// Opens the camera over the view once a photo is requested, with the permission it needs.
struct TakesPhoto: ViewModifier {
    @Binding var isRequested: Bool
    let usePhoto: (Data) -> Void
    @State private var presenting = false
    @State private var captured: UIImage?
    @State private var denied = false
    @State private var failed = false

    static var isAvailable: Bool {
        UIImagePickerController.isSourceTypeAvailable(.camera)
            && UIImagePickerController.availableMediaTypes(for: .camera)?.contains(UTType.image.identifier) == true
    }

    func body(content: Content) -> some View {
        content
            .onChange(of: isRequested) { if isRequested { open() } }
            .fullScreenCover(isPresented: $presenting, onDismiss: finish) {
                StillCamera { image in
                    captured = image
                    presenting = false
                }
                .ignoresSafeArea()
            }
            .alert("Camera Access Unavailable", isPresented: $denied) {
                if AVCaptureDevice.authorizationStatus(for: .video) == .denied {
                    Button("Open Settings") {
                        if let url = URL(string: UIApplication.openSettingsURLString) {
                            UIApplication.shared.open(url)
                        }
                    }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Allow camera access in Settings or choose an existing photo.")
            }
            .alert("Could Not Capture Photo", isPresented: $failed) { Button("OK") {} }
    }

    private func open() {
        Task {
            defer { isRequested = false }
            var status = AVCaptureDevice.authorizationStatus(for: .video)
            if status == .notDetermined {
                _ = await AVCaptureDevice.requestAccess(for: .video)
                status = AVCaptureDevice.authorizationStatus(for: .video)
            }
            guard status == .authorized else {
                denied = true
                return
            }
            if Self.isAvailable { presenting = true } else { failed = true }
        }
    }

    private func finish() {
        guard let image = captured else { return }
        captured = nil
        guard let data = image.jpegData(compressionQuality: 0.9) else {
            failed = true
            return
        }
        usePhoto(data)
    }
}

private struct StillCamera: UIViewControllerRepresentable {
    let finish: (UIImage?) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(finish: finish) }

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.mediaTypes = [UTType.image.identifier]
        picker.cameraCaptureMode = .photo
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ picker: UIImagePickerController, context: Context) {}

    @MainActor final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        private let finish: (UIImage?) -> Void

        init(finish: @escaping (UIImage?) -> Void) { self.finish = finish }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { finish(nil) }

        func imagePickerController(
            _ picker: UIImagePickerController,
            didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]
        ) {
            finish(info[.originalImage] as? UIImage)
        }
    }
}
