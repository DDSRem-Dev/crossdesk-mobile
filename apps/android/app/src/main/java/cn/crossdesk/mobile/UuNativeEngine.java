package cn.crossdesk.mobile;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Thread-safe Java gateway to the shared C++17 {@code libs/uu_session} interaction engine.
 * Dispatches drained wire actions directly into {@link NativeSession} and notifies UI observers.
 */
final class UuNativeEngine implements AutoCloseable {
    static {
        System.loadLibrary("crossdesk_android");
    }

    // SessionControlMode ordinals matching uu_types.h
    static final int MODE_NORMAL_TOUCH = 0;
    static final int MODE_NORMAL_POINTER = 1;
    static final int MODE_RAW_MULTI_TOUCH = 2;
    static final int MODE_KEYMAPPING_VK = 3;
    static final int MODE_VIEW_ONLY = 4;

    // SystemActionKind ordinals matching uu_types.h
    static final int SYS_SHOW_DESKTOP = 0;
    static final int SYS_SHOW_ALL_WINDOWS = 1;
    static final int SYS_TASK_MANAGER = 2;
    static final int SYS_LOCK_WORKSTATION = 3;
    static final int SYS_CTRL_ALT_DEL = 4;

    interface Observer {
        void onViewportChanged(float scale, float tx, float ty, float frameLeft, float frameTop,
                               float frameWidth, float frameHeight, float cursorU, float cursorV,
                               float cursorX, float cursorY, boolean cursorVisible);
        void onHapticRequested();
        void onToggleKeyboardPanelRequested();
        void onToggleVkVisibilityRequested();
        void onToastRequested(String message);
        default void onPhysicalPointerLockChanged(boolean locked, int lockState, int userMode,
                                                  boolean emitLockToast, boolean emitUnlockToast) {}
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final long[] nextWakeBuf = new long[1];
    private final Runnable tickRunnable = this::pumpTick;
    private long handle;
    private NativeSession session;
    private Observer observer;

    UuNativeEngine(Observer observer) {
        this.observer = observer;
        this.handle = nCreate();
    }

    void attachSession(NativeSession value) {
        this.session = value;
    }

    static long nowMs() {
        return SystemClock.uptimeMillis();
    }

    void updateMetrics(float density, float slop, int cw, int ch, int rw, int rh,
                       int inL, int inT, int inR, int inB, int kbTop) {
        if (handle == 0) return;
        dispatchBatch(nUpdateMetrics(handle, density, slop, cw, ch, rw, rh, inL, inT, inR, inB, kbTop));
    }

    void setEnhancements(boolean longPressRight, boolean floatingKb, boolean persistentMod,
                         boolean mouseFollows, boolean antiOcclusion) {
        if (handle != 0) {
            nSetEnhancements(handle, longPressRight, floatingKb, persistentMod, mouseFollows, antiOcclusion);
        }
    }

    void setPointerOptions(boolean invertWheel, boolean fixedMousePointer, boolean fixedPicture) {
        if (handle != 0) {
            nSetPointerOptions(handle, invertWheel, fixedMousePointer, fixedPicture);
        }
    }

    void setVirtualMouseStyle(int style) {
        if (handle != 0) {
            nSetVirtualMouseStyle(handle, style);
        }
    }

    void syncRemoteCursor(float u, float v) {
        if (handle == 0) return;
        dispatchBatch(nSyncRemoteCursor(handle, u, v));
    }

    void triggerButtonClick(int button, float u, float v, boolean useCurrentCursor) {
        if (handle == 0) return;
        dispatchBatch(nTriggerButtonClick(handle, button, u, v, useCurrentCursor, nowMs()));
        scheduleTickIfNeeded();
    }

    void setHostCapabilities(String platform, boolean relMouse, boolean preciseWheel,
                             boolean nativeTouch, boolean textInput, boolean winService,
                             boolean cursorCaptureControl) {
        if (handle != 0) {
            nSetHostCapabilities(handle, platform == null ? "unknown" : platform,
                    relMouse, preciseWheel, nativeTouch, textInput, winService,
                    cursorCaptureControl);
        }
    }

