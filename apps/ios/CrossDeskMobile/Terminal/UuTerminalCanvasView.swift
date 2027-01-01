import CoreText
import SwiftUI
import UIKit

/// High-FPS CoreGraphics native terminal renderer for `UuTermGridSnapshot`.
/// Supports TrueColor/256-color/paired Light & Dark ANSI-16 palettes, CJK wide glyphs,
/// pinch-to-zoom with HUD feedback, smooth inertial scrollback pan, interactive long-press
/// word/multi-line selection with draggable handles + unwrapped URL detection (opens in-app),
/// software IME (`UIKeyInput`), and external hardware keyboard (`pressesBegan`).
struct UuTerminalCanvasView: UIViewRepresentable {
    let controller: UuTerminalController
    let activeTabId: Int32?
    let canvasLight: Bool
    let fontSize: CGFloat
    let focusTrigger: Int
    let resignTrigger: Int
    let onFirstResponderChanged: (Bool) -> Void

    func makeUIView(context: Context) -> UuTerminalUIView {
        let view = UuTerminalUIView()
        view.controller = controller
        view.onFirstResponderChanged = onFirstResponderChanged
        controller.canvasRedrawTarget = view
        view.applyTheme(light: canvasLight)
        view.updateFontSize(fontSize)
        view.refreshSnapshotFromController()
        return view
    }

