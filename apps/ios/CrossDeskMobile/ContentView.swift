import SwiftUI
import UIKit

enum MobileLayout {
    static let sidebarBreakpoint: CGFloat = 820
    static let homeMaximumWidth: CGFloat = 1120
    static let readableMaximumWidth: CGFloat = 720
}

extension View {
    // Keep change callbacks available on iOS 16 without using the deprecated
    // overload on newer systems. Neither branch fires on initial appearance.
    @ViewBuilder
    func onValueChange<Value: Equatable>(of value: Value,
                                         perform action: @escaping (Value) -> Void) -> some View {
        if #available(iOS 17.0, *) {
            onChange(of: value) { _, newValue in action(newValue) }
        } else {
            onChange(of: value, perform: action)
        }
    }

    func readableContentWidth() -> some View {
        frame(maxWidth: MobileLayout.readableMaximumWidth)
            .frame(maxWidth: .infinity)
    }
}

enum HomeTab: String, CaseIterable, Identifiable, Hashable {
    case devices
    case connect
    case profile

    var id: String { rawValue }

    var title: String {
        switch self {
        case .devices: return NSLocalizedString("设备", comment: "")
        case .connect: return NSLocalizedString("连接", comment: "")
        case .profile: return NSLocalizedString("我的", comment: "")
        }
    }

    var icon: String {
        switch self {
        case .devices: return "desktopcomputer"
        case .connect: return "bolt.fill"
        case .profile: return "person.crop.circle"
        }
    }
}

enum DeviceFilter: Hashable {
    case all
    case desktop
    case ssh
    case online
    case favorites
    case ungrouped
    case group(String)
}

enum HomeDestination: Hashable {
    case controlsSettings(deviceID: String)
    case networkSettings
    case privacySettings
    case aboutSettings
    case announcements
    case announcement(AnnouncementSelection)
}

struct ContentView: View {
    @AppStorage(ThemeMode.preference) private var themeMode = ThemeMode.system
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject var session: RemoteSessionModel
    @State private var navigationPath = NavigationPath()

    var body: some View {
        Group {
            if session.sessionVisible {
                if UIDevice.current.userInterfaceIdiom == .pad {
                    UuSessionPointerLockHostView {
                        UuRemoteSessionView(session: session)
                            .modifier(TerminalFullScreenHostModifier(colorScheme: themeMode.scheme))
                            .preferredColorScheme(themeMode.scheme)
                    }
                    .ignoresSafeArea()
                    .transition(.opacity)
                } else {
                    UuRemoteSessionView(session: session)
                        .transition(.opacity)
                }
            } else {
                NavigationStack(path: $navigationPath) {
                    MainHomeShellView(session: session) { destination in
                        navigationPath.append(destination)
                    }
                    .toolbar(.hidden, for: .navigationBar)
                    // Keep inbox, detail, and categorized settings in one value-based stack.
                    .navigationDestination(for: HomeDestination.self) { destination in
                        switch destination {
                        case .controlsSettings(let deviceID):
                            ControlsAndDisplaySettingsView(session: session, initialDeviceID: deviceID)
                        case .networkSettings:
                            NetworkServerSettingsView(session: session)
                        case .privacySettings:
                            PrivacySecuritySettingsView(session: session)
                        case .aboutSettings:
                            ThirdPartyLicensesView(session: session)
                        case .announcements:
                            AnnouncementInboxView(session: session, inbox: session.announcements)
                        case .announcement(let selection):
                            AnnouncementDetailView(inbox: session.announcements, selection: selection)
                        }
                    }
                }
                .toolbarBackground(.hidden, for: .navigationBar)
                .transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: session.sessionVisible)
        .environmentObject(session.appUpdates)
        .tint(LGColors.blue)
        .sheet(isPresented: Binding(
            get: { session.privacyNoticeVisible },
            set: { if !$0 { session.dismissPrivacyNotice() } }
        )) {
            PrivacyConsentView(session: session)
                .presentationDetents([.large])
                .presentationDragIndicator(.hidden)
                .interactiveDismissDisabled()
        }
        .alert(NSLocalizedString("连接提示", comment: ""), isPresented: Binding(
            get: { session.connectionFailureMessage != nil },
            set: { if !$0 { session.dismissConnectionFailure() } }
        )) {
            Button(NSLocalizedString("复制最近故障信息", comment: "")) { session.copyDiagnostics(lastFailure: true) }
            if let change = session.hostKeyChange {
                Button(NSLocalizedString("连接新设备", comment: "")) {
                    session.requestedPasswordPrompt = .init(target: change.target, expectedKey: change.observed)
                }
                Button(NSLocalizedString("复制指纹", comment: "")) { UIPasteboard.general.string = change.expected + "\n" + change.observed }
            }
            if let retry = session.rejectedPasswordPrompt {
                Button(NSLocalizedString("重试", comment: "")) { session.requestedPasswordPrompt = retry }
            }
            Button(NSLocalizedString("确定", comment: ""), role: .cancel) { session.dismissConnectionFailure() }
        } message: {
            Text(session.connectionFailureMessage ?? "")
        }
        .preferredColorScheme(themeMode.scheme)
        .modifier(TerminalFullScreenHostModifier(colorScheme: themeMode.scheme))
        .sheet(item: $session.pendingImportShareSheetPayload) { payload in
            RemoteShareImportSheet(
                session: session,
                initialPayload: payload,
                onOpenScanner: { session.showShareQrScanner = true },
                onDismiss: { session.pendingImportShareSheetPayload = nil }
            )
            .preferredColorScheme(themeMode.scheme)
        }
        .sheet(isPresented: $session.showManualImportShareSheet) {
            RemoteShareImportSheet(
                session: session,
                initialPayload: nil,
                onOpenScanner: { session.showShareQrScanner = true },
                onDismiss: { session.showManualImportShareSheet = false }
            )
            .preferredColorScheme(themeMode.scheme)
        }
        .sheet(item: $session.activeShareDeviceRequest) { req in
            RemoteSharePreviewSheet(
                deviceID: req.id,
                deviceName: req.name,
                serverConfig: req.id.contains(":") ? nil : session.customServer,
                savedPassword: req.savedPassword,
                onCopiedToken: { session.markSelfSharedToken($0) }
            )
            .preferredColorScheme(themeMode.scheme)
        }
        .fullScreenCover(isPresented: $session.showShareQrScanner) {
            QRCodeScannerSheet { scanned in
                session.handleScannedQRCode(scanned)
            }
        }
        .overlay(alignment: .bottom) {
            if let banner = session.clipboardShareBanner, !session.sessionVisible {
                HStack(spacing: 10) {
                    Image(systemName: "link.badge.plus")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(LGColors.blue)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(banner.deviceName.isEmpty ? banner.formattedID : "\(banner.deviceName) · \(banner.formattedID)")
                            .font(LGFonts.headline(13, bold: true))
                            .foregroundStyle(LGColors.inkPrimary)
                            .lineLimit(1)
                        Text("\(banner.serverDisplayName) · \(banner.password.isEmpty ? NSLocalizedString("连接时输入密码", comment: "") : NSLocalizedString("已含密码", comment: ""))")
                            .font(.caption2)
                            .foregroundStyle(LGColors.inkSecondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        session.acceptClipboardShareBanner()
                    } label: {
                        Text(NSLocalizedString("导入", comment: ""))
                            .font(LGFonts.micro(12, bold: true))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12)
                            .frame(height: 30)
                            .background(LGColors.blue, in: Capsule())
                    }
                    .buttonStyle(.plain)
                    Button {
                        session.dismissClipboardShareBanner()
                    } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(LGColors.inkSecondary)
                            .frame(width: 28, height: 28)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(MobileTheme.opaqueSurface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .strokeBorder(LGColors.blue.opacity(0.42), lineWidth: 1)
                }
                .shadow(color: .black.opacity(0.16), radius: 14, y: 6)
                .padding(.horizontal, 16)
                .padding(.bottom, 86)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .onAppear {
            UuTerminalController.shared.attachToRemoteSession(session)
            if !session.sessionVisible {
                AppOrientation.endSession()
            }
            if scenePhase == .active {
                session.applicationDidBecomeActive()
            }
        }
        .onValueChange(of: scenePhase) { phase in
            if phase == .active {
                session.applicationDidBecomeActive()
            } else {
                AppOrientation.suspend()
                if phase == .background {
                    session.applicationDidEnterBackground()
                }
            }
        }
    }
}

/// Isolated fullScreenCover presenter so `RemoteSessionModel` presence/cursor/video ticks
/// inside `ContentView` NEVER re-evaluate `UuTerminalSessionView` or its presented sheets.
private struct TerminalFullScreenHostModifier: ViewModifier {
    let colorScheme: ColorScheme?
    @ObservedObject private var terminalController = UuTerminalController.shared

    func body(content: Content) -> some View {
        content.fullScreenCover(isPresented: $terminalController.isPresented) {
            UuTerminalSessionView(
                controller: terminalController,
                onDismiss: { terminalController.isPresented = false }
            )
            .preferredColorScheme(colorScheme)
        }
    }
}

private struct ReturnToTerminalFloatingPill: View {
    @ObservedObject private var terminalController = UuTerminalController.shared
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let isLight = (colorScheme == .light)
        if !terminalController.tabs.isEmpty {
            HStack {
                Spacer()
                Button {
                    TerminalHaptics.light()
                    terminalController.isPresented = true
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "terminal.fill")
                            .font(.system(size: 12, weight: .bold))
                        Text(L10n.format("返回终端 ({0})", terminalController.tabs.count))
                            .font(LGFonts.micro(12, bold: true))
                    }
                    .foregroundStyle(isLight ? .white : LGColors.emerald)
                    .padding(.horizontal, 13)
                    .frame(height: 34)
                    .background(
                        Capsule(style: .continuous)
                            .fill(isLight
                                  ? Color(red: 0.03, green: 0.52, blue: 0.36).opacity(0.95)
                                  : Color(red: 0.05, green: 0.18, blue: 0.16).opacity(0.95))
                    )
                    .overlay(
                        Capsule(style: .continuous)
                            .strokeBorder(isLight ? Color.white.opacity(0.25) : LGColors.emerald.opacity(0.55), lineWidth: 0.75)
                    )
                    .shadow(color: Color.black.opacity(isLight ? 0.18 : 0.36), radius: 8, y: 3)
                }
                .buttonStyle(LGTactileScaleButtonStyle(scale: 0.95))
            }
            .padding(.horizontal, 20)
        }
    }
}

private struct KeyboardDismissTapView: UIViewRepresentable {
    let onDismiss: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onDismiss: onDismiss)
    }

    func makeUIView(context: Context) -> UIView {
        let view = UIView(frame: .zero)
        view.backgroundColor = .clear
        view.isUserInteractionEnabled = false
        installRecognizer(for: view, coordinator: context.coordinator)
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        context.coordinator.onDismiss = onDismiss
        if !context.coordinator.isInstalled {
            installRecognizer(for: view, coordinator: context.coordinator)
        }
    }

    static func dismantleUIView(_ view: UIView, coordinator: Coordinator) {
        coordinator.uninstall()
    }

    private func installRecognizer(for view: UIView, coordinator: Coordinator) {
        DispatchQueue.main.async { [weak view, weak coordinator] in
            guard let window = view?.window else { return }
            coordinator?.install(in: window)
        }
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var onDismiss: () -> Void
        private weak var window: UIWindow?
        private var recognizer: UITapGestureRecognizer?
        var isInstalled: Bool { window != nil && recognizer != nil }

        init(onDismiss: @escaping () -> Void) {
            self.onDismiss = onDismiss
        }

        func install(in window: UIWindow) {
            guard self.window !== window || recognizer == nil else { return }
            uninstall()

            let recognizer = UITapGestureRecognizer(target: self,
                                                    action: #selector(didTapOutsideInput))
            recognizer.cancelsTouchesInView = false
            recognizer.delegate = self
            window.addGestureRecognizer(recognizer)
            self.window = window
            self.recognizer = recognizer
        }

        func uninstall() {
            if let recognizer {
                window?.removeGestureRecognizer(recognizer)
            }
            recognizer = nil
            window = nil
        }

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                               shouldReceive touch: UITouch) -> Bool {
            // Never dismiss keyboard when the full-screen interactive terminal is presented!
            if UuTerminalController.shared.isPresented {
                return false
            }
            var touchedView = touch.view
            while let view = touchedView {
                if view is UITextField || view is UITextView || view is UIKeyInput {
                    return false
                }
                touchedView = view.superview
            }
            return true
        }

        @objc private func didTapOutsideInput() {
            onDismiss()
            window?.endEditing(true)
        }
    }
}

private func formatGroupedID(_ value: String) -> String {
    let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
    guard trimmed.count <= 9, trimmed.allSatisfy({ $0.isNumber }) else { return value }
    let digits = Array(trimmed)
    return stride(from: 0, to: digits.count, by: 3)
        .map { start in String(digits[start..<min(start + 3, digits.count)]) }
        .joined(separator: " ")
}

private func platformSymbol(for platform: RemoteHostPlatform) -> String {
    switch platform {
    case .windows: return "desktopcomputer"
    case .macos: return "laptopcomputer"
    case .linux: return "terminal.fill"
    case .ios: return "iphone"
    case .android, .harmonyos: return "candybarphone"
    case .unknown: return "display"
    }
}

private func platformAccentColor(for platform: RemoteHostPlatform) -> Color {
    switch platform {
    case .windows: return LGColors.blue
    case .macos: return LGColors.violet
    case .linux: return LGColors.amber
    case .ios, .android, .harmonyos: return LGColors.emerald
    case .unknown: return LGColors.cyan
    }
}

// MARK: - Root 3-Tab Shell (Floating Bottom Pill Dock on Phone / Left Glass Sidebar on Tablet)

private struct MainHomeShellView: View {
    @EnvironmentObject private var appUpdates: AppUpdateChecker
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject private var terminalController = UuTerminalController.shared
    let navigate: (HomeDestination) -> Void

    @AppStorage("crossdesk.mobile.home_device_view_cards") private var deviceViewCards = false
    @State private var selectedTab: HomeTab = .devices
    @State private var passwordPromptVisible = false
    @State private var promptRemoteID = ""
    @State private var promptViewOnly = false
    @State private var promptTerminalOnly = false
    @State private var replacementKey: String?
    @State private var promptPassword = ""
    @State private var promptRememberPassword = false
    @State private var searchQuery = ""
    @State private var activeFilter: DeviceFilter = .all
    @State private var groupDevice: RecentConnection?
    @State private var wakeDevice: RecentConnection?
    @State private var passwordEdit: RecentPasswordEdit?
    @State private var renamingDevice: RecentConnection?
    @State private var renameDraft = ""
    @State private var groupToDelete: (name: String, history: ConnectionHistory)?
    private enum SshEditorRequest: Identifiable {
        case create
        case edit(SshHostRecord)
        var id: String {
            switch self {
            case .create: return "create"
            case .edit(let host): return "edit-\(host.id)"
            }
        }
    }

    @State private var sshEditorRequest: SshEditorRequest?
    @State private var fallbackEditorDevice: RecentConnection?

    private var recentGroups: [String] {
        Set(session.recentConnections.flatMap(\.groups)).sorted()
    }

    private var signalTint: Color {
        if session.signalConnected { return LGColors.emerald }
        if session.signalHasError { return LGColors.coral }
        return LGColors.amber
    }

