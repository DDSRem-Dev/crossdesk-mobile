import Foundation
import Security

enum SshAuthKind: String, Codable, CaseIterable, Identifiable {
    case password = "password"
    case privateKey = "private_key"
    case keyboardInteractive = "keyboard_interactive"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .password: return NSLocalizedString("密码认证", comment: "")
        case .privateKey: return NSLocalizedString("私钥 (PEM)", comment: "")
        case .keyboardInteractive: return NSLocalizedString("交互 / 2FA", comment: "")
        }
    }

    var shortBadge: String {
        switch self {
        case .password: return L10n.tr("密码")
        case .privateKey: return L10n.tr("私钥")
        case .keyboardInteractive: return "2FA"
        }
    }
}

enum TerminalShellPreset: String, CaseIterable, Identifiable {
    case auto = "auto"
    case system = "system"
    case pwsh = "pwsh"
    case powershell = "powershell"
    case cmd = "cmd"
    case wsl = "wsl"
    case gitBash = "git-bash"
    case zsh = "zsh"
    case bash = "bash"
    case fish = "fish"
    case sh = "sh"
    case custom = "__custom__"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .auto: return NSLocalizedString("自动优选 (Win 优先 pwsh)", comment: "")
        case .system: return NSLocalizedString("跟随服务端 / 系统默认", comment: "")
        case .pwsh: return "PowerShell 7 (pwsh)"
        case .powershell: return "Windows PowerShell"
        case .cmd: return NSLocalizedString("命令提示符 (CMD)", comment: "")
        case .wsl: return "WSL"
        case .gitBash: return "Git Bash"
        case .zsh: return "Zsh"
        case .bash: return "Bash"
        case .fish: return "Fish"
        case .sh: return "Sh (POSIX)"
        case .custom: return NSLocalizedString("自定义命令…", comment: "")
        }
    }

    var shortTitle: String {
        switch self {
        case .auto: return NSLocalizedString("自动优选", comment: "")
        case .system: return NSLocalizedString("系统默认", comment: "")
        case .pwsh: return "pwsh"
        case .powershell: return "PowerShell"
        case .cmd: return "CMD"
        case .wsl: return "WSL"
        case .gitBash: return "Git Bash"
        case .zsh: return "Zsh"
        case .bash: return "Bash"
        case .fish: return "Fish"
        case .sh: return "sh"
        case .custom: return NSLocalizedString("自定义", comment: "")
        }
    }

    static func parse(_ spec: String) -> (preset: TerminalShellPreset, custom: String) {
        let trimmed = spec.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return (.auto, "") }
        let lower = trimmed.lowercased()
        for preset in Self.allCases where preset != .custom {
            if lower == preset.rawValue { return (preset, "") }
        }
        return (.custom, trimmed)
    }
}

struct SshPortForwardConfig: Codable, Identifiable, Equatable, Hashable {
    var id: String = UUID().uuidString
    var label: String = ""
    var localHost: String = "127.0.0.1"
    var localPort: Int = 8080
    var remoteHost: String = "127.0.0.1"
    var remotePort: Int = 8080
    var autoStart: Bool = true

    var summary: String {
        "\(localHost):\(localPort) → \(remoteHost):\(remotePort)"
    }
}

struct SshHostRecord: Codable, Identifiable, Equatable, Hashable {
    var id: String = UUID().uuidString
    var name: String = ""
    var host: String = ""
    var port: Int = 22
    var username: String = "root"
    var authKind: SshAuthKind = .password
    /// Non-nil when bound as an SSH terminal channel for a CrossDesk host.
    var linkedDeviceID: String? = nil
    /// When true, opening a terminal for the linked CrossDesk host uses SSH first instead of P2P.
    var preferSsh: Bool = false
    var autoFallback: Bool = true
    var pinnedFingerprintSha256: String = ""
    /// Empty string means inherit global `SshHostStore.defaultTerminalShell`.
    var preferredShell: String = ""
    var startupCommand: String = ""
    var jumpHostId: String? = nil
    var portForwards: [SshPortForwardConfig] = []
    var groups: [String] = []
    var favorite: Bool = false
    var lastUsedAt: Date? = nil

    enum CodingKeys: String, CodingKey {
        case id, name, host, port, username, authKind, linkedDeviceID, preferSsh, autoFallback,
             pinnedFingerprintSha256, preferredShell, startupCommand, jumpHostId, portForwards, groups, favorite, lastUsedAt
    }

