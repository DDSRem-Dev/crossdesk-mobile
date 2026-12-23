import SwiftUI
import UniformTypeIdentifiers

/// Unified Glacier Mist SSH Host & Per-Device SSH Fallback Editor.
/// Supports smart `ssh -p 2222 user@host` paste parsing, Keychain secrets, PEM file import,
/// multi-hop ProxyJump, Local `-L` Port Forwarding rules, TOFU fingerprint pinning, and live Test Connection.
struct SshHostEditorSheet: View {
    let existing: SshHostRecord?
    let linkedDeviceID: String?
    let linkedDeviceName: String?
    let onSaved: ((SshHostRecord) -> Void)?

    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var store = SshHostStore.shared

    @State private var recordId: String
    @State private var quickParseInput = ""
    @State private var name: String
    @State private var host: String
    @State private var portText: String
    @State private var username: String
    @State private var authKind: SshAuthKind
    @State private var password: String
    @State private var passwordVisible = false
    @State private var privateKeyPem: String
    @State private var passphrase: String
    @State private var jumpHostId: String
    @State private var shellSelection: String
    @State private var customShellCommand: String
    @State private var startupCommand: String
    @State private var preferSsh: Bool
    @State private var autoFallback: Bool
    @State private var pinnedFingerprint: String
    @State private var portForwards: [SshPortForwardConfig]

    @State private var importingKeyFile = false
    @State private var newRuleLabel = ""
    @State private var newLocalPort = "1455"
    @State private var newRemoteHost = "127.0.0.1"
    @State private var newRemotePort = "1455"

