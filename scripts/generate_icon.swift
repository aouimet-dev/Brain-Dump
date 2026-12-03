import AppKit
import Foundation

let size = NSSize(width: 1024, height: 1024)
let image = NSImage(size: size)

image.lockFocus()

let context = NSGraphicsContext.current!.cgContext

// 1. Draw macOS Squircle Background with Gradient
let rect = NSRect(x: 80, y: 80, width: 864, height: 864)
let cornerRadius: CGFloat = 190.0
let path = NSBezierPath(roundedRect: rect, xRadius: cornerRadius, yRadius: cornerRadius)

// Subtle Shadow
let shadow = NSShadow()
shadow.shadowColor = NSColor.black.withAlphaComponent(0.35)
shadow.shadowOffset = NSSize(width: 0, height: -20)
shadow.shadowBlurRadius = 35
shadow.set()

// Background Gradient (Deep Indigo to Electric Purple / Cyan accent)
let startColor = NSColor(red: 0.08, green: 0.10, blue: 0.18, alpha: 1.0)
let midColor = NSColor(red: 0.15, green: 0.18, blue: 0.35, alpha: 1.0)
let endColor = NSColor(red: 0.30, green: 0.20, blue: 0.55, alpha: 1.0)

let gradient = NSGradient(colors: [startColor, midColor, endColor])!
gradient.draw(in: path, angle: 45)

// 2. Inner Glow Border
NSGraphicsContext.saveGraphicsState()
path.addClip()
let innerBorder = NSBezierPath(roundedRect: rect.insetBy(dx: 4, dy: 4), xRadius: cornerRadius - 4, yRadius: cornerRadius - 4)
NSColor(red: 0.5, green: 0.6, blue: 1.0, alpha: 0.25).setStroke()
innerBorder.lineWidth = 6
innerBorder.stroke()
NSGraphicsContext.restoreGraphicsState()

// 3. Central Glassmorphic Card (Agenda / Calendar Shape)
let cardRect = NSRect(x: 232, y: 232, width: 560, height: 560)
let cardPath = NSBezierPath(roundedRect: cardRect, xRadius: 80, yRadius: 80)

NSGraphicsContext.saveGraphicsState()
let cardShadow = NSShadow()
cardShadow.shadowColor = NSColor.black.withAlphaComponent(0.4)
cardShadow.shadowOffset = NSSize(width: 0, height: -12)
cardShadow.shadowBlurRadius = 24
cardShadow.set()

let cardGrad = NSGradient(colors: [
    NSColor(red: 0.22, green: 0.28, blue: 0.50, alpha: 0.85),
    NSColor(red: 0.12, green: 0.15, blue: 0.30, alpha: 0.90)
])!
cardGrad.draw(in: cardPath, angle: -45)

let cardBorder = NSBezierPath(roundedRect: cardRect.insetBy(dx: 2, dy: 2), xRadius: 78, yRadius: 78)
NSColor(red: 0.6, green: 0.75, blue: 1.0, alpha: 0.4).setStroke()
cardBorder.lineWidth = 4
cardBorder.stroke()
NSGraphicsContext.restoreGraphicsState()

// 4. Accent Header Bar on the Agenda Card
let headerRect = NSRect(x: 232, y: 640, width: 560, height: 152)
let headerPath = NSBezierPath(roundedRect: headerRect, xRadius: 80, yRadius: 80)
let headerGrad = NSGradient(colors: [
    NSColor(red: 0.38, green: 0.35, blue: 0.95, alpha: 1.0),
    NSColor(red: 0.24, green: 0.45, blue: 0.95, alpha: 1.0)
])!
headerGrad.draw(in: headerPath, angle: 0)

// 5. Draw Glowing Brain & Spark Symbol (SF Symbol or Stylized AI Glyph)
let font = NSFont.systemFont(ofSize: 220, weight: .bold)
let text = "⚡"
let attrs: [NSAttributedString.Key: Any] = [
    .font: font,
    .foregroundColor: NSColor.white
]
let str = NSAttributedString(string: text, attributes: attrs)
let strSize = str.size()
let strPoint = NSPoint(x: 512 - (strSize.width / 2), y: 390 - (strSize.height / 2))
str.draw(at: strPoint)

// Mini Accent Dots / Indicators
let dot1 = NSBezierPath(ovalIn: NSRect(x: 320, y: 700, width: 28, height: 28))
NSColor(red: 0.95, green: 0.4, blue: 0.4, alpha: 1.0).setFill()
dot1.fill()

let dot2 = NSBezierPath(ovalIn: NSRect(x: 370, y: 700, width: 28, height: 28))
NSColor(red: 0.95, green: 0.75, blue: 0.3, alpha: 1.0).setFill()
dot2.fill()

let dot3 = NSBezierPath(ovalIn: NSRect(x: 420, y: 700, width: 28, height: 28))
NSColor(red: 0.3, green: 0.85, blue: 0.5, alpha: 1.0).setFill()
dot3.fill()

image.unlockFocus()

// Save to PNG
guard let tiffData = image.tiffRepresentation,
      let bitmap = NSBitmapImageRep(data: tiffData),
      let pngData = bitmap.representation(using: .png, properties: [:]) else {
    fatalError("Failed to convert image to PNG")
}

let outputPath = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "icon_1024.png"
let url = URL(fileURLWithPath: outputPath)
try pngData.write(to: url)
print("✅ Generated \(outputPath)")
