import SwiftUI
import UIKit

enum UuVkModalMode: Equatable {
    case none
    case planLibrary
    case canvasEditor
}

/// M6 Layer 3 + Layer 7 Complete Gaming Virtual Controls (VKWidget) Suite on iOS:
/// - L3 Multi-Touch Runtime UIView (point(inside:with:) pass-through so simultaneous WASD + background camera aim works!)
/// - L7 Plan Library Modal (light theme) + Global VK Settings Sheet
/// - L7 Interactive Canvas Editor + Dirty-Exit Alert
/// - L7 Sub-Editors (#28282F): 3-Category Key Picker, Combo Key Picker, Macro Timeline Editor, 2-Stage Wheel & Table Folder Editor
struct UuVkOverlayAndEditorsContainer: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject var controller: UuSessionController
    @ObservedObject var prefs: UuPrefsStore

    @Binding var modalMode: UuVkModalMode
    let containerSize: CGSize
    let safeInsets: EdgeInsets

    var body: some View {
        ZStack {
            // Layer 3: Multi-Touch Runtime VKWidget Overlay (yields cleanly while docked keyboard is open)
            if prefs.keymappingEnabled && !session.viewOnly && modalMode == .none
                && !(controller.keyboardPanelVisible && !prefs.floatingPcKeyboard) {
                UuVkRuntimeRepresentable(
                    controller: controller,
                    prefs: prefs,
                    revision: controller.vkRuntimeRevision,
                    containerSize: containerSize,
                    safeInsets: safeInsets
                )
                .frame(width: containerSize.width, height: containerSize.height)
            }

            // Layer 7: Plan Library or Canvas Editor + Sub-Editors
            if modalMode == .planLibrary {
                UuVkPlanLibraryModalView(
                    controller: controller,
                    prefs: prefs,
                    containerSize: containerSize,
                    safeInsets: safeInsets,
                    onClose: { modalMode = .none },
                    onEditPlan: { plan in
                        prefs.activeVkPlanId = (plan["plan_id"] as? String) ?? "default_pc"
                        modalMode = .canvasEditor
                    }
                )
                .zIndex(60)
            } else if modalMode == .canvasEditor {
                UuVkCanvasEditorModalView(
                    controller: controller,
                    prefs: prefs,
                    containerSize: containerSize,
                    safeInsets: safeInsets,
                    onClose: { modalMode = .none }
                )
                .environment(\.colorScheme, .dark)
                .zIndex(60)
            }
        }
    }
}

// MARK: - Widget Formatting Helpers

private enum UuVkGlyphKind {
    case none, mouseLeft, mouseRight, mouseMiddle, scrollAll, scrollUp, scrollDown
    case folderRound, folderTable, eye, zoom, camera, keyboard
}

private struct UuVkBadgeInfo {
    let primary: String
    let secondary: String?
    let glyph: UuVkGlyphKind
}

private func uuWidgetRadiusPt(_ w: [String: Any], globalScale: CGFloat) -> CGFloat {
    let icon = w["icon"] as? [String: Any]
    let type = w["type"] as? String ?? "single_key"
    let isWheel = (type == "direction_swipehold" || type == "letter_wheel")
    let basePt: CGFloat
    if let rateNum = icon?["rate"] as? NSNumber, !(icon?["rate"] is Bool) {
        let rate = CGFloat(max(1, min(20, rateNum.intValue)))
        basePt = isWheel ? (44.0 + rate * 3.2) : (16.0 + rate * 2.1)
    } else if let radNum = icon?["radius"] as? NSNumber, !(icon?["radius"] is Bool) {
        let rad = CGFloat(radNum.doubleValue)
        basePt = isWheel ? max(46.0, min(86.0, rad)) : max(16.0, min(34.0, rad))
    } else {
        basePt = isWheel ? 60.0 : 22.0
    }
    return basePt * globalScale
}

private func uuWidgetBadgeInfo(_ w: [String: Any]) -> UuVkBadgeInfo {
    let type = w["type"] as? String ?? "single_key"
    let label = w["label"] as? String ?? ""
    let disp = (w["display_name"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    let desc = (w["description"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)

    if type == "collection_round" {
        return UuVkBadgeInfo(primary: desc.isEmpty ? L10n.tr("轮盘") : L10n.tr(desc), secondary: nil, glyph: .folderRound)
    }
    if type == "collection_table" {
        return UuVkBadgeInfo(primary: desc.isEmpty ? L10n.tr("列表") : L10n.tr(desc), secondary: nil, glyph: .folderTable)
    }
    if type == "directional_mouse_scroll" {
        return UuVkBadgeInfo(primary: desc, secondary: nil, glyph: .scrollAll)
    }
    if type == "oneway_mouse_scroll" {
        let dir = ((w["extra"] as? [String: Any])?["direction"] as? String ?? "up").lowercased()
        return UuVkBadgeInfo(primary: desc, secondary: nil, glyph: dir == "down" ? .scrollDown : .scrollUp)
    }
    switch label {
    case "MOUSE_PRIMARY":
        return UuVkBadgeInfo(primary: desc, secondary: nil, glyph: .mouseLeft)
    case "MOUSE_SECONDARY":
        return UuVkBadgeInfo(primary: desc, secondary: nil, glyph: .mouseRight)
    case "MOUSE_TERTIARY":
        return UuVkBadgeInfo(primary: desc, secondary: nil, glyph: .mouseMiddle)
    case "visibility_switch":
        return UuVkBadgeInfo(primary: "", secondary: nil, glyph: .eye)
    case "quick_zoom":
        return UuVkBadgeInfo(primary: "", secondary: nil, glyph: .zoom)
    case "right_mouse_mode":
        return UuVkBadgeInfo(primary: "", secondary: nil, glyph: .camera)
    case "keyboard_switch":
        return UuVkBadgeInfo(primary: "", secondary: nil, glyph: .keyboard)
    default:
        break
    }

    if type == "macro_key" {
        let top = !desc.isEmpty ? L10n.tr(desc) : (disp.isEmpty ? L10n.tr("宏") : L10n.tr(disp))
        return UuVkBadgeInfo(primary: top, secondary: nil, glyph: .none)
    }
    if type == "combination_key" {
        if !desc.isEmpty && !disp.isEmpty && desc.caseInsensitiveCompare(disp) != .orderedSame {
            return UuVkBadgeInfo(primary: desc, secondary: disp, glyph: .none)
        }
        return UuVkBadgeInfo(primary: !desc.isEmpty ? desc : (disp.isEmpty ? label : disp), secondary: nil, glyph: .none)
    }

    let keyText = !disp.isEmpty ? disp : label
    if !desc.isEmpty && !keyText.isEmpty && desc.caseInsensitiveCompare(keyText) != .orderedSame {
        return UuVkBadgeInfo(primary: desc, secondary: keyText, glyph: .none)
    }
    return UuVkBadgeInfo(primary: !desc.isEmpty ? desc : keyText, secondary: nil, glyph: .none)
}

private func uuShortWidgetTitle(_ w: [String: Any]) -> String {
    let info = uuWidgetBadgeInfo(w)
    if !info.primary.isEmpty { return info.primary }
    switch info.glyph {
    case .mouseLeft: return L10n.tr("左键")
    case .mouseRight: return L10n.tr("右键")
    case .mouseMiddle: return L10n.tr("中键")
    case .scrollAll: return L10n.tr("滚轮↕")
    case .scrollUp: return L10n.tr("滚轮↑")
    case .scrollDown: return L10n.tr("滚轮↓")
    case .folderRound: return L10n.tr("轮盘夹")
    case .folderTable: return L10n.tr("列表夹")
    case .eye: return L10n.tr("显隐")
    case .zoom: return L10n.tr("放大")
    case .camera: return L10n.tr("视角")
    case .keyboard: return L10n.tr("键盘")
    case .none: return w["label"] as? String ?? ""
    }
}

private func uuWheelDirectionLabels(_ label: String) -> [String] {
    if label.uppercased().contains("UP") {
        return ["↑", "←", "↓", "→"]
    }
    let parts = label.split(separator: "+").map(String.init)
    if parts.count >= 4 {
        return Array(parts.prefix(4))
    }
    return ["W", "A", "S", "D"]
}

private func uuDrawMouseGlyph(in ctx: CGContext, cx: CGFloat, cy: CGFloat, size: CGFloat,
                              highlight: UuVkGlyphKind, alpha: CGFloat) {
    let mw = size * 0.72
    let mh = size * 1.02
    let rect = CGRect(x: cx - mw / 2, y: cy - mh / 2, width: mw, height: mh)
    let body = UIBezierPath(roundedRect: rect, cornerRadius: mw * 0.46)
    UIColor(white: 1.0, alpha: 0.16 * alpha).setFill()
    body.fill()

    // Highlight active mouse button quadrant in brand blue
    ctx.saveGState()
    body.addClip()
    let splitY = rect.minY + mh * 0.44
    let accent = UIColor(red: 0x3A/255, green: 0x7B/255, blue: 0xFC/255, alpha: min(1.0, alpha + 0.1))
    accent.setFill()
    switch highlight {
    case .mouseLeft:
        UIRectFill(CGRect(x: rect.minX, y: rect.minY, width: mw * 0.5, height: splitY - rect.minY))
    case .mouseRight:
        UIRectFill(CGRect(x: cx, y: rect.minY, width: mw * 0.5, height: splitY - rect.minY))
    case .mouseMiddle:
        let wRect = CGRect(x: cx - mw * 0.14, y: rect.minY + mh * 0.10, width: mw * 0.28, height: mh * 0.26)
        UIBezierPath(roundedRect: wRect, cornerRadius: mw * 0.12).fill()
    default:
        break
    }
    ctx.restoreGState()

    UIColor(white: 1.0, alpha: 0.90 * alpha).setStroke()
    body.lineWidth = max(1.1, size * 0.065)
    body.stroke()

    let div = UIBezierPath()
    div.move(to: CGPoint(x: rect.minX, y: splitY))
    div.addLine(to: CGPoint(x: rect.maxX, y: splitY))
    div.move(to: CGPoint(x: cx, y: rect.minY))
    div.addLine(to: CGPoint(x: cx, y: splitY))
    div.lineWidth = max(0.9, size * 0.05)
    div.stroke()
}

private func uuDrawSymbolGlyph(in ctx: CGContext, glyph: UuVkGlyphKind, cx: CGFloat, cy: CGFloat,
                               r: CGFloat, label: String, alpha: CGFloat) {
    let iconSize = max(11, r * 0.86)
    let color = UIColor(white: 1.0, alpha: min(1.0, alpha + 0.15))

    switch glyph {
    case .mouseLeft, .mouseRight, .mouseMiddle:
        let offsetY: CGFloat = label.isEmpty ? 0 : -r * 0.18
        uuDrawMouseGlyph(in: ctx, cx: cx, cy: cy + offsetY, size: label.isEmpty ? r * 1.12 : r * 0.86,
                         highlight: glyph, alpha: alpha)
        if !label.isEmpty {
            let attrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: max(7.5, min(10, r * 0.34)), weight: .semibold),
                .foregroundColor: color
            ]
            let ns = label as NSString
            let sz = ns.size(withAttributes: attrs)
            ns.draw(at: CGPoint(x: cx - sz.width / 2, y: cy + r * 0.42 - sz.height / 2), withAttributes: attrs)
        }
    case .scrollAll, .scrollUp, .scrollDown:
        let sym = (glyph == .scrollAll) ? "⇅" : (glyph == .scrollUp ? "▲" : "▼")
        let attrs: [NSAttributedString.Key: Any] = [
            .font: UIFont.boldSystemFont(ofSize: max(11, min(16, r * 0.62))),
            .foregroundColor: color
        ]
        let ns = sym as NSString
        let sz = ns.size(withAttributes: attrs)
        ns.draw(at: CGPoint(x: cx - sz.width / 2, y: cy - sz.height / 2), withAttributes: attrs)
    case .folderRound:
        // 6-spoke radial wheel badge + optional caption
        let spokeR = label.isEmpty ? r * 0.48 : r * 0.34
        let iconY = label.isEmpty ? cy : (cy - r * 0.22)
        let ring = UIBezierPath(ovalIn: CGRect(x: cx - spokeR, y: iconY - spokeR, width: spokeR * 2, height: spokeR * 2))
        color.withAlphaComponent(0.85 * alpha).setStroke()
        ring.lineWidth = max(1.0, r * 0.06)
        ring.stroke()
        let spokes = UIBezierPath()
        for k in 0..<3 {
            let a = CGFloat(k) * .pi / 3.0
            spokes.move(to: CGPoint(x: cx - cos(a) * spokeR, y: iconY - sin(a) * spokeR))
            spokes.addLine(to: CGPoint(x: cx + cos(a) * spokeR, y: iconY + sin(a) * spokeR))
        }
        spokes.lineWidth = max(0.8, r * 0.045)
        spokes.stroke()
        if !label.isEmpty {
            let attrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.boldSystemFont(ofSize: max(8.5, min(11, r * 0.38))),
                .foregroundColor: color
            ]
            let ns = label as NSString
            let sz = ns.size(withAttributes: attrs)
            ns.draw(at: CGPoint(x: cx - sz.width / 2, y: cy + r * 0.34 - sz.height / 2), withAttributes: attrs)
        }
    case .folderTable:
        let txt = label.isEmpty ? L10n.tr("列表") : label
        let attrs: [NSAttributedString.Key: Any] = [
            .font: UIFont.boldSystemFont(ofSize: max(9.5, min(13, r * 0.48))),
            .foregroundColor: color
        ]
        let ns = ("⊞ " + txt) as NSString
        let sz = ns.size(withAttributes: attrs)
        ns.draw(at: CGPoint(x: cx - sz.width / 2, y: cy - sz.height / 2), withAttributes: attrs)
    case .eye, .zoom, .camera, .keyboard:
        let sfName: String
        switch glyph {
        case .eye: sfName = "eye"
        case .zoom: sfName = "plus.magnifyingglass"
        case .camera: sfName = "viewfinder"
        default: sfName = "keyboard"
        }
        let cfg = UIImage.SymbolConfiguration(pointSize: iconSize * 0.85, weight: .semibold)
        if let img = UIImage(systemName: sfName, withConfiguration: cfg)?.withTintColor(color, renderingMode: .alwaysOriginal) {
            let sz = img.size
            img.draw(in: CGRect(x: cx - sz.width / 2, y: cy - sz.height / 2, width: sz.width, height: sz.height))
        }
    case .none:
        break
    }
}

// MARK: - Layer 3 Multi-Touch Runtime UIView

private struct UuVkRuntimeRepresentable: UIViewRepresentable {
    let controller: UuSessionController
    let prefs: UuPrefsStore
    let revision: UInt64
    let containerSize: CGSize
    let safeInsets: EdgeInsets

    func makeUIView(context: Context) -> UuVkRuntimeUIView {
        let v = UuVkRuntimeUIView()
        v.controller = controller
        v.prefs = prefs
        v.safeInsets = safeInsets
        v.reloadPlan()
        return v
    }

    func updateUIView(_ uiView: UuVkRuntimeUIView, context: Context) {
        uiView.controller = controller
        uiView.prefs = prefs
        uiView.safeInsets = safeInsets
        uiView.reloadPlan()
        uiView.setNeedsDisplay()
    }
}

final class UuVkRuntimeUIView: UIView {
    weak var controller: UuSessionController?
    weak var prefs: UuPrefsStore?
    var safeInsets: EdgeInsets = .init()

    private struct ActiveTouchBinding {
        var widgetId: Int
        var lastPt: CGPoint
        var wheelCenter: CGPoint
        var wheelRadius: CGFloat
        var dynamicProxy: Bool
        var collapseFolderOnUp: Bool
    }