    init(id: String = UUID().uuidString,
         name: String = "",
         host: String = "",
         port: Int = 22,
         username: String = "root",
         authKind: SshAuthKind = .password,
         linkedDeviceID: String? = nil,
         preferSsh: Bool = false,
         autoFallback: Bool = true,
         pinnedFingerprintSha256: String = "",
         preferredShell: String = "",
         startupCommand: String = "",
         jumpHostId: String? = nil,
         portForwards: [SshPortForwardConfig] = [],
         groups: [String] = [],
         favorite: Bool = false,
         lastUsedAt: Date? = nil) {
        self.id = id
        self.name = name
        self.host = host
        self.port = port
        self.username = username
        self.authKind = authKind
        self.linkedDeviceID = linkedDeviceID
        self.preferSsh = preferSsh
        self.autoFallback = autoFallback
        self.pinnedFingerprintSha256 = pinnedFingerprintSha256
        self.preferredShell = preferredShell
        self.startupCommand = startupCommand
        self.jumpHostId = jumpHostId
        self.portForwards = portForwards
        self.groups = groups
        self.favorite = favorite
        self.lastUsedAt = lastUsedAt
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? UUID().uuidString
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        host = try c.decodeIfPresent(String.self, forKey: .host) ?? ""
        port = try c.decodeIfPresent(Int.self, forKey: .port) ?? 22
        username = try c.decodeIfPresent(String.self, forKey: .username) ?? "root"
        authKind = try c.decodeIfPresent(SshAuthKind.self, forKey: .authKind) ?? .password
        linkedDeviceID = try c.decodeIfPresent(String.self, forKey: .linkedDeviceID)
        preferSsh = try c.decodeIfPresent(Bool.self, forKey: .preferSsh) ?? false
        autoFallback = try c.decodeIfPresent(Bool.self, forKey: .autoFallback) ?? true
        pinnedFingerprintSha256 = try c.decodeIfPresent(String.self, forKey: .pinnedFingerprintSha256) ?? ""
        preferredShell = try c.decodeIfPresent(String.self, forKey: .preferredShell) ?? ""
        startupCommand = try c.decodeIfPresent(String.self, forKey: .startupCommand) ?? ""
        jumpHostId = try c.decodeIfPresent(String.self, forKey: .jumpHostId)
        portForwards = try c.decodeIfPresent([SshPortForwardConfig].self, forKey: .portForwards) ?? []
        groups = try c.decodeIfPresent([String].self, forKey: .groups) ?? []
        favorite = try c.decodeIfPresent(Bool.self, forKey: .favorite) ?? false
        lastUsedAt = try c.decodeIfPresent(Date.self, forKey: .lastUsedAt)
    }

    var isStandalone: Bool { linkedDeviceID == nil }

    var displayName: String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty { return trimmed }
        return endpointSummary
    }

    var endpointSummary: String {
        let userPart = username.isEmpty ? "" : "\(username)@"
        return port == 22 ? "\(userPart)\(host)" : "\(userPart)\(host):\(port)"
    }
}

struct TerminalSnippet: Codable, Identifiable, Equatable, Hashable {
    var id: String = UUID().uuidString
    var title: String
    var command: String
    var category: String
    var autoEnter: Bool = true
    var isBuiltin: Bool = false
}

// MARK: - Encrypted Keychain Secret Vault (Never writes secrets to disk JSON)

enum KeychainSshVault {
    private static let service = "cn.crossdesk.mobile.ssh-vault.v1"

    enum SecretKind: String {
        case password
        case privateKeyPem
        case privateKeyPassphrase
    }

    private static func account(hostId: String, kind: SecretKind) -> String {
        "\(hostId):\(kind.rawValue)"
    }

