import AVFoundation
import CoreImage
import CoreImage.CIFilterBuiltins
import PhotosUI
import SwiftUI
import UIKit

// MARK: - Unified Cross-Platform Remote Share Protocol (Desktop + iOS + Android)

struct RemoteSharePayload: Equatable, Identifiable {
    let remoteID: String
    let deviceName: String
    let password: String
    let serverHost: String   // Empty => Official CrossDesk server
    let serverPort: Int      // 9099 default when self-hosted
    let viewOnly: Bool
    let rawToken: String

    var id: String { "\(remoteID)-\(rawToken)" }
    var isSelfHosted: Bool { !serverHost.isEmpty }
    var isLAN: Bool { remoteID.contains(":") }
    var effectiveServerPort: Int { (1...65535).contains(serverPort) ? serverPort : 9099 }

    var serverConfiguration: SignalServerConfiguration? {
        guard isSelfHosted else { return nil }
        return SignalServerConfiguration(host: serverHost, signalPort: effectiveServerPort)
    }

    var formattedID: String {
        let digits = remoteID.filter(\.isNumber)
        if !isLAN && digits.count == 9 {
            let a = digits.prefix(3)
            let b = digits.dropFirst(3).prefix(3)
            let c = digits.dropFirst(6)
            return "\(a) \(b) \(c)"
        }
        return remoteID
    }

    var serverDisplayName: String {
        if !isSelfHosted { return NSLocalizedString("官方服务器", comment: "") }
        return "\(serverHost):\(effectiveServerPort)"
    }

    func encodeURI() -> String {
        var obj: [String: Any] = ["id": Self.normalizeID(remoteID)]
        let trimmedName = deviceName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedName.isEmpty { obj["n"] = String(trimmedName.prefix(64)) }
        if !password.isEmpty { obj["pw"] = password }
        let trimmedHost = serverHost.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedHost.isEmpty && trimmedHost.lowercased() != "api.crossdesk.cn" {
            obj["s"] = trimmedHost
            if effectiveServerPort != 9099 { obj["pt"] = effectiveServerPort }
        }
        if viewOnly { obj["vo"] = 1 }
        guard let data = try? JSONSerialization.data(withJSONObject: obj, options: [.sortedKeys]) else {
            return ""
        }
        return "crossdesk://connect?v=1&p=\(Self.base64URLEncode(data))"
    }

    func formatShareCard() -> String {
        let uri = encodeURI()
        let devLine = deviceName.isEmpty ? formattedID : "\(deviceName) (\(formattedID))"
        let pwdNote = password.isEmpty
            ? L10n.tr("连接时输入密码")
            : L10n.tr("含访问密码")
        return [
            L10n.tr("CrossDesk 远控分享"),
            L10n.format("设备：{0}", devLine),
            L10n.format("节点：{0} · {1}", serverDisplayName, pwdNote),
            L10n.format("口令：{0}", uri),
            L10n.tr("复制整段内容打开 CrossDesk 即可一键连接")
        ].joined(separator: "\n")
    }

    static func normalizeID(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.contains(":") { return trimmed }
        let digits = trimmed.filter(\.isNumber)
        if digits.count == 9 && trimmed.allSatisfy({ $0.isNumber || $0.isWhitespace || $0 == "-" }) {
            return digits
        }
        return trimmed
    }

