package cn.crossdesk.mobile;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

record AppUpdatePackage(
        String version,
        String displayVersion,
        String versionName,
        long versionCode,
        String url,
        String releaseUrl,
        long size,
        String sha256) {
    private static final String DOWNLOAD_BASE =
            "https://github.com/DDSRem-Dev/crossdesk-mobile/releases/download/";
    private static final String RELEASE_BASE =
            "https://github.com/DDSRem-Dev/crossdesk-mobile/releases/";
    private static final long MAX_BYTES = 256L * 1024 * 1024;
    private static final Pattern VERSION = Pattern.compile("[0-9]+(?:\\.[0-9]+){1,3}(?:-[0-9]+){0,2}");
    private static final Pattern TAG = Pattern.compile("[A-Za-z0-9._-]+");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    static AppUpdatePackage fromManifest(byte[] data, String fallbackVersion) {
        if (data == null || data.length == 0) return null;
        try {
            JSONObject root = new JSONObject(new String(data, StandardCharsets.UTF_8));
            JSONObject entry = root.getJSONObject("downloads").getJSONObject("android-arm64");
            String artifactVersion = entry.optString("version");
            if (artifactVersion.length() > 63 || !VERSION.matcher(artifactVersion).matches()) return null;
            String tag = entry.optString("tag", root.optString("tag", ""));
            if (tag.isEmpty() || tag.length() > 63 || tag.contains("..") || !TAG.matcher(tag).matches()) {
                return null;
            }
            String filename = "crossdesk-mobile-android-arm64-v" + artifactVersion + ".apk";
            String expectedUrl = DOWNLOAD_BASE + tag + "/" + filename;
            if (!filename.equals(entry.opt("filename")) || !expectedUrl.equals(entry.opt("url"))) return null;
            Object value = entry.opt("size");
            if (!(value instanceof Integer || value instanceof Long)) return null;
            long size = ((Number) value).longValue();
            String hash = entry.optString("sha256");
            if (size <= 0 || size > MAX_BYTES || !SHA256.matcher(hash).matches()) return null;

            String baseVersionName = entry.optString("version_name");
            if (baseVersionName.isEmpty()) {
                int dash = artifactVersion.indexOf('-');
                baseVersionName = dash > 0 ? artifactVersion.substring(0, dash) : artifactVersion;
            }
            long versionCode = entry.optLong("version_code", 0L);
            String display = entry.optString("display_version");
            if (display.isEmpty()) {
                display = (fallbackVersion != null && !fallbackVersion.isEmpty())
                        ? fallbackVersion
                        : tag.replaceFirst("^[vV]", "");
            }
            String releaseUrl = entry.optString("release_url", root.optString("releaseUrl", ""));
            if (!releaseUrl.startsWith(RELEASE_BASE)) {
                releaseUrl = RELEASE_BASE + "tag/" + tag;
            }
            return new AppUpdatePackage(
                    artifactVersion, display, baseVersionName, versionCode,
                    expectedUrl, releaseUrl, size, hash);
        } catch (JSONException error) {
            return null;
        }
    }

    boolean matchesDigest(byte[] digest) {
        byte[] expected = new byte[digest.length];
        for (int i = 0; i < expected.length; ++i) {
            expected[i] = (byte) (Character.digit(sha256.charAt(i * 2), 16) * 16
                    + Character.digit(sha256.charAt(i * 2 + 1), 16));
        }
        return java.security.MessageDigest.isEqual(expected, digest);
    }
}