    @State private var testing = false
    @State private var testStatusMessage: String?
    @State private var testSucceeded: Bool?
    @State private var pendingTestPrompt: SshHostKeyPromptModel?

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
                                Text("绑定主机 ID: \(linkedDeviceID)")
                                    .font(LGFonts.mono(11.5))
                                    .foregroundStyle(.secondary)
                            }
                        }
                        Toggle("优先走 SSH 通道（原生带 SFTP / 端口转发）", isOn: $preferSsh)
                            .tint(LGColors.cyan)
                        if !preferSsh {
                            Toggle("P2P 免 SSH 不可达时自动回退至 SSH", isOn: $autoFallback)
                                .tint(LGColors.blue)
                        }
                    } footer: {
                        Text("默认优先走 CrossDesk 免 SSH 持久化 P2P 终端；开启「优先走 SSH」后点击终端将直连此 SSH 通道。")
                    }
                    .listRowBackground(MobileTheme.surface)
                }

                // Smart target paste helper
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
                } header: {
                    Text("快速解析")
                }
                .listRowBackground(MobileTheme.surface)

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
                .listRowBackground(MobileTheme.surface)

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
                        SecureField("私钥口令（未加密可留空）", text: $passphrase)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    } else {
                        HStack {
                            Group {
                                if passwordVisible {
                                    TextField("SSH 密码", text: $password)
                                } else {
                                    SecureField("SSH 密码", text: $password)
                                }
                            }
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            Button { passwordVisible.toggle() } label: {
                                Image(systemName: passwordVisible ? "eye.slash" : "eye")
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                } header: {
                    Text("身份凭据（Keychain 硬件级加密存储）")
                }
                .listRowBackground(MobileTheme.surface)

                // ProxyJump, Default Shell & Startup command
                Section("高级路由与启动命令") {
                    Picker("默认 Shell", selection: $shellSelection) {
                        Text("跟随全局设置（\(store.defaultShellDisplayTitle)）").tag("")
                        ForEach(TerminalShellPreset.allCases) { preset in
                            Text(preset.title).tag(preset.rawValue)
                        }
                    }
                    if shellSelection == TerminalShellPreset.custom.rawValue {
                        TextField("自定义 Shell（如 pwsh -NoProfile 或 /opt/homebrew/bin/fish -l）", text: $customShellCommand)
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
                .listRowBackground(MobileTheme.surface)

                // Local (-L) Port Forwarding rules
                Section {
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
                        HStack(spacing: 6) {
                            TextField("本地端口", text: $newLocalPort)
                                .keyboardType(.numberPad)
                                .font(LGFonts.mono(12.5))
                                .frame(width: 74)
                            Text("→").foregroundStyle(.secondary)
                            TextField("远端主机", text: $newRemoteHost)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                                .font(LGFonts.mono(12.5))
                            Text(":").foregroundStyle(.secondary)
                            TextField("端口", text: $newRemotePort)
                                .keyboardType(.numberPad)
                                .font(LGFonts.mono(12.5))
                                .frame(width: 64)
                        }
                        HStack(spacing: 8) {
                            TextField("标签（可选）", text: $newRuleLabel)
                                .font(.caption)
                            Button("添加规则") {
                                addPortForwardRule()
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.small)
                            Button("OAuth 1455") {
                                portForwards.append(SshPortForwardConfig(
                                    label: "AI CLI OAuth 回调",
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
                    }
                } header: {
                    Text("本地端口转发 (-L)")
                }
                .listRowBackground(MobileTheme.surface)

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
                    .listRowBackground(MobileTheme.surface)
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
                            Text(testing ? "正在测试 SSH 握手与认证…" : "测试连接")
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
                            Text(prompt.isChanged ? "⚠️ 主机指纹已变更！" : "首次连接主机，请核对 SHA-256 指纹：")
                                .font(.caption.bold())
                                .foregroundStyle(prompt.isChanged ? LGColors.coral : LGColors.amber)
                            Text("\(prompt.algorithm) · \(prompt.fingerprintSha256)")
                                .font(LGFonts.mono(11))
                                .textSelection(.enabled)
                            HStack {
                                Button("信任指纹并重测") {
                                    pinnedFingerprint = prompt.fingerprintSha256
                                    pendingTestPrompt = nil
                                    runConnectionTest(acceptFingerprint: prompt.fingerprintSha256)
                                }
                                .buttonStyle(.borderedProminent)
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
                .listRowBackground(MobileTheme.surface)

                if existing != nil {
                    Section {
                        Button("删除此 SSH 配置", role: .destructive) {
                            store.deleteHost(recordId)
                            dismiss()
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .listRowBackground(MobileTheme.surface)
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
                if case .success(let url) = result {
                    let scoped = url.startAccessingSecurityScopedResource()
                    defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                    if let content = try? String(contentsOf: url, encoding: .utf8) {
                        privateKeyPem = content
                    }
                }
            }
        }
    }

    private func applyQuickParse(_ raw: String) {
        let json = UuSshBridge.parseQuickTargetJSON(raw)
        guard let data = json.data(using: .utf8),
              let parsed = try? JSONDecoder().decode(ParsedSshTarget.self, from: data),
              parsed.ok else {
            testSucceeded = false
            testStatusMessage = "无法解析，请使用 user@host:port 或 ssh -p 22 user@host 格式"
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
        guard let lp = Int(newLocalPort), (1...65535).contains(lp),
              let rp = Int(newRemotePort), (1...65535).contains(rp) else { return }
        let rh = newRemoteHost.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !rh.isEmpty else { return }
        portForwards.append(SshPortForwardConfig(
            label: newRuleLabel.trimmingCharacters(in: .whitespacesAndNewlines),
            localHost: "127.0.0.1",
            localPort: lp,
            remoteHost: rh,
            remotePort: rp,
            autoStart: true
        ))
        newRuleLabel = ""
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
                    testStatusMessage = "测试结果解析失败"
                    return
                }
                if decoded.ok {
                    testSucceeded = true
                    if !decoded.fingerprintSha256.isEmpty {
                        pinnedFingerprint = decoded.fingerprintSha256
                    }
                    testStatusMessage = "连接与认证成功 · 延迟 \(decoded.latencyMs) ms (\(decoded.algorithm))"
                } else if let prompt = decoded.hostKeyPrompt {
                    pendingTestPrompt = prompt
                    testSucceeded = false
                    testStatusMessage = prompt.isChanged ? "远端主机公钥指纹发生变化！" : "请先核对并信任首次连接的主机指纹"
                } else {
                    testSucceeded = false
                    testStatusMessage = decoded.error.isEmpty ? "连接失败" : decoded.error
                }
            }
        }
    }

    private func saveAndClose() {
        let record = buildDraftRecord()
        store.upsertHost(
            record,
            password: authKind != .privateKey ? password : "",
            privateKeyPem: authKind == .privateKey ? privateKeyPem : "",
            passphrase: authKind == .privateKey ? passphrase : ""
        )
        onSaved?(record)
        dismiss()
    }
}
