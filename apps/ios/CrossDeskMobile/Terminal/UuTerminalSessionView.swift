import SafariServices
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// Immersive Multi-Tab Glacier Mist Terminal Workbench supporting BOTH:
/// - Track A: Standard Direct/ProxyJump SSHv2 + TOFU SHA-256 + 2FA/OTP + SFTP + Live `-L` Port Forwarding
/// - Track B: Zero-SSH Persistent P2P Remote PTY + Session Re-Attach + 0ms OOB SIGINT
struct UuTerminalSessionView: View {
    @ObservedObject var controller: UuTerminalController
    @ObservedObject var hostStore = SshHostStore.shared
    let onDismiss: () -> Void

    private var p2pAvailable: Bool { controller.isP2pAvailable }
    private var remoteDeviceName: String { controller.remoteDeviceDisplayName }

    enum ActiveSheet: String, Identifiable {
        case sftp, portForwards, snippets, p2pSessions, newHostPicker, createNewSsh, moreMenu
        var id: String { rawValue }
    }

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var focusTrigger = 0
    @State private var resignTrigger = 0
    @State private var keyboardVisible = false
    @State private var activeSheet: ActiveSheet? = nil
    @State private var pendingSheetAfterDismiss: ActiveSheet? = nil
    @State private var pendingCloseTab: TerminalTabModel? = nil
    @State private var dismissedOverlayTabIds: Set<Int32> = []
    @State private var authAnswers: [String] = []
    @State private var lastAuthChallengeKey: String = ""
    @FocusState private var focusedAuthPrompt: Int?

    private var isLight: Bool { colorScheme == .light }
    private var canvasBgColor: Color {
        isLight ? Color.white : Color(red: 0.027, green: 0.051, blue: 0.086)
    }
    private var barBgColor: Color {
        isLight
            ? Color(red: 0.945, green: 0.961, blue: 0.980).opacity(0.96)
            : Color(red: 0.043, green: 0.078, blue: 0.133).opacity(0.96)
    }
    private var barFgColor: Color {
        isLight ? Color(red: 0.11, green: 0.16, blue: 0.25) : .white
    }

    var body: some View {
        mainContent
            .onChange(of: colorScheme) { newScheme in
                controller.syncCanvasLight(newScheme == .light)
            }
            .onChange(of: controller.activeTab?.state) { newState in
                handleTabStateChange(newState)
            }
            .onAppear(perform: handleAppear)
            .onDisappear(perform: handleDisappear)
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
                if !keyboardVisible { keyboardVisible = true }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
                if keyboardVisible { keyboardVisible = false }
            }
            .sheet(item: $activeSheet, onDismiss: handleSheetDismiss) { sheet in
                sheetContent(for: sheet)
            }
        .sheet(isPresented: Binding(
            get: { controller.inAppBrowserURL != nil },
            set: { if !$0 { controller.inAppBrowserURL = nil } }
        )) {
            if let url = controller.inAppBrowserURL {
                InAppSafariView(url: url)
                    .ignoresSafeArea()
            }
        }
        .confirmationDialog(
            "关闭终端标签？",
            isPresented: Binding(
                get: { pendingCloseTab != nil },
                set: { if !$0 { pendingCloseTab = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let tab = pendingCloseTab {
                Button(L10n.tr(tab.isP2p ? "仅关闭标签（保留远端后台）" : "关闭并断开 SSH"), role: .destructive) {
                    controller.closeTab(tab.tabId, terminateRemote: false)
                    pendingCloseTab = nil
                }
                if tab.isP2p {
                    Button("关闭并终止远端 Shell", role: .destructive) {
                        controller.closeTab(tab.tabId, terminateRemote: true)
                        pendingCloseTab = nil
                    }
                }
                Button("取消", role: .cancel) { pendingCloseTab = nil }
            }
        } message: {
            if let tab = pendingCloseTab {
                Text(tab.isP2p
                     ? L10n.tr("你可以仅收起此标签让远端任务继续运行，或彻底终止远端 Shell 进程。")
                     : L10n.format("关闭将断开与 {0} 的 SSH 会话与活动端口转发。", tab.title))
            }
        }
    }

    @ViewBuilder
    private var mainContent: some View {
        GeometryReader { safeProxy in
            let safeInsets = safeProxy.safeAreaInsets
            let cutout = LGCutoutInsets.resolve(
                safeInsets: safeInsets,
                containerSize: CGSize(
                    width: safeProxy.size.width + safeInsets.leading + safeInsets.trailing,
                    height: safeProxy.size.height + safeInsets.top + safeInsets.bottom
                ),
                baseHorizontal: 10
            )
            let edgeLead = cutout.isLandscape ? cutout.leading : 10
            let edgeTrail = cutout.isLandscape ? cutout.trailing : 10
            let stageLead = cutout.isLandscape ? (cutout.cutoutOnRight ? 0 : safeInsets.leading) : 0
            let stageTrail = cutout.isLandscape ? (cutout.cutoutOnRight ? safeInsets.trailing : 0) : 0

            ZStack {
                canvasBgColor
                    .ignoresSafeArea()

                VStack(spacing: 0) {
                    topBar(leadingInset: edgeLead, trailingInset: edgeTrail)

                    terminalStageView
                        .padding(.leading, stageLead)
                        .padding(.trailing, stageTrail)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)

                    UuTerminalExtraKeyBar(
                        isLight: isLight,
                        ctrlState: controller.ctrlState,
                        altState: controller.altState,
                        keyboardVisible: keyboardVisible,
                        leadingInset: max(6, edgeLead),
                        trailingInset: max(6, edgeTrail),
                        onSendSpecial: { controller.sendSpecialKey($0) },
                        onSendText: { controller.sendText($0) },
                        onSendCtrlC: { controller.sendCtrlC() },
                        onTapCtrl: { controller.tapCtrl() },
                        onTapAlt: { controller.tapAlt() },
                        onPaste: { controller.pasteFromClipboard() },
                        onOpenSnippets: {
                            activeSheet = .snippets
                        },
                        onToggleKeyboard: {
                            if keyboardVisible {
                                resignTrigger += 1
                            } else {
                                focusTrigger += 1
                            }
                        }
                    )
                }
                .ignoresSafeArea(edges: cutout.isLandscape ? [.leading, .trailing] : [])

                if let tab = controller.activeTab, let prompt = tab.hostKeyPrompt, tab.isAwaitingHostKey {
                    tofuOverlay(tabId: tab.tabId, prompt: prompt)
                }

                if let tab = controller.activeTab, let challenge = tab.authChallenge, tab.isAwaitingAuthChallenge {
                    authChallengeOverlay(tabId: tab.tabId, challenge: challenge)
                        .id(lastAuthChallengeKey)
                }
            }
        }
    }

    private var terminalStageView: some View {
        ZStack(alignment: .top) {
            if let tab = controller.activeTab {
                UuTerminalCanvasView(
                    controller: controller,
                    activeTabId: tab.tabId,
                    canvasLight: isLight,
                    fontSize: controller.fontSize,
                    focusTrigger: focusTrigger,
                    resignTrigger: resignTrigger,
                    onFirstResponderChanged: { _ in }
                )

                if tab.isConnecting {
                    statusOverlay(
                        icon: "bolt.horizontal.circle",
                        title: L10n.tr("正在建立终端会话…"),
                        subtitle: tab.subtitle,
                        accent: LGColors.blue,
                        showProgress: true,
                        showReconnect: false,
                        dismissible: false,
                        tabId: tab.tabId
                    )
                } else if tab.isError && !dismissedOverlayTabIds.contains(tab.tabId) {
                    statusOverlay(
                        icon: "exclamationmark.triangle.fill",
                        title: L10n.tr("终端连接失败"),
                        subtitle: tab.lastError.isEmpty ? L10n.tr("请检查网络或认证凭据") : tab.lastError,
                        accent: LGColors.coral,
                        showProgress: false,
                        showReconnect: true,
                        dismissible: true,
                        tabId: tab.tabId
                    )
                } else if tab.isExited {
                    VStack {
                        Spacer()
                        HStack(spacing: 10) {
                            Text(L10n.format("进程已退出 (code: {0})", tab.exitCode ?? 0))
                                .font(LGFonts.mono(12))
                                .foregroundStyle(barFgColor)
                            Button(L10n.tr(tab.isP2p ? "新建会话" : "重新连接")) {
                                controller.reconnectActiveTab()
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(
                            Capsule(style: .continuous)
                                .fill(isLight
                                      ? Color(red: 0.99, green: 0.97, blue: 0.92).opacity(0.97)
                                      : Color(red: 0.10, green: 0.14, blue: 0.22).opacity(0.96))
                        )
                        .overlay(
                            Capsule(style: .continuous)
                                .strokeBorder(LGColors.amber.opacity(isLight ? 0.65 : 0.55), lineWidth: 0.85)
                        )
                        .shadow(color: Color.black.opacity(isLight ? 0.14 : 0.34), radius: 8, y: 3)
                        .padding(.bottom, 12)
                    }
                }
            } else {
                emptyTerminalView
            }

            topHudStack

            if controller.activeScrollOffset > 0 {
                VStack {
                    Spacer()
                    Button {
                        TerminalHaptics.light()
                        if let id = controller.activeTabId {
                            controller.setScrollOffset(0, for: id)
                        }
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "arrow.down.to.line")
                                .font(.system(size: 11, weight: .bold))
                            Text(L10n.format("历史回滚 +{0} 行 · 回到底部", controller.activeScrollOffset))
                                .font(LGFonts.mono(11.5, bold: true))
                        }
                        .foregroundStyle(.white)
                        .padding(.horizontal, 13)
                        .padding(.vertical, 7)
                        .background(
                            Capsule(style: .continuous)
                                .fill(isLight
                                      ? Color(red: 0.11, green: 0.35, blue: 0.88).opacity(0.96)
                                      : Color(red: 0.08, green: 0.24, blue: 0.46).opacity(0.96))
                        )
                        .overlay(
                            Capsule(style: .continuous)
                                .strokeBorder(isLight ? Color.white.opacity(0.28) : LGColors.cyan.opacity(0.55), lineWidth: 0.75)
                        )
                        .shadow(color: Color.black.opacity(isLight ? 0.20 : 0.42), radius: 8, y: 3)
                    }
                    .buttonStyle(.plain)
                    .padding(.bottom, controller.activeTab?.isExited == true ? 62 : 12)
                }
                .transition(.opacity)
            }
        }
    }

    private var topHudStack: some View {
        VStack(spacing: 6) {
            SftpMiniTransferBanner(
                sftpTransfer: controller.sftpTransfer,
                isLight: isLight,
                hiddenWhileSheetOpen: activeSheet == .sftp,
                onOpenSheet: { activeSheet = .sftp },
                onCancel: { controller.cancelActiveSftpTransfer() }
            )

            if let hud = controller.fontSizeHudText {
                Text(L10n.format("字号 {0}", hud))
                    .font(LGFonts.mono(12, bold: true))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 13)
                    .padding(.vertical, 6)
                    .background(
                        Capsule(style: .continuous)
                            .fill(isLight
                                  ? Color(red: 0.04, green: 0.45, blue: 0.62).opacity(0.96)
                                  : Color(red: 0.06, green: 0.23, blue: 0.36).opacity(0.96))
                    )
                    .overlay(
                        Capsule(style: .continuous)
                            .strokeBorder(isLight ? Color.white.opacity(0.24) : LGColors.cyan.opacity(0.50), lineWidth: 0.7)
                    )
                    .shadow(color: Color.black.opacity(isLight ? 0.18 : 0.38), radius: 6, y: 2)
                    .transition(.opacity)
            }

            if let toast = controller.toastMessage {
                Text(toast)
                    .font(LGFonts.micro(12, bold: true))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(
                        Capsule(style: .continuous)
                            .fill(isLight
                                  ? Color(red: 0.09, green: 0.15, blue: 0.25).opacity(0.94)
                                  : Color(red: 0.10, green: 0.18, blue: 0.30).opacity(0.96))
                    )
                    .overlay(
                        Capsule(style: .continuous)
                            .strokeBorder(Color.white.opacity(isLight ? 0.18 : 0.22), lineWidth: 0.7)
                    )
                    .shadow(color: Color.black.opacity(isLight ? 0.20 : 0.40), radius: 8, y: 3)
                    .transition(.opacity)
            }
        }
        .padding(.top, 10)
        .animation(.easeOut(duration: 0.16), value: controller.toastMessage)
        .animation(.easeOut(duration: 0.16), value: controller.fontSizeHudText)
    }

