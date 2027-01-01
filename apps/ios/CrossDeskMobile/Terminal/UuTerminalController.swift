import Combine
import Foundation
import UIKit

enum TermSpecialKey: Int32 {
    case enter = 1
    case shiftEnter = 2
    case escape = 3
    case tab = 4
    case shiftTab = 5
    case backspace = 6
    case delete = 7
    case up = 8
    case down = 9
    case left = 10
    case right = 11
    case home = 12
    case end = 13
    case pageUp = 14
    case pageDown = 15
    case insert = 16
    case f1 = 17
    case f2 = 18
    case f3 = 19
    case f4 = 20
    case f5 = 21
    case f6 = 22
    case f7 = 23
    case f8 = 24
    case f9 = 25
    case f10 = 26
    case f11 = 27
    case f12 = 28
}

enum TermKeyMod {
    static let none: UInt32 = 0
    static let shift: UInt32 = 1 << 0
    static let alt: UInt32 = 1 << 1
    static let ctrl: UInt32 = 1 << 2
}

enum ModifierLatchState {
    case off
    case latched
    case locked

    var isActive: Bool { self != .off }
}

struct SshHostKeyPromptModel: Codable, Equatable {
    let isChanged: Bool
    let jumpHopIndex: Int
    let host: String
    let port: Int
    let algorithm: String
    let fingerprintSha256: String
    let expectedFingerprintSha256: String

    enum CodingKeys: String, CodingKey {
        case isChanged, jumpHopIndex, host, port, algorithm, fingerprintSha256, expectedFingerprintSha256
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        isChanged = try c.decodeIfPresent(Bool.self, forKey: .isChanged) ?? false
        jumpHopIndex = try c.decodeIfPresent(Int.self, forKey: .jumpHopIndex) ?? -1
        host = try c.decodeIfPresent(String.self, forKey: .host) ?? ""
        port = try c.decodeIfPresent(Int.self, forKey: .port) ?? 22
        algorithm = try c.decodeIfPresent(String.self, forKey: .algorithm) ?? ""
        fingerprintSha256 = try c.decodeIfPresent(String.self, forKey: .fingerprintSha256) ?? ""
        expectedFingerprintSha256 = try c.decodeIfPresent(String.self, forKey: .expectedFingerprintSha256) ?? ""
    }
}

struct SshKbdPromptModel: Codable, Equatable, Identifiable {
    let text: String
    let echo: Bool
    var id: String { "\(text)-\(echo)" }
}

struct SshAuthChallengeModel: Codable, Equatable {
    let host: String
    let port: Int
    let name: String
    let instruction: String
    let prompts: [SshKbdPromptModel]

    enum CodingKeys: String, CodingKey {
        case host, port, name, instruction, prompts
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        host = try c.decodeIfPresent(String.self, forKey: .host) ?? ""
        port = try c.decodeIfPresent(Int.self, forKey: .port) ?? 22
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        instruction = try c.decodeIfPresent(String.self, forKey: .instruction) ?? ""
        prompts = try c.decodeIfPresent([SshKbdPromptModel].self, forKey: .prompts) ?? []
    }
}

struct TerminalTabModel: Codable, Identifiable, Equatable {
    let tabId: Int32
    let track: String       // "ssh" | "p2p"
    // Matches C++ ssh_term::TerminalTabState:
    // 0=Connecting, 1=Connected, 2=HostKeyVerify, 3=Disconnected(Error), 4=Exited, 5=AuthChallenge
    let state: Int
    let title: String
    let dynamicTitle: String
    let cwd: String
    let subtitle: String
    let remoteTermId: String
    let remoteTermNum: UInt16
    let p2pDeviceId: String
    let streamOffset: UInt64
    let fingerprintSha256: String
    let algorithm: String
    let lastError: String
    let exitCode: Int?
    let hostKeyPrompt: SshHostKeyPromptModel?
    let authChallenge: SshAuthChallengeModel?

    enum CodingKeys: String, CodingKey {
        case tabId, track, state, title, dynamicTitle, cwd, subtitle, remoteTermId, remoteTermNum,
             p2pDeviceId, streamOffset, fingerprintSha256, algorithm, lastError, exitCode, hostKeyPrompt, authChallenge
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        tabId = try c.decode(Int32.self, forKey: .tabId)
        track = try c.decodeIfPresent(String.self, forKey: .track) ?? "ssh"
        state = try c.decodeIfPresent(Int.self, forKey: .state) ?? 0
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        dynamicTitle = try c.decodeIfPresent(String.self, forKey: .dynamicTitle) ?? ""
        cwd = try c.decodeIfPresent(String.self, forKey: .cwd) ?? ""
        subtitle = try c.decodeIfPresent(String.self, forKey: .subtitle) ?? ""
        remoteTermId = try c.decodeIfPresent(String.self, forKey: .remoteTermId) ?? ""
        remoteTermNum = try c.decodeIfPresent(UInt16.self, forKey: .remoteTermNum) ?? 0
        p2pDeviceId = try c.decodeIfPresent(String.self, forKey: .p2pDeviceId) ?? ""
        streamOffset = try c.decodeIfPresent(UInt64.self, forKey: .streamOffset) ?? 0
        fingerprintSha256 = try c.decodeIfPresent(String.self, forKey: .fingerprintSha256) ?? ""
        algorithm = try c.decodeIfPresent(String.self, forKey: .algorithm) ?? ""
        lastError = try c.decodeIfPresent(String.self, forKey: .lastError) ?? ""
        exitCode = try c.decodeIfPresent(Int.self, forKey: .exitCode)
        hostKeyPrompt = try c.decodeIfPresent(SshHostKeyPromptModel.self, forKey: .hostKeyPrompt)
        authChallenge = try c.decodeIfPresent(SshAuthChallengeModel.self, forKey: .authChallenge)
    }

    var id: Int32 { tabId }
    var isP2p: Bool { track == "p2p" }
    var isSsh: Bool { track == "ssh" }
    var isConnecting: Bool { state == 0 }
    var isConnected: Bool { state == 1 }
    var isAwaitingHostKey: Bool { state == 2 }
    var isError: Bool { state == 3 }        // TerminalTabState::Disconnected
    var isExited: Bool { state == 4 }       // TerminalTabState::Exited
    var isAwaitingAuthChallenge: Bool { state == 5 }
}

