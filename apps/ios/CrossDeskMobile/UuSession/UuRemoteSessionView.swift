import GameController
import SwiftUI
import UIKit

/// M7 iOS UU Session Root Coordinator assembling all 8 strict Z-layers:
/// - L1 + L2 + L8: `UuViewportAndMouseLayer` (Zero-copy `NativeVideoView`, Multi-Touch/Pencil/Pointer, Cursor, Virtual Mouse)
/// - L3 (+ L7 VK Modals): `UuVkOverlayAndEditorsContainer` (Gaming VKWidget Runtime, Plan Library, Canvas/Macro/Folder Editors)
/// - L4 (+ L7 Shortcut Modal): `UuKeyboardAndShortcutsOverlay` (Sentinel IME Bridge, 9/5-Col Shortcuts, Docked/Floating PC Keyboards)
/// - L5 + L6: `UuNavAndControlCenterOverlay` (40pt Snap Floating Ball, Heterogeneous 4-Item Bar, Control Center Drawer)
/// - L7: `UuFileTransferModalView`, 3-Step Landscape Onboarding Guide, Manual Clipboard Modal, Privacy Screen & Disconnect Overlays.
struct UuRemoteSessionView: View {
    @ObservedObject var session: RemoteSessionModel
    @Environment(\.scenePhase) private var scenePhase

    @StateObject private var prefs = UuPrefsStore()
    @StateObject private var controller = UuSessionController()

    @State private var vkModalMode: UuVkModalMode = .none
    @State private var fileTransferOpen = false
    @State private var sshFallbackEditorOpen = false
    @State private var manualClipboardOpen = false
    @State private var manualClipboardDraft = ""
    @State private var disconnectConfirmOpen = false
    @State private var onboardingOpen = false
    @State private var onboardingStep = 0

