import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// Immersive Multi-Tab Glacier Mist Terminal Workbench supporting BOTH:
/// - Track A: Standard Direct/ProxyJump SSHv2 + TOFU SHA-256 + SFTP + Live `-L` Port Forwarding
/// - Track B: Zero-SSH Persistent P2P Remote PTY + Session Re-Attach + 0ms OOB SIGINT
struct UuTerminalSessionView: View {
    @ObservedObject var controller: UuTerminalController
    @ObservedObject var hostStore = SshHostStore.shared
    let p2pAvailable: Bool
    let remoteDeviceName: String
    let onDismiss: () -> Void

    @State private var focusTrigger = 0
    @State private var resignTrigger = 0
    @State private var showingSftp = false
    @State private var showingPortForwards = false
    @State private var showingSnippets = false
    @State private var showingP2pSessions = false
    @State private var showingNewHostPicker = false
    @State private var editingNewHost = false

    var body: some View {
        ZStack {
            Color(red: 0.027, green: 0.051, blue: 0.086)
                .ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                ZStack(alignment: .top) {
                    if let tab = controller.activeTab {
                        UuTerminalCanvasView(
                            controller: controller,
                            gridRevision: controller.gridRevision,
                            fontSize: controller.fontSize,
                            focusTrigger: focusTrigger,
                            resignTrigger: resignTrigger
                        )
                        .id(tab.tabId)

                        if tab.isConnecting {
                            statusOverlay(
                                icon: "bolt.horizontal.circle",
                                title: "正在建立终端会话…",
                                subtitle: tab.subtitle,
                                accent: LGColors.blue,
                                showProgress: true,
                                showReconnect: false
                            )
                        } else if tab.isError {
                            statusOverlay(
                                icon: "exclamationmark.triangle.fill",
                                title: "终端连接失败",
                                subtitle: tab.lastError.isEmpty ? "请检查网络或认证凭据" : tab.lastError,
                                accent: LGColors.coral,
                                showProgress: false,
                                showReconnect: true
                            )
                        } else if tab.isExited {
                            VStack {
                                Spacer()
                                HStack(spacing: 10) {
                                    Text("进程已退出 (code: \(tab.exitCode ?? 0))")
                                        .font(LGFonts.mono(12))
                                        .foregroundStyle(.white)
                                    Button("重新连接") {
                                        controller.reconnectActiveTab()
                                    }
                                    .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 8)
                                .background(LGCapsuleGlassBackground(feather: .dock, accentTint: LGColors.amber))
                                .padding(.bottom, 12)
                            }
                        }

                        // Scrollback indicator pill
                        if controller.activeScrollOffset > 0 {
                            Button {
                                if let id = controller.activeTabId {
                                    controller.setScrollOffset(0, for: id)
                                }
                            } label: {
                                HStack(spacing: 6) {
                                    Image(systemName: "arrow.down.to.line")
                                        .font(.system(size: 11, weight: .bold))
                                    Text("历史回滚 +\(controller.activeScrollOffset) 行 · 回到底部")
                                        .font(LGFonts.mono(11.5, bold: true))
                                }
                                .foregroundStyle(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(LGCapsuleGlassBackground(feather: .dock, accentTint: LGColors.blue))
                            }
                            .buttonStyle(.plain)
                            .padding(.top, 10)
                        }
                    } else {
                        VStack(spacing: 14) {
                            Image(systemName: "terminal")
                                .font(.system(size: 36, weight: .light))
                                .foregroundStyle(LGColors.blue)
                            Text("当前没有打开的终端标签")
                                .font(LGFonts.headline(16))
                                .foregroundStyle(.white)
                            HStack(spacing: 10) {
                                if p2pAvailable {
                                    Button("新建 P2P 终端") {
                                        controller.openP2pTerminal(title: remoteDeviceName.isEmpty ? "P2P 终端" : remoteDeviceName)
                                    }
                                    .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                                }
                                Button("连接 SSH 主机") {
                                    showingNewHostPicker = true
                                }
                                .buttonStyle(LGSecondaryGlassButtonStyle(compact: true))
                            }
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }

                    // Transient Toast
                    if let toast = controller.toastMessage {
                        Text(toast)
                            .font(LGFonts.micro(12))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 7)
                            .background(LGCapsuleGlassBackground(feather: .dock, accentTint: LGColors.blue))
                            .padding(.top, 10)
                            .transition(.opacity)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                // Mobile Extra-Key Bar tightly docked above keyboard
                UuTerminalExtraKeyBar(
                    controller: controller,
                    onOpenSnippets: { showingSnippets = true },
                    onToggleKeyboard: { resignTrigger += 1 }
                )
            }

            // Strict TOFU Host Key Verification / Key-Changed MITM Modal
            if let tab = controller.activeTab, let prompt = tab.hostKeyPrompt, tab.isAwaitingHostKey {
                tofuOverlay(tabId: tab.tabId, prompt: prompt)
            }
        }
        .preferredColorScheme(.dark)
        .onAppear {
            if p2pAvailable { controller.requestP2pSessionList() }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                focusTrigger += 1
            }
        }
        .onDisappear {
            controller.scheduleHeadlessDisconnectIfIdle()
        }
        .sheet(isPresented: $showingSftp) {
            SftpBrowserSheet(controller: controller)
                .presentationDetents([.large])
        }
        .sheet(isPresented: $showingPortForwards) {
            PortForwardsSheet(controller: controller)
                .presentationDetents([.medium, .large])
        }
        .sheet(isPresented: $showingSnippets) {
            SnippetsSheet(controller: controller, store: hostStore)
                .presentationDetents([.medium, .large])
        }
        .sheet(isPresented: $showingP2pSessions) {
            P2pSessionsSheet(controller: controller, remoteDeviceName: remoteDeviceName)
                .presentationDetents([.medium, .large])
        }
        .sheet(isPresented: $showingNewHostPicker) {
            NewTerminalHostPickerSheet(
                hostStore: hostStore,
                p2pAvailable: p2pAvailable,
                remoteDeviceName: remoteDeviceName,
                onPickSsh: { host in
                    showingNewHostPicker = false
                    controller.openSshHost(host)
                },
                onCreateNewSsh: {
                    showingNewHostPicker = false
                    editingNewHost = true
                },
                onOpenP2p: {
                    showingNewHostPicker = false
                    controller.openP2pTerminal(title: remoteDeviceName.isEmpty ? "P2P 终端" : remoteDeviceName)
                }
            )
            .presentationDetents([.medium, .large])
        }
        .sheet(isPresented: $editingNewHost) {
            SshHostEditorSheet { saved in
                controller.openSshHost(saved)
            }
        }
    }

    // MARK: - Top Tab & Tool Bar

    private var topBar: some View {
        HStack(spacing: 6) {
            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                onDismiss()
            } label: {
                Image(systemName: "chevron.down")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 32, height: 32)
                    .background(Color.white.opacity(0.10), in: Circle())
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
                        showingNewHostPicker = true
                    } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundStyle(LGColors.blue)
                            .frame(width: 28, height: 28)
                            .background(LGColors.blue.opacity(0.15), in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("新建终端标签")
                }
            }

