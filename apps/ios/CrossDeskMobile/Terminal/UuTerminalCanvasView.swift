import CoreText
import SwiftUI
import UIKit

/// High-FPS CoreGraphics / CoreText native terminal renderer for `UuTermGridSnapshot`.
/// Supports TrueColor/256-color/ANSI attributes, CJK wide glyphs (`JetBrains Mono` + PingFang cascade),
/// pinch-to-zoom font scaling, smooth 3000-line scrollback pan, long-press copy,
/// software IME (`UIKeyInput`) and external hardware keyboard (`pressesBegan`).
struct UuTerminalCanvasView: UIViewRepresentable {
    @ObservedObject var controller: UuTerminalController
    let gridRevision: UInt64
    let fontSize: CGFloat
    let focusTrigger: Int
    let resignTrigger: Int

    func makeUIView(context: Context) -> UuTerminalUIView {
        let view = UuTerminalUIView()
        view.controller = controller
        view.updateFontSize(fontSize)
        return view
    }

    func updateUIView(_ uiView: UuTerminalUIView, context: Context) {
        uiView.controller = controller
        uiView.updateFontSize(fontSize)
        uiView.snapshot = controller.snapshotForActiveTab()
        uiView.setNeedsDisplay()

        if context.coordinator.lastFocusTrigger != focusTrigger {
            context.coordinator.lastFocusTrigger = focusTrigger
            DispatchQueue.main.async {
                uiView.becomeFirstResponder()
            }
        }
        if context.coordinator.lastResignTrigger != resignTrigger {
            context.coordinator.lastResignTrigger = resignTrigger
            DispatchQueue.main.async {
                uiView.resignFirstResponder()
            }
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator {
        var lastFocusTrigger = 0
        var lastResignTrigger = 0
    }
}

private struct PackedCellLayout {
    var codepoint: UInt32
    var fgArgb: UInt32
    var bgArgb: UInt32
    var attrs: UInt16
    var width: UInt8
    var reserved: UInt8
}

final class UuTerminalUIView: UIView, UIKeyInput, UITextInputTraits {
    weak var controller: UuTerminalController?
    var snapshot: UuTermGridSnapshot?

    private let defaultBgColor = UIColor(red: 0.027, green: 0.051, blue: 0.086, alpha: 1.0) // #070D16
    private let defaultFgColor = UIColor(red: 0.902, green: 0.929, blue: 0.969, alpha: 1.0) // #E6EDF7
    private let cursorColor = UIColor(red: 0.220, green: 0.741, blue: 0.973, alpha: 0.85)    // #38BDF8

    private var currentFontSize: CGFloat = 13.0
    private var regularFont: UIFont = LGFonts.uiMono(13.0, bold: false)
    private var boldFont: UIFont = LGFonts.uiMono(13.0, bold: true)
    private var italicFont: UIFont = LGFonts.uiMono(13.0, bold: false)
    private var cellWidth: CGFloat = 8.0
    private var cellHeight: CGFloat = 17.0
    private var reportedCols: Int32 = 0
    private var reportedRows: Int32 = 0

    private let contentInset = UIEdgeInsets(top: 6, left: 8, bottom: 6, right: 8)
    private var pinchStartFontSize: CGFloat = 13.0
    private var panAccumulatedY: CGFloat = 0

    // MARK: - UITextInputTraits (Disable autocapitalization/autocorrect for clean terminal input)
    var autocorrectionType: UITextAutocorrectionType = .no
    var autocapitalizationType: UITextAutocapitalizationType = .none
    var spellCheckingType: UITextSpellCheckingType = .no
    var smartQuotesType: UITextSmartQuotesType = .no
    var smartDashesType: UITextSmartDashesType = .no
    var smartInsertDeleteType: UITextSmartInsertDeleteType = .no
    var keyboardType: UIKeyboardType = .asciiCapable
    var keyboardAppearance: UIKeyboardAppearance = .dark
    var returnKeyType: UIReturnKeyType = .default

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = defaultBgColor
        isOpaque = true
        contentMode = .redraw
        setupGestures()
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    private func setupGestures() {
        let tap = UITapGestureRecognizer(target: self, action: #selector(handleTap))
        addGestureRecognizer(tap)

        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(handlePinch(_:)))
        addGestureRecognizer(pinch)

        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.minimumNumberOfTouches = 1
        pan.maximumNumberOfTouches = 1
        addGestureRecognizer(pan)

        let longPress = UILongPressGestureRecognizer(target: self, action: #selector(handleLongPress(_:)))
        longPress.minimumPressDuration = 0.45
        addGestureRecognizer(longPress)
    }

    func updateFontSize(_ newSize: CGFloat) {
        let clamped = min(max(newSize, 10.0), 22.0)
        guard abs(clamped - currentFontSize) > 0.05 || reportedCols == 0 else { return }
        currentFontSize = clamped
        regularFont = LGFonts.uiMono(clamped, bold: false)
        boldFont = LGFonts.uiMono(clamped, bold: true)
        if let desc = regularFont.fontDescriptor.withSymbolicTraits(.traitItalic) {
            italicFont = UIFont(descriptor: desc, size: clamped)
        } else {
            italicFont = regularFont
        }
        let sample = NSAttributedString(string: "W", attributes: [.font: regularFont])
        let sz = sample.size()
        cellWidth = max(5.5, ceil(sz.width * 2.0) / 2.0)
        cellHeight = max(12.0, ceil(regularFont.lineHeight * 1.14))
        recalculateGridSizeIfNeeded()
        setNeedsDisplay()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        recalculateGridSizeIfNeeded()
    }

    private func recalculateGridSizeIfNeeded() {
        let usableW = bounds.width - contentInset.left - contentInset.right
        let usableH = bounds.height - contentInset.top - contentInset.bottom
        guard usableW > 40, usableH > 40, cellWidth > 0, cellHeight > 0 else { return }
        let cols = Int32(max(20, min(300, Int(floor(usableW / cellWidth)))))
        let rows = Int32(max(6, min(120, Int(floor(usableH / cellHeight)))))
        if cols != reportedCols || rows != reportedRows {
            reportedCols = cols
            reportedRows = rows
            Task { @MainActor [weak self] in
                self?.controller?.resizeActiveGrid(cols: cols, rows: rows)
            }
        }
    }

    // MARK: - Gestures

    @objc private func handleTap() {
        if !isFirstResponder {
            becomeFirstResponder()
        }
    }

    @objc private func handlePinch(_ recognizer: UIPinchGestureRecognizer) {
        switch recognizer.state {
        case .began:
            pinchStartFontSize = currentFontSize
        case .changed:
            let next = min(max(pinchStartFontSize * recognizer.scale, 10.0), 22.0)
            let snapped = (next * 2.0).rounded() / 2.0
            if abs(snapped - currentFontSize) >= 0.5 {
                updateFontSize(snapped)
                Task { @MainActor [weak self] in
                    self?.controller?.fontSize = snapped
                }
            }
        default:
            break
        }
    }

    @objc private func handlePan(_ recognizer: UIPanGestureRecognizer) {
        guard let controller, let tabId = controller.activeTabId, let snap = snapshot else { return }
        if recognizer.state == .began {
            panAccumulatedY = 0
            return
        }
        guard recognizer.state == .changed else { return }
        let translation = recognizer.translation(in: self)
        recognizer.setTranslation(.zero, in: self)
        panAccumulatedY += translation.y
        let lineDelta = Int32(panAccumulatedY / max(10.0, cellHeight))
        guard lineDelta != 0 else { return }
        panAccumulatedY -= CGFloat(lineDelta) * max(10.0, cellHeight)

        if snap.altScreen {
            // In tmux / vim / less alt-screen, translate vertical swipe to Up/Down or PgUp/PgDn arrows!
            let key: TermSpecialKey = lineDelta > 0 ? .up : .down
            let steps = min(abs(Int(lineDelta)), 5)
            Task { @MainActor in
                for _ in 0..<steps { controller.sendSpecialKey(key) }
            }
        } else {
            let maxOffset = Int32(max(0, snap.scrollbackLines))
            let current = controller.scrollOffsets[tabId] ?? 0
            let next = max(0, min(maxOffset, current + lineDelta))
            Task { @MainActor in
                controller.setScrollOffset(next, for: tabId)
            }
        }
    }

    @objc private func handleLongPress(_ recognizer: UILongPressGestureRecognizer) {
        guard recognizer.state == .began else { return }
        let pt = recognizer.location(in: self)
        let row = Int32(max(0, Int((pt.y - contentInset.top) / max(1.0, cellHeight))))
        Task { @MainActor [weak self] in
            self?.controller?.copyVisibleRow(row: row)
        }
    }

    // MARK: - UIKeyInput (Software & Hardware Text Input)

    override var canBecomeFirstResponder: Bool { true }
    var hasText: Bool { true }

    func insertText(_ text: String) {
        Task { @MainActor [weak self] in
            guard let controller = self?.controller else { return }
            if text == "\n" {
                controller.sendSpecialKey(.enter)
            } else {
                controller.sendText(text)
            }
        }
    }

    func deleteBackward() {
        Task { @MainActor [weak self] in
            self?.controller?.sendSpecialKey(.backspace)
        }
    }

    // MARK: - Hardware Keyboard Passthrough (iPad / Bluetooth Keyboards)

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        var handled = false
        for press in presses {
            guard let key = press.key else { continue }
            var mods: UInt32 = 0
            if key.modifierFlags.contains(.shift) { mods |= TermKeyMod.shift }
            if key.modifierFlags.contains(.alternate) { mods |= TermKeyMod.alt }
            if key.modifierFlags.contains(.control) { mods |= TermKeyMod.ctrl }

            if key.modifierFlags.contains(.command) {
                if key.charactersIgnoringModifiers.lowercased() == "v" {
                    Task { @MainActor [weak self] in self?.controller?.pasteFromClipboard() }
                    handled = true
                    continue
                } else if key.charactersIgnoringModifiers.lowercased() == "c" {
                    Task { @MainActor [weak self] in self?.controller?.copyEntireViewport() }
                    handled = true
                    continue
                } else if key.charactersIgnoringModifiers.lowercased() == "k" {
                    Task { @MainActor [weak self] in self?.controller?.clearActiveTab() }
                    handled = true
                    continue
                }
            }

            if let special = mapSpecialKey(key.keyCode, mods: mods) {
                Task { @MainActor [weak self] in
                    self?.controller?.sendSpecialKey(special, explicitMods: mods)
                }
                handled = true
                continue
            }

            if (mods & (TermKeyMod.ctrl | TermKeyMod.alt)) != 0 {
                let ch = key.charactersIgnoringModifiers
                if !ch.isEmpty {
                    if (mods & TermKeyMod.ctrl) != 0 && ch.lowercased() == "c" {
                        Task { @MainActor [weak self] in self?.controller?.sendCtrlC() }
                    } else {
                        Task { @MainActor [weak self] in
                            self?.controller?.sendText(ch, explicitMods: mods)
                        }
                    }
                    handled = true
                }
            }
        }
        if !handled {
            super.pressesBegan(presses, with: event)
        }
    }

    private func mapSpecialKey(_ code: UIKeyboardHIDUsage, mods: UInt32) -> TermSpecialKey? {
        switch code {
        case .keyboardReturnOrEnter, .keypadEnter:
            return (mods & TermKeyMod.shift) != 0 ? .shiftEnter : .enter
        case .keyboardEscape: return .escape
        case .keyboardTab: return (mods & TermKeyMod.shift) != 0 ? .shiftTab : .tab
        case .keyboardDeleteOrBackspace: return .backspace
        case .keyboardDeleteForward: return .delete
        case .keyboardUpArrow: return .up
        case .keyboardDownArrow: return .down
        case .keyboardLeftArrow: return .left
        case .keyboardRightArrow: return .right
        case .keyboardHome: return .home
        case .keyboardEnd: return .end
        case .keyboardPageUp: return .pageUp
        case .keyboardPageDown: return .pageDown
        case .keyboardInsert: return .insert
        case .keyboardF1: return .f1
        case .keyboardF2: return .f2
        case .keyboardF3: return .f3
        case .keyboardF4: return .f4
        case .keyboardF5: return .f5
        case .keyboardF6: return .f6
        case .keyboardF7: return .f7
        case .keyboardF8: return .f8
        case .keyboardF9: return .f9
        case .keyboardF10: return .f10
        case .keyboardF11: return .f11
        case .keyboardF12: return .f12
        default: return nil
        }
    }

    // MARK: - CoreGraphics Packed Grid Rendering

    private static func uiColor(argb: UInt32, faint: Bool = false) -> UIColor {
        let a = CGFloat((argb >> 24) & 0xFF) / 255.0
        let r = CGFloat((argb >> 16) & 0xFF) / 255.0
        let g = CGFloat((argb >> 8) & 0xFF) / 255.0
        let b = CGFloat(argb & 0xFF) / 255.0
        return UIColor(red: r, green: g, blue: b, alpha: faint ? a * 0.58 : a)
    }

    override func draw(_ rect: CGRect) {
        guard let ctx = UIGraphicsGetCurrentContext() else { return }
        ctx.setFillColor(defaultBgColor.cgColor)
        ctx.fill(rect)

        guard let snap = snapshot, snap.cols > 0, snap.rows > 0 else { return }
        let cols = snap.cols
        let rows = snap.rows
        let expectedBytes = cols * rows * MemoryLayout<PackedCellLayout>.stride
        guard snap.cellsData.count >= expectedBytes else { return }

        let ox = contentInset.left
        let oy = contentInset.top
        let cw = cellWidth
        let ch = cellHeight

        snap.cellsData.withUnsafeBytes { rawBuf in
            let cells = rawBuf.bindMemory(to: PackedCellLayout.self)
            for row in 0..<rows {
                let y = oy + CGFloat(row) * ch
                if y + ch < rect.minY || y > rect.maxY { continue }
                let rowBase = row * cols

                for col in 0..<cols {
                    let cell = cells[rowBase + col]
                    if cell.width == 0 { continue } // Trailing continuation of a wide CJK glyph
                    let span = CGFloat(max(1, Int(cell.width)))
                    let cellRect = CGRect(x: ox + CGFloat(col) * cw, y: y, width: cw * span, height: ch)

                    let isReverse = (cell.attrs & (1 << 4)) != 0
                    let isBold = (cell.attrs & (1 << 0)) != 0
                    let isItalic = (cell.attrs & (1 << 1)) != 0
                    let isUnderline = (cell.attrs & (1 << 2)) != 0
                    let isStrike = (cell.attrs & (1 << 3)) != 0
                    let isFaint = (cell.attrs & (1 << 6)) != 0

                    var fgColor = cell.fgArgb != 0
                        ? Self.uiColor(argb: cell.fgArgb, faint: isFaint)
                        : (isFaint ? defaultFgColor.withAlphaComponent(0.58) : defaultFgColor)
                    var bgColor: UIColor? = cell.bgArgb != 0 ? Self.uiColor(argb: cell.bgArgb) : nil

                    if isReverse {
                        let tmpFg = fgColor
                        fgColor = bgColor ?? defaultBgColor
                        bgColor = tmpFg
                    }

                    if let bg = bgColor {
                        ctx.setFillColor(bg.cgColor)
                        ctx.fill(cellRect)
                    }

                    if cell.codepoint != 0x20 && cell.codepoint != 0,
                       let scalar = UnicodeScalar(cell.codepoint) {
                        let font = isBold ? boldFont : (isItalic ? italicFont : regularFont)
                        let str = String(scalar) as NSString
                        let attrs: [NSAttributedString.Key: Any] = [
                            .font: font,
                            .foregroundColor: fgColor
                        ]
                        str.draw(at: CGPoint(x: cellRect.minX, y: cellRect.minY + 1.0), withAttributes: attrs)
                    }

                    if isUnderline {
                        ctx.setFillColor(fgColor.cgColor)
                        ctx.fill(CGRect(x: cellRect.minX, y: cellRect.maxY - 1.5, width: cellRect.width, height: 1.0))
                    }
                    if isStrike {
                        ctx.setFillColor(fgColor.cgColor)
                        ctx.fill(CGRect(x: cellRect.minX, y: cellRect.midY, width: cellRect.width, height: 1.0))
                    }
                }
            }
        }

        // Draw live cursor when at bottom (scrollOffset == 0)
        if snap.cursorVisible && snap.scrollOffset == 0 &&
            snap.cursorRow >= 0 && snap.cursorRow < rows &&
            snap.cursorCol >= 0 && snap.cursorCol < cols {
            let cx = ox + CGFloat(snap.cursorCol) * cw
            let cy = oy + CGFloat(snap.cursorRow) * ch
            ctx.setFillColor(cursorColor.cgColor)
            switch snap.cursorShape {
            case 2: // underline
                ctx.fill(CGRect(x: cx, y: cy + ch - 2.5, width: cw, height: 2.5))
            case 3: // bar
                ctx.fill(CGRect(x: cx, y: cy + 1, width: 2.0, height: ch - 2))
            default: // block
                let blockRect = CGRect(x: cx, y: cy + 0.5, width: cw, height: ch - 1.0)
                if isFirstResponder {
                    ctx.fill(blockRect)
                } else {
                    ctx.setStrokeColor(cursorColor.cgColor)
                    ctx.setLineWidth(1.2)
                    ctx.stroke(blockRect.insetBy(dx: 0.6, dy: 0.6))
                }
            }
        }
    }
}
