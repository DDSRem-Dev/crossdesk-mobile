import SwiftUI

// MARK: - Canonical Liquid Glass Design Tokens (Duoasa/Liquid-Glass-Design-Spec)

enum LGColors {
    // Luminous Pastel Accents
    static let blue = Color(red: 0.36, green: 0.58, blue: 0.98)                 // #5C94FA
    static let emerald = Color(red: 0.30, green: 0.86, blue: 0.56)              // #4CDB90
    static let emeraldGlassTint = Color(red: 0.18, green: 0.86, blue: 0.48).opacity(0.40)
    static let emeraldSolidFallback = Color(red: 0.16, green: 0.72, blue: 0.42) // #29B86B
    static let amber = Color(red: 0.98, green: 0.75, blue: 0.32)                // #FABE52
    static let violet = Color(red: 0.68, green: 0.56, blue: 1.00)               // #AD8FFF
    static let cyan = Color(red: 0.32, green: 0.82, blue: 0.92)                 // #52D1EB
    static let coral = Color(red: 1.00, green: 0.48, blue: 0.46)                // #FF7A75

    // Dark Surfaces
    static let canvasBase = Color(red: 0.039, green: 0.047, blue: 0.071)        // #0A0C12
    static let scrimTop = Color(white: 0.062).opacity(0.84)
    static let scrimBottom = Color(white: 0.080).opacity(0.90)
    static let insetCard = Color.black.opacity(0.22)
    static let insetCardSolid = Color.black.opacity(0.40)
    static let drawerInsetCard = Color.black.opacity(0.28)
    static let inputField = Color.black.opacity(0.36)
    static let statusPill = Color.black.opacity(0.24)
    static let segmentTrack = Color.black.opacity(0.28)
    static let islandDarkCardFill = Color(white: 0.06).opacity(0.64)
    static let solidShellFallback = Color(red: 0.063, green: 0.075, blue: 0.110)

    // Dark Ink
    static let inkPrimary = Color.white.opacity(0.96)
    static let inkSecondary = Color.white.opacity(0.62)
    static let inkTertiary = Color.white.opacity(0.46)
    static let onPrimaryGlassButton = Color(red: 0.059, green: 0.059, blue: 0.059)         // #0F0F0F
    static let onPrimaryGlassButtonDisabled = Color(red: 0.259, green: 0.259, blue: 0.259) // #424242

    // Borders & Hairlines
    static let cardSubtleStroke = Color.white.opacity(0.08)
    static let hairlineDivider = Color.white.opacity(0.07)
    static let focusRing = Color.white.opacity(0.38)
    static let highContrastStroke = Color.white.opacity(0.30)

    static func topLitBorder(highContrast: Bool) -> LinearGradient {
        LinearGradient(
            colors: highContrast
                ? [Color.white.opacity(0.44), Color.white.opacity(0.20), Color.white.opacity(0.04)]
                : [Color.white.opacity(0.24), Color.white.opacity(0.08), Color.white.opacity(0.04)],
            startPoint: .top,
            endPoint: .bottom
        )
    }
}

enum LGRadius {
    static let xs: CGFloat = 8
    static let sm: CGFloat = 10
    static let md: CGFloat = 12
    static let lg: CGFloat = 14
    static let xl: CGFloat = 16
    static let xxl: CGFloat = 22
    static let xxxl: CGFloat = 24
    static let xxxxl: CGFloat = 26
}

enum LGControlHeight {
    static let xs: CGFloat = 20
    static let sm: CGFloat = 28
    static let md: CGFloat = 36
    static let lg: CGFloat = 44
}

enum LGMotion {
    static let press = Animation.easeOut(duration: 0.09)
    static let iconPress = Animation.easeOut(duration: 0.08)
    static let disclosure = Animation.timingCurve(0.22, 1, 0.36, 1, duration: 0.24)
    static let stageTransition = Animation.timingCurve(0.22, 1, 0.36, 1, duration: 0.38)
    static let numericSpring = Animation.spring(response: 0.28, dampingFraction: 0.84)
}

