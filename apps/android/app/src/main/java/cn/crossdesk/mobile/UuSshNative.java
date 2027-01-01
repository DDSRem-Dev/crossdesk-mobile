package cn.crossdesk.mobile;

import android.os.Handler;
import android.os.Looper;
import org.json.JSONArray;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * JNI wrapper around `libs/ssh_terminal` (`uu_ssh_jni.cpp`) owning both:
 * - Track A: Direct / ProxyJump SSHv2 + TOFU SHA-256 + 2FA/OTP + SFTP (tracked progress/cancel) + Local `-L` Port Forwarding
 * - Track B: Zero-SSH Persistent P2P Remote PTY
 */
final class UuSshNative {
    static { System.loadLibrary("crossdesk_android"); }

    static final int KEY_ENTER = 1;
    static final int KEY_SHIFT_ENTER = 2;
    static final int KEY_ESCAPE = 3;
    static final int KEY_TAB = 4;
    static final int KEY_SHIFT_TAB = 5;
    static final int KEY_BACKSPACE = 6;
    static final int KEY_DELETE = 7;
    static final int KEY_UP = 8;
    static final int KEY_DOWN = 9;
    static final int KEY_LEFT = 10;
    static final int KEY_RIGHT = 11;
    static final int KEY_HOME = 12;
    static final int KEY_END = 13;
    static final int KEY_PAGE_UP = 14;
    static final int KEY_PAGE_DOWN = 15;
    static final int KEY_INSERT = 16;
    static final int KEY_F1 = 17;
    static final int KEY_F2 = 18;
    static final int KEY_F3 = 19;
    static final int KEY_F4 = 20;
    static final int KEY_F5 = 21;
    static final int KEY_F6 = 22;
    static final int KEY_F7 = 23;
    static final int KEY_F8 = 24;
    static final int KEY_F9 = 25;
    static final int KEY_F10 = 26;
    static final int KEY_F11 = 27;
    static final int KEY_F12 = 28;

    static final int MOD_NONE = 0;
    static final int MOD_SHIFT = 1 << 0;
    static final int MOD_ALT = 1 << 1;
    static final int MOD_CTRL = 1 << 2;

    interface Observer {
        default void onGridDirty(int tabId) {}
        default void onTabUpdated(String tabJson) {}
        default void onOscClipboard(int tabId, String text) {}
        default void onBell(int tabId) {}
        default void onP2pListRefreshed() {}
    }

    private static UuSshNative instance;

