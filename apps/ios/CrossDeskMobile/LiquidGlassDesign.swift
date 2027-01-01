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

// MARK: - Asymmetric Notch / Dynamic Island Cutout Helper (Single-Side Landscape Avoidance)

struct LGCutoutInsets: Equatable {
    let top: CGFloat
    let bottom: CGFloat
    let leading: CGFloat
    let trailing: CGFloat
    let isLandscape: Bool
    let cutoutOnRight: Bool

    static func resolve(safeInsets: EdgeInsets, containerSize: CGSize, baseHorizontal: CGFloat = 14) -> LGCutoutInsets {
        let isLandscape = containerSize.width >= containerSize.height
        if !isLandscape {
            return LGCutoutInsets(
                top: max(10, safeInsets.top),
                bottom: max(10, safeInsets.bottom),
                leading: max(baseHorizontal, safeInsets.leading),
                trailing: max(baseHorizontal, safeInsets.trailing),
                isLandscape: false,
                cutoutOnRight: false
            )
        }

        let scene = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first(where: { $0.activationState == .foregroundActive })
            ?? UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        let orientation = scene?.interfaceOrientation

        let hasSideCutout = safeInsets.leading > 24 || safeInsets.trailing > 24
        let leading: CGFloat
        let trailing: CGFloat
        let cutoutOnRight: Bool

        if hasSideCutout, orientation == .landscapeRight {
            // Dynamic Island / notch is physically on the LEFT edge.
            leading = max(baseHorizontal, safeInsets.leading)
            trailing = baseHorizontal
            cutoutOnRight = false
        } else if hasSideCutout, orientation == .landscapeLeft {
            // Dynamic Island / notch is physically on the RIGHT edge.
            leading = baseHorizontal
            trailing = max(baseHorizontal, safeInsets.trailing)
            cutoutOnRight = true
        } else {
            leading = max(baseHorizontal, safeInsets.leading)
            trailing = max(baseHorizontal, safeInsets.trailing)
            cutoutOnRight = orientation == .landscapeLeft
        }

        return LGCutoutInsets(
            top: max(8, safeInsets.top),
            bottom: max(8, safeInsets.bottom),
            leading: leading,
            trailing: trailing,
            isLandscape: true,
            cutoutOnRight: cutoutOnRight
        )
    }
}

// MARK: - Canonical Adaptive Glacier Mist Liquid Glass Tokens (Light + Dark)

enum LGColors {
    static func dynamic(dark: UIColor, light: UIColor) -> Color {
        Color(uiColor: dynamicUI(dark: dark, light: light))
    }

    static func dynamicUI(dark: UIColor, light: UIColor) -> UIColor {
        UIColor { traits in
            traits.userInterfaceStyle == .dark ? dark : light
        }
    }

    // Glacier Mist Accents — airy glacial sky + aurora mint
    static let blueUI = dynamicUI(
        dark: UIColor(red: 0.220, green: 0.741, blue: 0.973, alpha: 1.0),   // #38BDF8
        light: UIColor(red: 0.008, green: 0.518, blue: 0.780, alpha: 1.0)   // #0284C7
    )
    static let blueDeepUI = dynamicUI(
        dark: UIColor(red: 0.055, green: 0.647, blue: 0.914, alpha: 1.0),   // #0EA5E9
        light: UIColor(red: 0.012, green: 0.412, blue: 0.631, alpha: 1.0)   // #0369A1
    )
    static let blue = Color(uiColor: blueUI)
    static let blueDeep = Color(uiColor: blueDeepUI)

    static let emeraldUI = dynamicUI(
        dark: UIColor(red: 0.204, green: 0.827, blue: 0.600, alpha: 1.0),   // #34D399
        light: UIColor(red: 0.020, green: 0.588, blue: 0.412, alpha: 1.0)   // #059669
    )
    static let emerald = Color(uiColor: emeraldUI)
    static let emeraldGlassTint = dynamic(
        dark: UIColor(red: 0.063, green: 0.725, blue: 0.506, alpha: 0.36),
        light: UIColor(red: 0.020, green: 0.588, blue: 0.412, alpha: 0.16)
    )
    static let emeraldSolidFallback = dynamic(
        dark: UIColor(red: 0.063, green: 0.725, blue: 0.506, alpha: 1.0),
        light: UIColor(red: 0.020, green: 0.588, blue: 0.412, alpha: 1.0)
    )

    static let amberUI = dynamicUI(
        dark: UIColor(red: 0.984, green: 0.749, blue: 0.141, alpha: 1.0),   // #FBBF24
        light: UIColor(red: 0.851, green: 0.467, blue: 0.024, alpha: 1.0)   // #D97706
    )
    static let amber = Color(uiColor: amberUI)

    static let violetUI = dynamicUI(
        dark: UIColor(red: 0.506, green: 0.549, blue: 0.973, alpha: 1.0),   // #818CF8
        light: UIColor(red: 0.310, green: 0.275, blue: 0.898, alpha: 1.0)   // #4F46E5
    )
    static let violet = Color(uiColor: violetUI)

    static let cyanUI = dynamicUI(
        dark: UIColor(red: 0.404, green: 0.910, blue: 0.976, alpha: 1.0),   // #67E8F9
        light: UIColor(red: 0.031, green: 0.569, blue: 0.698, alpha: 1.0)   // #0891B2
    )
    static let cyan = Color(uiColor: cyanUI)