enum LGAuroraPreset {
    case brandBlue
    case substageIndigo
    case activeEmerald
    case warningAmber

    var stop0: Color {
        switch self {
        case .brandBlue: return Color(red: 0.15, green: 0.39, blue: 0.92)
        case .substageIndigo: return Color(red: 0.26, green: 0.22, blue: 0.79)
        case .activeEmerald: return Color(red: 0.02, green: 0.59, blue: 0.41)
        case .warningAmber: return Color(red: 0.76, green: 0.25, blue: 0.05)
        }
    }

    var stop1: Color {
        switch self {
        case .brandBlue: return Color(red: 0.22, green: 0.74, blue: 0.97)
        case .substageIndigo: return Color(red: 0.51, green: 0.55, blue: 0.97)
        case .activeEmerald: return Color(red: 0.20, green: 0.83, blue: 0.60)
        case .warningAmber: return Color(red: 0.98, green: 0.57, blue: 0.24)
        }
    }

    var stop2: Color {
        switch self {
        case .brandBlue: return Color(red: 0.31, green: 0.27, blue: 0.90)
        case .substageIndigo: return Color(red: 0.43, green: 0.16, blue: 0.85)
        case .activeEmerald: return Color(red: 0.01, green: 0.52, blue: 0.78)
        case .warningAmber: return Color(red: 0.75, green: 0.09, blue: 0.36)
        }
    }

    var radialAccent: Color {
        switch self {
        case .brandBlue: return LGColors.blue
        case .substageIndigo: return LGColors.violet
        case .activeEmerald: return LGColors.emerald
        case .warningAmber: return LGColors.amber
        }
    }
}

// MARK: - Layer 1 + 2: Dark Micro-Aurora Backdrop

struct LGAuroraBackground: View {
    let preset: LGAuroraPreset
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        ZStack {
            LinearGradient(
                colors: [
                    Color(red: 0.047, green: 0.059, blue: 0.094),
                    Color(red: 0.039, green: 0.047, blue: 0.071),
                    Color(red: 0.047, green: 0.055, blue: 0.086)
                ],
                startPoint: .top,
                endPoint: .bottom
            )

            if !reduceTransparency {
                GeometryReader { proxy in
                    let size = max(proxy.size.width, proxy.size.height)
                    ZStack {
                        RadialGradient(
                            colors: [preset.stop0.opacity(0.24), preset.stop0.opacity(0.06), .clear],
                            center: UnitPoint(x: 0.16, y: 0.08),
                            startRadius: 10,
                            endRadius: size * 0.68
                        )
                        RadialGradient(
                            colors: [preset.stop1.opacity(0.16), preset.stop1.opacity(0.04), .clear],
                            center: UnitPoint(x: 0.85, y: 0.14),
                            startRadius: 10,
                            endRadius: size * 0.58
                        )
                        RadialGradient(
                            colors: [preset.stop2.opacity(0.14), preset.stop2.opacity(0.03), .clear],
                            center: UnitPoint(x: 0.50, y: 0.94),
                            startRadius: 10,
                            endRadius: size * 0.64
                        )
                        RadialGradient(
                            colors: [preset.radialAccent.opacity(0.15), .clear],
                            center: UnitPoint(x: 0.50, y: -0.02),
                            startRadius: 10,
                            endRadius: max(proxy.size.width * 0.65, 280)
                        )
                    }
                }
            }
        }
        .ignoresSafeArea()
        .allowsHitTesting(false)
    }
}

// MARK: - Optical Grouping (GlassEffectContainer on iOS 26+)

struct LGGlassGroup<Content: View>: View {
    let spacing: CGFloat
    @ViewBuilder let content: () -> Content

    init(spacing: CGFloat = 10, @ViewBuilder content: @escaping () -> Content) {
        self.spacing = spacing
        self.content = content
    }

