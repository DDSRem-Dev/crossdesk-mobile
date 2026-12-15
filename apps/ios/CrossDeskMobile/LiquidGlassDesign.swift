import SwiftUI
import UIKit

// MARK: - Appearance Mode (Follow System / Light / Dark)

enum AppThemeMode: String, CaseIterable, Identifiable {
    case system
    case light
    case dark

    static let storageKey = ThemeMode.preference
    private static let legacyStorageKey = "crossdesk.mobile.app-theme-mode"

    static func migrateLegacyPreferenceIfNeeded() {
        let defaults = UserDefaults.standard
        if defaults.object(forKey: storageKey) == nil,
           let legacy = defaults.string(forKey: legacyStorageKey) {
            defaults.set(legacy, forKey: storageKey)
        }
    }

    var id: String { rawValue }

    var title: String {
        switch self {
        case .system: return NSLocalizedString("跟随系统主题", comment: "")
        case .light: return NSLocalizedString("亮色", comment: "")
        case .dark: return NSLocalizedString("暗色", comment: "")
        }
    }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
}

// MARK: - Canonical Adaptive Liquid Glass Design Tokens (Dark + Light Micro-Aurora)

enum LGColors {
    private static func dynamic(dark: UIColor, light: UIColor) -> Color {
        Color(uiColor: UIColor { traits in
            traits.userInterfaceStyle == .dark ? dark : light
        })
    }

    // Accents (luminous pastel in Dark, WCAG-crisp saturated in Light)
    static let blue = dynamic(
        dark: UIColor(red: 0.36, green: 0.58, blue: 0.98, alpha: 1.0),     // #5C94FA
        light: UIColor(red: 0.145, green: 0.388, blue: 0.922, alpha: 1.0)  // #2563EB
    )
    static let emerald = dynamic(
        dark: UIColor(red: 0.30, green: 0.86, blue: 0.56, alpha: 1.0),     // #4CDB90
        light: UIColor(red: 0.051, green: 0.624, blue: 0.341, alpha: 1.0)  // #0D9F57
    )
    static let emeraldGlassTint = dynamic(
        dark: UIColor(red: 0.18, green: 0.86, blue: 0.48, alpha: 0.40),
        light: UIColor(red: 0.051, green: 0.624, blue: 0.341, alpha: 0.16)
    )
    static let emeraldSolidFallback = dynamic(
        dark: UIColor(red: 0.16, green: 0.72, blue: 0.42, alpha: 1.0),
        light: UIColor(red: 0.051, green: 0.624, blue: 0.341, alpha: 1.0)
    )
    static let amber = dynamic(
        dark: UIColor(red: 0.98, green: 0.75, blue: 0.32, alpha: 1.0),     // #FABE52
        light: UIColor(red: 0.780, green: 0.467, blue: 0.000, alpha: 1.0)  // #C77700
    )
    static let violet = dynamic(
        dark: UIColor(red: 0.68, green: 0.56, blue: 1.00, alpha: 1.0),     // #AD8FFF
        light: UIColor(red: 0.427, green: 0.290, blue: 0.910, alpha: 1.0)  // #6D4AE8
    )
    static let cyan = dynamic(
        dark: UIColor(red: 0.32, green: 0.82, blue: 0.92, alpha: 1.0),     // #52D1EB
        light: UIColor(red: 0.008, green: 0.518, blue: 0.780, alpha: 1.0)  // #0284C7
    )
    static let coral = dynamic(
        dark: UIColor(red: 1.00, green: 0.48, blue: 0.46, alpha: 1.0),     // #FF7A75
        light: UIColor(red: 0.863, green: 0.149, blue: 0.149, alpha: 1.0)  // #DC2626
    )

