import Cocoa
import CoreGraphics
import Foundation

let width = 1920
let height = 1080
let fps = 24
let introFrames = 36   // 1.5s intro
let loopFrames = 48    // 2.0s seamless loop

let buildDir = "/tmp/rowdeck_bootanim_build"
let part0Dir = "\(buildDir)/part0"
let part1Dir = "\(buildDir)/part1"

let fm = FileManager.default
try? fm.removeItem(atPath: buildDir)
try fm.createDirectory(atPath: part0Dir, withIntermediateDirectories: true)
try fm.createDirectory(atPath: part1Dir, withIntermediateDirectories: true)

func easeOutCubic(_ t: CGFloat) -> CGFloat {
    let x = max(0, min(1, t))
    let inv = 1.0 - x
    return 1.0 - inv * inv * inv
}

func easeInOutSine(_ t: CGFloat) -> CGFloat {
    let x = max(0, min(1, t))
    return -(cos(.pi * x) - 1.0) / 2.0
}

func clamp01(_ x: CGFloat) -> CGFloat {
    return max(0, min(1, x))
}

func rgba(_ r: CGFloat, _ g: CGFloat, _ b: CGFloat, _ a: CGFloat = 1.0) -> CGColor {
    return CGColor(colorSpace: CGColorSpaceCreateDeviceRGB(), components: [r/255.0, g/255.0, b/255.0, a])!
}

func drawCenteredAttributedText(
    in ctx: CGContext,
    attrString: NSAttributedString,
    centerX: CGFloat,
    centerY: CGFloat,
    alpha: CGFloat
) {
    guard alpha > 0.005 else { return }
    ctx.saveGState()
    ctx.setAlpha(alpha)
    let line = CTLineCreateWithAttributedString(attrString)
    let bounds = CTLineGetBoundsWithOptions(line, .useOpticalBounds)
    let drawX = centerX - bounds.width / 2.0 - bounds.origin.x
    let drawY = centerY - bounds.height / 2.0 - bounds.origin.y
    ctx.textMatrix = .identity
    ctx.textPosition = CGPoint(x: drawX, y: drawY)
    CTLineDraw(line, ctx)
    ctx.restoreGState()
}

