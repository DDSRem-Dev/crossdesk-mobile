"""Run the production event-driven update checker with a deterministic transport."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


@unittest.skipUnless(sys.platform == "darwin", "requires the Apple Swift runtime")
class AppUpdateCheckerTest(unittest.TestCase):
    def test_visit_session_end_failures_and_lifecycle(self):
        source = Path(__file__).resolve().parents[1] / "CrossDeskMobile/AppUpdateChecker.swift"
        with tempfile.TemporaryDirectory(prefix="crossdesk-app-update-tests-") as directory:
            harness = Path(directory) / "Tests.swift"
            harness.write_text(r'''
import Foundation

func expect(_ condition: @autoclosure () -> Bool, _ message: String) {
    if !condition() { fatalError(message) }
}
@MainActor
final class Fixture {
    var replies: [(Data?) -> Void] = []
    var cancellations = 0
    var time = Date(timeIntervalSince1970: 0)
    lazy var checker = AppUpdateChecker(currentVersion: "1.7.13", currentBuild: 16, systemVersion: "17.0",
        fetch: { completion in
        self.replies.append(completion)
        return { self.cancellations += 1 }
    }, now: { self.time })

    func reply(versionName: String?, displayVersion: String? = nil, build: Int = 16, minOS: String = "16.0") {
        replies.last!(versionName.map { vn in
            let dv = displayVersion ?? vn
            let tag = "v" + dv
            let obj: [String: Any] = [
                "tag": tag,
                "releaseUrl": "https://github.com/DDSRem-Dev/crossdesk-mobile/releases/tag/\(tag)",
                "downloads": [
                    "ios-arm64": [
                        "version": "\(vn)-20261218",
                        "display_version": dv,
                        "tag": tag,
                        "version_name": vn,
                        "build": build,
                        "minimum_os_version": minOS,
                        "release_url": "https://github.com/DDSRem-Dev/crossdesk-mobile/releases/tag/\(tag)"
                    ]
                ]
            ]
            return try! JSONSerialization.data(withJSONObject: obj)
        })
    }
}
@main
enum Tests {
    @MainActor static func main() {
        let f = Fixture()
        f.checker.checkNow()
        expect(f.replies.isEmpty, "No checks without consent and foreground")
        f.checker.setEnabled(true)
        f.checker.checkNow()
        f.checker.setEnabled(true)
        expect(f.replies.count == 1, "Deduplicate concurrent checks")
        // Hotfix release with same semantic version but higher build number
        f.reply(versionName: "1.7.13", displayVersion: "1.7.13.2", build: 17)
        expect(f.checker.updateAvailable && f.checker.status == .available && f.checker.availableVersion == "1.7.13.2",
               "Hotfix build increment shows badge")
        expect(f.checker.releaseURL?.absoluteString == "https://github.com/DDSRem-Dev/crossdesk-mobile/releases/tag/v1.7.13.2",
               "Release URL points to GitHub tag")
        f.checker.setEnabled(true)
        expect(f.replies.count == 1, "Duplicate active callbacks do not recheck after completion")
        f.checker.setEnabled(false)
        f.time.addTimeInterval(6 * 60 * 60)
        f.checker.setEnabled(true)
        expect(f.replies.count == 2, "A new visit checks after the automatic cooldown")
        f.reply(versionName: nil)
        expect(f.checker.status == .failed && f.checker.updateAvailable,
               "Failed checks retain discovered update")
        f.checker.setEnabled(true)
        expect(f.replies.count == 2, "A failure does not restart the check")
        // The About action explicitly bypasses the automatic cooldown.
        f.checker.checkNow()
        f.checker.checkNow()
        expect(f.replies.count == 3, "Explicit events check again without a cooldown and deduplicate")
        f.reply(versionName: "1.7.13", displayVersion: "1.7.13.1", build: 16)
        expect(!f.checker.updateAvailable && f.checker.status == .upToDate,
               "Same semantic version and build clears badge")
        f.checker.checkNow()
        let stale = f.replies.last!
        f.checker.setEnabled(false)
        expect(f.cancellations == 1, "Background/revocation cancels request")
        stale(Data("9.0.0".utf8))
        expect(!f.checker.updateAvailable, "Ignore cancelled response")
        f.time.addTimeInterval(6 * 60 * 60)
        f.checker.setEnabled(true)
        stale(Data("9.0.0".utf8))
        expect(f.checker.status == .checking, "Ignore old response during new request")
        f.reply(versionName: "1.8.0", displayVersion: "1.8.0", build: 18)
        f.checker.setEnabled(false)
        let beforeForeground = f.replies.count
        f.checker.checkNow()
        expect(f.replies.count == beforeForeground, "Session endings in background do not check")
        f.time.addTimeInterval(6 * 60 * 60)
        f.checker.setEnabled(true)
        expect(f.replies.count == beforeForeground + 1, "Check once on return from background")
        expect(f.checker.updateAvailable, "Retain badge while rechecking")
        // Verify requiresNewerOS detection
        f.reply(versionName: "2.0.0", displayVersion: "2.0.0", build: 20, minOS: "18.0")
        expect(!f.checker.updateAvailable && f.checker.status == .requiresNewerOS && f.checker.requiredOSVersion == "18.0",
               "Require newer OS when manifest minimum_os_version exceeds system")
        f.checker.setEnabled(false)
    }
}
''')
            binary = Path(directory) / "app-update-tests"
            subprocess.run(["xcrun", "swiftc", str(source), str(harness), "-o", str(binary)], check=True)
            subprocess.run([str(binary)], check=True)


if __name__ == "__main__":
    unittest.main()