    static func extractAndParse(_ text: String) -> RemoteSharePayload? {
        guard !text.isEmpty, text.count <= 8192 else { return nil }
        let lower = text.lowercased()
        let needle = "crossdesk://connect?"
        guard let range = lower.range(of: needle) else { return nil }
        let startIdx = text.index(text.startIndex, offsetBy: lower.distance(from: lower.startIndex, to: range.upperBound))
        var endIdx = startIdx
        while endIdx < text.endIndex {
            let ch = text[endIdx]
            if ch.isWhitespace || "\"'>)]".contains(ch) { break }
            endIdx = text.index(after: endIdx)
        }
        let query = String(text[startIdx..<endIdx])
        var token = ""
        for part in query.split(separator: "&") {
            if part.hasPrefix("p=") {
                token = String(part.dropFirst(2))
                break
            }
        }
        guard !token.isEmpty, let decoded = base64URLDecode(token),
              let json = try? JSONSerialization.jsonObject(with: decoded) as? [String: Any],
              let rawId = json["id"] as? String else { return nil }

        let id = normalizeID(rawId)
        guard !id.isEmpty, !hasControlChars(id) else { return nil }
        let isNineDigits = id.count == 9 && id.allSatisfy(\.isNumber)
        let isLan = id.contains(":") && id.count >= 3
        guard isNineDigits || isLan else { return nil }

        let name = ((json["n"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanName = hasControlChars(name) ? "" : String(name.prefix(64))

        let pw = (json["pw"] as? String) ?? ""
        let cleanPw = (hasControlChars(pw) || pw.count > 64) ? "" : pw

        var host = ""
        var port = 9099
        if let rawHost = (json["s"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
           !rawHost.isEmpty, rawHost.count <= 253, !hasControlChars(rawHost),
           rawHost.lowercased() != "api.crossdesk.cn" {
            host = rawHost
            if let pt = json["pt"] as? Int, (1...65535).contains(pt) {
                port = pt
            }
        }
        let vo: Bool
        if let b = json["vo"] as? Bool { vo = b }
        else if let n = json["vo"] as? Int { vo = (n != 0) }
        else { vo = false }

        return RemoteSharePayload(
            remoteID: id,
            deviceName: cleanName,
            password: cleanPw,
            serverHost: host,
            serverPort: port,
            viewOnly: vo,
            rawToken: token
        )
    }

    private static func hasControlChars(_ s: String) -> Bool {
        s.unicodeScalars.contains { $0.value < 32 || $0.value == 127 }
    }

    private static func base64URLEncode(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    private static func base64URLDecode(_ str: String) -> Data? {
        guard !str.isEmpty, str.count <= 2048 else { return nil }
        var b64 = str
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let rem = b64.count % 4
        if rem > 0 { b64 += String(repeating: "=", count: 4 - rem) }
        return Data(base64Encoded: b64)
    }
}

// MARK: - Multi-Server Saved List (4A)

struct SavedSignalServer: Codable, Equatable, Identifiable {
    var id: String { "\(host.lowercased()):\(port)" }
    var name: String
    var host: String
    var port: Int

    var displayName: String { name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? host : name }
    var endpointLabel: String { "\(host):\(port)" }
    var configuration: SignalServerConfiguration { SignalServerConfiguration(host: host, signalPort: port) }

    private static let storageKey = "crossdesk.mobile.saved-signal-servers"

    static func loadAll(migrating activeCustom: SignalServerConfiguration?) -> [SavedSignalServer] {
        var list: [SavedSignalServer] = []
        if let data = UserDefaults.standard.data(forKey: storageKey),
           let decoded = try? JSONDecoder().decode([SavedSignalServer].self, from: data) {
            list = decoded.filter { !$0.host.isEmpty && (1...65535).contains($0.port) }
        }
        if let activeCustom, !list.contains(where: { $0.configuration.historyEndpoint == activeCustom.historyEndpoint }) {
            list.insert(SavedSignalServer(name: activeCustom.host, host: activeCustom.host, port: activeCustom.signalPort), at: 0)
            saveAll(list)
        }
        return list
    }

    static func saveAll(_ servers: [SavedSignalServer]) {
        if let data = try? JSONEncoder().encode(servers) {
            UserDefaults.standard.set(data, forKey: storageKey)
        }
    }
}

// MARK: - QR Code Generation & Image Decoding (CoreImage)

enum RemoteShareQRCode {
    private static let ciContext = CIContext()

    static func generateImage(for text: String, size: CGFloat = 220) -> UIImage? {
        guard let data = text.data(using: .utf8) else { return nil }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = data
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scale = max(1, floor(size / max(output.extent.width, 1)))
        let scaled = output.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        guard let cg = ciContext.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cg)
    }

    static func decodeQR(from image: UIImage) -> String? {
        guard let ci = CIImage(image: image) else { return nil }
        let detector = CIDetector(
            ofType: CIDetectorTypeQRCode,
            context: ciContext,
            options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]
        )
        let features = detector?.features(in: ci) ?? []
        for case let qr as CIQRCodeFeature in features {
            if let msg = qr.messageString, !msg.isEmpty { return msg }
        }
        return nil
    }
}

// MARK: - Share Device Sheet (QR + Copy Share Card)

struct RemoteSharePreviewSheet: View {
    let deviceID: String
    let deviceName: String
    let serverConfig: SignalServerConfiguration?
    let savedPassword: String?
    let onCopiedToken: (String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var includePassword = false
    @State private var copied = false

    private var payload: RemoteSharePayload {
        RemoteSharePayload(
            remoteID: deviceID,
            deviceName: deviceName,
            password: includePassword ? (savedPassword ?? "") : "",
            serverHost: serverConfig?.host ?? "",
            serverPort: serverConfig?.signalPort ?? 9099,
            viewOnly: false,
            rawToken: ""
        )
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    if let qr = RemoteShareQRCode.generateImage(for: payload.encodeURI(), size: 220) {
                        Image(uiImage: qr)
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 204, height: 204)
                            .padding(14)
                            .background(Color.white, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                            .shadow(color: .black.opacity(0.08), radius: 10, y: 4)
                    }

                    Text(NSLocalizedString("用另一台设备的 CrossDesk 扫码，或复制口令一键导入连接", comment: ""))
                        .font(.caption)
                        .foregroundStyle(LGColors.inkSecondary)
                        .multilineTextAlignment(.center)

                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text(NSLocalizedString("设备", comment: ""))
                                .font(.caption)
                                .foregroundStyle(LGColors.inkSecondary)
                            Spacer()
                            Text(deviceName.isEmpty ? payload.formattedID : "\(deviceName) · \(payload.formattedID)")
                                .font(LGFonts.mono(13, bold: true))
                                .foregroundStyle(LGColors.inkPrimary)
                                .lineLimit(1)
                        }
                        Divider()
                        HStack {
                            Text(NSLocalizedString("信令节点", comment: ""))
                                .font(.caption)
                                .foregroundStyle(LGColors.inkSecondary)
                            Spacer()
                            Text(payload.serverDisplayName)
                                .font(LGFonts.mono(12.5))
                                .foregroundStyle(LGColors.blue)
                        }
                        if let savedPassword, !savedPassword.isEmpty {
                            Divider()
                            Toggle(NSLocalizedString("包含已保存的访问密码", comment: ""), isOn: $includePassword)
                                .font(.subheadline)
                                .tint(LGColors.blue)
                                .onChange(of: includePassword) { _ in copied = false }
                        }
                    }
                    .padding(16)
                    .background(MobileTheme.opaqueSurface, in: RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous))

                    Button {
                        let card = payload.formatShareCard()
                        UIPasteboard.general.string = card
                        if let parsed = RemoteSharePayload.extractAndParse(card) {
                            onCopiedToken(parsed.rawToken)
                        }
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        copied = true
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: copied ? "checkmark.circle.fill" : "doc.on.doc")
                            Text(copied ? NSLocalizedString("已复制分享口令", comment: "") : NSLocalizedString("复制分享口令", comment: ""))
                                .font(LGFonts.headline(15, bold: true))
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(LGPrimaryGlassButtonStyle())
                    .frame(height: 48)
                }
                .padding(20)
                .frame(maxWidth: 480)
                .frame(maxWidth: .infinity)
            }
            .background(LGAuroraBackground(preset: .substageIndigo))
            .navigationTitle(NSLocalizedString("分享远控连接", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("关闭", comment: "")) { dismiss() }
                }
            }
        }
    }
}

