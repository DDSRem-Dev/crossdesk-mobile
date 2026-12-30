import Foundation
import Combine

/// Main-thread checks of the latest CrossDesk Mobile release published on this GitHub repository.
final class AppUpdateChecker: ObservableObject {
    static let manifestURL = URL(string: "https://github.com/DDSRem-Dev/crossdesk-mobile/releases/latest/download/version.json")!
    static let releasesPageURL = URL(string: "https://github.com/DDSRem-Dev/crossdesk-mobile/releases/latest")!
    private static let allowedReleasePrefix = "https://github.com/DDSRem-Dev/crossdesk-mobile/releases/"

    enum Status { case idle, checking, upToDate, available, unavailable, requiresNewerOS, failed }
    // Fetchers complete asynchronously on the main thread.
    typealias Fetch = (@escaping (Data?) -> Void) -> (() -> Void)
    @Published private(set) var status: Status = .idle
    @Published private(set) var availableVersion = ""
    @Published private(set) var releaseURL: URL?
    @Published private(set) var requiredOSVersion = ""
    @Published private(set) var packageSizeBytes: Int64 = 0
    @Published private(set) var packageSha256 = ""
    var appStoreURL: URL? { releaseURL }
    var updateAvailable: Bool { !availableVersion.isEmpty && releaseURL != nil }
    let currentVersion: String
    let currentBuild: Int

    private let systemVersion: String
    private let fetch: Fetch
    private let now: () -> Date
    private var nextAutomaticCheck: Date?
    private var statusBeforeCheck: Status = .idle
    private var enabled = false
    private var generation = UUID()
    private var cancelRequest: (() -> Void)?

    init(currentVersion: String = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "",
         currentBuild: Int = Int(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "") ?? 0,
         systemVersion: String = AppUpdateChecker.currentSystemVersion,
         fetch: Fetch? = nil,
         now: @escaping () -> Date = Date.init) {
        self.currentVersion = currentVersion
        self.currentBuild = currentBuild
        self.systemVersion = systemVersion
        self.fetch = fetch ?? { AppUpdateChecker.fetchRelease(completion: $0) }
        self.now = now
    }

    deinit {
        cancelRequest?()
    }

    func setEnabled(_ value: Bool) {
        guard enabled != value else { return }
        enabled = value
        if enabled { checkIfNeeded(); return }
        generation = UUID()
        cancelRequest?()
        cancelRequest = nil
        if status == .checking {
            status = statusBeforeCheck
        }
    }

    /// Reuse this run's result for six hours; failed requests can retry after 15 minutes.
    func checkIfNeeded() {
        if let nextAutomaticCheck, now() < nextAutomaticCheck { return }
        checkNow()
    }

    /// Manual checks bypass the automatic cooldown, but still require consent and foreground.
    func checkNow() {
        guard enabled, status != .checking else { return }
        statusBeforeCheck = status
        status = .checking
        let token = UUID()
        generation = token
        cancelRequest = fetch { [weak self] data in
            guard let self, self.enabled, self.generation == token else { return }
            self.cancelRequest = nil
            // A cancelled request does not consume the automatic-check interval.
            self.nextAutomaticCheck = self.now().addingTimeInterval(15 * 60)
            guard let data, let result = Self.parseRelease(data) else {
                self.status = .failed
                return
            }
            switch result {
            case .unavailable:
                self.clearUpdate()
                self.status = .unavailable
            case .release(let release):
                guard let versionNewer = Self.isNewerVersion(release.versionName, than: self.currentVersion),
                      let requiresNewerOS = Self.isNewerVersion(release.minimumOsVersion, than: self.systemVersion) else {
                    self.status = .failed
                    return
                }
                let sameSemantic = Self.versionComponents(release.versionName) == Self.versionComponents(self.currentVersion)
                let buildNewer = sameSemantic && self.currentBuild > 0 && release.build > self.currentBuild
                let displayNewer = !versionNewer && self.currentBuild == 0 &&
                    (Self.isNewerVersion(release.displayVersion, than: self.currentVersion) ?? false)
                let newer = versionNewer || buildNewer || displayNewer
                self.clearUpdate()
                if newer && requiresNewerOS {
                    self.requiredOSVersion = release.minimumOsVersion
                    self.status = .requiresNewerOS
                } else if newer {
                    self.availableVersion = release.displayVersion
                    self.releaseURL = release.releaseURL
                    self.packageSizeBytes = release.sizeBytes
                    self.packageSha256 = release.sha256
                    self.status = .available
                } else {
                    self.status = .upToDate
                }
            }
            self.nextAutomaticCheck = self.now().addingTimeInterval(6 * 60 * 60)
        }
    }

    private func clearUpdate() {
        availableVersion = ""
        releaseURL = nil
        requiredOSVersion = ""
        packageSizeBytes = 0
        packageSha256 = ""
    }