    var body: some View {
        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: spacing) {
                content()
            }
        } else {
            content()
        }
    }
}

// MARK: - Adjustable Hermite Smoothstep Dark Feathered Glass Shell (Spec §2.4)

struct LGFeatherConfig {
    var startOpacity: Double = 0.86
    var floorOpacity: Double = 0.64
    var anchorRatio: Double = 0.14
    var featherRatio: Double = 0.68
    var curvePower: Double = 1.55

    static let drawer = LGFeatherConfig(startOpacity: 0.84, floorOpacity: 0.64, anchorRatio: 0.14, featherRatio: 0.68, curvePower: 1.55)
    static let dock = LGFeatherConfig(startOpacity: 0.72, floorOpacity: 0.46, anchorRatio: 0.10, featherRatio: 0.70, curvePower: 1.65)
    static let clearOverlay = LGFeatherConfig(startOpacity: 0.62, floorOpacity: 0.24, anchorRatio: 0.08, featherRatio: 0.74, curvePower: 1.80)
    static let heroCard = LGFeatherConfig(startOpacity: 0.44, floorOpacity: 0.22, anchorRatio: 0.08, featherRatio: 0.72, curvePower: 1.60)

    func stops(samples: Int = 10) -> [Gradient.Stop] {
        (0..<samples).map { i in
            let p = Double(i) / Double(max(1, samples - 1))
            let alpha: Double
            if p <= anchorRatio {
                alpha = startOpacity
            } else if p >= anchorRatio + featherRatio || featherRatio <= 0.001 {
                alpha = floorOpacity
            } else {
                let t = (p - anchorRatio) / featherRatio
                let s = t * t * (3.0 - 2.0 * t)
                let decay = pow(max(0.0, 1.0 - s), curvePower)
                alpha = floorOpacity + (startOpacity - floorOpacity) * decay
            }
            return Gradient.Stop(
                color: Color(red: 0.043, green: 0.055, blue: 0.086).opacity(max(0, min(1, alpha))),
                location: p
            )
        }
    }
}

/// Native analytical rounded-rectangle Liquid Glass shell with 4-tier OS + accessibility fallback.
struct LGRoundedGlassBackground: View {
    let cornerRadius: CGFloat
    var feather: LGFeatherConfig = .drawer
    var accentGlow: Color? = LGColors.blue

    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let highContrast = (contrast == .increased)

        ZStack {
            if reduceTransparency {
                shape.fill(LGColors.solidShellFallback.opacity(0.98))
            } else if #available(iOS 26.0, *) {
                // Spec §2.3 & §6.2: clear glass + adjustable smoothstep dark feathered gradient
                Color.clear
                    .glassEffect(.clear, in: shape)
                LinearGradient(stops: feather.stops(), startPoint: .top, endPoint: .bottom)
                    .clipShape(shape)
                    .allowsHitTesting(false)
            } else {
                shape.fill(.ultraThinMaterial)
                LinearGradient(stops: feather.stops(), startPoint: .top, endPoint: .bottom)
                    .clipShape(shape)
                    .allowsHitTesting(false)
            }

            if let accentGlow, !reduceTransparency {
                RadialGradient(
                    colors: [accentGlow.opacity(0.14), .clear],
                    center: .top,
                    startRadius: 4,
                    endRadius: 220
                )
                .clipShape(shape)
                .allowsHitTesting(false)
            }
        }
        .overlay {
            if reduceTransparency {
                shape.strokeBorder(LGColors.highContrastStroke, lineWidth: 0.75)
            } else if #available(iOS 26.0, *) {
                shape.strokeBorder(
                    LGColors.topLitBorder(highContrast: highContrast),
                    lineWidth: highContrast ? 0.75 : 0.65
                )
            } else {
                shape.strokeBorder(LGColors.topLitBorder(highContrast: highContrast), lineWidth: 0.75)
            }
        }
        .clipShape(shape)
    }
}

