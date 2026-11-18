import AVFoundation
import SwiftUI

struct ContentView: View {
    @StateObject private var model = CalibrationModel()
    @StateObject private var camera = CameraCapture()
    @StateObject private var screenCapture = ScreenCaptureController()
    @State private var showingWindowPicker = false

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            header
            connectionPanel
            HStack(alignment: .top, spacing: 16) {
                cameraPanel
                    .frame(maxWidth: .infinity)
                colorPanel
                    .frame(width: 300)
            }
            testControls
            measurementsPanel
        }
        .padding(18)
        .frame(minWidth: 1050, minHeight: 760)
        .task {
            camera.refreshDevices()
            let cameraCapture = camera
            screenCapture.onSamples = { [weak cameraCapture] wall, reference, ratio, title in
                cameraCapture?.useScreenCaptureSamples(
                    wall: wall,
                    reference: reference,
                    aspectRatio: ratio,
                    windowTitle: title
                )
            }
            do {
                try await camera.start()
            } catch {
                model.errorMessage = error.localizedDescription
            }
        }
        .sheet(isPresented: $showingWindowPicker) {
            MirroredWindowPicker(
                controller: screenCapture,
                isPresented: $showingWindowPicker,
                onSelect: startScreenCapture
            )
            .frame(minWidth: 520, minHeight: 420)
        }
        .alert(
            "Erreur",
            isPresented: Binding(
                get: { model.errorMessage != nil },
                set: { if !$0 { model.errorMessage = nil } }
            )
        ) {
            Button("OK") { model.errorMessage = nil }
        } message: {
            Text(model.errorMessage ?? "")
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("Calibration couleur Shelly")
                .font(.largeTitle.bold())
            Text("Mire RGB, mesure webcam et export des résultats")
                .foregroundStyle(.secondary)
        }
    }

    private var connectionPanel: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                TextField("Adresse Shelly", text: $model.address)
                    .frame(width: 180)
                    .textFieldStyle(.roundedBorder)
                TextField("Utilisateur (optionnel)", text: $model.username)
                    .frame(width: 180)
                    .textFieldStyle(.roundedBorder)
                SecureField("Mot de passe (optionnel)", text: $model.password)
                    .frame(width: 190)
                    .textFieldStyle(.roundedBorder)
                Button {
                    model.connect()
                } label: {
                    if model.isConnecting {
                        ProgressView().controlSize(.small)
                    } else {
                        Text(model.isConnected ? "Reconnecter" : "Connecter")
                    }
                }
                .disabled(model.isConnecting || model.isRunning)
                Spacer()
            }
            Text(model.deviceDescription)
                .font(.callout.weight(.medium))
            if let message = model.connectionMessage {
                Text(message)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(12)
        .background(.quaternary.opacity(0.35), in: RoundedRectangle(cornerRadius: 10))
    }

    private var cameraPanel: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                if screenCapture.isCapturing {
                    Text("Recopie iPhone · \(screenCapture.capturedWindowTitle)")
                        .font(.headline)
                    Button("Arrêter") {
                        stopScreenCapture()
                    }
                    .disabled(model.isRunning)
                } else {
                    if camera.availableCameras.isEmpty {
                        Text("Aucune caméra détectée")
                            .font(.headline)
                    } else {
                        Picker(
                            "Caméra",
                            selection: Binding(
                                get: { camera.selectedCameraID },
                                set: { id in
                                    Task {
                                        do {
                                            try await camera.selectCamera(id: id)
                                        } catch {
                                            model.errorMessage = error.localizedDescription
                                        }
                                    }
                                }
                            )
                        ) {
                            ForEach(camera.availableCameras) { option in
                                Text(option.title).tag(option.id)
                            }
                        }
                        .labelsHidden()
                        .frame(maxWidth: 270)
                        .disabled(model.isRunning)
                    }
                    Button("Recopie iPhone…") {
                        showingWindowPicker = true
                    }
                    .disabled(model.isRunning)
                }
                if !screenCapture.isCapturing {
                    Button {
                        camera.refreshDevices()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .help("Actualiser les caméras disponibles")
                    .disabled(model.isRunning)
                }
                Spacer()
                Circle()
                    .fill(sourceIsActive ? .green : .red)
                    .frame(width: 8, height: 8)
                Text(sourceIsActive ? "Active" : "Inactive")
                    .font(.caption)
            }

            GeometryReader { geometry in
                ZStack {
                    if screenCapture.isCapturing, let image = screenCapture.previewImage {
                        Image(nsImage: image)
                            .resizable()
                            .scaledToFit()
                            .frame(width: geometry.size.width, height: geometry.size.height)
                    } else {
                        CameraPreview(session: camera.session)
                            .frame(width: geometry.size.width, height: geometry.size.height)
                    }
                    roiMarker(
                        title: "MUR",
                        point: wallPointBinding,
                        color: .orange,
                        in: geometry.size
                    )
                    if model.compareWithReference {
                        roiMarker(
                            title: "REF",
                            point: referencePointBinding,
                            color: .cyan,
                            in: geometry.size
                        )
                    }
                }
                .coordinateSpace(name: "cameraPreview")
                .clipShape(RoundedRectangle(cornerRadius: 8))
            }
            .aspectRatio(camera.aspectRatio, contentMode: .fit)
            .frame(maxHeight: 300)

            HStack(spacing: 18) {
                cameraReading(label: "Mur", reading: camera.wallSample, color: .orange)
                if model.compareWithReference {
                    cameraReading(label: "Référence", reading: camera.referenceSample, color: .cyan)
                }
            }
            .font(.caption.monospaced())

            HStack(spacing: 14) {
                lockStatus(title: "Exposition", status: camera.exposureStatus)
                lockStatus(title: "Balance des blancs", status: camera.whiteBalanceStatus)
            }
            .font(.caption)
        }
        .padding(12)
        .background(.quaternary.opacity(0.35), in: RoundedRectangle(cornerRadius: 10))
    }

    private var colorPanel: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Couleur testée")
                .font(.headline)

            RoundedRectangle(cornerRadius: 10)
                .fill(model.currentTarget.swiftUIColor)
                .overlay {
                    Text(model.currentTarget.csvValue)
                        .font(.title3.monospaced().bold())
                        .foregroundStyle(contrastingTextColor)
                        .shadow(color: .black.opacity(0.4), radius: 2)
                }
                .frame(height: 155)
                .accessibilityLabel("RGB \(model.currentTarget.csvValue)")

            Picker("Teinte", selection: $model.selectedHue) {
                ForEach(TestHue.allCases) { hue in
                    Text(hue.rawValue).tag(hue)
                }
            }
            .onChange(of: model.selectedHue) { _ in model.updateSelection() }

            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text("Saturation")
                    Spacer()
                    Text("\(model.selectedSaturation)%")
                        .monospacedDigit()
                }
                Slider(value: saturationBinding, in: 0...100, step: 25)
            }

            Toggle(
                "Comparer à un patch RGB visible dans la caméra (écran externe)",
                isOn: $model.compareWithReference
            )
            .font(.caption)
            .toggleStyle(.checkbox)

            cameraReading(label: "Mesure mur", reading: camera.wallSample, color: .orange)
        }
        .padding(12)
        .background(.quaternary.opacity(0.35), in: RoundedRectangle(cornerRadius: 10))
    }

    private var testControls: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                Button("Mesurer cette couleur") {
                    model.startSingleMeasurement(
                        using: camera,
                        externalCaptureIsReady: screenCapture.isCapturing
                    )
                }
                .disabled(!canMeasure)

                if model.isRunning {
                    Button("Arrêter") {
                        model.cancelSweep()
                    }
                    .keyboardShortcut(.cancelAction)
                } else {
                    Button("Lancer la mire complète (30 couleurs)") {
                        model.startSweep(
                            using: camera,
                            externalCaptureIsReady: screenCapture.isCapturing
                        )
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(!canMeasure)
                }

                Button("Exporter CSV…") {
                    model.exportCSV(camera: camera)
                }
                .disabled(model.measurements.isEmpty || model.isRunning)

                Spacer()
                Text(model.progressMessage)
                    .font(.callout)
                    .foregroundStyle(.secondary)
            }

            Text(
                "Chaque étape envoie une commande RGB à 100% avec transition 0,5 s, attend 2 s, " +
                "puis moyenne cinq échantillons caméra."
            )
            .font(.caption)
            .foregroundStyle(.secondary)
        }
    }

    private var measurementsPanel: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("Mesures · \(model.measurements.count)")
                    .font(.headline)
                Spacer()
                Text("Le RGB caméra est indicatif, pas une mesure colorimétrique absolue.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            HStack {
                Text("Teinte / sat.")
                    .frame(width: 105, alignment: .leading)
                Text("Demandé")
                    .frame(width: 100, alignment: .leading)
                Text("Mur caméra")
                    .frame(width: 120, alignment: .leading)
                if model.compareWithReference {
                    Text("Référence caméra")
                        .frame(width: 145, alignment: .leading)
                    Text("Écart indicatif")
                        .frame(width: 125, alignment: .leading)
                }
                Spacer()
            }
            .font(.caption.weight(.semibold))
            .foregroundStyle(.secondary)

            ScrollView {
                LazyVStack(spacing: 2) {
                    ForEach(model.measurements.reversed()) { measurement in
                        HStack {
                            Text("\(measurement.hue) · \(measurement.saturation)%")
                                .frame(width: 105, alignment: .leading)
                            Text(measurement.target.csvValue)
                                .frame(width: 100, alignment: .leading)
                            Text(measurement.wall?.csvValue ?? "—")
                                .frame(width: 120, alignment: .leading)
                            if model.compareWithReference {
                                Text(measurement.reference?.csvValue ?? "—")
                                    .frame(width: 145, alignment: .leading)
                                Text(measurement.cameraSpaceDeltaPercent.map {
                                    String(format: "%.2f%%", $0)
                                } ?? "—")
                                .frame(width: 125, alignment: .leading)
                            }
                            Spacer()
                        }
                        .font(.caption.monospaced())
                        .padding(.vertical, 3)
                        .background(.quaternary.opacity(0.2))
                    }
                }
            }
            .frame(minHeight: 80, maxHeight: 150)
        }
    }

    private var saturationBinding: Binding<Double> {
        Binding(
            get: { Double(model.selectedSaturation) },
            set: {
                model.selectedSaturation = Int($0)
                model.updateSelection()
            }
        )
    }

    private var canMeasure: Bool {
        model.isConnected && sourceIsActive && !model.isRunning
    }

    private var sourceIsActive: Bool {
        screenCapture.isCapturing || (camera.isRunning && camera.isConfigured)
    }

    private var wallPointBinding: Binding<CGPoint> {
        Binding(
            get: {
                screenCapture.isCapturing ? screenCapture.wallPoint : camera.wallPoint
            },
            set: {
                if screenCapture.isCapturing {
                    screenCapture.wallPoint = $0
                } else {
                    camera.wallPoint = $0
                }
            }
        )
    }

    private var referencePointBinding: Binding<CGPoint> {
        Binding(
            get: {
                screenCapture.isCapturing ? screenCapture.referencePoint : camera.referencePoint
            },
            set: {
                if screenCapture.isCapturing {
                    screenCapture.referencePoint = $0
                } else {
                    camera.referencePoint = $0
                }
            }
        )
    }

    private func startScreenCapture(windowID: CGWindowID) {
        Task {
            await camera.stop()
            do {
                try await screenCapture.startCapture(windowID: windowID)
                camera.useScreenCaptureSamples(
                    wall: nil,
                    reference: nil,
                    aspectRatio: screenCapture.aspectRatio,
                    windowTitle: screenCapture.capturedWindowTitle
                )
            } catch {
                model.errorMessage = error.localizedDescription
                do {
                    try await camera.start()
                } catch {
                    model.errorMessage = error.localizedDescription
                }
            }
        }
    }

    private func stopScreenCapture() {
        Task {
            do {
                try await screenCapture.stopCapture()
                try await camera.start()
            } catch {
                model.errorMessage = error.localizedDescription
            }
        }
    }

    private var contrastingTextColor: Color {
        let color = model.currentTarget
        let luminance = 0.2126 * Double(color.red) +
            0.7152 * Double(color.green) +
            0.0722 * Double(color.blue)
        return luminance > 150 ? .black : .white
    }

    private func lockStatus(title: String, status: String) -> some View {
        HStack(spacing: 5) {
            Image(systemName: status.hasPrefix("Verrouill") ? "lock.fill" : "lock.open")
            Text("\(title) : \(status)")
        }
        .foregroundStyle(status.hasPrefix("Verrouill") ? .green : .orange)
    }

    private func cameraReading(
        label: String,
        reading: CameraRGB?,
        color: Color
    ) -> some View {
        HStack(spacing: 5) {
            Circle().fill(color).frame(width: 7, height: 7)
            Text("\(label) : \(reading?.csvValue ?? "—")")
        }
        .foregroundStyle(.secondary)
    }

    private func roiMarker(
        title: String,
        point: Binding<CGPoint>,
        color: Color,
        in size: CGSize
    ) -> some View {
        Text(title)
            .font(.caption2.bold())
            .foregroundStyle(.black)
            .padding(.horizontal, 7)
            .padding(.vertical, 4)
            .background(color, in: Capsule())
            .overlay(Capsule().stroke(.white, lineWidth: 1))
            .position(
                x: point.wrappedValue.x * size.width,
                y: point.wrappedValue.y * size.height
            )
            .gesture(
                DragGesture(minimumDistance: 0, coordinateSpace: .named("cameraPreview"))
                    .onChanged { value in
                        point.wrappedValue = CGPoint(
                            x: min(max(value.location.x / size.width, 0), 1),
                            y: min(max(value.location.y / size.height, 0), 1)
                        )
                    }
            )
    }
}

