import SwiftUI
import UniformTypeIdentifiers

/// Unified Glacier Mist SSH Host & Per-Device SSH Fallback Editor.
/// Supports smart `ssh -p 2222 user@host` paste parsing with inline feedback, Keychain secrets
/// (never wiping inactive auth credentials), PEM file import, collapsible Advanced/Port-Forwarding
/// sections, TOFU fingerprint pinning, and live Test Connection.
struct SshHostEditorSheet: View {
    let existing: SshHostRecord?
    let linkedDeviceID: String?
    let linkedDeviceName: String?
    let onSaved: ((SshHostRecord) -> Void)?

    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var store = SshHostStore.shared

    @State private var recordId: String
    @State private var quickParseInput = ""
    @State private var quickParseError: String? = nil
    @State private var name: String
    @State private var host: String
    @State private var portText: String
    @State private var username: String
    @State private var authKind: SshAuthKind
    @State private var password: String
    @State private var passwordVisible = false
    @State private var privateKeyPem: String
    @State private var passphrase: String
    @State private var passphraseVisible = false
    @State private var jumpHostId: String
    @State private var shellSelection: String
    @State private var customShellCommand: String
    @State private var startupCommand: String
    @State private var preferSsh: Bool
    @State private var autoFallback: Bool
    @State private var pinnedFingerprint: String
    @State private var portForwards: [SshPortForwardConfig]

    @State private var advancedExpanded: Bool
    @State private var forwardsExpanded: Bool
    @State private var importingKeyFile = false
    @State private var newRuleLabel = ""
    @State private var newLocalPort = ""
    @State private var newRemoteHost = "127.0.0.1"
    @State private var newRemotePort = ""

    @State private var testing = false
    @State private var testStatusMessage: String?
    @State private var testSucceeded: Bool?
    @State private var pendingTestPrompt: SshHostKeyPromptModel?
    @State private var confirmDelete = false
    @State private var vaultErrorMessage: String? = nil
    @State private var keyImportErrorMessage: String? = nil
    @State private var portForwardError: String? = nil

    init(existing: SshHostRecord? = nil,
         linkedDeviceID: String? = nil,
         linkedDeviceName: String? = nil,
         onSaved: ((SshHostRecord) -> Void)? = nil) {
        self.existing = existing
        self.linkedDeviceID = linkedDeviceID ?? existing?.linkedDeviceID
        self.linkedDeviceName = linkedDeviceName
        self.onSaved = onSaved

        let id = existing?.id ?? UUID().uuidString
        _recordId = State(initialValue: id)
        _name = State(initialValue: existing?.name ?? (linkedDeviceName.map { "\($0) SSH" } ?? ""))
        _host = State(initialValue: existing?.host ?? "")
        _portText = State(initialValue: String(existing?.port ?? 22))
        _username = State(initialValue: existing?.username ?? "root")
        _authKind = State(initialValue: existing?.authKind ?? .password)
        _password = State(initialValue: existing != nil ? KeychainSshVault.load(hostId: id, kind: .password) : "")
        _privateKeyPem = State(initialValue: existing != nil ? KeychainSshVault.load(hostId: id, kind: .privateKeyPem) : "")
        _passphrase = State(initialValue: existing != nil ? KeychainSshVault.load(hostId: id, kind: .privateKeyPassphrase) : "")
        _jumpHostId = State(initialValue: existing?.jumpHostId ?? "")
        let existingShell = existing?.preferredShell.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if existingShell.isEmpty {
            _shellSelection = State(initialValue: "")
            _customShellCommand = State(initialValue: "")
        } else {
            let parsed = TerminalShellPreset.parse(existingShell)
            _shellSelection = State(initialValue: parsed.preset.rawValue)
            _customShellCommand = State(initialValue: parsed.custom)
        }
        _startupCommand = State(initialValue: existing?.startupCommand ?? "")
        _preferSsh = State(initialValue: existing?.preferSsh ?? false)
        _autoFallback = State(initialValue: existing?.autoFallback ?? true)
        _pinnedFingerprint = State(initialValue: existing?.pinnedFingerprintSha256 ?? "")
        _portForwards = State(initialValue: existing?.portForwards ?? [])

        let hasAdvanced = !existingShell.isEmpty || !(existing?.jumpHostId ?? "").isEmpty || !(existing?.startupCommand ?? "").isEmpty
        _advancedExpanded = State(initialValue: hasAdvanced)
        _forwardsExpanded = State(initialValue: !(existing?.portForwards.isEmpty ?? true))
    }