struct P2pRemoteSessionInfo: Codable, Identifiable, Equatable {
    let termId: String
    let termNum: UInt16
    let title: String
    let cwd: String
    let shell: String
    let cols: Int
    let rows: Int
    let state: String
    let persistent: Bool
    let streamOffset: UInt64
    let exitCode: Int?

    var id: String { termId }
}

struct PortForwardStatusModel: Codable, Identifiable, Equatable {
    let ruleId: String
    let label: String
    let localHost: String
    let localPort: Int
    let remoteHost: String
    let remotePort: Int
    let listening: Bool
    let activeConnections: Int
    let bytesTx: UInt64
    let bytesRx: UInt64
    let error: String

    var id: String { ruleId }
}

struct SftpEntryModel: Codable, Identifiable, Equatable {
    let name: String
    let path: String
    let isDir: Bool
    let isSymlink: Bool
    let linkTarget: String
    let size: UInt64
    let mtime: UInt64
    let permissions: UInt32

    enum CodingKeys: String, CodingKey {
        case name, path, isDir, isSymlink, linkTarget, size, mtime, permissions
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        path = try c.decodeIfPresent(String.self, forKey: .path) ?? ""
        isDir = try c.decodeIfPresent(Bool.self, forKey: .isDir) ?? false
        isSymlink = try c.decodeIfPresent(Bool.self, forKey: .isSymlink) ?? false
        linkTarget = try c.decodeIfPresent(String.self, forKey: .linkTarget) ?? ""
        size = try c.decodeIfPresent(UInt64.self, forKey: .size) ?? 0
        mtime = try c.decodeIfPresent(UInt64.self, forKey: .mtime) ?? 0
        permissions = try c.decodeIfPresent(UInt32.self, forKey: .permissions) ?? 0
    }

    var id: String { path }

    var permissionString: String {
        let kind = isSymlink ? "l" : (isDir ? "d" : "-")
        let bits = permissions & 0o777
        let chars = [
            (bits & 0o400) != 0 ? "r" : "-",
            (bits & 0o200) != 0 ? "w" : "-",
            (bits & 0o100) != 0 ? "x" : "-",
            (bits & 0o040) != 0 ? "r" : "-",
            (bits & 0o020) != 0 ? "w" : "-",
            (bits & 0o010) != 0 ? "x" : "-",
            (bits & 0o004) != 0 ? "r" : "-",
            (bits & 0o002) != 0 ? "w" : "-",
            (bits & 0o001) != 0 ? "x" : "-"
        ]
        return kind + chars.joined()
    }
}

struct SftpListResponse: Codable {
    let ok: Bool
    let error: String
    let resolvedPath: String
    let entries: [SftpEntryModel]

    enum CodingKeys: String, CodingKey {
        case ok, error, resolvedPath, entries
    }

    init(ok: Bool, error: String, resolvedPath: String = "", entries: [SftpEntryModel] = []) {
        self.ok = ok
        self.error = error
        self.resolvedPath = resolvedPath
        self.entries = entries
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ok = try c.decodeIfPresent(Bool.self, forKey: .ok) ?? false
        error = try c.decodeIfPresent(String.self, forKey: .error) ?? ""
        resolvedPath = try c.decodeIfPresent(String.self, forKey: .resolvedPath) ?? ""
        entries = try c.decodeIfPresent([SftpEntryModel].self, forKey: .entries) ?? []
    }
}

struct SftpSimpleResponse: Codable {
    let ok: Bool
    let error: String
}

struct SftpTransferProgressModel: Codable {
    let active: Bool
    let transferred: UInt64
    let total: UInt64
}

struct SshTestResult: Codable {
    let ok: Bool
    let latencyMs: Int
    let algorithm: String
    let fingerprintSha256: String
    let error: String
    let hostKeyPrompt: SshHostKeyPromptModel?
}

struct ParsedSshTarget: Codable {
    let ok: Bool
    let username: String?
    let host: String?
    let port: Int?
}

/// Pre-warmed shared haptic generators so rapid taps & scrubbing never allocate engines on the hot path.
@MainActor
enum TerminalHaptics {
    private static let lightGen = UIImpactFeedbackGenerator(style: .light)
    private static let mediumGen = UIImpactFeedbackGenerator(style: .medium)
    private static let softGen = UIImpactFeedbackGenerator(style: .soft)
    private static let selectionGen = UISelectionFeedbackGenerator()

    static func light() {
        lightGen.impactOccurred()
    }
    static func medium() {
        mediumGen.impactOccurred()
    }
    static func soft() {
        softGen.impactOccurred()
    }
    static func prepareSelection() {
        selectionGen.prepare()
    }
    static func selectionTick() {
        selectionGen.selectionChanged()
    }
}

/// Isolated ObservableObject for SFTP transfer progress so 11Hz progress ticks
/// ONLY invalidate the SFTP progress UI and never re-render UuTerminalController observers.
@MainActor
final class SftpTransferState: ObservableObject {
    @Published var activeTransferId: Int32? = nil
    @Published var label: String = ""
    @Published var fraction: Double = 0
    @Published var bytesText: String = ""

    func reset() {
        activeTransferId = nil
        label = ""
        fraction = 0
        bytesText = ""
    }
}

@MainActor
final class UuTerminalController: NSObject, ObservableObject, UuSshBridgeDelegate {
    static let shared = UuTerminalController()

    private static let fontSizeDefaultsKey = "crossdesk.mobile.terminal.font-size"
    private static let keepAwakeDefaultsKey = "crossdesk.mobile.terminal.keep-awake"

    let bridge = UuSshBridge()
    let sftpTransfer = SftpTransferState()
    weak var remoteSession: RemoteSessionModel?
    /// Direct UIKit redraw target so high-FPS terminal output NEVER triggers SwiftUI body invalidations
    /// across ContentView, menus, sheets, swipe-to-delete lists, or the extra-key bar.
    weak var canvasRedrawTarget: UuTerminalUIView?
    private var canvasRedrawScheduled = false

