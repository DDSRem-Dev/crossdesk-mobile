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
    let host: String
    let port: Int
    let algorithm: String
    let fingerprintSha256: String
    let expectedFingerprintSha256: String
}

struct TerminalTabModel: Codable, Identifiable, Equatable {
    let tabId: Int32
    let track: String       // "ssh" | "p2p"
    let state: Int          // 0=connecting, 1=connected, 2=hostKeyVerify, 3=exited, 4=error, 5=closed
    let title: String
    let subtitle: String
    let remoteTermId: String
    let remoteTermNum: UInt16
    let streamOffset: UInt64
    let fingerprintSha256: String
    let algorithm: String
    let lastError: String
    let exitCode: Int?
    let hostKeyPrompt: SshHostKeyPromptModel?

    var id: Int32 { tabId }
    var isP2p: Bool { track == "p2p" }
    var isSsh: Bool { track == "ssh" }
    var isConnected: Bool { state == 1 }
    var isConnecting: Bool { state == 0 }
    var isAwaitingHostKey: Bool { state == 2 }
    var isExited: Bool { state == 3 }
    var isError: Bool { state == 4 }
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
    let size: UInt64
    let mtime: UInt64
    let permissions: UInt32

    var id: String { path }

    var permissionString: String {
        let kind = isDir ? "d" : "-"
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
    let entries: [SftpEntryModel]
}

struct SftpSimpleResponse: Codable {
    let ok: Bool
    let error: String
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

@MainActor
final class UuTerminalController: NSObject, ObservableObject, UuSshBridgeDelegate {
    static let shared = UuTerminalController()

    private static let fontSizeDefaultsKey = "crossdesk.mobile.terminal.font-size"

    let bridge = UuSshBridge()
    weak var remoteSession: RemoteSessionModel?

    @Published var isPresented = false
    @Published private(set) var tabs: [TerminalTabModel] = []
    @Published var activeTabId: Int32? = nil
    @Published private(set) var gridRevision: UInt64 = 0
    @Published var scrollOffsets: [Int32: Int32] = [:]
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

    @Published var ctrlState: ModifierLatchState = .off
    @Published var altState: ModifierLatchState = .off
    @Published var toastMessage: String? = nil
    @Published private(set) var p2pSessions: [P2pRemoteSessionInfo] = []
    @Published private(set) var portForwards: [PortForwardStatusModel] = []

    /// Maps tabId -> saved SshHostRecord.id so accepted TOFU fingerprints persist automatically.
    private var tabHostRecordIds: [Int32: String] = [:]
    /// Active CrossDesk device ID bound to the live P2P terminal transport (for cross-channel switching).
    @Published private(set) var linkedP2pDeviceID: String? = nil
    private var lastGridCols: Int32 = 80
    private var lastGridRows: Int32 = 24
    private var toastDismissTask: Task<Void, Never>?
    private var pendingHeadlessDisconnectWork: DispatchWorkItem?
    private var awaitingCloseAckTermNums: Set<UInt16> = []
    private var headlessDisconnectPendingOnAck: Bool = false

    var activeTab: TerminalTabModel? {
        guard let id = activeTabId else { return tabs.first }
        return tabs.first { $0.tabId == id } ?? tabs.first
    }

    var activeScrollOffset: Int32 {
        guard let id = activeTabId else { return 0 }
        return scrollOffsets[id] ?? 0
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
    }