    private var topLevelWidgets: [[String: Any]] = []
    private var folderChildren: [Int: [[String: Any]]] = [:]
    private var bindings: [ObjectIdentifier: ActiveTouchBinding] = [:]
    private var lastPlanJson: String = ""
    private var lastLayoutSize: CGSize = .zero
    private var macroRefreshTimer: Timer?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        backgroundColor = .clear
        isOpaque = false
        // Redraw on bounds/orientation changes instead of stretching the cached layer bitmap into ovals.
        contentMode = .redraw
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        if bounds.size != lastLayoutSize {
            lastLayoutSize = bounds.size
            if !bindings.isEmpty {
                if let controller {
                    for (_, b) in bindings {
                        controller.onVkTouch(action: 3, widgetId: b.widgetId, xPt: b.lastPt.x, yPt: b.lastPt.y, dxPt: 0, dyPt: 0, wheelRadiusPt: b.wheelRadius)
                    }
                }
                bindings.removeAll()
            }
            setNeedsDisplay()
        }
    }

    func reloadPlan() {
        guard let controller else { return }
        let raw = controller.bridge.activeVkPlanJSON()
        guard raw != lastPlanJson else { return }
        lastPlanJson = raw
        topLevelWidgets.removeAll()
        folderChildren.removeAll()
        guard let data = raw.data(using: .utf8),
              let doc = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let arr = doc["virtual_keys"] as? [[String: Any]] else { return }
        for w in arr {
            if let ci = w["collection_info"] as? [String: Any], let owner = ci["owner_id"] as? Int {
                folderChildren[owner, default: []].append(w)
            } else {
                topLevelWidgets.append(w)
            }
        }
        setNeedsDisplay()
    }

    private func parseRuntimeStatus() -> (allVisible: Bool, map: [Int: [String: Any]], anyExpanded: Bool, anyMacroRunning: Bool) {
        guard let controller,
              let data = controller.bridge.vkRuntimeStatusJSON(UuSessionController.nowMs()).data(using: .utf8),
              let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            return (true, [:], false, false)
        }
        let allVis = obj["allVisible"] as? Bool ?? true
        var map: [Int: [String: Any]] = [:]
        var anyExp = false
        var anyMacro = false
        if let arr = obj["widgets"] as? [[String: Any]] {
            for ws in arr {
                if let id = ws["id"] as? Int {
                    map[id] = ws
                    if ws["expanded"] as? Bool == true { anyExp = true }
                    if ws["macroRunning"] as? Bool == true { anyMacro = true }
                }
            }
        }
        return (allVis, map, anyExp, anyMacro)
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        let st = parseRuntimeStatus()
        if st.anyExpanded { return true }
        return hitTestWidget(at: point, status: st) != nil
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let controller else { return }
        let st = parseRuntimeStatus()
        for t in touches {
            let pt = t.location(in: self)
            if let hit = hitTestWidget(at: pt, status: st) {
                bindings[ObjectIdentifier(t)] = hit
                controller.onVkTouch(action: 0, widgetId: hit.widgetId, xPt: pt.x, yPt: pt.y, dxPt: 0, dyPt: 0, wheelRadiusPt: hit.wheelRadius)
                if hit.dynamicProxy {
                    controller.onVkTouch(action: 1, widgetId: hit.widgetId, xPt: pt.x, yPt: pt.y, dxPt: 0, dyPt: 0, wheelRadiusPt: hit.wheelRadius)
                }
            } else if st.anyExpanded {
                controller.bridge.collapseAllVkFolders()
            }
        }
        setNeedsDisplay()
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let controller else { return }
        var changed = false
        for t in touches {
            let key = ObjectIdentifier(t)
            guard var b = bindings[key] else { continue }
            let pt = t.location(in: self)
            let dx = pt.x - b.lastPt.x
            let dy = pt.y - b.lastPt.y
            b.lastPt = pt
            bindings[key] = b
            controller.onVkTouch(action: 1, widgetId: b.widgetId, xPt: pt.x, yPt: pt.y, dxPt: dx, dyPt: dy, wheelRadiusPt: b.wheelRadius)
            changed = true
        }
        if changed { setNeedsDisplay() }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let controller else { return }
        for t in touches {
            let key = ObjectIdentifier(t)
            if let b = bindings.removeValue(forKey: key) {
                let pt = t.location(in: self)
                controller.onVkTouch(action: 2, widgetId: b.widgetId, xPt: pt.x, yPt: pt.y, dxPt: 0, dyPt: 0, wheelRadiusPt: b.wheelRadius)
                if b.collapseFolderOnUp {
                    controller.bridge.collapseAllVkFolders()
                }
            }
        }
        setNeedsDisplay()
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let controller else { return }
        for t in touches {
            let key = ObjectIdentifier(t)
            if let b = bindings.removeValue(forKey: key) {
                controller.onVkTouch(action: 3, widgetId: b.widgetId, xPt: b.lastPt.x, yPt: b.lastPt.y, dxPt: 0, dyPt: 0, wheelRadiusPt: b.wheelRadius)
            }
        }
        setNeedsDisplay()
    }

    private func mapChildrenBySlot(_ folderId: Int) -> [Int: [String: Any]] {
        var out: [Int: [String: Any]] = [:]
        for c in folderChildren[folderId] ?? [] {
            if let ci = c["collection_info"] as? [String: Any], let idx = ci["index"] as? Int {
                out[idx] = c
            }
        }
        return out
    }

    private func computeTableLayout(folder: [String: Any], globalScale: CGFloat) -> (panel: CGRect, cells: [CGRect], slotMap: [Int: [String: Any]]) {
        let fid = folder["id"] as? Int ?? 0
        let slotMap = mapChildrenBySlot(fid)
        let icon = folder["icon"] as? [String: Any]
        let rate = icon?["rate"] as? Int ?? 5
        let slotsN = min(10, max(2, (folder["extra"] as? [String: Any])?["round_part"] as? Int ?? max(2, slotMap.count)))
        let screenScale = Float(UIScreen.main.scale)
        let raw = UuSessionBridge.computeTableGeometryJSON(withRate: rate, scale: Float(globalScale), density: screenScale, slotCountN: slotsN, nonEmptyK: max(1, slotMap.count))
        var cellRects: [CGRect] = []
        var totalW: CGFloat = 140
        var totalH: CGFloat = 90
        let pad: CGFloat = 6

        if let data = raw.data(using: .utf8),
           let geom = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
            let s = CGFloat(screenScale)
            let cellW = CGFloat(geom["cellWidthPx"] as? Int ?? 120) / s
            let cellH = CGFloat(geom["cellHeightPx"] as? Int ?? 72) / s
            let rows = CGFloat(max(1, geom["rowCount"] as? Int ?? ((slotsN + 1) / 2)))
            let div = CGFloat(geom["dividerPx"] as? Int ?? 4) / s
            totalW = cellW * 2 + div + pad * 2
            totalH = rows * cellH + max(0, rows - 1) * div + pad * 2

            let pos = icon?["position"] as? [String: Any]
            let ax = CGFloat(pos?["rel_x"] as? Double ?? 50.0) / 100.0 * bounds.width
            let ay = CGFloat(pos?["rel_y"] as? Double ?? 50.0) / 100.0 * bounds.height
            let anchorR = uuWidgetRadiusPt(folder, globalScale: globalScale)

            let minL = max(6, safeInsets.leading + 6)
            let maxR = max(minL + totalW, bounds.width - max(6, safeInsets.trailing + 6))
            let minT = max(6, safeInsets.top + 6)
            let maxB = max(minT + totalH, bounds.height - max(6, safeInsets.bottom + 6))

            let rawLeft = (ax + anchorR + 8 + totalW <= maxR)
                ? (ax + anchorR + 8)
                : (ax - anchorR - 8 - totalW)
            let left = max(minL, min(maxR - totalW, rawLeft))
            let top = max(minT, min(maxB - totalH, ay - totalH / 2))
            let panel = CGRect(x: left, y: top, width: totalW, height: totalH)

            if let cells = geom["cells"] as? [[String: Any]] {
                for c in cells {
                    let l = CGFloat(c["left"] as? Int ?? 0) / s
                    let t = CGFloat(c["top"] as? Int ?? 0) / s
                    let r = CGFloat(c["right"] as? Int ?? 0) / s
                    let b = CGFloat(c["bottom"] as? Int ?? 0) / s
                    cellRects.append(CGRect(x: left + pad + l, y: top + pad + t, width: max(1, r - l), height: max(1, b - t)))
                }
            }
            return (panel, cellRects, slotMap)
        }
        return (CGRect(x: 20, y: 20, width: totalW, height: totalH), cellRects, slotMap)
    }

    private func hitTestWidget(at pt: CGPoint, status: (allVisible: Bool, map: [Int: [String: Any]], anyExpanded: Bool, anyMacroRunning: Bool)) -> ActiveTouchBinding? {
        guard bounds.width > 0, bounds.height > 0 else { return nil }
        let gScale = CGFloat(prefs?.vkDisplayScale ?? 1.0)
        let screenScale = Float(UIScreen.main.scale)

        // 1. Hit-test expanded Wheel / Table folders first
        for folder in topLevelWidgets.reversed() {
            let fid = folder["id"] as? Int ?? 0
            guard status.map[fid]?["expanded"] as? Bool == true else { continue }
            let type = folder["type"] as? String ?? ""
            if type == "collection_round" {
                let icon = folder["icon"] as? [String: Any]
                let rate = icon?["rate"] as? Int ?? 5
                let slotsN = min(6, max(2, (folder["extra"] as? [String: Any])?["round_part"] as? Int ?? 4))
                let raw = UuSessionBridge.computeWheelGeometryJSON(withRate: rate, scale: Float(gScale), density: screenScale, slotCountN: slotsN)
                if let data = raw.data(using: .utf8),
                   let geom = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
                    let s = CGFloat(screenScale)
                    let outerR = CGFloat(geom["outerRadiusPx"] as? Double ?? 180) / s
                    let innerR = CGFloat(geom["innerRadiusPx"] as? Double ?? 60) / s
                    let pos = icon?["position"] as? [String: Any]
                    var cx = CGFloat(pos?["rel_x"] as? Double ?? 50.0) / 100.0 * bounds.width
                    var cy = CGFloat(pos?["rel_y"] as? Double ?? 50.0) / 100.0 * bounds.height
                    let minX = max(outerR + 6, safeInsets.leading + outerR + 6)
                    let maxX = max(minX, bounds.width - max(outerR + 6, safeInsets.trailing + outerR + 6))
                    let minY = max(outerR + 6, safeInsets.top + outerR + 6)
                    let maxY = max(minY, bounds.height - max(outerR + 6, safeInsets.bottom + outerR + 6))
                    cx = max(minX, min(maxX, cx))
                    cy = max(minY, min(maxY, cy))

                    let dist = hypot(pt.x - cx, pt.y - cy)
                    if dist <= innerR {
                        return ActiveTouchBinding(widgetId: fid, lastPt: pt, wheelCenter: CGPoint(x: cx, y: cy), wheelRadius: outerR, dynamicProxy: false, collapseFolderOnUp: false)
                    }
                    if dist <= outerR, let sectors = geom["sectors"] as? [[String: Any]] {
                        var deg = atan2(pt.y - cy, pt.x - cx) * 180.0 / .pi
                        if deg < 0 { deg += 360 }
                        let slotMap = mapChildrenBySlot(fid)
                        for sec in sectors {
                            let st = sec["startDeg"] as? Double ?? 0
                            let sw = sec["sweepDeg"] as? Double ?? 90
                            var rel = deg - st
                            while rel < 0 { rel += 360 }
                            while rel >= 360 { rel -= 360 }
                            if rel <= sw, let sIdx = sec["index"] as? Int, let child = slotMap[sIdx], let cid = child["id"] as? Int {
                                return ActiveTouchBinding(widgetId: cid, lastPt: pt, wheelCenter: pt, wheelRadius: 24, dynamicProxy: false, collapseFolderOnUp: true)
                            }
                        }
                    }
                }
            } else if type == "collection_table" {
                let layout = computeTableLayout(folder: folder, globalScale: gScale)
                if layout.panel.contains(pt) {
                    for (idx, rect) in layout.cells.enumerated() where rect.contains(pt) {
                        if let child = layout.slotMap[idx], let cid = child["id"] as? Int {
                            return ActiveTouchBinding(widgetId: cid, lastPt: pt, wheelCenter: pt, wheelRadius: 24, dynamicProxy: false, collapseFolderOnUp: true)
                        }
                    }
                }
            }
        }

        // 2. Hit-test top-level widgets
        var quad3Wheel: [String: Any]?
        for w in topLevelWidgets.reversed() {
            let icon = w["icon"] as? [String: Any]
            if icon?["visibility"] as? Bool == false { continue }
            let label = w["label"] as? String ?? ""
            if !status.allVisible && label != "visibility_switch" { continue }

            let type = w["type"] as? String ?? "single_key"
            if (type == "direction_swipehold" || type == "letter_wheel"),
               ((w["extra"] as? [String: Any])?["bind_quadrant"] as? Int) == 3 {
                quad3Wheel = w
            }

            let pos = icon?["position"] as? [String: Any]
            let cx = CGFloat(pos?["rel_x"] as? Double ?? 50.0) / 100.0 * bounds.width
            let cy = CGFloat(pos?["rel_y"] as? Double ?? 50.0) / 100.0 * bounds.height
            let r = uuWidgetRadiusPt(w, globalScale: gScale)
            let hitR = (type == "combination_key" || type == "collection_table") ? r * 1.32 : r
            if hypot(pt.x - cx, pt.y - cy) <= hitR, let wid = w["id"] as? Int {
                return ActiveTouchBinding(widgetId: wid, lastPt: pt, wheelCenter: CGPoint(x: cx, y: cy), wheelRadius: r, dynamicProxy: false, collapseFolderOnUp: false)
            }
        }

        // 3. Bottom-left quadrant-3 dynamic joystick proxy
        if status.allVisible, let qw = quad3Wheel, let qid = qw["id"] as? Int,
           pt.x < bounds.width * 0.45, pt.y > bounds.height * 0.50 {
            let r = uuWidgetRadiusPt(qw, globalScale: gScale)
            return ActiveTouchBinding(widgetId: qid, lastPt: pt, wheelCenter: pt, wheelRadius: r, dynamicProxy: true, collapseFolderOnUp: false)
        }
        return nil
    }

    override func draw(_ rect: CGRect) {
        guard let ctx = UIGraphicsGetCurrentContext(), bounds.width > 0, bounds.height > 0 else { return }
        let gScale = CGFloat(prefs?.vkDisplayScale ?? 1.0)
        let gAlpha = CGFloat(prefs?.vkOpacityPct ?? 85) / 100.0
        let st = parseRuntimeStatus()
        var expandedFolders: [[String: Any]] = []

        for w in topLevelWidgets {
            let icon = w["icon"] as? [String: Any]
            if icon?["visibility"] as? Bool == false { continue }
            let type = w["type"] as? String ?? "single_key"
            let label = w["label"] as? String ?? ""
            if !st.allVisible && label != "visibility_switch" { continue }

            let id = w["id"] as? Int ?? 0
            let ws = st.map[id]
            let locked = ws?["locked"] as? Bool ?? false
            let expanded = ws?["expanded"] as? Bool ?? false
            let macroRun = ws?["macroRunning"] as? Bool ?? false
            let macroProg = CGFloat(ws?["macroProgress"] as? Double ?? 0.0)

            if expanded && (type == "collection_round" || type == "collection_table") {
                expandedFolders.append(w)
                if type == "collection_round" { continue }
            }

            let pos = icon?["position"] as? [String: Any]
            var cx = CGFloat(pos?["rel_x"] as? Double ?? 50.0) / 100.0 * bounds.width
            var cy = CGFloat(pos?["rel_y"] as? Double ?? 50.0) / 100.0 * bounds.height
            let r = uuWidgetRadiusPt(w, globalScale: gScale)
            let wAlpha = CGFloat(icon?["alpha"] as? Int ?? 100) / 100.0
            let alpha = max(0.15, min(1.0, gAlpha * wAlpha))

            let activeBind = bindings.values.first(where: { $0.widgetId == id })
            let pressed = (activeBind != nil)
            if let ab = activeBind, ab.dynamicProxy {
                cx = ab.wheelCenter.x
                cy = ab.wheelCenter.y
            }

            if type == "direction_swipehold" || type == "letter_wheel" {
                draw8WayWheel(ctx: ctx, w: w, cx: cx, cy: cy, r: r, alpha: alpha, bind: activeBind)
            } else {
                drawStandardKey(ctx: ctx, w: w, type: type, cx: cx, cy: cy, r: r, alpha: alpha, pressed: pressed, locked: locked, macroRun: macroRun, macroProg: macroProg)
            }
        }

        for folder in expandedFolders {
            let type = folder["type"] as? String ?? ""
            if type == "collection_round" {
                drawExpandedWheel(ctx: ctx, folder: folder, gScale: gScale)
            } else if type == "collection_table" {
                drawExpandedTable(ctx: ctx, folder: folder, gScale: gScale)
            }
        }

        if st.anyMacroRunning && macroRefreshTimer == nil {
            macroRefreshTimer = Timer.scheduledTimer(withTimeInterval: 0.033, repeats: true) { [weak self] t in
                guard let self else { t.invalidate(); return }
                let cur = self.parseRuntimeStatus()
                self.setNeedsDisplay()
                if !cur.anyMacroRunning {
                    t.invalidate()
                    self.macroRefreshTimer = nil
                }
            }
        }
    }

    private func drawStandardKey(ctx: CGContext, w: [String: Any], type: String, cx: CGFloat, cy: CGFloat, r: CGFloat,
                                 alpha: CGFloat, pressed: Bool, locked: Bool, macroRun: Bool, macroProg: CGFloat) {
        let fill = (pressed || locked)
            ? UIColor(red: 0x3A/255, green: 0x7B/255, blue: 0xFC/255, alpha: max(0.55, alpha))
            : UIColor(red: 0x14/255, green: 0x16/255, blue: 0x1C/255, alpha: 0.38 * alpha)
        let stroke = (pressed || locked)
            ? UIColor(red: 0x63/255, green: 0x9C/255, blue: 1, alpha: alpha)
            : UIColor(white: 1.0, alpha: 0.72 * alpha)

        let isPill = (type == "combination_key" || type == "collection_table" || type == "directional_mouse_scroll")
        let path: UIBezierPath
        if isPill {
            let rect = CGRect(x: cx - r * 1.32, y: cy - r * 0.88, width: r * 2.64, height: r * 1.76)
            path = UIBezierPath(roundedRect: rect, cornerRadius: r * 0.88)
        } else {
            let rect = CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2)
            path = UIBezierPath(ovalIn: rect)
        }
        fill.setFill()
        path.fill()
        stroke.setStroke()
        path.lineWidth = locked ? 2.4 : 1.4
        path.stroke()

        if macroRun {
            let arc = UIBezierPath(arcCenter: CGPoint(x: cx, y: cy), radius: r - 2,
                                   startAngle: -.pi / 2, endAngle: -.pi / 2 + 2 * .pi * max(0.03, macroProg), clockwise: true)
            UIColor(red: 0x3A/255, green: 0x7B/255, blue: 0xFC/255, alpha: 1).setStroke()
            arc.lineWidth = 3.0
            arc.stroke()
        }

        let badge = uuWidgetBadgeInfo(w)
        let textAlpha = min(1.0, alpha + 0.15)
        if badge.glyph != .none {
            uuDrawSymbolGlyph(in: ctx, glyph: badge.glyph, cx: cx, cy: cy, r: r,
                              label: badge.primary, alpha: alpha)
        } else if let sub = badge.secondary, !sub.isEmpty {
            let maxW = isPill ? (r * 2.35) : (r * 1.75)
            let topFont = max(8.5, min(12.5, r * 0.44))
            let subFont = max(7.0, min(10.0, r * 0.34))
            drawFittedText(badge.primary, at: CGPoint(x: cx, y: cy - r * 0.24),
                           maxWidth: maxW, fontSize: topFont, weight: .bold, alpha: textAlpha)
            drawFittedText(sub, at: CGPoint(x: cx, y: cy + r * 0.30),
                           maxWidth: maxW, fontSize: subFont, weight: .medium, alpha: textAlpha * 0.78)
        } else {
            let maxW = isPill ? (r * 2.35) : (r * 1.75)
            drawFittedText(badge.primary, at: CGPoint(x: cx, y: cy),
                           maxWidth: maxW, fontSize: max(9.5, min(14, r * 0.50)), weight: .bold, alpha: textAlpha)
        }
    }

    private func draw8WayWheel(ctx: CGContext, w: [String: Any], cx: CGFloat, cy: CGFloat, r: CGFloat,
                               alpha: CGFloat, bind: ActiveTouchBinding?) {
        let oval = UIBezierPath(ovalIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2))
        UIColor(red: 0x14/255, green: 0x16/255, blue: 0x1C/255, alpha: 0.28 * alpha).setFill()
        oval.fill()
        UIColor(white: 1.0, alpha: 0.65 * alpha).setStroke()
        oval.lineWidth = 1.4
        oval.stroke()

        var kx = cx, ky = cy
        if let bind {
            let dx = bind.lastPt.x - cx
            let dy = bind.lastPt.y - cy
            let dist = hypot(dx, dy)
            let maxK = r * 0.65
            if dist > maxK && dist > 0.001 {
                kx = cx + dx / dist * maxK
                ky = cy + dy / dist * maxK
            } else {
                kx = cx + dx
                ky = cy + dy
            }
            let dz = Float((w["extra"] as? [String: Any])?["deadzone_percent"] as? Double ?? 0.1)
            let mask = UuSessionBridge.compute8WayDirectionMask(withDx: Float(dx), dy: Float(dy), outerRadiusPx: Float(r), deadzoneRatio: dz)
            if mask != 0 {
                let ang = atan2(dy, dx)
                let hi = UIBezierPath(arcCenter: CGPoint(x: cx, y: cy), radius: r, startAngle: ang - 0.48, endAngle: ang + 0.48, clockwise: true)
                UIColor(red: 0x3A/255, green: 0x7B/255, blue: 0xFC/255, alpha: 1).setStroke()
                hi.lineWidth = 4.0
                hi.stroke()
            }
        }

        let dirs = uuWheelDirectionLabels(w["label"] as? String ?? "W+A+S+D")
        let lr = r * 0.68
        drawCenteredText(dirs[0], at: CGPoint(x: cx, y: cy - lr), fontSize: 11.5, alpha: alpha)
        drawCenteredText(dirs[1], at: CGPoint(x: cx - lr, y: cy), fontSize: 11.5, alpha: alpha)
        drawCenteredText(dirs[2], at: CGPoint(x: cx, y: cy + lr), fontSize: 11.5, alpha: alpha)
        drawCenteredText(dirs[3], at: CGPoint(x: cx + lr, y: cy), fontSize: 11.5, alpha: alpha)

        let knobR = r * 0.25
        let knob = UIBezierPath(ovalIn: CGRect(x: kx - knobR, y: ky - knobR, width: knobR * 2, height: knobR * 2))
        (bind != nil ? UIColor(red: 0x3A/255, green: 0x7B/255, blue: 0xFC/255, alpha: 0.95) : UIColor(white: 1, alpha: 0.52 * alpha)).setFill()
        knob.fill()
    }

    private func drawExpandedWheel(ctx: CGContext, folder: [String: Any], gScale: CGFloat) {
        let fid = folder["id"] as? Int ?? 0
        let icon = folder["icon"] as? [String: Any]
        let rate = icon?["rate"] as? Int ?? 5
        let slotsN = min(6, max(2, (folder["extra"] as? [String: Any])?["round_part"] as? Int ?? 4))
        let screenScale = Float(UIScreen.main.scale)
        let raw = UuSessionBridge.computeWheelGeometryJSON(withRate: rate, scale: Float(gScale), density: screenScale, slotCountN: slotsN)
        guard let data = raw.data(using: .utf8),
              let geom = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return }

        let s = CGFloat(screenScale)
        let outerR = CGFloat(geom["outerRadiusPx"] as? Double ?? 180) / s
        let innerR = CGFloat(geom["innerRadiusPx"] as? Double ?? 60) / s
        let pos = icon?["position"] as? [String: Any]
        var cx = CGFloat(pos?["rel_x"] as? Double ?? 50.0) / 100.0 * bounds.width
        var cy = CGFloat(pos?["rel_y"] as? Double ?? 50.0) / 100.0 * bounds.height
        let minX = max(outerR + 6, safeInsets.leading + outerR + 6)
        let maxX = max(minX, bounds.width - max(outerR + 6, safeInsets.trailing + outerR + 6))
        let minY = max(outerR + 6, safeInsets.top + outerR + 6)
        let maxY = max(minY, bounds.height - max(outerR + 6, safeInsets.bottom + outerR + 6))
        cx = max(minX, min(maxX, cx))
        cy = max(minY, min(maxY, cy))

        let outerPath = UIBezierPath(ovalIn: CGRect(x: cx - outerR, y: cy - outerR, width: outerR * 2, height: outerR * 2))
        UIColor(red: 0x1F/255, green: 0x21/255, blue: 0x2A/255, alpha: 0.88).setFill()
        outerPath.fill()
        UIColor(white: 1, alpha: 0.35).setStroke()
        outerPath.lineWidth = 1.2
        outerPath.stroke()

        let slotMap = mapChildrenBySlot(fid)
        if let sectors = geom["sectors"] as? [[String: Any]] {
            for sec in sectors {
                let startRad = CGFloat((sec["startDeg"] as? Double ?? 0) * .pi / 180.0)
                ctx.setStrokeColor(UIColor(white: 1, alpha: 0.28).cgColor)
                ctx.setLineWidth(1.0)
                ctx.move(to: CGPoint(x: cx + cos(startRad) * innerR, y: cy + sin(startRad) * innerR))
                ctx.addLine(to: CGPoint(x: cx + cos(startRad) * outerR, y: cy + sin(startRad) * outerR))
                ctx.strokePath()

                if let sIdx = sec["index"] as? Int, let child = slotMap[sIdx] {
                    let lx = cx + CGFloat(sec["labelX"] as? Double ?? 0) / s
                    let ly = cy + CGFloat(sec["labelY"] as? Double ?? 0) / s
                    drawCenteredText(uuShortWidgetTitle(child), at: CGPoint(x: lx, y: ly), fontSize: 12, alpha: 1.0)
                }
            }
        }

        let innerPath = UIBezierPath(ovalIn: CGRect(x: cx - innerR, y: cy - innerR, width: innerR * 2, height: innerR * 2))
        UIColor(red: 0x2F/255, green: 0x31/255, blue: 0x3B/255, alpha: 0.96).setFill()
        innerPath.fill()
        drawCenteredText("×", at: CGPoint(x: cx, y: cy), fontSize: 14, alpha: 1.0)
    }

    private func drawExpandedTable(ctx: CGContext, folder: [String: Any], gScale: CGFloat) {
        let layout = computeTableLayout(folder: folder, globalScale: gScale)
        let bg = UIBezierPath(roundedRect: layout.panel, cornerRadius: 10)
        UIColor(red: 0x1F/255, green: 0x21/255, blue: 0x2A/255, alpha: 0.92).setFill()
        bg.fill()
        UIColor(red: 0x63/255, green: 0x9C/255, blue: 1, alpha: 0.85).setStroke()
        bg.lineWidth = 1.3
        bg.stroke()

        for (idx, cellRect) in layout.cells.enumerated() {
            if let child = layout.slotMap[idx] {
                let cp = UIBezierPath(roundedRect: cellRect, cornerRadius: 6)
                UIColor(red: 0x32/255, green: 0x34/255, blue: 0x3F/255, alpha: 0.95).setFill()
                cp.fill()
                drawCenteredText(uuShortWidgetTitle(child), at: CGPoint(x: cellRect.midX, y: cellRect.midY), fontSize: 12, alpha: 1.0)
            }
        }
    }

    private func drawCenteredText(_ text: String, at center: CGPoint, fontSize: CGFloat, alpha: CGFloat) {
        drawFittedText(text, at: center, maxWidth: 200, fontSize: fontSize, weight: .bold, alpha: alpha)
    }

    private func drawFittedText(_ text: String, at center: CGPoint, maxWidth: CGFloat,
                                fontSize: CGFloat, weight: UIFont.Weight, alpha: CGFloat) {
        guard !text.isEmpty else { return }
        let ns = text as NSString
        var fSize = fontSize
        var attrs: [NSAttributedString.Key: Any] = [
            .font: UIFont.systemFont(ofSize: fSize, weight: weight),
            .foregroundColor: UIColor(white: 1.0, alpha: alpha)
        ]
        var size = ns.size(withAttributes: attrs)
        while size.width > maxWidth && fSize > 6.5 {
            fSize -= 0.8
            attrs[.font] = UIFont.systemFont(ofSize: fSize, weight: weight)
            size = ns.size(withAttributes: attrs)
        }
        ns.draw(at: CGPoint(x: center.x - size.width / 2, y: center.y - size.height / 2), withAttributes: attrs)
    }
}

