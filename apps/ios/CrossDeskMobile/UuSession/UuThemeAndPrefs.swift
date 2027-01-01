import Combine
import GameController
import SwiftUI
import UIKit

enum UuColors {
    static let brandBlue = LGColors.blue
    static let selectedBorderBlue = Color(red: 0.404, green: 0.855, blue: 0.988) // #67DAFC
    static let navBarBg = Color(red: 0.027, green: 0.055, blue: 0.102).opacity(0.68)
    static let drawerBg = Color(red: 0.031, green: 0.063, blue: 0.114).opacity(0.78)
    static let cardDarkBg = LGColors.drawerInsetCard
    static let cardDarkElevated = Color(red: 0.729, green: 0.902, blue: 0.992).opacity(0.11)
    static let editorDarkBg = LGColors.canvasBase
    static let keyboardDarkBg = Color(red: 0.031, green: 0.063, blue: 0.114).opacity(0.84)
    static let keycapBg = Color(red: 0.82, green: 0.93, blue: 1.0).opacity(0.13)
    static let keycapSpecialBg = Color(red: 0.72, green: 0.88, blue: 1.0).opacity(0.07)
    static let floatingBallBg = Color(red: 0.035, green: 0.075, blue: 0.133).opacity(0.72)
    static let vkCapsuleFill = Color(red: 0.035, green: 0.075, blue: 0.133).opacity(0.42)

    static let textPrimaryDark = LGColors.inkPrimary
    static let textSecondaryDark = LGColors.inkSecondary
    static let textMutedDark = LGColors.inkTertiary
    static let dividerDark = LGColors.hairlineDivider

    // Unified Glacier Mist Adaptive Fullscreen Page Tokens (Plan Library & File Transfer)
    static let lightPageBg = LGColors.canvasBase
    static let lightCardBg = LGColors.insetCard
    static let lightSubtleBg = LGColors.segmentTrack
    static let textPrimaryLight = LGColors.inkPrimary
    static let textSecondaryLight = LGColors.inkSecondary
    static let dangerRed = LGColors.coral
    static let warningYellowBg = Color(red: 0.18, green: 0.13, blue: 0.04).opacity(0.86)
    static let warningYellowText = LGColors.amber
}

struct UuIconView: View {
    let name: String
    var size: CGFloat = 20
    var tint: Color = .white

    var body: some View {
        if name.hasPrefix("sf:") {
            Image(systemName: String(name.dropFirst(3)))
                .resizable()
                .scaledToFit()
                .foregroundStyle(tint)
                .frame(width: size, height: size)
        } else if UIImage(named: name) != nil {
            Image(name)
                .renderingMode(.template)
                .resizable()
                .scaledToFit()
                .foregroundStyle(tint)
                .frame(width: size, height: size)
        } else {
            Image(systemName: "circle.grid.2x2")
                .resizable()
                .scaledToFit()
                .foregroundStyle(tint)
                .frame(width: size, height: size)
        }
    }
}

struct UuViewportSnapshot: Equatable {
    var scale: CGFloat = 1.0
    var tx: CGFloat = 0.0
    var ty: CGFloat = 0.0
    var frameLeft: CGFloat = 0.0
    var frameTop: CGFloat = 0.0
    var frameWidth: CGFloat = 1.0
    var frameHeight: CGFloat = 1.0
    var cursorU: CGFloat = 0.5
    var cursorV: CGFloat = 0.5
    var cursorX: CGFloat = 0.0
    var cursorY: CGFloat = 0.0
    var cursorVisible: Bool = true
}

final class UuPrefsStore: ObservableObject {
    static let autoHideWhenVk = 0
    static let autoHideAlways = 1
    static let autoHideNever = 2

    // Landscape right-edge peripheral rail mode
    static let rightRailOff = 0
    static let rightRailScrollOnly = 1
    static let rightRailFull = 2

    private let ud = UserDefaults.standard

    @Published var baseControlMode: Int {
        didSet { ud.set(baseControlMode, forKey: "uu.ios.base_control_mode") }
    }
    @Published var keymappingEnabled: Bool {
        didSet { ud.set(keymappingEnabled, forKey: "uu.ios.keymapping_enabled") }
    }
    @Published var virtualMouseVisible: Bool {
        didSet { ud.set(virtualMouseVisible, forKey: "uu.ios.virtual_mouse_visible") }
    }
    @Published var toolbarAutoHidePolicy: Int {
        didSet { ud.set(toolbarAutoHidePolicy, forKey: "uu.ios.toolbar_auto_hide") }
    }
    @Published var landscapeRightRailMode: Int {
        didSet { ud.set(landscapeRightRailMode, forKey: "uu.ios.landscape_right_rail_mode") }
    }
    @Published var landscapeRightRailCollapsed: Bool {
        didSet { ud.set(landscapeRightRailCollapsed, forKey: "uu.ios.landscape_right_rail_collapsed") }
    }
    @Published var pinMicrophoneToTopBar: Bool {
        didSet { ud.set(pinMicrophoneToTopBar, forKey: "uu.ios.pin_mic_top_bar") }
    }

    // D5 Optional Enhancements + Advanced Options
    @Published var longPressRightClick: Bool {
        didSet { ud.set(longPressRightClick, forKey: "uu.ios.d5_long_press_right") }
    }
    @Published var floatingPcKeyboard: Bool {
        didSet { ud.set(floatingPcKeyboard, forKey: "uu.ios.d5_floating_kb") }
    }
    @Published var floatingKeyboardScale: Double {
        didSet { ud.set(floatingKeyboardScale, forKey: "uu.ios.d5_floating_kb_scale") }
    }
    @Published var persistentModifierLock: Bool {
        didSet { ud.set(persistentModifierLock, forKey: "uu.ios.d5_persistent_mod") }
    }
    @Published var invertWheel: Bool {
        didSet { ud.set(invertWheel, forKey: "uu.ios.invert_wheel") }
    }
    /// Unified Virtual Mouse style: 0 = FreeCursor (default), 1 = CenteredPan.
    @Published var virtualMouseStyle: Int {
        didSet { ud.set(virtualMouseStyle == 1 ? 1 : 0, forKey: "uu.ios.virtual_mouse_style") }
    }
    /// Unified Smart Mouse mode for external physical mice: 0 = Smart (default), 1 = Controller, 2 = Controlled.
    @Published var physicalMouseMode: Int {
        didSet { ud.set(physicalMouseMode, forKey: "uu.ios.physical_mouse_mode") }
    }
    /// Relative game mouse speed percentage (20..300, default 100).
    @Published var gameMouseSpeedPercent: Int {
        didSet { ud.set(gameMouseSpeedPercent, forKey: "uu.ios.game_mouse_speed_pct") }
    }
    @Published var adaptiveAntiOcclusion: Bool {
        didSet { ud.set(adaptiveAntiOcclusion, forKey: "uu.ios.anti_occlusion") }
    }
    @Published var showNetworkHud: Bool {
        didSet { ud.set(showNetworkHud, forKey: "uu.ios.show_network_hud") }
    }
    @Published var lockOnDisconnect: Bool {
        didSet { ud.set(lockOnDisconnect, forKey: "uu.ios.lock_on_disconnect") }
    }