    @Published var isPresented = false
    @Published private(set) var isP2pAvailable = false
    @Published private(set) var remoteDeviceDisplayName = ""
    @Published private(set) var tabs: [TerminalTabModel] = []
    @Published var activeTabId: Int32? = nil
    /// Non-published scrollback map; only `activeScrollOffset` publishes when changed for the active tab.
    private(set) var scrollOffsets: [Int32: Int32] = [:]
    @Published private(set) var activeScrollOffset: Int32 = 0
    @Published var fontSize: CGFloat = {
        let saved = UserDefaults.standard.double(forKey: fontSizeDefaultsKey)
        return saved >= 10 && saved <= 22 ? CGFloat(saved) : 13.0
    }() {
        didSet {
            let clamped = min(max(fontSize, 10.0), 22.0)
            if clamped != fontSize { fontSize = clamped; return }
            UserDefaults.standard.set(Double(clamped), forKey: Self.fontSizeDefaultsKey)
        }
    }
    /// Tracks the app's global Light/Dark/System color scheme for ANSI-16 rendering.
    private(set) var canvasLight: Bool = false

    func syncCanvasLight(_ light: Bool) {
        guard canvasLight != light else { return }
        canvasLight = light
        scheduleCanvasRedraw(immediate: true)
    }
    @Published var keepScreenAwake: Bool = {
        if UserDefaults.standard.object(forKey: keepAwakeDefaultsKey) == nil { return true }
        return UserDefaults.standard.bool(forKey: keepAwakeDefaultsKey)
    }() {
        didSet {
            UserDefaults.standard.set(keepScreenAwake, forKey: Self.keepAwakeDefaultsKey)
            if isPresented {
                UIApplication.shared.isIdleTimerDisabled = keepScreenAwake
            }
        }
    }

    @Published var ctrlState: ModifierLatchState = .off
    @Published var altState: ModifierLatchState = .off
    @Published var toastMessage: String? = nil
    @Published var fontSizeHudText: String? = nil
    @Published var inAppBrowserURL: URL? = nil
    @Published private(set) var p2pSessions: [P2pRemoteSessionInfo] = []
    @Published private(set) var portForwards: [PortForwardStatusModel] = []

    /// Maps tabId -> saved SshHostRecord.id so accepted TOFU fingerprints persist automatically.
    private var tabHostRecordIds: [Int32: String] = [:]
    private var foregroundObserver: NSObjectProtocol?
    /// Active CrossDesk device ID bound to the live P2P terminal transport (for cross-channel switching).
    @Published private(set) var linkedP2pDeviceID: String? = nil
    private var lastGridCols: Int32 = {
        let w = UIScreen.main.bounds.width
        let est = Int32(floor(max(160, w - 16) / 8.0))
        return max(32, min(160, est))
    }()
    private var lastGridRows: Int32 = {
        let h = UIScreen.main.bounds.height
        let est = Int32(floor(max(200, h - 180) / 18.0))
        return max(14, min(60, est))
    }()
    private var toastDismissTask: Task<Void, Never>?
    private var fontHudDismissTask: Task<Void, Never>?
    private var pendingHeadlessDisconnectWork: DispatchWorkItem?
    private var awaitingCloseAckTermNums: Set<UInt16> = []
    private var headlessDisconnectPendingOnAck: Bool = false
    private var sessionCancellables: Set<AnyCancellable> = []

    var activeTab: TerminalTabModel? {
        guard let id = activeTabId else { return tabs.first }
        return tabs.first { $0.tabId == id } ?? tabs.first
    }