func drawRocketEmblem(
    in ctx: CGContext,
    cx: CGFloat,
    cy: CGFloat,
    scale: CGFloat,
    alpha: CGFloat,
    flamePulse: CGFloat,
    ringPhase: CGFloat
) {
    guard alpha > 0.005 else { return }
    ctx.saveGState()
    ctx.setAlpha(alpha)

    // Expanding telemetry / water ripple rings behind emblem
    for i in 0..<2 {
        let p = (ringPhase + CGFloat(i) * 0.5).truncatingRemainder(dividingBy: 1.0)
        let radius = (74.0 + p * 115.0) * scale
        let ringAlpha = (1.0 - p) * (1.0 - p) * 0.45 * alpha
        if ringAlpha > 0.01 {
            ctx.saveGState()
            ctx.setStrokeColor(rgba(34, 211, 238, ringAlpha))
            ctx.setLineWidth(2.5 * scale * (1.0 - p * 0.4))
            ctx.addArc(center: CGPoint(x: cx, y: cy), radius: radius, startAngle: 0, endAngle: .pi * 2, clockwise: false)
            ctx.strokePath()
            ctx.restoreGState()
        }
    }

    // Subtle glowing medallion backdrop
    let medRadius: CGFloat = 76.0 * scale
    let medColors = [rgba(34, 211, 238, 0.22), rgba(14, 116, 144, 0.08), rgba(6, 14, 26, 0.0)] as CFArray
    if let grad = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: medColors, locations: [0.0, 0.55, 1.0]) {
        ctx.drawRadialGradient(
            grad,
            startCenter: CGPoint(x: cx, y: cy),
            startRadius: 0,
            endCenter: CGPoint(x: cx, y: cy),
            endRadius: medRadius * 1.6,
            options: [.drawsBeforeStartLocation]
        )
    }

    // Outer thin emblem ring
    ctx.setStrokeColor(rgba(34, 211, 238, 0.42))
    ctx.setLineWidth(2.0 * scale)
    ctx.addArc(center: CGPoint(x: cx, y: cy), radius: medRadius, startAngle: 0, endAngle: .pi * 2, clockwise: false)
    ctx.strokePath()

    // Subtle dark fill inside ring
    ctx.setFillColor(rgba(10, 22, 40, 0.72))
    ctx.addArc(center: CGPoint(x: cx, y: cy), radius: medRadius - 1.5 * scale, startAngle: 0, endAngle: .pi * 2, clockwise: false)
    ctx.fillPath()

    // Thruster exhaust flame (warm amber-gold to cyan tip)
    let flameLen = (34.0 + flamePulse * 14.0) * scale
    let flameTopY = cy - 22.0 * scale
    ctx.saveGState()
    let outerFlame = CGMutablePath()
    outerFlame.move(to: CGPoint(x: cx - 12.0 * scale, y: flameTopY))
    outerFlame.addQuadCurve(
        to: CGPoint(x: cx, y: flameTopY - flameLen),
        control: CGPoint(x: cx - 10.0 * scale, y: flameTopY - flameLen * 0.58)
    )
    outerFlame.addQuadCurve(
        to: CGPoint(x: cx + 12.0 * scale, y: flameTopY),
        control: CGPoint(x: cx + 10.0 * scale, y: flameTopY - flameLen * 0.58)
    )
    outerFlame.closeSubpath()
    ctx.addPath(outerFlame)
    ctx.clip()
    let flameColors = [rgba(251, 191, 36, 0.95), rgba(245, 158, 11, 0.85), rgba(34, 211, 238, 0.0)] as CFArray
    if let fGrad = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: flameColors, locations: [0.0, 0.45, 1.0]) {
        ctx.drawLinearGradient(
            fGrad,
            start: CGPoint(x: cx, y: flameTopY),
            end: CGPoint(x: cx, y: flameTopY - flameLen),
            options: []
        )
    }
    ctx.restoreGState()

    // Inner white-hot flame core
    let innerFlame = CGMutablePath()
    let innerLen = flameLen * 0.52
    innerFlame.move(to: CGPoint(x: cx - 5.5 * scale, y: flameTopY))
    innerFlame.addQuadCurve(to: CGPoint(x: cx, y: flameTopY - innerLen), control: CGPoint(x: cx - 4.0 * scale, y: flameTopY - innerLen * 0.6))
    innerFlame.addQuadCurve(to: CGPoint(x: cx + 5.5 * scale, y: flameTopY), control: CGPoint(x: cx + 4.0 * scale, y: flameTopY - innerLen * 0.6))
    innerFlame.closeSubpath()
    ctx.setFillColor(rgba(255, 251, 235, 0.95))
    ctx.addPath(innerFlame)
    ctx.fillPath()

    // Left & right sleek rocket fins (electric cyan)
    let leftFin = CGMutablePath()
    leftFin.move(to: CGPoint(x: cx - 15.0 * scale, y: cy - 6.0 * scale))
    leftFin.addLine(to: CGPoint(x: cx - 32.0 * scale, y: cy - 26.0 * scale))
    leftFin.addLine(to: CGPoint(x: cx - 15.0 * scale, y: cy - 22.0 * scale))
    leftFin.closeSubpath()
    ctx.setFillColor(rgba(34, 211, 238, 0.92))
    ctx.addPath(leftFin)
    ctx.fillPath()

    let rightFin = CGMutablePath()
    rightFin.move(to: CGPoint(x: cx + 15.0 * scale, y: cy - 6.0 * scale))
    rightFin.addLine(to: CGPoint(x: cx + 32.0 * scale, y: cy - 26.0 * scale))
    rightFin.addLine(to: CGPoint(x: cx + 15.0 * scale, y: cy - 22.0 * scale))
    rightFin.closeSubpath()
    ctx.addPath(rightFin)
    ctx.fillPath()

    // Rocket fuselage (clean geometric racing-shell nosecone)
    let body = CGMutablePath()
    body.move(to: CGPoint(x: cx, y: cy + 44.0 * scale))
    body.addCurve(
        to: CGPoint(x: cx + 18.0 * scale, y: cy - 10.0 * scale),
        control1: CGPoint(x: cx + 15.0 * scale, y: cy + 26.0 * scale),
        control2: CGPoint(x: cx + 20.0 * scale, y: cy + 6.0 * scale)
    )
    body.addLine(to: CGPoint(x: cx + 12.0 * scale, y: cy - 22.0 * scale))
    body.addLine(to: CGPoint(x: cx - 12.0 * scale, y: cy - 22.0 * scale))
    body.addLine(to: CGPoint(x: cx - 18.0 * scale, y: cy - 10.0 * scale))
    body.addCurve(
        to: CGPoint(x: cx, y: cy + 44.0 * scale),
        control1: CGPoint(x: cx - 20.0 * scale, y: cy + 6.0 * scale),
        control2: CGPoint(x: cx - 15.0 * scale, y: cy + 26.0 * scale)
    )
    body.closeSubpath()

    ctx.saveGState()
    ctx.addPath(body)
    ctx.clip()
    let bodyColors = [rgba(248, 250, 252, 1.0), rgba(203, 213, 225, 1.0)] as CFArray
    if let bGrad = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: bodyColors, locations: [0.0, 1.0]) {
        ctx.drawLinearGradient(
            bGrad,
            start: CGPoint(x: cx - 18.0 * scale, y: cy + 40.0 * scale),
            end: CGPoint(x: cx + 18.0 * scale, y: cy - 22.0 * scale),
            options: []
        )
    }
    ctx.restoreGState()

    // Cockpit porthole (deep navy + glowing cyan core)
    ctx.setFillColor(rgba(6, 14, 26, 1.0))
    ctx.addArc(center: CGPoint(x: cx, y: cy + 8.0 * scale), radius: 8.5 * scale, startAngle: 0, endAngle: .pi * 2, clockwise: false)
    ctx.fillPath()
    ctx.setFillColor(rgba(34, 211, 238, 1.0))
    ctx.addArc(center: CGPoint(x: cx, y: cy + 8.0 * scale), radius: 5.5 * scale, startAngle: 0, endAngle: .pi * 2, clockwise: false)
    ctx.fillPath()

    ctx.restoreGState()
}

