import SwiftUI

struct RGBColor: Equatable, Sendable {
    let red: Int
    let green: Int
    let blue: Int

    var swiftUIColor: Color {
        Color(
            .sRGB,
            red: Double(red) / 255,
            green: Double(green) / 255,
            blue: Double(blue) / 255,
            opacity: 1
        )
    }

    var csvValue: String {
        "\(red),\(green),\(blue)"
    }

    static func hsv(hueDegrees: Double, saturationPercent: Int) -> RGBColor {
        let hue = hueDegrees.truncatingRemainder(dividingBy: 360) / 60
        let saturation = Double(saturationPercent) / 100
        let chroma = saturation
        let x = chroma * (1 - abs(hue.truncatingRemainder(dividingBy: 2) - 1))
        let channels: (Double, Double, Double)

        switch hue {
        case 0..<1: channels = (chroma, x, 0)
        case 1..<2: channels = (x, chroma, 0)
        case 2..<3: channels = (0, chroma, x)
        case 3..<4: channels = (0, x, chroma)
        case 4..<5: channels = (x, 0, chroma)
        default: channels = (chroma, 0, x)
        }

        let offset = 1 - chroma
        return RGBColor(
            red: Int(((channels.0 + offset) * 255).rounded()).clamped(to: 0...255),
            green: Int(((channels.1 + offset) * 255).rounded()).clamped(to: 0...255),
            blue: Int(((channels.2 + offset) * 255).rounded()).clamped(to: 0...255)
        )
    }
}

private extension Comparable {
    func clamped(to range: ClosedRange<Self>) -> Self {
        min(max(self, range.lowerBound), range.upperBound)
    }
}

enum TestHue: String, CaseIterable, Identifiable {
    case red = "Rouge"
    case yellow = "Jaune"
    case green = "Vert"
    case cyan = "Cyan"
    case blue = "Bleu"
    case magenta = "Magenta"

    var id: String { rawValue }

    var degrees: Double {
        switch self {
        case .red: 0
        case .yellow: 60
        case .green: 120
        case .cyan: 180
        case .blue: 240
        case .magenta: 300
        }
    }
}