    var body: some View {
        ZStack {
            LGAuroraBackground(preset: selectedTab == .profile ? .substageIndigo : .brandBlue)

            GeometryReader { proxy in
                let isWide = proxy.size.width >= MobileLayout.sidebarBreakpoint

                if isWide {
                    HStack(spacing: 0) {
                        TabletGlassSidebar(
                            selectedTab: $selectedTab,
                            signalStatus: session.signalStatus,
                            signalTint: signalTint,
                            hasUpdate: appUpdates.updateAvailable,
                            hasNetworkConsent: session.hasNetworkConsent,
                            onTapStatus: {
                                if !session.hasNetworkConsent { session.showPrivacyNotice() }
                            }
                        )
                        ZStack(alignment: .bottomTrailing) {
                            let tabletInset: CGFloat = terminalController.tabs.isEmpty ? 20 : 68
                            activeTabBody(isWide: true, windowWidth: proxy.size.width - 216, bottomInset: tabletInset)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                            ReturnToTerminalFloatingPill()
                                .padding(.bottom, 18)
                        }
                    }
                } else {
                    ZStack(alignment: .bottom) {
                        let phoneInset: CGFloat = terminalController.tabs.isEmpty ? 92 : 140
                        activeTabBody(isWide: false, windowWidth: proxy.size.width, bottomInset: phoneInset)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)

                        VStack(spacing: 10) {
                            ReturnToTerminalFloatingPill()

                            FloatingGlassTabDock(
                                selectedTab: $selectedTab,
                                hasUpdate: appUpdates.updateAvailable
                            )
                            .padding(.horizontal, 20)
                            .padding(.bottom, max(10, proxy.safeAreaInsets.bottom > 0 ? 4 : 12))
                        }
                    }
                }
            }

            if session.isEstablishingConnection {
                connectionProgressOverlay
            }
        }
        .sheet(isPresented: $passwordPromptVisible) {
            PasswordPromptView(remoteID: promptRemoteID,
                               password: $promptPassword,
                               rememberPassword: $promptRememberPassword) {
                guard passwordPromptVisible, session.canStartConnection else { return }
                passwordPromptVisible = false
                session.remoteID = promptRemoteID
                session.connect(password: promptPassword,
                                rememberPassword: promptRememberPassword,
                                viewOnly: promptViewOnly,
                                terminalOnly: promptTerminalOnly,
                                replacement: replacementKey)
            }
            .presentationDetents([.height(340)])
            .presentationDragIndicator(.visible)
        }
        .onValueChange(of: session.requestedPasswordPrompt) { prompt in
            guard let prompt else { return }
            session.requestedPasswordPrompt = nil
            connectOrPromptForPassword(for: prompt.target,
                                       inlinePassword: nil,
                                       rememberInline: false,
                                       viewOnly: session.viewOnly,
                                       replacement: prompt.expectedKey)
        }
        .sheet(item: $wakeDevice) { device in
            WakeEditor(session: session, device: device, scope: session.history)
        }
        .sheet(item: $groupDevice) { device in
            RecentGroupEditor(device: device, groups: recentGroups) { groups in
                session.editRecentConnection(device.id, groups: groups)
            }
            .presentationDetents([.medium, .large])
        }
        .sheet(item: $passwordEdit) { edit in
            RecentPasswordEditor(device: edit.device, lock: edit.lock) { password, blank in
                session.editRecentPassword(edit.id, in: edit.history, lock: edit.lock, password: password, blank: blank)
            }
            .presentationDetents([.medium, .large])
        }
        .sheet(item: $sshEditorRequest) { request in
            switch request {
            case .create:
                SshHostEditorSheet(existing: nil)
            case .edit(let host):
                SshHostEditorSheet(existing: host)
            }
        }
        .sheet(item: $fallbackEditorDevice) { device in
            SshHostEditorSheet(
                existing: SshHostStore.shared.fallbackConfig(forDeviceID: device.remoteID),
                linkedDeviceID: device.remoteID,
                linkedDeviceName: device.displayName
            )
        }
        .alert(NSLocalizedString("修改名称", comment: ""), isPresented: Binding(
            get: { renamingDevice != nil },
            set: { if !$0 { renamingDevice = nil } }
        )) {
            TextField(renamingDevice?.hostName ?? "", text: $renameDraft)
            Button(NSLocalizedString("取消", comment: ""), role: .cancel) { renamingDevice = nil }
            Button(NSLocalizedString("保存", comment: "")) {
                if let device = renamingDevice {
                    session.editRecentConnection(device.id, alias: renameDraft)
                }
                renamingDevice = nil
            }
        } message: {
            if let device = renamingDevice {
                Text(device.remoteID.contains(":") ? device.remoteID : "ID \(device.remoteID)")
            }
        }
        .alert(NSLocalizedString("删除分组", comment: ""),
               isPresented: Binding(get: { groupToDelete != nil },
                                    set: { if !$0 { groupToDelete = nil } }),
               presenting: groupToDelete) { group in
            Button(NSLocalizedString("删除", comment: ""), role: .destructive) {
                session.deleteGroup(group.name, in: group.history)
            }
            Button(NSLocalizedString("取消", comment: ""), role: .cancel) {}
        } message: { group in
            Text(verbatim: group.name + "\n" + NSLocalizedString("组内设备和连接记录将保留。", comment: ""))
        }
        .alert(NSLocalizedString("设备离线", comment: ""), isPresented: Binding(
            get: { session.deviceOfflineAlertVisible },
            set: { visible in
                if !visible { session.dismissDeviceOfflineAlert() }
            }
        )) {
            Button(NSLocalizedString("确定", comment: "")) {
                session.dismissDeviceOfflineAlert()
            }
        }
        .onValueChange(of: session.history) { _ in
            passwordPromptVisible = false
            promptRemoteID = ""
            promptPassword = ""
            promptRememberPassword = false
            activeFilter = .all
            groupDevice = nil
            wakeDevice = nil
            passwordEdit = nil
            renamingDevice = nil
            groupToDelete = nil
        }
        .onValueChange(of: recentGroups) { groups in
            if case .group(let name) = activeFilter, !groups.contains(name) {
                activeFilter = .all
            }
        }
    }

    @ViewBuilder
    private func activeTabBody(isWide: Bool, windowWidth: CGFloat, bottomInset: CGFloat) -> some View {
        switch selectedTab {
        case .devices:
            DevicesTabView(
                session: session,
                searchQuery: $searchQuery,
                activeFilter: $activeFilter,
                deviceViewCards: $deviceViewCards,
                windowWidth: windowWidth,
                bottomInset: bottomInset,
                signalTint: signalTint,
                openAnnouncements: { navigate(.announcements) },
                openQuickConnect: {
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                        selectedTab = .connect
                    }
                },
                connect: { device, viewOnly in
                    connectOrPromptForPassword(for: device.remoteID,
                                               inlinePassword: nil,
                                               rememberInline: false,
                                               viewOnly: viewOnly)
                },
                toggleFavorite: { device in
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    session.toggleRecentFavorite(device.id)
                },
                rename: { device in
                    renameDraft = device.displayName
                    renamingDevice = device
                },
                editGroups: { device in groupDevice = device },
                editPassword: { device, lock in
                    passwordEdit = RecentPasswordEdit(device: device, history: session.history, lock: lock)
                },
                openDeviceSettings: { device in
                    navigate(.controlsSettings(deviceID: device.id))
                },
                openDeviceTerminal: { device in
                    openSmartTerminal(for: device)
                },
                configureDeviceSshFallback: { device in
                    fallbackEditorDevice = device
                },
                addSshHost: {
                    sshEditorRequest = .create
                },
                editSshHost: { host in
                    sshEditorRequest = .edit(host)
                },
                connectSshHost: { host in
                    UuTerminalController.shared.openSshHost(host)
                },
                deleteDevice: { device in
                    session.removeRecentConnection(device)
                },
                requestDeleteGroup: { name in
                    groupToDelete = (name, session.history)
                }
            )
        case .connect:
            QuickConnectTabView(
                session: session,
                bottomInset: bottomInset,
                signalTint: signalTint,
                submitConnect: { target, inlinePassword, rememberInline, viewOnly, terminalOnly in
                    connectOrPromptForPassword(for: target,
                                               inlinePassword: inlinePassword,
                                               rememberInline: rememberInline,
                                               viewOnly: viewOnly,
                                               terminalOnly: terminalOnly)
                },
                openNewSshHostEditor: {
                    sshEditorRequest = .create
                }
            )
        case .profile:
            ProfileSettingsHubView(
                session: session,
                bottomInset: bottomInset,
                navigate: navigate
            )
        }
    }

    private var connectionProgressOverlay: some View {
        ZStack {
            Color.black.opacity(0.54)
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture { }

            VStack(spacing: 0) {
                VStack(spacing: 14) {
                    ProgressView()
                        .controlSize(.large)
                        .tint(LGColors.blue)

                    VStack(spacing: 6) {
                        Text(NSLocalizedString("正在连接", comment: ""))
                            .font(.system(size: 19, weight: .semibold))
                            .foregroundStyle(LGColors.inkPrimary)
                        Text(session.connectionStatus)
                            .font(.system(size: 13))
                            .foregroundStyle(LGColors.inkSecondary)
                            .multilineTextAlignment(.center)
                            .lineLimit(2)
                            .frame(minHeight: 36)
                    }
                }
                .padding(.horizontal, 26)
                .padding(.top, 24)
                .padding(.bottom, 18)

                Button(role: .cancel, action: session.disconnect) {
                    Text(NSLocalizedString("取消连接", comment: ""))
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(LGSecondaryGlassButtonStyle(accent: LGColors.coral))
                .padding(.horizontal, 18)
                .padding(.bottom, 18)
            }
            .frame(width: 300)
            .background {
                ZStack {
                    LGAuroraBackground(preset: .brandBlue)
                    LGRoundedGlassBackground(cornerRadius: LGRadius.xxl, feather: .heroCard, accentGlow: LGColors.blue)
                }
                .clipShape(RoundedRectangle(cornerRadius: LGRadius.xxl, style: .continuous))
            }
        }
        .transition(.opacity.combined(with: .scale(scale: 0.96)))
    }

    private func openSmartTerminal(for device: RecentConnection) {
        let sshChannel = SshHostStore.shared.fallbackConfig(forDeviceID: device.remoteID)
        // A2 Policy:
        // 1. If user explicitly marked this host "Prefer SSH", open SSH immediately.
        if let ssh = sshChannel, ssh.preferSsh {
            UuTerminalController.shared.openSshHost(ssh)
            return
        }
        // 2. If already connected via P2P to this exact host (non-view-only):
        if session.isConnected, session.currentRemoteID == device.remoteID, !session.viewOnly {
            if session.supportsRemoteTerminal {
                UuTerminalController.shared.openP2pTerminal(title: device.displayName)
                return
            }
            if let ssh = sshChannel, ssh.autoFallback {
                UuTerminalController.shared.openSshHost(ssh)
                UuTerminalController.shared.showToast(L10n.tr("该主机未启用免 SSH 终端，已自动切换至 SSH 通道"))
                return
            }
            fallbackEditorDevice = device
            return
        }
        // 2.5 Fast-path offline CrossDesk device straight to configured SSH fallback without waiting 12s for P2P timeout!
        if !session.isRecentConnectionOnline(device),
           let ssh = sshChannel, ssh.autoFallback {
            UuTerminalController.shared.openSshHost(ssh)
            UuTerminalController.shared.showToast(L10n.tr("远端设备当前离线，已直连 SSH 备用通道"))
            return
        }
        // 3. Default: launch headless (terminal-only) P2P connection without opening desktop video.
        //    If unreachable or unsupported, RemoteSessionModel.onTerminalOnlyFailed automatically
        //    falls back to sshChannel (when configured & autoFallback == true).
        if !session.canStartConnection {
            if let ssh = sshChannel {
                UuTerminalController.shared.openSshHost(ssh)
                UuTerminalController.shared.showToast(L10n.tr("当前已有桌面会话，已通过 SSH 通道打开终端"))
            } else {
                fallbackEditorDevice = device
            }
            return
        }
        connectOrPromptForPassword(for: device.remoteID,
                                   inlinePassword: nil,
                                   rememberInline: false,
                                   viewOnly: false,
                                   terminalOnly: true)
    }

    private func connectOrPromptForPassword(for identifier: String,
                                            inlinePassword: String?,
                                            rememberInline: Bool,
                                            viewOnly: Bool,
                                            terminalOnly: Bool = false,
                                            replacement: String? = nil) {
        guard !passwordPromptVisible, session.canStartConnection else { return }
        guard session.hasNetworkConsent else {
            session.showPrivacyNotice()
            return
        }
        let trimmed = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        guard let target = session.connectionTarget(trimmed) else { return }
        session.remoteID = target

        if let pwd = inlinePassword, !pwd.isEmpty {
            session.connect(password: pwd,
                            rememberPassword: rememberInline,
                            viewOnly: viewOnly,
                            terminalOnly: terminalOnly,
                            saved: false,
                            replacement: replacement)
            return
        }

        if replacement == nil, let saved = session.savedCredential(for: target) {
            session.connect(password: saved,
                            rememberPassword: true,
                            viewOnly: viewOnly,
                            terminalOnly: terminalOnly,
                            saved: true)
            return
        }
        replacementKey = replacement
        promptViewOnly = viewOnly
        promptTerminalOnly = terminalOnly
        promptRemoteID = target
        promptPassword = ""
        promptRememberPassword = session.remembersPassword(for: target)
        passwordPromptVisible = true
    }
}

// MARK: - Floating 3-Tab Liquid Glass Dock & Tablet Left Sidebar

private struct FloatingGlassTabDock: View {
    @Binding var selectedTab: HomeTab
    let hasUpdate: Bool
    @Namespace private var activeNamespace
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let isDark = (colorScheme == .dark)
        HStack(spacing: 6) {
            ForEach(HomeTab.allCases) { tab in
                let isSelected = (selectedTab == tab)
                Button {
                    guard selectedTab != tab else { return }
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    withAnimation(.spring(response: 0.30, dampingFraction: 0.84)) {
                        selectedTab = tab
                    }
                } label: {
                    VStack(spacing: 3) {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: tab.icon)
                                .font(.system(size: 17, weight: isSelected ? .semibold : .medium))
                            if tab == .profile && hasUpdate {
                                Circle()
                                    .fill(LGColors.coral)
                                    .frame(width: 7, height: 7)
                                    .offset(x: 6, y: -3)
                            }
                        }
                        Text(tab.title)
                            .font(LGFonts.micro(10.5, bold: isSelected))
                            .tracking(0.25)
                    }
                    .foregroundStyle(isSelected ? LGColors.blue : LGColors.inkSecondary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 50)
                    .background {
                        if isSelected {
                            Capsule(style: .continuous)
                                .fill(LGColors.blue.opacity(isDark ? 0.19 : 0.12))
                                .overlay {
                                    Capsule(style: .continuous)
                                        .strokeBorder(LGColors.blue.opacity(isDark ? 0.36 : 0.24), lineWidth: 0.7)
                                }
                                .matchedGeometryEffect(id: "ActiveTabCapsule", in: activeNamespace)
                        }
                    }
                    .contentShape(Capsule(style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(tab.title)
                .accessibilityAddTraits(isSelected ? .isSelected : [])
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 5)
        .frame(maxWidth: 360)
        .background {
            let shape = Capsule(style: .continuous)
            if reduceTransparency {
                shape.fill(LGColors.solidShellFallback)
            } else if #available(iOS 26.0, *) {
                Color.clear
                    .glassEffect(.regular.tint(LGColors.blue.opacity(isDark ? 0.06 : 0.03)), in: shape)
            } else {
                shape.fill(.ultraThinMaterial)
                shape.fill(isDark ? Color(red: 0.04, green: 0.08, blue: 0.14).opacity(0.68) : Color.white.opacity(0.80))
            }
        }
        .overlay {
            Capsule(style: .continuous)
                .strokeBorder(LGColors.topLitBorder(highContrast: false, isDark: isDark), lineWidth: 0.7)
        }
        .shadow(
            color: isDark ? Color.black.opacity(0.42) : Color(red: 0.04, green: 0.16, blue: 0.30).opacity(0.12),
            radius: 18,
            y: 8
        )
    }
}

private struct TabletGlassSidebar: View {
    @Binding var selectedTab: HomeTab
    let signalStatus: String
    let signalTint: Color
    let hasUpdate: Bool
    let hasNetworkConsent: Bool
    let onTapStatus: () -> Void
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let isDark = (colorScheme == .dark)
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                RoundedRectangle(cornerRadius: 9, style: .continuous)
                    .fill(LinearGradient(colors: [LGColors.blue, LGColors.blueDeep], startPoint: .topLeading, endPoint: .bottomTrailing))
                    .frame(width: 32, height: 32)
                    .overlay {
                        Image(systemName: "desktopcomputer")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundStyle(.white)
                    }
                Text("CrossDesk")
                    .font(LGFonts.display(17.5))
                    .tracking(-0.3)
                    .foregroundStyle(LGColors.inkPrimary)
            }
            .padding(.horizontal, 18)
            .padding(.top, 20)
            .padding(.bottom, 22)

            VStack(spacing: 6) {
                ForEach(HomeTab.allCases) { tab in
                    let isSelected = (selectedTab == tab)
                    Button {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) {
                            selectedTab = tab
                        }
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: tab.icon)
                                .font(.system(size: 16, weight: isSelected ? .semibold : .medium))
                                .frame(width: 22)
                            Text(tab.title)
                                .font(LGFonts.headline(15, bold: isSelected))
                            Spacer()
                            if tab == .profile && hasUpdate {
                                UpdateDot()
                            }
                        }
                        .foregroundStyle(isSelected ? LGColors.blue : LGColors.inkSecondary)
                        .padding(.horizontal, 14)
                        .frame(height: 44)
                        .background {
                            if isSelected {
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(LGColors.blue.opacity(isDark ? 0.18 : 0.11))
                                    .overlay {
                                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                                            .strokeBorder(LGColors.blue.opacity(0.28), lineWidth: 0.7)
                                    }
                            }
                        }
                        .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)

            Spacer()

            if hasNetworkConsent {
                LGStatusPill(text: signalStatus, dotColor: signalTint, compact: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 16)
                    .padding(.bottom, 20)
            } else {
                Button(action: onTapStatus) {
                    LGStatusPill(text: signalStatus, dotColor: signalTint, compact: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .buttonStyle(.plain)
                .padding(.horizontal, 16)
                .padding(.bottom, 20)
            }
        }
        .frame(width: 216)
        .background {
            Rectangle()
                .fill(isDark ? Color(red: 0.045, green: 0.082, blue: 0.141).opacity(0.76) : Color.white.opacity(0.62))
                .ignoresSafeArea()
        }
        .overlay(alignment: .trailing) {
            Rectangle()
                .fill(LGColors.hairlineDivider)
                .frame(width: 0.6)
                .ignoresSafeArea()
        }
    }
}

// MARK: - Tab 1: 设备 (Default Home)

