package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * M7 Android UU Session Root Coordinator assembling all 8 strict Z-layers:
 * - L1 + L2 + L8: {@link UuViewportCanvasView} (Video SurfaceView, Touch/Pen/Cursor, Virtual Mouse, Physical Mouse)
 * - L3 (+ L7 VK Modals): {@link UuVkOverlayAndEditors} (Gaming VKWidget Runtime, Plan Library, Canvas/Macro/Folder Editors)
 * - L4 (+ L7 Shortcut Modal): {@link UuKeyboardAndShortcutViews} (IME Bridge, 9/5-Col Shortcuts, Docked/Floating PC Keyboards)
 * - L5 + L6: {@link UuNavAndControlCenter} (40dp Snap Floating Ball, Heterogeneous 4-Item Bar, Control Center Drawer)
 * - L7: {@link UuFileTransferView}, 3-Step Landscape Onboarding Guide, Privacy Screen Banner, and Clipboard Auto-Sync Toast.
 */
@SuppressLint("ViewConstructor")
final class UuSessionRootView extends FrameLayout implements UuNativeEngine.Observer, AutoCloseable {

    interface HostCallbacks {
        void onRequestDisconnect();
        void onToggleRotateScreen();
        boolean isAutoRotateEnabled();
        void setAutoRotateEnabled(boolean enabled);
        void onSetOnboardingLandscapeLock(boolean lockLandscape);
        boolean isAudioMuted();
        void onToggleAudioMute();
        void onEnterPictureInPicture();
        void onToggleMicrophone();
        void onSelectDisplay(int index);
        void onSelectResolution(RemoteDisplayResolutions.Mode mode);
        default void onFollowScreen(boolean enabled) {}
        default void onSelectDisplayScale(int percent) {}
        default boolean isAutoKeyboardEnabled() { return false; }
        default void setAutoKeyboardEnabled(boolean enabled) {}
        void onChangeVideoSetting(int field, int value);
        void onRetryVideoSettings();
        void onTogglePrivacyScreen();
        boolean isClipboardSyncEnabled();
        void setClipboardSyncEnabled(boolean enabled);
        void onOpenManualClipboard();
        void onSyncSessionPrefsToHostDefaults(int controlMode, boolean nativeTouch,
                                              boolean virtualMouseVisible, int virtualMouseStyle,
                                              boolean invertWheel, int physicalMouseMode,
                                              int gameMouseSpeedPct);
        boolean isKeyboardMappingCustom();
        void onOpenKeyboardMapping();
        boolean onPreImeKeyEvent(KeyEvent event);
        void onPhysicalKeyPrefsChanged(boolean rightCtrlToWin, boolean altCapsToTab);
        void onPickPhotosAndVideos();
        void onPickAnyFile();
        void onSaveReceivedFile(File file);
        default void onOpenRemoteTerminal() {}
        void onToast(String message);
        void onViewportLayoutChanged();
        void onOverlayStateChanged();
    }

    private final NativeSession session;
    private final UuPrefs prefs;
    private final UuNativeEngine engine;
    private final HostCallbacks hostCallbacks;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final UuViewportCanvasView viewportCanvas;
    private final UuVkOverlayAndEditors vkLayer;
    private final UuKeyboardAndShortcutViews keyboardLayer;
    private final UuNavAndControlCenter navAndDrawer;
    private final LinearLayout privacyBanner;
    private final TextView privacyBannerText;
    private final TextView privacyBannerActionBtn;
    private final LinearLayout clipboardBanner;
    private final TextView clipboardBannerText;
    private final LinearLayout mouseResumePill;
    private final LinearLayout networkHudPill;
    private final TextView networkHudText;
    private final UuFileTransferView fileTransferLayer;
    private final FrameLayout onboardingOverlay;

    private final InputManager inputManager;
    private final InputManager.InputDeviceListener inputDeviceListener;
    private boolean physicalMouseConnected = false;
    private boolean physicalPointerLocked = false;
    private int smartMouseLockState = 0;

    private final Runnable hideClipboardBannerRunnable = this::hideClipboardBannerNow;

    private int remoteWidth = 1920;
    private int remoteHeight = 1080;
    private int safeInsetL = 0, safeInsetT = 0, safeInsetR = 0, safeInsetB = 0;
    private int systemImeHeightPx = 0;
    private boolean systemImeVisible = false;
    private boolean imeAnimating = false;
    private int keyboardPanelTopPx = 0;
    private int lastMetricsW = -1, lastMetricsH = -1, lastMetricsRW = -1, lastMetricsRH = -1;
    private int lastMetricsInL = -1, lastMetricsInT = -1, lastMetricsInR = -1, lastMetricsInB = -1;
    private int lastMetricsKbTop = -1;

    private String hostDisplayName = "";
    private String hostPlatform = "windows";
    private int selectedDisplayIndex = 0;
    private boolean remoteServiceAvailable = false;
    private boolean pictureInPicture = false;
    private boolean onboardingOpen = false;
    private int onboardingStep = 0;

    // Loop-preventing clipboard auto-sync tracker
    private String lastSyncedClipboard = "";

