import AVFoundation
import CoreVideo
import Foundation

struct CameraRGB: Equatable, Sendable {
    let red: Int
    let green: Int
    let blue: Int

    var total: Int { red + green + blue }

    static func mean(_ samples: [CameraRGB]) -> CameraRGB? {
        guard !samples.isEmpty else { return nil }
        let count = samples.count
        return CameraRGB(
            red: samples.reduce(0) { $0 + $1.red } / count,
            green: samples.reduce(0) { $0 + $1.green } / count,
            blue: samples.reduce(0) { $0 + $1.blue } / count
        )
    }

    var csvValue: String {
        "\(red),\(green),\(blue)"
    }
}

struct CameraChoice: Identifiable, Hashable {
    let id: String
    let name: String
    let isContinuityCamera: Bool

    var title: String {
        isContinuityCamera ? "Continuité · \(name)" : name
    }
}

// Capture configuration stays on sessionQueue; published state and frame sampling stay on main.
final class CameraCapture: NSObject, ObservableObject, AVCaptureVideoDataOutputSampleBufferDelegate, @unchecked Sendable {
    let session = AVCaptureSession()

    @Published private(set) var availableCameras: [CameraChoice] = []
    @Published private(set) var selectedCameraID = ""
    @Published private(set) var isRunning = false
    @Published private(set) var isConfigured = false
    @Published private(set) var cameraName = "Caméra non démarrée"
    @Published private(set) var exposureStatus = "En attente"
    @Published private(set) var whiteBalanceStatus = "En attente"
    @Published private(set) var wallSample: CameraRGB?
    @Published private(set) var referenceSample: CameraRGB?
    @Published private(set) var aspectRatio: CGFloat = 16 / 9
    @Published var wallPoint = CGPoint(x: 0.30, y: 0.50)
    @Published var referencePoint = CGPoint(x: 0.72, y: 0.50)

    private let sessionQueue = DispatchQueue(label: "ShellyColorCalibration.Camera")
    private var captureDevice: AVCaptureDevice?
    private var cameraInput: AVCaptureDeviceInput?
    private var output: AVCaptureVideoDataOutput?
    private var didConfigureSession = false

    @MainActor
    func refreshDevices() {
        let devices = Self.discoveredDevices()
        availableCameras = devices.map {
            CameraChoice(
                id: $0.uniqueID,
                name: $0.localizedName,
                isContinuityCamera: Self.isContinuityCamera($0)
            )
        }

        if !availableCameras.contains(where: { $0.id == selectedCameraID }) {
            selectedCameraID =
                availableCameras.first(where: \.isContinuityCamera)?.id
                ?? availableCameras.first(where: { $0.name.localizedCaseInsensitiveContains("FaceTime") })?.id
                ?? availableCameras.first?.id
                ?? ""
        }
    }