private struct DevicesTabView: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject private var sshStore = SshHostStore.shared
    @Binding var searchQuery: String
    @Binding var activeFilter: DeviceFilter
    @Binding var deviceViewCards: Bool
    let windowWidth: CGFloat
    let bottomInset: CGFloat
    let signalTint: Color
    let openAnnouncements: () -> Void
    let openQuickConnect: () -> Void
    let connect: (RecentConnection, Bool) -> Void
    let toggleFavorite: (RecentConnection) -> Void
    let rename: (RecentConnection) -> Void
    let editGroups: (RecentConnection) -> Void
    let editPassword: (RecentConnection, Bool) -> Void
    let openDeviceSettings: (RecentConnection) -> Void
    let openDeviceTerminal: (RecentConnection) -> Void
    let configureDeviceSshFallback: (RecentConnection) -> Void
    let addSshHost: () -> Void
    let editSshHost: (SshHostRecord) -> Void
    let connectSshHost: (SshHostRecord) -> Void
    let deleteDevice: (RecentConnection) -> Void
    let requestDeleteGroup: (String) -> Void

    @FocusState private var searchFocused: Bool
    @State private var confirmDeleteSshHost: SshHostRecord? = nil
    @State private var confirmDeleteDevice: RecentConnection? = nil
    @Environment(\.colorScheme) private var colorScheme

    private var recentGroups: [String] {
        Set(session.recentConnections.flatMap(\.groups)).sorted()
    }

    private var hasUngroupedDevices: Bool {
        !recentGroups.isEmpty && session.recentConnections.contains { $0.groups.isEmpty }
    }

    private var onlineCount: Int {
        session.recentConnections.filter { session.isRecentConnectionOnline($0) }.count
    }

    private var favoriteCount: Int {
        session.recentConnections.filter(\.favorite).count
            + sshStore.standaloneHosts.filter(\.favorite).count
    }

    private var filteredSshHosts: [SshHostRecord] {
        switch activeFilter {
        case .desktop, .online, .ungrouped, .group:
            return []
        case .all, .ssh, .favorites:
            break
        }
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return sshStore.standaloneHosts.filter { host in
            if activeFilter == .favorites && !host.favorite { return false }
            if query.isEmpty { return true }
            return host.displayName.lowercased().contains(query)
                || host.host.lowercased().contains(query)
                || host.username.lowercased().contains(query)
        }
    }

    private var filteredConnections: [RecentConnection] {
        if activeFilter == .ssh { return [] }
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return session.recentConnections.enumerated()
            .filter { entry in
                let item = entry.element
                switch activeFilter {
                case .all, .desktop: break
                case .ssh: return false
                case .online:
                    if !session.isRecentConnectionOnline(item) { return false }
                case .favorites:
                    if !item.favorite { return false }
                case .ungrouped:
                    if !item.groups.isEmpty { return false }
                case .group(let name):
                    if !item.groups.contains(name) { return false }
                }
                if query.isEmpty { return true }
                let compactQuery = query.replacingOccurrences(of: " ", with: "")
                return item.displayName.lowercased().contains(query)
                    || item.hostName.lowercased().contains(query)
                    || item.remoteID.lowercased().contains(compactQuery)
                    || item.groups.contains(where: { $0.lowercased().contains(query) })
            }
            .sorted { lhs, rhs in
                let lFav = lhs.element.favorite
                let rFav = rhs.element.favorite
                if lFav != rFav { return lFav }
                let lOnline = session.isRecentConnectionOnline(lhs.element)
                let rOnline = session.isRecentConnectionOnline(rhs.element)
                if lOnline != rOnline { return lOnline }
                return lhs.offset < rhs.offset
            }
            .map(\.element)
    }

    private func cardColumns() -> [GridItem] {
        if windowWidth >= 700 {
            return [GridItem(.adaptive(minimum: 200), spacing: 12, alignment: .top)]
        }
        return [
            GridItem(.flexible(), spacing: 12, alignment: .top),
            GridItem(.flexible(), spacing: 12, alignment: .top)
        ]
    }

    var body: some View {
        let connections = filteredConnections
        let sshHosts = filteredSshHosts
        let totalInventoryCount = session.recentConnections.count + sshStore.standaloneHosts.count
        VStack(spacing: 0) {
            // Minimal Top Header: Title + Signal Status Pill | Active Terminal Pill (if open) + Bell Badge
            HStack(spacing: 10) {
                Text(NSLocalizedString("设备", comment: ""))
                    .font(LGFonts.display(28))
                    .tracking(-0.6)
                    .foregroundStyle(LGColors.inkPrimary)

                if session.hasNetworkConsent {
                    LGStatusPill(text: session.signalStatus, dotColor: signalTint, compact: true)
                        .frame(maxWidth: 168, alignment: .leading)
                } else {
                    Button {
                        searchFocused = false
                        session.showPrivacyNotice()
                    } label: {
                        LGStatusPill(text: session.signalStatus, dotColor: signalTint, compact: true)
                            .frame(maxWidth: 168, alignment: .leading)
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint(NSLocalizedString("打开隐私政策", comment: ""))
                }

                Spacer(minLength: 8)

                Button(action: openAnnouncements) {
                    AnnouncementBadge(inbox: session.announcements)
                }
                .buttonStyle(.plain)
                .disabled(session.isConnecting)
            }
            .padding(.horizontal, 18)
            .padding(.top, 10)
            .padding(.bottom, 12)

            // Search Bar + +SSH + View Toggle
            HStack(spacing: 8) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundStyle(LGColors.inkTertiary)
                    TextField(
                        NSLocalizedString("搜索设备、SSH 主机或 IP", comment: ""),
                        text: $searchQuery,
                        prompt: Text(NSLocalizedString("搜索设备、SSH 主机或 IP", comment: "")).foregroundColor(MobileTheme.placeholder)
                    )
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .font(.system(size: 14.5))
                    .foregroundStyle(LGColors.inkPrimary)
                    .focused($searchFocused)

                    if !searchQuery.isEmpty {
                        Button {
                            searchQuery = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.system(size: 15))
                                .foregroundStyle(LGColors.inkTertiary)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(NSLocalizedString("清除搜索", comment: ""))
                    }
                }
                .padding(.horizontal, 12)
                .frame(height: 42)
                .lgInputFieldSurface(focused: searchFocused, cornerRadius: LGRadius.md)

                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    addSshHost()
                } label: {
                    ZStack(alignment: .topTrailing) {
                        Image(systemName: "terminal.fill")
                            .font(.system(size: 14.5, weight: .semibold))
                            .foregroundStyle(LGColors.blue)
                            .frame(width: 42, height: 42)
                        Image(systemName: "plus.circle.fill")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundStyle(LGColors.emerald)
                            .offset(x: -4, y: 4)
                    }
                    .lgInsetSurface(cornerRadius: LGRadius.md)
                }
                .buttonStyle(LGTactileScaleButtonStyle(scale: 0.94))
                .accessibilityLabel(NSLocalizedString("添加 SSH 主机", comment: ""))

                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    withAnimation(.spring(response: 0.26, dampingFraction: 0.85)) {
                        deviceViewCards.toggle()
                    }
                } label: {
                    Image(systemName: deviceViewCards ? "list.bullet" : "square.grid.2x2")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(LGColors.inkPrimary)
                        .frame(width: 42, height: 42)
                        .lgInsetSurface(cornerRadius: LGRadius.md)
                }
                .buttonStyle(LGTactileScaleButtonStyle(scale: 0.94))
                .accessibilityLabel(deviceViewCards ? NSLocalizedString("切换为列表视图", comment: "") : NSLocalizedString("切换为卡片视图", comment: ""))
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 10)

            // Horizontal Filter Pills Strip (All / Desktop / SSH / Online / Favorites / Custom Groups)
            if totalInventoryCount > 0 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        filterPill(
                            title: "\(NSLocalizedString("全部", comment: "")) \(totalInventoryCount)",
                            filter: .all
                        )
                        filterPill(
                            title: "\(NSLocalizedString("桌面", comment: "")) \(session.recentConnections.count)",
                            filter: .desktop
                        )
                        filterPill(
                            title: "\(NSLocalizedString("纯终端", comment: "")) \(sshStore.standaloneHosts.count)",
                            filter: .ssh,
                            dotColor: LGColors.cyan
                        )
                        filterPill(
                            title: "\(NSLocalizedString("在线", comment: "")) \(onlineCount)",
                            filter: .online,
                            dotColor: LGColors.emerald
                        )
                        filterPill(
                            title: favoriteCount > 0 ? "★ \(NSLocalizedString("收藏", comment: "")) \(favoriteCount)" : "★ \(NSLocalizedString("收藏", comment: ""))",
                            filter: .favorites
                        )
                        ForEach(recentGroups, id: \.self) { group in
                            filterPill(title: group, filter: .group(group))
                                .contextMenu {
                                    Button(role: .destructive) {
                                        requestDeleteGroup(group)
                                    } label: {
                                        Label(NSLocalizedString("删除分组", comment: ""), systemImage: "trash")
                                    }
                                }
                        }
                        if hasUngroupedDevices {
                            filterPill(title: NSLocalizedString("未分组", comment: ""), filter: .ungrouped)
                        }
                    }
                    .padding(.horizontal, 18)
                }
                .padding(.bottom, 10)
            }

            // Main Device + SSH Host Content
            if totalInventoryCount == 0 {
                ScrollView {
                    VStack(spacing: 14) {
                        Image(systemName: "desktopcomputer")
                            .font(.system(size: 36, weight: .light))
                            .foregroundStyle(LGColors.blue.opacity(0.75))
                        Text(NSLocalizedString("还没有设备或 SSH 主机", comment: ""))
                            .font(LGFonts.headline(17.5, bold: true))
                            .tracking(-0.2)
                            .foregroundStyle(LGColors.inkPrimary)
                        Text(NSLocalizedString("远程桌面与 SSH 主机统一保存在这里，支持一键直连、跳板机与持久化终端。", comment: ""))
                            .font(.system(size: 13))
                            .foregroundStyle(LGColors.inkSecondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 16)
                        HStack(spacing: 10) {
                            Button(action: openQuickConnect) {
                                HStack(spacing: 6) {
                                    Image(systemName: "bolt.fill")
                                    Text(NSLocalizedString("远程连接", comment: ""))
                                }
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                            Button(action: addSshHost) {
                                HStack(spacing: 6) {
                                    Image(systemName: "terminal.fill")
                                    Text(NSLocalizedString("添加 SSH", comment: ""))
                                }
                            }
                            .buttonStyle(LGSecondaryGlassButtonStyle(compact: true, accent: LGColors.blue))
                        }
                        .padding(.top, 4)
                    }
                    .padding(.vertical, 42)
                    .padding(.horizontal, 24)
                    .frame(maxWidth: 420)
                    .lgInsetSurface(cornerRadius: LGRadius.xl)
                    .padding(.horizontal, 18)
                    .padding(.top, 28)
                    .padding(.bottom, bottomInset)
                }
            } else if connections.isEmpty && sshHosts.isEmpty {
                VStack(spacing: 12) {
                    Spacer()
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 28, weight: .light))
                        .foregroundStyle(LGColors.inkTertiary)
                    Text(NSLocalizedString("没有匹配的设备或 SSH 主机", comment: ""))
                        .font(.system(size: 15, weight: .medium))
                        .foregroundStyle(LGColors.inkSecondary)
                    HStack(spacing: 10) {
                        Button {
                            searchQuery = ""
                            activeFilter = .all
                        } label: {
                            Text(NSLocalizedString("重置筛选", comment: ""))
                        }
                        .buttonStyle(LGSecondaryGlassButtonStyle(compact: true))
                        if activeFilter == .ssh {
                            Button(action: addSshHost) {
                                Text(NSLocalizedString("添加 SSH 主机", comment: ""))
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                        }
                    }
                    Spacer()
                }
                .padding(.bottom, bottomInset)
            } else if deviceViewCards {
                ScrollView(.vertical) {
                    LazyVGrid(columns: cardColumns(), spacing: 12) {
                        ForEach(connections) { connection in
                            RecentConnectionCard(
                                connection: connection,
                                thumbnail: session.thumbnailImage(for: connection),
                                online: session.isRecentConnectionOnline(connection),
                                hasSshFallback: sshStore.fallbackConfig(forDeviceID: connection.remoteID) != nil,
                                connect: { connect(connection, session.connectViewOnly) },
                                watch: { connect(connection, true) },
                                openTerminal: { openDeviceTerminal(connection) },
                                editSshFallback: { configureDeviceSshFallback(connection) },
                                toggleFavorite: { toggleFavorite(connection) },
                                rename: { rename(connection) },
                                editGroups: { editGroups(connection) },
                                editPassword: { editPassword(connection, $0) },
                                openDeviceSettings: { openDeviceSettings(connection) },
                                shareDevice: { session.presentShareSheet(for: connection) },
                                delete: { confirmDeleteDevice = connection }
                            )
                        }
                        ForEach(sshHosts) { host in
                            SshHostCard(
                                host: host,
                                connect: { connectSshHost(host) },
                                edit: { editSshHost(host) },
                                toggleFavorite: { sshStore.toggleFavorite(host.id) },
                                delete: { confirmDeleteSshHost = host }
                            )
                        }
                    }
                    .padding(.horizontal, 18)
                    .padding(.top, 2)
                    .padding(.bottom, bottomInset)
                }
                .scrollDismissesKeyboard(.interactively)
            } else {
                List {
                    ForEach(connections) { connection in
                        CompactDeviceRow(
                            connection: connection,
                            thumbnail: session.thumbnailImage(for: connection),
                            online: session.isRecentConnectionOnline(connection),
                            hasSshFallback: sshStore.fallbackConfig(forDeviceID: connection.remoteID) != nil,
                            connect: { connect(connection, session.connectViewOnly) },
                            watch: { connect(connection, true) },
                            openTerminal: { openDeviceTerminal(connection) },
                            editSshFallback: { configureDeviceSshFallback(connection) },
                            toggleFavorite: { toggleFavorite(connection) },
                            rename: { rename(connection) },
                            editGroups: { editGroups(connection) },
                            editPassword: { editPassword(connection, $0) },
                            openDeviceSettings: { openDeviceSettings(connection) },
                            shareDevice: { session.presentShareSheet(for: connection) },
                            delete: { confirmDeleteDevice = connection }
                        )
                        .listRowInsets(EdgeInsets(top: 5, leading: 18, bottom: 5, trailing: 18))
                        .listRowBackground(Color.clear)
                        .listRowSeparator(.hidden)
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            Button(role: .destructive) {
                                confirmDeleteDevice = connection
                            } label: {
                                Label(NSLocalizedString("删除", comment: ""), systemImage: "trash")
                            }
                            Button {
                                connect(connection, true)
                            } label: {
                                Label(NSLocalizedString("仅观看", comment: ""), systemImage: "eye")
                            }
                            .tint(LGColors.blue)
                        }
                    }
                    ForEach(sshHosts) { host in
                        CompactSshHostRow(
                            host: host,
                            connect: { connectSshHost(host) },
                            edit: { editSshHost(host) },
                            toggleFavorite: { sshStore.toggleFavorite(host.id) },
                            delete: { confirmDeleteSshHost = host }
                        )
                        .listRowInsets(EdgeInsets(top: 5, leading: 18, bottom: 5, trailing: 18))
                        .listRowBackground(Color.clear)
                        .listRowSeparator(.hidden)
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            Button(role: .destructive) {
                                confirmDeleteSshHost = host
                            } label: {
                                Label(NSLocalizedString("删除", comment: ""), systemImage: "trash")
                            }
                        }
                    }
                    Color.clear
                        .frame(height: bottomInset)
                        .listRowInsets(EdgeInsets())
                        .listRowBackground(Color.clear)
                        .listRowSeparator(.hidden)
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
                .scrollDismissesKeyboard(.interactively)
            }
        }
        .frame(maxWidth: MobileLayout.homeMaximumWidth)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .alert(
            "确认删除此 SSH 主机？",
            isPresented: Binding(
                get: { confirmDeleteSshHost != nil },
                set: { if !$0 { confirmDeleteSshHost = nil } }
            )
        ) {
            Button("取消", role: .cancel) { confirmDeleteSshHost = nil }
            Button("删除", role: .destructive) {
                if let h = confirmDeleteSshHost {
                    sshStore.deleteHost(h.id)
                }
                confirmDeleteSshHost = nil
            }
        } message: {
            if let h = confirmDeleteSshHost {
                Text(L10n.format("将同时移除「{0}」在 Keychain 中保存的认证凭据。", h.displayName))
            }
        }
        .alert(
            NSLocalizedString("确认删除此设备记录？", comment: ""),
            isPresented: Binding(
                get: { confirmDeleteDevice != nil },
                set: { if !$0 { confirmDeleteDevice = nil } }
            )
        ) {
            Button(NSLocalizedString("取消", comment: ""), role: .cancel) { confirmDeleteDevice = nil }
            Button(NSLocalizedString("删除", comment: ""), role: .destructive) {
                if let device = confirmDeleteDevice {
                    deleteDevice(device)
                }
                confirmDeleteDevice = nil
            }
        } message: {
            if let device = confirmDeleteDevice {
                Text(String(format: NSLocalizedString("将从最近连接列表移除「%1$@」，并清除其本地保存密码。", comment: ""), device.displayName))
            }
        }
    }

    private func filterPill(title: String, filter: DeviceFilter, dotColor: Color? = nil) -> some View {
        let isSelected = (activeFilter == filter)
        let isDark = (colorScheme == .dark)
        return Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            withAnimation(.easeOut(duration: 0.16)) {
                activeFilter = filter
            }
        } label: {
            HStack(spacing: 5) {
                if let dotColor {
                    Circle()
                        .fill(isSelected ? (isDark ? LGColors.onPrimaryGlassButton : .white) : dotColor)
                        .frame(width: 6, height: 6)
                }
                Text(title)
                    .font(LGFonts.micro(12.5, bold: isSelected))
                    .tracking(0.2)
                    .lineLimit(1)
            }
            .foregroundStyle(isSelected ? LGColors.onPrimaryGlassButton : LGColors.inkSecondary)
            .padding(.horizontal, 12)
            .frame(height: 32)
            .background {
                if isSelected {
                    Capsule(style: .continuous)
                        .fill(LinearGradient(colors: [LGColors.blue, LGColors.blueDeep], startPoint: .topLeading, endPoint: .bottomTrailing))
                } else {
                    Capsule(style: .continuous)
                        .fill(LGColors.insetCard)
                        .overlay {
                            Capsule(style: .continuous)
                                .strokeBorder(LGColors.cardSubtleStroke, lineWidth: 0.6)
                        }
                }
            }
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.96))
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