    static let coralUI = dynamicUI(
        dark: UIColor(red: 0.984, green: 0.443, blue: 0.522, alpha: 1.0),   // #FB7185
        light: UIColor(red: 0.882, green: 0.114, blue: 0.282, alpha: 1.0)   // #E11D48
    )
    static let coral = Color(uiColor: coralUI)

    // Atmospheric Surfaces (Glacier Mist Light + Arctic Deep Dark)
    static let canvasBaseUI = dynamicUI(
        dark: UIColor(red: 0.027, green: 0.051, blue: 0.090, alpha: 1.0),   // #070D17
        light: UIColor(red: 0.933, green: 0.961, blue: 0.984, alpha: 1.0)   // #EEF5FB
    )
    static let canvasBase = Color(uiColor: canvasBaseUI)

    static let scrimTop = dynamic(
        dark: UIColor(red: 0.027, green: 0.055, blue: 0.102, alpha: 0.86),
        light: UIColor(red: 0.969, green: 0.984, blue: 1.000, alpha: 0.88)
    )
    static let scrimBottom = dynamic(
        dark: UIColor(red: 0.039, green: 0.075, blue: 0.133, alpha: 0.92),
        light: UIColor(red: 0.914, green: 0.949, blue: 0.980, alpha: 0.94)
    )
    static let insetCardUI = dynamicUI(
        dark: UIColor(red: 0.075, green: 0.125, blue: 0.200, alpha: 0.52),
        light: UIColor(red: 1.000, green: 1.000, blue: 1.000, alpha: 0.72)
    )
    static let insetCard = Color(uiColor: insetCardUI)
    static let insetCardSolidUI = dynamicUI(
        dark: UIColor(red: 0.055, green: 0.094, blue: 0.157, alpha: 0.95),
        light: UIColor(red: 0.988, green: 0.994, blue: 1.000, alpha: 0.96)
    )
    static let insetCardSolid = Color(uiColor: insetCardSolidUI)
    /// 100% opaque Glacier Mist row fill for SwiftUI Lists with swipeActions so UIKit never
    /// alpha-blends destructive swipe pills through translucent cells.
    static let sheetRowOpaqueUI = dynamicUI(
        dark: UIColor(red: 0.067, green: 0.114, blue: 0.184, alpha: 1.0),    // #111D2F
        light: UIColor(red: 0.992, green: 0.996, blue: 1.000, alpha: 1.0)   // #FDFEFF
    )
    static let sheetRowOpaque = Color(uiColor: sheetRowOpaqueUI)
    static let drawerInsetCard = dynamic(
        dark: UIColor(red: 0.035, green: 0.075, blue: 0.133, alpha: 0.48),
        light: UIColor.white.withAlphaComponent(0.76)
    )
    static let inputFieldUI = dynamicUI(
        dark: UIColor(red: 0.039, green: 0.082, blue: 0.149, alpha: 0.64),
        light: UIColor(red: 1.000, green: 1.000, blue: 1.000, alpha: 0.86)
    )
    static let inputField = Color(uiColor: inputFieldUI)
    static let statusPill = dynamic(
        dark: UIColor(red: 0.051, green: 0.106, blue: 0.180, alpha: 0.56),
        light: UIColor.white.withAlphaComponent(0.80)
    )
    static let segmentTrack = dynamic(
        dark: UIColor(red: 0.024, green: 0.051, blue: 0.094, alpha: 0.48),
        light: UIColor(red: 0.047, green: 0.098, blue: 0.161, alpha: 0.065)
    )
    static let chipSurface = dynamic(
        dark: UIColor(red: 0.220, green: 0.741, blue: 0.973, alpha: 0.11),
        light: UIColor(red: 0.008, green: 0.518, blue: 0.780, alpha: 0.075)
    )
    static let islandDarkCardFill = dynamic(
        dark: UIColor(red: 0.035, green: 0.075, blue: 0.133, alpha: 0.68),
        light: UIColor.white.withAlphaComponent(0.86)
    )
    static let solidShellFallback = dynamic(
        dark: UIColor(red: 0.039, green: 0.075, blue: 0.133, alpha: 1.0),
        light: UIColor(red: 0.957, green: 0.976, blue: 0.992, alpha: 1.0)
    )

    // Ink
    static let inkPrimaryUI = dynamicUI(
        dark: UIColor(red: 0.953, green: 0.973, blue: 1.000, alpha: 0.96),   // #F3F8FF
        light: UIColor(red: 0.047, green: 0.098, blue: 0.161, alpha: 0.96)  // #0C1929
    )
    static let inkPrimary = Color(uiColor: inkPrimaryUI)

    static let inkSecondaryUI = dynamicUI(
        dark: UIColor(red: 0.663, green: 0.749, blue: 0.839, alpha: 0.84),  // #A9BFD6
        light: UIColor(red: 0.243, green: 0.333, blue: 0.439, alpha: 0.88)  // #3E5570
    )
    static let inkSecondary = Color(uiColor: inkSecondaryUI)

    static let inkTertiaryUI = dynamicUI(
        dark: UIColor(red: 0.545, green: 0.643, blue: 0.741, alpha: 0.80),  // #8BA4BD
        light: UIColor(red: 0.302, green: 0.396, blue: 0.502, alpha: 0.88)  // #4D6580
    )
    static let inkTertiary = Color(uiColor: inkTertiaryUI)