    // Physical Keyboard Remapping
    @Published var rightCtrlToWin: Bool {
        didSet { ud.set(rightCtrlToWin, forKey: "uu.ios.phys_rctrl_win") }
    }
    @Published var rightAltToEsc: Bool {
        didSet { ud.set(rightAltToEsc, forKey: "uu.ios.phys_ralt_esc") }
    }
    @Published var leftAltCapsToTab: Bool {
        didSet { ud.set(leftAltCapsToTab, forKey: "uu.ios.phys_alt_caps_tab") }
    }

    // Floating Ball Placement
    @Published var floatingBallEdge: Int {
        didSet { ud.set(floatingBallEdge, forKey: "uu.ios.ball_edge") }
    }
    @Published var floatingBallRatio: Double {
        didSet { ud.set(floatingBallRatio, forKey: "uu.ios.ball_ratio") }
    }
    @Published var onboardingSeen: Bool {
        didSet { ud.set(onboardingSeen, forKey: "uu.ios.onboarding_seen") }
    }

    // Global VK Settings
    @Published var vkOpacityPct: Int {
        didSet { ud.set(vkOpacityPct, forKey: "uu.ios.vk_opacity") }
    }
    @Published var vkDisplayScale: Double {
        didSet { ud.set(vkDisplayScale, forKey: "uu.ios.vk_scale") }
    }
    @Published var vkCameraSensitivity: Int {
        didSet { ud.set(vkCameraSensitivity, forKey: "uu.ios.vk_cam_sens") }
    }
    @Published var vkPinchZoomEnabled: Bool {
        didSet { ud.set(vkPinchZoomEnabled, forKey: "uu.ios.vk_pinch") }
    }
    @Published var vkClickVibrate: Bool {
        didSet { ud.set(vkClickVibrate, forKey: "uu.ios.vk_vibrate") }
    }
    @Published var activeVkPlanId: String {
        didSet { ud.set(activeVkPlanId, forKey: "uu.ios.active_vk_plan_id") }
    }
    @Published var shortcutsRevision: Int = 0
    @Published var vkPlansRevision: Int = 0

    init() {
        baseControlMode = min(2, max(0, ud.object(forKey: "uu.ios.base_control_mode") as? Int ?? 0))
        keymappingEnabled = ud.bool(forKey: "uu.ios.keymapping_enabled")
        virtualMouseVisible = ud.bool(forKey: "uu.ios.virtual_mouse_visible")
        toolbarAutoHidePolicy = min(2, max(0, ud.object(forKey: "uu.ios.toolbar_auto_hide") as? Int ?? 0))
        landscapeRightRailMode = min(2, max(0, ud.object(forKey: "uu.ios.landscape_right_rail_mode") as? Int ?? Self.rightRailFull))
        landscapeRightRailCollapsed = ud.bool(forKey: "uu.ios.landscape_right_rail_collapsed")
        pinMicrophoneToTopBar = ud.object(forKey: "uu.ios.pin_mic_top_bar") as? Bool ?? true

        longPressRightClick = ud.bool(forKey: "uu.ios.d5_long_press_right")
        floatingPcKeyboard = ud.bool(forKey: "uu.ios.d5_floating_kb")
        floatingKeyboardScale = min(1.0, max(0.75, ud.object(forKey: "uu.ios.d5_floating_kb_scale") as? Double ?? 0.90))
        persistentModifierLock = ud.bool(forKey: "uu.ios.d5_persistent_mod")
        invertWheel = ud.bool(forKey: "uu.ios.invert_wheel")
        if let savedStyle = ud.object(forKey: "uu.ios.virtual_mouse_style") as? Int {
            virtualMouseStyle = (savedStyle == 1) ? 1 : 0
        } else {
            virtualMouseStyle = ud.bool(forKey: "uu.ios.fixed_mouse_ptr") ? 1 : 0
        }
        physicalMouseMode = min(2, max(0, ud.object(forKey: "uu.ios.physical_mouse_mode") as? Int ?? 0))
        gameMouseSpeedPercent = min(300, max(20, ud.object(forKey: "uu.ios.game_mouse_speed_pct") as? Int ?? 100))
        adaptiveAntiOcclusion = ud.object(forKey: "uu.ios.anti_occlusion") as? Bool ?? true
        showNetworkHud = ud.bool(forKey: "uu.ios.show_network_hud")
        lockOnDisconnect = ud.bool(forKey: "uu.ios.lock_on_disconnect")

        rightCtrlToWin = ud.object(forKey: "uu.ios.phys_rctrl_win") as? Bool ?? true
        rightAltToEsc = ud.bool(forKey: "uu.ios.phys_ralt_esc")
        leftAltCapsToTab = ud.object(forKey: "uu.ios.phys_alt_caps_tab") as? Bool ?? true

        floatingBallEdge = ud.object(forKey: "uu.ios.ball_edge") as? Int ?? 1
        floatingBallRatio = min(0.92, max(0.08, ud.object(forKey: "uu.ios.ball_ratio") as? Double ?? 0.35))
        onboardingSeen = ud.bool(forKey: "uu.ios.onboarding_seen")

        vkOpacityPct = min(100, max(10, ud.object(forKey: "uu.ios.vk_opacity") as? Int ?? 85))
        vkDisplayScale = min(3.0, max(0.5, ud.object(forKey: "uu.ios.vk_scale") as? Double ?? 1.0))
        vkCameraSensitivity = min(100, max(0, ud.object(forKey: "uu.ios.vk_cam_sens") as? Int ?? 50))
        vkPinchZoomEnabled = ud.bool(forKey: "uu.ios.vk_pinch")
        vkClickVibrate = ud.object(forKey: "uu.ios.vk_vibrate") as? Bool ?? true
        activeVkPlanId = ud.string(forKey: "uu.ios.active_vk_plan_id") ?? "default_pc"
    }

