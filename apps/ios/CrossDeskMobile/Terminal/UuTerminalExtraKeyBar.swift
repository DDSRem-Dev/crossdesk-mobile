import SwiftUI
import UIKit

/// Zero-Scroll Adaptive Glacier Mist Extra-Key Bar docked above the iOS keyboard.
/// - Row 1: Fixed adaptive layout (`Esc`, `Tab`, `Ctrl`, `Alt`, `^C`, native UIKit 4-way arrow cluster, `...`, keyboard toggle).
/// - Row 2: Pure native SwiftUI horizontal `ScrollView` with zero-drag-overhead `.buttonStyle(.plain)` and zero `@ObservedObject` coupling.
struct UuTerminalExtraKeyBar: View {
    let isLight: Bool
    let ctrlState: ModifierLatchState
    let altState: ModifierLatchState
    let keyboardVisible: Bool
    var leadingInset: CGFloat = 0
    var trailingInset: CGFloat = 0
    let onSendSpecial: (TermSpecialKey) -> Void
    let onSendText: (String) -> Void
    let onSendCtrlC: () -> Void
    let onTapCtrl: () -> Void
    let onTapAlt: () -> Void
    let onPaste: () -> Void
    let onOpenSnippets: () -> Void
    let onToggleKeyboard: () -> Void

    @State private var showSymbolRow = false

    private let symbolKeys = ["~", "/", "-", "|", "_", ":", "\"", "'", "{", "}", "[", "]", "$", "&", ">", "<", "\\"]

    private var barBg: Color {
        isLight
            ? Color(red: 0.945, green: 0.961, blue: 0.980).opacity(0.96)
            : Color(red: 0.043, green: 0.078, blue: 0.133).opacity(0.96)
    }
    private var keyFill: Color {
        isLight ? Color.black.opacity(0.055) : Color.white.opacity(0.09)
    }
    private var keyBorder: Color {
        isLight ? Color.black.opacity(0.11) : Color.white.opacity(0.13)
    }
    private var keyText: Color {
        isLight ? Color(red: 0.11, green: 0.16, blue: 0.25) : Color.white.opacity(0.94)
    }
    private var topDivider: Color {
        isLight ? Color.black.opacity(0.10) : Color(red: 0.73, green: 0.90, blue: 0.99).opacity(0.14)
    }