    // Surfaces
    static let canvasBase = dynamic(
        dark: UIColor(red: 0.039, green: 0.047, blue: 0.071, alpha: 1.0),  // #0A0C12
        light: UIColor(red: 0.949, green: 0.961, blue: 0.988, alpha: 1.0)  // #F2F5FC
    )
    static let scrimTop = dynamic(
        dark: UIColor(white: 0.062, alpha: 0.84),
        light: UIColor(red: 0.98, green: 0.99, blue: 1.0, alpha: 0.88)
    )
    static let scrimBottom = dynamic(
        dark: UIColor(white: 0.080, alpha: 0.90),
        light: UIColor(red: 0.94, green: 0.955, blue: 0.988, alpha: 0.94)
    )
    static let insetCard = dynamic(
        dark: UIColor.black.withAlphaComponent(0.22),
        light: UIColor.white.withAlphaComponent(0.78)
    )
    static let insetCardSolid = dynamic(
        dark: UIColor.black.withAlphaComponent(0.40),
        light: UIColor.white.withAlphaComponent(0.96)
    )
    static let drawerInsetCard = dynamic(
        dark: UIColor.black.withAlphaComponent(0.28),
        light: UIColor.white.withAlphaComponent(0.74)
    )
    static let inputField = dynamic(
        dark: UIColor.black.withAlphaComponent(0.36),
        light: UIColor.white.withAlphaComponent(0.90)
    )
    static let statusPill = dynamic(
        dark: UIColor.black.withAlphaComponent(0.24),
        light: UIColor.white.withAlphaComponent(0.84)
    )
    static let segmentTrack = dynamic(
        dark: UIColor.black.withAlphaComponent(0.28),
        light: UIColor(red: 0.059, green: 0.090, blue: 0.165, alpha: 0.065)
    )
    static let chipSurface = dynamic(
        dark: UIColor.white.withAlphaComponent(0.09),
        light: UIColor(red: 0.059, green: 0.090, blue: 0.165, alpha: 0.065)
    )
    static let islandDarkCardFill = dynamic(
        dark: UIColor(white: 0.06, alpha: 0.64),
        light: UIColor.white.withAlphaComponent(0.88)
    )
    static let solidShellFallback = dynamic(
        dark: UIColor(red: 0.063, green: 0.075, blue: 0.110, alpha: 1.0),
        light: UIColor(red: 0.975, green: 0.982, blue: 0.996, alpha: 1.0)
    )

    // Ink
    static let inkPrimary = dynamic(
        dark: UIColor.white.withAlphaComponent(0.96),
        light: UIColor(red: 0.059, green: 0.090, blue: 0.165, alpha: 0.96)  // #0F172A
    )
    static let inkSecondary = dynamic(
        dark: UIColor.white.withAlphaComponent(0.62),
        light: UIColor(red: 0.278, green: 0.333, blue: 0.412, alpha: 0.88)  // #475569
    )
    static let inkTertiary = dynamic(
        dark: UIColor.white.withAlphaComponent(0.46),
        light: UIColor(red: 0.392, green: 0.455, blue: 0.545, alpha: 0.78)  // #64748B
    )
    static let onPrimaryGlassButton = dynamic(
        dark: UIColor(red: 0.059, green: 0.059, blue: 0.059, alpha: 1.0),  // #0F0F0F
        light: UIColor.white
    )
    static let onPrimaryGlassButtonDisabled = dynamic(
        dark: UIColor(red: 0.259, green: 0.259, blue: 0.259, alpha: 1.0),
        light: UIColor.white.withAlphaComponent(0.72)
    )

    // Borders & Hairlines
    static let cardSubtleStroke = dynamic(
        dark: UIColor.white.withAlphaComponent(0.08),
        light: UIColor(red: 0.059, green: 0.090, blue: 0.165, alpha: 0.09)
    )
    static let hairlineDivider = dynamic(
        dark: UIColor.white.withAlphaComponent(0.07),
        light: UIColor(red: 0.059, green: 0.090, blue: 0.165, alpha: 0.09)
    )
    static let focusRing = dynamic(
        dark: UIColor.white.withAlphaComponent(0.38),
        light: UIColor(red: 0.145, green: 0.388, blue: 0.922, alpha: 0.62)
    )
    static let highContrastStroke = dynamic(
        dark: UIColor.white.withAlphaComponent(0.30),
        light: UIColor(red: 0.059, green: 0.090, blue: 0.165, alpha: 0.26)
    )
    static let glassBorder = dynamic(
        dark: UIColor.white.withAlphaComponent(0.18),
        light: UIColor(red: 0.059, green: 0.090, blue: 0.165, alpha: 0.12)
    )