    static func normalizePlatformKey(_ platform: String) -> String {
        let low = platform.lowercased()
        if low.contains("mac") { return "macos" }
        if low.contains("linux") { return "linux" }
        return "windows"
    }

    func loadShortcuts(for platform: String) -> [[String: Any]] {
        let key = "uu.ios.shortcuts." + Self.normalizePlatformKey(platform)
        if let raw = ud.string(forKey: key),
           let data = raw.data(using: .utf8),
           let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]],
           !arr.isEmpty {
            return arr
        }
        let catStr = UuSessionBridge.staticCatalogJSON(forPlatform: Self.normalizePlatformKey(platform))
        if let data = catStr.data(using: .utf8),
           let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
           let defaults = obj["defaultShortcuts"] as? [[String: Any]] {
            return defaults
        }
        return []
    }

    func saveShortcuts(_ items: [[String: Any]], for platform: String) {
        let key = "uu.ios.shortcuts." + Self.normalizePlatformKey(platform)
        if let data = try? JSONSerialization.data(withJSONObject: items),
           let raw = String(data: data, encoding: .utf8) {
            ud.set(raw, forKey: key)
        }
        shortcutsRevision &+= 1
    }

    func resetShortcuts(for platform: String) {
        ud.removeObject(forKey: "uu.ios.shortcuts." + Self.normalizePlatformKey(platform))
        shortcutsRevision &+= 1
    }

    struct BuiltinPlanMeta: Identifiable, Hashable {
        let planId: String
        let name: String
        let category: String
        let tags: String
        let widgetCount: Int
        let has3dView: Bool
        var id: String { planId }
    }

    private static var cachedBuiltinCatalog: [BuiltinPlanMeta]?
    private static var cachedBuiltinById: [String: BuiltinPlanMeta]?

    static func loadBuiltinVkCatalog() -> [BuiltinPlanMeta] {
        if let cached = cachedBuiltinCatalog { return cached }
        let raw = UuSessionBridge.builtinVkPlanCatalogJSON()
        var list: [BuiltinPlanMeta] = []
        var byId: [String: BuiltinPlanMeta] = [:]
        if let data = raw.data(using: .utf8),
           let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] {
            list.reserveCapacity(arr.count)
            for o in arr {
                guard let pid = o["plan_id"] as? String, !pid.isEmpty else { continue }
                let m = BuiltinPlanMeta(
                    planId: pid,
                    name: (o["name"] as? String) ?? L10n.tr("未命名方案"),
                    category: (o["category"] as? String) ?? "通用",
                    tags: (o["tags"] as? String) ?? "",
                    widgetCount: (o["widget_count"] as? Int) ?? 0,
                    has3dView: (o["has_3d_view"] as? Bool) ?? false
                )
                list.append(m)
                byId[pid] = m
            }
        }
        cachedBuiltinById = byId
        cachedBuiltinCatalog = list
        return list
    }

    static func isBuiltinVkPlanId(_ planId: String) -> Bool {
        if planId.isEmpty { return false }
        if planId == "default_pc" || planId == "single_joystick" || planId.hasPrefix("uu_") {
            return true
        }
        _ = loadBuiltinVkCatalog()
        return cachedBuiltinById?[planId] != nil
    }

    static func loadBuiltinVkPlan(id planId: String) -> [String: Any]? {
        let raw = UuSessionBridge.builtinVkPlanJSON(forId: planId)
        guard !raw.isEmpty,
              let data = raw.data(using: .utf8),
              let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            return nil
        }
        return normalizeWidgetIds(in: obj)
    }

    static func normalizeWidgetIds(in plan: [String: Any]) -> [String: Any] {
        var copy = plan
        guard var arr = copy["virtual_keys"] as? [[String: Any]] else { return copy }
        var used = Set<Int>()
        var origToNew: [String: Int] = [:]
        var nextId = 1
        for idx in arr.indices {
            let rawId = arr[idx]["id"]
            var assigned = 0
            if let num = rawId as? Int, num > 0, !used.contains(num) {
                assigned = num
            } else if let num = rawId as? NSNumber, !(rawId is Bool), num.intValue > 0, !used.contains(num.intValue) {
                assigned = num.intValue
            }
            if assigned <= 0 {
                while used.contains(nextId) { nextId += 1 }
                assigned = nextId
                nextId += 1
            }
            used.insert(assigned)
            nextId = max(nextId, assigned + 1)
            if let s = rawId as? String, !s.isEmpty {
                origToNew[s] = assigned
            } else if let n = rawId as? Int {
                origToNew[String(n)] = assigned
            } else if let n = rawId as? NSNumber {
                origToNew[n.stringValue] = assigned
            }
            arr[idx]["id"] = assigned
        }
        for idx in arr.indices {
            guard var col = arr[idx]["collection_info"] as? [String: Any],
                  let rawOwner = col["owner_id"] else { continue }
            let key: String
            if let s = rawOwner as? String { key = s }
            else if let n = rawOwner as? Int { key = String(n) }
            else if let n = rawOwner as? NSNumber { key = n.stringValue }
            else { continue }
            if let mapped = origToNew[key] {
                col["owner_id"] = mapped
                arr[idx]["collection_info"] = col
            }
        }
        copy["virtual_keys"] = arr
        return copy
    }

    func syncFromSessionPreferences(_ preferences: MobileSessionPreferences) {
        let mode = preferences.unifiedControlMode
        if mode == 2 {
            keymappingEnabled = true
            baseControlMode = UuSessionController.modeNormalTouch
        } else if mode == 1 {
            keymappingEnabled = false
            baseControlMode = UuSessionController.modeNormalPointer
        } else {
            keymappingEnabled = false
            baseControlMode = preferences.nativeTouch
                ? UuSessionController.modeRawMultiTouch
                : UuSessionController.modeNormalTouch
        }
        virtualMouseVisible = preferences.virtualMouseVisible
        virtualMouseStyle = preferences.virtualMouseStyle
        invertWheel = preferences.invertWheel
        physicalMouseMode = preferences.physicalMouseMode
        gameMouseSpeedPercent = preferences.gameMouseSpeedPercent
    }

    func activeVkPlanName() -> String {
        let id = activeVkPlanId
        for p in loadUserVkPlans() where (p["plan_id"] as? String) == id {
            if let name = (p["config_info"] as? [String: Any])?["name"] as? String, !name.isEmpty {
                return name
            }
        }
        _ = Self.loadBuiltinVkCatalog()
        if let meta = Self.cachedBuiltinById?[id] {
            return meta.name
        }
        return L10n.tr("默认键鼠方案")
    }

    func loadUserVkPlans() -> [[String: Any]] {
        var out: [[String: Any]] = []
        if let raw = ud.string(forKey: "uu.ios.user_vk_plans_v1"),
           let data = raw.data(using: .utf8),
           let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] {
            for p in arr {
                let pid = p["plan_id"] as? String ?? ""
                if !Self.isBuiltinVkPlanId(pid) {
                    out.append(Self.normalizeWidgetIds(in: p))
                }
            }
        }
        return out
    }

    func loadAllVkPlans() -> [[String: Any]] {
        var out: [[String: Any]] = []
        if let def = Self.loadBuiltinVkPlan(id: "default_pc") {
            out.append(def)
        }
        out.append(contentsOf: loadUserVkPlans())
        return out
    }

    func saveUserVkPlans(_ plans: [[String: Any]]) {
        let userPlans = plans.filter { p in
            let id = p["plan_id"] as? String ?? ""
            let src = (p["config_info"] as? [String: Any])?["source"] as? String ?? ""
            return !Self.isBuiltinVkPlanId(id) && src != "builtin"
        }
        if let data = try? JSONSerialization.data(withJSONObject: userPlans),
           let raw = String(data: data, encoding: .utf8) {
            ud.set(raw, forKey: "uu.ios.user_vk_plans_v1")
        }
        vkPlansRevision &+= 1
    }

    func findVkPlan(id: String) -> [String: Any] {
        if !id.isEmpty {
            if let found = loadUserVkPlans().first(where: { ($0["plan_id"] as? String) == id }) {
                return found
            }
            if let builtin = Self.loadBuiltinVkPlan(id: id) {
                return builtin
            }
        }
        return Self.loadBuiltinVkPlan(id: "default_pc") ?? [:]
    }

    @discardableResult
    func upsertUserVkPlan(_ plan: [String: Any]) -> [String: Any] {
        var copy = plan
        var id = copy["plan_id"] as? String ?? ""
        var info = (copy["config_info"] as? [String: Any]) ?? [:]
        if id.isEmpty || Self.isBuiltinVkPlanId(id) || (info["source"] as? String) == "builtin" {
            id = "plan_" + String(UUID().uuidString.prefix(8)).lowercased()
            copy["plan_id"] = id
            let curName = info["name"] as? String ?? ""
            if curName.isEmpty {
                info["name"] = L10n.tr("我的方案")
            }
        }
        info["source"] = "custom"
        copy["config_info"] = info
        copy = Self.normalizeWidgetIds(in: copy)

        var userPlans = loadUserVkPlans()
        if let idx = userPlans.firstIndex(where: { ($0["plan_id"] as? String) == id }) {
            userPlans[idx] = copy
        } else {
            userPlans.append(copy)
        }
        saveUserVkPlans(userPlans)
        return copy
    }

    func deleteUserVkPlan(id: String) {
        guard !Self.isBuiltinVkPlanId(id) else { return }
        var userPlans = loadUserVkPlans()
        userPlans.removeAll { ($0["plan_id"] as? String) == id }
        saveUserVkPlans(userPlans)
        if activeVkPlanId == id {
            activeVkPlanId = "default_pc"
        }
    }
}