    void setUserMouseMode(int mode) {
        if (handle == 0) return;
        dispatchBatch(nSetUserMouseMode(handle, mode, nowMs()));
        scheduleTickIfNeeded();
    }

    int getUserMouseMode() {
        return handle == 0 ? 0 : nGetUserMouseMode(handle);
    }

    int getSmartMouseLockState() {
        return handle == 0 ? 0 : nGetSmartMouseLockState(handle);
    }

    void setPhysicalMouseConnected(boolean connected) {
        if (handle == 0) return;
        dispatchBatch(nSetPhysicalMouseConnected(handle, connected, nowMs()));
        scheduleTickIfNeeded();
    }

    void setGameMouseSpeedPercent(int percent) {
        if (handle != 0) nSetGameMouseSpeedPercent(handle, percent);
    }

    void onRemoteCursorState(boolean visible, int renderMode, int hiddenReason,
                             boolean positionValid, boolean positionUpdate,
                             float x, float y, int displayId, int selectedDisplay) {
        if (handle == 0) return;
        dispatchBatch(nOnRemoteCursorState(handle, visible, renderMode, hiddenReason,
                positionValid, positionUpdate, x, y, displayId, selectedDisplay, nowMs()));
        scheduleTickIfNeeded();
    }

    void onPhysicalMouseLockChanged(boolean actuallyLocked) {
        if (handle == 0) return;
        dispatchBatch(nOnPhysicalMouseLockChanged(handle, actuallyLocked, nowMs()));
        scheduleTickIfNeeded();
    }

    void onToggleMouseLockShortcut() {
        if (handle == 0) return;
        dispatchBatch(nOnToggleMouseLockShortcut(handle, nowMs()));
        scheduleTickIfNeeded();
    }

    void setUiBlockingForMouseLock(boolean blocking) {
        if (handle == 0) return;
        dispatchBatch(nSetUiBlockingForMouseLock(handle, blocking, nowMs()));
        scheduleTickIfNeeded();
    }

    void onVideoAreaTappedForMouseLock() {
        if (handle == 0) return;
        dispatchBatch(nOnVideoAreaTappedForMouseLock(handle, nowMs()));
        scheduleTickIfNeeded();
    }

    void notifyPendingDisplayChange() {
        if (handle != 0) nNotifyPendingDisplayChange(handle);
    }

    void onRemoteVideoSize(int width, int height) {
        if (handle == 0) return;
        dispatchBatch(nOnRemoteVideoSize(handle, width, height));
    }

    void resetViewportZoom() {
        if (handle == 0) return;
        dispatchBatch(nResetViewportZoom(handle));
    }

    void setControlMode(int mode) {
        if (handle == 0) return;
        dispatchBatch(nSetControlMode(handle, mode, nowMs()));
        scheduleTickIfNeeded();
    }

    int getControlMode() {
        return handle == 0 ? MODE_NORMAL_TOUCH : nGetControlMode(handle);
    }

    void setKeymappingEnabled(boolean enabled) {
        if (handle == 0) return;
        dispatchBatch(nSetKeymappingEnabled(handle, enabled, nowMs()));
        scheduleTickIfNeeded();
    }

    void setViewOnly(boolean viewOnly) {
        if (handle == 0) return;
        dispatchBatch(nSetViewOnly(handle, viewOnly, nowMs()));
    }

    void onPauseOrBackground() {
        if (handle == 0) return;
        mainHandler.removeCallbacks(tickRunnable);
        dispatchBatch(nOnPauseOrBackground(handle, nowMs()));
    }

    void onTouchEvent(int action, int changedPointerId, float[] packedPoints, int count) {
        if (handle == 0) return;
        dispatchBatch(nOnTouchEvent(handle, action, changedPointerId, packedPoints, count, nowMs()));
        scheduleTickIfNeeded();
    }

    void onVirtualMouseMove(float dx, float dy) {
        if (handle != 0) dispatchBatch(nOnVirtualMouseMove(handle, dx, dy));
    }

