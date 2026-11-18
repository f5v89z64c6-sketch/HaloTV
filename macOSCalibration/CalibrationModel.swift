import AppKit
import Foundation
import UniformTypeIdentifiers

struct CalibrationMeasurement: Identifiable {
    let id = UUID()
    let date: Date
    let hue: String
    let saturation: Int
    let target: RGBColor
    let wall: CameraRGB?
    let reference: CameraRGB?

    var cameraSpaceDeltaPercent: Double? {
        guard let wall, let reference, wall.total > 0, reference.total > 0 else {
            return nil
        }
        let wallChannels = [
            Double(wall.red) / Double(wall.total),
            Double(wall.green) / Double(wall.total),
            Double(wall.blue) / Double(wall.total)
        ]
        let referenceChannels = [
            Double(reference.red) / Double(reference.total),
            Double(reference.green) / Double(reference.total),
            Double(reference.blue) / Double(reference.total)
        ]
        let squaredDistance = zip(wallChannels, referenceChannels).reduce(0.0) {
            $0 + pow($1.0 - $1.1, 2)
        }
        return sqrt(squaredDistance / 3) * 100
    }
}

@MainActor
final class CalibrationModel: ObservableObject {
    @Published var address = "192.168.1.33"
    @Published var username = ""
    @Published var password = ""
    @Published var selectedHue: TestHue = .red
    @Published var selectedSaturation = 100
    @Published var compareWithReference = false
    @Published private(set) var currentTarget = RGBColor.hsv(hueDegrees: 0, saturationPercent: 100)
    @Published private(set) var deviceDescription = "Non connecté"
    @Published private(set) var connectionMessage: String?
    @Published private(set) var measurements: [CalibrationMeasurement] = []
    @Published private(set) var progressMessage = "Prêt"
    @Published private(set) var isConnecting = false
    @Published private(set) var isRunning = false
    @Published var errorMessage: String?

    private var client: ShellyClient?
    private var device: ShellyDevice?
    private var sequenceTask: Task<Void, Never>?
    private let saturationLevels = [100, 75, 50, 25, 0]
    private let transitionAndSettleNanoseconds: UInt64 = 2_000_000_000

    var isConnected: Bool { client != nil && device != nil }

    func updateSelection() {
        currentTarget = RGBColor.hsv(
            hueDegrees: selectedHue.degrees,
            saturationPercent: selectedSaturation
        )
    }

    func connect() {
        guard !isConnecting else { return }
        isConnecting = true
        connectionMessage = nil
        Task {
            defer { isConnecting = false }
            do {
                let (newClient, newDevice) = try await ShellyClient.connect(
                    address: address,
                    username: username,
                    password: password
                )
                client = newClient
                device = newDevice
                let model = newDevice.model ?? "Shelly"
                let generation = newDevice.generation.map { "Gen \($0)" } ?? ""
                deviceDescription =
                    "\(model) \(generation) · RGBCCT:\(newDevice.componentID) · \(newDevice.id)"
                if newDevice.authenticationEnabled == true && username.isEmpty {
                    connectionMessage = "L’authentification est activée; renseignez vos identifiants si une commande échoue."
                } else {
                    connectionMessage = "Connexion locale établie."
                }
            } catch {
                client = nil
                device = nil
                deviceDescription = "Non connecté"
                errorMessage = error.localizedDescription
            }
        }
    }

    func startSingleMeasurement(
        using camera: CameraCapture,
        externalCaptureIsReady: Bool = false
    ) {
        guard validateReady(camera: camera, externalCaptureIsReady: externalCaptureIsReady) else {
            return
        }
        let hue = selectedHue
        let saturation = selectedSaturation
        let target = currentTarget
        let includeReference = compareWithReference
        beginMeasurementTask {
            try await self.measure(
                hue: hue.rawValue,
                saturation: saturation,
                target: target,
                camera: camera,
                includeReference: includeReference
            )
        }
    }

    func startSweep(
        using camera: CameraCapture,
        externalCaptureIsReady: Bool = false
    ) {
        guard validateReady(camera: camera, externalCaptureIsReady: externalCaptureIsReady) else {
            return
        }
        measurements.removeAll()
        let steps = TestHue.allCases.count * saturationLevels.count
        let includeReference = compareWithReference
        beginMeasurementTask {
            var completed = 0
            for hue in TestHue.allCases {
                for saturation in self.saturationLevels {
                    try Task.checkCancellation()
                    let target = RGBColor.hsv(
                        hueDegrees: hue.degrees,
                        saturationPercent: saturation
                    )
                    self.currentTarget = target
                    self.selectedHue = hue
                    self.selectedSaturation = saturation
                    self.progressMessage =
                        "Étape \(completed + 1)/\(steps) · \(hue.rawValue) · saturation \(saturation)%"
                    try await self.measure(
                        hue: hue.rawValue,
                        saturation: saturation,
                        target: target,
                        camera: camera,
                        includeReference: includeReference
                    )
                    completed += 1
                }
            }
            self.progressMessage = "Mire terminée · \(completed) mesures"
        }
    }