/// SwiftUI coordinator driving UuSessionBridge, wakeup timer, haptics, and outbound wire dispatch.
@MainActor
final class UuSessionController: ObservableObject {
    static let modeNormalTouch = 0
    static let modeNormalPointer = 1
    static let modeRawMultiTouch = 2
    static let modeKeymappingVk = 3
    static let modeViewOnly = 4

    static let sysShowDesktop = 0
    static let sysShowAllWindows = 1
    static let sysTaskManager = 2
    static let sysLockWorkstation = 3
    static let sysCtrlAltDel = 4

    let bridge = UuSessionBridge()
    let physicalKeyboard = RemotePhysicalKeyboard()
    @Published var viewport = UuViewportSnapshot()
    @Published var keyboardPanelVisible = false
    @Published var shortcutEditorOpen = false
    @Published var keyboardTabIndex = 0 // 0=输入法, 1=快捷键, 2=电脑键盘
    @Published var controlCenterVisible = false
    @Published var toastMessage: String?
    @Published var vkRuntimeRevision: UInt64 = 0
    @Published var modifierStateRevision: UInt64 = 0
    @Published var hardwareMouseConnected = false
    @Published var physicalPointerLocked = false
    @Published var smartMouseLockState = 0
    @Published var connectedPeripheralNames: [String] = []

    private weak var session: RemoteSessionModel?
    private weak var prefs: UuPrefsStore?
    private(set) var keyboardOcclusionTopPt: CGFloat = 0
    private var tickTimer: Timer?
    private var toastClearWork: DispatchWorkItem?
    private let hapticGen = UIImpactFeedbackGenerator(style: .light)
    private var gcObservers: [NSObjectProtocol] = []
    private var pointerLockObserver: NSObjectProtocol?

    nonisolated static func nowMs() -> Int64 {
        Int64(ProcessInfo.processInfo.systemUptime * 1000.0)
    }

    func attach(session: RemoteSessionModel, prefs: UuPrefsStore) {
        self.session = session
        self.prefs = prefs
        physicalKeyboard.send = { [weak session] code, down in
            session?.sendKeyState(code, isDown: down)
        }
        prefs.syncFromSessionPreferences(session.preferences)
        hapticGen.prepare()
        syncSettingsFromPrefs()
        syncHostCapabilities()
        syncKeyboardMappingState()
        loadActivePlanFromPrefs()
        setupGameControllerObservers()
        setupPointerLockObserver()
    }

    func detach() {
        tickTimer?.invalidate()
        tickTimer = nil
        physicalKeyboard.releaseAll()
        for obs in gcObservers {
            NotificationCenter.default.removeObserver(obs)
        }
        gcObservers.removeAll()
        if let obs = pointerLockObserver {
            NotificationCenter.default.removeObserver(obs)
            pointerLockObserver = nil
        }
        UuPointerLockCoordinator.shared.setPrefersLocked(false)
        physicalPointerLocked = false
        smartMouseLockState = 0
        dispatchBatch(bridge.onPauseOrBackground(Self.nowMs()))
    }

    func syncKeyboardMappingState() {
        guard let session else { return }
        let customActive = !session.keyboardProfile.isEmpty && !(prefs?.keymappingEnabled ?? false)
        physicalKeyboard.swapCtrlAndCommand = !customActive && session.swapCtrlAndCommand
        physicalKeyboard.mappedTypingKeys = customActive ? session.mappedTypingKeys : []
        physicalKeyboard.mappedShortcuts = customActive ? session.mappedShortcuts : []
    }

