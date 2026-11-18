import AppKit
import CoreImage
import CoreGraphics
import CoreMedia
import CoreVideo
import ScreenCaptureKit

struct MirroredWindow: Identifiable {
    let id: CGWindowID
    let title: String
    let applicationName: String
    fileprivate let window: SCWindow

    var displayTitle: String {
        "\(applicationName) — \(title)"
    }
}

final class ScreenCaptureController: NSObject, ObservableObject, SCStreamOutput, SCStreamDelegate, @unchecked Sendable {
    @Published private(set) var windows: [MirroredWindow] = []
    @Published private(set) var isCapturing = false
    @Published private(set) var previewImage: NSImage?
    @Published private(set) var aspectRatio: CGFloat = 16 / 9
    @Published private(set) var capturedWindowTitle = ""
    @Published var wallPoint = CGPoint(x: 0.30, y: 0.50)
    @Published var referencePoint = CGPoint(x: 0.72, y: 0.50)

    var onSamples: ((CameraRGB?, CameraRGB?, CGFloat, String) -> Void)?

    private let outputQueue = DispatchQueue(label: "ShellyColorCalibration.ScreenCapture")
    private let imageContext = CIContext()
    private var stream: SCStream?

    @MainActor
    func refreshWindows() async throws {
        guard CGPreflightScreenCaptureAccess() || CGRequestScreenCaptureAccess() else {
            throw ScreenCaptureError.screenRecordingPermissionDenied
        }
        let content = try await SCShareableContent.excludingDesktopWindows(
            true,
            onScreenWindowsOnly: true
        )
        windows = content.windows.compactMap { window in
            guard window.windowID != 0,
                  let title = window.title,
                  !title.isEmpty,
                  window.owningApplication?.bundleIdentifier != Bundle.main.bundleIdentifier else {
                return nil
            }
            return MirroredWindow(
                id: window.windowID,
                title: title,
                applicationName: window.owningApplication?.applicationName ?? "Application",
                window: window
            )
        }
        .sorted { $0.displayTitle.localizedCaseInsensitiveCompare($1.displayTitle) == .orderedAscending }
    }

    @MainActor
    func startCapture(windowID: CGWindowID) async throws {
        guard let choice = windows.first(where: { $0.id == windowID }) else {
            throw ScreenCaptureError.windowUnavailable
        }

        let filter = SCContentFilter(desktopIndependentWindow: choice.window)
        let configuration = SCStreamConfiguration()
        configuration.width = max(640, Int(choice.window.frame.width * 2))
        configuration.height = max(360, Int(choice.window.frame.height * 2))
        configuration.minimumFrameInterval = CMTime(value: 1, timescale: 15)
        configuration.queueDepth = 3
        configuration.pixelFormat = kCVPixelFormatType_32BGRA
        configuration.showsCursor = false
        configuration.capturesAudio = false

        let newStream = SCStream(filter: filter, configuration: configuration, delegate: self)
        try newStream.addStreamOutput(self, type: .screen, sampleHandlerQueue: outputQueue)
        try await newStream.startCapture()
        stream = newStream
        capturedWindowTitle = choice.displayTitle
        isCapturing = true
    }

    @MainActor
    func stopCapture() async throws {
        guard let stream else { return }
        try await stream.stopCapture()
        self.stream = nil
        isCapturing = false
        previewImage = nil
        capturedWindowTitle = ""
    }

    func stream(
        _ stream: SCStream,
        didOutputSampleBuffer sampleBuffer: CMSampleBuffer,
        of outputType: SCStreamOutputType
    ) {
        guard outputType == .screen,
              CMSampleBufferIsValid(sampleBuffer),
              let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else {
            return
        }
        let width = CVPixelBufferGetWidth(pixelBuffer)
        let height = CVPixelBufferGetHeight(pixelBuffer)
        guard width > 0, height > 0 else { return }

        let ratio = CGFloat(width) / CGFloat(height)
        let frameSettings = DispatchQueue.main.sync {
            (wallPoint, referencePoint, capturedWindowTitle)
        }
        let wall = sample(pixelBuffer, at: frameSettings.0)
        let reference = sample(pixelBuffer, at: frameSettings.1)
        let image = CIImage(cvPixelBuffer: pixelBuffer)
        guard let cgImage = imageContext.createCGImage(image, from: image.extent) else { return }
        let preview = NSImage(cgImage: cgImage, size: NSSize(width: width, height: height))

        DispatchQueue.main.async {
            self.aspectRatio = ratio
            self.previewImage = preview
            self.onSamples?(wall, reference, ratio, frameSettings.2)
        }
    }

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        DispatchQueue.main.async {
            self.isCapturing = false
            self.previewImage = nil
            self.onSamples?(nil, nil, self.aspectRatio, self.capturedWindowTitle)
        }
    }

    private func sample(_ pixelBuffer: CVPixelBuffer, at point: CGPoint) -> CameraRGB? {
        CVPixelBufferLockBaseAddress(pixelBuffer, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, .readOnly) }
        guard let baseAddress = CVPixelBufferGetBaseAddress(pixelBuffer) else { return nil }

        let width = CVPixelBufferGetWidth(pixelBuffer)
        let height = CVPixelBufferGetHeight(pixelBuffer)
        let bytesPerRow = CVPixelBufferGetBytesPerRow(pixelBuffer)
        let centerX = Int(point.x * CGFloat(width - 1))
        let centerY = Int(point.y * CGFloat(height - 1))
        let radius = 12
        let minX = max(0, centerX - radius)
        let maxX = min(width - 1, centerX + radius)
        let minY = max(0, centerY - radius)
        let maxY = min(height - 1, centerY + radius)
        let bytes = baseAddress.assumingMemoryBound(to: UInt8.self)
        var red = 0
        var green = 0
        var blue = 0
        var count = 0

        for y in minY...maxY {
            for x in minX...maxX {
                let offset = y * bytesPerRow + x * 4
                blue += Int(bytes[offset])
                green += Int(bytes[offset + 1])
                red += Int(bytes[offset + 2])
                count += 1
            }
        }
        guard count > 0 else { return nil }
        return CameraRGB(red: red / count, green: green / count, blue: blue / count)
    }
}

enum ScreenCaptureError: LocalizedError {
    case windowUnavailable
    case screenRecordingPermissionDenied

    var errorDescription: String? {
        switch self {
        case .windowUnavailable:
            "La fenêtre recopiée n’est plus disponible. Actualisez la liste et réessayez."
        case .screenRecordingPermissionDenied:
            "Autorise Shelly Color Calibration dans Réglages Système > Confidentialité et sécurité > Enregistrement de l’écran, puis relance l’application."
        }
    }
}