    func scheduleCanvasRedraw(immediate: Bool = false) {
        if immediate {
            canvasRedrawScheduled = false
            canvasRedrawTarget?.refreshSnapshotFromController()
            return
        }
        guard !canvasRedrawScheduled else { return }
        canvasRedrawScheduled = true
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.canvasRedrawScheduled = false
            self.canvasRedrawTarget?.refreshSnapshotFromController()
        }
    }

    var currentModsMask: UInt32 {
        var mask: UInt32 = 0
        if ctrlState.isActive { mask |= TermKeyMod.ctrl }
        if altState.isActive { mask |= TermKeyMod.alt }
        return mask
    }

    override init() {
        super.init()
        bridge.delegate = self
        foregroundObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.willEnterForegroundNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, !self.tabs.isEmpty else { return }
                self.bridge.probeSshAlive()
            }
        }
    }

    private var activeP2pDeviceId: String {
        if let rid = remoteSession?.currentRemoteID, !rid.isEmpty { return rid }
        return linkedP2pDeviceID ?? ""
    }

    func attachToRemoteSession(_ session: RemoteSessionModel) {
        if remoteSession !== session {
            sessionCancellables.removeAll()
            Publishers.CombineLatest3(session.$isConnected, session.$supportsRemoteTerminal, session.$viewOnly)
                .map { connected, supported, viewOnly in connected && supported && !viewOnly }
                .removeDuplicates()
                .sink { [weak self, weak session] available in
                    guard let self else { return }
                    if self.isP2pAvailable != available {
                        self.isP2pAvailable = available
                    }
                    let name = session?.currentHostDisplayName ?? ""
                    if self.remoteDeviceDisplayName != name {
                        self.remoteDeviceDisplayName = name
                    }
                }
                .store(in: &sessionCancellables)
        }
        remoteSession = session
        let nowAvailable = session.isConnected && session.supportsRemoteTerminal && !session.viewOnly
        if isP2pAvailable != nowAvailable { isP2pAvailable = nowAvailable }
        let nowName = session.currentHostDisplayName
        if remoteDeviceDisplayName != nowName { remoteDeviceDisplayName = nowName }
        session.onP2pConnectionDropped = { [weak self] deviceID, reason in
            guard let self else { return }
            self.bridge.markP2pDisconnected(forDevice: deviceID, reason: reason)
            self.reloadTabs()
            if self.linkedP2pDeviceID == deviceID {
                self.p2pSessions = []
            }
        }
        session.onReceiveTerminalFrame = { [weak self, weak session] data in
            let devId = session?.currentRemoteID ?? ""
            self?.bridge.handleInboundP2pFrame(data, forDevice: devId)
        }
        session.onTerminalOnlyReady = { [weak self] deviceID, displayName in
            guard let self else { return }
            self.linkedP2pDeviceID = deviceID
            let title = displayName.isEmpty ? L10n.tr("远程终端") : displayName
            self.openP2pTerminal(title: title)
        }
        session.onTerminalOnlyFailed = { [weak self] deviceID, reason in
            guard let self else { return false }
            if let ssh = SshHostStore.shared.fallbackConfig(forDeviceID: deviceID), ssh.autoFallback {
                self.openSshHost(ssh)
                self.showToast(L10n.format("P2P 不可达（{0}），已自动切换至 SSH 通道", reason))
                return true
            }
            return false
        }
    }

    func showToast(_ message: String) {
        toastDismissTask?.cancel()
        toastMessage = message
        toastDismissTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            guard !Task.isCancelled else { return }
            if self?.toastMessage == message { self?.toastMessage = nil }
        }
    }

    func showFontSizeHud(_ text: String) {
        fontHudDismissTask?.cancel()
        fontSizeHudText = text
        fontHudDismissTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 1_100_000_000)
            guard !Task.isCancelled else { return }
            if self?.fontSizeHudText == text { self?.fontSizeHudText = nil }
        }
    }

    func openInAppURL(_ url: URL) {
        inAppBrowserURL = url
    }

    // MARK: - Open / Attach / Close Tabs

    @discardableResult
    func openSshHost(_ record: SshHostRecord,
                     passwordOverride: String? = nil,
                     privateKeyOverride: String? = nil,
                     passphraseOverride: String? = nil) -> Int32 {
        let store = SshHostStore.shared
        store.markUsed(record.id)
        let configJSON = store.buildConnectConfigJSON(
            for: record,
            passwordOverride: passwordOverride,
            privateKeyOverride: privateKeyOverride,
            passphraseOverride: passphraseOverride,
            cols: Int(lastGridCols),
            rows: Int(lastGridRows)
        )
        let tabId = bridge.openSshTab(withTitle: record.displayName, configJSON: configJSON)
        if tabId > 0 {
            tabHostRecordIds[tabId] = record.id
            reloadTabs(selecting: tabId)
            isPresented = true
        }
        return tabId
    }

    @discardableResult
    func openQuickSsh(host: String,
                      port: Int,
                      username: String,
                      authKind: SshAuthKind,
                      password: String,
                      privateKeyPem: String,
                      passphrase: String,
                      saveAsHost: Bool) -> Int32 {
        var record = SshHostRecord(
            name: "\(username)@\(host)",
            host: host,
            port: port,
            username: username,
            authKind: authKind
        )
        if saveAsHost {
            SshHostStore.shared.upsertHost(
                record,
                password: authKind != .privateKey ? password : nil,
                privateKeyPem: authKind == .privateKey ? privateKeyPem : nil,
                passphrase: authKind == .privateKey ? passphrase : nil
            )
            return openSshHost(record)
        } else {
            record.id = "ephemeral-\(UUID().uuidString)"
            let configJSON = SshHostStore.shared.buildConnectConfigJSON(
                for: record,
                passwordOverride: password,
                privateKeyOverride: privateKeyPem,
                passphraseOverride: passphrase,
                cols: Int(lastGridCols),
                rows: Int(lastGridRows)
            )
            let tabId = bridge.openSshTab(withTitle: record.displayName, configJSON: configJSON)
            if tabId > 0 {
                reloadTabs(selecting: tabId)
                isPresented = true
            }
            return tabId
        }
    }

    @discardableResult
    func openP2pTerminal(title: String = L10n.tr("远程终端"), shell: String = "", cwd: String = "", persistent: Bool = true) -> Int32 {
        cancelPendingHeadlessDisconnect()
        let devId = activeP2pDeviceId
        if !devId.isEmpty {
            linkedP2pDeviceID = devId
        }
        let effectiveShell = shell.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? SshHostStore.shared.effectiveP2pShellForController
            : shell
        let tabId = bridge.openP2pTab(
            forDevice: devId,
            title: title,
            shell: effectiveShell,
            cwd: cwd,
            cols: lastGridCols,
            rows: lastGridRows,
            persistent: persistent
        )
        if tabId > 0 {
            reloadTabs(selecting: tabId)
            isPresented = true
            requestP2pSessionList()
        }
        return tabId
    }

    @discardableResult
    func attachP2pSession(_ info: P2pRemoteSessionInfo) -> Int32 {
        cancelPendingHeadlessDisconnect()
        let devId = activeP2pDeviceId
        let tabId = bridge.attachP2pTab(
            forDevice: devId,
            remoteId: info.termId,
            termNum: info.termNum,
            title: info.title.isEmpty ? "P2P #\(info.termNum)" : info.title,
            knownOffset: 0,
            cols: lastGridCols,
            rows: lastGridRows
        )
        if tabId > 0 {
            reloadTabs(selecting: tabId)
            isPresented = true
        }
        return tabId
    }

    func requestP2pSessionList() {
        bridge.requestP2pSessionList(forDevice: activeP2pDeviceId)
    }

    func terminateRemoteP2pSession(_ info: P2pRemoteSessionInfo) {
        awaitingCloseAckTermNums.insert(info.termNum)
        let affectsOpenTab = tabs.contains { $0.isP2p && $0.remoteTermNum == info.termNum }
        bridge.terminateRemoteP2pSession(info.termNum, forDevice: activeP2pDeviceId)
        p2pSessions.removeAll { $0.termNum == info.termNum }
        if affectsOpenTab {
            reloadTabs()
        }
        let label = info.title.isEmpty ? "Terminal #\(info.termNum)" : info.title
        showToast(L10n.format("已终止并删除远端会话 {0}", label))
    }

    func terminateDetachedBackgroundP2pSessions() {
        let attachedNums = Set(tabs.filter(\.isP2p).map(\.remoteTermNum))
        let targets = p2pSessions.filter { !attachedNums.contains($0.termNum) }
        guard !targets.isEmpty else { return }
        let removedNums = Set(targets.map(\.termNum))
        let devId = activeP2pDeviceId
        for item in targets {
            awaitingCloseAckTermNums.insert(item.termNum)
            bridge.terminateRemoteP2pSession(item.termNum, forDevice: devId)
        }
        p2pSessions.removeAll { removedNums.contains($0.termNum) }
        reloadTabs()
        showToast(L10n.format("已清理 {0} 个后台持久化会话", targets.count))
    }

    func refreshP2pSessions(fromHostListResp: Bool = false) {
        let json = bridge.p2pSessionsJSON(forDevice: activeP2pDeviceId)
        if let data = json.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([P2pRemoteSessionInfo].self, from: data) {
            if p2pSessions != decoded {
                p2pSessions = decoded
            }
            if fromHostListResp && !awaitingCloseAckTermNums.isEmpty {
                let remaining = Set(decoded.map(\.termNum))
                awaitingCloseAckTermNums = awaitingCloseAckTermNums.intersection(remaining)
                if awaitingCloseAckTermNums.isEmpty && headlessDisconnectPendingOnAck {
                    completeHeadlessDisconnectIfStillIdle()
                }
            }
        }
    }

    func cancelPendingHeadlessDisconnect() {
        pendingHeadlessDisconnectWork?.cancel()
        pendingHeadlessDisconnectWork = nil
        headlessDisconnectPendingOnAck = false
    }

    func scheduleHeadlessDisconnectIfIdle(waitForRemoteAck: Bool = false) {
        guard !tabs.contains(where: \.isP2p),
              let session = remoteSession,
              session.terminalOnly else {
            return
        }
        cancelPendingHeadlessDisconnect()
        let needsAck = waitForRemoteAck || !awaitingCloseAckTermNums.isEmpty
        headlessDisconnectPendingOnAck = needsAck
        let delay: TimeInterval = needsAck ? 1.5 : 0.25
        let work = DispatchWorkItem { [weak self] in
            Task { @MainActor [weak self] in
                self?.completeHeadlessDisconnectIfStillIdle()
            }
        }
        pendingHeadlessDisconnectWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    private func completeHeadlessDisconnectIfStillIdle() {
        pendingHeadlessDisconnectWork?.cancel()
        pendingHeadlessDisconnectWork = nil
        headlessDisconnectPendingOnAck = false
        awaitingCloseAckTermNums.removeAll()
        guard !tabs.contains(where: \.isP2p),
              let session = remoteSession,
              session.terminalOnly else {
            return
        }
        session.disconnect()
        linkedP2pDeviceID = nil
        p2pSessions = []
    }

    func acceptHostKeyAndReconnect(tabId: Int32, prompt: SshHostKeyPromptModel) {
        let fp = prompt.fingerprintSha256
        if !fp.isEmpty {
            if prompt.jumpHopIndex >= 0 {
                if let hop = SshHostStore.shared.host(byEndpoint: prompt.host, port: prompt.port) {
                    SshHostStore.shared.pinFingerprint(fp, forHostId: hop.id)
                }
            } else if let recordId = tabHostRecordIds[tabId] {
                SshHostStore.shared.pinFingerprint(fp, forHostId: recordId)
            }
        }
        _ = bridge.reconnectSshTab(tabId, acceptFingerprint: fp)
        reloadTabs()
    }

    func submitAuthChallenge(tabId: Int32, answers: [String]) {
        guard let data = try? JSONSerialization.data(withJSONObject: answers),
              let json = String(data: data, encoding: .utf8) else { return }
        _ = bridge.submitAuthChallengeJSON(json, forTab: tabId)
        reloadTabs()
    }

    func cancelAuthChallenge(tabId: Int32) {
        _ = bridge.cancelAuthChallenge(forTab: tabId)
        reloadTabs()
    }

    func reconnectActiveTab() {
        guard let tab = activeTab else { return }
        if tab.isSsh {
            _ = bridge.reconnectSshTab(tab.tabId, acceptFingerprint: nil)
            reloadTabs()
        } else if tab.isP2p {
            let devId = !tab.p2pDeviceId.isEmpty ? tab.p2pDeviceId : activeP2pDeviceId
            let connectedSameHost = remoteSession?.isConnected == true
                && remoteSession?.supportsRemoteTerminal == true
                && (devId.isEmpty || remoteSession?.currentRemoteID == devId)
            if connectedSameHost {
                if !tab.remoteTermId.isEmpty && !tab.isExited {
                    _ = bridge.attachP2pTab(
                        forDevice: devId,
                        remoteId: tab.remoteTermId,
                        termNum: tab.remoteTermNum,
                        title: tab.title,
                        knownOffset: tab.streamOffset,
                        cols: lastGridCols,
                        rows: lastGridRows
                    )
                    reloadTabs()
                } else {
                    let oldId = tab.tabId
                    _ = openP2pTerminal(title: tab.title.isEmpty ? L10n.tr("P2P 终端") : tab.title)
                    closeTab(oldId, terminateRemote: false)
                }
            } else if let session = remoteSession, !devId.isEmpty,
                      let recent = session.recentConnections.first(where: { $0.remoteID == devId }),
                      let savedPassword = session.savedCredential(for: recent.id),
                      session.canStartConnection {
                session.remoteID = recent.remoteID
                session.connect(password: savedPassword, rememberPassword: true, viewOnly: false, terminalOnly: true, saved: true)
                showToast(L10n.tr("正在重新建立 P2P 终端通道…"))
            } else {
                showToast(L10n.tr("远端 P2P 会话未连接，请先在首页重新连接该主机"))
            }
        }
    }

    func closeTab(_ tabId: Int32, terminateRemote: Bool = false) {
        if terminateRemote, let closing = tabs.first(where: { $0.tabId == tabId }),
           closing.isP2p, closing.remoteTermNum > 0 {
            awaitingCloseAckTermNums.insert(closing.remoteTermNum)
        }
        bridge.closeTab(tabId, terminateRemote: terminateRemote)
        scrollOffsets.removeValue(forKey: tabId)
        tabHostRecordIds.removeValue(forKey: tabId)
        refreshP2pSessions(fromHostListResp: false)
        reloadTabs()
        if tabs.isEmpty {
            isPresented = false
        }
        scheduleHeadlessDisconnectIfIdle(waitForRemoteAck: terminateRemote)
    }

    func selectTab(_ tabId: Int32) {
        if activeTabId != tabId {
            activeTabId = tabId
        }
        let nextScroll = scrollOffsets[tabId] ?? 0
        if activeScrollOffset != nextScroll {
            activeScrollOffset = nextScroll
        }
        bridge.resizeTab(tabId, cols: lastGridCols, rows: lastGridRows)
        refreshPortForwards()
        scheduleCanvasRedraw(immediate: true)
    }

    func reloadTabs(selecting preferredTabId: Int32? = nil) {
        let json = bridge.tabsJSON()
        if let data = json.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([TerminalTabModel].self, from: data) {
            if tabs != decoded {
                tabs = decoded
            }
        }
        let nextActive: Int32?
        if let preferred = preferredTabId, tabs.contains(where: { $0.tabId == preferred }) {
            nextActive = preferred
        } else if let current = activeTabId, tabs.contains(where: { $0.tabId == current }) {
            nextActive = current
        } else {
            nextActive = tabs.last?.tabId
        }
        if activeTabId != nextActive {
            activeTabId = nextActive
        }
        let nextScroll = nextActive.flatMap { scrollOffsets[$0] } ?? 0
        if activeScrollOffset != nextScroll {
            activeScrollOffset = nextScroll
        }
        refreshPortForwards()
    }

    // MARK: - Input & Modifiers

    func tapCtrl() {
        switch ctrlState {
        case .off: ctrlState = .latched
        case .latched: ctrlState = .locked
        case .locked: ctrlState = .off
        }
    }

    func tapAlt() {
        switch altState {
        case .off: altState = .latched
        case .latched: altState = .locked
        case .locked: altState = .off
        }
    }

    private func consumeLatchedModifiers() -> UInt32 {
        let mods = currentModsMask
        if ctrlState == .latched { ctrlState = .off }
        if altState == .latched { altState = .off }
        return mods
    }

    func sendText(_ text: String, explicitMods: UInt32 = 0) {
        guard let tabId = activeTabId else { return }
        let mods = explicitMods | consumeLatchedModifiers()
        resetScrollIfNeeded(for: tabId)
        bridge.sendText(text, mods: mods, toTab: tabId)
    }

    func sendSpecialKey(_ key: TermSpecialKey, explicitMods: UInt32 = 0) {
        guard let tabId = activeTabId else { return }
        let mods = explicitMods | consumeLatchedModifiers()
        resetScrollIfNeeded(for: tabId)
        bridge.sendSpecialKey(key.rawValue, mods: mods, toTab: tabId)
    }

    func sendFocus(_ focused: Bool) {
        guard let tabId = activeTabId else { return }
        _ = bridge.sendFocus(focused, forTab: tabId)
    }

    func sendMouseClick(row: Int32, col: Int32, button: Int32 = 1) {
        guard let tabId = activeTabId else { return }
        _ = bridge.sendMouseEvent(forTab: tabId, row: row, col: col, button: button, pressed: true, mods: 0)
        _ = bridge.sendMouseEvent(forTab: tabId, row: row, col: col, button: button, pressed: false, mods: 0)
    }

    func sendMouseWheel(up: Bool, row: Int32, col: Int32, steps: Int = 1) {
        guard let tabId = activeTabId else { return }
        // libvterm mouse wheel buttons: 4 = scroll up (0x40), 5 = scroll down (0x41)
        let btn: Int32 = up ? 4 : 5
        let count = max(1, min(steps, 6))
        for _ in 0..<count {
            _ = bridge.sendMouseEvent(forTab: tabId, row: row, col: col, button: btn, pressed: true, mods: 0)
        }
    }

    func sendCtrlC() {
        guard let tabId = activeTabId else { return }
        resetScrollIfNeeded(for: tabId)
        TerminalHaptics.medium()
        bridge.sendSignal(2, toTab: tabId)
    }

    func pasteFromClipboard() {
        guard let tabId = activeTabId,
              let text = UIPasteboard.general.string, !text.isEmpty else {
            showToast(L10n.tr("剪贴板为空"))
            return
        }
        resetScrollIfNeeded(for: tabId)
        bridge.pasteText(text, toTab: tabId)
    }

    func runSnippet(_ snippet: TerminalSnippet) {
        guard let tabId = activeTabId else { return }
        resetScrollIfNeeded(for: tabId)
        let payload = snippet.autoEnter ? (snippet.command + "\r") : snippet.command
        if let data = payload.data(using: .utf8) {
            bridge.sendRawData(data, toTab: tabId)
        }
    }

    func clearActiveTab() {
        guard let tabId = activeTabId else { return }
        scrollOffsets[tabId] = 0
        if activeScrollOffset != 0 { activeScrollOffset = 0 }
        bridge.clearTab(tabId)
        scheduleCanvasRedraw(immediate: true)
    }

    func resizeActiveGrid(cols: Int32, rows: Int32) {
        let c = max(16, min(300, cols))
        let r = max(2, min(120, rows))
        lastGridCols = c
        lastGridRows = r
        guard let tabId = activeTabId else { return }
        bridge.resizeTab(tabId, cols: c, rows: r)
    }

    func setScrollOffset(_ offset: Int32, for tabId: Int32) {
        let clamped = max(0, offset)
        if scrollOffsets[tabId] != clamped {
            scrollOffsets[tabId] = clamped
            if tabId == activeTabId && activeScrollOffset != clamped {
                activeScrollOffset = clamped
            }
            scheduleCanvasRedraw(immediate: true)
        }
    }

    private func resetScrollIfNeeded(for tabId: Int32) {
        if (scrollOffsets[tabId] ?? 0) > 0 {
            scrollOffsets[tabId] = 0
            if tabId == activeTabId && activeScrollOffset != 0 {
                activeScrollOffset = 0
            }
            scheduleCanvasRedraw(immediate: true)
        }
    }

    func snapshotForActiveTab() -> UuTermGridSnapshot? {
        guard let tabId = activeTabId else { return nil }
        return bridge.snapshotGrid(
            forTab: tabId,
            scrollOffset: scrollOffsets[tabId] ?? 0,
            lightTheme: canvasLight
        )
    }

    func extractTextRange(startRow: Int32, startCol: Int32, endRow: Int32, endCol: Int32) -> String {
        guard let tabId = activeTabId else { return "" }
        return bridge.extractText(
            forTab: tabId,
            scrollOffset: scrollOffsets[tabId] ?? 0,
            startRow: startRow,
            startCol: startCol,
            endRow: endRow,
            endCol: endCol
        )
    }

    func copyText(_ text: String, toast: String = L10n.tr("已复制选中文本")) {
        let trimmed = text.trimmingCharacters(in: .newlines)
        guard !trimmed.isEmpty else { return }
        UIPasteboard.general.string = trimmed
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        showToast(toast)
    }

    func copyEntireViewport() {
        guard let tabId = activeTabId, let snap = snapshotForActiveTab() else { return }
        let text = bridge.extractText(
            forTab: tabId,
            scrollOffset: scrollOffsets[tabId] ?? 0,
            startRow: 0,
            startCol: 0,
            endRow: Int32(max(0, snap.rows - 1)),
            endCol: Int32(max(0, snap.cols - 1))
        )
        if !text.isEmpty {
            UIPasteboard.general.string = text
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            showToast(L10n.tr("已复制当前屏幕内容"))
        }
    }

    // MARK: - Live Local (-L) Port Forwarding

    func refreshPortForwards() {
        guard let tabId = activeTabId else {
            if !portForwards.isEmpty { portForwards = [] }
            return
        }
        let json = bridge.portForwardsJSON(forTab: tabId)
        if let data = json.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([PortForwardStatusModel].self, from: data) {
            if portForwards != decoded {
                portForwards = decoded
            }
        } else if !portForwards.isEmpty {
            portForwards = []
        }
    }

    func addLivePortForward(_ rule: SshPortForwardConfig) -> String? {
        guard let tabId = activeTabId else { return L10n.tr("无活跃会话") }
        let obj: [String: Any] = [
            "id": rule.id,
            "label": rule.label,
            "localHost": rule.localHost,
            "localPort": rule.localPort,
            "remoteHost": rule.remoteHost,
            "remotePort": rule.remotePort,
            "autoStart": true
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: obj),
              let jsonStr = String(data: data, encoding: .utf8) else {
            return L10n.tr("参数编码失败")
        }
        let respJSON = bridge.addPortForwardJSON(jsonStr, forTab: tabId)
        refreshPortForwards()
        if let rData = respJSON.data(using: .utf8),
           let resp = try? JSONDecoder().decode(SftpSimpleResponse.self, from: rData), !resp.ok {
            return resp.error.isEmpty ? L10n.tr("启动端口转发失败") : resp.error
        }
        return nil
    }

    func removeLivePortForward(_ ruleId: String) {
        guard let tabId = activeTabId else { return }
        _ = bridge.removePortForward(ruleId, forTab: tabId)
        refreshPortForwards()
    }

    // MARK: - Async SFTP Helpers (Tracked Progress + Cancel)

    func cancelActiveSftpTransfer() {
        guard let tid = sftpTransfer.activeTransferId else { return }
        _ = bridge.sftpCancelTransfer(tid)
        showToast(L10n.tr("正在取消 SFTP 传输…"))
    }

    private func pollSftpProgress(transferId: Int32) -> Task<Void, Never> {
        let bridgeRef = bridge
        return Task { @MainActor [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 90_000_000)
                guard let self, self.sftpTransfer.activeTransferId == transferId else { break }
                let json = bridgeRef.sftpTransferProgressJSON(transferId)
                if let data = json.data(using: .utf8),
                   let p = try? JSONDecoder().decode(SftpTransferProgressModel.self, from: data) {
                    if p.total > 0 {
                        self.sftpTransfer.fraction = min(1.0, Double(p.transferred) / Double(p.total))
                        let doneStr = ByteCountFormatter.string(fromByteCount: Int64(p.transferred), countStyle: .file)
                        let totStr = ByteCountFormatter.string(fromByteCount: Int64(p.total), countStyle: .file)
                        self.sftpTransfer.bytesText = "\(doneStr) / \(totStr)"
                    }
                    if !p.active { break }
                }
            }
        }
    }

    func sftpList(path: String) async -> SftpListResponse {
        guard let tabId = activeTabId else {
            return SftpListResponse(ok: false, error: L10n.tr("无活跃 SSH 会话"), resolvedPath: "", entries: [])
        }
        let bridgeRef = bridge
        return await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpListDir(path, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpListResponse.self, from: data) {
                return decoded
            }
            return SftpListResponse(ok: false, error: L10n.tr("解析目录失败"), resolvedPath: "", entries: [])
        }.value
    }

    func sftpDownload(remotePath: String, fileName: String) async -> (URL?, String?) {
        guard let tabId = activeTabId else { return (nil, L10n.tr("无活跃 SSH 会话")) }
        guard sftpTransfer.activeTransferId == nil else { return (nil, L10n.tr("当前已有 SFTP 传输正在进行")) }
        let safeLeaf = (fileName as NSString).lastPathComponent
        guard !safeLeaf.isEmpty, safeLeaf != ".", safeLeaf != ".." else {
            return (nil, L10n.tr("无效的文件名"))
        }
        let bridgeRef = bridge
        let destDir = FileManager.default.temporaryDirectory.appendingPathComponent("CrossDeskSFTP", isDirectory: true)
        try? FileManager.default.createDirectory(at: destDir, withIntermediateDirectories: true)
        let destURL = destDir.appendingPathComponent(safeLeaf).standardizedFileURL
        guard destURL.path.hasPrefix(destDir.standardizedFileURL.path + "/") else {
            return (nil, L10n.tr("非法目标路径"))
        }
        try? FileManager.default.removeItem(at: destURL)

        let tid = bridgeRef.sftpBeginTransfer()
        sftpTransfer.activeTransferId = tid
        sftpTransfer.label = L10n.format("下载 {0}", safeLeaf)
        sftpTransfer.fraction = 0
        sftpTransfer.bytesText = ""
        let pollTask = pollSftpProgress(transferId: tid)

        let resp: SftpSimpleResponse = await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpDownloadTracked(tid, remote: remotePath, toLocal: destURL.path, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: L10n.tr("下载失败"))
        }.value

        pollTask.cancel()
        sftpTransfer.reset()
        return resp.ok ? (destURL, nil) : (nil, resp.error)
    }

    func sftpUpload(localURL: URL, remoteDir: String) async -> SftpSimpleResponse {
        guard let tabId = activeTabId else {
            return SftpSimpleResponse(ok: false, error: L10n.tr("无活跃 SSH 会话"))
        }
        guard sftpTransfer.activeTransferId == nil else {
            return SftpSimpleResponse(ok: false, error: L10n.tr("当前已有 SFTP 传输正在进行"))
        }
        let bridgeRef = bridge
        let fileName = localURL.lastPathComponent
        let remotePath = remoteDir.hasSuffix("/")
            ? (remoteDir + fileName)
            : (remoteDir + "/" + fileName)

        // Acquire security-scoped bookmark synchronously before detaching off main actor.
        let scoped = localURL.startAccessingSecurityScopedResource()
        let tid = bridgeRef.sftpBeginTransfer()
        sftpTransfer.activeTransferId = tid
        sftpTransfer.label = L10n.format("上传 {0}", fileName)
        sftpTransfer.fraction = 0
        sftpTransfer.bytesText = ""
        let pollTask = pollSftpProgress(transferId: tid)

        let resp: SftpSimpleResponse = await Task.detached(priority: .userInitiated) {
            defer { if scoped { localURL.stopAccessingSecurityScopedResource() } }
            var coordError: NSError?
            var uploadPath = localURL.path
            var tempCopy: URL? = nil
            NSFileCoordinator().coordinate(readingItemAt: localURL, options: .withoutChanges, error: &coordError) { readableURL in
                let tmpDir = FileManager.default.temporaryDirectory.appendingPathComponent("CrossDeskSFTPUpload", isDirectory: true)
                try? FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
                let staged = tmpDir.appendingPathComponent("\(UUID().uuidString)_\(fileName)")
                if (try? FileManager.default.copyItem(at: readableURL, to: staged)) != nil {
                    uploadPath = staged.path
                    tempCopy = staged
                } else {
                    uploadPath = readableURL.path
                }
            }
            defer {
                if let tempCopy { try? FileManager.default.removeItem(at: tempCopy) }
            }
            if let coordError, tempCopy == nil {
                return SftpSimpleResponse(ok: false, error: L10n.format("读取云端/本地文件失败：{0}", coordError.localizedDescription))
            }
            let json = bridgeRef.sftpUploadTracked(tid, local: uploadPath, toRemote: remotePath, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: L10n.tr("上传失败"))
        }.value

        pollTask.cancel()
        sftpTransfer.reset()
        return resp
    }

    func sftpMkdir(remotePath: String) async -> SftpSimpleResponse {
        guard let tabId = activeTabId else { return SftpSimpleResponse(ok: false, error: L10n.tr("无活跃会话")) }
        let bridgeRef = bridge
        return await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpMkdir(remotePath, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: L10n.tr("创建目录失败"))
        }.value
    }

    func sftpRename(oldPath: String, newPath: String) async -> SftpSimpleResponse {
        guard let tabId = activeTabId else { return SftpSimpleResponse(ok: false, error: L10n.tr("无活跃会话")) }
        let bridgeRef = bridge
        return await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpRename(oldPath, to: newPath, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: L10n.tr("重命名失败"))
        }.value
    }

    func sftpRemove(remotePath: String, isDir: Bool) async -> SftpSimpleResponse {
        guard let tabId = activeTabId else { return SftpSimpleResponse(ok: false, error: L10n.tr("无活跃会话")) }
        let bridgeRef = bridge
        return await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpRemove(remotePath, isDir: isDir, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: L10n.tr("删除失败"))
        }.value
    }

    // MARK: - UuSshBridgeDelegate (Dispatched on Main Queue by ObjC++ Bridge)

    nonisolated func sshBridge(_ bridge: Any, gridDidChangeForTab tabId: Int32) {
        Task { @MainActor in
            if self.activeTabId == tabId {
                self.scheduleCanvasRedraw()
            }
        }
    }

    nonisolated func sshBridge(_ bridge: Any, tabDidUpdateJSON tabJSON: String) {
        Task { @MainActor in
            self.reloadTabs()
            self.refreshP2pSessions(fromHostListResp: false)
            self.scheduleCanvasRedraw()
        }
    }

    nonisolated func sshBridge(_ bridge: Any, didReceiveClipboardText text: String, forTab tabId: Int32) {
        Task { @MainActor in
            UIPasteboard.general.string = text
            self.showToast(L10n.tr("已通过 OSC 52 同步远端剪贴板"))
        }
    }

    nonisolated func sshBridge(_ bridge: Any, didRingBellForTab tabId: Int32) {
        Task { @MainActor in
            TerminalHaptics.soft()
        }
    }

    nonisolated func sshBridge(_ bridge: Any, sendP2pFrame frameData: Data, forDevice deviceId: String) {
        let deliver: @MainActor () -> Void = { [weak self] in
            guard let self, let session = self.remoteSession, session.isConnected else { return }
            if !deviceId.isEmpty && !session.currentRemoteID.isEmpty && session.currentRemoteID != deviceId {
                return
            }
            session.sendTerminalFrame(frameData)
        }
        if Thread.isMainThread {
            MainActor.assumeIsolated { deliver() }
        } else {
            Task { @MainActor in deliver() }
        }
    }

    nonisolated func sshBridge(_ bridge: Any, sendP2pOobSignal signalCode: Int32, termNum: UInt16, forDevice deviceId: String) {
        let deliver: @MainActor () -> Void = { [weak self] in
            guard let self, let session = self.remoteSession, session.isConnected else { return }
            if !deviceId.isEmpty && !session.currentRemoteID.isEmpty && session.currentRemoteID != deviceId {
                return
            }
            session.sendTerminalOobSignal(termNum: termNum, signalCode: signalCode)
        }
        if Thread.isMainThread {
            MainActor.assumeIsolated { deliver() }
        } else {
            Task { @MainActor in deliver() }
        }
    }

    nonisolated func sshBridge(_ bridge: Any, p2pListDidUpdateForDevice deviceId: String) {
        if Thread.isMainThread {
            MainActor.assumeIsolated {
                self.refreshP2pSessions(fromHostListResp: true)
            }
        } else {
            Task { @MainActor in
                self.refreshP2pSessions(fromHostListResp: true)
            }
        }
    }

    nonisolated func sshBridge(_ bridge: Any, sendP2pFrame frameData: Data) {
        sshBridge(bridge, sendP2pFrame: frameData, forDevice: "")
    }

    nonisolated func sshBridge(_ bridge: Any, sendP2pOobSignal signalCode: Int32, termNum: UInt16) {
        sshBridge(bridge, sendP2pOobSignal: signalCode, termNum: termNum, forDevice: "")
    }
}