    var body: some View {
        VStack(spacing: 5) {
            if showSymbolRow {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 5) {
                        actionChip(label: L10n.tr("粘贴"), icon: "doc.on.clipboard", tint: LGColors.blue) {
                            onPaste()
                        }
                        actionChip(label: L10n.tr("片段"), icon: "text.badge.star", tint: LGColors.emerald) {
                            onOpenSnippets()
                        }
                        symbolKeyCap("⇧↵", width: 38, tint: LGColors.cyan) {
                            onSendSpecial(.shiftEnter)
                        }
                        ForEach(symbolKeys, id: \.self) { sym in
                            symbolKeyCap(sym, width: 34) {
                                onSendText(sym)
                            }
                        }
                        symbolKeyCap("Home", width: 46) { onSendSpecial(.home) }
                        symbolKeyCap("End", width: 42) { onSendSpecial(.end) }
                        symbolKeyCap("PgUp", width: 46) { onSendSpecial(.pageUp) }
                        symbolKeyCap("PgDn", width: 46) { onSendSpecial(.pageDown) }
                    }
                    .padding(.horizontal, 8)
                }
                .frame(height: 36)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            // Row 1: Zero-scroll adaptive layout (every critical key reachable in 1 tap)
            HStack(spacing: 4) {
                compactKeyCap("Esc", flexWeight: true) { onSendSpecial(.escape) }
                compactKeyCap("Tab", flexWeight: true) { onSendSpecial(.tab) }

                modifierCap("Ctrl", state: ctrlState) { onTapCtrl() }
                modifierCap("Alt", state: altState) { onTapAlt() }

                compactKeyCap("^C", tint: LGColors.coral, flexWeight: true) { onSendCtrlC() }

                // Native UIKit 4-way arrow cluster: 44pt tall (22pt+ up/down halves), zero-stutter tap, hold-to-repeat & 120fps drag scrub
                ArrowClusterPad(isLight: isLight, onSend: onSendSpecial)
                    .frame(width: 92, height: 44)

                Button {
                    TerminalHaptics.light()
                    withAnimation(.easeOut(duration: 0.16)) {
                        showSymbolRow.toggle()
                    }
                } label: {
                    Image(systemName: showSymbolRow ? "chevron.down" : "chevron.up")
                        .font(.system(size: 13.5, weight: .bold))
                        .foregroundStyle(showSymbolRow ? LGColors.blue : keyText)
                        .frame(width: 36, height: 44)
                        .background(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .fill(showSymbolRow ? LGColors.blue.opacity(0.20) : keyFill)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .strokeBorder(showSymbolRow ? LGColors.blue.opacity(0.55) : keyBorder, lineWidth: 0.6)
                        )
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L10n.tr(showSymbolRow ? "收起扩展符号栏" : "展开扩展符号栏"))

                Button {
                    TerminalHaptics.light()
                    onToggleKeyboard()
                } label: {
                    Image(systemName: keyboardVisible ? "keyboard.chevron.compact.down" : "keyboard")
                        .font(.system(size: 14.5, weight: .semibold))
                        .foregroundStyle(keyboardVisible ? keyText : LGColors.blue)
                        .frame(width: 38, height: 44)
                        .background(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .fill(keyboardVisible ? keyFill : LGColors.blue.opacity(0.16))
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .strokeBorder(keyboardVisible ? keyBorder : LGColors.blue.opacity(0.45), lineWidth: 0.6)
                        )
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L10n.tr(keyboardVisible ? "收起键盘" : "唤起键盘"))
            }
            .padding(.leading, max(6, leadingInset))
            .padding(.trailing, max(6, trailingInset))
            .frame(height: 44)
        }
        .padding(.vertical, 5)
        .background(barBg)
        .overlay(alignment: .top) {
            Rectangle()
                .fill(topDivider)
                .frame(height: 0.6)
        }
    }

    private func compactKeyCap(_ title: String,
                               tint: Color? = nil,
                               flexWeight: Bool = false,
                               action: @escaping () -> Void) -> some View {
        Button {
            TerminalHaptics.light()
            action()
        } label: {
            Text(title)
                .font(LGFonts.mono(12, bold: true))
                .lineLimit(1)
                .minimumScaleFactor(0.82)
                .foregroundStyle(tint ?? keyText)
                .frame(minWidth: 32, maxWidth: flexWeight ? .infinity : 42, minHeight: 44)
                .background(
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .fill(tint != nil ? tint!.opacity(isLight ? 0.14 : 0.16) : keyFill)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .strokeBorder(tint != nil ? tint!.opacity(0.38) : keyBorder, lineWidth: 0.6)
                )
        }
        .buttonStyle(.plain)
    }

    private func symbolKeyCap(_ title: String,
                              width: CGFloat,
                              tint: Color? = nil,
                              action: @escaping () -> Void) -> some View {
        Button {
            TerminalHaptics.light()
            action()
        } label: {
            Text(title)
                .font(LGFonts.mono(12.5, bold: true))
                .foregroundStyle(tint ?? keyText)
                .frame(minWidth: width, minHeight: 32)
                .padding(.horizontal, 4)
                .background(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(tint != nil ? tint!.opacity(0.16) : keyFill)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .strokeBorder(tint != nil ? tint!.opacity(0.38) : keyBorder, lineWidth: 0.6)
                )
        }
        .buttonStyle(.plain)
    }

    /// Fixed-width 3-state modifier cap (`off` -> `latched` blue -> `locked` emerald with dot)
    /// so toggling lock state NEVER causes neighboring keys to jitter horizontally.
    private func modifierCap(_ title: String, state: ModifierLatchState, action: @escaping () -> Void) -> some View {
        let bg: Color = {
            switch state {
            case .off: return keyFill
            case .latched: return LGColors.blue.opacity(isLight ? 0.22 : 0.30)
            case .locked: return LGColors.emerald.opacity(isLight ? 0.22 : 0.32)
            }
        }()
        let border: Color = {
            switch state {
            case .off: return keyBorder
            case .latched: return LGColors.blue.opacity(0.75)
            case .locked: return LGColors.emerald.opacity(0.85)
            }
        }()
        let fg: Color = {
            switch state {
            case .off: return keyText
            case .latched: return LGColors.blue
            case .locked: return LGColors.emerald
            }
        }()
        return Button {
            TerminalHaptics.light()
            action()
        } label: {
            ZStack(alignment: .topTrailing) {
                Text(title)
                    .font(LGFonts.mono(11.5, bold: true))
                    .foregroundStyle(fg)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                if state != .off {
                    Circle()
                        .fill(state == .locked ? LGColors.emerald : LGColors.blue)
                        .frame(width: 5, height: 5)
                        .padding(4)
                }
            }
            .frame(minWidth: 36, maxWidth: .infinity, minHeight: 44, maxHeight: 44)
            .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(bg))
            .overlay(RoundedRectangle(cornerRadius: 9, style: .continuous).strokeBorder(border, lineWidth: state == .off ? 0.6 : 1.0))
        }
        .buttonStyle(.plain)
    }

    private func actionChip(label: String, icon: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button {
            TerminalHaptics.light()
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
        .buttonStyle(.plain)
    }
}