    func attachToRemoteSession(_ session: RemoteSessionModel) {
        remoteSession = session
        session.onReceiveTerminalFrame = { [weak self] data in
            let isListResp: Bool
            if data.count >= 18 {
                let b = data.startIndex
                // kFrameMagic = 0x5854 ('XT') encoded little-endian -> [0x54, 0x58], version 1, Opcode::ListResp = 0x0B
                isListResp = data[b] == 0x54 && data[b + 1] == 0x58 && data[b + 2] == 0x01 && data[b + 3] == 0x0B
            } else {
                isListResp = false
            }
            self?.bridge.handleInboundP2pFrame(data)
            if Thread.isMainThread {
                MainActor.assumeIsolated {
                    self?.refreshP2pSessions(fromHostListResp: isListResp)
                }
            } else {
                Task { @MainActor [weak self] in
                    self?.refreshP2pSessions(fromHostListResp: isListResp)
                }
            }
        }
        session.onTerminalOnlyReady = { [weak self] deviceID, displayName in
            guard let self else { return }
            self.linkedP2pDeviceID = deviceID
            let title = displayName.isEmpty ? "远程终端" : displayName
            self.openP2pTerminal(title: title)
        }
        session.onTerminalOnlyFailed = { [weak self] deviceID, reason in
            guard let self else { return false }
            if let ssh = SshHostStore.shared.fallbackConfig(forDeviceID: deviceID), ssh.autoFallback {
                self.openSshHost(ssh)
                self.showToast("P2P 不可达（\(reason)），已自动切换至 SSH 通道")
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
                password: authKind != .privateKey ? password : "",
                privateKeyPem: authKind == .privateKey ? privateKeyPem : "",
                passphrase: authKind == .privateKey ? passphrase : ""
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
    func openP2pTerminal(title: String = "远程终端", shell: String = "", cwd: String = "", persistent: Bool = true) -> Int32 {
        cancelPendingHeadlessDisconnect()
        if let rid = remoteSession?.currentRemoteID, !rid.isEmpty {
            linkedP2pDeviceID = rid
        }
        let effectiveShell = shell.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? SshHostStore.shared.effectiveP2pShellForController
            : shell
        let tabId = bridge.openP2pTab(
            withTitle: title,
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
        let tabId = bridge.attachP2pTab(
            withRemoteId: info.termId,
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
        bridge.requestP2pSessionList()
    }

    func terminateRemoteP2pSession(_ info: P2pRemoteSessionInfo) {
        awaitingCloseAckTermNums.insert(info.termNum)
        bridge.terminateRemoteP2pSession(info.termNum)
        refreshP2pSessions(fromHostListResp: false)
        reloadTabs()
        let label = info.title.isEmpty ? "Terminal #\(info.termNum)" : info.title
        showToast("已终止并删除远端会话 \(label)")
        // Keep the headless P2P tunnel alive while the P2P Sessions sheet is open
        // so Opcode::Close reliably flushes over SCTP, the host confirms via ListResp,
        // and the user can continue managing or creating remote sessions.
    }

    func terminateDetachedBackgroundP2pSessions() {
        let attachedNums = Set(tabs.filter(\.isP2p).map(\.remoteTermNum))
        let targets = p2pSessions.filter { !attachedNums.contains($0.termNum) }
        guard !targets.isEmpty else { return }
        for item in targets {
            awaitingCloseAckTermNums.insert(item.termNum)
            bridge.terminateRemoteP2pSession(item.termNum)
        }
        refreshP2pSessions(fromHostListResp: false)
        reloadTabs()
        showToast("已清理 \(targets.count) 个后台持久化会话")
    }

    func refreshP2pSessions(fromHostListResp: Bool = false) {
        let json = bridge.p2pSessionsJSON()
        if let data = json.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([P2pRemoteSessionInfo].self, from: data) {
            p2pSessions = decoded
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
        // Allow outbound Opcode::Close frames to flush through MiniRTC SCTP and
        // receive the host's authoritative ListResp before tearing down the tunnel.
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

    func acceptHostKeyAndReconnect(tabId: Int32, fingerprint: String) {
        if let recordId = tabHostRecordIds[tabId], !fingerprint.isEmpty {
            SshHostStore.shared.pinFingerprint(fingerprint, forHostId: recordId)
        }
        _ = bridge.reconnectSshTab(tabId, acceptFingerprint: fingerprint)
        reloadTabs()
    }

    func reconnectActiveTab() {
        guard let tab = activeTab else { return }
        if tab.isSsh {
            _ = bridge.reconnectSshTab(tab.tabId, acceptFingerprint: nil)
            reloadTabs()
        } else if tab.isP2p && !tab.remoteTermId.isEmpty {
            _ = bridge.attachP2pTab(
                withRemoteId: tab.remoteTermId,
                termNum: tab.remoteTermNum,
                title: tab.title,
                knownOffset: tab.streamOffset,
                cols: lastGridCols,
                rows: lastGridRows
            )
            reloadTabs()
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
        activeTabId = tabId
        refreshPortForwards()
        gridRevision &+= 1
    }

    func reloadTabs(selecting preferredTabId: Int32? = nil) {
        let json = bridge.tabsJSON()
        if let data = json.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([TerminalTabModel].self, from: data) {
            tabs = decoded
        }
        if let preferred = preferredTabId, tabs.contains(where: { $0.tabId == preferred }) {
            activeTabId = preferred
        } else if let current = activeTabId, tabs.contains(where: { $0.tabId == current }) {
            // keep current
        } else {
            activeTabId = tabs.last?.tabId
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

    func sendCtrlC() {
        guard let tabId = activeTabId else { return }
        resetScrollIfNeeded(for: tabId)
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        // Signal 2 = SIGINT: 0ms OOB over kControlStream on P2P, 0x03 on SSH!
        bridge.sendSignal(2, toTab: tabId)
    }

    func pasteFromClipboard() {
        guard let tabId = activeTabId,
              let text = UIPasteboard.general.string, !text.isEmpty else {
            showToast("剪贴板为空")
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
        bridge.clearTab(tabId)
        gridRevision &+= 1
    }

    func resizeActiveGrid(cols: Int32, rows: Int32) {
        let c = max(20, min(300, cols))
        let r = max(6, min(120, rows))
        lastGridCols = c
        lastGridRows = r
        guard let tabId = activeTabId else { return }
        bridge.resizeTab(tabId, cols: c, rows: r)
    }

    func setScrollOffset(_ offset: Int32, for tabId: Int32) {
        let clamped = max(0, offset)
        if scrollOffsets[tabId] != clamped {
            scrollOffsets[tabId] = clamped
            gridRevision &+= 1
        }
    }

    private func resetScrollIfNeeded(for tabId: Int32) {
        if (scrollOffsets[tabId] ?? 0) > 0 {
            scrollOffsets[tabId] = 0
            gridRevision &+= 1
        }
    }

    func snapshotForActiveTab() -> UuTermGridSnapshot? {
        guard let tabId = activeTabId else { return nil }
        return bridge.snapshotGrid(forTab: tabId, scrollOffset: scrollOffsets[tabId] ?? 0)
    }

    func copyVisibleRow(row: Int32) {
        guard let tabId = activeTabId, let snap = snapshotForActiveTab() else { return }
        let text = bridge.extractText(
            forTab: tabId,
            scrollOffset: scrollOffsets[tabId] ?? 0,
            startRow: row,
            startCol: 0,
            endRow: row,
            endCol: Int32(max(0, snap.cols - 1))
        ).trimmingCharacters(in: .whitespacesAndNewlines)
        if !text.isEmpty {
            UIPasteboard.general.string = text
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            showToast("已复制当前行")
        }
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
            showToast("已复制当前屏幕内容")
        }
    }

    // MARK: - Live Local (-L) Port Forwarding

    func refreshPortForwards() {
        guard let tabId = activeTabId else { portForwards = []; return }
        let json = bridge.portForwardsJSON(forTab: tabId)
        if let data = json.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([PortForwardStatusModel].self, from: data) {
            portForwards = decoded
        } else {
            portForwards = []
        }
    }

    func addLivePortForward(_ rule: SshPortForwardConfig) -> String? {
        guard let tabId = activeTabId else { return "无活跃会话" }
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
            return "参数编码失败"
        }
        let respJSON = bridge.addPortForwardJSON(jsonStr, forTab: tabId)
        refreshPortForwards()
        if let rData = respJSON.data(using: .utf8),
           let resp = try? JSONDecoder().decode(SftpSimpleResponse.self, from: rData), !resp.ok {
            return resp.error.isEmpty ? "启动端口转发失败" : resp.error
        }
        return nil
    }

    func removeLivePortForward(_ ruleId: String) {
        guard let tabId = activeTabId else { return }
        _ = bridge.removePortForward(ruleId, forTab: tabId)
        refreshPortForwards()
    }

    // MARK: - Async SFTP Helpers (Background Execution)

    func sftpList(path: String) async -> SftpListResponse {
        guard let tabId = activeTabId else {
            return SftpListResponse(ok: false, error: "无活跃 SSH 会话", entries: [])
        }
        let bridgeRef = bridge
        return await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpListDir(path, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpListResponse.self, from: data) {
                return decoded
            }
            return SftpListResponse(ok: false, error: "解析目录失败", entries: [])
        }.value
    }

    func sftpDownload(remotePath: String, fileName: String) async -> (URL?, String?) {
        guard let tabId = activeTabId else { return (nil, "无活跃 SSH 会话") }
        let bridgeRef = bridge
        let destDir = FileManager.default.temporaryDirectory.appendingPathComponent("CrossDeskSFTP", isDirectory: true)
        try? FileManager.default.createDirectory(at: destDir, withIntermediateDirectories: true)
        let destURL = destDir.appendingPathComponent(fileName)
        try? FileManager.default.removeItem(at: destURL)

        let resp: SftpSimpleResponse = await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpDownloadRemote(remotePath, toLocal: destURL.path, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: "下载失败")
        }.value
        return resp.ok ? (destURL, nil) : (nil, resp.error)
    }

    func sftpUpload(localURL: URL, remoteDir: String) async -> SftpSimpleResponse {
        guard let tabId = activeTabId else {
            return SftpSimpleResponse(ok: false, error: "无活跃 SSH 会话")
        }
        let bridgeRef = bridge
        let remotePath = remoteDir.hasSuffix("/")
            ? (remoteDir + localURL.lastPathComponent)
            : (remoteDir + "/" + localURL.lastPathComponent)

        return await Task.detached(priority: .userInitiated) {
            let scoped = localURL.startAccessingSecurityScopedResource()
            defer { if scoped { localURL.stopAccessingSecurityScopedResource() } }
            let json = bridgeRef.sftpUploadLocal(localURL.path, toRemote: remotePath, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: "上传失败")
        }.value
    }

    func sftpMkdir(remotePath: String) async -> SftpSimpleResponse {
        guard let tabId = activeTabId else { return SftpSimpleResponse(ok: false, error: "无活跃会话") }
        let bridgeRef = bridge
        return await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpMkdir(remotePath, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: "创建目录失败")
        }.value
    }

    func sftpRename(oldPath: String, newPath: String) async -> SftpSimpleResponse {
        guard let tabId = activeTabId else { return SftpSimpleResponse(ok: false, error: "无活跃会话") }
        let bridgeRef = bridge
        return await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpRename(oldPath, to: newPath, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: "重命名失败")
        }.value
    }

    func sftpRemove(remotePath: String, isDir: Bool) async -> SftpSimpleResponse {
        guard let tabId = activeTabId else { return SftpSimpleResponse(ok: false, error: "无活跃会话") }
        let bridgeRef = bridge
        return await Task.detached(priority: .userInitiated) {
            let json = bridgeRef.sftpRemove(remotePath, isDir: isDir, forTab: tabId)
            if let data = json.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(SftpSimpleResponse.self, from: data) {
                return decoded
            }
            return SftpSimpleResponse(ok: false, error: "删除失败")
        }.value
    }

    // MARK: - UuSshBridgeDelegate (Dispatched on Main Queue by ObjC++ Bridge)

    nonisolated func sshBridge(_ bridge: Any, gridDidChangeForTab tabId: Int32) {
        Task { @MainActor in
            if self.activeTabId == tabId {
                self.gridRevision &+= 1
            }
        }
    }

    nonisolated func sshBridge(_ bridge: Any, tabDidUpdateJSON tabJSON: String) {
        Task { @MainActor in
            self.reloadTabs()
            self.refreshP2pSessions(fromHostListResp: false)
            self.gridRevision &+= 1
        }
    }

    nonisolated func sshBridge(_ bridge: Any, didReceiveClipboardText text: String, forTab tabId: Int32) {
        Task { @MainActor in
            UIPasteboard.general.string = text
            self.showToast("已通过 OSC 52 同步远端剪贴板")
        }
    }

    nonisolated func sshBridge(_ bridge: Any, didRingBellForTab tabId: Int32) {
        Task { @MainActor in
            UIImpactFeedbackGenerator(style: .soft).impactOccurred()
        }
    }

    nonisolated func sshBridge(_ bridge: Any, sendP2pFrame frameData: Data) {
        // Dispatch synchronously when already on MainActor so Opcode::Close frames
        // are enqueued onto MiniRTC's RTC queue BEFORE any subsequent teardown.
        if Thread.isMainThread {
            MainActor.assumeIsolated {
                self.remoteSession?.sendTerminalFrame(frameData)
            }
        } else {
            Task { @MainActor in
                self.remoteSession?.sendTerminalFrame(frameData)
            }
        }
    }

    nonisolated func sshBridge(_ bridge: Any, sendP2pOobSignal signalCode: Int32, termNum: UInt16) {
        if Thread.isMainThread {
            MainActor.assumeIsolated {
                self.remoteSession?.sendTerminalOobSignal(termNum: termNum, signalCode: signalCode)
            }
        } else {
            Task { @MainActor in
                self.remoteSession?.sendTerminalOobSignal(termNum: termNum, signalCode: signalCode)
            }
        }
    }
}