    static func topLitBorder(highContrast: Bool, isDark: Bool = true) -> LinearGradient {
        if isDark {
            return LinearGradient(
                colors: highContrast
                    ? [Color.white.opacity(0.44), Color.white.opacity(0.20), Color.white.opacity(0.04)]
                    : [Color.white.opacity(0.24), Color.white.opacity(0.08), Color.white.opacity(0.04)],
                startPoint: .top,
                endPoint: .bottom
            )
        }
        return LinearGradient(
            colors: highContrast
                ? [Color.white.opacity(0.95), Color(red: 0.06, green: 0.09, blue: 0.16).opacity(0.22), Color(red: 0.06, green: 0.09, blue: 0.16).opacity(0.14)]
                : [Color.white.opacity(0.92), Color(red: 0.06, green: 0.09, blue: 0.16).opacity(0.09), Color(red: 0.06, green: 0.09, blue: 0.16).opacity(0.06)],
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

// MARK: - Layer 1 + 2: Adaptive Micro-Aurora Backdrop

struct LGAuroraBackground: View {
    let preset: LGAuroraPreset
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        ZStack {
            LinearGradient(
                colors: isDark
                    ? [
                        Color(red: 0.047, green: 0.059, blue: 0.094),
                        Color(red: 0.039, green: 0.047, blue: 0.071),
                        Color(red: 0.047, green: 0.055, blue: 0.086)
                    ]
                    : [
                        Color(red: 0.969, green: 0.978, blue: 0.998),
                        Color(red: 0.945, green: 0.959, blue: 0.988),
                        Color(red: 0.933, green: 0.951, blue: 0.984)
                    ],
                startPoint: .top,
                endPoint: .bottom
            )

            if !reduceTransparency {
                GeometryReader { proxy in
                    let size = max(proxy.size.width, proxy.size.height)
                    ZStack {
                        RadialGradient(
                            colors: [
                                preset.stop0.opacity(isDark ? 0.24 : 0.12),
                                preset.stop0.opacity(isDark ? 0.06 : 0.03),
                                .clear
                            ],
                            center: UnitPoint(x: 0.16, y: 0.08),
                            startRadius: 10,
                            endRadius: size * 0.68
                        )
                        RadialGradient(
                            colors: [
                                preset.stop1.opacity(isDark ? 0.16 : 0.11),
                                preset.stop1.opacity(isDark ? 0.04 : 0.025),
                                .clear
                            ],
                            center: UnitPoint(x: 0.85, y: 0.14),
                            startRadius: 10,
                            endRadius: size * 0.58
                        )
                        RadialGradient(
                            colors: [
                                preset.stop2.opacity(isDark ? 0.14 : 0.07),
                                preset.stop2.opacity(isDark ? 0.03 : 0.015),
                                .clear
                            ],
                            center: UnitPoint(x: 0.50, y: 0.94),
                            startRadius: 10,
                            endRadius: size * 0.64
                        )
                        RadialGradient(
                            colors: [preset.radialAccent.opacity(isDark ? 0.15 : 0.09), .clear],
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

// MARK: - Adjustable Hermite Smoothstep Adaptive Feathered Glass Shell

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

    func stops(samples: Int = 10, isDark: Bool = true) -> [Gradient.Stop] {
        let baseColor = isDark
            ? Color(red: 0.043, green: 0.055, blue: 0.086)
            : Color(red: 0.992, green: 0.996, blue: 1.000)
        let effStart = isDark ? startOpacity : min(0.92, max(0.76, startOpacity + 0.34))
        let effFloor = isDark ? floorOpacity : min(0.84, max(0.62, floorOpacity + 0.40))
        return (0..<samples).map { i in
            let p = Double(i) / Double(max(1, samples - 1))
            let alpha: Double
            if p <= anchorRatio {
                alpha = effStart
            } else if p >= anchorRatio + featherRatio || featherRatio <= 0.001 {
                alpha = effFloor
            } else {
                let t = (p - anchorRatio) / featherRatio
                let s = t * t * (3.0 - 2.0 * t)
                let decay = pow(max(0.0, 1.0 - s), curvePower)
                alpha = effFloor + (effStart - effFloor) * decay
            }
            return Gradient.Stop(
                color: baseColor.opacity(max(0, min(1, alpha))),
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

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let isDark = (colorScheme == .dark)
        let highContrast = (contrast == .increased)

        ZStack {
            if reduceTransparency {
                shape.fill(LGColors.solidShellFallback.opacity(0.98))
            } else if #available(iOS 26.0, *) {
                Color.clear
                    .glassEffect(.clear, in: shape)
                LinearGradient(stops: feather.stops(isDark: isDark), startPoint: .top, endPoint: .bottom)
                    .clipShape(shape)
                    .allowsHitTesting(false)
            } else {
                shape.fill(.ultraThinMaterial)
                LinearGradient(stops: feather.stops(isDark: isDark), startPoint: .top, endPoint: .bottom)
                    .clipShape(shape)
                    .allowsHitTesting(false)
            }

            if let accentGlow, !reduceTransparency {
                RadialGradient(
                    colors: [accentGlow.opacity(isDark ? 0.14 : 0.07), .clear],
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
                    LGColors.topLitBorder(highContrast: highContrast, isDark: isDark),
                    lineWidth: highContrast ? 0.85 : 0.7
                )
            } else {
                shape.strokeBorder(LGColors.topLitBorder(highContrast: highContrast, isDark: isDark), lineWidth: 0.75)
            }
        }
        .shadow(color: isDark || reduceTransparency ? .clear : Color(red: 0.06, green: 0.12, blue: 0.25).opacity(0.06), radius: 14, y: 4)
        .clipShape(shape)
    }
}

/// Native analytical Capsule Liquid Glass shell (status/HUD pills, banners, VK combo pills).
struct LGCapsuleGlassBackground: View {
    var feather: LGFeatherConfig = .dock
    var accentTint: Color? = nil

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        let shape = Capsule(style: .continuous)
        let isDark = (colorScheme == .dark)
        ZStack {
            if reduceTransparency {
                shape.fill(LGColors.solidShellFallback.opacity(0.98))
            } else if #available(iOS 26.0, *) {
                if let accentTint {
                    shape.fill(accentTint.opacity(isDark ? 0.20 : 0.14))
                } else {
                    LinearGradient(stops: feather.stops(isDark: isDark), startPoint: .top, endPoint: .bottom)
                        .clipShape(shape)
                }
                Color.clear.glassEffect(.clear, in: shape)
            } else {
                shape.fill(.ultraThinMaterial)
                shape.fill((accentTint ?? LGColors.solidShellFallback).opacity(accentTint != nil ? (isDark ? 0.24 : 0.16) : (isDark ? 0.56 : 0.78)))
            }
        }
        .overlay {
            shape.strokeBorder(
                reduceTransparency || contrast == .increased
                    ? LGColors.highContrastStroke
                    : (isDark ? Color.white.opacity(0.20) : LGColors.glassBorder),
                lineWidth: 0.65
            )
        }
    }
}

/// Native analytical Circle Liquid Glass orb (Floating Ball, circular icon buttons, VK single keys).
struct LGCircleGlassBackground: View {
    var accentTint: Color? = LGColors.blue
    var active: Bool = false

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        let shape = Circle()
        let isDark = (colorScheme == .dark)
        let idleFill = isDark
            ? Color(red: 0.055, green: 0.070, blue: 0.115).opacity(0.54)
            : Color.white.opacity(0.84)
        ZStack {
            if reduceTransparency {
                shape.fill(active ? (accentTint ?? LGColors.blue) : LGColors.solidShellFallback.opacity(0.96))
            } else if #available(iOS 26.0, *) {
                shape.fill(active ? (accentTint ?? LGColors.blue).opacity(isDark ? 0.42 : 0.24) : idleFill)
                Color.clear.glassEffect(.clear, in: shape)
            } else {
                shape.fill(.ultraThinMaterial)
                shape.fill(active ? (accentTint ?? LGColors.blue).opacity(isDark ? 0.48 : 0.28) : idleFill)
            }
        }
        .overlay {
            shape.strokeBorder(
                active
                    ? (accentTint ?? LGColors.blue).opacity(0.85)
                    : (reduceTransparency || contrast == .increased ? LGColors.highContrastStroke : (isDark ? Color.white.opacity(0.28) : LGColors.glassBorder)),
                lineWidth: active ? 1.4 : 0.75
            )
        }
    }
}

// MARK: - Layer 3: Single-Layer Inset Card & 0.5pt Hairline Divider (NO glass-on-glass)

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
                    lineWidth: 0.6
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
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let isDark = (colorScheme == .dark)
        let radius: CGFloat = compact ? LGRadius.sm : LGRadius.lg
        let height: CGFloat = compact ? LGControlHeight.md : LGControlHeight.lg
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        let baseFill: Color = isDark ? .white : LGColors.blue
        let tintOpacity: Double = !isEnabled ? 0.38 : (configuration.isPressed ? 0.80 : (isDark ? 0.92 : 0.96))

        configuration.label
            .font(.system(size: compact ? 13 : 14, weight: .semibold))
            .foregroundStyle(isEnabled ? LGColors.onPrimaryGlassButton : LGColors.onPrimaryGlassButtonDisabled)
            .frame(minHeight: height)
            .padding(.horizontal, compact ? 12 : 16)
            .background {
                if reduceTransparency {
                    shape.fill(baseFill.opacity(isEnabled ? (configuration.isPressed ? 0.85 : 1.0) : 0.42))
                } else if #available(iOS 26.0, *) {
                    Color.clear
                        .glassEffect(.clear.tint(baseFill.opacity(tintOpacity)).interactive(true), in: shape)
                } else {
                    shape.fill(baseFill.opacity(tintOpacity))
                }
            }
            .shadow(
                color: isEnabled && !reduceTransparency
                    ? (isDark ? Color.white.opacity(0.14) : LGColors.blue.opacity(0.24))
                    : .clear,
                radius: 12,
                y: 4
            )
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? 0.985 : 1.0))
            .animation(reduceMotion ? nil : LGMotion.press, value: configuration.isPressed)
    }
}