    static let onPrimaryGlassButton = dynamic(
        dark: UIColor(red: 0.016, green: 0.082, blue: 0.141, alpha: 1.0),   // #041524
        light: UIColor.white
    )
    static let onPrimaryGlassButtonDisabled = dynamic(
        dark: UIColor(red: 0.016, green: 0.082, blue: 0.141, alpha: 0.52),
        light: UIColor.white.withAlphaComponent(0.72)
    )

    // Borders & Optical Fresnel Hairlines
    static let cardSubtleStrokeUI = dynamicUI(
        dark: UIColor(red: 0.729, green: 0.902, blue: 0.992, alpha: 0.13),
        light: UIColor(red: 0.047, green: 0.141, blue: 0.251, alpha: 0.09)
    )
    static let cardSubtleStroke = Color(uiColor: cardSubtleStrokeUI)

    static let hairlineDivider = dynamic(
        dark: UIColor(red: 0.729, green: 0.902, blue: 0.992, alpha: 0.10),
        light: UIColor(red: 0.047, green: 0.141, blue: 0.251, alpha: 0.085)
    )
    static let focusRing = dynamic(
        dark: UIColor(red: 0.220, green: 0.741, blue: 0.973, alpha: 0.72),
        light: UIColor(red: 0.008, green: 0.518, blue: 0.780, alpha: 0.64)
    )
    static let highContrastStroke = dynamic(
        dark: UIColor(red: 0.878, green: 0.949, blue: 0.996, alpha: 0.36),
        light: UIColor(red: 0.047, green: 0.141, blue: 0.251, alpha: 0.28)
    )
    static let glassBorder = dynamic(
        dark: UIColor(red: 0.729, green: 0.902, blue: 0.992, alpha: 0.22),
        light: UIColor(red: 0.047, green: 0.141, blue: 0.251, alpha: 0.11)
    )