    func syncRemoteCursor(_ position: CGPoint?) {
        guard let pos = position else { return }
        dispatchBatch(bridge.syncRemoteCursorU(Float(pos.x), v: Float(pos.y)))
    }

    func handleHardwarePresses(_ presses: Set<UIPress>, down: Bool,
                               allowNewPress: (UIKey) -> Bool = { _ in true }) -> Set<UIPress> {
        guard let session, session.isConnected, !session.viewOnly else {
            if !down { physicalKeyboard.releaseAll() }
            return presses
        }
        syncKeyboardMappingState()
        let customActive = !session.keyboardProfile.isEmpty && !(prefs?.keymappingEnabled ?? false)
        var filtered = presses
        // Intercept Ctrl+Option+Return (aligned with Desktop Ctrl+Alt/Option+Enter)
        // to toggle physical mouse lock on iPadOS/iOS.
        for press in presses {
            guard let key = press.key else { continue }
            if key.keyCode == .keyboardReturnOrEnter &&
                key.modifierFlags.contains(.control) &&
                key.modifierFlags.contains(.alternate) {
                if down && hardwareMouseConnected {
                    onToggleMouseLockShortcut()
                }
                filtered.remove(press)
            }
        }
        if filtered.isEmpty { return [] }
        if !customActive, let prefs {
            for press in presses {
                guard let usage = press.key?.keyCode else { continue }
                if prefs.rightAltToEsc && usage == .keyboardRightAlt {
                    session.sendKeyState(0x1B, isDown: down)
                    filtered.remove(press)
                } else if prefs.rightCtrlToWin && usage == .keyboardRightControl {
                    session.sendKeyState(0x5B, isDown: down)
                    filtered.remove(press)
                } else if prefs.leftAltCapsToTab && usage == .keyboardCapsLock
                            && (physicalKeyboard.shortcutHeld || press.key?.modifierFlags.contains(.alternate) == true) {
                    session.sendKeyState(0x09, isDown: down)
                    filtered.remove(press)
                }
            }
        }
        if filtered.isEmpty { return [] }
        return physicalKeyboard.unhandledPresses(filtered, down: down, allowNewPress: allowNewPress)
    }

    func syncSettingsFromPrefs() {
        guard let prefs else { return }
        bridge.setEnhancementsWithLongPressRight(
            prefs.longPressRightClick,
            floatingKeyboard: prefs.floatingPcKeyboard,
            persistentModifier: prefs.persistentModifierLock,
            mouseFollow: false,
            antiOcclusion: prefs.adaptiveAntiOcclusion
        )
        bridge.setPointerOptionsWithInvertWheel(
            prefs.invertWheel,
            fixedMousePointer: prefs.virtualMouseStyle == 1,
            fixedPicture: false
        )
        bridge.setVirtualMouseStyle(prefs.virtualMouseStyle)
        bridge.setGameMouseSpeedPercent(prefs.gameMouseSpeedPercent)
        dispatchBatch(bridge.setUserMouseMode(prefs.physicalMouseMode, nowMs: Self.nowMs()))
        bridge.setPhysicalKeySettingsWithRightCtrlToWin(
            prefs.rightCtrlToWin,
            rightAltToEsc: prefs.rightAltToEsc,
            leftAltCapsToTab: prefs.leftAltCapsToTab
        )
        bridge.setVkGlobalSettingsWithOpacity(
            prefs.vkOpacityPct,
            scale: Float(prefs.vkDisplayScale),
            cameraSensitivity: prefs.vkCameraSensitivity,
            pinchZoom: prefs.vkPinchZoomEnabled,
            clickVibrate: prefs.vkClickVibrate
        )
        if let session, session.viewOnly {
            dispatchBatch(bridge.setViewOnly(true, nowMs: Self.nowMs()))
        } else {
            dispatchBatch(bridge.setViewOnly(false, nowMs: Self.nowMs()))
            if prefs.keymappingEnabled {
                dispatchBatch(bridge.setControlMode(prefs.baseControlMode, nowMs: Self.nowMs()))
                dispatchBatch(bridge.setKeymappingEnabled(true, nowMs: Self.nowMs()))
            } else {
                dispatchBatch(bridge.setKeymappingEnabled(false, nowMs: Self.nowMs()))
                dispatchBatch(bridge.setControlMode(prefs.baseControlMode, nowMs: Self.nowMs()))
            }
        }
    }

    func syncHostCapabilities() {
        guard let session else { return }
        bridge.setHostCapabilitiesForPlatform(
            session.remotePlatform.rawValue,
            relativeMouse: session.supportsRelativeMouse,
            preciseWheel: session.supportsPreciseWheel,
            nativeTouch: session.supportsNativeTouch,
            textInput: session.supportsTextInput,
            windowsService: session.isWindowsServiceAvailable,
            cursorCaptureControl: session.supportsCursorCaptureControl
        )
    }

    func setUserMouseMode(_ mode: Int) {
        let clamped = min(2, max(0, mode))
        prefs?.physicalMouseMode = clamped
        dispatchBatch(bridge.setUserMouseMode(clamped, nowMs: Self.nowMs()))
        pumpTick()
    }

    func onRemoteCursorState(_ snapshot: RemoteSessionModel.RemoteCursorStateSnapshot) {
        guard let session else { return }
        dispatchBatch(bridge.onRemoteCursorStateVisible(
            snapshot.visible,
            renderMode: snapshot.renderMode,
            hiddenReason: snapshot.hiddenReason,
            positionValid: snapshot.positionValid,
            positionUpdate: snapshot.positionUpdate,
            x: snapshot.x,
            y: snapshot.y,
            displayId: snapshot.displayIndex,
            selectedDisplay: session.selectedDisplay,
            nowMs: Self.nowMs()
        ))
        pumpTick()
    }

    func onPhysicalMouseLockChanged(_ actuallyLocked: Bool) {
        dispatchBatch(bridge.onPhysicalMouseLockChanged(actuallyLocked, nowMs: Self.nowMs()))
        pumpTick()
    }

    func onToggleMouseLockShortcut() {
        dispatchBatch(bridge.onToggleMouseLockShortcutNowMs(Self.nowMs()))
        pumpTick()
    }

    func setUiBlockingForMouseLock(_ blocking: Bool) {
        dispatchBatch(bridge.setUiBlockingForMouseLock(blocking, nowMs: Self.nowMs()))
        pumpTick()
    }