    static synchronized UuSshNative shared() {
        if (instance == null) instance = new UuSshNative();
        return instance;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Observer> observers = new CopyOnWriteArrayList<>();
    private final java.util.Map<Integer, String> tabHostRecordIds = new java.util.concurrent.ConcurrentHashMap<>();
    private long handle;
    private volatile NativeSession boundSession;
    private volatile String boundDeviceId = "";

    private UuSshNative() {
        handle = nCreate();
    }

    void addObserver(Observer o) {
        if (o != null && !observers.contains(o)) observers.add(o);
    }

    void removeObserver(Observer o) {
        observers.remove(o);
    }

    void bindRemoteSession(NativeSession session) {
        bindRemoteSession(session, "");
    }

    void bindRemoteSession(NativeSession session, String deviceId) {
        NativeSession prev = this.boundSession;
        String prevDeviceId = this.boundDeviceId;
        String nextDeviceId = deviceId == null ? "" : deviceId;
        if (prev != null && prev != session) {
            prev.setTerminalFrameListener(null);
            if (handle != 0) {
                nMarkP2pDisconnected(handle, prevDeviceId, L10n.tr("P2P 连接已断开"));
            }
        }
        this.boundSession = session;
        this.boundDeviceId = session != null ? nextDeviceId : "";
        if (session != null) {
            final String dev = nextDeviceId;
            session.setTerminalFrameListener(frame -> handleInboundP2pFrame(dev, frame));
        }
    }

    String boundDeviceId() {
        return boundDeviceId;
    }

    void markP2pDisconnected(String deviceId, String reason) {
        if (handle != 0) {
            nMarkP2pDisconnected(handle, deviceId == null ? "" : deviceId,
                    reason == null ? "" : reason);
        }
    }

    void probeSshAlive() {
        if (handle != 0) nProbeSshAlive(handle);
    }

    void associateTabHostRecord(int tabId, String hostRecordId) {
        if (tabId > 0 && hostRecordId != null && !hostRecordId.isEmpty()) {
            tabHostRecordIds.put(tabId, hostRecordId);
        }
    }

    String hostRecordIdForTab(int tabId) {
        return tabHostRecordIds.get(tabId);
    }

    int activeTabCount() {
        if (handle == 0) return 0;
        try {
            return new JSONArray(nTabsJson(handle)).length();
        } catch (Exception ignored) {
            return 0;
        }
    }

    int openSsh(String title, String configJson) {
        return handle == 0 ? 0 : nOpenSsh(handle, title == null ? "" : title, configJson == null ? "{}" : configJson);
    }

    boolean reconnectSsh(int tabId, String acceptFingerprint) {
        return handle != 0 && nReconnectSsh(handle, tabId, acceptFingerprint == null ? "" : acceptFingerprint);
    }

    boolean submitAuthChallenge(int tabId, String answersJson) {
        return handle != 0 && nSubmitAuthChallenge(handle, tabId, answersJson == null ? "[]" : answersJson);
    }

    boolean cancelAuthChallenge(int tabId) {
        return handle != 0 && nCancelAuthChallenge(handle, tabId);
    }

    int openP2p(String title, String shell, String cwd, int cols, int rows, boolean persistent) {
        return openP2p(boundDeviceId, title, shell, cwd, cols, rows, persistent);
    }

    int openP2p(String deviceId, String title, String shell, String cwd, int cols, int rows, boolean persistent) {
        return handle == 0 ? 0 : nOpenP2pForDevice(handle, deviceId == null ? "" : deviceId,
                title == null ? "" : title, shell == null ? "" : shell,
                cwd == null ? "" : cwd, cols, rows, persistent);
    }

    int attachP2p(String remoteTermId, int termNum, String title, long knownOffset, int cols, int rows) {
        return attachP2p(boundDeviceId, remoteTermId, termNum, title, knownOffset, cols, rows);
    }

    int attachP2p(String deviceId, String remoteTermId, int termNum, String title, long knownOffset, int cols, int rows) {
        return handle == 0 ? 0 : nAttachP2pForDevice(handle, deviceId == null ? "" : deviceId,
                remoteTermId == null ? "" : remoteTermId, termNum,
                title == null ? "" : title, knownOffset, cols, rows);
    }

    void requestP2pList() {
        requestP2pList(boundDeviceId);
    }

    void requestP2pList(String deviceId) {
        if (handle != 0) nRequestP2pListForDevice(handle, deviceId == null ? "" : deviceId);
    }

    void terminateP2pSession(int remoteTermNum) {
        terminateP2pSession(boundDeviceId, remoteTermNum);
    }

    void terminateP2pSession(String deviceId, int remoteTermNum) {
        if (handle != 0 && remoteTermNum > 0) {
            nTerminateP2pSessionForDevice(handle, deviceId == null ? "" : deviceId, remoteTermNum);
        }
    }

    void handleInboundP2pFrame(byte[] frame) {
        handleInboundP2pFrame(boundDeviceId, frame);
    }

    void handleInboundP2pFrame(String deviceId, byte[] frame) {
        if (handle == 0 || frame == null || frame.length == 0) return;
        nHandleP2pFrameForDevice(handle, deviceId == null ? "" : deviceId, frame);
    }

    String p2pSessionsJson() {
        return p2pSessionsJson(boundDeviceId);
    }

    String p2pSessionsJson(String deviceId) {
        return handle == 0 ? "[]" : nP2pSessionsJsonForDevice(handle, deviceId == null ? "" : deviceId);
    }

    void closeTab(int tabId, boolean terminateRemote) {
        tabHostRecordIds.remove(tabId);
        if (handle != 0) nCloseTab(handle, tabId, terminateRemote);
    }

    String tabsJson() {
        return handle == 0 ? "[]" : nTabsJson(handle);
    }

    void sendText(int tabId, String utf8, int mods) {
        if (handle != 0 && utf8 != null) nSendText(handle, tabId, utf8, mods);
    }

    void sendRaw(int tabId, byte[] bytes) {
        if (handle != 0 && bytes != null && bytes.length > 0) nSendRaw(handle, tabId, bytes);
    }

    void sendSpecialKey(int tabId, int specialKey, int mods) {
        if (handle != 0) nSendSpecialKey(handle, tabId, specialKey, mods);
    }

    void pasteText(int tabId, String utf8) {
        if (handle != 0 && utf8 != null) nPasteText(handle, tabId, utf8);
    }

    void sendSignal(int tabId, int signalCode) {
        if (handle != 0) nSendSignal(handle, tabId, signalCode);
    }

    void resize(int tabId, int cols, int rows) {
        if (handle != 0) nResize(handle, tabId, cols, rows);
    }

    void clear(int tabId) {
        if (handle != 0) nClear(handle, tabId);
    }

    boolean sendMouseEvent(int tabId, int row, int col, int button, boolean pressed, int mods) {
        return handle != 0 && nSendMouseEvent(handle, tabId, row, col, button, pressed, mods);
    }

    boolean sendMouseMove(int tabId, int row, int col, int mods) {
        return handle != 0 && nSendMouseMove(handle, tabId, row, col, mods);
    }

    boolean sendFocus(int tabId, boolean focused) {
        return handle != 0 && nSendFocus(handle, tabId, focused);
    }

    int copyPackedGrid(int tabId, int scrollOffset, int[] headerOut, int[] cellsOut) {
        return copyPackedGrid(tabId, scrollOffset, false, headerOut, cellsOut);
    }

    int copyPackedGrid(int tabId, int scrollOffset, boolean lightTheme, int[] headerOut, int[] cellsOut) {
        return handle == 0 ? 0 : nCopyPackedGridEx(handle, tabId, scrollOffset, lightTheme, headerOut, cellsOut);
    }

    String extractText(int tabId, int scrollOffset, int sr, int sc, int er, int ec) {
        return handle == 0 ? "" : nExtractText(handle, tabId, scrollOffset, sr, sc, er, ec);
    }

    String addPortForward(int tabId, String ruleJson) {
        return handle == 0 ? "{\"ok\":false}" : nAddPortForward(handle, tabId, ruleJson);
    }

    boolean removePortForward(int tabId, String ruleId) {
        return handle != 0 && nRemovePortForward(handle, tabId, ruleId);
    }

    String portForwardsJson(int tabId) {
        return handle == 0 ? "[]" : nPortForwardsJson(handle, tabId);
    }

    String sftpList(int tabId, String remotePath) {
        return handle == 0 ? "{\"ok\":false,\"resolvedPath\":\"\",\"entries\":[]}" : nSftpList(handle, tabId, remotePath);
    }

    String sftpDownload(int tabId, String remotePath, String localPath) {
        return handle == 0 ? "{\"ok\":false}" : nSftpDownload(handle, tabId, remotePath, localPath);
    }

    String sftpUpload(int tabId, String localPath, String remotePath) {
        return handle == 0 ? "{\"ok\":false}" : nSftpUpload(handle, tabId, localPath, remotePath);
    }

    int sftpBeginTransfer() {
        return handle == 0 ? 0 : nSftpBeginTransfer(handle);
    }

    String sftpDownloadTracked(int tabId, int transferId, String remotePath, String localPath) {
        return handle == 0 ? "{\"ok\":false}" : nSftpDownloadTracked(handle, tabId, transferId, remotePath, localPath);
    }

    String sftpUploadTracked(int tabId, int transferId, String localPath, String remotePath) {
        return handle == 0 ? "{\"ok\":false}" : nSftpUploadTracked(handle, tabId, transferId, localPath, remotePath);
    }

    String sftpTransferProgress(int transferId) {
        return handle == 0 ? "{\"active\":false,\"transferred\":0,\"total\":0}" : nSftpTransferProgress(handle, transferId);
    }

    boolean sftpCancelTransfer(int transferId) {
        return handle != 0 && nSftpCancelTransfer(handle, transferId);
    }

    String sftpMkdir(int tabId, String remotePath) {
        return handle == 0 ? "{\"ok\":false}" : nSftpMkdir(handle, tabId, remotePath);
    }

    String sftpRename(int tabId, String oldPath, String newPath) {
        return handle == 0 ? "{\"ok\":false}" : nSftpRename(handle, tabId, oldPath, newPath);
    }

    String sftpRemove(int tabId, String remotePath, boolean isDir) {
        return handle == 0 ? "{\"ok\":false}" : nSftpRemove(handle, tabId, remotePath, isDir);
    }

    static String testSsh(String configJson) {
        return nTestSsh(configJson == null ? "{}" : configJson);
    }

    static String parseQuickTarget(String rawInput) {
        return nParseQuickTarget(rawInput == null ? "" : rawInput);
    }

    @SuppressWarnings("unused")
    private void onNativeGridDirty(int tabId) {
        main.post(() -> {
            for (Observer o : observers) o.onGridDirty(tabId);
        });
    }

    @SuppressWarnings("unused")
    private void onNativeTabUpdated(String tabJson) {
        main.post(() -> {
            for (Observer o : observers) o.onTabUpdated(tabJson);
        });
    }

    @SuppressWarnings("unused")
    private void onNativeClipboard(int tabId, String text) {
        main.post(() -> {
            for (Observer o : observers) o.onOscClipboard(tabId, text);
        });
    }

    @SuppressWarnings("unused")
    private void onNativeBell(int tabId) {
        main.post(() -> {
            for (Observer o : observers) o.onBell(tabId);
        });
    }

    @SuppressWarnings("unused")
    private void onNativeSendP2pFrame(byte[] frame) {
        NativeSession s = boundSession;
        if (s != null) s.sendTerminalFrame(frame);
    }

    @SuppressWarnings("unused")
    private void onNativeSendP2pOobSignal(int termNum, int signalCode) {
        NativeSession s = boundSession;
        if (s != null) s.sendTerminalOobSignal(termNum, signalCode);
    }

    @SuppressWarnings("unused")
    private void onNativeSendP2pFrameForDevice(String deviceId, byte[] frame) {
        NativeSession s = boundSession;
        String current = boundDeviceId;
        if (s != null && (deviceId == null || deviceId.isEmpty() || deviceId.equals(current))) {
            s.sendTerminalFrame(frame);
        }
    }

    @SuppressWarnings("unused")
    private void onNativeSendP2pOobSignalForDevice(String deviceId, int termNum, int signalCode) {
        NativeSession s = boundSession;
        String current = boundDeviceId;
        if (s != null && (deviceId == null || deviceId.isEmpty() || deviceId.equals(current))) {
            s.sendTerminalOobSignal(termNum, signalCode);
        }
    }

    @SuppressWarnings("unused")
    private void onNativeP2pListUpdated(String deviceId) {
        main.post(() -> {
            for (Observer o : observers) o.onP2pListRefreshed();
        });
    }

    @SuppressWarnings("unused")
    private String onNativeTranslate(String key) {
        return key == null ? "" : L10n.tr(key);
    }

    private native long nCreate();
    private static native void nDestroy(long ptr);
    private static native int nOpenSsh(long ptr, String title, String configJson);
    private static native boolean nReconnectSsh(long ptr, int tabId, String acceptFp);
    private static native boolean nSubmitAuthChallenge(long ptr, int tabId, String answersJson);
    private static native boolean nCancelAuthChallenge(long ptr, int tabId);
    private static native int nOpenP2p(long ptr, String title, String shell, String cwd, int cols, int rows, boolean persistent);
    private static native int nOpenP2pForDevice(long ptr, String deviceId, String title, String shell, String cwd, int cols, int rows, boolean persistent);
    private static native int nAttachP2p(long ptr, String remoteId, int termNum, String title, long knownOffset, int cols, int rows);
    private static native int nAttachP2pForDevice(long ptr, String deviceId, String remoteId, int termNum, String title, long knownOffset, int cols, int rows);
    private static native void nRequestP2pList(long ptr);
    private static native void nRequestP2pListForDevice(long ptr, String deviceId);
    private static native void nTerminateP2pSession(long ptr, int termNum);
    private static native void nTerminateP2pSessionForDevice(long ptr, String deviceId, int termNum);
    private static native void nHandleP2pFrame(long ptr, byte[] frame);
    private static native void nHandleP2pFrameForDevice(long ptr, String deviceId, byte[] frame);
    private static native void nMarkP2pDisconnected(long ptr, String deviceId, String reason);
    private static native void nProbeSshAlive(long ptr);
    private static native String nP2pSessionsJson(long ptr);
    private static native String nP2pSessionsJsonForDevice(long ptr, String deviceId);
    private static native void nCloseTab(long ptr, int tabId, boolean terminateRemote);
    private static native String nTabsJson(long ptr);
    private static native void nSendText(long ptr, int tabId, String utf8, int mods);
    private static native void nSendRaw(long ptr, int tabId, byte[] bytes);
    private static native void nSendSpecialKey(long ptr, int tabId, int specialKey, int mods);
    private static native void nPasteText(long ptr, int tabId, String utf8);
    private static native void nSendSignal(long ptr, int tabId, int signalCode);
    private static native void nResize(long ptr, int tabId, int cols, int rows);
    private static native void nClear(long ptr, int tabId);
    private static native boolean nSendMouseEvent(long ptr, int tabId, int row, int col, int button, boolean pressed, int mods);
    private static native boolean nSendMouseMove(long ptr, int tabId, int row, int col, int mods);
    private static native boolean nSendFocus(long ptr, int tabId, boolean focused);
    private static native int nCopyPackedGrid(long ptr, int tabId, int scrollOffset, int[] headerOut, int[] cellsOut);
    private static native int nCopyPackedGridEx(long ptr, int tabId, int scrollOffset, boolean lightTheme, int[] headerOut, int[] cellsOut);
    private static native String nExtractText(long ptr, int tabId, int scrollOffset, int sr, int sc, int er, int ec);
    private static native String nAddPortForward(long ptr, int tabId, String ruleJson);
    private static native boolean nRemovePortForward(long ptr, int tabId, String ruleId);
    private static native String nPortForwardsJson(long ptr, int tabId);
    private static native String nSftpList(long ptr, int tabId, String remotePath);
    private static native String nSftpDownload(long ptr, int tabId, String remotePath, String localPath);
    private static native String nSftpUpload(long ptr, int tabId, String localPath, String remotePath);
    private static native int nSftpBeginTransfer(long ptr);
    private static native String nSftpDownloadTracked(long ptr, int tabId, int transferId, String remotePath, String localPath);
    private static native String nSftpUploadTracked(long ptr, int tabId, int transferId, String localPath, String remotePath);
    private static native String nSftpTransferProgress(long ptr, int transferId);
    private static native boolean nSftpCancelTransfer(long ptr, int transferId);
    private static native String nSftpMkdir(long ptr, int tabId, String remotePath);
    private static native String nSftpRename(long ptr, int tabId, String oldPath, String newPath);
    private static native String nSftpRemove(long ptr, int tabId, String remotePath, boolean isDir);
    private static native String nTestSsh(String configJson);
    private static native String nParseQuickTarget(String rawInput);
}