    void onVirtualMouseButton(int button, boolean down) {
        if (handle != 0) dispatchBatch(nOnVirtualMouseButton(handle, button, down));
    }

    void onVirtualMouseScroll(float dy) {
        if (handle != 0) dispatchBatch(nOnVirtualMouseScroll(handle, dy));
    }

    void onVirtualMouseHidden() {
        if (handle != 0) dispatchBatch(nOnVirtualMouseHidden(handle));
    }

    void onPhysicalMouseMove(int deviceId, float xOrDx, float yOrDy, boolean relative) {
        if (handle != 0) dispatchBatch(nOnPhysicalMouse(handle, 0, deviceId, xOrDx, yOrDy, relative));
    }

    void onPhysicalMouseButton(int deviceId, int button, boolean down) {
        if (handle != 0) dispatchBatch(nOnPhysicalMouse(handle, 1, deviceId, button, 0f, down));
    }

    void onPhysicalMouseScroll(int deviceId, float hNotches, float vNotches) {
        if (handle != 0) dispatchBatch(nOnPhysicalMouse(handle, 2, deviceId, hNotches, vNotches, false));
    }

    void onPhysicalKeyAndroid(int deviceId, int keyCode, boolean down, boolean repeat) {
        if (handle != 0) dispatchBatch(nOnPhysicalKeyAndroid(handle, deviceId, keyCode, down, repeat));
    }

    void setPhysicalKeySettings(boolean rCtrlWin, boolean rAltEsc, boolean altCapsTab) {
        if (handle != 0) nSetPhysicalKeySettings(handle, rCtrlWin, rAltEsc, altCapsTab);
    }

    void onDeviceDisconnected(int deviceId) {
        if (handle != 0) dispatchBatch(nOnDeviceDisconnected(handle, deviceId));
    }

    void setKeyboardOcclusion(int topPx) {
        if (handle != 0) dispatchBatch(nSetKeyboardOcclusion(handle, topPx));
    }

    void setComboMode(boolean enabled) {
        if (handle != 0) dispatchBatch(nSetComboMode(handle, enabled));
    }

    JSONObject getKeyboardModifierState() {
        if (handle == 0) return new JSONObject();
        try { return new JSONObject(nGetKeyboardModifierState(handle)); }
        catch (Exception ignored) { return new JSONObject(); }
    }

    void onScreenKey(String keyName, boolean down, boolean lockGesture) {
        if (handle != 0 && keyName != null) {
            dispatchBatch(nOnScreenKey(handle, keyName, down, lockGesture));
        }
    }

    void executeShortcut(String canonicalChord) {
        if (handle != 0 && canonicalChord != null) {
            dispatchBatch(nExecuteShortcut(handle, canonicalChord));
        }
    }

    void triggerSystemAction(int kind) {
        if (handle != 0) dispatchBatch(nTriggerSystemAction(handle, kind));
    }

    void loadVkPlan(String planJson) {
        if (handle != 0) dispatchBatch(nLoadVkPlan(handle, planJson == null ? "" : planJson));
    }

    String getActiveVkPlanJson() {
        return handle == 0 ? "{}" : nGetActiveVkPlanJson(handle);
    }

    void setVkGlobalSettings(int opacity, float scale, int camSens, boolean pinch, boolean vibrate) {
        if (handle != 0) nSetVkGlobalSettings(handle, opacity, scale, camSens, pinch, vibrate);
    }

    void onVkTouch(int action, int widgetId, float x, float y, float dx, float dy, float wheelRadius) {
        if (handle == 0) return;
        dispatchBatch(nOnVkTouch(handle, action, widgetId, x, y, dx, dy, wheelRadius, nowMs()));
        scheduleTickIfNeeded();
    }

    JSONObject getVkRuntimeStatus() {
        if (handle == 0) return new JSONObject();
        try { return new JSONObject(nGetVkRuntimeStatus(handle, nowMs())); }
        catch (Exception ignored) { return new JSONObject(); }
    }

    void setAllVkWidgetsVisible(boolean visible) {
        if (handle != 0) nSetAllVkWidgetsVisible(handle, visible);
    }