func makeWordmark() -> NSAttributedString {
    let font = NSFont.systemFont(ofSize: 124, weight: .heavy)
    let result = NSMutableAttributedString()
    let rowAttrs: [NSAttributedString.Key: Any] = [
        .font: font,
        .foregroundColor: NSColor(calibratedRed: 248/255, green: 250/255, blue: 252/255, alpha: 1.0),
        .kern: 16.0
    ]
    let deckAttrs: [NSAttributedString.Key: Any] = [
        .font: font,
        .foregroundColor: NSColor(calibratedRed: 34/255, green: 211/255, blue: 238/255, alpha: 1.0),
        .kern: 16.0
    ]
    result.append(NSAttributedString(string: "ROW", attributes: rowAttrs))
    result.append(NSAttributedString(string: "DECK", attributes: deckAttrs))
    return result
}

func makeSubtitle() -> NSAttributedString {
    let font = NSFont.systemFont(ofSize: 25, weight: .semibold)
    let attrs: [NSAttributedString.Key: Any] = [
        .font: font,
        .foregroundColor: NSColor(calibratedRed: 148/255, green: 163/255, blue: 184/255, alpha: 1.0),
        .kern: 10.0
    ]
    return NSAttributedString(string: "HYDROW PERFORMANCE CONSOLE", attributes: attrs)
}

let wordmarkAttr = makeWordmark()
let subtitleAttr = makeSubtitle()

func renderFrame(
    to path: String,
    emblemAlpha: CGFloat,
    emblemOffsetY: CGFloat,
    wordmarkAlpha: CGFloat,
    wordmarkOffsetY: CGFloat,
    barProgress: CGFloat,
    subtitleAlpha: CGFloat,
    flamePulse: CGFloat,
    ringPhase: CGFloat,
    shimmerPhase: CGFloat
) throws {
    guard let rep = NSBitmapImageRep(
        bitmapDataPlanes: nil,
        pixelsWide: width,
        pixelsHigh: height,
        bitsPerSample: 8,
        samplesPerPixel: 4,
        hasAlpha: true,
        isPlanar: false,
        colorSpaceName: .deviceRGB,
        bytesPerRow: width * 4,
        bitsPerPixel: 32
    ) else {
        throw NSError(domain: "RowDeckBoot", code: 1)
    }

    guard let nsCtx = NSGraphicsContext(bitmapImageRep: rep) else {
        throw NSError(domain: "RowDeckBoot", code: 2)
    }
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = nsCtx
    let ctx = nsCtx.cgContext

    let cx = CGFloat(width) / 2.0
    let cy = CGFloat(height) / 2.0

    // Deep midnight navy background (#060E1A)
    ctx.setFillColor(rgba(6, 14, 26, 1.0))
    ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))

    // Subtle radial ambient glow behind center (startRadius 0 so no center hole)
    let bgColors = [rgba(14, 34, 64, 0.72), rgba(8, 20, 38, 0.30), rgba(6, 14, 26, 0.0)] as CFArray
    if let bgGrad = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: bgColors, locations: [0.0, 0.5, 1.0]) {
        ctx.drawRadialGradient(
            bgGrad,
            startCenter: CGPoint(x: cx, y: cy + 50),
            startRadius: 0,
            endCenter: CGPoint(x: cx, y: cy + 50),
            endRadius: 720,
            options: [.drawsBeforeStartLocation]
        )
    }

    // Rocket emblem
    drawRocketEmblem(
        in: ctx,
        cx: cx,
        cy: cy + 150.0 + emblemOffsetY,
        scale: 1.22,
        alpha: emblemAlpha,
        flamePulse: flamePulse,
        ringPhase: ringPhase
    )

    // ROWDECK wordmark
    drawCenteredAttributedText(
        in: ctx,
        attrString: wordmarkAttr,
        centerX: cx,
        centerY: cy - 58.0 + wordmarkOffsetY,
        alpha: wordmarkAlpha
    )

    // Sleek cyan-to-gold accent bar + traveling telemetry shimmer
    if barProgress > 0.005 {
        let fullBarW: CGFloat = 650.0
        let barW = fullBarW * barProgress
        let barH: CGFloat = 4.5
        let barY = cy - 144.0
        let barRect = CGRect(x: cx - barW / 2.0, y: barY, width: barW, height: barH)

        ctx.saveGState()
        let barPath = CGPath(roundedRect: barRect, cornerWidth: 2.25, cornerHeight: 2.25, transform: nil)
        ctx.addPath(barPath)
        ctx.clip()

        let barColors = [rgba(34, 211, 238, 0.20), rgba(34, 211, 238, 0.90), rgba(251, 191, 36, 0.85), rgba(34, 211, 238, 0.20)] as CFArray
        if let grad = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: barColors, locations: [0.0, 0.35, 0.65, 1.0]) {
            ctx.drawLinearGradient(
                grad,
                start: CGPoint(x: barRect.minX, y: barY),
                end: CGPoint(x: barRect.maxX, y: barY),
                options: []
            )
        }

        // Traveling bright pulse along the bar (seamless during loop)
        if shimmerPhase >= 0 {
            let pulseX = (cx - fullBarW / 2.0 - 100.0) + shimmerPhase * (fullBarW + 200.0)
            let pColors = [rgba(255, 255, 255, 0.0), rgba(255, 255, 255, 0.95), rgba(255, 255, 255, 0.0)] as CFArray
            if let pGrad = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: pColors, locations: [0.0, 0.5, 1.0]) {
                ctx.drawLinearGradient(
                    pGrad,
                    start: CGPoint(x: pulseX - 90.0, y: barY),
                    end: CGPoint(x: pulseX + 90.0, y: barY),
                    options: []
                )
            }
        }
        ctx.restoreGState()
    }

    // Subtitle
    drawCenteredAttributedText(
        in: ctx,
        attrString: subtitleAttr,
        centerX: cx,
        centerY: cy - 194.0,
        alpha: subtitleAlpha
    )

    NSGraphicsContext.restoreGraphicsState()

    guard let jpgData = rep.representation(using: .jpeg, properties: [.compressionFactor: 0.92]) else {
        throw NSError(domain: "RowDeckBoot", code: 3)
    }
    try jpgData.write(to: URL(fileURLWithPath: path))
}