    private var availableJumpHosts: [SshHostRecord] {
        store.standaloneHosts.filter { $0.id != recordId }
    }

    private var parsedPort: Int {
        Int(portText.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 22
    }

    private var canSave: Bool {
        !host.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && (1...65535).contains(parsedPort)
    }

    private var sheetTitle: String {
        if linkedDeviceID != nil {
            return NSLocalizedString("SSH 终端通道配置", comment: "")
        }
        return existing == nil
            ? NSLocalizedString("添加纯终端 SSH 主机", comment: "")
            : NSLocalizedString("编辑 SSH 主机", comment: "")
    }

    private enum TerminalRoutePolicy: Int, CaseIterable, Identifiable {
        case p2pAutoFallback = 0
        case p2pOnly = 1
        case preferSsh = 2
        var id: Int { rawValue }
        var title: String {
            switch self {
            case .p2pAutoFallback: return L10n.tr("优先 P2P")
            case .p2pOnly: return L10n.tr("仅 P2P")
            case .preferSsh: return L10n.tr("优先 SSH")
            }
        }
    }

    private var routePolicyBinding: Binding<TerminalRoutePolicy> {
        Binding(
            get: {
                if preferSsh { return .preferSsh }
                return autoFallback ? .p2pAutoFallback : .p2pOnly
            },
            set: { policy in
                switch policy {
                case .p2pAutoFallback:
                    preferSsh = false
                    autoFallback = true
                case .p2pOnly:
                    preferSsh = false
                    autoFallback = false
                case .preferSsh:
                    preferSsh = true
                    autoFallback = true
                }
            }
        )
    }

    var body: some View {
        NavigationStack {
            Form {
                if let linkedDeviceName, let linkedDeviceID {
                    Section {
                        HStack(spacing: 10) {
                            Image(systemName: "desktopcomputer")
                                .foregroundStyle(LGColors.blue)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(linkedDeviceName)
                                    .font(LGFonts.headline(14))
                                Text(L10n.format("绑定主机 ID: {0}", linkedDeviceID))
                                    .font(LGFonts.mono(11.5))
                                    .foregroundStyle(.secondary)
                            }
                        }
                        Picker("终端通道策略", selection: routePolicyBinding) {
                            ForEach(TerminalRoutePolicy.allCases) { policy in
                                Text(policy.title).tag(policy)
                            }
                        }
                        .pickerStyle(.segmented)
                    } footer: {
                        Text("「优先 P2P」会在免 SSH 终端不可达时自动回退至此 SSH 通道；「优先 SSH」将直接连接此 SSH 通道（原生带 SFTP 与端口转发）。")
                    }
                    .listRowBackground(MobileTheme.opaqueSurface)
                }

                // Smart target paste helper with inline feedback right here
                Section {
                    HStack(spacing: 8) {
                        TextField("粘贴 ssh -p 2222 user@host 自动解析", text: $quickParseInput)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .font(LGFonts.mono(12.5))
                        Button("识别") {
                            applyQuickParse(quickParseInput)
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.small)
                        .disabled(quickParseInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                    if let quickParseError {
                        Text(quickParseError)
                            .font(.caption)
                            .foregroundStyle(LGColors.coral)
                    }
                } header: {
                    Text("快速解析")
                }
                .listRowBackground(MobileTheme.opaqueSurface)

                // Core host connection fields
                Section("连接信息") {
                    TextField("备注名称（如 生产网关）", text: $name)
                    TextField("主机 IP 或域名", text: $host)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .font(LGFonts.mono(14))
                    HStack {
                        Text("端口")
                        Spacer()
                        TextField("22", text: $portText)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                            .font(LGFonts.mono(14))
                            .frame(width: 90)
                    }
                    TextField("用户名（如 root / ubuntu）", text: $username)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .font(LGFonts.mono(14))
                }
                .listRowBackground(MobileTheme.opaqueSurface)

                // Authentication (Secrets persisted in Keychain only)
                Section {
                    Picker("认证方式", selection: $authKind) {
                        ForEach(SshAuthKind.allCases) { kind in
                            Text(kind.title).tag(kind)
                        }
                    }
                    .pickerStyle(.segmented)

                    if authKind == .privateKey {
                        VStack(alignment: .leading, spacing: 8) {
                            HStack {
                                Text("私钥内容 (OpenSSH / PEM)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Button {
                                    importingKeyFile = true
                                } label: {
                                    Label("导入文件", systemImage: "doc.badge.plus")
                                        .font(.caption.weight(.semibold))
                                }
                                .buttonStyle(.bordered)
                                .controlSize(.small)
                            }
                            TextEditor(text: $privateKeyPem)
                                .font(LGFonts.mono(11))
                                .frame(minHeight: 110)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .overlay(
                                    RoundedRectangle(cornerRadius: 8)
                                        .strokeBorder(LGColors.cardSubtleStroke, lineWidth: 0.7)
                                )
                        }
                        HStack {
                            Group {
                                if passphraseVisible {
                                    TextField("私钥口令（未加密可留空）", text: $passphrase)
                                } else {
                                    SecureField("私钥口令（未加密可留空）", text: $passphrase)
                                }
                            }
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            Button { passphraseVisible.toggle() } label: {
                                Image(systemName: passphraseVisible ? "eye.slash" : "eye")
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(passphraseVisible ? NSLocalizedString("隐藏口令", comment: "") : NSLocalizedString("显示口令", comment: ""))
                        }
                    } else {
                        HStack {
                            Group {
                                if passwordVisible {
                                    TextField(L10n.tr(authKind == .keyboardInteractive ? "主密码（可选，连接时自动弹 2FA 框）" : "SSH 密码"), text: $password)
                                } else {
                                    SecureField(L10n.tr(authKind == .keyboardInteractive ? "主密码（可选，连接时自动弹 2FA 框）" : "SSH 密码"), text: $password)
                                }
                            }
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            Button { passwordVisible.toggle() } label: {
                                Image(systemName: passwordVisible ? "eye.slash" : "eye")
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(passwordVisible ? NSLocalizedString("隐藏密码", comment: "") : NSLocalizedString("显示密码", comment: ""))
                        }
                    }
                } header: {
                    Text("身份凭据（Keychain 硬件级加密存储）")
                }
                .listRowBackground(MobileTheme.opaqueSurface)

                // Collapsible Advanced Settings (ProxyJump, Shell, Startup Command)
                Section {
                    DisclosureGroup("高级路由与默认 Shell", isExpanded: $advancedExpanded) {
                        Picker("默认 Shell", selection: $shellSelection) {
                            Text(L10n.format("跟随全局设置 ({0})", store.defaultShellDisplayTitle)).tag("")
                            ForEach(TerminalShellPreset.allCases) { preset in
                                Text(preset.title).tag(preset.rawValue)
                            }
                        }
                        if shellSelection == TerminalShellPreset.custom.rawValue {
                            TextField("自定义 Shell（如 pwsh -NoProfile）", text: $customShellCommand)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .font(LGFonts.mono(13))
                        }
                        if !availableJumpHosts.isEmpty {
                            Picker("跳板机 (ProxyJump)", selection: $jumpHostId) {
                                Text("直连（不使用跳板机）").tag("")
                                ForEach(availableJumpHosts) { hop in
                                    Text("\(hop.displayName) (\(hop.endpointSummary))").tag(hop.id)
                                }
                            }
                        }
                        TextField("连接后自动执行命令（如 tmux attach）", text: $startupCommand)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .font(LGFonts.mono(13))
                    }

                    DisclosureGroup(L10n.format("本地端口转发 (-L) · {0} 条", portForwards.count), isExpanded: $forwardsExpanded) {
                        ForEach(portForwards) { rule in
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    if !rule.label.isEmpty {
                                        Text(rule.label).font(LGFonts.headline(13))
                                    }
                                    Text("-L \(rule.summary)")
                                        .font(LGFonts.mono(12))
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Button(role: .destructive) {
                                    portForwards.removeAll { $0.id == rule.id }
                                } label: {
                                    Image(systemName: "minus.circle.fill")
                                        .foregroundStyle(LGColors.coral)
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        VStack(alignment: .leading, spacing: 8) {
                            HStack(spacing: 8) {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text("本地端口").font(.caption2).foregroundStyle(.secondary)
                                    TextField("本地如 1455", text: $newLocalPort)
                                        .keyboardType(.numberPad)
                                        .font(LGFonts.mono(12.5))
                                }
                                .frame(width: 82)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text("远端主机").font(.caption2).foregroundStyle(.secondary)
                                    TextField("127.0.0.1", text: $newRemoteHost)
                                        .textInputAutocapitalization(.never)
                                        .autocorrectionDisabled()
                                        .font(LGFonts.mono(12.5))
                                }
                                VStack(alignment: .leading, spacing: 3) {
                                    Text("远端端口").font(.caption2).foregroundStyle(.secondary)
                                    TextField("远端如 1455", text: $newRemotePort)
                                        .keyboardType(.numberPad)
                                        .font(LGFonts.mono(12.5))
                                }
                                .frame(width: 82)
                            }
                            TextField("转发标签（可选，如 AI CLI OAuth）", text: $newRuleLabel)
                                .font(.caption)
                            HStack(spacing: 8) {
                                Button("添加规则") { addPortForwardRule() }
                                    .buttonStyle(.bordered)
                                    .controlSize(.small)
                                Button("+ OAuth 1455") {
                                    portForwardError = nil
                                    if portForwards.contains(where: { $0.localPort == 1455 && $0.remotePort == 1455 }) {
                                        portForwardError = L10n.tr("已存在本地 1455 端口转发规则")
                                        return
                                    }
                                    portForwards.append(SshPortForwardConfig(
                                        label: L10n.tr("AI CLI OAuth 回调"),
                                        localHost: "127.0.0.1",
                                        localPort: 1455,
                                        remoteHost: "127.0.0.1",
                                        remotePort: 1455,
                                        autoStart: true
                                    ))
                                }
                                .buttonStyle(.bordered)
                                .controlSize(.small)
                            }
                            if let portForwardError {
                                Text(portForwardError)
                                    .font(.caption)
                                    .foregroundStyle(LGColors.coral)
                            }
                        }
                    }
                }
                .listRowBackground(MobileTheme.opaqueSurface)

                // TOFU Host Key fingerprint
                if !pinnedFingerprint.isEmpty {
                    Section("TOFU 主机公钥指纹") {
                        Text(pinnedFingerprint)
                            .font(LGFonts.mono(11.5))
                            .foregroundStyle(LGColors.emerald)
                            .textSelection(.enabled)
                        Button("重置已固定指纹", role: .destructive) {
                            pinnedFingerprint = ""
                        }
                    }
                    .listRowBackground(MobileTheme.opaqueSurface)
                }

                // Live Connection Test
                Section {
                    Button {
                        runConnectionTest(acceptFingerprint: nil)
                    } label: {
                        HStack {
                            if testing {
                                ProgressView().controlSize(.small)
                            } else {
                                Image(systemName: "antenna.radiowaves.left.and.right")
                            }
                            Text(L10n.tr(testing ? "正在测试 SSH 握手与认证…" : "测试连接"))
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .disabled(!canSave || testing)

                    if let msg = testStatusMessage {
                        HStack(spacing: 6) {
                            Image(systemName: testSucceeded == true ? "checkmark.circle.fill" : "exclamationmark.triangle.fill")
                                .foregroundStyle(testSucceeded == true ? LGColors.emerald : LGColors.coral)
                            Text(msg)
                                .font(.caption)
                                .foregroundStyle(testSucceeded == true ? LGColors.emerald : LGColors.coral)
                        }
                    }

                    if let prompt = pendingTestPrompt {
                        VStack(alignment: .leading, spacing: 8) {
                            HStack(spacing: 6) {
                                Text(L10n.tr(prompt.isChanged ? "⚠️ 主机指纹已变更！" : "首次连接主机，请核对 SHA-256 指纹："))
                                    .font(.caption.bold())
                                    .foregroundStyle(prompt.isChanged ? LGColors.coral : LGColors.amber)
                                if prompt.jumpHopIndex >= 0 {
                                    LGMicroBadge(text: L10n.format("跳板 #{0}", prompt.jumpHopIndex + 1), active: true, accent: LGColors.amber)
                                }
                            }
                            Text("\(prompt.host):\(prompt.port) · \(prompt.algorithm)")
                                .font(LGFonts.mono(10.5))
                                .foregroundStyle(.secondary)
                            Text(prompt.fingerprintSha256)
                                .font(LGFonts.mono(11))
                                .textSelection(.enabled)
                            HStack {
                                Button(L10n.tr(prompt.isChanged ? "接受风险并重测" : "信任指纹并重测")) {
                                    let fp = prompt.fingerprintSha256
                                    if prompt.jumpHopIndex >= 0 {
                                        if let hop = store.host(byEndpoint: prompt.host, port: prompt.port) {
                                            store.pinFingerprint(fp, forHostId: hop.id)
                                        }
                                    } else {
                                        pinnedFingerprint = fp
                                    }
                                    pendingTestPrompt = nil
                                    runConnectionTest(acceptFingerprint: fp)
                                }
                                .buttonStyle(.borderedProminent)
                                .tint(prompt.isChanged ? LGColors.coral : LGColors.blue)
                                .controlSize(.small)
                                Button("取消", role: .cancel) {
                                    pendingTestPrompt = nil
                                }
                                .buttonStyle(.bordered)
                                .controlSize(.small)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
                .listRowBackground(MobileTheme.opaqueSurface)

                if existing != nil {
                    Section {
                        Button("删除此 SSH 配置", role: .destructive) {
                            confirmDelete = true
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .listRowBackground(MobileTheme.opaqueSurface)
                }
            }
            .scrollContentBackground(.hidden)
            .background(LGAuroraBackground(preset: .substageIndigo))
            .navigationTitle(sheetTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { saveAndClose() }
                        .disabled(!canSave)
                }
            }
            .fileImporter(isPresented: $importingKeyFile, allowedContentTypes: [.data, .plainText]) { result in
                switch result {
                case .success(let url):
                    let scoped = url.startAccessingSecurityScopedResource()
                    defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                    do {
                        let content = try String(contentsOf: url, encoding: .utf8)
                        if content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            keyImportErrorMessage = L10n.tr("所选私钥文件为空。")
                        } else {
                            privateKeyPem = content
                        }
                    } catch {
                        keyImportErrorMessage = L10n.format("无法读取所选文件（仅支持 UTF-8 编码的 OpenSSH / PEM 私钥）：{0}", error.localizedDescription)
                    }
                case .failure(let error):
                    keyImportErrorMessage = L10n.format("文件选择失败：{0}", error.localizedDescription)
                }
            }
            .alert("私钥导入失败", isPresented: Binding(
                get: { keyImportErrorMessage != nil },
                set: { if !$0 { keyImportErrorMessage = nil } }
            )) {
                Button("知道了") { keyImportErrorMessage = nil }
            } message: {
                Text(keyImportErrorMessage ?? "")
            }
            .alert("确认删除此 SSH 主机？", isPresented: $confirmDelete) {
                Button("取消", role: .cancel) {}
                Button("删除", role: .destructive) {
                    store.deleteHost(recordId)
                    dismiss()
                }
            } message: {
                Text("将同时移除 Keychain 中保存的密码与私钥凭据，此操作不可撤销。")
            }
            .alert("凭据保存异常", isPresented: Binding(
                get: { vaultErrorMessage != nil },
                set: { if !$0 { vaultErrorMessage = nil } }
            )) {
                Button("知道了") { vaultErrorMessage = nil }
            } message: {
                Text(vaultErrorMessage ?? "")
            }
        }
    }

    private func applyQuickParse(_ raw: String) {
        quickParseError = nil
        let json = UuSshBridge.parseQuickTargetJSON(raw)
        guard let data = json.data(using: .utf8),
              let parsed = try? JSONDecoder().decode(ParsedSshTarget.self, from: data),
              parsed.ok else {
            quickParseError = L10n.tr("无法解析，请使用 user@host:port 或 ssh -p 22 user@host 格式")
            return
        }
        if let h = parsed.host, !h.isEmpty { host = h }
        if let u = parsed.username, !u.isEmpty { username = u }
        if let p = parsed.port, p > 0 { portText = String(p) }
        if name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, let h = parsed.host {
            name = h
        }
        quickParseInput = ""
    }

    private func addPortForwardRule() {
        portForwardError = nil
        guard let lp = Int(newLocalPort.trimmingCharacters(in: .whitespacesAndNewlines)), (1...65535).contains(lp),
              let rp = Int(newRemotePort.trimmingCharacters(in: .whitespacesAndNewlines)), (1...65535).contains(rp) else {
            portForwardError = L10n.tr("本地端口和远端端口必须是 1–65535 的有效整数")
            return
        }
        let rh = newRemoteHost.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !rh.isEmpty else {
            portForwardError = L10n.tr("请填写远端目标主机地址")
            return
        }
        if portForwards.contains(where: { $0.localPort == lp }) {
            portForwardError = L10n.format("本地端口 {0} 已存在转发规则", lp)
            return
        }
        portForwards.append(SshPortForwardConfig(
            label: newRuleLabel.trimmingCharacters(in: .whitespacesAndNewlines),
            localHost: "127.0.0.1",
            localPort: lp,
            remoteHost: rh,
            remotePort: rp,
            autoStart: true
        ))
        newRuleLabel = ""
        newLocalPort = ""
        newRemotePort = ""
    }

    private var resolvedEditorShell: String {
        if shellSelection.isEmpty { return "" }
        if shellSelection == TerminalShellPreset.custom.rawValue {
            return customShellCommand.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return shellSelection
    }

    private func buildDraftRecord() -> SshHostRecord {
        SshHostRecord(
            id: recordId,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            host: host.trimmingCharacters(in: .whitespacesAndNewlines),
            port: parsedPort,
            username: username.trimmingCharacters(in: .whitespacesAndNewlines),
            authKind: authKind,
            linkedDeviceID: linkedDeviceID,
            preferSsh: preferSsh,
            autoFallback: autoFallback,
            pinnedFingerprintSha256: pinnedFingerprint,
            preferredShell: resolvedEditorShell,
            startupCommand: startupCommand.trimmingCharacters(in: .whitespacesAndNewlines),
            jumpHostId: jumpHostId.isEmpty ? nil : jumpHostId,
            portForwards: portForwards,
            groups: existing?.groups ?? [],
            favorite: existing?.favorite ?? false,
            lastUsedAt: existing?.lastUsedAt
        )
    }

    private func runConnectionTest(acceptFingerprint: String?) {
        let draft = buildDraftRecord()
        let configJSON = store.buildConnectConfigJSON(
            for: draft,
            passwordOverride: password,
            privateKeyOverride: privateKeyPem,
            passphraseOverride: passphrase,
            acceptFingerprint: acceptFingerprint
        )
        testing = true
        testStatusMessage = nil
        testSucceeded = nil
        pendingTestPrompt = nil

        Task.detached(priority: .userInitiated) {
            let resJSON = UuSshBridge.testSshConnectionJSON(configJSON)
            let decoded: SshTestResult? = resJSON.data(using: .utf8).flatMap {
                try? JSONDecoder().decode(SshTestResult.self, from: $0)
            }
            await MainActor.run {
                testing = false
                guard let decoded else {
                    testSucceeded = false
                    testStatusMessage = L10n.tr("测试结果解析失败")
                    return
                }
                if decoded.ok {
                    testSucceeded = true
                    if !decoded.fingerprintSha256.isEmpty {
                        pinnedFingerprint = decoded.fingerprintSha256
                    }
                    testStatusMessage = L10n.format("连接与认证成功 · 延迟 {0} ms ({1})", decoded.latencyMs, decoded.algorithm)
                } else if let prompt = decoded.hostKeyPrompt {
                    pendingTestPrompt = prompt
                    testSucceeded = false
                    testStatusMessage = L10n.tr(prompt.isChanged ? "远端主机公钥指纹发生变化！" : "请先核对并信任首次连接的主机指纹")
                } else {
                    testSucceeded = false
                    testStatusMessage = decoded.error.isEmpty ? L10n.tr("连接失败") : decoded.error
                }
            }
        }
    }

    private func saveAndClose() {
        let record = buildDraftRecord()
        // Never wipe previously stored secrets for the inactive auth method when switching!
        let ok = store.upsertHost(
            record,
            password: authKind != .privateKey ? password : nil,
            privateKeyPem: authKind == .privateKey ? privateKeyPem : nil,
            passphrase: authKind == .privateKey ? passphrase : nil
        )
        if !ok {
            vaultErrorMessage = L10n.tr("主机信息已保存，但 Keychain 写入认证凭据失败，请检查设备解锁状态后重试。")
            return
        }
        onSaved?(record)
        dismiss()
    }
}