    struct RepoRelease: Equatable {
        let displayVersion: String
        let versionName: String
        let build: Int
        let minimumOsVersion: String
        let releaseURL: URL
        let sizeBytes: Int64
        let sha256: String
    }

    private struct ManifestPayload: Decodable {
        let tag: String?
        let releaseUrl: String?
        let downloads: [String: PlatformDownload]?
    }

    private struct PlatformDownload: Decodable {
        let version: String?
        let display_version: String?
        let tag: String?
        let version_name: String?
        let build: Int?
        let minimum_os_version: String?
        let release_url: String?
        let size: Int64?
        let sha256: String?
    }

    enum LookupResult: Equatable {
        case unavailable
        case release(RepoRelease)
    }

    static func parseRelease(_ data: Data) -> LookupResult? {
        guard data.count <= 256 * 1024,
              let manifest = try? JSONDecoder().decode(ManifestPayload.self, from: data) else { return nil }
        guard let downloads = manifest.downloads else { return nil }
        guard let ios = downloads["ios-arm64"] else { return .unavailable }

        let rawVersion = (ios.version ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let tag = (ios.tag ?? manifest.tag ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanTag = tag.hasPrefix("v") || tag.hasPrefix("V") ? String(tag.dropFirst()) : tag

        let versionName: String = {
            if let vn = ios.version_name, !vn.isEmpty { return vn }
            if let dash = rawVersion.firstIndex(of: "-") { return String(rawVersion[..<dash]) }
            return rawVersion
        }()
        let displayVersion: String = {
            if let dv = ios.display_version, !dv.isEmpty { return dv }
            if !cleanTag.isEmpty { return cleanTag }
            return versionName
        }()
        let minimumOsVersion = (ios.minimum_os_version?.isEmpty == false) ? ios.minimum_os_version! : "16.0"

        guard versionComponents(versionName) != nil,
              versionComponents(minimumOsVersion) != nil,
              !displayVersion.isEmpty else { return nil }

        let candidateURLString = ios.release_url ?? manifest.releaseUrl ?? (tag.isEmpty ? Self.releasesPageURL.absoluteString : "\(Self.allowedReleasePrefix)tag/\(tag)")
        guard candidateURLString.hasPrefix(Self.allowedReleasePrefix),
              let url = URL(string: candidateURLString) else { return nil }

        return .release(RepoRelease(
            displayVersion: displayVersion,
            versionName: versionName,
            build: ios.build ?? 0,
            minimumOsVersion: minimumOsVersion,
            releaseURL: url,
            sizeBytes: max(0, ios.size ?? 0),
            sha256: (ios.sha256 ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        ))
    }

    static func isNewerVersion(_ version: String, than current: String) -> Bool? {
        guard let latest = versionComponents(version), let installed = versionComponents(current) else { return nil }
        return installed.lexicographicallyPrecedes(latest)
    }

    static func versionComponents(_ version: String) -> [UInt64]? {
        let trimmed = version.hasPrefix("v") || version.hasPrefix("V") ? String(version.dropFirst()) : version
        let parts = trimmed.split(separator: ".", omittingEmptySubsequences: false)
        guard (1...4).contains(parts.count) else { return nil }
        var components: [UInt64] = []
        for part in parts {
            guard !part.isEmpty, part.utf8.allSatisfy({ (48...57).contains($0) }),
                  let value = UInt64(part) else { return nil }
            components.append(value)
        }
        return components + Array(repeating: 0, count: 4 - components.count)
    }

    static var currentSystemVersion: String {
        let version = ProcessInfo.processInfo.operatingSystemVersion
        return "\(version.majorVersion).\(version.minorVersion).\(version.patchVersion)"
    }

    // Fetches public GitHub Release metadata only; no installed version, device ID, or credentials.
    private static func fetchRelease(completion: @escaping (Data?) -> Void) -> (() -> Void) {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 10
        configuration.timeoutIntervalForResource = 15
        let session = URLSession(configuration: configuration)
        let task = Task { @MainActor in
            defer { session.finishTasksAndInvalidate() }
            do {
                var request = URLRequest(url: manifestURL, cachePolicy: .reloadIgnoringLocalCacheData)
                request.setValue("CrossDesk-Mobile-iOS", forHTTPHeaderField: "User-Agent")
                let (data, response) = try await session.data(for: request)
                guard !Task.isCancelled else { return }
                let http = response as? HTTPURLResponse
                let httpsOnly = http?.url?.scheme?.lowercased() == "https"
                let valid = http?.statusCode == 200 && httpsOnly && data.count <= 256 * 1024
                completion(valid ? data : nil)
            } catch {
                if !Task.isCancelled { completion(nil) }
            }
        }
        return { task.cancel(); session.invalidateAndCancel() }
    }
}