    static func topLitBorder(highContrast: Bool, isDark: Bool = true) -> LinearGradient {
        if isDark {
            return LinearGradient(
                colors: highContrast
                    ? [Color(red: 0.85, green: 0.96, blue: 1.0).opacity(0.52), Color.white.opacity(0.20), Color(red: 0.22, green: 0.74, blue: 0.97).opacity(0.14)]
                    : [Color(red: 0.85, green: 0.96, blue: 1.0).opacity(0.32), Color.white.opacity(0.10), Color(red: 0.22, green: 0.74, blue: 0.97).opacity(0.10)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        }
        return LinearGradient(
            colors: highContrast
                ? [Color.white.opacity(0.98), Color(red: 0.05, green: 0.14, blue: 0.25).opacity(0.22), Color(red: 0.01, green: 0.52, blue: 0.78).opacity(0.18)]
                : [Color.white.opacity(0.95), Color.white.opacity(0.45), Color(red: 0.05, green: 0.14, blue: 0.25).opacity(0.10)],
            startPoint: .topLeading,
            endPoint: .bottomTrailing
        )
    }

    static func specularSheen(isDark: Bool) -> LinearGradient {
        LinearGradient(
            colors: isDark
                ? [Color(red: 0.86, green: 0.96, blue: 1.0).opacity(0.11), Color.white.opacity(0.03), .clear]
                : [Color.white.opacity(0.48), Color.white.opacity(0.12), .clear],
            startPoint: .topLeading,
            endPoint: UnitPoint(x: 0.65, y: 0.55)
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
    static let disclosure = Animation.spring(response: 0.32, dampingFraction: 0.92)
    static let stageTransition = Animation.spring(response: 0.38, dampingFraction: 0.95)
    static let numericSpring = Animation.spring(response: 0.28, dampingFraction: 0.84)
}

enum LGAuroraPreset {
    case brandBlue       // Glacier Mist: sky + aurora mint + clear alpine blue
    case substageIndigo  // Misty Fjord: sky + glacial iris + mint
    case activeEmerald   // Aurora Mint: emerald + sky + aqua
    case warningAmber    // Sunset Glacier: amber + rose + warm mist

    var stop0: Color {
        switch self {
        case .brandBlue: return Color(red: 0.055, green: 0.647, blue: 0.914)      // #0EA5E9
        case .substageIndigo: return Color(red: 0.220, green: 0.741, blue: 0.973) // #38BDF8
        case .activeEmerald: return Color(red: 0.063, green: 0.725, blue: 0.506)  // #10B981
        case .warningAmber: return Color(red: 0.961, green: 0.620, blue: 0.043)   // #F59E0B
        }
    }

    var stop1: Color {
        switch self {
        case .brandBlue: return Color(red: 0.176, green: 0.831, blue: 0.749)      // #2DD4BF
        case .substageIndigo: return Color(red: 0.506, green: 0.549, blue: 0.973) // #818CF8
        case .activeEmerald: return Color(red: 0.220, green: 0.741, blue: 0.973)  // #38BDF8
        case .warningAmber: return Color(red: 0.984, green: 0.443, blue: 0.522)   // #FB7185
        }
    }

    var stop2: Color {
        switch self {
        case .brandBlue: return Color(red: 0.231, green: 0.510, blue: 0.965)      // #3B82F6
        case .substageIndigo: return Color(red: 0.176, green: 0.831, blue: 0.749) // #2DD4BF
        case .activeEmerald: return Color(red: 0.031, green: 0.569, blue: 0.698)  // #0891B2
        case .warningAmber: return Color(red: 0.851, green: 0.467, blue: 0.024)   // #D97706
        }
    }

    var radialAccent: Color {
        switch self {
        case .brandBlue: return LGColors.blue
        case .substageIndigo: return LGColors.cyan
        case .activeEmerald: return LGColors.emerald
        case .warningAmber: return LGColors.amber
        }
    }
}

// MARK: - Layer 1 + 2: Full-Bleed Glacier Mist Micro-Aurora Backdrop (Zero-CPU Cached Texture)

private enum LGAuroraTextureCache {
    private static var cache: [String: UIImage] = [:]

    static func image(preset: LGAuroraPreset, isDark: Bool, reduceTransparency: Bool) -> UIImage {
        let key = "\(preset)-\(isDark)-\(reduceTransparency)"
        if let existing = cache[key] { return existing }

        let size = CGSize(width: 256, height: 512)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: size, format: format)
        let rendered = renderer.image { rendererCtx in
            let ctx = rendererCtx.cgContext
            let colorSpace = CGColorSpaceCreateDeviceRGB()
            let rect = CGRect(origin: .zero, size: size)

            let baseColors: [CGColor] = isDark
                ? [
                    UIColor(red: 0.027, green: 0.051, blue: 0.090, alpha: 1.0).cgColor,
                    UIColor(red: 0.024, green: 0.039, blue: 0.071, alpha: 1.0).cgColor,
                    UIColor(red: 0.035, green: 0.067, blue: 0.118, alpha: 1.0).cgColor
                ]
                : [
                    UIColor(red: 0.969, green: 0.984, blue: 1.000, alpha: 1.0).cgColor,
                    UIColor(red: 0.933, green: 0.961, blue: 0.984, alpha: 1.0).cgColor,
                    UIColor(red: 0.902, green: 0.941, blue: 0.976, alpha: 1.0).cgColor
                ]
            if let grad = CGGradient(colorsSpace: colorSpace, colors: baseColors as CFArray, locations: [0, 0.5, 1]) {
                ctx.drawLinearGradient(
                    grad,
                    start: CGPoint(x: size.width * 0.5, y: 0),
                    end: CGPoint(x: size.width * 0.5, y: size.height),
                    options: []
                )
            }

            guard !reduceTransparency else { return }
            let extent = max(size.width, size.height)

            func drawBloom(color: UIColor, alpha0: CGFloat, alpha1: CGFloat?, cx: CGFloat, cy: CGFloat, endR: CGFloat) {
                let colors: [CGColor]
                let locs: [CGFloat]
                if let a1 = alpha1 {
                    colors = [color.withAlphaComponent(alpha0).cgColor,
                              color.withAlphaComponent(a1).cgColor,
                              color.withAlphaComponent(0).cgColor]
                    locs = [0, 0.45, 1]
                } else {
                    colors = [color.withAlphaComponent(alpha0).cgColor,
                              color.withAlphaComponent(0).cgColor]
                    locs = [0, 1]
                }
                guard let grad = CGGradient(colorsSpace: colorSpace, colors: colors as CFArray, locations: locs) else { return }
                let center = CGPoint(x: size.width * cx, y: size.height * cy)
                ctx.drawRadialGradient(grad, startCenter: center, startRadius: 4, endCenter: center, endRadius: endR, options: [.drawsAfterEndLocation])
            }

            drawBloom(color: UIColor(preset.stop0), alpha0: isDark ? 0.30 : 0.20, alpha1: isDark ? 0.09 : 0.06, cx: 0.14, cy: 0.06, endR: extent * 0.72)
            drawBloom(color: UIColor(preset.stop1), alpha0: isDark ? 0.22 : 0.17, alpha1: isDark ? 0.06 : 0.045, cx: 0.88, cy: 0.16, endR: extent * 0.62)
            drawBloom(color: UIColor(preset.stop2), alpha0: isDark ? 0.20 : 0.13, alpha1: isDark ? 0.05 : 0.03, cx: 0.48, cy: 0.92, endR: extent * 0.66)
            drawBloom(color: UIColor(preset.radialAccent), alpha0: isDark ? 0.18 : 0.13, alpha1: nil, cx: 0.50, cy: -0.02, endR: size.width * 0.78)
            _ = rect
        }
        cache[key] = rendered
        return rendered
    }
}

struct LGAuroraBackground: View {
    let preset: LGAuroraPreset
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        Image(uiImage: LGAuroraTextureCache.image(
            preset: preset,
            isDark: isDark,
            reduceTransparency: reduceTransparency
        ))
        .resizable()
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
    var startOpacity: Double = 0.80
    var floorOpacity: Double = 0.58
    var anchorRatio: Double = 0.14
    var featherRatio: Double = 0.68
    var curvePower: Double = 1.55
    var overVideo: Bool = false

    static let drawer = LGFeatherConfig(startOpacity: 0.74, floorOpacity: 0.56, anchorRatio: 0.14, featherRatio: 0.68, curvePower: 1.55, overVideo: true)
    static let dock = LGFeatherConfig(startOpacity: 0.62, floorOpacity: 0.42, anchorRatio: 0.10, featherRatio: 0.70, curvePower: 1.65, overVideo: true)
    static let clearOverlay = LGFeatherConfig(startOpacity: 0.54, floorOpacity: 0.26, anchorRatio: 0.08, featherRatio: 0.74, curvePower: 1.80, overVideo: true)
    static let heroCard = LGFeatherConfig(startOpacity: 0.34, floorOpacity: 0.18, anchorRatio: 0.08, featherRatio: 0.72, curvePower: 1.60, overVideo: false)
    static let headerBar = LGFeatherConfig(startOpacity: 0.28, floorOpacity: 0.14, anchorRatio: 0.08, featherRatio: 0.72, curvePower: 1.60, overVideo: false)

    func stops(samples: Int = 10, isDark: Bool = true, scale: Double = 1.0) -> [Gradient.Stop] {
        let baseColor = isDark
            ? Color(red: 0.031, green: 0.063, blue: 0.114) // deep glacier glass
            : Color(red: 0.992, green: 0.996, blue: 1.000)
        let effStart = (isDark ? startOpacity : min(0.84, max(0.56, startOpacity + 0.24))) * scale
        let effFloor = (isDark ? floorOpacity : min(0.74, max(0.42, floorOpacity + 0.28))) * scale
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

/// Native analytical rounded-rectangle Liquid Glass shell:
/// - iOS 26+ chrome/hero cards: true `.glassEffect(.regular.tint(...))` (never occluded by opaque gradients!)
/// - iOS 26+ over-video HUDs: translucent arctic scrim underneath + `.glassEffect(.clear)` lens on top
/// - iOS 16–18: `.ultraThinMaterial` + specular catchlight + Fresnel top-lit hairline rim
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
        let effectiveDark = feather.overVideo || isDark
        let highContrast = (contrast == .increased)

        ZStack {
            if reduceTransparency {
                shape.fill(effectiveDark
                           ? Color(red: 0.039, green: 0.075, blue: 0.133).opacity(0.98)
                           : LGColors.solidShellFallback.opacity(0.98))
            } else if #available(iOS 26.0, *) {
                if feather.overVideo {
                    // Subtle dark arctic legibility backing UNDERNEATH live Liquid Glass lens
                    LinearGradient(stops: feather.stops(isDark: true, scale: 0.78), startPoint: .top, endPoint: .bottom)
                        .clipShape(shape)
                        .allowsHitTesting(false)
                    Color.clear
                        .glassEffect(.clear, in: shape)
                } else {
                    // Authentic iOS 26 Liquid Glass material — unobstructed refraction & caustics
                    let tintColor = (accentGlow ?? LGColors.blue).opacity(isDark ? 0.07 : 0.04)
                    Color.clear
                        .glassEffect(.regular.tint(tintColor), in: shape)
                }
            } else {
                shape.fill(feather.overVideo ? AnyShapeStyle(.ultraThinMaterial) : AnyShapeStyle(.ultraThinMaterial))
                    .environment(\.colorScheme, effectiveDark ? .dark : colorScheme)
                LinearGradient(
                    stops: feather.stops(isDark: effectiveDark, scale: feather.overVideo ? 0.86 : 0.76),
                    startPoint: .top,
                    endPoint: .bottom
                )
                .clipShape(shape)
                .allowsHitTesting(false)
                LGColors.specularSheen(isDark: effectiveDark)
                    .clipShape(shape)
                    .allowsHitTesting(false)
            }

            if let accentGlow, !reduceTransparency {
                RadialGradient(
                    colors: [accentGlow.opacity(effectiveDark ? 0.11 : 0.055), .clear],
                    center: .topLeading,
                    startRadius: 4,
                    endRadius: 220
                )
                .clipShape(shape)
                .allowsHitTesting(false)
            }
        }
        .overlay {
            if reduceTransparency {
                shape.strokeBorder(LGColors.highContrastStroke, lineWidth: 0.8)
            } else {
                shape.strokeBorder(
                    LGColors.topLitBorder(highContrast: highContrast, isDark: effectiveDark),
                    lineWidth: highContrast ? 0.9 : 0.65
                )
            }
        }
        .shadow(
            color: reduceTransparency
                ? .clear
                : (effectiveDark
                    ? Color.black.opacity(feather.overVideo ? 0.36 : 0.24)
                    : Color(red: 0.03, green: 0.16, blue: 0.30).opacity(0.085)),
            radius: feather.overVideo ? 16 : 18,
            y: feather.overVideo ? 6 : 6
        )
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
        let overVideo = feather.overVideo
        let effectiveDark = overVideo || isDark
        let darkShell = Color(red: 0.039, green: 0.075, blue: 0.133)
        ZStack {
            if reduceTransparency {
                shape.fill((effectiveDark ? darkShell : LGColors.solidShellFallback).opacity(0.98))
            } else if #available(iOS 26.0, *) {
                if overVideo {
                    if let accentTint {
                        shape.fill(accentTint.opacity(0.20))
                    } else {
                        LinearGradient(stops: feather.stops(isDark: true, scale: 0.72), startPoint: .top, endPoint: .bottom)
                            .clipShape(shape)
                    }
                    Color.clear.glassEffect(.clear, in: shape)
                } else {
                    let tint = (accentTint ?? LGColors.blue).opacity(accentTint != nil ? (isDark ? 0.16 : 0.10) : (isDark ? 0.06 : 0.04))
                    Color.clear.glassEffect(.regular.tint(tint), in: shape)
                }
            } else {
                shape.fill(.ultraThinMaterial)
                    .environment(\.colorScheme, effectiveDark ? .dark : colorScheme)
                if let accentTint {
                    shape.fill(accentTint.opacity(effectiveDark ? 0.24 : 0.15))
                } else {
                    shape.fill((effectiveDark ? darkShell : LGColors.solidShellFallback).opacity(effectiveDark ? 0.56 : 0.68))
                }
                LGColors.specularSheen(isDark: effectiveDark).clipShape(shape)
            }
        }
        .overlay {
            shape.strokeBorder(
                reduceTransparency || contrast == .increased
                    ? LGColors.highContrastStroke
                    : (effectiveDark ? Color(red: 0.82, green: 0.95, blue: 1.0).opacity(0.24) : LGColors.glassBorder),
                lineWidth: 0.65
            )
        }
    }
}

/// Native analytical Circle Liquid Glass orb (Floating Ball, circular icon buttons, VK single keys).
struct LGCircleGlassBackground: View {
    var accentTint: Color? = LGColors.blue
    var active: Bool = false
    var overVideo: Bool = true

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        let shape = Circle()
        let isDark = (colorScheme == .dark)
        let idleFill = (overVideo || isDark)
            ? Color(red: 0.035, green: 0.075, blue: 0.135).opacity(0.52)
            : Color.white.opacity(0.72)
        ZStack {
            if reduceTransparency {
                shape.fill(active ? (accentTint ?? LGColors.blue) : LGColors.solidShellFallback.opacity(0.96))
            } else if #available(iOS 26.0, *) {
                if overVideo {
                    shape.fill(active ? (accentTint ?? LGColors.blue).opacity(0.36) : idleFill)
                    Color.clear.glassEffect(.clear, in: shape)
                } else {
                    let tint = active ? (accentTint ?? LGColors.blue).opacity(isDark ? 0.28 : 0.18) : Color.clear
                    Color.clear.glassEffect(.regular.tint(tint), in: shape)
                }
            } else {
                shape.fill(.ultraThinMaterial)
                shape.fill(active ? (accentTint ?? LGColors.blue).opacity(isDark ? 0.42 : 0.22) : idleFill)
                LGColors.specularSheen(isDark: overVideo || isDark).clipShape(shape)
            }
        }
        .overlay {
            shape.strokeBorder(
                active
                    ? (accentTint ?? LGColors.blue).opacity(0.82)
                    : (reduceTransparency || contrast == .increased
                        ? LGColors.highContrastStroke
                        : (overVideo || isDark ? Color(red: 0.82, green: 0.95, blue: 1.0).opacity(0.28) : LGColors.glassBorder)),
                lineWidth: active ? 1.35 : 0.7
            )
        }
    }
}

