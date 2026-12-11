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
    @State private var manualClipboardOpen = false
    @State private var manualClipboardDraft = ""
    @State private var disconnectConfirmOpen = false
    @State private var onboardingOpen = false
    @State private var onboardingStep = 0

    var body: some View {
        let isPhone = UIDevice.current.userInterfaceIdiom == .phone
        GeometryReader { proxy in
            let containerSize = proxy.size
            let isLandscape = containerSize.width >= containerSize.height

            ZStack(alignment: .topLeading) {
                // Layer 1 + Layer 2 + Layer 8: Video Surface, Multi-Touch/Pencil, Local Cursor & Virtual Mouse
                UuViewportAndMouseLayer(
                    session: session,
                    controller: controller,
                    prefs: prefs
                )
                .frame(width: containerSize.width, height: containerSize.height)
                .environment(\.layoutDirection, .leftToRight)

                // Waiting-for-first-frame HUD
                if !session.hasVideoFrame {
                    VStack(spacing: 12) {
                        ProgressView()
                            .tint(.white)
                        Text(session.videoStatus)
                            .font(.callout.monospacedDigit())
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
                    containerSize: containerSize
                )
                .frame(width: containerSize.width, height: containerSize.height)

                // Layer 4 (+ L7 Shortcut Editor Modal): 3-Tab Keyboard & Shortcut System
                UuKeyboardAndShortcutsOverlay(
                    session: session,
                    controller: controller,
                    prefs: prefs,
                    isLandscape: isLandscape,
                    containerSize: containerSize
                )
                .frame(width: containerSize.width, height: containerSize.height)

                // Layer 5 + Layer 6: Snap Floating Ball, Heterogeneous 4-Item Bar & Control Center Drawer
                // Strictly hidden when docked keyboard or any full-screen modal is open to avoid Z-overlap!
                let hideNavForDockedKb = controller.keyboardPanelVisible && !prefs.floatingPcKeyboard
                if vkModalMode == .none && !fileTransferOpen && !onboardingOpen
                    && !controller.shortcutEditorOpen && !hideNavForDockedKb {
                    UuNavAndControlCenterOverlay(
                        session: session,
                        controller: controller,
                        prefs: prefs,
                        isLandscape: isLandscape,
                        containerSize: containerSize,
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
                        onOpenOnboardingGuide: {
                            openOnboardingGuide()
                        },
                        onOpenManualClipboard: {
                            manualClipboardDraft = UIPasteboard.general.string ?? ""
                            manualClipboardOpen = true
                        }
                    )
                    .frame(width: containerSize.width, height: containerSize.height)
                }

                // Top-Left Persistent Network Status HUD Pill (matching UU networkStatusHint)
                if prefs.showNetworkHud && vkModalMode == .none && !fileTransferOpen
                    && !onboardingOpen && !controller.shortcutEditorOpen {
                    TimelineView(.periodic(from: .now, by: 1.0)) { _ in
                        let snap = session.networkSnapshot
                        HStack(spacing: 6) {
                            Circle()
                                .fill(Color(red: 0.30, green: 0.86, blue: 0.56))
                                .frame(width: 6, height: 6)
                            Text("\(RemoteNetworkSnapshot.latency(snap.rttMilliseconds)) · \(snap.framesPerSecond) FPS")
                                .font(.system(size: 11, weight: .semibold).monospacedDigit())
                                .foregroundStyle(.white.opacity(0.96))
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(Color.black.opacity(0.45), in: Capsule())
                        .overlay(Capsule().strokeBorder(Color.white.opacity(0.12), lineWidth: 0.5))
                    }
                    .padding(.leading, 12)
                    .padding(.top, 10)
                    .allowsHitTesting(false)
                }

                // Top Status Banners: Privacy Protection, Clipboard Auto-Sync & Controller Toast
                topStatusBanners
                    .frame(width: containerSize.width, alignment: .top)

                // Layer 7A: Full-Screen Light-Theme File Transfer & Remote PC Directory Browser
                if fileTransferOpen {
                    UuFileTransferModalView(
                        session: session,
                        controller: controller,
                        onClose: { fileTransferOpen = false }
                    )
                    .frame(width: containerSize.width, height: containerSize.height)
                    .zIndex(70)
                }

                // Layer 7B: 3-Step Landscape Onboarding Guide
                if onboardingOpen {
                    onboardingGuideOverlay(containerSize: containerSize)
                        .frame(width: containerSize.width, height: containerSize.height)
                        .zIndex(80)
                }

                // Layer 7C: Privacy Screen Unlock Alert
                if session.isConnected && session.privacyScreen.unlockNotice {
                    privacyUnlockModal
                        .frame(width: containerSize.width, height: containerSize.height)
                        .zIndex(90)
                }

                // Layer 7D: Disconnect Confirmation Modal
                if disconnectConfirmOpen {
                    disconnectConfirmationModal(containerSize: containerSize)
                        .frame(width: containerSize.width, height: containerSize.height)
                        .zIndex(95)
                }
            }
            .onAppear {
                controller.attach(session: session, prefs: prefs)
                pushMetrics(size: containerSize, insets: proxy.safeAreaInsets)
                controller.onRemoteVideoSizeChanged(session.displayGeometrySize)
                session.syncLocalClipboardOnForegroundIfNeeded()
                if !prefs.onboardingSeen {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                        openOnboardingGuide()
                    }
                }
            }
            .onDisappear {
                controller.detach()
            }
            .onValueChange(of: containerSize) { newSize in
                pushMetrics(size: newSize, insets: proxy.safeAreaInsets)
            }
            .onValueChange(of: session.displayGeometrySize) { newVideoSize in
                controller.onRemoteVideoSizeChanged(newVideoSize)
                pushMetrics(size: containerSize, insets: proxy.safeAreaInsets)
            }
            .onValueChange(of: session.selectedDisplay) { _ in
                controller.bridge.notifyPendingDisplayChange()
                controller.onRemoteVideoSizeChanged(session.displayGeometrySize)
                pushMetrics(size: containerSize, insets: proxy.safeAreaInsets)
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
                    controller.onPauseOrBackground()
                    if phase == .background {
                        controller.keyboardPanelVisible = false
                    }
                }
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
        .background(Color.black.ignoresSafeArea())
        .ignoresSafeArea(.keyboard)
        .statusBarHidden(isPhone)
        .persistentSystemOverlays(isPhone ? .hidden : .automatic)
        .sheet(isPresented: $manualClipboardOpen) {
            manualClipboardSheet
        }
        .alert(NSLocalizedString("升级提示", comment: ""), isPresented: Binding(
            get: { !session.privacyScreen.unlockNotice && session.remoteUpdateMessage != nil },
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
            keyboardTopPt: 0
        )
    }

    // MARK: - Top Status, Privacy & Clipboard Auto-Sync Banners

    private var topStatusBanners: some View {
        VStack(spacing: 6) {
            // Privacy Screen Active / Pending Pill
            if session.privacyScreen.active || session.privacyScreen.pending {
                HStack(spacing: 8) {
                    UuIconView(name: "uu_ic_safety", size: 15, tint: UuColors.selectedBorderBlue)
                    Text(session.privacyScreen.pending ? "正在切换隐私屏状态…" : "被控端隐私屏保护中")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(.white)
                    if session.privacyScreen.active && !session.privacyScreen.pending && !session.viewOnly {
                        Button {
                            session.togglePrivacyScreen()
                        } label: {
                            Text("退出隐私屏")
                                .font(.system(size: 11.5, weight: .bold))
                                .foregroundStyle(UuColors.selectedBorderBlue)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(UuColors.cardDarkElevated, in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(Color(red: 0.13, green: 0.14, blue: 0.17).opacity(0.92), in: Capsule())
                .overlay(Capsule().stroke(UuColors.brandBlue, lineWidth: 1))
            }

            // Privacy Screen Warning Banner
            if !session.visiblePrivacyWarning.isEmpty {
                HStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.system(size: 13))
                        .foregroundStyle(UuColors.warningYellowText)
                    Text(session.visiblePrivacyWarning)
                        .font(.system(size: 12))
                        .foregroundStyle(.white)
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
                .background(UuColors.warningYellowBg, in: RoundedRectangle(cornerRadius: 12))
            }

            // Clipboard Auto-Sync Toast Banner with "不再提示"
            if let clipToast = session.latestClipboardToast, !session.suppressClipboardToast {
                HStack(spacing: 8) {
                    UuIconView(name: "uu_ic_clipboard", size: 14, tint: UuColors.selectedBorderBlue)
                    Text(clipToast)
                        .font(.system(size: 12))
                        .foregroundStyle(.white)
                    Button {
                        session.suppressClipboardToast = true
                        session.latestClipboardToast = nil
                    } label: {
                        Text("不再提示")
                            .font(.system(size: 11.5, weight: .bold))
                            .foregroundStyle(UuColors.selectedBorderBlue)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(Color(red: 0.12, green: 0.13, blue: 0.17).opacity(0.94), in: Capsule())
                .overlay(Capsule().stroke(UuColors.dividerDark, lineWidth: 1))
            }

            // Transient Controller Toast Pill
            if let toast = controller.toastMessage {
                Text(toast)
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(Color.black.opacity(0.82), in: Capsule())
                    .overlay(Capsule().stroke(UuColors.dividerDark, lineWidth: 1))
                    .allowsHitTesting(false)
            }
        }
        .padding(.top, 10)
        .padding(.horizontal, 16)
    }

    // MARK: - Manual Clipboard Sheet

    private var manualClipboardSheet: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 12) {
                Text("编辑要发送到远程电脑剪贴板的文本（最大 128 KB）：")
                    .font(.system(size: 13))
                    .foregroundStyle(.secondary)

                TextEditor(text: $manualClipboardDraft)
                    .font(.system(size: 14))
                    .frame(minHeight: 150)
                    .padding(6)
                    .overlay(
                        RoundedRectangle(cornerRadius: 10)
                            .stroke(Color.secondary.opacity(0.3), lineWidth: 1)
                    )

                HStack(spacing: 10) {
                    Button("读取本机剪贴板") {
                        manualClipboardDraft = UIPasteboard.general.string ?? ""
                    }
                    .buttonStyle(.bordered)

                    Spacer()

                    Button("发送到电脑") {
                        let text = manualClipboardDraft
                        guard !text.isEmpty else {
                            controller.showToast("剪贴板文本为空")
                            return
                        }
                        guard text.lengthOfBytes(using: .utf8) <= 128 * 1024 else {
                            controller.showToast("文本超过 128 KB 限制")
                            return
                        }
                        UIPasteboard.general.string = text
                        session.sendClipboard()
                        manualClipboardOpen = false
                        controller.showToast("已发送剪贴板文本至电脑")
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(session.viewOnly)
                }
                Spacer()
            }
            .padding(16)
            .navigationTitle("剪贴板同步")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { manualClipboardOpen = false }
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
        AppOrientation.setSessionAutoRotate(session.preferences.autoRotate)
    }

    private func onboardingGuideOverlay(containerSize: CGSize) -> some View {
        let titles = [
            "1 / 3  屏幕触控与双指无极缩放",
            "2 / 3  四项导航栏、控制中心与悬浮球",
            "3 / 3  三栏键盘、游戏虚拟按键与文件互传"
        ]
        let descriptions = [
            "• 单指轻点即左键点击，单指长按 300ms 拖动窗口（可在高级选项切换为长按右键）。\n• 双指轻点触发右键；双指捏合支持 1.0x–6.0x 画面缩放（不放大本机操控按钮）；双指同步滑动执行滚轮或平移画面。",
            "• 横屏右侧 / 竖屏底部提供「操作、键盘、显示桌面、显示所有窗口」高频入口。\n• 点击「操作」可切换屏幕触控、鼠标指针、虚拟鼠标或游戏按键映射；点击收起即化为边缘自动半隐悬浮球。",
            "• 键盘面板内置「输入法、可自定义 1-4 键组合快捷键、双页/悬浮电脑全键盘」。\n• 支持完整游戏虚拟按键方案（8向轮盘、连招宏与轮盘/列表收纳夹）及双向文件传输与远程电脑目录浏览下载。"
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
                HStack(spacing: 10) {
                    UuIconView(name: icons[onboardingStep], size: 24, tint: UuColors.selectedBorderBlue)
                    Text(titles[onboardingStep])
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(.white)
                    Spacer()
                    Button {
                        closeOnboardingGuide()
                    } label: {
                        Text("跳过指南")
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundStyle(UuColors.textSecondaryDark)
                    }
                    .buttonStyle(.plain)
                }

                Divider().overlay(UuColors.dividerDark)

                Text(descriptions[onboardingStep])
                    .font(.system(size: 13.5))
                    .lineSpacing(4)
                    .foregroundStyle(.white)

                HStack(spacing: 10) {
                    HStack(spacing: 6) {
                        ForEach(0..<3, id: \.self) { idx in
                            Capsule()
                                .fill(idx == onboardingStep ? UuColors.brandBlue : Color.white.opacity(0.32))
                                .frame(width: idx == onboardingStep ? 18 : 7, height: 7)
                        }
                    }

                    Spacer()

                    if onboardingStep > 0 {
                        Button {
                            onboardingStep = max(0, onboardingStep - 1)
                        } label: {
                            Text("上一步")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 8)
                                .background(UuColors.cardDarkElevated, in: RoundedRectangle(cornerRadius: 8))
                        }
                        .buttonStyle(.plain)
                    }

                    let isLast = (onboardingStep == 2)
                    Button {
                        if isLast {
                            closeOnboardingGuide()
                        } else {
                            onboardingStep += 1
                        }
                    } label: {
                        Text(isLast ? "开始远控" : "下一步")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 8)
                            .background(UuColors.brandBlue, in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(20)
            .frame(width: min(520, max(300, containerSize.width - 40)))
            .background(UuColors.editorDarkBg, in: RoundedRectangle(cornerRadius: 16))
            .overlay(
                RoundedRectangle(cornerRadius: 16)
                    .stroke(UuColors.selectedBorderBlue, lineWidth: 1)
            )
        }
    }

    // MARK: - Privacy Screen Unlock & Disconnect Modals

    private var privacyUnlockModal: some View {
        ZStack {
            Color.black.opacity(0.55).ignoresSafeArea()
            VStack(spacing: 0) {
                VStack(alignment: .leading, spacing: 10) {
                    Text(NSLocalizedString("隐私屏已被解锁", comment: ""))
                        .font(.headline)
                    Text(NSLocalizedString("被控端已通过组合键解除隐私屏。点击“锁定”将重新开启隐私屏，并禁止本机使用组合键解锁。", comment: ""))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    let feedback = session.privacyScreen.feedback(at: session.privacyClock)
                    if !feedback.isEmpty {
                        Text(feedback)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(22)

                Divider()

                HStack(spacing: 0) {
                    Button(NSLocalizedString("确认", comment: "")) {
                        session.privacyScreen.unlockNotice = false
                    }
                    .frame(maxWidth: .infinity, minHeight: 48)

                    Divider().frame(height: 48)

                    Button(NSLocalizedString("锁定", comment: "")) {
                        session.lockPrivacyScreen()
                    }
                    .fontWeight(.semibold)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .disabled(session.viewOnly || !session.privacyScreen.canLock(at: session.privacyClock))
                }
            }
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16))
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .frame(maxWidth: 380)
            .padding(20)
        }
    }

    private var disconnectSubtitle: String {
        if session.disconnectLockRequest != 0 { return "正在请求锁屏…" }
        if session.disconnectLockFailed { return "未能确认锁屏，连接已保留。" }
        if session.lockOnDisconnect == true { return "所有控制端断开后自动锁屏" }
        if session.lockOnDisconnect == false && !session.viewOnly && session.otherControllersConnected {
            return "其他控制端正在使用此设备"
        }
        return "断开后将返回首页"
    }

    private func disconnectConfirmationModal(containerSize: CGSize) -> some View {
        let pending = (session.disconnectLockRequest != 0)
        return ZStack {
            Color.black.opacity(0.45)
                .ignoresSafeArea()
                .onTapGesture {
                    if !pending { disconnectConfirmOpen = false }
                }

            VStack(spacing: 0) {
                VStack(spacing: 6) {
                    Text("断开远程连接？")
                        .font(.system(size: 17, weight: .bold))
                        .foregroundStyle(.white)
                    Text(disconnectSubtitle)
                        .font(.system(size: 13))
                        .foregroundStyle(UuColors.textSecondaryDark)
                        .multilineTextAlignment(.center)
                }
                .padding(18)

                Divider().overlay(UuColors.dividerDark)

                Button {
                    disconnectConfirmOpen = false
                    session.disconnect()
                } label: {
                    Text("断开连接")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(UuColors.dangerRed)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if session.lockOnDisconnect == false && !session.viewOnly {
                    Divider().overlay(UuColors.dividerDark)
                    Button {
                        session.requestDisconnectLock()
                    } label: {
                        Text("锁屏并断开")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(UuColors.selectedBorderBlue)
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .disabled(session.otherControllersConnected)
                    .opacity(session.otherControllersConnected ? 0.45 : 1.0)
                }

                Divider().overlay(UuColors.dividerDark)

                Button {
                    disconnectConfirmOpen = false
                } label: {
                    Text("取消")
                        .font(.system(size: 15, weight: .medium))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
            .disabled(pending)
            .frame(width: min(320, max(240, containerSize.width - 36)))
            .background(UuColors.editorDarkBg, in: RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(UuColors.dividerDark, lineWidth: 1))
        }
    }
}