private struct CompactDeviceRow: View {
    let connection: RecentConnection
    let thumbnail: UIImage?
    let online: Bool
    let hasSshFallback: Bool
    let connect: () -> Void
    let watch: () -> Void
    let openTerminal: () -> Void
    let editSshFallback: () -> Void
    let toggleFavorite: () -> Void
    let rename: () -> Void
    let editGroups: () -> Void
    let editPassword: (Bool) -> Void
    let openDeviceSettings: () -> Void
    let shareDevice: () -> Void
    let delete: () -> Void

    @Environment(\.colorScheme) private var colorScheme

    private var subtitleText: String {
        let base = connection.remoteID.contains(":") ? connection.remoteID : formatGroupedID(connection.remoteID)
        if connection.groups.isEmpty { return base }
        return base + " · " + connection.groups.joined(separator: " / ")
    }

    private var platformGradient: [Color] {
        switch connection.platform {
        case .windows:
            return [Color(red: 0.04, green: 0.39, blue: 0.62), Color(red: 0.03, green: 0.21, blue: 0.38)]
        case .linux:
            return [Color(red: 0.11, green: 0.43, blue: 0.46), Color(red: 0.06, green: 0.22, blue: 0.27)]
        case .macos:
            return [Color(red: 0.23, green: 0.31, blue: 0.62), Color(red: 0.11, green: 0.16, blue: 0.36)]
        case .ios:
            return [Color(red: 0.05, green: 0.45, blue: 0.44), Color(red: 0.03, green: 0.23, blue: 0.26)]
        case .unknown, .android, .harmonyos:
            return [Color(red: 0.12, green: 0.26, blue: 0.38), Color(red: 0.06, green: 0.13, blue: 0.22)]
        }
    }

    var body: some View {
        let isDark = (colorScheme == .dark)
        let accent = platformAccentColor(for: connection.platform)
        let isLAN = connection.remoteID.contains(":")
        let isAvailable = isLAN || online

        HStack(spacing: 12) {
            Button(action: connect) {
                HStack(spacing: 12) {
                    // 16:9 Mini Remote Screen Preview Thumbnail (falls back cleanly to OS badge)
                    ZStack(alignment: .bottomTrailing) {
                        if let thumbnail {
                            Image(uiImage: thumbnail)
                                .resizable()
                                .scaledToFill()
                                .saturation(isAvailable ? 1.0 : 0.22)
                                .brightness(isAvailable ? 0.0 : -0.08)
                                .opacity(isAvailable ? 1.0 : 0.62)
                                .overlay {
                                    if !isAvailable {
                                        Color(red: 0.04, green: 0.07, blue: 0.12).opacity(0.32)
                                    }
                                }
                            // Tiny corner OS emblem so platform stays instantly readable over live preview
                            Image(systemName: platformSymbol(for: connection.platform))
                                .font(.system(size: 8.5, weight: .bold))
                                .foregroundStyle(.white.opacity(0.95))
                                .frame(width: 17, height: 15)
                                .background(Color.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 4.5, style: .continuous))
                                .padding(3)
                        } else {
                            LinearGradient(
                                colors: isAvailable ? platformGradient : [
                                    Color(red: 0.12, green: 0.17, blue: 0.24),
                                    Color(red: 0.08, green: 0.11, blue: 0.16)
                                ],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                            Image(systemName: platformSymbol(for: connection.platform))
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(.white.opacity(isAvailable ? 0.92 : 0.48))
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                        }
                    }
                    .frame(width: 76, height: 44)
                    .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                    .overlay {
                        RoundedRectangle(cornerRadius: 9, style: .continuous)
                            .strokeBorder(
                                isAvailable
                                    ? (thumbnail != nil ? Color.white.opacity(isDark ? 0.18 : 0.42) : accent.opacity(0.30))
                                    : LGColors.cardSubtleStroke,
                                lineWidth: 0.65
                            )
                    }

                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 5) {
                            Text(connection.displayName)
                                .font(LGFonts.headline(15))
                                .tracking(-0.15)
                                .foregroundStyle(LGColors.inkPrimary)
                                .lineLimit(1)
                            if connection.favorite {
                                Image(systemName: "star.fill")
                                    .font(.system(size: 11))
                                    .foregroundStyle(LGColors.amber)
                                    .accessibilityLabel(NSLocalizedString("已收藏", comment: ""))
                            }
                        }

                        HStack(spacing: 5) {
                            Text(subtitleText)
                                .font(LGFonts.mono(11.5))
                                .monospacedDigit()
                                .foregroundStyle(LGColors.inkSecondary)
                                .lineLimit(1)
                            if connection.remembersPassword {
                                Image(systemName: "key.fill")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(LGColors.blue)
                                    .accessibilityLabel(NSLocalizedString("已保存密码", comment: ""))
                            }
                        }
                    }

                    Spacer(minLength: 6)

                    LGMicroBadge(
                        text: isLAN ? "IP" : (online ? NSLocalizedString("在线", comment: "") : NSLocalizedString("离线", comment: "")),
                        active: isAvailable,
                        accent: isLAN ? LGColors.blue : LGColors.emerald
                    )
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            // Direct 1-tap Terminal action on every host row (P2P headless -> auto SSH fallback)
            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                openTerminal()
            } label: {
                Text(">_")
                    .font(LGFonts.mono(11.5, bold: true))
                    .foregroundStyle(hasSshFallback ? LGColors.cyan : LGColors.emerald)
                    .frame(width: 32, height: 32)
                    .background(
                        (hasSshFallback ? LGColors.cyan : LGColors.emerald).opacity(isDark ? 0.16 : 0.11),
                        in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                    )
                    .overlay {
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .strokeBorder((hasSshFallback ? LGColors.cyan : LGColors.emerald).opacity(0.32), lineWidth: 0.6)
                    }
            }
            .buttonStyle(LGTactileScaleButtonStyle(scale: 0.92))
            .accessibilityLabel(NSLocalizedString("打开主机终端", comment: ""))

            Menu {
                menuActions
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(LGColors.inkSecondary)
                    .frame(width: 28, height: 36)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel(NSLocalizedString("更多操作", comment: ""))
        }
        .padding(.leading, 12)
        .padding(.trailing, 8)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous)
                .fill(MobileTheme.opaqueSurface)
        )
        .overlay {
            RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous)
                .strokeBorder(LGColors.cardSubtleStroke, lineWidth: 0.6)
        }
        .contextMenu { menuActions }
    }

    @ViewBuilder
    private var menuActions: some View {
        Button(action: watch) {
            Label(NSLocalizedString("仅观看", comment: ""), systemImage: "eye")
        }
        Button(action: editSshFallback) {
            Label(
                hasSshFallback ? NSLocalizedString("管理 SSH 通道", comment: "") : NSLocalizedString("配置 SSH 通道", comment: ""),
                systemImage: "key.horizontal"
            )
        }
        Button(action: toggleFavorite) {
            Label(
                connection.favorite ? NSLocalizedString("取消收藏", comment: "") : NSLocalizedString("收藏设备", comment: ""),
                systemImage: connection.favorite ? "star.slash" : "star"
            )
        }
        Divider()
        Button(action: rename) {
            Label(NSLocalizedString("修改名称", comment: ""), systemImage: "pencil")
        }
        Button(action: editGroups) {
            Label(NSLocalizedString("修改分组", comment: ""), systemImage: "folder")
        }
        Button { editPassword(false) } label: {
            Label(NSLocalizedString("修改连接密码", comment: ""), systemImage: "key")
        }
        if connection.platform == .windows || connection.platform == .unknown {
            Button { editPassword(true) } label: {
                Label(NSLocalizedString("修改锁屏密码", comment: ""), systemImage: "lock")
            }
        }
        Button(action: openDeviceSettings) {
            Label(NSLocalizedString("设备专属设置", comment: ""), systemImage: "slider.horizontal.3")
        }
        Button(action: shareDevice) {
            Label(NSLocalizedString("分享连接信息", comment: ""), systemImage: "square.and.arrow.up")
        }
        Divider()
        Button(role: .destructive, action: delete) {
            Label(NSLocalizedString("删除记录", comment: ""), systemImage: "trash")
        }
    }
}

// MARK: - Standalone SSH Host Row & Card (Tab 1)

private struct CompactSshHostRow: View {
    let host: SshHostRecord
    let connect: () -> Void
    let edit: () -> Void
    let toggleFavorite: () -> Void
    let delete: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Button(action: connect) {
                HStack(spacing: 12) {
                    ZStack {
                        LinearGradient(
                            colors: [Color(red: 0.04, green: 0.25, blue: 0.36), Color(red: 0.03, green: 0.12, blue: 0.20)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                        Text(">_")
                            .font(LGFonts.mono(15, bold: true))
                            .foregroundStyle(LGColors.cyan)
                    }
                    .frame(width: 76, height: 44)
                    .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                    .overlay {
                        RoundedRectangle(cornerRadius: 9, style: .continuous)
                            .strokeBorder(LGColors.cyan.opacity(0.32), lineWidth: 0.65)
                    }

                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 5) {
                            Text(host.displayName)
                                .font(LGFonts.headline(15))
                                .tracking(-0.15)
                                .foregroundStyle(LGColors.inkPrimary)
                                .lineLimit(1)
                            if host.favorite {
                                Image(systemName: "star.fill")
                                    .font(.system(size: 11))
                                    .foregroundStyle(LGColors.amber)
                            }
                        }
                        HStack(spacing: 5) {
                            Text(host.endpointSummary)
                                .font(LGFonts.mono(11.5))
                                .monospacedDigit()
                                .foregroundStyle(LGColors.inkSecondary)
                                .lineLimit(1)
                            if host.authKind == .privateKey {
                                Image(systemName: "key.fill")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(LGColors.emerald)
                            }
                        }
                    }

                    Spacer(minLength: 6)

                    LGMicroBadge(
                        text: host.jumpHostId != nil ? L10n.tr("跳板") : "SSH",
                        active: true,
                        accent: host.jumpHostId != nil ? LGColors.violet : LGColors.cyan
                    )
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Menu {
                menuActions
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(LGColors.inkSecondary)
                    .frame(width: 32, height: 36)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel(NSLocalizedString("更多操作", comment: ""))
        }
        .padding(.leading, 12)
        .padding(.trailing, 8)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous)
                .fill(MobileTheme.opaqueSurface)
        )
        .overlay {
            RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous)
                .strokeBorder(LGColors.cardSubtleStroke, lineWidth: 0.6)
        }
        .contextMenu { menuActions }
    }

    @ViewBuilder
    private var menuActions: some View {
        Button(action: edit) { Label("编辑配置", systemImage: "pencil") }
        Button(action: toggleFavorite) {
            Label(L10n.tr(host.favorite ? "取消收藏" : "收藏主机"), systemImage: host.favorite ? "star.slash" : "star")
        }
        Divider()
        Button(role: .destructive, action: delete) { Label("删除 SSH 主机", systemImage: "trash") }
    }
}

private struct SshHostCard: View {
    let host: SshHostRecord
    let connect: () -> Void
    let edit: () -> Void
    let toggleFavorite: () -> Void
    let delete: () -> Void

    var body: some View {
        Button(action: connect) {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    LinearGradient(
                        colors: [Color(red: 0.04, green: 0.25, blue: 0.36), Color(red: 0.03, green: 0.12, blue: 0.20)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    VStack(spacing: 4) {
                        Text(">_")
                            .font(LGFonts.mono(22, bold: true))
                            .foregroundStyle(LGColors.cyan)
                        Text(host.jumpHostId != nil ? "ProxyJump SSH" : "SSH Terminal")
                            .font(LGFonts.micro(10))
                            .foregroundStyle(.white.opacity(0.8))
                    }
                }
                .frame(maxWidth: .infinity)
                .aspectRatio(16 / 9, contentMode: .fit)
                .overlay(alignment: .topLeading) {
                    LGMicroBadge(text: host.jumpHostId != nil ? L10n.tr("跳板") : "SSH", active: true, accent: LGColors.cyan)
                        .padding(8)
                }

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 4) {
                        Text(host.displayName)
                            .font(LGFonts.headline(12.5))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        if host.favorite {
                            Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(LGColors.amber)
                        }
                    }
                    Text(host.endpointSummary)
                        .font(LGFonts.mono(10.5))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                .padding(10)
            }
            .lgInsetSurface(cornerRadius: LGRadius.lg)
            .clipShape(RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous))
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.985))
        .contextMenu { cardActions }
        .overlay(alignment: .topTrailing) {
            Image(systemName: "ellipsis")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 7)
                .frame(minWidth: 28, minHeight: 20)
                .background(Color.black.opacity(0.55), in: Capsule(style: .continuous))
                .overlay(Capsule(style: .continuous).strokeBorder(Color.white.opacity(0.22), lineWidth: 0.5))
                .frame(width: 44, height: 44)
                .accessibilityHidden(true)
                .overlay {
                    Menu { cardActions } label: {
                        Color.clear.contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(NSLocalizedString("更多操作", comment: ""))
                }
        }
    }

    @ViewBuilder private var cardActions: some View {
        Button(action: edit) { Label("编辑配置", systemImage: "pencil") }
        Button(action: toggleFavorite) { Label(L10n.tr(host.favorite ? "取消收藏" : "收藏主机"), systemImage: host.favorite ? "star.slash" : "star") }
        Divider()
        Button(role: .destructive, action: delete) { Label("删除 SSH 主机", systemImage: "trash") }
    }
}

// MARK: - Tab 2: 连接 (CrossDesk 主机 [远程控制 | 仅观看 | 终端] vs SSH 直连)

private enum QuickConnectChannel: String {
    case crossdesk
    case ssh
}

private enum QuickConnectMode: String {
    case control
    case viewOnly
    case terminal
}

private struct QuickConnectTabView: View {
    @ObservedObject var session: RemoteSessionModel
    let bottomInset: CGFloat
    let signalTint: Color
    let submitConnect: (String, String?, Bool, Bool, Bool) -> Void
    let openNewSshHostEditor: () -> Void

    @State private var channel: QuickConnectChannel = .crossdesk
    @State private var connectMode: QuickConnectMode = .control
    @State private var inlinePassword = ""
    @State private var passwordVisible = false
    @State private var rememberPassword = true
    @State private var inlineValidationError: String?

    // Minimal one-shot Quick SSH state
    @State private var sshRawTarget = ""
    @State private var sshPassword = ""

    @FocusState private var focusedField: ConnectField?
    @Environment(\.colorScheme) private var colorScheme

    private enum ConnectField: Hashable {
        case target, password, sshTarget, sshSecret
    }