// MARK: - Layer 7A: Plan Library Modal, Live Preview & Global VK Settings

private struct UuVkPlanLibraryModalView: View {
    @ObservedObject var controller: UuSessionController
    @ObservedObject var prefs: UuPrefsStore

    let containerSize: CGSize
    let safeInsets: EdgeInsets
    let onClose: () -> Void
    let onEditPlan: ([String: Any]) -> Void

    private static let categories = [
        "全部", "通用", "办公效率", "动作魂系", "开放二次元",
        "射击战术", "MMO网游", "MOBA策略", "生存沙盒", "竞速模拟", "联机休闲"
    ]

    @State private var activeTab = 0 // 0 = 内置方案, 1 = 我的方案
    @State private var selectedCategory = "全部"
    @State private var searchQuery = ""
    @State private var previewPlan: [String: Any]?
    @State private var previewIsBuiltin = true
    @State private var showGlobalSettings = false
    @State private var showImportAlert = false
    @State private var importJsonText = ""
    @State private var pendingDeletePlanId = ""
    @State private var pendingDeletePlanName = ""

    private var isCompactWidth: Bool { containerSize.width < 560 }

    private func createBlankPlan() {
        let blank: [String: Any] = [
            "plan_id": "",
            "config_info": ["name": L10n.tr("自定义方案"), "source": "custom", "category": "自定义"],
            "virtual_keys": [[String: Any]]()
        ]
        let saved = prefs.upsertUserVkPlan(blank)
        prefs.activeVkPlanId = saved["plan_id"] as? String ?? "default_pc"
        prefs.keymappingEnabled = true
        controller.loadActivePlanFromPrefs()
        controller.syncSettingsFromPrefs()
        onEditPlan(saved)
    }

    private func applyPlan(id pid: String, name: String) {
        prefs.activeVkPlanId = pid
        prefs.keymappingEnabled = true
        controller.loadActivePlanFromPrefs()
        controller.syncSettingsFromPrefs()
        controller.showToast(L10n.format("已应用方案：{0}", name))
    }

    private func duplicatePlan(_ plan: [String: Any]) {
        var dup = plan
        let oldName = L10n.tr(((plan["config_info"] as? [String: Any])?["name"] as? String) ?? L10n.tr("自定义方案"))
        dup["plan_id"] = ""
        var ci = (dup["config_info"] as? [String: Any]) ?? [:]
        ci["name"] = L10n.format("{0} 副本", oldName)
        ci["source"] = "custom"
        dup["config_info"] = ci
        prefs.upsertUserVkPlan(dup)
        controller.showToast(L10n.tr("已复制到「我的方案」"))
    }

    private func exportPlanToClipboard(_ plan: [String: Any]) {
        if let data = try? JSONSerialization.data(withJSONObject: plan),
           let raw = String(data: data, encoding: .utf8) {
            UIPasteboard.general.string = raw
            controller.showToast(L10n.tr("方案 JSON 已复制到剪贴板"))
        }
    }

    private func openPreviewForBuiltin(_ meta: UuPrefsStore.BuiltinPlanMeta) {
        if let plan = UuPrefsStore.loadBuiltinVkPlan(id: meta.planId) {
            previewIsBuiltin = true
            previewPlan = plan
        }
    }