// MARK: - Native UIKit 4-Way Arrow Cluster (Zero-Stutter Tap, Hold-to-Repeat & 120fps Scrub)

private struct ArrowClusterPad: UIViewRepresentable {
    let isLight: Bool
    let onSend: (TermSpecialKey) -> Void

    func makeUIView(context: Context) -> ArrowClusterUIView {
        let view = ArrowClusterUIView()
        view.onSend = onSend
        view.applyTheme(isLight: isLight)
        return view
    }

    func updateUIView(_ uiView: ArrowClusterUIView, context: Context) {
        uiView.onSend = onSend
        uiView.applyTheme(isLight: isLight)
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: ArrowClusterUIView, context: Context) -> CGSize? {
        CGSize(width: proposal.width ?? 92, height: proposal.height ?? 44)
    }
}

private final class ArrowClusterUIView: UIView {
    var onSend: ((TermSpecialKey) -> Void)?

    private var isLightTheme = false
    private let leftIcon = UIImageView()
    private let upIcon = UIImageView()
    private let downIcon = UIImageView()
    private let rightIcon = UIImageView()
    private let highlightLayer = CALayer()

    private var activeKey: TermSpecialKey?
    private var isScrubbing = false
    private var touchOrigin = CGPoint.zero
    private var scrubCarryX: CGFloat = 0
    private var scrubCarryY: CGFloat = 0
    private var initialRepeatWork: DispatchWorkItem?
    private var repeatTimer: Timer?

    private let accentBlue = UIColor(red: 0.220, green: 0.660, blue: 0.973, alpha: 1.0)

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = false
        isExclusiveTouch = true
        layer.cornerRadius = 8
        layer.cornerCurve = .continuous
        layer.masksToBounds = true
        layer.borderWidth = 0.6

        highlightLayer.cornerRadius = 5
        highlightLayer.opacity = 0
        layer.addSublayer(highlightLayer)

