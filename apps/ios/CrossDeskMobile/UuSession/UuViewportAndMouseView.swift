import SwiftUI
import UIKit

/// M3 Layer 1 + Layer 2 + Layer 8 Viewport, Multi-Touch Capture, Local Cursor, and UU Virtual Mouse Panel on iOS.
struct UuViewportAndMouseLayer: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject var controller: UuSessionController
    @ObservedObject var prefs: UuPrefsStore
    @StateObject private var shortcutStore = RemoteShortcutStore()
    let containerSize: CGSize
    let safeInsets: EdgeInsets
    let captureHardwareKeyboard: Bool

    var body: some View {
        let vp = controller.viewport
        ZStack(alignment: .topLeading) {
            // Layer 1: Zero-copy VideoToolbox -> AVSampleBufferDisplayLayer strictly at C++ viewport rect.
            // Rendered inside an .overlay(alignment: .topLeading) so zoomed frame widths NEVER expand
            // the parent ZStack or introduce SwiftUI center-alignment horizontal offset drift!
            Color.black
                .frame(width: containerSize.width, height: containerSize.height)
                .overlay(alignment: .topLeading) {
                    NativeVideoView(
                        frames: session.videoFrames,
                        onFrameSubmitted: session.recordVideoFrameSubmission,
                        pictureInPicture: session.pictureInPicture
                    )
                    .frame(width: max(1, vp.frameWidth), height: max(1, vp.frameHeight))
                    .offset(x: vp.frameLeft, y: vp.frameTop)
                    .allowsHitTesting(false)
                    .transaction { transaction in
                        transaction.animation = nil
                        transaction.disablesAnimations = true
                    }
                }
                .clipped()

            // Layer 2a: Multi-pointer UITouch + Apple Pencil + Trackpad Scroll UIView
            UuMultiTouchCaptureRepresentable(
                session: session,
                controller: controller,
                captureHardwareKeyboard: captureHardwareKeyboard,
                onPencilDoubleTap: {
                    if let shortcut = shortcutStore.pencilDoubleTap {
                        session.sendShortcut(shortcut)
                    }
                }
            )
            .frame(width: containerSize.width, height: containerSize.height)

            // Layer 2b: Local Cursor Overlay (never scaled with video zoom, exact screen coordinates!)
            if shouldShowLocalCursor {
                Color.clear
                    .frame(width: containerSize.width, height: containerSize.height)
                    .overlay(alignment: .topLeading) {
                        UuLocalCursorView(
                            cursorX: vp.cursorX,
                            cursorY: vp.cursorY,
                            visualOffset: session.remoteCursorVisualOffset,
                            shape: session.remoteCursorShape,
                            bitmap: session.remoteCursorBitmap
                        )
                    }
                    .allowsHitTesting(false)
            }

            // Layer 2c: Draggable & Collapsible UU Virtual Mouse Panel (yields when keyboard open)
            if prefs.virtualMouseVisible && !session.viewOnly && !controller.keyboardPanelVisible {
                UuVirtualMousePanelView(
                    controller: controller,
                    prefs: prefs,
                    safeInsets: safeInsets
                )
            }
        }
        .frame(width: containerSize.width, height: containerSize.height, alignment: .topLeading)
        .clipped()
    }

    private var shouldShowLocalCursor: Bool {
        guard session.hasVideoFrame,
              session.remoteCursorShape != 1,
              controller.viewport.cursorVisible,
              !(controller.physicalPointerLocked && session.supportsCursorCaptureControl) else {
            return false
        }
        if session.viewOnly {
            return session.remoteCursorPosition != nil
        }
        let mode = controller.bridge.controlMode()
        return mode == UuSessionController.modeNormalPointer
            || mode == UuSessionController.modeNormalTouch
            || prefs.virtualMouseVisible
            || controller.hardwareMouseConnected
    }
}

private struct UuLocalCursorView: View {
    let cursorX: CGFloat
    let cursorY: CGFloat
    let visualOffset: CGPoint
    let shape: Int
    let bitmap: RemoteCursorBitmap?