    private func filteredBuiltins(_ catalog: [UuPrefsStore.BuiltinPlanMeta]) -> [UuPrefsStore.BuiltinPlanMeta] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return catalog.filter { m in
            if selectedCategory != "全部" && m.category != selectedCategory {
                return false
            }
            if q.isEmpty { return true }
            return m.name.lowercased().contains(q)
                || L10n.tr(m.name).lowercased().contains(q)
                || m.category.lowercased().contains(q)
                || L10n.tr(m.category).lowercased().contains(q)
                || m.tags.lowercased().contains(q)
        }
    }

    private func filteredUserPlans(_ userPlans: [[String: Any]]) -> [[String: Any]] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return userPlans }
        return userPlans.filter { p in
            let name = ((p["config_info"] as? [String: Any])?["name"] as? String ?? "").lowercased()
            return name.contains(q)
        }
    }

    var body: some View {
        let _ = prefs.vkPlansRevision
        let catalog = UuPrefsStore.loadBuiltinVkCatalog()
        let userPlans = prefs.loadUserVkPlans()
        let shownBuiltins = filteredBuiltins(catalog)
        let shownCustom = filteredUserPlans(userPlans)
        let gridCols: [GridItem] = {
            if containerSize.width >= 760 {
                return Array(repeating: GridItem(.flexible(), spacing: 10), count: 3)
            } else if containerSize.width >= 520 {
                return Array(repeating: GridItem(.flexible(), spacing: 10), count: 2)
            }
            return [GridItem(.flexible(), spacing: 10)]
        }()

        let cutout = LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 14)

        return ZStack {
            LGAuroraBackground(preset: .brandBlue)

            VStack(spacing: 0) {
                // Floating Glass Header + Tab/Search + Category Filter Chrome
                VStack(spacing: 0) {
                    headerBar
                    tabAndSearchBar(builtinCount: catalog.count, customCount: userPlans.count)
                    if activeTab == 0 {
                        categoryFilterBar
                    }
                }
                .padding(.top, cutout.top + 4)
                .padding(.leading, cutout.leading)
                .padding(.trailing, cutout.trailing)
                .padding(.bottom, 6)
                .background(LGFloatingHeaderBackdrop())

                // 120fps Lazy Multi-Column Grid (full-bleed bottom scrolling behind home indicator)
                ScrollView(.vertical) {
                    if activeTab == 0 {
                        if shownBuiltins.isEmpty {
                            emptyStateView(text: L10n.tr("未找到匹配的内置方案，可尝试英文简称（如 wow / lol / cs2 / cad）"))
                        } else {
                            LazyVGrid(columns: gridCols, spacing: 10) {
                                ForEach(shownBuiltins) { meta in
                                    builtinPlanCard(meta)
                                }
                            }
                            .padding(.top, 10)
                            .padding(.bottom, cutout.bottom + 18)
                            .padding(.leading, cutout.leading)
                            .padding(.trailing, cutout.trailing)
                        }
                    } else {
                        if shownCustom.isEmpty {
                            emptyStateView(text: L10n.tr(userPlans.isEmpty
                                ? "暂无自定义方案，点击右上角「新建」或从内置方案「复制」开始"
                                : "未找到匹配的自定义方案"))
                        } else {
                            LazyVGrid(columns: gridCols, spacing: 10) {
                                ForEach(Array(shownCustom.enumerated()), id: \.offset) { _, plan in
                                    customPlanCard(plan)
                                }
                            }
                            .padding(.top, 10)
                            .padding(.bottom, cutout.bottom + 18)
                            .padding(.leading, cutout.leading)
                            .padding(.trailing, cutout.trailing)
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            // Visual Keymap Preview Modal Overlay
            if let pPlan = previewPlan {
                UuVkPlanPreviewModal(
                    plan: pPlan,
                    isBuiltin: previewIsBuiltin,
                    isActive: (pPlan["plan_id"] as? String ?? "") == prefs.activeVkPlanId,
                    containerSize: containerSize,
                    safeInsets: safeInsets,
                    onClose: { previewPlan = nil },
                    onCopy: {
                        duplicatePlan(pPlan)
                    },
                    onExport: {
                        exportPlanToClipboard(pPlan)
                    },
                    onApply: {
                        let pid = pPlan["plan_id"] as? String ?? "default_pc"
                        let name = L10n.tr(((pPlan["config_info"] as? [String: Any])?["name"] as? String) ?? L10n.tr("未命名方案"))
                        applyPlan(id: pid, name: name)
                        previewPlan = nil
                    },
                    onEdit: {
                        previewPlan = nil
                        onEditPlan(pPlan)
                    },
                    onDelete: previewIsBuiltin ? nil : {
                        pendingDeletePlanId = pPlan["plan_id"] as? String ?? ""
                        pendingDeletePlanName = L10n.tr(((pPlan["config_info"] as? [String: Any])?["name"] as? String) ?? L10n.tr("未命名方案"))
                    }
                )
                .zIndex(90)
            }
        }
        .alert("确认删除自定义方案？", isPresented: Binding(
            get: { !pendingDeletePlanId.isEmpty },
            set: { if !$0 { pendingDeletePlanId = ""; pendingDeletePlanName = "" } }
        )) {
            Button("取消", role: .cancel) {
                pendingDeletePlanId = ""
                pendingDeletePlanName = ""
            }
            Button("删除", role: .destructive) {
                let pid = pendingDeletePlanId
                pendingDeletePlanId = ""
                pendingDeletePlanName = ""
                prefs.deleteUserVkPlan(id: pid)
                controller.loadActivePlanFromPrefs()
                controller.showToast(L10n.tr("方案已删除"))
                previewPlan = nil
            }
        } message: {
            Text(L10n.format("将永久删除「{0}」，此操作不可撤销。", pendingDeletePlanName))
        }
        .sheet(isPresented: $showGlobalSettings) {
            globalSettingsSheet
        }
        .alert("导入虚拟按键方案 JSON", isPresented: $showImportAlert) {
            TextField("粘贴方案 JSON", text: $importJsonText)
            Button("取消", role: .cancel) {}
            Button("导入") {
                let cleaned = importJsonText.trimmingCharacters(in: .whitespacesAndNewlines)
                    .replacingOccurrences(of: "\u{FEFF}", with: "")
                if let data = cleaned.data(using: .utf8),
                   var parsed = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
                   parsed["virtual_keys"] != nil {
                    parsed["plan_id"] = ""
                    let saved = prefs.upsertUserVkPlan(parsed)
                    prefs.activeVkPlanId = saved["plan_id"] as? String ?? "default_pc"
                    prefs.keymappingEnabled = true
                    controller.loadActivePlanFromPrefs()
                    controller.syncSettingsFromPrefs()
                    activeTab = 1
                    controller.showToast(L10n.tr("方案导入成功"))
                } else {
                    controller.showToast(L10n.tr("无效的方案 JSON"))
                }
            }
        }
    }

    private var headerBar: some View {
        Group {
            if isCompactWidth {
                VStack(spacing: 8) {
                    HStack(spacing: 8) {
                        LGGlassGroup(spacing: 8) {
                            LGHeaderBackButton(title: L10n.tr("返回"), compact: true) { onClose() }
                        }

                        Text("操控方案")
                            .font(.system(size: 16.5, weight: .bold))
                            .foregroundStyle(LGColors.inkPrimary)
                            .lineLimit(1)

                        Spacer(minLength: 4)

                        Button { createBlankPlan() } label: {
                            pill(L10n.tr("＋ 新建"), primary: true)
                        }
                        .fixedSize(horizontal: true, vertical: false)
                    }

                    HStack(spacing: 8) {
                        Button { showGlobalSettings = true } label: {
                            pill(L10n.tr("全局设置"), primary: false)
                        }
                        .fixedSize(horizontal: true, vertical: false)

                        Button {
                            importJsonText = UIPasteboard.general.string ?? ""
                            showImportAlert = true
                        } label: {
                            pill(L10n.tr("导入JSON"), primary: false)
                        }
                        .fixedSize(horizontal: true, vertical: false)

                        Spacer()
                    }
                }
            } else {
                HStack(spacing: 10) {
                    LGGlassGroup(spacing: 8) {
                        LGHeaderBackButton(title: L10n.tr("返回"), compact: true) { onClose() }
                    }

                    Text("操控方案")
                        .font(.system(size: 16.5, weight: .bold))
                        .foregroundStyle(LGColors.inkPrimary)
                        .lineLimit(1)

                    Spacer()

                    Button { showGlobalSettings = true } label: {
                        pill(L10n.tr("全局设置"), primary: false)
                    }
                    .fixedSize(horizontal: true, vertical: false)

                    Button {
                        importJsonText = UIPasteboard.general.string ?? ""
                        showImportAlert = true
                    } label: {
                        pill(L10n.tr("导入JSON"), primary: false)
                    }
                    .fixedSize(horizontal: true, vertical: false)

                    Button { createBlankPlan() } label: {
                        pill(L10n.tr("＋ 新建"), primary: true)
                    }
                    .fixedSize(horizontal: true, vertical: false)
                }
            }
        }
        .padding(.bottom, 6)
    }

    private func tabAndSearchBar(builtinCount: Int, customCount: Int) -> some View {
        let tabs = HStack(spacing: 6) {
            tabPill(title: L10n.format("内置方案 ({0})", builtinCount), selected: activeTab == 0) {
                activeTab = 0
            }
            tabPill(title: L10n.format("我的方案 ({0})", customCount), selected: activeTab == 1) {
                activeTab = 1
            }
        }

        let searchField = HStack(spacing: 6) {
            Image(systemName: "magnifyingglass")
                .font(.system(size: 12.5, weight: .medium))
                .foregroundStyle(LGColors.inkSecondary)
            TextField("搜索游戏、办公或简称 (如 魔兽/LOL/CAD)…", text: $searchQuery)
                .font(.system(size: 13))
                .foregroundStyle(LGColors.inkPrimary)
                .textInputAutocapitalization(.never)
                .disableAutocorrection(true)
            if !searchQuery.isEmpty {
                Button { searchQuery = "" } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 13))
                        .foregroundStyle(LGColors.inkSecondary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 7)
        .background(LGColors.inputField, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .strokeBorder(LGColors.glassBorder, lineWidth: 0.7)
        )

        return Group {
            if isCompactWidth {
                VStack(alignment: .leading, spacing: 8) {
                    tabs
                    searchField
                }
            } else {
                HStack(spacing: 12) {
                    tabs
                    Spacer(minLength: 8)
                    searchField
                        .frame(maxWidth: 340)
                }
            }
        }
        .padding(.bottom, 8)
    }

    private func tabPill(title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 13, weight: selected ? .bold : .medium))
                .foregroundStyle(selected ? LGColors.onPrimaryGlassButton : LGColors.inkSecondary)
                .padding(.horizontal, 12)
                .frame(minHeight: 34)
                .background(
                    Capsule(style: .continuous)
                        .fill(selected ? LGColors.blue : LGColors.chipSurface)
                )
                .overlay(
                    Capsule(style: .continuous)
                        .strokeBorder(selected ? LGColors.blue.opacity(0.85) : LGColors.glassBorder, lineWidth: 0.7)
                )
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.96))
    }

    private var categoryFilterBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(Self.categories, id: \.self) { cat in
                    let sel = (selectedCategory == cat)
                    Button {
                        selectedCategory = cat
                    } label: {
                        Text(L10n.tr(cat))
                            .font(.system(size: 12, weight: sel ? .bold : .medium))
                            .foregroundStyle(sel ? LGColors.onPrimaryGlassButton : LGColors.inkSecondary)
                            .padding(.horizontal, 11)
                            .frame(minHeight: 30)
                            .background(
                                Capsule(style: .continuous)
                                    .fill(sel ? LGColors.blue : LGColors.chipSurface)
                            )
                            .contentShape(Capsule(style: .continuous))
                    }
                    .buttonStyle(LGTactileScaleButtonStyle(scale: 0.96))
                }
            }
            .padding(.bottom, 4)
        }
    }

    private func builtinPlanCard(_ meta: UuPrefsStore.BuiltinPlanMeta) -> some View {
        let isCur = (meta.planId == prefs.activeVkPlanId)
        let displayName = L10n.tr(meta.name)
        return HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 5) {
                    Text(displayName)
                        .font(.system(size: 13.5, weight: .bold))
                        .foregroundStyle(isCur ? LGColors.blue : LGColors.inkPrimary)
                        .lineLimit(1)
                    if isCur {
                        Text("使用中")
                            .font(.system(size: 9.5, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 2)
                            .background(LGColors.emerald, in: Capsule())
                    }
                }
                HStack(spacing: 5) {
                    Text(L10n.tr(meta.category))
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(LGColors.inkSecondary)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 1.5)
                        .background(LGColors.chipSurface, in: RoundedRectangle(cornerRadius: 4))
                    if meta.has3dView {
                        Text("3D视角")
                            .font(.system(size: 9.5, weight: .semibold))
                            .foregroundStyle(LGColors.blue)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1.5)
                            .background(LGColors.blue.opacity(0.18), in: RoundedRectangle(cornerRadius: 4))
                    }
                    Text(L10n.format("{0} 键", meta.widgetCount))
                        .font(.system(size: 11))
                        .foregroundStyle(LGColors.inkSecondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 4)
            Button {
                applyPlan(id: meta.planId, name: displayName)
            } label: {
                pill(L10n.tr(isCur ? "使用中" : "应用"), primary: !isCur)
            }
            .buttonStyle(.plain)
            .fixedSize(horizontal: true, vertical: false)
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(isCur ? LGColors.blue.opacity(0.14) : LGColors.insetCard)
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(isCur ? LGColors.blue.opacity(0.70) : LGColors.cardSubtleStroke, lineWidth: isCur ? 1.4 : 0.7)
                )
        )
        .contentShape(Rectangle())
        .onTapGesture {
            openPreviewForBuiltin(meta)
        }
    }

    private func customPlanCard(_ plan: [String: Any]) -> some View {
        let pid = plan["plan_id"] as? String ?? ""
        let info = plan["config_info"] as? [String: Any]
        let name = L10n.tr(info?["name"] as? String ?? L10n.tr("未命名方案"))
        let isCur = (pid == prefs.activeVkPlanId)
        let keyCount = (plan["virtual_keys"] as? [[String: Any]])?.count ?? 0

        return HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 5) {
                    Text(name)
                        .font(.system(size: 13.5, weight: .bold))
                        .foregroundStyle(isCur ? LGColors.blue : LGColors.inkPrimary)
                        .lineLimit(1)
                    if isCur {
                        Text("使用中")
                            .font(.system(size: 9.5, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 2)
                            .background(LGColors.emerald, in: Capsule())
                    }
                }
                Text(L10n.format("自定义方案 · 共 {0} 个控件", keyCount))
                    .font(.system(size: 11))
                    .foregroundStyle(LGColors.inkSecondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 4)
            Button {
                applyPlan(id: pid, name: name)
            } label: {
                pill(L10n.tr(isCur ? "使用中" : "应用"), primary: !isCur)
            }
            .buttonStyle(.plain)
            .fixedSize(horizontal: true, vertical: false)
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(isCur ? LGColors.blue.opacity(0.14) : LGColors.insetCard)
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(isCur ? LGColors.blue.opacity(0.70) : LGColors.cardSubtleStroke, lineWidth: isCur ? 1.4 : 0.7)
                )
        )
        .contentShape(Rectangle())
        .onTapGesture {
            previewIsBuiltin = false
            previewPlan = plan
        }
    }

    private func emptyStateView(text: String) -> some View {
        VStack(spacing: 10) {
            Image(systemName: "gamecontroller")
                .font(.system(size: 32, weight: .light))
                .foregroundStyle(LGColors.inkSecondary.opacity(0.7))
            Text(text)
                .font(.system(size: 13))
                .foregroundStyle(LGColors.inkSecondary)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 48)
        .padding(.horizontal, 24)
    }

    private var globalSettingsSheet: some View {
        NavigationStack {
            Form {
                Section("显示与透明度") {
                    VStack(alignment: .leading) {
                        Text(L10n.format("全局按键不透明度：{0}%", prefs.vkOpacityPct))
                        Slider(
                            value: Binding(
                                get: { Double(prefs.vkOpacityPct) },
                                set: { prefs.vkOpacityPct = Int($0.rounded()); controller.syncSettingsFromPrefs() }
                            ),
                            in: 10...100,
                            step: 1
                        )
                    }
                    VStack(alignment: .leading) {
                        Text(L10n.format("全局按键尺寸缩放：{0}x", String(format: "%.2f", prefs.vkDisplayScale)))
                        Slider(
                            value: Binding(
                                get: { prefs.vkDisplayScale },
                                set: { prefs.vkDisplayScale = $0; controller.syncSettingsFromPrefs() }
                            ),
                            in: 0.5...2.5,
                            step: 0.05
                        )
                    }
                }
                Section("视角与交互反馈") {
                    VStack(alignment: .leading) {
                        Text(L10n.format("拖动视角灵敏度：{0}", prefs.vkCameraSensitivity))
                        Slider(
                            value: Binding(
                                get: { Double(prefs.vkCameraSensitivity) },
                                set: { prefs.vkCameraSensitivity = Int($0.rounded()); controller.syncSettingsFromPrefs() }
                            ),
                            in: 0...100,
                            step: 1
                        )
                    }
                    Toggle("按键映射模式下允许双指缩放画面", isOn: Binding(
                        get: { prefs.vkPinchZoomEnabled },
                        set: { prefs.vkPinchZoomEnabled = $0; controller.syncSettingsFromPrefs() }
                    ))
                    Toggle("点击虚拟按键触觉震动反馈", isOn: Binding(
                        get: { prefs.vkClickVibrate },
                        set: { prefs.vkClickVibrate = $0; controller.syncSettingsFromPrefs() }
                    ))
                }
            }
            .navigationTitle("按键映射全局设置")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { showGlobalSettings = false }
                }
            }
        }
    }

    private func pill(_ text: String, primary: Bool) -> some View {
        Text(text)
            .font(.system(size: 12.5, weight: .bold))
            .foregroundStyle(primary ? LGColors.onPrimaryGlassButton : LGColors.inkPrimary)
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(primary ? LGColors.blue : LGColors.chipSurface,
                        in: RoundedRectangle(cornerRadius: 7))
            .overlay(
                RoundedRectangle(cornerRadius: 7)
                    .strokeBorder(primary ? Color.clear : LGColors.glassBorder, lineWidth: 0.6)
            )
    }
}

