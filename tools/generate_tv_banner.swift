// Génère la bannière Android TV (640x360, drawable-xhdpi).
// Usage : swift tools/generate_tv_banner.swift app/src/main/res/font/montserrat_variable.ttf app/src/main/res/drawable-xhdpi/tv_banner.png

import Foundation
import CoreGraphics
import CoreText
import ImageIO
import UniformTypeIdentifiers

let args = CommandLine.arguments
let fontPath = args[1], outPath = args[2]
let W = 640, H = 360
let cs = CGColorSpace(name: CGColorSpace.sRGB)!
let ctx = CGContext(data: nil, width: W, height: H, bitsPerComponent: 8, bytesPerRow: 0,
                    space: cs, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
func c(_ hex: UInt32, _ a: CGFloat = 1) -> CGColor {
    CGColor(srgbRed: CGFloat((hex >> 16) & 255) / 255, green: CGFloat((hex >> 8) & 255) / 255,
            blue: CGFloat(hex & 255) / 255, alpha: a)
}
// Fond nuit
ctx.setFillColor(c(0x0B0F1A)); ctx.fill(CGRect(x: 0, y: 0, width: W, height: H))

// Écran + halo (coordonnées CoreGraphics : origine en bas à gauche)
let screen = CGRect(x: 56, y: 120, width: 170, height: 106)
let halo = [c(0x22D3EE), c(0x8B5CF6), c(0xF59E0B)]
var rings: [(CGFloat, CGFloat, CGFloat)] = stride(from: 30.0, through: 1.0, by: -1.0).map {
    (CGFloat($0), 1.6, CGFloat(0.42 * exp(-$0 / 8.0)))
}
rings.append((0.0, 3.0, 1.0))
for (inset, width, alpha) in rings {
    let r = screen.insetBy(dx: -inset, dy: -inset)
    let path = CGPath(roundedRect: r, cornerWidth: 10 + inset, cornerHeight: 10 + inset, transform: nil)
    ctx.saveGState()
    ctx.addPath(path); ctx.setLineWidth(width); ctx.replacePathWithStrokedPath(); ctx.clip()
    let g = CGGradient(colorsSpace: cs, colors: halo.map { $0.copy(alpha: alpha)! } as CFArray,
                       locations: [0, 0.5, 1])!
    ctx.drawLinearGradient(g, start: CGPoint(x: r.minX, y: 0), end: CGPoint(x: r.maxX, y: 0), options: [])
    ctx.restoreGState()
}
ctx.setFillColor(c(0x05070D))
ctx.addPath(CGPath(roundedRect: screen, cornerWidth: 10, cornerHeight: 10, transform: nil)); ctx.fillPath()
ctx.setFillColor(c(0x3A4360))
ctx.addPath(CGPath(roundedRect: CGRect(x: 111, y: 100, width: 60, height: 6), cornerWidth: 3, cornerHeight: 3, transform: nil)); ctx.fillPath()

// Texte en Montserrat (police variable : axe de graisse réglé)
CTFontManagerRegisterFontsForURL(URL(fileURLWithPath: fontPath) as CFURL, .process, nil)
func font(_ size: CGFloat, weight: CGFloat) -> CTFont {
    let base = CTFontCreateWithName("Montserrat" as CFString, size, nil)
    let wght: UInt32 = 0x77676874 // 'wght'
    return CTFontCreateCopyWithAttributes(base, size, nil,
        CTFontDescriptorCreateWithAttributes([kCTFontVariationAttribute: [wght: weight]] as CFDictionary))
}
func draw(_ text: String, _ f: CTFont, _ color: CGColor, kern: CGFloat, x: CGFloat, y: CGFloat) {
    let attr = NSAttributedString(string: text, attributes: [
        NSAttributedString.Key(kCTFontAttributeName as String): f,
        NSAttributedString.Key(kCTForegroundColorAttributeName as String): color,
        NSAttributedString.Key(kCTKernAttributeName as String): kern])
    let line = CTLineCreateWithAttributedString(attr)
    ctx.textPosition = CGPoint(x: x, y: y); CTLineDraw(line, ctx)
}
draw("TV", font(64, weight: 300), c(0xE8ECF4), kern: 6, x: 290, y: 190)
draw("Ambilight", font(46, weight: 300), c(0xE8ECF4), kern: 3, x: 292, y: 130)
// Ligne de halo sous le titre
ctx.saveGState()
ctx.addPath(CGPath(roundedRect: CGRect(x: 294, y: 108, width: 220, height: 3), cornerWidth: 1.5, cornerHeight: 1.5, transform: nil))
ctx.clip()
let g = CGGradient(colorsSpace: cs, colors: halo as CFArray, locations: [0, 0.5, 1])!
ctx.drawLinearGradient(g, start: CGPoint(x: 294, y: 0), end: CGPoint(x: 514, y: 0), options: [])
ctx.restoreGState()

let img = ctx.makeImage()!
let dest = CGImageDestinationCreateWithURL(URL(fileURLWithPath: outPath) as CFURL, UTType.png.identifier as CFString, 1, nil)!
CGImageDestinationAddImage(dest, img, nil); CGImageDestinationFinalize(dest)
print("ok \(outPath)")