    var body: some View {
        let offset = bitmap.map {
            CGPoint(x: $0.image.size.width / 2 - $0.hotspot.x,
                    y: $0.image.size.height / 2 - $0.hotspot.y)
        } ?? RemoteCursorGlyph.hotspotOffset(for: shape)

        Group {
            if let bitmap {
                bitmap
            } else {
                RemoteCursorGlyph(shape: shape)
            }
        }
        .position(x: cursorX + offset.x + visualOffset.x, y: cursorY + offset.y + visualOffset.y)
    }
}

private struct UuMultiTouchCaptureRepresentable: UIViewRepresentable {
    let session: RemoteSessionModel
    let controller: UuSessionController
    let captureHardwareKeyboard: Bool
    let onPencilDoubleTap: () -> Void

    func makeUIView(context: Context) -> UuMultiTouchUIView {
        let v = UuMultiTouchUIView()
        v.session = session
        v.controller = controller
        v.onPencilDoubleTap = onPencilDoubleTap
        v.setCaptureHardwareKeyboard(captureHardwareKeyboard)
        return v
    }

    func updateUIView(_ uiView: UuMultiTouchUIView, context: Context) {
        uiView.session = session
        uiView.controller = controller
        uiView.onPencilDoubleTap = onPencilDoubleTap
        uiView.setCaptureHardwareKeyboard(captureHardwareKeyboard)
    }
}

final class UuMultiTouchUIView: UIView, UIPointerInteractionDelegate, UIPencilInteractionDelegate {
    weak var session: RemoteSessionModel?
    weak var controller: UuSessionController?
    var onPencilDoubleTap: (() -> Void)?
    private var captureHardwareKeyboard = false

    override var canBecomeFirstResponder: Bool { captureHardwareKeyboard }