            // Right Action Buttons
            if let tab = controller.activeTab {
                if tab.isSsh {
                    topIconBtn(icon: "folder.fill", tint: LGColors.blue, label: "SFTP") {
                        showingSftp = true
                    }
                    topIconBtn(
                        icon: "arrow.left.arrow.right.circle",
                        tint: controller.portForwards.isEmpty ? Color.white.opacity(0.75) : LGColors.emerald,
                        label: "端口转发"
                    ) {
                        controller.refreshPortForwards()
                        showingPortForwards = true
                    }
                } else if tab.isP2p {
                    topIconBtn(icon: "rectangle.stack", tint: LGColors.emerald, label: "远端会话") {
                        controller.requestP2pSessionList()
                        showingP2pSessions = true
                    }
                }
            }

            Menu {
                Button {
                    controller.fontSize = min(22, controller.fontSize + 1)
                } label: { Label("放大字号 (\(Int(controller.fontSize))pt)", systemImage: "textformat.size.larger") }
                Button {
                    controller.fontSize = max(10, controller.fontSize - 1)
                } label: { Label("缩小字号", systemImage: "textformat.size.smaller") }
                Divider()
                Button { controller.pasteFromClipboard() } label: { Label("粘贴剪贴板 (Bracketed)", systemImage: "doc.on.clipboard") }
                Button { controller.copyEntireViewport() } label: { Label("复制当前屏幕文本", systemImage: "doc.on.doc") }
                Button { showingSnippets = true } label: { Label("快捷命令片段", systemImage: "text.badge.star") }
                Menu {
                    ForEach(TerminalShellPreset.allCases.filter { $0 != .custom }) { preset in
                        Button {
                            hostStore.defaultTerminalShell = preset.rawValue
                            controller.showToast("默认 Shell 已设为 \(preset.shortTitle)（新会话生效）")
                        } label: {
                            if TerminalShellPreset.parse(hostStore.defaultTerminalShell).preset == preset {
                                Label(preset.title, systemImage: "checkmark")
                            } else {
                                Text(preset.title)
                            }
                        }
                    }
                } label: {
                    Label("默认 Shell · \(hostStore.defaultShellDisplayTitle)", systemImage: "terminal")
                }
                Divider()
                Button { controller.clearActiveTab() } label: { Label("清屏", systemImage: "sparkles") }
                Button { controller.reconnectActiveTab() } label: { Label("重新连接", systemImage: "arrow.clockwise") }
                if let session = controller.remoteSession, session.isConnected, session.terminalOnly {
                    Divider()
                    Button {
                        onDismiss()
                        session.upgradeTerminalSessionToDesktop()
                    } label: { Label("切换到远程桌面画面", systemImage: "desktopcomputer") }
                }
                if let devID = controller.linkedP2pDeviceID ?? controller.remoteSession?.currentRemoteID,
                   !devID.isEmpty,
                   let ssh = SshHostStore.shared.fallbackConfig(forDeviceID: devID),
                   controller.activeTab?.isP2p == true {
                    Button {
                        controller.openSshHost(ssh)
                    } label: { Label("用 SSH 通道打开新标签", systemImage: "key.horizontal") }
                }
                if p2pAvailable, controller.activeTab?.isSsh == true {
                    Button {
                        controller.openP2pTerminal(title: remoteDeviceName.isEmpty ? "P2P 终端" : remoteDeviceName)
                    } label: { Label("用 P2P 免 SSH 打开新标签", systemImage: "bolt.shield") }
                }
                if let tab = controller.activeTab, tab.isP2p {
                    Divider()
                    Button(role: .destructive) {
                        controller.closeTab(tab.tabId, terminateRemote: true)
                    } label: { Label("终止远端持久化 Shell", systemImage: "xmark.octagon") }
                }
            } label: {
                Image(systemName: "ellipsis.circle")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white.opacity(0.85))
                    .frame(width: 30, height: 30)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 7)
        .background(Color(red: 0.043, green: 0.078, blue: 0.133).opacity(0.96))
        .overlay(alignment: .bottom) {
            Rectangle()
                .fill(Color(red: 0.73, green: 0.90, blue: 0.99).opacity(0.14))
                .frame(height: 0.6)
        }
    }

    private func tabChip(_ tab: TerminalTabModel) -> some View {
        let selected = (controller.activeTabId == tab.tabId)
        let trackAccent: Color = tab.isP2p ? LGColors.emerald : LGColors.blue
        let fillCol: Color = selected ? LGColors.blue.opacity(0.22) : Color.white.opacity(0.07)
        let strokeCol: Color = selected ? LGColors.blue.opacity(0.55) : Color.white.opacity(0.12)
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
                .foregroundStyle(selected ? .white : Color.white.opacity(0.68))
                .lineLimit(1)
            Button {
                controller.closeTab(tab.tabId, terminateRemote: false)
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 9, weight: .bold))
                    .foregroundStyle(Color.white.opacity(0.58))
                    .frame(width: 18, height: 18)
            }
            .buttonStyle(.plain)
        }
        .padding(.leading, 8)
        .padding(.trailing, 5)
        .frame(height: 30)
        .background(Capsule(style: .continuous).fill(fillCol))
        .overlay(Capsule(style: .continuous).strokeBorder(strokeCol, lineWidth: 0.6))
        .onTapGesture {
            controller.selectTab(tab.tabId)
        }
    }

    private func topIconBtn(icon: String, tint: Color, label: String, action: @escaping () -> Void) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            Image(systemName: icon)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 30, height: 30)
                .background(Color.white.opacity(0.08), in: Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }

    private func tabStatusColor(_ tab: TerminalTabModel) -> Color {
        if tab.isConnected { return LGColors.emerald }
        if tab.isConnecting { return LGColors.amber }
        if tab.isAwaitingHostKey { return LGColors.amber }
        return LGColors.coral
    }

    private func statusOverlay(icon: String, title: String, subtitle: String, accent: Color,
                               showProgress: Bool, showReconnect: Bool) -> some View {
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
                .foregroundStyle(.white)
            if !subtitle.isEmpty {
                Text(subtitle)
                    .font(LGFonts.mono(12))
                    .foregroundStyle(Color.white.opacity(0.75))
                    .multilineTextAlignment(.center)
                    .lineLimit(4)
            }
            if showReconnect {
                Button("重新连接") {
                    controller.reconnectActiveTab()
                }
                .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                .padding(.top, 4)
            }
        }
        .padding(22)
        .frame(maxWidth: 330)
        .background(LGRoundedGlassBackground(cornerRadius: LGRadius.xl, feather: .heroCard, accentGlow: accent))
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - Strict TOFU Verification / Key-Changed Warning Modal

    private func tofuOverlay(tabId: Int32, prompt: SshHostKeyPromptModel) -> some View {
        ZStack {
            Color.black.opacity(0.68).ignoresSafeArea()
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 10) {
                    Image(systemName: prompt.isChanged ? "exclamationmark.shield.fill" : "checkmark.shield.fill")
                        .font(.system(size: 24))
                        .foregroundStyle(prompt.isChanged ? LGColors.coral : LGColors.blue)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(prompt.isChanged ? "警告：主机公钥指纹已变更！" : "首次连接，请核对主机指纹")
                            .font(LGFonts.headline(16, bold: true))
                            .foregroundStyle(prompt.isChanged ? LGColors.coral : .white)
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
                    Button {
                        controller.closeTab(tabId, terminateRemote: false)
                    } label: {
                        Text(prompt.isChanged ? "断开（推荐）" : "取消")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(LGSecondaryGlassButtonStyle(accent: prompt.isChanged ? LGColors.blue : nil))

                    Button {
                        controller.acceptHostKeyAndReconnect(tabId: tabId, fingerprint: prompt.fingerprintSha256)
                    } label: {
                        Text(prompt.isChanged ? "接受风险并更新" : "信任并连接")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(LGPrimaryGlassButtonStyle())
                }
            }
            .padding(20)
            .frame(maxWidth: 380)
            .background(
                LGRoundedGlassBackground(
                    cornerRadius: LGRadius.xxl,
                    feather: .heroCard,
                    accentGlow: prompt.isChanged ? LGColors.coral : LGColors.blue
                )
            )
            .padding(.horizontal, 18)
        }
    }
}

