import SwiftUI
import UIKit

enum ThemeMode: String, CaseIterable {
    static let preference = "themeMode"
    case system, light, dark

    var scheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }

    var title: String {
        switch self {
        case .system: return NSLocalizedString("跟随系统主题", comment: "")
        case .light: return NSLocalizedString("亮色", comment: "")
        case .dark: return NSLocalizedString("暗色", comment: "")
        }
    }
}

// Unified Glacier Mist color bridge so all Settings, Announcements, Privacy,
// License, and Sheet controls inherit the exact same harmonious Liquid Glass palette.
enum MobileTheme {
    static func adaptive(_ light: UIColor, _ rgb: UInt32, lightOpacity: CGFloat = 1) -> UIColor {
        let dark = UIColor(red: CGFloat(rgb >> 16) / 255,
                           green: CGFloat((rgb >> 8) & 255) / 255,
                           blue: CGFloat(rgb & 255) / 255, alpha: 1)
        return UIColor { traits in
            if traits.userInterfaceStyle == .dark { return dark }
            let resolved = light.resolvedColor(with: traits)
            if lightOpacity == 1 { return resolved }
            return resolved.withAlphaComponent(resolved.cgColor.alpha * lightOpacity)
        }
    }

    static let canvas = LGColors.canvasBase
    static let surface = LGColors.insetCard
    static let opaqueSurface = LGColors.sheetRowOpaque
    static let document = LGColors.insetCardSolidUI
    static let input = LGColors.inputField
    static let focusedInput = LGColors.inputField
    static let ink = LGColors.inkPrimary
    static let secondary = LGColors.inkSecondary
    static let accent = LGColors.blue
    static let primaryFill = LGColors.blueUI
    static let success = LGColors.emerald
    static let warning = LGColors.amber
    static let error = LGColors.coral
    static let separator = LGColors.hairlineDivider
    static let placeholder = LGColors.inkTertiary
    static let switchOn = LGColors.blue
    static let switchOff = LGColors.segmentTrack
    static let badge = LGColors.chipSurface
    static let passwordInput = LGColors.inputField

    static func edge(_ lightOpacity: CGFloat) -> Color {
        LGColors.dynamic(
            dark: UIColor(red: 0.729, green: 0.902, blue: 0.992, alpha: 0.14),
            light: UIColor(red: 0.047, green: 0.141, blue: 0.251, alpha: 0.14 * lightOpacity)
        )
    }

    @MainActor static func configureSegments() {
        let control = UISegmentedControl.appearance()
        control.selectedSegmentTintColor = LGColors.dynamicUI(
            dark: UIColor(red: 0.055, green: 0.647, blue: 0.914, alpha: 1.0),
            light: UIColor.white
        )
        control.setTitleTextAttributes([
            .foregroundColor: LGColors.dynamicUI(
                dark: UIColor(red: 0.016, green: 0.082, blue: 0.141, alpha: 1.0),
                light: UIColor(red: 0.047, green: 0.098, blue: 0.161, alpha: 1.0)
            )
        ], for: .selected)
        control.setTitleTextAttributes([
            .foregroundColor: LGColors.inkSecondaryUI
        ], for: .normal)
    }
}

extension View {
    func mobileListBackground() -> some View {
        scrollContentBackground(.hidden)
            .background(LGAuroraBackground(preset: .substageIndigo))
    }
}