private struct UuVkPlanPreviewModal: View {
    let plan: [String: Any]
    let isBuiltin: Bool
    let isActive: Bool
    let containerSize: CGSize
    let safeInsets: EdgeInsets
    let onClose: () -> Void
    let onCopy: () -> Void
    let onExport: () -> Void
    let onApply: () -> Void
    let onEdit: () -> Void
    let onDelete: (() -> Void)?

    var body: some View {
        let info = plan["config_info"] as? [String: Any]
        let name = L10n.tr(info?["name"] as? String ?? L10n.tr("未命名方案"))
        let category = L10n.tr(info?["category"] as? String ?? (isBuiltin ? "内置方案" : "自定义"))
        let allWidgets = plan["virtual_keys"] as? [[String: Any]] ?? []
        let topWidgets = allWidgets.filter { $0["collection_info"] == nil }
        let gvcOpen = ((plan["game_view_control"] as? [String: Any])?["is_open"] as? Bool) ?? false

        let cutout = LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 14)
        let availW = max(280, containerSize.width - cutout.leading - cutout.trailing)
        let availH = max(240, containerSize.height - cutout.top - cutout.bottom - 16)
        let modalW = min(availW, 680)
        let canvasH = min(availH - 114, modalW * 9.0 / 16.0)

        ZStack {
            Color.black.opacity(0.62)
                .ignoresSafeArea()
                .onTapGesture { onClose() }

            VStack(spacing: 0) {
                // Top Header
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text(name)
                                .font(.system(size: 15, weight: .bold))
                                .foregroundStyle(LGColors.inkPrimary)
                                .lineLimit(1)
                            Text(category)
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(LGColors.inkSecondary)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(LGColors.chipSurface, in: Capsule())
                            if gvcOpen {
                                Text("3D视角")
                                    .font(.system(size: 10, weight: .bold))
                                    .foregroundStyle(LGColors.blue)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(LGColors.blue.opacity(0.20), in: Capsule())
                            }
                        }
                        Text(L10n.format("共 {0} 个控件（桌面 {1} 个，收纳夹内 {2} 个）", allWidgets.count, topWidgets.count, max(0, allWidgets.count - topWidgets.count)))
                            .font(.system(size: 11))
                            .foregroundStyle(LGColors.inkSecondary)
                            .lineLimit(1)
                    }
                    Spacer()
                    LGHeaderCloseButton(size: 36) { onClose() }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)

                // Live 16:9 Scaled Keymap Layout Preview Canvas
                UuVkPreviewCanvasRepresentable(widgets: topWidgets)
                    .frame(maxWidth: .infinity)
                    .frame(height: max(150, canvasH))
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(Color(red: 0.08, green: 0.11, blue: 0.18))
                            .overlay(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .strokeBorder(Color.white.opacity(0.14), lineWidth: 0.8)
                            )
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .padding(.horizontal, 12)

                // Bottom Action Bar
                HStack(spacing: 8) {
                    if let onDelete {
                        Button(action: onDelete) {
                            Label("删除", systemImage: "trash")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(LGColors.coral)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 7)
                                .background(LGColors.coral.opacity(0.15), in: RoundedRectangle(cornerRadius: 8))
                        }
                        .buttonStyle(.plain)
                    }

                    Spacer()

                    Button(action: onExport) {
                        Label("导出", systemImage: "square.and.arrow.up")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(LGColors.inkPrimary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 7)
                            .background(LGColors.chipSurface, in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)

                    Button(action: onCopy) {
                        Label("复制", systemImage: "doc.on.doc")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(LGColors.inkPrimary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 7)
                            .background(LGColors.chipSurface, in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)

                    Button(action: onEdit) {
                        Label("编辑", systemImage: "pencil")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(LGColors.inkPrimary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 7)
                            .background(LGColors.chipSurface, in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)

                    Button(action: onApply) {
                        Label(L10n.tr(isActive ? "使用中" : "应用"), systemImage: "checkmark")
                            .font(.system(size: 12.5, weight: .bold))
                            .foregroundStyle(isActive ? Color.white : LGColors.onPrimaryGlassButton)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 7)
                            .background(isActive ? LGColors.emerald : LGColors.blue, in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
            }
            .frame(width: modalW)
            .background(
                LGRoundedGlassBackground(cornerRadius: LGRadius.xxl, feather: .heroCard, accentGlow: LGColors.blue)
            )
            .shadow(color: .black.opacity(0.45), radius: 18, y: 6)
        }
    }
}

private struct UuVkPreviewCanvasRepresentable: UIViewRepresentable {
    let widgets: [[String: Any]]

    func makeUIView(context: Context) -> UuVkPreviewCanvasUIView {
        let v = UuVkPreviewCanvasUIView()
        v.widgets = widgets
        return v
    }

    func updateUIView(_ uiView: UuVkPreviewCanvasUIView, context: Context) {
        uiView.widgets = widgets
        uiView.setNeedsDisplay()
    }
}

private final class UuVkPreviewCanvasUIView: UIView {
    var widgets: [[String: Any]] = []

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isOpaque = false
        contentMode = .redraw
    }

    required init?(coder: NSCoder) { fatalError() }

    override func draw(_ rect: CGRect) {
        guard let ctx = UIGraphicsGetCurrentContext(), bounds.width > 10, bounds.height > 10 else { return }
        // Subtle 16:9 desktop grid reference
        let gridColor = UIColor(white: 1.0, alpha: 0.05)
        gridColor.setStroke()
        let grid = UIBezierPath()
        for i in 1..<4 {
            let x = bounds.width * CGFloat(i) / 4.0
            grid.move(to: CGPoint(x: x, y: 0))
            grid.addLine(to: CGPoint(x: x, y: bounds.height))
            let y = bounds.height * CGFloat(i) / 4.0
            grid.move(to: CGPoint(x: 0, y: y))
            grid.addLine(to: CGPoint(x: bounds.width, y: y))
        }
        grid.lineWidth = 0.6
        grid.stroke()

        // Scale widget radii proportionally to preview height (reference phone landscape ~390pt)
        let scale = max(0.42, min(0.82, bounds.height / 390.0))

        for w in widgets {
            let type = w["type"] as? String ?? "single_key"
            let icon = w["icon"] as? [String: Any]
            let pos = icon?["position"] as? [String: Any]
            let cx = CGFloat(pos?["rel_x"] as? Double ?? 50.0) / 100.0 * bounds.width
            let cy = CGFloat(pos?["rel_y"] as? Double ?? 50.0) / 100.0 * bounds.height
            let r = max(9.0, uuWidgetRadiusPt(w, globalScale: scale))

            if type == "direction_swipehold" || type == "letter_wheel" {
                let oval = UIBezierPath(ovalIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2))
                UIColor(white: 1.0, alpha: 0.14).setFill()
                oval.fill()
                UIColor(white: 1.0, alpha: 0.55).setStroke()
                oval.lineWidth = 1.1
                oval.stroke()
                let knobR = r * 0.26
                UIColor(white: 1.0, alpha: 0.45).setFill()
                UIBezierPath(ovalIn: CGRect(x: cx - knobR, y: cy - knobR, width: knobR * 2, height: knobR * 2)).fill()
                let dirs = uuWheelDirectionLabels(w["label"] as? String ?? "W+A+S+D")
                let lr = r * 0.66
                drawPreviewText(dirs[0], at: CGPoint(x: cx, y: cy - lr), maxW: r, size: max(7, r * 0.25), bold: true, alpha: 0.92)
                drawPreviewText(dirs[1], at: CGPoint(x: cx - lr, y: cy), maxW: r, size: max(7, r * 0.25), bold: true, alpha: 0.92)
                drawPreviewText(dirs[2], at: CGPoint(x: cx, y: cy + lr), maxW: r, size: max(7, r * 0.25), bold: true, alpha: 0.92)
                drawPreviewText(dirs[3], at: CGPoint(x: cx + lr, y: cy), maxW: r, size: max(7, r * 0.25), bold: true, alpha: 0.92)
                continue
            }

            let isPill = (type == "combination_key" || type == "collection_table" || type == "directional_mouse_scroll")
            let path: UIBezierPath = isPill
                ? UIBezierPath(roundedRect: CGRect(x: cx - r * 1.28, y: cy - r * 0.88, width: r * 2.56, height: r * 1.76), cornerRadius: r * 0.88)
                : UIBezierPath(ovalIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2))
            UIColor(white: 1.0, alpha: 0.18).setFill()
            path.fill()
            UIColor(white: 1.0, alpha: 0.60).setStroke()
            path.lineWidth = 1.0
            path.stroke()

            let badge = uuWidgetBadgeInfo(w)
            if badge.glyph != .none {
                uuDrawSymbolGlyph(in: ctx, glyph: badge.glyph, cx: cx, cy: cy, r: r, label: badge.primary, alpha: 0.92)
            } else if let sub = badge.secondary, !sub.isEmpty {
                let maxW = isPill ? r * 2.25 : r * 1.75
                drawPreviewText(badge.primary, at: CGPoint(x: cx, y: cy - r * 0.24), maxW: maxW, size: max(6.5, r * 0.44), bold: true, alpha: 0.95)
                drawPreviewText(sub, at: CGPoint(x: cx, y: cy + r * 0.30), maxW: maxW, size: max(5.5, r * 0.34), bold: false, alpha: 0.78)
            } else {
                let maxW = isPill ? r * 2.25 : r * 1.75
                drawPreviewText(badge.primary, at: CGPoint(x: cx, y: cy), maxW: maxW, size: max(7.0, r * 0.50), bold: true, alpha: 0.95)
            }
        }
    }

    private func drawPreviewText(_ text: String, at center: CGPoint, maxW: CGFloat, size: CGFloat, bold: Bool, alpha: CGFloat) {
        guard !text.isEmpty else { return }
        let ns = text as NSString
        var f = size
        var attrs: [NSAttributedString.Key: Any] = [
            .font: UIFont.systemFont(ofSize: f, weight: bold ? .bold : .medium),
            .foregroundColor: UIColor(white: 1.0, alpha: alpha)
        ]
        var sz = ns.size(withAttributes: attrs)
        while sz.width > maxW && f > 5.0 {
            f -= 0.6
            attrs[.font] = UIFont.systemFont(ofSize: f, weight: bold ? .bold : .medium)
            sz = ns.size(withAttributes: attrs)
        }
        ns.draw(at: CGPoint(x: center.x - sz.width / 2, y: center.y - sz.height / 2), withAttributes: attrs)
    }
}

// MARK: - Layer 7B..7F: Canvas Editor + Single/Combo/Macro/Folder Sub-Editors

private struct UuVkCanvasEditorModalView: View {
    @ObservedObject var controller: UuSessionController
    @ObservedObject var prefs: UuPrefsStore
    let containerSize: CGSize
    let safeInsets: EdgeInsets
    let onClose: () -> Void