// MARK: - SFTP File Manager Sheet

private struct SftpBrowserSheet: View {
    @ObservedObject var controller: UuTerminalController
    @Environment(\.dismiss) private var dismiss

    @State private var currentPath = "."
    @State private var entries: [SftpEntryModel] = []
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var uploadingPicker = false
    @State private var mkdirAlert = false
    @State private var newDirName = ""
    @State private var renameTarget: SftpEntryModel?
    @State private var renameDraft = ""
    @State private var shareURL: URL?

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                // Path Breadcrumb Bar
                HStack(spacing: 8) {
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
                .background(LGColors.insetCard)

                if let errorMessage {
                    Text(errorMessage)
                        .font(.caption)
                        .foregroundStyle(LGColors.coral)
                        .padding(10)
                }

                if loading {
                    ProgressView("正在读取远端目录…")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    List {
                        ForEach(entries) { entry in
                            HStack(spacing: 10) {
                                Image(systemName: entry.isDir ? "folder.fill" : "doc.text")
                                    .foregroundStyle(entry.isDir ? LGColors.blue : LGColors.inkSecondary)
                                    .frame(width: 24)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(entry.name)
                                        .font(LGFonts.headline(14))
                                        .lineLimit(1)
                                    Text("\(entry.permissionString) · \(entry.isDir ? "目录" : ByteCountFormatter.string(fromByteCount: Int64(entry.size), countStyle: .file))")
                                        .font(LGFonts.mono(11))
                                        .foregroundStyle(.secondary)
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
                                } else {
                                    Task { await downloadAndShare(entry) }
                                }
                            }
                            .contextMenu {
                                if !entry.isDir {
                                    Button {
                                        Task { await downloadAndShare(entry) }
                                    } label: { Label("下载并分享", systemImage: "square.and.arrow.down") }
                                }
                                Button {
                                    renameTarget = entry
                                    renameDraft = entry.name
                                } label: { Label("重命名", systemImage: "pencil") }
                                Button(role: .destructive) {
                                    Task {
                                        let r = await controller.sftpRemove(remotePath: entry.path, isDir: entry.isDir)
                                        if r.ok { await loadDir(currentPath) }
                                        else { errorMessage = r.error }
                                    }
                                } label: { Label("删除", systemImage: "trash") }
                            }
                        }
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle("SFTP 文件管理")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
                ToolbarItemGroup(placement: .primaryAction) {
                    Button { mkdirAlert = true } label: { Image(systemName: "folder.badge.plus") }
                    Button { uploadingPicker = true } label: { Image(systemName: "arrow.up.doc") }
                }
            }
            .task { await loadDir(currentPath) }
            .fileImporter(isPresented: $uploadingPicker, allowedContentTypes: [.item]) { result in
                if case .success(let url) = result {
                    Task {
                        loading = true
                        let res = await controller.sftpUpload(localURL: url, remoteDir: currentPath)
                        if res.ok {
                            controller.showToast("已上传 \(url.lastPathComponent)")
                            await loadDir(currentPath)
                        } else {
                            loading = false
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
        if currentPath == "." || currentPath == "/" {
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
            currentPath = path
            entries = res.entries
        } else {
            errorMessage = res.error.isEmpty ? "读取目录失败" : res.error
        }
    }

    private func downloadAndShare(_ entry: SftpEntryModel) async {
        loading = true
        let (url, err) = await controller.sftpDownload(remotePath: entry.path, fileName: entry.name)
        loading = false
        if let url {
            shareURL = url
        } else {
            errorMessage = err ?? "下载失败"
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
    @State private var localPort = "1455"
    @State private var remoteHost = "127.0.0.1"
    @State private var remotePort = "1455"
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
                            HStack {
                                Circle()
                                    .fill(pf.listening ? LGColors.emerald : LGColors.coral)
                                    .frame(width: 8, height: 8)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(pf.label.isEmpty ? "本地隧道" : pf.label)
                                        .font(LGFonts.headline(14))
                                    Text("\(pf.localHost):\(pf.localPort) → \(pf.remoteHost):\(pf.remotePort)")
                                        .font(LGFonts.mono(12))
                                        .foregroundStyle(.secondary)
                                    Text("连接数 \(pf.activeConnections) · ↑\(pf.bytesTx)B ↓\(pf.bytesRx)B")
                                        .font(LGFonts.mono(10.5))
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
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
                        Button("启动转发") {
                            startRule()
                        }
                        .buttonStyle(.borderedProminent)
                        Button("OAuth 1455 模板") {
                            label = "AI CLI OAuth 回调"
                            localPort = "1455"
                            remoteHost = "127.0.0.1"
                            remotePort = "1455"
                            startRule()
                        }
                        .buttonStyle(.bordered)
                    }
                }
            }
            .navigationTitle("端口转发 (-L)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } }
                ToolbarItem(placement: .primaryAction) {
                    Button { controller.refreshPortForwards() } label: { Image(systemName: "arrow.clockwise") }
                }
            }
        }
    }

    private func startRule() {
        guard let lp = Int(localPort), (1...65535).contains(lp),
              let rp = Int(remotePort), (1...65535).contains(rp) else {
            errorMsg = "端口必须在 1–65535 之间"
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
        }
    }
}

// MARK: - Snippets Library Sheet

private struct SnippetsSheet: View {
    @ObservedObject var controller: UuTerminalController
    @ObservedObject var store: SshHostStore
    @Environment(\.dismiss) private var dismiss

    @State private var adding = false
    @State private var title = ""
    @State private var command = ""
    @State private var autoEnter = true

    var body: some View {
        NavigationStack {
            List {
                if adding {
                    Section("新建命令片段") {
                        TextField("标题（如 查看日志）", text: $title)
                        TextField("Shell 命令", text: $command)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .font(LGFonts.mono(13))
                        Toggle("发送后自动回车", isOn: $autoEnter)
                        HStack {
                            Button("保存") {
                                let t = title.trimmingCharacters(in: .whitespacesAndNewlines)
                                let c = command.trimmingCharacters(in: .whitespacesAndNewlines)
                                guard !t.isEmpty, !c.isEmpty else { return }
                                store.addSnippet(TerminalSnippet(title: t, command: c, category: "自定义", autoEnter: autoEnter, isBuiltin: false))
                                title = ""; command = ""; adding = false
                            }
                            .buttonStyle(.borderedProminent)
                            Button("取消", role: .cancel) { adding = false }
                                .buttonStyle(.bordered)
                        }
                    }
                }

                Section("点击即发送") {
                    ForEach(store.allSnippets) { snippet in
                        Button {
                            controller.runSnippet(snippet)
                            dismiss()
                        } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                HStack {
                                    Text(snippet.title)
                                        .font(LGFonts.headline(14))
                                        .foregroundStyle(.primary)
                                    Spacer()
                                    Text(snippet.category)
                                        .font(LGFonts.micro(10))
                                        .foregroundStyle(LGColors.blue)
                                }
                                Text(snippet.command)
                                    .font(LGFonts.mono(12))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                        }
                        .swipeActions(edge: .trailing) {
                            if !snippet.isBuiltin {
                                Button(role: .destructive) {
                                    store.deleteSnippet(snippet.id)
                                } label: { Label("删除", systemImage: "trash") }
                            }
                        }
                    }
                }
            }
            .navigationTitle("命令片段库")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } }
                ToolbarItem(placement: .primaryAction) {
                    Button { adding.toggle() } label: { Image(systemName: "plus") }
                }
            }
        }
    }
}