    func onVideoAreaTappedForMouseLock() {
        dispatchBatch(bridge.onVideoAreaTapped(forMouseLockNowMs: Self.nowMs()))
        pumpTick()
    }

    func loadActivePlanFromPrefs() {
        guard let prefs else { return }
        let planObj = prefs.findVkPlan(id: prefs.activeVkPlanId)
        if let data = try? JSONSerialization.data(withJSONObject: planObj),
           let raw = String(data: data, encoding: .utf8) {
            dispatchBatch(bridge.loadVkPlan(raw))
        } else {
            dispatchBatch(bridge.loadVkPlan(""))
        }
        vkRuntimeRevision &+= 1
    }

    func updateContainerMetrics(size: CGSize, safeInsets: EdgeInsets, remoteSize: CGSize, keyboardTopPt: CGFloat? = nil) {
        let scale = UIScreen.main.scale
        let cw = max(1, Int((size.width * scale).rounded()))
        let ch = max(1, Int((size.height * scale).rounded()))
        let rw = remoteSize.width > 0 ? max(1, Int(remoteSize.width.rounded())) : 0
        let rh = remoteSize.height > 0 ? max(1, Int(remoteSize.height.rounded())) : 0
        let inL = Int((safeInsets.leading * scale).rounded())
        let inT = Int((safeInsets.top * scale).rounded())
        let inR = Int((safeInsets.trailing * scale).rounded())
        let inB = Int((safeInsets.bottom * scale).rounded())
        if let explicitKbTop = keyboardTopPt {
            keyboardOcclusionTopPt = max(0, explicitKbTop)
        }
        let kbTopPx = keyboardOcclusionTopPt > 0 ? Int((keyboardOcclusionTopPt * scale).rounded()) : 0
        let batch = bridge.updateMetrics(
            withDensity: Float(scale),
            slop: Float(8.0 * scale),
            containerWidth: cw,
            containerHeight: ch,
            remoteWidth: rw,
            remoteHeight: rh,
            insetLeft: inL,
            insetTop: inT,
            insetRight: inR,
            insetBottom: inB,
            keyboardTop: kbTopPx
        )
        dispatchBatch(batch)
    }

    func updateKeyboardOcclusionTop(_ topPt: CGFloat) {
        let clamped = max(0, topPt)
        if abs(clamped - keyboardOcclusionTopPt) <= 0.5 {
            return
        }
        keyboardOcclusionTopPt = clamped
        let scale = UIScreen.main.scale
        let px = clamped > 0 ? Int((clamped * scale).rounded()) : 0
        dispatchBatch(bridge.setKeyboardOcclusionTop(px))
    }

    func onRemoteVideoSizeChanged(_ size: CGSize) {
        guard size.width > 0, size.height > 0 else { return }
        dispatchBatch(bridge.onRemoteVideoSize(withWidth: Int(size.width), height: Int(size.height)))
    }

    func resetZoom() {
        dispatchBatch(bridge.resetViewportZoom())
    }

    func onPauseOrBackground() {
        tickTimer?.invalidate()
        tickTimer = nil
        physicalKeyboard.releaseAll()
        dispatchBatch(bridge.onPauseOrBackground(Self.nowMs()))
    }

    func onTouchEvent(action: Int, changedId: Int, packedPointsPt: [NSNumber], count: Int) {
        let scale = Float(UIScreen.main.scale)
        var scaled: [NSNumber] = []
        scaled.reserveCapacity(count * 4)
        for i in 0..<min(count, packedPointsPt.count / 4) {
            let base = i * 4
            scaled.append(packedPointsPt[base])
            scaled.append(NSNumber(value: packedPointsPt[base + 1].floatValue * scale))
            scaled.append(NSNumber(value: packedPointsPt[base + 2].floatValue * scale))
            scaled.append(packedPointsPt[base + 3])
        }
        dispatchBatch(bridge.onTouchEvent(action, changedPointerId: changedId, packedPoints: scaled, pointCount: count, nowMs: Self.nowMs()))
        pumpTick()
    }

    func onVirtualMouseMove(dxPt: CGFloat, dyPt: CGFloat) {
        let s = Float(UIScreen.main.scale)
        dispatchBatch(bridge.onVirtualMouseMoveDx(Float(dxPt) * s, dy: Float(dyPt) * s))
    }

    func onVirtualMouseButton(_ button: Int, isDown: Bool) {
        dispatchBatch(bridge.onVirtualMouseButton(button, isDown: isDown))
    }

    func onVirtualMouseScroll(dyPt: CGFloat) {
        let s = Float(UIScreen.main.scale)
        dispatchBatch(bridge.onVirtualMouseScrollDy(Float(dyPt) * s))
    }

    func onVirtualMouseHidden() {
        dispatchBatch(bridge.onVirtualMouseHidden())
    }

    func setVirtualMouseVisible(_ visible: Bool) {
        prefs?.virtualMouseVisible = visible
        session?.editSessionPreferences { $0.virtualMouseVisible = visible }
        if !visible {
            onVirtualMouseHidden()
        }
    }

    func onScreenKey(_ name: String, isDown: Bool, lockGesture: Bool = false) {
        dispatchBatch(bridge.onScreenKey(name, isDown: isDown, lockGesture: lockGesture))
        modifierStateRevision &+= 1
    }

    func setComboMode(_ enabled: Bool) {
        dispatchBatch(bridge.setComboMode(enabled))
        modifierStateRevision &+= 1
    }

    func executeShortcut(_ chord: String) {
        dispatchBatch(bridge.executeShortcut(chord))
    }

    func triggerSystemAction(_ kind: Int) {
        dispatchBatch(bridge.triggerSystemAction(kind))
    }

    func onVkTouch(action: Int, widgetId: Int, xPt: CGFloat, yPt: CGFloat, dxPt: CGFloat, dyPt: CGFloat, wheelRadiusPt: CGFloat) {
        let s = Float(UIScreen.main.scale)
        dispatchBatch(bridge.onVkTouchAction(
            action,
            widgetId: widgetId,
            x: Float(xPt) * s,
            y: Float(yPt) * s,
            dx: Float(dxPt) * s,
            dy: Float(dyPt) * s,
            wheelRadius: Float(wheelRadiusPt) * s,
            nowMs: Self.nowMs()
        ))
        vkRuntimeRevision &+= 1
        pumpTick()
    }