struct LGSecondaryGlassButtonStyle: ButtonStyle {
    var compact: Bool = false
    var accent: Color? = nil
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let isDark = (colorScheme == .dark)
        let radius: CGFloat = compact ? LGRadius.sm : LGRadius.lg
        let height: CGFloat = compact ? LGControlHeight.md : LGControlHeight.lg
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        let baseColor = accent ?? (isDark ? Color.white : Color.white)
        let restOpacity: Double = accent != nil ? (isDark ? 0.22 : 0.12) : (isDark ? 0.08 : 0.78)
        let pressOpacity: Double = accent != nil ? (isDark ? 0.34 : 0.22) : (isDark ? 0.18 : 0.92)
        let tintOpacity: Double = !isEnabled ? (isDark ? 0.03 : 0.35) : (configuration.isPressed ? pressOpacity : restOpacity)

        configuration.label
            .font(.system(size: compact ? 12.5 : 13.5, weight: .medium))
            .foregroundStyle(
                isEnabled
                    ? (accent ?? LGColors.inkPrimary)
                    : LGColors.inkTertiary
            )
            .frame(minHeight: height)
            .padding(.horizontal, compact ? 12 : 16)
            .background {
                if reduceTransparency {
                    shape.fill(baseColor.opacity(isEnabled ? (accent != nil ? (isDark ? 0.28 : 0.14) : (isDark ? 0.10 : 0.90)) : 0.04))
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
                    accent != nil
                        ? accent!.opacity(isDark ? 0.42 : 0.36)
                        : (isDark ? Color.white.opacity(0.14) : LGColors.glassBorder),
                    lineWidth: 0.65
                )
            }
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? 0.985 : 1.0))
            .animation(reduceMotion ? nil : LGMotion.press, value: configuration.isPressed)
    }
}