    func updateUIView(_ uiView: UuTerminalUIView, context: Context) {
        uiView.controller = controller
        uiView.onFirstResponderChanged = onFirstResponderChanged
        controller.canvasRedrawTarget = uiView
        var needsSnapshotRefresh = false
        if context.coordinator.lastTabId != activeTabId {
            context.coordinator.lastTabId = activeTabId
            uiView.clearSelection()
            uiView.stopMomentumScroll()
            needsSnapshotRefresh = true
        }
        if context.coordinator.lastCanvasLight != canvasLight {
            context.coordinator.lastCanvasLight = canvasLight
            uiView.applyTheme(light: canvasLight)
            needsSnapshotRefresh = true
        }
        if abs(context.coordinator.lastFontSize - fontSize) > 0.05 {
            context.coordinator.lastFontSize = fontSize
            uiView.updateFontSize(fontSize)
            needsSnapshotRefresh = true
        }
        if needsSnapshotRefresh || uiView.snapshot == nil {
            uiView.refreshSnapshotFromController()
        }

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

    static func dismantleUIView(_ uiView: UuTerminalUIView, coordinator: Coordinator) {
        uiView.stopMomentumScroll()
        if uiView.controller?.canvasRedrawTarget === uiView {
            uiView.controller?.canvasRedrawTarget = nil
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator {
        var lastTabId: Int32? = nil
        var lastCanvasLight: Bool? = nil
        var lastFontSize: CGFloat = 0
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

private struct GridCoord: Equatable {
    var row: Int
    var col: Int
}

private final class WeakDisplayLinkProxy: NSObject {
    weak var target: UuTerminalUIView?
    init(target: UuTerminalUIView) { self.target = target }
    @objc func step(_ link: CADisplayLink) {
        if let target {
            target.stepMomentumScroll(link)
        } else {
            link.invalidate()
        }
    }
}

private final class TerminalImeProxyTextView: UITextView {
    weak var terminalView: UuTerminalUIView?

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        // While CJK / Kana / Hangul IME composition is active, let UIKit handle candidate selection keys.
        if markedTextRange != nil {
            super.pressesBegan(presses, with: event)
            return
        }
        if let terminalView, terminalView.handleHardwarePresses(presses) {
            return
        }
        super.pressesBegan(presses, with: event)
    }
}

final class UuTerminalUIView: UIView, UITextViewDelegate {
    weak var controller: UuTerminalController?
    var onFirstResponderChanged: ((Bool) -> Void)?
    var snapshot: UuTermGridSnapshot?

    private static let imeSentinel = "    "
    private let imeTextView = TerminalImeProxyTextView(frame: CGRect(x: 0, y: 0, width: 1, height: 1))
    private var isResettingImeSentinel = false
    private var imeComposingText = ""

    private var isLightTheme = false
    private var defaultBgColor = UIColor(red: 0.027, green: 0.051, blue: 0.086, alpha: 1.0) // #070D16
    private var defaultFgColor = UIColor(red: 0.902, green: 0.929, blue: 0.969, alpha: 1.0) // #E6EDF7
    private var cursorColor = UIColor(red: 0.220, green: 0.741, blue: 0.973, alpha: 0.90)    // #38BDF8
    private var cursorFgColor = UIColor(red: 0.027, green: 0.051, blue: 0.086, alpha: 1.0)
    private var selectionFillColor = UIColor(red: 0.220, green: 0.560, blue: 0.973, alpha: 0.36)

    private var currentFontSize: CGFloat = 13.0
    private var regularFont: UIFont = LGFonts.uiMono(13.0, bold: false)
    private var boldFont: UIFont = LGFonts.uiMono(13.0, bold: true)
    private var hasNativeItalicFont = false
    private var italicFont: UIFont = LGFonts.uiMono(13.0, bold: false)
    private var regularCTFont: CTFont = LGFonts.uiMono(13.0, bold: false) as CTFont
    private var boldCTFont: CTFont = LGFonts.uiMono(13.0, bold: true) as CTFont
    private var italicCTFont: CTFont = LGFonts.uiMono(13.0, bold: false) as CTFont
    private var regularAsciiGlyphs = [CGGlyph](repeating: 0, count: 95)
    private var boldAsciiGlyphs = [CGGlyph](repeating: 0, count: 95)
    private var italicAsciiGlyphs = [CGGlyph](repeating: 0, count: 95)
    private var fontAscent: CGFloat = 12.0
    private var fontBaselineOffset: CGFloat = 13.0
    private var unicodeLineCache: [UInt64: CTLine] = [:]
    private var glyphRunBuf: [CGGlyph] = []
    private var posRunBuf: [CGPoint] = []
    private var lastDrawnRevision: UInt64 = .max
    private var lastDrawnScrollOffset: Int = -1
    private var lastDrawnTabId: Int32 = -1
    private var cellWidth: CGFloat = 8.0
    private var cellHeight: CGFloat = 17.0
    private var reportedCols: Int32 = 0
    private var reportedRows: Int32 = 0
    private var resizeDebounceWork: DispatchWorkItem?

    private let contentInset = UIEdgeInsets(top: 6, left: 8, bottom: 6, right: 8)
    private var pinchStartFontSize: CGFloat = 13.0
    private var panAccumulatedY: CGFloat = 0

    // Inertial scrollback deceleration
    private var displayLink: CADisplayLink?
    private var scrollVelocityY: CGFloat = 0
    private var scrollCarryY: CGFloat = 0

    // Interactive long-press selection & floating action pill
    private var selStart: GridCoord?
    private var selEnd: GridCoord?
    private var draggingHandle: Int = 0 // 0=none, 1=start, 2=end
    private var detectedURL: URL?
    private var actionBarView: UIView?
    private let selectionHaptic = UISelectionFeedbackGenerator()

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = defaultBgColor
        isOpaque = true
        contentMode = .redraw
        setupImeProxy()
        rebuildAsciiGlyphTables()
        setupGestures()
    }

    private func setupImeProxy() {
        imeTextView.terminalView = self
        imeTextView.delegate = self
        imeTextView.autocorrectionType = .no
        imeTextView.autocapitalizationType = .none
        imeTextView.spellCheckingType = .no
        imeTextView.smartQuotesType = .no
        imeTextView.smartDashesType = .no
        imeTextView.smartInsertDeleteType = .no
        imeTextView.keyboardType = .default
        imeTextView.keyboardAppearance = .dark
        imeTextView.returnKeyType = .default
        imeTextView.backgroundColor = .clear
        imeTextView.textColor = .clear
        imeTextView.tintColor = .clear
        imeTextView.alpha = 0.01
        imeTextView.isScrollEnabled = false
        imeTextView.text = Self.imeSentinel
        imeTextView.selectedRange = NSRange(location: Self.imeSentinel.utf16.count, length: 0)
        addSubview(imeTextView)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func willMove(toWindow newWindow: UIWindow?) {
        super.willMove(toWindow: newWindow)
        if newWindow == nil {
            stopMomentumScroll()
        }
    }

    deinit {
        displayLink?.invalidate()
        resizeDebounceWork?.cancel()
    }

    @MainActor
    func refreshSnapshotFromController() {
        let nextSnap = controller?.snapshotForActiveTab()
        let nextTabId = controller?.activeTabId ?? 0
        if let s = nextSnap,
           s.revision == lastDrawnRevision,
           s.scrollOffset == lastDrawnScrollOffset,
           nextTabId == lastDrawnTabId,
           snapshot != nil {
            return
        }
        snapshot = nextSnap
        lastDrawnTabId = nextTabId
        lastDrawnRevision = nextSnap?.revision ?? .max
        lastDrawnScrollOffset = nextSnap?.scrollOffset ?? -1
        setNeedsDisplay()
    }

    func applyTheme(light: Bool) {
        guard isLightTheme != light else { return }
        isLightTheme = light
        if light {
            defaultBgColor = UIColor(red: 1.0, green: 1.0, blue: 1.0, alpha: 1.0)
            defaultFgColor = UIColor(red: 0.110, green: 0.161, blue: 0.251, alpha: 1.0) // #1C2940
            cursorColor = UIColor(red: 0.145, green: 0.388, blue: 0.922, alpha: 0.88)    // #2563EB
            cursorFgColor = .white
            selectionFillColor = UIColor(red: 0.208, green: 0.392, blue: 0.890, alpha: 0.24)
            imeTextView.keyboardAppearance = .light
        } else {
            defaultBgColor = UIColor(red: 0.027, green: 0.051, blue: 0.086, alpha: 1.0) // #070D16
            defaultFgColor = UIColor(red: 0.902, green: 0.929, blue: 0.969, alpha: 1.0) // #E6EDF7
            cursorColor = UIColor(red: 0.220, green: 0.741, blue: 0.973, alpha: 0.90)    // #38BDF8
            cursorFgColor = UIColor(red: 0.027, green: 0.051, blue: 0.086, alpha: 1.0)
            selectionFillColor = UIColor(red: 0.220, green: 0.560, blue: 0.973, alpha: 0.36)
            imeTextView.keyboardAppearance = .dark
        }
        backgroundColor = defaultBgColor
        unicodeLineCache.removeAll(keepingCapacity: true)
        lastDrawnRevision = .max
        if imeTextView.isFirstResponder {
            imeTextView.reloadInputViews()
        }
        setNeedsDisplay()
    }

    private func setupGestures() {
        let tap = UITapGestureRecognizer(target: self, action: #selector(handleTap(_:)))
        tap.cancelsTouchesInView = false
        addGestureRecognizer(tap)

        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(handlePinch(_:)))
        addGestureRecognizer(pinch)

        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.minimumNumberOfTouches = 1
        pan.maximumNumberOfTouches = 1
        addGestureRecognizer(pan)

        let longPress = UILongPressGestureRecognizer(target: self, action: #selector(handleLongPress(_:)))
        longPress.minimumPressDuration = 0.38
        addGestureRecognizer(longPress)
    }

    func updateFontSize(_ newSize: CGFloat) {
        let clamped = min(max(newSize, 10.0), 22.0)
        guard abs(clamped - currentFontSize) > 0.05 || reportedCols == 0 else { return }
        currentFontSize = clamped
        regularFont = LGFonts.uiMono(clamped, bold: false)
        boldFont = LGFonts.uiMono(clamped, bold: true)
        if let desc = regularFont.fontDescriptor.withSymbolicTraits(.traitItalic) {
            let candidate = UIFont(descriptor: desc, size: clamped)
            hasNativeItalicFont = candidate.fontDescriptor.symbolicTraits.contains(.traitItalic)
            italicFont = candidate
        } else {
            hasNativeItalicFont = false
            italicFont = regularFont
        }
        let sample = NSAttributedString(string: "W", attributes: [.font: regularFont])
        let sz = sample.size()
        cellWidth = max(5.5, ceil(sz.width * 2.0) / 2.0)
        cellHeight = max(12.0, ceil(regularFont.lineHeight * 1.14))

        regularCTFont = regularFont as CTFont
        boldCTFont = boldFont as CTFont
        italicCTFont = italicFont as CTFont
        let asc = CTFontGetAscent(regularCTFont)
        let desc = CTFontGetDescent(regularCTFont)
        fontAscent = asc
        fontBaselineOffset = max(asc, floor((cellHeight - (asc + desc)) * 0.5) + asc)
        rebuildAsciiGlyphTables()
        unicodeLineCache.removeAll(keepingCapacity: true)
        lastDrawnRevision = .max

        recalculateGridSizeIfNeeded(immediate: reportedCols == 0)
        setNeedsDisplay()
    }

    private func rebuildAsciiGlyphTables() {
        var chars = [UniChar](repeating: 0, count: 95)
        for i in 0..<95 { chars[i] = UniChar(0x20 + i) }
        CTFontGetGlyphsForCharacters(regularCTFont, &chars, &regularAsciiGlyphs, 95)
        CTFontGetGlyphsForCharacters(boldCTFont, &chars, &boldAsciiGlyphs, 95)
        CTFontGetGlyphsForCharacters(italicCTFont, &chars, &italicAsciiGlyphs, 95)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        recalculateGridSizeIfNeeded(immediate: reportedCols == 0)
        if selStart != nil {
            repositionSelectionBar()
        }
    }

    private func recalculateGridSizeIfNeeded(immediate: Bool) {
        let usableW = bounds.width - contentInset.left - contentInset.right
        let usableH = bounds.height - contentInset.top - contentInset.bottom
        guard usableW > 40, usableH > 24, cellWidth > 0, cellHeight > 0 else { return }
        let cols = Int32(max(16, min(300, Int(floor(usableW / cellWidth)))))
        let rows = Int32(max(2, min(120, Int(floor(usableH / cellHeight)))))
        guard cols != reportedCols || rows != reportedRows else { return }
        reportedCols = cols
        reportedRows = rows
        resizeDebounceWork?.cancel()
        if immediate {
            Task { @MainActor [weak self] in
                self?.controller?.resizeActiveGrid(cols: cols, rows: rows)
            }
            return
        }
        let work = DispatchWorkItem { [weak self] in
            Task { @MainActor [weak self] in
                self?.controller?.resizeActiveGrid(cols: cols, rows: rows)
            }
        }
        resizeDebounceWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.14, execute: work)
    }

    // MARK: - First Responder & Focus Reporting (DECSET 1004) via UITextView CJK IME Proxy

    override var canBecomeFirstResponder: Bool { true }
    override var isFirstResponder: Bool { imeTextView.isFirstResponder }

    @discardableResult
    override func becomeFirstResponder() -> Bool {
        let ok = imeTextView.becomeFirstResponder()
        if ok {
            setNeedsDisplay()
            onFirstResponderChanged?(true)
            Task { @MainActor [weak self] in self?.controller?.sendFocus(true) }
        }
        return ok
    }

    @discardableResult
    override func resignFirstResponder() -> Bool {
        let ok = imeTextView.resignFirstResponder()
        if imeTextView.isFirstResponder {
            window?.endEditing(true)
        }
        if ok || !imeTextView.isFirstResponder {
            if !imeComposingText.isEmpty {
                imeComposingText = ""
            }
            setNeedsDisplay()
            onFirstResponderChanged?(false)
            Task { @MainActor [weak self] in self?.controller?.sendFocus(false) }
        }
        return ok || !imeTextView.isFirstResponder
    }

    func textViewDidBeginEditing(_ textView: UITextView) {
        resetImeSentinel()
        setNeedsDisplay()
        onFirstResponderChanged?(true)
        Task { @MainActor [weak self] in self?.controller?.sendFocus(true) }
    }

    func textViewDidEndEditing(_ textView: UITextView) {
        if !imeComposingText.isEmpty {
            imeComposingText = ""
        }
        setNeedsDisplay()
        onFirstResponderChanged?(false)
        Task { @MainActor [weak self] in self?.controller?.sendFocus(false) }
    }

    private func resetImeSentinel() {
        isResettingImeSentinel = true
        imeTextView.text = Self.imeSentinel
        imeTextView.selectedRange = NSRange(location: Self.imeSentinel.utf16.count, length: 0)
        isResettingImeSentinel = false
    }

    func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText text: String) -> Bool {
        guard !isResettingImeSentinel else { return true }
        if textView.markedTextRange == nil && text == "\n" {
            clearSelection()
            Task { @MainActor [weak self] in
                self?.controller?.sendSpecialKey(.enter)
            }
            return false
        }
        return true
    }

    func textViewDidChange(_ textView: UITextView) {
        guard !isResettingImeSentinel else { return }
        if let marked = textView.markedTextRange {
            let composing = textView.text(in: marked) ?? ""
            if imeComposingText != composing {
                imeComposingText = composing
                setNeedsDisplay()
            }
            return
        }

        if !imeComposingText.isEmpty {
            imeComposingText = ""
            setNeedsDisplay()
        }

        let current = textView.text ?? ""
        let sentinel = Self.imeSentinel
        if current == sentinel { return }

        clearSelection()
        if current.hasPrefix(sentinel) {
            let inserted = String(current.dropFirst(sentinel.count))
            if !inserted.isEmpty {
                Task { @MainActor [weak self] in
                    guard let controller = self?.controller else { return }
                    let normalized = inserted.replacingOccurrences(of: "\r\n", with: "\n")
                    let pieces = normalized.split(separator: "\n", omittingEmptySubsequences: false)
                    for (idx, piece) in pieces.enumerated() {
                        if !piece.isEmpty {
                            controller.sendText(String(piece))
                        }
                        if idx < pieces.count - 1 {
                            controller.sendSpecialKey(.enter)
                        }
                    }
                }
            }
        } else {
            // Compute grapheme prefix diff against sentinel so backspace & multi-char replacement work reliably.
            let oldChars = Array(sentinel)
            let newChars = Array(current)
            var common = 0
            while common < oldChars.count && common < newChars.count && oldChars[common] == newChars[common] {
                common += 1
            }
            let deletes = oldChars.count - common
            let inserted = String(newChars[common...])
            Task { @MainActor [weak self] in
                guard let controller = self?.controller else { return }
                for _ in 0..<deletes {
                    controller.sendSpecialKey(.backspace)
                }
                if !inserted.isEmpty {
                    controller.sendText(inserted)
                }
            }
        }
        resetImeSentinel()
    }

    // MARK: - Selection Helpers & Unwrapped URL Detection

    private var normalizedSelection: (GridCoord, GridCoord)? {
        guard let a = selStart, let b = selEnd else { return nil }
        if a.row < b.row || (a.row == b.row && a.col <= b.col) {
            return (a, b)
        }
        return (b, a)
    }

    func clearSelection() {
        selStart = nil
        selEnd = nil
        draggingHandle = 0
        detectedURL = nil
        actionBarView?.removeFromSuperview()
        actionBarView = nil
        setNeedsDisplay()
    }

    private func gridCoord(at point: CGPoint) -> GridCoord? {
        guard let snap = snapshot, snap.cols > 0, snap.rows > 0 else { return nil }
        let col = max(0, min(snap.cols - 1, Int(floor((point.x - contentInset.left) / max(1, cellWidth)))))
        let row = max(0, min(snap.rows - 1, Int(floor((point.y - contentInset.top) / max(1, cellHeight)))))
        return GridCoord(row: row, col: col)
    }

    private func handleCenter(for coord: GridCoord, isStart: Bool) -> CGPoint {
        let x = contentInset.left + CGFloat(isStart ? coord.col : (coord.col + 1)) * cellWidth
        let y = contentInset.top + CGFloat(coord.row) * cellHeight + (isStart ? 0 : cellHeight)
        return CGPoint(x: x, y: y)
    }

    private func hitTestHandle(at pt: CGPoint) -> Int {
        guard let (s, e) = normalizedSelection else { return 0 }
        let p1 = handleCenter(for: s, isStart: true)
        let p2 = handleCenter(for: e, isStart: false)
        let d1 = hypot(pt.x - p1.x, pt.y - p1.y)
        let d2 = hypot(pt.x - p2.x, pt.y - p2.y)
        if d1 <= 28 && d1 <= d2 { return 1 }
        if d2 <= 28 { return 2 }
        return 0
    }

    private func extractRowString(snap: UuTermGridSnapshot, row: Int) -> String {
        guard row >= 0, row < snap.rows else { return "" }
        var out = ""
        snap.cellsData.withUnsafeBytes { raw in
            let cells = raw.bindMemory(to: PackedCellLayout.self)
            let base = row * snap.cols
            for c in 0..<snap.cols {
                let cell = cells[base + c]
                if cell.width == 0 { continue }
                if cell.codepoint == 0 { out.append(" ") }
                else if let scalar = UnicodeScalar(cell.codepoint) { out.append(Character(scalar)) }
                else { out.append(" ") }
            }
        }
        return out
    }

    /// Detects a possibly line-wrapped `http://` or `https://` URL around `tappedRow`.
    /// Maps UTF-16 code-unit offsets (used by NSRegularExpression) accurately even when CJK or Emoji precede the URL.
    private func detectUnwrappedURL(around coord: GridCoord, snap: UuTermGridSnapshot) -> (URL, GridCoord, GridCoord)? {
        let startR = max(0, coord.row - 2)
        let endR = min(snap.rows - 1, coord.row + 2)
        var joined = ""
        var utf16ToCoord: [GridCoord] = []
        for r in startR...endR {
            snap.cellsData.withUnsafeBytes { raw in
                let cells = raw.bindMemory(to: PackedCellLayout.self)
                let base = r * snap.cols
                var lastNonSpace = -1
                for c in stride(from: snap.cols - 1, through: 0, by: -1) {
                    let cp = cells[base + c].codepoint
                    if cp != 0 && cp != 0x20 { lastNonSpace = c; break }
                }
                let limit = (lastNonSpace >= snap.cols - 2) ? (snap.cols - 1) : lastNonSpace
                if limit >= 0 {
                    for c in 0...limit {
                        let cell = cells[base + c]
                        if cell.width == 0 { continue }
                        let ch: Character = (cell.codepoint != 0).then {
                            UnicodeScalar(cell.codepoint).map(Character.init) ?? " "
                        } ?? " "
                        let s = String(ch)
                        joined.append(s)
                        for _ in s.utf16 {
                            utf16ToCoord.append(GridCoord(row: r, col: c))
                        }
                    }
                }
                if limit < snap.cols - 2 {
                    joined.append(" ")
                    utf16ToCoord.append(GridCoord(row: r, col: max(0, limit)))
                }
            }
        }
        guard let regex = try? NSRegularExpression(pattern: #"https?://[^\s<>"'`)\]}]+"#) else { return nil }
        let ns = joined as NSString
        let matches = regex.matches(in: joined, range: NSRange(location: 0, length: ns.length))
        for m in matches {
            let startIdx = m.range.location
            let endIdx = m.range.location + m.range.length - 1
            guard startIdx >= 0, endIdx < utf16ToCoord.count else { continue }
            let sc = utf16ToCoord[startIdx]
            let ec = utf16ToCoord[endIdx]
            let containsTap = (coord.row > sc.row || (coord.row == sc.row && coord.col >= sc.col)) &&
                              (coord.row < ec.row || (coord.row == ec.row && coord.col <= ec.col))
            if containsTap {
                var rawURL = ns.substring(with: m.range)
                while let last = rawURL.last, ".,;:)".contains(last) { rawURL.removeLast() }
                if let url = URL(string: rawURL) {
                    return (url, sc, ec)
                }
            }
        }
        return nil
    }

    private func detectURLInSelectedText() -> URL? {
        guard let (s, e) = normalizedSelection, let controller else { return nil }
        let text = controller.extractTextRange(
            startRow: Int32(s.row), startCol: Int32(s.col),
            endRow: Int32(e.row), endCol: Int32(e.col)
        ).replacingOccurrences(of: "\n", with: "")
        guard let regex = try? NSRegularExpression(pattern: #"https?://[^\s<>"'`)\]}]+"#),
              let match = regex.firstMatch(in: text, range: NSRange(location: 0, length: (text as NSString).length)) else {
            return nil
        }
        var raw = (text as NSString).substring(with: match.range)
        while let last = raw.last, ".,;:)".contains(last) { raw.removeLast() }
        return URL(string: raw)
    }

    private func showSelectionActionBar() {
        actionBarView?.removeFromSuperview()
        let blur = UIVisualEffectView(effect: UIBlurEffect(style: isLightTheme ? .systemChromeMaterialLight : .systemChromeMaterialDark))
        blur.layer.cornerRadius = 14
        blur.clipsToBounds = true
        blur.layer.borderWidth = 0.7
        blur.layer.borderColor = (isLightTheme ? UIColor.black.withAlphaComponent(0.12) : UIColor.white.withAlphaComponent(0.18)).cgColor

        let stack = UIStackView()
        stack.axis = .horizontal
        stack.spacing = 4
        stack.alignment = .center
        stack.translatesAutoresizingMaskIntoConstraints = false
        blur.contentView.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: blur.contentView.leadingAnchor, constant: 8),
            stack.trailingAnchor.constraint(equalTo: blur.contentView.trailingAnchor, constant: -8),
            stack.topAnchor.constraint(equalTo: blur.contentView.topAnchor, constant: 5),
            stack.bottomAnchor.constraint(equalTo: blur.contentView.bottomAnchor, constant: -5)
        ])

        func makeBtn(_ title: String, tint: UIColor, action: Selector) -> UIButton {
            var cfg = UIButton.Configuration.plain()
            cfg.title = title
            cfg.baseForegroundColor = tint
            cfg.contentInsets = NSDirectionalEdgeInsets(top: 4, leading: 8, bottom: 4, trailing: 8)
            cfg.titleTextAttributesTransformer = UIConfigurationTextAttributesTransformer { inc in
                var out = inc
                out.font = UIFont.systemFont(ofSize: 12.5, weight: .semibold)
                return out
            }
            let btn = UIButton(configuration: cfg)
            btn.addTarget(self, action: action, for: .touchUpInside)
            return btn
        }

        let primaryTint: UIColor = isLightTheme ? UIColor(red: 0.145, green: 0.388, blue: 0.922, alpha: 1) : UIColor(red: 0.38, green: 0.78, blue: 0.99, alpha: 1)
        let normalTint: UIColor = isLightTheme ? UIColor(red: 0.11, green: 0.16, blue: 0.25, alpha: 1) : .white

        if detectedURL != nil {
            let linkTint: UIColor = isLightTheme
                ? UIColor(red: 0.02, green: 0.55, blue: 0.37, alpha: 1)
                : UIColor(red: 0.16, green: 0.78, blue: 0.56, alpha: 1)
            stack.addArrangedSubview(makeBtn(L10n.tr("打开链接"), tint: linkTint, action: #selector(actionOpenDetectedURL)))
        }
        stack.addArrangedSubview(makeBtn(L10n.tr("复制"), tint: primaryTint, action: #selector(actionCopySelection)))
        stack.addArrangedSubview(makeBtn(L10n.tr("整屏"), tint: normalTint, action: #selector(actionCopyViewport)))
        stack.addArrangedSubview(makeBtn(L10n.tr("粘贴"), tint: normalTint, action: #selector(actionPaste)))
        stack.addArrangedSubview(makeBtn("✕", tint: normalTint.withAlphaComponent(0.65), action: #selector(actionDismissSelection)))

        addSubview(blur)
        actionBarView = blur
        repositionSelectionBar()
    }

    private func repositionSelectionBar() {
        guard let bar = actionBarView, let (s, e) = normalizedSelection else { return }
        bar.sizeToFit()
        let barSize = bar.systemLayoutSizeFitting(UIView.layoutFittingCompressedSize)
        let topY = contentInset.top + CGFloat(s.row) * cellHeight
        let bottomY = contentInset.top + CGFloat(e.row + 1) * cellHeight
        let midX = contentInset.left + CGFloat(s.col + e.col + 1) * 0.5 * cellWidth

        let x = max(8, min(bounds.width - barSize.width - 8, midX - barSize.width / 2))
        let y: CGFloat = (topY - barSize.height - 10 >= 6)
            ? (topY - barSize.height - 10)
            : min(bounds.height - barSize.height - 8, bottomY + 10)
        bar.frame = CGRect(x: x, y: max(6, y), width: barSize.width, height: barSize.height)
    }

    @objc private func actionCopySelection() {
        guard let (s, e) = normalizedSelection, let controller else { return }
        Task { @MainActor [weak self] in
            let text = controller.extractTextRange(
                startRow: Int32(s.row), startCol: Int32(s.col),
                endRow: Int32(e.row), endCol: Int32(e.col)
            )
            controller.copyText(text, toast: L10n.tr("已复制选中文本"))
            self?.clearSelection()
        }
    }

    @objc private func actionOpenDetectedURL() {
        guard let url = detectedURL, let controller else { return }
        Task { @MainActor [weak self] in
            controller.openInAppURL(url)
            self?.clearSelection()
        }
    }

    @objc private func actionCopyViewport() {
        Task { @MainActor [weak self] in
            self?.controller?.copyEntireViewport()
            self?.clearSelection()
        }
    }

    @objc private func actionPaste() {
        Task { @MainActor [weak self] in
            self?.controller?.pasteFromClipboard()
            self?.clearSelection()
        }
    }

    @objc private func actionDismissSelection() {
        clearSelection()
    }

    // MARK: - Gestures & Inertial Scrollback

    func stopMomentumScroll() {
        displayLink?.invalidate()
        displayLink = nil
        scrollVelocityY = 0
        scrollCarryY = 0
    }

    @objc private func handleTap(_ recognizer: UITapGestureRecognizer) {
        stopMomentumScroll()
        let pt = recognizer.location(in: self)
        if let bar = actionBarView, bar.frame.contains(pt) {
            return
        }
        if selStart != nil {
            clearSelection()
            return
        }
        if let snap = snapshot, snap.mouseMode > 0, let coord = gridCoord(at: pt) {
            if !isFirstResponder {
                becomeFirstResponder()
            }
            Task { @MainActor [weak self] in
                self?.controller?.sendMouseClick(row: Int32(coord.row), col: Int32(coord.col), button: 1)
            }
            return
        }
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
                    self?.controller?.showFontSizeHud("\(Int(snapped))pt")
                }
            }
        default:
            break
        }
    }

    @objc private func handlePan(_ recognizer: UIPanGestureRecognizer) {
        let pt = recognizer.location(in: self)
        if recognizer.state == .began {
            stopMomentumScroll()
            refreshSnapshotFromController()
            if selStart != nil {
                draggingHandle = hitTestHandle(at: pt)
                if draggingHandle != 0 {
                    selectionHaptic.prepare()
                    return
                }
            }
            panAccumulatedY = 0
            return
        }

        // Dragging a selection teardrop handle
        if draggingHandle != 0 {
            if recognizer.state == .changed, let coord = gridCoord(at: pt) {
                if draggingHandle == 1 && selStart != coord {
                    selStart = coord
                    selectionHaptic.selectionChanged()
                    setNeedsDisplay()
                    repositionSelectionBar()
                } else if draggingHandle == 2 && selEnd != coord {
                    selEnd = coord
                    selectionHaptic.selectionChanged()
                    setNeedsDisplay()
                    repositionSelectionBar()
                }
            } else if recognizer.state == .ended || recognizer.state == .cancelled {
                draggingHandle = 0
                detectedURL = detectURLInSelectedText()
                showSelectionActionBar()
            }
            return
        }

        guard let controller, let tabId = controller.activeTabId, let snap = snapshot else { return }

        if recognizer.state == .changed {
            let translation = recognizer.translation(in: self)
            recognizer.setTranslation(.zero, in: self)
            applyScrollDeltaY(translation.y, at: pt, snap: snap, controller: controller, tabId: tabId)
        } else if recognizer.state == .ended {
            let vy = recognizer.velocity(in: self).y
            let usesRemoteWheel = snap.altScreen || (snap.mouseMode > 0 && snap.scrollbackLines == 0)
            if !usesRemoteWheel && snap.scrollbackLines > 0 && abs(vy) > 140 {
                scrollVelocityY = vy
                scrollCarryY = 0
                let proxy = WeakDisplayLinkProxy(target: self)
                displayLink = CADisplayLink(target: proxy, selector: #selector(WeakDisplayLinkProxy.step(_:)))
                displayLink?.add(to: .main, forMode: .common)
            }
        }
    }

    private func applyScrollDeltaY(_ dy: CGFloat, at pt: CGPoint, snap: UuTermGridSnapshot,
                                   controller: UuTerminalController, tabId: Int32) {
        panAccumulatedY += dy
        let lineH = max(10.0, cellHeight)
        let lineDelta = Int32(panAccumulatedY / lineH)
        guard lineDelta != 0 else { return }
        panAccumulatedY -= CGFloat(lineDelta) * lineH

        let steps = min(abs(Int(lineDelta)), 5)
        let scrollUp = lineDelta > 0

        if snap.mouseMode > 0 && (snap.altScreen || snap.scrollbackLines == 0) {
            let coord = gridCoord(at: pt) ?? GridCoord(row: snap.rows / 2, col: snap.cols / 2)
            controller.sendMouseWheel(up: scrollUp, row: Int32(coord.row), col: Int32(coord.col), steps: steps)
        } else if snap.altScreen {
            let key: TermSpecialKey = scrollUp ? .up : .down
            for _ in 0..<steps { controller.sendSpecialKey(key) }
        } else {
            let maxOffset = Int32(max(0, snap.scrollbackLines))
            guard maxOffset > 0 else { return }
            let current = controller.scrollOffsets[tabId] ?? 0
            let next = max(0, min(maxOffset, current + lineDelta))
            if next == 0 || next == maxOffset { stopMomentumScroll() }
            controller.setScrollOffset(next, for: tabId)
        }
    }

    @objc fileprivate func stepMomentumScroll(_ link: CADisplayLink) {
        guard let controller, let tabId = controller.activeTabId, let snap = snapshot,
              !snap.altScreen, snap.scrollbackLines > 0 else {
            stopMomentumScroll()
            return
        }
        let dt = CGFloat(min(0.033, max(0.001, link.targetTimestamp - link.timestamp)))
        scrollCarryY += scrollVelocityY * dt
        scrollVelocityY *= 0.92
        let lineH = max(10.0, cellHeight)
        let lineDelta = Int32(scrollCarryY / lineH)
        if lineDelta != 0 {
            scrollCarryY -= CGFloat(lineDelta) * lineH
            let maxOffset = Int32(max(0, snap.scrollbackLines))
            let current = controller.scrollOffsets[tabId] ?? 0
            let next = max(0, min(maxOffset, current + lineDelta))
            controller.setScrollOffset(next, for: tabId)
            if next == 0 || next == maxOffset {
                stopMomentumScroll()
                return
            }
        }
        if abs(scrollVelocityY) < 40 {
            stopMomentumScroll()
        }
    }

    @objc private func handleLongPress(_ recognizer: UILongPressGestureRecognizer) {
        guard recognizer.state == .began, let snap = snapshot else { return }
        stopMomentumScroll()
        let pt = recognizer.location(in: self)
        guard let coord = gridCoord(at: pt) else { return }
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()

        // 1. Check if long-pressed on an unwrapped URL spanning 1 or more wrapped lines!
        if let (url, sc, ec) = detectUnwrappedURL(around: coord, snap: snap) {
            selStart = sc
            selEnd = ec
            detectedURL = url
            setNeedsDisplay()
            showSelectionActionBar()
            return
        }

        // 2. Otherwise select the contiguous word under the finger
        var cStart = coord.col
        var cEnd = coord.col
        snap.cellsData.withUnsafeBytes { raw in
            let cells = raw.bindMemory(to: PackedCellLayout.self)
            let base = coord.row * snap.cols
            func isWord(_ c: Int) -> Bool {
                let cp = cells[base + c].codepoint
                if cp == 0 || cp == 0x20 { return false }
                if cp > 127 { return true }
                guard let scalar = UnicodeScalar(cp) else { return false }
                let ch = Character(scalar)
                return ch.isLetter || ch.isNumber || "_-./:@~".contains(ch)
            }
            if isWord(coord.col) {
                while cStart > 0 && isWord(cStart - 1) { cStart -= 1 }
                while cEnd + 1 < snap.cols && isWord(cEnd + 1) { cEnd += 1 }
            }
        }
        selStart = GridCoord(row: coord.row, col: cStart)
        selEnd = GridCoord(row: coord.row, col: cEnd)
        detectedURL = detectURLInSelectedText()
        setNeedsDisplay()
        showSelectionActionBar()
    }

    // MARK: - Hardware Keyboard Passthrough

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        if !handleHardwarePresses(presses) {
            super.pressesBegan(presses, with: event)
        }
    }

    @discardableResult
    fileprivate func handleHardwarePresses(_ presses: Set<UIPress>) -> Bool {
        var handled = false
        for press in presses {
            guard let key = press.key else { continue }
            var rawMods: UInt32 = 0
            if key.modifierFlags.contains(.shift) { rawMods |= TermKeyMod.shift }
            if key.modifierFlags.contains(.alternate) { rawMods |= TermKeyMod.alt }
            if key.modifierFlags.contains(.control) { rawMods |= TermKeyMod.ctrl }
            let mods = rawMods

            if key.modifierFlags.contains(.command) {
                let ch = key.charactersIgnoringModifiers.lowercased()
                if ch == "v" {
                    Task { @MainActor [weak self] in self?.controller?.pasteFromClipboard() }
                    handled = true
                    continue
                } else if ch == "c" {
                    if selStart != nil && selEnd != nil {
                        actionCopySelection()
                    } else {
                        Task { @MainActor [weak self] in self?.controller?.copyEntireViewport() }
                    }
                    handled = true
                    continue
                } else if ch == "k" {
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
        return handled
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

    // MARK: - High-FPS CoreText Glyph-Batched Grid Rendering (< 1ms / frame)

    private static func fillArgb(_ ctx: CGContext, argb: UInt32, alphaScale: CGFloat = 1.0) {
        let a = (CGFloat((argb >> 24) & 0xFF) / 255.0) * alphaScale
        let r = CGFloat((argb >> 16) & 0xFF) / 255.0
        let g = CGFloat((argb >> 8) & 0xFF) / 255.0
        let b = CGFloat(argb & 0xFF) / 255.0
        ctx.setFillColor(red: r, green: g, blue: b, alpha: a)
    }

    private func argbForUIColor(_ color: UIColor) -> UInt32 {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 1
        color.getRed(&r, green: &g, blue: &b, alpha: &a)
        let ai = UInt32(max(0, min(255, Int(a * 255.0 + 0.5))))
        let ri = UInt32(max(0, min(255, Int(r * 255.0 + 0.5))))
        let gi = UInt32(max(0, min(255, Int(g * 255.0 + 0.5))))
        let bi = UInt32(max(0, min(255, Int(b * 255.0 + 0.5))))
        return (ai << 24) | (ri << 16) | (gi << 8) | bi
    }

    private func cachedUnicodeLine(codepoint: UInt32, style: UInt8, fgArgb: UInt32) -> CTLine? {
        let key: UInt64 = (UInt64(codepoint) << 36) | (UInt64(style) << 32) | UInt64(fgArgb)
        if let existing = unicodeLineCache[key] { return existing }
        guard let scalar = UnicodeScalar(codepoint) else { return nil }
        if unicodeLineCache.count >= 512 {
            unicodeLineCache.removeAll(keepingCapacity: true)
        }
        let isBold = (style & 1) != 0
        let isItalic = (style & 2) != 0
        let isFaint = (style & 4) != 0
        let font = isBold ? boldFont : (isItalic ? italicFont : regularFont)
        let a = (CGFloat((fgArgb >> 24) & 0xFF) / 255.0) * (isFaint ? 0.58 : 1.0)
        let r = CGFloat((fgArgb >> 16) & 0xFF) / 255.0
        let g = CGFloat((fgArgb >> 8) & 0xFF) / 255.0
        let b = CGFloat(fgArgb & 0xFF) / 255.0
        let color = UIColor(red: r, green: g, blue: b, alpha: a)
        var attrs: [NSAttributedString.Key: Any] = [
            .font: font,
            .foregroundColor: color
        ]
        if isItalic && !hasNativeItalicFont {
            attrs[.obliqueness] = 0.22
        }
        let line = CTLineCreateWithAttributedString(NSAttributedString(string: String(scalar), attributes: attrs))
        unicodeLineCache[key] = line
        return line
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
        let selRange = normalizedSelection
        let showLiveCursor = snap.cursorVisible && snap.scrollOffset == 0 &&
            snap.cursorRow >= 0 && snap.cursorRow < rows &&
            snap.cursorCol >= 0 && snap.cursorCol < cols
        let isFilledBlockCursor = showLiveCursor && isFirstResponder && snap.cursorShape != 2 && snap.cursorShape != 3

        let defaultBgArgb = argbForUIColor(defaultBgColor)
        let defaultFgArgb = argbForUIColor(defaultFgColor)
        let cursorFgArgb = argbForUIColor(cursorFgColor)

        if glyphRunBuf.capacity < cols { glyphRunBuf.reserveCapacity(cols) }
        if posRunBuf.capacity < cols { posRunBuf.reserveCapacity(cols) }

        let uprightTextMatrix = CGAffineTransform.identity
        let syntheticItalicMatrix = CGAffineTransform(a: 1.0, b: 0.0, c: 0.22, d: 1.0, tx: 0, ty: 0)
        ctx.setShouldAntialias(true)
        ctx.setShouldSmoothFonts(true)
        ctx.setTextDrawingMode(.fill)

        snap.cellsData.withUnsafeBytes { rawBuf in
            let cells = rawBuf.bindMemory(to: PackedCellLayout.self)
            for row in 0..<rows {
                let y = oy + CGFloat(row) * ch
                if y + ch < rect.minY || y > rect.maxY { continue }
                let rowBase = row * cols

                // Pass 1: Batched contiguous background fills + selection highlights
                var runBgArgb: UInt32 = 0
                var runStartX: CGFloat = 0
                var runWidth: CGFloat = 0

                func flushBgRun() {
                    if runBgArgb != 0 && runWidth > 0 {
                        Self.fillArgb(ctx, argb: runBgArgb)
                        ctx.fill(CGRect(x: runStartX, y: y, width: runWidth, height: ch))
                    }
                    runBgArgb = 0
                    runWidth = 0
                }

                for col in 0..<cols {
                    let cell = cells[rowBase + col]
                    if cell.width == 0 { continue }
                    let span = CGFloat(max(1, Int(cell.width)))
                    let cx = ox + CGFloat(col) * cw
                    let cellW = cw * span

                    let isReverse = (cell.attrs & (1 << 4)) != 0
                    let isCursorCell = showLiveCursor && row == snap.cursorRow && col == snap.cursorCol

                    if isCursorCell && isFilledBlockCursor {
                        flushBgRun()
                        ctx.setFillColor(cursorColor.cgColor)
                        ctx.fill(CGRect(x: cx, y: y + 0.5, width: cellW, height: ch - 1.0))
                        continue
                    }

                    let resolvedBg: UInt32 = isReverse
                        ? (cell.fgArgb != 0 ? cell.fgArgb : defaultFgArgb)
                        : cell.bgArgb

                    if resolvedBg != 0 {
                        if resolvedBg == runBgArgb && abs((runStartX + runWidth) - cx) < 0.5 {
                            runWidth += cellW
                        } else {
                            flushBgRun()
                            runBgArgb = resolvedBg
                            runStartX = cx
                            runWidth = cellW
                        }
                    } else {
                        flushBgRun()
                    }
                }
                flushBgRun()

                // Selection highlight for this row (single merged rect!)
                if let (s, e) = selRange, row >= s.row && row <= e.row {
                    let c0 = (row == s.row) ? s.col : 0
                    let c1 = (row == e.row) ? e.col : (cols - 1)
                    if c1 >= c0 {
                        ctx.setFillColor(selectionFillColor.cgColor)
                        ctx.fill(CGRect(
                            x: ox + CGFloat(c0) * cw,
                            y: y,
                            width: CGFloat(c1 - c0 + 1) * cw,
                            height: ch
                        ))
                    }
                }

                // Pass 2: Batched CoreText ASCII glyph runs + cached CTLine Unicode fallback
                // Transform into standard Y-up CoreText coordinates anchored at this row's baseline
                // so CTFontDrawGlyphs (which transforms positions by textMatrix) & CTLineDraw both
                // render upright right on baselineY with zero coordinate inversion.
                let baselineY = y + fontBaselineOffset
                ctx.saveGState()
                ctx.translateBy(x: 0, y: baselineY)
                ctx.scaleBy(x: 1.0, y: -1.0)

                var activeStyleKey: UInt64 = .max
                var activeCTFont: CTFont = regularCTFont
                var activeFgArgb: UInt32 = defaultFgArgb
                var activeFaint = false
                var activeSyntheticItalic = false
                var rowHasDecorations = false
                glyphRunBuf.removeAll(keepingCapacity: true)
                posRunBuf.removeAll(keepingCapacity: true)

                func flushGlyphRun() {
                    guard !glyphRunBuf.isEmpty else { return }
                    ctx.textMatrix = activeSyntheticItalic ? syntheticItalicMatrix : uprightTextMatrix
                    Self.fillArgb(ctx, argb: activeFgArgb, alphaScale: activeFaint ? 0.58 : 1.0)
                    CTFontDrawGlyphs(activeCTFont, &glyphRunBuf, &posRunBuf, glyphRunBuf.count, ctx)
                    glyphRunBuf.removeAll(keepingCapacity: true)
                    posRunBuf.removeAll(keepingCapacity: true)
                }

                for col in 0..<cols {
                    let cell = cells[rowBase + col]
                    if cell.width == 0 { continue }
                    let cp = cell.codepoint
                    let isUnderline = (cell.attrs & (1 << 2)) != 0
                    let isStrike = (cell.attrs & (1 << 3)) != 0
                    if isUnderline || isStrike { rowHasDecorations = true }
                    if cp == 0 || cp == 0x20 { continue }

                    let isReverse = (cell.attrs & (1 << 4)) != 0
                    let isBold = (cell.attrs & (1 << 0)) != 0
                    let isItalic = (cell.attrs & (1 << 1)) != 0
                    let isFaint = (cell.attrs & (1 << 6)) != 0
                    let isCursorCell = showLiveCursor && row == snap.cursorRow && col == snap.cursorCol

                    let fgArgb: UInt32
                    if isCursorCell && isFilledBlockCursor {
                        fgArgb = cursorFgArgb
                    } else if isReverse {
                        fgArgb = cell.bgArgb != 0 ? cell.bgArgb : defaultBgArgb
                    } else {
                        fgArgb = cell.fgArgb != 0 ? cell.fgArgb : defaultFgArgb
                    }

                    let cx = ox + CGFloat(col) * cw
                    let styleBits: UInt8 = (isBold ? 1 : 0) | (isItalic ? 2 : 0) | (isFaint ? 4 : 0)

                    var drewAscii = false
                    if cp > 0x20 && cp <= 0x7E {
                        let asciiIdx = Int(cp - 0x20)
                        let glyph = isBold ? boldAsciiGlyphs[asciiIdx]
                            : (isItalic ? italicAsciiGlyphs[asciiIdx] : regularAsciiGlyphs[asciiIdx])
                        if glyph != 0 {
                            let styleKey = (UInt64(styleBits) << 32) | UInt64(fgArgb)
                            if styleKey != activeStyleKey {
                                flushGlyphRun()
                                activeStyleKey = styleKey
                                activeCTFont = isBold ? boldCTFont : (isItalic ? italicCTFont : regularCTFont)
                                activeFgArgb = fgArgb
                                activeFaint = isFaint
                                activeSyntheticItalic = isItalic && !hasNativeItalicFont
                            }
                            glyphRunBuf.append(glyph)
                            posRunBuf.append(CGPoint(x: cx, y: 0))
                            drewAscii = true
                        }
                    }

                    if !drewAscii {
                        flushGlyphRun()
                        activeStyleKey = .max
                        if let line = cachedUnicodeLine(codepoint: cp, style: styleBits, fgArgb: fgArgb) {
                            ctx.textMatrix = uprightTextMatrix
                            ctx.textPosition = CGPoint(x: cx, y: 0)
                            CTLineDraw(line, ctx)
                        }
                    }
                }
                flushGlyphRun()
                ctx.restoreGState()

                // Pass 3 (only if any cell on this row has underline or strikethrough)
                if rowHasDecorations {
                    for col in 0..<cols {
                        let cell = cells[rowBase + col]
                        if cell.width == 0 { continue }
                        let isUnderline = (cell.attrs & (1 << 2)) != 0
                        let isStrike = (cell.attrs & (1 << 3)) != 0
                        guard isUnderline || isStrike else { continue }
                        let isReverse = (cell.attrs & (1 << 4)) != 0
                        let isFaint = (cell.attrs & (1 << 6)) != 0
                        let isCursorCell = showLiveCursor && row == snap.cursorRow && col == snap.cursorCol
                        let fgArgb: UInt32
                        if isCursorCell && isFilledBlockCursor {
                            fgArgb = cursorFgArgb
                        } else if isReverse {
                            fgArgb = cell.bgArgb != 0 ? cell.bgArgb : defaultBgArgb
                        } else {
                            fgArgb = cell.fgArgb != 0 ? cell.fgArgb : defaultFgArgb
                        }
                        let cx = ox + CGFloat(col) * cw
                        let span = CGFloat(max(1, Int(cell.width)))
                        Self.fillArgb(ctx, argb: fgArgb, alphaScale: isFaint ? 0.58 : 1.0)
                        if isUnderline {
                            ctx.fill(CGRect(x: cx, y: y + ch - 1.5, width: cw * span, height: 1.0))
                        }
                        if isStrike {
                            ctx.fill(CGRect(x: cx, y: y + ch * 0.5, width: cw * span, height: 1.0))
                        }
                    }
                }
            }
        }

        // Draw non-block or unfocused hollow cursor outline
        if showLiveCursor && !isFilledBlockCursor {
            let cx = ox + CGFloat(snap.cursorCol) * cw
            let cy = oy + CGFloat(snap.cursorRow) * ch
            ctx.setFillColor(cursorColor.cgColor)
            switch snap.cursorShape {
            case 2: // underline
                ctx.fill(CGRect(x: cx, y: cy + ch - 2.5, width: cw, height: 2.5))
            case 3: // bar
                ctx.fill(CGRect(x: cx, y: cy + 1, width: 2.0, height: ch - 2))
            default: // hollow unfocused block
                let blockRect = CGRect(x: cx, y: cy + 0.5, width: cw, height: ch - 1.0)
                ctx.setStrokeColor(cursorColor.cgColor)
                ctx.setLineWidth(1.25)
                ctx.stroke(blockRect.insetBy(dx: 0.6, dy: 0.6))
            }
        }

        // Draw inline CJK/IME preedit composing preview at the active cursor position
        if showLiveCursor && !imeComposingText.isEmpty {
            let cx = ox + CGFloat(snap.cursorCol) * cw
            let cy = oy + CGFloat(snap.cursorRow) * ch
            let attrs: [NSAttributedString.Key: Any] = [
                .font: regularFont,
                .foregroundColor: isLightTheme ? UIColor(red: 0.06, green: 0.17, blue: 0.36, alpha: 1.0) : UIColor.white
            ]
            let attrStr = NSAttributedString(string: imeComposingText, attributes: attrs)
            let size = attrStr.size()
            let boxW = min(max(cw, ceil(size.width) + 6), max(cw, bounds.width - cx - contentInset.right))
            let boxRect = CGRect(x: cx, y: cy, width: boxW, height: ch)
            let bgCol = isLightTheme
                ? UIColor(red: 0.90, green: 0.94, blue: 1.0, alpha: 0.96)
                : UIColor(red: 0.12, green: 0.18, blue: 0.28, alpha: 0.96)
            ctx.setFillColor(bgCol.cgColor)
            ctx.fill(boxRect)
            ctx.saveGState()
            ctx.clip(to: boxRect)
            attrStr.draw(in: CGRect(x: cx + 3, y: cy + max(0, (ch - size.height) * 0.5), width: boxW - 4, height: ch))
            ctx.restoreGState()
            ctx.setFillColor(cursorColor.cgColor)
            ctx.fill(CGRect(x: cx, y: cy + ch - 2.0, width: boxW, height: 2.0))
        }

        // Draw selection drag handles
        if let (s, e) = selRange {
            let p1 = handleCenter(for: s, isStart: true)
            let p2 = handleCenter(for: e, isStart: false)
            ctx.setFillColor(cursorColor.cgColor)
            ctx.fillEllipse(in: CGRect(x: p1.x - 5, y: p1.y - 5, width: 10, height: 10))
            ctx.fillEllipse(in: CGRect(x: p2.x - 5, y: p2.y - 5, width: 10, height: 10))
        }
    }
}

private extension Bool {
    func then<T>(_ body: () -> T) -> T? {
        self ? body() : nil
    }
}