    private func handleTabStateChange(_ newState: Int?) {
        if newState == 2 || newState == 3 || newState == 5 {
            resignTrigger += 1
        }
        if newState == 1, let id = controller.activeTabId {
            dismissedOverlayTabIds.remove(id)
            if activeSheet == nil {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) {
                    if controller.activeTab?.isConnected == true && activeSheet == nil {
                        focusTrigger += 1
                    }
                }
            }
        }
        if newState == 5, let tab = controller.activeTab, let ch = tab.authChallenge {
            let promptSig = ch.prompts.map(\.text).joined(separator: "|")
            let key = "\(tab.tabId):\(ch.name):\(ch.instruction):\(promptSig)"
            if lastAuthChallengeKey != key {
                lastAuthChallengeKey = key
                authAnswers = Array(repeating: "", count: max(1, ch.prompts.count))
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                    focusedAuthPrompt = 0
                }
            }
        }
    }

    private func handleAppear() {
        controller.syncCanvasLight(colorScheme == .light)
        AppOrientation.allowTerminalRotation()
        UIApplication.shared.isIdleTimerDisabled = controller.keepScreenAwake
        if p2pAvailable { controller.requestP2pSessionList() }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
            if controller.activeTab?.isConnected == true {
                focusTrigger += 1
            }
        }
    }

    private func handleDisappear() {
        UIApplication.shared.isIdleTimerDisabled = false
        AppOrientation.endTerminalRotation()
        controller.scheduleHeadlessDisconnectIfIdle()
    }

    private func handleSheetDismiss() {
        if let next = pendingSheetAfterDismiss {
            pendingSheetAfterDismiss = nil
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) {
                activeSheet = next
            }
        }
    }

    @ViewBuilder
    private func sheetContent(for sheet: ActiveSheet) -> some View {
        switch sheet {
        case .sftp:
            SftpBrowserSheet(controller: controller)
                .presentationDetents([.large])
        case .portForwards:
            PortForwardsSheet(controller: controller)
                .presentationDetents([.medium, .large])
        case .snippets:
            SnippetsSheet(controller: controller, store: hostStore)
                .presentationDetents([.medium, .large])
        case .p2pSessions:
            P2pSessionsSheet(controller: controller, remoteDeviceName: remoteDeviceName)
                .presentationDetents([.medium, .large])
        case .newHostPicker:
            let linkedDevID = controller.linkedP2pDeviceID ?? controller.remoteSession?.currentRemoteID
            let linkedSsh = (linkedDevID?.isEmpty == false)
                ? hostStore.fallbackConfig(forDeviceID: linkedDevID!)
                : nil
            NewTerminalHostPickerSheet(
                hostStore: hostStore,
                p2pAvailable: p2pAvailable,
                remoteDeviceName: remoteDeviceName,
                linkedSshFallback: linkedSsh,
                onPickSsh: { host in
                    activeSheet = nil
                    controller.openSshHost(host)
                },
                onCreateNewSsh: {
                    pendingSheetAfterDismiss = .createNewSsh
                    activeSheet = nil
                },
                onOpenP2p: {
                    activeSheet = nil
                    controller.openP2pTerminal(title: remoteDeviceName.isEmpty ? L10n.tr("P2P 终端") : remoteDeviceName)
                }
            )
            .presentationDetents([.medium, .large])
        case .createNewSsh:
            SshHostEditorSheet { saved in
                controller.openSshHost(saved)
            }
        case .moreMenu:
            TerminalMoreSheet(
                controller: controller,
                onUpgradeToDesktop: {
                    activeSheet = nil
                    onDismiss()
                    controller.remoteSession?.upgradeTerminalSessionToDesktop()
                }
            )
            .presentationDetents([.large])
            .presentationDragIndicator(.visible)
        }
    }

    private var emptyTerminalView: some View {
        VStack(spacing: 14) {
            Image(systemName: "terminal")
                .font(.system(size: 36, weight: .light))
                .foregroundStyle(LGColors.blue)
            Text("当前没有打开的终端标签")
                .font(LGFonts.headline(16))
                .foregroundStyle(barFgColor)
            HStack(spacing: 10) {
                if p2pAvailable {
                    Button("新建 P2P 终端") {
                        controller.openP2pTerminal(title: remoteDeviceName.isEmpty ? L10n.tr("P2P 终端") : remoteDeviceName)
                    }
                    .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                }
                Button("连接 SSH 主机") {
                    activeSheet = .newHostPicker
                }
                .buttonStyle(LGSecondaryGlassButtonStyle(compact: true))
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - Top Tab & Tool Bar

    private func topBar(leadingInset: CGFloat, trailingInset: CGFloat) -> some View {
        HStack(spacing: 4) {
            Button {
                TerminalHaptics.light()
                onDismiss()
            } label: {
                Image(systemName: "chevron.down")
                    .font(.system(size: 13.5, weight: .bold))
                    .foregroundStyle(barFgColor)
                    .frame(width: 34, height: 34)
                    .background((isLight ? Color.black : Color.white).opacity(0.08), in: Circle())
                    .frame(width: 44, height: 40)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("返回")

            // Multi-Tab Strip
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(controller.tabs) { tab in
                        tabChip(tab)
                    }

                    Button {
                        TerminalHaptics.light()
                        activeSheet = .newHostPicker
                    } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(LGColors.blue)
                            .frame(width: 32, height: 32)
                            .background(LGColors.blue.opacity(0.15), in: Circle())
                            .frame(width: 40, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("新建终端标签")
                }
            }

            // Right Action Buttons (44pt minimum hit areas)
            if let tab = controller.activeTab {
                if tab.isSsh {
                    topIconBtn(
                        icon: "folder.fill",
                        tint: tab.isConnected ? LGColors.blue : barFgColor.opacity(0.32),
                        label: "SFTP"
                    ) {
                        guard tab.isConnected else {
                            controller.showToast(NSLocalizedString("请先建立 SSH 连接后再使用 SFTP 文件管理", comment: ""))
                            return
                        }
                        activeSheet = .sftp
                    }
                    topIconBtn(
                        icon: "arrow.left.arrow.right.circle",
                        tint: !tab.isConnected ? barFgColor.opacity(0.32)
                            : (controller.portForwards.isEmpty ? barFgColor.opacity(0.72) : LGColors.emerald),
                        label: L10n.tr("端口转发")
                    ) {
                        guard tab.isConnected else {
                            controller.showToast(NSLocalizedString("请先建立 SSH 连接后再管理端口转发", comment: ""))
                            return
                        }
                        controller.refreshPortForwards()
                        activeSheet = .portForwards
                    }
                } else if tab.isP2p {
                    topIconBtn(icon: "rectangle.stack", tint: LGColors.emerald, label: L10n.tr("远端会话")) {
                        controller.requestP2pSessionList()
                        activeSheet = .p2pSessions
                    }
                }
            }

            Button {
                TerminalHaptics.light()
                activeSheet = .moreMenu
            } label: {
                Image(systemName: "ellipsis.circle")
                    .font(.system(size: 16.5, weight: .semibold))
                    .foregroundStyle(barFgColor.opacity(0.85))
                    .frame(width: 40, height: 40)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("终端更多设置")
        }
        .padding(.leading, max(6, leadingInset))
        .padding(.trailing, max(6, trailingInset))
        .padding(.vertical, 4)
        .background(barBgColor.ignoresSafeArea(edges: .top))
        .overlay(alignment: .bottom) {
            Rectangle()
                .fill(isLight ? Color.black.opacity(0.09) : Color(red: 0.73, green: 0.90, blue: 0.99).opacity(0.14))
                .frame(height: 0.6)
        }
    }

    private func tabChip(_ tab: TerminalTabModel) -> some View {
        let selected = (controller.activeTabId == tab.tabId)
        let trackAccent: Color = tab.isP2p ? LGColors.emerald : LGColors.blue
        let fillCol: Color = selected
            ? LGColors.blue.opacity(isLight ? 0.16 : 0.22)
            : (isLight ? Color.black.opacity(0.05) : Color.white.opacity(0.07))
        let strokeCol: Color = selected
            ? LGColors.blue.opacity(0.55)
            : (isLight ? Color.black.opacity(0.10) : Color.white.opacity(0.12))
        return HStack(spacing: 5) {
            Circle()
                .fill(tabStatusColor(tab))
                .frame(width: 6, height: 6)
            Text(tab.isP2p ? "P2P" : "SSH")
                .font(LGFonts.mono(9.5, bold: true))
                .foregroundStyle(trackAccent)
                .padding(.horizontal, 4)
                .padding(.vertical, 1)
                .background(trackAccent.opacity(0.18), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
            Text(tab.title.isEmpty ? tab.subtitle : tab.title)
                .font(LGFonts.micro(11.5, bold: selected))
                .foregroundStyle(selected ? barFgColor : barFgColor.opacity(0.65))
                .lineLimit(1)
            // Show close button ONLY on active tab so tapping inactive tabs never accidentally closes them!
            if selected {
                Button {
                    if tab.isConnected {
                        pendingCloseTab = tab
                    } else {
                        controller.closeTab(tab.tabId, terminateRemote: false)
                    }
                } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 9, weight: .bold))
                        .foregroundStyle(barFgColor.opacity(0.62))
                        .frame(width: 20, height: 20)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.leading, 8)
        .padding(.trailing, selected ? 5 : 9)
        .frame(height: 30)
        .background(Capsule(style: .continuous).fill(fillCol))
        .overlay(Capsule(style: .continuous).strokeBorder(strokeCol, lineWidth: 0.6))
        .onTapGesture {
            controller.selectTab(tab.tabId)
        }
    }

    private func topIconBtn(icon: String, tint: Color, label: String, action: @escaping () -> Void) -> some View {
        Button {
            TerminalHaptics.light()
            action()
        } label: {
            Image(systemName: icon)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 34, height: 34)
                .background((isLight ? Color.black : Color.white).opacity(0.08), in: Circle())
                .frame(width: 40, height: 40)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }

    private func tabStatusColor(_ tab: TerminalTabModel) -> Color {
        if tab.isConnected { return LGColors.emerald }
        if tab.isConnecting || tab.isAwaitingHostKey || tab.isAwaitingAuthChallenge { return LGColors.amber }
        return LGColors.coral
    }

    private func statusOverlay(icon: String, title: String, subtitle: String, accent: Color,
                               showProgress: Bool, showReconnect: Bool, dismissible: Bool, tabId: Int32) -> some View {
        VStack(spacing: 12) {
            if showProgress {
                ProgressView().controlSize(.large).tint(accent)
            } else {
                Image(systemName: icon)
                    .font(.system(size: 30))
                    .foregroundStyle(accent)
            }
            Text(title)
                .font(LGFonts.headline(16, bold: true))
                .foregroundStyle(barFgColor)
            if !subtitle.isEmpty {
                Text(subtitle)
                    .font(LGFonts.mono(12))
                    .foregroundStyle(isLight ? Color(red: 0.25, green: 0.34, blue: 0.45) : Color.white.opacity(0.78))
                    .multilineTextAlignment(.center)
                    .lineLimit(5)
            }
            HStack(spacing: 10) {
                if showReconnect {
                    Button("重新连接") {
                        dismissedOverlayTabIds.remove(tabId)
                        controller.reconnectActiveTab()
                    }
                    .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                }
                if dismissible {
                    Button("查看输出") {
                        dismissedOverlayTabIds.insert(tabId)
                    }
                    .buttonStyle(LGSecondaryGlassButtonStyle(compact: true))
                }
            }
            .padding(.top, 4)
        }
        .padding(22)
        .frame(maxWidth: 340)
        .background(
            RoundedRectangle(cornerRadius: LGRadius.xl, style: .continuous)
                .fill(isLight
                      ? Color(red: 0.975, green: 0.985, blue: 0.998).opacity(0.97)
                      : Color(red: 0.065, green: 0.105, blue: 0.175).opacity(0.96))
        )
        .overlay(
            RoundedRectangle(cornerRadius: LGRadius.xl, style: .continuous)
                .strokeBorder(accent.opacity(isLight ? 0.38 : 0.45), lineWidth: 0.9)
        )
        .shadow(color: Color.black.opacity(isLight ? 0.14 : 0.42), radius: 16, y: 6)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - Strict TOFU Verification / Key-Changed Warning Modal

    private func tofuOverlay(tabId: Int32, prompt: SshHostKeyPromptModel) -> some View {
        ZStack {
            Color.black.opacity(0.68).ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 10) {
                        Image(systemName: prompt.isChanged ? "exclamationmark.shield.fill" : "checkmark.shield.fill")
                            .font(.system(size: 24))
                            .foregroundStyle(prompt.isChanged ? LGColors.coral : LGColors.blue)
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(L10n.tr(prompt.isChanged ? "警告：主机公钥指纹已变更！" : "首次连接，请核对主机指纹"))
                                    .font(LGFonts.headline(15.5, bold: true))
                                    .foregroundStyle(prompt.isChanged ? LGColors.coral : .white)
                                if prompt.jumpHopIndex >= 0 {
                                    LGMicroBadge(text: L10n.format("跳板 #{0}", prompt.jumpHopIndex + 1), active: true, accent: LGColors.amber)
                                }
                            }
                            Text("\(prompt.host):\(prompt.port) · \(prompt.algorithm)")
                                .font(LGFonts.mono(12))
                                .foregroundStyle(Color.white.opacity(0.72))
                        }
                    }

                    if prompt.isChanged {
                        Text("远程服务器身份与此前固定记录不符，可能存在重装系统或中间人攻击 (MITM) 风险。请核实后再决定是否信任新指纹。")
                            .font(.system(size: 13))
                            .foregroundStyle(Color.white.opacity(0.86))

                        VStack(alignment: .leading, spacing: 6) {
                            Text("已固定旧指纹：").font(.caption.bold()).foregroundStyle(Color.white.opacity(0.65))
                            Text(prompt.expectedFingerprintSha256)
                                .font(LGFonts.mono(11))
                                .foregroundStyle(LGColors.amber)
                                .textSelection(.enabled)
                            Text("当前收到新指纹：").font(.caption.bold()).foregroundStyle(Color.white.opacity(0.65))
                            Text(prompt.fingerprintSha256)
                                .font(LGFonts.mono(11))
                                .foregroundStyle(LGColors.coral)
                                .textSelection(.enabled)
                        }
                        .padding(10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color.black.opacity(0.35), in: RoundedRectangle(cornerRadius: 10))
                    } else {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("SHA-256 指纹：").font(.caption.bold()).foregroundStyle(Color.white.opacity(0.68))
                            Text(prompt.fingerprintSha256)
                                .font(LGFonts.mono(11.5))
                                .foregroundStyle(LGColors.emerald)
                                .textSelection(.enabled)
                        }
                        .padding(10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color.black.opacity(0.35), in: RoundedRectangle(cornerRadius: 10))
                    }

                    HStack(spacing: 10) {
                        if prompt.isChanged {
                            Button {
                                controller.closeTab(tabId, terminateRemote: false)
                            } label: {
                                Text("断开（推荐）")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle())

                            Button(role: .destructive) {
                                controller.acceptHostKeyAndReconnect(tabId: tabId, prompt: prompt)
                            } label: {
                                Text("接受风险并更新")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGSecondaryGlassButtonStyle(accent: LGColors.coral))
                        } else {
                            Button {
                                controller.closeTab(tabId, terminateRemote: false)
                            } label: {
                                Text("取消")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGSecondaryGlassButtonStyle())

                            Button {
                                controller.acceptHostKeyAndReconnect(tabId: tabId, prompt: prompt)
                            } label: {
                                Text("信任并连接")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle())
                        }
                    }
                }
                .padding(20)
                .frame(maxWidth: 380)
                .background(
                    ZStack {
                        RoundedRectangle(cornerRadius: LGRadius.xxl, style: .continuous)
                            .fill(Color(red: 0.065, green: 0.105, blue: 0.175).opacity(0.96))
                        LGRoundedGlassBackground(
                            cornerRadius: LGRadius.xxl,
                            feather: .heroCard,
                            accentGlow: prompt.isChanged ? LGColors.coral : LGColors.blue
                        )
                    }
                )
                .padding(.horizontal, 18)
                .padding(.vertical, 24)
                .frame(maxWidth: .infinity)
            }
            .environment(\.colorScheme, .dark)
        }
    }

    // MARK: - Live 2FA / Keyboard-Interactive Auth Challenge Modal

    private func authChallengeOverlay(tabId: Int32, challenge: SshAuthChallengeModel) -> some View {
        let promptCount = max(1, challenge.prompts.count)
        return ZStack {
            Color.black.opacity(0.68).ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 10) {
                        Image(systemName: "lock.shield.fill")
                            .font(.system(size: 24))
                            .foregroundStyle(LGColors.cyan)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(challenge.name.isEmpty ? L10n.tr("交互式身份验证 (2FA)") : challenge.name)
                                .font(LGFonts.headline(16, bold: true))
                                .foregroundStyle(.white)
                            Text("\(challenge.host):\(challenge.port)")
                                .font(LGFonts.mono(12))
                                .foregroundStyle(Color.white.opacity(0.72))
                        }
                    }

                    if !challenge.instruction.isEmpty {
                        Text(challenge.instruction)
                            .font(.system(size: 13))
                            .foregroundStyle(Color.white.opacity(0.86))
                            .padding(10)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(Color.black.opacity(0.32), in: RoundedRectangle(cornerRadius: 10))
                    }

                    ForEach(0..<promptCount, id: \.self) { idx in
                        let prompt = idx < challenge.prompts.count
                            ? challenge.prompts[idx]
                            : SshKbdPromptModel(text: L10n.tr("验证码"), echo: true)
                        let binding = Binding<String>(
                            get: { idx < authAnswers.count ? authAnswers[idx] : "" },
                            set: { val in
                                if authAnswers.count < promptCount {
                                    authAnswers = Array(repeating: "", count: promptCount)
                                }
                                authAnswers[idx] = val
                            }
                        )
                        VStack(alignment: .leading, spacing: 5) {
                            Text(prompt.text.isEmpty ? L10n.tr("验证码") : prompt.text)
                                .font(.caption.bold())
                                .foregroundStyle(Color.white.opacity(0.78))
                            Group {
                                if prompt.echo {
                                    TextField("请输入一次性验证码或回答", text: binding)
                                } else {
                                    SecureField("请输入口令 / 密码", text: binding)
                                }
                            }
                            .focused($focusedAuthPrompt, equals: idx)
                            .submitLabel(idx == promptCount - 1 ? .done : .next)
                            .onSubmit {
                                if idx < promptCount - 1 {
                                    focusedAuthPrompt = idx + 1
                                } else {
                                    let payload = (0..<promptCount).map { $0 < authAnswers.count ? authAnswers[$0] : "" }
                                    controller.submitAuthChallenge(tabId: tabId, answers: payload)
                                    authAnswers = []
                                    lastAuthChallengeKey = ""
                                }
                            }
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .font(LGFonts.mono(14))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12)
                            .frame(height: 40)
                            .background(Color.white.opacity(0.10), in: RoundedRectangle(cornerRadius: 10))
                            .overlay(
                                RoundedRectangle(cornerRadius: 10)
                                    .strokeBorder(LGColors.cyan.opacity(0.45), lineWidth: 0.7)
                            )
                        }
                    }
                    .onAppear {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) {
                            focusedAuthPrompt = 0
                        }
                    }

                    HStack(spacing: 10) {
                        Button {
                            controller.cancelAuthChallenge(tabId: tabId)
                            authAnswers = []
                        } label: {
                            Text("取消")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(LGSecondaryGlassButtonStyle())

                        Button {
                            let payload = (0..<promptCount).map { $0 < authAnswers.count ? authAnswers[$0] : "" }
                            controller.submitAuthChallenge(tabId: tabId, answers: payload)
                            authAnswers = []
                            lastAuthChallengeKey = ""
                        } label: {
                            Text("提交验证")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(LGPrimaryGlassButtonStyle())
                    }
                }
                .padding(20)
                .frame(maxWidth: 380)
                .background(
                    ZStack {
                        RoundedRectangle(cornerRadius: LGRadius.xxl, style: .continuous)
                            .fill(Color(red: 0.065, green: 0.105, blue: 0.175).opacity(0.96))
                        LGRoundedGlassBackground(
                            cornerRadius: LGRadius.xxl,
                            feather: .heroCard,
                            accentGlow: LGColors.cyan
                        )
                    }
                )
                .padding(.horizontal, 18)
                .padding(.vertical, 24)
                .frame(maxWidth: .infinity)
            }
            .environment(\.colorScheme, .dark)
        }
    }
}