struct LGCircularGlassIconStyle: ButtonStyle {
    var size: CGFloat = 38
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let isDark = (colorScheme == .dark)
        let tintAlpha: Double = isDark
            ? (configuration.isPressed ? 0.18 : 0.07)
            : (configuration.isPressed ? 0.94 : 0.80)
        configuration.label
            .frame(width: size, height: size)
            .background {
                if reduceTransparency {
                    Circle().fill(isDark ? Color.white.opacity(0.10) : Color.white.opacity(0.92))
                } else if #available(iOS 26.0, *) {
                    Color.clear
                        .glassEffect(.clear.tint(.white.opacity(tintAlpha)).interactive(true), in: Circle())
                } else {
                    Circle().fill(.ultraThinMaterial)
                    Circle().fill(Color.white.opacity(tintAlpha))
                }
            }
            .overlay {
                Circle().strokeBorder(LGColors.glassBorder, lineWidth: 0.65)
            }
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? 0.96 : 1.0))
            .animation(reduceMotion ? nil : LGMotion.iconPress, value: configuration.isPressed)
    }
}

struct LGStatusPill: View {
    let text: String
    let dotColor: Color
    var compact: Bool = false
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        let shape = RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
        HStack(spacing: 6) {
            Circle()
                .fill(dotColor)
                .frame(width: 6, height: 6)
                .shadow(color: dotColor.opacity(isDark ? 0.65 : 0.35), radius: 3)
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
                shape.fill(isDark ? dotColor.opacity(0.10) : Color.white.opacity(0.76))
                Color.clear.glassEffect(.clear, in: shape)
            } else {
                shape.fill(LGColors.statusPill)
            }
        }
        .overlay {
            shape.strokeBorder(dotColor.opacity(isDark ? 0.28 : 0.34), lineWidth: 0.65)
        }
    }
}