private struct CameraPreview: NSViewRepresentable {
    let session: AVCaptureSession

    func makeNSView(context: Context) -> NSView {
        let view = NSView()
        view.wantsLayer = true
        let previewLayer = AVCaptureVideoPreviewLayer(session: session)
        previewLayer.videoGravity = .resizeAspect
        view.layer = previewLayer
        return view
    }

    func updateNSView(_ view: NSView, context: Context) {
        guard let previewLayer = view.layer as? AVCaptureVideoPreviewLayer else { return }
        if previewLayer.session !== session {
            previewLayer.session = session
        }
    }
}

private struct MirroredWindowPicker: View {
    @ObservedObject var controller: ScreenCaptureController
    @Binding var isPresented: Bool
    let onSelect: (CGWindowID) -> Void

    @State private var selectedWindowID: CGWindowID?
    @State private var isRefreshing = false
    @State private var errorMessage: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Fenêtre de l’iPhone recopié")
                .font(.title2.bold())
            Text("Sélectionne la fenêtre qui affiche l’aperçu de la caméra iPhone.")
                .foregroundStyle(.secondary)

            if controller.windows.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "rectangle.on.rectangle")
                        .font(.largeTitle)
                    Text("Aucune fenêtre disponible")
                        .font(.headline)
                    Text("Démarre la recopie de l’iPhone, puis actualise la liste.")
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 4) {
                        ForEach(controller.windows) { window in
                            Button {
                                selectedWindowID = window.id
                            } label: {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(window.applicationName)
                                        .font(.callout.weight(.semibold))
                                    Text(window.title)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(8)
                                .background(
                                    selectedWindowID == window.id
                                        ? Color.accentColor.opacity(0.18)
                                        : Color.clear,
                                    in: RoundedRectangle(cornerRadius: 6)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            if let errorMessage {
                Text(errorMessage)
                    .font(.caption)
                    .foregroundStyle(.red)
            }

            HStack {
                Button("Actualiser") {
                    refresh()
                }
                .disabled(isRefreshing)
                Spacer()
                Button("Annuler") {
                    isPresented = false
                }
                Button("Capturer") {
                    guard let selectedWindowID else { return }
                    onSelect(selectedWindowID)
                    isPresented = false
                }
                .buttonStyle(.borderedProminent)
                .disabled(selectedWindowID == nil || isRefreshing)
            }
        }
        .padding(18)
        .task {
            refresh()
        }
    }

    private func refresh() {
        isRefreshing = true
        errorMessage = nil
        Task {
            defer { isRefreshing = false }
            do {
                try await controller.refreshWindows()
                if !controller.windows.contains(where: { $0.id == selectedWindowID }) {
                    selectedWindowID = controller.windows.first(where: {
                        $0.displayTitle.localizedCaseInsensitiveContains("iPhone")
                    })?.id ?? controller.windows.first?.id
                }
            } catch {
                errorMessage =
                    "\(error.localizedDescription) Vérifie l’autorisation d’enregistrement de l’écran dans Réglages Système > Confidentialité et sécurité."
            }
        }
    }
}
