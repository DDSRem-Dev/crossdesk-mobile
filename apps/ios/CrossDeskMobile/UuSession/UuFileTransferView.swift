import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// M7 Layer 7 Glacier Mist Liquid Glass File Transfer & Remote PC Directory Browser on iOS:
/// - Full-bleed Glacier Mist Aurora + Floating Scroll-Edge Glass Header + Single-Side Landscape Cutout Avoidance
/// - 44pt+ tactile interactive glass Back & Close buttons (never drops taps on padding)
/// - Step-by-step parent directory navigation + clickable path breadcrumbs + 1-tap direct Close
/// - 3 Action Cards: 发送照片＆视频 | 发送文件 | 从电脑下载
/// - 3 Task Tabs: 传输中 | 已接收 (with duplicate-save confirmation & Files export) | 已发送
struct UuFileTransferModalView: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject var controller: UuSessionController
    let containerSize: CGSize
    let safeInsets: EdgeInsets
    let onClose: () -> Void

    private struct RemoteEntry: Identifiable {
        let id: String
        let name: String
        let path: String
        let kind: String // "drive", "dir", "file"
        let sizeBytes: Int64

        var isDirectoryLike: Bool {
            let low = kind.lowercased()
            return low == "dir" || low == "drive"
        }
    }

    private struct BreadcrumbSegment: Identifiable {
        let id: String
        let title: String
        let path: String
    }

    @State private var activeTab: Int = 0 // 0=传输中, 1=已接收, 2=已发送
    @State private var showingPhotoPicker = false
    @State private var showingFileImporter = false
    @State private var exportingFileURL: URL?
    @State private var savedRecordIDs: Set<UUID> = []
    @State private var pendingDuplicateSaveRecord: UuFileTransferRecord?

    // Remote PC Directory Browser State
    @State private var browsingRemotePC = false
    @State private var activeListRequestID: UInt32 = 0
    @State private var listLoading = false
    @State private var currentRemotePath = ""
    @State private var parentRemotePath = ""
    @State private var dirHistory: [String] = []
    @State private var listError = ""
    @State private var remoteEntries: [RemoteEntry] = []
    @State private var selectedRemotePaths: Set<String> = []

    private var cutout: LGCutoutInsets {
        LGCutoutInsets.resolve(safeInsets: safeInsets, containerSize: containerSize, baseHorizontal: 14)
    }

    private var isAtRoots: Bool {
        currentRemotePath.isEmpty || currentRemotePath == "@roots"
    }

    var body: some View {
        ZStack {
            LGAuroraBackground(preset: .brandBlue)

            if browsingRemotePC {
                remoteDirectoryBrowserView
            } else {
                mainTransferView
            }
        }
        .frame(width: containerSize.width, height: containerSize.height)
        .sheet(isPresented: $showingPhotoPicker) {
            UuPhotoVideoPickerSheet { pickedURLs in
                guard !pickedURLs.isEmpty else { return }
                session.sendFiles(pickedURLs, generation: session.transfers.generation)
                activeTab = 0
                if pickedURLs.count == 1, let first = pickedURLs.first {
                    controller.showToast(L10n.format("已加入发送队列：{0}", first.lastPathComponent))
                } else {
                    controller.showToast(L10n.format("已加入发送队列（共 {0} 个文件）", pickedURLs.count))
                }
            }
        }
        .fullScreenCover(isPresented: $showingFileImporter) {
            UuDocumentOpenPicker { urls in
                guard !urls.isEmpty else { return }
                session.sendFiles(urls, generation: session.transfers.generation)
                activeTab = 0
                if urls.count == 1, let first = urls.first {
                    controller.showToast(L10n.format("已加入发送队列：{0}", first.lastPathComponent))
                } else {
                    controller.showToast(L10n.format("已加入发送队列（共 {0} 个文件）", urls.count))
                }
            }
            .ignoresSafeArea()
        }
        .sheet(isPresented: Binding(
            get: { exportingFileURL != nil },
            set: { if !$0 { exportingFileURL = nil } }
        )) {
            if let url = exportingFileURL {
                UuDocumentExportSheet(fileURL: url)
            }
        }
        .alert("重复保存确认", isPresented: Binding(
            get: { pendingDuplicateSaveRecord != nil },
            set: { if !$0 { pendingDuplicateSaveRecord = nil } }
        )) {
            Button("取消", role: .cancel) {
                pendingDuplicateSaveRecord = nil
            }
            Button("继续保存") {
                if let rec = pendingDuplicateSaveRecord, let url = rec.completedURL {
                    exportingFileURL = url
                }
                pendingDuplicateSaveRecord = nil
            }
        } message: {
            Text(L10n.format("「{0}」已保存过一次，是否再次导出保存？", pendingDuplicateSaveRecord?.name ?? ""))
        }
        .onValueChange(of: session.fileBrowserEventRevision) { _ in
            handleRemoteFileBrowserEvent(session.latestFileBrowserEvent)
        }
        .onDisappear {
            cancelActiveRemoteListIfNeeded()
        }
    }

    // MARK: - Main File Transfer View (Scroll-Edge Floating Header)

    private var mainTransferView: some View {
        let headerH: CGFloat = cutout.top + 60
        let canTransfer = !session.viewOnly && session.isConnected
        let transferring = session.fileTransferRecords.filter { !$0.failed && $0.progress < 1.0 && $0.completedURL == nil }
        let received = session.fileTransferRecords.filter { !$0.sending && ($0.failed || $0.progress >= 1.0 || $0.completedURL != nil) }
        let sent = session.fileTransferRecords.filter { $0.sending && ($0.failed || $0.progress >= 1.0) }
        let activeRecords: [UuFileTransferRecord] = {
            switch activeTab {
            case 0: return transferring
            case 1: return received
            default: return sent
            }
        }()

        return ZStack(alignment: .top) {
            // Full-bleed scrollable content gliding smoothly beneath the floating glass header
            ScrollView(.vertical, showsIndicators: true) {
                VStack(spacing: 12) {
                    // 3 Action Cards
                    HStack(spacing: 10) {
                        actionCard(
                            icon: "uu_ic_photo",
                            title: L10n.tr("发送照片＆视频"),
                            subtitle: L10n.tr("从手机相册选择"),
                            enabled: canTransfer
                        ) {
                            showingPhotoPicker = true
                        }

                        actionCard(
                            icon: "uu_ic_folder",
                            title: L10n.tr("发送文件"),
                            subtitle: L10n.tr("浏览“文件”App"),
                            enabled: canTransfer
                        ) {
                            showingFileImporter = true
                        }

                        actionCard(
                            icon: "uu_ic_download",
                            title: L10n.tr("从电脑下载"),
                            subtitle: L10n.tr("浏览远端磁盘目录"),
                            enabled: canTransfer
                        ) {
                            openRemoteDirectoryBrowser()
                        }
                    }

                    // 3 Task Tabs: 传输中 | 已接收 | 已发送
                    HStack(spacing: 5) {
                        taskTabButton(title: L10n.format("传输中 ({0})", transferring.count), index: 0)
                        taskTabButton(title: L10n.format("已接收 ({0})", received.count), index: 1)
                        taskTabButton(title: L10n.format("已发送 ({0})", sent.count), index: 2)
                    }
                    .padding(4)
                    .background(LGColors.segmentTrack, in: RoundedRectangle(cornerRadius: LGRadius.md, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: LGRadius.md, style: .continuous)
                            .strokeBorder(LGColors.cardSubtleStroke, lineWidth: 0.6)
                    )

                    if activeRecords.isEmpty {
                        VStack(spacing: 10) {
                            UuIconView(name: "uu_ic_file_transfer", size: 34, tint: LGColors.blue.opacity(0.55))
                            Text(L10n.tr(activeTab == 0 ? "当前没有正在传输的文件" : (activeTab == 1 ? "暂无已接收的文件" : "暂无已发送的文件")))
                                .font(.system(size: 13.5, weight: .medium))
                                .foregroundStyle(LGColors.inkSecondary)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 44)
                        .lgInsetSurface(cornerRadius: LGRadius.xl)
                    } else {
                        LazyVStack(spacing: 8) {
                            ForEach(activeRecords) { rec in
                                transferRecordRow(rec)
                            }
                        }
                    }
                }
                .padding(.top, headerH + 6)
                .padding(.bottom, cutout.bottom + 18)
                .padding(.leading, cutout.leading)
                .padding(.trailing, cutout.trailing)
            }

            // Floating Glass Header with Scroll-Edge Feather
            VStack(spacing: 0) {
                HStack(spacing: 10) {
                    LGGlassGroup(spacing: 8) {
                        LGHeaderBackButton(title: L10n.tr("返回")) {
                            cancelActiveRemoteListIfNeeded()
                            onClose()
                        }
                    }

                    VStack(alignment: .leading, spacing: 1) {
                        Text("文件传输")
                            .font(.system(size: 17, weight: .bold))
                            .foregroundStyle(LGColors.inkPrimary)
                            .lineLimit(1)
                        Text(L10n.format("正在与 {0} 互传文件", session.currentHostDisplayName))
                            .font(.system(size: 11.5))
                            .foregroundStyle(LGColors.inkSecondary)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 8)

                    LGGlassGroup(spacing: 8) {
                        LGHeaderCloseButton {
                            cancelActiveRemoteListIfNeeded()
                            onClose()
                        }
                    }
                }
                .padding(.top, cutout.top + 4)
                .padding(.bottom, 10)
                .padding(.leading, cutout.leading)
                .padding(.trailing, cutout.trailing)
            }
            .background(LGFloatingHeaderBackdrop())
        }
    }

    private func actionCard(icon: String, title: String, subtitle: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button {
            guard enabled else { return }
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            VStack(spacing: 6) {
                ZStack {
                    Circle()
                        .fill(LGColors.blue.opacity(enabled ? 0.14 : 0.06))
                        .frame(width: 40, height: 40)
                    UuIconView(name: icon, size: 21, tint: enabled ? LGColors.blue : LGColors.inkTertiary)
                }
                Text(title)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(LGColors.inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.78)
                Text(subtitle)
                    .font(.system(size: 11))
                    .foregroundStyle(LGColors.inkSecondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.78)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 13)
            .padding(.horizontal, 8)
            .background(
                LGRoundedGlassBackground(cornerRadius: LGRadius.lg, feather: .heroCard, accentGlow: enabled ? LGColors.blue : nil)
            )
            .contentShape(RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous))
            .opacity(enabled ? 1.0 : 0.48)
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.97))
        .disabled(!enabled)
    }

    private func taskTabButton(title: String, index: Int) -> some View {
        let selected = (activeTab == index)
        return Button {
            withAnimation(LGMotion.press) {
                activeTab = index
            }
        } label: {
            Text(title)
                .font(.system(size: 12.5, weight: selected ? .bold : .medium))
                .monospacedDigit()
                .foregroundStyle(selected ? LGColors.onPrimaryGlassButton : LGColors.inkSecondary)
                .frame(maxWidth: .infinity)
                .frame(minHeight: 34)
                .background(
                    selected ? LGColors.blue : Color.clear,
                    in: RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                )
                .contentShape(RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous))
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.98))
    }

    private func transferRecordRow(_ rec: UuFileTransferRecord) -> some View {
        let completed = !rec.failed && (rec.progress >= 1.0 || rec.completedURL != nil)
        return HStack(spacing: 11) {
            ZStack {
                RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                    .fill((rec.failed ? LGColors.coral : LGColors.blue).opacity(0.14))
                    .frame(width: 36, height: 36)
                UuIconView(
                    name: "uu_ic_file_transfer",
                    size: 18,
                    tint: rec.failed ? LGColors.coral : LGColors.blue
                )
            }

            VStack(alignment: .leading, spacing: 4) {
                Text(rec.name)
                    .font(.system(size: 13.5, weight: .semibold))
                    .foregroundStyle(LGColors.inkPrimary)
                    .lineLimit(1)

                let statusText: String = {
                    if rec.failed { return L10n.tr("传输失败") }
                    if completed { return L10n.tr(rec.sending ? "已发送至电脑" : "已接收至本机") }
                    let pct = Int((rec.progress * 100.0).rounded())
                    return L10n.format(rec.sending ? "正在发送 · {0}%" : "正在接收 · {0}%", pct)
                }()

                Text(statusText)
                    .font(.system(size: 11.5))
                    .monospacedDigit()
                    .foregroundStyle(rec.failed ? LGColors.coral : LGColors.inkSecondary)

                if !rec.failed && !completed {
                    ProgressView(value: min(max(rec.progress, 0), 1), total: 1.0)
                        .tint(LGColors.blue)
                }
            }

            Spacer(minLength: 6)

            if rec.failed, rec.sending, !session.viewOnly,
               session.transfers.items.contains(where: { $0.sending && $0.state == .failed && $0.name == rec.name }) {
                Button {
                    if session.retryFailedUuTransfer(named: rec.name) {
                        activeTab = 0
                        controller.showToast(L10n.format("已重新加入发送队列：{0}", rec.name))
                    }
                } label: {
                    Text(NSLocalizedString("重试", comment: ""))
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(LGColors.onPrimaryGlassButton)
                        .padding(.horizontal, 12)
                        .frame(minHeight: 34)
                        .background(LGColors.coral, in: Capsule(style: .continuous))
                        .contentShape(Capsule(style: .continuous))
                }
                .buttonStyle(LGTactileScaleButtonStyle(scale: 0.96))
            } else if !rec.sending, completed, let fileURL = rec.completedURL {
                let savedOnce = savedRecordIDs.contains(rec.id)
                Button {
                    if savedOnce {
                        pendingDuplicateSaveRecord = rec
                    } else {
                        savedRecordIDs.insert(rec.id)
                        exportingFileURL = fileURL
                    }
                } label: {
                    Text(L10n.tr(savedOnce ? "再次保存" : "保存至手机"))
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(savedOnce ? LGColors.inkPrimary : LGColors.onPrimaryGlassButton)
                        .padding(.horizontal, 12)
                        .frame(minHeight: 34)
                        .background(
                            savedOnce ? LGColors.chipSurface : LGColors.blue,
                            in: Capsule(style: .continuous)
                        )
                        .contentShape(Capsule(style: .continuous))
                }
                .buttonStyle(LGTactileScaleButtonStyle(scale: 0.96))
            }
        }
        .padding(12)
        .lgInsetSurface(cornerRadius: LGRadius.lg)
    }

    // MARK: - Remote PC Directory Browser ("file_browser" v1)

    private var remoteDirectoryBrowserView: some View {
        let headerH: CGFloat = cutout.top + 104

        return ZStack(alignment: .top) {
            // Directory Content Area (edge-to-edge scrolling underneath floating chrome)
            Group {
                if !session.supportsFileBrowser {
                    VStack(spacing: 10) {
                        Spacer()
                        Image(systemName: "externaldrive.badge.xmark")
                            .font(.system(size: 32, weight: .medium))
                            .foregroundStyle(LGColors.inkTertiary)
                        Text("当前被控端版本不支持远程目录浏览\n请升级电脑端 CrossDesk，或在电脑端直接将文件发送至本机。")
                            .font(.system(size: 13.5))
                            .multilineTextAlignment(.center)
                            .foregroundStyle(LGColors.inkSecondary)
                        Spacer()
                    }
                    .padding(.top, headerH)
                    .padding(.leading, cutout.leading + 12)
                    .padding(.trailing, cutout.trailing + 12)
                } else if listLoading {
                    VStack(spacing: 12) {
                        Spacer()
                        ProgressView()
                            .tint(LGColors.blue)
                        Text("正在读取远程电脑目录…")
                            .font(.system(size: 13.5, weight: .medium))
                            .foregroundStyle(LGColors.inkSecondary)
                        Spacer()
                    }
                    .padding(.top, headerH)
                } else if !listError.isEmpty {
                    VStack(spacing: 12) {
                        Spacer()
                        Image(systemName: "exclamationmark.triangle")
                            .font(.system(size: 30, weight: .medium))
                            .foregroundStyle(LGColors.coral)
                        Text(L10n.format("目录读取失败：{0}", listError))
                            .font(.system(size: 13.5))
                            .multilineTextAlignment(.center)
                            .foregroundStyle(LGColors.coral)
                        Button("重试") {
                            requestRemoteDirectory(isAtRoots ? "@roots" : currentRemotePath, pushHistory: false)
                        }
                        .buttonStyle(LGSecondaryGlassButtonStyle(compact: true, accent: LGColors.blue))
                        Spacer()
                    }
                    .padding(.top, headerH)
                    .padding(.leading, cutout.leading + 12)
                    .padding(.trailing, cutout.trailing + 12)
                } else if remoteEntries.isEmpty {
                    VStack(spacing: 10) {
                        Spacer()
                        Image(systemName: "folder")
                            .font(.system(size: 32, weight: .light))
                            .foregroundStyle(LGColors.inkTertiary)
                        Text("此目录为空")
                            .font(.system(size: 13.5))
                            .foregroundStyle(LGColors.inkSecondary)
                        Spacer()
                    }
                    .padding(.top, headerH)
                } else {
                    ScrollView(.vertical, showsIndicators: true) {
                        LazyVStack(spacing: 7) {
                            ForEach(remoteEntries) { entry in
                                remoteEntryRow(entry)
                            }
                        }
                        .padding(.top, headerH + 6)
                        .padding(.bottom, cutout.bottom + 18)
                        .padding(.leading, cutout.leading)
                        .padding(.trailing, cutout.trailing)
                    }
                }
            }

            // Floating Top Bar + Clickable Path Breadcrumb Strip
            VStack(spacing: 8) {
                HStack(spacing: 10) {
                    LGGlassGroup(spacing: 8) {
                        LGHeaderBackButton(title: L10n.tr(isAtRoots ? "传输页" : "上一级")) {
                            navigateUpOrBack()
                        }
                    }

                    Text("远程电脑文件")
                        .font(.system(size: 16.5, weight: .bold))
                        .foregroundStyle(LGColors.inkPrimary)
                        .lineLimit(1)

                    Spacer(minLength: 6)

                    LGGlassGroup(spacing: 8) {
                        HStack(spacing: 8) {
                            if !selectedRemotePaths.isEmpty {
                                Button {
                                    downloadSelectedRemoteFiles()
                                } label: {
                                    Text(L10n.format("下载 ({0})", selectedRemotePaths.count))
                                        .font(.system(size: 12.5, weight: .bold))
                                        .monospacedDigit()
                                }
                                .buttonStyle(LGPrimaryGlassButtonStyle(compact: true))
                            }

                            LGHeaderCloseButton {
                                cancelActiveRemoteListIfNeeded()
                                browsingRemotePC = false
                                dirHistory.removeAll()
                                onClose()
                            }
                        }
                    }
                }

                // Interactive Clickable Breadcrumb Bar + Refresh
                HStack(spacing: 8) {
                    ScrollViewReader { scrollProxy in
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 4) {
                                let crumbs = buildBreadcrumbs()
                                ForEach(Array(crumbs.enumerated()), id: \.element.id) { idx, seg in
                                    let isLast = (idx == crumbs.count - 1)
                                    Button {
                                        guard !isLast else { return }
                                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                        navigateToBreadcrumb(seg.path)
                                    } label: {
                                        HStack(spacing: 3) {
                                            if idx == 0 {
                                                Image(systemName: "desktopcomputer")
                                                    .font(.system(size: 11, weight: .semibold))
                                            }
                                            Text(seg.title)
                                                .font(.system(size: 12, weight: isLast ? .bold : .medium))
                                                .lineLimit(1)
                                        }
                                        .foregroundStyle(isLast ? LGColors.inkPrimary : LGColors.blue)
                                        .padding(.horizontal, 9)
                                        .frame(minHeight: 30)
                                        .background(
                                            isLast ? LGColors.insetCard : LGColors.chipSurface,
                                            in: Capsule(style: .continuous)
                                        )
                                        .contentShape(Capsule(style: .continuous))
                                    }
                                    .buttonStyle(LGTactileScaleButtonStyle(scale: 0.96))
                                    .disabled(isLast)
                                    .id(seg.id)

                                    if !isLast {
                                        Image(systemName: "chevron.right")
                                            .font(.system(size: 9.5, weight: .bold))
                                            .foregroundStyle(LGColors.inkTertiary)
                                    }
                                }
                            }
                        }
                        .onValueChange(of: currentRemotePath) { _ in
                            if let lastID = buildBreadcrumbs().last?.id {
                                withAnimation(.easeOut(duration: 0.18)) {
                                    scrollProxy.scrollTo(lastID, anchor: .trailing)
                                }
                            }
                        }
                    }

                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        let target = isAtRoots ? "@roots" : currentRemotePath
                        requestRemoteDirectory(target, pushHistory: false)
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(LGColors.inkPrimary)
                            .frame(width: 34, height: 30)
                            .background(LGColors.insetCard, in: Capsule(style: .continuous))
                            .overlay(Capsule(style: .continuous).strokeBorder(LGColors.cardSubtleStroke, lineWidth: 0.6))
                            .contentShape(Capsule(style: .continuous))
                    }
                    .buttonStyle(LGTactileScaleButtonStyle(scale: 0.94))
                    .accessibilityLabel("刷新")
                }
            }
            .padding(.top, cutout.top + 4)
            .padding(.bottom, 10)
            .padding(.leading, cutout.leading)
            .padding(.trailing, cutout.trailing)
            .background(LGFloatingHeaderBackdrop())
        }
    }

    private func remoteEntryRow(_ entry: RemoteEntry) -> some View {
        let isSelected = selectedRemotePaths.contains(entry.path)
        return Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            if entry.isDirectoryLike {
                requestRemoteDirectory(entry.path, pushHistory: true)
            } else if !entry.path.isEmpty {
                if isSelected {
                    selectedRemotePaths.remove(entry.path)
                } else {
                    selectedRemotePaths.insert(entry.path)
                }
            }
        } label: {
            HStack(spacing: 11) {
                if !entry.isDirectoryLike && !entry.path.isEmpty {
                    Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                        .font(.system(size: 20, weight: .medium))
                        .foregroundStyle(isSelected ? LGColors.blue : LGColors.inkTertiary)
                }

                ZStack {
                    RoundedRectangle(cornerRadius: LGRadius.sm, style: .continuous)
                        .fill((entry.isDirectoryLike ? LGColors.blue : LGColors.cyan).opacity(0.13))
                        .frame(width: 34, height: 34)
                    UuIconView(
                        name: entry.isDirectoryLike ? "uu_ic_folder" : "uu_ic_file_transfer",
                        size: 18,
                        tint: entry.isDirectoryLike ? LGColors.blue : LGColors.inkSecondary
                    )
                }

                VStack(alignment: .leading, spacing: 2) {
                    Text(entry.name.isEmpty ? entry.path : entry.name)
                        .font(.system(size: 13.5, weight: entry.isDirectoryLike ? .semibold : .medium))
                        .foregroundStyle(LGColors.inkPrimary)
                        .lineLimit(1)
                    if !entry.isDirectoryLike && entry.sizeBytes >= 0 {
                        Text(Self.formatBytes(entry.sizeBytes))
                            .font(.system(size: 11))
                            .monospacedDigit()
                            .foregroundStyle(LGColors.inkSecondary)
                    }
                }

                Spacer(minLength: 8)

                if entry.isDirectoryLike {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(LGColors.blue)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .frame(minHeight: 50)
            .background(
                isSelected ? LGColors.blue.opacity(0.11) : LGColors.insetCard,
                in: RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous)
                    .strokeBorder(isSelected ? LGColors.blue.opacity(0.65) : LGColors.cardSubtleStroke, lineWidth: isSelected ? 1.1 : 0.6)
            )
            .contentShape(RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous))
        }
        .buttonStyle(LGTactileScaleButtonStyle(scale: 0.99))
    }

    // MARK: - Step-by-Step Directory Navigation & Breadcrumbs

    private func openRemoteDirectoryBrowser() {
        browsingRemotePC = true
        dirHistory.removeAll()
        currentRemotePath = "@roots"
        parentRemotePath = ""
        requestRemoteDirectory("@roots", pushHistory: false)
    }

    private func navigateUpOrBack() {
        cancelActiveRemoteListIfNeeded()
        if isAtRoots {
            browsingRemotePC = false
            dirHistory.removeAll()
            return
        }
        let target = resolveParentPath()
        // Trim history so repeated back clicks never revisit the current folder
        while let last = dirHistory.last, last == currentRemotePath || last == target {
            dirHistory.removeLast()
        }
        requestRemoteDirectory(target, pushHistory: false)
    }

    private func navigateToBreadcrumb(_ target: String) {
        cancelActiveRemoteListIfNeeded()
        if target == "@roots" {
            dirHistory.removeAll()
        } else if let idx = dirHistory.firstIndex(of: target) {
            dirHistory = Array(dirHistory.prefix(idx))
        }
        requestRemoteDirectory(target, pushHistory: false)
    }

    private func resolveParentPath() -> String {
        if !parentRemotePath.isEmpty && parentRemotePath != currentRemotePath {
            return parentRemotePath
        }
        if let prev = dirHistory.last, !prev.isEmpty, prev != currentRemotePath {
            return prev
        }
        return Self.computeParentPath(of: currentRemotePath)
    }

    private static func computeParentPath(of path: String) -> String {
        let trimmed = path.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || trimmed == "@roots" || trimmed == "/" {
            return "@roots"
        }
        // Windows drive root (e.g., "C:" or "C:\")
        if trimmed.count <= 3, trimmed.count >= 2 {
            let secondIdx = trimmed.index(after: trimmed.startIndex)
            if trimmed[secondIdx] == ":" {
                return "@roots"
            }
        }
        let isWindows = trimmed.contains("\\") || (trimmed.count >= 2 && trimmed[trimmed.index(after: trimmed.startIndex)] == ":")
        let sep: Character = isWindows ? "\\" : "/"
        var s = trimmed
        while s.count > 1 && (s.last == "/" || s.last == "\\") {
            s.removeLast()
        }
        guard let lastSep = s.lastIndex(of: sep) else {
            return "@roots"
        }
        let prefix = String(s[..<lastSep])
        if prefix.isEmpty {
            return isWindows ? "@roots" : "/"
        }
        if isWindows && prefix.count == 2 && prefix.last == ":" {
            return prefix + "\\"
        }
        return prefix
    }

    private func buildBreadcrumbs() -> [BreadcrumbSegment] {
        var result = [BreadcrumbSegment(id: "@roots", title: L10n.tr("电脑磁盘"), path: "@roots")]
        guard !isAtRoots else { return result }

        let p = currentRemotePath
        let isWindows = p.contains("\\") || (p.count >= 2 && p[p.index(after: p.startIndex)] == ":")
        if isWindows {
            let parts = p.split(whereSeparator: { $0 == "\\" || $0 == "/" }).map(String.init)
            var acc = ""
            for (idx, part) in parts.enumerated() {
                if idx == 0 && part.hasSuffix(":") {
                    acc = part + "\\"
                } else if acc.isEmpty {
                    acc = part
                } else if acc.hasSuffix("\\") {
                    acc += part
                } else {
                    acc += "\\" + part
                }
                result.append(BreadcrumbSegment(id: acc, title: part, path: acc))
            }
        } else {
            result.append(BreadcrumbSegment(id: "/", title: "/", path: "/"))
            let parts = p.split(separator: "/").map(String.init)
            var acc = ""
            for part in parts {
                acc += "/" + part
                result.append(BreadcrumbSegment(id: acc, title: part, path: acc))
            }
        }
        return result
    }

    private func requestRemoteDirectory(_ remotePath: String, pushHistory: Bool) {
        cancelActiveRemoteListIfNeeded()
        if pushHistory && !currentRemotePath.isEmpty && currentRemotePath != remotePath {
            if dirHistory.last != currentRemotePath {
                dirHistory.append(currentRemotePath)
            }
        }
        // Update displayed path & derived parent immediately so rapid back clicks work deterministically
        currentRemotePath = remotePath
        parentRemotePath = (remotePath == "@roots" || remotePath.isEmpty) ? "" : Self.computeParentPath(of: remotePath)
        selectedRemotePaths.removeAll()
        listError = ""
        guard session.supportsFileBrowser else {
            listLoading = false
            return
        }
        listLoading = true
        session.listRemoteDirectory(remotePath) { reqID in
            if reqID == 0 {
                listLoading = false
                listError = L10n.tr("无法发起远程目录读取请求")
            } else {
                activeListRequestID = reqID
            }
        }
    }

    private func cancelActiveRemoteListIfNeeded() {
        if activeListRequestID > 0 {
            session.cancelRemoteDirectoryList(activeListRequestID)
            activeListRequestID = 0
        }
        listLoading = false
    }

    private func downloadSelectedRemoteFiles() {
        let targets = Array(selectedRemotePaths)
        guard !targets.isEmpty else { return }
        session.downloadRemotePaths(targets) { reqID in
            if reqID > 0 {
                controller.showToast(L10n.format("已请求从电脑下载 {0} 项文件", targets.count))
                selectedRemotePaths.removeAll()
                browsingRemotePC = false
                dirHistory.removeAll()
                activeTab = 0
            } else {
                controller.showToast(L10n.tr("下载请求发送失败"))
            }
        }
    }

    private func handleRemoteFileBrowserEvent(_ rawData: Data?) {
        guard let rawData,
              let obj = (try? JSONSerialization.jsonObject(with: rawData)) as? [String: Any],
              let evType = obj["event"] as? String else {
            return
        }
        if evType == "list_result" {
            let reqID = UInt32(obj["requestId"] as? Int ?? 0)
            guard reqID == activeListRequestID else { return }
            activeListRequestID = 0
            listLoading = false
            let ok = obj["ok"] as? Bool ?? false
            if ok {
                let resolved = obj["path"] as? String ?? currentRemotePath
                currentRemotePath = resolved
                let rawParent = obj["parent"] as? String ?? ""
                if resolved.isEmpty || resolved == "@roots" {
                    parentRemotePath = ""
                } else if rawParent.isEmpty || rawParent == resolved {
                    parentRemotePath = "@roots"
                } else {
                    parentRemotePath = rawParent
                }

                let rawEntries = obj["entries"] as? [[String: Any]] ?? []
                let isRoots = currentRemotePath.isEmpty || currentRemotePath == "@roots"
                let winSep = currentRemotePath.contains("\\")
                    || (currentRemotePath.count >= 2 && currentRemotePath[currentRemotePath.index(after: currentRemotePath.startIndex)] == ":")
                let sep = winSep ? "\\" : "/"
                remoteEntries = rawEntries.enumerated().map { idx, item in
                    let name = item["name"] as? String ?? ""
                    var fullPath = item["path"] as? String ?? ""
                    if fullPath.isEmpty && !name.isEmpty {
                        if isRoots {
                            fullPath = name
                        } else if currentRemotePath.hasSuffix("/") || currentRemotePath.hasSuffix("\\") {
                            fullPath = currentRemotePath + name
                        } else {
                            fullPath = currentRemotePath + sep + name
                        }
                    }
                    let wireId = (item["id"] as? String)
                        ?? (item["id"] as? NSNumber)?.stringValue
                        ?? ""
                    let entryId = !wireId.isEmpty ? wireId : (!fullPath.isEmpty ? "\(fullPath)#\(idx)" : "\(name)#\(idx)")
                    let rawKind = (item["kind"] as? String ?? "").lowercased()
                    let isDir = (item["directory"] as? Bool ?? false)
                        || (item["is_dir"] as? Bool ?? false)
                        || rawKind == "dir" || rawKind == "directory"
                        || rawKind == "drive" || rawKind == "root" || isRoots
                    let resolvedKind = isRoots ? "drive" : (isDir ? "dir" : "file")
                    let sizeVal = (item["size"] as? NSNumber)?.int64Value
                        ?? (item["sizeBytes"] as? NSNumber)?.int64Value ?? -1
                    return RemoteEntry(
                        id: entryId,
                        name: name,
                        path: fullPath,
                        kind: resolvedKind,
                        sizeBytes: isDir ? -1 : sizeVal
                    )
                }
                listError = ""
            } else {
                listError = (obj["error"] as? String) ?? (obj["errorMessage"] as? String) ?? L10n.tr("目录读取失败")
            }
        } else if evType == "download_queued" || evType == "download_ack" || evType == "download_notice" {
            let ok = obj["ok"] as? Bool ?? false
            if !ok {
                let err = (obj["error"] as? String) ?? (obj["errorMessage"] as? String) ?? L10n.tr("电脑端拒绝下载请求")
                controller.showToast(err)
            }
        }
    }

    private static func formatBytes(_ bytes: Int64) -> String {
        if bytes < 1024 { return "\(bytes) B" }
        if bytes < 1024 * 1024 { return String(format: "%.1f KB", Double(bytes) / 1024.0) }
        if bytes < 1024 * 1024 * 1024 { return String(format: "%.1f MB", Double(bytes) / (1024.0 * 1024.0)) }
        return String(format: "%.2f GB", Double(bytes) / (1024.0 * 1024.0 * 1024.0))
    }
}