// MARK: - P2P Persistent Sessions Sheet

private struct P2pSessionsSheet: View {
    @ObservedObject var controller: UuTerminalController
    let remoteDeviceName: String
    @Environment(\.dismiss) private var dismiss

    private var attachedTermNums: Set<UInt16> {
        Set(controller.tabs.filter(\.isP2p).map(\.remoteTermNum))
    }

    private var detachedCount: Int {
        controller.p2pSessions.filter { !attachedTermNums.contains($0.termNum) }.count
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        controller.openP2pTerminal(title: remoteDeviceName.isEmpty ? "P2P 终端" : remoteDeviceName)
                        dismiss()
                    } label: {
                        Label("在远端主机新建持久化终端", systemImage: "plus.rectangle.fill")
                    }
                    if detachedCount > 0 {
                        Button(role: .destructive) {
                            controller.terminateDetachedBackgroundP2pSessions()
                        } label: {
                            Label("清理未打开的后台会话 (\(detachedCount))", systemImage: "trash")
                        }
                    }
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
                        Text("点击会话可重新接入；点击右侧删除图标或左滑可终止并移除远端后台 Shell。")
                    }
                }
            }
            .navigationTitle("远端 P2P 持久化会话")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                controller.requestP2pSessionList()
                controller.refreshP2pSessions(fromHostListResp: false)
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
        }
    }

    @ViewBuilder
    private func sessionRow(_ item: P2pRemoteSessionInfo) -> some View {
        let isAttached = attachedTermNums.contains(item.termNum)
        HStack(spacing: 10) {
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
                            LGMicroBadge(text: "已打开", active: true, accent: LGColors.blue)
                        }
                        Spacer()
                        LGMicroBadge(
                            text: item.state == "running" ? "运行中" : "已退出",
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

            Button(role: .destructive) {
                controller.terminateRemoteP2pSession(item)
            } label: {
                Image(systemName: "trash")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(LGColors.coral)
                    .frame(width: 34, height: 34)
                    .background(LGColors.coral.opacity(0.14), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("终止并删除会话")
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
            Button(role: .destructive) {
                controller.terminateRemoteP2pSession(item)
            } label: {
                Label("删除", systemImage: "trash")
            }
        }
    }
}

// MARK: - New Tab Host Picker

private struct NewTerminalHostPickerSheet: View {
    @ObservedObject var hostStore: SshHostStore
    let p2pAvailable: Bool
    let remoteDeviceName: String
    let onPickSsh: (SshHostRecord) -> Void
    let onCreateNewSsh: () -> Void
    let onOpenP2p: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                if p2pAvailable {
                    Section("当前远控主机 (免 SSH)") {
                        Button(action: onOpenP2p) {
                            Label("新建 P2P 持久化终端 (\(remoteDeviceName.isEmpty ? "当前主机" : remoteDeviceName))", systemImage: "bolt.shield.fill")
                                .foregroundStyle(LGColors.emerald)
                        }
                    }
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
                            VStack(alignment: .leading, spacing: 2) {
                                Text(host.displayName).font(LGFonts.headline(14))
                                Text(host.endpointSummary).font(LGFonts.mono(12)).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            .navigationTitle("新建终端标签")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } }
            }
        }
    }
}