    void collapseAllVkFolders() {
        if (handle != 0) nCollapseAllVkFolders(handle);
    }

    static JSONObject computeWheelGeometry(int rate, float scale, float density, int slotCountN) {
        try { return new JSONObject(nComputeWheelGeometryJson(rate, scale, density, slotCountN)); }
        catch (Exception ignored) { return new JSONObject(); }
    }

    static JSONObject computeTableGeometry(int rate, float scale, float density, int slotCountN, int nonEmptyK) {
        try { return new JSONObject(nComputeTableGeometryJson(rate, scale, density, slotCountN, nonEmptyK)); }
        catch (Exception ignored) { return new JSONObject(); }
    }

    static int compute8WayDirectionMask(float dx, float dy, float outerRadiusPx, float deadzoneRatio) {
        return nCompute8WayDirectionMask(dx, dy, outerRadiusPx, deadzoneRatio);
    }

    static JSONObject getStaticCatalog(String platform) {
        try { return new JSONObject(nGetStaticCatalogJson(platform == null ? "windows" : platform)); }
        catch (Exception ignored) { return new JSONObject(); }
    }

    static JSONArray getBuiltinVkPlanCatalog() {
        try { return new JSONArray(nGetBuiltinVkPlanCatalogJson()); }
        catch (Exception ignored) { return new JSONArray(); }
    }