    var body: some View {
        let isPhone = UIDevice.current.userInterfaceIdiom == .phone
        GeometryReader { safeProxy in
            let safeInsets = safeProxy.safeAreaInsets
            GeometryReader { fullProxy in
                let containerSize = fullProxy.size
                let isLandscape = containerSize.width >= containerSize.height

                ZStack(alignment: .topLeading) {
                    // Layer 1 + Layer 2 + Layer 8: Video Surface, Multi-Touch/Pencil, Local Cursor & Virtual Mouse
                    let imeProxyOpen = controller.keyboardPanelVisible && controller.keyboardTabIndex == 0
                    let sessionUiBlocking = controller.controlCenterVisible || controller.keyboardPanelVisible
                        || vkModalMode != .none || fileTransferOpen || onboardingOpen
                        || controller.shortcutEditorOpen || manualClipboardOpen || disconnectConfirmOpen
                        || UuTerminalController.shared.isPresented || session.privacyScreen.unlockNotice
                        || session.windowsUnlockPrompt || session.windowsUnlockNotice != nil
                    let canCaptureHwKb = session.isConnected && !session.viewOnly && scenePhase == .active
                        && !UuTerminalController.shared.isPresented
                        && !imeProxyOpen && !controller.controlCenterVisible
                        && vkModalMode == .none && !fileTransferOpen && !onboardingOpen
                        && !controller.shortcutEditorOpen && !manualClipboardOpen && !disconnectConfirmOpen
                        && !session.windowsUnlockPrompt && session.windowsUnlockNotice == nil
                        && !session.privacyScreen.unlockNotice
                    UuViewportAndMouseLayer(
                        session: session,
                        controller: controller,
                        prefs: prefs,
                        containerSize: containerSize,
                        safeInsets: safeInsets,
                        captureHardwareKeyboard: canCaptureHwKb
                    )
                    .frame(width: containerSize.width, height: containerSize.height, alignment: .topLeading)
                    .environment(\.layoutDirection, .leftToRight)
                    .environment(\.colorScheme, .dark)
                    .onValueChange(of: sessionUiBlocking) { blocking in
                        controller.setUiBlockingForMouseLock(blocking)
                    }

                    // Waiting-for-first-frame / Resolution-matching HUD
                    if !session.hasVideoFrame || session.adjustingResolution {
                        VStack(spacing: 12) {
                            ProgressView()
                                .tint(.white)
                            Text(session.adjustingResolution
                                 ? NSLocalizedString("正在调整远端分辨率…", comment: "")
                                 : session.videoStatus)
                                .font(LGFonts.mono(13.5))
                                .monospacedDigit()
                                .foregroundStyle(.white)
                        }
                        .padding(20)
                        .background(.black.opacity(0.60), in: RoundedRectangle(cornerRadius: 14))
                        .frame(width: containerSize.width, height: containerSize.height)
                        .allowsHitTesting(false)
                    }

                    // Layer 3 (+ L7 VK Modals): Gaming VKWidget Runtime & Editors
                    UuVkOverlayAndEditorsContainer(
                        session: session,
                        controller: controller,
                        prefs: prefs,
                        modalMode: $vkModalMode,
                        containerSize: containerSize,
                        safeInsets: safeInsets
                    )
                    .frame(width: containerSize.width, height: containerSize.height, alignment: .topLeading)

                    // Layer 4 (+ L7 Shortcut Editor Modal): 3-Tab Keyboard & Shortcut System
                    UuKeyboardAndShortcutsOverlay(
                        session: session,
                        controller: controller,
                        prefs: prefs,
                        isLandscape: isLandscape,
                        containerSize: containerSize,
                        safeInsets: safeInsets
                    )
                    .frame(width: containerSize.width, height: containerSize.height, alignment: .bottom)
                    .environment(\.colorScheme, .dark)

                    // Layer 5 + Layer 6: Snap Floating Ball, Compact 5-Item Bar & Control Center Drawer
                    // Strictly hidden when any docked keyboard tab or full-screen modal is open to avoid Z-overlap!
                    let isFloatingPcKbActive = controller.keyboardPanelVisible
                        && controller.keyboardTabIndex == 2
                        && prefs.floatingPcKeyboard
                    let hideNavForDockedKb = controller.keyboardPanelVisible && !isFloatingPcKbActive
                    if vkModalMode == .none && !fileTransferOpen && !onboardingOpen
                        && !controller.shortcutEditorOpen && !hideNavForDockedKb {
                        UuNavAndControlCenterOverlay(
                            session: session,
                            controller: controller,
                            prefs: prefs,
                            isLandscape: isLandscape,
                            containerSize: containerSize,
                            safeInsets: safeInsets,
                            onRequestDisconnect: {
                                controller.onPauseOrBackground()
                                controller.keyboardPanelVisible = false
                                session.disconnectLockFailed = false
                                disconnectConfirmOpen = true
                            },
                            onOpenVkPlanLibrary: {
                                controller.keyboardPanelVisible = false
                                vkModalMode = .planLibrary
                            },
                            onOpenVkCanvasEditor: {
                                controller.keyboardPanelVisible = false
                                vkModalMode = .canvasEditor
                            },
                            onOpenFileTransfer: {
                                controller.keyboardPanelVisible = false
                                fileTransferOpen = true
                            },
                            onOpenRemoteTerminal: {
                                controller.keyboardPanelVisible = false
                                openSessionRemoteTerminal()
                            },
                            onOpenOnboardingGuide: {
                                openOnboardingGuide()
                            },
                            onOpenManualClipboard: {
                                manualClipboardDraft = UIPasteboard.general.string ?? ""
                                manualClipboardOpen = true
                            }
                        )
                        .frame(width: containerSize.width, height: containerSize.height, alignment: .topLeading)
                        .environment(\.colorScheme, .dark)
                    }

                    // Top-Left Persistent Network Status HUD Pill (asymmetric cutout aware)
                    if prefs.showNetworkHud && vkModalMode == .none && !fileTransferOpen
                        && !onboardingOpen && !controller.shortcutEditorOpen {
                        let cutout = LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 12)
                        TimelineView(.periodic(from: .now, by: 1.0)) { _ in
                            let snap = session.networkSnapshot
                            let rtt = snap.rttMilliseconds ?? 0
                            let dotColor: Color = rtt > 120 ? LGColors.coral
                                : (rtt > 60 ? LGColors.amber : LGColors.emerald)
                            LGStatusPill(
                                text: "\(RemoteNetworkSnapshot.latency(snap.rttMilliseconds)) · \(snap.framesPerSecond) FPS",
                                dotColor: dotColor,
                                compact: true,
                                overVideo: true
                            )
                        }
                        .padding(.leading, cutout.leading)
                        .padding(.top, cutout.top)
                        .environment(\.colorScheme, .dark)
                        .allowsHitTesting(false)
                    }

                    // Top Status Banners: Privacy Protection, Clipboard Auto-Sync, Mouse Resume Pill & Controller Toast
                    // Offset below NetworkStatusHUD on portrait so narrow screens never collide.
                    let bannerCutout = LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 16)
                    let hudTopOffset: CGFloat = (prefs.showNetworkHud && !isLandscape) ? 34 : 0
                    VStack(spacing: 6) {
                        topStatusBanners
                        if controller.hardwareMouseConnected && controller.smartMouseLockState == 3
                            && !controller.controlCenterVisible && !controller.keyboardPanelVisible
                            && vkModalMode == .none && !fileTransferOpen && !onboardingOpen {
                            Button {
                                controller.onVideoAreaTappedForMouseLock()
                            } label: {
                                Text("鼠标已解锁 · 点击画面恢复游戏鼠标")
                                    .font(LGFonts.micro(11.5, bold: true))
                                    .foregroundStyle(Color(red: 0.99, green: 0.90, blue: 0.54))
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(Color.black.opacity(0.72), in: Capsule())
                                    .overlay(Capsule().strokeBorder(LGColors.amber.opacity(0.45), lineWidth: 0.8))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.top, max(6, bannerCutout.top - 2) + hudTopOffset)
                    .padding(.leading, bannerCutout.leading)
                    .padding(.trailing, bannerCutout.trailing)
                    .frame(width: containerSize.width, alignment: .top)
                    .environment(\.colorScheme, .dark)

                    // Layer 7A: Full-Screen File Transfer & Remote PC Directory Browser
                    if fileTransferOpen {
                        UuFileTransferModalView(
                            session: session,
                            controller: controller,
                            containerSize: containerSize,
                            safeInsets: safeInsets,
                            onClose: { fileTransferOpen = false }
                        )
                        .frame(width: containerSize.width, height: containerSize.height)
                        .zIndex(70)
                    }

                    // Layer 7B: 3-Step Landscape Onboarding Guide
                    if onboardingOpen {
                        onboardingGuideOverlay(containerSize: containerSize, safeInsets: safeInsets)
                            .frame(width: containerSize.width, height: containerSize.height)
                            .environment(\.colorScheme, .dark)
                            .zIndex(80)
                    }

                    // Layer 7C: Privacy Screen Unlock Alert
                    if session.isConnected && session.privacyScreen.unlockNotice {
                        privacyUnlockModal(safeInsets: safeInsets)
                            .frame(width: containerSize.width, height: containerSize.height)
                            .environment(\.colorScheme, .dark)
                            .zIndex(90)
                    }

                    // Layer 7D: Disconnect Confirmation Modal
                    if disconnectConfirmOpen {
                        disconnectConfirmationModal(containerSize: containerSize, safeInsets: safeInsets)
                            .frame(width: containerSize.width, height: containerSize.height)
                            .environment(\.colorScheme, .dark)
                            .zIndex(95)
                    }
                }
                .frame(width: containerSize.width, height: containerSize.height, alignment: .topLeading)
                .onAppear {
                    controller.attach(session: session, prefs: prefs)
                    pushMetrics(size: containerSize, insets: safeInsets)
                    let pxScale = UIScreen.main.scale
                    session.updateDisplayViewport(CGSize(width: containerSize.width * pxScale,
                                                         height: containerSize.height * pxScale))
                    controller.onRemoteVideoSizeChanged(session.displayGeometrySize)
                    controller.syncRemoteCursor(session.remoteCursorPosition)
                    if !prefs.onboardingSeen {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            openOnboardingGuide()
                        }
                    } else {
                        AppOrientation.setSessionOrientation(session.preferences.orientation)
                    }
                }
                .onDisappear {
                    controller.detach()
                }
                .onValueChange(of: session.remoteCursorPositionRevision) { _ in
                    controller.syncRemoteCursor(session.remoteCursorPosition)
                }
                .onValueChange(of: session.remoteCursorStateSnapshot.revision) { _ in
                    controller.onRemoteCursorState(session.remoteCursorStateSnapshot)
                }
                .onValueChange(of: session.supportsCursorCaptureControl) { _ in
                    controller.syncHostCapabilities()
                }
                .onValueChange(of: session.keyboardProfile) { _ in
                    controller.syncKeyboardMappingState()
                }
                .onValueChange(of: session.preferences.orientation) { orientation in
                    if !onboardingOpen {
                        AppOrientation.setSessionOrientation(orientation)
                    }
                }
                .onValueChange(of: containerSize) { newSize in
                    pushMetrics(size: newSize, insets: safeInsets)
                    let pxScale = UIScreen.main.scale
                    session.updateDisplayViewport(CGSize(width: newSize.width * pxScale,
                                                         height: newSize.height * pxScale))
                }
                .onValueChange(of: safeInsets) { newInsets in
                    pushMetrics(size: containerSize, insets: newInsets)
                }
                .onValueChange(of: session.displayGeometrySize) { newVideoSize in
                    controller.onRemoteVideoSizeChanged(newVideoSize)
                    pushMetrics(size: containerSize, insets: safeInsets)
                }
                .onValueChange(of: session.selectedDisplay) { _ in
                    controller.bridge.notifyPendingDisplayChange()
                    controller.onRemoteVideoSizeChanged(session.displayGeometrySize)
                    pushMetrics(size: containerSize, insets: safeInsets)
                }
                .onValueChange(of: session.remotePlatform) { _ in
                    controller.syncHostCapabilities()
                }
                .onValueChange(of: session.supportsRelativeMouse) { _ in
                    controller.syncHostCapabilities()
                }
                .onValueChange(of: session.supportsNativeTouch) { _ in
                    controller.syncHostCapabilities()
                }
                .onValueChange(of: session.supportsTextInput) { _ in
                    controller.syncHostCapabilities()
                }
                .onValueChange(of: session.viewOnly) { vo in
                    if vo {
                        controller.keyboardPanelVisible = false
                    }
                    controller.syncSettingsFromPrefs()
                }
                .onValueChange(of: session.privacyScreen.unlockNotice) { unlocked in
                    if unlocked {
                        controller.onPauseOrBackground()
                        controller.keyboardPanelVisible = false
                        controller.controlCenterVisible = false
                    }
                }
                .onValueChange(of: scenePhase) { phase in
                    if phase == .active {
                        session.syncLocalClipboardOnForegroundIfNeeded()
                    } else {
                        session.cancelTextFocus()
                        controller.onPauseOrBackground()
                        if phase == .background {
                            controller.keyboardPanelVisible = false
                        }
                    }
                }
                .onValueChange(of: controller.keyboardPanelVisible) { _ in
                    session.cancelTextFocus()
                }
                .onReceive(session.editableFieldTapped) { _ in
                    guard scenePhase == .active, !prefs.keymappingEnabled,
                          !controller.controlCenterVisible, vkModalMode == .none,
                          !fileTransferOpen, !onboardingOpen, !controller.shortcutEditorOpen,
                          !manualClipboardOpen, !disconnectConfirmOpen,
                          !session.pictureInPicture.isRendering, !session.pictureInPicture.isPaused,
                          !session.privacyScreen.unlockNotice, !session.windowsUnlockPrompt,
                          !UuTerminalController.shared.isPresented,
                          !controller.keyboardPanelVisible, GCKeyboard.coalesced == nil else { return }
                    controller.keyboardTabIndex = 0
                    controller.keyboardPanelVisible = true
                }
                .onValueChange(of: session.latestClipboardToast) { toast in
                    guard toast != nil else { return }
                    DispatchQueue.main.asyncAfter(deadline: .now() + 3.5) {
                        if session.latestClipboardToast == toast {
                            session.latestClipboardToast = nil
                        }
                    }
                }
            }
            .ignoresSafeArea(.all)
        }
        .background(Color.black.ignoresSafeArea())
        .ignoresSafeArea(.keyboard)
        .statusBarHidden(isPhone)
        .persistentSystemOverlays(isPhone ? .hidden : .automatic)
        .sheet(isPresented: $manualClipboardOpen) {
            manualClipboardSheet
        }
        .sheet(isPresented: $sshFallbackEditorOpen) {
            let remoteId = session.currentRemoteID
            SshHostEditorSheet(
                existing: SshHostStore.shared.fallbackConfig(forDeviceID: remoteId),
                linkedDeviceID: remoteId.isEmpty ? nil : remoteId,
                linkedDeviceName: session.currentHostDisplayName.isEmpty ? remoteId : session.currentHostDisplayName
            ) { saved in
                UuTerminalController.shared.openSshHost(saved)
            }
        }
        .sheet(isPresented: Binding(
            get: { session.windowsUnlockPrompt },
            set: { if !$0 && session.windowsUnlockPrompt { session.cancelWindowsUnlock() } }
        )) {
            WindowsUnlockSheet(session: session)
        }
        .onValueChange(of: session.windowsUnlockPrompt) { visible in
            if visible {
                controller.onPauseOrBackground()
                controller.keyboardPanelVisible = false
                controller.controlCenterVisible = false
            }
        }
        .alert(NSLocalizedString("解锁", comment: ""), isPresented: Binding(
            get: { session.windowsUnlockNotice != nil },
            set: { if !$0 { session.windowsUnlockNotice = nil } }
        )) {
            Button(NSLocalizedString("确认", comment: ""), role: .cancel) {
                session.windowsUnlockNotice = nil
            }
        } message: {
            Text(session.windowsUnlockNotice ?? "")
        }
        .alert(NSLocalizedString("升级提示", comment: ""), isPresented: Binding(
            get: { !session.privacyScreen.unlockNotice && !session.windowsUnlockPrompt && session.windowsUnlockNotice == nil && session.remoteUpdateMessage != nil },
            set: { if !$0 && !session.privacyScreen.unlockNotice { session.dismissRemoteUpdate() } }
        )) {
            Button(NSLocalizedString("知道了", comment: ""), role: .cancel) {
                session.dismissRemoteUpdate()
            }
        } message: {
            Text(session.remoteUpdateMessage ?? "")
        }
    }

    private func pushMetrics(size: CGSize, insets: EdgeInsets) {
        guard size.width > 0, size.height > 0 else { return }
        controller.updateContainerMetrics(
            size: size,
            safeInsets: insets,
            remoteSize: session.displayGeometrySize,
            keyboardTopPt: nil
        )
    }

    private func openSessionRemoteTerminal() {
        let term = UuTerminalController.shared
        if session.supportsRemoteTerminal && !session.viewOnly {
            if let existingP2p = term.tabs.first(where: { $0.isP2p && !$0.isExited && !$0.isError }) {
                term.activeTabId = existingP2p.tabId
                term.isPresented = true
            } else {
                let title = session.currentHostDisplayName.isEmpty ? L10n.tr("远程终端") : session.currentHostDisplayName
                term.openP2pTerminal(title: title, persistent: true)
            }
            return
        }
        if let fallback = SshHostStore.shared.fallbackConfig(forDeviceID: session.currentRemoteID) {
            term.openSshHost(fallback)
        } else if !term.tabs.isEmpty {
            term.isPresented = true
        } else {
            if session.viewOnly {
                controller.showToast(L10n.tr("仅观看模式暂不支持免 SSH 终端，请配置 SSH 通道或关闭仅观看"))
            }
            sshFallbackEditorOpen = true
        }
    }

    // MARK: - Top Status, Privacy & Clipboard Auto-Sync Banners

    private var topStatusBanners: some View {
        VStack(spacing: 6) {
            if session.viewOnly {
                HStack(spacing: 7) {
                    UuIconView(name: "uu_ic_view_only", size: 14, tint: LGColors.blue)
                    Text(NSLocalizedString("当前处于仅观看模式", comment: ""))
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(.white)
                        .lgGlassTextShadow()
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(LGCapsuleGlassBackground(feather: .dock, accentTint: LGColors.blue))
                .environment(\.colorScheme, .dark)
            }

            // Privacy Screen Active / Pending Pill
            if session.privacyScreen.active || session.privacyScreen.pending {
                HStack(spacing: 8) {
                    UuIconView(name: "uu_ic_safety", size: 15, tint: LGColors.amber)
                    Text(L10n.tr(session.privacyScreen.pending ? "正在切换隐私屏状态…" : "被控端隐私屏保护中"))
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(LGColors.inkPrimary)
                        .lgGlassTextShadow()
                    if session.privacyScreen.active && !session.privacyScreen.pending && !session.viewOnly {
                        Button {
                            session.togglePrivacyScreen()
                        } label: {
                            Text("退出隐私屏")
                                .font(.system(size: 11, weight: .semibold))
                        }
                        .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                        .frame(height: 26)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(LGCapsuleGlassBackground(feather: .dock, accentTint: LGColors.amber))
            }

            // Privacy Screen Warning Banner
            if !session.visiblePrivacyWarning.isEmpty {
                HStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.system(size: 13))
                        .foregroundStyle(LGColors.amber)
                    Text(session.visiblePrivacyWarning)
                        .font(.system(size: 12))
                        .foregroundStyle(LGColors.inkPrimary)
                        .lineLimit(2)
                    Button {
                        session.dismissPrivacyWarning()
                    } label: {
                        UuIconView(name: "uu_ic_close", size: 13, tint: UuColors.textSecondaryDark)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(LGCapsuleGlassBackground(feather: .dock, accentTint: LGColors.amber))
            }

            // Clipboard Auto-Sync Toast Banner with "不再提示"
            if let clipToast = session.latestClipboardToast, !session.suppressClipboardToast {
                HStack(spacing: 8) {
                    UuIconView(name: "uu_ic_clipboard", size: 14, tint: LGColors.blue)
                    Text(clipToast)
                        .font(.system(size: 12))
                        .foregroundStyle(LGColors.inkPrimary)
                        .lgGlassTextShadow()
                    Button {
                        session.suppressClipboardToast = true
                        session.latestClipboardToast = nil
                    } label: {
                        Text("不再提示")
                            .font(.system(size: 11.5, weight: .bold))
                            .foregroundStyle(LGColors.blue)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(LGCapsuleGlassBackground(feather: .dock, accentTint: LGColors.blue))
            }

            // Transient Controller Toast Pill
            if let toast = controller.toastMessage {
                Text(toast)
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundStyle(LGColors.inkPrimary)
                    .lgGlassTextShadow()
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(LGCapsuleGlassBackground(feather: .dock))
                    .allowsHitTesting(false)
            }
        }
        .padding(.top, 10)
    }

    // MARK: - Manual Clipboard Sheet

    private var manualClipboardSheet: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 12) {
                Toggle(NSLocalizedString("双向自动同步文本剪贴板", comment: ""),
                       isOn: Binding(get: { session.clipboardSyncEnabled }, set: session.setClipboardSync))
                    .disabled(session.viewOnly)
                Text(NSLocalizedString("仅本次会话。返回前台时会发送新复制的文本。远端复制的文本会覆盖本机剪贴板。", comment: ""))
                    .font(.system(size: 11.5))
                    .foregroundStyle(.secondary)

                Text(NSLocalizedString("要发送到远端的文本", comment: ""))
                    .font(.system(size: 13))
                    .foregroundStyle(.secondary)

                TextEditor(text: $manualClipboardDraft)
                    .font(.system(size: 14))
                    .frame(minHeight: 130)
                    .padding(6)
                    .overlay(
                        RoundedRectangle(cornerRadius: 10)
                            .stroke(Color.secondary.opacity(0.3), lineWidth: 1)
                    )

                HStack(spacing: 10) {
                    Button(NSLocalizedString("从本机粘贴", comment: "")) {
                        if let text = session.localClipboardText() {
                            manualClipboardDraft = text
                        }
                    }
                    .buttonStyle(.bordered)
                    .frame(maxWidth: .infinity)
                    .disabled(session.viewOnly)

                    Button(NSLocalizedString("发送文本", comment: "")) {
                        session.sendClipboard(manualClipboardDraft)
                    }
                    .buttonStyle(.borderedProminent)
                    .frame(maxWidth: .infinity)
                    .disabled(session.viewOnly)
                }

                HStack(spacing: 10) {
                    Button(NSLocalizedString("粘贴到远端", comment: "")) {
                        let modifier: UInt = session.remotePlatform == .macos ? 0x5B : 0x11
                        session.sendKeyChord(86, modifiers: [modifier])
                    }
                    .buttonStyle(.bordered)
                    .frame(maxWidth: .infinity)
                    .disabled(session.viewOnly)

                    Button(NSLocalizedString("复制到本机", comment: "")) {
                        if session.receivedClipboard.isEmpty {
                            controller.showToast(NSLocalizedString("尚未收到远端文本", comment: ""))
                        } else {
                            session.copyReceivedClipboard()
                        }
                    }
                    .buttonStyle(.bordered)
                    .frame(maxWidth: .infinity)
                    .disabled(session.viewOnly)
                }

                if !session.clipboardStatus.isEmpty {
                    Text(session.clipboardStatus)
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }

                Spacer()
            }
            .padding(16)
            .navigationTitle(NSLocalizedString("剪贴板", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("关闭", comment: "")) { manualClipboardOpen = false }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    // MARK: - 3-Step Landscape Onboarding Guide

    private func openOnboardingGuide() {
        onboardingStep = 0
        onboardingOpen = true
        AppOrientation.forceSessionOrientation(.landscape)
    }

    private func closeOnboardingGuide() {
        onboardingOpen = false
        prefs.onboardingSeen = true
        AppOrientation.setSessionOrientation(session.preferences.orientation)
    }

    private func onboardingGuideOverlay(containerSize: CGSize, safeInsets: EdgeInsets) -> some View {
        let cutout = LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 16)
        let usableW = max(280, containerSize.width - cutout.leading - cutout.trailing)
        let titles = [
            L10n.tr("1 / 3  屏幕触控与双指无极缩放"),
            L10n.tr("2 / 3  五项导航栏、控制中心与悬浮球"),
            L10n.tr("3 / 3  三栏键盘、游戏虚拟按键与文件互传")
        ]
        let descriptions = [
            L10n.tr("• 单指轻点即左键点击，单指长按 300ms 拖动窗口（可在高级选项切换为长按右键）。\n• 双指轻点触发右键；双指捏合支持 1.0x–6.0x 画面缩放（不放大本机操控按钮）；双指同步滑动执行滚轮或平移画面。"),
            L10n.tr("• 横屏左侧 / 竖屏底部提供「操作、鼠标、键盘、桌面、窗口」五项精简高频入口，横屏右侧提供滚轮与鼠标快捷外设条。\n• 点击「操作」可切换屏幕触控、鼠标指针或游戏按键映射；点击收起即化为边缘自动半隐悬浮球。"),
            L10n.tr("• 键盘面板内置「输入法、可自定义 1-4 键组合快捷键、双页/悬浮电脑全键盘」。\n• 支持完整游戏虚拟按键方案（8向轮盘、连招宏与轮盘/列表收纳夹）及双向文件传输与远程电脑目录浏览下载。")
        ]
        let icons = [
            "uu_ic_touch_mode",
            "uu_ic_operations",
            "uu_ic_keymapping"
        ]

        return ZStack {
            Color.black.opacity(0.75)
                .ignoresSafeArea()

            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                            .fill(LGColors.blue.opacity(0.20))
                            .overlay(RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous).strokeBorder(LGColors.blue.opacity(0.45), lineWidth: 0.7))
                        UuIconView(name: icons[onboardingStep], size: 20, tint: LGColors.blue)
                    }
                    .frame(width: 36, height: 36)

                    Text(titles[onboardingStep])
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(LGColors.inkPrimary)
                    Spacer()
                    Button {
                        closeOnboardingGuide()
                    } label: {
                        Text("跳过指南")
                            .font(.system(size: 12.5, weight: .medium))
                            .foregroundStyle(LGColors.inkSecondary)
                    }
                    .buttonStyle(.plain)
                }

                LGInsetCard(cornerRadius: LGRadius.lg, padding: 14) {
                    Text(descriptions[onboardingStep])
                        .font(.system(size: 13.5))
                        .lineSpacing(4)
                        .foregroundStyle(LGColors.inkPrimary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }

                HStack(spacing: 10) {
                    HStack(spacing: 6) {
                        ForEach(0..<3, id: \.self) { idx in
                            Capsule()
                                .fill(idx == onboardingStep ? LGColors.blue : Color.white.opacity(0.28))
                                .frame(width: idx == onboardingStep ? 18 : 7, height: 7)
                        }
                    }

                    Spacer()

                    LGGlassGroup(spacing: 10) {
                        HStack(spacing: 10) {
                            if onboardingStep > 0 {
                                Button("上一步") {
                                    onboardingStep = max(0, onboardingStep - 1)
                                }
                                .buttonStyle(LGSecondaryGlassButtonStyle(compact: true))
                            }

                            let isLast = (onboardingStep == 2)
                            Button(L10n.tr(isLast ? "开始远控" : "下一步")) {
                                if isLast {
                                    closeOnboardingGuide()
                                } else {
                                    onboardingStep += 1
                                }
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                        }
                    }
                }
            }
            .padding(22)
            .frame(width: min(520, usableW))
            .background {
                ZStack {
                    LGAuroraBackground(preset: .brandBlue)
                    LGRoundedGlassBackground(cornerRadius: LGRadius.xxl, feather: .heroCard, accentGlow: LGColors.blue)
                }
                .clipShape(RoundedRectangle(cornerRadius: LGRadius.xxl, style: .continuous))
            }
            .padding(.top, cutout.top)
            .padding(.bottom, cutout.bottom)
            .padding(.leading, cutout.leading)
            .padding(.trailing, cutout.trailing)
        }
    }

    // MARK: - Privacy Screen Unlock & Disconnect Modals

    private func privacyUnlockModal(safeInsets: EdgeInsets) -> some View {
        ZStack {
            Color.black.opacity(0.58).ignoresSafeArea()
            VStack(alignment: .leading, spacing: 14) {
                Text(NSLocalizedString("隐私屏已被解锁", comment: ""))
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(LGColors.inkPrimary)
                Text(NSLocalizedString("被控端已通过组合键解除隐私屏。点击“锁定”将重新开启隐私屏，并禁止本机使用组合键解锁。", comment: ""))
                    .font(.system(size: 13.5))
                    .foregroundStyle(LGColors.inkSecondary)
                let feedback = session.privacyScreen.feedback(at: session.privacyClock)
                if !feedback.isEmpty {
                    Text(feedback)
                        .font(.caption)
                        .foregroundStyle(LGColors.amber)
                }

                LGGlassGroup(spacing: 10) {
                    HStack(spacing: 10) {
                        Button {
                            session.privacyScreen.unlockNotice = false
                        } label: {
                            Text(NSLocalizedString("确认", comment: "")).frame(maxWidth: .infinity)
                        }
                        .buttonStyle(LGSecondaryGlassButtonStyle())

                        Button {
                            session.lockPrivacyScreen()
                        } label: {
                            Text(NSLocalizedString("锁定", comment: "")).frame(maxWidth: .infinity)
                        }
                        .buttonStyle(LGPrimaryGlassButtonStyle())
                        .disabled(session.viewOnly || !session.privacyScreen.canLock(at: session.privacyClock))
                    }
                }
            }
            .padding(22)
            .frame(maxWidth: 380)
            .background {
                ZStack {
                    LGAuroraBackground(preset: .warningAmber)
                    LGRoundedGlassBackground(cornerRadius: LGRadius.xxl, feather: .heroCard, accentGlow: LGColors.amber)
                }
                .clipShape(RoundedRectangle(cornerRadius: LGRadius.xxl, style: .continuous))
            }
            .padding(.top, max(16, safeInsets.top + 4))
            .padding(.bottom, max(16, safeInsets.bottom + 4))
            .padding(.leading, max(16, safeInsets.leading + 4))
            .padding(.trailing, max(16, safeInsets.trailing + 4))
        }
    }

    private var disconnectSubtitle: String {
        if session.disconnectLockRequest != 0 { return L10n.tr("正在请求锁屏…") }
        if session.disconnectLockFailed { return L10n.tr("锁屏未成功，请手动锁屏后再断开连接。") }
        if session.lockOnDisconnect == true { return L10n.tr("所有控制端断开后自动锁屏") }
        let canLock = !session.viewOnly && (session.lockOnDisconnect == false || (prefs.lockOnDisconnect && session.lockOnDisconnect == nil))
        if canLock && session.otherControllersConnected {
            return L10n.tr("其他控制端正在使用此设备")
        }
        if prefs.lockOnDisconnect && canLock {
            return L10n.tr("已开启“远程结束后锁屏”，断开前将锁定被控端")
        }
        return L10n.tr("断开后将返回首页")
    }

    private func triggerPreferredDisconnectLock() {
        if session.lockOnDisconnect == false {
            session.requestDisconnectLock()
        } else if session.lockOnDisconnect == nil && !session.viewOnly && !session.otherControllersConnected {
            controller.triggerSystemAction(UuSessionController.sysLockWorkstation)
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.18) {
                disconnectConfirmOpen = false
                session.disconnect()
            }
        } else {
            disconnectConfirmOpen = false
            session.disconnect()
        }
    }

    private func disconnectConfirmationModal(containerSize: CGSize, safeInsets: EdgeInsets) -> some View {
        let pending = (session.disconnectLockRequest != 0)
        let manualLock = !session.viewOnly && (session.lockOnDisconnect == false || (prefs.lockOnDisconnect && session.lockOnDisconnect == nil))
        let preferLockFirst = prefs.lockOnDisconnect && manualLock && session.lockOnDisconnect != true && !session.otherControllersConnected
        let cutout = LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 18)
        let usableW = max(260, containerSize.width - cutout.leading - cutout.trailing)
        return ZStack {
            Color.black.opacity(0.56)
                .ignoresSafeArea()
                .onTapGesture {
                    if !pending { disconnectConfirmOpen = false }
                }

            VStack(spacing: 12) {
                VStack(spacing: 6) {
                    Text("断开远程连接？")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(LGColors.inkPrimary)
                    Text(disconnectSubtitle)
                        .font(.system(size: 13))
                        .foregroundStyle(LGColors.inkSecondary)
                        .multilineTextAlignment(.center)
                }
                .padding(.bottom, 4)

                LGGlassGroup(spacing: 10) {
                    VStack(spacing: 10) {
                        if preferLockFirst {
                            Button {
                                triggerPreferredDisconnectLock()
                            } label: {
                                Text("锁屏并断开").frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle())
                            .disabled(session.otherControllersConnected)

                            Button {
                                disconnectConfirmOpen = false
                                session.disconnect()
                            } label: {
                                Text("仅断开连接").frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGSecondaryGlassButtonStyle(accent: LGColors.coral))
                        } else {
                            Button {
                                disconnectConfirmOpen = false
                                session.disconnect()
                            } label: {
                                Text("断开连接").frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGSecondaryGlassButtonStyle(accent: LGColors.coral))

                            if manualLock {
                                Button {
                                    triggerPreferredDisconnectLock()
                                } label: {
                                    Text("锁屏并断开").frame(maxWidth: .infinity)
                                }
                                .buttonStyle(LGSecondaryGlassButtonStyle(accent: LGColors.blue))
                                .disabled(session.otherControllersConnected)
                            }
                        }

                        Button {
                            disconnectConfirmOpen = false
                        } label: {
                            Text("取消").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(LGSecondaryGlassButtonStyle())
                    }
                }
            }
            .padding(20)
            .disabled(pending)
            .frame(width: min(332, usableW))
            .background {
                ZStack {
                    LGAuroraBackground(preset: .warningAmber)
                    LGRoundedGlassBackground(cornerRadius: LGRadius.xxl, feather: .heroCard, accentGlow: LGColors.amber)
                }
                .clipShape(RoundedRectangle(cornerRadius: LGRadius.xxl, style: .continuous))
            }
            .padding(.top, cutout.top)
            .padding(.bottom, cutout.bottom)
            .padding(.leading, cutout.leading)
            .padding(.trailing, cutout.trailing)
        }
    }
}