struct LGMicroBadge: View {
    let text: String
    var active: Bool = true
    var accent: Color = LGColors.emerald
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        let shape = Capsule(style: .continuous)
        Text(text)
            .font(.system(size: 10, weight: .semibold))
            .foregroundStyle(active ? (isDark ? LGColors.inkPrimary : accent) : LGColors.inkSecondary)
            .padding(.horizontal, 6.5)
            .frame(height: LGControlHeight.xs)
            .background {
                if active {
                    if reduceTransparency {
                        shape.fill(accent.opacity(isDark ? 0.85 : 0.16))
                    } else if #available(iOS 26.0, *) {
                        let tint = isDark
                            ? (accent == LGColors.emerald ? LGColors.emeraldGlassTint : accent.opacity(0.38))
                            : accent.opacity(0.14)
                        Color.clear.glassEffect(.clear.tint(tint), in: shape)
                    } else {
                        shape.fill(accent.opacity(isDark ? 0.32 : 0.14))
                    }
                } else {
                    shape.fill(LGColors.chipSurface)
                }
            }
            .overlay {
                shape.strokeBorder(
                    active ? accent.opacity(isDark ? 0.55 : 0.42) : LGColors.cardSubtleStroke,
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
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    func body(content: Content) -> some View {
        content.shadow(
            color: (colorScheme == .dark && active && !reduceTransparency) ? Color.black.opacity(0.32) : .clear,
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
                    lineWidth: 0.6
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
                    lineWidth: focused ? 1.15 : 0.65
                )
            }
    }
}