    private var trimmedTarget: String {
        session.remoteID.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var groupedRemoteID: Binding<String> {
        Binding(
            get: { formatGroupedID(session.remoteID) },
            set: { value in
                inlineValidationError = nil
                session.remoteID = value.allSatisfy { $0.isNumber || $0 == " " }
                    ? value.replacingOccurrences(of: " ", with: "")
                    : value
            }
        )
    }

    var body: some View {
        let isDark = (colorScheme == .dark)
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                Text(NSLocalizedString("连接", comment: ""))
                    .font(LGFonts.display(28))
                    .tracking(-0.6)
                    .foregroundStyle(LGColors.inkPrimary)

                if session.hasNetworkConsent {
                    LGStatusPill(text: session.signalStatus, dotColor: signalTint, compact: true)
                        .frame(maxWidth: 168, alignment: .leading)
                } else {
                    Button {
                        focusedField = nil
                        session.showPrivacyNotice()
                    } label: {
                        LGStatusPill(text: session.signalStatus, dotColor: signalTint, compact: true)
                            .frame(maxWidth: 168, alignment: .leading)
                    }
                    .buttonStyle(.plain)
                }

                Spacer()

                Button {
                    focusedField = nil
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    session.showShareQrScanner = true
                } label: {
                    Image(systemName: "qrcode.viewfinder")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(LGColors.blue)
                        .frame(width: 34, height: 34)
                        .background(LGColors.blue.opacity(isDark ? 0.16 : 0.10), in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(NSLocalizedString("扫码连接", comment: ""))

                Button {
                    focusedField = nil
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    if let clip = UIPasteboard.general.string,
                       let parsed = RemoteSharePayload.extractAndParse(clip) {
                        session.pendingImportShareSheetPayload = parsed
                    } else {
                        session.showManualImportShareSheet = true
                    }
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "doc.on.clipboard")
                            .font(.system(size: 12, weight: .semibold))
                        Text(NSLocalizedString("导入", comment: ""))
                            .font(LGFonts.micro(12, bold: true))
                    }
                    .foregroundStyle(LGColors.blue)
                    .padding(.horizontal, 10)
                    .frame(height: 34)
                    .background(LGColors.blue.opacity(isDark ? 0.16 : 0.10), in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(NSLocalizedString("导入远控分享", comment: ""))
            }
            .padding(.horizontal, 18)
            .padding(.top, 10)
            .padding(.bottom, 12)

            ScrollView(.vertical) {
                VStack(spacing: 16) {
                    // Top-Level Channel Switcher: CrossDesk 主机 | SSH 直连
                    HStack(spacing: 4) {
                        channelSegment(title: NSLocalizedString("CrossDesk 主机", comment: ""), icon: "desktopcomputer", target: .crossdesk, isDark: isDark)
                        channelSegment(title: NSLocalizedString("SSH 直连", comment: ""), icon: "terminal.fill", target: .ssh, isDark: isDark)
                    }
                    .padding(4)
                    .background(LGColors.segmentTrack, in: RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous))

                    VStack(alignment: .leading, spacing: 18) {
                        if channel == .ssh {
                            quickSshForm(isDark: isDark)
                        } else {
                            // CrossDesk Host Target Action: 远程控制 | 仅观看 | 终端
                            HStack(spacing: 4) {
                                modeSegment(title: NSLocalizedString("远程控制", comment: ""), mode: .control, isDark: isDark)
                                modeSegment(title: NSLocalizedString("仅观看", comment: ""), mode: .viewOnly, isDark: isDark)
                                modeSegment(title: NSLocalizedString("终端", comment: ""), mode: .terminal, isDark: isDark)
                            }
                            .padding(4)
                            .background(LGColors.segmentTrack, in: RoundedRectangle(cornerRadius: LGRadius.md, style: .continuous))

                            desktopConnectForm(isDark: isDark)
                        }
                    }
                    .padding(20)
                    .background(LGRoundedGlassBackground(
                        cornerRadius: LGRadius.xxl,
                        feather: .heroCard,
                        accentGlow: channel == .ssh ? LGColors.cyan : (connectMode == .terminal ? LGColors.emerald : LGColors.blue)
                    ))

                    Text(
                        channel == .ssh
                            ? NSLocalizedString("临时快速直连（不保存凭据）；私钥、2FA 或跳板机请用上方完整配置", comment: "")
                            : (connectMode == .terminal
                                ? NSLocalizedString("无需开启 SSH 服务，通过 CrossDesk 加密隧道免视频流直达宿主持久化终端", comment: "")
                                : NSLocalizedString("支持 9 位设备 ID、局域网 IP:端口 或域名直连", comment: ""))
                    )
                    .font(.system(size: 12))
                    .foregroundStyle(LGColors.inkTertiary)
                    .multilineTextAlignment(.center)
                }
                .frame(maxWidth: 480)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 18)
                .padding(.top, 12)
                .padding(.bottom, bottomInset)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .frame(maxWidth: MobileLayout.homeMaximumWidth)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .onAppear {
            if connectMode != .terminal {
                connectMode = session.connectViewOnly ? .viewOnly : .control
            }
        }
    }

    @ViewBuilder
    private func desktopConnectForm(isDark: Bool) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            Text(NSLocalizedString("设备 ID、IP 或域名", comment: ""))
                .font(LGFonts.micro(12))
                .tracking(0.35)
                .foregroundStyle(LGColors.inkSecondary)

            HStack(spacing: 8) {
                TextField(
                    "123 456 789",
                    text: groupedRemoteID,
                    prompt: Text("123 456 789").foregroundColor(MobileTheme.placeholder)
                )
                .keyboardType(.asciiCapable)
                .textContentType(.username)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(LGFonts.mono(18, bold: true))
                .tracking(0.5)
                .monospacedDigit()
                .foregroundStyle(LGColors.inkPrimary)
                .focused($focusedField, equals: .target)
                .submitLabel(.next)
                .onSubmit { focusedField = .password }

                Button {
                    if let pasted = UIPasteboard.general.string?.trimmingCharacters(in: .whitespacesAndNewlines), !pasted.isEmpty {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        if let share = RemoteSharePayload.extractAndParse(pasted) {
                            focusedField = nil
                            session.pendingImportShareSheetPayload = share
                            return
                        }
                        let compact = pasted.allSatisfy({ $0.isNumber || $0 == " " })
                            ? pasted.replacingOccurrences(of: " ", with: "")
                            : pasted
                        session.remoteID = compact
                        inlineValidationError = nil
                    }
                } label: {
                    Text(NSLocalizedString("粘贴", comment: ""))
                        .font(LGFonts.micro(12))
                        .tracking(0.2)
                        .foregroundStyle(LGColors.blue)
                        .padding(.horizontal, 10)
                        .frame(height: 30)
                        .background(LGColors.blue.opacity(isDark ? 0.16 : 0.10), in: Capsule(style: .continuous))
                }
                .buttonStyle(.plain)
            }
            .padding(.leading, 14)
            .padding(.trailing, 8)
            .frame(height: 52)
            .lgInputFieldSurface(focused: focusedField == .target, cornerRadius: LGRadius.md)
        }

        VStack(alignment: .leading, spacing: 7) {
            Text(NSLocalizedString("访问密码（选填）", comment: ""))
                .font(LGFonts.micro(12))
                .tracking(0.35)
                .foregroundStyle(LGColors.inkSecondary)

            HStack(spacing: 8) {
                Group {
                    if passwordVisible {
                        TextField(
                            NSLocalizedString("留空将自动使用已保存密码或连接时输入", comment: ""),
                            text: $inlinePassword,
                            prompt: Text(NSLocalizedString("留空将使用已保存密码或连接时提示", comment: "")).foregroundColor(MobileTheme.placeholder)
                        )
                    } else {
                        SecureField(
                            NSLocalizedString("留空将自动使用已保存密码或连接时输入", comment: ""),
                            text: $inlinePassword,
                            prompt: Text(NSLocalizedString("留空将使用已保存密码或连接时提示", comment: "")).foregroundColor(MobileTheme.placeholder)
                        )
                    }
                }
                .keyboardType(.asciiCapable)
                .textContentType(.password)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(.system(size: 15))
                .foregroundStyle(LGColors.inkPrimary)
                .focused($focusedField, equals: .password)
                .submitLabel(.go)
                .onSubmit { performConnect() }
                .onValueChange(of: inlinePassword) { _ in inlineValidationError = nil }

                Button { passwordVisible.toggle() } label: {
                    Image(systemName: passwordVisible ? "eye.slash" : "eye")
                        .font(.system(size: 15))
                        .foregroundStyle(LGColors.inkSecondary)
                        .frame(width: 34, height: 34)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(passwordVisible ? NSLocalizedString("隐藏密码", comment: "") : NSLocalizedString("显示密码", comment: ""))
            }
            .padding(.leading, 14)
            .padding(.trailing, 8)
            .frame(height: 48)
            .lgInputFieldSurface(focused: focusedField == .password, cornerRadius: LGRadius.md)
        }

        Toggle(isOn: $rememberPassword) {
            Text(NSLocalizedString("保存密码到本机", comment: ""))
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(LGColors.inkPrimary)
        }
        .tint(LGColors.blue)
        .padding(.horizontal, 2)

        if let inlineValidationError {
            Text(inlineValidationError)
                .font(.system(size: 12.5))
                .foregroundStyle(LGColors.coral)
        }

        Button(action: performConnect) {
            HStack(spacing: 8) {
                if connectMode == .terminal {
                    Image(systemName: "terminal.fill")
                        .font(.system(size: 14, weight: .bold))
                    Text(NSLocalizedString("打开免 SSH 终端", comment: ""))
                        .font(LGFonts.headline(15.5, bold: true))
                } else {
                    Text(NSLocalizedString("立即连接", comment: ""))
                        .font(LGFonts.headline(15.5, bold: true))
                    Image(systemName: "arrow.right")
                        .font(.system(size: 14, weight: .bold))
                }
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(LGPrimaryGlassButtonStyle())
        .frame(height: 50)
        .disabled(trimmedTarget.isEmpty || session.isConnecting)
    }

    @ViewBuilder
    private func quickSshForm(isDark: Bool) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            Text("SSH 目标地址 (user@host:port)")
                .font(LGFonts.micro(12))
                .tracking(0.35)
                .foregroundStyle(LGColors.inkSecondary)

            HStack(spacing: 8) {
                TextField(
                    "root@192.168.1.10:22",
                    text: $sshRawTarget,
                    prompt: Text("root@192.168.1.10:22").foregroundColor(MobileTheme.placeholder)
                )
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(LGFonts.mono(15.5, bold: true))
                .foregroundStyle(LGColors.inkPrimary)
                .focused($focusedField, equals: .sshTarget)
                .onValueChange(of: sshRawTarget) { _ in inlineValidationError = nil }

                Button {
                    if let pasted = UIPasteboard.general.string?.trimmingCharacters(in: .whitespacesAndNewlines), !pasted.isEmpty {
                        sshRawTarget = pasted
                        inlineValidationError = nil
                    }
                } label: {
                    Text(NSLocalizedString("粘贴", comment: ""))
                        .font(LGFonts.micro(12))
                        .foregroundStyle(LGColors.cyan)
                        .padding(.horizontal, 10)
                        .frame(height: 30)
                        .background(LGColors.cyan.opacity(isDark ? 0.16 : 0.10), in: Capsule(style: .continuous))
                }
                .buttonStyle(.plain)
            }
            .padding(.leading, 14)
            .padding(.trailing, 8)
            .frame(height: 52)
            .lgInputFieldSurface(focused: focusedField == .sshTarget, cornerRadius: LGRadius.md)
        }

        VStack(alignment: .leading, spacing: 7) {
            Text(NSLocalizedString("SSH 登录密码", comment: ""))
                .font(LGFonts.micro(12))
                .tracking(0.35)
                .foregroundStyle(LGColors.inkSecondary)
            HStack(spacing: 8) {
                Group {
                    if passwordVisible {
                        TextField(
                            NSLocalizedString("输入 SSH 登录密码", comment: ""),
                            text: $sshPassword,
                            prompt: Text(NSLocalizedString("输入 SSH 登录密码", comment: "")).foregroundColor(MobileTheme.placeholder)
                        )
                    } else {
                        SecureField(
                            NSLocalizedString("输入 SSH 登录密码", comment: ""),
                            text: $sshPassword,
                            prompt: Text(NSLocalizedString("输入 SSH 登录密码", comment: "")).foregroundColor(MobileTheme.placeholder)
                        )
                    }
                }
                .keyboardType(.asciiCapable)
                .textContentType(.password)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(.system(size: 15))
                .foregroundStyle(LGColors.inkPrimary)
                .focused($focusedField, equals: .sshSecret)
                .submitLabel(.go)
                .onSubmit { performQuickSshConnect() }

                Button { passwordVisible.toggle() } label: {
                    Image(systemName: passwordVisible ? "eye.slash" : "eye")
                        .font(.system(size: 15))
                        .foregroundStyle(LGColors.inkSecondary)
                        .frame(width: 34, height: 34)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(passwordVisible ? NSLocalizedString("隐藏密码", comment: "") : NSLocalizedString("显示密码", comment: ""))
            }
            .padding(.leading, 14)
            .padding(.trailing, 8)
            .frame(height: 48)
            .lgInputFieldSurface(focused: focusedField == .sshSecret, cornerRadius: LGRadius.md)
        }

        if let inlineValidationError {
            Text(inlineValidationError)
                .font(.system(size: 12.5))
                .foregroundStyle(LGColors.coral)
        }

        Button(action: performQuickSshConnect) {
            HStack(spacing: 8) {
                Image(systemName: "terminal.fill")
                    .font(.system(size: 14, weight: .bold))
                Text("连接 SSH 终端")
                    .font(LGFonts.headline(15.5, bold: true))
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(LGPrimaryGlassButtonStyle())
        .frame(height: 50)
        .disabled(sshRawTarget.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

        Button {
            focusedField = nil
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            openNewSshHostEditor()
        } label: {
            HStack(spacing: 6) {
                Image(systemName: "slider.horizontal.3")
                    .font(.system(size: 12, weight: .semibold))
                Text("需要私钥 / 2FA / 跳板机或保存主机？完整配置")
                    .font(LGFonts.micro(12.5))
            }
            .foregroundStyle(LGColors.cyan)
            .frame(maxWidth: .infinity)
            .padding(.top, 2)
        }
        .buttonStyle(.plain)
    }

    private func channelSegment(title: String, icon: String, target: QuickConnectChannel, isDark: Bool) -> some View {
        let selected = (channel == target)
        return Button {
            guard channel != target else { return }
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            withAnimation(.easeOut(duration: 0.16)) {
                channel = target
                inlineValidationError = nil
            }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.system(size: 12.5, weight: .semibold))
                Text(title)
                    .font(LGFonts.headline(13.5, bold: selected))
            }
            .foregroundStyle(selected ? LGColors.inkPrimary : LGColors.inkSecondary)
            .frame(maxWidth: .infinity)
            .frame(height: 38)
            .background {
                if selected {
                    RoundedRectangle(cornerRadius: LGRadius.md, style: .continuous)
                        .fill(isDark ? Color(red: 0.10, green: 0.17, blue: 0.27) : Color.white)
                        .shadow(color: Color.black.opacity(isDark ? 0.24 : 0.06), radius: 4, y: 1)
                }
            }
        }
        .buttonStyle(.plain)
        .disabled(session.isConnecting)
    }

    private func modeSegment(title: String, mode: QuickConnectMode, isDark: Bool) -> some View {
        let selected = (connectMode == mode)
        return Button {
            guard connectMode != mode else { return }
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            withAnimation(.easeOut(duration: 0.16)) {
                connectMode = mode
                inlineValidationError = nil
                if mode == .control { session.connectViewOnly = false }
                else if mode == .viewOnly { session.connectViewOnly = true }
            }
        } label: {
            Text(title)
                .font(LGFonts.headline(13.5, bold: selected))
                .foregroundStyle(selected ? LGColors.inkPrimary : LGColors.inkSecondary)
                .frame(maxWidth: .infinity)
                .frame(height: 36)
                .background {
                    if selected {
                        RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                            .fill(isDark ? Color(red: 0.10, green: 0.17, blue: 0.27) : Color.white)
                            .shadow(color: Color.black.opacity(isDark ? 0.24 : 0.06), radius: 4, y: 1)
                    }
                }
        }
        .buttonStyle(.plain)
        .disabled(session.isConnecting)
    }

    private func performQuickSshConnect() {
        focusedField = nil
        let json = UuSshBridge.parseQuickTargetJSON(sshRawTarget)
        guard let data = json.data(using: .utf8),
              let parsed = try? JSONDecoder().decode(ParsedSshTarget.self, from: data),
              parsed.ok, let host = parsed.host, !host.isEmpty else {
            inlineValidationError = L10n.tr("请输入正确的 SSH 地址，例如 root@10.0.0.5:22 或 ssh -p 2222 user@host")
            return
        }
        let user = (parsed.username?.isEmpty == false) ? parsed.username! : "root"
        let port = (parsed.port ?? 22) > 0 ? (parsed.port ?? 22) : 22
        inlineValidationError = nil
        UuTerminalController.shared.openQuickSsh(
            host: host,
            port: port,
            username: user,
            authKind: .password,
            password: sshPassword,
            privateKeyPem: "",
            passphrase: "",
            saveAsHost: false
        )
        sshPassword = ""
    }

    private func performConnect() {
        focusedField = nil
        let target = trimmedTarget
        guard !target.isEmpty else { return }
        if !inlinePassword.isEmpty && target.contains(":"),
           inlinePassword.range(of: "^[A-Za-z0-9]{6}$", options: .regularExpression) == nil {
            inlineValidationError = NSLocalizedString("访问密码必须为 6 位英文字母或数字，区分大小写。", comment: "")
            return
        }
        let pwd = inlinePassword.isEmpty ? nil : inlinePassword
        inlinePassword = ""
        inlineValidationError = nil
        submitConnect(target, pwd, rememberPassword, connectMode == .viewOnly, connectMode == .terminal)
    }
}

// MARK: - Tab 3: 我的 (Compact Local Identity + Appearance + 4 Categorized Settings)

private struct ProfileSettingsHubView: View {
    @AppStorage(ThemeMode.preference) private var themeMode = ThemeMode.system
    @EnvironmentObject private var appUpdates: AppUpdateChecker
    @ObservedObject var session: RemoteSessionModel
    let bottomInset: CGFloat
    let navigate: (HomeDestination) -> Void

    @State private var copiedLocalID = false
    @Environment(\.colorScheme) private var colorScheme

    private var controlsSummary: String {
        let prefs = MobileSessionPreferences.global
        let mode: String
        switch prefs.unifiedControlMode {
        case 2: mode = NSLocalizedString("游戏键鼠", comment: "")
        case 1: mode = NSLocalizedString("鼠标指针", comment: "")
        default: mode = NSLocalizedString("屏幕触控", comment: "")
        }
        let qualityIdx = RemoteVideoSettings.quality(saved: prefs.savedVideoQuality, recommended: session.recommendedVideoQuality)
        let qualityName: String
        switch qualityIdx {
        case 0: qualityName = NSLocalizedString("流畅", comment: "")
        case 2: qualityName = NSLocalizedString("高清", comment: "")
        default: qualityName = NSLocalizedString("均衡", comment: "")
        }
        return "\(mode) · \(qualityName) \(prefs.savedVideoRate)fps"
    }

    private var networkSummary: String {
        let serverPart = session.customServer?.host ?? NSLocalizedString("默认节点", comment: "")
        let routePart: String
        if !session.signalingProxy.isEmpty {
            routePart = NSLocalizedString("代理", comment: "")
        } else if session.forceRelay {
            routePart = NSLocalizedString("中继", comment: "")
        } else {
            routePart = NSLocalizedString("直连", comment: "")
        }
        return "\(serverPart) · \(routePart)"
    }

    private var privacySummary: String {
        let auth = session.hasNetworkConsent ? NSLocalizedString("已授权", comment: "") : NSLocalizedString("未授权", comment: "")
        let preview = session.savesConnectionThumbnails ? NSLocalizedString("预览开", comment: "") : NSLocalizedString("预览关", comment: "")
        return "\(auth) · \(preview)"
    }

    private var versionSummary: String {
        appUpdates.currentVersion.isEmpty ? "" : "v\(appUpdates.currentVersion)"
    }

    var body: some View {
        let isDark = (colorScheme == .dark)
        VStack(spacing: 0) {
            // Minimal Top Header: Title ONLY | Empty Right Side
            HStack {
                Text(NSLocalizedString("我的", comment: ""))
                    .font(LGFonts.display(28))
                    .tracking(-0.6)
                    .foregroundStyle(LGColors.inkPrimary)
                Spacer()
            }
            .padding(.horizontal, 18)
            .padding(.top, 10)
            .padding(.bottom, 12)

            ScrollView(.vertical) {
                VStack(spacing: 16) {
                    // Ultra-Compact Local Identity Card
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text(NSLocalizedString("本机设备 ID", comment: ""))
                                .font(LGFonts.micro(12))
                                .tracking(0.35)
                                .foregroundStyle(LGColors.inkSecondary)
                            Spacer()
                            LGStatusPill(
                                text: session.customServer?.host ?? NSLocalizedString("默认节点", comment: ""),
                                dotColor: session.signalConnected ? LGColors.emerald : (session.signalHasError ? LGColors.coral : LGColors.amber),
                                compact: true
                            )
                        }

                        HStack(alignment: .center, spacing: 12) {
                            if !session.hasNetworkConsent {
                                Button {
                                    session.showPrivacyNotice()
                                } label: {
                                    Text(NSLocalizedString("点击完成隐私授权以获取本机 ID", comment: ""))
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundStyle(LGColors.blue)
                                }
                                .buttonStyle(.plain)
                            } else if session.localIdentity.isEmpty {
                                Text(NSLocalizedString("正在获取本机 ID…", comment: ""))
                                    .font(.system(size: 16, weight: .medium))
                                    .foregroundStyle(LGColors.inkSecondary)
                            } else {
                                Text(formatGroupedID(session.localIdentity))
                                    .font(LGFonts.mono(23, bold: true))
                                    .tracking(0.9)
                                    .monospacedDigit()
                                    .foregroundStyle(LGColors.inkPrimary)
                                    .textSelection(.enabled)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.75)
                            }

                            Spacer(minLength: 8)

                            if session.hasNetworkConsent && !session.localIdentity.isEmpty {
                                Button {
                                    UIPasteboard.general.string = session.localIdentity
                                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                    withAnimation(.easeOut(duration: 0.16)) { copiedLocalID = true }
                                    DispatchQueue.main.asyncAfter(deadline: .now() + 1.6) {
                                        withAnimation(.easeOut(duration: 0.16)) { copiedLocalID = false }
                                    }
                                } label: {
                                    HStack(spacing: 4) {
                                        Image(systemName: copiedLocalID ? "checkmark" : "doc.on.doc")
                                            .font(.system(size: 11.5, weight: .semibold))
                                        Text(copiedLocalID ? NSLocalizedString("已复制", comment: "") : NSLocalizedString("复制", comment: ""))
                                            .font(LGFonts.micro(12))
                                            .tracking(0.2)
                                    }
                                    .foregroundStyle(copiedLocalID ? LGColors.emerald : LGColors.blue)
                                    .padding(.horizontal, 12)
                                    .frame(height: 32)
                                    .background(
                                        (copiedLocalID ? LGColors.emerald : LGColors.blue).opacity(isDark ? 0.16 : 0.10),
                                        in: Capsule(style: .continuous)
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        if let warning = session.identityStorageWarning {
                            Text(warning)
                                .font(.system(size: 11.5))
                                .foregroundStyle(LGColors.amber)
                        }
                    }
                    .padding(18)
                    .background(LGRoundedGlassBackground(cornerRadius: LGRadius.xxl, feather: .heroCard, accentGlow: LGColors.blue))

                    // Single Inline Appearance Selector (ONLY Theme Switcher in Mobile App)
                    HStack(spacing: 12) {
                        HStack(spacing: 10) {
                            iconBadge(symbol: "circle.lefthalf.filled", tint: LGColors.violet, isDark: isDark)
                            Text(NSLocalizedString("外观", comment: ""))
                                .font(LGFonts.headline(15))
                                .foregroundStyle(LGColors.inkPrimary)
                        }
                        Spacer(minLength: 8)
                        HStack(spacing: 3) {
                            appearancePill(title: NSLocalizedString("自动", comment: ""), mode: .system, isDark: isDark)
                            appearancePill(title: NSLocalizedString("浅色", comment: ""), mode: .light, isDark: isDark)
                            appearancePill(title: NSLocalizedString("深色", comment: ""), mode: .dark, isDark: isDark)
                        }
                        .padding(3)
                        .background(LGColors.segmentTrack, in: Capsule(style: .continuous))
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 11)
                    .lgInsetSurface(cornerRadius: LGRadius.xl)

                    // 4 Categorized Non-Overlapping Settings Sub-Pages
                    VStack(spacing: 0) {
                        settingsCategoryRow(
                            symbol: "slider.horizontal.3",
                            tint: LGColors.blue,
                            title: NSLocalizedString("操控与画面", comment: ""),
                            summary: controlsSummary,
                            showUpdateDot: false,
                            isDark: isDark
                        ) { navigate(.controlsSettings(deviceID: "")) }

                        LGHairlineDivider(horizontalInset: 54)

                        settingsCategoryRow(
                            symbol: "network",
                            tint: LGColors.cyan,
                            title: NSLocalizedString("网络与服务器", comment: ""),
                            summary: networkSummary,
                            showUpdateDot: false,
                            isDark: isDark
                        ) { navigate(.networkSettings) }

                        LGHairlineDivider(horizontalInset: 54)

                        settingsCategoryRow(
                            symbol: "lock.shield",
                            tint: LGColors.emerald,
                            title: NSLocalizedString("隐私与安全", comment: ""),
                            summary: privacySummary,
                            showUpdateDot: false,
                            isDark: isDark
                        ) { navigate(.privacySettings) }

                        LGHairlineDivider(horizontalInset: 54)

                        settingsCategoryRow(
                            symbol: "info.circle",
                            tint: LGColors.amber,
                            title: NSLocalizedString("关于与更新", comment: ""),
                            summary: appUpdates.updateAvailable ? NSLocalizedString("有新版本", comment: "") : versionSummary,
                            showUpdateDot: appUpdates.updateAvailable,
                            isDark: isDark
                        ) { navigate(.aboutSettings) }
                    }
                    .lgInsetSurface(cornerRadius: LGRadius.xl)
                }
                .readableContentWidth()
                .padding(.horizontal, 18)
                .padding(.top, 4)
                .padding(.bottom, bottomInset)
            }
        }
        .frame(maxWidth: MobileLayout.homeMaximumWidth)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    }

    private func iconBadge(symbol: String, tint: Color, isDark: Bool) -> some View {
        ZStack {
            RoundedRectangle(cornerRadius: 9, style: .continuous)
                .fill(tint.opacity(isDark ? 0.18 : 0.12))
            Image(systemName: symbol)
                .font(.system(size: 14.5, weight: .semibold))
                .foregroundStyle(tint)
        }
        .frame(width: 32, height: 32)
    }

    private func appearancePill(title: String, mode: ThemeMode, isDark: Bool) -> some View {
        let selected = (themeMode == mode)
        return Button {
            guard themeMode != mode else { return }
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            withAnimation(.easeOut(duration: 0.16)) {
                themeMode = mode
            }
        } label: {
            Text(title)
                .font(LGFonts.micro(12.5, bold: selected))
                .tracking(0.2)
                .foregroundStyle(selected ? LGColors.inkPrimary : LGColors.inkSecondary)
                .padding(.horizontal, 11)
                .frame(height: 28)
                .background {
                    if selected {
                        Capsule(style: .continuous)
                            .fill(isDark ? Color(red: 0.12, green: 0.20, blue: 0.31) : Color.white)
                            .shadow(color: Color.black.opacity(isDark ? 0.22 : 0.08), radius: 3, y: 1)
                    }
                }
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func settingsCategoryRow(
        symbol: String,
        tint: Color,
        title: String,
        summary: String,
        showUpdateDot: Bool,
        isDark: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                iconBadge(symbol: symbol, tint: tint, isDark: isDark)
                Text(title)
                    .font(LGFonts.headline(15))
                    .foregroundStyle(LGColors.inkPrimary)
                Spacer(minLength: 8)
                if showUpdateDot {
                    UpdateDot()
                }
                if !summary.isEmpty {
                    Text(summary)
                        .font(summary.hasPrefix("v") ? LGFonts.mono(12) : LGFonts.body(12.5))
                        .monospacedDigit()
                        .foregroundStyle(showUpdateDot ? LGColors.coral : LGColors.inkSecondary)
                        .lineLimit(1)
                }
                Image(systemName: "chevron.right")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(LGColors.inkTertiary)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 13)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Wake-on-LAN Editor

private struct WakeEditor: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject var session: RemoteSessionModel
    let device: RecentConnection
    let scope: ConnectionHistory
    @State private var mac = ""
    @State private var ip = ""
    @State private var proxy = ""
    @State private var status = ""
    @State private var action = ""

    private struct Response: Decodable {
        let token: Int
        let status: String
        let busy: Bool
        let saved: Bool
        let mac: String?
        let ip: String?
        let proxy: String?
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("MAC", text: $mac).textInputAutocapitalization(.characters)
                    TextField("IPv4", text: $ip).keyboardType(.numbersAndPunctuation)
                } header: {
                    Text(verbatim: device.displayName + " · " + device.id)
                } footer: {
                    if proxy.isEmpty { Text("在 iOS 上发送唤醒包需要允许访问本地网络，且应用签名须具备组播权限。") }
                }
                if !device.id.contains(":") {
                    Section {
                        TextField("ID", text: $proxy).keyboardType(.numberPad)
                    } header: { Text("唤醒代理 ID（留空则本地发送）") }
                }
                if !status.isEmpty {
                    Text(verbatim: NSLocalizedString(status, comment: "")).foregroundStyle(.secondary)
                }
                Button("远程开机") { action = "start" }
            }
            .disabled(!action.isEmpty)
            .autocorrectionDisabled()
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle("远程开机")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { action = "save" }.disabled(!action.isEmpty)
                }
            }
        }
        .onAppear {
            mac = device.wake?.mac ?? ""
            ip = device.wake?.ip ?? ""
            proxy = device.wake?.proxy ?? ""
        }
        .onValueChange(of: scenePhase) { phase in if phase == .background { dismiss() } }
        .task(id: action) {
            guard !action.isEmpty else { return }
            await run()
        }
    }