    private static func baseQuery(hostId: String, kind: SecretKind) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account(hostId: hostId, kind: kind),
            kSecAttrSynchronizable as String: false
        ]
    }

    static func load(hostId: String, kind: SecretKind) -> String {
        var query = baseQuery(hostId: hostId, kind: kind)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data,
              let text = String(data: data, encoding: .utf8) else {
            return ""
        }
        return text
    }

    @discardableResult
    static func save(_ secret: String, hostId: String, kind: SecretKind) -> Bool {
        if secret.isEmpty {
            return delete(hostId: hostId, kind: kind)
        }
        let query = baseQuery(hostId: hostId, kind: kind)
        let attrs: [String: Any] = [
            kSecValueData as String: Data(secret.utf8),
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        ]
        let status = SecItemUpdate(query as CFDictionary, attrs as CFDictionary)
        if status == errSecItemNotFound {
            var item = query
            item.merge(attrs) { _, new in new }
            return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
        }
        return status == errSecSuccess
    }

    @discardableResult
    static func delete(hostId: String, kind: SecretKind) -> Bool {
        let status = SecItemDelete(baseQuery(hostId: hostId, kind: kind) as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

    static func deleteAllSecrets(for hostId: String) {
        delete(hostId: hostId, kind: .password)
        delete(hostId: hostId, kind: .privateKeyPem)
        delete(hostId: hostId, kind: .privateKeyPassphrase)
    }

    static func hasCredential(for record: SshHostRecord) -> Bool {
        switch record.authKind {
        case .password, .keyboardInteractive:
            return !load(hostId: record.id, kind: .password).isEmpty
        case .privateKey:
            return !load(hostId: record.id, kind: .privateKeyPem).isEmpty
        }
    }
}

// MARK: - Persistent SSH Hosts & Snippets Store

@MainActor
final class SshHostStore: ObservableObject {
    static let shared = SshHostStore()

    private static let defaultShellDefaultsKey = "crossdesk.mobile.terminal.default-shell"

    @Published private(set) var hosts: [SshHostRecord] = []
    @Published private(set) var customSnippets: [TerminalSnippet] = []
    @Published var defaultTerminalShell: String = {
        let saved = UserDefaults.standard.string(forKey: defaultShellDefaultsKey)?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return saved.isEmpty ? "auto" : saved
    }() {
        didSet {
            let trimmed = defaultTerminalShell.trimmingCharacters(in: .whitespacesAndNewlines)
            let normalized = trimmed.isEmpty ? "auto" : trimmed
            if normalized != defaultTerminalShell {
                defaultTerminalShell = normalized
                return
            }
            UserDefaults.standard.set(normalized, forKey: Self.defaultShellDefaultsKey)
        }
    }

    var defaultShellDisplayTitle: String {
        let parsed = TerminalShellPreset.parse(defaultTerminalShell)
        return parsed.preset == .custom ? parsed.custom : parsed.preset.shortTitle
    }

    var effectiveP2pShellForController: String {
        let lower = defaultTerminalShell.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if lower.isEmpty || lower == "auto" || lower == "system" { return "" }
        return defaultTerminalShell.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    func resolvedShell(for record: SshHostRecord) -> String {
        let perHost = record.preferredShell.trimmingCharacters(in: .whitespacesAndNewlines)
        if !perHost.isEmpty { return perHost }
        let global = defaultTerminalShell.trimmingCharacters(in: .whitespacesAndNewlines)
        return global.isEmpty ? "auto" : global
    }

    static let builtinSnippets: [TerminalSnippet] = [
        TerminalSnippet(id: "builtin-tmux", title: "恢复 / 新建 tmux", command: "tmux attach -t main || tmux new -s main", category: "会话", autoEnter: true, isBuiltin: true),
        TerminalSnippet(id: "builtin-claude", title: "Claude Code", command: "claude", category: "AI CLI", autoEnter: true, isBuiltin: true),
        TerminalSnippet(id: "builtin-codex", title: "Codex CLI", command: "codex", category: "AI CLI", autoEnter: true, isBuiltin: true),
        TerminalSnippet(id: "builtin-git", title: "Git 状态", command: "git status -sb", category: "开发", autoEnter: true, isBuiltin: true),
        TerminalSnippet(id: "builtin-docker", title: "Docker 容器", command: "docker ps --format 'table {{.Names}}\\t{{.Status}}\\t{{.Ports}}'", category: "运维", autoEnter: true, isBuiltin: true),
        TerminalSnippet(id: "builtin-htop", title: "系统监控 (htop)", command: "htop || top", category: "运维", autoEnter: true, isBuiltin: true),
        TerminalSnippet(id: "builtin-gpu", title: "GPU 状态", command: "nvidia-smi", category: "运维", autoEnter: true, isBuiltin: true),
        TerminalSnippet(id: "builtin-disk", title: "磁盘占用", command: "df -h", category: "运维", autoEnter: true, isBuiltin: true),
        TerminalSnippet(id: "builtin-ports", title: "监听端口", command: "ss -tulpn || lsof -iTCP -sTCP:LISTEN -nP", category: "网络", autoEnter: true, isBuiltin: true),
        TerminalSnippet(id: "builtin-tail", title: "追踪日志 (手动补路径)", command: "tail -n 100 -f ", category: "运维", autoEnter: false, isBuiltin: true)
    ]

    var allSnippets: [TerminalSnippet] {
        customSnippets + Self.builtinSnippets
    }

    var standaloneHosts: [SshHostRecord] {
        hosts.filter(\.isStandalone).sorted { lhs, rhs in
            if lhs.favorite != rhs.favorite { return lhs.favorite }
            let lDate = lhs.lastUsedAt ?? .distantPast
            let rDate = rhs.lastUsedAt ?? .distantPast
            if lDate != rDate { return lDate > rDate }
            return lhs.displayName.localizedCaseInsensitiveCompare(rhs.displayName) == .orderedAscending
        }
    }

    private let directoryURL: URL
    private let hostsFileURL: URL
    private let snippetsFileURL: URL

    private init() {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        directoryURL = support.appendingPathComponent("CrossDeskMobile/Terminal", isDirectory: true)
        hostsFileURL = directoryURL.appendingPathComponent("ssh_hosts.json")
        snippetsFileURL = directoryURL.appendingPathComponent("terminal_snippets.json")
        ensureDirectory()
        loadAll()
    }

    private func ensureDirectory() {
        try? FileManager.default.createDirectory(at: directoryURL, withIntermediateDirectories: true)
        var url = directoryURL
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? url.setResourceValues(values)
    }

    private func loadAll() {
        let decoder = JSONDecoder()
        if let data = try? Data(contentsOf: hostsFileURL),
           let decoded = try? decoder.decode([SshHostRecord].self, from: data) {
            hosts = decoded
        }
        if let data = try? Data(contentsOf: snippetsFileURL),
           let decoded = try? decoder.decode([TerminalSnippet].self, from: data) {
            customSnippets = decoded
        }
    }

    private func persistHosts() {
        ensureDirectory()
        if let data = try? JSONEncoder().encode(hosts) {
            try? data.write(to: hostsFileURL, options: .atomic)
        }
    }

    private func persistSnippets() {
        ensureDirectory()
        if let data = try? JSONEncoder().encode(customSnippets) {
            try? data.write(to: snippetsFileURL, options: .atomic)
        }
    }

    func host(byId id: String) -> SshHostRecord? {
        hosts.first { $0.id == id }
    }

    func host(byEndpoint host: String, port: Int) -> SshHostRecord? {
        let target = host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return hosts.first { $0.host.lowercased() == target && $0.port == port }
    }

    func fallbackConfig(forDeviceID deviceID: String) -> SshHostRecord? {
        hosts.first { $0.linkedDeviceID == deviceID }
    }

    /// Saves host metadata and updates Keychain secrets. Returns false if any Keychain write failed.
    @discardableResult
    func upsertHost(_ record: SshHostRecord,
                    password: String?,
                    privateKeyPem: String?,
                    passphrase: String?) -> Bool {
        if let idx = hosts.firstIndex(where: { $0.id == record.id }) {
            hosts[idx] = record
        } else {
            hosts.append(record)
        }
        var vaultOk = true
        if let password {
            vaultOk = KeychainSshVault.save(password, hostId: record.id, kind: .password) && vaultOk
        }
        if let privateKeyPem {
            vaultOk = KeychainSshVault.save(privateKeyPem, hostId: record.id, kind: .privateKeyPem) && vaultOk
        }
        if let passphrase {
            vaultOk = KeychainSshVault.save(passphrase, hostId: record.id, kind: .privateKeyPassphrase) && vaultOk
        }
        persistHosts()
        return vaultOk
    }

    func deleteHost(_ id: String) {
        hosts.removeAll { $0.id == id }
        for i in hosts.indices where hosts[i].jumpHostId == id {
            hosts[i].jumpHostId = nil
        }
        KeychainSshVault.deleteAllSecrets(for: id)
        persistHosts()
    }

    func toggleFavorite(_ id: String) {
        guard let idx = hosts.firstIndex(where: { $0.id == id }) else { return }
        hosts[idx].favorite.toggle()
        persistHosts()
    }

    func markUsed(_ id: String) {
        guard let idx = hosts.firstIndex(where: { $0.id == id }) else { return }
        hosts[idx].lastUsedAt = Date()
        persistHosts()
    }

    func pinFingerprint(_ sha256: String, forHostId id: String) {
        guard let idx = hosts.firstIndex(where: { $0.id == id }) else { return }
        hosts[idx].pinnedFingerprintSha256 = sha256
        persistHosts()
    }

    func addSnippet(_ snippet: TerminalSnippet) {
        var copy = snippet
        copy.isBuiltin = false
        customSnippets.insert(copy, at: 0)
        persistSnippets()
    }

    func updateSnippet(_ snippet: TerminalSnippet) {
        guard let idx = customSnippets.firstIndex(where: { $0.id == snippet.id }) else { return }
        var copy = snippet
        copy.isBuiltin = false
        customSnippets[idx] = copy
        persistSnippets()
    }

    func deleteSnippet(_ id: String) {
        customSnippets.removeAll { $0.id == id }
        persistSnippets()
    }

    /// Resolves multi-hop ProxyJump chain (outermost hop first) with cycle protection.
    func resolveJumpChain(for record: SshHostRecord) -> [SshHostRecord] {
        var chain: [SshHostRecord] = []
        var visited: Set<String> = [record.id]
        var cursor = record.jumpHostId
        while let nextId = cursor, chain.count < 5, !visited.contains(nextId),
              let hop = host(byId: nextId) {
            visited.insert(hop.id)
            chain.append(hop)
            cursor = hop.jumpHostId
        }
        return chain.reversed()
    }

    /// Builds full `cd_term_open_ssh_json` / `cd_term_test_ssh_json` JSON payload using Keychain secrets.
    func buildConnectConfigJSON(for record: SshHostRecord,
                                passwordOverride: String? = nil,
                                privateKeyOverride: String? = nil,
                                passphraseOverride: String? = nil,
                                acceptFingerprint: String? = nil,
                                cols: Int = 80,
                                rows: Int = 24) -> String {
        let password = passwordOverride ?? KeychainSshVault.load(hostId: record.id, kind: .password)
        let pem = privateKeyOverride ?? KeychainSshVault.load(hostId: record.id, kind: .privateKeyPem)
        let passphrase = passphraseOverride ?? KeychainSshVault.load(hostId: record.id, kind: .privateKeyPassphrase)

        let jumpHopsPayload: [[String: Any]] = resolveJumpChain(for: record).map { hop in
            [
                "host": hop.host,
                "port": hop.port,
                "username": hop.username,
                "authKind": hop.authKind.rawValue,
                "password": KeychainSshVault.load(hostId: hop.id, kind: .password),
                "privateKeyPem": KeychainSshVault.load(hostId: hop.id, kind: .privateKeyPem),
                "privateKeyPassphrase": KeychainSshVault.load(hostId: hop.id, kind: .privateKeyPassphrase),
                "expectedFingerprint": hop.pinnedFingerprintSha256,
                "acceptFingerprint": hop.pinnedFingerprintSha256
            ]
        }

        let forwardsPayload: [[String: Any]] = record.portForwards.map { rule in
            [
                "id": rule.id,
                "label": rule.label,
                "localHost": rule.localHost,
                "localPort": rule.localPort,
                "remoteHost": rule.remoteHost,
                "remotePort": rule.remotePort,
                "autoStart": rule.autoStart
            ]
        }

        var payload: [String: Any] = [
            "host": record.host,
            "port": record.port,
            "username": record.username,
            "authKind": record.authKind.rawValue,
            "password": password,
            "privateKeyPem": pem,
            "privateKeyPassphrase": passphrase,
            "expectedFingerprint": record.pinnedFingerprintSha256,
            "preferredShell": resolvedShell(for: record),
            "startupCommand": record.startupCommand,
            "cols": cols,
            "rows": rows,
            "connectTimeoutSec": 15,
            "keepaliveSec": 20,
            "jumpHops": jumpHopsPayload,
            "portForwards": forwardsPayload
        ]
        if let accept = acceptFingerprint, !accept.isEmpty {
            payload["acceptFingerprint"] = accept
        }
        guard let data = try? JSONSerialization.data(withJSONObject: payload),
              let jsonStr = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return jsonStr
    }
}