    func start() async throws {
        let permission = AVCaptureDevice.authorizationStatus(for: .video)
        let isAuthorized: Bool
        switch permission {
        case .authorized:
            isAuthorized = true
        case .notDetermined:
            isAuthorized = await AVCaptureDevice.requestAccess(for: .video)
        case .denied, .restricted:
            isAuthorized = false
        @unknown default:
            isAuthorized = false
        }
        guard isAuthorized else {
            throw CameraCaptureError.permissionDenied
        }
        let cameraID = await MainActor.run { selectedCameraID }

        try await withCheckedThrowingContinuation { continuation in
            sessionQueue.async {
                do {
                    try self.configureSession(cameraID: cameraID)
                    self.session.startRunning()
                    guard self.session.isRunning else {
                        throw CameraCaptureError.startFailed
                    }
                    let device = self.captureDevice
                    DispatchQueue.main.async {
                        self.isConfigured = true
                        self.isRunning = true
                        self.cameraName = device?.localizedName ?? "Caméra intégrée"
                        self.selectedCameraID = device?.uniqueID ?? ""
                    }
                    self.sessionQueue.asyncAfter(deadline: .now() + 2) {
                        self.lockCameraSettings()
                    }
                    continuation.resume()
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    func stop() async {
        await withCheckedContinuation { continuation in
            sessionQueue.async {
                if self.session.isRunning {
                    self.session.stopRunning()
                }
                DispatchQueue.main.async {
                    self.isRunning = false
                    continuation.resume()
                }
            }
        }
    }

    @MainActor
    func useScreenCaptureSamples(
        wall: CameraRGB?,
        reference: CameraRGB?,
        aspectRatio: CGFloat,
        windowTitle: String
    ) {
        cameraName = "Recopie · \(windowTitle)"
        exposureStatus = "Non applicable"
        whiteBalanceStatus = "Non applicable"
        wallSample = wall
        referenceSample = reference
        self.aspectRatio = aspectRatio
    }

    @MainActor
    func selectCamera(id: String) async throws {
        guard !id.isEmpty else {
            throw CameraCaptureError.noCamera
        }
        try await withCheckedThrowingContinuation { continuation in
            sessionQueue.async {
                do {
                    guard let device = Self.discoveredDevices().first(where: { $0.uniqueID == id }) else {
                        throw CameraCaptureError.cameraUnavailable
                    }
                    guard self.captureDevice?.uniqueID != id else {
                        continuation.resume()
                        return
                    }
                    let input = try AVCaptureDeviceInput(device: device)
                    let previousInput = self.cameraInput
                    self.session.beginConfiguration()
                    if let previousInput {
                        self.session.removeInput(previousInput)
                    }
                    guard self.session.canAddInput(input) else {
                        if let previousInput, self.session.canAddInput(previousInput) {
                            self.session.addInput(previousInput)
                        }
                        self.session.commitConfiguration()
                        throw CameraCaptureError.cannotAddInput
                    }
                    self.session.addInput(input)
                    self.session.commitConfiguration()
                    self.cameraInput = input
                    self.captureDevice = device
                    if !self.session.isRunning {
                        self.session.startRunning()
                    }
                    DispatchQueue.main.async {
                        self.selectedCameraID = device.uniqueID
                        self.cameraName = device.localizedName
                        self.exposureStatus = "En attente"
                        self.whiteBalanceStatus = "En attente"
                    }
                    self.sessionQueue.asyncAfter(deadline: .now() + 2) {
                        self.lockCameraSettings()
                    }
                    continuation.resume()
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    private func configureSession(cameraID: String) throws {
        guard !didConfigureSession else { return }
        guard let device = Self.discoveredDevices().first(where: { $0.uniqueID == cameraID })
            ?? AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .front)
            ?? AVCaptureDevice.default(for: .video) else {
            throw CameraCaptureError.noCamera
        }
        let input = try AVCaptureDeviceInput(device: device)
        let videoOutput = AVCaptureVideoDataOutput()
        videoOutput.videoSettings = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA
        ]
        videoOutput.alwaysDiscardsLateVideoFrames = true
        videoOutput.setSampleBufferDelegate(self, queue: .main)

        session.beginConfiguration()
        session.sessionPreset = .high
        guard session.canAddInput(input) else {
            session.commitConfiguration()
            throw CameraCaptureError.cannotAddInput
        }
        session.addInput(input)
        guard session.canAddOutput(videoOutput) else {
            session.commitConfiguration()
            throw CameraCaptureError.cannotAddOutput
        }
        session.addOutput(videoOutput)
        if let connection = videoOutput.connection(with: .video),
           connection.isVideoMirroringSupported {
            connection.isVideoMirrored = false
        }
        session.commitConfiguration()
        captureDevice = device
        cameraInput = input
        output = videoOutput
        didConfigureSession = true
    }

    private func lockCameraSettings() {
        guard let device = captureDevice else { return }
        let canLockExposure = device.isExposureModeSupported(.locked)
        let canLockWhiteBalance = device.isWhiteBalanceModeSupported(.locked)
        var exposureResult = canLockExposure ? "Verrouillé" : "Non pris en charge"
        var whiteBalanceResult = canLockWhiteBalance ? "Verrouillée" : "Non prise en charge"

        do {
            try device.lockForConfiguration()
            if canLockExposure {
                device.exposureMode = .locked
            }
            if canLockWhiteBalance {
                device.whiteBalanceMode = .locked
            }
            device.unlockForConfiguration()
        } catch {
            exposureResult = canLockExposure ? "Échec du verrouillage" : exposureResult
            whiteBalanceResult = canLockWhiteBalance ? "Échec du verrouillage" : whiteBalanceResult
        }

        DispatchQueue.main.async {
            self.exposureStatus = exposureResult
            self.whiteBalanceStatus = whiteBalanceResult
        }
    }

    private static func discoveredDevices() -> [AVCaptureDevice] {
        var deviceTypes: [AVCaptureDevice.DeviceType] = [.builtInWideAngleCamera]
        if #available(macOS 14.0, *) {
            deviceTypes.append(.external)
            deviceTypes.append(.continuityCamera)
        }
        return AVCaptureDevice.DiscoverySession(
            deviceTypes: deviceTypes,
            mediaType: .video,
            position: .unspecified
        ).devices
    }

    private static func isContinuityCamera(_ device: AVCaptureDevice) -> Bool {
        if #available(macOS 14.0, *) {
            return device.deviceType == .continuityCamera
        }
        return false
    }

    func captureOutput(
        _ output: AVCaptureOutput,
        didOutput sampleBuffer: CMSampleBuffer,
        from connection: AVCaptureConnection
    ) {
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        let width = CVPixelBufferGetWidth(pixelBuffer)
        let height = CVPixelBufferGetHeight(pixelBuffer)
        guard width > 0, height > 0 else { return }
        aspectRatio = CGFloat(width) / CGFloat(height)
        wallSample = sample(pixelBuffer, at: wallPoint)
        referenceSample = sample(pixelBuffer, at: referencePoint)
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

enum CameraCaptureError: LocalizedError {
    case permissionDenied
    case noCamera
    case cannotAddInput
    case cannotAddOutput
    case startFailed
    case cameraUnavailable

    var errorDescription: String? {
        switch self {
        case .permissionDenied:
            "Autorisez l’accès à la caméra dans Réglages Système > Confidentialité et sécurité > Caméra."
        case .noCamera:
            "Aucune caméra compatible n’a été détectée."
        case .cannotAddInput:
            "Impossible d’ajouter la caméra à la session de capture."
        case .cannotAddOutput:
            "Impossible d’activer l’analyse des images caméra."
        case .startFailed:
            "La session caméra n’a pas démarré."
        case .cameraUnavailable:
            "Cette caméra n’est plus disponible. Actualisez la liste des caméras."
        }
    }
}