    private var isLandscape: Bool { containerSize.width >= containerSize.height }
    private var isCompactWidth: Bool { containerSize.width < 560 }
    private var cutout: LGCutoutInsets {
        LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 14)
    }
    private var safeTopPad: CGFloat { cutout.top + 4 }
    private var safeBottomPad: CGFloat { cutout.bottom + 4 }
    private var safeLeadPad: CGFloat { cutout.leading }
    private var safeTrailPad: CGFloat { cutout.trailing }

    private enum SubEditor {
        case none
        case singlePicker(editingId: Int?)
        case comboEditor(editingId: Int?)
        case macroEditor(editingId: Int?)
        case folderEditor(isWheel: Bool, editingId: Int?)
    }

    @State private var draftPlan: [String: Any] = [:]
    @State private var selectedWidgetId: Int = -1
    @State private var isDirty = false
    @State private var showExitConfirm = false
    @State private var showClearConfirm = false
    @State private var showRenameAlert = false
    @State private var renameText = ""
    @State private var showFolderKindMenu = false
    @State private var subEditor: SubEditor = .none
    @State private var dragStartPct: [Int: CGPoint] = [:]

    // Sub-editor states
    @State private var singleCatIndex = 0
    @State private var comboKeys: [String] = []
    @State private var comboTitle: String = ""
    @State private var macroState: [String: Any] = [:]
    @State private var macroTitle: String = L10n.tr("宏连招")
    @State private var macroDelayTexts: [Int: String] = [:]
    @State private var showMacroClearConfirm = false

    @State private var folderStage: Int = 1 // 1=candidate selection, 2=arrangement
    @State private var folderState: [String: Any] = [:]
    @State private var folderSelectedIds: Set<Int> = []
    @State private var folderTitle: String = L10n.tr("收纳夹")
    @State private var showFolderSlotKeyPicker = false

    var body: some View {
        ZStack {
            switch subEditor {
            case .none:
                canvasStageView
            case .singlePicker(let editId):
                singleKeyPickerView(editingId: editId)
            case .comboEditor(let editId):
                comboEditorView(editingId: editId)
            case .macroEditor(let editId):
                macroTimelineEditorView(editingId: editId)
            case .folderEditor(let isWheel, let editId):
                folderEditorView(isWheel: isWheel, editingId: editId)
            }
        }
        .onAppear {
            let loaded = prefs.findVkPlan(id: prefs.activeVkPlanId)
            draftPlan = loaded
            selectedWidgetId = firstTopLevelId(in: loaded)
            isDirty = false
        }
        .alert("退出确认", isPresented: $showExitConfirm) {
            Button("继续编辑", role: .cancel) {}
            Button("退出", role: .destructive) { onClose() }
        } message: {
            Text("是否退出当前设置？退出将不会保留按键方案的改动。")
        }
        .alert("重命名方案", isPresented: $showRenameAlert) {
            TextField("方案名称", text: $renameText)
            Button("取消", role: .cancel) {}
            Button("确定") {
                let nn = renameText.trimmingCharacters(in: .whitespacesAndNewlines)
                if !nn.isEmpty {
                    var info = (draftPlan["config_info"] as? [String: Any]) ?? [:]
                    info["name"] = nn
                    draftPlan["config_info"] = info
                    isDirty = true
                }
            }
        }
        .confirmationDialog("新建按键收纳夹", isPresented: $showFolderKindMenu) {
            Button("轮盘收纳夹 (2–6 个扇区栏位)") { beginFolderEditor(isWheel: true, editingId: nil) }
            Button("表格收纳夹 (2–10 个双列栏位)") { beginFolderEditor(isWheel: false, editingId: nil) }
            Button("取消", role: .cancel) {}
        }
    }

    // MARK: Canvas Stage & Inspector

    private var canvasStageView: some View {
        let widgets = (draftPlan["virtual_keys"] as? [[String: Any]] ?? []).filter { $0["collection_info"] == nil }
        let planName = L10n.tr(((draftPlan["config_info"] as? [String: Any])?["name"] as? String) ?? L10n.tr("自定义方案"))

        return ZStack {
            Color.black.opacity(0.35).ignoresSafeArea()

            // Draggable Widgets Layer
            ForEach(Array(widgets.enumerated()), id: \.offset) { _, w in
                let wid = w["id"] as? Int ?? 0
                let sel = (wid == selectedWidgetId)
                let icon = w["icon"] as? [String: Any]
                let pos = icon?["position"] as? [String: Any]
                let rx = CGFloat(pos?["rel_x"] as? Double ?? 50.0)
                let ry = CGFloat(pos?["rel_y"] as? Double ?? 50.0)
                let r = uuWidgetRadiusPt(w, globalScale: 1.0)
                let type = w["type"] as? String ?? "single_key"
                let boxW = (type == "combination_key" || type == "collection_table") ? r * 2.5 : r * 2
                let boxH = r * 2

                let isWheelDial = (type == "letter_wheel" || type == "direction_swipehold")

                Group {
                    if isWheelDial {
                        let dirs = uuWheelDirectionLabels(w["label"] as? String ?? "W+A+S+D")
                        let dU = dirs[0], dL = dirs[1], dD = dirs[2], dR = dirs[3]
                        ZStack {
                            Circle()
                                .fill(sel ? UuColors.brandBlue.opacity(0.45) : Color.black.opacity(0.45))
                                .overlay(
                                    Circle()
                                        .strokeBorder(sel ? UuColors.selectedBorderBlue : Color.white.opacity(0.70), lineWidth: sel ? 2.2 : 1.2)
                                )
                            Circle()
                                .fill(Color.white.opacity(0.32))
                                .frame(width: r * 0.48, height: r * 0.48)
                            VStack {
                                Text(dU).font(LGFonts.mono(max(11, r * 0.25), bold: true))
                                Spacer()
                                Text(dD).font(LGFonts.mono(max(11, r * 0.25), bold: true))
                            }
                            .padding(.vertical, r * 0.14)
                            HStack {
                                Text(dL).font(LGFonts.mono(max(11, r * 0.25), bold: true))
                                Spacer()
                                Text(dR).font(LGFonts.mono(max(11, r * 0.25), bold: true))
                            }
                            .padding(.horizontal, r * 0.16)
                        }
                        .foregroundStyle(.white)
                        .frame(width: boxW, height: boxH)
                    } else {
                        let badge = uuWidgetBadgeInfo(w)
                        VStack(spacing: 1) {
                            Text(badge.primary.isEmpty ? uuShortWidgetTitle(w) : badge.primary)
                                .font(LGFonts.mono(badge.secondary != nil ? 10.5 : 11.5, bold: true))
                                .lineLimit(1)
                                .minimumScaleFactor(0.70)
                            if let sub = badge.secondary, !sub.isEmpty {
                                Text(sub)
                                    .font(LGFonts.micro(8.5))
                                    .opacity(0.78)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.70)
                            }
                        }
                        .padding(.horizontal, 4)
                        .foregroundStyle(.white)
                        .frame(width: boxW, height: boxH)
                        .background(
                            RoundedRectangle(cornerRadius: boxH / 2)
                                .fill(sel ? UuColors.brandBlue.opacity(0.55) : Color.black.opacity(0.55))
                                .overlay(
                                    RoundedRectangle(cornerRadius: boxH / 2)
                                        .strokeBorder(sel ? UuColors.selectedBorderBlue : Color.white.opacity(0.70), lineWidth: sel ? 2.2 : 1.2)
                                )
                        )
                    }
                }
                    .position(x: rx / 100.0 * containerSize.width, y: ry / 100.0 * containerSize.height)
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { val in
                                selectedWidgetId = wid
                                let base = dragStartPct[wid] ?? CGPoint(x: rx, y: ry)
                                if dragStartPct[wid] == nil { dragStartPct[wid] = base }
                                if hypot(val.translation.width, val.translation.height) > 3 {
                                    let nrx = min(98, max(2, base.x + (val.translation.width / max(1, containerSize.width)) * 100.0))
                                    let nry = min(98, max(2, base.y + (val.translation.height / max(1, containerSize.height)) * 100.0))
                                    updateWidgetPosition(id: wid, relX: Double(nrx), relY: Double(nry))
                                    isDirty = true
                                }
                            }
                            .onEnded { _ in
                                dragStartPct.removeValue(forKey: wid)
                            }
                    )
            }

            // Top Action Bar
            VStack {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        Button {
                            renameText = planName
                            showRenameAlert = true
                        } label: {
                            barBtn("✎ \(planName)", primary: false)
                        }
                        Button {
                            singleCatIndex = 0
                            subEditor = .singlePicker(editingId: nil)
                        } label: { barBtn(L10n.tr("＋单个按键"), primary: false) }
                        Button {
                            beginComboEditor(editingId: nil)
                        } label: { barBtn(L10n.tr("＋组合键"), primary: false) }
                        Button {
                            beginMacroEditor(editingId: nil)
                        } label: { barBtn(L10n.tr("＋宏按键"), primary: false) }
                        Button {
                            showFolderKindMenu = true
                        } label: { barBtn(L10n.tr("＋收纳夹"), primary: false) }
                        Button {
                            showClearConfirm = true
                        } label: { barBtn(L10n.tr("清空"), primary: false) }
                        Button {
                            if isDirty { showExitConfirm = true } else { onClose() }
                        } label: { barBtn(L10n.tr("取消"), primary: false) }
                        Button {
                            let saved = prefs.upsertUserVkPlan(draftPlan)
                            prefs.activeVkPlanId = saved["plan_id"] as? String ?? "default_pc"
                            prefs.keymappingEnabled = true
                            controller.loadActivePlanFromPrefs()
                            controller.syncSettingsFromPrefs()
                            controller.showToast(L10n.tr("按键方案已保存并启用"))
                            onClose()
                        } label: { barBtn(L10n.tr("保存"), primary: true) }
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(LGRoundedGlassBackground(cornerRadius: LGRadius.xl, feather: .dock))
                }
                .padding(.top, cutout.top + 2)
                .padding(.leading, cutout.leading)
                .padding(.trailing, cutout.trailing)

                Spacer()

                // Bottom Attribute Inspector
                if let selW = findDraftWidget(id: selectedWidgetId) {
                    bottomInspector(for: selW)
                        .padding(.bottom, cutout.bottom + 2)
                        .padding(.leading, cutout.leading)
                        .padding(.trailing, cutout.trailing)
                }
            }
        }
        .alert("清空画布", isPresented: $showClearConfirm) {
            Button("取消", role: .cancel) {}
            Button("清空", role: .destructive) {
                draftPlan["virtual_keys"] = [[String: Any]]()
                selectedWidgetId = -1
                isDirty = true
            }
        } message: {
            Text("确定清空画布上的全部按键吗？")
        }
    }

    private func bottomInspector(for w: [String: Any]) -> some View {
        let wid = w["id"] as? Int ?? 0
        let type = w["type"] as? String ?? "single_key"
        let label = w["label"] as? String ?? ""
        let icon = w["icon"] as? [String: Any]
        let rate = icon?["rate"] as? Int ?? 5
        let alpha = icon?["alpha"] as? Int ?? 100
        let isFunc = ["visibility_switch", "keyboard_switch", "right_mouse_mode", "quick_zoom"].contains(label)

        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                Text(L10n.format("当前: {0}", uuShortWidgetTitle(w)))
                    .font(.system(size: 12.5, weight: .bold))
                    .foregroundStyle(UuColors.selectedBorderBlue)

                Button { setWidgetIcon(id: wid, field: "rate", value: max(1, rate - 1)) } label: { barBtn(L10n.tr("尺寸 -"), primary: false) }
                Text("\(rate)").font(.system(size: 12.5, weight: .bold)).foregroundStyle(.white)
                Button { setWidgetIcon(id: wid, field: "rate", value: min(20, rate + 1)) } label: { barBtn(L10n.tr("尺寸 +"), primary: false) }

                Button {
                    let next = alpha <= 30 ? 100 : (alpha - 20)
                    setWidgetIcon(id: wid, field: "alpha", value: next)
                } label: { barBtn(L10n.format("透明度 {0}%", alpha), primary: false) }

                if type == "single_key" && !isFunc {
                    let ex = w["extra"] as? [String: Any]
                    let movable = ex?["press_can_be_dragged"] as? Bool ?? false
                    let tapLock = ex?["press_and_lock"] as? Bool ?? false
                    let modeTitle = L10n.tr(movable ? "模式:拖动视角" : (tapLock ? "模式:点击锁定" : "模式:常规长按"))
                    Button {
                        cycleSingleKeyMode(id: wid, movable: movable, tapLock: tapLock)
                    } label: { barBtn(modeTitle, primary: false) }
                }

                Button {
                    switch type {
                    case "combination_key": beginComboEditor(editingId: wid)
                    case "macro_key": beginMacroEditor(editingId: wid)
                    case "collection_round": beginFolderEditor(isWheel: true, editingId: wid)
                    case "collection_table": beginFolderEditor(isWheel: false, editingId: wid)
                    default:
                        singleCatIndex = 0
                        subEditor = .singlePicker(editingId: wid)
                    }
                } label: { barBtn(L10n.tr("编辑内容"), primary: true) }

                Button {
                    deleteWidget(id: wid)
                } label: {
                    Text("删除")
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(UuColors.dangerRed, in: RoundedRectangle(cornerRadius: 8))
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .background(LGRoundedGlassBackground(cornerRadius: LGRadius.xl, feather: .dock))
        }
    }

    // MARK: Sub-Editor 1: Single-Key 3-Category Picker

    private func singleKeyPickerView(editingId: Int?) -> some View {
        struct KeySpec: Identifiable {
            let id = UUID()
            let type: String
            let label: String
            let disp: String
            let extraKey: String?
            let extraVal: Any?
        }

        let specs: [KeySpec] = {
            if singleCatIndex == 0 {
                let keys = [
                    "Esc", "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12",
                    "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "Backspace",
                    "Tab", "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "[", "]", "\\",
                    "Caps Lock", "A", "S", "D", "F", "G", "H", "J", "K", "L", ";", "'", "Enter",
                    "Shift", "Z", "X", "C", "V", "B", "N", "M", ",", ".", "/",
                    "Ctrl", "Win", "Alt", "Space", "Up", "Down", "Left", "Right",
                    "Insert", "Delete", "Home", "End", "PageUp", "PageDown"
                ]
                return keys.map { KeySpec(type: "single_key", label: $0, disp: $0, extraKey: nil, extraVal: nil) }
            } else if singleCatIndex == 1 {
                return [
                    KeySpec(type: "single_key", label: "MOUSE_PRIMARY", disp: L10n.tr("鼠标左键"), extraKey: nil, extraVal: nil),
                    KeySpec(type: "single_key", label: "MOUSE_SECONDARY", disp: L10n.tr("鼠标右键"), extraKey: nil, extraVal: nil),
                    KeySpec(type: "single_key", label: "MOUSE_TERTIARY", disp: L10n.tr("鼠标中键"), extraKey: nil, extraVal: nil),
                    KeySpec(type: "directional_mouse_scroll", label: "SCROLL_2WAY", disp: L10n.tr("双向滑动滚轮"), extraKey: nil, extraVal: nil),
                    KeySpec(type: "oneway_mouse_scroll", label: "SCROLL_UP", disp: L10n.tr("单向连续上滚"), extraKey: "direction", extraVal: "up"),
                    KeySpec(type: "oneway_mouse_scroll", label: "SCROLL_DOWN", disp: L10n.tr("单向连续下滚"), extraKey: "direction", extraVal: "down")
                ]
            } else {
                return [
                    KeySpec(type: "letter_wheel", label: "W+A+S+D", disp: L10n.tr("八向 WASD 移动轮盘"), extraKey: nil, extraVal: nil),
                    KeySpec(type: "direction_swipehold", label: "Up+Left+Down+Right", disp: L10n.tr("八向方向键轮盘"), extraKey: nil, extraVal: nil),
                    KeySpec(type: "letter_wheel", label: "W+A+S+D", disp: L10n.tr("左下角动态摇杆 (WASD)"), extraKey: "bind_quadrant", extraVal: 3),
                    KeySpec(type: "single_key", label: "visibility_switch", disp: L10n.tr("全局按键显隐开关"), extraKey: nil, extraVal: nil),
                    KeySpec(type: "single_key", label: "keyboard_switch", disp: L10n.tr("呼出/收起软键盘"), extraKey: nil, extraVal: nil),
                    KeySpec(type: "single_key", label: "right_mouse_mode", disp: L10n.tr("右键视角拖拽开关"), extraKey: nil, extraVal: nil),
                    KeySpec(type: "single_key", label: "quick_zoom", disp: L10n.tr("画面快捷 2x 放大"), extraKey: nil, extraVal: nil)
                ]
            }
        }()

        let cols = Array(repeating: GridItem(.flexible(), spacing: 6), count: singleCatIndex == 0 ? (isLandscape ? 8 : 5) : (isLandscape ? 3 : 2))

        return VStack(spacing: 10) {
            if isCompactWidth {
                VStack(spacing: 8) {
                    HStack(spacing: 8) {
                        Button { subEditor = .none } label: { barBtn(L10n.tr("返回画布"), primary: false) }
                            .fixedSize(horizontal: true, vertical: false)
                        Spacer()
                        Text("选择虚拟控件类型")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                        Spacer()
                    }
                    HStack(spacing: 6) {
                        ForEach(Array([L10n.tr("键盘按键"), L10n.tr("鼠标与滚轮"), L10n.tr("功能与轮盘")].enumerated()), id: \.offset) { idx, cName in
                            Button { singleCatIndex = idx } label: {
                                Text(cName)
                                    .font(.system(size: 12.5, weight: .bold))
                                    .foregroundStyle(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 7)
                                    .background(singleCatIndex == idx ? UuColors.brandBlue : UuColors.cardDarkElevated,
                                                in: RoundedRectangle(cornerRadius: 8))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            } else {
                HStack(spacing: 6) {
                    Button { subEditor = .none } label: { barBtn(L10n.tr("返回画布"), primary: false) }
                    Spacer()
                    Text("选择虚拟控件类型").font(.system(size: 16, weight: .bold)).foregroundStyle(.white)
                    Spacer()
                    ForEach(Array([L10n.tr("键盘按键"), L10n.tr("鼠标与滚轮"), L10n.tr("功能与轮盘")].enumerated()), id: \.offset) { idx, cName in
                        Button { singleCatIndex = idx } label: { barBtn(cName, primary: singleCatIndex == idx) }
                    }
                }
            }

            ScrollView(.vertical) {
                LazyVGrid(columns: cols, spacing: 6) {
                    ForEach(specs) { sp in
                        Button {
                            var target = editingId.flatMap { findDraftWidget(id: $0) }
                                ?? makeDefaultWidget(type: sp.type, label: sp.label, disp: sp.disp, desc: "")
                            target["type"] = sp.type
                            target["label"] = sp.label
                            target["display_name"] = sp.disp
                            if let ek = sp.extraKey, let ev = sp.extraVal {
                                var ex = (target["extra"] as? [String: Any]) ?? [:]
                                ex[ek] = ev
                                target["extra"] = ex
                            }
                            upsertWidget(target)
                            subEditor = .none
                        } label: {
                            Text(sp.disp)
                                .font(.system(size: 12.5, weight: .bold))
                                .foregroundStyle(.white)
                                .lineLimit(2)
                                .minimumScaleFactor(0.75)
                                .multilineTextAlignment(.center)
                                .padding(.horizontal, 4)
                                .frame(maxWidth: .infinity)
                                .frame(height: 44)
                                .background(UuColors.keycapBg, in: RoundedRectangle(cornerRadius: 8))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(.top, safeTopPad)
        .padding(.bottom, safeBottomPad)
        .padding(.leading, safeLeadPad)
        .padding(.trailing, safeTrailPad)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LGAuroraBackground(preset: .substageIndigo))
    }

    // MARK: Sub-Editor 2: Combination Key (2..4 Keys)

    private func beginComboEditor(editingId: Int?) {
        comboKeys.removeAll()
        comboTitle = ""
        if let id = editingId, let w = findDraftWidget(id: id) {
            let lbl = w["label"] as? String ?? ""
            comboKeys = Array(lbl.split(separator: "+").map(String.init).prefix(4))
            comboTitle = w["description"] as? String ?? ""
        }
        subEditor = .comboEditor(editingId: editingId)
    }

    private func comboEditorView(editingId: Int?) -> some View {
        let candidates = [
            "Ctrl", "Shift", "Alt", "Win", "MOUSE_PRIMARY", "MOUSE_SECONDARY", "MOUSE_TERTIARY", "Space",
            "Tab", "Esc", "Enter", "Backspace", "Up", "Down", "Left", "Right",
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "[", "]", "\\", ";",
            "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12", "Insert", "Delete", "Home", "End",
            "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "A", "S", "D", "F", "G", "H",
            "J", "K", "L", "Z", "X", "C", "V", "B", "N", "M", "'", ",", ".", "/"
        ]
        let cols = Array(repeating: GridItem(.flexible(), spacing: 5), count: isLandscape ? 8 : 5)

        return VStack(spacing: 10) {
            HStack(spacing: 8) {
                Button { subEditor = .none } label: { barBtn(L10n.tr("取消"), primary: false) }
                    .fixedSize(horizontal: true, vertical: false)
                Spacer(minLength: 4)
                Text("组合键编辑 (2–4 键)")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                Spacer(minLength: 4)
                Button {
                    guard comboKeys.count >= 2 else {
                        controller.showToast(L10n.tr("组合键至少需要选择 2 个按键"))
                        return
                    }
                    let joined = comboKeys.joined(separator: "+")
                    let desc = comboTitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        ? joined : comboTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                    var target = editingId.flatMap { findDraftWidget(id: $0) }
                        ?? makeDefaultWidget(type: "combination_key", label: joined, disp: desc, desc: desc)
                    target["type"] = "combination_key"
                    target["label"] = joined
                    target["display_name"] = desc
                    target["description"] = desc
                    upsertWidget(target)
                    subEditor = .none
                } label: { barBtn(L10n.tr("保存组合键"), primary: true) }
                    .fixedSize(horizontal: true, vertical: false)
            }

            if isCompactWidth {
                VStack(spacing: 8) {
                    Text(comboKeys.isEmpty ? L10n.tr("未选择按键") : L10n.format("已选: {0}", comboKeys.joined(separator: " + ")))
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(9)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 8))

                    TextField("显示名（选填）", text: $comboTitle)
                        .font(.system(size: 13))
                        .foregroundStyle(.white)
                        .padding(9)
                        .frame(maxWidth: .infinity)
                        .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 8))
                }
            } else {
                HStack(spacing: 8) {
                    Text(comboKeys.isEmpty ? L10n.tr("未选择按键") : L10n.format("已选: {0}", comboKeys.joined(separator: " + ")))
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(9)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 8))

                    TextField("显示名（选填）", text: $comboTitle)
                        .font(.system(size: 13))
                        .foregroundStyle(.white)
                        .padding(9)
                        .frame(maxWidth: 220)
                        .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 8))
                }
            }

            ScrollView(.vertical) {
                LazyVGrid(columns: cols, spacing: 5) {
                    ForEach(candidates, id: \.self) { k in
                        let sel = comboKeys.contains(k)
                        let disp = k == "MOUSE_PRIMARY" ? L10n.tr("左键") : (k == "MOUSE_SECONDARY" ? L10n.tr("右键") : (k == "MOUSE_TERTIARY" ? L10n.tr("中键") : k))
                        Button {
                            if let idx = comboKeys.firstIndex(of: k) {
                                comboKeys.remove(at: idx)
                            } else if comboKeys.count >= 4 {
                                controller.showToast(L10n.tr("组合键最多支持 4 个按键"))
                            } else {
                                comboKeys.append(k)
                            }
                        } label: {
                            Text(disp)
                                .font(.system(size: 11.5, weight: sel ? .bold : .medium))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                                .frame(maxWidth: .infinity)
                                .frame(height: 38)
                                .background(sel ? UuColors.brandBlue : UuColors.keycapBg, in: RoundedRectangle(cornerRadius: 6))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(.top, safeTopPad)
        .padding(.bottom, safeBottomPad)
        .padding(.leading, safeLeadPad)
        .padding(.trailing, safeTrailPad)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LGAuroraBackground(preset: .substageIndigo))
    }

    // MARK: Sub-Editor 3: Macro Timeline Editor (C++ MacroEditorDraft Backed)

    private func beginMacroEditor(editingId: Int?) {
        macroDelayTexts.removeAll()
        if let id = editingId, let w = findDraftWidget(id: id) {
            macroTitle = L10n.tr(w["description"] as? String ?? L10n.tr("宏连招"))
            let seq = w["macro_sequence"] ?? []
            sendMacroCmd(["op": "load", "sequence": seq])
        } else {
            macroTitle = L10n.tr("宏连招")
            sendMacroCmd(["op": "load", "sequence": []])
        }
        subEditor = .macroEditor(editingId: editingId)
    }

    private func sendMacroCmd(_ obj: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: obj),
              let raw = String(data: data, encoding: .utf8) else { return }
        let respStr = controller.bridge.macroDraftCommand(raw)
        if let rData = respStr.data(using: .utf8),
           let parsed = (try? JSONSerialization.jsonObject(with: rData)) as? [String: Any] {
            macroState = parsed
            if let toast = parsed["toast"] as? String, !toast.isEmpty {
                controller.showToast(L10n.tr(toast))
            }
        }
    }

    private func macroTimelineEditorView(editingId: Int?) -> some View {
        let steps = macroState["steps"] as? [[String: Any]] ?? []
        let selIdx = macroState["selectedIndex"] as? Int ?? 0
        let canSave = macroState["canSave"] as? Bool ?? false
        let curAction: String = {
            guard steps.indices.contains(selIdx) else { return "click" }
            return steps[selIdx]["action"] as? String ?? "click"
        }()
        let macroKeys = [
            "MOUSE_PRIMARY", "MOUSE_SECONDARY", "MOUSE_TERTIARY", "Space", "Enter", "Esc", "Tab", "Backspace",
            "Ctrl", "Shift", "Alt", "Win", "Up", "Down", "Left", "Right",
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "[", "]", "\\", ";",
            "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12", "Insert", "Delete", "Home", "End",
            "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "A", "S", "D", "F", "G", "H",
            "J", "K", "L", "Z", "X", "C", "V", "B", "N", "M", "'", ",", ".", "/"
        ]
        let cols = Array(repeating: GridItem(.flexible(), spacing: 4), count: isLandscape ? 8 : 5)

        return VStack(spacing: 10) {
            HStack(spacing: 8) {
                Button { subEditor = .none } label: { barBtn(L10n.tr("取消"), primary: false) }
                    .fixedSize(horizontal: true, vertical: false)
                TextField("宏名称", text: $macroTitle)
                    .font(.system(size: 13.5))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 7))
                Button { showMacroClearConfirm = true } label: { barBtn(L10n.tr("清空"), primary: false) }
                    .fixedSize(horizontal: true, vertical: false)
                Button {
                    guard canSave else {
                        controller.showToast(L10n.tr("请先编辑当前按键"))
                        return
                    }
                    let nm = macroTitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        ? L10n.tr("宏") : macroTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                    var target = editingId.flatMap { findDraftWidget(id: $0) }
                        ?? makeDefaultWidget(type: "macro_key", label: "MACRO", disp: nm, desc: nm)
                    target["type"] = "macro_key"
                    target["display_name"] = nm
                    target["description"] = nm
                    target["macro_sequence"] = macroState["exported"] ?? []
                    upsertWidget(target)
                    subEditor = .none
                } label: { barBtn(L10n.tr("保存宏"), primary: canSave) }
                    .fixedSize(horizontal: true, vertical: false)
            }

            // Horizontal Timeline Strip
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(Array(steps.enumerated()), id: \.offset) { idx, st in
                        let act = st["action"] as? String ?? "click"
                        if act == "delay" {
                            let defaultMs = "\(st["delayMs"] as? Int ?? 300)"
                            HStack(spacing: 2) {
                                TextField("0", text: Binding(
                                    get: { macroDelayTexts[idx] ?? defaultMs },
                                    set: { newVal in
                                        sendMacroCmd(["op": "edit_delay", "index": idx, "text": newVal, "blur": false])
                                        let accepted = macroState["delayText"] as? String ?? defaultMs
                                        macroDelayTexts[idx] = accepted
                                    }
                                ))
                                .keyboardType(.numberPad)
                                .font(.system(size: 12, weight: .bold).monospacedDigit())
                                .foregroundStyle(UuColors.selectedBorderBlue)
                                .multilineTextAlignment(.center)
                                .frame(width: 46)
                                Text("ms")
                                    .font(.system(size: 10.5))
                                    .foregroundStyle(UuColors.textSecondaryDark)
                            }
                            .padding(.horizontal, 6)
                            .padding(.vertical, 5)
                            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 6))
                        } else {
                            let isSel = (idx == selIdx)
                            let placeholder = st["placeholder"] as? Bool ?? false
                            let disp = placeholder ? L10n.tr("待选按键") : L10n.tr((st["displayName"] as? String) ?? (st["key"] as? String ?? ""))
                            let actLabel = L10n.tr(act == "press" ? "按下" : (act == "release" ? "抬起" : "点击"))

                            ZStack(alignment: .topTrailing) {
                                Button {
                                    sendMacroCmd(["op": "select", "index": idx])
                                } label: {
                                    VStack(spacing: 2) {
                                        Text(disp).font(.system(size: 12, weight: .bold)).foregroundStyle(.white)
                                        Text(actLabel).font(.system(size: 9.5)).foregroundStyle(UuColors.textSecondaryDark)
                                    }
                                    .frame(width: 72, height: 48)
                                    .background(
                                        RoundedRectangle(cornerRadius: 8)
                                            .fill(placeholder ? UuColors.brandBlue.opacity(0.14) : (isSel ? UuColors.brandBlue : UuColors.keycapBg))
                                            .overlay(
                                                RoundedRectangle(cornerRadius: 8)
                                                    .strokeBorder(isSel ? UuColors.selectedBorderBlue : UuColors.dividerDark, lineWidth: 1.5)
                                            )
                                    )
                                }
                                .buttonStyle(.plain)

                                if steps.count > 1 {
                                    Button {
                                        macroDelayTexts.removeAll()
                                        sendMacroCmd(["op": "delete", "index": idx])
                                    } label: {
                                        Text("×")
                                            .font(.system(size: 11, weight: .bold))
                                            .foregroundStyle(.white)
                                            .frame(width: 16, height: 16)
                                            .background(Circle().fill(UuColors.dangerRed))
                                    }
                                    .offset(x: 3, y: -3)
                                }
                            }
                        }
                    }

                    Button {
                        sendMacroCmd(["op": "add_next"])
                    } label: {
                        barBtn(L10n.tr("＋ 下一步"), primary: false)
                    }
                }
                .padding(.vertical, 4)
            }

            // Action Mode Bar
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    Text("当前步骤动作：").font(.system(size: 12)).foregroundStyle(UuColors.textSecondaryDark)
                    ForEach([("click", L10n.tr("点击(按下并抬起)")), ("press", L10n.tr("仅按下")), ("release", L10n.tr("仅抬起"))], id: \.0) { code, label in
                        Button {
                            sendMacroCmd(["op": "set_action", "action": code])
                        } label: {
                            barBtn(label, primary: curAction == code)
                        }
                    }
                }
            }

            // Key Picker
            ScrollView(.vertical) {
                LazyVGrid(columns: cols, spacing: 4) {
                    ForEach(macroKeys, id: \.self) { mk in
                        let disp = mk == "MOUSE_PRIMARY" ? L10n.tr("左键") : (mk == "MOUSE_SECONDARY" ? L10n.tr("右键") : (mk == "MOUSE_TERTIARY" ? L10n.tr("中键") : mk))
                        Button {
                            sendMacroCmd(["op": "assign_key", "key": mk, "displayName": disp])
                        } label: {
                            Text(disp)
                                .font(.system(size: 11.5, weight: .bold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                                .frame(maxWidth: .infinity)
                                .frame(height: 36)
                                .background(UuColors.keycapBg, in: RoundedRectangle(cornerRadius: 6))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(.top, safeTopPad)
        .padding(.bottom, safeBottomPad)
        .padding(.leading, safeLeadPad)
        .padding(.trailing, safeTrailPad)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LGAuroraBackground(preset: .substageIndigo))
        .alert("清空宏步骤", isPresented: $showMacroClearConfirm) {
            Button("取消", role: .cancel) {}
            Button("清空", role: .destructive) {
                macroDelayTexts.removeAll()
                sendMacroCmd(["op": "clear"])
            }
        } message: {
            Text("确定清空全部宏步骤吗？")
        }
    }

    // MARK: Sub-Editor 4: 2-Stage Wheel (2..6) & Table (2..10) Folder Editor

    private func beginFolderEditor(isWheel: Bool, editingId: Int?) {
        let kind = isWheel ? "wheel" : "table"
        folderSelectedIds.removeAll()
        sendFolderCmd(["kind": kind, "op": "reset"])

        if let fid = editingId, let folder = findDraftWidget(id: fid) {
            folderTitle = L10n.tr(folder["description"] as? String ?? L10n.tr(isWheel ? "轮盘夹" : "表格夹"))
            let slotsN = (folder["extra"] as? [String: Any])?["round_part"] as? Int ?? 4
            var bySlot: [Int: [String: Any]] = [:]
            for c in folderCandidates(editingFolderId: fid) {
                if let ci = c["collection_info"] as? [String: Any], (ci["owner_id"] as? Int) == fid, let sIdx = ci["index"] as? Int {
                    bySlot[sIdx] = c
                }
            }
            var slotsPayload: [[String: Any]] = []
            for s in 0..<slotsN {
                if let child = bySlot[s] {
                    slotsPayload.append([
                        "empty": false,
                        "widgetId": child["id"] as? Int ?? -1,
                        "label": child["label"] as? String ?? "",
                        "displayName": uuShortWidgetTitle(child)
                    ])
                } else {
                    slotsPayload.append(["empty": true, "widgetId": -1])
                }
            }
            sendFolderCmd(["kind": kind, "op": "load_slots", "slots": slotsPayload])
            folderStage = 2
        } else {
            folderTitle = L10n.tr(isWheel ? "轮盘夹" : "表格夹")
            folderStage = 1
        }
        subEditor = .folderEditor(isWheel: isWheel, editingId: editingId)
    }

    private func sendFolderCmd(_ obj: [String: Any]) {
        var req = obj
        req["density"] = Double(UIScreen.main.scale)
        guard let data = try? JSONSerialization.data(withJSONObject: req),
              let raw = String(data: data, encoding: .utf8) else { return }
        let respStr = controller.bridge.folderDraftCommand(raw)
        if let rData = respStr.data(using: .utf8),
           let parsed = (try? JSONSerialization.jsonObject(with: rData)) as? [String: Any] {
            folderState = parsed
            if let toast = parsed["toast"] as? String, !toast.isEmpty {
                controller.showToast(L10n.tr(toast))
            }
        }
    }

    private func folderCandidates(editingFolderId: Int) -> [[String: Any]] {
        let all = draftPlan["virtual_keys"] as? [[String: Any]] ?? []
        return all.filter { w in
            let t = w["type"] as? String ?? ""
            if ["collection_round", "collection_table", "direction_swipehold", "letter_wheel"].contains(t) { return false }
            if (w["label"] as? String) == "visibility_switch" { return false }
            if let ci = w["collection_info"] as? [String: Any] {
                return (ci["owner_id"] as? Int) == editingFolderId
            }
            return true
        }
    }

    private func folderEditorView(isWheel: Bool, editingId: Int?) -> some View {
        let kind = isWheel ? "wheel" : "table"
        let fid = editingId ?? -1

        return Group {
            if folderStage == 1 {
                let canEnter = folderState["canEnterArrangement"] as? Bool ?? false
                let rangeStr = isWheel ? "2–6" : "2–10"
                let cands = folderCandidates(editingFolderId: fid)
                let cols = Array(repeating: GridItem(.flexible(), spacing: 8), count: isLandscape ? 5 : 3)

                VStack(spacing: 12) {
                    if isCompactWidth {
                        VStack(spacing: 8) {
                            HStack(spacing: 8) {
                                Button { subEditor = .none } label: { barBtn(L10n.tr("取消"), primary: false) }
                                    .fixedSize(horizontal: true, vertical: false)
                                Spacer(minLength: 4)
                                Text(L10n.format("已选 {0} 个（需 {1} 个）", folderSelectedIds.count, rangeStr))
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundStyle(.white)
                                    .lineLimit(1)
                                Spacer(minLength: 4)
                                Button {
                                    guard canEnter else {
                                        controller.showToast(L10n.format("请先选择 {0} 个按键", rangeStr))
                                        return
                                    }
                                    sendFolderCmd(["kind": kind, "op": "enter_arrange"])
                                    folderStage = 2
                                } label: { barBtn(L10n.tr("下一步"), primary: canEnter) }
                                    .fixedSize(horizontal: true, vertical: false)
                            }
                            HStack {
                                Button {
                                    let seeds = ["1", "2", "3", "4", "5", "6", "Q", "E", "R", "F"]
                                    let pick = seeds[folderSelectedIds.count % seeds.count]
                                    let created = makeDefaultWidget(type: "single_key", label: pick, disp: pick, desc: "")
                                    upsertWidget(created)
                                } label: { barBtn(L10n.tr("＋快速补键"), primary: false) }
                                Spacer()
                            }
                        }
                    } else {
                        HStack(spacing: 8) {
                            Button { subEditor = .none } label: { barBtn(L10n.tr("取消"), primary: false) }
                            Spacer()
                            Text(L10n.format("选择收纳按键 (已选 {0} 个，需选 {1} 个)", folderSelectedIds.count, rangeStr))
                                .font(.system(size: 14.5, weight: .bold))
                                .foregroundStyle(.white)
                            Spacer()
                            Button {
                                let seeds = ["1", "2", "3", "4", "5", "6", "Q", "E", "R", "F"]
                                let pick = seeds[folderSelectedIds.count % seeds.count]
                                let created = makeDefaultWidget(type: "single_key", label: pick, disp: pick, desc: "")
                                upsertWidget(created)
                            } label: { barBtn(L10n.tr("＋快速补键"), primary: false) }

                            Button {
                                guard canEnter else {
                                    controller.showToast(L10n.format("请先选择 {0} 个按键", rangeStr))
                                    return
                                }
                                sendFolderCmd(["kind": kind, "op": "enter_arrange"])
                                folderStage = 2
                            } label: { barBtn(L10n.tr("下一步：排布栏位"), primary: canEnter) }
                        }
                    }

                    ScrollView(.vertical) {
                        LazyVGrid(columns: cols, spacing: 8) {
                            ForEach(Array(cands.enumerated()), id: \.offset) { _, cand in
                                let wid = cand["id"] as? Int ?? 0
                                let sel = folderSelectedIds.contains(wid)
                                let disp = uuShortWidgetTitle(cand)
                                Button {
                                    sendFolderCmd([
                                        "kind": kind,
                                        "op": "toggle_candidate",
                                        "widgetId": wid,
                                        "label": cand["label"] as? String ?? "",
                                        "displayName": disp
                                    ])
                                    if folderState["accepted"] as? Bool == true {
                                        if sel { folderSelectedIds.remove(wid) } else { folderSelectedIds.insert(wid) }
                                    } else {
                                        controller.showToast(L10n.tr("已达到该收纳夹最大按键数上限"))
                                    }
                                } label: {
                                    Text(disp)
                                        .font(.system(size: 13, weight: sel ? .bold : .medium))
                                        .foregroundStyle(.white)
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 48)
                                        .background(
                                            RoundedRectangle(cornerRadius: 8)
                                                .fill(sel ? UuColors.brandBlue : UuColors.keycapBg)
                                                .overlay(
                                                    RoundedRectangle(cornerRadius: 8)
                                                        .strokeBorder(sel ? UuColors.selectedBorderBlue : Color.clear, lineWidth: 2)
                                                )
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                .padding(.top, safeTopPad)
                .padding(.bottom, safeBottomPad)
                .padding(.leading, safeLeadPad)
                .padding(.trailing, safeTrailPad)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(LGAuroraBackground(preset: .substageIndigo))
            } else {
                // Stage 2: #28282F Arrangement Page (42pt Top Bar + 100ms Animated 42pt Secondary Bar!)
                let selSlot = folderState["selectedSlot"] as? Int ?? -1
                let canAddSlot = folderState["canAddSlot"] as? Bool ?? false
                let canDelSlot = folderState["canDeleteSlot"] as? Bool ?? false
                let canRemKey = folderState["canRemoveKey"] as? Bool ?? false
                let slotCountN = folderState["slotCountN"] as? Int ?? 4
                let slots = folderState["slots"] as? [[String: Any]] ?? []
                let selSlotEmpty: Bool = {
                    guard slots.indices.contains(selSlot) else { return true }
                    return slots[selSlot]["empty"] as? Bool ?? true
                }()

                VStack(spacing: 8) {
                    // Primary Bar (responsive on compact portrait widths)
                    if isCompactWidth {
                        VStack(spacing: 6) {
                            HStack(spacing: 8) {
                                Button { subEditor = .none } label: { barBtn(L10n.tr("取消"), primary: false) }
                                    .fixedSize(horizontal: true, vertical: false)
                                TextField("收纳夹名称", text: $folderTitle)
                                    .font(.system(size: 13.5))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 6))
                                Button {
                                    commitFolderToDraft(isWheel: isWheel, editingId: editingId, slotCountN: slotCountN, slots: slots)
                                    subEditor = .none
                                } label: { barBtn(L10n.tr("保存"), primary: true) }
                                    .fixedSize(horizontal: true, vertical: false)
                            }
                            HStack(spacing: 8) {
                                Button {
                                    sendFolderCmd(["kind": kind, "op": "add_slot"])
                                } label: { barBtn(L10n.tr("＋添加栏位"), primary: canAddSlot) }
                                Button {
                                    sendFolderCmd(["kind": kind, "op": "delete_slot"])
                                } label: { barBtn(L10n.tr("删除栏位"), primary: canDelSlot) }
                                Spacer()
                            }
                        }
                    } else {
                        HStack(spacing: 8) {
                            Button { subEditor = .none } label: { barBtn(L10n.tr("取消"), primary: false) }
                                .fixedSize(horizontal: true, vertical: false)
                            TextField("收纳夹名称", text: $folderTitle)
                                .font(.system(size: 13.5))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 6))
                            Button {
                                sendFolderCmd(["kind": kind, "op": "add_slot"])
                            } label: { barBtn(L10n.tr("＋添加栏位"), primary: canAddSlot) }
                                .fixedSize(horizontal: true, vertical: false)
                            Button {
                                sendFolderCmd(["kind": kind, "op": "delete_slot"])
                            } label: { barBtn(L10n.tr("删除栏位"), primary: canDelSlot) }
                                .fixedSize(horizontal: true, vertical: false)
                            Button {
                                commitFolderToDraft(isWheel: isWheel, editingId: editingId, slotCountN: slotCountN, slots: slots)
                                subEditor = .none
                            } label: { barBtn(L10n.tr("保存收纳夹"), primary: true) }
                                .fixedSize(horizontal: true, vertical: false)
                        }
                        .frame(height: 42)
                    }

                    // 42pt 100ms Animated Secondary Action Bar
                    if selSlot >= 0 {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                Text(L10n.format("栏位 #{0} 操作：", selSlot + 1))
                                    .font(.system(size: 12.5, weight: .bold))
                                    .foregroundStyle(UuColors.selectedBorderBlue)
                                if !selSlotEmpty {
                                    Button {
                                        showFolderSlotKeyPicker = true
                                    } label: { barBtn(L10n.tr("替换按键"), primary: false) }
                                    Button {
                                        guard canRemKey else {
                                            controller.showToast(L10n.tr("收纳夹至少需要保留 1 个有效按键"))
                                            return
                                        }
                                        sendFolderCmd(["kind": kind, "op": "remove_key"])
                                    } label: { barBtn(L10n.tr("移除按键"), primary: canRemKey) }
                                } else {
                                    Button {
                                        showFolderSlotKeyPicker = true
                                    } label: { barBtn(L10n.tr("＋添加按键到此空栏位"), primary: true) }
                                }
                            }
                        }
                        .frame(height: 42)
                        .transition(.opacity)
                    }

                    let colCount = isWheel ? (isCompactWidth ? min(2, slotCountN) : min(3, slotCountN)) : 2
                    let cols = Array(repeating: GridItem(.flexible(minimum: 96, maximum: 168), spacing: 10), count: max(1, colCount))
                    ScrollView(.vertical) {
                        LazyVGrid(columns: cols, spacing: 10) {
                            ForEach(Array(slots.enumerated()), id: \.offset) { idx, sObj in
                                let empty = sObj["empty"] as? Bool ?? true
                                let text = empty ? L10n.format("空栏位 #{0}", idx + 1) : "#\(idx + 1)  \(sObj["displayName"] as? String ?? "")"
                                let isSel = (idx == selSlot)
                                Button {
                                    withAnimation(.easeInOut(duration: 0.10)) {
                                        sendFolderCmd(["kind": kind, "op": "select_slot", "index": isSel ? -1 : idx])
                                    }
                                } label: {
                                    Text(text)
                                        .font(.system(size: 13, weight: (!empty || isSel) ? .bold : .regular))
                                        .foregroundStyle(empty ? UuColors.textMutedDark : .white)
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.8)
                                        .padding(.horizontal, 8)
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 54)
                                        .background(
                                            RoundedRectangle(cornerRadius: 10)
                                                .fill(empty ? Color.white.opacity(0.08) : (isSel ? UuColors.brandBlue : UuColors.keycapBg))
                                                .overlay(
                                                    RoundedRectangle(cornerRadius: 10)
                                                        .strokeBorder(
                                                            isSel ? UuColors.selectedBorderBlue : UuColors.dividerDark,
                                                            style: StrokeStyle(lineWidth: isSel ? 2 : 1, dash: empty ? [5, 3] : [])
                                                        )
                                                )
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, 12)
                    }
                }
                .padding(.top, safeTopPad)
                .padding(.bottom, safeBottomPad)
                .padding(.leading, safeLeadPad)
                .padding(.trailing, safeTrailPad)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(LGAuroraBackground(preset: .substageIndigo))
                .confirmationDialog("选择放入此栏位的按键", isPresented: $showFolderSlotKeyPicker) {
                    ForEach(["1", "2", "3", "4", "5", "6", "Q", "E", "R", "F", "G", "C", "V", "Tab", "Space", "F1", "F2"], id: \.self) { k in
                        Button(k) {
                            let child = makeDefaultWidget(type: "single_key", label: k, disp: k, desc: "")
                            upsertWidget(child)
                            sendFolderCmd([
                                "kind": kind,
                                "op": "assign_key",
                                "widgetId": child["id"] as? Int ?? -1,
                                "label": k,
                                "displayName": k
                            ])
                        }
                    }
                    Button("取消", role: .cancel) {}
                }
            }
        }
    }

    // MARK: Draft Mutation Helpers

    private func firstTopLevelId(in plan: [String: Any]) -> Int {
        let arr = plan["virtual_keys"] as? [[String: Any]] ?? []
        return arr.first(where: { $0["collection_info"] == nil })?["id"] as? Int ?? -1
    }

    private func nextWidgetId() -> Int {
        let arr = draftPlan["virtual_keys"] as? [[String: Any]] ?? []
        let maxId = arr.compactMap { $0["id"] as? Int }.max() ?? 100
        return maxId + 1
    }

    private func findDraftWidget(id: Int) -> [String: Any]? {
        let arr = draftPlan["virtual_keys"] as? [[String: Any]] ?? []
        return arr.first { ($0["id"] as? Int) == id }
    }

    private func makeDefaultWidget(type: String, label: String, disp: String, desc: String) -> [String: Any] {
        [
            "id": nextWidgetId(),
            "type": type,
            "label": label,
            "display_name": disp,
            "description": desc,
            "icon": [
                "visibility": true,
                "radius": 18.0,
                "rate": 5,
                "alpha": 90,
                "position": ["layout": "global", "rel_x": 50.0, "rel_y": 50.0]
            ],
            "extra": [
                "round_part": 4,
                "zoom_factor": 2.0,
                "deadzone_percent": 0.12,
                "sensitivity": 50
            ]
        ]
    }

    private func upsertWidget(_ widget: [String: Any]) {
        guard let wid = widget["id"] as? Int else { return }
        var arr = draftPlan["virtual_keys"] as? [[String: Any]] ?? []
        if let idx = arr.firstIndex(where: { ($0["id"] as? Int) == wid }) {
            arr[idx] = widget
        } else {
            arr.append(widget)
        }
        draftPlan["virtual_keys"] = arr
        selectedWidgetId = wid
        isDirty = true
    }

    private func updateWidgetPosition(id: Int, relX: Double, relY: Double) {
        var arr = draftPlan["virtual_keys"] as? [[String: Any]] ?? []
        guard let idx = arr.firstIndex(where: { ($0["id"] as? Int) == id }) else { return }
        var w = arr[idx]
        var icon = (w["icon"] as? [String: Any]) ?? [:]
        var pos = (icon["position"] as? [String: Any]) ?? ["layout": "global"]
        pos["rel_x"] = relX
        pos["rel_y"] = relY
        icon["position"] = pos
        w["icon"] = icon
        arr[idx] = w
        draftPlan["virtual_keys"] = arr
    }

    private func setWidgetIcon(id: Int, field: String, value: Int) {
        var arr = draftPlan["virtual_keys"] as? [[String: Any]] ?? []
        guard let idx = arr.firstIndex(where: { ($0["id"] as? Int) == id }) else { return }
        var w = arr[idx]
        var icon = (w["icon"] as? [String: Any]) ?? [:]
        icon[field] = value
        w["icon"] = icon
        arr[idx] = w
        draftPlan["virtual_keys"] = arr
        isDirty = true
    }

    private func cycleSingleKeyMode(id: Int, movable: Bool, tapLock: Bool) {
        var arr = draftPlan["virtual_keys"] as? [[String: Any]] ?? []
        guard let idx = arr.firstIndex(where: { ($0["id"] as? Int) == id }) else { return }
        var w = arr[idx]
        var ex = (w["extra"] as? [String: Any]) ?? [:]
        if !movable && !tapLock {
            ex["press_can_be_dragged"] = true
            ex["press_and_lock"] = false
        } else if movable {
            ex["press_can_be_dragged"] = false
            ex["press_and_lock"] = true
        } else {
            ex["press_can_be_dragged"] = false
            ex["press_and_lock"] = false
        }
        w["extra"] = ex
        arr[idx] = w
        draftPlan["virtual_keys"] = arr
        isDirty = true
    }

    private func deleteWidget(id: Int) {
        var arr = draftPlan["virtual_keys"] as? [[String: Any]] ?? []
        arr.removeAll { ($0["id"] as? Int) == id }
        for i in arr.indices {
            if let ci = arr[i]["collection_info"] as? [String: Any], (ci["owner_id"] as? Int) == id {
                arr[i].removeValue(forKey: "collection_info")
            }
        }
        draftPlan["virtual_keys"] = arr
        selectedWidgetId = firstTopLevelId(in: draftPlan)
        isDirty = true
    }

    private func commitFolderToDraft(isWheel: Bool, editingId: Int?, slotCountN: Int, slots: [[String: Any]]) {
        let type = isWheel ? "collection_round" : "collection_table"
        let trimmed = folderTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        let title = trimmed.isEmpty ? L10n.tr(isWheel ? "轮盘夹" : "表格夹") : trimmed
        var folder = editingId.flatMap { findDraftWidget(id: $0) }
            ?? makeDefaultWidget(type: type, label: type, disp: title, desc: title)
        folder["type"] = type
        folder["display_name"] = title
        folder["description"] = title
        var ex = (folder["extra"] as? [String: Any]) ?? [:]
        ex["round_part"] = slotCountN
        folder["extra"] = ex
        upsertWidget(folder)

        guard let fid = folder["id"] as? Int else { return }
        var arr = draftPlan["virtual_keys"] as? [[String: Any]] ?? []
        for i in arr.indices {
            if let ci = arr[i]["collection_info"] as? [String: Any], (ci["owner_id"] as? Int) == fid {
                arr[i].removeValue(forKey: "collection_info")
            }
        }
        for (sIdx, sObj) in slots.enumerated() where (sObj["empty"] as? Bool) == false {
            let cid = sObj["widgetId"] as? Int ?? -1
            if let cPos = arr.firstIndex(where: { ($0["id"] as? Int) == cid }) {
                arr[cPos]["collection_info"] = ["owner_id": fid, "index": sIdx]
            }
        }
        draftPlan["virtual_keys"] = arr
        selectedWidgetId = fid
        isDirty = true
    }

    private func barBtn(_ text: String, primary: Bool) -> some View {
        Text(text)
            .font(.system(size: 12.5, weight: .bold))
            .foregroundStyle(primary ? LGColors.onPrimaryGlassButton : .white)
            .padding(.horizontal, 13)
            .frame(minHeight: 34)
            .background(primary ? UuColors.brandBlue : UuColors.cardDarkElevated,
                        in: Capsule(style: .continuous))
            .contentShape(Capsule(style: .continuous))
    }
}
