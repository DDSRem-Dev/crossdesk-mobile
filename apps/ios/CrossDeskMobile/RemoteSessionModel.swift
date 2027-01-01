import AVFoundation
import Combine
import CoreImage
import CoreVideo
import Foundation
import Network
import Security
import UIKit

struct RemoteCursorBitmap {
    let image: UIImage
    let hotspot: CGPoint
}

enum MouseControlMode: String, CaseIterable, Identifiable, Codable {
    case relative
    case absolute

    private static let defaultsKey = "crossdesk.mobile.mouse-control-mode"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .absolute: return NSLocalizedString("绝对位置", comment: "")
        case .relative: return NSLocalizedString("相对位置", comment: "")
        }
    }

    var detail: String {
        switch self {
        case .absolute:
            return NSLocalizedString("触摸位置直接对应远端屏幕位置，适合快速定位。", comment: "")
        case .relative:
            return NSLocalizedString("像触控板一样滑动光标，点击时操作当前光标位置。", comment: "")
        }
    }

    static var saved: MouseControlMode {
        guard let rawValue = UserDefaults.standard.string(forKey: defaultsKey),
              let mode = MouseControlMode(rawValue: rawValue) else {
            return .relative
        }
        return mode
    }

    func save() {
        UserDefaults.standard.set(rawValue, forKey: Self.defaultsKey)
    }
}

enum VideoAdaptationPolicy: String, CaseIterable, Identifiable, Codable {
    case frameRatePriority
    case qualityPriority
    case balanced

    private static let defaultsKey = "crossdesk.mobile.video-adaptation-policy"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .frameRatePriority: return NSLocalizedString("帧率优先", comment: "")
        case .qualityPriority: return NSLocalizedString("画质优先", comment: "")
        case .balanced: return NSLocalizedString("平衡", comment: "")
        }
    }

    var detail: String {
        switch self {
        case .frameRatePriority:
            return NSLocalizedString("优先保持画面流畅，带宽或编码压力较大时会更积极地降低分辨率。", comment: "")
        case .qualityPriority:
            return NSLocalizedString("始终保持较高分辨率，带宽不足时通过降低帧率来保证画面清晰度。", comment: "")
        case .balanced:
            return NSLocalizedString("兼顾清晰度和流畅度，只在持续压力下逐步降低分辨率。", comment: "")
        }
    }

    var bridgeValue: CrossDeskVideoAdaptationPolicy {
        switch self {
        case .frameRatePriority: return .frameRatePriority
        case .qualityPriority: return .qualityPriority
        case .balanced: return .balanced
        }
    }

    static var saved: VideoAdaptationPolicy {
        guard let rawValue = UserDefaults.standard.string(forKey: defaultsKey),
              let policy = VideoAdaptationPolicy(rawValue: rawValue) else {
            return .qualityPriority
        }
        return policy
    }

    func save() {
        UserDefaults.standard.set(rawValue, forKey: Self.defaultsKey)
    }
}

struct MobileSessionPreferences: Codable {
    struct OrbPlacement: Codable {
        static let margin: CGFloat = 39
        let dockedLeading: Bool
        private let y: CGFloat
        private let verticalFraction: CGFloat?

        init(dockedLeading: Bool, y: CGFloat, height: CGFloat) {
            self.dockedLeading = dockedLeading
            self.y = y
            let travel = height - 2 * Self.margin
            verticalFraction = travel > 0 ? min(max((y - Self.margin) / travel, 0), 1) : nil
        }

        func centerY(in height: CGFloat) -> CGFloat {
            // Older profiles saved only the absolute center.
            guard let verticalFraction else { return y }
            return Self.margin + verticalFraction * max(0, height - 2 * Self.margin)
        }
    }

    private static let orbPlacementKey = "crossdesk.mobile.status-orb-placement"
    private static let mouseBarCenterKey = "crossdesk.mobile.manual-mouse-bar-center"

    var mouseControlMode = MouseControlMode.relative
    var virtualMouseVisible = true
    // Keep older device profiles decodable and their game overlay clear.
    private var storedGameMouseVisible: Bool?
    var gameMouseVisible: Bool {
        get { storedGameMouseVisible ?? false }
        set { storedGameMouseVisible = newValue }
    }
    // Older profiles have no placement and use the default control positions.
    var statusOrbPlacement: OrbPlacement?
    private var storedAudioEnabled: Bool?
    var audioEnabled: Bool {
        get { storedAudioEnabled ?? true }
        set { storedAudioEnabled = newValue }
    }
    private var storedClipboardSync: Bool?
    var clipboardSync: Bool {
        get { storedClipboardSync ?? true }
        set { storedClipboardSync = newValue }
    }
    var manualMouseBarCenter: CGPoint?
    private var storedFixedMousePointer: Bool?
    private var storedMouseBarFollowsPointer: Bool?
    var fixedMousePointer: Bool {
        get { storedFixedMousePointer ?? false }
        set {
            storedFixedMousePointer = newValue
            storedMouseBarFollowsPointer = false
        }
    }
    var mouseBarFollowsPointer: Bool {
        get { !fixedMousePointer && storedMouseBarFollowsPointer == true }
        set {
            storedMouseBarFollowsPointer = newValue
            if newValue { storedFixedMousePointer = false }
        }
    }
    private var storedInvertWheel: Bool?
    var invertWheel: Bool {
        get { storedInvertWheel ?? false }
        set { storedInvertWheel = newValue }
    }
    private var storedSwapCtrlAndCommand: Bool?
    var swapCtrlAndCommand: Bool {
        get { storedSwapCtrlAndCommand ?? false }
        set { storedSwapCtrlAndCommand = newValue }
    }
    // Keep the Windows/Linux shortcut preference from silently changing Mac sessions.
    private var storedSwapMacCtrlCmd: Bool?
    var swapMacCtrlCmd: Bool {
        get { storedSwapMacCtrlCmd ?? false }
        set { storedSwapMacCtrlCmd = newValue }
    }
    private static let orientationKey = "crossdesk.mobile.session-orientation"
    private var storedAutoRotate: Bool?
    private var storedOrientation: SessionOrientation?
    var orientation: SessionOrientation {
        get {
            if let storedOrientation { return storedOrientation }
            // Only the original landscape switch explicitly requested landscape.
            if let storedAutoRotate { return storedAutoRotate ? .automatic : .portrait }
            return UserDefaults.standard.bool(forKey: "crossdesk.mobile.auto-landscape") ? .landscapeRight : .automatic
        }
        set {
            storedOrientation = newValue
            storedAutoRotate = (newValue == .automatic)
        }
    }
    @MainActor var autoRotate: Bool {
        get { orientation == .automatic }
        set {
            storedAutoRotate = newValue
            storedOrientation = newValue ? .automatic : .current
        }
    }
    var fixedPicture = false
    var gameMode = false
    var nativeTouch = false
    private var storedAutoKeyboard: Bool?
    var autoKeyboard: Bool {
        get { storedAutoKeyboard ?? false }
        set { storedAutoKeyboard = newValue }
    }
    // Profiles saved while adaptation was automatic omit this key.
    private var videoAdaptationPolicy: VideoAdaptationPolicy?
    var videoPreference: VideoAdaptationPolicy {
        get { videoAdaptationPolicy ?? .qualityPriority }
        set { videoAdaptationPolicy = newValue }
    }
    var savedVideoQuality = -1
    var savedVideoRate = 30
    // Unified Smart Mouse & Control Mode preferences (optional for backward-compatible Codable profiles).
    private var storedControlMode: Int?
    private var storedVirtualMouseStyle: Int?
    private var storedPhysicalMouseMode: Int?
    private var storedGameMouseSpeedPercent: Int?

    /// Unified 3-way control mode: 0 = 屏幕触控, 1 = 鼠标指针, 2 = 游戏键鼠.
    var unifiedControlMode: Int {
        get {
            if let storedControlMode { return min(2, max(0, storedControlMode)) }
            if gameMode { return 2 }
            return mouseControlMode == .relative ? 1 : 0
        }
        set {
            let clamped = min(2, max(0, newValue))
            storedControlMode = clamped
            gameMode = (clamped == 2)
            mouseControlMode = (clamped == 1) ? .relative : .absolute
            if clamped != 0 { nativeTouch = false }
        }
    }

    /// Unified Virtual Mouse style: 0 = 自由光标, 1 = 指针居中拖画面.
    var virtualMouseStyle: Int {
        get {
            if let storedVirtualMouseStyle { return storedVirtualMouseStyle == 1 ? 1 : 0 }
            return fixedMousePointer ? 1 : 0
        }
        set {
            let clamped = (newValue == 1) ? 1 : 0
            storedVirtualMouseStyle = clamped
            storedFixedMousePointer = (clamped == 1)
            storedMouseBarFollowsPointer = false
            fixedPicture = false
        }
    }

    /// Unified Smart Mouse mode for external physical mice: 0 = 智能鼠标, 1 = 主控端, 2 = 被控端.
    var physicalMouseMode: Int {
        get { min(2, max(0, storedPhysicalMouseMode ?? 0)) }
        set { storedPhysicalMouseMode = min(2, max(0, newValue)) }
    }

    /// Relative game mouse speed percentage (20...300, default 100).
    var gameMouseSpeedPercent: Int {
        get { min(300, max(20, storedGameMouseSpeedPercent ?? 100)) }
        set { storedGameMouseSpeedPercent = min(300, max(20, newValue)) }
    }

    static var global: Self {
        let defaults = UserDefaults.standard
        let decoder = JSONDecoder()
        let orbPlacement = defaults.data(forKey: orbPlacementKey).flatMap {
            try? decoder.decode(OrbPlacement.self, from: $0)
        }
        let mouseBarCenter = defaults.data(forKey: mouseBarCenterKey).flatMap {
            try? decoder.decode(CGPoint.self, from: $0)
        }
        let rate = defaults.integer(forKey: "crossdesk.mobile.video-frame-rate")
        let legacyGameMode = defaults.bool(forKey: "crossdesk.mobile.game-mode")
        let resolvedControlMode: Int
        if let saved = defaults.object(forKey: "crossdesk.mobile.control-mode") as? Int {
            resolvedControlMode = min(2, max(0, saved))
        } else if legacyGameMode {
            resolvedControlMode = 2
        } else if defaults.string(forKey: "crossdesk.mobile.mouse-control-mode") != nil {
            resolvedControlMode = (MouseControlMode.saved == .relative) ? 1 : 0
        } else {
            resolvedControlMode = 0
        }
        let legacyFixedPtr = defaults.bool(forKey: "crossdesk.mobile.fixed-mouse-pointer")
        let resolvedVmStyle: Int
        if let saved = defaults.object(forKey: "crossdesk.mobile.virtual-mouse-style") as? Int {
            resolvedVmStyle = (saved == 1) ? 1 : 0
        } else {
            resolvedVmStyle = legacyFixedPtr ? 1 : 0
        }
        let resolvedPhysMode = min(2, max(0, defaults.object(forKey: "crossdesk.mobile.physical-mouse-mode") as? Int ?? 0))
        let resolvedSpeed = min(300, max(20, defaults.object(forKey: "crossdesk.mobile.game-mouse-speed-pct") as? Int ?? 100))
        return Self(mouseControlMode: .saved,
                    virtualMouseVisible: defaults.object(forKey: "crossdesk.mobile.virtual-mouse-visible") as? Bool ?? false,
                    storedGameMouseVisible: defaults.bool(forKey: "crossdesk.mobile.game-mouse-visible"),
                    statusOrbPlacement: orbPlacement,
                    storedAudioEnabled: defaults.object(forKey: "crossdesk.mobile.audio-enabled") as? Bool,
                    storedClipboardSync: defaults.object(forKey: "crossdesk.mobile.clipboard-sync") as? Bool,
                    manualMouseBarCenter: mouseBarCenter,
                    storedFixedMousePointer: legacyFixedPtr,
                    storedMouseBarFollowsPointer: defaults.bool(forKey: "crossdesk.mobile.mouse-bar-follows-pointer"),
                    storedInvertWheel: defaults.bool(forKey: "crossdesk.mobile.invert-wheel"),
                    storedSwapCtrlAndCommand: defaults.bool(forKey: "crossdesk.mobile.swap-ctrl-command"),
                    storedSwapMacCtrlCmd: defaults.bool(forKey: "crossdesk.mobile.swap-mac-ctrl-cmd"),
                    storedAutoRotate: defaults.object(forKey: "crossdesk.mobile.auto-rotate") as? Bool,
                    storedOrientation: defaults.string(forKey: orientationKey).flatMap(SessionOrientation.init(rawValue:)),
                    fixedPicture: defaults.bool(forKey: "crossdesk.mobile.fixed-picture"),
                    gameMode: legacyGameMode,
                    nativeTouch: defaults.bool(forKey: "crossdesk.mobile.native-touch"),
                    storedAutoKeyboard: defaults.bool(forKey: "crossdesk.mobile.auto-keyboard"),
                    videoAdaptationPolicy: .saved,
                    savedVideoQuality: defaults.object(forKey: "crossdesk.mobile.video-quality") as? Int ?? -1,
                    savedVideoRate: RemoteVideoSettings.frameRates.contains(rate) ? rate : 30,
                    storedControlMode: resolvedControlMode,
                    storedVirtualMouseStyle: resolvedVmStyle,
                    storedPhysicalMouseMode: resolvedPhysMode,
                    storedGameMouseSpeedPercent: resolvedSpeed)
    }

    func saveGlobal() {
        let defaults = UserDefaults.standard
        let encoder = JSONEncoder()
        mouseControlMode.save()
        videoPreference.save()
        defaults.set(virtualMouseVisible, forKey: "crossdesk.mobile.virtual-mouse-visible")
        defaults.set(gameMouseVisible, forKey: "crossdesk.mobile.game-mouse-visible")
        defaults.set(statusOrbPlacement.flatMap { try? encoder.encode($0) }, forKey: Self.orbPlacementKey)
        defaults.set(audioEnabled, forKey: "crossdesk.mobile.audio-enabled")
        defaults.set(clipboardSync, forKey: "crossdesk.mobile.clipboard-sync")
        defaults.set(manualMouseBarCenter.flatMap { try? encoder.encode($0) }, forKey: Self.mouseBarCenterKey)
        defaults.set(fixedMousePointer, forKey: "crossdesk.mobile.fixed-mouse-pointer")
        defaults.set(mouseBarFollowsPointer, forKey: "crossdesk.mobile.mouse-bar-follows-pointer")
        defaults.set(invertWheel, forKey: "crossdesk.mobile.invert-wheel")
        defaults.set(swapCtrlAndCommand, forKey: "crossdesk.mobile.swap-ctrl-command")
        defaults.set(swapMacCtrlCmd, forKey: "crossdesk.mobile.swap-mac-ctrl-cmd")
        defaults.set(orientation == .automatic, forKey: "crossdesk.mobile.auto-rotate")
        defaults.set(orientation.rawValue, forKey: Self.orientationKey)
        defaults.set(fixedPicture, forKey: "crossdesk.mobile.fixed-picture")
        defaults.set(gameMode, forKey: "crossdesk.mobile.game-mode")
        defaults.set(nativeTouch, forKey: "crossdesk.mobile.native-touch")
        defaults.set(autoKeyboard, forKey: "crossdesk.mobile.auto-keyboard")
        defaults.set(savedVideoQuality, forKey: "crossdesk.mobile.video-quality")
        defaults.set(savedVideoRate, forKey: "crossdesk.mobile.video-frame-rate")
        defaults.set(unifiedControlMode, forKey: "crossdesk.mobile.control-mode")
        defaults.set(virtualMouseStyle, forKey: "crossdesk.mobile.virtual-mouse-style")
        defaults.set(physicalMouseMode, forKey: "crossdesk.mobile.physical-mouse-mode")
        defaults.set(gameMouseSpeedPercent, forKey: "crossdesk.mobile.game-mouse-speed-pct")
    }
}

struct RemoteVideoFrame {
    let pixelBuffer: CVPixelBuffer
    let encodedSize: CGSize
    let id: UInt64
    let captureUptime: TimeInterval

    // As on desktop, allow scaled NV12 frames but ignore black display handovers.
    func showsResolution(_ target: RemoteDisplayResolution) -> Bool {
        let width = Int(encodedSize.width), height = Int(encodedSize.height)
        guard width > 0, height > 0,
              abs(width * target.height - height * target.width) <= 2 * max(target.width, target.height),
              CVPixelBufferGetPlaneCount(pixelBuffer) > 0,
              CVPixelBufferLockBaseAddress(pixelBuffer, .readOnly) == kCVReturnSuccess else { return false }
        defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, .readOnly) }
        guard let luma = CVPixelBufferGetBaseAddressOfPlane(pixelBuffer, 0) else { return false }
        let rowBytes = CVPixelBufferGetBytesPerRowOfPlane(pixelBuffer, 0)
        let w = CVPixelBufferGetWidthOfPlane(pixelBuffer, 0), h = CVPixelBufferGetHeightOfPlane(pixelBuffer, 0)
        for y in stride(from: 1, to: 32, by: 2) {
            let row = luma.advanced(by: (y * h / 32) * rowBytes)
            for x in stride(from: 1, to: 48, by: 2) {
                if row.load(fromByteOffset: x * w / 48, as: UInt8.self) > 24 { return true }
            }
        }
        return false
    }
}

struct UuFileTransferRecord: Identifiable, Equatable {
    let id: UUID
    var name: String
    var progress: Double
    var sending: Bool
    var failed: Bool
    var completedURL: URL?
    var updatedAt: Date
}

/// Only the native video view observes individual foreground frames.
final class RemoteVideoFrames: ObservableObject {
    @Published fileprivate(set) var latest: RemoteVideoFrame?
}

private enum RecentConnectionStore {
    private static let thumbnails = ThumbnailFileStore(directory:
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("RecentConnectionThumbnails", isDirectory: true))
    private static let context = CIContext(options: [.cacheIntermediates: false])

    static func thumbnailURL(fileName: String) -> URL {
        thumbnails.url(for: fileName)
    }

    static func captureThumbnail(from pixelBuffer: CVPixelBuffer, name: String,
                                 completion: @escaping (String?) -> Void) {
        thumbnails.save(fileName: name, makeData: {
            let image = CIImage(cvPixelBuffer: pixelBuffer)
            let targetSize = CGSize(width: 640, height: 360)
            guard image.extent.width > 0, image.extent.height > 0 else { return nil }
            // Scale before materializing a bitmap to avoid a full-size frame copy.
            let scale = max(targetSize.width / image.extent.width,
                            targetSize.height / image.extent.height)
            let scaled = image.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
            let cropRect = CGRect(x: scaled.extent.midX - targetSize.width / 2,
                                  y: scaled.extent.midY - targetSize.height / 2,
                                  width: targetSize.width, height: targetSize.height).integral
            guard let thumbnailImage = context.createCGImage(scaled.cropped(to: cropRect),
                                                              from: cropRect) else { return nil }
            return UIImage(cgImage: thumbnailImage).jpegData(compressionQuality: 0.78)
        }) { name in
            DispatchQueue.main.async { completion(name) }
        }
    }