// MARK: - In-App SFSafariViewController (keeps -L 1455 OAuth tunnel alive without backgrounding!)

private struct InAppSafariView: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> SFSafariViewController {
        let vc = SFSafariViewController(url: url)
        vc.dismissButtonStyle = .done
        return vc
    }
    func updateUIViewController(_ uiViewController: SFSafariViewController, context: Context) {}
}

// MARK: - Compact SFTP Mini Transfer Banner (shown on terminal stage when SFTP sheet is dismissed mid-transfer)

private struct SftpMiniTransferBanner: View {
    @ObservedObject var sftpTransfer: SftpTransferState
    let isLight: Bool
    let hiddenWhileSheetOpen: Bool
    let onOpenSheet: () -> Void
    let onCancel: () -> Void

    var body: some View {
        if !hiddenWhileSheetOpen, sftpTransfer.activeTransferId != nil {
            HStack(spacing: 8) {
                ProgressView()
                    .controlSize(.mini)
                    .tint(LGColors.blue)
                VStack(alignment: .leading, spacing: 2) {
                    Text(sftpTransfer.label)
                        .font(LGFonts.micro(11, bold: true))
                        .foregroundStyle(isLight ? Color(red: 0.11, green: 0.16, blue: 0.25) : .white)
                        .lineLimit(1)
                    ProgressView(value: sftpTransfer.fraction)
                        .tint(LGColors.blue)
                        .frame(width: 120)
                }
                if !sftpTransfer.bytesText.isEmpty {
                    Text(sftpTransfer.bytesText)
                        .font(LGFonts.mono(10))
                        .foregroundStyle(isLight ? Color(red: 0.25, green: 0.34, blue: 0.45) : Color.white.opacity(0.76))
                }
                Button {
                    onCancel()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 14))
                        .foregroundStyle(LGColors.coral)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(
                Capsule(style: .continuous)
                    .fill(isLight
                          ? Color(red: 0.96, green: 0.98, blue: 1.0).opacity(0.96)
                          : Color(red: 0.08, green: 0.14, blue: 0.24).opacity(0.96))
            )
            .overlay(
                Capsule(style: .continuous)
                    .strokeBorder(LGColors.blue.opacity(0.45), lineWidth: 0.7)
            )
            .shadow(color: Color.black.opacity(isLight ? 0.14 : 0.36), radius: 8, y: 3)
            .onTapGesture { onOpenSheet() }
        }
    }
}