    UuSessionRootView(Context context, NativeSession session, String initialHostName,
                      String initialPlatform, HostCallbacks hostCallbacks) {
        super(context);
        this.session = session;
        this.prefs = new UuPrefs(context);
        this.hostCallbacks = hostCallbacks;
        this.hostDisplayName = initialHostName == null ? "" : initialHostName;
        this.hostPlatform = initialPlatform == null || initialPlatform.isEmpty() ? "windows" : initialPlatform;

        this.engine = new UuNativeEngine(this);
        this.engine.attachSession(session);

        setBackgroundColor(Color.BLACK);
        setClipChildren(true);

        // Layer 1 + Layer 2 + Layer 8: Video Surface, Multi-Touch/Pen, Cursor & Virtual Mouse
        viewportCanvas = new UuViewportCanvasView(
                context,
                session,
                engine,
                prefs,
                () -> {},
                this::onVirtualMouseClosedByUser);
        addView(viewportCanvas, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Layer 3 (+ L7 VK Modals): Gaming VKWidget Runtime & Editors
        vkLayer = new UuVkOverlayAndEditors(context, session, engine, prefs, new UuVkOverlayAndEditors.Callbacks() {
            @Override
            public void onToast(String message) {
                hostCallbacks.onToast(message);
            }

            @Override
            public void onActivePlanApplied() {
                syncControlModeAndKeymapping();
                navAndDrawer.applyAutoHideRuleOnModeChange();
                navAndDrawer.refreshIfOpen();
                syncLayerVisibility();
                hostCallbacks.onOverlayStateChanged();
            }

            @Override
            public void onModalStateChanged(boolean open) {
                syncLayerVisibility();
                hostCallbacks.onOverlayStateChanged();
            }
        });
        addView(vkLayer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Layer 4 (+ L7 Shortcut Editor Modal): 3-Tab Keyboard & Shortcut System
        keyboardLayer = new UuKeyboardAndShortcutViews(
                context,
                session,
                engine,
                prefs,
                new UuKeyboardAndShortcutViews.Callbacks() {
                    @Override
                    public void onKeyboardOcclusionChanged(int keyboardTopPx) {
                        keyboardPanelTopPx = Math.max(0, keyboardTopPx);
                        pushMetricsToEngine();
                    }

                    @Override
                    public void onPanelVisibilityChanged(boolean visible) {
                        syncLayerVisibility();
                        navAndDrawer.refreshIfOpen();
                        hostCallbacks.onOverlayStateChanged();
                    }

                    @Override
                    public void onModalStateChanged(boolean open) {
                        syncLayerVisibility();
                        hostCallbacks.onOverlayStateChanged();
                    }

                    @Override
                    public boolean onPreImeKeyEvent(KeyEvent event) {
                        return hostCallbacks.onPreImeKeyEvent(event);
                    }

                    @Override
                    public void onToast(String message) {
                        hostCallbacks.onToast(message);
                    }
                });
        keyboardLayer.setHostPlatform(this.hostPlatform);
        addView(keyboardLayer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Layer 5 + Layer 6: Snap Floating Ball, Heterogeneous 4-Item Bar & Control Center Drawer
        navAndDrawer = new UuNavAndControlCenter(context, session, engine, prefs, new UuNavAndControlCenter.Actions() {
            @Override
            public void onRequestDisconnect() {
                hostCallbacks.onRequestDisconnect();
            }

            @Override
            public void onToggleRotateScreen() {
                hostCallbacks.onToggleRotateScreen();
            }

            @Override
            public boolean isAutoRotateEnabled() {
                return hostCallbacks.isAutoRotateEnabled();
            }

            @Override
            public void setAutoRotateEnabled(boolean enabled) {
                hostCallbacks.setAutoRotateEnabled(enabled);
            }

            @Override
            public boolean isAudioMuted() {
                return hostCallbacks.isAudioMuted();
            }

            @Override
            public void onToggleAudioMute() {
                hostCallbacks.onToggleAudioMute();
            }

            @Override
            public boolean isViewOnly() {
                return session.isViewOnly();
            }

            @Override
            public void onToggleViewOnly() {
                setViewOnlyMode(!session.isViewOnly());
            }

            @Override
            public void onEnterPictureInPicture() {
                hostCallbacks.onEnterPictureInPicture();
            }

            @Override
            public void onToggleMicrophone() {
                hostCallbacks.onToggleMicrophone();
            }

            @Override
            public void onToggleKeyboardPanel() {
                keyboardLayer.togglePanel();
            }

            @Override
            public boolean isKeyboardPanelVisible() {
                return keyboardLayer.isPanelVisible();
            }

            @Override
            public void onToast(String message) {
                hostCallbacks.onToast(message);
            }

            @Override
            public void onControlModeUpdated() {
                syncControlModeAndKeymapping();
                syncPrefsToHostDefaults();
            }

            @Override
            public void onVirtualMouseToggled(boolean visible) {
                if (visible && keyboardLayer.isPanelVisible()) {
                    keyboardLayer.hidePanel();
                } else if (!visible) {
                    navAndDrawer.resetPeripheralRailButtonIndicators();
                }
                syncLayerVisibility();
                syncPrefsToHostDefaults();
                navAndDrawer.refreshIfOpen();
            }

            @Override
            public void onOpenVkPlanLibrary() {
                keyboardLayer.hidePanel();
                vkLayer.openPlanLibraryModal();
                syncLayerVisibility();
                hostCallbacks.onOverlayStateChanged();
            }

            @Override
            public void onOpenVkCanvasEditor() {
                keyboardLayer.hidePanel();
                vkLayer.openCanvasEditorForActivePlan();
                syncLayerVisibility();
                hostCallbacks.onOverlayStateChanged();
            }

            @Override
            public void onSelectDisplay(int index) {
                engine.notifyPendingDisplayChange();
                hostCallbacks.onSelectDisplay(index);
            }

            @Override
            public void onSelectResolution(RemoteDisplayResolutions.Mode mode) {
                engine.notifyPendingDisplayChange();
                hostCallbacks.onSelectResolution(mode);
            }

            @Override
            public void onFollowScreen(boolean enabled) {
                engine.notifyPendingDisplayChange();
                hostCallbacks.onFollowScreen(enabled);
            }

            @Override
            public void onSelectDisplayScale(int percent) {
                engine.notifyPendingDisplayChange();
                hostCallbacks.onSelectDisplayScale(percent);
            }

            @Override
            public boolean isAutoKeyboardEnabled() {
                return hostCallbacks.isAutoKeyboardEnabled();
            }

            @Override
            public void setAutoKeyboardEnabled(boolean enabled) {
                hostCallbacks.setAutoKeyboardEnabled(enabled);
                syncLayerVisibility();
            }

            @Override
            public void onChangeVideoSetting(int field, int value) {
                hostCallbacks.onChangeVideoSetting(field, value);
            }

            @Override
            public void onRetryVideoSettings() {
                hostCallbacks.onRetryVideoSettings();
            }

            @Override
            public void onTogglePrivacyScreen() {
                hostCallbacks.onTogglePrivacyScreen();
            }

            @Override
            public boolean isClipboardSyncEnabled() {
                return hostCallbacks.isClipboardSyncEnabled();
            }

            @Override
            public void setClipboardSyncEnabled(boolean enabled) {
                hostCallbacks.setClipboardSyncEnabled(enabled);
            }

            @Override
            public void onOpenManualClipboard() {
                hostCallbacks.onOpenManualClipboard();
            }

            @Override
            public void onOpenFileTransferPage() {
                keyboardLayer.hidePanel();
                fileTransferLayer.openPage();
                syncLayerVisibility();
                hostCallbacks.onOverlayStateChanged();
            }

            @Override
            public void onOpenRemoteTerminal() {
                keyboardLayer.hidePanel();
                hostCallbacks.onOpenRemoteTerminal();
            }

            @Override
            public void onOpenOnboardingGuide() {
                openOnboardingGuide();
            }

            @Override
            public void onEnhancementsUpdated() {
                syncEnhancementsToEngine();
                keyboardLayer.refreshPresentation();
                syncLayerVisibility();
                updateNetworkHudVisibility();
            }

            @Override
            public void onVkSettingsUpdated() {
                vkLayer.syncGlobalVkSettingsToEngine();
                vkLayer.refreshRuntimeOverlay();
            }

            @Override
            public void onPhysicalKeySettingsUpdated() {
                syncPhysicalKeySettingsToEngine();
            }

            @Override
            public boolean isKeyboardMappingCustom() {
                return hostCallbacks.isKeyboardMappingCustom();
            }

            @Override
            public void onOpenKeyboardMapping() {
                hostCallbacks.onOpenKeyboardMapping();
            }

            @Override
            public boolean isPhysicalMouseConnected() {
                return physicalMouseConnected;
            }

            @Override
            public boolean isPhysicalPointerLocked() {
                return physicalPointerLocked;
            }

            @Override
            public int getSmartMouseLockState() {
                return smartMouseLockState;
            }

            @Override
            public void onSelectPhysicalMouseMode(int mode) {
                engine.setUserMouseMode(mode);
                syncPrefsToHostDefaults();
                navAndDrawer.refreshIfOpen();
            }

            @Override
            public void onGameMouseSpeedChanged(int percent) {
                engine.setGameMouseSpeedPercent(percent);
                syncPrefsToHostDefaults();
            }

            @Override
            public void onControlCenterVisibilityChanged(boolean open) {
                syncLayerVisibility();
            }
        });
        addView(navAndDrawer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Top Privacy Screen Status Banner
        privacyBanner = new LinearLayout(context);
        privacyBanner.setOrientation(LinearLayout.HORIZONTAL);
        privacyBanner.setGravity(Gravity.CENTER_VERTICAL);
        privacyBanner.setPadding(UuTheme.dp(context, 12), UuTheme.dp(context, 7),
                UuTheme.dp(context, 10), UuTheme.dp(context, 7));
        privacyBanner.setBackground(LiquidGlass.glassShell(context, 999, 0.84f, 0.72f, LiquidGlass.ACCENT_AMBER));
        privacyBanner.setElevation(UuTheme.dpF(context, 11));
        privacyBanner.setVisibility(GONE);

        ImageView privIcon = new ImageView(context);
        privIcon.setImageDrawable(UuTheme.icon(context, R.drawable.uu_ic_safety, LiquidGlass.ACCENT_AMBER));
        privacyBanner.addView(privIcon, new LinearLayout.LayoutParams(UuTheme.dp(context, 16), UuTheme.dp(context, 16)));

        privacyBannerText = UuTheme.label(context, L10n.tr("被控端隐私屏已开启"), 12f, UuTheme.TEXT_PRIMARY_DARK, true);
        LiquidGlass.applyGlassTextShadow(context, privacyBannerText);
        privacyBannerText.setPadding(UuTheme.dp(context, 7), 0, UuTheme.dp(context, 10), 0);
        privacyBanner.addView(privacyBannerText);

        privacyBannerActionBtn = LiquidGlass.primaryButton(context, L10n.tr("退出隐私屏"), true, () -> hostCallbacks.onTogglePrivacyScreen());
        privacyBannerActionBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f);
        privacyBannerActionBtn.setMinHeight(UuTheme.dp(context, 26));
        privacyBannerActionBtn.setPadding(UuTheme.dp(context, 10), UuTheme.dp(context, 3),
                UuTheme.dp(context, 10), UuTheme.dp(context, 3));
        privacyBanner.addView(privacyBannerActionBtn);

        LayoutParams pbLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        pbLp.topMargin = UuTheme.dp(context, 10);
        addView(privacyBanner, pbLp);

        // Top Clipboard Auto-Sync Toast Banner with "不再提示"
        clipboardBanner = new LinearLayout(context);
        clipboardBanner.setOrientation(LinearLayout.HORIZONTAL);
        clipboardBanner.setGravity(Gravity.CENTER_VERTICAL);
        clipboardBanner.setPadding(UuTheme.dp(context, 12), UuTheme.dp(context, 7),
                UuTheme.dp(context, 10), UuTheme.dp(context, 7));
        clipboardBanner.setBackground(LiquidGlass.glassShell(context, 999, 0.82f, 0.68f, LiquidGlass.ACCENT_BLUE));
        clipboardBanner.setElevation(UuTheme.dpF(context, 12));
        clipboardBanner.setVisibility(GONE);

        ImageView clipIcon = new ImageView(context);
        clipIcon.setImageDrawable(UuTheme.icon(context, R.drawable.uu_ic_clipboard, LiquidGlass.ACCENT_BLUE));
        clipboardBanner.addView(clipIcon, new LinearLayout.LayoutParams(UuTheme.dp(context, 15), UuTheme.dp(context, 15)));

        clipboardBannerText = UuTheme.label(context, L10n.tr("已自动同步电脑剪贴板内容到本机"), 12f, UuTheme.TEXT_PRIMARY_DARK, false);
        LiquidGlass.applyGlassTextShadow(context, clipboardBannerText);
        clipboardBannerText.setPadding(UuTheme.dp(context, 7), 0, UuTheme.dp(context, 10), 0);
        clipboardBanner.addView(clipboardBannerText);

        TextView suppressBtn = UuTheme.label(context, L10n.tr("不再提示"), 11.5f, LiquidGlass.ACCENT_BLUE, true);
        suppressBtn.setPadding(UuTheme.dp(context, 6), UuTheme.dp(context, 2),
                UuTheme.dp(context, 6), UuTheme.dp(context, 2));
        suppressBtn.setOnClickListener(v -> {
            prefs.setSuppressClipboardToast(true);
            mainHandler.removeCallbacks(hideClipboardBannerRunnable);
            clipboardBanner.setVisibility(GONE);
        });
        clipboardBanner.addView(suppressBtn);

        LayoutParams cbLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cbLp.topMargin = UuTheme.dp(context, 48);
        addView(clipboardBanner, cbLp);

        // Top Amber Smart Mouse Resume Pill (visible when physical mouse lock is suspended)
        mouseResumePill = new LinearLayout(context);
        mouseResumePill.setOrientation(LinearLayout.HORIZONTAL);
        mouseResumePill.setGravity(Gravity.CENTER_VERTICAL);
        mouseResumePill.setPadding(UuTheme.dp(context, 12), UuTheme.dp(context, 7),
                UuTheme.dp(context, 12), UuTheme.dp(context, 7));
        mouseResumePill.setBackground(LiquidGlass.glassShell(context, 999, 0.86f, 0.72f, LiquidGlass.ACCENT_AMBER));
        mouseResumePill.setElevation(UuTheme.dpF(context, 11));
        mouseResumePill.setVisibility(GONE);
        View resumeDot = LiquidGlass.semanticDot(context, LiquidGlass.ACCENT_AMBER);
        LinearLayout.LayoutParams rdLp = new LinearLayout.LayoutParams(UuTheme.dp(context, 8), UuTheme.dp(context, 8));
        rdLp.rightMargin = UuTheme.dp(context, 7);
        mouseResumePill.addView(resumeDot, rdLp);
        TextView resumeTv = UuTheme.label(context, L10n.tr("鼠标已解锁 · 点击画面恢复游戏鼠标"), 12f, UuTheme.TEXT_PRIMARY_DARK, true);
        LiquidGlass.applyGlassTextShadow(context, resumeTv);
        mouseResumePill.addView(resumeTv);
        mouseResumePill.setOnClickListener(v -> engine.onVideoAreaTappedForMouseLock());
        LayoutParams mrLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        mrLp.topMargin = UuTheme.dp(context, 10);
        addView(mouseResumePill, mrLp);

        // Top-Left Persistent Network Status HUD Pill
        networkHudPill = new LinearLayout(context);
        networkHudPill.setOrientation(LinearLayout.HORIZONTAL);
        networkHudPill.setGravity(Gravity.CENTER_VERTICAL);
        networkHudPill.setPadding(UuTheme.dp(context, 10), UuTheme.dp(context, 5),
                UuTheme.dp(context, 11), UuTheme.dp(context, 5));
        networkHudPill.setBackground(LiquidGlass.opticalOrb(context, LiquidGlass.R_SM, LiquidGlass.ACCENT_EMERALD, 0.14f));
        networkHudPill.setElevation(UuTheme.dpF(context, 6));
        networkHudPill.setVisibility(GONE);
        View hudDot = LiquidGlass.semanticDot(context, LiquidGlass.ACCENT_EMERALD);
        LinearLayout.LayoutParams hdLp = new LinearLayout.LayoutParams(UuTheme.dp(context, 9), UuTheme.dp(context, 9));
        hdLp.rightMargin = UuTheme.dp(context, 6);
        networkHudPill.addView(hudDot, hdLp);
        networkHudText = UuTheme.label(context, "-- ms · -- FPS", 11f, UuTheme.TEXT_PRIMARY_DARK, true);
        LiquidGlass.applyMono(networkHudText, 11f, true);
        LiquidGlass.applyGlassTextShadow(context, networkHudText);
        networkHudPill.addView(networkHudText);
        LayoutParams nhLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.LEFT);
        nhLp.leftMargin = UuTheme.dp(context, 10);
        nhLp.topMargin = UuTheme.dp(context, 10);
        addView(networkHudPill, nhLp);

        // Layer 7A: Full-Screen File Transfer & Remote PC Directory Browser
        fileTransferLayer = new UuFileTransferView(context, session, new UuFileTransferView.HostActions() {
            @Override
            public void onPickPhotosAndVideos() {
                hostCallbacks.onPickPhotosAndVideos();
            }

            @Override
            public void onPickAnyFile() {
                hostCallbacks.onPickAnyFile();
            }

            @Override
            public void onSaveReceivedFile(File file) {
                hostCallbacks.onSaveReceivedFile(file);
            }

            @Override
            public void onToast(String message) {
                hostCallbacks.onToast(message);
            }

            @Override
            public void onPageStateChanged(boolean open) {
                syncLayerVisibility();
                hostCallbacks.onOverlayStateChanged();
            }
        });
        fileTransferLayer.setHostDisplayName(this.hostDisplayName);
        addView(fileTransferLayer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Layer 7B: 3-Step Landscape Onboarding Guide Overlay
        onboardingOverlay = new FrameLayout(context);
        onboardingOverlay.setBackgroundColor(0xD9101116);
        onboardingOverlay.setElevation(UuTheme.dpF(context, 22));
        onboardingOverlay.setClickable(true);
        onboardingOverlay.setVisibility(GONE);
        addView(onboardingOverlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Detect connected physical mouse/trackpad and watch attach/detach events
        inputManager = context.getSystemService(InputManager.class);
        inputDeviceListener = new InputManager.InputDeviceListener() {
            @Override public void onInputDeviceAdded(int deviceId) { refreshPhysicalMousePresence(); }
            @Override public void onInputDeviceRemoved(int deviceId) { refreshPhysicalMousePresence(); }
            @Override public void onInputDeviceChanged(int deviceId) { refreshPhysicalMousePresence(); }
        };
        if (inputManager != null) {
            inputManager.registerInputDeviceListener(inputDeviceListener, mainHandler);
        }
        physicalMouseConnected = detectPhysicalMouseConnected();
        if (physicalMouseConnected && prefs.virtualMouseVisible()) {
            prefs.setVirtualMouseVisible(false);
        }

        // Push initial configuration to C++ engine
        syncEnhancementsToEngine();
        syncPhysicalKeySettingsToEngine();
        syncHostCapabilitiesToEngine();
        engine.setPhysicalMouseConnected(physicalMouseConnected);
        vkLayer.reloadActivePlanIntoEngine();
        syncControlModeAndKeymapping();
        viewportCanvas.setCursor(session.cursorShape, session.cursorBitmap);
        syncLayerVisibility();
        updateNetworkHudVisibility();

        // Auto-open 3-Step Landscape Onboarding Guide on first-ever session
        if (!prefs.onboardingSeen()) {
            post(() -> {
                if (!pictureInPicture && isAttachedToWindow()) {
                    openOnboardingGuide();
                }
            });
        }
    }

    // =========================================================================
    // C++ Engine Configuration & Observer Callbacks
    // =========================================================================
    private boolean detectPhysicalMouseConnected() {
        if (inputManager == null) return false;
        for (int id : inputManager.getInputDeviceIds()) {
            InputDevice dev = inputManager.getInputDevice(id);
            if (dev == null || dev.isVirtual()) continue;
            int src = dev.getSources();
            boolean isMouse = (src & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                    || (src & InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD
                    || (android.os.Build.VERSION.SDK_INT >= 26
                        && (src & InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE);
            if (isMouse) return true;
        }
        return false;
    }

    private void refreshPhysicalMousePresence() {
        boolean next = detectPhysicalMouseConnected();
        if (next == physicalMouseConnected) return;
        physicalMouseConnected = next;
        if (next && prefs.virtualMouseVisible()) {
            prefs.setVirtualMouseVisible(false);
            viewportCanvas.setVirtualMouseVisible(false);
            navAndDrawer.resetPeripheralRailButtonIndicators();
        }
        engine.setPhysicalMouseConnected(next);
        syncLayerVisibility();
        navAndDrawer.refreshIfOpen();
    }

    private void updateMouseResumePillVisibility() {
        boolean show = !pictureInPicture
                && physicalMouseConnected
                && smartMouseLockState == 3
                && !hasBlockingOverlayOpen()
                && !keyboardLayer.isPanelVisible();
        mouseResumePill.setVisibility(show ? VISIBLE : GONE);
    }

    private void syncPrefsToHostDefaults() {
        int baseMode = prefs.baseControlMode();
        int controlMode = prefs.keymappingEnabled() ? 2
                : (baseMode == UuNativeEngine.MODE_NORMAL_POINTER ? 1 : 0);
        boolean nativeTouch = (controlMode == 0 && baseMode == UuNativeEngine.MODE_RAW_MULTI_TOUCH);
        hostCallbacks.onSyncSessionPrefsToHostDefaults(
                controlMode,
                nativeTouch,
                prefs.virtualMouseVisible(),
                prefs.virtualMouseStyle(),
                prefs.invertWheel(),
                prefs.physicalMouseMode(),
                prefs.gameMouseSpeedPercent());
    }

    private void syncEnhancementsToEngine() {
        int vmStyle = prefs.virtualMouseStyle();
        engine.setEnhancements(
                prefs.longPressRightClick(),
                prefs.floatingPcKeyboard(),
                prefs.persistentModifierLock(),
                false,
                prefs.adaptiveAntiOcclusion());
        engine.setPointerOptions(
                prefs.invertWheel(),
                vmStyle == 1,
                false);
        engine.setVirtualMouseStyle(vmStyle);
        engine.setGameMouseSpeedPercent(prefs.gameMouseSpeedPercent());
        engine.setUserMouseMode(prefs.physicalMouseMode());
        syncPrefsToHostDefaults();
    }

    private void syncPhysicalKeySettingsToEngine() {
        engine.setPhysicalKeySettings(
                prefs.rightCtrlToWin(),
                prefs.rightAltToEsc(),
                prefs.leftAltCapsToTab());
        hostCallbacks.onPhysicalKeyPrefsChanged(prefs.rightCtrlToWin(), prefs.leftAltCapsToTab());
    }

    private void syncHostCapabilitiesToEngine() {
        engine.setHostCapabilities(
                hostPlatform,
                session.supportsRelativeMouse(),
                session.supportsPreciseWheel(),
                session.supportsNativeTouch(),
                session.supportsTextInput(),
                remoteServiceAvailable,
                session.supportsCursorCaptureControl());
    }

    boolean isKeymappingActive() {
        return !session.isViewOnly() && prefs.keymappingEnabled();
    }

    boolean hasPhysicalMouseConnected() {
        return physicalMouseConnected;
    }

    private void syncLayerVisibility() {
        if (pictureInPicture) return;
        boolean fullModalOpen = onboardingOpen
                || fileTransferLayer.isPageOpen()
                || vkLayer.isModalOpen()
                || keyboardLayer.isModalEditorOpen();
        boolean kbDockedOpen = keyboardLayer.isPanelVisible() && !keyboardLayer.isFloatingPcKeyboardShowing();
        boolean hideNavAndBall = fullModalOpen || kbDockedOpen;
        navAndDrawer.setVisibility(hideNavAndBall ? GONE : VISIBLE);
        if (hideNavAndBall) {
            navAndDrawer.releasePeripheralRailButtons();
            if (navAndDrawer.isControlCenterOpen()) {
                navAndDrawer.closeControlCenter();
            }
        } else {
            navAndDrawer.syncRightPeripheralRail();
        }
        boolean allowVm = prefs.virtualMouseVisible() && !session.isViewOnly()
                && !fullModalOpen && !keyboardLayer.isPanelVisible();
        viewportCanvas.setVirtualMouseVisible(allowVm);
        boolean allowVkRuntime = prefs.keymappingEnabled() && !session.isViewOnly()
                && !fullModalOpen && !kbDockedOpen;
        vkLayer.setRuntimeKeymappingActive(allowVkRuntime);
        boolean uiBlockingMouseLock = fullModalOpen
                || keyboardLayer.isPanelVisible()
                || navAndDrawer.isControlCenterOpen();
        engine.setUiBlockingForMouseLock(uiBlockingMouseLock);
        updateMouseResumePillVisibility();
        session.autoKeyboard = hostCallbacks.isAutoKeyboardEnabled()
                && !session.isViewOnly()
                && !fullModalOpen
                && !keyboardLayer.isPanelVisible()
                && !allowVkRuntime;
        if (!session.autoKeyboard) {
            session.cancelTextFocus();
        }
        updateNetworkHudVisibility();
    }

    void showKeyboardForTextField() {
        if (pictureInPicture || session.isViewOnly() || hasBlockingOverlayOpen()
                || isKeymappingActive() || keyboardLayer.isPanelVisible()) {
            return;
        }
        keyboardLayer.showPanel(0);
    }

    private void updateNetworkHudVisibility() {
        boolean fullModalOpen = onboardingOpen
                || fileTransferLayer.isPageOpen()
                || vkLayer.isModalOpen()
                || keyboardLayer.isModalEditorOpen();
        boolean show = !pictureInPicture && !fullModalOpen && prefs.showNetworkHud();
        networkHudPill.setVisibility(show ? VISIBLE : GONE);
    }

    private void syncControlModeAndKeymapping() {
        boolean vo = session.isViewOnly();
        engine.setViewOnly(vo);
        if (vo) {
            vkLayer.setRuntimeKeymappingActive(false);
            keyboardLayer.hidePanel();
            syncLayerVisibility();
            return;
        }
        int baseMode = prefs.baseControlMode();
        if (baseMode == UuNativeEngine.MODE_RAW_MULTI_TOUCH && !session.supportsNativeTouch()) {
            baseMode = UuNativeEngine.MODE_NORMAL_TOUCH;
            prefs.setBaseControlMode(baseMode);
        }
        boolean km = prefs.keymappingEnabled();
        if (km && baseMode == UuNativeEngine.MODE_RAW_MULTI_TOUCH) {
            baseMode = UuNativeEngine.MODE_NORMAL_TOUCH;
            prefs.setBaseControlMode(baseMode);
        }
        engine.setControlMode(baseMode);
        engine.setKeymappingEnabled(km);
        vkLayer.setRuntimeKeymappingActive(km);
        syncLayerVisibility();
    }

    private void setViewOnlyMode(boolean viewOnly) {
        session.setViewOnly(viewOnly);
        syncControlModeAndKeymapping();
        onPrivacyChanged();
        navAndDrawer.refreshIfOpen();
        hostCallbacks.onOverlayStateChanged();
    }

    void showViewOnlyNotice() {
        showClipboardSyncBanner(L10n.tr("当前处于仅观看模式"));
    }

    private void pushMetricsToEngine() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float density = getResources().getDisplayMetrics().density;
        float slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        int effectiveKbTop = 0;
        if (keyboardLayer.isPanelVisible()) {
            effectiveKbTop = keyboardPanelTopPx;
        } else if (systemImeVisible && systemImeHeightPx > 0 && !imeAnimating) {
            effectiveKbTop = Math.max(0, h - systemImeHeightPx);
        }
        int inL = safeInsetL, inT = safeInsetT, inR = safeInsetR, inB = safeInsetB;
        if (inL == 0 && inT == 0 && inR == 0 && inB == 0 && android.os.Build.VERSION.SDK_INT >= 28) {
            android.view.WindowInsets wi = getRootWindowInsets();
            android.view.DisplayCutout cutout = wi != null ? wi.getDisplayCutout() : null;
            if (cutout != null) {
                int[] loc = new int[2];
                getLocationInWindow(loc);
                View rootDecor = getRootView();
                int winW = rootDecor != null && rootDecor.getWidth() > 0 ? rootDecor.getWidth() : (loc[0] + w);
                int winH = rootDecor != null && rootDecor.getHeight() > 0 ? rootDecor.getHeight() : (loc[1] + h);
                inL = Math.max(0, cutout.getSafeInsetLeft() - loc[0]);
                inT = Math.max(0, cutout.getSafeInsetTop() - loc[1]);
                inR = Math.max(0, cutout.getSafeInsetRight() - Math.max(0, winW - (loc[0] + w)));
                inB = Math.max(0, cutout.getSafeInsetBottom() - Math.max(0, winH - (loc[1] + h)));
            }
        }
        if (w == lastMetricsW && h == lastMetricsH
                && remoteWidth == lastMetricsRW && remoteHeight == lastMetricsRH
                && inL == lastMetricsInL && inT == lastMetricsInT
                && inR == lastMetricsInR && inB == lastMetricsInB
                && effectiveKbTop == lastMetricsKbTop) {
            return;
        }
        lastMetricsW = w;
        lastMetricsH = h;
        lastMetricsRW = remoteWidth;
        lastMetricsRH = remoteHeight;
        lastMetricsInL = inL;
        lastMetricsInT = inT;
        lastMetricsInR = inR;
        lastMetricsInB = inB;
        lastMetricsKbTop = effectiveKbTop;
        engine.updateMetrics(density, slop, w, h, remoteWidth, remoteHeight, inL, inT, inR, inB, effectiveKbTop);
    }

    /** Delivers exact per-side DisplayCutout/system-bar insets to every full-bleed session layer. */
    void onSystemSafeInsets(int left, int top, int right, int bottom) {
        if (safeInsetL == left && safeInsetT == top && safeInsetR == right && safeInsetB == bottom) {
            return;
        }
        safeInsetL = left;
        safeInsetT = top;
        safeInsetR = right;
        safeInsetB = bottom;

        Context ctx = getContext();
        // Position top HUD pills/banners gracefully clear of cutout/status bar
        LayoutParams nhLp = (LayoutParams) networkHudPill.getLayoutParams();
        if (nhLp != null) {
            nhLp.leftMargin = Math.max(UuTheme.dp(ctx, 12), safeInsetL + UuTheme.dp(ctx, 6));
            nhLp.topMargin = Math.max(UuTheme.dp(ctx, 10), safeInsetT + UuTheme.dp(ctx, 4));
            networkHudPill.setLayoutParams(nhLp);
        }
        LayoutParams pbLp = (LayoutParams) privacyBanner.getLayoutParams();
        if (pbLp != null) {
            pbLp.topMargin = Math.max(UuTheme.dp(ctx, 10), safeInsetT + UuTheme.dp(ctx, 4));
            privacyBanner.setLayoutParams(pbLp);
        }
        LayoutParams cbLp = (LayoutParams) clipboardBanner.getLayoutParams();
        if (cbLp != null) {
            cbLp.topMargin = Math.max(UuTheme.dp(ctx, 48), safeInsetT + UuTheme.dp(ctx, 44));
            clipboardBanner.setLayoutParams(cbLp);
        }
        LayoutParams mrLp = (LayoutParams) mouseResumePill.getLayoutParams();
        if (mrLp != null) {
            mrLp.topMargin = Math.max(UuTheme.dp(ctx, 10), safeInsetT + UuTheme.dp(ctx, 4));
            mouseResumePill.setLayoutParams(mrLp);
        }

        navAndDrawer.setSafeInsets(left, top, right, bottom);
        fileTransferLayer.setSafeInsets(left, top, right, bottom);
        vkLayer.setSafeInsets(left, top, right, bottom);
        keyboardLayer.setSafeInsets(left, top, right, bottom);
        onboardingOverlay.setPadding(
                Math.max(UuTheme.dp(ctx, 14), left),
                Math.max(UuTheme.dp(ctx, 10), top),
                Math.max(UuTheme.dp(ctx, 14), right),
                Math.max(UuTheme.dp(ctx, 10), bottom));
        pushMetricsToEngine();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        pushMetricsToEngine();
        post(() -> {
            pushMetricsToEngine();
            hostCallbacks.onViewportLayoutChanged();
        });
    }

    @Override
    public void onViewportChanged(float scale, float tx, float ty, float frameLeft, float frameTop,
                                  float frameWidth, float frameHeight, float cursorU, float cursorV,
                                  float cursorX, float cursorY, boolean cursorVisible) {
        viewportCanvas.applyViewport(frameLeft, frameTop, frameWidth, frameHeight, cursorX, cursorY, cursorVisible);
        vkLayer.refreshRuntimeOverlay();
        hostCallbacks.onViewportLayoutChanged();
    }

    @Override
    public void onHapticRequested() {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    @Override
    public void onToggleKeyboardPanelRequested() {
        keyboardLayer.togglePanel();
    }

    @Override
    public void onToggleVkVisibilityRequested() {
        vkLayer.refreshRuntimeOverlay();
    }

    @Override
    public void onToastRequested(String message) {
        if (message != null && !message.isEmpty()) {
            hostCallbacks.onToast(message);
        }
    }

    @Override
    public void onPhysicalPointerLockChanged(boolean locked, int lockState, int userMode,
                                             boolean emitLockToast, boolean emitUnlockToast) {
        physicalPointerLocked = locked;
        smartMouseLockState = lockState;
        if (prefs.physicalMouseMode() != userMode) {
            prefs.setPhysicalMouseMode(userMode);
            syncPrefsToHostDefaults();
        }
        viewportCanvas.setPhysicalPointerLock(locked);
        updateMouseResumePillVisibility();
        navAndDrawer.refreshIfOpen();
        if (emitLockToast) {
            hostCallbacks.onToast(L10n.tr("游戏鼠标已锁定 · 按 Ctrl+Alt+Enter 解锁"));
        } else if (emitUnlockToast && lockState == 3) {
            hostCallbacks.onToast(L10n.tr("鼠标已解锁 · 点击画面恢复游戏鼠标"));
        }
    }

    // =========================================================================
    // MainActivity Event & Lifecycle Forwarding
    // =========================================================================
    void onHostInfoChanged(String displayName, String platform, JSONArray displays,
                           int selectedDisplay, boolean serviceAvailable) {
        if (displayName != null && !displayName.isEmpty()) {
            this.hostDisplayName = displayName;
        }
        if (platform != null && !platform.isEmpty()) {
            this.hostPlatform = platform;
        }
        this.selectedDisplayIndex = Math.max(0, selectedDisplay);
        this.remoteServiceAvailable = serviceAvailable;
        syncHostCapabilitiesToEngine();
        syncControlModeAndKeymapping();
        keyboardLayer.setHostPlatform(this.hostPlatform);
        navAndDrawer.updateHostInfo(this.hostDisplayName, this.hostPlatform, displays, selectedDisplay);
        fileTransferLayer.setHostDisplayName(this.hostDisplayName);
    }

    void onRemoteServiceStatusChanged(boolean serviceAvailable) {
        this.remoteServiceAvailable = serviceAvailable;
        syncHostCapabilitiesToEngine();
    }

    void onRemoteVideoSize(int width, int height) {
        if (width <= 0 || height <= 0) return;
        this.remoteWidth = width;
        this.remoteHeight = height;
        viewportCanvas.setRemoteVideoSize(width, height);
        engine.onRemoteVideoSize(width, height);
        pushMetricsToEngine();
    }

    void onCursorChanged(int shape, RemoteCursorBitmap bitmap, boolean positionUpdate,
                         int cursorDisplay, float cursorX, float cursorY) {
        viewportCanvas.setCursor(shape, bitmap);
        if (positionUpdate) {
            boolean valid = cursorDisplay == selectedDisplayIndex && cursorX >= 0f && cursorY >= 0f;
            viewportCanvas.setHostCursor(valid, cursorX, cursorY);
        }
        engine.onRemoteCursorState(
                session.cursorVisible,
                session.cursorRenderMode,
                session.cursorHiddenReason,
                session.cursorPositionValid,
                positionUpdate,
                session.cursorRawX,
                session.cursorRawY,
                session.cursorStateDisplay,
                selectedDisplayIndex);
    }

    void onFilesChanged() {
        fileTransferLayer.onFilesChanged();
    }

    void onKeyboardMappingChanged() {
        navAndDrawer.refreshIfOpen();
    }

    void onToggleMouseLockShortcut() {
        if (!physicalMouseConnected) return;
        engine.onToggleMouseLockShortcut();
    }

    void handleHardwareRightButtonBack(int deviceId, boolean down) {
        viewportCanvas.handleHardwareRightButtonBack(deviceId, down);
    }

    boolean capturePhysicalKeyInEditorIfOpen(KeyEvent event) {
        return !pictureInPicture && keyboardLayer.capturePhysicalKeyInEditorIfOpen(event);
    }

    boolean prepareRemoteKeyForImeProxy() {
        return keyboardLayer.prepareRemoteKeyForImeProxy();
    }

    boolean isRightAltToEscEnabled() {
        return prefs.rightAltToEsc();
    }

    void onVideoSettingsChanged(RemoteVideoSettings settings) {
        if (settings != null) {
            viewportCanvas.setStreamFrameRate(settings.selection.frameRate);
        }
        navAndDrawer.updateVideoSettings(settings);
    }

    void onDisplayResolutionsChanged(RemoteDisplayResolutions resolutions, int selectedDisplay) {
        navAndDrawer.updateDisplayResolutions(resolutions, selectedDisplay);
    }

    void onNetworkStatistics(RemoteNetworkStatistics.Snapshot snapshot) {
        navAndDrawer.updateNetworkStatistics(snapshot);
        if (snapshot != null) {
            networkHudText.setText(RemoteNetworkStatistics.latency(snapshot.rtt) + " · " + snapshot.fps + " FPS");
        }
    }

    void onMicrophoneChanged() {
        navAndDrawer.onMicrophoneStateChanged();
    }

    void onPrivacyChanged() {
        RemotePrivacyScreen ps = session.privacyScreen;
        boolean showBanner = !pictureInPicture && (ps.active() || ps.pending);
        if (!showBanner) {
            if (privacyBanner.getVisibility() != GONE) {
                privacyBanner.setVisibility(GONE);
            }
        } else {
            String nextText = L10n.tr(ps.pending ? "正在切换隐私屏状态…" : "被控端隐私屏保护中");
            if (!nextText.contentEquals(privacyBannerText.getText())) {
                privacyBannerText.setText(nextText);
            }
            int nextActionVis = (ps.active() && !ps.pending && !session.isViewOnly()) ? VISIBLE : GONE;
            if (privacyBannerActionBtn.getVisibility() != nextActionVis) {
                privacyBannerActionBtn.setVisibility(nextActionVis);
            }
            if (privacyBanner.getVisibility() != VISIBLE) {
                privacyBanner.setVisibility(VISIBLE);
            }
        }
        navAndDrawer.onPrivacyStateChanged(ps);
    }

    void onClipboardSyncChanged() {
        navAndDrawer.refreshIfOpen();
    }

    void onRemoteClipboard(String text) {
        if (text == null || text.isEmpty() || session.isViewOnly()) return;
        if (!hostCallbacks.isClipboardSyncEnabled()) return;
        if (text.equals(lastSyncedClipboard)) return;
        lastSyncedClipboard = text;
        if (!prefs.suppressClipboardToast() && !pictureInPicture) {
            showClipboardSyncBanner(L10n.tr("已自动同步电脑剪贴板内容到本机"));
        }
    }

    private void hideClipboardBannerNow() {
        clipboardBanner.setVisibility(GONE);
    }

    private void onVirtualMouseClosedByUser() {
        prefs.setVirtualMouseVisible(false);
        syncPrefsToHostDefaults();
        navAndDrawer.resetPeripheralRailButtonIndicators();
        navAndDrawer.refreshIfOpen();
    }

    private void showClipboardSyncBanner(String message) {
        clipboardBannerText.setText(message);
        clipboardBanner.setVisibility(VISIBLE);
        mainHandler.removeCallbacks(hideClipboardBannerRunnable);
        mainHandler.postDelayed(hideClipboardBannerRunnable, 3500L);
    }

    void onFileTransfer(String name, double progress, boolean sending, File received) {
        fileTransferLayer.onFileTransferUpdate(name, progress, sending, received);
    }

    void onRemoteFileBrowserEvent(JSONObject event) {
        fileTransferLayer.onRemoteFileBrowserEvent(event);
    }

    void setImeAnimating(boolean animating) {
        this.imeAnimating = animating;
        keyboardLayer.setImeAnimating(animating);
    }

    void onSystemImeAnimationProgress(int imeBottomPx) {
        keyboardLayer.onSystemImeAnimationProgress(Math.max(0, imeBottomPx));
    }

    void onSystemImeInsets(int imeHeightPx, boolean imeVisible) {
        this.systemImeHeightPx = Math.max(0, imeHeightPx);
        this.systemImeVisible = imeVisible;
        keyboardLayer.onSystemImeInsetsChanged(this.systemImeHeightPx, imeVisible);
        if (!imeAnimating) {
            pushMetricsToEngine();
        }
    }

    void onOrientationChanged(Configuration config) {
        boolean landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE;
        navAndDrawer.onOrientationChanged(landscape);
        keyboardLayer.onOrientationChanged(landscape);
        post(this::pushMetricsToEngine);
    }

    void setSessionGestureExclusion(boolean enabled) {
        viewportCanvas.setSessionGestureExclusion(enabled);
    }

    void setPictureInPicture(boolean pip) {
        if (this.pictureInPicture == pip) return;
        this.pictureInPicture = pip;
        if (pip) {
            onPauseOrFocusLost();
            keyboardLayer.hidePanel();
            navAndDrawer.releasePeripheralRailButtons();
            navAndDrawer.closeControlCenter();
            mainHandler.removeCallbacks(hideClipboardBannerRunnable);
            clipboardBanner.setVisibility(GONE);
        }
        viewportCanvas.setPictureInPicture(pip);
        vkLayer.setVisibility(pip ? GONE : VISIBLE);
        keyboardLayer.setVisibility(pip ? GONE : VISIBLE);
        navAndDrawer.setVisibility(pip ? GONE : VISIBLE);
        fileTransferLayer.setVisibility(pip ? GONE : (fileTransferLayer.isPageOpen() ? VISIBLE : GONE));
        onboardingOverlay.setVisibility(pip ? GONE : (onboardingOpen ? VISIBLE : GONE));
        if (!pip) syncLayerVisibility();
        else {
            networkHudPill.setVisibility(GONE);
            mouseResumePill.setVisibility(GONE);
        }
        onPrivacyChanged();
    }

    Rect pictureInPictureBounds() {
        return viewportCanvas.pictureInPictureBounds();
    }

    void capturePreview(Consumer<Bitmap> completion) {
        viewportCanvas.capturePreview(completion);
    }

    boolean hasBlockingOverlayOpen() {
        return onboardingOpen
                || fileTransferLayer.isPageOpen()
                || vkLayer.isModalOpen()
                || keyboardLayer.isModalEditorOpen()
                || navAndDrawer.isControlCenterOpen();
    }

    boolean isImeProxyFocused() {
        return keyboardLayer.isImeProxyFocused();
    }

    boolean isOnboardingLandscapeLocked() {
        return onboardingOpen;
    }

    boolean forwardGenericMotion(MotionEvent event) {
        if (pictureInPicture || hasBlockingOverlayOpen()) return false;
        return viewportCanvas.forwardGenericMotion(event);
    }

    boolean dispatchPhysicalKeyEvent(KeyEvent event, View currentFocus) {
        if (pictureInPicture) return false;

        // 1. Physical key capture inside Shortcut Editor Modal
        if (keyboardLayer.capturePhysicalKeyInEditorIfOpen(event)) {
            return true;
        }

        // 2. Yield to local text fields (e.g. Macro name, Plan import, Alias EditText) and blocking modals
        if (onboardingOpen || fileTransferLayer.isPageOpen() || vkLayer.isModalOpen()
                || navAndDrawer.isControlCenterOpen()) {
            return false;
        }
        if (currentFocus instanceof EditText && !keyboardLayer.isImeProxyFocused()) {
            return false;
        }
        if (session.isViewOnly()) {
            return false;
        }

        int action = event.getAction();
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) {
            return false;
        }

        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_BACK && !RemotePhysicalKeyboard.isEscBack(event)) {
            return false;
        }

        InputDevice device = event.getDevice();
        boolean isHardwareKeyboard = device != null && !device.isVirtual()
                && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0
                && (event.isFromSource(InputDevice.SOURCE_KEYBOARD) || RemotePhysicalKeyboard.isEscBack(event));
        if (!isHardwareKeyboard) {
            return false;
        }

        int effectiveKeyCode = (keyCode == KeyEvent.KEYCODE_BACK && RemotePhysicalKeyboard.isEscBack(event))
                ? KeyEvent.KEYCODE_ESCAPE : keyCode;
        String mapped = engine.androidKeyCodeToUiName(effectiveKeyCode);
        if (mapped == null || mapped.isEmpty()) {
            return false;
        }

        engine.onPhysicalKeyAndroid(
                event.getDeviceId(),
                effectiveKeyCode,
                action == KeyEvent.ACTION_DOWN,
                event.getRepeatCount() > 0);
        return true;
    }

    void onInputDeviceRemoved(int deviceId) {
        viewportCanvas.onInputDeviceRemoved(deviceId);
        refreshPhysicalMousePresence();
    }

    boolean handleBackPressed() {
        if (onboardingOpen) {
            closeOnboardingGuide();
            return true;
        }
        if (fileTransferLayer.handleBackPressed()) {
            hostCallbacks.onOverlayStateChanged();
            return true;
        }
        if (vkLayer.handleBackPressed()) {
            hostCallbacks.onOverlayStateChanged();
            return true;
        }
        if (keyboardLayer.handleBackPressed()) {
            hostCallbacks.onOverlayStateChanged();
            return true;
        }
        if (navAndDrawer.handleBackPressed()) {
            hostCallbacks.onOverlayStateChanged();
            return true;
        }
        hostCallbacks.onRequestDisconnect();
        return true;
    }

    void onPauseOrFocusLost() {
        navAndDrawer.releasePeripheralRailButtons();
        viewportCanvas.releaseAllInputs();
        engine.onPauseOrBackground();
    }

    // =========================================================================
    // Layer 7B: 3-Step Landscape Onboarding Guide
    // =========================================================================
    void openOnboardingGuide() {
        onboardingOpen = true;
        onboardingStep = 0;
        onboardingOverlay.setVisibility(VISIBLE);
        syncLayerVisibility();
        hostCallbacks.onSetOnboardingLandscapeLock(true);
        hostCallbacks.onOverlayStateChanged();
        renderOnboardingStep();
    }

    private void closeOnboardingGuide() {
        if (!onboardingOpen) return;
        onboardingOpen = false;
        prefs.setOnboardingSeen(true);
        onboardingOverlay.removeAllViews();
        onboardingOverlay.setVisibility(GONE);
        syncLayerVisibility();
        hostCallbacks.onSetOnboardingLandscapeLock(false);
        hostCallbacks.onOverlayStateChanged();
    }

    private void renderOnboardingStep() {
        Context ctx = getContext();
        onboardingOverlay.removeAllViews();

        String[] titles = {
                L10n.tr("1 / 3  屏幕触控与双指无极缩放"),
                L10n.tr("2 / 3  五项导航栏、控制中心与悬浮球"),
                L10n.tr("3 / 3  三栏键盘、游戏虚拟按键与文件互传")
        };
        String[] descriptions = {
                L10n.tr("• 单指轻点即左键点击，单指长按 300ms 拖动窗口（可在高级选项切换为长按右键）。\n• 双指轻点触发右键；双指捏合支持 1.0x–6.0x 画面缩放（不放大本机操控按钮）；双指同步滑动执行滚轮或平移画面。"),
                L10n.tr("• 横屏左侧 / 竖屏底部提供「操作、鼠标、键盘、桌面、窗口」五项精简高频入口，横屏右侧提供滚轮与鼠标快捷外设条。\n• 点击「操作」可切换屏幕触控、鼠标指针或游戏按键映射；点击收起即化为边缘自动半隐悬浮球。"),
                L10n.tr("• 键盘面板内置「输入法、可自定义 1-4 键组合快捷键、双页/悬浮电脑全键盘」。\n• 支持完整游戏虚拟按键方案（8向轮盘、连招宏与轮盘/列表收纳夹）及双向文件传输与远程电脑目录浏览下载。")
        };
        int[] icons = {
                R.drawable.uu_ic_touch_mode,
                R.drawable.uu_ic_operations,
                R.drawable.uu_ic_keymapping
        };

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = UuTheme.dp(ctx, 22);
        card.setPadding(pad, UuTheme.dp(ctx, 20), pad, UuTheme.dp(ctx, 20));
        card.setBackground(LiquidGlass.auroraModalShell(ctx, LiquidGlass.AuroraPreset.BRAND_BLUE, LiquidGlass.R_2XL));
        card.setClipToOutline(true);

        // Top row: Icon + Title + Skip button
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconChip = new FrameLayout(ctx);
        iconChip.setBackground(LiquidGlass.accentGlassButtonDrawable(ctx, LiquidGlass.ACCENT_BLUE, LiquidGlass.R_SM));
        ImageView stepIcon = new ImageView(ctx);
        stepIcon.setImageDrawable(UuTheme.icon(ctx, icons[onboardingStep], LiquidGlass.ACCENT_BLUE));
        iconChip.addView(stepIcon, new FrameLayout.LayoutParams(UuTheme.dp(ctx, 20), UuTheme.dp(ctx, 20), Gravity.CENTER));
        topRow.addView(iconChip, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 36), UuTheme.dp(ctx, 36)));

        TextView titleTv = UuTheme.label(ctx, titles[onboardingStep], 16.5f, LiquidGlass.INK_PRIMARY, true);
        titleTv.setLetterSpacing(-0.015f);
        titleTv.setPadding(UuTheme.dp(ctx, 12), 0, UuTheme.dp(ctx, 10), 0);
        topRow.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView skipBtn = UuTheme.label(ctx, L10n.tr("跳过指南"), 12.5f, LiquidGlass.INK_SECONDARY, true);
        skipBtn.setPadding(UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 4), UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 4));
        skipBtn.setOnClickListener(v -> closeOnboardingGuide());
        topRow.addView(skipBtn);
        card.addView(topRow);

        LinearLayout descCard = new LinearLayout(ctx);
        descCard.setOrientation(LinearLayout.VERTICAL);
        descCard.setPadding(UuTheme.dp(ctx, 14), UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 14), UuTheme.dp(ctx, 12));
        descCard.setBackground(LiquidGlass.insetCardDrawable(ctx, LiquidGlass.R_LG));
        TextView descTv = UuTheme.label(ctx, descriptions[onboardingStep], 13.5f, LiquidGlass.INK_PRIMARY, false);
        descTv.setLineSpacing(UuTheme.dpF(ctx, 4.5f), 1f);
        descCard.addView(descTv);
        LinearLayout.LayoutParams dcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dcLp.topMargin = UuTheme.dp(ctx, 14);
        dcLp.bottomMargin = UuTheme.dp(ctx, 16);
        card.addView(descCard, dcLp);

        // Step indicator dots + Prev / Next buttons
        LinearLayout bottomRow = new LinearLayout(ctx);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout dots = new LinearLayout(ctx);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 3; i++) {
            View dot = new View(ctx);
            boolean active = (i == onboardingStep);
            int inactiveDot = LiquidGlass.isLightTheme() ? 0x380C1929 : 0x55FFFFFF;
            dot.setBackground(UuTheme.roundRect(active ? UuTheme.BRAND_BLUE : inactiveDot, UuTheme.dpF(ctx, 4), 0, 0));
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    UuTheme.dp(ctx, active ? 18 : 7), UuTheme.dp(ctx, 7));
            dLp.rightMargin = UuTheme.dp(ctx, 6);
            dots.addView(dot, dLp);
        }
        bottomRow.addView(dots, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (onboardingStep > 0) {
            TextView prevBtn = UuTheme.pillButton(ctx, L10n.tr("上一步"), false, () -> {
                onboardingStep = Math.max(0, onboardingStep - 1);
                renderOnboardingStep();
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pLp.rightMargin = UuTheme.dp(ctx, 10);
            bottomRow.addView(prevBtn, pLp);
        }

        boolean isLast = (onboardingStep == 2);
        TextView nextBtn = UuTheme.pillButton(ctx, L10n.tr(isLast ? "开始远控" : "下一步"), true, () -> {
            if (isLast) {
                closeOnboardingGuide();
            } else {
                onboardingStep++;
                renderOnboardingStep();
            }
        });
        bottomRow.addView(nextBtn);
        card.addView(bottomRow);

        android.widget.ScrollView scrollWrap = new android.widget.ScrollView(ctx);
        scrollWrap.setFillViewport(false);
        scrollWrap.addView(card, new android.widget.ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LayoutParams cLp = new LayoutParams(
                Math.min(UuTheme.dp(ctx, 520), Math.max(UuTheme.dp(ctx, 320), getWidth() - UuTheme.dp(ctx, 48))),
                LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        onboardingOverlay.addView(scrollWrap, cLp);
    }

    @Override
    public void close() {
        mainHandler.removeCallbacks(hideClipboardBannerRunnable);
        if (inputManager != null) {
            inputManager.unregisterInputDeviceListener(inputDeviceListener);
        }
        viewportCanvas.releaseAllInputs();
        engine.close();
    }
}