/// Native analytical Capsule Liquid Glass shell (status/HUD pills, banners, VK combo pills).
struct LGCapsuleGlassBackground: View {
    var feather: LGFeatherConfig = .dock
    var accentTint: Color? = nil

    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        let shape = Capsule(style: .continuous)
        ZStack {
            if reduceTransparency {
                shape.fill(LGColors.solidShellFallback.opacity(0.98))
            } else if #available(iOS 26.0, *) {
                // Spec §2.3 separatesTint pattern: dark fill underneath + .clear glass on top
                if let accentTint {
                    shape.fill(accentTint.opacity(0.20))
                } else {
                    LinearGradient(stops: feather.stops(), startPoint: .top, endPoint: .bottom)
                        .clipShape(shape)
                }
                Color.clear.glassEffect(.clear, in: shape)
            } else {
                shape.fill(.ultraThinMaterial)
                shape.fill((accentTint ?? LGColors.solidShellFallback).opacity(accentTint != nil ? 0.24 : 0.56))
            }
        }
        .overlay {
            shape.strokeBorder(
                reduceTransparency || contrast == .increased
                    ? LGColors.highContrastStroke
                    : Color.white.opacity(0.20),
                lineWidth: 0.65
            )
        }
    }
}

/// Native analytical Circle Liquid Glass orb (Floating Ball, circular icon buttons, VK single keys).
struct LGCircleGlassBackground: View {
    var accentTint: Color? = LGColors.blue
    var active: Bool = false

    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        let shape = Circle()
        ZStack {
            if reduceTransparency {
                shape.fill(active ? (accentTint ?? LGColors.blue) : LGColors.solidShellFallback.opacity(0.96))
            } else if #available(iOS 26.0, *) {
                shape.fill(active
                           ? (accentTint ?? LGColors.blue).opacity(0.42)
                           : Color(red: 0.055, green: 0.070, blue: 0.115).opacity(0.54))
                Color.clear.glassEffect(.clear, in: shape)
            } else {
                shape.fill(.ultraThinMaterial)
                shape.fill(active
                           ? (accentTint ?? LGColors.blue).opacity(0.48)
                           : Color(red: 0.055, green: 0.070, blue: 0.115).opacity(0.58))
            }
        }
        .overlay {
            shape.strokeBorder(
                active
                    ? (accentTint ?? LGColors.blue).opacity(0.85)
                    : (reduceTransparency || contrast == .increased ? LGColors.highContrastStroke : Color.white.opacity(0.28)),
                lineWidth: active ? 1.4 : 0.75
            )
        }
    }
}

// MARK: - Layer 3: Single-Layer Dark Inset Card & 0.5pt Hairline Divider (NO glass-on-glass)

struct LGInsetCard<Content: View>: View {
    var cornerRadius: CGFloat = LGRadius.lg
    var padding: CGFloat = 14
    @ViewBuilder let content: () -> Content

    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        content()
            .padding(padding)
            .background(reduceTransparency ? LGColors.insetCardSolid : LGColors.insetCard, in: shape)
            .overlay {
                shape.strokeBorder(
                    contrast == .increased ? LGColors.highContrastStroke : LGColors.cardSubtleStroke,
                    lineWidth: 0.5
                )
            }
    }
}

struct LGHairlineDivider: View {
    var horizontalInset: CGFloat = 10

    var body: some View {
        Rectangle()
            .fill(LGColors.hairlineDivider)
            .frame(height: 0.5)
            .padding(.horizontal, horizontalInset)
    }
}

// MARK: - Layer 4: Canonical Glass Buttons, Status Pill, Micro-Badge & Text Shadow

struct LGPrimaryGlassButtonStyle: ButtonStyle {
    var compact: Bool = false
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let radius: CGFloat = compact ? LGRadius.sm : LGRadius.lg
        let height: CGFloat = compact ? LGControlHeight.md : LGControlHeight.lg
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        let tintOpacity: Double = !isEnabled ? 0.38 : (configuration.isPressed ? 0.80 : 0.92)