    static JSONObject getBuiltinVkPlan(String planId) {
        if (planId == null || planId.isEmpty()) return null;
        try {
            String raw = nGetBuiltinVkPlanJson(planId);
            if (raw == null || raw.isEmpty()) return null;
            return new JSONObject(raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    static String formatChord(String canonicalChord, String platform) {
        return nFormatChord(canonicalChord == null ? "" : canonicalChord,
                platform == null ? "windows" : platform);
    }

    String androidKeyCodeToUiName(int keyCode) {
        return handle == 0 ? "" : nAndroidKeyCodeToUiName(handle, keyCode);
    }

    JSONObject macroDraftCommand(JSONObject req) {
        if (handle == 0 || req == null) return new JSONObject();
        try { return new JSONObject(nMacroDraftCommand(handle, req.toString())); }
        catch (Exception ignored) { return new JSONObject(); }
    }

    JSONObject folderDraftCommand(JSONObject req) {
        if (handle == 0 || req == null) return new JSONObject();
        try { return new JSONObject(nFolderDraftCommand(handle, req.toString())); }
        catch (Exception ignored) { return new JSONObject(); }
    }

    private void scheduleTickIfNeeded() {
        pumpTick();
    }

    private void pumpTick() {
        if (handle == 0) return;
        mainHandler.removeCallbacks(tickRunnable);
        long now = nowMs();
        nextWakeBuf[0] = 0;
        String batch = nTick(handle, now, nextWakeBuf);
        dispatchBatch(batch);
        long nextWake = nextWakeBuf[0];
        if (nextWake > 0) {
            long delay = Math.max(8L, nextWake - nowMs());
            mainHandler.postDelayed(tickRunnable, delay);
        }
    }

    private void dispatchBatch(String jsonArray) {
        if (jsonArray == null || jsonArray.length() <= 2) return;
        try {
            JSONArray arr = new JSONArray(jsonArray);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject cmd = arr.optJSONObject(i);
                if (cmd == null) continue;
                String kind = cmd.optString("kind");
                switch (kind) {
                    case "wire" -> {
                        if (session != null) {
                            int actionType = cmd.optInt("actionType", -1);
                            boolean isTapRelease = false;
                            if (actionType == 0) {
                                JSONObject mouseObj = cmd.optJSONObject("mouse");
                                int flag = mouseObj != null ? mouseObj.optInt("flag", 0) : 0;
                                if (flag == 2) {
                                    isTapRelease = true;
                                } else if (flag != 0) {
                                    session.cancelTextFocus();
                                }
                            } else if (actionType == 17) {
                                isTapRelease = cmd.optBoolean("touchRelease", false);
                                if (!isTapRelease) session.cancelTextFocus();
                            }
                            session.sendRawAction(
                                    actionType,
                                    cmd.optString("payload", ""),
                                    cmd.optBoolean("bypassViewOnly", false),
                                    isTapRelease);
                        }
                    }
                    case "rel_mouse" -> {
                        if (session != null) {
                            session.sendRelativeMouseAction(
                                    cmd.optInt("flag", 0),
                                    (float) cmd.optDouble("dx", 0),
                                    (float) cmd.optDouble("dy", 0),
                                    cmd.optInt("wheel", 0),
                                    cmd.optBoolean("bypassViewOnly", false));
                        }
                    }
                    case "viewport" -> {
                        if (observer != null) {
                            observer.onViewportChanged(
                                    (float) cmd.optDouble("scale", 1.0),
                                    (float) cmd.optDouble("tx", 0.0),
                                    (float) cmd.optDouble("ty", 0.0),
                                    (float) cmd.optDouble("frameLeft", 0.0),
                                    (float) cmd.optDouble("frameTop", 0.0),
                                    (float) cmd.optDouble("frameWidth", 1.0),
                                    (float) cmd.optDouble("frameHeight", 1.0),
                                    (float) cmd.optDouble("cursorU", 0.5),
                                    (float) cmd.optDouble("cursorV", 0.5),
                                    (float) cmd.optDouble("cursorX", 0.0),
                                    (float) cmd.optDouble("cursorY", 0.0),
                                    cmd.optBoolean("cursorVisible", true));
                        }
                    }
                    case "haptic" -> {
                        if (observer != null) observer.onHapticRequested();
                    }
                    case "toggle_keyboard" -> {
                        if (observer != null) observer.onToggleKeyboardPanelRequested();
                    }
                    case "toggle_vk_visibility" -> {
                        if (observer != null) observer.onToggleVkVisibilityRequested();
                    }
                    case "toast" -> {
                        if (observer != null) observer.onToastRequested(cmd.optString("message", ""));
                    }
                    case "physical_pointer_lock" -> {
                        if (observer != null) {
                            observer.onPhysicalPointerLockChanged(
                                    cmd.optBoolean("locked", false),
                                    cmd.optInt("lockState", 0),
                                    cmd.optInt("userMode", 0),
                                    cmd.optBoolean("emitLockToast", false),
                                    cmd.optBoolean("emitUnlockToast", false));
                        }
                    }
                    case "host_cursor_capture" -> {
                        if (session != null) {
                            session.sendCursorCapture(cmd.optBoolean("embedCursor", false));
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void close() {
        mainHandler.removeCallbacks(tickRunnable);
        if (handle != 0) {
            nDestroy(handle);
            handle = 0;
        }
        session = null;
        observer = null;
    }

    private static native long nCreate();
    private static native void nDestroy(long handle);
    private static native String nUpdateMetrics(long handle, float density, float slop,
                                                int cw, int ch, int rw, int rh,
                                                int inL, int inT, int inR, int inB, int kbTop);
    private static native void nSetEnhancements(long handle, boolean longPressRight,
                                                boolean floatingKb, boolean persistentMod,
                                                boolean mouseFollows, boolean antiOcclusion);
    private static native void nSetPointerOptions(long handle, boolean invertWheel,
                                                  boolean fixedMousePointer, boolean fixedPicture);
    private static native void nSetVirtualMouseStyle(long handle, int style);
    private static native String nSyncRemoteCursor(long handle, float u, float v);
    private static native String nTriggerButtonClick(long handle, int button, float u, float v,
                                                     boolean useCurrentCursor, long nowMs);
    private static native void nSetHostCapabilities(long handle, String platform, boolean relMouse,
                                                    boolean preciseWheel, boolean nativeTouch,
                                                    boolean textInput, boolean winService,
                                                    boolean cursorCaptureControl);
    private static native String nSetUserMouseMode(long handle, int mode, long nowMs);
    private static native int nGetUserMouseMode(long handle);
    private static native int nGetSmartMouseLockState(long handle);
    private static native String nSetPhysicalMouseConnected(long handle, boolean connected, long nowMs);
    private static native void nSetGameMouseSpeedPercent(long handle, int percent);
    private static native String nOnRemoteCursorState(long handle, boolean visible, int renderMode,
                                                      int hiddenReason, boolean positionValid,
                                                      boolean positionUpdate, float x, float y,
                                                      int displayId, int selectedDisplay, long nowMs);
    private static native String nOnPhysicalMouseLockChanged(long handle, boolean actuallyLocked, long nowMs);
    private static native String nOnToggleMouseLockShortcut(long handle, long nowMs);
    private static native String nSetUiBlockingForMouseLock(long handle, boolean blocking, long nowMs);
    private static native String nOnVideoAreaTappedForMouseLock(long handle, long nowMs);
    private static native void nNotifyPendingDisplayChange(long handle);
    private static native String nOnRemoteVideoSize(long handle, int width, int height);
    private static native String nResetViewportZoom(long handle);
    private static native String nSetControlMode(long handle, int mode, long nowMs);
    private static native int nGetControlMode(long handle);
    private static native String nSetKeymappingEnabled(long handle, boolean enabled, long nowMs);
    private static native String nSetViewOnly(long handle, boolean viewOnly, long nowMs);
    private static native String nOnPauseOrBackground(long handle, long nowMs);
    private static native String nOnTouchEvent(long handle, int action, int changedId,
                                               float[] packedPoints, int count, long nowMs);
    private static native String nOnVirtualMouseMove(long handle, float dx, float dy);
    private static native String nOnVirtualMouseButton(long handle, int button, boolean down);
    private static native String nOnVirtualMouseScroll(long handle, float dy);
    private static native String nOnVirtualMouseHidden(long handle);
    private static native String nOnPhysicalMouse(long handle, int kind, int deviceId,
                                                  float a, float b, boolean flag);
    private static native String nOnPhysicalKeyAndroid(long handle, int deviceId, int keyCode,
                                                       boolean down, boolean repeat);
    private static native void nSetPhysicalKeySettings(long handle, boolean rCtrlWin,
                                                       boolean rAltEsc, boolean altCapsTab);
    private static native String nOnDeviceDisconnected(long handle, int deviceId);
    private static native String nSetKeyboardOcclusion(long handle, int topPx);
    private static native String nSetComboMode(long handle, boolean enabled);
    private static native String nGetKeyboardModifierState(long handle);
    private static native String nOnScreenKey(long handle, String keyName, boolean down,
                                              boolean lockGesture);
    private static native String nExecuteShortcut(long handle, String canonicalChord);
    private static native String nTriggerSystemAction(long handle, int kind);
    private static native String nLoadVkPlan(long handle, String planJson);
    private static native String nGetActiveVkPlanJson(long handle);
    private static native void nSetVkGlobalSettings(long handle, int opacity, float scale,
                                                    int camSens, boolean pinch, boolean vibrate);
    private static native String nOnVkTouch(long handle, int action, int widgetId, float x, float y,
                                            float dx, float dy, float wheelRadius, long nowMs);
    private static native String nGetVkRuntimeStatus(long handle, long nowMs);
    private static native void nSetAllVkWidgetsVisible(long handle, boolean visible);
    private static native void nCollapseAllVkFolders(long handle);
    private static native String nTick(long handle, long nowMs, long[] outNextWake);
    private static native String nGetStaticCatalogJson(String platform);
    private static native String nGetBuiltinVkPlanCatalogJson();
    private static native String nGetBuiltinVkPlanJson(String planId);
    private static native String nFormatChord(String canonicalChord, String platform);
    private static native String nComputeWheelGeometryJson(int rate, float scale, float density, int slotCountN);
    private static native String nComputeTableGeometryJson(int rate, float scale, float density, int slotCountN, int nonEmptyK);
    private static native int nCompute8WayDirectionMask(float dx, float dy, float outerRadiusPx, float deadzoneRatio);
    private static native String nAndroidKeyCodeToUiName(long handle, int androidCode);
    private static native String nMacroDraftCommand(long handle, String cmdJson);
    private static native String nFolderDraftCommand(long handle, String cmdJson);
}
