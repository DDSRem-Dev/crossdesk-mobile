import SwiftUI
import UIKit

/// M5 Layer 4 + Layer 7 Keyboard & Shortcut System on iOS:
/// - 3-Tab Panel: 输入法 (Grapheme-cluster sentinel IME bridge with markedTextRange guard)
///                快捷键 (9-col landscape / 5-col portrait grid + Full-Screen #28282F Editor Modal)
///                电脑键盘 (Docked 2-page Legacy PC keyboard + D5 Floating 0.75x-1.0x Proportional JSON keyboard + D5 Persistent Modifier Lock)
struct UuKeyboardAndShortcutsOverlay: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject var controller: UuSessionController
    @ObservedObject var prefs: UuPrefsStore

    let isLandscape: Bool
    let containerSize: CGSize
    let safeInsets: EdgeInsets

    @State private var shortcutEditMode = false
    @State private var shortcutEditorModalOpen = false
    @State private var editingShortcutIndex: Int = -1
    @State private var draftShortcutKeys: [String] = []
    @State private var draftShortcutAlias: String = ""
    @State private var portraitPickerPage: Int = 0

    @State private var legacyPcPage: Int = 0
    @State private var floatingLayerKey: String = "main"
    @State private var floatingCenter: CGPoint?
    @State private var floatingDragBase: CGPoint?
    @State private var imeComposingHint: String = ""
    @State private var systemImeHeightPt: CGFloat = 0
    @State private var measuredDockedPanelHeight: CGFloat = 0
    @State private var imeFocusToken: Int = 1

    @State private var modLastTapTime: [TimeInterval] = [0, 0, 0, 0]

    var body: some View {
        ZStack(alignment: .bottom) {
            if controller.keyboardPanelVisible && !session.viewOnly {
                // Hidden sentinel UITextView for Tab 0 (System IME)
                if controller.keyboardTabIndex == 0 {
                    UuIosSentinelImeBridge(
                        focusToken: imeFocusToken,
                        onComposingChanged: { hint in
                            imeComposingHint = hint
                        },
                        onCommitDiff: { delCount, inserted in
                            if inserted == "\n" && delCount == 0 {
                                session.sendKeyStroke(0x0D)
                            } else {
                                _ = session.sendSystemTextEdit(deleting: delCount, inserting: inserted)
                            }
                        }
                    )
                    .frame(width: 1, height: 1)
                    .opacity(0.01)
                }

                if controller.keyboardTabIndex == 2 && prefs.floatingPcKeyboard {
                    floatingProportionalKeyboard
                } else {
                    dockedKeyboardPanel
                        .background(
                            GeometryReader { panelGeo in
                                Color.clear
                                    .onAppear {
                                        if abs(measuredDockedPanelHeight - panelGeo.size.height) > 0.5 {
                                            measuredDockedPanelHeight = panelGeo.size.height
                                            publishOcclusion()
                                        }
                                    }
                                    .onValueChange(of: panelGeo.size.height) { newH in
                                        if abs(measuredDockedPanelHeight - newH) > 0.5 {
                                            measuredDockedPanelHeight = newH
                                            publishOcclusion()
                                        }
                                    }
                            }
                        )
                        .padding(.bottom, controller.keyboardTabIndex == 0 ? systemImeHeightPt : 0)
                }
            }

            if shortcutEditorModalOpen {
                shortcutEditorFullScreenModal
                    .zIndex(50)
            }
        }
        .frame(width: containerSize.width, height: containerSize.height, alignment: .bottom)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillChangeFrameNotification)) { note in
            guard controller.keyboardPanelVisible && controller.keyboardTabIndex == 0 else { return }
            guard let endFrame = note.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect else { return }
            let duration = (note.userInfo?[UIResponder.keyboardAnimationDurationUserInfoKey] as? Double) ?? 0.25
            let activeWindow = UIApplication.shared.connectedScenes
                .compactMap { $0 as? UIWindowScene }
                .flatMap(\.windows)
                .first(where: \.isKeyWindow)
            let refH = activeWindow?.bounds.height ?? containerSize.height
            let converted = activeWindow?.convert(endFrame, from: nil) ?? endFrame
            let overlap = max(0, refH - converted.minY)
            withAnimation(.easeOut(duration: max(0.08, duration))) {
                systemImeHeightPt = overlap
            }
            publishOcclusion(imeHeightOverride: overlap)
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { note in
            let duration = (note.userInfo?[UIResponder.keyboardAnimationDurationUserInfoKey] as? Double) ?? 0.20
            withAnimation(.easeOut(duration: max(0.08, duration))) {
                systemImeHeightPt = 0
            }
            publishOcclusion(imeHeightOverride: 0)
        }
        .onValueChange(of: controller.keyboardPanelVisible) { visible in
            if !visible {
                shortcutEditMode = false
                controller.setComboMode(false)
                resignSystemIme()
                systemImeHeightPt = 0
            } else if controller.keyboardTabIndex == 0 {
                imeFocusToken &+= 1
            }
            publishOcclusion()
        }
        .onValueChange(of: controller.keyboardTabIndex) { tab in
            shortcutEditMode = false
            if tab == 0 {
                imeFocusToken &+= 1
            } else {
                resignSystemIme()
                systemImeHeightPt = 0
            }
            publishOcclusion()
        }
        .onValueChange(of: containerSize) { _ in
            publishOcclusion()
        }
        .onValueChange(of: shortcutEditorModalOpen) { open in
            controller.shortcutEditorOpen = open
        }
    }

    private func resignSystemIme() {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }

    private func publishOcclusion(imeHeightOverride: CGFloat? = nil) {
        guard controller.keyboardPanelVisible else {
            controller.updateKeyboardOcclusionTop(0)
            return
        }
        if controller.keyboardTabIndex == 2 && prefs.floatingPcKeyboard {
            controller.updateKeyboardOcclusionTop(0)
            return
        }
        let imeH = (controller.keyboardTabIndex == 0) ? (imeHeightOverride ?? systemImeHeightPt) : 0
        let fallbackPanelH: CGFloat = {
            switch controller.keyboardTabIndex {
            case 0: return imeH > 0 ? 46 : (96 + safeInsets.bottom)
            case 1: return (isLandscape ? 210 : 268) + safeInsets.bottom
            default: return (isLandscape ? 236 : 276) + safeInsets.bottom
            }
        }()
        let panelH = measuredDockedPanelHeight > 1 ? measuredDockedPanelHeight : fallbackPanelH
        let totalBottomH = panelH + imeH
        let topPt = max(0, containerSize.height - totalBottomH)
        controller.updateKeyboardOcclusionTop(topPt)
    }

    // =========================================================================
    // Docked 3-Tab Panel (Flush above iOS Keyboard on Tab 0, Flush to Bottom on Tabs 1 & 2)
    // =========================================================================
    private var dockedKeyboardPanel: some View {
        let imeDockedAboveSystemKb = (controller.keyboardTabIndex == 0 && systemImeHeightPt > 0)
        let horizInset = isLandscape ? max(safeInsets.leading, safeInsets.trailing) : 0
        return VStack(spacing: 0) {
            threeTabHeaderBar
            if controller.keyboardTabIndex == 0 {
                if !imeDockedAboveSystemKb {
                    Divider().overlay(UuColors.dividerDark)
                    imeTabBarBody
                } else if !imeComposingHint.isEmpty {
                    Divider().overlay(UuColors.dividerDark)
                    HStack(spacing: 6) {
                        Text("组词：\(imeComposingHint)")
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(LGColors.inkPrimary)
                            .lineLimit(1)
                        Spacer()
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 5)
                }
            } else {
                Divider().overlay(UuColors.dividerDark)
                if controller.keyboardTabIndex == 1 {
                    shortcutsGridBody
                } else {
                    dockedLegacyPcKeyboardBody
                }
            }
        }
        .padding(.horizontal, horizInset)
        .padding(.bottom, imeDockedAboveSystemKb ? 0 : max(6, safeInsets.bottom))
        .frame(width: containerSize.width)
        .background(
            LGRoundedGlassBackground(
                cornerRadius: imeDockedAboveSystemKb ? LGRadius.md : LGRadius.xl,
                feather: .drawer
            )
        )
    }

    private var threeTabHeaderBar: some View {
        HStack(spacing: 8) {
            HStack(spacing: 2) {
                ForEach(Array(["输入法", "快捷键", "电脑键盘"].enumerated()), id: \.offset) { idx, title in
                    let sel = (controller.keyboardTabIndex == idx)
                    Button {
                        controller.keyboardTabIndex = idx
                    } label: {
                        Text(title)
                            .font(.system(size: 12.5, weight: sel ? .bold : .medium))
                            .foregroundStyle(sel ? LGColors.inkPrimary : LGColors.inkSecondary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(sel ? LGColors.blue.opacity(0.28) : Color.clear,
                                        in: RoundedRectangle(cornerRadius: LGRadius.xs, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: LGRadius.xs, style: .continuous)
                                    .strokeBorder(sel ? LGColors.blue.opacity(0.55) : Color.clear, lineWidth: 0.7)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(3)
            .background(LGColors.segmentTrack, in: RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous).strokeBorder(LGColors.cardSubtleStroke, lineWidth: 0.5))

            Spacer()

            if controller.keyboardTabIndex == 1 {
                if shortcutEditMode {
                    Button {
                        prefs.resetShortcuts(for: session.remotePlatform.rawValue)
                        controller.showToast("已恢复默认快捷键")
                    } label: {
                        headerActionPill("恢复默认", primary: false)
                    }
                    Button {
                        shortcutEditMode = false
                    } label: {
                        headerActionPill("完成", primary: true)
                    }
                } else {
                    Button {
                        shortcutEditMode = true
                    } label: {
                        headerActionPill("编辑", primary: false)
                    }
                }
            } else if controller.keyboardTabIndex == 2 {
                Button {
                    prefs.floatingPcKeyboard = true
                    controller.syncSettingsFromPrefs()
                    publishOcclusion()
                } label: {
                    headerActionPill("悬浮键盘", primary: false)
                }
            }

            Button {
                controller.keyboardPanelVisible = false
            } label: {
                UuIconView(name: "uu_ic_chevron_down", size: 20, tint: .white)
                    .frame(width: 30, height: 30)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
    }

    private func headerActionPill(_ text: String, primary: Bool) -> some View {
        Text(text)
            .font(.system(size: 12, weight: .bold))
            .foregroundStyle(.white)
            .padding(.horizontal, 11)
            .padding(.vertical, 5)
            .background(primary ? UuColors.brandBlue : UuColors.cardDarkElevated,
                        in: RoundedRectangle(cornerRadius: 7))
    }

    // =========================================================================
    // Tab 1: System IME Prompt & Status Bar
    // =========================================================================
    private var imeTabBarBody: some View {
        HStack(spacing: 10) {
            let msg = !imeComposingHint.isEmpty
                ? "正在组词：\(imeComposingHint)"
                : (!session.keyboardInputStatus.isEmpty
                    ? session.keyboardInputStatus
                    : "系统输入法已激活，输入文字将直接发送至被控电脑")
            Text(msg)
                .font(.system(size: 12.5))
                .foregroundStyle(UuColors.textSecondaryDark)
                .lineLimit(1)
            Spacer()
            Button {
                imeFocusToken &+= 1
            } label: {
                headerActionPill("弹出键盘", primary: true)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }

    // =========================================================================
    // Tab 2: 9-Column (Landscape) / 5-Column (Portrait) Shortcut Grid
    // =========================================================================
    private var shortcutsGridBody: some View {
        let _ = prefs.shortcutsRevision
        let colsCount = isLandscape ? 9 : 5
        let cols = Array(repeating: GridItem(.flexible(), spacing: 6), count: colsCount)
        let shortcuts = prefs.loadShortcuts(for: session.remotePlatform.rawValue)

        return ScrollView(.vertical, showsIndicators: false) {
            LazyVGrid(columns: cols, spacing: 6) {
                if shortcutEditMode {
                    Button {
                        openShortcutEditor(index: -1, keyName: "", alias: "")
                    } label: {
                        VStack(spacing: 1) {
                            Text("＋")
                                .font(.system(size: 14, weight: .bold))
                            Text("添加")
                                .font(.system(size: 10.5, weight: .semibold))
                        }
                        .foregroundStyle(UuColors.selectedBorderBlue)
                        .frame(maxWidth: .infinity)
                        .frame(height: 46)
                        .background(
                            RoundedRectangle(cornerRadius: 8)
                                .fill(UuColors.brandBlue.opacity(0.10))
                                .overlay(
                                    RoundedRectangle(cornerRadius: 8)
                                        .strokeBorder(style: StrokeStyle(lineWidth: 1.2, dash: [5, 3]))
                                        .foregroundStyle(UuColors.selectedBorderBlue)
                                )
                        )
                    }
                    .buttonStyle(.plain)
                } else {
                    Button {
                        shortcutEditMode = true
                    } label: {
                        VStack(spacing: 2) {
                            UuIconView(name: "uu_ic_edit", size: 14, tint: UuColors.selectedBorderBlue)
                            Text("编辑")
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(UuColors.selectedBorderBlue)
                        }
                        .frame(maxWidth: .infinity)
                        .frame(height: 46)
                        .background(UuColors.brandBlue.opacity(0.12), in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)
                }

                ForEach(Array(shortcuts.enumerated()), id: \.offset) { idx, item in
                    let keyName = item["keyName"] as? String ?? ""
                    let alias = item["keyAlias"] as? String ?? ""
                    let formatted = UuSessionBridge.formatChord(keyName, forPlatform: session.remotePlatform.rawValue)

                    ZStack(alignment: .topTrailing) {
                        Button {
                            if shortcutEditMode {
                                openShortcutEditor(index: idx, keyName: keyName, alias: alias)
                            } else {
                                controller.executeShortcut(keyName)
                            }
                        } label: {
                            VStack(spacing: 2) {
                                Text(formatted.isEmpty ? alias : formatted)
                                    .font(.system(size: 11.5, weight: .bold))
                                    .foregroundStyle(.white)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.75)
                                if !alias.isEmpty && alias.caseInsensitiveCompare(formatted) != .orderedSame {
                                    Text(alias)
                                        .font(.system(size: 10))
                                        .foregroundStyle(UuColors.textSecondaryDark)
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.70)
                                }
                            }
                            .padding(.horizontal, 4)
                            .frame(maxWidth: .infinity)
                            .frame(height: 46)
                            .background(UuColors.keycapBg, in: RoundedRectangle(cornerRadius: 8))
                        }
                        .buttonStyle(.plain)

                        if shortcutEditMode {
                            Button {
                                deleteShortcut(at: idx)
                            } label: {
                                Text("−")
                                    .font(.system(size: 12, weight: .bold))
                                    .foregroundStyle(.white)
                                    .frame(width: 18, height: 18)
                                    .background(Circle().fill(UuColors.dangerRed))
                            }
                            .offset(x: 3, y: -3)
                        }
                    }
                }
            }
            .padding(8)
        }
        .frame(height: isLandscape ? 160 : 216)
    }

    private func deleteShortcut(at index: Int) {
        var list = prefs.loadShortcuts(for: session.remotePlatform.rawValue)
        guard list.indices.contains(index) else { return }
        list.remove(at: index)
        recomputeLevelsAndSave(list)
    }

    private func recomputeLevelsAndSave(_ list: [[String: Any]]) {
        let total = list.count
        let normalized = list.enumerated().map { idx, item -> [String: Any] in
            var copy = item
            copy["level"] = total - idx
            return copy
        }
        prefs.saveShortcuts(normalized, for: session.remotePlatform.rawValue)
    }

    // =========================================================================
    // Full-Screen #28282F Shortcut Editor Modal
    // =========================================================================
    private func openShortcutEditor(index: Int, keyName: String, alias: String) {
        editingShortcutIndex = index
        draftShortcutKeys = splitCanonicalTokens(keyName)
        draftShortcutAlias = alias
        portraitPickerPage = 0
        shortcutEditorModalOpen = true
    }

    private func splitCanonicalTokens(_ chord: String) -> [String] {
        guard !chord.isEmpty else { return [] }
        var out: [String] = []
        var idx = chord.startIndex
        while idx < chord.endIndex {
            if chord[idx] == "+" {
                out.append("+")
                idx = chord.index(after: idx)
                if idx < chord.endIndex && chord[idx] == "+" {
                    idx = chord.index(after: idx)
                }
            } else if let plus = chord[idx...].firstIndex(of: "+") {
                out.append(String(chord[idx..<plus]))
                idx = chord.index(after: plus)
            } else {
                out.append(String(chord[idx...]))
                break
            }
        }
        return Array(out.prefix(4))
    }

    private func toggleDraftKey(_ key: String) {
        if let existing = draftShortcutKeys.firstIndex(of: key) {
            draftShortcutKeys.remove(at: existing)
        } else {
            guard draftShortcutKeys.count < 4 else {
                controller.showToast("组合快捷键最多支持 4 个按键")
                return
            }
            draftShortcutKeys.append(key)
        }
    }

    private func saveDraftShortcut() {
        guard !draftShortcutKeys.isEmpty else {
            controller.showToast("请至少选择 1 个按键")
            return
        }
        let trimmed = draftShortcutAlias.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            controller.showToast("请输入快捷键别名")
            return
        }
        let joined = draftShortcutKeys.joined(separator: "+")
        var list = prefs.loadShortcuts(for: session.remotePlatform.rawValue)
        let entry: [String: Any] = ["keyName": joined, "keyAlias": trimmed]

        if editingShortcutIndex >= 0 && list.indices.contains(editingShortcutIndex) {
            list[editingShortcutIndex] = entry
            for i in stride(from: list.count - 1, through: 0, by: -1) where i != editingShortcutIndex {
                if (list[i]["keyName"] as? String) == joined {
                    list.remove(at: i)
                }
            }
        } else {
            list.removeAll { ($0["keyName"] as? String) == joined }
            list.insert(entry, at: 0)
        }
        recomputeLevelsAndSave(list)
        shortcutEditorModalOpen = false
        controller.showToast("快捷键已保存")
    }

    private var shortcutEditorFullScreenModal: some View {
        let page1Rows: [[String]] = [
            ["Ctrl", "Shift", "Alt", "Win", "Esc", "Tab", "Caps Lock", "Space", "Backspace", "Enter"],
            ["1", "2", "3", "4", "5", "6", "7", "8", "9", "0"],
            ["Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"],
            ["A", "S", "D", "F", "G", "H", "J", "K", "L"],
            ["Z", "X", "C", "V", "B", "N", "M", "Up", "Down", "Left", "Right"]
        ]
        let page2Rows: [[String]] = [
            ["F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12"],
            ["Insert", "Delete", "Home", "End", "PageUp", "PageDown", "PrtSc", "ScrollLock", "Pause"],
            ["`", "-", "=", "[", "]", "\\", ";", "'", ",", ".", "/"]
        ]

        let rawChord = draftShortcutKeys.joined(separator: "+")
        let dispChord = rawChord.isEmpty
            ? "点击下方键盘选择 1–4 个按键"
            : UuSessionBridge.formatChord(rawChord, forPlatform: session.remotePlatform.rawValue)

        let chordField = HStack {
            Text("快捷键：\(dispChord)")
                .font(.system(size: 13, weight: rawChord.isEmpty ? .regular : .bold))
                .foregroundStyle(rawChord.isEmpty ? UuColors.textMutedDark : .white)
                .lineLimit(1)
            Spacer()
            if !draftShortcutKeys.isEmpty {
                Button("清空") {
                    draftShortcutKeys.removeAll()
                }
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(UuColors.selectedBorderBlue)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 9)
        .background(
            RoundedRectangle(cornerRadius: 8)
                .fill(UuColors.cardDarkBg)
                .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(UuColors.selectedBorderBlue, lineWidth: 1))
        )

        let aliasField = TextField("输入别名（必填，最多12字）", text: $draftShortcutAlias)
            .font(.system(size: 13.5))
            .foregroundStyle(.white)
            .padding(.horizontal, 10)
            .padding(.vertical, 9)
            .background(
                RoundedRectangle(cornerRadius: 8)
                    .fill(UuColors.cardDarkBg)
                    .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(UuColors.dividerDark, lineWidth: 1))
            )

        return VStack(spacing: 10) {
            HStack {
                Button {
                    shortcutEditorModalOpen = false
                } label: {
                    headerActionPill("取消", primary: false)
                }
                Spacer()
                Text("按键编辑")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundStyle(.white)
                Spacer()
                Button {
                    saveDraftShortcut()
                } label: {
                    headerActionPill("保存", primary: true)
                }
            }

            if isLandscape {
                HStack(spacing: 8) {
                    chordField
                    aliasField.frame(maxWidth: 260)
                }
            } else {
                VStack(spacing: 8) {
                    chordField
                    aliasField
                    HStack(spacing: 6) {
                        ForEach(0..<2, id: \.self) { p in
                            let sel = (portraitPickerPage == p)
                            Button {
                                portraitPickerPage = p
                            } label: {
                                Text(p == 0 ? "主键盘按键 (1/2)" : "功能与符号键 (2/2)")
                                    .font(.system(size: 12, weight: sel ? .bold : .medium))
                                    .foregroundStyle(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 6)
                                    .background(sel ? UuColors.brandBlue : UuColors.cardDarkElevated,
                                                in: RoundedRectangle(cornerRadius: 6))
                            }
                        }
                    }
                }
            }

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: 5) {
                    let rows = isLandscape ? (page1Rows + page2Rows) : (portraitPickerPage == 0 ? page1Rows : page2Rows)
                    ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                        HStack(spacing: 4) {
                            ForEach(row, id: \.self) { key in
                                let sel = draftShortcutKeys.contains(key)
                                let label = UuSessionBridge.formatChord(key, forPlatform: session.remotePlatform.rawValue)
                                Button {
                                    toggleDraftKey(key)
                                } label: {
                                    Text(label)
                                        .font(.system(size: 11, weight: sel ? .bold : .medium))
                                        .foregroundStyle(.white)
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.65)
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 36)
                                        .background(
                                            RoundedRectangle(cornerRadius: 6)
                                                .fill(sel ? UuColors.brandBlue : UuColors.keycapBg)
                                                .overlay(
                                                    RoundedRectangle(cornerRadius: 6)
                                                        .strokeBorder(sel ? UuColors.selectedBorderBlue : Color.clear, lineWidth: 1.5)
                                                )
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
        }
        .padding(.top, max(12, safeInsets.top + 4))
        .padding(.bottom, max(12, safeInsets.bottom + 4))
        .padding(.leading, max(14, safeInsets.leading + 6))
        .padding(.trailing, max(14, safeInsets.trailing + 6))
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LGAuroraBackground(preset: .substageIndigo))
    }

    // =========================================================================
    // Tab 3A: Docked 2-Page Legacy PC Keyboard + Persistent Modifier Bar
    // =========================================================================
    private var dockedLegacyPcKeyboardBody: some View {
        let pages: [[[String]]] = isLandscape ? [
            [
                ["Esc", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "Back"],
                ["Tab", "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"],
                ["Caps Lock", "A", "S", "D", "F", "G", "H", "J", "K", "L", "Enter"],
                ["Shift", "Z", "X", "C", "V", "B", "N", "M", "Up", "Del"],
                ["Ctrl", "Win", "Alt", "Space", "Left", "Down", "Right"]
            ],
            [
                ["F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12"],
                ["Ins", "Home", "PgUp", "Del", "End", "PgDn", "PrtScr", "ScrLK", "Pause"],
                ["`", "-", "=", "[", "]", "\\", ";", "'", ",", ".", "/"],
                ["Tab", "Caps Lock", "Shift", "Space", "Up", "Back"],
                ["Ctrl", "Win", "Alt", "Enter", "Left", "Down", "Right"]
            ]
        ] : [
            [
                ["-", "=", "[", "]", "\\", ";", "'", ",", ".", "/"],
                ["1", "2", "3", "4", "5", "6", "7", "8", "9", "0"],
                ["Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"],
                ["A", "S", "D", "F", "G", "H", "J", "K", "L", "Back"],
                ["Shift", "Z", "X", "C", "V", "B", "N", "M", "Space", "Enter"]
            ],
            [
                ["Esc", "Tab", "`", "PrtScr", "ScrLK", "Pause"],
                ["F1", "F2", "F3", "F4", "F5", "F6"],
                ["F7", "F8", "F9", "F10", "F11", "F12"],
                ["Ins", "Home", "PgUp", "Del", "End", "PgDn"],
                ["Caps Lock", "Ctrl", "Win", "Alt", "Up", "Back"],
                ["Space", "Enter", "Left", "Down", "Right"]
            ]
        ]

        let rowH: CGFloat = isLandscape ? 32 : (legacyPcPage == 1 ? 30 : 36)
        return VStack(spacing: 4) {
            persistentModifierBar(includePageFlip: true)

            VStack(spacing: 4) {
                ForEach(Array(pages[legacyPcPage].enumerated()), id: \.offset) { _, row in
                    HStack(spacing: 4) {
                        ForEach(row, id: \.self) { key in
                            UuScreenKeyCapView(
                                canonicalKey: key,
                                label: displayLabelForPcKey(key),
                                isSpecial: key.count > 1 && !key.hasPrefix("F"),
                                shiftRequired: false,
                                controller: controller
                            )
                            .frame(maxWidth: key == "Space" ? .infinity : nil)
                            .layoutPriority(key == "Space" ? 3 : 1)
                        }
                    }
                    .frame(height: rowH)
                }
            }
            .gesture(
                DragGesture(minimumDistance: 36)
                    .onEnded { val in
                        if abs(val.translation.width) > abs(val.translation.height) {
                            legacyPcPage = val.translation.width < 0 ? 1 : 0
                        }
                    }
            )

            // Bottom 2-pill page indicator
            HStack(spacing: 8) {
                ForEach(0..<2, id: \.self) { p in
                    Capsule()
                        .fill(legacyPcPage == p ? UuColors.brandBlue : Color.white.opacity(0.28))
                        .frame(width: legacyPcPage == p ? 26 : 14, height: 4)
                        .onTapGesture { legacyPcPage = p }
                }
            }
            .padding(.top, 3)
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 5)
    }

    private func persistentModifierBar(includePageFlip: Bool) -> some View {
        let _ = controller.modifierStateRevision
        let modDict: [String: Any] = {
            guard let data = controller.bridge.keyboardModifierStateJSON().data(using: .utf8),
                  let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return [:] }
            return obj
        }()
        let comboOn = modDict["combo"] as? Bool ?? false
        let isMac = (session.remotePlatform.rawValue == "macos")
        let canonical = ["Ctrl", "Shift", "Alt", "Win"]
        let labels = ["Ctrl", "Shift", isMac ? "Option" : "Alt", isMac ? "⌘ Cmd" : "Win"]
        let stateKeys = ["ctrl", "shift", "alt", "win"]
        let lockKeys = ["ctrlLocked", "shiftLocked", "altLocked", "winLocked"]

        return HStack(spacing: 4) {
            Button {
                controller.setComboMode(!comboOn)
            } label: {
                Text(comboOn ? "组合键:开" : "组合键")
                    .font(.system(size: 11.5, weight: comboOn ? .bold : .medium))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 9)
                    .frame(height: 33)
                    .background(
                        RoundedRectangle(cornerRadius: 6)
                            .fill(comboOn ? UuColors.brandBlue : UuColors.keycapSpecialBg)
                            .overlay(
                                RoundedRectangle(cornerRadius: 6)
                                    .strokeBorder(comboOn ? UuColors.selectedBorderBlue : UuColors.dividerDark, lineWidth: 1)
                            )
                    )
            }
            .buttonStyle(.plain)

            ForEach(0..<4, id: \.self) { i in
                let latched = modDict[stateKeys[i]] as? Bool ?? false
                let locked = modDict[lockKeys[i]] as? Bool ?? false
                let text = locked ? "\(labels[i]) 🔒" : labels[i]

                Text(text)
                    .font(.system(size: 11.5, weight: (latched || locked) ? .bold : .medium))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .frame(height: 33)
                    .background(
                        RoundedRectangle(cornerRadius: 6)
                            .fill((latched || locked) ? UuColors.brandBlue : UuColors.keycapSpecialBg)
                            .overlay(
                                RoundedRectangle(cornerRadius: 6)
                                    .strokeBorder(locked ? Color.white : Color.clear, lineWidth: 2)
                            )
                    )
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { _ in }
                            .onEnded { val in
                                controller.onScreenKey(canonical[i], isDown: true, lockGesture: false)
                                var lockTrig = false
                                if prefs.persistentModifierLock && comboOn {
                                    let now = ProcessInfo.processInfo.systemUptime
                                    let swipeUp = (-val.translation.height) >= 48
                                    let doubleTap = (now - modLastTapTime[i]) <= 0.32
                                    modLastTapTime[i] = now
                                    lockTrig = swipeUp || doubleTap
                                }
                                controller.onScreenKey(canonical[i], isDown: false, lockGesture: lockTrig)
                            }
                    )
            }

            if includePageFlip {
                Button {
                    legacyPcPage = 1 - legacyPcPage
                } label: {
                    Text(legacyPcPage == 0 ? "F1/符号 ›" : "‹ 主键盘")
                        .font(.system(size: 11.5, weight: .bold))
                        .foregroundStyle(UuColors.selectedBorderBlue)
                        .padding(.horizontal, 8)
                        .frame(height: 33)
                        .background(UuColors.cardDarkElevated, in: RoundedRectangle(cornerRadius: 6))
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func displayLabelForPcKey(_ key: String) -> String {
        let isMac = (session.remotePlatform.rawValue == "macos")
        switch key {
        case "Back", "Backspace": return "⌫"
        case "Caps Lock": return "Caps"
        case "Enter": return "↵"
        case "Space": return "空格"
        case "Up": return "↑"
        case "Down": return "↓"
        case "Left": return "←"
        case "Right": return "→"
        case "Win": return isMac ? "⌘" : "Win"
        case "Alt": return isMac ? "Opt" : "Alt"
        default: return key
        }
    }

    // =========================================================================
    // Tab 3B: D5 Floating Draggable/Resizable (0.75x-1.0x) Proportional JSON Keyboard
    // =========================================================================
    private var floatingProportionalKeyboard: some View {
        let scale = CGFloat(prefs.floatingKeyboardScale)
        let safeL = max(8, safeInsets.leading)
        let safeR = max(8, safeInsets.trailing)
        let safeT = max(8, safeInsets.top)
        let safeB = max(8, safeInsets.bottom)
        let usableW = max(270, containerSize.width - safeL - safeR)
        let baseW = min(usableW, isLandscape ? 600 : 390)
        let cardW = max(270, min(usableW, baseW * scale))
        let rowH = max(25, (isLandscape ? 31 : 36) * scale)
        let minCX = safeL + cardW / 2
        let maxCX = max(minCX, containerSize.width - safeR - cardW / 2)
        let minCY = safeT + 90
        let maxCY = max(minCY, containerSize.height - safeB - 90)
        let resolvedCenter: CGPoint = {
            if let c = floatingCenter {
                return CGPoint(
                    x: min(max(minCX, c.x), maxCX),
                    y: min(max(minCY, c.y), maxCY)
                )
            }
            return CGPoint(
                x: min(max(minCX, containerSize.width / 2), maxCX),
                y: min(max(minCY, containerSize.height - safeB - 140), maxCY)
            )
        }()

        let rows = loadFloatingRows()

        return VStack(spacing: 5) {
            // Drag Handle + Layer Switcher + Scale + Dock + Close
            HStack(spacing: 5) {
                Text("⠿ 悬浮键盘")
                    .font(.system(size: 11.5, weight: .bold))
                    .foregroundStyle(UuColors.textSecondaryDark)

                if !isLandscape {
                    ForEach([("main", "主键"), ("symbol", "符号"), ("fn", "Fn")], id: \.0) { key, title in
                        let sel = (floatingLayerKey == key)
                        Button {
                            floatingLayerKey = key
                        } label: {
                            Text(title)
                                .font(.system(size: 11, weight: sel ? .bold : .regular))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 3)
                                .background(sel ? UuColors.brandBlue : UuColors.cardDarkElevated,
                                            in: RoundedRectangle(cornerRadius: 5))
                        }
                    }
                }

                Spacer()

                Button {
                    let s = prefs.floatingKeyboardScale
                    prefs.floatingKeyboardScale = s < 0.82 ? 0.88 : (s < 0.95 ? 1.0 : 0.75)
                } label: {
                    Text("\(Int((prefs.floatingKeyboardScale * 100).rounded()))%")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(UuColors.selectedBorderBlue)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(UuColors.cardDarkElevated, in: RoundedRectangle(cornerRadius: 5))
                }

                Button {
                    prefs.floatingPcKeyboard = false
                    controller.syncSettingsFromPrefs()
                    publishOcclusion()
                } label: {
                    Text("停靠")
                        .font(.system(size: 11))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(UuColors.cardDarkElevated, in: RoundedRectangle(cornerRadius: 5))
                }

                Button {
                    controller.keyboardPanelVisible = false
                } label: {
                    UuIconView(name: "uu_ic_close", size: 16, tint: UuColors.textSecondaryDark)
                        .frame(width: 22, height: 22)
                }
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 2)
                    .onChanged { val in
                        let base = floatingDragBase ?? resolvedCenter
                        if floatingDragBase == nil { floatingDragBase = resolvedCenter }
                        floatingCenter = CGPoint(
                            x: min(max(minCX, base.x + val.translation.width), maxCX),
                            y: min(max(minCY, base.y + val.translation.height), maxCY)
                        )
                    }
                    .onEnded { _ in floatingDragBase = nil }
            )

            persistentModifierBar(includePageFlip: false)

            VStack(spacing: 3) {
                ForEach(Array(rows.enumerated()), id: \.offset) { _, items in
                    let totalUnits = max(1.0, items.reduce(0.0) { $0 + $1.width })
                    GeometryReader { rGeo in
                        HStack(spacing: 2) {
                            ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                                let itemW = max(14, (rGeo.size.width - CGFloat(max(0, items.count - 1)) * 2) * CGFloat(item.width / totalUnits))
                                if item.isDisabled {
                                    Color.clear.frame(width: itemW, height: rowH)
                                } else if item.keyCode < 0 {
                                    Button {
                                        if item.keyCode == -2 {
                                            floatingLayerKey = (floatingLayerKey == "symbol") ? "main" : "symbol"
                                        } else if item.keyCode == -3 {
                                            floatingLayerKey = (floatingLayerKey == "fn") ? "main" : "fn"
                                        } else {
                                            floatingLayerKey = "main"
                                        }
                                    } label: {
                                        Text(item.display.isEmpty ? "主键" : item.display)
                                            .font(.system(size: 10.5, weight: .bold))
                                            .foregroundStyle(UuColors.selectedBorderBlue)
                                            .frame(width: itemW, height: rowH)
                                            .background(UuColors.keycapSpecialBg, in: RoundedRectangle(cornerRadius: 5))
                                    }
                                    .buttonStyle(.plain)
                                } else {
                                    UuScreenKeyCapView(
                                        canonicalKey: item.canonicalKey,
                                        label: item.display,
                                        isSpecial: item.isFunctional,
                                        shiftRequired: item.shiftRequired,
                                        controller: controller
                                    )
                                    .frame(width: itemW, height: rowH)
                                }
                            }
                        }
                    }
                    .frame(height: rowH)
                }
            }
        }
        .padding(8)
        .frame(width: cardW)
        .background(LGRoundedGlassBackground(cornerRadius: LGRadius.xxl, feather: .drawer))
        .shadow(color: .black.opacity(0.45), radius: 12, y: 4)
        .position(resolvedCenter)
    }

    private struct FloatingKeySpec {
        let keyCode: Int
        let canonicalKey: String
        let display: String
        let width: Double
        let isFunctional: Bool
        let isDisabled: Bool
        let shiftRequired: Bool
    }

    private func loadFloatingRows() -> [[FloatingKeySpec]] {
        let catStr = UuSessionBridge.staticCatalogJSON(forPlatform: session.remotePlatform.rawValue)
        guard let data = catStr.data(using: .utf8),
              let cat = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let layouts = cat["floatingLayouts"] as? [String: Any] else {
            return []
        }
        let key = isLandscape ? "landscape" : floatingLayerKey
        guard let doc = layouts[key] as? [String: Any],
              let rowList = doc["keyRowList"] as? [[String: Any]] else {
            return []
        }
        return rowList.compactMap { rowObj in
            guard let items = rowObj["keyItemList"] as? [[String: Any]] else { return nil }
            return items.map { it in
                let code = it["keyCode"] as? Int ?? 0
                let disp = it["displayName"] as? String ?? ""
                let style = it["style"] as? String ?? ""
                let shiftReq = it["shiftRequired"] as? Bool ?? false
                let w = it["width"] as? Double ?? 1.0
                let mapped = code > 0 ? controller.bridge.androidKeyCode(toUiName: code) : ""
                let canon = mapped.isEmpty ? disp : mapped
                return FloatingKeySpec(
                    keyCode: code,
                    canonicalKey: canon,
                    display: disp.isEmpty ? canon : disp,
                    width: max(0.3, w),
                    isFunctional: style == "functional",
                    isDisabled: style == "disabled" || (code == 0 && disp.isEmpty),
                    shiftRequired: shiftReq
                )
            }
        }
    }
}

private struct UuScreenKeyCapView: View {
    let canonicalKey: String
    let label: String
    let isSpecial: Bool
    let shiftRequired: Bool
    let controller: UuSessionController

    @State private var isPressed = false

    var body: some View {
        Text(label)
            .font(.system(size: 11.5, weight: isSpecial ? .medium : .bold))
            .foregroundStyle(.white)
            .lineLimit(1)
            .minimumScaleFactor(0.65)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .fill(isPressed ? UuColors.brandBlue : (isSpecial ? UuColors.keycapSpecialBg : UuColors.keycapBg))
            )
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { _ in
                        if !isPressed {
                            isPressed = true
                            if shiftRequired { controller.onScreenKey("Shift", isDown: true) }
                            controller.onScreenKey(canonicalKey, isDown: true)
                        }
                    }
                    .onEnded { _ in
                        if isPressed {
                            isPressed = false
                            controller.onScreenKey(canonicalKey, isDown: false)
                            if shiftRequired { controller.onScreenKey("Shift", isDown: false) }
                        }
                    }
            )
    }
}

/// Sentinel UITextView performing Extended Grapheme Cluster (Swift Character) prefix diffing
/// and holding wire transmission while CJK markedTextRange composition is active!
private struct UuIosSentinelImeBridge: UIViewRepresentable {
    let focusToken: Int
    let onComposingChanged: (String) -> Void
    let onCommitDiff: (Int, String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onComposingChanged: onComposingChanged, onCommitDiff: onCommitDiff)
    }

    func makeUIView(context: Context) -> UITextView {
        let tv = UITextView(frame: CGRect(x: 0, y: 0, width: 1, height: 1))
        tv.autocorrectionType = .no
        tv.autocapitalizationType = .none
        tv.smartQuotesType = .no
        tv.smartDashesType = .no
        tv.smartInsertDeleteType = .no
        tv.spellCheckingType = .no
        tv.keyboardAppearance = .dark
        tv.delegate = context.coordinator
        context.coordinator.resetSentinel(tv)
        DispatchQueue.main.async {
            tv.becomeFirstResponder()
        }
        return tv
    }

    func updateUIView(_ uiView: UITextView, context: Context) {
        context.coordinator.onComposingChanged = onComposingChanged
        context.coordinator.onCommitDiff = onCommitDiff
        if context.coordinator.lastFocusToken != focusToken {
            context.coordinator.lastFocusToken = focusToken
            DispatchQueue.main.async {
                if !uiView.isFirstResponder {
                    uiView.becomeFirstResponder()
                }
            }
        }
    }

    static func dismantleUIView(_ uiView: UITextView, coordinator: Coordinator) {
        if uiView.isFirstResponder {
            uiView.resignFirstResponder()
        }
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        static let sentinel = "    " // 4 ASCII space grapheme clusters
        var onComposingChanged: (String) -> Void
        var onCommitDiff: (Int, String) -> Void
        var lastFocusToken: Int = 1
        private var resetting = false

        init(onComposingChanged: @escaping (String) -> Void,
             onCommitDiff: @escaping (Int, String) -> Void) {
            self.onComposingChanged = onComposingChanged
            self.onCommitDiff = onCommitDiff
        }

        func resetSentinel(_ tv: UITextView) {
            resetting = true
            tv.text = Self.sentinel
            let endPos = tv.endOfDocument
            tv.selectedTextRange = tv.textRange(from: endPos, to: endPos)
            resetting = false
        }

        func textViewDidChange(_ textView: UITextView) {
            guard !resetting else { return }
            // Guard CJK composition: never flush partial pinyin/kana while markedTextRange != nil
            if let marked = textView.markedTextRange, !marked.isEmpty {
                let composing = textView.text(in: marked) ?? ""
                onComposingChanged(composing)
                return
            }
            onComposingChanged("")

            // Grapheme Cluster (Swift Character) prefix diffing against sentinel!
            let oldChars = Array(Self.sentinel)
            let newChars = Array(textView.text ?? "")
            var common = 0
            let limit = min(oldChars.count, newChars.count)
            while common < limit && oldChars[common] == newChars[common] {
                common += 1
            }
            let deletedCount = oldChars.count - common
            let inserted = String(newChars.dropFirst(common))
            if deletedCount > 0 || !inserted.isEmpty {
                onCommitDiff(deletedCount, inserted)
            }
            resetSentinel(textView)
        }
    }
}