        configureIcon(leftIcon, symbol: "chevron.left", pointSize: 11)
        configureIcon(upIcon, symbol: "chevron.up", pointSize: 9.5)
        configureIcon(downIcon, symbol: "chevron.down", pointSize: 9.5)
        configureIcon(rightIcon, symbol: "chevron.right", pointSize: 11)
        applyTheme(isLight: false)
    }

    required init?(coder: NSCoder) { fatalError() }

    deinit {
        stopRepeat()
    }

    private func configureIcon(_ iv: UIImageView, symbol: String, pointSize: CGFloat) {
        let cfg = UIImage.SymbolConfiguration(pointSize: pointSize, weight: .bold)
        iv.image = UIImage(systemName: symbol, withConfiguration: cfg)
        iv.contentMode = .center
        iv.isUserInteractionEnabled = false
        addSubview(iv)
    }

    func applyTheme(isLight: Bool) {
        isLightTheme = isLight
        backgroundColor = isLight
            ? UIColor.black.withAlphaComponent(0.055)
            : UIColor.white.withAlphaComponent(0.09)
        highlightLayer.backgroundColor = accentBlue.withAlphaComponent(0.24).cgColor
        updateVisualState()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let w = bounds.width
        let h = bounds.height
        let third = w / 3.0
        leftIcon.frame = CGRect(x: 0, y: 0, width: third, height: h)
        upIcon.frame = CGRect(x: third, y: 0, width: third, height: h * 0.5)
        downIcon.frame = CGRect(x: third, y: h * 0.5, width: third, height: h * 0.5)
        rightIcon.frame = CGRect(x: third * 2.0, y: 0, width: w - third * 2.0, height: h)
        updateHighlightFrame()
    }

    private func keyForPoint(_ pt: CGPoint) -> TermSpecialKey {
        let w = max(1, bounds.width)
        let h = max(1, bounds.height)
        let rx = pt.x / w
        if rx < 0.34 { return .left }
        if rx > 0.66 { return .right }
        return pt.y < h * 0.5 ? .up : .down
    }

    private func updateHighlightFrame() {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        if let key = activeKey {
            let rect: CGRect
            switch key {
            case .left: rect = leftIcon.frame
            case .up: rect = upIcon.frame
            case .down: rect = downIcon.frame
            case .right: rect = rightIcon.frame
            default: rect = .zero
            }
            highlightLayer.frame = rect.insetBy(dx: 1.5, dy: 1.5)
            highlightLayer.opacity = isScrubbing ? 0.85 : 1.0
        } else {
            highlightLayer.opacity = 0
        }
        CATransaction.commit()
    }

    private func updateVisualState() {
        let normalTint = isLightTheme
            ? UIColor(red: 0.11, green: 0.16, blue: 0.25, alpha: 1.0)
            : UIColor.white.withAlphaComponent(0.94)
        let normalBorder = isLightTheme
            ? UIColor.black.withAlphaComponent(0.11).cgColor
            : UIColor.white.withAlphaComponent(0.13).cgColor

        leftIcon.tintColor = (activeKey == .left) ? accentBlue : normalTint
        upIcon.tintColor = (activeKey == .up) ? accentBlue : normalTint
        downIcon.tintColor = (activeKey == .down) ? accentBlue : normalTint
        rightIcon.tintColor = (activeKey == .right) ? accentBlue : normalTint

        layer.borderColor = isScrubbing ? accentBlue.withAlphaComponent(0.75).cgColor : normalBorder
        layer.borderWidth = isScrubbing ? 1.0 : 0.6
        updateHighlightFrame()
    }

    private func stopRepeat() {
        initialRepeatWork?.cancel()
        initialRepeatWork = nil
        repeatTimer?.invalidate()
        repeatTimer = nil
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let touch = touches.first else { return }
        stopRepeat()
        let pt = touch.location(in: self)
        touchOrigin = pt
        scrubCarryX = 0
        scrubCarryY = 0
        isScrubbing = false
        let key = keyForPoint(pt)
        activeKey = key
        updateVisualState()

        MainActor.assumeIsolated {
            TerminalHaptics.light()
            TerminalHaptics.prepareSelection()
            onSend?(key)
        }

        let work = DispatchWorkItem { [weak self] in
            guard let self, self.activeKey == key, !self.isScrubbing else { return }
            self.repeatTimer = Timer.scheduledTimer(withTimeInterval: 0.065, repeats: true) { [weak self] _ in
                guard let self, self.activeKey == key, !self.isScrubbing else { return }
                MainActor.assumeIsolated {
                    self.onSend?(key)
                }
            }
            if let timer = self.repeatTimer {
                RunLoop.main.add(timer, forMode: .common)
            }
        }
        initialRepeatWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.32, execute: work)
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let touch = touches.first else { return }
        let pt = touch.location(in: self)
        let totalDx = pt.x - touchOrigin.x
        let totalDy = pt.y - touchOrigin.y

        if !isScrubbing {
            guard abs(totalDx) >= 10 || abs(totalDy) >= 10 else { return }
            isScrubbing = true
            stopRepeat()
            scrubCarryX = totalDx
            scrubCarryY = totalDy
            updateVisualState()
            return
        }

        let stepX: CGFloat = 14
        let stepY: CGFloat = 18
        var dx = totalDx - scrubCarryX
        var dy = totalDy - scrubCarryY

        MainActor.assumeIsolated {
            while abs(dx) >= stepX {
                let dir: TermSpecialKey = dx > 0 ? .right : .left
                let step = dx > 0 ? stepX : -stepX
                scrubCarryX += step
                dx -= step
                activeKey = dir
                updateVisualState()
                TerminalHaptics.selectionTick()
                onSend?(dir)
            }
            while abs(dy) >= stepY {
                let dir: TermSpecialKey = dy > 0 ? .down : .up
                let step = dy > 0 ? stepY : -stepY
                scrubCarryY += step
                dy -= step
                activeKey = dir
                updateVisualState()
                TerminalHaptics.selectionTick()
                onSend?(dir)
            }
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        stopRepeat()
        activeKey = nil
        isScrubbing = false
        updateVisualState()
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        stopRepeat()
        activeKey = nil
        isScrubbing = false
        updateVisualState()
    }
}