    func showToast(_ message: String) {
        guard !message.isEmpty else { return }
        toastMessage = message
        toastClearWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            self?.toastMessage = nil
        }
        toastClearWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.2, execute: work)
    }

    private func pumpTick() {
        tickTimer?.invalidate()
        tickTimer = nil
        var nextWake: Int64 = 0
        let batch = bridge.tick(Self.nowMs(), nextWakeMs: &nextWake)
        dispatchBatch(batch)
        if (prefs?.keymappingEnabled == true) {
            vkRuntimeRevision &+= 1
        }
        if nextWake > 0 {
            let delaySec = max(0.012, Double(nextWake - Self.nowMs()) / 1000.0)
            tickTimer = Timer.scheduledTimer(withTimeInterval: delaySec, repeats: false) { [weak self] _ in
                self?.pumpTick()
            }
        }
    }

    func dispatchBatch(_ jsonString: String) {
        guard jsonString.count > 2,
              let data = jsonString.data(using: .utf8),
              let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return
        }
        let scale = max(1.0, UIScreen.main.scale)
        for cmd in arr {
            guard let kind = cmd["kind"] as? String else { continue }
            switch kind {
            case "wire":
                let actionType = cmd["actionType"] as? Int ?? -1
                let payload = cmd["payload"] as? String ?? ""
                let bypass = cmd["bypassViewOnly"] as? Bool ?? false
                var focusReq: UInt32 = 0
                let allowAutoKb = !keyboardPanelVisible && !controlCenterVisible && !(prefs?.keymappingEnabled ?? false)
                if actionType == 0, let m = cmd["mouse"] as? [String: Any] {
                    let flag = m["flag"] as? Int ?? 0
                    if flag != 0 {
                        focusReq = session?.focusRequest(release: flag == 2 && allowAutoKb) ?? 0
                    }
                } else if actionType == 17 {
                    let touchRelease = cmd["touchRelease"] as? Bool ?? false
                    focusReq = session?.focusRequest(release: touchRelease && allowAutoKb) ?? 0
                }
                session?.sendRawWireAction(type: actionType, payload: payload, bypassViewOnly: bypass, focusRequest: focusReq)
            case "rel_mouse":
                let flag = cmd["flag"] as? Int ?? 0
                let dx = Float(cmd["dx"] as? Double ?? 0)
                let dy = Float(cmd["dy"] as? Double ?? 0)
                let wheel = cmd["wheel"] as? Int ?? 0
                let bypass = cmd["bypassViewOnly"] as? Bool ?? false
                session?.sendRelativeMouse(flag: flag, dx: dx, dy: dy, wheel: wheel, bypassViewOnly: bypass)
            case "viewport":
                var snap = viewport
                snap.scale = CGFloat(cmd["scale"] as? Double ?? 1.0)
                snap.tx = CGFloat(cmd["tx"] as? Double ?? 0.0) / scale
                snap.ty = CGFloat(cmd["ty"] as? Double ?? 0.0) / scale
                snap.frameLeft = CGFloat(cmd["frameLeft"] as? Double ?? 0.0) / scale
                snap.frameTop = CGFloat(cmd["frameTop"] as? Double ?? 0.0) / scale
                snap.frameWidth = max(1.0, CGFloat(cmd["frameWidth"] as? Double ?? 1.0) / scale)
                snap.frameHeight = max(1.0, CGFloat(cmd["frameHeight"] as? Double ?? 1.0) / scale)
                snap.cursorU = CGFloat(cmd["cursorU"] as? Double ?? 0.5)
                snap.cursorV = CGFloat(cmd["cursorV"] as? Double ?? 0.5)
                snap.cursorX = CGFloat(cmd["cursorX"] as? Double ?? 0.0) / scale
                snap.cursorY = CGFloat(cmd["cursorY"] as? Double ?? 0.0) / scale
                snap.cursorVisible = cmd["cursorVisible"] as? Bool ?? true
                if viewport != snap {
                    viewport = snap
                }
            case "haptic":
                if prefs?.vkClickVibrate ?? true {
                    hapticGen.impactOccurred()
                }
            case "toggle_keyboard":
                keyboardPanelVisible.toggle()
            case "toggle_vk_visibility":
                vkRuntimeRevision &+= 1
            case "toast":
                if let msg = cmd["message"] as? String {
                    showToast(msg)
                }
            case "physical_pointer_lock":
                let locked = cmd["locked"] as? Bool ?? false
                let lockState = cmd["lockState"] as? Int ?? 0
                let userMode = cmd["userMode"] as? Int ?? 0
                let emitLockToast = cmd["emitLockToast"] as? Bool ?? false
                let emitUnlockToast = cmd["emitUnlockToast"] as? Bool ?? false
                physicalPointerLocked = locked
                smartMouseLockState = lockState
                if let prefs, prefs.physicalMouseMode != userMode {
                    prefs.physicalMouseMode = userMode
                    session?.editSessionPreferences { $0.physicalMouseMode = userMode }
                }
                UuPointerLockCoordinator.shared.setPrefersLocked(locked)
                if emitLockToast {
                    showToast(L10n.tr("游戏鼠标已锁定 · 按 Ctrl+Option+Return 解锁"))
                } else if emitUnlockToast && lockState == 3 {
                    showToast(L10n.tr("鼠标已解锁 · 点击画面恢复游戏鼠标"))
                }
            case "host_cursor_capture":
                let embed = cmd["embedCursor"] as? Bool ?? false
                session?.sendCursorCapture(embed: embed)
            default:
                break
            }
        }
    }

    private func setupPointerLockObserver() {
        pointerLockObserver = NotificationCenter.default.addObserver(
            forName: UIPointerLockState.didChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] note in
            let scene = note.userInfo?[UIPointerLockState.sceneUserInfoKey] as? UIWindowScene
            let locked = scene?.pointerLockState?.isLocked ?? false
            Task { @MainActor [weak self] in
                self?.onPhysicalMouseLockChanged(locked)
            }
        }
    }

    // L8 GameController Physical Mouse & Keyboard Discovery
    private func setupGameControllerObservers() {
        refreshConnectedPeripherals()
        let center = NotificationCenter.default
        for name in [Notification.Name.GCMouseDidConnect,
                     Notification.Name.GCMouseDidDisconnect,
                     Notification.Name.GCKeyboardDidConnect,
                     Notification.Name.GCKeyboardDidDisconnect] {
            let token = center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    if name == .GCMouseDidDisconnect || name == .GCKeyboardDidDisconnect {
                        self.physicalKeyboard.releaseAll()
                        self.dispatchBatch(self.bridge.onDeviceDisconnected(1))
                    }
                    self.refreshConnectedPeripherals()
                }
            }
            gcObservers.append(token)
        }
    }

    private func refreshConnectedPeripherals() {
        var names: [String] = []
        let mice = GCMouse.mice()
        let hadMouse = hardwareMouseConnected
        hardwareMouseConnected = !mice.isEmpty
        for m in mice {
            names.append(L10n.format("{0} ({1})", m.vendorName ?? L10n.tr("外接鼠标"), L10n.tr("鼠标")))
            bindGCMouse(m)
        }
        if let kb = GCKeyboard.coalesced {
            names.append(L10n.format("{0} ({1})", kb.vendorName ?? L10n.tr("外接键盘"), L10n.tr("键盘")))
        }
        connectedPeripheralNames = names
        dispatchBatch(bridge.setPhysicalMouseConnected(hardwareMouseConnected, nowMs: Self.nowMs()))
        if hardwareMouseConnected && !hadMouse {
            // Auto-hide redundant virtual mouse panel when an external physical mouse connects.
            prefs?.virtualMouseVisible = false
            onVirtualMouseHidden()
        }
    }

    private func bindGCMouse(_ mouse: GCMouse) {
        guard let input = mouse.mouseInput else { return }
        input.mouseMovedHandler = { [weak self] _, dx, dy in
            // GCMouse dy is positive-up; screen/desktop dy is positive-down.
            // Only forward raw GCMouse relative deltas while pointer lock is active
            // to prevent double motion alongside UIHoverGestureRecognizer in desktop mode.
            Task { @MainActor [weak self] in
                guard let self, self.physicalPointerLocked else { return }
                self.dispatchBatch(self.bridge.onPhysicalMouseKind(0, deviceId: 1, a: dx, b: -dy, flag: true))
            }
        }
        input.leftButton.pressedChangedHandler = { [weak self] _, _, pressed in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.dispatchBatch(self.bridge.onPhysicalMouseKind(1, deviceId: 1, a: 1, b: 0, flag: pressed))
            }
        }
        input.rightButton?.pressedChangedHandler = { [weak self] _, _, pressed in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.dispatchBatch(self.bridge.onPhysicalMouseKind(1, deviceId: 1, a: 2, b: 0, flag: pressed))
            }
        }
        input.middleButton?.pressedChangedHandler = { [weak self] _, _, pressed in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.dispatchBatch(self.bridge.onPhysicalMouseKind(1, deviceId: 1, a: 3, b: 0, flag: pressed))
            }
        }
        input.scroll.valueChangedHandler = { [weak self] _, xValue, yValue in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.dispatchBatch(self.bridge.onPhysicalMouseKind(2, deviceId: 1, a: xValue, b: yValue, flag: false))
            }
        }
    }
}

