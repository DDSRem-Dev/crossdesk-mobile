package cn.crossdesk.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Hardware-backed AndroidKeyStore AES-256-GCM credential vault + SSH host / per-device SSH fallback
 * / snippet store with in-memory host cache. Never writes passwords, private keys, or passphrases in plaintext.
 */
final class SshHostStore {

    static final class PortForwardRule {
        String id = UUID.randomUUID().toString();
        String label = "";
        String localHost = "127.0.0.1";
        int localPort = 8080;
        String remoteHost = "127.0.0.1";
        int remotePort = 8080;
        boolean autoStart = true;

        String summary() { return localHost + ":" + localPort + " → " + remoteHost + ":" + remotePort; }

        JSONObject toJson() {
            JSONObject j = new JSONObject();
            try {
                j.put("id", id);
                j.put("label", label);
                j.put("localHost", localHost);
                j.put("localPort", localPort);
                j.put("remoteHost", remoteHost);
                j.put("remotePort", remotePort);
                j.put("autoStart", autoStart);
            } catch (Exception ignored) {}
            return j;
        }

        static PortForwardRule fromJson(JSONObject j) {
            PortForwardRule r = new PortForwardRule();
            r.id = j.optString("id", UUID.randomUUID().toString());
            r.label = j.optString("label", "");
            r.localHost = j.optString("localHost", "127.0.0.1");
            r.localPort = j.optInt("localPort", 8080);
            r.remoteHost = j.optString("remoteHost", "127.0.0.1");
            r.remotePort = j.optInt("remotePort", 8080);
            r.autoStart = j.optBoolean("autoStart", true);
            return r;
        }
    }

    static final class HostRecord {
        String id = UUID.randomUUID().toString();
        String name = "";
        String host = "";
        int port = 22;
        String username = "root";
        String authKind = "password"; // password | private_key | keyboard_interactive
        String linkedDeviceId = "";
        boolean preferSsh = false;
        boolean autoFallback = true;
        String pinnedFingerprintSha256 = "";
        String preferredShell = "";
        String startupCommand = "";
        String jumpHostId = "";
        boolean favorite = false;
        long lastUsedMs = 0;
        final List<PortForwardRule> portForwards = new ArrayList<>();

        boolean isStandalone() { return linkedDeviceId == null || linkedDeviceId.isEmpty(); }

        String displayName() {
            String t = name == null ? "" : name.trim();
            return t.isEmpty() ? endpointSummary() : t;
        }

        String endpointSummary() {
            String u = (username == null || username.isEmpty()) ? "" : (username + "@");
            return port == 22 ? (u + host) : (u + host + ":" + port);
        }

        String authBadge() {
            if ("private_key".equals(authKind)) return L10n.tr("私钥");
            if ("keyboard_interactive".equals(authKind)) return "2FA";
            return L10n.tr("密码");
        }

        JSONObject toJson() {
            JSONObject j = new JSONObject();
            try {
                j.put("id", id);
                j.put("name", name);
                j.put("host", host);
                j.put("port", port);
                j.put("username", username);
                j.put("authKind", authKind);
                j.put("linkedDeviceId", linkedDeviceId);
                j.put("preferSsh", preferSsh);
                j.put("autoFallback", autoFallback);
                j.put("pinnedFingerprintSha256", pinnedFingerprintSha256);
                j.put("preferredShell", preferredShell != null ? preferredShell : "");
                j.put("startupCommand", startupCommand);
                j.put("jumpHostId", jumpHostId);
                j.put("favorite", favorite);
                j.put("lastUsedMs", lastUsedMs);
                JSONArray arr = new JSONArray();
                for (PortForwardRule r : portForwards) arr.put(r.toJson());
                j.put("portForwards", arr);
            } catch (Exception ignored) {}
            return j;
        }