// MARK: - SFTP File Manager Sheet (Glacier Mist + Canonical Path + Live Progress/Cancel + Confirm Delete)

private struct SftpBrowserSheet: View {
    @ObservedObject var controller: UuTerminalController
    @ObservedObject private var sftpTransfer: SftpTransferState
    @Environment(\.dismiss) private var dismiss

    init(controller: UuTerminalController) {
        self.controller = controller
        self._sftpTransfer = ObservedObject(wrappedValue: controller.sftpTransfer)
    }

    @State private var currentPath = "~"
    @State private var entries: [SftpEntryModel] = []
    @State private var searchQuery = ""
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var uploadingPicker = false
    @State private var mkdirAlert = false
    @State private var newDirName = ""
    @State private var renameTarget: SftpEntryModel?
    @State private var renameDraft = ""
    @State private var deleteTarget: SftpEntryModel?
    @State private var shareURL: URL?

    private var filteredEntries: [SftpEntryModel] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return entries }
        return entries.filter { $0.name.localizedCaseInsensitiveContains(q) }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                // Path Breadcrumb Bar
                HStack(spacing: 8) {
                    Button {
                        Task { await loadDir("~") }
                    } label: {
                        Image(systemName: "house.fill")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(LGColors.cyan)
                            .frame(width: 28, height: 28)
                    }
                    Button {
                        navigateUp()
                    } label: {
                        Image(systemName: "arrow.up.circle.fill")
                            .font(.system(size: 18))
                            .foregroundStyle(LGColors.blue)
                    }
                    .disabled(currentPath == "/")

                    Text(currentPath)
                        .font(LGFonts.mono(12.5))
                        .lineLimit(1)
                        .truncationMode(.head)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    Button {
                        Task { await loadDir(currentPath) }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 14, weight: .semibold))
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(Color(uiColor: .secondarySystemGroupedBackground))

                // Live Tracked SFTP Progress Bar with Cancel (isolated observable state!)
                if sftpTransfer.activeTransferId != nil {
                    VStack(spacing: 6) {
                        HStack {
                            Text(sftpTransfer.label)
                                .font(LGFonts.micro(12, bold: true))
                                .lineLimit(1)
                            Spacer()
                            Text(sftpTransfer.bytesText)
                                .font(LGFonts.mono(11))
                                .foregroundStyle(.secondary)
                            Button("取消", role: .destructive) {
                                controller.cancelActiveSftpTransfer()
                            }
                            .font(.caption.bold())
                        }
                        ProgressView(value: sftpTransfer.fraction)
                            .tint(LGColors.blue)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(LGColors.blue.opacity(0.12))
                }

                if let errorMessage {
                    Text(errorMessage)
                        .font(.caption)
                        .foregroundStyle(LGColors.coral)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                }

                if loading && entries.isEmpty {
                    ProgressView("正在读取远端目录…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    List {
                        ForEach(filteredEntries) { entry in
                            HStack(spacing: 10) {
                                Image(systemName: entry.isDir ? "folder.fill" : "doc.text")
                                    .foregroundStyle(entry.isDir ? LGColors.blue : LGColors.inkSecondary)
                                    .frame(width: 24)
                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 5) {
                                        Text(entry.name)
                                            .font(LGFonts.headline(14))
                                            .lineLimit(1)
                                        if entry.isSymlink {
                                            Text("↗")
                                                .font(.caption.bold())
                                                .foregroundStyle(LGColors.cyan)
                                        }
                                    }
                                    let sizePart = entry.isDir ? L10n.tr("目录") : ByteCountFormatter.string(fromByteCount: Int64(entry.size), countStyle: .file)
                                    let linkPart = (entry.isSymlink && !entry.linkTarget.isEmpty) ? " → \(entry.linkTarget)" : ""
                                    Text("\(entry.permissionString) · \(sizePart)\(linkPart)")
                                        .font(LGFonts.mono(11))
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer()
                                if entry.isDir {
                                    Image(systemName: "chevron.right")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .contentShape(Rectangle())
                            .onTapGesture {
                                if entry.isDir {
                                    Task { await loadDir(entry.path) }
                                } else if sftpTransfer.activeTransferId == nil {
                                    Task { await downloadAndShare(entry) }
                                }
                            }
                            .contextMenu {
                                if !entry.isDir {
                                    Button {
                                        Task { await downloadAndShare(entry) }
                                    } label: { Label("下载并分享", systemImage: "square.and.arrow.down") }
                                    .disabled(sftpTransfer.activeTransferId != nil)
                                }
                                Button {
                                    renameTarget = entry
                                    renameDraft = entry.name
                                } label: { Label("重命名", systemImage: "pencil") }
                                Button(role: .destructive) {
                                    deleteTarget = entry
                                } label: { Label("删除", systemImage: "trash") }
                            }
                            .listRowBackground(MobileTheme.opaqueSurface)
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                }
            }
            .frame(maxWidth: 760)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(LGAuroraBackground(preset: .substageIndigo))
            .searchable(text: $searchQuery, prompt: "筛选当前目录")
            .navigationTitle("SFTP 文件管理")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
                ToolbarItemGroup(placement: .primaryAction) {
                    let sftpReady = (controller.activeTab?.isConnected ?? false)
                    Button { mkdirAlert = true } label: { Image(systemName: "folder.badge.plus") }
                        .disabled(!sftpReady)
                    Button { uploadingPicker = true } label: { Image(systemName: "arrow.up.doc") }
                        .disabled(!sftpReady || sftpTransfer.activeTransferId != nil)
                }
            }
            .task { await loadDir(currentPath) }
            .fileImporter(isPresented: $uploadingPicker, allowedContentTypes: [.item]) { result in
                if case .success(let url) = result {
                    Task {
                        let res = await controller.sftpUpload(localURL: url, remoteDir: currentPath)
                        if res.ok {
                            controller.showToast(L10n.format("已上传 {0}", url.lastPathComponent))
                            await loadDir(currentPath)
                        } else {
                            errorMessage = res.error
                        }
                    }
                }
            }
            .alert("新建文件夹", isPresented: $mkdirAlert) {
                TextField("文件夹名称", text: $newDirName)
                Button("取消", role: .cancel) { newDirName = "" }
                Button("创建") {
                    let name = newDirName.trimmingCharacters(in: .whitespacesAndNewlines)
                    newDirName = ""
                    guard !name.isEmpty else { return }
                    let target = currentPath.hasSuffix("/") ? "\(currentPath)\(name)" : "\(currentPath)/\(name)"
                    Task {
                        let r = await controller.sftpMkdir(remotePath: target)
                        if r.ok { await loadDir(currentPath) } else { errorMessage = r.error }
                    }
                }
            }
            .alert("重命名", isPresented: Binding(
                get: { renameTarget != nil },
                set: { if !$0 { renameTarget = nil } }
            )) {
                TextField("新名称", text: $renameDraft)
                Button("取消", role: .cancel) { renameTarget = nil }
                Button("保存") {
                    guard let entry = renameTarget else { return }
                    let clean = renameDraft.trimmingCharacters(in: .whitespacesAndNewlines)
                    renameTarget = nil
                    guard !clean.isEmpty else { return }
                    let parent = (entry.path as NSString).deletingLastPathComponent
                    let nextPath = parent.hasSuffix("/") ? "\(parent)\(clean)" : "\(parent)/\(clean)"
                    Task {
                        let r = await controller.sftpRename(oldPath: entry.path, newPath: nextPath)
                        if r.ok { await loadDir(currentPath) } else { errorMessage = r.error }
                    }
                }
            }
            .alert("确认删除远端条目？", isPresented: Binding(
                get: { deleteTarget != nil },
                set: { if !$0 { deleteTarget = nil } }
            )) {
                Button("取消", role: .cancel) { deleteTarget = nil }
                Button("删除", role: .destructive) {
                    guard let entry = deleteTarget else { return }
                    deleteTarget = nil
                    Task {
                        let r = await controller.sftpRemove(remotePath: entry.path, isDir: entry.isDir)
                        if r.ok { await loadDir(currentPath) } else { errorMessage = r.error }
                    }
                }
            } message: {
                if let entry = deleteTarget {
                    Text(L10n.format("将永久删除 {0}，此操作不可撤销。", entry.name))
                }
            }
            .sheet(isPresented: Binding(
                get: { shareURL != nil },
                set: { if !$0 { shareURL = nil } }
            )) {
                if let shareURL {
                    SftpShareSheet(items: [shareURL])
                }
            }
        }
    }

    private func navigateUp() {
        if currentPath == "." || currentPath == "/" || currentPath == "~" {
            Task { await loadDir("/") }
            return
        }
        let parent = (currentPath as NSString).deletingLastPathComponent
        Task { await loadDir(parent.isEmpty ? "/" : parent) }
    }

    private func loadDir(_ path: String) async {
        loading = true
        errorMessage = nil
        let res = await controller.sftpList(path: path)
        loading = false
        if res.ok {
            currentPath = res.resolvedPath.isEmpty ? path : res.resolvedPath
            entries = res.entries
        } else {
            errorMessage = res.error.isEmpty ? L10n.tr("读取目录失败") : res.error
        }
    }

    private func downloadAndShare(_ entry: SftpEntryModel) async {
        let (url, err) = await controller.sftpDownload(remotePath: entry.path, fileName: entry.name)
        if let url {
            shareURL = url
        } else if let err, !err.isEmpty {
            errorMessage = err
        }
    }
}