// MARK: - Scroll-Edge Floating Glass Header Chrome & 44pt+ Interactive Back/Close Buttons

/// Smooth scroll-edge header fade that blends edge-to-edge behind the status bar / Dynamic Island
/// so scrolling content glides cleanly underneath without a harsh blank forehead or divider line.
struct LGFloatingHeaderBackdrop: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        let topCol = isDark
            ? Color(red: 0.027, green: 0.051, blue: 0.090)
            : Color(red: 0.957, green: 0.978, blue: 0.996)
        ZStack {
            if !reduceTransparency {
                Rectangle()
                    .fill(.ultraThinMaterial)
                    .mask(
                        LinearGradient(
                            stops: [
                                .init(color: .black, location: 0.0),
                                .init(color: .black.opacity(0.92), location: 0.72),
                                .init(color: .clear, location: 1.0)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
            }
            LinearGradient(
                stops: [
                    .init(color: topCol.opacity(reduceTransparency ? 0.98 : (isDark ? 0.74 : 0.76)), location: 0.0),
                    .init(color: topCol.opacity(reduceTransparency ? 0.96 : (isDark ? 0.42 : 0.44)), location: 0.74),
                    .init(color: topCol.opacity(0.0), location: 1.0)
                ],
                startPoint: .top,
                endPoint: .bottom
            )
        }
        .allowsHitTesting(false)
    }
}

/// Tactile 44pt-hit-area interactive Liquid Glass capsule Back button (never drops taps on padding!).
struct LGHeaderBackButton: View {
    var title: String = L10n.tr("返回")
    var compact: Bool = false
    let action: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        let shape = Capsule(style: .continuous)
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            HStack(spacing: 4) {
                Image(systemName: "chevron.left")
                    .font(.system(size: compact ? 13 : 14, weight: .bold))
                if !title.isEmpty {
                    Text(title)
                        .font(.system(size: compact ? 13 : 14, weight: .semibold))
                        .lineLimit(1)
                }
            }
            .foregroundStyle(LGColors.inkPrimary)
            .padding(.horizontal, title.isEmpty ? 11 : (compact ? 12 : 14))
            .frame(minWidth: 42, minHeight: compact ? 36 : 40)
            .background {
                if reduceTransparency {
                    shape.fill(LGColors.insetCardSolid)
                } else if #available(iOS 26.0, *) {
                    Color.clear
                        .glassEffect(.regular.interactive(), in: shape)
                } else {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(isDark ? Color.white.opacity(0.08) : Color.white.opacity(0.72))
                }
            }
            .overlay {
                if #available(iOS 26.0, *), !reduceTransparency {
                    shape.strokeBorder(LGColors.topLitBorder(highContrast: false, isDark: isDark), lineWidth: 0.55)
                } else {
                    shape.strokeBorder(LGColors.glassBorder, lineWidth: 0.65)
                }
            }
            .contentShape(shape)
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.96))
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }
}