    @MainActor private func run() async {
        defer { action = "" }
        let token = Int.random(in: 1...Int.max)
        var operation = action
        while !Task.isCancelled && session.hasNetworkConsent && session.history == scope {
            let command: [String: Any] = [
                "token": token, "action": operation, "id": device.id,
                "mac": mac.trimmingCharacters(in: .whitespacesAndNewlines),
                "ip": ip.trimmingCharacters(in: .whitespacesAndNewlines),
                "proxy": proxy.trimmingCharacters(in: .whitespacesAndNewlines),
                "online": session.isRecentConnectionOnline(device)
            ]
            guard let data = try? JSONSerialization.data(withJSONObject: command) else { return }
            let reply: Data = await withCheckedContinuation { continuation in
                session.bridge.wake(data) { continuation.resume(returning: $0) }
            }
            guard !Task.isCancelled, session.hasNetworkConsent, session.history == scope else { return }
            guard let result = try? JSONDecoder().decode(Response.self, from: reply), result.token == token else {
                status = L10n.tr("代理不可用，请检查授权和服务端版本。")
                return
            }
            if result.saved, let address = result.mac, let ipv4 = result.ip {
                let profile = WakeProfile(mac: address, ip: ipv4, proxy: result.proxy)
                guard session.saveWake(profile, for: device.id, in: scope) else {
                    status = L10n.tr("保存失败，请重试")
                    return
                }
                if operation == "save" { dismiss(); return }
                if result.busy { session.refreshAfterWake(device.id) }
            }
            status = result.status
            if !result.busy { return }
            operation = "poll"
            do { try await Task.sleep(nanoseconds: 1_000_000_000) } catch { return }
        }
    }
}

// MARK: - Thumbnail Card View (Toggled from Tab 1)

private struct RecentConnectionCard: View {
    let connection: RecentConnection
    let thumbnail: UIImage?
    let online: Bool
    let hasSshFallback: Bool
    let connect: () -> Void
    let watch: () -> Void
    let openTerminal: () -> Void
    let editSshFallback: () -> Void
    let toggleFavorite: () -> Void
    let rename: () -> Void
    let editGroups: () -> Void
    let editPassword: (Bool) -> Void
    let openDeviceSettings: () -> Void
    let shareDevice: () -> Void
    let delete: () -> Void

    private var platformColors: [Color] {
        switch connection.platform {
        case .windows:
            return [Color(red: 0.04, green: 0.39, blue: 0.62),
                    Color(red: 0.03, green: 0.21, blue: 0.38)]
        case .linux:
            return [Color(red: 0.11, green: 0.43, blue: 0.46),
                    Color(red: 0.06, green: 0.22, blue: 0.27)]
        case .macos:
            return [Color(red: 0.23, green: 0.31, blue: 0.62),
                    Color(red: 0.11, green: 0.16, blue: 0.36)]
        case .ios:
            return [Color(red: 0.05, green: 0.45, blue: 0.44),
                    Color(red: 0.03, green: 0.23, blue: 0.26)]
        case .unknown, .android, .harmonyos:
            return [Color(red: 0.12, green: 0.26, blue: 0.38),
                    Color(red: 0.06, green: 0.13, blue: 0.22)]
        }
    }