    func setCaptureHardwareKeyboard(_ enabled: Bool) {
        guard captureHardwareKeyboard != enabled else { return }
        captureHardwareKeyboard = enabled
        if !enabled {
            controller?.physicalKeyboard.releaseAll()
        }
        DispatchQueue.main.async { [weak self] in
            guard let self, let window = self.window else { return }
            if self.captureHardwareKeyboard && window.isKeyWindow {
                if !self.isFirstResponder { self.becomeFirstResponder() }
            } else if self.isFirstResponder {
                _ = self.resignFirstResponder()
            }
        }
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil && captureHardwareKeyboard {
            DispatchQueue.main.async { [weak self] in
                guard let self, self.captureHardwareKeyboard, self.window?.isKeyWindow == true,
                      !self.isFirstResponder else { return }
                self.becomeFirstResponder()
            }
        }
    }

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        guard captureHardwareKeyboard, isFirstResponder, window?.isKeyWindow == true,
              let controller else {
            super.pressesBegan(presses, with: event)
            return
        }
        let remaining = controller.handleHardwarePresses(presses, down: true)
        if !remaining.isEmpty { super.pressesBegan(remaining, with: event) }
    }

    override func pressesEnded(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        guard let controller else {
            super.pressesEnded(presses, with: event)
            return
        }
        let remaining = controller.handleHardwarePresses(presses, down: false)
        if !remaining.isEmpty { super.pressesEnded(remaining, with: event) }
    }

    override func pressesCancelled(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        guard let controller else {
            super.pressesCancelled(presses, with: event)
            return
        }
        let remaining = controller.handleHardwarePresses(presses, down: false)
        if !remaining.isEmpty { super.pressesCancelled(remaining, with: event) }
    }

    private var touchIdTable: [ObjectIdentifier: Int] = [:]
    private var activeTouches: Set<UITouch> = []
    private var nextTouchId: Int = 1
    private var rejectFingersUntil: TimeInterval = 0
    private var pencilTouch: UITouch? {
        didSet {
            if oldValue != nil && pencilTouch == nil {
                rejectFingersUntil = ProcessInfo.processInfo.systemUptime + 0.3
            }
        }
    }
    private var rejectingPalm: Bool {
        pencilTouch != nil || ProcessInfo.processInfo.systemUptime < rejectFingersUntil
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        backgroundColor = .clear
        let pointer = UIPointerInteraction(delegate: self)
        addInteraction(pointer)

        if UIDevice.current.userInterfaceIdiom == .pad {
            let pencil = UIPencilInteraction()
            pencil.delegate = self
            addInteraction(pencil)
        }

        let hover = UIHoverGestureRecognizer(target: self, action: #selector(onHover(_:)))
        addGestureRecognizer(hover)

        for mask: UIScrollTypeMask in [.continuous, .discrete] {
            let panScroll = UIPanGestureRecognizer(target: self, action: #selector(onIndirectScroll(_:)))
            panScroll.allowedScrollTypesMask = mask
            panScroll.maximumNumberOfTouches = 0
            addGestureRecognizer(panScroll)
        }
    }

    func pencilInteractionDidTap(_ interaction: UIPencilInteraction) {
        triggerPencilDoubleTap()
    }

    @available(iOS 17.5, *)
    func pencilInteraction(_ interaction: UIPencilInteraction, didReceiveTap tap: UIPencilInteraction.Tap) {
        triggerPencilDoubleTap()
    }

    private func triggerPencilDoubleTap() {
        guard let session, session.supportsNativePen, !session.viewOnly,
              window?.isKeyWindow == true,
              UIPencilInteraction.preferredTapAction != .ignore else { return }
        onPencilDoubleTap?()
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func pointerInteraction(_ interaction: UIPointerInteraction, styleFor region: UIPointerRegion) -> UIPointerStyle? {
        guard let session, !session.viewOnly else { return nil }
        return UIPointerStyle.hidden()
    }

    @objc private func onHover(_ gr: UIHoverGestureRecognizer) {
        guard let controller, !controller.physicalPointerLocked,
              gr.state == .began || gr.state == .changed else { return }
        let loc = gr.location(in: self)
        let s = Float(UIScreen.main.scale)
        controller.dispatchBatch(
            controller.bridge.onPhysicalMouseKind(0, deviceId: 2, a: Float(loc.x) * s, b: Float(loc.y) * s, flag: false)
        )
    }

    private var prevScrollTranslation: CGPoint = .zero
    @objc private func onIndirectScroll(_ gr: UIPanGestureRecognizer) {
        guard let controller else { return }
        if let session, session.supportsPreciseWheel, !session.viewOnly,
           gr.allowedScrollTypesMask == .continuous {
            guard gr.state == .began || gr.state == .changed || gr.state == .ended else { return }
            let translation = gr.translation(in: self)
            let pointsPerUnit: CGFloat = 60.0 / 120.0
            let dx = Int(-translation.x / pointsPerUnit)
            let dy = Int(translation.y / pointsPerUnit)
            let vp = controller.viewport
            let u = Float(vp.cursorU)
            let v = Float(vp.cursorV)
            if dx != 0 {
                session.sendScroll(x: u, y: v, delta: RemoteScrollDelta(vertical: false, amount: dx, precise: true))
            }
            if dy != 0 {
                session.sendScroll(x: u, y: v, delta: RemoteScrollDelta(vertical: true, amount: dy, precise: true))
            }
            let remainder = CGPoint(x: translation.x + CGFloat(dx) * pointsPerUnit,
                                    y: translation.y - CGFloat(dy) * pointsPerUnit)
            gr.setTranslation(remainder, in: self)
            return
        }
        if gr.state == .began {
            prevScrollTranslation = .zero
        }
        let cur = gr.translation(in: self)
        let dx = Float((cur.x - prevScrollTranslation.x) / 24.0)
        let dy = Float((cur.y - prevScrollTranslation.y) / 24.0)
        prevScrollTranslation = cur
        if dx != 0 || dy != 0 {
            controller.dispatchBatch(
                controller.bridge.onPhysicalMouseKind(2, deviceId: 2, a: dx, b: dy, flag: false)
            )
        }
    }

    private func stableId(for touch: UITouch) -> Int {
        let key = ObjectIdentifier(touch)
        if let existing = touchIdTable[key] { return existing }
        let assigned = nextTouchId
        nextTouchId = nextTouchId >= 100_000 ? 1 : nextTouchId + 1
        touchIdTable[key] = assigned
        return assigned
    }

    private func cancelActiveFingersForPalmRejection() {
        guard !activeTouches.isEmpty else { return }
        if let first = activeTouches.first {
            let cid = stableId(for: first)
            emitTouchBatch(action: 3, changedId: cid)
        }
        activeTouches.removeAll()
        touchIdTable.removeAll()
    }

    private func emitPencilSample(_ sample: UITouch, phase: Int) {
        guard let session, let controller else { return }
        let vp = controller.viewport
        let loc = sample.preciseLocation(in: self)
        let u = Float(min(max((loc.x - vp.frameLeft) / max(1, vp.frameWidth), 0), 1))
        let v = Float(min(max((loc.y - vp.frameTop) / max(1, vp.frameHeight), 0), 1))
        if session.supportsNativePen {
            let pressure: Float = phase == 2 ? 0 : (sample.maximumPossibleForce > 0
                ? Float(min(max(sample.force / sample.maximumPossibleForce, 0), 1)) : 0.5)
            let axis = sample.azimuthUnitVector(in: self)
            let r = cos(sample.altitudeAngle)
            let h = sin(sample.altitudeAngle)
            let tiltX = Int((atan2(axis.dx * r, h) * 180.0 / .pi).rounded())
            let tiltY = Int((atan2(axis.dy * r, h) * 180.0 / .pi).rounded())
            session.bridge.sendTouch(contacts: [[
                0, NSNumber(value: phase), NSNumber(value: u), NSNumber(value: v),
                NSNumber(value: pressure), NSNumber(value: tiltX), NSNumber(value: tiltY), 0
            ]], display: session.selectedDisplay, focusRequest: 0)
        } else {
            session.bridge.sendPointer(x: u, y: v, action: .move, focusRequest: 0)
            if phase == 0 { session.bridge.sendPointer(x: u, y: v, action: .leftDown, focusRequest: 0) }
            else if phase == 2 { session.bridge.sendPointer(x: u, y: v, action: .leftUp, focusRequest: 0) }
        }
    }

    private func handlePencil(_ touch: UITouch, event: UIEvent?, phase: Int) -> Bool {
        guard touch.type == .pencil, let session, !session.viewOnly else { return touch.type == .pencil }
        if phase == 0 {
            guard pencilTouch == nil else { return true }
            cancelActiveFingersForPalmRejection()
            pencilTouch = touch
        }
        guard pencilTouch === touch else { return true }
        if phase == 1, let coalesced = event?.coalescedTouches(for: touch), !coalesced.isEmpty {
            for sample in coalesced { emitPencilSample(sample, phase: 1) }
        } else {
            emitPencilSample(touch, phase: phase)
        }
        if phase == 2 { pencilTouch = nil }
        return true
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        if let controller, controller.hardwareMouseConnected && controller.smartMouseLockState == 3 {
            controller.onVideoAreaTappedForMouseLock()
            return
        }
        for t in touches {
            if handlePencil(t, event: event, phase: 0) { continue }
            if rejectingPalm { continue }
            activeTouches.insert(t)
            let cid = stableId(for: t)
            emitTouchBatch(action: 0, changedId: cid)
        }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        var hasFinger = false
        var lastChanged = 0
        for t in touches {
            if handlePencil(t, event: event, phase: 1) { continue }
            if rejectingPalm { continue }
            if activeTouches.contains(t) {
                hasFinger = true
                lastChanged = stableId(for: t)
            }
        }
        if hasFinger {
            emitTouchBatch(action: 1, changedId: lastChanged)
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        for t in touches {
            if handlePencil(t, event: event, phase: 2) { continue }
            guard activeTouches.contains(t) else { continue }
            let cid = stableId(for: t)
            emitTouchBatch(action: 2, changedId: cid)
            activeTouches.remove(t)
            touchIdTable.removeValue(forKey: ObjectIdentifier(t))
        }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        var cancelledFingers: [UITouch] = []
        for t in touches {
            if t.type == .pencil {
                if pencilTouch === t {
                    pencilTouch = nil
                    session?.bridge.sendTouch(contacts: [], display: session?.selectedDisplay ?? 0, focusRequest: 0)
                }
                continue
            }
            if activeTouches.contains(t) {
                cancelledFingers.append(t)
            }
        }
        guard !cancelledFingers.isEmpty else { return }
        let remainingCount = activeTouches.count - cancelledFingers.count
        if remainingCount > 0 {
            // Partial system cancellation while another finger stays down: lift the cancelled
            // finger(s) via Up instead of CancelAll so the surviving finger can keep panning.
            for t in cancelledFingers {
                let cid = stableId(for: t)
                emitTouchBatch(action: 2, changedId: cid)
                activeTouches.remove(t)
                touchIdTable.removeValue(forKey: ObjectIdentifier(t))
            }
        } else {
            let cid = stableId(for: cancelledFingers[0])
            emitTouchBatch(action: 3, changedId: cid)
            for t in cancelledFingers {
                activeTouches.remove(t)
                touchIdTable.removeValue(forKey: ObjectIdentifier(t))
            }
        }
    }

    private func emitTouchBatch(action: Int, changedId: Int) {
        guard let controller else { return }
        var packed: [NSNumber] = []
        let ordered = Array(activeTouches.prefix(10))
        packed.reserveCapacity(ordered.count * 4)
        for t in ordered {
            let id = stableId(for: t)
            let pt = t.location(in: self)
            let p = t.maximumPossibleForce > 0 ? Float(min(max(t.force / t.maximumPossibleForce, 0), 1)) : 1.0
            packed.append(NSNumber(value: id))
            packed.append(NSNumber(value: Float(pt.x)))
            packed.append(NSNumber(value: Float(pt.y)))
            packed.append(NSNumber(value: p))
        }
        controller.onTouchEvent(action: action, changedId: changedId, packedPointsPt: packed, count: ordered.count)
    }
}

/// Layer 2c: Draggable & Collapsible UU Virtual Mouse Panel on iOS
struct UuVirtualMousePanelView: View {
    @ObservedObject var controller: UuSessionController
    @ObservedObject var prefs: UuPrefsStore
    let safeInsets: EdgeInsets

    @State private var collapsed = false
    @State private var manualPosition: CGPoint?
    @State private var dragStartPos: CGPoint?
    @State private var headerPrevTranslation: CGSize = .zero
    @State private var padPrevTranslation: CGSize = .zero
    @State private var padMoved = false
    @State private var scrollPrevY: CGFloat = 0
    @State private var heldButtons: [Bool] = [false, false, false]
    @StateObject private var wheelEdgeScroll = UuEdgeAutoScrollDriver()

    var body: some View {
        GeometryReader { geo in
            let cardW: CGFloat = 178
            let cardH: CGFloat = collapsed ? 36 : 148
            let resolvedPos = computePosition(in: geo.size, cardSize: CGSize(width: cardW, height: cardH))

            VStack(spacing: 0) {
                // Header Bar
                HStack(spacing: 6) {
                    UuIconView(name: "uu_ic_virtual_mouse", size: 14, tint: .white)
                    Text("虚拟鼠标")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(UuColors.textSecondaryDark)
                    Spacer(minLength: 4)
                    Button {
                        releaseAllButtons()
                        withAnimation(.easeInOut(duration: 0.15)) {
                            collapsed.toggle()
                        }
                    } label: {
                        UuIconView(name: "uu_ic_chevron_down", size: 15, tint: UuColors.textSecondaryDark)
                            .rotationEffect(.degrees(collapsed ? 180 : 0))
                            .frame(width: 30, height: 30)
                            .contentShape(Rectangle())
                    }
                    Button {
                        releaseAllButtons()
                        controller.setVirtualMouseVisible(false)
                    } label: {
                        UuIconView(name: "uu_ic_close", size: 14, tint: UuColors.textSecondaryDark)
                            .frame(width: 30, height: 30)
                            .contentShape(Rectangle())
                    }
                }
                .padding(.horizontal, 8)
                .frame(height: 30)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 2)
                        .onChanged { val in
                            if prefs.virtualMouseStyle == 1 {
                                let dx = val.translation.width - headerPrevTranslation.width
                                let dy = val.translation.height - headerPrevTranslation.height
                                headerPrevTranslation = val.translation
                                if dx != 0 || dy != 0 {
                                    controller.onVirtualMouseMove(dxPt: dx, dyPt: dy)
                                }
                            } else {
                                let base = dragStartPos ?? resolvedPos
                                if dragStartPos == nil { dragStartPos = resolvedPos }
                                let minX = safeInsets.leading + cardW / 2
                                let maxX = max(minX, geo.size.width - safeInsets.trailing - cardW / 2)
                                let minY = safeInsets.top + cardH / 2
                                let maxY = max(minY, geo.size.height - safeInsets.bottom - cardH / 2)
                                let nx = min(max(minX, base.x + val.translation.width), maxX)
                                let ny = min(max(minY, base.y + val.translation.height), maxY)
                                manualPosition = CGPoint(x: nx, y: ny)
                            }
                        }
                        .onEnded { _ in
                            dragStartPos = nil
                            headerPrevTranslation = .zero
                        }
                )

                if !collapsed {
                    VStack(spacing: 6) {
                        HStack(spacing: 5) {
                            // Mini Touchpad (single-layer dark inset)
                            RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                                .fill(LGColors.drawerInsetCard)
                                .overlay(
                                    RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                                        .strokeBorder(LGColors.cardSubtleStroke, lineWidth: 0.6)
                                )
                                .gesture(
                                    DragGesture(minimumDistance: 0)
                                        .onChanged { val in
                                            let dx = val.translation.width - padPrevTranslation.width
                                            let dy = val.translation.height - padPrevTranslation.height
                                            padPrevTranslation = val.translation
                                            if hypot(val.translation.width, val.translation.height) > 4 {
                                                padMoved = true
                                            }
                                            if dx != 0 || dy != 0 {
                                                controller.onVirtualMouseMove(dxPt: dx * 1.35, dyPt: dy * 1.35)
                                            }
                                        }
                                        .onEnded { _ in
                                            if !padMoved && !heldButtons[0] {
                                                controller.onVirtualMouseButton(1, isDown: true)
                                                controller.onVirtualMouseButton(1, isDown: false)
                                            }
                                            padPrevTranslation = .zero
                                            padMoved = false
                                        }
                                )

                            // Vertical Wheel Strip
                            RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                                .fill(LGColors.drawerInsetCard)
                                .frame(width: 30)
                                .overlay(
                                    VStack(spacing: 7) {
                                        ForEach(0..<5, id: \.self) { _ in
                                            Capsule()
                                                .fill(wheelEdgeScroll.activeDirection != 0
                                                      ? LGColors.blue.opacity(0.85)
                                                      : Color.white.opacity(0.35))
                                                .frame(width: 10, height: 1.5)
                                        }
                                    }
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                                        .strokeBorder(
                                            wheelEdgeScroll.activeDirection != 0
                                                ? LGColors.blue.opacity(0.65)
                                                : LGColors.cardSubtleStroke,
                                            lineWidth: wheelEdgeScroll.activeDirection != 0 ? 0.9 : 0.6
                                        )
                                )
                                .gesture(
                                    DragGesture(minimumDistance: 0)
                                        .onChanged { val in
                                            let ty = val.translation.height
                                            let dy = ty - scrollPrevY
                                            scrollPrevY = ty
                                            let stripH: CGFloat = 72
                                            let edgeDir: Int
                                            let overpullPt: CGFloat
                                            if ty <= -8 && val.location.y <= 12 {
                                                edgeDir = -1
                                                overpullPt = max(0, 12 - val.location.y)
                                            } else if ty >= 8 && val.location.y >= stripH - 12 {
                                                edgeDir = 1
                                                overpullPt = max(0, val.location.y - (stripH - 12))
                                            } else {
                                                edgeDir = 0
                                                overpullPt = 0
                                            }
                                            wheelEdgeScroll.update(
                                                direction: edgeDir,
                                                overpullPt: overpullPt,
                                                onScrollStep: { stepPt in
                                                    controller.onVirtualMouseScroll(dyPt: stepPt)
                                                }
                                            )
                                            if dy != 0 {
                                                controller.onVirtualMouseScroll(dyPt: dy)
                                            }
                                        }
                                        .onEnded { _ in
                                            wheelEdgeScroll.stop()
                                            scrollPrevY = 0
                                        }
                                )
                                .onDisappear {
                                    wheelEdgeScroll.stop()
                                }
                        }
                        .frame(height: 72)

                        // L / M / R Holdable Buttons
                        HStack(spacing: 4) {
                            holdableMouseButton(title: L10n.tr("左键"), slot: 0, ledgerCode: 1)
                            holdableMouseButton(title: L10n.tr("中键"), slot: 1, ledgerCode: 3)
                            holdableMouseButton(title: L10n.tr("右键"), slot: 2, ledgerCode: 2)
                        }
                        .frame(height: 32)
                    }
                    .padding(.horizontal, 6)
                    .padding(.bottom, 6)
                }
            }
            .frame(width: cardW)
            .background(LGRoundedGlassBackground(cornerRadius: LGRadius.xl, feather: .dock))
            .shadow(color: .black.opacity(0.38), radius: 10, y: 4)
            .position(resolvedPos)
            .onDisappear {
                releaseAllButtons()
                controller.onVirtualMouseHidden()
            }
        }
    }

    private func holdableMouseButton(title: String, slot: Int, ledgerCode: Int) -> some View {
        Text(title)
            .font(.system(size: 12, weight: .bold))
            .foregroundStyle(heldButtons[slot] ? LGColors.onPrimaryGlassButton : .white)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .fill(heldButtons[slot] ? UuColors.brandBlue : UuColors.keycapBg)
            )
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { _ in
                        if !heldButtons[slot] {
                            heldButtons[slot] = true
                            controller.onVirtualMouseButton(ledgerCode, isDown: true)
                        }
                    }
                    .onEnded { _ in
                        if heldButtons[slot] {
                            heldButtons[slot] = false
                            controller.onVirtualMouseButton(ledgerCode, isDown: false)
                        }
                    }
            )
    }

    private func releaseAllButtons() {
        let codes = [1, 3, 2]
        for i in 0..<3 where heldButtons[i] {
            heldButtons[i] = false
            controller.onVirtualMouseButton(codes[i], isDown: false)
        }
    }

    private func computePosition(in parent: CGSize, cardSize: CGSize) -> CGPoint {
        let halfW = cardSize.width / 2
        let halfH = cardSize.height / 2
        let minX = safeInsets.leading + halfW
        let maxX = max(minX, parent.width - safeInsets.trailing - halfW)
        let minY = safeInsets.top + halfH
        let maxY = max(minY, parent.height - safeInsets.bottom - halfH)
        if let manualPosition {
            return CGPoint(
                x: min(max(minX, manualPosition.x), maxX),
                y: min(max(minY, manualPosition.y), maxY)
            )
        }
        return CGPoint(
            x: min(max(minX, parent.width - safeInsets.trailing - halfW - 64), maxX),
            y: min(max(minY, parent.height - safeInsets.bottom - halfH - 56), maxY)
        )
    }
}