        configuration.label
            .font(.system(size: compact ? 13 : 14, weight: .semibold))
            .foregroundStyle(isEnabled ? LGColors.onPrimaryGlassButton : LGColors.onPrimaryGlassButtonDisabled)
            .frame(minHeight: height)
            .padding(.horizontal, compact ? 12 : 16)
            .background {
                if reduceTransparency {
                    shape.fill(Color.white.opacity(isEnabled ? (configuration.isPressed ? 0.85 : 1.0) : 0.42))
                } else if #available(iOS 26.0, *) {
                    Color.clear
                        .glassEffect(.clear.tint(.white.opacity(tintOpacity)).interactive(true), in: shape)
                } else {
                    shape.fill(Color.white.opacity(tintOpacity))
                }
            }
            .shadow(color: isEnabled && !reduceTransparency ? Color.white.opacity(0.14) : .clear, radius: 14, y: 4)
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? 0.985 : 1.0))
            .animation(reduceMotion ? nil : LGMotion.press, value: configuration.isPressed)
    }
}

struct LGSecondaryGlassButtonStyle: ButtonStyle {
    var compact: Bool = false
    var accent: Color? = nil
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let radius: CGFloat = compact ? LGRadius.sm : LGRadius.lg
        let height: CGFloat = compact ? LGControlHeight.md : LGControlHeight.lg
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        let baseColor = accent ?? Color.white
        let restOpacity: Double = accent != nil ? 0.22 : 0.08
        let pressOpacity: Double = accent != nil ? 0.34 : 0.18
        let tintOpacity: Double = !isEnabled ? 0.03 : (configuration.isPressed ? pressOpacity : restOpacity)

        configuration.label
            .font(.system(size: compact ? 12.5 : 13.5, weight: .medium))
            .foregroundStyle(
                isEnabled
                    ? (accent ?? Color.white.opacity(0.90))
                    : Color.white.opacity(0.40)
            )
            .frame(minHeight: height)
            .padding(.horizontal, compact ? 12 : 16)
            .background {
                if reduceTransparency {
                    shape.fill(baseColor.opacity(isEnabled ? (accent != nil ? 0.28 : 0.10) : 0.04))
                } else if #available(iOS 26.0, *) {
                    Color.clear
                        .glassEffect(.clear.tint(baseColor.opacity(tintOpacity)).interactive(true), in: shape)
                } else {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(baseColor.opacity(tintOpacity))
                }
            }
            .overlay {
                shape.strokeBorder(
                    (accent ?? Color.white).opacity(accent != nil ? 0.42 : 0.14),
                    lineWidth: 0.6
                )
            }
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? 0.985 : 1.0))
            .animation(reduceMotion ? nil : LGMotion.press, value: configuration.isPressed)
    }
}

struct LGCircularGlassIconStyle: ButtonStyle {
    var size: CGFloat = 38
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let tintAlpha: Double = configuration.isPressed ? 0.18 : 0.07
        configuration.label
            .frame(width: size, height: size)
            .background {
                if reduceTransparency {
                    Circle().fill(Color.white.opacity(0.10))
                } else if #available(iOS 26.0, *) {
                    Color.clear
                        .glassEffect(.clear.tint(.white.opacity(tintAlpha)).interactive(true), in: Circle())
                } else {
                    Circle().fill(.ultraThinMaterial)
                    Circle().fill(Color.white.opacity(tintAlpha))
                }
            }
            .overlay {
                Circle().strokeBorder(Color.white.opacity(0.16), lineWidth: 0.6)
            }
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? 0.96 : 1.0))
            .animation(reduceMotion ? nil : LGMotion.iconPress, value: configuration.isPressed)
    }
}