        static HostRecord fromJson(JSONObject j) {
            HostRecord r = new HostRecord();
            r.id = j.optString("id", UUID.randomUUID().toString());
            r.name = j.optString("name", "");
            r.host = j.optString("host", "");
            r.port = j.optInt("port", 22);
            r.username = j.optString("username", "root");
            r.authKind = j.optString("authKind", "password");
            r.linkedDeviceId = j.optString("linkedDeviceId", "");
            r.preferSsh = j.optBoolean("preferSsh", false);
            r.autoFallback = j.optBoolean("autoFallback", true);
            r.pinnedFingerprintSha256 = j.optString("pinnedFingerprintSha256", "");
            r.preferredShell = j.optString("preferredShell", "");
            r.startupCommand = j.optString("startupCommand", "");
            r.jumpHostId = j.optString("jumpHostId", "");
            r.favorite = j.optBoolean("favorite", false);
            r.lastUsedMs = j.optLong("lastUsedMs", 0);
            JSONArray arr = j.optJSONArray("portForwards");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item != null) r.portForwards.add(PortForwardRule.fromJson(item));
                }
            }
            return r;
        }
    }

    static final class Snippet {
        String id;
        String title;
        String command;
        String category;
        boolean autoEnter;
        boolean builtin;

        Snippet(String id, String title, String command, String category, boolean autoEnter, boolean builtin) {
            this.id = id;
            this.title = title;
            this.command = command;
            this.category = category;
            this.autoEnter = autoEnter;
            this.builtin = builtin;
        }
    }

    private static final String KEY_ALIAS = "crossdesk.ssh.vault.v1";
    private static final String PREF_META = "crossdesk_ssh_hosts_v1";
    private static final String PREF_SECRETS = "crossdesk_ssh_secrets_v1";

    private static SshHostStore instance;

    static synchronized SshHostStore get(Context context) {
        if (instance == null) instance = new SshHostStore(context.getApplicationContext());
        return instance;
    }

    private final SharedPreferences metaPrefs;
    private final SharedPreferences secretPrefs;
    private List<HostRecord> cachedHosts;

    private SshHostStore(Context appContext) {
        this.metaPrefs = appContext.getSharedPreferences(PREF_META, Context.MODE_PRIVATE);
        this.secretPrefs = appContext.getSharedPreferences(PREF_SECRETS, Context.MODE_PRIVATE);
    }

    // -------------------------------------------------------------------------
    // Terminal UI Preferences
    // -------------------------------------------------------------------------
    boolean isCanvasLight() {
        return metaPrefs.getBoolean("terminal_canvas_light", false);
    }

    void setCanvasLight(boolean light) {
        metaPrefs.edit().putBoolean("terminal_canvas_light", light).apply();
    }

    boolean isKeepScreenAwake() {
        return metaPrefs.getBoolean("terminal_keep_awake", true);
    }

    void setKeepScreenAwake(boolean awake) {
        metaPrefs.edit().putBoolean("terminal_keep_awake", awake).apply();
    }

    // -------------------------------------------------------------------------
    // AndroidKeyStore AES-256-GCM Secret Vault (synchronized key creation + commit)
    // -------------------------------------------------------------------------
    private static final Object VAULT_KEY_LOCK = new Object();
    private SecretKey vaultKey() throws Exception {
        synchronized (VAULT_KEY_LOCK) {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (!ks.containsAlias(KEY_ALIAS)) {
                KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                gen.init(new KeyGenParameterSpec.Builder(
                        KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build());
                gen.generateKey();
            }
            return (SecretKey) ks.getKey(KEY_ALIAS, null);
        }
    }

    String loadSecret(String hostId, String kind) {
        String key = hostId + ":" + kind;
        String stored = secretPrefs.getString(key, "");
        if (stored == null || stored.isEmpty()) return "";
        try {
            String[] parts = stored.split(":", 2);
            if (parts.length != 2) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, vaultKey(),
                    new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            cipher.updateAAD(key.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    boolean saveSecret(String hostId, String kind, String value) {
        String key = hostId + ":" + kind;
        if (value == null || value.isEmpty()) {
            return secretPrefs.edit().remove(key).commit();
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, vaultKey());
            cipher.updateAAD(key.getBytes(StandardCharsets.UTF_8));
            String encoded = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" +
                    Base64.encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
            return secretPrefs.edit().putString(key, encoded).commit();
        } catch (Exception ignored) {
            return false;
        }
    }

    void deleteAllSecrets(String hostId) {
        secretPrefs.edit()
                .remove(hostId + ":password")
                .remove(hostId + ":pem")
                .remove(hostId + ":passphrase")
                .apply();
    }

    // -------------------------------------------------------------------------
    // Host & Fallback CRUD (with in-memory cache)
    // -------------------------------------------------------------------------
    synchronized List<HostRecord> allHosts() {
        if (cachedHosts != null) return new ArrayList<>(cachedHosts);
        List<HostRecord> out = new ArrayList<>();
        String raw = metaPrefs.getString("hosts", "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(HostRecord.fromJson(o));
            }
        } catch (Exception ignored) {}
        cachedHosts = out;
        return new ArrayList<>(out);
    }

    List<HostRecord> standaloneHosts() {
        List<HostRecord> out = new ArrayList<>();
        for (HostRecord r : allHosts()) {
            if (r.isStandalone()) out.add(r);
        }
        Collections.sort(out, (a, b) -> {
            if (a.favorite != b.favorite) return a.favorite ? -1 : 1;
            if (a.lastUsedMs != b.lastUsedMs) return Long.compare(b.lastUsedMs, a.lastUsedMs);
            return a.displayName().compareToIgnoreCase(b.displayName());
        });
        return out;
    }

    HostRecord findById(String id) {
        if (id == null || id.isEmpty()) return null;
        for (HostRecord r : allHosts()) {
            if (id.equals(r.id)) return r;
        }
        return null;
    }

    HostRecord findByEndpoint(String host, int port) {
        if (host == null || host.isEmpty()) return null;
        String target = host.trim().toLowerCase(Locale.ROOT);
        for (HostRecord r : allHosts()) {
            if (r.host != null && r.host.trim().toLowerCase(Locale.ROOT).equals(target) && r.port == port) {
                return r;
            }
        }
        return null;
    }

    HostRecord fallbackForDevice(String deviceId) {
        if (deviceId == null || deviceId.isEmpty()) return null;
        for (HostRecord r : allHosts()) {
            if (deviceId.equals(r.linkedDeviceId)) return r;
        }
        return null;
    }

    private synchronized void persistHosts(List<HostRecord> hosts) {
        cachedHosts = new ArrayList<>(hosts);
        JSONArray arr = new JSONArray();
        for (HostRecord r : hosts) arr.put(r.toJson());
        metaPrefs.edit().putString("hosts", arr.toString()).apply();
    }

    boolean upsertHost(HostRecord record, String password, String pem, String passphrase) {
        List<HostRecord> list = allHosts();
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(record.id)) {
                list.set(i, record);
                replaced = true;
                break;
            }
        }
        if (!replaced) list.add(record);
        persistHosts(list);
        boolean ok = true;
        if (password != null) ok = saveSecret(record.id, "password", password) && ok;
        if (pem != null) ok = saveSecret(record.id, "pem", pem) && ok;
        if (passphrase != null) ok = saveSecret(record.id, "passphrase", passphrase) && ok;
        return ok;
    }

    void deleteHost(String id) {
        List<HostRecord> list = allHosts();
        list.removeIf(r -> r.id.equals(id));
        for (HostRecord r : list) {
            if (id.equals(r.jumpHostId)) r.jumpHostId = "";
        }
        persistHosts(list);
        deleteAllSecrets(id);
    }

    void toggleFavorite(String id) {
        List<HostRecord> list = allHosts();
        for (HostRecord r : list) {
            if (r.id.equals(id)) { r.favorite = !r.favorite; break; }
        }
        persistHosts(list);
    }

    void markUsed(String id) {
        List<HostRecord> list = allHosts();
        for (HostRecord r : list) {
            if (r.id.equals(id)) { r.lastUsedMs = System.currentTimeMillis(); break; }
        }
        persistHosts(list);
    }

    void pinFingerprint(String id, String sha256) {
        List<HostRecord> list = allHosts();
        for (HostRecord r : list) {
            if (r.id.equals(id)) { r.pinnedFingerprintSha256 = sha256; break; }
        }
        persistHosts(list);
    }

    List<HostRecord> resolveJumpChain(HostRecord record) {
        List<HostRecord> chain = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        visited.add(record.id);
        String cursor = record.jumpHostId;
        while (cursor != null && !cursor.isEmpty() && chain.size() < 5 && !visited.contains(cursor)) {
            HostRecord hop = findById(cursor);
            if (hop == null) break;
            visited.add(hop.id);
            chain.add(hop);
            cursor = hop.jumpHostId;
        }
        Collections.reverse(chain);
        return chain;
    }

    static final String[] SHELL_PRESET_VALUES = {
            "auto", "system", "pwsh", "powershell", "cmd", "wsl", "git-bash", "zsh", "bash", "fish", "sh"
    };
    static final String[] SHELL_PRESET_LABELS = {
            "自动优选 (Win 优先 pwsh)",
            "跟随服务端 / 系统默认",
            "PowerShell 7 (pwsh)",
            "Windows PowerShell",
            "命令提示符 (CMD)",
            "WSL",
            "Git Bash",
            "Zsh",
            "Bash",
            "Fish",
            "Sh (POSIX)",
            "自定义命令…"
    };
    static final String[] SHELL_PRESET_SHORT_LABELS = {
            "自动优选", "系统默认", "pwsh", "PowerShell", "CMD", "WSL", "Git Bash", "Zsh", "Bash", "Fish", "sh", "自定义"
    };
    static final int SHELL_CUSTOM_INDEX = SHELL_PRESET_VALUES.length;

    static int shellPresetIndex(String spec) {
        String s = spec == null ? "" : spec.trim();
        if (s.isEmpty()) return 0;
        String lower = s.toLowerCase(Locale.ROOT);
        for (int i = 0; i < SHELL_PRESET_VALUES.length; i++) {
            if (SHELL_PRESET_VALUES[i].equals(lower)) return i;
        }
        return SHELL_CUSTOM_INDEX;
    }

    static String shellShortLabel(String spec) {
        int idx = shellPresetIndex(spec);
        if (idx < SHELL_CUSTOM_INDEX) return L10n.tr(SHELL_PRESET_SHORT_LABELS[idx]);
        String trimmed = spec == null ? "" : spec.trim();
        return trimmed.isEmpty() ? L10n.tr(SHELL_PRESET_SHORT_LABELS[0]) : trimmed;
    }

    String getDefaultTerminalShell() {
        String s = metaPrefs.getString("default_terminal_shell", "auto");
        if (s == null || s.trim().isEmpty()) return "auto";
        return s.trim();
    }

    void setDefaultTerminalShell(String shell) {
        String s = shell == null ? "" : shell.trim();
        if (s.isEmpty()) s = "auto";
        metaPrefs.edit().putString("default_terminal_shell", s).apply();
    }

    String effectiveP2pShellForController() {
        String s = getDefaultTerminalShell();
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.isEmpty() || "auto".equals(lower) || "system".equals(lower)) return "";
        return s;
    }

    String resolvedShell(HostRecord record) {
        if (record != null && record.preferredShell != null && !record.preferredShell.trim().isEmpty()) {
            return record.preferredShell.trim();
        }
        return getDefaultTerminalShell();
    }

    String buildConnectConfigJson(HostRecord record, String passwordOverride, String pemOverride,
                                  String passphraseOverride, String acceptFp, int cols, int rows) {
        JSONObject j = new JSONObject();
        try {
            j.put("host", record.host);
            j.put("port", record.port);
            j.put("username", record.username);
            j.put("authKind", record.authKind);
            j.put("password", passwordOverride != null ? passwordOverride : loadSecret(record.id, "password"));
            j.put("privateKeyPem", pemOverride != null ? pemOverride : loadSecret(record.id, "pem"));
            j.put("privateKeyPassphrase", passphraseOverride != null ? passphraseOverride : loadSecret(record.id, "passphrase"));
            j.put("expectedFingerprint", record.pinnedFingerprintSha256);
            if (acceptFp != null && !acceptFp.isEmpty()) j.put("acceptFingerprint", acceptFp);
            j.put("preferredShell", resolvedShell(record));
            j.put("startupCommand", record.startupCommand);
            j.put("cols", cols);
            j.put("rows", rows);
            j.put("connectTimeoutSec", 15);
            j.put("keepaliveSec", 20);

            JSONArray hops = new JSONArray();
            for (HostRecord hop : resolveJumpChain(record)) {
                JSONObject hj = new JSONObject();
                hj.put("host", hop.host);
                hj.put("port", hop.port);
                hj.put("username", hop.username);
                hj.put("authKind", hop.authKind);
                hj.put("password", loadSecret(hop.id, "password"));
                hj.put("privateKeyPem", loadSecret(hop.id, "pem"));
                hj.put("privateKeyPassphrase", loadSecret(hop.id, "passphrase"));
                hj.put("expectedFingerprint", hop.pinnedFingerprintSha256);
                hj.put("acceptFingerprint", hop.pinnedFingerprintSha256);
                hops.put(hj);
            }
            j.put("jumpHops", hops);

            JSONArray forwards = new JSONArray();
            for (PortForwardRule f : record.portForwards) forwards.put(f.toJson());
            j.put("portForwards", forwards);
        } catch (Exception ignored) {}
        return j.toString();
    }

    // -------------------------------------------------------------------------
    // Snippets Library
    // -------------------------------------------------------------------------
    List<Snippet> allSnippets() {
        List<Snippet> out = new ArrayList<>();
        String raw = metaPrefs.getString("snippets", "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                out.add(new Snippet(o.optString("id"), o.optString("title"), o.optString("command"),
                        o.optString("category", "自定义"), o.optBoolean("autoEnter", true), false));
            }
        } catch (Exception ignored) {}

        out.add(new Snippet("b-tmux", "恢复 / 新建 tmux", "tmux attach -t main || tmux new -s main", "会话", true, true));
        out.add(new Snippet("b-claude", "Claude Code", "claude", "AI CLI", true, true));
        out.add(new Snippet("b-codex", "Codex CLI", "codex", "AI CLI", true, true));
        out.add(new Snippet("b-git", "Git 状态", "git status -sb", "开发", true, true));
        out.add(new Snippet("b-docker", "Docker 容器", "docker ps --format 'table {{.Names}}\\t{{.Status}}\\t{{.Ports}}'", "运维", true, true));
        out.add(new Snippet("b-htop", "系统监控 (htop)", "htop || top", "运维", true, true));
        out.add(new Snippet("b-gpu", "GPU 状态", "nvidia-smi", "运维", true, true));
        out.add(new Snippet("b-df", "磁盘占用", "df -h", "运维", true, true));
        out.add(new Snippet("b-ports", "监听端口", "ss -tulpn || lsof -iTCP -sTCP:LISTEN -nP", "网络", true, true));
        out.add(new Snippet("b-tail", "追踪日志", "tail -n 100 -f ", "运维", false, true));
        return out;
    }

    void addCustomSnippet(String title, String command, boolean autoEnter) {
        try {
            JSONArray arr = new JSONArray(metaPrefs.getString("snippets", "[]"));
            JSONObject item = new JSONObject();
            item.put("id", UUID.randomUUID().toString());
            item.put("title", title);
            item.put("command", command);
            item.put("category", "自定义");
            item.put("autoEnter", autoEnter);
            JSONArray next = new JSONArray();
            next.put(item);
            for (int i = 0; i < arr.length(); i++) next.put(arr.get(i));
            metaPrefs.edit().putString("snippets", next.toString()).apply();
        } catch (Exception ignored) {}
    }

    void updateCustomSnippet(String id, String title, String command, boolean autoEnter) {
        try {
            JSONArray arr = new JSONArray(metaPrefs.getString("snippets", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) {
                    o.put("title", title);
                    o.put("command", command);
                    o.put("autoEnter", autoEnter);
                    break;
                }
            }
            metaPrefs.edit().putString("snippets", arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    void deleteCustomSnippet(String id) {
        try {
            JSONArray arr = new JSONArray(metaPrefs.getString("snippets", "[]"));
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && !id.equals(o.optString("id"))) next.put(o);
            }
            metaPrefs.edit().putString("snippets", next.toString()).apply();
        } catch (Exception ignored) {}
    }
}
