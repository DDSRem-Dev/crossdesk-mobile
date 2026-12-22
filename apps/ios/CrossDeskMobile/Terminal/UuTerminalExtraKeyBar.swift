import SwiftUI
import UIKit

/// Glacier Mist Mobile Terminal Extra-Key Bar tightly docked above the iOS keyboard.
/// Row 1: Esc, Tab, sticky/locked Ctrl, Alt, ^C (0ms OOB SIGINT), ⇧↵ (Shift+Enter for AI CLIs), Arrows.
/// Row 2 (swipeable): ~ / - | _ : " ' { } [ ] Home End PgUp PgDn Paste Snippets HideKeyboard.
struct UuTerminalExtraKeyBar: View {
    @ObservedObject var controller: UuTerminalController
    let onOpenSnippets: () -> Void
    let onToggleKeyboard: () -> Void

    @State private var showSymbolRow = false

    private let symbolKeys = ["~", "/", "-", "|", "_", ":", "\"", "'", "{", "}", "[", "]", "$", "&", ">", "<", "\\"]

    var body: some View {
        VStack(spacing: 4) {
            if showSymbolRow {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 5) {
                        actionChip(label: "粘贴", icon: "doc.on.clipboard", tint: LGColors.blue) {
                            controller.pasteFromClipboard()
                        }
                        actionChip(label: "片段", icon: "text.badge.star", tint: LGColors.emerald) {
                            onOpenSnippets()
                        }
                        ForEach(symbolKeys, id: \.self) { sym in
                            keyCap(sym, width: 34) {
                                controller.sendText(sym)
                            }
                        }
                        keyCap("Home", width: 46) { controller.sendSpecialKey(.home) }
                        keyCap("End", width: 42) { controller.sendSpecialKey(.end) }
                        keyCap("PgUp", width: 46) { controller.sendSpecialKey(.pageUp) }
                        keyCap("PgDn", width: 46) { controller.sendSpecialKey(.pageDown) }
                    }
                    .padding(.horizontal, 8)
                }
                .frame(height: 32)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 5) {
                    keyCap("Esc", width: 40) { controller.sendSpecialKey(.escape) }
                    keyCap("Tab", width: 40) { controller.sendSpecialKey(.tab) }

                    modifierCap("Ctrl", state: controller.ctrlState) {
                        controller.tapCtrl()
                    }
                    modifierCap("Alt", state: controller.altState) {
                        controller.tapAlt()
                    }

                    keyCap("^C", width: 36, tint: LGColors.coral) {
                        controller.sendCtrlC()
                    }
                    keyCap("⇧↵", width: 38, tint: LGColors.cyan) {
                        controller.sendSpecialKey(.shiftEnter)
                    }

                    keyCap("←", width: 34) { controller.sendSpecialKey(.left) }
                    keyCap("↓", width: 34) { controller.sendSpecialKey(.down) }
                    keyCap("↑", width: 34) { controller.sendSpecialKey(.up) }
                    keyCap("→", width: 34) { controller.sendSpecialKey(.right) }

                    keyCap(showSymbolRow ? "▾" : "符号", width: 42, active: showSymbolRow) {
                        withAnimation(.easeOut(duration: 0.16)) {
                            showSymbolRow.toggle()
                        }
                    }

                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        onToggleKeyboard()
                    } label: {
                        Image(systemName: "keyboard.chevron.compact.down")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(Color.white.opacity(0.86))
                            .frame(width: 36, height: 34)
                            .background(Color.white.opacity(0.09), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 8)
            }
            .frame(height: 36)
        }
        .padding(.vertical, 5)
        .background(
            Color(red: 0.043, green: 0.078, blue: 0.133).opacity(0.96)
        )
        .overlay(alignment: .top) {
            Rectangle()
                .fill(Color(red: 0.73, green: 0.90, blue: 0.99).opacity(0.14))
                .frame(height: 0.6)
        }
    }

    private func keyCap(_ title: String,
                        width: CGFloat,
                        tint: Color? = nil,
                        active: Bool = false,
                        action: @escaping () -> Void) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            Text(title)
                .font(LGFonts.mono(12.5, bold: true))
                .foregroundStyle(tint ?? (active ? LGColors.blue : Color.white.opacity(0.94)))
                .frame(minWidth: width, minHeight: 34)
                .padding(.horizontal, 4)
                .background(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(
                            active
                                ? LGColors.blue.opacity(0.24)
                                : (tint != nil ? tint!.opacity(0.15) : Color.white.opacity(0.09))
                        )
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .strokeBorder(
                            active
                                ? LGColors.blue.opacity(0.55)
                                : (tint != nil ? tint!.opacity(0.35) : Color.white.opacity(0.12)),
                            lineWidth: 0.6
                        )
                )
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.94))
    }

    private func modifierCap(_ title: String, state: ModifierLatchState, action: @escaping () -> Void) -> some View {
        let bg: Color = {
            switch state {
            case .off: return Color.white.opacity(0.09)
            case .latched: return LGColors.blue.opacity(0.32)
            case .locked: return LGColors.emerald.opacity(0.34)
            }
        }()
        let border: Color = {
            switch state {
            case .off: return Color.white.opacity(0.12)
            case .latched: return LGColors.blue.opacity(0.75)
            case .locked: return LGColors.emerald.opacity(0.85)
            }
        }()
        let fg: Color = {
            switch state {
            case .off: return Color.white.opacity(0.92)
            case .latched: return LGColors.blue
            case .locked: return LGColors.emerald
            }
        }()
        return Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            HStack(spacing: 3) {
                Text(title)
                    .font(LGFonts.mono(12, bold: true))
                if state == .locked {
                    Image(systemName: "lock.fill")
                        .font(.system(size: 8.5, weight: .bold))
                }
            }
            .foregroundStyle(fg)
            .frame(minWidth: 44, minHeight: 34)
            .padding(.horizontal, 5)
            .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(bg))
            .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).strokeBorder(border, lineWidth: state == .off ? 0.6 : 1.0))
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.94))
    }

    private func actionChip(label: String, icon: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            HStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 11, weight: .semibold))
                Text(label)
                    .font(LGFonts.micro(11.5, bold: true))
            }
            .foregroundStyle(tint)
            .padding(.horizontal, 9)
            .frame(height: 30)
            .background(tint.opacity(0.16), in: Capsule(style: .continuous))
            .overlay(Capsule(style: .continuous).strokeBorder(tint.opacity(0.35), lineWidth: 0.6))
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.95))
    }
}