// MARK: - Import Confirmation Sheet (Preview + Server Conflict Resolution)

struct RemoteShareImportSheet: View {
    @ObservedObject var session: RemoteSessionModel
    let initialPayload: RemoteSharePayload?
    let onOpenScanner: () -> Void
    let onDismiss: () -> Void

    @State private var rawInput = ""
    @State private var parsed: RemoteSharePayload?
    @State private var parseError: String?

    init(
        session: RemoteSessionModel,
        initialPayload: RemoteSharePayload?,
        onOpenScanner: @escaping () -> Void,
        onDismiss: @escaping () -> Void
    ) {
        self.session = session
        self.initialPayload = initialPayload
        self.onOpenScanner = onOpenScanner
        self.onDismiss = onDismiss
        _parsed = State(initialValue: initialPayload)
    }

    private var currentServerEndpoint: String {
        (session.customServer ?? .official).historyEndpoint
    }

    private var serverDiffers: Bool {
        guard let parsed, !parsed.isLAN else { return false }
        let target = parsed.serverConfiguration ?? .official
        return target.historyEndpoint != currentServerEndpoint
    }

    private var currentServerLabel: String {
        if let custom = session.customServer {
            return "\(custom.host):\(custom.signalPort)"
        }
        return NSLocalizedString("官方服务器", comment: "")
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    if let payload = parsed {
                        VStack(alignment: .leading, spacing: 10) {
                            Text(payload.deviceName.isEmpty ? payload.formattedID : payload.deviceName)
                                .font(LGFonts.headline(18, bold: true))
                                .foregroundStyle(LGColors.inkPrimary)

                            HStack(spacing: 8) {
                                Text(payload.formattedID)
                                    .font(LGFonts.mono(14, bold: true))
                                    .foregroundStyle(LGColors.inkSecondary)
                                if payload.viewOnly {
                                    LGMicroBadge(text: NSLocalizedString("仅观看", comment: ""), active: true, accent: LGColors.amber)
                                }
                            }

                            Divider()

                            HStack {
                                Text(NSLocalizedString("目标服务器", comment: ""))
                                    .font(.caption)
                                    .foregroundStyle(LGColors.inkSecondary)
                                Spacer()
                                Text(payload.serverDisplayName)
                                    .font(LGFonts.mono(12.5, bold: true))
                                    .foregroundStyle(serverDiffers ? LGColors.amber : LGColors.blue)
                            }

                            HStack {
                                Text(NSLocalizedString("访问密码", comment: ""))
                                    .font(.caption)
                                    .foregroundStyle(LGColors.inkSecondary)
                                Spacer()
                                Text(payload.password.isEmpty
                                     ? NSLocalizedString("连接时手动输入", comment: "")
                                     : NSLocalizedString("已包含在口令中", comment: ""))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(payload.password.isEmpty ? LGColors.inkSecondary : LGColors.emerald)
                            }
                        }
                        .padding(16)
                        .background(MobileTheme.opaqueSurface, in: RoundedRectangle(cornerRadius: LGRadius.lg, style: .continuous))

                        if serverDiffers {
                            VStack(alignment: .leading, spacing: 4) {
                                Label(NSLocalizedString("该分享使用不同的信令服务器", comment: ""), systemImage: "arrow.triangle.2.circlepath")
                                    .font(.caption.bold())
                                    .foregroundStyle(LGColors.amber)
                                Text("\(currentServerLabel) → \(payload.serverDisplayName)")
                                    .font(LGFonts.mono(11.5))
                                    .foregroundStyle(LGColors.inkSecondary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(12)
                            .background(LGColors.amber.opacity(0.12), in: RoundedRectangle(cornerRadius: LGRadius.md, style: .continuous))

                            Button {
                                onDismiss()
                                session.importAndConnect(payload: payload, temporaryServerSwitch: true)
                            } label: {
                                Text(NSLocalizedString("仅本次临时切换连接（断开自动切回）", comment: ""))
                                    .font(LGFonts.headline(14.5, bold: true))
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle())
                            .frame(height: 48)

                            Button {
                                onDismiss()
                                session.importAndConnect(payload: payload, temporaryServerSwitch: false)
                            } label: {
                                Text(NSLocalizedString("保存该服务器并切换连接", comment: ""))
                                    .font(LGFonts.headline(14.5))
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 44)
                            }
                            .buttonStyle(.bordered)
                        } else {
                            Button {
                                onDismiss()
                                session.importAndConnect(payload: payload, temporaryServerSwitch: false)
                            } label: {
                                Text(NSLocalizedString("立即连接", comment: ""))
                                    .font(LGFonts.headline(15, bold: true))
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle())
                            .frame(height: 48)
                        }
                    } else {
                        VStack(alignment: .leading, spacing: 10) {
                            Text(NSLocalizedString("粘贴 CrossDesk 分享口令或整段邀请消息", comment: ""))
                                .font(.caption)
                                .foregroundStyle(LGColors.inkSecondary)

                            TextEditor(text: $rawInput)
                                .font(LGFonts.mono(13))
                                .frame(minHeight: 108)
                                .padding(8)
                                .background(MobileTheme.opaqueSurface, in: RoundedRectangle(cornerRadius: LGRadius.md, style: .continuous))

                            if let parseError {
                                Text(parseError)
                                    .font(.caption)
                                    .foregroundStyle(LGColors.coral)
                            }

                            HStack(spacing: 10) {
                                Button {
                                    if let clip = UIPasteboard.general.string {
                                        rawInput = clip
                                        tryParse(clip)
                                    }
                                } label: {
                                    Label(NSLocalizedString("粘贴剪贴板", comment: ""), systemImage: "doc.on.clipboard")
                                        .frame(maxWidth: .infinity)
                                }
                                .buttonStyle(.bordered)

                                Button {
                                    onDismiss()
                                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                                        onOpenScanner()
                                    }
                                } label: {
                                    Label(NSLocalizedString("扫二维码", comment: ""), systemImage: "qrcode.viewfinder")
                                        .frame(maxWidth: .infinity)
                                }
                                .buttonStyle(.bordered)
                            }

                            Button {
                                tryParse(rawInput)
                            } label: {
                                Text(NSLocalizedString("识别口令", comment: ""))
                                    .font(LGFonts.headline(15, bold: true))
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(LGPrimaryGlassButtonStyle())
                            .frame(height: 48)
                            .disabled(rawInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        }
                    }
                }
                .padding(20)
                .frame(maxWidth: 480)
                .frame(maxWidth: .infinity)
            }
            .background(LGAuroraBackground(preset: .substageIndigo))
            .navigationTitle(NSLocalizedString("导入远控分享", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("取消", comment: "")) { onDismiss() }
                }
            }
        }
    }

    private func tryParse(_ text: String) {
        if let p = RemoteSharePayload.extractAndParse(text) {
            parsed = p
            parseError = nil
        } else {
            parseError = NSLocalizedString("未识别到有效的 CrossDesk 分享口令（crossdesk://connect?...）", comment: "")
        }
    }
}