private struct SftpShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }
    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

// MARK: - Live Local (-L) Port Forwarding Manager Sheet

private struct PortForwardsSheet: View {
    @ObservedObject var controller: UuTerminalController
    @Environment(\.dismiss) private var dismiss

    @State private var label = ""
    @State private var localPort = ""
    @State private var remoteHost = "127.0.0.1"
    @State private var remotePort = ""
    @State private var errorMsg: String?

    var body: some View {
        NavigationStack {
            List {
                Section("活跃本地隧道 (-L)") {
                    if controller.portForwards.isEmpty {
                        Text("当前会话尚未开启端口转发")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(controller.portForwards) { pf in
                            let localEp = "\(pf.localHost):\(pf.localPort)"
                            HStack(spacing: 8) {
                                Circle()
                                    .fill(pf.listening ? LGColors.emerald : LGColors.coral)
                                    .frame(width: 8, height: 8)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(pf.label.isEmpty ? L10n.tr("本地隧道") : pf.label)
                                        .font(LGFonts.headline(14))
                                    Text("\(localEp) → \(pf.remoteHost):\(pf.remotePort)")
                                        .font(LGFonts.mono(12))
                                        .foregroundStyle(.secondary)
                                    Text(L10n.format("连接 {0} · ↑{1} ↓{2}",
                                                     pf.activeConnections,
                                                     ByteCountFormatter.string(fromByteCount: Int64(pf.bytesTx), countStyle: .file),
                                                     ByteCountFormatter.string(fromByteCount: Int64(pf.bytesRx), countStyle: .file)))
                                        .font(LGFonts.mono(10.5))
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Button {
                                    UIPasteboard.general.string = localEp
                                    controller.showToast(L10n.format("已复制 {0}", localEp))
                                } label: {
                                    Image(systemName: "doc.on.doc")
                                        .foregroundStyle(LGColors.blue)
                                }
                                .buttonStyle(.plain)
                                Button {
                                    if let url = URL(string: "http://\(localEp)") {
                                        dismiss()
                                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                                            controller.openInAppURL(url)
                                        }
                                    }
                                } label: {
                                    Image(systemName: "safari")
                                        .foregroundStyle(LGColors.emerald)
                                }
                                .buttonStyle(.plain)
                                Button(role: .destructive) {
                                    controller.removeLivePortForward(pf.ruleId)
                                } label: {
                                    Image(systemName: "stop.circle.fill")
                                        .foregroundStyle(LGColors.coral)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                .listRowBackground(MobileTheme.opaqueSurface)

                Section("动态新增隧道") {
                    TextField("备注标签（可选）", text: $label)
                    HStack {
                        Text("本地端口")
                        Spacer()
                        TextField("1455", text: $localPort)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                            .font(LGFonts.mono(13.5))
                            .frame(width: 90)
                    }
                    HStack {
                        Text("远端目标")
                        Spacer()
                        TextField("127.0.0.1", text: $remoteHost)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .multilineTextAlignment(.trailing)
                            .font(LGFonts.mono(13.5))
                    }
                    HStack {
                        Text("远端端口")
                        Spacer()
                        TextField("1455", text: $remotePort)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                            .font(LGFonts.mono(13.5))
                            .frame(width: 90)
                    }
                    if let errorMsg {
                        Text(errorMsg).font(.caption).foregroundStyle(LGColors.coral)
                    }
                    HStack {
                        Button("启动转发") { startRule() }
                            .buttonStyle(.borderedProminent)
                        Button("OAuth 1455 模板") {
                            label = L10n.tr("AI CLI OAuth 回调")
                            localPort = "1455"
                            remoteHost = "127.0.0.1"
                            remotePort = "1455"
                            startRule()
                        }
                        .buttonStyle(.bordered)
                    }
                    .listRowBackground(MobileTheme.opaqueSurface)
                }
            }
            .scrollContentBackground(.hidden)
            .background(LGAuroraBackground(preset: .substageIndigo))
            .navigationTitle("端口转发 (-L)")
            .navigationBarTitleDisplayMode(.inline)
            .task {
                while !Task.isCancelled {
                    controller.refreshPortForwards()
                    try? await Task.sleep(nanoseconds: 1_000_000_000)
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } }
            }
        }
    }

    private func startRule() {
        guard let lp = Int(localPort), (1...65535).contains(lp),
              let rp = Int(remotePort), (1...65535).contains(rp) else {
            errorMsg = L10n.tr("端口必须在 1–65535 之间")
            return
        }
        let rule = SshPortForwardConfig(
            label: label.trimmingCharacters(in: .whitespacesAndNewlines),
            localHost: "127.0.0.1",
            localPort: lp,
            remoteHost: remoteHost.trimmingCharacters(in: .whitespacesAndNewlines),
            remotePort: rp,
            autoStart: true
        )
        errorMsg = controller.addLivePortForward(rule)
        if errorMsg == nil {
            label = ""
            localPort = ""
            remotePort = ""
        }
    }
}

// MARK: - Snippets Library Sheet

private struct SnippetsSheet: View {
    @ObservedObject var controller: UuTerminalController
    @ObservedObject var store: SshHostStore
    @Environment(\.dismiss) private var dismiss

    @State private var searchQuery = ""
    @State private var adding = false
    @State private var editingId: String? = nil
    @State private var title = ""
    @State private var command = ""
    @State private var autoEnter = true
    @State private var deleteTarget: TerminalSnippet? = nil

    private var filteredSnippets: [TerminalSnippet] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return store.allSnippets }
        return store.allSnippets.filter {
            let localizedTitle = $0.isBuiltin ? L10n.tr($0.title) : $0.title
            let localizedCat = L10n.tr($0.category)
            return $0.title.localizedCaseInsensitiveContains(q)
                || localizedTitle.localizedCaseInsensitiveContains(q)
                || $0.command.localizedCaseInsensitiveContains(q)
                || $0.category.localizedCaseInsensitiveContains(q)
                || localizedCat.localizedCaseInsensitiveContains(q)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                if adding {
                    Section(L10n.tr(editingId == nil ? "新建命令片段" : "编辑自定义片段")) {
                        TextField("标题（如 查看日志）", text: $title)
                        TextField("Shell 命令", text: $command)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .font(LGFonts.mono(13))
                        Toggle("发送后自动回车执行", isOn: $autoEnter)
                        HStack {
                            Button(L10n.tr(editingId == nil ? "保存" : "更新")) {
                                let t = title.trimmingCharacters(in: .whitespacesAndNewlines)
                                let c = command.trimmingCharacters(in: .whitespacesAndNewlines)
                                guard !t.isEmpty, !c.isEmpty else { return }
                                if let eid = editingId {
                                    store.updateSnippet(TerminalSnippet(id: eid, title: t, command: c, category: "自定义", autoEnter: autoEnter, isBuiltin: false))
                                } else {
                                    store.addSnippet(TerminalSnippet(title: t, command: c, category: "自定义", autoEnter: autoEnter, isBuiltin: false))
                                }
                                resetEditor()
                            }
                            .buttonStyle(.borderedProminent)
                            Button("取消", role: .cancel) { resetEditor() }
                                .buttonStyle(.bordered)
                        }
                    }
                    .listRowBackground(MobileTheme.opaqueSurface)
                }

                Section("点击即发送") {
                    ForEach(filteredSnippets) { snippet in
                        Button {
                            controller.runSnippet(snippet)
                            dismiss()
                        } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                HStack(spacing: 6) {
                                    Text(snippet.isBuiltin ? L10n.tr(snippet.title) : snippet.title)
                                        .font(LGFonts.headline(14))
                                        .foregroundStyle(.primary)
                                    if !snippet.autoEnter {
                                        LGMicroBadge(text: L10n.tr("仅填入"), active: true, accent: LGColors.amber)
                                    }
                                    Spacer()
                                    Text(L10n.tr(snippet.category))
                                        .font(LGFonts.micro(10))
                                        .foregroundStyle(LGColors.blue)
                                }
                                Text(snippet.command)
                                    .font(LGFonts.mono(12))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                        }
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            if !snippet.isBuiltin {
                                Button(role: .destructive) {
                                    deleteTarget = snippet
                                } label: { Label("删除", systemImage: "trash") }
                                Button {
                                    editingId = snippet.id
                                    title = snippet.title
                                    command = snippet.command
                                    autoEnter = snippet.autoEnter
                                    adding = true
                                } label: { Label("编辑", systemImage: "pencil") }
                                .tint(LGColors.blue)
                            }
                        }
                        .listRowBackground(MobileTheme.opaqueSurface)
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(LGAuroraBackground(preset: .substageIndigo))
            .searchable(text: $searchQuery, prompt: "搜索片段标题或命令")
            .navigationTitle("命令片段库")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } }
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        if adding { resetEditor() } else { adding = true }
                    } label: { Image(systemName: adding ? "xmark" : "plus") }
                }
            }
            .alert("删除自定义片段？", isPresented: Binding(
                get: { deleteTarget != nil },
                set: { if !$0 { deleteTarget = nil } }
            )) {
                Button("取消", role: .cancel) { deleteTarget = nil }
                Button("删除", role: .destructive) {
                    if let target = deleteTarget {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.90)) {
                            store.deleteSnippet(target.id)
                        }
                    }
                    deleteTarget = nil
                }
            }
        }
    }

    private func resetEditor() {
        editingId = nil
        title = ""
        command = ""
        autoEnter = true
        adding = false
    }
}