// MARK: - UIKit Photo/Video Picker & Document Export Wrappers

private struct UuPhotoVideoPickerSheet: UIViewControllerRepresentable {
    let onPicked: ([URL]) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onPicked: onPicked)
    }

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var config = PHPickerConfiguration(photoLibrary: .shared())
        config.selectionLimit = 0
        config.filter = .any(of: [.images, .videos])
        let picker = PHPickerViewController(configuration: config)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: PHPickerViewController, context: Context) {}

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        let onPicked: ([URL]) -> Void

        init(onPicked: @escaping ([URL]) -> Void) {
            self.onPicked = onPicked
        }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            picker.dismiss(animated: true)
            let providers = results.map(\.itemProvider).filter {
                $0.hasItemConformingToTypeIdentifier(UTType.item.identifier)
            }
            guard !providers.isEmpty else {
                onPicked([])
                return
            }
            let group = DispatchGroup()
            let lock = NSLock()
            var staged: [URL] = []
            let stageDir = FileManager.default.temporaryDirectory
                .appendingPathComponent("UuPickedMedia", isDirectory: true)
            try? FileManager.default.createDirectory(at: stageDir, withIntermediateDirectories: true)
            // Purge stale staged media files older than 30 minutes so temporary storage does not grow unbounded.
            if let existing = try? FileManager.default.contentsOfDirectory(
                at: stageDir,
                includingPropertiesForKeys: [.contentModificationDateKey],
                options: .skipsHiddenFiles
            ) {
                let cutoff = Date().addingTimeInterval(-1800)
                for url in existing {
                    if let mtime = (try? url.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate,
                       mtime < cutoff {
                        try? FileManager.default.removeItem(at: url)
                    }
                }
            }

            for (index, provider) in providers.enumerated() {
                group.enter()
                provider.loadFileRepresentation(forTypeIdentifier: UTType.item.identifier) { tempURL, _ in
                    defer { group.leave() }
                    guard let tempURL else { return }
                    let baseName = tempURL.lastPathComponent
                    var dstURL = stageDir.appendingPathComponent(baseName)
                    if FileManager.default.fileExists(atPath: dstURL.path) {
                        let stem = dstURL.deletingPathExtension().lastPathComponent
                        let ext = dstURL.pathExtension
                        let unique = ext.isEmpty
                            ? "\(stem)_\(index)_\(Int(Date().timeIntervalSince1970))"
                            : "\(stem)_\(index)_\(Int(Date().timeIntervalSince1970)).\(ext)"
                        dstURL = stageDir.appendingPathComponent(unique)
                    }
                    do {
                        try FileManager.default.copyItem(at: tempURL, to: dstURL)
                        lock.lock()
                        staged.append(dstURL)
                        lock.unlock()
                    } catch {}
                }
            }
            group.notify(queue: .main) {
                self.onPicked(staged)
            }
        }
    }
}

private struct UuDocumentOpenPicker: UIViewControllerRepresentable {
    @Environment(\.dismiss) private var dismiss
    let onPicked: ([URL]) -> Void

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let picker: UuDocumentOpenPicker
        init(_ picker: UuDocumentOpenPicker) { self.picker = picker }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            if !urls.isEmpty { picker.onPicked(urls) }
            picker.dismiss()
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            picker.dismiss()
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let controller = UIDocumentPickerViewController(forOpeningContentTypes: [.item], asCopy: false)
        controller.allowsMultipleSelection = true
        controller.delegate = context.coordinator
        return controller
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}
}

private struct UuDocumentExportSheet: UIViewControllerRepresentable {
    let fileURL: URL

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        UIDocumentPickerViewController(forExporting: [fileURL], asCopy: true)
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}
}