// MARK: - Live Camera QR Scanner + Photo Library QR Import (1A)

struct QRCodeScannerSheet: View {
    let onScanned: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var cameraError: String?
    @State private var pickedPhoto: PhotosPickerItem?
    @State private var galleryError: String?

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if let cameraError {
                    VStack(spacing: 14) {
                        Image(systemName: "camera.fill")
                            .font(.system(size: 38))
                            .foregroundStyle(.white.opacity(0.75))
                        Text(cameraError)
                            .font(.subheadline)
                            .foregroundStyle(.white.opacity(0.88))
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 28)
                    }
                } else {
                    CameraQRPreviewRepresentable(
                        onCode: { code in
                            UINotificationFeedbackGenerator().notificationOccurred(.success)
                            dismiss()
                            onScanned(code)
                        },
                        onError: { err in cameraError = err }
                    )
                    .ignoresSafeArea()

                    // Clean centered viewfinder reticle
                    VStack(spacing: 18) {
                        RoundedRectangle(cornerRadius: 22, style: .continuous)
                            .strokeBorder(Color.white.opacity(0.88), lineWidth: 2.5)
                            .frame(width: 236, height: 236)
                            .shadow(color: .black.opacity(0.5), radius: 8)
                        Text(NSLocalizedString("对准电脑端 CrossDesk 分享二维码", comment: ""))
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 6)
                            .background(.black.opacity(0.55), in: Capsule())
                    }
                }

                VStack {
                    Spacer()
                    if let galleryError {
                        Text(galleryError)
                            .font(.caption)
                            .foregroundStyle(LGColors.coral)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 6)
                            .background(.black.opacity(0.75), in: Capsule())
                            .padding(.bottom, 6)
                    }
                    PhotosPicker(selection: $pickedPhoto, matching: .images) {
                        Label(NSLocalizedString("从相册选择二维码图片", comment: ""), systemImage: "photo.on.rectangle")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 18)
                            .padding(.vertical, 11)
                            .background(.ultraThinMaterial, in: Capsule())
                    }
                    .padding(.bottom, 34)
                }
            }
            .navigationTitle(NSLocalizedString("扫码连接", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbarColorScheme(.dark, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("关闭", comment: "")) { dismiss() }
                        .foregroundStyle(.white)
                }
            }
            .onChange(of: pickedPhoto) { item in
                guard let item else { return }
                Task {
                    if let data = try? await item.loadTransferable(type: Data.self),
                       let img = UIImage(data: data),
                       let msg = RemoteShareQRCode.decodeQR(from: img) {
                        await MainActor.run {
                            dismiss()
                            onScanned(msg)
                        }
                    } else {
                        await MainActor.run {
                            galleryError = NSLocalizedString("图片中未识别到二维码", comment: "")
                        }
                    }
                }
            }
        }
    }
}