// MARK: - P2P Persistent Sessions Sheet

private struct P2pSessionsSheet: View {
    @ObservedObject var controller: UuTerminalController
    let remoteDeviceName: String
    @Environment(\.dismiss) private var dismiss

    @State private var confirmTerminate: P2pRemoteSessionInfo? = nil
    @State private var confirmCleanDetached = false

    private var attachedTermNums: Set<UInt16> {
        Set(controller.tabs.filter(\.isP2p).map(\.remoteTermNum))
    }

    private var detachedCount: Int {
        controller.p2pSessions.filter { !attachedTermNums.contains($0.termNum) }.count
    }

    var body: some View {
        NavigationStack {
            List {
                if detachedCount > 0 {
                    Section {
                        Button(role: .destructive) {
                            confirmCleanDetached = true
                        } label: {
                            Label(L10n.format("清理未打开的后台会话 ({0})", detachedCount), systemImage: "trash")
                        }
                    }
                    .listRowBackground(MobileTheme.opaqueSurface)
                }

                Section {
                    if controller.p2pSessions.isEmpty {
                        Text("暂无可恢复的远端持久化会话")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(controller.p2pSessions) { item in
                            sessionRow(item)
                        }
                    }
                } header: {
                    Text("远端活跃 / 后台持久化会话")
                } footer: {
                    if !controller.p2pSessions.isEmpty {
                        Text("点击会话可重新接入；左滑可终止并移除远端后台 Shell。")
                    }
                }
                .listRowBackground(MobileTheme.opaqueSurface)
            }
            .scrollContentBackground(.hidden)
            .background(LGAuroraBackground(preset: .substageIndigo))
            .navigationTitle("远端 P2P 持久化会话")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                controller.requestP2pSessionList()
                if controller.p2pSessions.isEmpty {
                    controller.refreshP2pSessions(fromHostListResp: false)
                }
            }
            .onDisappear {
                if controller.tabs.isEmpty {
                    controller.isPresented = false
                    controller.scheduleHeadlessDisconnectIfIdle()
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } }
                ToolbarItem(placement: .primaryAction) {
                    Button { controller.requestP2pSessionList() } label: { Image(systemName: "arrow.clockwise") }
                }
            }
            .alert("终止并删除远端会话？", isPresented: Binding(
                get: { confirmTerminate != nil },
                set: { if !$0 { confirmTerminate = nil } }
            )) {
                Button("取消", role: .cancel) { confirmTerminate = nil }
                Button("终止并删除", role: .destructive) {
                    if let target = confirmTerminate {
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                            controller.terminateRemoteP2pSession(target)
                        }
                    }
                    confirmTerminate = nil
                }
            } message: {
                if let target = confirmTerminate {
                    Text(L10n.format("将终止远端会话 {0}，其内部运行的进程会被立即结束。", target.title.isEmpty ? "#\(target.termNum)" : target.title))
                }
            }
            .alert("清理所有未打开的后台会话？", isPresented: $confirmCleanDetached) {
                Button("取消", role: .cancel) {}
                Button(L10n.format("全部终止 ({0})", detachedCount), role: .destructive) {
                    withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                        controller.terminateDetachedBackgroundP2pSessions()
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func sessionRow(_ item: P2pRemoteSessionInfo) -> some View {
        let isAttached = attachedTermNums.contains(item.termNum)
        Button {
            controller.attachP2pSession(item)
            dismiss()
        } label: {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(item.title.isEmpty ? "Terminal #\(item.termNum)" : item.title)
                        .font(LGFonts.headline(14))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    if isAttached {
                        LGMicroBadge(text: L10n.tr("已打开"), active: true, accent: LGColors.blue)
                    }
                    Spacer()
                    LGMicroBadge(
                        text: L10n.tr(item.state == "running" ? "运行中" : "已退出"),
                        active: item.state == "running",
                        accent: item.state == "running" ? LGColors.emerald : LGColors.amber
                    )
                }
                Text("\(item.shell) · \(item.cols)×\(item.rows) · \(item.cwd)")
                    .font(LGFonts.mono(11.5))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive) {
                TerminalHaptics.light()
                confirmTerminate = item
            } label: {
                Label("删除", systemImage: "trash")
            }
        }
    }
}