    var body: some View {
        let isLAN = connection.remoteID.contains(":")
        let isAvailable = isLAN || online
        let statusAccent = isLAN ? LGColors.blue : (online ? LGColors.emerald : LGColors.inkTertiary)
        let statusLabel = isLAN ? "IP" : (online ? NSLocalizedString("在线", comment: "") : NSLocalizedString("离线", comment: ""))

        VStack(alignment: .leading, spacing: 0) {
            ZStack {
                if let thumbnail {
                    Image(uiImage: thumbnail)
                        .resizable()
                        .scaledToFill()
                        .saturation(isAvailable ? 1.0 : 0.22)
                        .brightness(isAvailable ? 0.0 : -0.08)
                        .opacity(isAvailable ? 1.0 : 0.62)
                        .overlay {
                            if !isAvailable {
                                Color(red: 0.04, green: 0.07, blue: 0.12).opacity(0.32)
                            }
                        }
                } else {
                    LinearGradient(
                        colors: isAvailable ? platformColors : [
                            Color(red: 0.12, green: 0.17, blue: 0.24),
                            Color(red: 0.08, green: 0.11, blue: 0.16)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    VStack(spacing: 4) {
                        Image(systemName: platformSymbol(for: connection.platform))
                            .font(.system(size: 20, weight: .semibold))
                            .foregroundStyle(.white.opacity(isAvailable ? 0.92 : 0.48))
                        Text(connection.platform.displayName)
                            .font(.caption.weight(.semibold))
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                            .foregroundStyle(.white.opacity(isAvailable ? 0.85 : 0.45))
                    }
                    .padding(8)
                    .accessibilityLabel(String(format: NSLocalizedString("被控端平台：%1$@", comment: ""), String(describing: connection.platform.displayName)))
                }
            }
            .frame(maxWidth: .infinity)
            .aspectRatio(16 / 9, contentMode: .fit)
            .clipped()
            .overlay(alignment: .topLeading) {
                // Floating translucent glass presence pill over top-left of preview
                HStack(spacing: 4) {
                    Circle()
                        .fill(isAvailable ? statusAccent : Color.white.opacity(0.45))
                        .frame(width: 5.5, height: 5.5)
                    Text(statusLabel)
                        .font(LGFonts.micro(10))
                        .tracking(0.3)
                        .foregroundStyle(.white.opacity(isAvailable ? 0.96 : 0.72))
                }
                .padding(.horizontal, 7)
                .frame(height: 20)
                .background(Color.black.opacity(0.48), in: Capsule(style: .continuous))
                .overlay {
                    Capsule(style: .continuous)
                        .strokeBorder(Color.white.opacity(0.18), lineWidth: 0.5)
                }
                .padding(8)
            }

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 4) {
                    Text(connection.displayName)
                        .font(LGFonts.headline(12.5))
                        .tracking(-0.1)
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    if connection.favorite {
                        Image(systemName: "star.fill")
                            .font(.system(size: 9))
                            .foregroundStyle(LGColors.amber)
                    }
                    Spacer(minLength: 2)
                    if connection.remembersPassword {
                        Image(systemName: "key.fill")
                            .font(.system(size: 9, weight: .semibold))
                            .foregroundStyle(LGColors.blue)
                            .accessibilityLabel(NSLocalizedString("已保存密码", comment: ""))
                    }
                }
                HStack(spacing: 4) {
                    Text(connection.remoteID.contains(":") ? connection.remoteID : formatGroupedID(connection.remoteID))
                        .font(LGFonts.mono(10.5))
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.80)
                    if !connection.groups.isEmpty {
                        Text("· " + connection.groups.joined(separator: " / "))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 2)
                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        openTerminal()
                    } label: {
                        Text(">_")
                            .font(LGFonts.mono(10.5, bold: true))
                            .foregroundStyle(hasSshFallback ? LGColors.cyan : LGColors.emerald)
                            .padding(.horizontal, 7)
                            .frame(minWidth: 30, minHeight: 24)
                            .background(
                                (hasSshFallback ? LGColors.cyan : LGColors.emerald).opacity(0.16),
                                in: RoundedRectangle(cornerRadius: 6, style: .continuous)
                            )
                            .contentShape(Rectangle().inset(by: -6))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(NSLocalizedString("打开主机终端", comment: ""))
                }
            }
            .padding(10)
        }
        .lgInsetSurface(cornerRadius: LGRadius.lg)
        .clipShape(RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous))
        .onTapGesture(perform: connect)
        .contextMenu { actions }
        .overlay(alignment: .topTrailing) {
            Image(systemName: "ellipsis")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 7)
                .frame(minWidth: 28, minHeight: 20)
                .background(Color.black.opacity(0.55), in: Capsule(style: .continuous))
                .overlay(Capsule(style: .continuous).strokeBorder(Color.white.opacity(0.22), lineWidth: 0.5))
                .frame(width: 44, height: 44)
                .accessibilityHidden(true)
                .overlay {
                    Menu { actions } label: {
                        Color.clear.contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(NSLocalizedString("更多操作", comment: ""))
                }
        }
    }

    @ViewBuilder private var actions: some View {
        Button(action: watch) { Label(NSLocalizedString("仅观看", comment: ""), systemImage: "eye") }
        Button(action: editSshFallback) {
            Label(
                hasSshFallback ? NSLocalizedString("管理 SSH 通道", comment: "") : NSLocalizedString("配置 SSH 通道", comment: ""),
                systemImage: "key.horizontal"
            )
        }
        Button(action: toggleFavorite) {
            Label(
                connection.favorite ? NSLocalizedString("取消收藏", comment: "") : NSLocalizedString("收藏设备", comment: ""),
                systemImage: connection.favorite ? "star.slash" : "star"
            )
        }
        Divider()
        Button(action: rename) { Label(NSLocalizedString("修改名称", comment: ""), systemImage: "pencil") }
        Button(action: editGroups) { Label(NSLocalizedString("修改分组", comment: ""), systemImage: "folder") }
        Button { editPassword(false) } label: { Label(NSLocalizedString("修改连接密码", comment: ""), systemImage: "key") }
        if connection.platform == .windows || connection.platform == .unknown {
            Button { editPassword(true) } label: { Label(NSLocalizedString("修改锁屏密码", comment: ""), systemImage: "lock") }
        }
        Button(action: openDeviceSettings) { Label(NSLocalizedString("设备专属设置", comment: ""), systemImage: "slider.horizontal.3") }
        Button(action: shareDevice) { Label(NSLocalizedString("分享连接信息", comment: ""), systemImage: "square.and.arrow.up") }
        Divider()
        Button(role: .destructive, action: delete) {
            Label(NSLocalizedString("删除记录", comment: ""), systemImage: "trash")
        }
    }
}

// MARK: - Device Editors & Password Sheet

private struct RecentPasswordEdit: Identifiable {
    let device: RecentConnection
    let history: ConnectionHistory
    let lock: Bool
    var id: String { device.id }
}

private struct RecentPasswordEditor: View {
    let device: RecentConnection
    let lock: Bool
    let save: (String, Bool) -> String?
    @Environment(\.dismiss) private var dismiss
    @State private var password = ""
    @State private var blank = false
    @State private var error: String?

    private var title: LocalizedStringKey { lock ? "修改锁屏密码" : "修改连接密码" }
    private var placeholder: LocalizedStringKey { lock ? "Windows 账号密码" : "访问密码" }

    private var hint: LocalizedStringKey {
        if lock {
            return device.remembersPassword ? "保存在本机，供解锁此设备上的账号时使用。" : "下次连接时请勾选「保存密码」，才能使用锁屏密码。"
        }
        return device.id.contains(":") ? "访问密码必须为 6 位英文字母或数字，区分大小写。" : "请输入 1–6 位英文字母或数字密码"
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField(placeholder, text: $password)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                        .disabled(blank)
                        .onValueChange(of: password) { _ in error = nil }
                    if lock && device.platform == .windows {
                        Toggle("此账号未设置密码", isOn: $blank)
                            .onValueChange(of: blank) {
                                if $0 { password = "" }
                                error = nil
                            }
                    }
                } header: {
                    Text("\(device.displayName) · \(device.id)").textCase(nil)
                } footer: {
                    if let error { Text(error).foregroundStyle(.red) }
                    else { Text(hint) }
                }
                .listRowBackground(MobileTheme.surface)
            }
            .mobileListBackground()
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        error = save(password, blank)
                        if error == nil { dismiss() }
                    }.disabled(!blank && password.isEmpty)
                }
            }
        }
        .onDisappear { password = "" }
    }
}

private struct RecentGroupEditor: View {
    let device: RecentConnection
    let groups: [String]
    let save: ([String]) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<String>
    @State private var newGroup = ""

    init(device: RecentConnection, groups: [String], save: @escaping ([String]) -> Void) {
        self.device = device
        self.groups = groups
        self.save = save
        _selected = State(initialValue: Set(device.groups))
    }

    private var trimmedGroup: String { newGroup.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    ForEach([""] + groups, id: \.self) { group in
                        let checked = group.isEmpty ? selected.isEmpty && trimmedGroup.isEmpty : selected.contains(group)
                        Button {
                            if group.isEmpty { selected.removeAll(); newGroup = "" }
                            else if selected.contains(group) { selected.remove(group) }
                            else { selected.insert(group) }
                        } label: {
                            HStack {
                                Text(group.isEmpty ? NSLocalizedString("未分组", comment: "") : group)
                                    .foregroundStyle(MobileTheme.ink)
                                Spacer()
                                if checked { Image(systemName: "checkmark") }
                            }
                        }
                        .accessibilityAddTraits(checked ? .isSelected : [])
                    }
                    TextField(NSLocalizedString("新建分组（可选）", comment: ""), text: $newGroup)
                } header: {
                    Text("\(device.displayName) · ID \(device.id)").textCase(nil)
                }
                .listRowBackground(MobileTheme.surface)
            }
            .mobileListBackground()
            .navigationTitle(NSLocalizedString("修改分组", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("取消", comment: "")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(NSLocalizedString("保存", comment: "")) {
                        if !trimmedGroup.isEmpty { selected.insert(trimmedGroup) }
                        save(Array(selected))
                        dismiss()
                    }
                }
            }
        }
    }
}

private struct PasswordPromptView: View {
    let remoteID: String
    @Binding var password: String
    @Binding var rememberPassword: Bool
    let connect: () -> Void

    @Environment(\.dismiss) private var dismiss
    @FocusState private var passwordFocused: Bool
    @State private var passwordVisible = false

    var body: some View {
        ZStack {
            LGAuroraBackground(preset: .brandBlue)
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(NSLocalizedString("连接远程桌面", comment: ""))
                            .font(.system(size: 20, weight: .semibold))
                            .tracking(-0.35)
                            .foregroundStyle(LGColors.inkPrimary)
                        Text(remoteID.contains(":") ? remoteID : String(format: NSLocalizedString("对端 ID  %1$@", comment: ""), remoteID))
                            .font(.system(size: 13).monospacedDigit())
                            .foregroundStyle(LGColors.inkSecondary)
                    }
                    Spacer()
                    Button { dismiss() } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(LGColors.inkPrimary)
                    }
                    .buttonStyle(LGCircularGlassIconStyle(size: 34))
                    .accessibilityLabel(NSLocalizedString("关闭", comment: ""))
                }

                HStack(spacing: 10) {
                    Group {
                        if passwordVisible {
                            TextField(NSLocalizedString(remoteID.contains(":") ? "IP 直连密码" : "访问密码", comment: ""), text: $password)
                        } else {
                            SecureField(NSLocalizedString(remoteID.contains(":") ? "IP 直连密码" : "访问密码", comment: ""), text: $password)
                        }
                    }
                    .keyboardType(.asciiCapable)
                    .textContentType(.password)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .foregroundStyle(LGColors.inkPrimary)
                    .focused($passwordFocused)

                    Button { passwordVisible.toggle() } label: {
                        Image(systemName: passwordVisible ? "eye.slash" : "eye")
                            .foregroundStyle(LGColors.inkSecondary)
                    }
                    .accessibilityLabel(passwordVisible ? NSLocalizedString("隐藏密码", comment: "") : NSLocalizedString("显示密码", comment: ""))
                }
                .padding(.horizontal, 14)
                .frame(height: 48)
                .lgInputFieldSurface(focused: passwordFocused, cornerRadius: LGRadius.md)

                LGInsetCard(cornerRadius: LGRadius.lg, padding: 13) {
                    Toggle(isOn: $rememberPassword) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(NSLocalizedString("保存密码", comment: ""))
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(LGColors.inkPrimary)
                            Text(NSLocalizedString("密码将安全保存在本机 Keychain 中", comment: ""))
                                .font(.system(size: 11))
                                .foregroundStyle(LGColors.inkSecondary)
                        }
                    }
                    .tint(LGColors.blue)
                }

                Button(action: connect) {
                    Text(NSLocalizedString("连接", comment: ""))
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(LGPrimaryGlassButtonStyle())
                .disabled(remoteID.contains(":") && password.range(of: "^[A-Za-z0-9]{6}$", options: .regularExpression) == nil)
            }
            .padding(22)
        }
        .onAppear {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                passwordFocused = true
            }
        }
    }
}

// MARK: - Categorized Settings Sub-Pages (Non-Overlapping)

private struct DevicePairingView: View {
    let deviceID: String
    @State private var info: [String: String]?
    @State private var copied = false