/// Tactile 44pt-hit-area circular interactive Liquid Glass Close ("✕") button.
struct LGHeaderCloseButton: View {
    var size: CGFloat = 38
    let action: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            Image(systemName: "xmark")
                .font(.system(size: 13.5, weight: .bold))
                .foregroundStyle(LGColors.inkPrimary)
                .frame(width: size, height: size)
                .background {
                    if reduceTransparency {
                        Circle().fill(LGColors.insetCardSolid)
                    } else if #available(iOS 26.0, *) {
                        Color.clear
                            .glassEffect(.regular.interactive(), in: Circle())
                    } else {
                        Circle().fill(.ultraThinMaterial)
                        Circle().fill(isDark ? Color.white.opacity(0.08) : Color.white.opacity(0.72))
                    }
                }
                .overlay {
                    Circle().strokeBorder(LGColors.glassBorder, lineWidth: 0.6)
                }
                .contentShape(Circle())
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.94))
        .frame(minWidth: 44, minHeight: 44)
        .contentShape(Rectangle())
    }
}

struct LGTactileScaleButtonStyle: ButtonStyle {
    var scale: CGFloat = 0.97
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? scale : 1.0))
            .opacity(configuration.isPressed ? 0.86 : 1.0)
            .animation(reduceMotion ? nil : LGMotion.press, value: configuration.isPressed)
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