// MARK: - Native Glacier Mist Terminal More Actions Sheet

private struct TerminalMoreSheet: View {
    @ObservedObject var controller: UuTerminalController
    let onUpgradeToDesktop: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section("显示与电源") {
                    Toggle(isOn: $controller.keepScreenAwake) {
                        Label("保持屏幕常亮", systemImage: controller.keepScreenAwake ? "bolt.fill" : "bolt.slash")
                    }
                    .tint(LGColors.emerald)

                    HStack(spacing: 10) {
                        Label("终端字号", systemImage: "textformat.size")
                        Spacer()
                        Button {
                            TerminalHaptics.light()
                            controller.fontSize = max(10, controller.fontSize - 1)
                            controller.showFontSizeHud("\(Int(controller.fontSize))pt")
                        } label: {
                            Image(systemName: "minus")
                                .font(.system(size: 12, weight: .bold))
                                .frame(width: 30, height: 28)
                                .background(LGColors.chipSurface, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                        }
                        .buttonStyle(.borderless)
                        .disabled(controller.fontSize <= 10)

                        Text("\(Int(controller.fontSize))pt")
                            .font(LGFonts.mono(13, bold: true))
                            .monospacedDigit()
                            .frame(minWidth: 38)

                        Button {
                            TerminalHaptics.light()
                            controller.fontSize = min(22, controller.fontSize + 1)
                            controller.showFontSizeHud("\(Int(controller.fontSize))pt")
                        } label: {
                            Image(systemName: "plus")
                                .font(.system(size: 12, weight: .bold))
                                .frame(width: 30, height: 28)
                                .background(LGColors.chipSurface, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                        }
                        .buttonStyle(.borderless)
                        .disabled(controller.fontSize >= 22)

                        if Int(controller.fontSize) != 13 {
                            Button("重置") {
                                TerminalHaptics.light()
                                controller.fontSize = 13
                                controller.showFontSizeHud("13pt")
                            }
                            .font(.caption.weight(.semibold))
                            .buttonStyle(.borderless)
                        }
                    }
                }
                .listRowBackground(MobileTheme.opaqueSurface)

                Section("会话操作") {
                    Button {
                        controller.clearActiveTab()
                        dismiss()
                    } label: {
                        Label("清屏", systemImage: "sparkles")
                    }

                    Button {
                        controller.reconnectActiveTab()
                        dismiss()
                    } label: {
                        Label("重新连接", systemImage: "arrow.clockwise")
                    }

                    if let session = controller.remoteSession, session.isConnected, session.terminalOnly {
                        Button {
                            onUpgradeToDesktop()
                        } label: {
                            Label("切换到远程桌面画面", systemImage: "desktopcomputer")
                        }
                    }
                }
                .listRowBackground(MobileTheme.opaqueSurface)
            }
            .scrollContentBackground(.hidden)
            .background(LGAuroraBackground(preset: .substageIndigo))
            .navigationTitle("终端选项")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

// MARK: - New Tab Host Picker

private struct NewTerminalHostPickerSheet: View {
    @ObservedObject var hostStore: SshHostStore
    let p2pAvailable: Bool
    let remoteDeviceName: String
    let linkedSshFallback: SshHostRecord?
    let onPickSsh: (SshHostRecord) -> Void
    let onCreateNewSsh: () -> Void
    let onOpenP2p: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                if p2pAvailable || linkedSshFallback != nil {
                    Section("当前远控主机") {
                        if p2pAvailable {
                            Button(action: onOpenP2p) {
                                Label(L10n.format("新建 P2P 持久化终端 ({0})", remoteDeviceName.isEmpty ? L10n.tr("当前主机") : remoteDeviceName), systemImage: "bolt.shield.fill")
                                    .foregroundStyle(LGColors.emerald)
                            }
                        }
                        if let ssh = linkedSshFallback {
                            Button {
                                onPickSsh(ssh)
                            } label: {
                                Label(L10n.format("用关联 SSH 通道打开 ({0})", ssh.endpointSummary), systemImage: "key.horizontal")
                                    .foregroundStyle(LGColors.cyan)
                            }
                        }
                    }
                    .listRowBackground(MobileTheme.opaqueSurface)
                }

                Section("SSH 主机列表") {
                    Button(action: onCreateNewSsh) {
                        Label("新建 SSH 主机配置", systemImage: "plus.circle.fill")
                            .foregroundStyle(LGColors.blue)
                    }
                    ForEach(hostStore.standaloneHosts) { host in
                        Button {
                            onPickSsh(host)
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(host.displayName).font(LGFonts.headline(14))
                                    Text("\(host.endpointSummary) · \(host.authKind.shortBadge)")
                                        .font(LGFonts.mono(12))
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                if host.jumpHostId != nil {
                                    LGMicroBadge(text: L10n.tr("跳板"), active: true, accent: LGColors.cyan)
                                }
                            }
                        }
                    }
                }
                .listRowBackground(MobileTheme.opaqueSurface)
            }
            .scrollContentBackground(.hidden)
            .background(LGAuroraBackground(preset: .substageIndigo))
            .navigationTitle("新建终端标签")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } }
            }
        }
    }
}
