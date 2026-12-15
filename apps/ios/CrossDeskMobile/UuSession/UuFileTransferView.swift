import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// M7 Layer 7 UU Full-Screen Light-Theme File Transfer Page & Remote PC Directory Browser on iOS:
/// - 3 Action Cards: 发送照片＆视频 | 发送文件 | 从电脑下载 (Remote PC Directory Browser over "file_browser" v1)
/// - 3 Task Tabs: 传输中 | 已接收 (with duplicate-save confirmation & Files export) | 已发送
struct UuFileTransferModalView: View {
    @ObservedObject var session: RemoteSessionModel
    @ObservedObject var controller: UuSessionController
    let safeInsets: EdgeInsets
    let onClose: () -> Void

    private struct RemoteEntry: Identifiable {
        var id: String { path.isEmpty ? name : path }
        let name: String
        let path: String
        let kind: String // "drive", "dir", "file"
        let sizeBytes: Int64

        var isDirectoryLike: Bool {
            let low = kind.lowercased()
            return low == "dir" || low == "drive"
        }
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
    @State private var listError = ""
    @State private var remoteEntries: [RemoteEntry] = []
    @State private var selectedRemotePaths: Set<String> = []

    var body: some View {
        ZStack {
            LGAuroraBackground(preset: .brandBlue)

            Group {
                if browsingRemotePC {
                    remoteDirectoryBrowserView
                } else {
                    mainTransferView
                }
            }
            .padding(.top, max(8, safeInsets.top))
            .padding(.bottom, max(8, safeInsets.bottom))
            .padding(.leading, safeInsets.leading)
            .padding(.trailing, safeInsets.trailing)
        }
        .sheet(isPresented: $showingPhotoPicker) {
            UuPhotoVideoPickerSheet { pickedURL in
                if let url = pickedURL {
                    session.sendFile(url)
                    activeTab = 0
                    controller.showToast("已加入发送队列：\(url.lastPathComponent)")
                }
            }
        }
        .fileImporter(
            isPresented: $showingFileImporter,
            allowedContentTypes: [.item],
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                if !urls.isEmpty {
                    session.sendFiles(urls, generation: session.transfers.generation)
                    activeTab = 0
                    if urls.count == 1, let first = urls.first {
                        controller.showToast("已加入发送队列：\(first.lastPathComponent)")
                    } else {
                        controller.showToast("已加入发送队列（共 \(urls.count) 个文件）")
                    }
                }
            case .failure(let error):
                if (error as? CocoaError)?.code != .userCancelled {
                    session.transfers.importFailed = true
                    controller.showToast("无法读取所选文件，请重试")
                }
            }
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
            Text("「\(pendingDuplicateSaveRecord?.name ?? "")」已保存过一次，是否再次导出保存？")
        }
        .onValueChange(of: session.fileBrowserEventRevision) { _ in
            handleRemoteFileBrowserEvent(session.latestFileBrowserEvent)
        }
        .onDisappear {
            cancelActiveRemoteListIfNeeded()
        }
    }

    // MARK: - Main File Transfer View