/// Coordinates iPadOS/iOS 14+ `UIViewController.prefersPointerLocked` for the active remote session.
@MainActor
final class UuPointerLockCoordinator {
    static let shared = UuPointerLockCoordinator()
    private(set) var prefersLocked: Bool = false
    weak var activeHostController: UuSessionHostingController?

    func setPrefersLocked(_ locked: Bool) {
        guard prefersLocked != locked else { return }
        prefersLocked = locked
        activeHostController?.setNeedsUpdateOfPrefersPointerLocked()
    }
}

final class UuSessionHostingController: UIHostingController<AnyView> {
    override var prefersPointerLocked: Bool {
        UuPointerLockCoordinator.shared.prefersLocked
    }

    override var prefersHomeIndicatorAutoHidden: Bool { true }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        UuPointerLockCoordinator.shared.activeHostController = self
        setNeedsUpdateOfPrefersPointerLocked()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        if UuPointerLockCoordinator.shared.activeHostController === self {
            UuPointerLockCoordinator.shared.setPrefersLocked(false)
            UuPointerLockCoordinator.shared.activeHostController = nil
        }
    }
}

final class UuPointerLockAnchorViewController: UIViewController {
    var onReadyToPresent: (() -> Void)?

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        onReadyToPresent?()
    }
}

/// Full-screen UIViewController container so UIKit queries `prefersPointerLocked` directly on
/// the top-most presented session controller (required on iPadOS 14-18+ inside SwiftUI WindowGroup).
struct UuSessionPointerLockHostView<Content: View>: UIViewControllerRepresentable {
    @Environment(\.scenePhase) private var scenePhase
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    final class Coordinator {
        var hostingController: UuSessionHostingController?
        fileprivate weak var anchorController: UuPointerLockAnchorViewController?
        private var dismissed = false
        private var retryCount = 0

        @MainActor
        func presentIfNeeded() {
            guard !dismissed,
                  let anchor = anchorController,
                  let hosting = hostingController,
                  hosting.presentingViewController == nil,
                  !hosting.isBeingPresented,
                  anchor.view.window != nil else { return }
            if anchor.presentedViewController == nil {
                retryCount = 0
                anchor.present(hosting, animated: false)
            } else if retryCount < 25 {
                retryCount += 1
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) { [weak self] in
                    self?.presentIfNeeded()
                }
            }
        }

        @MainActor
        func dismissIfNeeded() {
            dismissed = true
            UuPointerLockCoordinator.shared.setPrefersLocked(false)
            if let vc = hostingController, vc.presentingViewController != nil {
                vc.dismiss(animated: false)
            }
            hostingController = nil
            anchorController = nil
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIViewController(context: Context) -> UIViewController {
        let anchor = UuPointerLockAnchorViewController()
        anchor.view.backgroundColor = .black
        context.coordinator.anchorController = anchor
        anchor.onReadyToPresent = { [weak coordinator = context.coordinator] in
            Task { @MainActor in
                coordinator?.presentIfNeeded()
            }
        }
        return anchor
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {
        // Standalone UIHostingController does not inherit WindowGroup's live scenePhase
        // (defaults to .background), which blocks NativeVideoView frame submission.
        let wrapped = AnyView(content.environment(\.scenePhase, scenePhase))
        if let existing = context.coordinator.hostingController {
            existing.rootView = wrapped
            if existing.presentingViewController == nil && !existing.isBeingPresented {
                DispatchQueue.main.async {
                    context.coordinator.presentIfNeeded()
                }
            }
        } else {
            let hosting = UuSessionHostingController(rootView: wrapped)
            hosting.modalPresentationStyle = .fullScreen
            hosting.view.backgroundColor = .black
            context.coordinator.hostingController = hosting
            DispatchQueue.main.async {
                context.coordinator.presentIfNeeded()
            }
        }
    }

    static func dismantleUIViewController(_ uiViewController: UIViewController, coordinator: Coordinator) {
        Task { @MainActor in
            coordinator.dismissIfNeeded()
        }
    }
}
