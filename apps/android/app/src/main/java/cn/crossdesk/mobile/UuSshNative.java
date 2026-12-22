package cn.crossdesk.mobile;

import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * JNI wrapper around `libs/ssh_terminal` (`uu_ssh_jni.cpp`) owning both:
 * - Track A: Direct / ProxyJump SSHv2 + TOFU SHA-256 + SFTP + Local `-L` Port Forwarding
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

    static final int MOD_NONE = 0;
    static final int MOD_SHIFT = 1 << 0;
    static final int MOD_ALT = 1 << 1;
    static final int MOD_CTRL = 1 << 2;

    interface Observer {
        default void onGridDirty(int tabId) {}
        default void onTabUpdated(String tabJson) {}
        default void onOscClipboard(int tabId, String text) {}
        default void onBell(int tabId) {}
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
        NativeSession prev = this.boundSession;
        if (prev != null && prev != session) {
            prev.setTerminalFrameListener(null);
        }
        this.boundSession = session;
        if (session != null) {
            session.setTerminalFrameListener(this::handleInboundP2pFrame);
        }
    }

    void associateTabHostRecord(int tabId, String hostRecordId) {
        if (tabId > 0 && hostRecordId != null && !hostRecordId.isEmpty()) {
            tabHostRecordIds.put(tabId, hostRecordId);
        }
    }

    String hostRecordIdForTab(int tabId) {
        return tabHostRecordIds.get(tabId);
    }

    int openSsh(String title, String configJson) {
        return handle == 0 ? 0 : nOpenSsh(handle, title == null ? "" : title, configJson == null ? "{}" : configJson);
    }

    boolean reconnectSsh(int tabId, String acceptFingerprint) {
        return handle != 0 && nReconnectSsh(handle, tabId, acceptFingerprint == null ? "" : acceptFingerprint);
    }

    int openP2p(String title, String shell, String cwd, int cols, int rows, boolean persistent) {
        return handle == 0 ? 0 : nOpenP2p(handle, title == null ? "" : title,
                shell == null ? "" : shell, cwd == null ? "" : cwd, cols, rows, persistent);
    }

    int attachP2p(String remoteTermId, int termNum, String title, long knownOffset, int cols, int rows) {
        return handle == 0 ? 0 : nAttachP2p(handle, remoteTermId == null ? "" : remoteTermId,
                termNum, title == null ? "" : title, knownOffset, cols, rows);
    }

    void requestP2pList() {
        if (handle != 0) nRequestP2pList(handle);
    }

    void terminateP2pSession(int remoteTermNum) {
        if (handle != 0 && remoteTermNum > 0) nTerminateP2pSession(handle, remoteTermNum);
    }

    void handleInboundP2pFrame(byte[] frame) {
        if (handle != 0 && frame != null && frame.length > 0) nHandleP2pFrame(handle, frame);
    }

    String p2pSessionsJson() {
        return handle == 0 ? "[]" : nP2pSessionsJson(handle);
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

    int copyPackedGrid(int tabId, int scrollOffset, int[] headerOut, int[] cellsOut) {
        return handle == 0 ? 0 : nCopyPackedGrid(handle, tabId, scrollOffset, headerOut, cellsOut);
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
        return handle == 0 ? "{\"ok\":false,\"entries\":[]}" : nSftpList(handle, tabId, remotePath);
    }

    String sftpDownload(int tabId, String remotePath, String localPath) {
        return handle == 0 ? "{\"ok\":false}" : nSftpDownload(handle, tabId, remotePath, localPath);
    }

    String sftpUpload(int tabId, String localPath, String remotePath) {
        return handle == 0 ? "{\"ok\":false}" : nSftpUpload(handle, tabId, localPath, remotePath);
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

    // Native callbacks (invoked from arbitrary background threads -> hop to main thread)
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

    private native long nCreate();
    private static native void nDestroy(long ptr);
    private static native int nOpenSsh(long ptr, String title, String configJson);
    private static native boolean nReconnectSsh(long ptr, int tabId, String acceptFp);
    private static native int nOpenP2p(long ptr, String title, String shell, String cwd, int cols, int rows, boolean persistent);
    private static native int nAttachP2p(long ptr, String remoteId, int termNum, String title, long knownOffset, int cols, int rows);
    private static native void nRequestP2pList(long ptr);
    private static native void nTerminateP2pSession(long ptr, int termNum);
    private static native void nHandleP2pFrame(long ptr, byte[] frame);
    private static native String nP2pSessionsJson(long ptr);
    private static native void nCloseTab(long ptr, int tabId, boolean terminateRemote);
    private static native String nTabsJson(long ptr);
    private static native void nSendText(long ptr, int tabId, String utf8, int mods);
    private static native void nSendRaw(long ptr, int tabId, byte[] bytes);
    private static native void nSendSpecialKey(long ptr, int tabId, int specialKey, int mods);
    private static native void nPasteText(long ptr, int tabId, String utf8);
    private static native void nSendSignal(long ptr, int tabId, int signalCode);
    private static native void nResize(long ptr, int tabId, int cols, int rows);
    private static native void nClear(long ptr, int tabId);
    private static native int nCopyPackedGrid(long ptr, int tabId, int scrollOffset, int[] headerOut, int[] cellsOut);
    private static native String nExtractText(long ptr, int tabId, int scrollOffset, int sr, int sc, int er, int ec);
    private static native String nAddPortForward(long ptr, int tabId, String ruleJson);
    private static native boolean nRemovePortForward(long ptr, int tabId, String ruleId);
    private static native String nPortForwardsJson(long ptr, int tabId);
    private static native String nSftpList(long ptr, int tabId, String remotePath);
    private static native String nSftpDownload(long ptr, int tabId, String remotePath, String localPath);
    private static native String nSftpUpload(long ptr, int tabId, String localPath, String remotePath);
    private static native String nSftpMkdir(long ptr, int tabId, String remotePath);
    private static native String nSftpRename(long ptr, int tabId, String oldPath, String newPath);
    private static native String nSftpRemove(long ptr, int tabId, String remotePath, boolean isDir);
    private static native String nTestSsh(String configJson);
    private static native String nParseQuickTarget(String rawInput);
}