    private var mainTransferView: some View {
        VStack(spacing: 10) {
            // Top Bar
            HStack(spacing: 12) {
                Button {
                    cancelActiveRemoteListIfNeeded()
                    onClose()
                } label: {
                    HStack(spacing: 4) {
                        UuIconView(name: "uu_ic_back", size: 16, tint: UuColors.textPrimaryLight)
                        Text("返回")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(UuColors.textPrimaryLight)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 6)
                }
                .buttonStyle(.plain)

                VStack(alignment: .leading, spacing: 2) {
                    Text("文件传输")
                        .font(.system(size: 17, weight: .bold))
                        .foregroundStyle(UuColors.textPrimaryLight)
                    Text("正在与 \(session.currentHostDisplayName) 互传文件")
                        .font(.system(size: 11.5))
                        .foregroundStyle(UuColors.textSecondaryLight)
                        .lineLimit(1)
                }
                Spacer()
            }
            .padding(.horizontal, 14)
            .padding(.top, 10)

            Divider()

            // 3 Action Cards
            let canTransfer = !session.viewOnly && session.isConnected
            HStack(spacing: 10) {
                actionCard(
                    icon: "uu_ic_photo",
                    title: "发送照片＆视频",
                    subtitle: "从手机相册选择",
                    enabled: canTransfer
                ) {
                    showingPhotoPicker = true
                }

                actionCard(
                    icon: "uu_ic_folder",
                    title: "发送文件",
                    subtitle: "浏览“文件”App",
                    enabled: canTransfer
                ) {
                    showingFileImporter = true
                }

                actionCard(
                    icon: "uu_ic_download",
                    title: "从电脑下载",
                    subtitle: "浏览远端磁盘目录",
                    enabled: canTransfer
                ) {
                    openRemoteDirectoryBrowser()
                }
            }
            .padding(.horizontal, 14)

            // 3 Task Tabs: 传输中 | 已接收 | 已发送
            let transferring = session.fileTransferRecords.filter { !$0.failed && $0.progress < 1.0 && $0.completedURL == nil }
            let received = session.fileTransferRecords.filter { !$0.sending && ($0.failed || $0.progress >= 1.0 || $0.completedURL != nil) }
            let sent = session.fileTransferRecords.filter { $0.sending && ($0.failed || $0.progress >= 1.0) }

            HStack(spacing: 6) {
                taskTabButton(title: "传输中 (\(transferring.count))", index: 0)
                taskTabButton(title: "已接收 (\(received.count))", index: 1)
                taskTabButton(title: "已发送 (\(sent.count))", index: 2)
            }
            .padding(4)
            .background(UuColors.lightSubtleBg, in: RoundedRectangle(cornerRadius: 9))
            .padding(.horizontal, 14)

            let activeRecords: [UuFileTransferRecord] = {
                switch activeTab {
                case 0: return transferring
                case 1: return received
                default: return sent
                }
            }()

            ScrollView {
                if activeRecords.isEmpty {
                    VStack(spacing: 8) {
                        Spacer(minLength: 42)
                        UuIconView(name: "uu_ic_file_transfer", size: 32, tint: UuColors.textSecondaryLight.opacity(0.6))
                        Text(activeTab == 0 ? "当前没有正在传输的文件" : (activeTab == 1 ? "暂无已接收的文件" : "暂无已发送的文件"))
                            .font(.system(size: 13))
                            .foregroundStyle(UuColors.textSecondaryLight)
                        Spacer(minLength: 42)
                    }
                    .frame(maxWidth: .infinity)
                } else {
                    LazyVStack(spacing: 8) {
                        ForEach(activeRecords) { rec in
                            transferRecordRow(rec)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 4)
                }
            }
        }
    }

    private func actionCard(icon: String, title: String, subtitle: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button {
            if enabled { action() }
        } label: {
            VStack(spacing: 5) {
                UuIconView(name: icon, size: 24, tint: enabled ? UuColors.brandBlue : UuColors.textSecondaryLight)
                Text(title)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(UuColors.textPrimaryLight)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                Text(subtitle)
                    .font(.system(size: 11))
                    .foregroundStyle(UuColors.textSecondaryLight)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
            .padding(.horizontal, 8)
            .background(UuColors.lightCardBg, in: RoundedRectangle(cornerRadius: 11))
            .overlay(
                RoundedRectangle(cornerRadius: 11)
                    .stroke(LGColors.cardSubtleStroke, lineWidth: 0.75)
            )
            .opacity(enabled ? 1.0 : 0.45)
        }
        .buttonStyle(.plain)
    }

    private func taskTabButton(title: String, index: Int) -> some View {
        let selected = (activeTab == index)
        return Button {
            activeTab = index
        } label: {
            Text(title)
                .font(.system(size: 12.5, weight: selected ? .bold : .medium))
                .foregroundStyle(selected ? Color.white : UuColors.textPrimaryLight)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 7)
                .background(
                    selected ? UuColors.brandBlue : Color.clear,
                    in: RoundedRectangle(cornerRadius: 7)
                )
        }
        .buttonStyle(.plain)
    }

    private func transferRecordRow(_ rec: UuFileTransferRecord) -> some View {
        let completed = !rec.failed && (rec.progress >= 1.0 || rec.completedURL != nil)
        return HStack(spacing: 10) {
            UuIconView(
                name: "uu_ic_file_transfer",
                size: 20,
                tint: rec.failed ? UuColors.dangerRed : UuColors.brandBlue
            )

            VStack(alignment: .leading, spacing: 4) {
                Text(rec.name)
                    .font(.system(size: 13.5, weight: .semibold))
                    .foregroundStyle(UuColors.textPrimaryLight)
                    .lineLimit(1)

                let statusText: String = {
                    if rec.failed { return "传输失败" }
                    if completed { return rec.sending ? "已发送至电脑" : "已接收至本机" }
                    let pct = Int((rec.progress * 100.0).rounded())
                    return "\(rec.sending ? "正在发送" : "正在接收") · \(pct)%"
                }()

                Text(statusText)
                    .font(.system(size: 11.5))
                    .foregroundStyle(rec.failed ? UuColors.dangerRed : UuColors.textSecondaryLight)

                if !rec.failed && !completed {
                    ProgressView(value: min(max(rec.progress, 0), 1), total: 1.0)
                        .tint(UuColors.brandBlue)
                }
            }

            Spacer(minLength: 6)

            if !rec.sending, completed, let fileURL = rec.completedURL {
                let savedOnce = savedRecordIDs.contains(rec.id)
                Button {
                    if savedOnce {
                        pendingDuplicateSaveRecord = rec
                    } else {
                        savedRecordIDs.insert(rec.id)
                        exportingFileURL = fileURL
                    }
                } label: {
                    Text(savedOnce ? "再次保存" : "保存至手机")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(savedOnce ? UuColors.textPrimaryLight : .white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(
                            savedOnce ? UuColors.lightSubtleBg : UuColors.brandBlue,
                            in: RoundedRectangle(cornerRadius: 8)
                        )
                }
                .buttonStyle(.plain)
            }
        }
        .padding(12)
        .background(UuColors.lightCardBg, in: RoundedRectangle(cornerRadius: 10))
        .overlay(
            RoundedRectangle(cornerRadius: 10)
                .stroke(Color.black.opacity(0.07), lineWidth: 1)
        )
    }

    // MARK: - Remote PC Directory Browser ("file_browser" v1)

    private var remoteDirectoryBrowserView: some View {
        VStack(spacing: 8) {
            // Top Bar
            HStack(spacing: 10) {
                Button {
                    cancelActiveRemoteListIfNeeded()
                    browsingRemotePC = false
                } label: {
                    HStack(spacing: 4) {
                        UuIconView(name: "uu_ic_back", size: 16, tint: UuColors.textPrimaryLight)
                        Text("返回传输页")
                            .font(.system(size: 13.5, weight: .semibold))
                            .foregroundStyle(UuColors.textPrimaryLight)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 6)
                }
                .buttonStyle(.plain)

                Text("浏览远程电脑文件")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundStyle(UuColors.textPrimaryLight)

                Spacer()

                if !selectedRemotePaths.isEmpty {
                    Button {
                        downloadSelectedRemoteFiles()
                    } label: {
                        Text("下载选中 (\(selectedRemotePaths.count))")
                            .font(.system(size: 12.5, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(UuColors.brandBlue, in: RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 10)

            // Breadcrumb & Navigation Bar
            HStack(spacing: 8) {
                let pathTitle = (currentRemotePath.isEmpty || currentRemotePath == "@roots")
                    ? "电脑磁盘列表"
                    : currentRemotePath
                Text("当前路径：\(pathTitle)")
                    .font(.system(size: 12))
                    .foregroundStyle(UuColors.textSecondaryLight)
                    .lineLimit(1)
                    .truncationMode(.middle)

                Spacer()

                if !currentRemotePath.isEmpty && currentRemotePath != "@roots" {
                    Button {
                        let target = parentRemotePath.isEmpty ? "@roots" : parentRemotePath
                        requestRemoteDirectory(target)
                    } label: {
                        Text("上级目录")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(UuColors.textPrimaryLight)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(UuColors.lightCardBg, in: RoundedRectangle(cornerRadius: 6))
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    let target = currentRemotePath.isEmpty ? "@roots" : currentRemotePath
                    requestRemoteDirectory(target)
                } label: {
                    Text("刷新")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(UuColors.textPrimaryLight)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(UuColors.lightCardBg, in: RoundedRectangle(cornerRadius: 6))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(UuColors.lightSubtleBg, in: RoundedRectangle(cornerRadius: 8))
            .padding(.horizontal, 14)

            // Directory Content Area
            if !session.supportsFileBrowser {
                VStack(spacing: 8) {
                    Spacer()
                    Text("当前被控端版本不支持远程目录浏览\n请升级电脑端 CrossDesk，或在电脑端直接将文件发送至本机。")
                        .font(.system(size: 13.5))
                        .multilineTextAlignment(.center)
                        .foregroundStyle(UuColors.textSecondaryLight)
                    Spacer()
                }
                .padding(.horizontal, 24)
            } else if listLoading {
                VStack(spacing: 10) {
                    Spacer()
                    ProgressView()
                    Text("正在读取远程电脑目录…")
                        .font(.system(size: 13))
                        .foregroundStyle(UuColors.textSecondaryLight)
                    Spacer()
                }
            } else if !listError.isEmpty {
                VStack(spacing: 8) {
                    Spacer()
                    Text("目录读取失败：\(listError)")
                        .font(.system(size: 13.5))
                        .foregroundStyle(UuColors.dangerRed)
                    Spacer()
                }
                .padding(.horizontal, 20)
            } else if remoteEntries.isEmpty {
                VStack {
                    Spacer()
                    Text("此目录为空")
                        .font(.system(size: 13.5))
                        .foregroundStyle(UuColors.textSecondaryLight)
                    Spacer()
                }
            } else {
                ScrollView {
                    LazyVStack(spacing: 6) {
                        ForEach(remoteEntries) { entry in
                            remoteEntryRow(entry)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 4)
                }
            }
        }
    }

    private func remoteEntryRow(_ entry: RemoteEntry) -> some View {
        let isSelected = selectedRemotePaths.contains(entry.path)
        return HStack(spacing: 10) {
            if entry.kind.lowercased() != "drive" && !entry.path.isEmpty {
                Button {
                    if isSelected {
                        selectedRemotePaths.remove(entry.path)
                    } else {
                        selectedRemotePaths.insert(entry.path)
                    }
                } label: {
                    Image(systemName: isSelected ? "checkmark.square.fill" : "square")
                        .font(.system(size: 18))
                        .foregroundStyle(isSelected ? UuColors.brandBlue : UuColors.textSecondaryLight)
                }
                .buttonStyle(.plain)
            }

            UuIconView(
                name: entry.isDirectoryLike ? "uu_ic_folder" : "uu_ic_file_transfer",
                size: 20,
                tint: entry.isDirectoryLike ? UuColors.brandBlue : UuColors.textSecondaryLight
            )

            VStack(alignment: .leading, spacing: 2) {
                Text(entry.name.isEmpty ? entry.path : entry.name)
                    .font(.system(size: 13.5, weight: entry.isDirectoryLike ? .bold : .medium))
                    .foregroundStyle(UuColors.textPrimaryLight)
                    .lineLimit(1)
                if !entry.isDirectoryLike && entry.sizeBytes >= 0 {
                    Text(Self.formatBytes(entry.sizeBytes))
                        .font(.system(size: 11))
                        .foregroundStyle(UuColors.textSecondaryLight)
                }
            }

            Spacer()

            if entry.isDirectoryLike {
                Text("打开 ›")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(UuColors.brandBlue)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(UuColors.lightCardBg, in: RoundedRectangle(cornerRadius: 9))
        .overlay(
            RoundedRectangle(cornerRadius: 9)
                .stroke(isSelected ? UuColors.brandBlue : Color.black.opacity(0.06), lineWidth: 1)
        )
        .contentShape(Rectangle())
        .onTapGesture {
            if entry.isDirectoryLike {
                requestRemoteDirectory(entry.path)
            } else if !entry.path.isEmpty {
                if isSelected {
                    selectedRemotePaths.remove(entry.path)
                } else {
                    selectedRemotePaths.insert(entry.path)
                }
            }
        }
    }

    private func openRemoteDirectoryBrowser() {
        browsingRemotePC = true
        requestRemoteDirectory("@roots")
    }

    private func requestRemoteDirectory(_ remotePath: String) {
        cancelActiveRemoteListIfNeeded()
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
                listError = "无法发起远程目录读取请求"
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
                controller.showToast("已请求从电脑下载 \(targets.count) 项文件")
                selectedRemotePaths.removeAll()
                browsingRemotePC = false
                activeTab = 0
            } else {
                controller.showToast("下载请求发送失败")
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
                currentRemotePath = obj["path"] as? String ?? currentRemotePath
                parentRemotePath = obj["parent"] as? String ?? ""
                let rawEntries = obj["entries"] as? [[String: Any]] ?? []
                let isRoots = currentRemotePath.isEmpty || currentRemotePath == "@roots"
                let winSep = currentRemotePath.contains("\\")
                    || (currentRemotePath.count >= 2 && currentRemotePath[currentRemotePath.index(after: currentRemotePath.startIndex)] == ":")
                let sep = winSep ? "\\" : "/"
                remoteEntries = rawEntries.map { item in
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
                    let rawKind = (item["kind"] as? String ?? "").lowercased()
                    let isDir = (item["directory"] as? Bool ?? false)
                        || (item["is_dir"] as? Bool ?? false)
                        || rawKind == "dir" || rawKind == "directory"
                        || rawKind == "drive" || rawKind == "root" || isRoots
                    let resolvedKind = isRoots ? "drive" : (isDir ? "dir" : "file")
                    let sizeVal = (item["size"] as? NSNumber)?.int64Value
                        ?? (item["sizeBytes"] as? NSNumber)?.int64Value ?? -1
                    return RemoteEntry(
                        name: name,
                        path: fullPath,
                        kind: resolvedKind,
                        sizeBytes: isDir ? -1 : sizeVal
                    )
                }
                listError = ""
            } else {
                listError = (obj["error"] as? String) ?? (obj["errorMessage"] as? String) ?? "目录读取失败"
            }
        } else if evType == "download_queued" || evType == "download_ack" || evType == "download_notice" {
            let ok = obj["ok"] as? Bool ?? false
            if !ok {
                let err = (obj["error"] as? String) ?? (obj["errorMessage"] as? String) ?? "电脑端拒绝下载请求"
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
    let onPicked: (URL?) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onPicked: onPicked)
    }

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var config = PHPickerConfiguration(photoLibrary: .shared())
        config.selectionLimit = 1
        config.filter = .any(of: [.images, .videos])
        let picker = PHPickerViewController(configuration: config)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: PHPickerViewController, context: Context) {}

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        let onPicked: (URL?) -> Void

        init(onPicked: @escaping (URL?) -> Void) {
            self.onPicked = onPicked
        }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            picker.dismiss(animated: true)
            guard let provider = results.first?.itemProvider,
                  provider.hasItemConformingToTypeIdentifier(UTType.item.identifier) else {
                onPicked(nil)
                return
            }
            provider.loadFileRepresentation(forTypeIdentifier: UTType.item.identifier) { tempURL, _ in
                guard let tempURL else {
                    DispatchQueue.main.async { self.onPicked(nil) }
                    return
                }
                let stageDir = FileManager.default.temporaryDirectory
                    .appendingPathComponent("UuPickedMedia", isDirectory: true)
                try? FileManager.default.createDirectory(at: stageDir, withIntermediateDirectories: true)
                let dstURL = stageDir.appendingPathComponent(tempURL.lastPathComponent)
                try? FileManager.default.removeItem(at: dstURL)
                do {
                    try FileManager.default.copyItem(at: tempURL, to: dstURL)
                    DispatchQueue.main.async { self.onPicked(dstURL) }
                } catch {
                    DispatchQueue.main.async { self.onPicked(nil) }
                }
            }
        }
    }
}

private struct UuDocumentExportSheet: UIViewControllerRepresentable {
    let fileURL: URL

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        UIDocumentPickerViewController(forExporting: [fileURL], asCopy: true)
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}
}