print("Rendering \(introFrames) intro frames (part0)...")
for i in 0..<introFrames {
    let t = CGFloat(i) / CGFloat(introFrames - 1)
    let emblemT = easeOutCubic(clamp01(t / 0.55))
    let wordmarkT = easeOutCubic(clamp01((t - 0.18) / 0.52))
    let barT = easeInOutSine(clamp01((t - 0.35) / 0.45))
    let subT = easeOutCubic(clamp01((t - 0.58) / 0.38))

    let flamePulse = 0.5 + 0.5 * sin(t * .pi * 2.0) * 0.6
    let ringPhase = (t * 0.5).truncatingRemainder(dividingBy: 1.0)

    let filename = String(format: "%@/frame_%04d.jpg", part0Dir, i)
    try renderFrame(
        to: filename,
        emblemAlpha: emblemT,
        emblemOffsetY: (1.0 - emblemT) * -46.0,
        wordmarkAlpha: wordmarkT,
        wordmarkOffsetY: (1.0 - wordmarkT) * -28.0,
        barProgress: barT,
        subtitleAlpha: subT * 0.90,
        flamePulse: flamePulse,
        ringPhase: ringPhase,
        shimmerPhase: -1.0
    )
}

print("Rendering \(loopFrames) seamless loop frames (part1)...")
for i in 0..<loopFrames {
    let t = CGFloat(i) / CGFloat(loopFrames)
    let floatY = sin(t * .pi * 2.0) * 4.5
    let flamePulse = 0.5 + 0.5 * sin(t * .pi * 4.0)
    let ringPhase = (0.5 + t).truncatingRemainder(dividingBy: 1.0)
    let shimmerPhase = t

    let filename = String(format: "%@/frame_%04d.jpg", part1Dir, i)
    try renderFrame(
        to: filename,
        emblemAlpha: 1.0,
        emblemOffsetY: floatY,
        wordmarkAlpha: 1.0,
        wordmarkOffsetY: 0.0,
        barProgress: 1.0,
        subtitleAlpha: 0.90,
        flamePulse: flamePulse,
        ringPhase: ringPhase,
        shimmerPhase: shimmerPhase
    )
}

// Write desc.txt with Unix LF and trailing newline
let desc = "\(width) \(height) \(fps)\np 1 0 part0\np 0 0 part1\n"
try desc.write(toFile: "\(buildDir)/desc.txt", atomically: true, encoding: .utf8)

print("Done rendering frames to \(buildDir)")
