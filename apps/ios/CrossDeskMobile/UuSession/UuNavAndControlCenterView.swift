import SwiftUI
import UIKit

/// M4 Layer 5 + Layer 6 on iOS:
/// - 40pt Draggable 4-Edge Snap & 2000ms Idle-Peek Floating Ball
/// - Orientation-Adaptive Compact 5-Item Primary Nav Bar (操作/鼠标/键盘/桌面/窗口)
///   - Portrait: Bottom horizontal 5-item dock
///   - Landscape: Left vertical 5-item dock + Left-anchored Control Center Drawer
/// - Landscape Right-Edge Peripheral Rail (外设条 / 仅滚轮 / 边缘微把手)
/// - Control Center Drawer Stack (Main, 显示, 安全, 外设, 更多, 网络状态, 高级选项)
struct UuNavAndControlCenterOverlay: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject var controller: UuSessionController
    @ObservedObject var prefs: UuPrefsStore

    let isLandscape: Bool
    let containerSize: CGSize
    let safeInsets: EdgeInsets
    let onRequestDisconnect: () -> Void
    let onOpenVkPlanLibrary: () -> Void
    let onOpenVkCanvasEditor: () -> Void
    let onOpenFileTransfer: () -> Void
    let onOpenRemoteTerminal: () -> Void
    let onOpenOnboardingGuide: () -> Void
    let onOpenManualClipboard: () -> Void

    private enum DrawerPage: Hashable {
        case main, display, resolutions, security, peripherals, more, networkStats, advanced, systemOps, vkSettings
    }

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var navCollapsedToBall = false
    @State private var pageStack: [DrawerPage] = []
    @State private var currentPage: DrawerPage = .main
    @State private var showingKeyboardMapping = false

    private var shouldShowRightPeripheralRail: Bool {
        isLandscape
            && prefs.landscapeRightRailMode != UuPrefsStore.rightRailOff
            && !session.viewOnly
            && !prefs.keymappingEnabled
            && !controller.keyboardPanelVisible
            && !controller.hardwareMouseConnected
    }

    var body: some View {
        ZStack(alignment: .topLeading) {
            // Landscape Right-Edge Peripheral Rail (Layer 5b)
            // Placed below Control Center scrim so opening Control Center naturally dims it.
            if shouldShowRightPeripheralRail {
                UuLandscapePeripheralRailView(
                    session: session,
                    controller: controller,
                    prefs: prefs,
                    isLandscape: isLandscape,
                    containerSize: containerSize,
                    safeInsets: safeInsets
                )
            }

            // Outside-tap scrim when Control Center is open
            if controller.controlCenterVisible {
                Color.black.opacity(0.35)
                    .ignoresSafeArea()
                    .onTapGesture {
                        closeControlCenter()
                    }
            }

            // Control Center Drawer (Layer 6)
            if controller.controlCenterVisible {
                drawerContainer
                    .transition(
                        reduceMotion
                            ? .opacity
                            : .opacity.combined(with: .scale(scale: 0.96, anchor: isLandscape ? .leading : .bottom))
                    )
            }

            // Primary 5-Item Compact Navigation Bar (Layer 5)
            if !navCollapsedToBall {
                primaryNavigationBar
                    .transition(reduceMotion ? .opacity : .opacity.combined(with: .scale(scale: 0.95)))
            }

            // 40pt Floating Ball (Layer 5 collapsed state)
            if navCollapsedToBall {
                UuFloatingBallView(
                    prefs: prefs,
                    containerSize: containerSize,
                    safeInsets: safeInsets,
                    rightRailOccupied: shouldShowRightPeripheralRail && !prefs.landscapeRightRailCollapsed,
                    onTap: {
                        openControlCenter()
                    }
                )
                .transition(reduceMotion ? .opacity : .opacity.combined(with: .scale(scale: 0.85)))
            }
        }
        .animation(reduceMotion ? .easeOut(duration: 0.16) : LGMotion.stageTransition, value: controller.controlCenterVisible)
        .animation(reduceMotion ? .easeOut(duration: 0.16) : LGMotion.stageTransition, value: navCollapsedToBall)
        .onAppear {
            applyAutoHideRule()
        }
        .onValueChange(of: prefs.keymappingEnabled) { _ in
            applyAutoHideRule()
        }
        .onValueChange(of: prefs.toolbarAutoHidePolicy) { _ in
            applyAutoHideRule()
        }
        .sheet(isPresented: $showingKeyboardMapping) {
            KeyboardMappingSheet(session: session)
        }
    }

    private func openControlCenter() {
        pageStack.removeAll()
        currentPage = .main
        navCollapsedToBall = false
        controller.controlCenterVisible = true
    }

    private func closeControlCenter() {
        guard controller.controlCenterVisible else { return }
        controller.controlCenterVisible = false
        pageStack.removeAll()
        currentPage = .main
        let policy = prefs.toolbarAutoHidePolicy
        if policy == UuPrefsStore.autoHideAlways
            || (policy == UuPrefsStore.autoHideWhenVk && prefs.keymappingEnabled) {
            navCollapsedToBall = true
        }
    }

    private func collapseToBall() {
        controller.controlCenterVisible = false
        pageStack.removeAll()
        currentPage = .main
        navCollapsedToBall = true
    }

    private func applyAutoHideRule() {
        let policy = prefs.toolbarAutoHidePolicy
        if policy == UuPrefsStore.autoHideAlways {
            if !controller.controlCenterVisible { navCollapsedToBall = true }
        } else if policy == UuPrefsStore.autoHideWhenVk {
            if prefs.keymappingEnabled && !controller.controlCenterVisible {
                navCollapsedToBall = true
            } else if !prefs.keymappingEnabled {
                navCollapsedToBall = false
            }
        } else {
            navCollapsedToBall = false
        }
    }

    private func pushPage(_ page: DrawerPage) {
        withAnimation(reduceMotion ? .easeOut(duration: 0.14) : LGMotion.disclosure) {
            pageStack.append(currentPage)
            currentPage = page
        }
    }

    private func popPage() {
        if let prev = pageStack.popLast() {
            withAnimation(reduceMotion ? .easeOut(duration: 0.14) : LGMotion.disclosure) {
                currentPage = prev
            }
        } else {
            closeControlCenter()
        }
    }

    // =========================================================================
    // Compact 5-Item Primary Navigation Bar (all 2-char Chinese labels)
    // Landscape (left vertical, top->bottom): 操作, 鼠标, 键盘, 桌面, 窗口
    // Portrait (bottom horizontal, left->right): 窗口, 桌面, 键盘, 鼠标, 操作
    // =========================================================================
    private var landscapeCutoutInsets: LGCutoutInsets {
        LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 12)
    }

    private var primaryNavigationBar: some View {
        struct NavItem: Identifiable {
            let id: String
            let title: String
            let icon: String
            let active: Bool
            let action: () -> Void
        }

        let isVmShowing = prefs.virtualMouseVisible && !session.viewOnly && !controller.keyboardPanelVisible

        let opItem = NavItem(id: "op", title: L10n.tr("操作"), icon: "uu_ic_nav_operate", active: controller.controlCenterVisible) {
            if controller.controlCenterVisible { closeControlCenter() } else { openControlCenter() }
        }
        let mouseItem = NavItem(id: "mouse", title: L10n.tr("鼠标"), icon: "uu_ic_virtual_mouse", active: isVmShowing) {
            closeControlCenter()
            if session.viewOnly {
                controller.showToast(L10n.tr("仅观看模式下无法开启虚拟鼠标"))
                return
            }
            if isVmShowing {
                controller.setVirtualMouseVisible(false)
            } else {
                if controller.keyboardPanelVisible {
                    controller.keyboardPanelVisible = false
                }
                controller.setVirtualMouseVisible(true)
            }
        }
        let kbItem = NavItem(id: "kb", title: L10n.tr("键盘"), icon: "uu_ic_nav_keyboard", active: controller.keyboardPanelVisible) {
            closeControlCenter()
            controller.keyboardPanelVisible.toggle()
        }
        let deskItem = NavItem(id: "desk", title: L10n.tr("桌面"), icon: "uu_ic_nav_desktop", active: false) {
            closeControlCenter()
            controller.triggerSystemAction(UuSessionController.sysShowDesktop)
        }
        let winItem = NavItem(id: "win", title: L10n.tr("窗口"), icon: "uu_ic_nav_windows", active: false) {
            closeControlCenter()
            controller.triggerSystemAction(UuSessionController.sysShowAllWindows)
        }

        let items = isLandscape
            ? [opItem, mouseItem, kbItem, deskItem, winItem]
            : [winItem, deskItem, kbItem, mouseItem, opItem]

        return Group {
            if isLandscape {
                let navW: CGFloat = 48
                let cutout = landscapeCutoutInsets
                let leftEdge = cutout.leading
                let topEdge = cutout.top
                let bottomEdge = cutout.bottom
                let availH = max(200, containerSize.height - topEdge - bottomEdge)
                let barH = min(availH, 260)
                VStack(spacing: 2) {
                    ForEach(items) { item in
                        navButton(title: item.title, icon: item.icon, active: item.active, action: item.action)
                    }
                }
                .padding(.vertical, 5)
                .padding(.horizontal, 3)
                .frame(width: navW, height: barH)
                .background(LGRoundedGlassBackground(cornerRadius: LGRadius.lg, feather: .dock))
                .position(x: leftEdge + navW / 2, y: topEdge + availH / 2)
            } else {
                let bottomEdge = max(8, safeInsets.bottom)
                let hEdge = max(12, max(safeInsets.leading, safeInsets.trailing))
                let barH: CGFloat = 50
                HStack(spacing: 2) {
                    ForEach(items) { item in
                        navButton(title: item.title, icon: item.icon, active: item.active, action: item.action)
                    }
                }
                .padding(.horizontal, 5)
                .padding(.vertical, 4)
                .frame(width: max(220, containerSize.width - hEdge * 2), height: barH)
                .background(LGRoundedGlassBackground(cornerRadius: LGRadius.lg, feather: .dock))
                .position(x: containerSize.width / 2, y: containerSize.height - bottomEdge - barH / 2)
            }
        }
    }

    private func navButton(title: String, icon: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 2) {
                UuIconView(name: icon, size: 17, tint: active ? LGColors.blue : LGColors.inkPrimary)
                Text(title)
                    .font(LGFonts.micro(9.5, bold: active))
                    .tracking(0.2)
                    .foregroundStyle(active ? LGColors.blue : LGColors.inkPrimary)
                    .multilineTextAlignment(.center)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
                    .lgGlassTextShadow()
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(
                RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                    .fill(active ? LGColors.blue.opacity(0.22) : Color.clear)
            )
            .overlay(
                RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                    .strokeBorder(active ? LGColors.blue.opacity(0.45) : Color.clear, lineWidth: 0.75)
            )
        }
        .buttonStyle(.plain)
    }

    // =========================================================================
    // Control Center Drawer Container & Sub-Pages
    // =========================================================================
    private var drawerContainer: some View {
        let cutout = LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 12)
        let rightEdge = cutout.trailing
        let leftEdge = cutout.leading
        let topEdge = cutout.top
        let bottomEdge = cutout.bottom
        let leftNavOffset: CGFloat = navCollapsedToBall ? (leftEdge + 4) : (leftEdge + 56)
        let bottomNavOffset: CGFloat = navCollapsedToBall ? (bottomEdge + 4) : (bottomEdge + 58)
        let drawerW: CGFloat = isLandscape
            ? min(348, max(260, containerSize.width - leftNavOffset - rightEdge - 8))
            : max(260, containerSize.width - leftEdge - rightEdge)
        let drawerH: CGFloat = isLandscape
            ? max(220, containerSize.height - topEdge - bottomEdge)
            : min(containerSize.height * 0.48, min(430, max(260, containerSize.height - bottomNavOffset - topEdge - 12)))

        let posX: CGFloat = isLandscape
            ? (leftNavOffset + drawerW / 2)
            : (containerSize.width / 2)
        let posY: CGFloat = isLandscape
            ? (topEdge + drawerH / 2)
            : (containerSize.height - bottomNavOffset - drawerH / 2)

        return VStack(spacing: 0) {
            // Drawer Header
            HStack(spacing: 8) {
                if currentPage != .main {
                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        popPage()
                    } label: {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 34, height: 34)
                            .background(Color.white.opacity(0.10), in: Circle())
                            .overlay(Circle().strokeBorder(Color.white.opacity(0.18), lineWidth: 0.6))
                            .contentShape(Circle())
                    }
                    .buttonStyle(LGTactileScaleButtonStyle(scale: 0.94))
                }
                Text(drawerHeaderTitle)
                    .font(LGFonts.display(15.5))
                    .tracking(-0.2)
                    .foregroundStyle(.white)
                    .lineLimit(1)
                Spacer()
                if currentPage == .main {
                    Button {
                        collapseToBall()
                    } label: {
                        Text("收起工具栏")
                            .font(LGFonts.micro(11))
                            .tracking(0.2)
                            .foregroundStyle(UuColors.textSecondaryDark)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(UuColors.cardDarkElevated, in: RoundedRectangle(cornerRadius: 6))
                    }
                }
                Button {
                    closeControlCenter()
                } label: {
                    UuIconView(name: "uu_ic_close", size: 18, tint: UuColors.textSecondaryDark)
                        .frame(width: 28, height: 28)
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 10)
            .padding(.bottom, 6)

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: 10) {
                    switch currentPage {
                    case .main: mainDrawerBody
                    case .display: displayDrawerBody
                    case .resolutions: resolutionsDrawerBody
                    case .security: securityDrawerBody
                    case .peripherals: peripheralsDrawerBody
                    case .more: moreDrawerBody
                    case .networkStats: networkStatsDrawerBody
                    case .advanced: advancedDrawerBody
                    case .systemOps: systemOpsDrawerBody
                    case .vkSettings: vkSettingsDrawerBody
                    }
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 12)
            }
        }
        .frame(width: drawerW, height: drawerH)
        .background(LGRoundedGlassBackground(cornerRadius: LGRadius.xxxl, feather: .drawer, accentGlow: LGColors.blue))
        .shadow(color: .black.opacity(0.45), radius: 14, y: 5)
        .position(x: posX, y: posY)
    }

    private var drawerHeaderTitle: String {
        switch currentPage {
        case .main:
            let name = session.currentHostDisplayName
            return name.isEmpty ? L10n.tr("远控操作中心") : name
        case .display: return L10n.tr("显示")
        case .resolutions: return L10n.tr("分辨率")
        case .security: return L10n.tr("安全")
        case .peripherals: return L10n.tr("外设")
        case .more: return L10n.tr("更多")
        case .networkStats: return L10n.tr("网络状态")
        case .advanced: return L10n.tr("高级选项")
        case .systemOps: return L10n.tr("系统快捷操作")
        case .vkSettings: return L10n.tr("按键映射设置")
        }
    }

    private var mainDrawerBody: some View {
        VStack(spacing: 10) {
            // 1. Horizontal Quick Action Strip
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 7) {
                    quickTile(title: L10n.tr("退出远控"), icon: "uu_ic_exit", tint: UuColors.dangerRed, active: false) {
                        closeControlCenter()
                        onRequestDisconnect()
                    }
                    if UIDevice.current.userInterfaceIdiom == .phone {
                        quickTile(title: L10n.tr("旋转屏幕"), icon: "uu_ic_rotate", tint: .white, active: false) {
                            let next: SessionOrientation = isLandscape ? .portrait : .landscapeRight
                            session.editSessionPreferences { $0.orientation = next }
                            AppOrientation.setSessionOrientation(next)
                        }
                    }
                    quickTile(
                        title: L10n.tr(session.preferences.audioEnabled ? "声音" : "已静音"),
                        icon: session.preferences.audioEnabled ? "uu_ic_audio_on" : "uu_ic_audio_off",
                        tint: .white,
                        active: session.preferences.audioEnabled
                    ) {
                        session.toggleAudio()
                    }
                    quickTile(title: L10n.tr("仅观看"), icon: "uu_ic_view_only", tint: .white, active: session.viewOnly) {
                        session.viewOnly.toggle()
                        controller.syncSettingsFromPrefs()
                    }
                    quickTile(
                        title: L10n.tr(session.supportsRemoteTerminal ? "远程终端" : "SSH 终端"),
                        icon: "sf:terminal",
                        tint: session.supportsRemoteTerminal ? LGColors.emerald : LGColors.cyan,
                        active: !UuTerminalController.shared.tabs.isEmpty
                    ) {
                        closeControlCenter()
                        onOpenRemoteTerminal()
                    }
                    quickTile(
                        title: L10n.tr("小窗模式"),
                        icon: "uu_ic_pip",
                        tint: .white,
                        active: session.pictureInPicture.automaticStartEnabled
                    ) {
                        session.pictureInPicture.automaticStartEnabled.toggle()
                        controller.showToast(L10n.tr(session.pictureInPicture.automaticStartEnabled
                            ? "已开启切后台自动小窗画中画" : "已关闭自动小窗画中画"))
                    }
                    if session.supportsMicrophone && prefs.pinMicrophoneToTopBar {
                        let micOn = session.microphoneSharing || session.microphoneRequest != 0
                        quickTile(
                            title: L10n.tr("麦克风"),
                            icon: micOn ? "uu_ic_mic_on" : "uu_ic_mic_off",
                            tint: .white,
                            active: micOn
                        ) {
                            session.toggleMicrophone()
                        }
                    }
                }
            }

            // 2. External Physical Mouse Smart Mouse Card (auto-surfaced when BT/USB mouse connected;
            //    completely decoupled from keymappingEnabled!)
            if controller.hardwareMouseConnected {
                physicalMouseSmartCard
            }

            // 3. Unified 3-Way Touch Control Mode Card (屏幕触控 / 鼠标指针 / 游戏键鼠)
            VStack(alignment: .leading, spacing: 8) {
                Text("操控方式")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)
                let controlIndex: Int = prefs.keymappingEnabled
                    ? 2
                    : (prefs.baseControlMode == UuSessionController.modeNormalPointer ? 1 : 0)
                segmentedRow(
                    options: [L10n.tr("屏幕触控"), L10n.tr("鼠标指针"), L10n.tr("游戏键鼠")],
                    selectedIndex: controlIndex,
                    disabled: session.viewOnly
                ) { idx in
                    if idx == 2 {
                        if prefs.baseControlMode == UuSessionController.modeRawMultiTouch {
                            prefs.baseControlMode = UuSessionController.modeNormalTouch
                        }
                        prefs.keymappingEnabled = true
                    } else {
                        prefs.keymappingEnabled = false
                        prefs.baseControlMode = (idx == 1)
                            ? UuSessionController.modeNormalPointer
                            : UuSessionController.modeNormalTouch
                    }
                    session.editSessionPreferences { $0.unifiedControlMode = idx }
                    controller.syncSettingsFromPrefs()
                }

                if prefs.keymappingEnabled && !session.viewOnly {
                    let planName = L10n.tr(prefs.activeVkPlanName())
                    Divider().overlay(UuColors.dividerDark)
                    navRow(icon: "uu_ic_keymapping", title: L10n.tr("切换操控方案"), detail: planName) {
                        closeControlCenter()
                        onOpenVkPlanLibrary()
                    }
                    Divider().overlay(UuColors.dividerDark)
                    navRow(icon: "uu_ic_edit", title: L10n.tr("编辑当前方案"), detail: "") {
                        closeControlCenter()
                        onOpenVkCanvasEditor()
                    }
                    Divider().overlay(UuColors.dividerDark)
                    navRow(icon: "uu_ic_settings", title: L10n.tr("按键映射设置"), detail: "") {
                        pushPage(.vkSettings)
                    }
                } else {
                    if session.supportsNativeTouch && prefs.baseControlMode != UuSessionController.modeNormalPointer {
                        toggleRow(
                            title: L10n.tr("多点触控直通"),
                            subtitle: L10n.tr("将最多 10 指触控直接注入被控系统"),
                            isOn: Binding(
                                get: { prefs.baseControlMode == UuSessionController.modeRawMultiTouch },
                                set: { val in
                                    prefs.baseControlMode = val
                                        ? UuSessionController.modeRawMultiTouch
                                        : UuSessionController.modeNormalTouch
                                    session.editSessionPreferences { $0.nativeTouch = val }
                                    controller.syncSettingsFromPrefs()
                                }
                            ),
                            disabled: session.viewOnly
                        )
                    }

                    if !controller.hardwareMouseConnected {
                        toggleRow(
                            title: L10n.tr("虚拟鼠标"),
                            subtitle: L10n.tr("悬浮触控板与独立左/中/右键及滚轮条"),
                            isOn: Binding(
                                get: { prefs.virtualMouseVisible },
                                set: { val in
                                    prefs.virtualMouseVisible = val
                                    session.editSessionPreferences { $0.virtualMouseVisible = val }
                                    if !val { controller.onVirtualMouseHidden() }
                                }
                            ),
                            disabled: session.viewOnly
                        )
                    }
                }
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))

            // 4. Sub-Drawer Navigation Rows
            VStack(spacing: 0) {
                let qLabel: String = {
                    switch session.videoSettings.selection.quality {
                    case 0: return L10n.tr("流畅")
                    case 2: return L10n.tr("原画")
                    default: return L10n.tr("高清")
                    }
                }()
                navRow(icon: "uu_ic_display", title: L10n.tr("显示"), detail: "\(qLabel) · \(session.videoSettings.selection.frameRate)FPS") {
                    pushPage(.display)
                }
                Divider().overlay(UuColors.dividerDark)
                let secDetail = session.privacyScreen.active
                    ? L10n.tr("隐私屏已开启")
                    : L10n.tr(session.clipboardSyncEnabled ? "剪贴板同步已开启" : "隐私与安全")
                navRow(icon: "uu_ic_security", title: L10n.tr("安全"), detail: secDetail) {
                    pushPage(.security)
                }
                Divider().overlay(UuColors.dividerDark)
                let pCount = controller.connectedPeripheralNames.count
                navRow(icon: "uu_ic_peripheral", title: L10n.tr("外设"), detail: pCount > 0 ? L10n.format("{0} 个设备", pCount) : L10n.tr("无外接设备")) {
                    pushPage(.peripherals)
                }
                Divider().overlay(UuColors.dividerDark)
                navRow(icon: "uu_ic_more", title: L10n.tr("更多"), detail: L10n.tr("文件 · 网络 · 高级")) {
                    pushPage(.more)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))

            // 5. Dedicated System Quick Actions Entry
            VStack(spacing: 0) {
                navRow(icon: "uu_ic_system_ops", title: L10n.tr("系统快捷操作"), detail: "") {
                    pushPage(.systemOps)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
        }
    }

    private var displayDrawerBody: some View {
        VStack(spacing: 10) {
            if session.displays.count > 1 {
                VStack(alignment: .leading, spacing: 6) {
                    Text("远端显示器")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(UuColors.textSecondaryDark)
                    segmentedRow(
                        options: session.displays.enumerated().map { "\($0.offset + 1): \($0.element)" },
                        selectedIndex: min(session.selectedDisplay, session.displays.count - 1),
                        disabled: session.displayFixed
                    ) { idx in
                        controller.bridge.notifyPendingDisplayChange()
                        session.selectDisplay(idx)
                    }
                }
                .padding(11)
                .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
            }

            VStack(alignment: .leading, spacing: 8) {
                let canEdit = session.canChangeVideoSettings
                Text("画面质量")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)
                segmentedRow(
                    options: [L10n.tr("流畅"), L10n.tr("高清"), L10n.tr("原画")],
                    selectedIndex: min(2, max(0, session.videoSettings.selection.quality)),
                    disabled: !canEdit
                ) { idx in
                    session.updateVideoSettings(quality: idx)
                }

                Text("采集帧率")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)
                let rates = session.videoSettings.frameRates
                let rateIdx = rates.firstIndex(of: session.videoSettings.selection.frameRate) ?? 0
                segmentedRow(
                    options: rates.map { "\($0)" },
                    selectedIndex: rateIdx,
                    disabled: !canEdit
                ) { idx in
                    session.updateVideoSettings(frameRate: rates[idx])
                }

                Text("画面偏好")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)
                let policies = VideoAdaptationPolicy.allCases
                let prefIdx = policies.firstIndex(where: { $0.bridgeValue.rawValue == session.videoSettings.selection.preference }) ?? 1
                segmentedRow(
                    options: policies.map(\.title),
                    selectedIndex: prefIdx,
                    disabled: !canEdit
                ) { idx in
                    session.updateVideoSettings(preference: policies[idx].bridgeValue.rawValue)
                }

                if session.videoSettings.failed {
                    Button {
                        session.retryVideoSettings()
                    } label: {
                        Text("画质调整失败，点击重试")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .background(UuColors.cardDarkElevated, in: RoundedRectangle(cornerRadius: 8))
                    }
                }
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))

            if let disp = session.displayResolutions.display(session.selectedDisplay),
               (!disp.modes.isEmpty || !disp.scaleOptions.isEmpty) {
                let req = session.displayResolutions.requested
                let pendingScale = req?.display_id == session.selectedDisplay ? req?.scale_percent : nil
                let canAdjust = !session.viewOnly && session.isConnected && !session.displayResolutions.pending
                    && !session.privacyScreen.unlockNotice && session.privacyScreen.userDesktop
                let canChooseRes = canAdjust && !disp.modes.isEmpty
                let curText = disp.current.width > 0
                    ? "\(disp.current.width) × \(disp.current.height)"
                    : L10n.format("{0} 档可选", disp.modes.count)
                VStack(alignment: .leading, spacing: 8) {
                    if !disp.modes.isEmpty {
                        navRow(icon: "uu_ic_display", title: L10n.tr("分辨率"), detail: curText) {
                            pushPage(.resolutions)
                        }
                        Divider().overlay(UuColors.dividerDark)
                        toggleRow(
                            title: NSLocalizedString("跟随本机屏幕", comment: ""),
                            subtitle: NSLocalizedString("自动匹配远端分辨率至本机画面比例", comment: ""),
                            isOn: Binding(
                                get: { session.displayResolutions.following.contains(disp.display_key) },
                                set: { enabled in
                                    controller.bridge.notifyPendingDisplayChange()
                                    session.updateDisplayResolution(for: disp, follow: enabled)
                                }
                            ),
                            disabled: !canChooseRes
                        )
                    }
                    if !disp.scaleOptions.isEmpty {
                        if !disp.modes.isEmpty {
                            Divider().overlay(UuColors.dividerDark)
                        }
                        let activeScale = pendingScale ?? disp.scalePercent
                        HStack {
                            Text(NSLocalizedString("远端缩放", comment: ""))
                                .font(.system(size: 12, weight: .bold))
                                .foregroundStyle(UuColors.textSecondaryDark)
                            Spacer()
                            Text("\(activeScale)%")
                                .font(LGFonts.mono(12, bold: true))
                                .monospacedDigit()
                                .foregroundStyle(UuColors.selectedBorderBlue)
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(disp.scaleOptions, id: \.self) { pct in
                                    let sel = (pct == activeScale)
                                    Button {
                                        if canAdjust {
                                            session.updateDisplayScale(pct, for: disp)
                                        }
                                    } label: {
                                        Text("\(pct)%")
                                            .font(LGFonts.mono(11.5, bold: sel))
                                            .monospacedDigit()
                                            .foregroundStyle(sel ? LGColors.onPrimaryGlassButton : .white)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                            .background(
                                                sel ? UuColors.brandBlue : UuColors.cardDarkElevated,
                                                in: RoundedRectangle(cornerRadius: 7, style: .continuous)
                                            )
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(!canAdjust)
                                }
                            }
                        }
                    }
                    if pendingScale != nil || session.adjustingResolution {
                        Text(NSLocalizedString("等待电脑端确认…", comment: ""))
                            .font(.system(size: 11))
                            .foregroundStyle(UuColors.textSecondaryDark)
                    } else if session.displayResolutions.failed {
                        Text(NSLocalizedString("调整失败，请重试。", comment: ""))
                            .font(.system(size: 11))
                            .foregroundStyle(LGColors.amber)
                    }
                }
                .padding(11)
                .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
            }

            VStack(alignment: .leading, spacing: 8) {
                Text("横屏右侧外设")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(.white)
                segmentedRow(
                    options: [L10n.tr("关闭"), L10n.tr("仅滚轮"), L10n.tr("外设条")],
                    selectedIndex: prefs.landscapeRightRailMode,
                    disabled: false
                ) { idx in
                    prefs.landscapeRightRailMode = idx
                    if idx != UuPrefsStore.rightRailOff {
                        prefs.landscapeRightRailCollapsed = false
                    }
                }
                Text(L10n.tr(
                    prefs.landscapeRightRailMode != UuPrefsStore.rightRailOff && prefs.landscapeRightRailCollapsed
                        ? "当前已收起为右侧边缘微把手，轻触或左滑右侧把手即可展开"
                        : "横屏时在右侧显示滚轮与鼠标快捷外设，支持右滑或点击收起为微把手"
                ))
                .font(.system(size: 11))
                .foregroundStyle(UuColors.textSecondaryDark.opacity(0.85))
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))

            VStack(spacing: 8) {
                if UIDevice.current.userInterfaceIdiom == .phone {
                    toggleRow(
                        title: L10n.tr("自动旋转屏幕"),
                        subtitle: L10n.tr("开启后画面随手机旋转，不受系统方向锁定影响"),
                        isOn: Binding(
                            get: { session.preferences.orientation == .automatic },
                            set: { enabled in
                                let target: SessionOrientation = enabled ? .automatic : SessionOrientation.current
                                session.editSessionPreferences { $0.orientation = target }
                                AppOrientation.setSessionOrientation(target)
                            }
                        ),
                        disabled: false
                    )
                    Divider().overlay(UuColors.dividerDark)
                }
                toggleRow(
                    title: NSLocalizedString("点击输入框自动弹出键盘", comment: ""),
                    subtitle: NSLocalizedString("轻点远端可编辑文本框时自动唤起系统键盘", comment: ""),
                    isOn: Binding(
                        get: { session.preferences.autoKeyboard },
                        set: { val in
                            session.editSessionPreferences { $0.autoKeyboard = val }
                        }
                    ),
                    disabled: session.viewOnly
                )
                Divider().overlay(UuColors.dividerDark)
                toggleRow(
                    title: L10n.tr("自适应防遮挡"),
                    subtitle: L10n.tr("键盘弹出时根据光标位置智能上移画面"),
                    isOn: Binding(
                        get: { prefs.adaptiveAntiOcclusion },
                        set: { val in
                            prefs.adaptiveAntiOcclusion = val
                            controller.syncSettingsFromPrefs()
                        }
                    ),
                    disabled: false
                )
                Button {
                    controller.resetZoom()
                } label: {
                    Text("重置画面缩放至 100%")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(UuColors.cardDarkElevated, in: RoundedRectangle(cornerRadius: 8))
                }
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
        }
    }

    private var resolutionsDrawerBody: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let disp = session.displayResolutions.display(session.selectedDisplay), !disp.modes.isEmpty {
                ForEach(disp.modes, id: \.label) { mode in
                    let isCur = (disp.current == mode)
                    Button {
                        if !session.viewOnly {
                            controller.bridge.notifyPendingDisplayChange()
                            session.updateDisplayResolution(for: disp, follow: false, mode: mode)
                        }
                    } label: {
                        HStack {
                            Text("\(mode.width) × \(mode.height)")
                                .font(LGFonts.mono(13, bold: isCur))
                                .monospacedDigit()
                                .foregroundStyle(isCur ? UuColors.selectedBorderBlue : .white)
                            Spacer()
                            if isCur {
                                Text("当前")
                                    .font(.system(size: 11, weight: .semibold))
                                    .foregroundStyle(UuColors.selectedBorderBlue)
                            }
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 9)
                        .background(isCur ? UuColors.brandBlue.opacity(0.20) : Color.clear,
                                    in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)
                }
            } else {
                Text("当前被控端未上报可选分辨率")
                    .font(.system(size: 13))
                    .foregroundStyle(UuColors.textSecondaryDark)
            }
        }
        .padding(11)
        .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
    }

    private var securityDrawerBody: some View {
        VStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 8) {
                if (session.privacyScreen.snapshot?.supported ?? false) || session.privacyScreen.active {
                    toggleRow(
                        title: L10n.tr("开启被控端隐私屏"),
                        subtitle: L10n.tr("黑屏隐藏远端显示器画面并阻止被控端本地操作"),
                        isOn: Binding(
                            get: { session.privacyScreen.active },
                            set: { _ in session.togglePrivacyScreen() }
                        ),
                        disabled: session.viewOnly || !session.privacyScreen.desktopAvailable
                    )
                    if !session.visiblePrivacyWarning.isEmpty {
                        Text(session.visiblePrivacyWarning)
                            .font(.system(size: 12))
                            .foregroundStyle(UuColors.warningYellowText)
                            .padding(8)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(UuColors.warningYellowBg, in: RoundedRectangle(cornerRadius: 7))
                    }
                    Divider().overlay(UuColors.dividerDark)
                }
                let hostLocks = (session.lockOnDisconnect == true)
                toggleRow(
                    title: L10n.tr("远程结束后，被控端锁屏"),
                    subtitle: L10n.tr(hostLocks ? "被控端已默认开启断开自动锁屏" : "退出远控时优先锁定远程电脑屏幕"),
                    isOn: Binding(
                        get: { hostLocks || prefs.lockOnDisconnect },
                        set: { prefs.lockOnDisconnect = $0 }
                    ),
                    disabled: hostLocks
                )
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))

            VStack(spacing: 8) {
                toggleRow(
                    title: L10n.tr("双向自动同步剪贴板"),
                    subtitle: L10n.tr("仅本次会话有效。开启后可与被控端自动互相复制粘贴文本"),
                    isOn: Binding(
                        get: { session.clipboardSyncEnabled },
                        set: { session.setClipboardSync($0) }
                    ),
                    disabled: session.viewOnly
                )
                Button {
                    closeControlCenter()
                    onOpenManualClipboard()
                } label: {
                    Text("手动编辑 / 发送本机剪贴板文本")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(UuColors.cardDarkElevated, in: RoundedRectangle(cornerRadius: 8))
                }
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
        }
    }

    private var physicalMouseSmartCard: some View {
        let modeDesc: String = {
            if prefs.physicalMouseMode == 2 && !session.supportsRelativeMouse {
                return L10n.tr("远端主机暂不支持相对鼠标")
            }
            switch prefs.physicalMouseMode {
            case 1: return L10n.tr("本地渲染指针，极低延迟跟手")
            case 2: return L10n.tr("始终锁定相对鼠标，高游戏兼容性")
            default: return L10n.tr("自动切换桌面与游戏鼠标，自绘光标游戏可切主控")
            }
        }()
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Text("外接鼠标模式")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)
                Spacer()
                if controller.physicalPointerLocked || controller.smartMouseLockState == 3 {
                    Text(L10n.tr(controller.physicalPointerLocked ? "已锁定" : "未锁定"))
                        .font(LGFonts.micro(10, bold: true))
                        .foregroundStyle(controller.physicalPointerLocked ? LGColors.emerald : LGColors.amber)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(
                            (controller.physicalPointerLocked ? LGColors.emerald : LGColors.amber).opacity(0.18),
                            in: Capsule()
                        )
                }
            }

            segmentedRow(
                options: [L10n.tr("智能鼠标"), L10n.tr("主控端"), L10n.tr("被控端")],
                selectedIndex: min(2, max(0, prefs.physicalMouseMode)),
                disabled: session.viewOnly
            ) { idx in
                if idx == 2 && !session.supportsRelativeMouse {
                    controller.showToast(L10n.tr("远端主机暂不支持相对鼠标"))
                    return
                }
                session.editSessionPreferences { $0.physicalMouseMode = idx }
                controller.setUserMouseMode(idx)
            }

            Text(modeDesc)
                .font(.system(size: 11))
                .foregroundStyle(UuColors.textMutedDark)

            Divider().overlay(UuColors.dividerDark)

            HStack {
                Text("游戏鼠标速度")
                    .font(LGFonts.headline(12.5))
                    .foregroundStyle(.white)
                Spacer()
                Text("\(prefs.gameMouseSpeedPercent)%")
                    .font(LGFonts.mono(12, bold: true))
                    .monospacedDigit()
                    .foregroundStyle(UuColors.selectedBorderBlue)
            }
            Slider(value: Binding(
                get: { Double(prefs.gameMouseSpeedPercent) },
                set: { val in
                    let pct = Int((val / 10.0).rounded()) * 10
                    let clamped = min(300, max(20, pct))
                    prefs.gameMouseSpeedPercent = clamped
                    session.editSessionPreferences { $0.gameMouseSpeedPercent = clamped }
                    controller.syncSettingsFromPrefs()
                }
            ), in: 20...300, step: 10)

            Text("快捷键 Ctrl+Option+Return 或轻点悬浮球可解锁鼠标")
                .font(.system(size: 10.5))
                .foregroundStyle(UuColors.textMutedDark)
        }
        .padding(11)
        .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
    }

    private var peripheralsDrawerBody: some View {
        VStack(spacing: 10) {
            if controller.hardwareMouseConnected {
                physicalMouseSmartCard
            }

            VStack(alignment: .leading, spacing: 6) {
                Text("已连接的实体键鼠外设")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)
                if controller.connectedPeripheralNames.isEmpty {
                    Text("当前未检测到外接 USB / 蓝牙键盘或鼠标")
                        .font(.system(size: 12))
                        .foregroundStyle(UuColors.textMutedDark)
                } else {
                    ForEach(controller.connectedPeripheralNames, id: \.self) { name in
                        Text("• \(name)")
                            .font(.system(size: 12.5))
                            .foregroundStyle(.white)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))

            VStack(alignment: .leading, spacing: 8) {
                Text("实体键盘按键映射")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)
                if session.remotePlatform != .unknown && !prefs.keymappingEnabled && !session.viewOnly {
                    navRow(icon: "uu_ic_keyboard", title: L10n.tr("修饰键映射方案"),
                           detail: L10n.tr(session.keyboardProfile.isEmpty ? "默认" : "已自定义")) {
                        controller.physicalKeyboard.releaseAll()
                        showingKeyboardMapping = true
                    }
                    Divider().overlay(UuColors.dividerDark)
                }
                if session.canSwapCtrlAndCommand && session.keyboardProfile.isEmpty && !prefs.keymappingEnabled {
                    toggleRow(
                        title: L10n.tr("互换 Ctrl 与 Cmd"),
                        subtitle: L10n.tr("让外接键盘的快捷键更贴合当前被控系统习惯"),
                        isOn: Binding(
                            get: {
                                session.remotePlatform == .macos
                                    ? session.preferences.swapMacCtrlCmd
                                    : session.preferences.swapCtrlAndCommand
                            },
                            set: { val in
                                session.editSessionPreferences {
                                    if session.remotePlatform == .macos {
                                        $0.swapMacCtrlCmd = val
                                    } else {
                                        $0.swapCtrlAndCommand = val
                                    }
                                }
                                controller.syncKeyboardMappingState()
                            }
                        ),
                        disabled: session.viewOnly
                    )
                    Divider().overlay(UuColors.dividerDark)
                }
                toggleRow(
                    title: L10n.tr("右 Ctrl 映射为 Win / Cmd"),
                    subtitle: L10n.tr("方便无 Win 键的外接便携键盘"),
                    isOn: Binding(
                        get: { prefs.rightCtrlToWin },
                        set: { prefs.rightCtrlToWin = $0; controller.syncSettingsFromPrefs() }
                    ),
                    disabled: false
                )
                toggleRow(
                    title: L10n.tr("右 Alt 映射为 Esc"),
                    subtitle: L10n.tr("快速触发远端 Esc 键"),
                    isOn: Binding(
                        get: { prefs.rightAltToEsc },
                        set: { prefs.rightAltToEsc = $0; controller.syncSettingsFromPrefs() }
                    ),
                    disabled: false
                )
                toggleRow(
                    title: L10n.tr("左 Alt + Caps 映射为 Tab"),
                    subtitle: L10n.tr("在 Windows / Linux 被控端替代系统拦截的 Alt+Tab"),
                    isOn: Binding(
                        get: { prefs.leftAltCapsToTab },
                        set: { prefs.leftAltCapsToTab = $0; controller.syncSettingsFromPrefs() }
                    ),
                    disabled: false
                )
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))

            if session.supportsMicrophone {
                VStack(spacing: 8) {
                    toggleRow(
                        title: L10n.tr("转发本机麦克风到电脑"),
                        subtitle: L10n.tr("用于远端语音输入或通话"),
                        isOn: Binding(
                            get: { session.microphoneSharing || session.microphoneRequest != 0 },
                            set: { _ in session.toggleMicrophone() }
                        ),
                        disabled: session.viewOnly
                    )
                    toggleRow(
                        title: L10n.tr("固定麦克风到顶部快捷栏"),
                        subtitle: L10n.tr("在控制中心顶部快捷栏常驻显示"),
                        isOn: $prefs.pinMicrophoneToTopBar,
                        disabled: false
                    )
                }
                .padding(11)
                .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
            }
        }
    }

    private var moreDrawerBody: some View {
        VStack(spacing: 10) {
            VStack(spacing: 0) {
                navRow(icon: "uu_ic_file_transfer", title: L10n.tr("文件传输"), detail: L10n.tr("双向收发 · 下载")) {
                    closeControlCenter()
                    onOpenFileTransfer()
                }
                Divider().overlay(UuColors.dividerDark)
                navRow(icon: "uu_ic_network", title: L10n.tr("网络状态"), detail: RemoteNetworkSnapshot.latency(session.networkSnapshot.rttMilliseconds)) {
                    pushPage(.networkStats)
                }
                Divider().overlay(UuColors.dividerDark)
                navRow(icon: "uu_ic_settings", title: L10n.tr("高级选项"), detail: L10n.tr("手势 · 悬浮键盘")) {
                    pushPage(.advanced)
                }
                Divider().overlay(UuColors.dividerDark)
                navRow(icon: "uu_ic_guide", title: L10n.tr("操控指南"), detail: L10n.tr("触控与手势图解")) {
                    closeControlCenter()
                    onOpenOnboardingGuide()
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))

            VStack(alignment: .leading, spacing: 6) {
                Text("自动隐藏工具栏")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)
                segmentedRow(
                    options: [L10n.tr("映射时隐藏"), L10n.tr("全局隐藏"), L10n.tr("不隐藏")],
                    selectedIndex: prefs.toolbarAutoHidePolicy,
                    disabled: false
                ) { idx in
                    prefs.toolbarAutoHidePolicy = idx
                }
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
        }
    }

    private var systemOpsDrawerBody: some View {
        VStack(spacing: 0) {
            navRow(icon: "uu_ic_lock", title: L10n.tr("锁定桌面"), detail: "") {
                closeControlCenter()
                controller.triggerSystemAction(UuSessionController.sysLockWorkstation)
            }
            Divider().overlay(UuColors.dividerDark)
            let isMac = (session.remotePlatform.rawValue == "macos")
            navRow(icon: "uu_ic_system_ops", title: L10n.tr(isMac ? "强制退出应用" : "任务管理器"), detail: isMac ? "⌘⌥Esc" : "Ctrl+Shift+Esc") {
                closeControlCenter()
                controller.triggerSystemAction(UuSessionController.sysTaskManager)
            }
            if session.remotePlatform == .windows {
                Divider().overlay(UuColors.dividerDark)
                navRow(icon: "uu_ic_security", title: L10n.tr("安全选项"), detail: "Ctrl+Alt+Del") {
                    closeControlCenter()
                    controller.triggerSystemAction(UuSessionController.sysCtrlAltDel)
                }
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
    }

    private var vkSettingsDrawerBody: some View {
        VStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 8) {
                Text("基础设置")
                    .font(LGFonts.micro(11.5, bold: true))
                    .tracking(0.4)
                    .foregroundStyle(UuColors.textSecondaryDark)
                HStack {
                    Text("键位透明度").font(LGFonts.headline(13)).foregroundStyle(.white)
                    Spacer()
                    Text("\(prefs.vkOpacityPct)%").font(LGFonts.mono(12, bold: true)).monospacedDigit().foregroundStyle(UuColors.selectedBorderBlue)
                }
                Slider(value: Binding(
                    get: { Double(prefs.vkOpacityPct) },
                    set: { prefs.vkOpacityPct = Int($0.rounded()); controller.syncSettingsFromPrefs() }
                ), in: 10...100, step: 5)

                Divider().overlay(UuColors.dividerDark)

                HStack {
                    Text("按键放大").font(LGFonts.headline(13)).foregroundStyle(.white)
                    Spacer()
                    Text(String(format: "%.1fx", prefs.vkDisplayScale)).font(LGFonts.mono(12, bold: true)).monospacedDigit().foregroundStyle(UuColors.selectedBorderBlue)
                }
                Slider(value: Binding(
                    get: { prefs.vkDisplayScale },
                    set: { prefs.vkDisplayScale = $0; controller.syncSettingsFromPrefs() }
                ), in: 0.5...3.0, step: 0.1)

                Divider().overlay(UuColors.dividerDark)

                HStack {
                    Text("镜头灵敏度").font(LGFonts.headline(13)).foregroundStyle(.white)
                    Spacer()
                    Text("\(prefs.vkCameraSensitivity)%").font(LGFonts.mono(12, bold: true)).monospacedDigit().foregroundStyle(UuColors.selectedBorderBlue)
                }
                Slider(value: Binding(
                    get: { Double(prefs.vkCameraSensitivity) },
                    set: { prefs.vkCameraSensitivity = Int($0.rounded()); controller.syncSettingsFromPrefs() }
                ), in: 0...100, step: 5)

                Divider().overlay(UuColors.dividerDark)

                toggleRow(
                    title: L10n.tr("双指缩放"),
                    subtitle: L10n.tr("按键映射启用时允许双指捏合缩放画面"),
                    isOn: Binding(
                        get: { prefs.vkPinchZoomEnabled },
                        set: { prefs.vkPinchZoomEnabled = $0; controller.syncSettingsFromPrefs() }
                    ),
                    disabled: false
                )
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))

            VStack(alignment: .leading, spacing: 8) {
                Text("操作反馈")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)
                toggleRow(
                    title: L10n.tr("点击按键时震动"),
                    subtitle: L10n.tr("触发触觉震动反馈"),
                    isOn: Binding(
                        get: { prefs.vkClickVibrate },
                        set: { prefs.vkClickVibrate = $0; controller.syncSettingsFromPrefs() }
                    ),
                    disabled: false
                )
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
        }
    }

    private var networkStatsDrawerBody: some View {
        VStack(spacing: 10) {
            TimelineView(.periodic(from: .now, by: 1.0)) { _ in
                let snap = session.networkSnapshot
                let srtp = snap.report?.srtpActive ?? false
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 6) {
                        UuIconView(name: "uu_ic_network", size: 17, tint: LGColors.emerald)
                        Text(L10n.format("网络延时：{0}", RemoteNetworkSnapshot.latency(snap.rttMilliseconds)))
                            .font(LGFonts.mono(14, bold: true))
                            .monospacedDigit()
                            .foregroundStyle(.white)
                    }
                    Divider().overlay(UuColors.dividerDark)
                    statLine(L10n.tr("连接方式"), "\(snap.connectionMode)\(srtp ? (" · " + L10n.tr("SRTP 加密")) : "")")
                    statLine(L10n.tr("实时渲染帧率"), "\(snap.framesPerSecond) FPS")
                    statLine(L10n.tr("端到端画面延迟"), RemoteNetworkSnapshot.latency(snap.videoLatencyMilliseconds))
                    statLine(L10n.tr("视频接收码率"), RemoteNetworkSnapshot.bitrate(snap.report?.video.inboundBitrate))
                    statLine(L10n.tr("总下行 / 上行码率"),
                             "\(RemoteNetworkSnapshot.bitrate(snap.report?.total.inboundBitrate)) / \(RemoteNetworkSnapshot.bitrate(snap.report?.total.outboundBitrate))")
                    statLine(L10n.tr("视频丢包率"), RemoteNetworkSnapshot.lossRate(snap.report?.video.lossRate))
                    statLine(L10n.tr("远端编码 / 本地解码"), "\(snap.remoteVideoEncoder.isEmpty ? "—" : snap.remoteVideoEncoder) / \(snap.localVideoDecoder.isEmpty ? "—" : snap.localVideoDecoder)")
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
            }

            VStack(spacing: 0) {
                toggleRow(
                    title: L10n.tr("常驻显示网络状态"),
                    subtitle: L10n.tr("在画面左上角显示实时延迟与帧率浮窗"),
                    isOn: $prefs.showNetworkHud,
                    disabled: false
                )
            }
            .padding(11)
            .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
        }
    }

    private var advancedDrawerBody: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("交互增强开关")
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(UuColors.textSecondaryDark)
            toggleRow(
                title: L10n.tr("单指长按 (300ms) 触发右键"),
                subtitle: L10n.tr("关闭时保持默认单指长按左键拖拽，双指短按触发右键"),
                isOn: Binding(
                    get: { prefs.longPressRightClick },
                    set: { prefs.longPressRightClick = $0; controller.syncSettingsFromPrefs() }
                ),
                disabled: false
            )
            Divider().overlay(UuColors.dividerDark)
            toggleRow(
                title: L10n.tr("启用悬浮可缩放电脑键盘"),
                subtitle: L10n.tr("在“电脑键盘”页使用可自由拖动与 75%–100% 缩放的悬浮比例键盘"),
                isOn: Binding(
                    get: { prefs.floatingPcKeyboard },
                    set: { prefs.floatingPcKeyboard = $0; controller.syncSettingsFromPrefs() }
                ),
                disabled: false
            )
            Divider().overlay(UuColors.dividerDark)
            toggleRow(
                title: L10n.tr("修饰键双击或上滑持久锁定"),
                subtitle: L10n.tr("组合键模式下支持双击或上滑 48pt 持久锁定 Ctrl/Shift/Alt/Win"),
                isOn: Binding(
                    get: { prefs.persistentModifierLock },
                    set: { prefs.persistentModifierLock = $0; controller.syncSettingsFromPrefs() }
                ),
                disabled: false
            )
            Divider().overlay(UuColors.dividerDark)
            toggleRow(
                title: L10n.tr("翻转滚轮方向"),
                subtitle: L10n.tr("反转双指滚动、虚拟鼠标滚轮与实体鼠标滚轮的垂直方向"),
                isOn: Binding(
                    get: { prefs.invertWheel },
                    set: { val in
                        prefs.invertWheel = val
                        session.editSessionPreferences { $0.invertWheel = val }
                        controller.syncSettingsFromPrefs()
                    }
                ),
                disabled: false
            )
            Divider().overlay(UuColors.dividerDark)
            VStack(alignment: .leading, spacing: 6) {
                Text("虚拟鼠标交互模式")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(.white)
                segmentedRow(
                    options: [L10n.tr("自由光标"), L10n.tr("指针居中拖画面")],
                    selectedIndex: prefs.virtualMouseStyle == 1 ? 1 : 0,
                    disabled: false
                ) { idx in
                    prefs.virtualMouseStyle = idx
                    session.editSessionPreferences { $0.virtualMouseStyle = idx }
                    controller.syncSettingsFromPrefs()
                }
                Text(L10n.tr(prefs.virtualMouseStyle == 1
                     ? "指针保持居中，拖动虚拟鼠标时直接平移放大画面"
                     : "自由移动光标，画面放大后光标贴边自动平缓跟屏"))
                    .font(.system(size: 11))
                    .foregroundStyle(UuColors.textMutedDark)
            }
        }
        .padding(11)
        .background(UuColors.cardDarkBg, in: RoundedRectangle(cornerRadius: 10))
    }

    // =========================================================================
    // Drawer Reusable Building Blocks
    // =========================================================================
    private func quickTile(title: String, icon: String, tint: Color, active: Bool, action: @escaping () -> Void) -> some View {
        let resolvedIconTint: Color = active ? LGColors.onPrimaryGlassButton : tint
        let resolvedTextColor: Color = active
            ? LGColors.onPrimaryGlassButton
            : (tint == UuColors.dangerRed ? UuColors.dangerRed : .white)
        return Button(action: action) {
            VStack(spacing: 5) {
                UuIconView(name: icon, size: 21, tint: resolvedIconTint)
                Text(title)
                    .font(LGFonts.micro(10.5, bold: active))
                    .tracking(0.2)
                    .foregroundStyle(resolvedTextColor)
                    .lineLimit(1)
            }
            .frame(width: 64, height: 58)
            .background(active ? UuColors.brandBlue : UuColors.cardDarkBg,
                        in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    private func toggleRow(title: String, subtitle: String, isOn: Binding<Bool>, disabled: Bool) -> some View {
        HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 13.5, weight: .semibold))
                    .foregroundStyle(disabled ? UuColors.textMutedDark : .white)
                Text(subtitle)
                    .font(.system(size: 11))
                    .foregroundStyle(UuColors.textSecondaryDark)
            }
            Spacer(minLength: 4)
            Toggle("", isOn: isOn)
                .labelsHidden()
                .tint(UuColors.brandBlue)
                .disabled(disabled)
        }
    }

    private func navRow(icon: String, title: String, detail: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 10) {
                UuIconView(name: icon, size: 19, tint: .white)
                Text(title)
                    .font(.system(size: 13.5, weight: .semibold))
                    .foregroundStyle(.white)
                Spacer()
                Text(detail)
                    .font(.system(size: 11.5))
                    .foregroundStyle(UuColors.textSecondaryDark)
                    .lineLimit(1)
                UuIconView(name: "uu_ic_chevron_right", size: 15, tint: UuColors.textMutedDark)
            }
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func segmentedRow(options: [String], selectedIndex: Int, disabled: Bool, onSelect: @escaping (Int) -> Void) -> some View {
        HStack(spacing: 3) {
            ForEach(Array(options.enumerated()), id: \.offset) { idx, label in
                let sel = (idx == selectedIndex)
                Button {
                    if !disabled && idx != selectedIndex { onSelect(idx) }
                } label: {
                    Text(label)
                        .font(.system(size: 12, weight: sel ? .bold : .medium))
                        .foregroundStyle(disabled ? UuColors.textMutedDark : (sel ? LGColors.onPrimaryGlassButton : .white))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 7)
                        .background(sel ? UuColors.brandBlue : Color.clear,
                                    in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(3)
        .background(LGColors.segmentTrack, in: RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous).strokeBorder(LGColors.cardSubtleStroke, lineWidth: 0.5))
    }

    private func actionButtonRow(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(LGSecondaryGlassButtonStyle(compact: true))
    }

    private func statLine(_ key: String, _ val: String) -> some View {
        HStack {
            Text(key)
                .font(LGFonts.body(12.5))
                .foregroundStyle(UuColors.textSecondaryDark)
            Spacer()
            Text(val)
                .font(LGFonts.mono(12, bold: true))
                .monospacedDigit()
                .foregroundStyle(.white)
        }
    }
}

/// 40pt Draggable 4-Edge Snap & 2000ms Idle-Peek Floating Ball (velocity-aware spring + cutout aware)
struct UuFloatingBallView: View {
    @ObservedObject var prefs: UuPrefsStore
    let containerSize: CGSize
    let safeInsets: EdgeInsets
    var rightRailOccupied: Bool = false
    let onTap: () -> Void

    private let ballSize: CGFloat = 42
    private let dragThresholdPt: CGFloat = 50.0 / max(1.0, UIScreen.main.scale)

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var dragOffset: CGSize = .zero
    @State private var isDragging = false
    @State private var isIdlePeeking = false
    @State private var idleWork: DispatchWorkItem?

    private var cutout: LGCutoutInsets {
        LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 4)
    }

    var body: some View {
        let baseCenter = dockedCenter(peeking: isIdlePeeking && !isDragging)
        let minDragX = max(ballSize / 2, cutout.leading + ballSize / 2)
        let maxDragX = max(minDragX, containerSize.width - max(ballSize / 2, cutout.trailing + ballSize / 2))
        let minDragY = max(ballSize / 2, cutout.top + ballSize / 2)
        let maxDragY = max(minDragY, containerSize.height - max(ballSize / 2, cutout.bottom + ballSize / 2))
        let curX = min(max(minDragX, baseCenter.x + dragOffset.width), maxDragX)
        let curY = min(max(minDragY, baseCenter.y + dragOffset.height), maxDragY)

        ZStack {
            LGCircleGlassBackground(accentTint: LGColors.blue, active: false)
            UuIconView(name: "uu_ic_floating_ball", size: 22, tint: LGColors.inkPrimary)
                .lgGlassTextShadow()
        }
        .frame(width: ballSize, height: ballSize)
        .opacity((isIdlePeeking && !isDragging) ? 0.62 : 1.0)
        .shadow(color: .black.opacity(0.35), radius: 6, y: 2)
        .position(x: isDragging ? curX : baseCenter.x, y: isDragging ? curY : baseCenter.y)
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { val in
                    wakeIdle()
                    let dist = hypot(val.translation.width, val.translation.height)
                    if !isDragging && dist > dragThresholdPt {
                        isDragging = true
                    }
                    if isDragging {
                        dragOffset = val.translation
                    }
                }
                .onEnded { val in
                    if !isDragging {
                        onTap()
                    } else {
                        let base = dockedCenter(peeking: false)
                        // Project landing point using SwiftUI's predictedEndTranslation for fluid momentum flicks
                        let projectedX = base.x + val.predictedEndTranslation.width * 0.55 + val.translation.width * 0.45
                        let projectedY = base.y + val.predictedEndTranslation.height * 0.55 + val.translation.height * 0.45
                        let endX = min(max(ballSize / 2, projectedX), max(ballSize / 2, containerSize.width - ballSize / 2))
                        let endY = min(max(ballSize / 2, projectedY), max(ballSize / 2, containerSize.height - ballSize / 2))
                        let dL = endX
                        let dR = containerSize.width - endX
                        let dT = endY
                        let dB = containerSize.height - endY
                        let minD = min(min(dL, dR), min(dT, dB))
                        let newEdge: Int
                        let newRatio: Double
                        if minD == dL {
                            newEdge = 0
                            newRatio = Double((endY - ballSize / 2) / max(1, containerSize.height - ballSize))
                        } else if minD == dR {
                            newEdge = 1
                            newRatio = Double((endY - ballSize / 2) / max(1, containerSize.height - ballSize))
                        } else if minD == dT {
                            newEdge = 2
                            newRatio = Double((endX - ballSize / 2) / max(1, containerSize.width - ballSize))
                        } else {
                            newEdge = 3
                            newRatio = Double((endX - ballSize / 2) / max(1, containerSize.width - ballSize))
                        }
                        withAnimation(reduceMotion ? .easeOut(duration: 0.18) : .spring(response: 0.35, dampingFraction: 0.86)) {
                            isDragging = false
                            dragOffset = .zero
                            prefs.floatingBallEdge = newEdge
                            prefs.floatingBallRatio = min(0.92, max(0.08, newRatio))
                        }
                        scheduleIdle()
                    }
                }
        )
        .onAppear {
            scheduleIdle()
        }
    }

    private func dockedCenter(peeking: Bool) -> CGPoint {
        let w = max(ballSize + 8, containerSize.width)
        let h = max(ballSize + 8, containerSize.height)
        let half = ballSize / 2
        let peekShift: CGFloat = peeking ? (ballSize * 0.34) : 0
        let r = CGFloat(min(0.92, max(0.08, prefs.floatingBallRatio)))
        let safeTop = cutout.top
        let safeBottom = cutout.bottom
        let safeLeft = cutout.leading
        let extraRightRail: CGFloat = (rightRailOccupied && cutout.isLandscape) ? 52 : 0
        let safeRight = cutout.trailing + extraRightRail
        let usableH = max(1, h - safeTop - safeBottom - ballSize)
        let usableW = max(1, w - safeLeft - safeRight - ballSize)

        switch prefs.floatingBallEdge {
        case 0: // Left (only stay clear on the physical cutout side, never float 59pt on the non-notch side!)
            let peek = safeLeft > 16 ? 0 : peekShift
            return CGPoint(x: safeLeft + half - peek, y: safeTop + half + r * usableH)
        case 2: // Top
            let peek = safeTop > 16 ? 0 : peekShift
            return CGPoint(x: safeLeft + half + r * usableW, y: safeTop + half - peek)
        case 3: // Bottom
            let peek = safeBottom > 16 ? 0 : peekShift
            return CGPoint(x: safeLeft + half + r * usableW, y: h - safeBottom - half + peek)
        default: // Right (1)
            let peek = (safeRight > 16 || rightRailOccupied) ? 0 : peekShift
            return CGPoint(x: w - safeRight - half + peek, y: safeTop + half + r * usableH)
        }
    }

    private func wakeIdle() {
        idleWork?.cancel()
        if isIdlePeeking {
            withAnimation(.easeOut(duration: 0.16)) {
                isIdlePeeking = false
            }
        }
    }

    private func scheduleIdle() {
        idleWork?.cancel()
        let work = DispatchWorkItem {
            withAnimation(.easeInOut(duration: 0.24)) {
                isIdlePeeking = true
            }
        }
        idleWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.0, execute: work)
    }
}