private struct CameraQRPreviewRepresentable: UIViewControllerRepresentable {
    let onCode: (String) -> Void
    let onError: (String) -> Void

    func makeUIViewController(context: Context) -> CameraQRScannerViewController {
        let vc = CameraQRScannerViewController()
        vc.onCode = onCode
        vc.onError = onError
        return vc
    }

    func updateUIViewController(_ uiViewController: CameraQRScannerViewController, context: Context) {}
}

private final class CameraQRScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onCode: ((String) -> Void)?
    var onError: ((String) -> Void)?

    private let session = AVCaptureSession()
    private let sessionQueue = DispatchQueue(label: "cn.crossdesk.qr.camera")
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var hasScanned = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        checkPermissionAndStart()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        sessionQueue.async { [weak self] in
            guard let self, self.session.isRunning else { return }
            self.session.stopRunning()
        }
    }

    private func checkPermissionAndStart() {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            configureSession()
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                DispatchQueue.main.async {
                    if granted { self?.configureSession() }
                    else { self?.onError?(NSLocalizedString("未授予相机权限，请在系统设置中开启或点击下方从相册选择二维码。", comment: "")) }
                }
            }
        default:
            onError?(NSLocalizedString("未授予相机权限，请在系统设置中开启或点击下方从相册选择二维码。", comment: ""))
        }
    }

    private func configureSession() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            onError?(NSLocalizedString("当前设备摄像头不可用，可点击下方从相册选择二维码图片。", comment: ""))
            return
        }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else {
            onError?(NSLocalizedString("无法初始化二维码扫描器。", comment: ""))
            return
        }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]

        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.addSublayer(layer)
        previewLayer = layer

        sessionQueue.async { [weak self] in
            self?.session.startRunning()
        }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !hasScanned,
              let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              obj.type == .qr,
              let value = obj.stringValue, !value.isEmpty else { return }
        hasScanned = true
        sessionQueue.async { [weak self] in self?.session.stopRunning() }
        onCode?(value)
    }
}