    var body: some View {
        Form {
            Section {
                Text(NSLocalizedString("将配对信息添加到被控端的可信设备列表，并核对指纹。", comment: ""))
                if let info, let fingerprint = info["fingerprint"], let pairing = info["pairing"] {
                    Text(fingerprint.enumerated().map { index, character in
                        (index > 0 && index % 4 == 0 ? " " : "") + String(character)
                    }.joined()).font(.footnote.monospaced()).textSelection(.enabled)
                    Button(NSLocalizedString("复制配对信息", comment: "")) {
                        UIPasteboard.general.setItems([["public.utf8-plain-text": pairing]], options: [.localOnly: true])
                        copied = true
                    }
                    if copied { Text(NSLocalizedString("配对信息已复制。", comment: "")).foregroundStyle(MobileTheme.secondary) }
                } else {
                    Text(NSLocalizedString("安全存储不可用，请解锁设备后重试", comment: "")).foregroundStyle(MobileTheme.warning)
                    Button(NSLocalizedString("重试", comment: "")) { load() }
                }
            }
            .listRowBackground(MobileTheme.surface)
        }
        .scrollContentBackground(.hidden)
        .readableContentWidth()
        .background(LGAuroraBackground(preset: .substageIndigo))
        .navigationTitle(NSLocalizedString("本机配对指纹", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .task { load() }
    }
    private func load() { info = CrossDeskRTCBridge.deviceTrustInfo(forDeviceID: deviceID); copied = false }
}

struct SettingsSegments: UIViewRepresentable {
    let labels: [String]
    let selectedIndex: Int?
    let select: (Int) -> Void

    func makeUIView(context: Context) -> Control { Control() }

    func updateUIView(_ control: Control, context: Context) {
        control.select = select
        control.setLabels(labels)
        let index = selectedIndex ?? UISegmentedControl.noSegment
        if control.selectedSegmentIndex != index { control.selectedSegmentIndex = index }
        control.isEnabled = context.environment.isEnabled
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: Control, context: Context) -> CGSize? {
        guard let width = proposal.width, width.isFinite else { return nil }
        return CGSize(width: width, height: uiView.intrinsicContentSize.height)
    }

    final class Control: UISegmentedControl {
        private var labels: [String] = []
        private var minimumWidthForEqualSegments: CGFloat = 0
        var select: ((Int) -> Void)?

        func setLabels(_ titles: [String]) {
            guard labels != titles else { return }
            labels = titles
            removeAllSegments()
            for (index, title) in titles.enumerated() {
                let action = UIAction(title: title) { [weak self] _ in self?.select?(index) }
                insertSegment(action: action, at: index, animated: false)
            }
            apportionsSegmentWidthsByContent = false
            minimumWidthForEqualSegments = intrinsicContentSize.width
            setNeedsLayout()
        }

        override func layoutSubviews() {
            let fitTitles = bounds.width < minimumWidthForEqualSegments
            if apportionsSegmentWidthsByContent != fitTitles { apportionsSegmentWidthsByContent = fitTitles }
            super.layoutSubviews()
        }
    }
}

private struct PencilShortcutSettings: View {
    @StateObject private var store = RemoteShortcutStore()
    @State private var managingShortcuts = false

    var body: some View {
        Section {
            Picker(NSLocalizedString("双击笔身", comment: ""), selection: $store.pencilDoubleTapID) {
                ForEach(store.pencilShortcuts) { item in
                    Text(verbatim: "\(item.title) (\(item.chord))").tag(item.id)
                }
                Text(NSLocalizedString("无操作", comment: "")).tag("")
            }
            Button(NSLocalizedString("管理快捷键", comment: "")) { managingShortcuts = true }
                .sheet(isPresented: $managingShortcuts) {
                    RemoteShortcutManager(store: store, platform: "windows")
                }
        } header: {
            Text("Apple Pencil")
        } footer: {
            Text(NSLocalizedString("双击笔身仅在连接支持原生笔输入的 Windows 电脑时生效。", comment: ""))
        }
        .listRowBackground(MobileTheme.surface)
    }
}

private struct ControlsAndDisplaySettingsView: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject private var pictureInPicture: RemotePictureInPicture
    @ObservedObject private var sshStore = SshHostStore.shared
    @State private var profileDeviceID: String
    @State private var toggleHelp: String?
    @State private var customShellDraft: String = ""

    private let qualityTitles = [NSLocalizedString("低", comment: ""),
                                 NSLocalizedString("中", comment: ""),
                                 NSLocalizedString("高", comment: "")]

    init(session: RemoteSessionModel, initialDeviceID: String = "") {
        self.session = session
        self.pictureInPicture = session.pictureInPicture
        _profileDeviceID = State(initialValue: initialDeviceID)
    }

    private var profileKey: String? { session.profileKey(for: profileDeviceID) }
    private var profile: Binding<MobileSessionPreferences> {
        Binding(get: { session.devicePreferences(for: profileKey) ?? .global },
                set: { session.savePreferences($0, for: profileKey) })
    }

    private func settingsToggle(_ title: String, isOn: Binding<Bool>, help: String) -> some View {
        HStack {
            Text(title)
            Spacer()
            Toggle(title, isOn: isOn).labelsHidden().allowsHitTesting(false)
        }
        .contentShape(Rectangle())
        .gesture(LongPressGesture().exclusively(before: TapGesture()).onEnded { gesture in
            switch gesture {
            case .first: toggleHelp = help
            case .second: isOn.wrappedValue.toggle()
            }
        })
        .accessibilityRepresentation { Toggle(title, isOn: isOn).accessibilityHint(Text(help)) }
    }

    var body: some View {
        Form {
            if !session.recentConnections.isEmpty {
                Section {
                    Picker(NSLocalizedString("适用范围", comment: ""), selection: $profileDeviceID) {
                        Text(NSLocalizedString("全局默认设置", comment: "")).tag("")
                        ForEach(session.recentConnections) { device in
                            Text(device.displayName == device.id ? device.id : "\(device.displayName) · \(device.id)")
                                .tag(device.id)
                        }
                    }
                    if let key = profileKey {
                        Toggle(NSLocalizedString("使用设备专属设置", comment: ""), isOn: Binding(
                            get: { session.devicePreferences(for: key) != nil },
                            set: { enabled in
                                if enabled { session.savePreferences(.global, for: key) }
                                else { session.removeDevicePreferences(for: key) }
                            }))
                    }
                }
                .listRowBackground(MobileTheme.surface)
            }

            if profileKey == nil || session.devicePreferences(for: profileKey) != nil {
                Section(NSLocalizedString("键盘", comment: "")) {
                    Toggle(NSLocalizedString("点击输入框自动弹出键盘", comment: ""), isOn: profile.autoKeyboard)
                }
                .listRowBackground(MobileTheme.surface)

                Section {
                    Toggle(NSLocalizedString("双向自动同步文本剪贴板", comment: ""), isOn: profile.clipboardSync)
                } header: {
                    Text(NSLocalizedString("剪贴板", comment: ""))
                } footer: {
                    Text(NSLocalizedString("默认开启。返回前台时会发送新复制的文本。远端复制的文本会覆盖本机剪贴板。", comment: ""))
                }
                .listRowBackground(MobileTheme.surface)

                Section(NSLocalizedString("鼠标控制", comment: "")) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(NSLocalizedString("操控方式", comment: "")).font(.subheadline)
                        Picker(NSLocalizedString("操控方式", comment: ""), selection: profile.unifiedControlMode) {
                            Text(NSLocalizedString("屏幕触控", comment: "")).tag(0)
                            Text(NSLocalizedString("鼠标指针", comment: "")).tag(1)
                            Text(NSLocalizedString("游戏键鼠", comment: "")).tag(2)
                        }
                        .pickerStyle(.segmented)
                        Text(NSLocalizedString("单指轻点左击，滑动移动光标，长按后拖动。双指轻点右击，滑动滚动，捏合缩放。放大后三指平移画面。", comment: ""))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    if profile.wrappedValue.unifiedControlMode == 0 {
                        Toggle(NSLocalizedString("多点触控直通", comment: ""), isOn: profile.nativeTouch)
                    }
                    VStack(alignment: .leading, spacing: 6) {
                        Text(NSLocalizedString("外接鼠标模式", comment: "")).font(.subheadline)
                        Picker(NSLocalizedString("外接鼠标模式", comment: ""), selection: profile.physicalMouseMode) {
                            Text(NSLocalizedString("智能鼠标", comment: "")).tag(0)
                            Text(NSLocalizedString("主控端", comment: "")).tag(1)
                            Text(NSLocalizedString("被控端", comment: "")).tag(2)
                        }
                        .pickerStyle(.segmented)
                        let physDesc: String = {
                            switch profile.wrappedValue.physicalMouseMode {
                            case 1: return NSLocalizedString("本地渲染指针，极低延迟跟手", comment: "")
                            case 2: return NSLocalizedString("始终锁定相对鼠标，高游戏兼容性", comment: "")
                            default: return NSLocalizedString("自动切换桌面与游戏鼠标，自绘光标游戏可切主控", comment: "")
                            }
                        }()
                        Text(physDesc)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(NSLocalizedString("游戏鼠标速度", comment: "")).font(.subheadline)
                            Spacer()
                            Text("\(profile.wrappedValue.gameMouseSpeedPercent)%")
                                .font(.subheadline.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: Binding(
                            get: { Double(profile.wrappedValue.gameMouseSpeedPercent) },
                            set: { val in
                                let pct = Int((val / 10.0).rounded()) * 10
                                profile.wrappedValue.gameMouseSpeedPercent = min(300, max(20, pct))
                            }
                        ), in: 20...300, step: 10)
                    }
                    VStack(alignment: .leading, spacing: 6) {
                        Text(NSLocalizedString("虚拟鼠标", comment: "")).font(.subheadline)
                        Picker(NSLocalizedString("虚拟鼠标", comment: ""), selection: profile.virtualMouseVisible) {
                            Text(NSLocalizedString("显示", comment: "")).tag(true)
                            Text(NSLocalizedString("隐藏", comment: "")).tag(false)
                        }
                        .pickerStyle(.segmented)
                    }
                    VStack(alignment: .leading, spacing: 6) {
                        Text(NSLocalizedString("虚拟鼠标交互模式", comment: "")).font(.subheadline)
                        Picker(NSLocalizedString("虚拟鼠标交互模式", comment: ""), selection: profile.virtualMouseStyle) {
                            Text(NSLocalizedString("自由光标", comment: "")).tag(0)
                            Text(NSLocalizedString("指针居中拖画面", comment: "")).tag(1)
                        }
                        .pickerStyle(.segmented)
                        Text(NSLocalizedString(
                            profile.wrappedValue.virtualMouseStyle == 1
                                ? "指针保持居中，拖动虚拟鼠标时直接平移放大画面"
                                : "自由移动光标，画面放大后光标贴边自动平缓跟屏",
                            comment: ""
                        ))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    }
                    Toggle(NSLocalizedString("翻转滚轮方向", comment: ""), isOn: profile.invertWheel)
                }
                .listRowBackground(MobileTheme.surface)

                Section(NSLocalizedString("画面偏好", comment: "")) {
                    VStack(alignment: .leading) {
                        Text(NSLocalizedString("偏好模式", comment: "")).font(.subheadline)
                        Picker(NSLocalizedString("偏好模式", comment: ""), selection: profile.videoPreference) {
                            ForEach(VideoAdaptationPolicy.allCases) { policy in
                                Text(policy.title).tag(policy)
                            }
                        }
                        .pickerStyle(.segmented)
                    }
                    VStack(alignment: .leading) {
                        Text(NSLocalizedString("画面质量", comment: "")).font(.subheadline)
                        let recommended = session.recommendedVideoQuality
                        let labels = qualityTitles.enumerated().map { index, title in
                            index == recommended ? String(format: NSLocalizedString("%1$@（推荐）", comment: ""), title) : title
                        }
                        SettingsSegments(
                            labels: labels,
                            selectedIndex: RemoteVideoSettings.quality(saved: profile.wrappedValue.savedVideoQuality, recommended: recommended)
                        ) { profile.wrappedValue.savedVideoQuality = $0 }
                    }
                    VStack(alignment: .leading) {
                        Text(NSLocalizedString("画面采集帧率", comment: "")).font(.subheadline)
                        Picker(NSLocalizedString("画面采集帧率", comment: ""), selection: profile.savedVideoRate) {
                            ForEach(RemoteVideoSettings.frameRates, id: \.self) { rate in
                                Text("\(rate) fps").tag(rate)
                            }
                        }
                        .pickerStyle(.segmented)
                    }
                }
                .listRowBackground(MobileTheme.surface)

                Section(NSLocalizedString("屏幕方向", comment: "")) {
                    settingsToggle(
                        NSLocalizedString("自动旋转屏幕", comment: ""),
                        isOn: profile.autoRotate,
                        help: NSLocalizedString("手机全屏会话中，开启后画面随手机旋转，不受系统方向锁定影响。关闭后锁定当前方向。", comment: "")
                    )
                }
                .listRowBackground(MobileTheme.surface)
            }

            if profileKey == nil {
                Section {
                    let parsedShell = TerminalShellPreset.parse(sshStore.defaultTerminalShell)
                    Picker(NSLocalizedString("默认终端 Shell", comment: ""), selection: Binding(
                        get: { parsedShell.preset },
                        set: { preset in
                            if preset == .custom {
                                if customShellDraft.isEmpty {
                                    customShellDraft = parsedShell.custom.isEmpty ? "pwsh -NoProfile" : parsedShell.custom
                                }
                                sshStore.defaultTerminalShell = customShellDraft
                            } else {
                                sshStore.defaultTerminalShell = preset.rawValue
                            }
                        }
                    )) {
                        ForEach(TerminalShellPreset.allCases) { preset in
                            Text(preset.title).tag(preset)
                        }
                    }
                    if parsedShell.preset == .custom {
                        TextField(NSLocalizedString("如 pwsh -NoProfile 或 /opt/homebrew/bin/fish -l", comment: ""), text: Binding(
                            get: { customShellDraft.isEmpty ? parsedShell.custom : customShellDraft },
                            set: { val in
                                customShellDraft = val
                                let trimmed = val.trimmingCharacters(in: .whitespacesAndNewlines)
                                if !trimmed.isEmpty { sshStore.defaultTerminalShell = trimmed }
                            }
                        ))
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .font(LGFonts.mono(13))
                    }
                } header: {
                    Text(NSLocalizedString("远程终端与 SSH", comment: ""))
                } footer: {
                    Text(NSLocalizedString("“自动优选”在连接 Windows 主机时自动优先启动 PowerShell 7 (pwsh)，未安装则回退 Windows PowerShell；Linux/macOS 保持系统默认 Shell。单台 SSH 主机可在编辑页单独覆盖。", comment: ""))
                }
                .listRowBackground(MobileTheme.surface)

                if UIDevice.current.userInterfaceIdiom == .pad {
                    PencilShortcutSettings()
                }
                Section {
                    Toggle(NSLocalizedString("切换应用时进入画中画", comment: ""), isOn: $pictureInPicture.automaticStartEnabled)
                }
                .listRowBackground(MobileTheme.surface)
            }
        }
        .scrollContentBackground(.hidden)
        .readableContentWidth()
        .background(LGAuroraBackground(preset: .substageIndigo))
        .navigationTitle(NSLocalizedString("操控与画面", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .alert(NSLocalizedString("说明", comment: ""), isPresented: Binding(
            get: { toggleHelp != nil }, set: { if !$0 { toggleHelp = nil } })) {
            Button(NSLocalizedString("知道了", comment: "")) { toggleHelp = nil }
        } message: { Text(toggleHelp ?? "") }
    }
}

private struct NetworkServerSettingsView: View {
    @ObservedObject var session: RemoteSessionModel
    @State private var newServerName = ""
    @State private var newServerHost = ""
    @State private var newServerPort = "9099"
    @State private var showAddServerForm = false
    @State private var proxyRemoteSession: Bool
    @State private var proxyAddress: String
    @State private var serverConfigurationError: String?
    @FocusState private var focusedField: ServerField?

    private enum ServerField: Hashable {
        case name, host, port, proxy
    }

    init(session: RemoteSessionModel) {
        self.session = session
        _proxyRemoteSession = State(initialValue: session.proxyRemoteSession)
        _proxyAddress = State(initialValue: session.signalingProxy)
    }

    private var activeEndpoint: String {
        (session.customServer ?? .official).historyEndpoint
    }

    var body: some View {
        Form {
            Section(NSLocalizedString("传输方式", comment: "")) {
                Toggle(NSLocalizedString("强制中继连接", comment: ""), isOn: $session.forceRelay)
                    .disabled(session.isConnecting || session.isConnected)
            }
            .listRowBackground(MobileTheme.surface)

            Section {
                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    session.selectSignalServer(nil)
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(NSLocalizedString("官方服务器（默认）", comment: ""))
                                .font(.body.weight(session.customServer == nil ? .semibold : .regular))
                                .foregroundStyle(LGColors.inkPrimary)
                            Text("api.crossdesk.cn:9099")
                                .font(LGFonts.mono(11.5))
                                .foregroundStyle(LGColors.inkSecondary)
                        }
                        Spacer()
                        if session.customServer == nil {
                            Image(systemName: "checkmark.circle.fill")
                                .foregroundStyle(LGColors.blue)
                        }
                    }
                }
                .disabled(session.isConnecting || session.isConnected)

                ForEach(session.savedServers) { server in
                    let isSelected = activeEndpoint == server.configuration.historyEndpoint
                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        session.selectSignalServer(server.configuration)
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(server.displayName)
                                    .font(.body.weight(isSelected ? .semibold : .regular))
                                    .foregroundStyle(LGColors.inkPrimary)
                                Text(server.endpointLabel)
                                    .font(LGFonts.mono(11.5))
                                    .foregroundStyle(LGColors.inkSecondary)
                            }
                            Spacer()
                            if isSelected {
                                Image(systemName: "checkmark.circle.fill")
                                    .foregroundStyle(LGColors.blue)
                            }
                        }
                    }
                    .disabled(session.isConnecting || session.isConnected)
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button(role: .destructive) {
                            session.deleteSavedSignalServer(server)
                        } label: {
                            Label(NSLocalizedString("删除", comment: ""), systemImage: "trash")
                        }
                    }
                }

                if showAddServerForm {
                    LabeledContent(NSLocalizedString("备注名称", comment: "")) {
                        TextField(NSLocalizedString("可选（如 家庭节点）", comment: ""), text: $newServerName)
                            .multilineTextAlignment(.trailing)
                            .focused($focusedField, equals: .name)
                    }
                    LabeledContent(NSLocalizedString("服务器地址", comment: "")) {
                        TextField(NSLocalizedString("填写域名或 IP", comment: ""), text: $newServerHost)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                            .multilineTextAlignment(.trailing)
                            .focused($focusedField, equals: .host)
                    }
                    LabeledContent(NSLocalizedString("端口", comment: "")) {
                        TextField("9099", text: $newServerPort)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                            .focused($focusedField, equals: .port)
                    }
                    HStack {
                        Button(NSLocalizedString("取消", comment: ""), role: .cancel) {
                            showAddServerForm = false
                            serverConfigurationError = nil
                            focusedField = nil
                        }
                        Spacer()
                        Button(NSLocalizedString("保存并切换", comment: "")) {
                            addAndSelectServer()
                        }
                        .fontWeight(.semibold)
                    }
                } else {
                    Button {
                        showAddServerForm = true
                        serverConfigurationError = nil
                    } label: {
                        Label(NSLocalizedString("添加自建服务器", comment: ""), systemImage: "plus.circle.fill")
                            .foregroundStyle(LGColors.blue)
                    }
                    .disabled(session.isConnecting || session.isConnected)
                }
            } header: {
                Text(NSLocalizedString("常用信令服务器（点选即切换）", comment: ""))
            } footer: {
                if let serverConfigurationError {
                    Text(serverConfigurationError)
                        .foregroundStyle(MobileTheme.error)
                } else {
                    Text(NSLocalizedString("支持保存多个自建节点一键切换；左滑自建节点可删除。", comment: ""))
                }
            }
            .listRowBackground(MobileTheme.surface)

            Section(NSLocalizedString("网络代理", comment: "")) {
                Toggle(NSLocalizedString("远控数据也使用代理", comment: ""), isOn: $proxyRemoteSession)
                TextField(NSLocalizedString("proxy:8080（留空直连）", comment: ""), text: $proxyAddress)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                    .focused($focusedField, equals: .proxy)
                    .submitLabel(.done)
                    .onSubmit { focusedField = nil }
            }
            .listRowBackground(MobileTheme.surface)

            Section(NSLocalizedString("网络诊断", comment: "")) {
                Button(NSLocalizedString("复制诊断 ID", comment: "")) {
                    session.copyDiagnostics(lastFailure: false)
                }
                Button(NSLocalizedString("复制最近故障信息", comment: "")) {
                    session.copyDiagnostics(lastFailure: true)
                }
            }
            .listRowBackground(MobileTheme.surface)
        }
        .scrollContentBackground(.hidden)
        .readableContentWidth()
        .background(LGAuroraBackground(preset: .substageIndigo))
        .navigationTitle(NSLocalizedString("网络与服务器", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .scrollDismissesKeyboard(.interactively)
        .onValueChange(of: proxyRemoteSession) { _ in
            validateAndApplyProxy()
        }
        .onValueChange(of: focusedField) { field in
            if field == nil { validateAndApplyProxy() }
        }
        .onDisappear {
            focusedField = nil
            validateAndApplyProxy()
        }
        .toolbar {
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                Button(NSLocalizedString("完成", comment: "")) {
                    focusedField = nil
                }
            }
        }
    }

    private func addAndSelectServer() {
        let host = newServerHost.trimmingCharacters(in: .whitespacesAndNewlines)
        let port = newServerPort.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty else {
            serverConfigurationError = NSLocalizedString("请输入服务器地址。", comment: "")
            return
        }
        guard let portNumber = Int(port), (1...65535).contains(portNumber) else {
            serverConfigurationError = NSLocalizedString("请输入 1–65535 范围内的端口。", comment: "")
            return
        }
        serverConfigurationError = nil
        focusedField = nil
        session.saveCustomSignalServer(name: newServerName, host: host, port: portNumber, activate: true)
        newServerName = ""
        newServerHost = ""
        newServerPort = "9099"
        showAddServerForm = false
    }

    private func validateAndApplyProxy() {
        guard let proxy = CrossDeskRTCBridge.normalizedProxy(proxyAddress, full: proxyRemoteSession) else {
            serverConfigurationError = NSLocalizedString("请检查代理地址和账号设置。", comment: "")
            return
        }
        serverConfigurationError = nil
        session.setNetworkSettings(server: session.customServer, proxy: proxy, full: proxyRemoteSession)
    }
}

private struct PrivacySecuritySettingsView: View {
    @ObservedObject var session: RemoteSessionModel

    var body: some View {
        Form {
            PrivacySettingsSection(session: session)
            Section {
                NavigationLink(NSLocalizedString("本机配对指纹", comment: "")) {
                    DevicePairingView(deviceID: session.localIdentity)
                }
            } footer: {
                Text(NSLocalizedString("本设备仅作为控制端使用，无访问密码。", comment: ""))
            }
            .listRowBackground(MobileTheme.surface)
        }
        .scrollContentBackground(.hidden)
        .readableContentWidth()
        .background(LGAuroraBackground(preset: .substageIndigo))
        .navigationTitle(NSLocalizedString("隐私与安全", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
    }
}