// =============================================================================
// Landscape Right-Edge Peripheral Quick Rail (Layer 5b)
// Modes: 1 = 仅滚轮 (Scroll-only), 2 = 外设条 (右键 + 滚轮 + 拖拽)
// Collapses smoothly into a slim translucent right-edge micro-handle.
// =============================================================================
private struct UuLandscapePeripheralRailView: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject var controller: UuSessionController
    @ObservedObject var prefs: UuPrefsStore
    @Environment(\.scenePhase) private var scenePhase

    let isLandscape: Bool
    let containerSize: CGSize
    let safeInsets: EdgeInsets

    @State private var rightButtonHeld = false
    @State private var dragLocked = false
    @State private var isScrolling = false
    @State private var scrollPrevY: CGFloat = 0
    @State private var scrollHapticCarry: CGFloat = 0
    @State private var thumbOffset: CGFloat = 0
    @State private var scrollDragLockedMode: Int = 0 // 0 = undecided, 1 = vertical scroll, 2 = swipe collapse
    @State private var nudgeUpActive = false
    @State private var nudgeDownActive = false
    @State private var handleIdleDimmed = false
    @State private var handleIdleWork: DispatchWorkItem?
    @StateObject private var edgeScroll = UuEdgeAutoScrollDriver()

    private let impactLight = UIImpactFeedbackGenerator(style: .light)
    private let selectionFeedback = UISelectionFeedbackGenerator()

    private var cutout: LGCutoutInsets {
        LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 12)
    }

    var body: some View {
        let topEdge = cutout.top
        let bottomEdge = cutout.bottom
        let availH = max(200, containerSize.height - topEdge - bottomEdge)
        let centerY = topEdge + availH / 2

        Group {
            if prefs.landscapeRightRailCollapsed {
                collapsedMicroHandle(centerY: centerY)
                    .transition(.opacity.combined(with: .scale(scale: 0.92, anchor: .trailing)))
            } else if prefs.landscapeRightRailMode == UuPrefsStore.rightRailScrollOnly {
                scrollOnlyRail(availH: availH, centerY: centerY)
                    .transition(.opacity.combined(with: .move(edge: .trailing)))
            } else {
                fullPeripheralRail(availH: availH, centerY: centerY)
                    .transition(.opacity.combined(with: .move(edge: .trailing)))
            }
        }
        .animation(.spring(response: 0.28, dampingFraction: 0.86), value: prefs.landscapeRightRailCollapsed)
        .animation(.spring(response: 0.28, dampingFraction: 0.86), value: prefs.landscapeRightRailMode)
        .onDisappear {
            handleIdleWork?.cancel()
            releaseActiveButtons()
        }
        .onValueChange(of: isLandscape) { landscape in
            if !landscape { releaseActiveButtons() }
        }
        .onValueChange(of: prefs.landscapeRightRailMode) { mode in
            if mode != UuPrefsStore.rightRailFull {
                releaseActiveButtons()
            }
        }
        .onValueChange(of: prefs.landscapeRightRailCollapsed) { collapsed in
            if collapsed {
                releaseActiveButtons()
                scheduleHandleIdle()
            } else {
                handleIdleWork?.cancel()
                handleIdleDimmed = false
            }
        }
        .onValueChange(of: controller.controlCenterVisible) { visible in
            if visible { releaseActiveButtons() }
        }
        .onValueChange(of: session.viewOnly) { vo in
            if vo { releaseActiveButtons() }
        }
        .onValueChange(of: prefs.keymappingEnabled) { vk in
            if vk { releaseActiveButtons() }
        }
        .onValueChange(of: controller.keyboardPanelVisible) { kb in
            if kb { releaseActiveButtons() }
        }
        .onValueChange(of: prefs.virtualMouseVisible) { vmVisible in
            // Closing the virtual mouse panel flushes InputSourceKind::VirtualMousePanel in C++.
            if !vmVisible {
                rightButtonHeld = false
                dragLocked = false
            }
        }
        .onValueChange(of: scenePhase) { phase in
            if phase != .active {
                releaseActiveButtons()
            }
        }
    }

    // MARK: - Scheme A: Full Peripheral Rail (右键 + 滚轮 + 拖拽 + 收起)

    private func fullPeripheralRail(availH: CGFloat, centerY: CGFloat) -> some View {
        let railW: CGFloat = 44
        let railH: CGFloat = min(availH, 276)
        let rightEdge = cutout.trailing

        return VStack(spacing: 3) {
            // Top: Right-Click / Right-Hold Button
            rightClickButton
                .frame(height: 40)

            railHairline

            // Middle Hero: Tactile Scroll Wheel Track
            tactileScrollSection(showMicroLabel: true)
                .frame(maxHeight: .infinity)

            railHairline

            // Bottom: Left-Button Drag-Lock Toggle
            dragLockButton
                .frame(height: 40)

            railHairline

            // Compact Collapse Chevron
            Button {
                collapseRail()
            } label: {
                Image(systemName: "chevron.right")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(Color.white.opacity(0.68))
                    .frame(maxWidth: .infinity)
                    .frame(height: 18)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("收起右侧外设条")
        }
        .padding(.vertical, 5)
        .padding(.horizontal, 3)
        .frame(width: railW, height: railH)
        .background(LGRoundedGlassBackground(cornerRadius: LGRadius.lg, feather: .dock))
        .position(x: containerSize.width - rightEdge - railW / 2, y: centerY)
    }

    // MARK: - Scheme B: Slim Scroll-Only Rail (仅滚轮 + 底部收起圆钮)

    private func scrollOnlyRail(availH: CGFloat, centerY: CGFloat) -> some View {
        let railW: CGFloat = 36
        let trackH: CGFloat = min(max(132, availH - 54), 192)
        let rightEdge = cutout.trailing

        return VStack(spacing: 8) {
            tactileScrollSection(showMicroLabel: true)
                .padding(.vertical, 6)
                .padding(.horizontal, 3)
                .frame(width: railW, height: trackH)
                .background(LGRoundedGlassBackground(cornerRadius: LGRadius.lg, feather: .dock))

            Button {
                collapseRail()
            } label: {
                Image(systemName: "chevron.right")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(Color.white.opacity(0.82))
                    .frame(width: 30, height: 30)
                    .background(LGCapsuleGlassBackground(feather: .dock))
                    .contentShape(Circle())
            }
            .buttonStyle(LGTactileScaleButtonStyle(scale: 0.92))
            .accessibilityLabel("收起右侧滚轮条")
        }
        .position(x: containerSize.width - rightEdge - railW / 2, y: centerY)
    }

    // MARK: - Collapsed State: Slim Right-Edge Micro-Handle

    private func collapsedMicroHandle(centerY: CGFloat) -> some View {
        let handleW: CGFloat = 16
        let handleH: CGFloat = 54
        let edgeInset: CGFloat = cutout.cutoutOnRight ? max(10, cutout.trailing - 2) : 6
        let hitW: CGFloat = 32
        let hitH: CGFloat = 76

        return ZStack(alignment: .trailing) {
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .fill(Color(red: 0.08, green: 0.13, blue: 0.21).opacity(0.74))
                .overlay(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.24), lineWidth: 0.7)
                )
                .overlay(
                    VStack(spacing: 4) {
                        Capsule()
                            .fill(LGColors.blue.opacity(0.85))
                            .frame(width: 2.5, height: 10)
                        Image(systemName: "chevron.left")
                            .font(.system(size: 9, weight: .bold))
                            .foregroundStyle(.white.opacity(0.9))
                    }
                )
                .frame(width: handleW, height: handleH)
                .shadow(color: .black.opacity(0.32), radius: 5, y: 2)
        }
        .frame(width: hitW, height: hitH, alignment: .trailing)
        .contentShape(Rectangle())
        .opacity(handleIdleDimmed ? 0.50 : 0.96)
        .position(x: containerSize.width - edgeInset - hitW / 2, y: centerY)
        .onAppear {
            scheduleHandleIdle()
        }
        .onTapGesture {
            expandRail()
        }
        .gesture(
            DragGesture(minimumDistance: 10)
                .onChanged { _ in
                    wakeHandle()
                }
                .onEnded { val in
                    if val.translation.width < -14 {
                        expandRail()
                    } else {
                        scheduleHandleIdle()
                    }
                }
        )
    }

    // MARK: - Controls

    private var rightClickButton: some View {
        VStack(spacing: 2) {
            RightClickMouseGlyph(active: rightButtonHeld)
                .frame(width: 16, height: 16)
            Text("右键")
                .font(.system(size: 9.5, weight: rightButtonHeld ? .bold : .medium))
                .foregroundStyle(rightButtonHeld ? LGColors.blue : LGColors.inkPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.85)
                .lgGlassTextShadow()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(
            RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                .fill(rightButtonHeld ? LGColors.blue.opacity(0.24) : Color.clear)
        )
        .overlay(
            RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                .strokeBorder(rightButtonHeld ? LGColors.blue.opacity(0.55) : Color.clear, lineWidth: 0.75)
        )
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { _ in
                    if !rightButtonHeld {
                        rightButtonHeld = true
                        impactLight.impactOccurred()
                        controller.onVirtualMouseButton(2, isDown: true)
                    }
                }
                .onEnded { _ in
                    if rightButtonHeld {
                        rightButtonHeld = false
                        controller.onVirtualMouseButton(2, isDown: false)
                    }
                }
        )
    }

    private var dragLockButton: some View {
        Button {
            dragLocked.toggle()
            impactLight.impactOccurred()
            controller.onVirtualMouseButton(1, isDown: dragLocked)
        } label: {
            VStack(spacing: 2) {
                DragLockGlyph(active: dragLocked)
                    .frame(width: 16, height: 16)
                Text("拖拽")
                    .font(.system(size: 9.5, weight: dragLocked ? .bold : .medium))
                    .foregroundStyle(dragLocked ? LGColors.blue : LGColors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
                    .lgGlassTextShadow()
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(
                RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                    .fill(dragLocked ? LGColors.blue.opacity(0.24) : Color.clear)
            )
            .overlay(
                RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                    .strokeBorder(dragLocked ? LGColors.blue.opacity(0.60) : Color.clear, lineWidth: 0.8)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func tactileScrollSection(showMicroLabel: Bool) -> some View {
        VStack(spacing: 2) {
            // Single-step Scroll Up nudge
            Button {
                triggerNudge(up: true)
            } label: {
                Image(systemName: "chevron.up")
                    .font(.system(size: 9.5, weight: .bold))
                    .foregroundStyle((nudgeUpActive || edgeScroll.activeDirection < 0) ? LGColors.blue : Color.white.opacity(0.76))
                    .frame(maxWidth: .infinity)
                    .frame(height: 18)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            // Recessed Knurled Scroll Groove + Glowing Thumb Pill
            GeometryReader { geo in
                let grooveH = max(44, geo.size.height)
                let thumbH: CGFloat = min(26, max(18, grooveH * 0.24))
                let maxTravel = max(4, (grooveH - thumbH) / 2 - 4)
                let tickCount = grooveH >= 80 ? 9 : 7

                ZStack {
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .fill(LGColors.drawerInsetCard)
                        .overlay(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .strokeBorder(
                                    isScrolling ? LGColors.blue.opacity(0.65) : LGColors.cardSubtleStroke,
                                    lineWidth: isScrolling ? 0.9 : 0.6
                                )
                        )

                    // Subtle knurled horizontal scroll ticks
                    VStack(spacing: 0) {
                        ForEach(0..<tickCount, id: \.self) { idx in
                            if idx > 0 { Spacer(minLength: 2) }
                            let isCenter = idx == tickCount / 2
                            Capsule()
                                .fill(Color.white.opacity(isCenter ? 0.34 : 0.18))
                                .frame(width: isCenter ? 12 : 8, height: 1.2)
                        }
                    }
                    .padding(.vertical, 8)

                    // Tactile Glowing Thumb Pill
                    Capsule()
                        .fill(
                            LinearGradient(
                                colors: isScrolling
                                    ? [LGColors.blue, LGColors.blueDeep]
                                    : [LGColors.blue.opacity(0.78), LGColors.blueDeep.opacity(0.58)],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                        .overlay(
                            Capsule()
                                .strokeBorder(Color.white.opacity(isScrolling ? 0.55 : 0.28), lineWidth: 0.6)
                        )
                        .frame(width: 14, height: thumbH)
                        .shadow(color: LGColors.blue.opacity(isScrolling ? 0.65 : 0.28), radius: isScrolling ? 7 : 3)
                        .offset(y: max(-maxTravel, min(maxTravel, thumbOffset)))
                }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 2)
                        .onChanged { val in
                            let tx = val.translation.width
                            let ty = val.translation.height
                            if scrollDragLockedMode == 0 && hypot(tx, ty) > 6 {
                                if tx > 0 && abs(tx) > abs(ty) * 1.7 {
                                    scrollDragLockedMode = 2
                                    edgeScroll.stop()
                                } else {
                                    scrollDragLockedMode = 1
                                    selectionFeedback.prepare()
                                }
                            }
                            guard scrollDragLockedMode != 2 else { return }
                            if !isScrolling { isScrolling = true }
                            let dy = ty - scrollPrevY
                            scrollPrevY = ty

                            let rawOffset = ty * 0.72
                            let edgeThreshold = max(6.0, maxTravel * 0.85)
                            let edgeDir: Int
                            let overpullPt: CGFloat
                            if ty <= -8 && (rawOffset <= -edgeThreshold || val.location.y <= 12) {
                                edgeDir = -1
                                overpullPt = max(0, max(-rawOffset - edgeThreshold, 12 - val.location.y))
                                thumbOffset = -maxTravel
                            } else if ty >= 8 && (rawOffset >= edgeThreshold || val.location.y >= grooveH - 12) {
                                edgeDir = 1
                                overpullPt = max(0, max(rawOffset - edgeThreshold, val.location.y - (grooveH - 12)))
                                thumbOffset = maxTravel
                            } else {
                                edgeDir = 0
                                overpullPt = 0
                                thumbOffset = max(-maxTravel, min(maxTravel, rawOffset))
                            }
                            edgeScroll.update(
                                direction: edgeDir,
                                overpullPt: overpullPt,
                                onScrollStep: { stepPt in
                                    controller.onVirtualMouseScroll(dyPt: stepPt)
                                },
                                onHapticTick: {
                                    selectionFeedback.selectionChanged()
                                }
                            )
                            if dy != 0 {
                                controller.onVirtualMouseScroll(dyPt: dy)
                                scrollHapticCarry += abs(dy)
                                if scrollHapticCarry >= 18 {
                                    scrollHapticCarry = 0
                                    selectionFeedback.selectionChanged()
                                }
                            }
                        }
                        .onEnded { val in
                            let wasSwipeCollapse = scrollDragLockedMode == 2 && val.translation.width > 24
                            edgeScroll.stop()
                            scrollPrevY = 0
                            scrollHapticCarry = 0
                            scrollDragLockedMode = 0
                            withAnimation(.spring(response: 0.26, dampingFraction: 0.78)) {
                                isScrolling = false
                                thumbOffset = 0
                            }
                            if wasSwipeCollapse {
                                collapseRail()
                            }
                        }
                )
            }
            .padding(.horizontal, 3)

            // Single-step Scroll Down nudge
            Button {
                triggerNudge(up: false)
            } label: {
                Image(systemName: "chevron.down")
                    .font(.system(size: 9.5, weight: .bold))
                    .foregroundStyle((nudgeDownActive || edgeScroll.activeDirection > 0) ? LGColors.blue : Color.white.opacity(0.76))
                    .frame(maxWidth: .infinity)
                    .frame(height: 18)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if showMicroLabel {
                Text("滚轮")
                    .font(.system(size: 8.5, weight: isScrolling ? .bold : .medium))
                    .foregroundStyle(isScrolling ? LGColors.blue : Color.white.opacity(0.72))
                    .lineLimit(1)
                    .lgGlassTextShadow()
                    .padding(.bottom, 1)
            }
        }
    }

    private var railHairline: some View {
        Rectangle()
            .fill(Color.white.opacity(0.14))
            .frame(height: 0.5)
            .padding(.horizontal, 6)
    }

    // MARK: - Actions & Safety Cleanup

    private func triggerNudge(up: Bool) {
        selectionFeedback.selectionChanged()
        // 40px physical delta yields a crisp, DPI-independent single scroll notch across 2x/3x screens.
        let stepPt = 40.0 / max(1.0, UIScreen.main.scale)
        controller.onVirtualMouseScroll(dyPt: up ? stepPt : -stepPt)
        if up {
            nudgeUpActive = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.14) { nudgeUpActive = false }
        } else {
            nudgeDownActive = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.14) { nudgeDownActive = false }
        }
    }

    private func collapseRail() {
        releaseActiveButtons()
        impactLight.impactOccurred()
        prefs.landscapeRightRailCollapsed = true
    }

    private func expandRail() {
        handleIdleWork?.cancel()
        handleIdleDimmed = false
        impactLight.impactOccurred()
        prefs.landscapeRightRailCollapsed = false
    }

    private func wakeHandle() {
        handleIdleWork?.cancel()
        if handleIdleDimmed {
            withAnimation(.easeOut(duration: 0.16)) {
                handleIdleDimmed = false
            }
        }
    }

    private func scheduleHandleIdle() {
        handleIdleWork?.cancel()
        handleIdleDimmed = false
        let work = DispatchWorkItem {
            withAnimation(.easeInOut(duration: 0.24)) {
                handleIdleDimmed = true
            }
        }
        handleIdleWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.0, execute: work)
    }

    private func releaseActiveButtons() {
        edgeScroll.stop()
        if rightButtonHeld {
            rightButtonHeld = false
            controller.onVirtualMouseButton(2, isDown: false)
        }
        if dragLocked {
            dragLocked = false
            controller.onVirtualMouseButton(1, isDown: false)
        }
    }
}

/// Adaptive continuous auto-scroll driver while a scroll thumb/finger is held at the top or bottom edge.
@MainActor
final class UuEdgeAutoScrollDriver: ObservableObject {
    @Published private(set) var activeDirection: Int = 0 // -1 = top edge, 0 = idle, +1 = bottom edge

    private var direction: Int = 0
    private var overpullPt: CGFloat = 0
    private var startUptime: TimeInterval = 0
    private var tickCount: Int = 0
    private var workItem: DispatchWorkItem?
    private var onScrollStep: ((CGFloat) -> Void)?
    private var onHapticTick: (() -> Void)?

    func update(
        direction newDir: Int,
        overpullPt: CGFloat,
        onScrollStep: @escaping (CGFloat) -> Void,
        onHapticTick: (() -> Void)? = nil
    ) {
        guard newDir != 0 else {
            stop()
            return
        }
        self.overpullPt = max(0, overpullPt)
        self.onScrollStep = onScrollStep
        self.onHapticTick = onHapticTick
        if direction != newDir {
            workItem?.cancel()
            direction = newDir
            activeDirection = newDir
            startUptime = ProcessInfo.processInfo.systemUptime
            tickCount = 0
            scheduleNext(delaySec: 0.085)
        }
    }

    func stop() {
        workItem?.cancel()
        workItem = nil
        direction = 0
        overpullPt = 0
        tickCount = 0
        onScrollStep = nil
        onHapticTick = nil
        if activeDirection != 0 {
            activeDirection = 0
        }
    }

    private func scheduleNext(delaySec: TimeInterval) {
        let item = DispatchWorkItem { [weak self] in
            self?.performTick()
        }
        workItem = item
        DispatchQueue.main.asyncAfter(deadline: .now() + delaySec, execute: item)
    }

    private func performTick() {
        guard direction != 0 else { return }
        let elapsed = max(0, ProcessInfo.processInfo.systemUptime - startUptime)
        let ramp = min(1.0, elapsed / 0.65)
        let pull = min(1.0, Double(overpullPt) / 36.0)
        let speed = min(1.0, 0.25 + 0.45 * ramp + 0.35 * pull)
        let deltaPx = 28.0 + 16.0 * speed
        let dyPt = CGFloat(direction) * CGFloat(deltaPx) / max(1.0, UIScreen.main.scale)
        onScrollStep?(dyPt)
        tickCount += 1
        if tickCount % 3 == 1 {
            onHapticTick?()
        }
        let nextDelay = 0.092 - 0.046 * speed
        scheduleNext(delaySec: nextDelay)
    }

    deinit {
        workItem?.cancel()
    }
}

/// Crisp vector mouse silhouette with top-right button filled for instant 右键 recognition.
private struct RightClickMouseGlyph: View {
    let active: Bool

    var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            let rect = CGRect(x: w * 0.19, y: h * 0.08, width: w * 0.62, height: h * 0.84)
            let corner = rect.width * 0.48
            let tint = active ? LGColors.blue : LGColors.inkPrimary

            // Highlight top-right button quadrant
            var rightQuad = Path()
            let midX = rect.midX
            let splitY = rect.minY + rect.height * 0.46
            rightQuad.move(to: CGPoint(x: midX, y: rect.minY))
            rightQuad.addLine(to: CGPoint(x: rect.maxX - corner, y: rect.minY))
            rightQuad.addQuadCurve(
                to: CGPoint(x: rect.maxX, y: rect.minY + corner),
                control: CGPoint(x: rect.maxX, y: rect.minY)
            )
            rightQuad.addLine(to: CGPoint(x: rect.maxX, y: splitY))
            rightQuad.addLine(to: CGPoint(x: midX, y: splitY))
            rightQuad.closeSubpath()
            ctx.fill(rightQuad, with: .color(tint.opacity(active ? 0.95 : 0.85)))

            // Outer mouse body outline
            let bodyPath = Path(roundedRect: rect, cornerRadius: corner)
            ctx.stroke(bodyPath, with: .color(tint), lineWidth: 1.35)

            // Button separator lines
            var sep = Path()
            sep.move(to: CGPoint(x: rect.minX, y: splitY))
            sep.addLine(to: CGPoint(x: rect.maxX, y: splitY))
            sep.move(to: CGPoint(x: midX, y: rect.minY))
            sep.addLine(to: CGPoint(x: midX, y: splitY))
            ctx.stroke(sep, with: .color(tint.opacity(0.85)), lineWidth: 1.1)
        }
    }
}

/// Crisp 4-way drag-lock glyph with luminous center dot when locked.
private struct DragLockGlyph: View {
    let active: Bool

    var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            let cx = w * 0.5
            let cy = h * 0.5
            let arm = min(w, h) * 0.36
            let head = min(w, h) * 0.14
            let tint = active ? LGColors.blue : LGColors.inkPrimary

            var lines = Path()
            // Vertical axis + arrows
            lines.move(to: CGPoint(x: cx, y: cy - arm))
            lines.addLine(to: CGPoint(x: cx, y: cy + arm))
            lines.move(to: CGPoint(x: cx - head, y: cy - arm + head))
            lines.addLine(to: CGPoint(x: cx, y: cy - arm))
            lines.addLine(to: CGPoint(x: cx + head, y: cy - arm + head))
            lines.move(to: CGPoint(x: cx - head, y: cy + arm - head))
            lines.addLine(to: CGPoint(x: cx, y: cy + arm))
            lines.addLine(to: CGPoint(x: cx + head, y: cy + arm - head))

            // Horizontal axis + arrows
            lines.move(to: CGPoint(x: cx - arm, y: cy))
            lines.addLine(to: CGPoint(x: cx + arm, y: cy))
            lines.move(to: CGPoint(x: cx - arm + head, y: cy - head))
            lines.addLine(to: CGPoint(x: cx - arm, y: cy))
            lines.addLine(to: CGPoint(x: cx - arm + head, y: cy + head))
            lines.move(to: CGPoint(x: cx + arm - head, y: cy - head))
            lines.addLine(to: CGPoint(x: cx + arm, y: cy))
            lines.addLine(to: CGPoint(x: cx + arm - head, y: cy + head))

            ctx.stroke(
                lines,
                with: .color(tint),
                style: StrokeStyle(lineWidth: 1.35, lineCap: .round, lineJoin: .round)
            )

            if active {
                let r: CGFloat = 2.6
                let dot = Path(ellipseIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2))
                ctx.fill(dot, with: .color(LGColors.blue))
            }
        }
    }
}