    static func removeLegacyThumbnails() {
        thumbnails.removeLegacyFiles()
    }

    static func removeThumbnail(named name: String) {
        thumbnails.remove(fileName: name)
    }

    static func removeAllThumbnails(completion: @escaping (Bool) -> Void) {
        thumbnails.removeAll { success in
            DispatchQueue.main.async { completion(success) }
        }
    }

}

private enum ConnectionCredentialStore {
    private static let service = "cn.crossdesk.mobile.saved-password"

    static func password(for account: String) throws -> String? {
        var attributes = query(for: account)
        attributes[kSecReturnData as String] = true
        attributes[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(attributes as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data,
              let value = String(data: data, encoding: .utf8) else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
        return value
    }

    private static func query(for account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: account]
    }

    @discardableResult
    static func save(password: String, for account: String) -> Bool {
        let query = query(for: account)
        let value = [kSecValueData as String: Data(password.utf8)]
        let status = SecItemUpdate(query as CFDictionary, value as CFDictionary)
        if status != errSecItemNotFound { return status == errSecSuccess }
        var attributes = query.merging(value) { _, new in new }
        attributes[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(attributes as CFDictionary, nil) == errSecSuccess
    }

    @discardableResult
    static func removePassword(for account: String) -> Bool {
        let status = SecItemDelete(query(for: account) as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

}

private final class RemoteAudioPlayer {
    let queue = DispatchQueue(label: "cn.crossdesk.mobile.audio", qos: .userInitiated)
    private let player = AVAudioPlayerNode()
    private var engine: AVAudioEngine?
    // Older iOS mixers require a Float32 player connection.
    private let format = AVAudioFormat(standardFormatWithSampleRate: 48_000, channels: 2)!
    private let prebufferFrames: AVAudioFrameCount = 1_920 // 40 ms
    private let maxBufferedFrames: AVAudioFrameCount = 9_600 // 200 ms
    private var enabled = false
    private var queuedFrames: AVAudioFrameCount = 0
    private var generation: UInt64 = 0

    func setEnabled(_ value: Bool) {
        queue.async {
            guard self.enabled != value else { return }
            self.enabled = value
            if value {
                self.startEngineIfNeeded()
            } else {
                self.resetPlayout()
                self.engine?.stop()
            }
        }
    }

    func endSession() {
        queue.async {
            self.enabled = false
            self.resetPlayout()
            self.engine?.stop()
            try? AVAudioSession.sharedInstance().setActive(false, options: [.notifyOthersOnDeactivation])
        }
    }

    // The bridge delivers owned PCM on the same queue as all playback controls.
    func enqueue(_ data: Data, receivedAt: TimeInterval) {
        let bytesPerFrame = Int(format.channelCount) * MemoryLayout<Int16>.size
        guard enabled, !data.isEmpty, data.count.isMultiple(of: bytesPerFrame),
              let frames = AVAudioFrameCount(exactly: data.count / bytesPerFrame),
              frames <= maxBufferedFrames else { return }
        startEngineIfNeeded()
        // Activation or a route change may have held up this queue.
        guard engine?.isRunning == true,
              ProcessInfo.processInfo.systemUptime - receivedAt < Double(maxBufferedFrames) / format.sampleRate,
              let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: frames),
              let samples = buffer.floatChannelData else { return }
        if queuedFrames + frames > maxBufferedFrames { resetPlayout() }
        buffer.frameLength = frames
        data.withUnsafeBytes { bytes in
            for index in 0..<Int(frames) {
                let offset = index * bytesPerFrame
                let left = bytes.loadUnaligned(fromByteOffset: offset, as: Int16.self)
                let right = bytes.loadUnaligned(fromByteOffset: offset + MemoryLayout<Int16>.size, as: Int16.self)
                samples[0][index] = Float(left) / 32_768.0
                samples[1][index] = Float(right) / 32_768.0
            }
        }

        let current = generation
        let wasEmpty = queuedFrames == 0
        queuedFrames += frames
        player.scheduleBuffer(buffer, completionCallbackType: .dataRendered) { [weak self] _ in
            guard let self else { return }
            self.queue.async {
                // stop() can also complete buffers from an earlier playback run.
                guard self.generation == current else { return }
                self.queuedFrames -= frames
                if self.queuedFrames == 0 { self.resetPlayout() }
            }
        }
        if !player.isPlaying && queuedFrames >= prebufferFrames {
            player.play()
        } else if wasEmpty && frames < prebufferFrames {
            // A short sound may end before it fills the prebuffer.
            queue.asyncAfter(deadline: .now() + Double(prebufferFrames) / format.sampleRate) { [weak self] in
                guard let self, self.generation == current, self.engine?.isRunning == true,
                      !self.player.isPlaying else { return }
                self.player.play()
            }
        }
    }

    private func resetPlayout() {
        generation &+= 1
        if queuedFrames > 0 || player.isPlaying { player.stop() }
        queuedFrames = 0
    }

    private func startEngineIfNeeded() {
        if engine?.isRunning == true { return }
        if queuedFrames > 0 { resetPlayout() }
        do {
            guard CrossDeskRTCBridge.activatePlaybackAudio() else { return }
            if engine == nil {
                let graph = AVAudioEngine()
                graph.attach(player)
                graph.connect(player, to: graph.mainMixerNode, format: format)
                engine = graph
            }
            try engine?.start()
        } catch {
            // Retry on the next PCM packet when the output route is available.
        }
    }
}

struct SignalServerConfiguration: Equatable {
    let host: String
    let signalPort: Int

    var historyEndpoint: String { CrossDeskRTCBridge.historyEndpoint(host, port: signalPort) }
    var history: ConnectionHistory { ConnectionHistory(endpoint: historyEndpoint) }

    static let official = Self(host: "api.crossdesk.cn", signalPort: 9099)
    private static let customServerKey = "crossdesk.mobile.custom-signal-server"

    static func loadCustom() -> Self? {
        guard let saved = UserDefaults.standard.dictionary(forKey: customServerKey),
              let host = (saved["host"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !host.isEmpty,
              let port = saved["port"] as? Int, (1...65535).contains(port) else { return nil }
        return Self(host: host, signalPort: port)
    }

    static func saveCustom(_ server: Self?) {
        if let server {
            UserDefaults.standard.set(["host": server.host, "port": server.signalPort], forKey: customServerKey)
        } else {
            UserDefaults.standard.removeObject(forKey: customServerKey)
        }
    }
}

struct HardwareKeyMapping: Decodable {
    let profile: String
    let sources, targets: [String]
    let selected, typing, shortcuts: [Int]
    var preset: Int

    static func load(_ profile: String, mac: Bool, swap: Bool = false,
                     op: String = "", index: Int = -1, row: Int = -1) -> HardwareKeyMapping? {
        let request: [String: Any] = ["profile": profile, "mac": mac, "swap": swap,
                                      "op": op, "index": index, "row": row]
        guard let data = try? JSONSerialization.data(withJSONObject: request) else { return nil }
        let result = CrossDeskRTCBridge.keyboardMapping(String(decoding: data, as: UTF8.self))
        return try? JSONDecoder().decode(Self.self, from: Data(result.utf8))
    }
}

final class RemoteSessionModel: NSObject, ObservableObject, CrossDeskRTCBridgeDelegate {
    private let privacyPreferences = PrivacyPreferences()
    @Published private(set) var hasNetworkConsent = PrivacyPreferences().hasNetworkConsent
    @Published private var privacyNotice = PrivacyNoticeState(
        hasNetworkConsent: PrivacyPreferences().hasNetworkConsent
    )
    @Published private(set) var savesConnectionThumbnails = PrivacyPreferences().savesThumbnails
    @Published private(set) var thumbnailCleanupInProgress = false
    @Published private(set) var thumbnailCleanupError: String?
    private var thumbnailGeneration = UUID()

    private static let sessionProxyKey = "crossdesk.mobile.proxy-remote-session"
    @Published private(set) var proxyRemoteSession = UserDefaults.standard.bool(forKey: RemoteSessionModel.sessionProxyKey)
    private static let proxyKey = "crossdesk.mobile.signaling-proxy"
    @Published private(set) var signalingProxy = UserDefaults.standard.string(forKey: RemoteSessionModel.proxyKey) ?? ""
    @Published private(set) var customServer = SignalServerConfiguration.loadCustom()
    @Published private(set) var savedServers = SavedSignalServer.loadAll(migrating: SignalServerConfiguration.loadCustom())
    @Published var clipboardShareBanner: RemoteSharePayload?
    @Published var pendingImportShareSheetPayload: RemoteSharePayload?
    @Published var showManualImportShareSheet = false
    @Published var showShareQrScanner = false

    struct ShareDeviceRequest: Identifiable {
        let id: String
        let name: String
        let savedPassword: String?
    }
    @Published var activeShareDeviceRequest: ShareDeviceRequest?

    private var lastSelfSharedToken = ""
    private var lastDismissedShareToken = ""
    private var pendingShareConnect: RemoteSharePayload?
    private var hasPendingTempServerRestore = false
    private var tempServerRestoreTarget: SignalServerConfiguration?
    @Published private(set) var preferences = MobileSessionPreferences.global
    private var activeProfileKey: String?

    func profileKey(for remote: String) -> String? {
        remote.isEmpty ? nil : "crossdesk.mobile.session-profile." + history.account(for: remote)
    }

    func devicePreferences(for key: String?) -> MobileSessionPreferences? {
        guard let key, let data = UserDefaults.standard.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(MobileSessionPreferences.self, from: data)
    }

    func savePreferences(_ value: MobileSessionPreferences, for key: String?) {
        if let key {
            guard let data = try? JSONEncoder().encode(value) else { return }
            UserDefaults.standard.set(data, forKey: key)
        } else {
            value.saveGlobal()
        }
        if key == activeProfileKey {
            if sessionVisible && value.orientation != preferences.orientation {
                AppOrientation.setSessionOrientation(value.orientation)
            }
            preferences = value
        } else { objectWillChange.send() }
    }

    func removeDevicePreferences(for key: String) {
        UserDefaults.standard.removeObject(forKey: key)
        objectWillChange.send()
    }

    func editSessionPreferences(_ update: (inout MobileSessionPreferences) -> Void) {
        var value = preferences
        update(&value)
        savePreferences(value, for: activeProfileKey)
    }
    var recommendedVideoQuality: Int {
        let size = UIScreen.main.nativeBounds.size
        return RemoteVideoSettings.recommendation(longEdge: max(size.width, size.height))
    }
    @Published var forceRelay = UserDefaults.standard.bool(forKey: "forceRelay") {
        didSet { UserDefaults.standard.set(forceRelay, forKey: "forceRelay") }
    }
    @Published private(set) var videoSettings = RemoteVideoSettingsState()
    @Published private(set) var displayResolutions = RemoteDisplayResolutionState()
    private var _privacyScreen = RemotePrivacyScreen()
    var privacyScreen: RemotePrivacyScreen {
        get { _privacyScreen }
        set {
            let old = _privacyScreen
            _privacyScreen = newValue
            let warning = _privacyScreen.sessionWarning(at: privacyClock)
            let warningChanged = (warning != lastPrivacyWarning)
            if warningChanged {
                lastPrivacyWarning = warning
                visiblePrivacyWarning = warning
            }
            let visuallyChanged = warningChanged
                || old.active != newValue.active
                || old.pending != newValue.pending
                || old.unlockNotice != newValue.unlockNotice
                || old.desktopAvailable != newValue.desktopAvailable
                || old.snapshot?.supported != newValue.snapshot?.supported
                || old.snapshot?.state != newValue.snapshot?.state
                || old.snapshot?.reason != newValue.snapshot?.reason
            if visuallyChanged {
                objectWillChange.send()
            }
            syncPrivacyTimerState()
        }
    }
    private var lastPrivacyWarning = ""
    @Published private(set) var visiblePrivacyWarning = ""
    private(set) var privacyClock = ProcessInfo.processInfo.systemUptime
    private var privacyTimer: Timer?
    @Published var remoteID = ""
    @Published var password = ""
    @Published private(set) var signalStatus = NSLocalizedString("等待隐私授权", comment: "")
    @Published private(set) var connectionStatus = NSLocalizedString("未连接", comment: "")
    @Published private(set) var localIdentity = ""
    @Published private(set) var identityStorageWarning: String?
    @Published private(set) var isConnecting = false
    /// Bridges the 3.5s headless P2P terminal capability probe after WebRTC connects so the
    /// connecting HUD stays visible instead of flickering away before the terminal opens.
    @Published private(set) var isProbingTerminalOnly = false
    var isEstablishingConnection: Bool { isConnecting || isProbingTerminalOnly }
    @Published private(set) var isConnected = false {
        didSet {
            transfers.pauseSending(!isConnected || viewOnly)
            if oldValue && !isConnected {
                updateClipboardSync()
                cancelWindowsUnlock()
                stopMicrophone()
                audioPlayer.setEnabled(false)
            }
        }
    }
    var onP2pConnectionDropped: ((String, String) -> Void)?
    @Published private(set) var sessionVisible = false
    var canStartConnection: Bool { !isConnecting && !isConnected && !sessionVisible }
    let videoFrames = RemoteVideoFrames()
    struct RemoteCursorStateSnapshot: Equatable {
        var visible: Bool = true
        var renderMode: Int = 0
        var hiddenReason: Int = 0
        var positionUpdate: Bool = false
        var positionValid: Bool = false
        var x: Float = 0.5
        var y: Float = 0.5
        var displayIndex: Int = -1
        var revision: UInt64 = 0
    }

    @Published private(set) var remoteCursorShape = 0
    @Published private(set) var remoteCursorBitmap: RemoteCursorBitmap?
    @Published private(set) var remoteCursorPosition: CGPoint?
    @Published private(set) var remoteCursorPositionRevision: UInt64 = 0
    @Published private(set) var remoteCursorStateSnapshot = RemoteCursorStateSnapshot()
    @Published private(set) var remoteCursorVisualOffset = CGPoint.zero
    private var networkStatistics = RemoteNetworkStatistics()
    private var videoFrameID: UInt64 = 0
    @Published private(set) var displays: [String] = [NSLocalizedString("显示器 1", comment: "")]
    @Published private(set) var displaySizes: [CGSize] = []
    @Published var selectedDisplay = 0
    @Published private(set) var displayFixed = false
    private var captureEpoch = -1
    @Published var connectViewOnly = false
    @Published var viewOnly = false {
        didSet {
            bridge.viewOnly = viewOnly
            scheduleDisplayFollow()
            transfers.pauseSending(viewOnly || !isConnected)
            updateClipboardSync()
            if viewOnly {
                remoteFiles.reset()
                stopMicrophone()
                cancelWindowsUnlock()
            }
        }
    }
    @Published private(set) var lockOnDisconnect: Bool?
    @Published private(set) var otherControllersConnected = false
    @Published private(set) var disconnectLockRequest: UInt32 = 0
    @Published var disconnectLockFailed = false
    private var nextLockRequest: UInt32 = 0
    private var lockDeadline = ContinuousClock.now
    private var lockTimeout: Task<Void, Never>?
    @Published private(set) var supportsMicrophone = false
    @Published private(set) var microphoneRequest: UInt32 = 0
    @Published private(set) var microphoneSharing = false
    private var nextMicrophoneRequest: UInt32 = 0
    private var microphoneRestorePending = false
    @Published private(set) var clipboardStatus = ""
    @Published private(set) var receivedClipboard = ""
    @Published private(set) var clipboardSyncEnabled = false
    private var clipboardChange = 0
    private static let remoteClipboardType = "com.chunkdash.crossdesk.remote-clipboard"
    @Published private(set) var keyboardInputStatus = ""
    var nativeTouchEnabled: Bool { !viewOnly && supportsNativeTouch && preferences.nativeTouch }
    @Published private(set) var supportsNativePen = false
    @Published private(set) var supportsNativeTouch = false
    @Published private(set) var supportsRelativeMouse = false
    @Published private(set) var supportsCursorCaptureControl = false
    @Published private(set) var supportsTextInput = false
    @Published private(set) var prefersImeKeys = false
    @Published private(set) var supportsFileBrowser = false
    @Published private(set) var supportsPreciseWheel = false
    @Published private(set) var supportsRemoteTerminal = false
    /// When true, the P2P tunnel stays headless (no video screen / audio / landscape lock) for direct terminal use.
    @Published private(set) var terminalOnly = false
    var currentRemoteID: String { activeRemoteID.isEmpty ? remoteID : activeRemoteID }
    var onReceiveTerminalFrame: ((Data) -> Void)?
    /// Fired when a headless terminal-only P2P connection confirms remote terminal support.
    var onTerminalOnlyReady: ((String, String) -> Void)?
    /// Fired when a headless terminal-only P2P attempt fails, is offline, or host does not support remote terminal.
    /// Return true if handled (e.g. seamlessly fell back to SSH) to suppress the desktop error alert.
    var onTerminalOnlyFailed: ((String, String) -> Bool)?
    private var terminalOnlyProbeTask: DispatchWorkItem?
    private var terminalOnlyDelivered = false
    @Published private(set) var latestFileBrowserEvent: Data?
    @Published private(set) var fileBrowserEventRevision: UInt64 = 0
    @Published private(set) var fileTransferRecords: [UuFileTransferRecord] = []
    @Published var suppressClipboardToast: Bool = UserDefaults.standard.bool(forKey: "uu.clipboard.no_toast") {
        didSet { UserDefaults.standard.set(suppressClipboardToast, forKey: "uu.clipboard.no_toast") }
    }
    @Published var latestClipboardToast: String?
    @Published private(set) var controlStatus = ""
    let transfers: SessionTransfers
    let remoteFiles: RemoteFiles
    @Published private(set) var history = SignalServerConfiguration.official.history
    @Published private(set) var recentConnections: [RecentConnection] = []
    private var activeHistory: ConnectionHistory?
    private var pendingCaptures: [String: UUID] = [:]
    private let thumbnailCache = NSCache<NSString, UIImage>()
    private var thumbnailMissingFiles = Set<String>()
    @Published private(set) var recentConnectionPresence: [String: Bool] = [:]
    @Published private(set) var deviceOfflineAlertVisible = false
    @Published private(set) var connectionFailureMessage: String?
    @Published private(set) var remoteUpdateMessage: String?
    @Published private(set) var remotePlatform: RemoteHostPlatform = .unknown
    @Published private(set) var keyboardProfile = ""
    private(set) var mappedTypingKeys = Set<Int>()
    private(set) var mappedShortcuts = Set<Int>()

    func keyboardMappingKey(device: Bool) -> String {
        let prefix = "crossdesk.keyboard.\(remotePlatform.rawValue)"
        return device ? prefix + "/" + history.account(for: activeRemoteID) : prefix
    }

    func reloadKeyboardMapping() {
        let defaults = UserDefaults.standard
        let profile = defaults.string(forKey: keyboardMappingKey(device: true))
            ?? defaults.string(forKey: keyboardMappingKey(device: false)) ?? ""
        guard keyboardProfile != profile else { return }
        let mapping = HardwareKeyMapping.load(profile, mac: remotePlatform == .macos)
        mappedTypingKeys = Set(mapping?.typing ?? [])
        mappedShortcuts = Set(mapping?.shortcuts ?? [])
        keyboardProfile = profile
    }

    var canSwapCtrlAndCommand: Bool { remotePlatform == .windows || remotePlatform == .linux || remotePlatform == .macos }
    var swapCtrlAndCommand: Bool {
        remotePlatform == .macos ? preferences.swapMacCtrlCmd : canSwapCtrlAndCommand && preferences.swapCtrlAndCommand
    }

    let bridge: CrossDeskRTCBridge
    private let networkPath = NWPathMonitor()
    let pictureInPicture: RemotePictureInPicture
    let announcements = AnnouncementInbox()
    let appUpdates = AppUpdateChecker()
    private var appIsActive = false
    private var signalingResumePending = false
    private let audioPlayer: RemoteAudioPlayer
    private var activeRemoteID = ""
    private var wakeOffer: WakeProfile?
    private var resolutionPreferenceKey = ""
    private(set) var remoteAppVersion = ""
    private var remoteHostInfoReceived = false
    private var remoteVersionCheckAttempted = false
    private var remoteVersionCheckGeneration = UUID()
    private var remoteVersionCheckTask: URLSessionDataTask?
    private static let remoteUpdateNotice = NSLocalizedString("被控端版本过低，请升级到最新版本。", comment: "")
    private var pendingRememberPassword = false
    private var expectedHostKey = ""
    private var verifiedHostKey = ""
    private var usingSavedCredential = false
    struct HostKeyChange: Equatable {
        let target: String
        let expected: String
        let observed: String
    }
    @Published var hostKeyChange: HostKeyChange?
    struct ConnectionPasswordPrompt: Equatable {
        let target: String
        let expectedKey: String
    }
    @Published var requestedPasswordPrompt: ConnectionPasswordPrompt?
    @Published var rejectedPasswordPrompt: ConnectionPasswordPrompt?
    private var connectionRecorded = false
    private var shouldCaptureThumbnail = false
    private var activeDisplayName = ""
    private var remoteServiceAvailable = false
    private var videoWasBackgrounded = false
    private var videoRecoveryTask: Task<Void, Never>?
    private var videoSettingsTimeoutTask: Task<Void, Never>?
    private var displayResolutionTimeoutTask: Task<Void, Never>?
    @Published private var resizeNotice: RemoteDisplayResolutionRequest?
    private var resizeFrameTask: Task<Void, Never>?
    private var resizeFrame: RemoteVideoFrame?
    var adjustingResolution: Bool { isConnected && !viewOnly && resizeNotice != nil }
    private var displayFollowTask: Task<Void, Never>?
    private var displayViewport: RemoteDisplayResolution?
    private var pendingPresenceRemoteID: String?
    private var presenceProbeGeneration: UInt64 = 0
    @Published private(set) var signalConnected = false
    @Published private(set) var signalHasError = false
    private var presenceIsForeground = false
    private var awaitingPresenceSnapshot = true
    private var presenceUpdatedAt: [String: ContinuousClock.Instant] = [:]
    private var lastPresenceRefreshAt: ContinuousClock.Instant?
    private var presenceTimer: Timer?
    private let presenceClock = ContinuousClock()
    private static let presenceRefreshInterval: Duration = .seconds(30)
    private static let presenceMaxAge: Duration = .seconds(60)

    private var bridgeConfiguration: SignalServerConfiguration?

    var hasVideoFrame: Bool { videoFrames.latest != nil }
    var frameSize: CGSize { videoFrames.latest?.encodedSize ?? .zero }

    private func setVideoFrame(_ frame: RemoteVideoFrame?) {
        // The rest of the session UI only depends on availability and geometry.
        if videoFrames.latest?.encodedSize != frame?.encodedSize {
            objectWillChange.send()
        }
        if !hasVideoFrame && frame != nil { scheduleDisplayFollow() }
        if frame == nil { resizeFrame = nil }
        videoFrames.latest = frame
    }

    var displayGeometrySize: CGSize {
        guard displaySizes.indices.contains(selectedDisplay) else {
            return frameSize
        }
        let size = displaySizes[selectedDisplay]
        return size.width > 0 && size.height > 0 ? size : frameSize
    }

    override init() {
        let player = RemoteAudioPlayer()
        audioPlayer = player
        pictureInPicture = RemotePictureInPicture(audioQueue: player.queue)
        let rtc = CrossDeskRTCBridge(audioQueue: player.queue, audioHandler: player.enqueue)
        bridge = rtc
        remoteFiles = RemoteFiles { [weak rtc] request in rtc?.browseFiles(request) }
        transfers = SessionTransfers { [weak rtc] url in rtc?.sendFile(at: url) ?? 0 }
        super.init()
        history = (customServer ?? .official).history
        history.adoptLegacyHistory()
        recentConnections = history.load()
        RecentConnectionStore.removeLegacyThumbnails()
        bridge.delegate = self
        networkPath.pathUpdateHandler = { [weak self] path in
            guard path.status == .satisfied else { return }
            DispatchQueue.main.async { [weak self] in
                self?.verifySignalingIfReachable()
            }
        }
        networkPath.start(queue: DispatchQueue(label: "crossdesk.signaling.path"))
        pictureInPicture.requestFrame = { [weak self] in
            guard let self, self.isConnected else { return }
            self.bridge.requestKeyFrame()
        }
        pictureInPicture.restoreInterface = { [weak self] in
            guard let self, self.isConnected else { return false }
            self.sessionVisible = true
            return true
        }
        pictureInPicture.playbackChanged = { [weak self] playing in
            self?.updateAudioPlayback(playing: playing)
        }
        // PiP may finish closing after the foreground notification.
        pictureInPicture.didStop = { [weak self] in self?.resumeClipboardSync() }
        pictureInPicture.failed = { [weak self] in
            self?.resumeClipboardSync()
            self?.controlStatus = NSLocalizedString("画中画未能开启，请保持应用在前台后重试。", comment: "")
        }
        announcements.send = { [weak bridge] data, requestID in
            bridge?.sendAnnouncementRequest(data, requestID: requestID)
        }
        if !savesConnectionThumbnails { clearConnectionThumbnails() }
        if hasNetworkConsent { configureBridge() }
    }

    deinit {
        networkPath.cancel()
        privacyTimer?.invalidate()
        presenceTimer?.invalidate()
        remoteVersionCheckTask?.cancel()
    }

    var privacyNoticeVisible: Bool { privacyNotice.isVisible }

    private func verifySignalingIfReachable() {
        guard appIsActive, hasNetworkConsent, networkPath.currentPath.status == .satisfied else { return }
        bridge.verifySignaling(afterBackground: signalingResumePending)
        signalingResumePending = false
    }

    func applicationDidBecomeActive() {
        privacyClock = ProcessInfo.processInfo.systemUptime
        privacyScreen.tick(at: privacyClock)
        appIsActive = true
        verifySignalingIfReachable()
        AppOrientation.resume()
        pictureInPicture.didBecomeActive()
        scheduleDisplayFollow()
        appUpdates.setEnabled(hasNetworkConsent)
        privacyNotice.didBecomeActive(hasNetworkConsent: hasNetworkConsent)
        refreshRecentConnectionPresenceAfterForeground()
        refreshAnnouncements()
        resumeVideoAfterForeground()
        resumeClipboardSync()
        checkClipboardForShareLink()
    }

    func applicationDidEnterBackground() {
        appIsActive = false
        cancelWindowsUnlock()
        stopMicrophone()
        signalingResumePending = hasNetworkConsent
        appUpdates.setEnabled(false)
        privacyNotice.didEnterBackground()
        suspendVideoForBackground()
        suspendPresenceMonitoring()
    }

    func showPrivacyNotice() {
        privacyNotice.show()
    }

    func dismissPrivacyNotice() {
        privacyNotice.dismiss()
    }

    func acceptNetworkConsent() {
        privacyPreferences.setNetworkConsent(true)
        hasNetworkConsent = true
        appUpdates.setEnabled(appIsActive)
        privacyNotice.dismiss()
        configureBridge()
    }

    func declineNetworkConsent() {
        revokeNetworkConsent()
        privacyNotice.dismiss()
    }

    func revokeNetworkConsent() {
        privacyPreferences.setNetworkConsent(false)
        hasNetworkConsent = false
        signalingResumePending = false
        appUpdates.setEnabled(false)
        signalConnected = false
        stopPresenceMonitoring()
        invalidatePresence()
        resetConnection()
        // disconnect() only closes the remote session. Consent withdrawal must
        // also destroy the persistent signaling peer and its reconnect loop.
        bridge.stopNetworking()
        announcements.reset()
        bridgeConfiguration = nil
        localIdentity = ""
        signalStatus = NSLocalizedString("等待隐私授权", comment: ""); signalHasError = false
        savesConnectionThumbnails = false
        clearConnectionThumbnails()
    }

    func setSavesConnectionThumbnails(_ allowed: Bool) {
        privacyPreferences.setSavesThumbnails(allowed)
        savesConnectionThumbnails = privacyPreferences.savesThumbnails
        if !savesConnectionThumbnails { clearConnectionThumbnails() }
        // Enabling applies on the next connection, never to a frame captured
        // before the user opted in.
    }

    func clearConnectionThumbnails() {
        thumbnailGeneration = UUID()
        shouldCaptureThumbnail = false
        pendingCaptures.removeAll()
        thumbnailCache.removeAllObjects()
        thumbnailMissingFiles.removeAll()
        ConnectionHistory.clearThumbnailReferences()
        recentConnections = history.load()
        thumbnailCleanupInProgress = true
        thumbnailCleanupError = nil
        let generation = thumbnailGeneration
        RecentConnectionStore.removeAllThumbnails { [weak self] success in
            guard let self, self.thumbnailGeneration == generation else { return }
            self.thumbnailCleanupInProgress = false
            self.thumbnailCleanupError = success
                ? nil
                : NSLocalizedString("部分预览图未能清除，请重试。", comment: "")
        }
    }

    func copyDiagnostics(lastFailure: Bool) {
        let server = customServer ?? .official
        let report = CrossDeskRTCBridge.diagnosticReport(server.host, port: server.signalPort, lastFailure: lastFailure)
        guard !report.isEmpty else { return }
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        UIPasteboard.general.setItems([["public.utf8-plain-text": "CrossDesk \(version) (iOS)\n" + report]], options: [.localOnly: true])
    }

    func setNetworkSettings(server: SignalServerConfiguration?, proxy: String, full: Bool) {
        let enabled = full && !proxy.isEmpty
        let proxyChanged = proxy != signalingProxy || enabled != proxyRemoteSession
        guard server != customServer || proxyChanged else { return }
        SignalServerConfiguration.saveCustom(server)
        customServer = server
        UserDefaults.standard.set(proxy, forKey: Self.proxyKey)
        UserDefaults.standard.set(enabled, forKey: Self.sessionProxyKey)
        proxyRemoteSession = enabled
        signalingProxy = proxy
        let selected = (server ?? .official).history
        if selected != history || proxyChanged {
            if !canStartConnection { resetConnection() }
            if bridgeConfiguration != nil {
                bridge.stopNetworking()
                bridgeConfiguration = nil
            }
        }
        if selected != history {
            activeHistory = nil
            activeRemoteID = ""
            shouldCaptureThumbnail = false
            pendingRememberPassword = false
            password = ""
            remoteID = ""
            history = selected
            recentConnections = selected.load()
            invalidatePresence()
        }
        configureBridge()
    }

    @discardableResult
    func configureBridge() -> Bool {
        guard hasNetworkConsent else {
            signalStatus = NSLocalizedString("等待隐私授权", comment: ""); signalHasError = false
            return false
        }
        let selected = customServer ?? .official
        // Keep the live peer for equivalent spellings of the same endpoint.
        let configuration = bridgeConfiguration.flatMap {
            $0.historyEndpoint == selected.historyEndpoint ? $0 : nil
        } ?? selected
        if bridgeConfiguration != configuration {
            bridgeConfiguration = configuration
            signalConnected = false
            localIdentity = ""
            announcements.reset()
            signalStatus = NSLocalizedString("正在连接信令服务", comment: ""); signalHasError = false
            stopPresenceMonitoring()
            invalidatePresence()
            cancelPendingPresenceConnection()
        } else if signalConnected {
            signalStatus = NSLocalizedString("已连接服务器", comment: ""); signalHasError = false
        }
        bridge.setVideoAdaptationPolicy(preferences.videoPreference.bridgeValue)
        bridge.configure(withSignalHost: configuration.host,
                         signalPort: configuration.signalPort, proxy: signalingProxy, full: proxyRemoteSession)
        return true
    }

    func connectionTarget(_ input: String) -> String? {
        if input.range(of: "^[0-9]{9}$", options: .regularExpression) != nil { return input }
        if let endpoint = CrossDeskRTCBridge.directEndpoint(input) { return endpoint }
        connectionFailureMessage = NSLocalizedString("请输入设备 ID、IP 或域名", comment: "")
        return nil
    }

    func connect(password: String,
                 rememberPassword: Bool,
                 viewOnly: Bool = false,
                 terminalOnly: Bool = false,
                 saved: Bool = false,
                 replacement: String? = nil) {
        guard canStartConnection else { return }
        guard let target = connectionTarget(remoteID.trimmingCharacters(in: .whitespacesAndNewlines)) else { return }
        expectedHostKey = replacement ?? recentConnections.first(where: { $0.id == target })?.boundFingerprint ?? ""
        usingSavedCredential = saved
        verifiedHostKey = ""
        hostKeyChange = nil
        rejectedPasswordPrompt = nil
        self.password = password
        pendingRememberPassword = rememberPassword
        self.viewOnly = terminalOnly ? false : viewOnly
        self.terminalOnly = terminalOnly
        self.terminalOnlyDelivered = false
        self.terminalOnlyProbeTask?.cancel()
        self.terminalOnlyProbeTask = nil
        connect()
    }

    func upgradeTerminalSessionToDesktop() {
        guard isConnected, terminalOnly else { return }
        terminalOnly = false
        terminalOnlyProbeTask?.cancel()
        terminalOnlyProbeTask = nil
        sessionVisible = true
        privacyClock = ProcessInfo.processInfo.systemUptime
        if !hasVideoFrame { scheduleVideoRecovery() }
        pictureInPicture.beginSession()
        updateClipboardSync()
        if videoSettings.requestID == 0 { updateVideoSettings() }
        restoreMicrophoneIfReady()
        updateAudioPlayback()
        AppOrientation.setSessionOrientation(preferences.orientation)
        bridge.requestKeyFrame()
    }

    private func connect() {
        guard hasNetworkConsent else {
            showPrivacyNotice()
            return
        }
        connectionFailureMessage = nil
        guard let identifier = connectionTarget(remoteID.trimmingCharacters(in: .whitespacesAndNewlines)) else { return }
        remoteID = identifier
        guard configureBridge() else {
            connectionStatus = signalStatus
            return
        }
        if !password.isEmpty || identifier.contains(":") || isDeviceOnline(identifier) {
            beginRemoteConnection(identifier)
        } else {
            beginPresenceProbe(identifier)
        }
    }

    private func beginRemoteConnection(_ identifier: String) {
        guard let configuration = bridgeConfiguration else { return }
        AppOrientation.endSession()
        transfers.reset()
        networkStatistics = RemoteNetworkStatistics()
        resetRemoteHostInfo()
        cancelVideoRecovery()
        let key = profileKey(for: identifier)
        let device = devicePreferences(for: key)
        activeProfileKey = device == nil ? nil : key
        preferences = device ?? .global
        bridge.setVideoAdaptationPolicy(preferences.videoPreference.bridgeValue)
        resetVideoSettings()
        cancelPresenceProbe()
        activeHistory = history
        activeRemoteID = identifier
        wakeOffer = nil
        microphoneRestorePending = appIsActive && !viewOnly
        resolutionPreferenceKey = RemoteDisplayResolutionStore.key(host: configuration.host,
            port: configuration.signalPort, remoteID: identifier)
        displayResolutions.following = Set(RemoteDisplayResolutionStore.load(key: resolutionPreferenceKey)
            .filter { $0.follow == true }.map(\.display_key))
        activeDisplayName = ""
        displaySizes = []
        connectionRecorded = false
        shouldCaptureThumbnail = savesConnectionThumbnails
        isConnecting = true
        isConnected = false
        sessionVisible = false
        resetRemoteCursorState()
        connectionStatus = NSLocalizedString("正在准备连接…", comment: "")
        bridge.connect(toRemoteID: identifier, password: password, expectedKey: expectedHostKey, saved: usingSavedCredential,
                       windowsUnlock: pendingRememberPassword && !viewOnly, forceRelay: forceRelay,
                       displayResolutions: viewOnly ? Data() : RemoteDisplayResolutionStore.message(key: resolutionPreferenceKey))
    }

    private func beginPresenceProbe(_ identifier: String) {
        guard hasNetworkConsent, signalConnected, presenceIsForeground else {
            showDeviceOffline()
            return
        }

        presenceProbeGeneration &+= 1
        let generation = presenceProbeGeneration
        pendingPresenceRemoteID = identifier
        isConnecting = true
        isConnected = false
        sessionVisible = false
        connectionStatus = NSLocalizedString("正在确认设备状态…", comment: "")
        requestPresenceProbe(identifier)

        DispatchQueue.main.asyncAfter(deadline: .now() + 5) { [weak self] in
            guard let self,
                  self.presenceProbeGeneration == generation,
                  self.pendingPresenceRemoteID == identifier else {
                return
            }
            self.cancelPresenceProbe()
            self.refreshRecentConnectionPresence()
            self.showDeviceOffline()
        }
    }

    private func cancelPresenceProbe() {
        presenceProbeGeneration &+= 1
        pendingPresenceRemoteID = nil
    }

    private func cancelPendingPresenceConnection() {
        guard pendingPresenceRemoteID != nil else { return }
        cancelPresenceProbe()
        isConnecting = false
        connectionStatus = NSLocalizedString("未连接", comment: "")
    }

    private func requestPresenceProbe(_ identifier: String) {
        guard hasNetworkConsent, signalConnected, presenceIsForeground else { return }
        // Older servers ignore subscribe=false and replace the watched list.
        var identifiers = recentDeviceIDs
        if !identifiers.contains(identifier) { identifiers.append(identifier) }
        bridge.requestPresence(remoteIDs: identifiers, subscribe: false)
    }

    private func showDeviceOffline() {
        let wasTerminalOnly = terminalOnly
        let targetID = activeRemoteID.isEmpty ? remoteID : activeRemoteID
        terminalOnlyProbeTask?.cancel()
        terminalOnlyProbeTask = nil
        terminalOnly = false
        terminalOnlyDelivered = false
        isProbingTerminalOnly = false
        isConnecting = false
        isConnected = false
        sessionVisible = false
        connectionStatus = NSLocalizedString("设备离线", comment: "")
        if !targetID.isEmpty {
            onP2pConnectionDropped?(targetID, NSLocalizedString("主机当前离线", comment: ""))
        }
        if wasTerminalOnly, onTerminalOnlyFailed?(targetID, NSLocalizedString("主机当前离线", comment: "")) == true {
            return
        }
        deviceOfflineAlertVisible = true
    }

    func dismissDeviceOfflineAlert() {
        deviceOfflineAlertVisible = false
    }

    func dismissConnectionFailure() {
        guard connectionFailureMessage != nil else { return }
        connectionFailureMessage = nil
        hostKeyChange = nil
        rejectedPasswordPrompt = nil
    }

    private func finishConnection(withError message: String) {
        // Cleanup may emit Closed. Preserve the terminal reason independently
        // of the progress view and invalidate those callbacks in the bridge.
        let wasTerminalOnly = terminalOnly && !terminalOnlyDelivered
        let targetID = activeRemoteID.isEmpty ? remoteID : activeRemoteID
        let wasConnectedOrTerminal = isConnected || terminalOnly
        let droppedDeviceID = activeRemoteID
        resetConnection()
        if wasConnectedOrTerminal && !droppedDeviceID.isEmpty {
            onP2pConnectionDropped?(droppedDeviceID, message)
        }
        if wasTerminalOnly, onTerminalOnlyFailed?(targetID, message) == true {
            connectionStatus = NSLocalizedString("未连接", comment: "")
            return
        }
        connectionStatus = message
        connectionFailureMessage = message
    }

    func requestDisconnectLock() {
        guard appIsActive, hasNetworkConsent, isConnected, !viewOnly, lockOnDisconnect == false,
              !otherControllersConnected, disconnectLockRequest == 0 else { return }
        nextLockRequest = nextLockRequest == .max ? 1 : nextLockRequest + 1
        let request = nextLockRequest
        disconnectLockRequest = request
        disconnectLockFailed = false
        lockDeadline = .now + .seconds(10)
        lockTimeout = Task { @MainActor [weak self] in
            do { try await Task.sleep(for: .seconds(10)) } catch { return }
            self?.finishDisconnectLock(request, accepted: false)
        }
        bridge.requestDisconnectLock(request)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, disconnectLockResult requestID: UInt32, accepted: Bool) {
        finishDisconnectLock(requestID, accepted: accepted)
    }

    private func finishDisconnectLock(_ request: UInt32, accepted: Bool) {
        guard request != 0, disconnectLockRequest == request else { return }
        lockTimeout?.cancel()
        lockTimeout = nil
        disconnectLockRequest = 0
        if accepted && .now < lockDeadline { disconnect() }
        else { disconnectLockFailed = true }
    }

    func disconnect() {
        resetConnection()
    }

    private func resetConnection() {
        cancelWindowsUnlock()
        windowsUnlockNotice = nil
        pictureInPicture.endSession()
        clipboardStatus = ""
        receivedClipboard = ""
        controlStatus = ""
        fileTransferRecords.removeAll()
        latestFileBrowserEvent = nil
        latestClipboardToast = nil
        transfers.reset()
        resetRemoteHostInfo()
        activeProfileKey = nil
        preferences = .global
        resetVideoSettings()
        connectionFailureMessage = nil
        cancelVideoRecovery()
        let wasCheckingPresence = pendingPresenceRemoteID != nil
        cancelPresenceProbe()
        if wasCheckingPresence {
            refreshRecentConnectionPresence()
        }
        let droppedDeviceID = isConnected ? activeRemoteID : ""
        privacyTimer?.invalidate()
        privacyTimer = nil
        bridge.disconnect()
        terminalOnlyProbeTask?.cancel()
        terminalOnlyProbeTask = nil
        terminalOnly = false
        terminalOnlyDelivered = false
        isProbingTerminalOnly = false
        isConnecting = false
        isConnected = false
        sessionVisible = false
        if !droppedDeviceID.isEmpty {
            onP2pConnectionDropped?(droppedDeviceID, NSLocalizedString("远程连接已断开", comment: ""))
        }
        setVideoFrame(nil)
        resetRemoteCursorState()
        networkStatistics = RemoteNetworkStatistics()
        displays = [NSLocalizedString("显示器 1", comment: "")]
        displaySizes = []
        cancelTextFocus()
        selectedDisplay = 0
        connectionStatus = NSLocalizedString("未连接", comment: "")
        audioPlayer.endSession()
        AppOrientation.endSession()
        appUpdates.checkIfNeeded()
        restoreTemporaryShareServerIfNeeded()
    }

    // MARK: - Multi-Server List (4A) & One-Click Remote Share / Import (1A/2A/3A)

    func selectSignalServer(_ server: SignalServerConfiguration?) {
        setNetworkSettings(server: server, proxy: signalingProxy, full: proxyRemoteSession)
    }

    func saveCustomSignalServer(name: String, host: String, port: Int, activate: Bool) {
        let cleanHost = host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanHost.isEmpty, (1...65535).contains(port) else { return }
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let entry = SavedSignalServer(name: cleanName.isEmpty ? cleanHost : cleanName, host: cleanHost, port: port)
        var list = savedServers
        if let idx = list.firstIndex(where: { $0.configuration.historyEndpoint == entry.configuration.historyEndpoint }) {
            list[idx] = entry
        } else {
            list.append(entry)
        }
        savedServers = list
        SavedSignalServer.saveAll(list)
        if activate {
            selectSignalServer(entry.configuration)
        }
    }

    func deleteSavedSignalServer(_ server: SavedSignalServer) {
        savedServers.removeAll { $0.id == server.id }
        SavedSignalServer.saveAll(savedServers)
        if customServer?.historyEndpoint == server.configuration.historyEndpoint {
            selectSignalServer(nil)
        }
    }

    func presentShareSheet(for connection: RecentConnection) {
        activeShareDeviceRequest = ShareDeviceRequest(
            id: connection.remoteID,
            name: connection.displayName,
            savedPassword: savedCredential(for: connection.remoteID)
        )
    }

    func markSelfSharedToken(_ token: String) {
        lastSelfSharedToken = token
    }

    func dismissClipboardShareBanner() {
        if let banner = clipboardShareBanner {
            lastDismissedShareToken = banner.rawToken
        }
        clipboardShareBanner = nil
    }

    func acceptClipboardShareBanner() {
        guard let banner = clipboardShareBanner else { return }
        lastDismissedShareToken = banner.rawToken
        clipboardShareBanner = nil
        pendingImportShareSheetPayload = banner
    }

    func checkClipboardForShareLink() {
        guard !sessionVisible, !isConnecting, !isConnected,
              pendingImportShareSheetPayload == nil, !showManualImportShareSheet else { return }
        guard UIPasteboard.general.hasStrings, let clip = UIPasteboard.general.string else { return }
        guard let parsed = RemoteSharePayload.extractAndParse(clip) else { return }
        guard parsed.rawToken != lastSelfSharedToken,
              parsed.rawToken != lastDismissedShareToken else { return }
        if !localIdentity.isEmpty && parsed.remoteID == localIdentity { return }
        clipboardShareBanner = parsed
    }

    func handleIncomingShareURL(_ url: URL) {
        guard let parsed = RemoteSharePayload.extractAndParse(url.absoluteString) else { return }
        clipboardShareBanner = nil
        pendingImportShareSheetPayload = parsed
    }

    func handleScannedQRCode(_ code: String) {
        if let parsed = RemoteSharePayload.extractAndParse(code) {
            clipboardShareBanner = nil
            pendingImportShareSheetPayload = parsed
        } else {
            connectionFailureMessage = NSLocalizedString("扫描到的二维码不是有效的 CrossDesk 分享口令。", comment: "")
        }
    }

    func importAndConnect(payload: RemoteSharePayload, temporaryServerSwitch: Bool) {
        clipboardShareBanner = nil
        if payload.isLAN {
            remoteID = payload.remoteID
            if payload.password.isEmpty {
                requestedPasswordPrompt = .init(target: payload.remoteID, expectedKey: "")
            } else {
                connect(password: payload.password, rememberPassword: false, viewOnly: payload.viewOnly)
            }
            return
        }

        let currentEndpoint = (customServer ?? .official).historyEndpoint
        let targetConfig = payload.serverConfiguration
        let targetEndpoint = (targetConfig ?? .official).historyEndpoint

        if targetEndpoint == currentEndpoint {
            launchImportedSharePayload(payload)
            return
        }

        if temporaryServerSwitch {
            hasPendingTempServerRestore = true
            tempServerRestoreTarget = customServer
        } else {
            hasPendingTempServerRestore = false
            tempServerRestoreTarget = nil
            if let targetConfig {
                saveCustomSignalServer(name: targetConfig.host, host: targetConfig.host, port: targetConfig.signalPort, activate: false)
            }
        }
        pendingShareConnect = payload
        setNetworkSettings(server: targetConfig, proxy: signalingProxy, full: proxyRemoteSession)
    }

    private func launchImportedSharePayload(_ payload: RemoteSharePayload) {
        remoteID = payload.remoteID
        if payload.password.isEmpty {
            if let saved = savedCredential(for: payload.remoteID) {
                connect(password: saved, rememberPassword: true, viewOnly: payload.viewOnly, saved: true)
            } else {
                connectViewOnly = payload.viewOnly
                requestedPasswordPrompt = .init(target: payload.remoteID, expectedKey: "")
            }
        } else {
            connect(password: payload.password, rememberPassword: false, viewOnly: payload.viewOnly)
        }
    }

    private func triggerPendingShareConnectIfReady() {
        guard signalConnected, let payload = pendingShareConnect else { return }
        pendingShareConnect = nil
        launchImportedSharePayload(payload)
    }

    private func restoreTemporaryShareServerIfNeeded() {
        guard hasPendingTempServerRestore, pendingShareConnect == nil else { return }
        let target = tempServerRestoreTarget
        hasPendingTempServerRestore = false
        tempServerRestoreTarget = nil
        DispatchQueue.main.async { [weak self] in
            guard let self, !self.isConnecting, !self.isConnected else { return }
            self.setNetworkSettings(server: target, proxy: self.signalingProxy, full: self.proxyRemoteSession)
        }
    }

    func retry() {
        resetRemoteHostInfo()
        cancelVideoRecovery()
        bridge.disconnect()
        connect()
    }

    func dismissRemoteUpdate() {
        remoteUpdateMessage = nil
    }

    private func resetRemoteHostInfo() {
        displayFixed = false
        captureEpoch = -1
        remoteFiles.reset()
        lockTimeout?.cancel()
        lockTimeout = nil
        disconnectLockRequest = 0
        disconnectLockFailed = false
        lockOnDisconnect = nil
        otherControllersConnected = false
        stopMicrophone()
        supportsMicrophone = false
        remoteServiceAvailable = false
        remoteVersionCheckTask?.cancel()
        remoteVersionCheckTask = nil
        remoteVersionCheckGeneration = UUID()
        remoteVersionCheckAttempted = false
        remoteAppVersion = ""
        remotePlatform = .unknown
        keyboardProfile = ""
        mappedTypingKeys.removeAll()
        mappedShortcuts.removeAll()
        supportsNativeTouch = false
        supportsNativePen = false
        supportsRelativeMouse = false
        supportsCursorCaptureControl = false
        supportsTextInput = false
        prefersImeKeys = false
        supportsFileBrowser = false
        supportsPreciseWheel = false
        supportsRemoteTerminal = false
        keyboardInputStatus = ""
        remoteHostInfoReceived = false
        remoteUpdateMessage = nil
    }

    private func checkRemoteVersionIfNeeded() {
        guard hasNetworkConsent, isConnected, remoteHostInfoReceived,
              !remoteVersionCheckAttempted else { return }
        remoteVersionCheckAttempted = true
        if remoteAppVersion.isEmpty {
            remoteUpdateMessage = Self.remoteUpdateNotice
            return
        }
        let generation = remoteVersionCheckGeneration
        let appVersion = remoteAppVersion
        // Only public release metadata is fetched; no peer ID or version is sent.
        let url = AppUpdateChecker.manifestURL
        let request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData,
                                 timeoutInterval: 15)
        remoteVersionCheckTask = URLSession.shared.dataTask(with: request) {
            [weak self] data, response, error in
            let latest: String?
            if error == nil, let data,
               (response as? HTTPURLResponse)?.statusCode == 200 {
                latest = CrossDeskRTCBridge.availableUpdate(appVersion: appVersion,
                                                            releaseJSON: data)
            } else {
                latest = nil
            }
            DispatchQueue.main.async { [weak self] in
                guard let self,
                      self.remoteVersionCheckGeneration == generation,
                      self.isConnected else { return }
                self.remoteVersionCheckTask = nil
                guard latest != nil else { return }
                self.remoteUpdateMessage = Self.remoteUpdateNotice
            }
        }
        remoteVersionCheckTask?.resume()
    }

    @Published private(set) var windowsUnlockPrompt = false
    @Published var windowsUnlockNotice: String?
    private(set) var windowsAllowsBlank = false
    private var windowsTarget = ""
    private var windowsSubmitted = false
    private var windowsFromStore = false
    private static let pendingUnlock = "pending:"
    private var windowsDraft: String?
    var hasWindowsDraft: Bool { windowsDraft != nil }
    var hasBlankWindowsDraft: Bool { windowsDraft == "B" }
    private var windowsToSave: String?
    private var windowsTimeout: Task<Void, Never>?

    private func windowsAccount(_ id: String) -> String {
        "windows-unlock-v1:" + history.account(for: id)
    }

    private var canUnlockWindows: Bool {
        appIsActive && UIApplication.shared.applicationState == .active && hasNetworkConsent &&
            pendingRememberPassword && !viewOnly && activeHistory == history
    }

    func cancelWindowsUnlock() {
        bridge.windowsUnlockPending = false
        windowsTimeout?.cancel()
        windowsTimeout = nil
        windowsUnlockPrompt = false
        windowsTarget = ""
        windowsSubmitted = false
        windowsFromStore = false
        windowsDraft = nil
        windowsToSave = nil
    }

    private func scheduleWindowsTimeout(seconds: UInt64) {
        windowsTimeout?.cancel()
        windowsTimeout = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: seconds * 1_000_000_000)
            guard !Task.isCancelled, let self else { return }
            if self.windowsSubmitted {
                self.windowsUnlockNotice = NSLocalizedString("请在远端登录界面完成解锁。", comment: "")
            }
            self.cancelWindowsUnlock()
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, windowsUnlock state: String,
                   target: String, allowBlank: Bool) {
        guard canUnlockWindows, !target.isEmpty else { cancelWindowsUnlock(); return }
        if state == "offer" {
            windowsTarget = target
            windowsAllowsBlank = allowBlank
            scheduleWindowsTimeout(seconds: 120)
            presentWindowsUnlockIfReady()
            return
        }
        guard target == windowsTarget else { return }
        defer { cancelWindowsUnlock() }
        guard isConnected, windowsSubmitted else { return }
        let account = windowsAccount(activeRemoteID)
        if state == "accepted", let record = windowsToSave {
            if !ConnectionCredentialStore.save(password: record, for: account) {
                windowsUnlockNotice = NSLocalizedString("无法更新本机保存的 Windows 密码。", comment: "")
            }
        } else if state == "accepted", hasWindowsDraft {
            ConnectionCredentialStore.removePassword(for: account)
        } else if state == "rejected" {
            if windowsFromStore { ConnectionCredentialStore.removePassword(for: account) }
            windowsUnlockNotice = NSLocalizedString("Windows 拒绝了账号密码。请关闭此提示，在远端登录界面重试或选择 PIN。", comment: "")
        } else if state == "expired" {
            windowsUnlockNotice = NSLocalizedString("请在远端登录界面完成解锁。", comment: "")
        }
    }

    private func presentWindowsUnlockIfReady() {
        guard isConnected, canUnlockWindows, !windowsTarget.isEmpty,
              !windowsUnlockPrompt, !windowsSubmitted else { return }
        if let record = try? ConnectionCredentialStore.password(for: windowsAccount(activeRemoteID)) {
            let pending = record.hasPrefix(Self.pendingUnlock)
            let prefix = pending ? Self.pendingUnlock : windowsTarget + ":"
            // Strip the ASCII marker as UTF-8, even if the password begins with a combining mark.
            let value = record.utf8.dropFirst(prefix.utf8.count)
            let blank = value.elementsEqual("B".utf8) && windowsAllowsBlank
            if record.hasPrefix(prefix), blank || (value.first == UInt8(ascii: "P") && value.count > 1) {
                if pending {
                    windowsDraft = String(decoding: value, as: UTF8.self)
                } else {
                    windowsFromStore = true
                    submitWindowsUnlock(password: String(decoding: value.dropFirst(), as: UTF8.self),
                                        blank: blank, remember: false)
                    return
                }
            }
        }
        windowsUnlockPrompt = true
    }

    func submitWindowsUnlock(password input: String, blank: Bool, remember: Bool, useDraft: Bool = false) {
        let password: String
        if useDraft {
            guard let windowsDraft, windowsDraft.utf8.first == UInt8(ascii: "P") else { return }
            password = String(decoding: windowsDraft.utf8.dropFirst(), as: UTF8.self)
        } else {
            password = input
        }
        guard canUnlockWindows, isConnected, !windowsSubmitted, !windowsTarget.isEmpty,
              blank == password.isEmpty, !blank || windowsAllowsBlank,
              password.utf8.count <= 1024, !password.contains("\0") else { return }
        windowsUnlockPrompt = false
        windowsSubmitted = true
        if useDraft || (blank && hasBlankWindowsDraft) { windowsFromStore = true }
        bridge.windowsUnlockPending = true
        if remember { windowsToSave = windowsTarget + ":" + (blank ? "B" : "P" + password) }
        scheduleWindowsTimeout(seconds: 35)
        bridge.submitWindowsUnlock(windowsTarget, password: password, blank: blank) { [weak self] sent in
            guard let self, !sent, self.windowsSubmitted else { return }
            self.cancelWindowsUnlock()
            self.windowsUnlockNotice = NSLocalizedString("无法提交 Windows 密码。", comment: "")
        }
    }

    private func credentialAccount(for remoteID: String) -> String {
        let record = recentConnections.first { $0.id == remoteID }
        if let ref = record?.credentialRef {
            return history.account(for: remoteID) + ":domain-v1:" + ref
        }
        if record?.usesLegacyPassword == true {
            return remoteID
        }
        return history.account(for: remoteID)
    }

    func savedCredential(for remoteID: String) -> String? {
        guard let record = recentConnections.first(where: { $0.id == remoteID }),
              record.remembersPassword, !record.savedPasswordRejected else { return nil }
        let value = try? ConnectionCredentialStore.password(for: credentialAccount(for: remoteID))
        guard CrossDeskRTCBridge.isDomainEndpoint(remoteID) else { return value }
        guard record.credentialRef != nil,
              let pin = record.boundFingerprint, let value, value.hasPrefix(pin + ":") else { return nil }
        let password = String(value.dropFirst(65))
        return password.range(of: "^[A-Za-z0-9]{6}$", options: .regularExpression) != nil ? password : nil
    }

    func remembersPassword(for remoteID: String) -> Bool {
        recentConnections.first(where: { $0.remoteID == remoteID })?
            .remembersPassword == true
    }

    func thumbnailImage(for connection: RecentConnection) -> UIImage? {
        guard savesConnectionThumbnails,
              let fileName = connection.thumbnailFileName,
              fileName == history.thumbnailName(for: connection.id) else {
            return nil
        }
        let key = fileName as NSString
        if let cached = thumbnailCache.object(forKey: key) {
            return cached
        }
        if thumbnailMissingFiles.contains(fileName) {
            return nil
        }
        guard let loaded = UIImage(contentsOfFile: RecentConnectionStore.thumbnailURL(fileName: fileName).path) else {
            thumbnailMissingFiles.insert(fileName)
            return nil
        }
        thumbnailCache.setObject(loaded, forKey: key)
        return loaded
    }

    func isRecentConnectionOnline(_ connection: RecentConnection) -> Bool {
        isDeviceOnline(connection.remoteID)
    }

    private func isDeviceOnline(_ identifier: String) -> Bool {
        guard hasNetworkConsent, signalConnected, presenceIsForeground, !awaitingPresenceSnapshot,
              recentConnectionPresence[identifier] == true,
              let updatedAt = presenceUpdatedAt[identifier] else { return false }
        return updatedAt.duration(to: presenceClock.now) < Self.presenceMaxAge
    }

    private var recentDeviceIDs: [String] {
        recentConnections.map(\.remoteID).filter { !$0.contains(":") }
    }

    func refreshAfterWake(_ id: String) {
        guard !id.contains(":") else { return }
        recentConnectionPresence[id] = nil
        presenceUpdatedAt[id] = nil
        refreshRecentConnectionPresence()
    }

    private func refreshRecentConnectionPresence() {
        guard hasNetworkConsent, signalConnected, presenceIsForeground else { return }
        lastPresenceRefreshAt = presenceClock.now
        bridge.requestPresence(remoteIDs: recentDeviceIDs,
                               subscribe: true)
    }

    private func invalidatePresence() {
        bridge.invalidatePresence()
        recentConnectionPresence = [:]
        presenceUpdatedAt = [:]
        awaitingPresenceSnapshot = true
        lastPresenceRefreshAt = nil
    }

    private func startPresenceMonitoring() {
        guard hasNetworkConsent, signalConnected, presenceIsForeground, presenceTimer == nil else { return }
        let timer = Timer(timeInterval: 1, repeats: true) { [weak self] _ in
            self?.maintainPresence()
        }
        RunLoop.main.add(timer, forMode: .common)
        presenceTimer = timer
    }

    private func stopPresenceMonitoring() {
        presenceTimer?.invalidate()
        presenceTimer = nil
    }

    private func maintainPresence() {
        guard hasNetworkConsent, signalConnected, presenceIsForeground else { return }
        let now = presenceClock.now
        let expired = presenceUpdatedAt.compactMap { identifier, updatedAt in
            updatedAt.duration(to: now) >= Self.presenceMaxAge ? identifier : nil
        }
        if !expired.isEmpty {
            var updated = recentConnectionPresence
            for identifier in expired {
                updated.removeValue(forKey: identifier)
                presenceUpdatedAt.removeValue(forKey: identifier)
            }
            if recentConnectionPresence != updated {
            recentConnectionPresence = updated
        }
        }
        if lastPresenceRefreshAt.map({ $0.duration(to: now) >= Self.presenceRefreshInterval }) ?? true {
            refreshRecentConnectionPresence()
        }
    }

    func suspendPresenceMonitoring() {
        presenceIsForeground = false
        stopPresenceMonitoring()
        invalidatePresence()
        cancelPendingPresenceConnection()
    }

    func suspendVideoForBackground() {
        videoWasBackgrounded = true
        networkStatistics.resetVideo()
        cancelVideoRecovery()
    }

    func resumeVideoAfterForeground() {
        guard videoWasBackgrounded else { return }
        videoWasBackgrounded = false
        guard isConnected, sessionVisible else { return }

        cancelVideoRecovery()
        NSLog("CrossDesk resuming foreground video, requesting key frame")
        bridge.requestKeyFrame()
        scheduleVideoRecovery()
    }

    private func scheduleVideoRecovery() {
        guard videoRecoveryTask == nil, !videoWasBackgrounded else { return }
        videoRecoveryTask = Task { @MainActor [weak self] in
            var delay: UInt64 = 1_000_000_000
            while !Task.isCancelled {
                do {
                    try await Task.sleep(nanoseconds: delay)
                } catch {
                    return
                }
                guard !Task.isCancelled, let self else { return }
                guard self.isConnected, self.sessionVisible, !self.videoWasBackgrounded else {
                    self.videoRecoveryTask = nil
                    return
                }
                self.bridge.requestKeyFrame()
                delay = min(delay * 2, 8_000_000_000)
            }
        }
    }

    private func cancelVideoRecovery() {
        videoRecoveryTask?.cancel()
        videoRecoveryTask = nil
    }

    func refreshRecentConnectionPresenceAfterForeground() {
        presenceIsForeground = true
        invalidatePresence()
        startPresenceMonitoring()
        refreshRecentConnectionPresence()
        if let pendingPresenceRemoteID {
            requestPresenceProbe(pendingPresenceRemoteID)
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveWakeOffer data: Data) {
        guard activeHistory == history, !activeRemoteID.isEmpty,
              var offer = try? JSONDecoder().decode(WakeProfile.self, from: data) else { return }
        wakeOffer = offer
        guard connectionRecorded, let index = recentConnections.firstIndex(where: { $0.id == activeRemoteID }),
              recentConnections[index].wake?.mac.isEmpty != false else { return }
        offer.proxy = recentConnections[index].wake?.proxy
        recentConnections[index].wake = offer
        history.save(recentConnections)
    }

    func saveWake(_ profile: WakeProfile, for id: String, in scope: ConnectionHistory) -> Bool {
        guard scope == history, let index = recentConnections.firstIndex(where: { $0.id == id }) else { return false }
        var updated = recentConnections
        updated[index].wake = profile
        guard history.save(updated) else { return false }
        recentConnections = updated
        return true
    }

    func editRecentConnection(_ id: String, alias: String? = nil, groups: [String]? = nil, favorite: Bool? = nil) {
        guard let index = recentConnections.firstIndex(where: { $0.id == id }) else { return }
        if let alias {
            recentConnections[index].alias = alias.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if let groups {
            recentConnections[index].groups = Array(Set(groups)).sorted()
        }
        if let favorite {
            recentConnections[index].favorite = favorite
        }
        history.save(recentConnections)
    }

    func toggleRecentFavorite(_ id: String) {
        guard let index = recentConnections.firstIndex(where: { $0.id == id }) else { return }
        recentConnections[index].favorite.toggle()
        history.save(recentConnections)
    }

    func editRecentPassword(_ id: String, in scope: ConnectionHistory, lock: Bool,
                            password: String, blank: Bool) -> String? {
        let error = NSLocalizedString("无法保存密码，请检查系统凭据库后重试。", comment: "")
        guard scope == history, let index = recentConnections.firstIndex(where: { $0.id == id }) else {
            return NSLocalizedString("保存失败，请重试", comment: "")
        }
        let device = recentConnections[index]
        if lock {
            guard device.platform == .windows || device.platform == .unknown,
                  !blank || device.platform == .windows, blank == password.isEmpty,
                  password.utf8.count <= 1024, !password.contains("\0") else {
                return NSLocalizedString("无法提交 Windows 密码。", comment: "")
            }
            let account = windowsAccount(id)
            var prefix = Self.pendingUnlock
            do {
                // Only a previously verified Windows account can receive an edit automatically.
                if let previous = try ConnectionCredentialStore.password(for: account), !blank,
                   let match = previous.range(of: "^CrossDesk/WindowsUnlock/viewer/[0-9a-f]{64}:", options: .regularExpression) {
                    prefix = String(previous[match])
                }
            } catch {
                return NSLocalizedString("安全存储不可用，请解锁设备后重试", comment: "")
            }
            let value = prefix + (blank ? "B" : "P" + password)
            return ConnectionCredentialStore.save(password: value, for: account) ? nil : error
        }

        let alphanumeric = password.utf8.allSatisfy { (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) }
        if id.contains(":"), !alphanumeric || password.utf8.count != 6 {
            return NSLocalizedString("访问密码必须为 6 位英文字母或数字，区分大小写。", comment: "")
        }
        guard !blank, alphanumeric, (1...6).contains(password.utf8.count) else {
            return NSLocalizedString("请输入 1–6 位英文字母或数字密码", comment: "")
        }
        var value = password
        if CrossDeskRTCBridge.isDomainEndpoint(id) {
            guard let pin = device.boundFingerprint, let ref = device.credentialRef, !ref.isEmpty else {
                return NSLocalizedString("请先通过此域名连接并勾选「保存密码」，以确认设备身份。", comment: "")
            }
            value = pin + ":" + password
        }
        guard ConnectionCredentialStore.save(password: value, for: credentialAccount(for: id)) else { return error }
        var updated = recentConnections
        updated[index].remembersPassword = true
        updated[index].savedPasswordRejected = false
        guard history.save(updated) else { return error }
        recentConnections = updated
        return nil
    }

    func deleteGroup(_ name: String, in scope: ConnectionHistory) {
        guard scope == history, !name.isEmpty else { return }
        var updated = recentConnections
        for index in updated.indices { updated[index].groups.removeAll { $0 == name } }
        guard history.save(updated) else {
            connectionFailureMessage = NSLocalizedString("保存失败，请重试", comment: "")
            return
        }
        recentConnections = updated
    }

    func removeRecentConnection(_ connection: RecentConnection) {
        let account = credentialAccount(for: connection.id)
        let updated = recentConnections.filter { $0.remoteID != connection.remoteID }
        if connection.credentialRef != nil {
            guard history.save(updated) else { return }
            recentConnections = updated
            if activeRemoteID == connection.id { connectionRecorded = true }
        }
        guard ConnectionCredentialStore.removePassword(for: windowsAccount(connection.id)),
              ConnectionCredentialStore.removePassword(for: account) else {
            connectionFailureMessage = NSLocalizedString("安全存储不可用，请解锁设备后重试", comment: "")
            return
        }
        recentConnections = updated
        if activeRemoteID == connection.id { connectionRecorded = true }
        recentConnectionPresence.removeValue(forKey: connection.remoteID)
        presenceUpdatedAt.removeValue(forKey: connection.remoteID)
        history.save(recentConnections)
        if let key = profileKey(for: connection.id) { removeDevicePreferences(for: key) }
        UserDefaults.standard.removeObject(forKey: history.microphoneKey(for: connection.id))
        pendingCaptures.removeValue(forKey: history.account(for: connection.id))
        if activeRemoteID == connection.id { shouldCaptureThumbnail = false }
        let thumbName = history.thumbnailName(for: connection.id)
        thumbnailCache.removeObject(forKey: thumbName as NSString)
        thumbnailMissingFiles.remove(thumbName)
        RecentConnectionStore.removeThumbnail(named: thumbName)
        refreshRecentConnectionPresence()
    }

    private func recordSuccessfulConnectionIfNeeded() {
        guard activeHistory == history, !connectionRecorded, !activeRemoteID.isEmpty else { return }
        connectionRecorded = true

        let previous = recentConnections.first { $0.remoteID == activeRemoteID }
        let oldAccount = credentialAccount(for: activeRemoteID)
        let domain = CrossDeskRTCBridge.isDomainEndpoint(activeRemoteID)
        let ref = domain && pendingRememberPassword ? UUID().uuidString : nil
        let account = ref.map { history.account(for: activeRemoteID) + ":domain-v1:" + $0 } ?? oldAccount
        let secret = domain ? verifiedHostKey + ":" + password : password
        let remembered = pendingRememberPassword && (!domain || verifiedHostKey.count == 64) &&
            ConnectionCredentialStore.save(password: secret, for: account)
        if domain && pendingRememberPassword && !remembered { return }
        let title = activeDisplayName.isEmpty
            ? (previous?.hostName ?? activeRemoteID)
            : activeDisplayName
        var connection = RecentConnection(
            remoteID: activeRemoteID,
            displayName: title,
            lastConnectedAt: Date(),
            remembersPassword: remembered,
            thumbnailFileName: previous?.thumbnailFileName,
            platform: remoteHostInfoReceived ? remotePlatform : (previous?.platform ?? .unknown),
            alias: previous?.alias ?? "",
            groups: previous?.groups ?? [],
            favorite: previous?.favorite ?? false
        )
        connection.wake = previous?.wake
        if var offer = wakeOffer, connection.wake?.mac.isEmpty != false {
            offer.proxy = connection.wake?.proxy
            connection.wake = offer
        }
        connection.usesLegacyPassword = previous?.usesLegacyPassword
        connection.credentialRef = ref
        connection.fingerprint = domain && remembered ? verifiedHostKey : nil
        var updated = recentConnections.filter { $0.remoteID != activeRemoteID }
        updated.insert(connection, at: 0)
        guard history.save(updated) else {
            if ref != nil { ConnectionCredentialStore.removePassword(for: account) }
            return
        }
        recentConnections = updated
        if !pendingRememberPassword {
            ConnectionCredentialStore.removePassword(for: windowsAccount(activeRemoteID))
        }
        if !pendingRememberPassword || (domain && previous?.credentialRef != nil && account != oldAccount) {
            ConnectionCredentialStore.removePassword(for: oldAccount)
        }
        refreshRecentConnectionPresence()
    }

    private func updateActiveConnectionHostInfo(_ name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard activeHistory == history, !activeRemoteID.isEmpty else { return }
        if !trimmed.isEmpty { activeDisplayName = trimmed }
        guard let index = recentConnections.firstIndex(where: {
            $0.remoteID == activeRemoteID
        }) else { return }
        var updated = recentConnections[index]
        updated.updateHostInfo(name: trimmed, platform: remotePlatform)
        guard updated != recentConnections[index] else { return }
        recentConnections[index] = updated
        history.save(recentConnections)
    }

    private func captureRecentThumbnailIfNeeded(_ pixelBuffer: CVPixelBuffer) {
        guard hasNetworkConsent, savesConnectionThumbnails,
              let scope = activeHistory, scope == history, shouldCaptureThumbnail, !activeRemoteID.isEmpty else { return }
        shouldCaptureThumbnail = false
        let identifier = activeRemoteID
        let account = scope.account(for: identifier)
        let token = UUID()
        pendingCaptures[account] = token
        RecentConnectionStore.captureThumbnail(from: pixelBuffer, name: scope.thumbnailName(for: identifier)) { [weak self] name in
            guard let self, self.pendingCaptures[account] == token else { return }
            self.pendingCaptures.removeValue(forKey: account)
            guard let name, self.savesConnectionThumbnails else { return }
            self.thumbnailCache.removeObject(forKey: name as NSString)
            self.thumbnailMissingFiles.remove(name)
            var records = scope.load()
            guard let index = records.firstIndex(where: { $0.id == identifier }) else { return }
            records[index].thumbnailFileName = name
            scope.save(records)
            if self.history == scope { self.recentConnections = records }
        }
    }

    func canSelectDisplay(_ index: Int) -> Bool {
        guard !displayFixed, displays.indices.contains(index), index < 32 else { return false }
        guard remotePlatform == .linux, displaySizes.indices.contains(index) else { return true }
        return displaySizes[index].width > 0 && displaySizes[index].height > 0
    }

    func selectDisplay(_ index: Int) {
        guard canSelectDisplay(index) else { return }
        applyDisplay(index, follow: false)
    }

    private func applyDisplay(_ index: Int, follow: Bool) {
        cancelTextFocus()
        if selectedDisplay != index { clearResizeNotice() }
        selectedDisplay = index
        networkStatistics.resetVideo()
        setVideoFrame(nil)
        resetRemoteCursorState()
        if follow { bridge.followDisplay(index) }
        else { bridge.switch(toDisplay: index) }
        cancelVideoRecovery()
        if captureEpoch != 0 { scheduleVideoRecovery() }
    }

    var canChangeVideoSettings: Bool {
        isConnected && videoSettings.supported
    }

    var videoSettingsFeedback: String {
        if !canChangeVideoSettings {
            return NSLocalizedString("连接建立后可调整，需被控端支持。", comment: "")
        }
        if videoSettings.failed { return NSLocalizedString("调整失败，请重试。", comment: "") }
        return ""
    }

    func updateVideoSettings(quality: Int? = nil, frameRate: Int? = nil,
                             preference: Int? = nil) {
        var settings = videoSettings.selection
        if let quality { settings.quality = quality }
        if let frameRate { settings.frameRate = frameRate }
        if let preference { settings.preference = preference }
        var fields: VideoDefaultFields = []
        if quality != nil { fields.insert(.quality) }
        if frameRate != nil { fields.insert(.frameRate) }
        if preference != nil { fields.insert(.preference) }
        sendVideoSettings(settings, saving: fields)
    }

    func retryVideoSettings() {
        guard videoSettings.failed else { return }
        sendVideoSettings(videoSettings.lastRequested, saving: videoSettings.lastSaveFields)
    }

    private func sendVideoSettings(_ settings: RemoteVideoSettings, saving fields: VideoDefaultFields) {
        guard hasNetworkConsent, canChangeVideoSettings,
              let requestID = videoSettings.begin(settings, saving: fields) else { return }
        videoSettingsTimeoutTask?.cancel()
        bridge.sendVideoSettings(quality: settings.quality,
                                 frameRate: settings.frameRate,
                                 preference: settings.preference,
                                 requestID: requestID)
        videoSettingsTimeoutTask = Task { @MainActor [weak self] in
            do {
                try await Task.sleep(nanoseconds: 5_000_000_000)
            } catch { return }
            self?.videoSettings.expire(requestID: requestID)
        }
    }

    func updateDisplayResolution(for selection: RemoteDisplayResolutionInfo, follow: Bool,
                                 mode: RemoteDisplayResolution? = nil) {
        guard hasNetworkConsent, isConnected, !viewOnly, privacyScreen.userDesktop, !privacyScreen.unlockNotice,
              selectedDisplay == selection.display_id, !displayResolutions.pending,
              let display = displayResolutions.display(selectedDisplay), display.display_key == selection.display_key,
              !display.modes.isEmpty else { return }
        if !follow {
            guard let resolution = mode ?? displayResolutions.fixedMode(for: display, resolve: CrossDeskRTCBridge.matchDisplayResolution),
                  display.modes.contains(resolution) else { return }
            if display.virtual_follow == true || display.current != resolution {
                if let request = displayResolutions.begin(displayID: selectedDisplay, resolution: resolution) {
                    sendDisplayResolution(request)
                }
                return
            }
        }
        clearResizeNotice()
        let preference = displayResolutions.select(display, follow: follow)
        RemoteDisplayResolutionStore.remember(preference, key: resolutionPreferenceKey)
        scheduleDisplayFollow()
    }

    func updateDisplayScale(_ percent: Int, for display: RemoteDisplayResolutionInfo) {
        guard hasNetworkConsent, isConnected, !viewOnly, privacyScreen.userDesktop, !privacyScreen.unlockNotice,
              selectedDisplay == display.display_id, let current = displayResolutions.display(selectedDisplay),
              current.scaleKey == display.scaleKey, current.scaleOptions == display.scaleOptions,
              let request = displayResolutions.beginScale(displayID: selectedDisplay, percent: percent) else { return }
        sendDisplayResolution(request)
    }

    func updateDisplayViewport(_ pixels: CGSize) {
        displayViewport = .init(width: Int(pixels.width.rounded()) & ~1, height: Int(pixels.height.rounded()) & ~1)
        scheduleDisplayFollow()
    }

    private func scheduleDisplayFollow() {
        displayFollowTask?.cancel()
        guard let display = displayResolutions.display(selectedDisplay), !displayResolutions.pending,
              displayResolutions.following.contains(display.display_key) || displayResolutions.needsScaleCheck(display) else { return }
        let delay: Duration = displayResolutions.retryingResize ? .seconds(1) : .milliseconds(350)
        displayFollowTask = Task { @MainActor [weak self] in
            do { try await Task.sleep(for: delay) } catch { return }
            guard let self, self.appIsActive, self.hasNetworkConsent, self.isConnected, self.sessionVisible,
                  self.hasVideoFrame, !self.viewOnly, !self.otherControllersConnected,
                  self.privacyScreen.userDesktop, !self.privacyScreen.unlockNotice,
                  !self.pictureInPicture.isRendering, !self.pictureInPicture.isPaused,
                  self.selectedDisplay == display.display_id,
                  let current = self.displayResolutions.display(self.selectedDisplay), current.display_key == display.display_key,
                  let size = self.displayViewport else { return }
            if let request = self.displayResolutions.match(displayID: self.selectedDisplay, size: size,
                    mac: self.remotePlatform == .macos, privacy: self.privacyScreen.active,
                    resolve: CrossDeskRTCBridge.matchDisplayResolution) {
                self.sendDisplayResolution(request)
            } else if self.displayResolutions.needsScaleCheck(current) {
                // Match first so a temporary output gets its own saved DPI.
                let percent = RemoteDisplayResolutionStore.scale(for: current, key: self.resolutionPreferenceKey)
                if let request = self.displayResolutions.beginScale(displayID: current.display_id, percent: percent, restoring: true) {
                    self.sendDisplayResolution(request)
                }
            }
        }
    }

    private func clearResizeNotice() {
        resizeFrameTask?.cancel()
        resizeFrameTask = nil
        resizeFrame = nil
        if resizeNotice != nil { resizeNotice = nil }
    }

    private func syncResizeNotice() {
        guard let request = resizeNotice, !displayResolutions.pending else { return }
        guard let resolution = request.resolution, !displayResolutions.failed, let display = displayResolutions.display(selectedDisplay),
              displayResolutions.confirms(request, on: display) else {
            clearResizeNotice()
            return
        }
        guard resizeFrameTask == nil else { return }
        // A successful reply can precede the first usable frame by several seconds.
        let previousID = videoFrameID
        let deadline = ContinuousClock.now + .seconds(5)
        resizeFrameTask = Task { @MainActor [weak self] in
            do {
                try await Task.sleep(for: .milliseconds(300))
                while ContinuousClock.now < deadline {
                    guard let self, !Task.isCancelled else { return }
                    if let frame = self.resizeFrame, frame.id > previousID {
                        let visible = await Task.detached { frame.showsResolution(resolution) }.value
                        if visible { break }
                    }
                    try await Task.sleep(for: .milliseconds(200))
                }
                if !Task.isCancelled { self?.clearResizeNotice() }
            } catch { return }
        }
    }

    private func sendDisplayResolution(_ request: RemoteDisplayResolutionRequest) {
        clearResizeNotice()
        if request.scale_percent == nil { resizeNotice = request }
        displayResolutionTimeoutTask?.cancel()
        bridge.sendDisplayResolution(displayID: request.display_id, displayKey: request.display_key,
                                     width: request.width ?? 0, height: request.height ?? 0, requestID: request.request_id,
                                     virtualFollow: request.virtual_follow ?? false, viewportScale: request.viewport_scale ?? 0,
                                     scalePercent: request.scale_percent ?? 0)
        let mayRebuild = request.scale_percent == nil && (request.virtual_follow == true || displayResolutions.fixedOnVirtualDisplay)
        displayResolutionTimeoutTask = Task { @MainActor [weak self] in
            let timeout: UInt64 = mayRebuild ? 30_000_000_000 : 10_000_000_000
            do { try await Task.sleep(nanoseconds: timeout) } catch { return }
            self?.displayResolutions.expire(requestID: request.request_id)
            self?.syncResizeNotice()
            self?.scheduleDisplayFollow()
        }
    }

    let editableFieldTapped = PassthroughSubject<Void, Never>()
    private var focusSequence: UInt32 = 0
    private var pendingFocus: UInt32 = 0
    private var focusDeadline: TimeInterval = 0

    func cancelTextFocus() { pendingFocus = 0 }

    func focusRequest(release: Bool) -> UInt32 {
        cancelTextFocus()
        guard release, bridge.supportsTextFocus, preferences.autoKeyboard,
              !preferences.gameMode, !viewOnly, isConnected else { return 0 }
        focusSequence = focusSequence == .max ? 1 : focusSequence + 1
        pendingFocus = focusSequence
        focusDeadline = ProcessInfo.processInfo.systemUptime + 2.3
        return pendingFocus
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, textFocusRequest request: UInt32,
                   display: Int, editable: Bool) {
        guard request != 0, request == pendingFocus else { return }
        cancelTextFocus()
        guard editable, display == selectedDisplay, bridge.supportsTextFocus, isConnected, !viewOnly,
              preferences.autoKeyboard, !preferences.gameMode,
              ProcessInfo.processInfo.systemUptime <= focusDeadline else { return }
        editableFieldTapped.send(())
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveDisplayResolutions message: Data) {
        // Host information can arrive before the connection-state callback.
        // The bridge already rejects callbacks from previous sessions.
        guard hasNetworkConsent else { return }
        let key = resolutionPreferenceKey
        if let confirmed = displayResolutions.receive(message, onScale: { RemoteDisplayResolutionStore.rememberScale($0, key: key) }) {
            RemoteDisplayResolutionStore.remember(confirmed, key: key)
        }
        syncResizeNotice()
        if !displayResolutions.pending {
            displayResolutionTimeoutTask?.cancel(); displayResolutionTimeoutTask = nil
            scheduleDisplayFollow()
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didFailDisplayResolutionRequest requestID: UInt32) {
        guard hasNetworkConsent, isConnected else { return }
        displayResolutions.expire(requestID: requestID)
        syncResizeNotice()
        if !displayResolutions.pending {
            displayResolutionTimeoutTask?.cancel(); displayResolutionTimeoutTask = nil
            scheduleDisplayFollow()
        }
    }

    private func resetVideoSettings() {
        clearResizeNotice()
        displayResolutionTimeoutTask?.cancel(); displayResolutionTimeoutTask = nil
        displayFollowTask?.cancel()
        displayViewport = nil
        displayResolutions = RemoteDisplayResolutionState()
        privacyTimer?.invalidate(); privacyTimer = nil
        privacyScreen = RemotePrivacyScreen()
        privacyClock = ProcessInfo.processInfo.systemUptime
        videoSettingsTimeoutTask?.cancel()
        videoSettingsTimeoutTask = nil
        videoSettings = RemoteVideoSettingsState(
            preference: preferences.videoPreference.bridgeValue.rawValue, recommended: recommendedVideoQuality,
            savedQuality: preferences.savedVideoQuality, savedRate: preferences.savedVideoRate)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didReceiveVideoSettingsQuality quality: Int,
                   frameRate: Int, preference: Int,
                   requestID: UInt32, accepted: Bool) {
        guard hasNetworkConsent, isConnected else { return }
        let confirmed = RemoteVideoSettings(quality: quality, frameRate: frameRate, preference: preference)
        let fields = videoSettings.receive(confirmed, requestID: requestID, accepted: accepted)
        if !fields.isEmpty {
            editSessionPreferences { value in
                if fields.contains(.quality) { value.savedVideoQuality = quality }
                if fields.contains(.frameRate) { value.savedVideoRate = frameRate }
                if fields.contains(.preference),
                   let policy = VideoAdaptationPolicy.allCases.first(where: { $0.bridgeValue.rawValue == preference }) {
                    value.videoPreference = policy
                }
            }
        }
        if !videoSettings.pending {
            videoSettingsTimeoutTask?.cancel()
            videoSettingsTimeoutTask = nil
        }
    }

    private func resetRemoteCursorState() {
        remoteCursorShape = 0
        remoteCursorBitmap = nil
        remoteCursorPosition = nil
        remoteCursorPositionRevision &+= 1
        remoteCursorVisualOffset = .zero
    }

    private func updateAudioPlayback(playing: Bool? = nil) {
        let playing = playing ?? !pictureInPicture.isPaused
        let listening = hasNetworkConsent && isConnected && preferences.audioEnabled && playing
        audioPlayer.setEnabled(listening)
        if hasNetworkConsent && isConnected { bridge.setAudioEnabled(listening) }
    }

    private var microphoneIdentity: String {
        activeRemoteID.contains(":") ? verifiedHostKey : activeRemoteID
    }

    private func restoreMicrophoneIfReady() {
        guard microphoneRestorePending, isConnected, supportsMicrophone else { return }
        microphoneRestorePending = false
        guard let activeHistory, !microphoneIdentity.isEmpty,
              UserDefaults.standard.string(forKey: activeHistory.microphoneKey(for: activeRemoteID)) == microphoneIdentity,
              AVAudioSession.sharedInstance().recordPermission == .granted else { return }
        startMicrophone()
    }

    private func stopMicrophone() {
        microphoneRestorePending = false
        guard microphoneRequest != 0 else { return }
        microphoneRequest = 0
        microphoneSharing = false
        bridge.setMicrophoneRequest(0, windows: false)
    }

    func toggleMicrophone() {
        if microphoneRequest != 0 {
            stopMicrophone()
            if let activeHistory {
                UserDefaults.standard.removeObject(forKey: activeHistory.microphoneKey(for: activeRemoteID))
            }
            return
        }
        startMicrophone()
    }

    private func startMicrophone() {
        guard microphoneRequest == 0, appIsActive, hasNetworkConsent, isConnected, !viewOnly, supportsMicrophone else { return }
        microphoneRestorePending = false
        nextMicrophoneRequest = nextMicrophoneRequest == .max ? 1 : nextMicrophoneRequest + 1
        let request = nextMicrophoneRequest
        microphoneRequest = request
        controlStatus = ""
        AVAudioSession.sharedInstance().requestRecordPermission { [weak self] granted in
            DispatchQueue.main.async {
                guard let self, self.microphoneRequest == request else { return }
                if granted {
                    self.bridge.setMicrophoneRequest(request, windows: self.remotePlatform == .windows)
                } else {
                    self.stopMicrophone()
                    self.controlStatus = NSLocalizedString("无法使用本机麦克风。请检查默认输入设备和麦克风权限。", comment: "")
                }
            }
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, microphoneRequest request: UInt32,
                   sharing: Bool, error: String) {
        guard request != 0, request == microphoneRequest else { return }
        microphoneSharing = sharing
        if sharing, let activeHistory, !microphoneIdentity.isEmpty {
            UserDefaults.standard.set(microphoneIdentity, forKey: activeHistory.microphoneKey(for: activeRemoteID))
        }
        if !sharing { microphoneRequest = 0 }
        if !error.isEmpty { controlStatus = NSLocalizedString(error, comment: "") }
    }

    func toggleAudio() {
        editSessionPreferences { $0.audioEnabled.toggle() }
        updateAudioPlayback()
    }

    var currentHostDisplayName: String {
        activeDisplayName.isEmpty ? activeRemoteID : activeDisplayName
    }

    var isWindowsServiceAvailable: Bool {
        remoteServiceAvailable
    }

    func sendRawWireAction(type: Int, payload: String, bypassViewOnly: Bool, focusRequest: UInt32 = 0) {
        guard hasNetworkConsent, isConnected else { return }
        bridge.sendRawWireAction(type: type, payload: payload, bypassViewOnly: bypassViewOnly, focusRequest: focusRequest)
    }

    func sendRelativeMouse(flag: Int, dx: Float, dy: Float, wheel: Int, bypassViewOnly: Bool) {
        guard hasNetworkConsent, isConnected, supportsRelativeMouse else { return }
        bridge.sendRelativeMouse(flag: flag, dx: dx, dy: dy, wheel: wheel, bypassViewOnly: bypassViewOnly)
    }

    func sendCursorCapture(embed: Bool) {
        guard hasNetworkConsent, isConnected, supportsCursorCaptureControl else { return }
        bridge.sendCursorCapture(embed: embed)
    }

    func lockWorkstation() {
        guard hasNetworkConsent, isConnected, !viewOnly else { return }
        bridge.sendLockWorkstation()
    }

    func listRemoteDirectory(_ path: String, completion: @escaping (UInt32) -> Void) {
        guard hasNetworkConsent, isConnected, supportsFileBrowser else {
            completion(0)
            return
        }
        bridge.listRemoteDirectory(path, completion: completion)
    }

    func cancelRemoteDirectoryList(_ requestID: UInt32) {
        guard requestID > 0 else { return }
        bridge.cancelRemoteDirectoryList(requestID)
    }

    func downloadRemotePaths(_ paths: [String], completion: @escaping (UInt32) -> Void) {
        guard hasNetworkConsent, isConnected, !viewOnly, supportsFileBrowser, !paths.isEmpty else {
            completion(0)
            return
        }
        bridge.downloadRemotePaths(paths, completion: completion)
    }

    func syncLocalClipboardOnForegroundIfNeeded() {
        if clipboardSyncEnabled {
            syncLocalClipboard()
        }
    }

    private var canSyncClipboard: Bool {
        appIsActive && UIApplication.shared.applicationState == .active &&
            !pictureInPicture.isRendering && !pictureInPicture.isPaused &&
            hasNetworkConsent && isConnected && sessionVisible && !viewOnly
    }

    func setClipboardSync(_ enabled: Bool) {
        guard isConnected, !viewOnly, !enabled || canSyncClipboard else { return }
        editSessionPreferences { $0.clipboardSync = enabled }
        updateClipboardSync()
    }

    private func resumeClipboardSync() {
        if clipboardSyncEnabled { syncLocalClipboard() }
        else { updateClipboardSync() }
    }

    private func updateClipboardSync() {
        let enabled = isConnected && sessionVisible && !viewOnly && hasNetworkConsent && preferences.clipboardSync
        guard enabled != clipboardSyncEnabled, !enabled || canSyncClipboard else { return }
        clipboardSyncEnabled = enabled
        clipboardStatus = ""
        if enabled {
            // Start with the next copy, including when leaving view-only mode.
            clipboardChange = UIPasteboard.general.changeCount
            NotificationCenter.default.addObserver(self, selector: #selector(clipboardDidChange(_:)),
                                                   name: UIPasteboard.changedNotification, object: UIPasteboard.general)
        } else {
            NotificationCenter.default.removeObserver(self, name: UIPasteboard.changedNotification, object: nil)
        }
    }

    @objc private func clipboardDidChange(_ notification: Notification) {
        syncLocalClipboard()
    }

    // A new local copy takes precedence over an incoming write. Change
    // notifications can be delayed or coalesced, including for our own writes.
    @discardableResult private func syncLocalClipboard() -> Bool {
        guard clipboardSyncEnabled, canSyncClipboard else { return false }
        let board = UIPasteboard.general
        let change = board.changeCount
        let previous = clipboardChange
        guard change != previous else { return false }
        clipboardChange = change
        guard !board.types.contains(Self.remoteClipboardType) else { return false }
        guard board.hasStrings else { return true }
        guard let text = board.string else {
            clipboardStatus = NSLocalizedString("无法访问剪贴板，请重试。", comment: "")
            return true
        }
        // Reading another app's text can wait for the system paste prompt.
        guard clipboardSyncEnabled, clipboardChange == change else { return true }
        guard canSyncClipboard else {
            // If the prompt temporarily deactivated the app, retry on resume.
            clipboardChange = previous
            return true
        }
        guard board.changeCount == change else { return true }
        sendClipboard(text)
        return true
    }

    func localClipboardText() -> String? {
        guard isConnected, !viewOnly else { return nil }
        guard let text = UIPasteboard.general.string, !text.isEmpty else {
            clipboardStatus = NSLocalizedString("剪贴板中没有文本", comment: "")
            return nil
        }
        return text
    }

    func copyReceivedClipboard() {
        guard isConnected, !viewOnly, !receivedClipboard.isEmpty else { return }
        if clipboardSyncEnabled {
            // UIKit may batch change notifications until the next run loop. Mark
            // the item itself so a later user copy of identical text still syncs.
            let board = UIPasteboard.general
            board.setItems([["public.utf8-plain-text": receivedClipboard, Self.remoteClipboardType: Data([1])]],
                           options: [.localOnly: true])
            clipboardChange = board.changeCount
        } else {
            UIPasteboard.general.string = receivedClipboard
        }
        clipboardStatus = NSLocalizedString("已复制远端文本", comment: "")
    }

    func sendClipboard(_ text: String) {
        guard hasNetworkConsent, isConnected, !viewOnly else { return }
        guard !text.isEmpty else {
            clipboardStatus = NSLocalizedString("剪贴板中没有文本", comment: "")
            return
        }
        guard text.utf8.count <= 128 * 1024 else {
            clipboardStatus = NSLocalizedString("剪贴板文本超过 128 KiB", comment: "")
            return
        }
        guard !text.utf8.contains(0) else {
            clipboardStatus = NSLocalizedString("指令发送失败，请重试", comment: "")
            return
        }
        bridge.sendClipboardText(text) { [weak self] success in
            guard let self, self.isConnected, !self.viewOnly else { return }
            self.clipboardStatus = success ? NSLocalizedString("已发送，请在远端粘贴", comment: "") :
                NSLocalizedString("指令发送失败，请重试", comment: "")
        }
    }

    func sendClipboard() {
        guard let text = localClipboardText() else { return }
        sendClipboard(text)
    }

    func sendFile(_ url: URL) {
        sendFiles([url], generation: transfers.generation)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveFileBrowser event: Data) {
        guard hasNetworkConsent, isConnected, !viewOnly else { return }
        remoteFiles.receive(event)
    }

    func sendFiles(_ urls: [URL], generation: UUID) {
        guard hasNetworkConsent, isConnected, !viewOnly, generation == transfers.generation else { return }
        transfers.enqueue(urls)
    }

    private func syncPrivacyTimerState() {
        let needsTimer = sessionVisible && (_privacyScreen.pending || _privacyScreen.active || _privacyScreen.unlockNotice || !visiblePrivacyWarning.isEmpty)
        if !needsTimer {
            privacyTimer?.invalidate()
            privacyTimer = nil
            return
        }
        guard privacyTimer == nil else { return }
        let timer = Timer(timeInterval: 1, repeats: true) { [weak self] _ in
            guard let self, self.sessionVisible else {
                self?.privacyTimer?.invalidate()
                self?.privacyTimer = nil
                return
            }
            let terminalOpen = MainActor.assumeIsolated { UuTerminalController.shared.isPresented }
            guard !terminalOpen else { return }
            let now = ProcessInfo.processInfo.systemUptime
            self.privacyClock = now
            var next = self._privacyScreen
            let beforePending = next.pending
            next.tick(at: now)
            let warning = next.sessionWarning(at: now)
            self._privacyScreen = next
            var changed = (beforePending != next.pending)
            if warning != self.lastPrivacyWarning {
                self.lastPrivacyWarning = warning
                self.visiblePrivacyWarning = warning
                changed = true
            }
            if changed || next.unlockNotice {
                self.objectWillChange.send()
            }
            self.syncPrivacyTimerState()
        }
        RunLoop.main.add(timer, forMode: .common)
        privacyTimer = timer
    }

    private func startPrivacyMonitoring() {
        syncPrivacyTimerState()
    }

    func lockPrivacyScreen() { sendPrivacyScreen(lock: true) }
    func dismissPrivacyWarning() { visiblePrivacyWarning = ""; syncPrivacyTimerState() }
    func togglePrivacyScreen() { sendPrivacyScreen(lock: false) }
    private func sendPrivacyScreen(lock: Bool) {
        guard hasNetworkConsent, isConnected, !viewOnly else { return }
        privacyClock = ProcessInfo.processInfo.systemUptime
        let enable = !privacyScreen.active
        var next = _privacyScreen
        guard let request = next.begin(at: privacyClock, lock: lock) else { return }
        privacyScreen = next
        bridge.sendPrivacyCommand(enable, lock: lock, blockLocalInput: true, requestID: request)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceivePrivacyStatus data: Data) {
        guard isConnected || isConnecting else { return }
        // Privacy status is only displayed on the remote desktop screen.
        // Skip periodic 1Hz status publishes when headless (terminalOnly) or covered by full-screen terminal!
        let terminalOpen = Thread.isMainThread ? MainActor.assumeIsolated { UuTerminalController.shared.isPresented } : false
        guard sessionVisible, !terminalOpen else { return }
        privacyClock = ProcessInfo.processInfo.systemUptime
        var next = _privacyScreen
        next.receive(data, at: privacyClock)
        privacyScreen = next
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didSendPrivacyRequest requestID: UInt32, success: Bool) {
        if !success { privacyScreen.failed(request: requestID) }
    }

    func sendSecureAttention() {
        guard hasNetworkConsent, isConnected, !viewOnly, remotePlatform == .windows else { return }
        guard remoteServiceAvailable else {
            controlStatus = NSLocalizedString("Ctrl+Alt+Del 需要远端启用 Windows 系统服务", comment: "")
            return
        }
        bridge.sendSecureAttentionSequence()
        controlStatus = NSLocalizedString("正在发送 Ctrl+Alt+Del…", comment: "")
    }

    /// Validate the full edit before deleting anything at the remote caret.
    /// Corrections and dictation revisions share the ordered keyboard stream.
    func sendSystemTextEdit(deleting count: Int, inserting text: String) -> Bool {
        guard hasNetworkConsent, isConnected, !viewOnly, !privacyScreen.unlockNotice else { return false }
        let normalized = text.replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
        if normalized.contains("\n") && normalized != "\n" {
            return sendSystemMultilineTextEdit(deleting: count, inserting: normalized)
        }
        guard (0...16 * 1024).contains(count), text.utf8.count <= 16 * 1024, !text.unicodeScalars.contains(where: { $0.value == 0 }) else {
            keyboardInputStatus = NSLocalizedString("单次输入最多 16 KiB，且不能包含空字符", comment: "")
            return false
        }
        let isASCII = text.unicodeScalars.allSatisfy({
            (0x20...0x7e).contains($0.value) || [9, 10, 13].contains($0.value)
        })
        guard supportsTextInput || isASCII else {
            keyboardInputStatus = NSLocalizedString("被控端不支持直接输入中文，请更新 macOS 被控端；也可先复制文字，通过远控菜单的剪贴板发送后粘贴", comment: "")
            return false
        }
        for _ in 0..<count { sendKeyStroke(0x08) }
        if !text.isEmpty {
            if supportsTextInput {
                bridge.sendCommittedText(text)
            } else {
                bridge.sendText(normalized)
            }
        }
        keyboardInputStatus = ""
        return true
    }

    /// Sends multiline IME/clipboard commits without turning line breaks into bare Enter submissions:
    /// - Primary: ordered per-line text commits separated by Shift+Enter (soft newline).
    /// - Fallback: syncs via remote clipboard + Cmd/Ctrl+V when the host lacks Unicode text input
    ///   or the snippet is too large for inline typing (up to 128 KiB).
    func sendSystemMultilineTextEdit(deleting count: Int, inserting text: String) -> Bool {
        guard hasNetworkConsent, isConnected, !viewOnly, !privacyScreen.unlockNotice else { return false }
        let normalized = text.replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
        guard (0...16 * 1024).contains(count), !normalized.unicodeScalars.contains(where: { $0.value == 0 }) else {
            keyboardInputStatus = NSLocalizedString("单次输入最多 16 KiB，且不能包含空字符", comment: "")
            return false
        }
        if normalized == "\n" && count == 0 {
            sendKeyStroke(0x0D)
            keyboardInputStatus = ""
            return true
        }
        if !normalized.contains("\n") {
            return sendSystemTextEdit(deleting: count, inserting: normalized)
        }
        let utf8Count = normalized.utf8.count
        let lines = normalized.components(separatedBy: "\n")
        let isASCII = normalized.unicodeScalars.allSatisfy({
            (0x20...0x7e).contains($0.value) || [9, 10, 13].contains($0.value)
        })
        let canDirectType = utf8Count <= 16 * 1024 && lines.count <= 40 && (supportsTextInput || isASCII)
        if canDirectType {
            for _ in 0..<count { sendKeyStroke(0x08) }
            for (index, line) in lines.enumerated() {
                if !line.isEmpty {
                    if supportsTextInput {
                        bridge.sendCommittedText(line)
                    } else {
                        bridge.sendText(line)
                    }
                }
                if index < lines.count - 1 {
                    sendKeyChord(0x0D, modifiers: [0x10])
                }
            }
            keyboardInputStatus = ""
            return true
        }
        guard utf8Count > 0, utf8Count <= 128 * 1024 else {
            keyboardInputStatus = NSLocalizedString("剪贴板文本超过 128 KiB", comment: "")
            return false
        }
        for _ in 0..<count { sendKeyStroke(0x08) }
        let pasteModifier: UInt = remotePlatform == .macos ? 0x5B : 0x11
        bridge.sendClipboardText(normalized) { [weak self] success in
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) {
                guard let self, success, self.isConnected, !self.viewOnly else { return }
                self.sendKeyChord(0x56, modifiers: [pasteModifier])
            }
        }
        keyboardInputStatus = ""
        return true
    }

    func sendScroll(x: Float, y: Float, delta: RemoteScrollDelta) {
        let invert = delta.vertical && preferences.invertWheel
        bridge.sendScrollX(x, y: y, vertical: delta.vertical,
                           amount: invert ? -delta.amount : delta.amount, precise: delta.precise)
    }

    func sendKeyStroke(_ keyCode: UInt) {
        sendKeyChord(keyCode, modifiers: [])
    }

    func sendKeyChord(_ keyCode: UInt, modifiers: [UInt]) {
        guard hasNetworkConsent, isConnected, !viewOnly, !privacyScreen.unlockNotice else { return }
        bridge.sendKeyChord(keyCode, modifiers: RemoteShortcut.modifierKeys.filter(modifiers.contains).map { NSNumber(value: $0) })
    }

    func showKeyboardCompositionHint() {
        keyboardInputStatus = NSLocalizedString("请先选词或取消组词", comment: "")
    }

    func clearKeyboardInputStatus() { keyboardInputStatus = "" }

    func sendShortcut(_ item: RemoteShortcut) {
        guard hasNetworkConsent, isConnected, !viewOnly, !privacyScreen.unlockNotice,
              item.platform == remotePlatform.rawValue else { return }
        keyboardInputStatus = ""
        if item.service {
            sendSecureAttention()
            keyboardInputStatus = controlStatus
        } else {
            sendKeyChord(item.key, modifiers: item.modifiers)
        }
    }

    func retryFailedUuTransfer(named name: String) -> Bool {
        guard !viewOnly,
              let item = transfers.items.last(where: { $0.sending && $0.state == .failed && $0.name == name }) else {
            return false
        }
        if let idx = fileTransferRecords.firstIndex(where: { $0.sending && $0.failed && $0.name == name }) {
            fileTransferRecords[idx].failed = false
            fileTransferRecords[idx].progress = 0
            fileTransferRecords[idx].updatedAt = Date()
        }
        transfers.retry(item)
        return true
    }

    func sendKeyState(_ keyCode: UInt, isDown: Bool) {
        guard hasNetworkConsent, isConnected, !viewOnly else { return }
        bridge.sendWindowsKeyCode(keyCode, isDown: isDown, profile: keyboardProfile, swap: swapCtrlAndCommand)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didChangeIdentityStorageError hasError: Bool) {
        identityStorageWarning = hasError
            ? NSLocalizedString("本机登录凭据暂时无法安全存取。请解锁设备后，在设置中点击“应用”重试。", comment: "")
            : nil
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didChange state: CrossDeskSignalState) {
        guard hasNetworkConsent else { return }
        signalConnected = state.rawValue == 1
        announcements.setConnected(signalConnected)
        invalidatePresence()
        switch state.rawValue {
        case 0: signalStatus = NSLocalizedString("正在连接信令服务", comment: ""); signalHasError = false
        case 1: signalStatus = NSLocalizedString("已连接服务器", comment: ""); signalHasError = false
        case 2: signalStatus = NSLocalizedString("信令连接失败", comment: ""); signalHasError = true
        case 3: signalStatus = NSLocalizedString("信令连接已关闭", comment: ""); signalHasError = true
        case 4: signalStatus = NSLocalizedString("信令服务重连中", comment: ""); signalHasError = false
        case 5: signalStatus = NSLocalizedString("信令服务器已关闭连接", comment: ""); signalHasError = true
        case 6: signalStatus = NSLocalizedString("TLS 证书校验失败", comment: ""); signalHasError = true
        case 7: signalStatus = NSLocalizedString("无法访问本机登录凭据，请解锁后重试", comment: ""); signalHasError = true
        case CrossDeskSignalState.serverRestarting.rawValue: signalStatus = NSLocalizedString("服务器升级中", comment: ""); signalHasError = false
        default: signalStatus = NSLocalizedString("未知信令状态", comment: ""); signalHasError = true
        }
        if signalConnected {
            startPresenceMonitoring()
            refreshRecentConnectionPresence()
            if let pendingPresenceRemoteID {
                requestPresenceProbe(pendingPresenceRemoteID)
            }
            triggerPendingShareConnectIfReady()
        } else {
            stopPresenceMonitoring()
            cancelPendingPresenceConnection()
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, joinDelivery status: String, remoteID: String) {
        guard isConnecting, remoteID == activeRemoteID else { return }
        if status == "unresponsive" {
            finishConnection(withError: NSLocalizedString("对端未响应，请确认设备在线后重试。", comment: ""))
        } else {
            connectionStatus = status == "checking" ? NSLocalizedString("正在确认设备状态…", comment: "")
                : NSLocalizedString("正在建立远程连接", comment: "")
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didChange state: CrossDeskConnectionState,
                   remoteID: String, detail: String) {
        guard isConnecting || isConnected || sessionVisible,
              remoteID.isEmpty || remoteID == activeRemoteID else {
            return
        }
        isConnected = state.rawValue == 1
        if !isConnected {
            cancelVideoRecovery()
        }
        isConnecting = [0, 2].contains(state.rawValue)
        switch state.rawValue {
        case 0: connectionStatus = NSLocalizedString("正在建立远程连接", comment: "")
        case 1:
            verifiedHostKey = detail
            connectionStatus = NSLocalizedString("已连接", comment: "")
            checkRemoteVersionIfNeeded()
            recordSuccessfulConnectionIfNeeded()
            if terminalOnly {
                if supportsRemoteTerminal {
                    isProbingTerminalOnly = false
                    deliverTerminalOnlyReadyIfNeeded()
                } else {
                    isProbingTerminalOnly = true
                    connectionStatus = NSLocalizedString("正在探测远端免 SSH 终端能力…", comment: "")
                    let targetID = activeRemoteID
                    terminalOnlyProbeTask?.cancel()
                    let work = DispatchWorkItem { [weak self] in
                        guard let self, self.isConnected, self.terminalOnly, !self.terminalOnlyDelivered else { return }
                        self.isProbingTerminalOnly = false
                        let handled = self.onTerminalOnlyFailed?(targetID, NSLocalizedString("远端主机未启用或暂不支持免 SSH 终端", comment: "")) ?? false
                        self.resetConnection()
                        if !handled {
                            self.connectionFailureMessage = NSLocalizedString("远端主机未启用免 SSH 终端（可在宿主机安全设置中开启，或为该主机配置 SSH 通道）。", comment: "")
                        }
                    }
                    terminalOnlyProbeTask = work
                    DispatchQueue.main.asyncAfter(deadline: .now() + 3.5, execute: work)
                }
            } else {
                startPrivacyMonitoring()
                sessionVisible = true
                if !hasVideoFrame { scheduleVideoRecovery() }
                pictureInPicture.beginSession()
                updateClipboardSync()
                if videoSettings.requestID == 0 { updateVideoSettings() }
                restoreMicrophoneIfReady()
                presentWindowsUnlockIfReady()
                updateAudioPlayback()
                AppOrientation.setSessionOrientation(preferences.orientation)
            }
        case 2: connectionStatus = NSLocalizedString("正在收集 ICE 候选", comment: "")
        case 3: finishConnection(withError: NSLocalizedString("网络连接已中断，请重新连接。", comment: ""))
        case 4:
            if detail.hasPrefix("HostKeyChanged:") {
                let key = String(detail.dropFirst(15))
                let change = HostKeyChange(target: activeRemoteID, expected: expectedHostKey, observed: key)
                finishConnection(withError: NSLocalizedString("设备身份已变化。核对以下公钥指纹后，重新输入密码。", comment: "") + "\n" + expectedHostKey + "\n↓\n" + key)
                hostKeyChange = change
                return
            }
            if !detail.isEmpty {
                let lines = detail.components(separatedBy: "\n").map { NSLocalizedString($0, comment: "") }
                finishConnection(withError: lines.joined(separator: "\n"))
                return
            }
            let message = activeRemoteID.contains(":") ? NSLocalizedString("IP 直连失败，请检查电脑的直连地址和网络。", comment: "") :
                NSLocalizedString("P2P/TURN 建链失败，请检查网络后重试。", comment: "")
            finishConnection(withError: message)
        case 9:
            finishConnection(withError: NSLocalizedString("无法通过代理取得中继地址", comment: ""))
        case 5:
            finishConnection(withError: NSLocalizedString("远程连接已结束。", comment: ""))
        case 6:
            let target = activeRemoteID
            let retry = ConnectionPasswordPrompt(target: target, expectedKey: expectedHostKey)
            if usingSavedCredential, activeHistory == history,
               let index = recentConnections.firstIndex(where: { $0.id == target }) {
                recentConnections[index].savedPasswordRejected = true
                history.save(recentConnections)
            }
            finishConnection(withError: NSLocalizedString("访问密码错误，请重新输入。", comment: ""))
            rejectedPasswordPrompt = retry
        case 7:
            if !remoteID.isEmpty {
                recentConnectionPresence[remoteID] = false
                presenceUpdatedAt.removeValue(forKey: remoteID)
            }
            finishConnection(withError: NSLocalizedString("远程设备 ID 不存在，请检查设备 ID。", comment: ""))
        case 8:
            if !remoteID.isEmpty {
                recentConnectionPresence[remoteID] = false
                presenceUpdatedAt.removeValue(forKey: remoteID)
            }
            finishConnection(withError: NSLocalizedString("远程设备当前不可用，请稍后重试。", comment: ""))
        default: connectionStatus = NSLocalizedString("未知连接状态", comment: "")
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didProvisionIdentity identity: String) {
        guard hasNetworkConsent else { return }
        localIdentity = identity.split(separator: "@").first.map(String.init) ?? identity
        if let configuration = bridgeConfiguration {
            announcements.configure(host: configuration.host, port: configuration.signalPort,
                                    deviceID: localIdentity)
        }
        refreshRecentConnectionPresence()
        if let pendingPresenceRemoteID {
            requestPresenceProbe(pendingPresenceRemoteID)
        }
    }

    var announcementsConnected: Bool { hasNetworkConsent && signalConnected }

    func refreshAnnouncements() {
        guard announcementsConnected else { return }
        announcements.refresh()
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveAnnouncementMessage message: Data) {
        guard announcementsConnected else { return }
        let object = (try? JSONSerialization.jsonObject(with: message)) as? [String: Any]
        if object?["type"] as? String == "announcements_changed" {
            announcements.catalogChanged(resetPages: object?["reset_pages"] as? Bool == true)
        } else {
            announcements.receive(message)
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didFailAnnouncementRequest requestID: String) {
        guard hasNetworkConsent else { return }
        announcements.failed(requestID: requestID)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didReceivePresence presence: [String: NSNumber],
                   snapshot: Bool) {
        guard hasNetworkConsent, signalConnected, presenceIsForeground,
              snapshot || !awaitingPresenceSnapshot else { return }
        var updated = snapshot ? [:] : recentConnectionPresence
        if snapshot {
            presenceUpdatedAt = [:]
            awaitingPresenceSnapshot = false
        }
        let now = presenceClock.now
        let watched = Set(recentDeviceIDs)
        for (remoteID, online) in presence
            where watched.contains(remoteID) || pendingPresenceRemoteID == remoteID {
            updated[remoteID] = online.boolValue
            presenceUpdatedAt[remoteID] = now
        }
        if recentConnectionPresence != updated {
            recentConnectionPresence = updated
        }

        guard let pendingRemoteID = pendingPresenceRemoteID,
              let online = presence[pendingRemoteID]?.boolValue else {
            return
        }
        cancelPresenceProbe()
        refreshRecentConnectionPresence()
        if online {
            beginRemoteConnection(pendingRemoteID)
        } else {
            showDeviceOffline()
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didReceive pixelBuffer: CVPixelBuffer,
                   width: Int,
                   height: Int,
                   captureUptime: TimeInterval) {
        guard hasNetworkConsent, isConnected else { return }
        // In headless terminal-only P2P mode, skip 60fps RemoteVideoFrame publishing so
        // no unnecessary SwiftUI/video work runs while the user is in the terminal.
        if terminalOnly && !sessionVisible {
            captureRecentThumbnailIfNeeded(pixelBuffer)
            return
        }
        if videoWasBackgrounded {
            // Feed PiP directly, without publishing background SwiftUI updates.
            if pictureInPicture.display(pixelBuffer) {
                videoFrameID &+= 1
                networkStatistics.recordSubmittedFrame(id: videoFrameID, captureUptime: captureUptime,
                                                       at: ProcessInfo.processInfo.systemUptime)
            }
            return
        }
        cancelVideoRecovery()
        videoFrameID &+= 1
        setVideoFrame(RemoteVideoFrame(
            pixelBuffer: pixelBuffer,
            encodedSize: CGSize(width: width, height: height),
            id: videoFrameID,
            captureUptime: captureUptime
        ))
        captureRecentThumbnailIfNeeded(pixelBuffer)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didReceiveHostName hostName: String,
                   appVersion: String,
                   platform: String,
                   displayNames remoteDisplayNames: [String],
                   displaySizes remoteDisplaySizes: [NSValue],
                   activeDisplay: Int, displayFixed: Bool, captureEpoch: Int,
                   supportsVideoSettings: Bool, supportsHighFrameRate: Bool,
                   supportsTextInput: Bool, prefersImeKeys: NSNumber?,
                   supportsRelativeMouse: Bool, supportsPreciseWheel: Bool, supportsNativeTouch: Bool,
                   supportsNativePen: Bool, supportsMicrophone: Bool, lockOnDisconnect: NSNumber?,
                   otherControllersConnected: Bool) {
        let nextLock = lockOnDisconnect?.boolValue
        if self.lockOnDisconnect != nextLock { self.lockOnDisconnect = nextLock }
        if otherControllersConnected != self.otherControllersConnected {
            self.otherControllersConnected = otherControllersConnected
            displayResolutions.invalidateViewport()
            scheduleDisplayFollow()
        }
        if self.supportsMicrophone != supportsMicrophone {
            self.supportsMicrophone = supportsMicrophone
        }
        if !supportsMicrophone && microphoneRequest != 0 { stopMicrophone() }
        if self.supportsNativePen != supportsNativePen { self.supportsNativePen = supportsNativePen }
        if self.supportsNativeTouch != supportsNativeTouch { self.supportsNativeTouch = supportsNativeTouch }
        if self.supportsRelativeMouse != supportsRelativeMouse { self.supportsRelativeMouse = supportsRelativeMouse }
        if self.supportsPreciseWheel != supportsPreciseWheel { self.supportsPreciseWheel = supportsPreciseWheel }
        if self.supportsTextInput != supportsTextInput { self.supportsTextInput = supportsTextInput }
        let previouslySupported = videoSettings.supported
        videoSettings.setSupported(supportsVideoSettings, highFrameRate: supportsHighFrameRate)
        if !supportsVideoSettings {
            videoSettingsTimeoutTask?.cancel()
            videoSettingsTimeoutTask = nil
        } else if !previouslySupported {
            updateVideoSettings()
        }
        let firstHostInfo = !remoteHostInfoReceived
        remoteHostInfoReceived = true
        // The initial audio request can precede host admission.
        updateAudioPlayback()
        if remoteAppVersion != appVersion { remoteAppVersion = appVersion }
        let nextPlatform = RemoteHostPlatform(rawValue: platform) ?? .unknown
        if remotePlatform != nextPlatform { remotePlatform = nextPlatform }
        restoreMicrophoneIfReady()
        reloadKeyboardMapping()
        let nextPrefersIme = remotePlatform == .windows ||
            (remotePlatform == .macos && (prefersImeKeys?.boolValue ?? true))
        if self.prefersImeKeys != nextPrefersIme { self.prefersImeKeys = nextPrefersIme }
        checkRemoteVersionIfNeeded()
        updateActiveConnectionHostInfo(hostName)
        let names = remoteDisplayNames.enumerated().map { index, displayName in
            let name = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
            return name.isEmpty ? String(format: NSLocalizedString("显示器 %1$@", comment: ""), String(describing: index + 1)) : name
        }
        // A Mac also sends host information on input method changes.
        // Keep the current video stream when the displays have not changed.
        let sizes = remoteDisplaySizes.map(\.cgSizeValue)
        let changed = firstHostInfo || names != displays || sizes != displaySizes
        let newCapture = self.captureEpoch != captureEpoch
        self.captureEpoch = captureEpoch
        self.displayFixed = displayFixed
        if !names.isEmpty && changed {
            displays = names
            displaySizes = sizes
        }
        if names.indices.contains(activeDisplay), activeDisplay < 32 {
            if activeDisplay != selectedDisplay || newCapture {
                applyDisplay(activeDisplay, follow: true)
            }
        } else if !names.isEmpty && changed {
            let index = min(selectedDisplay, names.count - 1)
            if canSelectDisplay(index) { selectDisplay(index) }
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didReceiveCursorShape shape: Int,
                   bitmap: UIImage?,
                   hotspot: CGPoint,
                   positionUpdate: Bool,
                   positionValid: Bool,
                   x: Float,
                   y: Float,
                   visualOffsetX: Float,
                   visualOffsetY: Float,
                   display displayIndex: Int) {
        // Remote cursor state is only rendered by the desktop session viewport.
        // Never trigger SwiftUI objectWillChange storms behind full-screen terminal or headless P2P mode!
        let terminalOpen = Thread.isMainThread ? MainActor.assumeIsolated { UuTerminalController.shared.isPresented } : false
        guard sessionVisible, !terminalOpen else { return }
        if remoteCursorShape != shape { remoteCursorShape = shape }
        if remoteCursorBitmap?.image !== bitmap {
            remoteCursorBitmap = bitmap.map { RemoteCursorBitmap(image: $0, hotspot: hotspot) }
        }
        let nextOffset = CGPoint(x: CGFloat(visualOffsetX), y: CGFloat(visualOffsetY))
        if remoteCursorVisualOffset != nextOffset {
            remoteCursorVisualOffset = nextOffset
        }
        if positionUpdate {
            let nextPosition: CGPoint? = (positionValid && displayIndex == selectedDisplay)
                ? CGPoint(x: CGFloat(min(max(x, 0), 1)), y: CGFloat(min(max(y, 0), 1)))
                : nil
            if remoteCursorPosition != nextPosition {
                remoteCursorPosition = nextPosition
                remoteCursorPositionRevision &+= 1
            }
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveClipboardText text: String) {
        guard hasNetworkConsent, isConnected, !viewOnly else { return }
        receivedClipboard = text
        clipboardStatus = NSLocalizedString("已接收远端剪贴板", comment: "")
        if clipboardSyncEnabled, canSyncClipboard, !syncLocalClipboard() {
            copyReceivedClipboard()
            if !suppressClipboardToast {
                latestClipboardToast = NSLocalizedString("已自动同步电脑剪贴板内容到本机", comment: "")
            }
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didReceiveExtendedHostCapabilities supportsFileBrowser: Bool,
                   preciseWheel supportsPreciseWheel: Bool) {
        if self.supportsFileBrowser != supportsFileBrowser {
            self.supportsFileBrowser = supportsFileBrowser
        }
        if self.supportsPreciseWheel != supportsPreciseWheel {
            self.supportsPreciseWheel = supportsPreciseWheel
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveCursorCaptureControlSupported supported: Bool) {
        if self.supportsCursorCaptureControl != supported {
            self.supportsCursorCaptureControl = supported
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didReceiveCursorRenderMode renderMode: Int,
                   hiddenReason: Int,
                   visible: Bool,
                   positionUpdate: Bool,
                   positionValid: Bool,
                   x: Float,
                   y: Float,
                   display displayIndex: Int) {
        let terminalOpen = Thread.isMainThread ? MainActor.assumeIsolated { UuTerminalController.shared.isPresented } : false
        guard sessionVisible, !terminalOpen else { return }
        remoteCursorStateSnapshot = RemoteCursorStateSnapshot(
            visible: visible,
            renderMode: renderMode,
            hiddenReason: hiddenReason,
            positionUpdate: positionUpdate,
            positionValid: positionValid,
            x: x,
            y: y,
            displayIndex: displayIndex,
            revision: remoteCursorStateSnapshot.revision &+ 1
        )
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveRemoteTerminalSupported supported: Bool) {
        if self.supportsRemoteTerminal != supported {
            self.supportsRemoteTerminal = supported
        }
        guard terminalOnly, isConnected, !terminalOnlyDelivered else { return }
        terminalOnlyProbeTask?.cancel()
        terminalOnlyProbeTask = nil
        if supported {
            deliverTerminalOnlyReadyIfNeeded()
        } else {
            let targetID = activeRemoteID
            let handled = onTerminalOnlyFailed?(targetID, NSLocalizedString("远端主机关闭了免 SSH 终端", comment: "")) ?? false
            resetConnection()
            if !handled {
                connectionFailureMessage = NSLocalizedString("远端主机已关闭免 SSH 远程终端，请在该主机安全设置中开启，或配置 SSH 通道。", comment: "")
            }
        }
    }

    private func deliverTerminalOnlyReadyIfNeeded() {
        guard terminalOnly, !terminalOnlyDelivered else { return }
        terminalOnlyDelivered = true
        isProbingTerminalOnly = false
        terminalOnlyProbeTask?.cancel()
        terminalOnlyProbeTask = nil
        onTerminalOnlyReady?(activeRemoteID, currentHostDisplayName)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveTerminalFrame frame: Data) {
        guard hasNetworkConsent, isConnected else { return }
        onReceiveTerminalFrame?(frame)
    }

    func sendTerminalFrame(_ data: Data) {
        guard hasNetworkConsent, isConnected, !viewOnly, !data.isEmpty else { return }
        bridge.sendTerminalFrame(data)
    }

    func sendTerminalOobSignal(termNum: UInt16, signalCode: Int32) {
        guard hasNetworkConsent, isConnected, !viewOnly else { return }
        bridge.sendTerminalOobSignal(signalCode, termNum: termNum)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveFileBrowserEvent eventJSON: Data) {
        guard hasNetworkConsent, isConnected else { return }
        latestFileBrowserEvent = eventJSON
        fileBrowserEventRevision &+= 1
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didReceiveServiceAvailable available: Bool,
                   interactiveStage stage: String) {
        guard hasNetworkConsent, isConnecting || isConnected else { return }
        if remoteServiceAvailable != available {
            remoteServiceAvailable = available
        }
        let terminalOpen = Thread.isMainThread ? MainActor.assumeIsolated { UuTerminalController.shared.isPresented } : false
        guard sessionVisible, !terminalOpen else { return }
        let wasAvailable = privacyScreen.userDesktop
        privacyScreen.setInteractiveStage(stage)
        if wasAvailable != privacyScreen.userDesktop {
            displayResolutions.invalidateViewport()
            scheduleDisplayFollow()
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge, didSendSecureAttention success: Bool) {
        guard hasNetworkConsent, isConnected else { return }
        controlStatus = success ? NSLocalizedString("已发送 Ctrl+Alt+Del", comment: "") : NSLocalizedString("指令发送失败，请重试", comment: "")
        keyboardInputStatus = controlStatus
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didUpdateFile id: UInt32, name: String, progress: Double,
                   sending: Bool, completedURL: URL?) {
        guard hasNetworkConsent, isConnected || sessionVisible else { return }
        transfers.update(id: id, name: name, progress: progress, sending: sending, url: completedURL)
        let now = Date()
        if let fileURL = completedURL {
            let fname = fileURL.lastPathComponent
            if let idx = fileTransferRecords.firstIndex(where: {
                $0.name == fname && !$0.sending && !$0.failed
            }) {
                fileTransferRecords[idx].progress = 1.0
                fileTransferRecords[idx].completedURL = fileURL
                fileTransferRecords[idx].updatedAt = now
            } else {
                fileTransferRecords.insert(UuFileTransferRecord(
                    id: UUID(),
                    name: fname,
                    progress: 1.0,
                    sending: false,
                    failed: false,
                    completedURL: fileURL,
                    updatedAt: now
                ), at: 0)
            }
            return
        }
        if let idx = fileTransferRecords.firstIndex(where: {
            $0.name == name && $0.sending == sending && !$0.failed && $0.progress < 1.0
        }) {
            if progress < 0 {
                fileTransferRecords[idx].failed = true
                fileTransferRecords[idx].progress = 0
            } else {
                fileTransferRecords[idx].progress = min(max(progress, 0), 1)
            }
            fileTransferRecords[idx].updatedAt = now
        } else {
            fileTransferRecords.insert(UuFileTransferRecord(
                id: UUID(),
                name: name,
                progress: progress < 0 ? 0 : min(max(progress, 0), 1),
                sending: sending,
                failed: progress < 0,
                completedURL: nil,
                updatedAt: now
            ), at: 0)
        }
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didUpdateRemoteVideoEncoder encoder: String, captureMethod: String) {
        guard hasNetworkConsent, isConnected else { return }
        networkStatistics.receiveVideoStatus(encoder: encoder, captureMethod: captureMethod)
    }

    func rtcBridge(_ bridge: CrossDeskRTCBridge,
                   didUpdateNetworkStats stats: CrossDeskNetworkStats,
                   localDecoder: String, localEndpoint: String, remoteEndpoint: String) {
        guard hasNetworkConsent, isConnected else { return }
        func traffic(_ value: CrossDeskTrafficStats) -> RemoteTrafficStatistics {
            RemoteTrafficStatistics(inboundBitrate: value.inboundBitrate,
                                    outboundBitrate: value.outboundBitrate,
                                    lossRate: value.lossRate)
        }
        let mode: RemoteNetworkReport.Mode
        switch stats.traversalMode {
        case .direct: mode = .direct
        case .relay: mode = .relay
        default: mode = .unknown
        }
        networkStatistics.receive(RemoteNetworkReport(
            video: traffic(stats.video), audio: traffic(stats.audio),
            data: traffic(stats.data), total: traffic(stats.total), mode: mode,
            srtpActive: stats.srtpActive.boolValue, rttMilliseconds: stats.rttMilliseconds,
            localVideoDecoder: localDecoder, localEndpoint: localEndpoint, remoteEndpoint: remoteEndpoint,
            relayProtocol: withUnsafeBytes(of: stats.relayProtocol) {
                String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self)
            }
        ), at: ProcessInfo.processInfo.systemUptime)
    }

    // Called after the exact frame enters AVSampleBufferDisplayLayer. Keep this
    // accumulator unpublished: submitting pixels occurs during a SwiftUI update.
    func recordVideoFrameSubmission(id: UInt64, captureUptime: TimeInterval) {
        guard isConnected, !videoWasBackgrounded, id == videoFrames.latest?.id else { return }
        if resizeFrameTask != nil { resizeFrame = videoFrames.latest }
        networkStatistics.recordSubmittedFrame(id: id, captureUptime: captureUptime,
                                               at: ProcessInfo.processInfo.systemUptime)
    }

    var networkSnapshot: RemoteNetworkSnapshot {
        guard isConnected else { return RemoteNetworkSnapshot() }
        return networkStatistics.displaySnapshot(at: ProcessInfo.processInfo.systemUptime)
    }

    var videoStatus: String {
        return isConnected ? NSLocalizedString("正在取回远程画面…", comment: "") : NSLocalizedString("等待连接", comment: "")
    }
}