    func cancelSweep() {
        sequenceTask?.cancel()
    }

    func exportCSV(camera: CameraCapture) {
        guard !measurements.isEmpty else {
            errorMessage = "Aucune mesure à exporter."
            return
        }
        let panel = NSSavePanel()
        panel.nameFieldStringValue = "shelly-calibration-\(Self.fileTimestamp()).csv"
        panel.allowedContentTypes = [.commaSeparatedText]
        guard panel.runModal() == .OK, let url = panel.url else { return }

        do {
            try csv(camera: camera).write(to: url, atomically: true, encoding: .utf8)
            progressMessage = "CSV enregistré : \(url.lastPathComponent)"
        } catch {
            errorMessage = "Impossible d’enregistrer le CSV : \(error.localizedDescription)"
        }
    }

    private func validateReady(
        camera: CameraCapture,
        externalCaptureIsReady: Bool
    ) -> Bool {
        guard isConnected else {
            errorMessage = "Connectez-vous à l’ampoule avant de lancer une mesure."
            return false
        }
        guard externalCaptureIsReady || (camera.isRunning && camera.isConfigured) else {
            errorMessage = "La caméra n’est pas prête."
            return false
        }
        return true
    }

    private func beginMeasurementTask(
        operation: @escaping @MainActor () async throws -> Void
    ) {
        guard !isRunning else { return }
        isRunning = true
        sequenceTask = Task {
            defer {
                isRunning = false
                sequenceTask = nil
            }
            do {
                try await operation()
            } catch is CancellationError {
                progressMessage = "Mire interrompue · la lampe garde la dernière couleur commandée."
            } catch {
                progressMessage = "Mire interrompue sur erreur."
                errorMessage = error.localizedDescription
            }
        }
    }

    private func measure(
        hue: String,
        saturation: Int,
        target: RGBColor,
        camera: CameraCapture,
        includeReference: Bool
    ) async throws {
        guard let client, let device else {
            throw ShellyError.network("La connexion Shelly a été perdue.")
        }
        try await client.setRGB(target, componentID: device.componentID)
        try await Task.sleep(nanoseconds: transitionAndSettleNanoseconds)

        var wallReadings: [CameraRGB] = []
        var referenceReadings: [CameraRGB] = []
        for _ in 0..<5 {
            try Task.checkCancellation()
            if let reading = camera.wallSample { wallReadings.append(reading) }
            if includeReference, let reading = camera.referenceSample {
                referenceReadings.append(reading)
            }
            try await Task.sleep(nanoseconds: 200_000_000)
        }
        measurements.append(
            CalibrationMeasurement(
                date: Date(),
                hue: hue,
                saturation: saturation,
                target: target,
                wall: CameraRGB.mean(wallReadings),
                reference: CameraRGB.mean(referenceReadings)
            )
        )
    }

    private func csv(camera: CameraCapture) -> String {
        var lines = [
            "# Shelly color calibration; camera=\(camera.cameraName)",
            "# exposure=\(camera.exposureStatus); white_balance=\(camera.whiteBalanceStatus)",
            "# transition_seconds=0.5; settle_seconds=2.0; brightness_percent=100",
            "# camera RGB is an indicative sensor-space measurement, not calibrated colorimetry",
            "timestamp,hue,saturation_percent,target_r,target_g,target_b,wall_r,wall_g,wall_b,reference_r,reference_g,reference_b,camera_space_delta_percent"
        ]
        let formatter = ISO8601DateFormatter()
        for measurement in measurements {
            let wall = measurement.wall?.csvValue.split(separator: ",").map(String.init)
                ?? ["", "", ""]
            let reference = measurement.reference?.csvValue.split(separator: ",").map(String.init)
                ?? ["", "", ""]
            let delta = measurement.cameraSpaceDeltaPercent.map {
                String(format: "%.3f", $0)
            } ?? ""
            lines.append([
                formatter.string(from: measurement.date),
                measurement.hue,
                String(measurement.saturation),
                String(measurement.target.red),
                String(measurement.target.green),
                String(measurement.target.blue),
                wall[0], wall[1], wall[2],
                reference[0], reference[1], reference[2],
                delta
            ].joined(separator: ","))
        }
        return lines.joined(separator: "\n") + "\n"
    }

    private static func fileTimestamp() -> String {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyyMMdd-HHmmss"
        return formatter.string(from: Date())
    }
}