struct LGStatusPill: View {
    let text: String
    let dotColor: Color
    var compact: Bool = false
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
        HStack(spacing: 6) {
            Circle()
                .fill(dotColor)
                .frame(width: 6, height: 6)
                .shadow(color: dotColor.opacity(0.65), radius: 3)
            Text(text)
                .font(.system(size: compact ? 11 : 12, weight: .medium))
                .monospacedDigit()
                .foregroundStyle(LGColors.inkPrimary)
                .lineLimit(1)
        }
        .padding(.horizontal, 10)
        .frame(height: compact ? LGControlHeight.sm : 32)
        .background {
            if reduceTransparency {
                shape.fill(LGColors.solidShellFallback.opacity(0.95))
            } else if #available(iOS 26.0, *) {
                shape.fill(dotColor.opacity(0.10))
                Color.clear.glassEffect(.clear, in: shape)
            } else {
                shape.fill(LGColors.statusPill)
            }
        }
        .overlay {
            shape.strokeBorder(dotColor.opacity(0.28), lineWidth: 0.6)
        }
    }
}

struct LGMicroBadge: View {
    let text: String
    var active: Bool = true
    var accent: Color = LGColors.emerald
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let shape = Capsule(style: .continuous)
        Text(text)
            .font(.system(size: 10, weight: .semibold))
            .foregroundStyle(active ? LGColors.inkPrimary : LGColors.inkSecondary)
            .padding(.horizontal, 6.5)
            .frame(height: LGControlHeight.xs)
            .background {
                if active {
                    if reduceTransparency {
                        shape.fill(accent == LGColors.emerald ? LGColors.emeraldSolidFallback : accent)
                    } else if #available(iOS 26.0, *) {
                        let tint = accent == LGColors.emerald ? LGColors.emeraldGlassTint : accent.opacity(0.38)
                        Color.clear.glassEffect(.clear.tint(tint), in: shape)
                    } else {
                        shape.fill(accent.opacity(0.32))
                    }
                } else {
                    shape.fill(Color.white.opacity(0.08))
                }
            }
            .overlay {
                shape.strokeBorder(
                    active ? accent.opacity(0.55) : LGColors.cardSubtleStroke,
                    lineWidth: 0.5
                )
            }
    }
}

extension View {
    func lgGlassTextShadow(active: Bool = true) -> some View {
        modifier(LGGlassTextShadowModifier(active: active))
    }

    func lgInsetSurface(cornerRadius: CGFloat = LGRadius.lg) -> some View {
        modifier(LGInsetSurfaceModifier(cornerRadius: cornerRadius))
    }

    func lgInputFieldSurface(focused: Bool = false, cornerRadius: CGFloat = LGRadius.md) -> some View {
        modifier(LGInputFieldSurfaceModifier(focused: focused, cornerRadius: cornerRadius))
    }
}

private struct LGGlassTextShadowModifier: ViewModifier {
    let active: Bool
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    func body(content: Content) -> some View {
        content.shadow(
            color: (active && !reduceTransparency) ? Color.black.opacity(0.32) : .clear,
            radius: 2,
            y: 0.5
        )
    }
}

private struct LGInsetSurfaceModifier: ViewModifier {
    let cornerRadius: CGFloat
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        content
            .background(reduceTransparency ? LGColors.insetCardSolid : LGColors.insetCard, in: shape)
            .overlay {
                shape.strokeBorder(
                    contrast == .increased ? LGColors.highContrastStroke : LGColors.cardSubtleStroke,
                    lineWidth: 0.5
                )
            }
    }
}

private struct LGInputFieldSurfaceModifier: ViewModifier {
    let focused: Bool
    let cornerRadius: CGFloat

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        content
            .background(LGColors.inputField, in: shape)
            .overlay {
                shape.strokeBorder(
                    focused ? LGColors.focusRing : LGColors.cardSubtleStroke,
                    lineWidth: focused ? 1.15 : 0.6
                )
            }
    }
}