// MARK: - Layer 3.5: Semantic Multi-Font Typography (Plus Jakarta Sans + JetBrains Mono + System CJK)

/// Intentional multi-font hierarchy tailored for Glacier Mist tech-craft readability:
/// - `display`: Plus Jakarta Sans Bold (tight negative tracking) for page & brand titles
/// - `headline`: Plus Jakarta Sans SemiBold for card/section titles, device names & CTAs
/// - `body`: Native SF Pro Text + PingFang SC for effortless long-form CJK legibility
/// - `mono`: JetBrains Mono Medium/Bold (+ tabular numerals) for IDs, IPs, RTT/FPS HUD, versions & keycaps
/// - `micro`: Plus Jakarta Sans SemiBold (gentle positive tracking) for status pills, eyebrows & badges
enum LGFonts {
    static let displayBoldName = "PlusJakartaSans-Bold"
    static let displaySemiBoldName = "PlusJakartaSans-SemiBold"
    static let monoMediumName = "JetBrainsMono-Medium"
    static let monoBoldName = "JetBrainsMono-Bold"

    static func display(_ size: CGFloat = 28) -> Font {
        .custom(displayBoldName, size: size)
    }

    static func headline(_ size: CGFloat = 15, bold: Bool = false) -> Font {
        .custom(bold ? displayBoldName : displaySemiBoldName, size: size)
    }

    static func body(_ size: CGFloat = 14.5, weight: Font.Weight = .regular) -> Font {
        .system(size: size, weight: weight)
    }

    static func mono(_ size: CGFloat = 12, bold: Bool = false) -> Font {
        .custom(bold ? monoBoldName : monoMediumName, size: size)
    }

    static func micro(_ size: CGFloat = 11, bold: Bool = false) -> Font {
        .custom(bold ? displayBoldName : displaySemiBoldName, size: size)
    }

    static func uiMono(_ size: CGFloat, bold: Bool = false) -> UIFont {
        UIFont(name: bold ? monoBoldName : monoMediumName, size: size)
            ?? UIFont.monospacedSystemFont(ofSize: size, weight: bold ? .bold : .medium)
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
        let fillTop = LGColors.blue
        let fillBottom = LGColors.blueDeep
        let tintOpacity: Double = !isEnabled ? 0.34 : (configuration.isPressed ? 0.80 : 0.94)

        configuration.label
            .font(LGFonts.headline(compact ? 13 : 14.5))
            .foregroundStyle(isEnabled ? LGColors.onPrimaryGlassButton : LGColors.onPrimaryGlassButtonDisabled)
            .frame(minHeight: height)
            .padding(.horizontal, compact ? 12 : 16)
            .background {
                if reduceTransparency {
                    shape.fill(fillTop.opacity(isEnabled ? (configuration.isPressed ? 0.85 : 1.0) : 0.38))
                } else if #available(iOS 26.0, *) {
                    LinearGradient(
                        colors: [fillTop.opacity(tintOpacity), fillBottom.opacity(tintOpacity)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    .clipShape(shape)
                    .glassEffect(.regular.tint(fillTop.opacity(isEnabled ? 0.35 : 0.14)).interactive(), in: shape)
                } else {
                    LinearGradient(
                        colors: [fillTop.opacity(tintOpacity), fillBottom.opacity(tintOpacity)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    .clipShape(shape)
                    .overlay(
                        shape.strokeBorder(Color.white.opacity(isDark ? 0.32 : 0.28), lineWidth: 0.65)
                    )
                }
            }
            .contentShape(shape)
            .shadow(
                color: isEnabled && !reduceTransparency
                    ? LGColors.blue.opacity(isDark ? 0.28 : 0.26)
                    : .clear,
                radius: 12,
                y: 4
            )
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? 0.982 : 1.0))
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
        let baseColor = accent ?? (isDark ? LGColors.blue : Color.white)
        let restOpacity: Double = accent != nil ? (isDark ? 0.20 : 0.12) : (isDark ? 0.08 : 0.68)
        let pressOpacity: Double = accent != nil ? (isDark ? 0.32 : 0.20) : (isDark ? 0.16 : 0.84)
        let tintOpacity: Double = !isEnabled ? (isDark ? 0.03 : 0.32) : (configuration.isPressed ? pressOpacity : restOpacity)

        configuration.label
            .font(LGFonts.headline(compact ? 12.5 : 13.5))
            .foregroundStyle(
                isEnabled
                    ? (accent ?? LGColors.inkPrimary)
                    : LGColors.inkTertiary
            )
            .frame(minHeight: height)
            .padding(.horizontal, compact ? 12 : 16)
            .background {
                if reduceTransparency {
                    shape.fill(baseColor.opacity(isEnabled ? (accent != nil ? (isDark ? 0.26 : 0.14) : (isDark ? 0.10 : 0.90)) : 0.04))
                } else if #available(iOS 26.0, *) {
                    Color.clear
                        .glassEffect(
                            .regular.tint(accent != nil ? accent!.opacity(tintOpacity) : .clear).interactive(),
                            in: shape
                        )
                } else {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(baseColor.opacity(tintOpacity))
                }
            }
            .overlay {
                shape.strokeBorder(
                    accent != nil
                        ? accent!.opacity(isDark ? 0.42 : 0.34)
                        : (isDark ? Color(red: 0.80, green: 0.94, blue: 1.0).opacity(0.16) : LGColors.glassBorder),
                    lineWidth: 0.65
                )
            }
            .contentShape(shape)
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? 0.982 : 1.0))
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
            ? (configuration.isPressed ? 0.18 : 0.08)
            : (configuration.isPressed ? 0.90 : 0.72)
        configuration.label
            .frame(width: size, height: size)
            .background {
                if reduceTransparency {
                    Circle().fill(isDark ? Color.white.opacity(0.10) : Color.white.opacity(0.92))
                } else if #available(iOS 26.0, *) {
                    Color.clear
                        .glassEffect(.regular.interactive(), in: Circle())
                } else {
                    Circle().fill(.ultraThinMaterial)
                    Circle().fill(Color.white.opacity(tintAlpha))
                }
            }
            .overlay {
                Circle().strokeBorder(LGColors.glassBorder, lineWidth: 0.6)
            }
            .contentShape(Circle())
            .scaleEffect(reduceMotion ? 1.0 : (configuration.isPressed ? 0.95 : 1.0))
            .animation(reduceMotion ? nil : LGMotion.iconPress, value: configuration.isPressed)
    }
}

struct LGStatusPill: View {
    let text: String
    let dotColor: Color
    var compact: Bool = false
    var overVideo: Bool = false
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        let shape = Capsule(style: .continuous)
        HStack(spacing: 6) {
            Circle()
                .fill(dotColor)
                .frame(width: 6.5, height: 6.5)
                .shadow(color: dotColor.opacity(isDark || overVideo ? 0.70 : 0.40), radius: 3.5)
            Text(text)
                .font(overVideo ? LGFonts.mono(compact ? 11 : 12) : LGFonts.micro(compact ? 11 : 12))
                .tracking(overVideo ? 0 : 0.25)
                .monospacedDigit()
                .foregroundStyle(overVideo ? Color.white.opacity(0.95) : LGColors.inkPrimary)
                .lineLimit(1)
        }
        .padding(.horizontal, compact ? 10 : 12)
        .frame(height: compact ? LGControlHeight.sm : 32)
        .background {
            if reduceTransparency {
                shape.fill(LGColors.solidShellFallback.opacity(0.95))
            } else if #available(iOS 26.0, *) {
                if overVideo {
                    shape.fill(Color(red: 0.03, green: 0.06, blue: 0.11).opacity(0.56))
                    Color.clear.glassEffect(.clear, in: shape)
                } else {
                    Color.clear.glassEffect(.regular.tint(dotColor.opacity(isDark ? 0.12 : 0.08)), in: shape)
                }
            } else {
                shape.fill(.ultraThinMaterial)
                shape.fill(overVideo ? Color(red: 0.03, green: 0.06, blue: 0.11).opacity(0.56) : LGColors.statusPill)
            }
        }
        .overlay {
            shape.strokeBorder(dotColor.opacity(isDark || overVideo ? 0.34 : 0.32), lineWidth: 0.65)
        }
    }
}

/// Lightweight Layer-3 micro status badge (flat tinted capsule — NEVER live `.glassEffect()`,
/// keeping scrolling Lists, swipeActions, and device cards locked at 120fps on iOS 26+).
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
            .font(LGFonts.micro(10))
            .tracking(0.35)
            .foregroundStyle(active ? (isDark ? LGColors.inkPrimary : accent) : LGColors.inkSecondary)
            .padding(.horizontal, 7)
            .frame(height: LGControlHeight.xs)
            .background {
                if active {
                    shape.fill(accent.opacity(reduceTransparency ? (isDark ? 0.85 : 0.18) : (isDark ? 0.24 : 0.13)))
                } else {
                    shape.fill(LGColors.chipSurface)
                }
            }
            .overlay {
                shape.strokeBorder(
                    active ? accent.opacity(isDark ? 0.48 : 0.34) : LGColors.cardSubtleStroke,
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
            color: (colorScheme == .dark && active && !reduceTransparency) ? Color.black.opacity(0.34) : .clear,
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
                    lineWidth: focused ? 1.2 : 0.65
                )
            }
    }
}
