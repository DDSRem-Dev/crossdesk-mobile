package cn.crossdesk.mobile;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * M4 Layer 5 + Layer 6:
 * - UuFloatingBallView: 40dp draggable ball (>50px drag threshold, 400ms 4-edge snap, 2000ms idle peek).
 * - Compact Orientation-Adaptive 5-Item Primary Nav Bar:
 *   Landscape left vertical strip (操作, 鼠标, 键盘, 桌面, 窗口) + Left-anchored Control Center Drawer vs
 *   Portrait bottom horizontal bar (窗口, 桌面, 键盘, 鼠标, 操作).
 * - Landscape Right-Edge Peripheral Rail (外设条 / 仅滚轮 / 边缘微把手).
 * - UuControlCenterView: Back-stack sub-drawers (Main, 显示, 安全, 外设, 更多, 网络状态, 高级选项).
 */
@SuppressLint("ViewConstructor")
final class UuNavAndControlCenter extends FrameLayout {

    interface Actions {
        void onRequestDisconnect();
        void onToggleRotateScreen();
        default boolean isAutoRotateEnabled() { return true; }
        default void setAutoRotateEnabled(boolean enabled) {}
        boolean isAudioMuted();
        void onToggleAudioMute();
        boolean isViewOnly();
        void onToggleViewOnly();
        void onEnterPictureInPicture();
        void onToggleMicrophone();
        void onToggleKeyboardPanel();
        default boolean isKeyboardPanelVisible() { return false; }
        default void onToast(String message) {}
        void onControlModeUpdated();
        void onVirtualMouseToggled(boolean visible);
        void onOpenVkPlanLibrary();
        void onOpenVkCanvasEditor();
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
        void onOpenFileTransferPage();
        default void onOpenRemoteTerminal() {}
        void onOpenOnboardingGuide();
        void onEnhancementsUpdated();
        default void onVkSettingsUpdated() {}
        void onPhysicalKeySettingsUpdated();
        default boolean isKeyboardMappingCustom() { return false; }
        default void onOpenKeyboardMapping() {}
        default boolean isPhysicalMouseConnected() { return false; }
        default boolean isPhysicalPointerLocked() { return false; }
        default int getSmartMouseLockState() { return 0; }
        default void onSelectPhysicalMouseMode(int mode) {}
        default void onGameMouseSpeedChanged(int percent) {}
        default void onControlCenterVisibilityChanged(boolean open) {}
    }

    private enum SubPage {
        MAIN, DISPLAY, RESOLUTIONS, SECURITY, PERIPHERALS, MORE, NETWORK_STATS, ADVANCED, SYSTEM_OPS, VK_SETTINGS
    }

    // Upstream #1140 parity: Android dispatches hardware mouse button press/release as generic
    // motion events separately from touch DOWN/UP; consume them on floating controls so clicks
    // never bleed through to the remote desktop underneath.
    private static final OnGenericMotionListener CONSUME_MOUSE_BUTTONS = (v, event) -> {
        int action = event.getActionMasked();
        return (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE)
                && RemoteVideoView.isMouse(event);
    };

    private final NativeSession session;
    private final UuNativeEngine engine;
    private final UuPrefs prefs;
    private final Actions actions;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final LandscapeRightPeripheralRail rightPeripheralRail;
    private final FloatingBallView floatingBall;
    private final View scrimView;
    private final LinearLayout primaryNavContainer;
    private final FrameLayout drawerHost;

    private final Deque<SubPage> backStack = new ArrayDeque<>();
    private final Map<SubPage, Integer> pageScrollPositions = new EnumMap<>(SubPage.class);
    private SubPage currentPage = SubPage.MAIN;
    private SubPage renderedPage = null;
    private ScrollView activeDrawerScroll = null;
    private HorizontalScrollView activeQuickScroll = null;

    private boolean navCollapsedToBall = false;
    private boolean drawerOpen = false;
    private boolean isLandscape = true;
    private int safeL = 0, safeT = 0, safeR = 0, safeB = 0;
    private int lastLayoutW = -1, lastLayoutH = -1;

    // Live session snapshots pushed from MainActivity
    private String hostName = "";
    private String hostPlatform = "windows";
    private JSONArray displays = new JSONArray();
    private int selectedDisplay = 0;
    private RemoteVideoSettings videoSettings = new RemoteVideoSettings(1);
    private RemoteDisplayResolutions displayResolutions = new RemoteDisplayResolutions();
    private RemoteNetworkStatistics.Snapshot latestStats = null;
    private LinearLayout liveNetworkRowsHost = null;
    private TextView liveNetworkRttHeaderText = null;
    private TextView[] liveNetworkValueViews = null;
    private TextView liveMoreRttText = null;
    private TextView liveDisplaySummaryText = null;
    private TextView liveSecuritySummaryText = null;

    // Cached diff signatures to prevent periodic heartbeats from rebuilding the drawer
    private String lastHostSignature = "";
    private String lastVideoSignature = "";
    private String lastResolutionSignature = "";
    private String lastPrivacySignature = "";
    private String lastMicrophoneSignature = "";

    UuNavAndControlCenter(Context context, NativeSession session, UuNativeEngine engine,
                          UuPrefs prefs, Actions actions) {
        super(context);
        this.session = session;
        this.engine = engine;
        this.prefs = prefs;
        this.actions = actions;
        this.isLandscape = context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        setClipChildren(false);

        // Landscape Right-Edge Peripheral Rail (Layer 5b, below scrim so Control Center dims it cleanly)
        rightPeripheralRail = new LandscapeRightPeripheralRail(context);
        rightPeripheralRail.setVisibility(GONE);
        rightPeripheralRail.setOnGenericMotionListener(CONSUME_MOUSE_BUTTONS);
        addView(rightPeripheralRail, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.RIGHT | Gravity.CENTER_VERTICAL));

        // Outside-tap scrim for Control Center Drawer (Layer 6 backdrop)
        scrimView = new View(context);
        scrimView.setBackgroundColor(0x55000000);
        scrimView.setVisibility(GONE);
        scrimView.setOnGenericMotionListener(CONSUME_MOUSE_BUTTONS);
        scrimView.setOnClickListener(v -> closeControlCenter());
        addView(scrimView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Control Center Drawer container (Layer 6)
        drawerHost = new FrameLayout(context);
        drawerHost.setBackground(LiquidGlass.drawerGlass(context, LiquidGlass.R_3XL));
        drawerHost.setClipToOutline(true);
        drawerHost.setElevation(UuTheme.dpF(context, 10));
        drawerHost.setVisibility(GONE);
        drawerHost.setClickable(true);
        drawerHost.setOnGenericMotionListener(CONSUME_MOUSE_BUTTONS);
        addView(drawerHost, new LayoutParams(UuTheme.dp(context, 336), LayoutParams.MATCH_PARENT));

        // Primary 5-item Compact Navigation Bar (Layer 5)
        primaryNavContainer = new LinearLayout(context);
        primaryNavContainer.setBackground(LiquidGlass.dockGlass(context, LiquidGlass.R_LG));
        primaryNavContainer.setClipToOutline(true);
        primaryNavContainer.setElevation(UuTheme.dpF(context, 8));
        primaryNavContainer.setClickable(true);
        primaryNavContainer.setOnGenericMotionListener(CONSUME_MOUSE_BUTTONS);
        addView(primaryNavContainer);

        // 42dp Liquid Glass Floating Ball (Layer 5 collapsed state)
        floatingBall = new FloatingBallView(context);
        floatingBall.setOnGenericMotionListener(CONSUME_MOUSE_BUTTONS);
        int ballPx = UuTheme.dp(context, 42);
        addView(floatingBall, new LayoutParams(ballPx, ballPx, Gravity.TOP | Gravity.LEFT));

        applyAutoHideRuleOnModeChange();
        rebuildOrientationLayout();
    }

    boolean isControlCenterOpen() {
        return drawerOpen;
    }

    boolean handleBackPressed() {
        if (!drawerOpen) return false;
        if (!backStack.isEmpty()) {
            pageScrollPositions.remove(currentPage);
            currentPage = backStack.pop();
            Integer parentScroll = pageScrollPositions.get(currentPage);
            renderDrawerContent(true, parentScroll != null ? parentScroll : 0, 0);
            return true;
        }
        closeControlCenter();
        return true;
    }

    void toggleControlCenter() {
        if (drawerOpen) {
            closeControlCenter();
        } else {
            openControlCenter();
        }
    }

    void openControlCenter() {
        rightPeripheralRail.releaseActiveButtons();
        drawerOpen = true;
        navCollapsedToBall = false;
        backStack.clear();
        pageScrollPositions.clear();
        currentPage = SubPage.MAIN;
        scrimView.setVisibility(VISIBLE);
        drawerHost.setVisibility(VISIBLE);
        syncNavAndBallVisibility();
        positionDrawerAndNav();
        renderDrawerContent(true, 0, 0);
        actions.onControlCenterVisibilityChanged(true);
    }

    void closeControlCenter() {
        if (!drawerOpen) return;
        drawerOpen = false;
        backStack.clear();
        pageScrollPositions.clear();
        currentPage = SubPage.MAIN;
        scrimView.setVisibility(GONE);
        drawerHost.setVisibility(GONE);
        clearLiveDrawerRefs();

        int policy = prefs.toolbarAutoHidePolicy();
        if (policy == UuPrefs.AUTO_HIDE_ALWAYS
                || (policy == UuPrefs.AUTO_HIDE_WHEN_VK && prefs.keymappingEnabled())) {
            navCollapsedToBall = true;
        }
        syncNavAndBallVisibility();
        rebuildPrimaryNavItems();
        actions.onControlCenterVisibilityChanged(false);
    }

    void collapseToFloatingBall() {
        boolean wasOpen = drawerOpen;
        drawerOpen = false;
        backStack.clear();
        pageScrollPositions.clear();
        currentPage = SubPage.MAIN;
        scrimView.setVisibility(GONE);
        drawerHost.setVisibility(GONE);
        clearLiveDrawerRefs();
        navCollapsedToBall = true;
        syncNavAndBallVisibility();
        if (wasOpen) {
            actions.onControlCenterVisibilityChanged(false);
        }
    }

    private void clearLiveDrawerRefs() {
        renderedPage = null;
        activeDrawerScroll = null;
        activeQuickScroll = null;
        liveNetworkRowsHost = null;
        liveNetworkRttHeaderText = null;
        liveNetworkValueViews = null;
        liveMoreRttText = null;
        liveDisplaySummaryText = null;
        liveSecuritySummaryText = null;
    }

    void applyAutoHideRuleOnModeChange() {
        int policy = prefs.toolbarAutoHidePolicy();
        if (policy == UuPrefs.AUTO_HIDE_ALWAYS) {
            if (!drawerOpen) navCollapsedToBall = true;
        } else if (policy == UuPrefs.AUTO_HIDE_WHEN_VK) {
            if (prefs.keymappingEnabled() && !drawerOpen) {
                navCollapsedToBall = true;
            } else if (!prefs.keymappingEnabled()) {
                navCollapsedToBall = false;
            }
        } else {
            navCollapsedToBall = false;
        }
        syncNavAndBallVisibility();
    }

    private void syncNavAndBallVisibility() {
        primaryNavContainer.setVisibility(navCollapsedToBall ? GONE : VISIBLE);
        floatingBall.setVisibility(navCollapsedToBall ? VISIBLE : GONE);
        if (navCollapsedToBall) {
            floatingBall.snapToSavedEdge(false);
            floatingBall.scheduleIdleFade();
        }
    }

    void onOrientationChanged(boolean landscape) {
        if (this.isLandscape == landscape) return;
        this.isLandscape = landscape;
        rebuildOrientationLayout();
        post(() -> floatingBall.snapToSavedEdge(false));
    }

    void updateHostInfo(String name, String platform, JSONArray displayList, int selectedDisp) {
        String safeName = name == null ? "" : name;
        String safePlatform = platform == null || platform.isEmpty() ? "windows" : platform;
        JSONArray safeDisplays = displayList == null ? new JSONArray() : displayList;
        String sig = safeName + "|" + safePlatform + "|" + selectedDisp + "|" + safeDisplays;
        this.hostName = safeName;
        this.hostPlatform = safePlatform;
        this.displays = safeDisplays;
        this.selectedDisplay = selectedDisp;
        if (sig.equals(lastHostSignature)) return;
        lastHostSignature = sig;
        if (drawerOpen) renderDrawerContent();
    }

    void updateVideoSettings(RemoteVideoSettings settings) {
        if (settings != null) this.videoSettings = settings;
        RemoteVideoSettings vs = this.videoSettings;
        String sig = vs.selection.quality + "|" + vs.selection.frameRate
                + "|" + vs.supported + "|" + vs.highFrameRate + "|" + vs.pending + "|" + vs.failed;
        if (sig.equals(lastVideoSignature)) return;
        lastVideoSignature = sig;
        if (!drawerOpen) return;
        if (currentPage == SubPage.MAIN) {
            if (liveDisplaySummaryText != null) {
                liveDisplaySummaryText.setText(formatDisplaySummary(vs));
            }
        } else if (currentPage == SubPage.DISPLAY) {
            renderDrawerContent();
        }
    }

    void updateDisplayResolutions(RemoteDisplayResolutions resolutions, int selectedDisp) {
        if (resolutions != null) this.displayResolutions = resolutions;
        this.selectedDisplay = selectedDisp;
        String sig = buildResolutionSignature(this.displayResolutions, selectedDisp);
        if (sig.equals(lastResolutionSignature)) return;
        lastResolutionSignature = sig;
        if (drawerOpen && (currentPage == SubPage.DISPLAY || currentPage == SubPage.RESOLUTIONS)) {
            renderDrawerContent();
        }
    }

    private String buildResolutionSignature(RemoteDisplayResolutions resolutions, int selectedDisp) {
        StringBuilder sb = new StringBuilder();
        sb.append(selectedDisp).append('|')
                .append(session.displayFixed).append('|')
                .append(resolutions != null && resolutions.pending).append('|')
                .append(resolutions != null && resolutions.failed);
        RemoteDisplayResolutions.Display cur = resolutions != null ? resolutions.display(selectedDisp) : null;
        if (cur != null) {
            sb.append('|').append(resolutions.following.contains(cur.key))
                    .append('|').append(cur.virtualFollow)
                    .append('|').append(cur.scalePercent);
            if (cur.current != null) sb.append('|').append(cur.current.width).append('x').append(cur.current.height);
            sb.append('|');
            for (RemoteDisplayResolutions.Mode m : cur.modes) {
                sb.append(m.width).append('x').append(m.height).append(',');
            }
            sb.append('|');
            for (int pct : cur.scaleOptions) {
                sb.append(pct).append(',');
            }
        }
        return sb.toString();
    }

    private static String formatDisplaySummary(RemoteVideoSettings vs) {
        String qualityName = switch (vs.selection.quality) {
            case 0 -> L10n.tr("流畅");
            case 2 -> L10n.tr("原画");
            default -> L10n.tr("高清");
        };
        return qualityName + " · " + vs.selection.frameRate + "FPS";
    }

    void onPrivacyStateChanged(RemotePrivacyScreen ps) {
        boolean active = ps != null && ps.active();
        boolean pending = ps != null && ps.pending;
        boolean supported = session.supportsPrivacyScreen();
        boolean viewOnly = actions.isViewOnly();
        String warn = ps != null ? ps.feedback(android.os.SystemClock.elapsedRealtime()) : "";
        String sig = active + "|" + pending + "|" + supported + "|" + viewOnly + "|" + warn;
        if (sig.equals(lastPrivacySignature)) return;
        lastPrivacySignature = sig;
        if (!drawerOpen) return;
        if (currentPage == SubPage.MAIN) {
            if (liveSecuritySummaryText != null) {
                liveSecuritySummaryText.setText(L10n.tr(active ? "隐私屏已开启" : "剪贴板同步"));
            }
        } else if (currentPage == SubPage.SECURITY) {
            renderDrawerContent();
        }
    }

    void onMicrophoneStateChanged() {
        boolean supported = session.supportsMicrophoneSharing();
        boolean micOn = session.isMicrophoneSharing() || session.microphonePending();
        String sig = supported + "|" + micOn;
        if (sig.equals(lastMicrophoneSignature)) return;
        lastMicrophoneSignature = sig;
        if (!drawerOpen) return;
        if ((currentPage == SubPage.MAIN && prefs.pinMicrophoneToTopBar())
                || currentPage == SubPage.PERIPHERALS) {
            renderDrawerContent();
        }
    }

    void updateNetworkStatistics(RemoteNetworkStatistics.Snapshot snapshot) {
        this.latestStats = snapshot;
        if (drawerOpen && currentPage == SubPage.NETWORK_STATS && liveNetworkRowsHost != null) {
            populateNetworkStatsRows(getContext(), liveNetworkRowsHost, snapshot);
        } else if (drawerOpen && currentPage == SubPage.MORE && liveMoreRttText != null && snapshot != null) {
            liveMoreRttText.setText(RemoteNetworkStatistics.latency(snapshot.rtt));
        }
    }

    void refreshIfOpen() {
        rebuildPrimaryNavItems();
        syncRightPeripheralRail();
        if (drawerOpen) renderDrawerContent();
    }

    void syncRightPeripheralRail() {
        rightPeripheralRail.syncVisibilityAndLayout();
    }

    void releasePeripheralRailButtons() {
        rightPeripheralRail.releaseActiveButtons();
    }

    void resetPeripheralRailButtonIndicators() {
        rightPeripheralRail.resetIndicatorsWithoutEmit();
    }

    @Override
    protected void onDetachedFromWindow() {
        rightPeripheralRail.cleanup();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        if (w == lastLayoutW && h == lastLayoutH) return;
        lastLayoutW = w;
        lastLayoutH = h;
        boolean nextLand = w >= h;
        if (nextLand != isLandscape) {
            isLandscape = nextLand;
        }
        post(() -> {
            rebuildOrientationLayout();
            floatingBall.snapToSavedEdge(false);
        });
    }

    void setSafeInsets(int left, int top, int right, int bottom) {
        if (safeL == left && safeT == top && safeR == right && safeB == bottom) return;
        safeL = left;
        safeT = top;
        safeR = right;
        safeB = bottom;
        post(() -> {
            positionDrawerAndNav();
            floatingBall.snapToSavedEdge(false);
        });
    }

    private void rebuildOrientationLayout() {
        rebuildPrimaryNavItems();
        positionDrawerAndNav();
        if (drawerOpen) renderDrawerContent();
    }

    private void positionDrawerAndNav() {
        Context ctx = getContext();
        int edgeL = Math.max(UuTheme.dp(ctx, 10), safeL + UuTheme.dp(ctx, 4));
        int edgeR = Math.max(UuTheme.dp(ctx, 10), safeR + UuTheme.dp(ctx, 4));
        int edgeT = Math.max(UuTheme.dp(ctx, 8), safeT + UuTheme.dp(ctx, 4));
        int edgeB = Math.max(UuTheme.dp(ctx, 8), safeB + UuTheme.dp(ctx, 4));
        if (isLandscape) {
            int navW = UuTheme.dp(ctx, 48);
            int availH = getHeight() > 0
                    ? Math.max(UuTheme.dp(ctx, 200), getHeight() - edgeT - edgeB)
                    : UuTheme.dp(ctx, 260);
            int navH = Math.min(availH, UuTheme.dp(ctx, 260));
            LayoutParams navLp = new LayoutParams(navW, navH, Gravity.LEFT | Gravity.CENTER_VERTICAL);
            navLp.leftMargin = edgeL;
            primaryNavContainer.setOrientation(LinearLayout.VERTICAL);
            int pH = UuTheme.dp(ctx, 3);
            int pV = UuTheme.dp(ctx, 4);
            primaryNavContainer.setPadding(pH, pV, pH, pV);
            primaryNavContainer.setLayoutParams(navLp);

            int leftOffset = navCollapsedToBall ? edgeL : (edgeL + navW + UuTheme.dp(ctx, 8));
            int maxDrawerW = getWidth() > 0
                    ? Math.max(UuTheme.dp(ctx, 220), getWidth() - leftOffset - edgeR - UuTheme.dp(ctx, 6))
                    : UuTheme.dp(ctx, 320);
            int drawerW = Math.min(UuTheme.dp(ctx, 344), maxDrawerW);
            LayoutParams dLp = new LayoutParams(drawerW, LayoutParams.MATCH_PARENT, Gravity.LEFT | Gravity.TOP);
            dLp.leftMargin = leftOffset;
            dLp.rightMargin = edgeR;
            dLp.topMargin = edgeT;
            dLp.bottomMargin = edgeB;
            drawerHost.setLayoutParams(dLp);
        } else {
            int navH = UuTheme.dp(ctx, 50);
            LayoutParams navLp = new LayoutParams(LayoutParams.MATCH_PARENT, navH, Gravity.BOTTOM | Gravity.LEFT);
            navLp.leftMargin = Math.max(UuTheme.dp(ctx, 12), safeL);
            navLp.rightMargin = Math.max(UuTheme.dp(ctx, 12), safeR);
            navLp.bottomMargin = edgeB;
            primaryNavContainer.setOrientation(LinearLayout.HORIZONTAL);
            int pH = UuTheme.dp(ctx, 5);
            int pV = UuTheme.dp(ctx, 3);
            primaryNavContainer.setPadding(pH, pV, pH, pV);
            primaryNavContainer.setLayoutParams(navLp);

            int maxH = getHeight() > 0 ? Math.min(Math.round(getHeight() * 0.48f), UuTheme.dp(ctx, 430)) : UuTheme.dp(ctx, 360);
            LayoutParams dLp = new LayoutParams(LayoutParams.MATCH_PARENT, maxH, Gravity.BOTTOM | Gravity.LEFT);
            dLp.bottomMargin = navCollapsedToBall ? edgeB : (edgeB + navH + UuTheme.dp(ctx, 8));
            dLp.leftMargin = Math.max(UuTheme.dp(ctx, 12), safeL);
            dLp.rightMargin = Math.max(UuTheme.dp(ctx, 12), safeR);
            drawerHost.setLayoutParams(dLp);
        }
        rightPeripheralRail.syncVisibilityAndLayout();
    }

    // =========================================================================
    // Compact 5-Item Primary Navigation Bar (all 2-char Chinese labels)
    // Landscape (top->bottom): 操作, 鼠标, 键盘, 桌面, 窗口
    // Portrait (left->right):  窗口, 桌面, 键盘, 鼠标, 操作
    // =========================================================================
    private void rebuildPrimaryNavItems() {
        Context ctx = getContext();
        primaryNavContainer.removeAllViews();
        primaryNavContainer.setGravity(Gravity.CENTER);

        record NavSpec(String title, int iconRes, boolean active, Runnable tap) {}

        boolean kbOpen = actions.isKeyboardPanelVisible();
        boolean vmShowing = prefs.virtualMouseVisible() && !actions.isViewOnly() && !kbOpen;

        NavSpec opItem = new NavSpec(L10n.tr("操作"), R.drawable.uu_ic_nav_operate, drawerOpen, this::toggleControlCenter);
        NavSpec mouseItem = new NavSpec(L10n.tr("鼠标"), R.drawable.uu_ic_virtual_mouse, vmShowing, () -> {
            closeControlCenter();
            if (actions.isViewOnly()) {
                actions.onToast(L10n.tr("仅观看模式下无法开启虚拟鼠标"));
                return;
            }
            boolean next = !vmShowing;
            prefs.setVirtualMouseVisible(next);
            actions.onVirtualMouseToggled(next);
        });
        NavSpec kbItem = new NavSpec(L10n.tr("键盘"), R.drawable.uu_ic_nav_keyboard, kbOpen, () -> {
            closeControlCenter();
            actions.onToggleKeyboardPanel();
        });
        NavSpec deskItem = new NavSpec(L10n.tr("桌面"), R.drawable.uu_ic_nav_desktop, false, () -> {
            closeControlCenter();
            engine.triggerSystemAction(UuNativeEngine.SYS_SHOW_DESKTOP);
        });
        NavSpec winItem = new NavSpec(L10n.tr("窗口"), R.drawable.uu_ic_nav_windows, false, () -> {
            closeControlCenter();
            engine.triggerSystemAction(UuNativeEngine.SYS_SHOW_ALL_WINDOWS);
        });

        NavSpec[] ordered = isLandscape
                ? new NavSpec[]{opItem, mouseItem, kbItem, deskItem, winItem}
                : new NavSpec[]{winItem, deskItem, kbItem, mouseItem, opItem};

        for (NavSpec spec : ordered) {
            LinearLayout cell = new LinearLayout(ctx);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            int tint = spec.active() ? UuTheme.BRAND_BLUE : Color.WHITE;
            ImageView ic = UuTheme.iconView(ctx, spec.iconRes(), tint, 17);
            cell.addView(ic);

            TextView tv = UuTheme.label(ctx, spec.title(), 9.5f, tint, spec.active());
            tv.setGravity(Gravity.CENTER);
            tv.setMaxLines(1);
            tv.setPadding(UuTheme.dp(ctx, 1), 0, UuTheme.dp(ctx, 1), 0);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.topMargin = UuTheme.dp(ctx, 2);
            cell.addView(tv, tLp);

            cell.setBackground(UuTheme.rippleRoundRect(ctx,
                    spec.active() ? UuTheme.BRAND_BLUE_TRANSLUCENT : Color.TRANSPARENT, 8, 0, 0));
            cell.setOnClickListener(v -> spec.tap().run());

            LinearLayout.LayoutParams cellLp = isLandscape
                    ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                    : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            int m = UuTheme.dp(ctx, 1);
            cellLp.setMargins(m, m, m, m);
            primaryNavContainer.addView(cell, cellLp);
        }
    }

    // =========================================================================
    // Control Center Drawer Stack Renderer
    // =========================================================================
    private void navigateTo(SubPage next) {
        if (activeDrawerScroll != null) {
            pageScrollPositions.put(currentPage, activeDrawerScroll.getScrollY());
        }
        backStack.push(currentPage);
        currentPage = next;
        renderDrawerContent(true, 0, 0);
    }

    private void renderDrawerContent() {
        boolean samePage = (renderedPage == currentPage);
        int savedY = samePage && activeDrawerScroll != null ? activeDrawerScroll.getScrollY() : 0;
        int savedQuickX = samePage && activeQuickScroll != null ? activeQuickScroll.getScrollX() : 0;
        renderDrawerContent(!samePage, savedY, savedQuickX);
    }

    private void renderDrawerContent(boolean resetScroll, int restoreScrollY, int restoreQuickX) {
        Context ctx = getContext();
        drawerHost.removeAllViews();
        clearLiveDrawerRefs();
        renderedPage = currentPage;

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        int pad = UuTheme.dp(ctx, 12);
        outer.setPadding(pad, pad, pad, pad);

        // Header bar
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        if (currentPage != SubPage.MAIN) {
            ImageView backBtn = UuTheme.iconView(ctx, R.drawable.uu_ic_back, Color.WHITE, 18);
            int bp = UuTheme.dp(ctx, 9);
            backBtn.setPadding(bp, bp, bp, bp);
            backBtn.setBackground(UuTheme.circle(0x1EBAE6FD, Math.max(1, UuTheme.dp(ctx, 0.6f)), 0x33BAE6FD));
            LiquidGlass.attachPressFeedback(backBtn, true);
            backBtn.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                handleBackPressed();
            });
            header.addView(backBtn, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 38), UuTheme.dp(ctx, 38)));
        }

        String headerTitle = switch (currentPage) {
            case MAIN -> hostName.isEmpty() ? L10n.tr("远控操作中心") : hostName;
            case DISPLAY -> L10n.tr("显示");
            case RESOLUTIONS -> L10n.tr("分辨率");
            case SECURITY -> L10n.tr("安全");
            case PERIPHERALS -> L10n.tr("外设");
            case MORE -> L10n.tr("更多");
            case NETWORK_STATS -> L10n.tr("网络状态");
            case ADVANCED -> L10n.tr("高级选项");
            case SYSTEM_OPS -> L10n.tr("系统快捷操作");
            case VK_SETTINGS -> L10n.tr("按键映射设置");
        };
        TextView titleTv = UuTheme.label(ctx, headerTitle, 15, Color.WHITE, true);
        titleTv.setMaxLines(1);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (currentPage != SubPage.MAIN) hLp.leftMargin = UuTheme.dp(ctx, 4);
        header.addView(titleTv, hLp);

        if (currentPage == SubPage.MAIN) {
            TextView foldPill = UuTheme.label(ctx, L10n.tr("收起工具栏"), 11, UuTheme.TEXT_SECONDARY_DARK, false);
            foldPill.setPadding(UuTheme.dp(ctx, 9), UuTheme.dp(ctx, 5), UuTheme.dp(ctx, 9), UuTheme.dp(ctx, 5));
            foldPill.setBackground(UuTheme.rippleRoundRect(ctx, UuTheme.CARD_DARK_ELEVATED, 8, 0, 0));
            foldPill.setOnClickListener(v -> collapseToFloatingBall());
            header.addView(foldPill);
        }

        ImageView closeIc = UuTheme.iconView(ctx, R.drawable.uu_ic_close, UuTheme.TEXT_SECONDARY_DARK, 17);
        int cp = UuTheme.dp(ctx, 10);
        closeIc.setPadding(cp, cp, cp, cp);
        closeIc.setBackground(UuTheme.circle(0x18BAE6FD, Math.max(1, UuTheme.dp(ctx, 0.6f)), 0x29BAE6FD));
        LiquidGlass.attachPressFeedback(closeIc, true);
        closeIc.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            closeControlCenter();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 38), UuTheme.dp(ctx, 38));
        cLp.leftMargin = UuTheme.dp(ctx, 6);
        header.addView(closeIc, cLp);

        outer.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 6));

        switch (currentPage) {
            case MAIN -> buildMainPage(ctx, body);
            case DISPLAY -> buildDisplayPage(ctx, body);
            case RESOLUTIONS -> buildResolutionsPage(ctx, body);
            case SECURITY -> buildSecurityPage(ctx, body);
            case PERIPHERALS -> buildPeripheralsPage(ctx, body);
            case MORE -> buildMorePage(ctx, body);
            case NETWORK_STATS -> buildNetworkStatsPage(ctx, body);
            case ADVANCED -> buildAdvancedPage(ctx, body);
            case SYSTEM_OPS -> buildSystemOpsPage(ctx, body);
            case VK_SETTINGS -> buildVkSettingsPage(ctx, body);
        }

        scroll.addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        activeDrawerScroll = scroll;
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        outer.addView(scroll, sLp);
        drawerHost.addView(outer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        if (!resetScroll || restoreScrollY > 0) {
            final int targetY = Math.max(0, restoreScrollY);
            if (targetY > 0) {
                final ScrollView targetScroll = scroll;
                targetScroll.getViewTreeObserver().addOnPreDrawListener(
                        new android.view.ViewTreeObserver.OnPreDrawListener() {
                            @Override
                            public boolean onPreDraw() {
                                targetScroll.getViewTreeObserver().removeOnPreDrawListener(this);
                                if (targetScroll == activeDrawerScroll) {
                                    targetScroll.scrollTo(0, targetY);
                                }
                                return true;
                            }
                        });
            }
        }
        if (restoreQuickX > 0 && activeQuickScroll != null) {
            final int targetX = restoreQuickX;
            final HorizontalScrollView targetQuick = activeQuickScroll;
            targetQuick.getViewTreeObserver().addOnPreDrawListener(
                    new android.view.ViewTreeObserver.OnPreDrawListener() {
                        @Override
                        public boolean onPreDraw() {
                            targetQuick.getViewTreeObserver().removeOnPreDrawListener(this);
                            if (targetQuick == activeQuickScroll) {
                                targetQuick.scrollTo(targetX, 0);
                            }
                            return true;
                        }
                    });
        }
    }

    private void buildMainPage(Context ctx, LinearLayout body) {
        // 1. Horizontally scrollable Quick Action Strip
        HorizontalScrollView quickScroll = new HorizontalScrollView(ctx);
        quickScroll.setHorizontalScrollBarEnabled(false);
        activeQuickScroll = quickScroll;
        LinearLayout strip = new LinearLayout(ctx);
        strip.setOrientation(LinearLayout.HORIZONTAL);

        strip.addView(makeQuickTile(ctx, L10n.tr("退出远控"), R.drawable.uu_ic_exit, UuTheme.DANGER_RED, false, () -> {
            closeControlCenter();
            actions.onRequestDisconnect();
        }));
        strip.addView(makeQuickTile(ctx, L10n.tr("旋转屏幕"), R.drawable.uu_ic_rotate, Color.WHITE, false,
                actions::onToggleRotateScreen));
        boolean muted = actions.isAudioMuted();
        strip.addView(makeQuickTile(ctx, L10n.tr(muted ? "已静音" : "声音"),
                muted ? R.drawable.uu_ic_audio_off : R.drawable.uu_ic_audio_on,
                Color.WHITE, !muted, () -> {
                    actions.onToggleAudioMute();
                    renderDrawerContent();
                }));
        boolean vo = actions.isViewOnly();
        strip.addView(makeQuickTile(ctx, L10n.tr("仅观看"), R.drawable.uu_ic_view_only,
                Color.WHITE, vo, () -> {
                    actions.onToggleViewOnly();
                    renderDrawerContent();
                }));
        strip.addView(makeQuickTile(ctx,
                L10n.tr(session.supportsRemoteTerminal() ? "远程终端" : "SSH 终端"),
                R.drawable.uu_ic_system_ops,
                session.supportsRemoteTerminal() ? LiquidGlass.ACCENT_EMERALD : LiquidGlass.ACCENT_CYAN,
                false, () -> {
                    closeControlCenter();
                    actions.onOpenRemoteTerminal();
                }));
        strip.addView(makeQuickTile(ctx, L10n.tr("小窗模式"), R.drawable.uu_ic_pip, Color.WHITE, false, () -> {
            closeControlCenter();
            actions.onEnterPictureInPicture();
        }));
        if (session.supportsMicrophoneSharing() && prefs.pinMicrophoneToTopBar()) {
            boolean micOn = session.isMicrophoneSharing() || session.microphonePending();
            strip.addView(makeQuickTile(ctx, L10n.tr("麦克风"),
                    micOn ? R.drawable.uu_ic_mic_on : R.drawable.uu_ic_mic_off,
                    Color.WHITE, micOn, () -> {
                        actions.onToggleMicrophone();
                        renderDrawerContent();
                    }));
        }
        quickScroll.addView(strip);
        body.addView(quickScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1.5 Auto-surfaced External Physical Mouse Smart Mouse Card
        if (actions.isPhysicalMouseConnected()) {
            body.addView(buildPhysicalMouseSmartCard(ctx));
        }

        // 2. Unified 3-Way Control Mode Card (屏幕触控 / 鼠标指针 / 游戏键鼠)
        LinearLayout inputCard = makeCard(ctx);
        boolean voDisabled = actions.isViewOnly();
        boolean kmEnabled = prefs.keymappingEnabled();
        int baseMode = prefs.baseControlMode();
        int activeControlSeg = kmEnabled ? 2
                : (baseMode == UuNativeEngine.MODE_NORMAL_POINTER ? 1 : 0);

        inputCard.addView(sectionTitle(ctx, L10n.tr("操控方式")));
        inputCard.addView(makeSegmentedRow(ctx,
                new String[]{L10n.tr("屏幕触控"), L10n.tr("鼠标指针"), L10n.tr("游戏键鼠")},
                activeControlSeg, !voDisabled, idx -> {
                    if (idx == 2) {
                        prefs.setKeymappingEnabled(true);
                    } else {
                        prefs.setKeymappingEnabled(false);
                        prefs.setBaseControlMode(idx == 1
                                ? UuNativeEngine.MODE_NORMAL_POINTER
                                : UuNativeEngine.MODE_NORMAL_TOUCH);
                    }
                    actions.onControlModeUpdated();
                    applyAutoHideRuleOnModeChange();
                }));

        if (kmEnabled && !voDisabled) {
            String planName = L10n.tr(prefs.activeVkPlanName());
            inputCard.addView(UuTheme.divider(ctx, true));
            addNavRow(ctx, inputCard, R.drawable.uu_ic_keymapping, L10n.tr("切换操控方案"), planName, () -> {
                closeControlCenter();
                actions.onOpenVkPlanLibrary();
            });
            inputCard.addView(UuTheme.divider(ctx, true));
            addNavRow(ctx, inputCard, R.drawable.uu_ic_edit, L10n.tr("编辑当前方案"), "", () -> {
                closeControlCenter();
                actions.onOpenVkCanvasEditor();
            });
            inputCard.addView(UuTheme.divider(ctx, true));
            addNavRow(ctx, inputCard, R.drawable.uu_ic_settings, L10n.tr("其他设置"), "", () -> navigateTo(SubPage.VK_SETTINGS));
        } else if (!kmEnabled && activeControlSeg == 0 && session.supportsNativeTouch()) {
            boolean rawTouch = baseMode == UuNativeEngine.MODE_RAW_MULTI_TOUCH;
            inputCard.addView(UuTheme.divider(ctx, true));
            addSwitchRow(ctx, inputCard, L10n.tr("原生多点触控直通"), L10n.tr("将最多 10 指触控直接注入被控系统"),
                    rawTouch, !voDisabled, checked -> {
                        prefs.setBaseControlMode(checked ? UuNativeEngine.MODE_RAW_MULTI_TOUCH
                                : UuNativeEngine.MODE_NORMAL_TOUCH);
                        actions.onControlModeUpdated();
                        renderDrawerContent();
                    });
        }

        if (!actions.isPhysicalMouseConnected()) {
            inputCard.addView(UuTheme.divider(ctx, true));
            addSwitchRow(ctx, inputCard, L10n.tr("虚拟鼠标"), L10n.tr("悬浮触控板与独立左/中/右键及滚轮条"),
                    prefs.virtualMouseVisible(), !voDisabled, checked -> {
                        prefs.setVirtualMouseVisible(checked);
                        actions.onVirtualMouseToggled(checked);
                    });
        }
        body.addView(inputCard);

        // 4. Sub-Drawer Entry Card
        LinearLayout navCard = makeCard(ctx);
        String dispSummary = formatDisplaySummary(videoSettings);
        liveDisplaySummaryText = addNavRow(ctx, navCard, R.drawable.uu_ic_display, L10n.tr("显示"), dispSummary, () -> navigateTo(SubPage.DISPLAY));
        navCard.addView(UuTheme.divider(ctx, true));

        String secSummary = session.privacyScreenState().active()
                ? L10n.tr("隐私屏已开启")
                : L10n.tr(actions.isClipboardSyncEnabled() ? "剪贴板同步已开启" : "隐私与安全");
        liveSecuritySummaryText = addNavRow(ctx, navCard, R.drawable.uu_ic_security, L10n.tr("安全"), secSummary, () -> navigateTo(SubPage.SECURITY));
        navCard.addView(UuTheme.divider(ctx, true));

        int hidCount = listConnectedPeripherals().size();
        addNavRow(ctx, navCard, R.drawable.uu_ic_peripheral, L10n.tr("外设"),
                hidCount > 0 ? L10n.format("{0} 个设备", hidCount) : L10n.tr("无外接设备"),
                () -> navigateTo(SubPage.PERIPHERALS));
        navCard.addView(UuTheme.divider(ctx, true));

        addNavRow(ctx, navCard, R.drawable.uu_ic_more, L10n.tr("更多"), L10n.tr("文件 · 网络 · 高级"), () -> navigateTo(SubPage.MORE));
        body.addView(navCard);

        // 5. Dedicated System Quick Actions Entry (matching UU Control Center Main bottom card)
        LinearLayout sysEntryCard = makeCard(ctx);
        addNavRow(ctx, sysEntryCard, R.drawable.uu_ic_system_ops, L10n.tr("系统快捷操作"), "", () -> navigateTo(SubPage.SYSTEM_OPS));
        body.addView(sysEntryCard);
    }

    private void buildDisplayPage(Context ctx, LinearLayout body) {
        // Monitor Switcher (if multiple displays and host did not fix a single display)
        if (displays.length() > 1) {
            LinearLayout dispCard = makeCard(ctx);
            dispCard.addView(sectionTitle(ctx, L10n.tr("远端显示器")));
            int count = Math.min(8, displays.length());
            String[] names = new String[count];
            for (int i = 0; i < count; i++) {
                JSONObject d = displays.optJSONObject(i);
                String fallback = L10n.format("显示器 {0}", i + 1);
                String n = d != null ? d.optString("name", fallback) : fallback;
                names[i] = (i + 1) + ": " + n;
            }
            dispCard.addView(makeSegmentedRow(ctx, names, Math.min(selectedDisplay, count - 1), !session.displayFixed, idx -> {
                if (session.displayFixed) return;
                engine.notifyPendingDisplayChange();
                actions.onSelectDisplay(idx);
                renderDrawerContent();
            }));
            body.addView(dispCard);
        }

        // Video Quality / FPS / Preference
        LinearLayout videoCard = makeCard(ctx);
        boolean canEditVideo = session.supportsVideoSettings();
        videoCard.addView(sectionTitle(ctx, L10n.tr("画面质量")));
        videoCard.addView(makeSegmentedRow(ctx, new String[]{L10n.tr("流畅"), L10n.tr("高清"), L10n.tr("原画")},
                Math.max(0, Math.min(2, videoSettings.selection.quality)), canEditVideo,
                idx -> actions.onChangeVideoSetting(0, idx)));

        videoCard.addView(sectionTitle(ctx, L10n.tr("采集帧率")));
        boolean highFps = videoSettings.highFrameRate || session.supportsHighFrameRate();
        int[] fpsValues = highFps ? new int[]{30, 60, 120, 144} : new int[]{30, 60};
        String[] fpsLabels = highFps ? new String[]{"30", "60", "120", "144"} : new String[]{"30 FPS", "60 FPS"};
        int curFpsIdx = 0;
        for (int i = 0; i < fpsValues.length; i++) {
            if (fpsValues[i] == videoSettings.selection.frameRate) curFpsIdx = i;
        }
        videoCard.addView(makeSegmentedRow(ctx, fpsLabels, curFpsIdx, canEditVideo,
                idx -> actions.onChangeVideoSetting(1, fpsValues[idx])));

        videoCard.addView(sectionTitle(ctx, L10n.tr("画面偏好")));
        videoCard.addView(makeSegmentedRow(ctx, RemoteVideoSettings.preferences(),
                Math.max(0, Math.min(2, videoSettings.selection.preference)), canEditVideo,
                idx -> actions.onChangeVideoSetting(2, idx)));

        if (videoSettings.failed) {
            TextView retryBtn = UuTheme.pillButton(ctx, L10n.tr("画质调整失败，点击重试"), false, actions::onRetryVideoSettings);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = UuTheme.dp(ctx, 8);
            videoCard.addView(retryBtn, rLp);
        }
        body.addView(videoCard);

        // Remote Resolution, Follow-Screen & Remote DPI Scale Card
        RemoteDisplayResolutions.Display curDisp = displayResolutions.display(selectedDisplay);
        if (curDisp != null && (!curDisp.modes.isEmpty() || !curDisp.scaleOptions.isEmpty())) {
            LinearLayout resCard = makeCard(ctx);
            boolean canChangeDisp = !actions.isViewOnly() && !displayResolutions.pending && displayResolutions.desktopAvailable;
            if (!curDisp.modes.isEmpty()) {
                boolean following = displayResolutions.following.contains(curDisp.key);
                addSwitchRow(ctx, resCard, L10n.tr("跟随本机屏幕"),
                        L10n.tr("自动匹配本机屏幕分辨率与纵横比"),
                        following, canChangeDisp, checked -> {
                            actions.onFollowScreen(checked);
                            renderDrawerContent();
                        });
                resCard.addView(UuTheme.divider(ctx, true));
                String curResText = curDisp.current != null
                        ? (curDisp.current.width + " × " + curDisp.current.height)
                        : L10n.format("{0} 档可选", curDisp.modes.size());
                addNavRow(ctx, resCard, R.drawable.uu_ic_display, L10n.tr("分辨率"), curResText,
                        () -> navigateTo(SubPage.RESOLUTIONS));
            }
            if (!curDisp.scaleOptions.isEmpty()) {
                if (!curDisp.modes.isEmpty()) {
                    resCard.addView(UuTheme.divider(ctx, true));
                }
                resCard.addView(sectionTitle(ctx, L10n.tr("远端缩放") + " (" + curDisp.scalePercent + "%)"));
                HorizontalScrollView scaleScroll = new HorizontalScrollView(ctx);
                scaleScroll.setHorizontalScrollBarEnabled(false);
                LinearLayout scaleRow = new LinearLayout(ctx);
                scaleRow.setOrientation(LinearLayout.HORIZONTAL);
                for (int pct : curDisp.scaleOptions) {
                    boolean active = (pct == curDisp.scalePercent);
                    TextView pill = UuTheme.label(ctx, pct + "%", 12f,
                            active ? Color.WHITE : UuTheme.TEXT_SECONDARY_DARK, active);
                    pill.setFontFeatureSettings("tnum");
                    pill.setPadding(UuTheme.dp(ctx, 11), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 11), UuTheme.dp(ctx, 6));
                    pill.setBackground(UuTheme.rippleRoundRect(ctx,
                            active ? UuTheme.BRAND_BLUE : UuTheme.CARD_DARK_ELEVATED, 8, 0, 0));
                    pill.setEnabled(canChangeDisp);
                    pill.setAlpha(canChangeDisp ? 1f : 0.45f);
                    pill.setOnClickListener(v -> {
                        if (canChangeDisp && pct != curDisp.scalePercent) {
                            actions.onSelectDisplayScale(pct);
                            renderDrawerContent();
                        }
                    });
                    LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    pLp.rightMargin = UuTheme.dp(ctx, 6);
                    scaleRow.addView(pill, pLp);
                }
                scaleScroll.addView(scaleRow);
                resCard.addView(scaleScroll);
            }
            String fb = displayResolutions.feedback();
            if (!fb.isEmpty()) {
                TextView fbTv = UuTheme.label(ctx, fb, 11.5f,
                        displayResolutions.failed ? UuTheme.WARNING_YELLOW_TEXT : UuTheme.TEXT_SECONDARY_DARK, false);
                fbTv.setPadding(0, UuTheme.dp(ctx, 6), 0, 0);
                resCard.addView(fbTv);
            }
            body.addView(resCard);
        }

        // Landscape Right-Edge Peripheral Rail mode selector
        LinearLayout railCard = makeCard(ctx);
        railCard.addView(sectionTitle(ctx, L10n.tr("横屏右侧外设")));
        int railMode = prefs.landscapeRightRailMode();
        railCard.addView(makeSegmentedRow(ctx, new String[]{L10n.tr("关闭"), L10n.tr("仅滚轮"), L10n.tr("外设条")}, railMode, true, idx -> {
            prefs.setLandscapeRightRailMode(idx);
            if (idx != UuPrefs.RIGHT_RAIL_OFF) {
                prefs.setLandscapeRightRailCollapsed(false);
            }
            syncRightPeripheralRail();
            renderDrawerContent();
        }));
        String railHint = (railMode != UuPrefs.RIGHT_RAIL_OFF && prefs.landscapeRightRailCollapsed())
                ? L10n.tr("当前已收起为右侧边缘微把手，轻触或左滑右侧把手即可展开")
                : L10n.tr("横屏时在右侧显示滚轮与鼠标快捷外设，支持右滑或点击收起为微把手");
        TextView railHintTv = UuTheme.label(ctx, railHint, 11f, UuTheme.TEXT_SECONDARY_DARK, false);
        railHintTv.setPadding(0, UuTheme.dp(ctx, 6), 0, 0);
        railCard.addView(railHintTv);
        body.addView(railCard);

        // Viewport helpers
        LinearLayout vpCard = makeCard(ctx);
        addSwitchRow(ctx, vpCard, L10n.tr("自动旋转屏幕"), L10n.tr("手机全屏会话中，开启后画面随手机旋转，不受系统方向锁定影响"),
                actions.isAutoRotateEnabled(), true, checked -> {
                    actions.setAutoRotateEnabled(checked);
                    renderDrawerContent();
                });
        vpCard.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, vpCard, L10n.tr("点击输入框自动弹出键盘"),
                L10n.tr("点按远端可编辑文本框时自动唤起输入法"),
                actions.isAutoKeyboardEnabled(), !actions.isViewOnly(), checked -> {
                    actions.setAutoKeyboardEnabled(checked);
                    renderDrawerContent();
                });
        vpCard.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, vpCard, L10n.tr("自适应防遮挡"), L10n.tr("键盘弹出时根据光标位置智能上移画面"),
                prefs.adaptiveAntiOcclusion(), true, checked -> {
                    prefs.setAdaptiveAntiOcclusion(checked);
                    actions.onEnhancementsUpdated();
                });
        TextView resetZoom = UuTheme.pillButton(ctx, L10n.tr("重置画面缩放至 100%"), false, engine::resetViewportZoom);
        LinearLayout.LayoutParams rzLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rzLp.topMargin = UuTheme.dp(ctx, 6);
        vpCard.addView(resetZoom, rzLp);
        body.addView(vpCard);
    }

    private void buildResolutionsPage(Context ctx, LinearLayout body) {
        RemoteDisplayResolutions.Display curDisp = displayResolutions.display(selectedDisplay);
        if (curDisp == null || curDisp.modes.isEmpty()) {
            LinearLayout emptyCard = makeCard(ctx);
            emptyCard.addView(UuTheme.label(ctx, L10n.tr("当前被控端未上报可选分辨率"), 13, UuTheme.TEXT_SECONDARY_DARK, false));
            body.addView(emptyCard);
            return;
        }
        LinearLayout resCard = makeCard(ctx);
        for (int i = 0; i < curDisp.modes.size(); i++) {
            RemoteDisplayResolutions.Mode m = curDisp.modes.get(i);
            boolean isCurrent = curDisp.current != null && curDisp.current.same(m);
            TextView row = UuTheme.label(ctx,
                    isCurrent ? L10n.format("{0} × {1}  (当前)", m.width, m.height) : (m.width + " × " + m.height),
                    13, isCurrent ? UuTheme.SELECTED_BORDER_BLUE : Color.WHITE, isCurrent);
            row.setFontFeatureSettings("tnum");
            row.setPadding(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 10));
            row.setBackground(UuTheme.rippleRoundRect(ctx,
                    isCurrent ? UuTheme.BRAND_BLUE_TRANSLUCENT : Color.TRANSPARENT, 8, 0, 0));
            row.setOnClickListener(v -> {
                if (!actions.isViewOnly()) {
                    engine.notifyPendingDisplayChange();
                    actions.onSelectResolution(m);
                }
            });
            resCard.addView(row);
            if (i < curDisp.modes.size() - 1) resCard.addView(UuTheme.divider(ctx, true));
        }
        body.addView(resCard);
    }

    private void buildSecurityPage(Context ctx, LinearLayout body) {
        LinearLayout secCard = makeCard(ctx);
        RemotePrivacyScreen ps = session.privacyScreenState();

        if (session.supportsPrivacyScreen() || ps.active()) {
            addSwitchRow(ctx, secCard, L10n.tr("开启被控端隐私屏"), L10n.tr("黑屏隐藏远端显示器画面并阻止被控端键鼠操作"),
                    ps.active(), !actions.isViewOnly() && ps.desktopAvailable(), checked -> {
                        actions.onTogglePrivacyScreen();
                        renderDrawerContent();
                    });
            String warn = ps.feedback(android.os.SystemClock.elapsedRealtime());
            if (!warn.isEmpty()) {
                TextView banner = UuTheme.label(ctx, warn, 12, UuTheme.WARNING_YELLOW_TEXT, false);
                int bp = UuTheme.dp(ctx, 8);
                banner.setPadding(bp, bp, bp, bp);
                banner.setBackground(UuTheme.roundRect(UuTheme.WARNING_YELLOW_BG, UuTheme.dpF(ctx, 7), 0, 0));
                secCard.addView(banner);
            }
            secCard.addView(UuTheme.divider(ctx, true));
        }

        Boolean lockPol = session.lockOnDisconnectPolicy();
        boolean hostLocks = Boolean.TRUE.equals(lockPol);
        addSwitchRow(ctx, secCard, L10n.tr("远程结束后，被控端锁屏"),
                L10n.tr(hostLocks ? "被控端已默认开启断开自动锁屏" : "退出远控时优先锁定远程电脑屏幕"),
                hostLocks || prefs.lockOnDisconnect(), !hostLocks, prefs::setLockOnDisconnect);
        body.addView(secCard);

        LinearLayout clipCard = makeCard(ctx);
        addSwitchRow(ctx, clipCard, L10n.tr("双向自动同步剪贴板"), L10n.tr("仅本次会话有效。开启后可与被控端自动互相复制粘贴文本"),
                actions.isClipboardSyncEnabled(), !actions.isViewOnly(), checked -> {
                    actions.setClipboardSyncEnabled(checked);
                    renderDrawerContent();
                });
        TextView manualClip = UuTheme.pillButton(ctx, L10n.tr("手动编辑 / 发送剪贴板文本"), false, () -> {
            closeControlCenter();
            actions.onOpenManualClipboard();
        });
        LinearLayout.LayoutParams mcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mcLp.topMargin = UuTheme.dp(ctx, 6);
        clipCard.addView(manualClip, mcLp);
        body.addView(clipCard);
    }

    private void buildPeripheralsPage(Context ctx, LinearLayout body) {
        LinearLayout devCard = makeCard(ctx);
        devCard.addView(sectionTitle(ctx, L10n.tr("已连接的实体键鼠外设")));
        List<String> devices = listConnectedPeripherals();
        if (devices.isEmpty()) {
            TextView empty = UuTheme.label(ctx, L10n.tr("当前未检测到外接 USB / 蓝牙键盘或鼠标"), 12, UuTheme.TEXT_MUTED_DARK, false);
            empty.setPadding(0, UuTheme.dp(ctx, 4), 0, UuTheme.dp(ctx, 6));
            devCard.addView(empty);
        } else {
            for (String d : devices) {
                TextView row = UuTheme.label(ctx, "• " + d, 12.5f, Color.WHITE, false);
                row.setPadding(0, UuTheme.dp(ctx, 3), 0, UuTheme.dp(ctx, 3));
                devCard.addView(row);
            }
        }
        body.addView(devCard);

        if (actions.isPhysicalMouseConnected()) {
            body.addView(buildPhysicalMouseSmartCard(ctx));
        }

        LinearLayout remapCard = makeCard(ctx);
        remapCard.addView(sectionTitle(ctx, L10n.tr("实体键盘按键映射")));
        boolean knownHost = hostPlatform != null && !hostPlatform.isEmpty() && !"unknown".equals(hostPlatform);
        if (knownHost && !prefs.keymappingEnabled() && !actions.isViewOnly()) {
            addNavRow(ctx, remapCard, R.drawable.uu_ic_keyboard, L10n.tr("修饰键映射方案"),
                    L10n.tr(actions.isKeyboardMappingCustom() ? "已自定义" : "默认"), () -> {
                        closeControlCenter();
                        actions.onOpenKeyboardMapping();
                    });
            remapCard.addView(UuTheme.divider(ctx, true));
        }
        addSwitchRow(ctx, remapCard, L10n.tr("右 Ctrl 映射为 Win / Cmd"), L10n.tr("方便无 Win 键的外接便携键盘"),
                prefs.rightCtrlToWin(), true, checked -> {
                    prefs.setRightCtrlToWin(checked);
                    actions.onPhysicalKeySettingsUpdated();
                });
        addSwitchRow(ctx, remapCard, L10n.tr("右 Alt 映射为 Esc"), L10n.tr("快速触发远端 Esc 键"),
                prefs.rightAltToEsc(), true, checked -> {
                    prefs.setRightAltToEsc(checked);
                    actions.onPhysicalKeySettingsUpdated();
                });
        addSwitchRow(ctx, remapCard, L10n.tr("左 Alt + Caps 映射为 Tab"), L10n.tr("在 Windows / Linux 被控端替代系统拦截的 Alt+Tab"),
                prefs.leftAltCapsToTab(), true, checked -> {
                    prefs.setLeftAltCapsToTab(checked);
                    actions.onPhysicalKeySettingsUpdated();
                });
        body.addView(remapCard);

        if (session.supportsMicrophoneSharing()) {
            LinearLayout micCard = makeCard(ctx);
            boolean micOn = session.isMicrophoneSharing() || session.microphonePending();
            addSwitchRow(ctx, micCard, L10n.tr("转发本机麦克风到电脑"), L10n.tr("用于远端语音输入或通话"),
                    micOn, !actions.isViewOnly(), checked -> {
                        actions.onToggleMicrophone();
                        renderDrawerContent();
                    });
            addSwitchRow(ctx, micCard, L10n.tr("固定麦克风到顶部快捷栏"), L10n.tr("在控制中心顶部快捷栏常驻显示"),
                    prefs.pinMicrophoneToTopBar(), true, prefs::setPinMicrophoneToTopBar);
            body.addView(micCard);
        }
    }

    private void buildMorePage(Context ctx, LinearLayout body) {
        LinearLayout mainList = makeCard(ctx);
        addNavRow(ctx, mainList, R.drawable.uu_ic_file_transfer, L10n.tr("文件传输"), L10n.tr("双向收发 · 下载"), () -> {
            closeControlCenter();
            actions.onOpenFileTransferPage();
        });
        mainList.addView(UuTheme.divider(ctx, true));
        String rttDetail = latestStats != null ? RemoteNetworkStatistics.latency(latestStats.rtt) : L10n.tr("查看详情");
        liveMoreRttText = addNavRow(ctx, mainList, R.drawable.uu_ic_network, L10n.tr("网络状态"), rttDetail,
                () -> navigateTo(SubPage.NETWORK_STATS));
        mainList.addView(UuTheme.divider(ctx, true));
        addNavRow(ctx, mainList, R.drawable.uu_ic_settings, L10n.tr("高级选项"), L10n.tr("手势 · 悬浮键盘"),
                () -> navigateTo(SubPage.ADVANCED));
        mainList.addView(UuTheme.divider(ctx, true));
        addNavRow(ctx, mainList, R.drawable.uu_ic_guide, L10n.tr("操控指南"), L10n.tr("触控与手势图解"), () -> {
            closeControlCenter();
            actions.onOpenOnboardingGuide();
        });
        body.addView(mainList);

        // Toolbar Auto-Hide Policy
        LinearLayout hideCard = makeCard(ctx);
        hideCard.addView(sectionTitle(ctx, L10n.tr("自动隐藏工具栏")));
        hideCard.addView(makeSegmentedRow(ctx,
                new String[]{L10n.tr("映射时隐藏"), L10n.tr("全局隐藏"), L10n.tr("不隐藏")},
                prefs.toolbarAutoHidePolicy(), true, idx -> {
                    prefs.setToolbarAutoHidePolicy(idx);
                    applyAutoHideRuleOnModeChange();
                }));
        body.addView(hideCard);
    }

    private void buildSystemOpsPage(Context ctx, LinearLayout body) {
        LinearLayout sysCard = makeCard(ctx);
        addNavRow(ctx, sysCard, R.drawable.uu_ic_lock, L10n.tr("锁定桌面"), "", () -> {
            closeControlCenter();
            engine.triggerSystemAction(UuNativeEngine.SYS_LOCK_WORKSTATION);
        });
        sysCard.addView(UuTheme.divider(ctx, true));

        boolean isMac = "macos".equalsIgnoreCase(hostPlatform);
        addNavRow(ctx, sysCard, R.drawable.uu_ic_system_ops,
                L10n.tr(isMac ? "强制退出应用" : "任务管理器"),
                isMac ? "⌘⌥Esc" : "Ctrl+Shift+Esc", () -> {
                    closeControlCenter();
                    engine.triggerSystemAction(UuNativeEngine.SYS_TASK_MANAGER);
                });

        if ("windows".equalsIgnoreCase(hostPlatform)) {
            sysCard.addView(UuTheme.divider(ctx, true));
            addNavRow(ctx, sysCard, R.drawable.uu_ic_security, L10n.tr("安全选项"), "Ctrl+Alt+Del", () -> {
                closeControlCenter();
                engine.triggerSystemAction(UuNativeEngine.SYS_CTRL_ALT_DEL);
            });
        }
        body.addView(sysCard);
    }

    private void buildVkSettingsPage(Context ctx, LinearLayout body) {
        LinearLayout card = makeCard(ctx);
        card.addView(sectionTitle(ctx, L10n.tr("基础设置")));

        card.addView(makeSliderRow(ctx, L10n.tr("键位透明度"), prefs.vkOpacityPct() + "%", 10, 100, prefs.vkOpacityPct(), v -> {
            prefs.setVkOpacityPct(v);
            actions.onVkSettingsUpdated();
        }));
        card.addView(UuTheme.divider(ctx, true));

        int scaleProgress = Math.round(prefs.vkDisplayScale() * 10f);
        card.addView(makeSliderRow(ctx, L10n.tr("按键放大"), String.format(java.util.Locale.ROOT, "%.1fx", prefs.vkDisplayScale()),
                5, 30, scaleProgress, v -> {
                    prefs.setVkDisplayScale(v / 10f);
                    actions.onVkSettingsUpdated();
                }));
        card.addView(UuTheme.divider(ctx, true));

        card.addView(makeSliderRow(ctx, L10n.tr("镜头灵敏度"), prefs.vkCameraSensitivity() + "%", 0, 100, prefs.vkCameraSensitivity(), v -> {
            prefs.setVkCameraSensitivity(v);
            actions.onVkSettingsUpdated();
        }));
        card.addView(UuTheme.divider(ctx, true));

        addSwitchRow(ctx, card, L10n.tr("双指缩放"), L10n.tr("按键映射启用时允许双指捏合缩放画面"),
                prefs.vkPinchZoomEnabled(), true, checked -> {
                    prefs.setVkPinchZoomEnabled(checked);
                    actions.onVkSettingsUpdated();
                });
        body.addView(card);

        LinearLayout feedbackCard = makeCard(ctx);
        feedbackCard.addView(sectionTitle(ctx, L10n.tr("操作反馈")));
        addSwitchRow(ctx, feedbackCard, L10n.tr("点击按键时震动"), L10n.tr("触发触觉震动反馈"),
                prefs.vkClickVibrate(), true, checked -> {
                    prefs.setVkClickVibrate(checked);
                    actions.onVkSettingsUpdated();
                });
        body.addView(feedbackCard);
    }

    private LinearLayout buildPhysicalMouseSmartCard(Context ctx) {
        LinearLayout card = makeCard(ctx);
        boolean locked = actions.isPhysicalPointerLocked();
        int lockState = actions.getSmartMouseLockState();
        int mouseMode = prefs.physicalMouseMode();
        boolean voDisabled = actions.isViewOnly();

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(0, UuTheme.dp(ctx, 2), 0, UuTheme.dp(ctx, 8));
        hdr.addView(UuTheme.label(ctx, L10n.tr("外接鼠标模式"), 13.5f, UuTheme.TEXT_PRIMARY_DARK, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String badgeText = L10n.tr(locked ? "已锁定" : (lockState == 3 ? "已解锁" : "未锁定"));
        int badgeBg = locked ? 0x3334D399 : (lockState == 3 ? 0x33F59E0B : 0x22FFFFFF);
        int badgeInk = locked ? 0xFF34D399 : (lockState == 3 ? 0xFFF59E0B : UuTheme.TEXT_SECONDARY_DARK);
        TextView badge = UuTheme.label(ctx, badgeText, 10.5f, badgeInk, true);
        badge.setPadding(UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 3), UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 3));
        badge.setBackground(UuTheme.roundRect(badgeBg, UuTheme.dpF(ctx, 999), 0, 0));
        hdr.addView(badge);
        card.addView(hdr);

        card.addView(makeSegmentedRow(ctx,
                new String[]{L10n.tr("智能鼠标"), L10n.tr("主控端"), L10n.tr("被控端")},
                mouseMode, !voDisabled, idx -> {
                    if (idx == 2 && !session.supportsRelativeMouse()) {
                        actions.onToast(L10n.tr("当前被控端不支持相对鼠标锁定"));
                        return;
                    }
                    prefs.setPhysicalMouseMode(idx);
                    actions.onSelectPhysicalMouseMode(idx);
                }));

        String desc = switch (mouseMode) {
            case 1 -> L10n.tr("始终本地绘制光标，桌面办公零延迟");
            case 2 -> L10n.tr("始终锁定为相对鼠标，由被控端渲染画面内光标");
            default -> L10n.tr("桌面用主控端低延迟，进游戏自动锁定被控端");
        };
        TextView descTv = UuTheme.label(ctx, desc, 11f, UuTheme.TEXT_SECONDARY_DARK, false);
        descTv.setPadding(0, UuTheme.dp(ctx, 6), 0, UuTheme.dp(ctx, 6));
        card.addView(descTv);

        card.addView(UuTheme.divider(ctx, true));
        int curSpeed = prefs.gameMouseSpeedPercent();
        card.addView(makeSteppedPercentSliderRow(ctx, L10n.tr("游戏鼠标速度"), 20, 300, 10, curSpeed, pct -> {
            prefs.setGameMouseSpeedPercent(pct);
            actions.onGameMouseSpeedChanged(pct);
        }));

        TextView hintTv = UuTheme.label(ctx, L10n.tr("快捷键 Ctrl+Alt+Enter 或轻点悬浮球可解锁鼠标"),
                10.5f, UuTheme.TEXT_MUTED_DARK, false);
        hintTv.setPadding(0, UuTheme.dp(ctx, 2), 0, UuTheme.dp(ctx, 2));
        card.addView(hintTv);
        return card;
    }

    private View makeSteppedPercentSliderRow(Context ctx, String title, int minPct, int maxPct, int step,
                                             int currentPct, java.util.function.IntConsumer onChange) {
        int steps = Math.max(1, (maxPct - minPct) / step);
        int initStep = Math.max(0, Math.min(steps, Math.round((currentPct - minPct) / (float) step)));
        int snappedInit = minPct + initStep * step;

        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, UuTheme.dp(ctx, 6), 0, UuTheme.dp(ctx, 4));

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.addView(UuTheme.label(ctx, title, 12.5f, Color.WHITE, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView valTv = UuTheme.label(ctx, snappedInit + "%", 12f, UuTheme.SELECTED_BORDER_BLUE, true);
        valTv.setFontFeatureSettings("tnum");
        hdr.addView(valTv);
        wrap.addView(hdr);

        android.widget.SeekBar bar = new android.widget.SeekBar(ctx);
        bar.setMax(steps);
        bar.setProgress(initStep);
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                int pct = minPct + p * step;
                valTv.setText(pct + "%");
                onChange.accept(pct);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
        wrap.addView(bar);
        return wrap;
    }

    private View makeSliderRow(Context ctx, String title, String valueLabel, int min, int max, int current,
                               java.util.function.IntConsumer onChange) {
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, UuTheme.dp(ctx, 6), 0, UuTheme.dp(ctx, 6));

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.addView(UuTheme.label(ctx, title, 13, Color.WHITE, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView valTv = UuTheme.label(ctx, valueLabel, 12, UuTheme.SELECTED_BORDER_BLUE, true);
        valTv.setFontFeatureSettings("tnum");
        hdr.addView(valTv);
        wrap.addView(hdr);

        android.widget.SeekBar bar = new android.widget.SeekBar(ctx);
        bar.setMax(max - min);
        bar.setProgress(Math.max(0, Math.min(max - min, current - min)));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                int v = min + p;
                onChange.accept(v);
                if (valueLabel.endsWith("%")) valTv.setText(v + "%");
                else if (valueLabel.endsWith("x")) valTv.setText(String.format(java.util.Locale.ROOT, "%.1fx", v / 10f));
                else valTv.setText(String.valueOf(v));
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
        wrap.addView(bar);
        return wrap;
    }

    private void buildNetworkStatsPage(Context ctx, LinearLayout body) {
        LinearLayout card = makeCard(ctx);
        liveNetworkRowsHost = card;
        populateNetworkStatsRows(ctx, card, latestStats);
        body.addView(card);

        LinearLayout hudCard = makeCard(ctx);
        addSwitchRow(ctx, hudCard, L10n.tr("常驻显示网络状态"), L10n.tr("在画面左上角显示实时延迟与帧率浮窗"),
                prefs.showNetworkHud(), true, checked -> {
                    prefs.setShowNetworkHud(checked);
                    actions.onEnhancementsUpdated();
                });
        body.addView(hudCard);
    }

    private void populateNetworkStatsRows(Context ctx, LinearLayout card, RemoteNetworkStatistics.Snapshot s) {
        if (s == null) {
            card.removeAllViews();
            liveNetworkRttHeaderText = null;
            liveNetworkValueViews = null;
            card.addView(UuTheme.label(ctx, L10n.tr("正在采集实时链路数据…"), 13, UuTheme.TEXT_SECONDARY_DARK, false));
            return;
        }
        RemoteNetworkStatistics.Report rep = s.report;
        RemoteNetworkStatistics.Traffic videoTraffic = (rep != null && rep.traffic.length > 0) ? rep.traffic[0] : null;
        RemoteNetworkStatistics.Traffic totalTraffic = (rep != null && rep.traffic.length > 3) ? rep.traffic[3] : null;

        String rttHeader = "  " + L10n.format("网络延时：{0}", RemoteNetworkStatistics.latency(s.rtt));
        String[][] rows = {
                {L10n.tr("端到端帧延时"), RemoteNetworkStatistics.latency(s.latency)},
                {L10n.tr("实时帧率"), s.fps + " FPS (" + s.resolution() + ")"},
                {L10n.tr("视频接收码率"), videoTraffic != null ? RemoteNetworkStatistics.bitrate(videoTraffic.inbound) : "—"},
                {L10n.tr("总下行 / 上行"), (totalTraffic != null ? RemoteNetworkStatistics.bitrate(totalTraffic.inbound) : "—")
                        + " / " + (totalTraffic != null ? RemoteNetworkStatistics.bitrate(totalTraffic.outbound) : "—")},
                {L10n.tr("视频丢包率"), videoTraffic != null ? RemoteNetworkStatistics.loss(videoTraffic.loss) : "—"},
                {L10n.tr("加密通道"), s.mode() + ((rep != null && rep.srtp) ? " · SRTP" : "")},
                {L10n.tr("远端编码"), s.remoteEncoder.isEmpty() ? "—" : s.remoteEncoder},
                {L10n.tr("本地解码"), s.localDecoder.isEmpty() ? "—" : s.localDecoder},
        };

        // Update existing views in-place to keep scroll position and layout rock-steady on 1Hz ticks
        if (liveNetworkRttHeaderText != null && liveNetworkValueViews != null
                && liveNetworkValueViews.length == rows.length) {
            liveNetworkRttHeaderText.setText(rttHeader);
            for (int i = 0; i < rows.length; i++) {
                liveNetworkValueViews[i].setText(rows[i][1]);
            }
            return;
        }

        card.removeAllViews();
        // Top highlight RTT header matching UU Network page
        LinearLayout topRtt = new LinearLayout(ctx);
        topRtt.setOrientation(LinearLayout.HORIZONTAL);
        topRtt.setGravity(Gravity.CENTER_VERTICAL);
        topRtt.setPadding(0, UuTheme.dp(ctx, 2), 0, UuTheme.dp(ctx, 8));
        topRtt.addView(UuTheme.iconView(ctx, R.drawable.uu_ic_network, 0xFF4CDB90, 18));
        TextView rttTv = UuTheme.label(ctx, rttHeader, 14, Color.WHITE, true);
        LiquidGlass.applyMono(rttTv, 14f, true);
        liveNetworkRttHeaderText = rttTv;
        topRtt.addView(rttTv);
        card.addView(topRtt);
        card.addView(UuTheme.divider(ctx, true));

        liveNetworkValueViews = new TextView[rows.length];
        for (int i = 0; i < rows.length; i++) {
            LinearLayout r = new LinearLayout(ctx);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, UuTheme.dp(ctx, 5), 0, UuTheme.dp(ctx, 5));
            TextView k = UuTheme.label(ctx, rows[i][0], 12f, UuTheme.TEXT_SECONDARY_DARK, false);
            TextView v = UuTheme.label(ctx, rows[i][1], 12f, Color.WHITE, true);
            LiquidGlass.applyMono(v, 12f, true);
            v.setGravity(Gravity.END);
            liveNetworkValueViews[i] = v;
            r.addView(k, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 108), ViewGroup.LayoutParams.WRAP_CONTENT));
            r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(r);
        }
    }

    private void buildAdvancedPage(Context ctx, LinearLayout body) {
        LinearLayout card = makeCard(ctx);
        card.addView(sectionTitle(ctx, L10n.tr("交互增强开关")));
        addSwitchRow(ctx, card, L10n.tr("单指长按 (300ms) 触发右键"),
                L10n.tr("关闭时保持默认单指长按左键拖拽，双指短按触发右键"),
                prefs.longPressRightClick(), true, checked -> {
                    prefs.setLongPressRightClick(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, card, L10n.tr("启用悬浮可缩放电脑键盘"),
                L10n.tr("在“电脑键盘”页使用可自由拖动与 75%–100% 缩放的悬浮比例键盘"),
                prefs.floatingPcKeyboard(), true, checked -> {
                    prefs.setFloatingPcKeyboard(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, card, L10n.tr("修饰键双击或上滑持久锁定"),
                L10n.tr("组合键模式下支持双击或上滑 48dp 持久锁定 Ctrl/Shift/Alt/Win"),
                prefs.persistentModifierLock(), true, checked -> {
                    prefs.setPersistentModifierLock(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, card, L10n.tr("翻转滚轮方向"),
                L10n.tr("反转双指滚动、虚拟鼠标滚轮与实体鼠标滚轮的垂直方向"),
                prefs.invertWheel(), true, checked -> {
                    prefs.setInvertWheel(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        card.addView(sectionTitle(ctx, L10n.tr("虚拟鼠标交互模式")));
        int vmStyle = prefs.virtualMouseStyle();
        card.addView(makeSegmentedRow(ctx,
                new String[]{L10n.tr("自由光标"), L10n.tr("指针居中拖画面")},
                vmStyle, true, idx -> {
                    prefs.setVirtualMouseStyle(idx);
                    actions.onEnhancementsUpdated();
                }));
        String vmStyleDesc = vmStyle == 1
                ? L10n.tr("指针固定在视野中心，滑动虚拟鼠标直接平移画面")
                : L10n.tr("自由移动远程光标，光标到达边缘时平滑跟进画面");
        TextView vmDescTv = UuTheme.label(ctx, vmStyleDesc, 11f, UuTheme.TEXT_SECONDARY_DARK, false);
        vmDescTv.setPadding(0, UuTheme.dp(ctx, 6), 0, UuTheme.dp(ctx, 2));
        card.addView(vmDescTv);
        body.addView(card);
    }

    private String formatDetailedNetworkStats(RemoteNetworkStatistics.Snapshot s) {
        if (s == null) return L10n.tr("正在采集实时链路数据…");
        RemoteNetworkStatistics.Report rep = s.report;
        RemoteNetworkStatistics.Traffic videoTraffic = (rep != null && rep.traffic.length > 0) ? rep.traffic[0] : null;
        RemoteNetworkStatistics.Traffic totalTraffic = (rep != null && rep.traffic.length > 3) ? rep.traffic[3] : null;
        return L10n.format(
                "连接方式：{0}{1}\n网络往返延迟 (RTT)：{2}\n实时渲染帧率：{3} FPS ({4})\n端到端画面延迟：{5}\n视频接收码率：{6}\n总下行 / 上行码率：{7} / {8}\n视频丢包率：{9}\n远端编码 / 本地解码：{10} / {11}",
                s.mode(),
                (rep != null && rep.srtp) ? (" · " + L10n.tr("SRTP 加密")) : "",
                RemoteNetworkStatistics.latency(s.rtt),
                s.fps,
                s.resolution(),
                RemoteNetworkStatistics.latency(s.latency),
                videoTraffic != null ? RemoteNetworkStatistics.bitrate(videoTraffic.inbound) : "—",
                totalTraffic != null ? RemoteNetworkStatistics.bitrate(totalTraffic.inbound) : "—",
                totalTraffic != null ? RemoteNetworkStatistics.bitrate(totalTraffic.outbound) : "—",
                videoTraffic != null ? RemoteNetworkStatistics.loss(videoTraffic.loss) : "—",
                s.remoteEncoder.isEmpty() ? "—" : s.remoteEncoder,
                s.localDecoder.isEmpty() ? "—" : s.localDecoder);
    }

    private List<String> listConnectedPeripherals() {
        List<String> list = new ArrayList<>();
        InputManager im = getContext().getSystemService(InputManager.class);
        if (im == null) return list;
        for (int id : im.getInputDeviceIds()) {
            InputDevice dev = im.getInputDevice(id);
            if (dev == null || dev.isVirtual()) continue;
            int src = dev.getSources();
            boolean isMouse = (src & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                    || (src & InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD;
            boolean isKb = (src & InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD
                    && dev.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC;
            if (isMouse || isKb) {
                String tag = L10n.tr((isMouse && isKb) ? "键鼠一体" : (isMouse ? "鼠标/触控板" : "实体键盘"));
                list.add(dev.getName() + " (" + tag + ")");
            }
        }
        return list;
    }

    // =========================================================================
    // UI Component Helpers
    // =========================================================================
    private LinearLayout makeCard(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = UuTheme.dp(ctx, 12);
        card.setPadding(p, UuTheme.dp(ctx, 9), p, UuTheme.dp(ctx, 9));
        card.setBackground(LiquidGlass.drawerInsetCardDrawable(ctx, LiquidGlass.R_LG));
        card.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UuTheme.dp(ctx, 10);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView sectionTitle(Context ctx, String text) {
        TextView tv = UuTheme.label(ctx, text, 11.5f, UuTheme.TEXT_SECONDARY_DARK, true);
        tv.setPadding(0, UuTheme.dp(ctx, 3), 0, UuTheme.dp(ctx, 7));
        return tv;
    }

    private View makeQuickTile(Context ctx, String title, int iconRes, int iconTint,
                               boolean active, Runnable onClick) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        boolean danger = (iconTint == UuTheme.DANGER_RED);
        box.setBackground(active
                ? LiquidGlass.accentGlassButtonDrawable(ctx, 0xFF5C94FA, LiquidGlass.R_MD)
                : (danger ? LiquidGlass.coralGlassButtonDrawable(ctx, LiquidGlass.R_MD)
                        : LiquidGlass.darkSecondaryGlassButtonDrawable(ctx, LiquidGlass.R_MD)));
        int p = UuTheme.dp(ctx, 8);
        box.setPadding(p, p, p, p);

        box.addView(UuTheme.iconView(ctx, iconRes, active ? Color.WHITE : iconTint, 21));
        TextView tv = UuTheme.label(ctx, title, 10.5f,
                danger ? UuTheme.DANGER_RED : UuTheme.TEXT_PRIMARY_DARK, active);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = UuTheme.dp(ctx, 5);
        box.addView(tv, tLp);
        LiquidGlass.attachPressFeedback(box, false);
        box.setOnClickListener(v -> onClick.run());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 66), UuTheme.dp(ctx, 62));
        lp.setMarginEnd(UuTheme.dp(ctx, 8));
        box.setLayoutParams(lp);
        return box;
    }

    private void addSwitchRow(Context ctx, LinearLayout parent, String title, String subtitle,
                              boolean checked, boolean enabled, java.util.function.Consumer<Boolean> onToggle) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 8));

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(UuTheme.label(ctx, title, 13.5f, enabled ? UuTheme.TEXT_PRIMARY_DARK : UuTheme.TEXT_MUTED_DARK, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = UuTheme.label(ctx, subtitle, 11f, UuTheme.TEXT_SECONDARY_DARK, false);
            sub.setPadding(0, UuTheme.dp(ctx, 2), UuTheme.dp(ctx, 8), 0);
            col.addView(sub);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LiquidGlass.GlassSwitch sw = new LiquidGlass.GlassSwitch(ctx, true);
        sw.setContentDescription(title);
        sw.setChecked(checked, false, false);
        sw.setEnabled(enabled);
        sw.setOnCheckedChangeListener((btn, val) -> onToggle.accept(val));
        row.addView(sw);
        parent.addView(row);
    }

    private TextView addNavRow(Context ctx, LinearLayout parent, int iconRes, String title,
                           String detail, Runnable onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pv = UuTheme.dp(ctx, 10);
        row.setPadding(UuTheme.dp(ctx, 4), pv, UuTheme.dp(ctx, 4), pv);
        row.setBackground(UuTheme.rippleRoundRect(ctx, Color.TRANSPARENT, 8, 0, 0));

        row.addView(UuTheme.iconView(ctx, iconRes, Color.WHITE, 19));
        TextView t = UuTheme.label(ctx, title, 13.5f, Color.WHITE, true);
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = UuTheme.dp(ctx, 10);
        tLp.rightMargin = UuTheme.dp(ctx, 6);
        row.addView(t, tLp);

        TextView detailTv = null;
        if (detail != null && !detail.isEmpty()) {
            detailTv = UuTheme.label(ctx, detail, 11.5f, UuTheme.TEXT_SECONDARY_DARK, false);
            detailTv.setMaxLines(1);
            detailTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            detailTv.setMaxWidth(UuTheme.dp(ctx, 136));
            detailTv.setFontFeatureSettings("tnum");
            row.addView(detailTv);
        }
        ImageView chev = UuTheme.iconView(ctx, R.drawable.uu_ic_chevron_right, UuTheme.TEXT_MUTED_DARK, 16);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 16), UuTheme.dp(ctx, 16));
        cLp.leftMargin = UuTheme.dp(ctx, 4);
        row.addView(chev, cLp);

        row.setOnClickListener(v -> onClick.run());
        parent.addView(row);
        return detailTv;
    }

    private View makeSegmentedRow(Context ctx, String[] options, int selectedIdx,
                                  boolean enabled, java.util.function.IntConsumer onSelect) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        int p = UuTheme.dp(ctx, 3);
        bar.setPadding(p, p, p, p);
        bar.setBackground(UuTheme.roundRect(0x47000000, UuTheme.dpF(ctx, LiquidGlass.R_SM),
                Math.max(1, UuTheme.dp(ctx, 0.5f)), 0x14FFFFFF));

        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            boolean sel = (i == selectedIdx);
            TextView chip = UuTheme.label(ctx, options[i], 12,
                    !enabled ? UuTheme.TEXT_MUTED_DARK : (sel ? UuTheme.TEXT_PRIMARY_DARK : UuTheme.TEXT_SECONDARY_DARK), sel);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 7));
            if (sel) {
                chip.setBackground(LiquidGlass.accentGlassButtonDrawable(ctx, 0xFF5C94FA, LiquidGlass.R_XS));
            }
            if (enabled) {
                chip.setOnClickListener(v -> {
                    if (idx != selectedIdx) {
                        onSelect.accept(idx);
                        renderDrawerContent();
                    }
                });
            }
            bar.addView(chip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return bar;
    }

    // =========================================================================
    // 42dp Draggable 4-Edge Snap & Idle-Peek Liquid Glass Floating Ball
    // =========================================================================
    private final class FloatingBallView extends FrameLayout {
        private static final float DRAG_THRESHOLD_PX = 50f;
        private static final long SNAP_DURATION_MS = 400L;
        private static final long IDLE_DELAY_MS = 2000L;

        private final Runnable idleRunnable = this::enterIdlePeek;
        private ValueAnimator snapAnimator;
        private float downRawX, downRawY;
        private float startTx, startTy;
        private boolean dragging = false;
        private boolean isPeeking = false;

        FloatingBallView(Context ctx) {
            super(ctx);
            setBackground(LiquidGlass.opticalOrb(ctx, 999, 0xFF5C94FA, 0.24f));
            setClipToOutline(true);
            setElevation(UuTheme.dpF(ctx, 10));

            ImageView ic = UuTheme.iconView(ctx, R.drawable.uu_ic_floating_ball, UuTheme.TEXT_PRIMARY_DARK, 22);
            LayoutParams lp = new LayoutParams(UuTheme.dp(ctx, 22), UuTheme.dp(ctx, 22), Gravity.CENTER);
            addView(ic, lp);
        }

        void scheduleIdleFade() {
            handler.removeCallbacks(idleRunnable);
            handler.postDelayed(idleRunnable, IDLE_DELAY_MS);
        }

        private void wakeFromIdle() {
            handler.removeCallbacks(idleRunnable);
            animate().cancel();
            setAlpha(1.0f);
            if (isPeeking) {
                isPeeking = false;
                snapToSavedEdge(false);
            }
        }

        private void enterIdlePeek() {
            if (getVisibility() != VISIBLE || dragging) return;
            int parentW = UuNavAndControlCenter.this.getWidth();
            int parentH = UuNavAndControlCenter.this.getHeight();
            int size = getWidth() > 0 ? getWidth() : UuTheme.dp(getContext(), 40);
            if (parentW <= 0 || parentH <= 0) return;

            isPeeking = true;
            int edge = prefs.floatingBallEdge();
            float half = size * 0.34f;
            float targetX = getTranslationX();
            float targetY = getTranslationY();
            switch (edge) {
                case 0 -> targetX = -half;
                case 1 -> targetX = parentW - size + half;
                case 2 -> targetY = -half;
                case 3 -> targetY = parentH - size + half;
            }
            animate().alpha(0.62f).translationX(targetX).translationY(targetY).setDuration(240).start();
        }

        void snapToSavedEdge(boolean animated) {
            int parentW = UuNavAndControlCenter.this.getWidth();
            int parentH = UuNavAndControlCenter.this.getHeight();
            int size = getWidth() > 0 ? getWidth() : UuTheme.dp(getContext(), 40);
            if (parentW <= size || parentH <= size) return;

            int edge = prefs.floatingBallEdge();
            float ratio = prefs.floatingBallRatio();
            int margin = UuTheme.dp(getContext(), 4);

            float tx, ty;
            switch (edge) {
                case 0 -> { // Left
                    tx = margin;
                    ty = ratio * (parentH - size);
                }
                case 2 -> { // Top
                    tx = ratio * (parentW - size);
                    ty = margin;
                }
                case 3 -> { // Bottom
                    tx = ratio * (parentW - size);
                    ty = parentH - size - margin;
                }
                default -> { // Right (1)
                    tx = parentW - size - margin;
                    ty = ratio * (parentH - size);
                }
            }
            if (!animated) {
                setTranslationX(tx);
                setTranslationY(ty);
                return;
            }
            if (snapAnimator != null) snapAnimator.cancel();
            final float fromX = getTranslationX();
            final float fromY = getTranslationY();
            snapAnimator = ValueAnimator.ofFloat(0f, 1f);
            snapAnimator.setDuration(SNAP_DURATION_MS);
            snapAnimator.setInterpolator(new DecelerateInterpolator());
            snapAnimator.addUpdateListener(anim -> {
                float f = (float) anim.getAnimatedValue();
                setTranslationX(fromX + (tx - fromX) * f);
                setTranslationY(fromY + (ty - fromY) * f);
            });
            snapAnimator.start();
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int parentW = UuNavAndControlCenter.this.getWidth();
            int parentH = UuNavAndControlCenter.this.getHeight();
            int size = getWidth() > 0 ? getWidth() : UuTheme.dp(getContext(), 40);

            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    if (snapAnimator != null) snapAnimator.cancel();
                    wakeFromIdle();
                    downRawX = ev.getRawX();
                    downRawY = ev.getRawY();
                    startTx = getTranslationX();
                    startTy = getTranslationY();
                    dragging = false;
                    return true;
                }
                case MotionEvent.ACTION_MOVE -> {
                    float dx = ev.getRawX() - downRawX;
                    float dy = ev.getRawY() - downRawY;
                    if (!dragging && Math.hypot(dx, dy) > DRAG_THRESHOLD_PX) {
                        dragging = true;
                    }
                    if (dragging && parentW > size && parentH > size) {
                        setTranslationX(Math.max(0, Math.min(parentW - size, startTx + dx)));
                        setTranslationY(Math.max(0, Math.min(parentH - size, startTy + dy)));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging && ev.getActionMasked() == MotionEvent.ACTION_UP) {
                        // Tap opens Control Center + restores Primary Navigation Bar
                        openControlCenter();
                    } else if (parentW > size && parentH > size) {
                        float cx = getTranslationX() + size / 2f;
                        float cy = getTranslationY() + size / 2f;
                        float dLeft = cx;
                        float dRight = parentW - cx;
                        float dTop = cy;
                        float dBottom = parentH - cy;
                        float minD = Math.min(Math.min(dLeft, dRight), Math.min(dTop, dBottom));
                        int edge;
                        float ratio;
                        if (minD == dLeft) {
                            edge = 0;
                            ratio = getTranslationY() / Math.max(1f, parentH - size);
                        } else if (minD == dRight) {
                            edge = 1;
                            ratio = getTranslationY() / Math.max(1f, parentH - size);
                        } else if (minD == dTop) {
                            edge = 2;
                            ratio = getTranslationX() / Math.max(1f, parentW - size);
                        } else {
                            edge = 3;
                            ratio = getTranslationX() / Math.max(1f, parentW - size);
                        }
                        prefs.saveFloatingBallPlacement(edge, ratio);
                        snapToSavedEdge(true);
                        scheduleIdleFade();
                    }
                    dragging = false;
                    return true;
                }
            }
            return false;
        }
    }

    // =========================================================================
    // Landscape Right-Edge Peripheral Quick Rail (Layer 5b)
    // Modes: 1 = 仅滚轮 (Scroll-only), 2 = 外设条 (右键 + 滚轮 + 拖拽)
    // Collapses smoothly into a slim translucent right-edge micro-handle.
    // =========================================================================
    @SuppressLint("ViewConstructor")
    private final class LandscapeRightPeripheralRail extends FrameLayout {
        private static final int SKY_ACCENT = 0xFF38BDF8;
        private static final int SKY_DEEP = 0xFF0EA5E9;
        private static final int SKY_FILL_ACTIVE = 0x3D38BDF8;
        private static final int SKY_STROKE_ACTIVE = 0x9938BDF8;
        private static final long HANDLE_IDLE_DELAY_MS = 2000L;

        private boolean rightButtonHeld = false;
        private boolean dragLocked = false;
        private int renderedMode = -1;
        private boolean renderedCollapsed = false;
        private int renderedAvailH = -1;

        private LinearLayout rightBtnCell = null;
        private RightClickMouseIconView rightBtnIcon = null;
        private TextView rightBtnLabel = null;
        private LinearLayout dragBtnCell = null;
        private DragLockIconView dragBtnIcon = null;
        private TextView dragBtnLabel = null;
        private View microHandleVisual = null;
        private ScrollGrooveView activeScrollGroove = null;

        private final Runnable handleIdleRunnable = () -> {
            if (microHandleVisual != null && prefs.landscapeRightRailCollapsed()) {
                microHandleVisual.animate().alpha(0.50f).setDuration(240).start();
            }
        };

        LandscapeRightPeripheralRail(Context context) {
            super(context);
            setClipChildren(false);
            setClipToPadding(false);
        }

        private boolean shouldBeVisible() {
            return isLandscape
                    && prefs.landscapeRightRailMode() != UuPrefs.RIGHT_RAIL_OFF
                    && !actions.isViewOnly()
                    && !prefs.keymappingEnabled()
                    && !actions.isKeyboardPanelVisible()
                    && !actions.isPhysicalMouseConnected();
        }

        void syncVisibilityAndLayout() {
            if (!shouldBeVisible()) {
                handler.removeCallbacks(handleIdleRunnable);
                releaseActiveButtons();
                if (getVisibility() != GONE) {
                    setVisibility(GONE);
                }
                return;
            }

            Context ctx = getContext();
            int mode = prefs.landscapeRightRailMode();
            boolean collapsed = prefs.landscapeRightRailCollapsed();
            if (collapsed || mode != UuPrefs.RIGHT_RAIL_FULL) {
                releaseActiveButtons();
            }

            int edgeR = Math.max(UuTheme.dp(ctx, 10), safeR + UuTheme.dp(ctx, 4));
            int edgeT = Math.max(UuTheme.dp(ctx, 8), safeT + UuTheme.dp(ctx, 4));
            int edgeB = Math.max(UuTheme.dp(ctx, 8), safeB + UuTheme.dp(ctx, 4));
            int parentH = UuNavAndControlCenter.this.getHeight();
            int availH = parentH > 0
                    ? Math.max(UuTheme.dp(ctx, 200), parentH - edgeT - edgeB)
                    : UuTheme.dp(ctx, 276);

            boolean needRebuild = (renderedMode != mode)
                    || (renderedCollapsed != collapsed)
                    || (Math.abs(renderedAvailH - availH) > UuTheme.dp(ctx, 8))
                    || getChildCount() == 0;

            if (needRebuild) {
                renderedMode = mode;
                renderedCollapsed = collapsed;
                renderedAvailH = availH;
                rebuildContent(ctx, mode, collapsed, availH);
            }

            int rightMargin = collapsed
                    ? (safeR > 0 ? Math.max(UuTheme.dp(ctx, 10), safeR + UuTheme.dp(ctx, 2)) : UuTheme.dp(ctx, 6))
                    : edgeR;
            LayoutParams lp = (LayoutParams) getLayoutParams();
            if (lp == null) {
                lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                        Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            }
            if (lp.rightMargin != rightMargin || lp.gravity != (Gravity.RIGHT | Gravity.CENTER_VERTICAL)) {
                lp.gravity = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
                lp.rightMargin = rightMargin;
                setLayoutParams(lp);
            }

            if (getVisibility() != VISIBLE) {
                setVisibility(VISIBLE);
            }
            if (collapsed) {
                scheduleHandleIdle();
            } else {
                handler.removeCallbacks(handleIdleRunnable);
            }
        }

        private void rebuildContent(Context ctx, int mode, boolean collapsed, int availH) {
            removeAllViews();
            rightBtnCell = null;
            rightBtnIcon = null;
            rightBtnLabel = null;
            dragBtnCell = null;
            dragBtnIcon = null;
            dragBtnLabel = null;
            microHandleVisual = null;

            if (collapsed) {
                addView(buildCollapsedMicroHandle(ctx));
            } else if (mode == UuPrefs.RIGHT_RAIL_SCROLL_ONLY) {
                addView(buildScrollOnlyRail(ctx, availH));
            } else {
                addView(buildFullPeripheralRail(ctx, availH));
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        private View buildFullPeripheralRail(Context ctx, int availH) {
            int railW = UuTheme.dp(ctx, 44);
            int railH = Math.min(availH, UuTheme.dp(ctx, 276));

            LinearLayout shell = new LinearLayout(ctx);
            shell.setOrientation(LinearLayout.VERTICAL);
            shell.setGravity(Gravity.CENTER_HORIZONTAL);
            int pH = UuTheme.dp(ctx, 3);
            int pV = UuTheme.dp(ctx, 5);
            shell.setPadding(pH, pV, pH, pV);
            shell.setBackground(LiquidGlass.dockGlass(ctx, LiquidGlass.R_LG));
            shell.setClipToOutline(true);
            shell.setElevation(UuTheme.dpF(ctx, 8));
            shell.setClickable(true);

            // 1. Top: Right-Click / Press-Hold button
            rightBtnCell = new LinearLayout(ctx);
            rightBtnCell.setOrientation(LinearLayout.VERTICAL);
            rightBtnCell.setGravity(Gravity.CENTER);
            rightBtnIcon = new RightClickMouseIconView(ctx);
            rightBtnCell.addView(rightBtnIcon, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 16), UuTheme.dp(ctx, 16)));
            rightBtnLabel = UuTheme.label(ctx, L10n.tr("右键"), 9.5f, Color.WHITE, false);
            rightBtnLabel.setGravity(Gravity.CENTER);
            rightBtnLabel.setMaxLines(1);
            LinearLayout.LayoutParams rlLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlLp.topMargin = UuTheme.dp(ctx, 2);
            rightBtnCell.addView(rightBtnLabel, rlLp);
            updateRightButtonVisual();
            rightBtnCell.setOnTouchListener((v, ev) -> {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        if (!rightButtonHeld) {
                            rightButtonHeld = true;
                            updateRightButtonVisual();
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                            engine.onVirtualMouseButton(2, true);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (rightButtonHeld) {
                            rightButtonHeld = false;
                            updateRightButtonVisual();
                            engine.onVirtualMouseButton(2, false);
                        }
                        return true;
                    }
                }
                return true;
            });
            shell.addView(rightBtnCell, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 40)));

            shell.addView(makeHairline(ctx));

            // 2. Middle Hero: Tactile Scroll Wheel Track
            View scrollSection = buildScrollSection(ctx);
            LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            shell.addView(scrollSection, scLp);

            shell.addView(makeHairline(ctx));

            // 3. Bottom: Drag-Lock Toggle Button (Left-button hold lock)
            dragBtnCell = new LinearLayout(ctx);
            dragBtnCell.setOrientation(LinearLayout.VERTICAL);
            dragBtnCell.setGravity(Gravity.CENTER);
            dragBtnIcon = new DragLockIconView(ctx);
            dragBtnCell.addView(dragBtnIcon, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 16), UuTheme.dp(ctx, 16)));
            dragBtnLabel = UuTheme.label(ctx, L10n.tr("拖拽"), 9.5f, Color.WHITE, false);
            dragBtnLabel.setGravity(Gravity.CENTER);
            dragBtnLabel.setMaxLines(1);
            LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlLp.topMargin = UuTheme.dp(ctx, 2);
            dragBtnCell.addView(dragBtnLabel, dlLp);
            updateDragButtonVisual();
            dragBtnCell.setOnClickListener(v -> {
                dragLocked = !dragLocked;
                updateDragButtonVisual();
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                engine.onVirtualMouseButton(1, dragLocked);
            });
            shell.addView(dragBtnCell, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 40)));

            shell.addView(makeHairline(ctx));

            // 4. Compact Collapse Chevron
            FrameLayout collapseBtn = new FrameLayout(ctx);
            collapseBtn.setContentDescription(L10n.tr("收起右侧外设条"));
            ChevronIconView chev = new ChevronIconView(ctx, ChevronIconView.DIR_RIGHT, 0xB0FFFFFF);
            collapseBtn.addView(chev, new LayoutParams(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 10), Gravity.CENTER));
            collapseBtn.setOnClickListener(v -> collapseRail());
            shell.addView(collapseBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 20)));

            shell.setLayoutParams(new LayoutParams(railW, railH));
            return shell;
        }

        private View buildScrollOnlyRail(Context ctx, int availH) {
            int railW = UuTheme.dp(ctx, 36);
            int trackH = Math.min(Math.max(UuTheme.dp(ctx, 132), availH - UuTheme.dp(ctx, 54)), UuTheme.dp(ctx, 192));

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setClipChildren(false);

            LinearLayout capsule = new LinearLayout(ctx);
            capsule.setOrientation(LinearLayout.VERTICAL);
            capsule.setGravity(Gravity.CENTER_HORIZONTAL);
            capsule.setPadding(UuTheme.dp(ctx, 3), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 3), UuTheme.dp(ctx, 6));
            capsule.setBackground(LiquidGlass.dockGlass(ctx, LiquidGlass.R_LG));
            capsule.setClipToOutline(true);
            capsule.setElevation(UuTheme.dpF(ctx, 8));
            capsule.setClickable(true);
            capsule.addView(buildScrollSection(ctx), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            col.addView(capsule, new LinearLayout.LayoutParams(railW, trackH));

            int btnSize = UuTheme.dp(ctx, 30);
            FrameLayout collapseCircle = new FrameLayout(ctx);
            collapseCircle.setContentDescription(L10n.tr("收起右侧滚轮条"));
            collapseCircle.setBackground(LiquidGlass.dockGlass(ctx, 15));
            collapseCircle.setClipToOutline(true);
            collapseCircle.setElevation(UuTheme.dpF(ctx, 6));
            ChevronIconView chev = new ChevronIconView(ctx, ChevronIconView.DIR_RIGHT, 0xD4FFFFFF);
            collapseCircle.addView(chev, new LayoutParams(UuTheme.dp(ctx, 11), UuTheme.dp(ctx, 11), Gravity.CENTER));
            LiquidGlass.attachPressFeedback(collapseCircle, true);
            collapseCircle.setOnClickListener(v -> collapseRail());
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(btnSize, btnSize);
            cLp.topMargin = UuTheme.dp(ctx, 8);
            col.addView(collapseCircle, cLp);

            return col;
        }

        @SuppressLint("ClickableViewAccessibility")
        private View buildCollapsedMicroHandle(Context ctx) {
            int hitW = UuTheme.dp(ctx, 32);
            int hitH = UuTheme.dp(ctx, 76);
            int pillW = UuTheme.dp(ctx, 16);
            int pillH = UuTheme.dp(ctx, 54);

            FrameLayout hitBox = new FrameLayout(ctx);
            hitBox.setContentDescription(L10n.tr("展开右侧外设条"));
            hitBox.setClickable(true);

            LinearLayout pill = new LinearLayout(ctx);
            pill.setOrientation(LinearLayout.VERTICAL);
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(UuTheme.roundRect(
                    0xBD142136,
                    UuTheme.dpF(ctx, 8),
                    Math.max(1, UuTheme.dp(ctx, 0.7f)),
                    0x3DFFFFFF));
            pill.setElevation(UuTheme.dpF(ctx, 5));

            View accentBar = new View(ctx);
            accentBar.setBackground(UuTheme.roundRect(0xD938BDF8, UuTheme.dpF(ctx, 2), 0, 0));
            pill.addView(accentBar, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 2.5f), UuTheme.dp(ctx, 10)));

            ChevronIconView chev = new ChevronIconView(ctx, ChevronIconView.DIR_LEFT, 0xE6FFFFFF);
            LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 9), UuTheme.dp(ctx, 9));
            chevLp.topMargin = UuTheme.dp(ctx, 4);
            pill.addView(chev, chevLp);

            hitBox.addView(pill, new LayoutParams(pillW, pillH, Gravity.RIGHT | Gravity.CENTER_VERTICAL));
            microHandleVisual = pill;

            final float[] downX = new float[1];
            final float[] downY = new float[1];
            final boolean[] swiped = new boolean[1];
            final float expandSwipePx = UuTheme.dpF(ctx, 14);
            final float tapSlopPx = UuTheme.dpF(ctx, 10);

            hitBox.setOnTouchListener((v, ev) -> {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        wakeHandle();
                        downX[0] = ev.getRawX();
                        downY[0] = ev.getRawY();
                        swiped[0] = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        float dx = ev.getRawX() - downX[0];
                        if (!swiped[0] && dx < -expandSwipePx) {
                            swiped[0] = true;
                            expandRail();
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP -> {
                        if (!swiped[0]) {
                            float dx = ev.getRawX() - downX[0];
                            float dy = ev.getRawY() - downY[0];
                            if (Math.hypot(dx, dy) <= tapSlopPx || dx < -expandSwipePx) {
                                expandRail();
                            } else {
                                scheduleHandleIdle();
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_CANCEL -> {
                        scheduleHandleIdle();
                        return true;
                    }
                }
                return true;
            });

            hitBox.setLayoutParams(new LayoutParams(hitW, hitH));
            return hitBox;
        }

        private View buildScrollSection(Context ctx) {
            LinearLayout sec = new LinearLayout(ctx);
            sec.setOrientation(LinearLayout.VERTICAL);
            sec.setGravity(Gravity.CENTER_HORIZONTAL);

            TextView caption = UuTheme.label(ctx, L10n.tr("滚轮"), 8.5f, 0xB8FFFFFF, false);
            caption.setGravity(Gravity.CENTER);
            caption.setMaxLines(1);

            // Top single-notch scroll-up nudge button
            FrameLayout upBtn = new FrameLayout(ctx);
            ChevronIconView upIcon = new ChevronIconView(ctx, ChevronIconView.DIR_UP, 0xC4FFFFFF);
            ChevronIconView downIcon = new ChevronIconView(ctx, ChevronIconView.DIR_DOWN, 0xC4FFFFFF);
            upBtn.addView(upIcon, new LayoutParams(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 10), Gravity.CENTER));
            upBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                engine.onVirtualMouseScroll(40f);
                upIcon.setTint(SKY_ACCENT);
                handler.postDelayed(() -> upIcon.setTint(0xC4FFFFFF), 140L);
            });
            sec.addView(upBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 18)));

            // Recessed Knurled Scroll Groove + Glowing Thumb Pill
            ScrollGrooveView groove = new ScrollGrooveView(ctx, active -> {
                caption.setTextColor(active ? SKY_ACCENT : 0xB8FFFFFF);
                caption.setTypeface(null, active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            }, edgeDir -> {
                upIcon.setTint(edgeDir < 0 ? SKY_ACCENT : 0xC4FFFFFF);
                downIcon.setTint(edgeDir > 0 ? SKY_ACCENT : 0xC4FFFFFF);
            }, this::collapseRail);
            activeScrollGroove = groove;
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            int gm = UuTheme.dp(ctx, 3);
            gLp.setMargins(gm, UuTheme.dp(ctx, 1), gm, UuTheme.dp(ctx, 1));
            sec.addView(groove, gLp);

            // Bottom single-notch scroll-down nudge button
            FrameLayout downBtn = new FrameLayout(ctx);
            downBtn.addView(downIcon, new LayoutParams(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 10), Gravity.CENTER));
            downBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                engine.onVirtualMouseScroll(-40f);
                downIcon.setTint(SKY_ACCENT);
                handler.postDelayed(() -> downIcon.setTint(0xC4FFFFFF), 140L);
            });
            sec.addView(downBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 18)));

            LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            capLp.bottomMargin = UuTheme.dp(ctx, 1);
            sec.addView(caption, capLp);
            return sec;
        }

        private View makeHairline(Context ctx) {
            View line = new View(ctx);
            line.setBackgroundColor(0x24FFFFFF);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, UuTheme.dp(ctx, 0.5f)));
            int hm = UuTheme.dp(ctx, 6);
            lp.setMargins(hm, UuTheme.dp(ctx, 2), hm, UuTheme.dp(ctx, 2));
            line.setLayoutParams(lp);
            return line;
        }

        private void updateRightButtonVisual() {
            if (rightBtnCell == null) return;
            Context ctx = getContext();
            rightBtnCell.setBackground(rightButtonHeld
                    ? UuTheme.roundRect(SKY_FILL_ACTIVE, UuTheme.dpF(ctx, LiquidGlass.R_SM),
                        Math.max(1, UuTheme.dp(ctx, 0.75f)), SKY_STROKE_ACTIVE)
                    : null);
            if (rightBtnIcon != null) rightBtnIcon.setActive(rightButtonHeld);
            if (rightBtnLabel != null) {
                rightBtnLabel.setTextColor(rightButtonHeld ? SKY_ACCENT : Color.WHITE);
                rightBtnLabel.setTypeface(null, rightButtonHeld ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            }
        }

        private void updateDragButtonVisual() {
            if (dragBtnCell == null) return;
            Context ctx = getContext();
            dragBtnCell.setBackground(dragLocked
                    ? UuTheme.roundRect(SKY_FILL_ACTIVE, UuTheme.dpF(ctx, LiquidGlass.R_SM),
                        Math.max(1, UuTheme.dp(ctx, 0.8f)), SKY_STROKE_ACTIVE)
                    : null);
            if (dragBtnIcon != null) dragBtnIcon.setActive(dragLocked);
            if (dragBtnLabel != null) {
                dragBtnLabel.setTextColor(dragLocked ? SKY_ACCENT : Color.WHITE);
                dragBtnLabel.setTypeface(null, dragLocked ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            }
        }

        private void collapseRail() {
            releaseActiveButtons();
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            prefs.setLandscapeRightRailCollapsed(true);
            syncVisibilityAndLayout();
        }

        private void expandRail() {
            handler.removeCallbacks(handleIdleRunnable);
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            prefs.setLandscapeRightRailCollapsed(false);
            syncVisibilityAndLayout();
        }

        private void wakeHandle() {
            handler.removeCallbacks(handleIdleRunnable);
            if (microHandleVisual != null) {
                microHandleVisual.animate().alpha(0.96f).setDuration(150).start();
            }
        }

        private void scheduleHandleIdle() {
            handler.removeCallbacks(handleIdleRunnable);
            if (microHandleVisual != null) {
                microHandleVisual.setAlpha(0.96f);
            }
            handler.postDelayed(handleIdleRunnable, HANDLE_IDLE_DELAY_MS);
        }

        void releaseActiveButtons() {
            if (activeScrollGroove != null) {
                activeScrollGroove.stopEdgeAutoScroll();
            }
            if (rightButtonHeld) {
                rightButtonHeld = false;
                updateRightButtonVisual();
                engine.onVirtualMouseButton(2, false);
            }
            if (dragLocked) {
                dragLocked = false;
                updateDragButtonVisual();
                engine.onVirtualMouseButton(1, false);
            }
        }

        void resetIndicatorsWithoutEmit() {
            if (rightButtonHeld) {
                rightButtonHeld = false;
                updateRightButtonVisual();
            }
            if (dragLocked) {
                dragLocked = false;
                updateDragButtonVisual();
            }
        }

        void cleanup() {
            handler.removeCallbacks(handleIdleRunnable);
            releaseActiveButtons();
        }

        /** Tactile recessed scroll groove with knurled ticks, glowing thumb pill, edge auto-scroll, and swipe-right collapse. */
        private final class ScrollGrooveView extends View {
            private final java.util.function.Consumer<Boolean> onScrollStateChanged;
            private final java.util.function.IntConsumer onEdgeScrollDirChanged;
            private final Runnable onSwipeCollapse;

            private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint thumbStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF boxRect = new RectF();
            private final RectF thumbRect = new RectF();

            private boolean scrolling = false;
            private float downX = 0f, downY = 0f, lastY = 0f;
            private float hapticCarry = 0f;
            private float thumbOffsetPx = 0f;
            private int dragLockMode = 0; // 0 = undecided, 1 = vertical scroll, 2 = horizontal collapse
            private ValueAnimator springBackAnim = null;

            private int edgeScrollDir = 0; // -1 = top edge, 0 = idle, +1 = bottom edge
            private float edgeOverpullDp = 0f;
            private long edgeStartUptimeMs = 0L;
            private int edgeTickCount = 0;
            private final Runnable edgeAutoScrollRunnable = new Runnable() {
                @Override
                public void run() {
                    if (!scrolling || edgeScrollDir == 0) return;
                    long elapsedMs = Math.max(0L, android.os.SystemClock.uptimeMillis() - edgeStartUptimeMs);
                    float ramp = Math.min(1f, elapsedMs / 650f);
                    float pull = Math.min(1f, edgeOverpullDp / 36f);
                    float speed = Math.min(1f, 0.25f + 0.45f * ramp + 0.35f * pull);
                    float deltaPx = 28f + 16f * speed;
                    engine.onVirtualMouseScroll(edgeScrollDir * deltaPx);
                    edgeTickCount++;
                    if (edgeTickCount % 3 == 1) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                    long nextDelayMs = Math.round(92f - 46f * speed);
                    handler.postDelayed(this, nextDelayMs);
                }
            };

            ScrollGrooveView(Context ctx, java.util.function.Consumer<Boolean> onScrollStateChanged,
                             java.util.function.IntConsumer onEdgeScrollDirChanged,
                             Runnable onSwipeCollapse) {
                super(ctx);
                this.onScrollStateChanged = onScrollStateChanged;
                this.onEdgeScrollDirChanged = onEdgeScrollDirChanged;
                this.onSwipeCollapse = onSwipeCollapse;
                bgPaint.setStyle(Paint.Style.FILL);
                bgPaint.setColor(0x61090E17);
                strokePaint.setStyle(Paint.Style.STROKE);
                tickPaint.setStyle(Paint.Style.FILL);
                glowPaint.setStyle(Paint.Style.FILL);
                thumbPaint.setStyle(Paint.Style.FILL);
                thumbStrokePaint.setStyle(Paint.Style.STROKE);
                thumbStrokePaint.setStrokeWidth(Math.max(1f, UuTheme.dpF(ctx, 0.6f)));
            }

            void stopEdgeAutoScroll() {
                handler.removeCallbacks(edgeAutoScrollRunnable);
                edgeOverpullDp = 0f;
                edgeTickCount = 0;
                if (edgeScrollDir != 0) {
                    edgeScrollDir = 0;
                    onEdgeScrollDirChanged.accept(0);
                }
            }

            private void updateEdgeAutoScroll(int newDir, float overpullDp) {
                if (newDir == 0) {
                    stopEdgeAutoScroll();
                    return;
                }
                edgeOverpullDp = Math.max(0f, overpullDp);
                if (edgeScrollDir != newDir) {
                    handler.removeCallbacks(edgeAutoScrollRunnable);
                    edgeScrollDir = newDir;
                    edgeStartUptimeMs = android.os.SystemClock.uptimeMillis();
                    edgeTickCount = 0;
                    onEdgeScrollDirChanged.accept(newDir);
                    handler.postDelayed(edgeAutoScrollRunnable, 85L);
                }
            }

            @Override
            protected void onDetachedFromWindow() {
                super.onDetachedFromWindow();
                stopEdgeAutoScroll();
            }

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                Context ctx = getContext();
                float w = getWidth();
                float h = getHeight();
                if (w <= 2f || h <= 2f) return;

                float strokeW = UuTheme.dpF(ctx, scrolling ? 0.9f : 0.6f);
                float r = UuTheme.dpF(ctx, 9f);
                boxRect.set(strokeW * 0.5f, strokeW * 0.5f, w - strokeW * 0.5f, h - strokeW * 0.5f);
                canvas.drawRoundRect(boxRect, r, r, bgPaint);

                strokePaint.setStrokeWidth(strokeW);
                strokePaint.setColor(scrolling ? 0xA638BDF8 : 0x26FFFFFF);
                canvas.drawRoundRect(boxRect, r, r, strokePaint);

                // Knurled horizontal scroll ticks
                int tickCount = h >= UuTheme.dp(ctx, 80) ? 9 : 7;
                float padV = UuTheme.dpF(ctx, 8f);
                float usableH = Math.max(8f, h - padV * 2f);
                float tickH = UuTheme.dpF(ctx, 1.2f);
                float cx = w * 0.5f;
                for (int i = 0; i < tickCount; i++) {
                    float frac = tickCount > 1 ? (i / (float) (tickCount - 1)) : 0.5f;
                    float y = padV + frac * usableH;
                    boolean isCenter = (i == tickCount / 2);
                    float tw = UuTheme.dpF(ctx, isCenter ? 12f : 8f);
                    tickPaint.setColor(isCenter ? 0x57FFFFFF : 0x2EFFFFFF);
                    canvas.drawRoundRect(cx - tw * 0.5f, y - tickH * 0.5f, cx + tw * 0.5f, y + tickH * 0.5f,
                            tickH, tickH, tickPaint);
                }

                // Glowing Ice-Sky active thumb pill
                float thumbW = Math.min(w - UuTheme.dpF(ctx, 8f), UuTheme.dpF(ctx, 14f));
                float thumbH = Math.min(UuTheme.dpF(ctx, 26f), Math.max(UuTheme.dpF(ctx, 18f), h * 0.24f));
                float maxTravel = Math.max(4f, (h - thumbH) * 0.5f - UuTheme.dpF(ctx, 4f));
                float clampedOffset = Math.max(-maxTravel, Math.min(maxTravel, thumbOffsetPx));
                float cy = h * 0.5f + clampedOffset;

                if (scrolling) {
                    glowPaint.setColor(0x4538BDF8);
                    float halo = UuTheme.dpF(ctx, 3.5f);
                    thumbRect.set(cx - thumbW * 0.5f - halo, cy - thumbH * 0.5f - halo,
                            cx + thumbW * 0.5f + halo, cy + thumbH * 0.5f + halo);
                    canvas.drawRoundRect(thumbRect, thumbW, thumbW, glowPaint);
                }

                thumbRect.set(cx - thumbW * 0.5f, cy - thumbH * 0.5f, cx + thumbW * 0.5f, cy + thumbH * 0.5f);
                int topColor = scrolling ? SKY_ACCENT : 0xC738BDF8;
                int botColor = scrolling ? SKY_DEEP : 0x940EA5E9;
                thumbPaint.setShader(new LinearGradient(
                        0f, thumbRect.top, 0f, thumbRect.bottom,
                        topColor, botColor, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(thumbRect, thumbW * 0.5f, thumbW * 0.5f, thumbPaint);

                thumbStrokePaint.setColor(scrolling ? 0x8CFFFFFF : 0x47FFFFFF);
                canvas.drawRoundRect(thumbRect, thumbW * 0.5f, thumbW * 0.5f, thumbStrokePaint);
            }

            @SuppressLint("ClickableViewAccessibility")
            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                Context ctx = getContext();
                float decidePx = UuTheme.dpF(ctx, 6f);
                float hapticStepPx = UuTheme.dpF(ctx, 18f);
                float collapseSwipePx = UuTheme.dpF(ctx, 24f);

                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        if (springBackAnim != null) {
                            springBackAnim.cancel();
                            springBackAnim = null;
                        }
                        downX = ev.getRawX();
                        downY = ev.getRawY();
                        lastY = downY;
                        hapticCarry = 0f;
                        dragLockMode = 0;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        float tx = ev.getRawX() - downX;
                        float ty = ev.getRawY() - downY;
                        if (dragLockMode == 0 && Math.hypot(tx, ty) > decidePx) {
                            if (tx > 0f && Math.abs(tx) > Math.abs(ty) * 1.7f) {
                                dragLockMode = 2;
                                stopEdgeAutoScroll();
                            } else {
                                dragLockMode = 1;
                            }
                        }
                        if (dragLockMode == 2) {
                            return true;
                        }
                        float curY = ev.getRawY();
                        float dy = curY - lastY;
                        lastY = curY;
                        if (!scrolling) {
                            scrolling = true;
                            onScrollStateChanged.accept(true);
                        }
                        float h = Math.max(UuTheme.dpF(ctx, 44f), getHeight());
                        float thumbH = Math.min(UuTheme.dpF(ctx, 26f), Math.max(UuTheme.dpF(ctx, 18f), h * 0.24f));
                        float maxTravel = Math.max(4f, (h - thumbH) * 0.5f - UuTheme.dpF(ctx, 4f));
                        float edgeThreshold = Math.max(UuTheme.dpF(ctx, 6f), maxTravel * 0.85f);
                        float edgeInsetPx = UuTheme.dpF(ctx, 12f);
                        float minDragPx = UuTheme.dpF(ctx, 8f);
                        float density = Math.max(1f, ctx.getResources().getDisplayMetrics().density);
                        float rawOffset = ty * 0.72f;
                        float localY = ev.getY();
                        int edgeDir = 0;
                        float overpullDp = 0f;
                        if (ty <= -minDragPx && (rawOffset <= -edgeThreshold || localY <= edgeInsetPx)) {
                            edgeDir = -1;
                            overpullDp = Math.max(0f, Math.max(-rawOffset - edgeThreshold, edgeInsetPx - localY)) / density;
                            thumbOffsetPx = -maxTravel;
                        } else if (ty >= minDragPx && (rawOffset >= edgeThreshold || localY >= h - edgeInsetPx)) {
                            edgeDir = 1;
                            overpullDp = Math.max(0f, Math.max(rawOffset - edgeThreshold, localY - (h - edgeInsetPx))) / density;
                            thumbOffsetPx = maxTravel;
                        } else {
                            thumbOffsetPx = Math.max(-maxTravel, Math.min(maxTravel, rawOffset));
                        }
                        updateEdgeAutoScroll(edgeDir, overpullDp);
                        invalidate();
                        if (dy != 0f) {
                            engine.onVirtualMouseScroll(dy);
                            hapticCarry += Math.abs(dy);
                            if (hapticCarry >= hapticStepPx) {
                                hapticCarry = 0f;
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        boolean triggerCollapse = (ev.getActionMasked() == MotionEvent.ACTION_UP)
                                && dragLockMode == 2
                                && (ev.getRawX() - downX) > collapseSwipePx;
                        stopEdgeAutoScroll();
                        dragLockMode = 0;
                        hapticCarry = 0f;
                        if (scrolling) {
                            scrolling = false;
                            onScrollStateChanged.accept(false);
                        }
                        animateThumbBack();
                        if (triggerCollapse) {
                            onSwipeCollapse.run();
                        }
                        return true;
                    }
                }
                return true;
            }

            private void animateThumbBack() {
                if (Math.abs(thumbOffsetPx) < 0.5f) {
                    thumbOffsetPx = 0f;
                    invalidate();
                    return;
                }
                if (springBackAnim != null) springBackAnim.cancel();
                springBackAnim = ValueAnimator.ofFloat(thumbOffsetPx, 0f);
                springBackAnim.setDuration(220L);
                springBackAnim.setInterpolator(new DecelerateInterpolator(2.2f));
                springBackAnim.addUpdateListener(a -> {
                    thumbOffsetPx = (float) a.getAnimatedValue();
                    invalidate();
                });
                springBackAnim.start();
            }
        }

        /** Crisp vector mouse silhouette with top-right quadrant filled for 右键. */
        private static final class RightClickMouseIconView extends View {
            private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint sepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF bodyRect = new RectF();
            private final Path rightQuadPath = new Path();
            private boolean active = false;

            RightClickMouseIconView(Context ctx) {
                super(ctx);
                strokePaint.setStyle(Paint.Style.STROKE);
                strokePaint.setStrokeWidth(UuTheme.dpF(ctx, 1.35f));
                fillPaint.setStyle(Paint.Style.FILL);
                sepPaint.setStyle(Paint.Style.STROKE);
                sepPaint.setStrokeWidth(UuTheme.dpF(ctx, 1.1f));
            }

            void setActive(boolean active) {
                if (this.active != active) {
                    this.active = active;
                    invalidate();
                }
            }

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth();
                float h = getHeight();
                if (w <= 0f || h <= 0f) return;

                bodyRect.set(w * 0.19f, h * 0.08f, w * 0.81f, h * 0.92f);
                float corner = bodyRect.width() * 0.48f;
                float midX = bodyRect.centerX();
                float splitY = bodyRect.top + bodyRect.height() * 0.46f;
                int tint = active ? SKY_ACCENT : Color.WHITE;

                rightQuadPath.reset();
                rightQuadPath.moveTo(midX, bodyRect.top);
                rightQuadPath.lineTo(bodyRect.right - corner, bodyRect.top);
                rightQuadPath.quadTo(bodyRect.right, bodyRect.top, bodyRect.right, bodyRect.top + corner);
                rightQuadPath.lineTo(bodyRect.right, splitY);
                rightQuadPath.lineTo(midX, splitY);
                rightQuadPath.close();

                fillPaint.setColor(LiquidGlass.withAlpha(tint, active ? 0.95f : 0.85f));
                canvas.drawPath(rightQuadPath, fillPaint);

                strokePaint.setColor(tint);
                canvas.drawRoundRect(bodyRect, corner, corner, strokePaint);

                sepPaint.setColor(LiquidGlass.withAlpha(tint, 0.85f));
                canvas.drawLine(bodyRect.left, splitY, bodyRect.right, splitY, sepPaint);
                canvas.drawLine(midX, bodyRect.top, midX, splitY, sepPaint);
            }
        }

        /** Crisp 4-way drag-lock glyph with luminous center dot when locked. */
        private static final class DragLockIconView extends View {
            private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();
            private boolean active = false;

            DragLockIconView(Context ctx) {
                super(ctx);
                linePaint.setStyle(Paint.Style.STROKE);
                linePaint.setStrokeCap(Paint.Cap.ROUND);
                linePaint.setStrokeJoin(Paint.Join.ROUND);
                linePaint.setStrokeWidth(UuTheme.dpF(ctx, 1.35f));
                dotPaint.setStyle(Paint.Style.FILL);
                dotPaint.setColor(SKY_ACCENT);
            }

            void setActive(boolean active) {
                if (this.active != active) {
                    this.active = active;
                    invalidate();
                }
            }

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth();
                float h = getHeight();
                if (w <= 0f || h <= 0f) return;

                float cx = w * 0.5f;
                float cy = h * 0.5f;
                float arm = Math.min(w, h) * 0.36f;
                float head = Math.min(w, h) * 0.14f;

                path.reset();
                path.moveTo(cx, cy - arm);
                path.lineTo(cx, cy + arm);
                path.moveTo(cx - head, cy - arm + head);
                path.lineTo(cx, cy - arm);
                path.lineTo(cx + head, cy - arm + head);
                path.moveTo(cx - head, cy + arm - head);
                path.lineTo(cx, cy + arm);
                path.lineTo(cx + head, cy + arm - head);

                path.moveTo(cx - arm, cy);
                path.lineTo(cx + arm, cy);
                path.moveTo(cx - arm + head, cy - head);
                path.lineTo(cx - arm, cy);
                path.lineTo(cx - arm + head, cy + head);
                path.moveTo(cx + arm - head, cy - head);
                path.lineTo(cx + arm, cy);
                path.lineTo(cx + arm - head, cy + head);

                linePaint.setColor(active ? SKY_ACCENT : Color.WHITE);
                canvas.drawPath(path, linePaint);

                if (active) {
                    canvas.drawCircle(cx, cy, UuTheme.dpF(getContext(), 2.6f), dotPaint);
                }
            }
        }

        /** Lightweight crisp vector chevron (UP / DOWN / LEFT / RIGHT). */
        private static final class ChevronIconView extends View {
            static final int DIR_UP = 0;
            static final int DIR_DOWN = 1;
            static final int DIR_LEFT = 2;
            static final int DIR_RIGHT = 3;

            private final int dir;
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();

            ChevronIconView(Context ctx, int dir, int tint) {
                super(ctx);
                this.dir = dir;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeWidth(UuTheme.dpF(ctx, 1.7f));
                paint.setColor(tint);
            }

            void setTint(int tint) {
                paint.setColor(tint);
                invalidate();
            }

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth();
                float h = getHeight();
                if (w <= 0f || h <= 0f) return;

                path.reset();
                switch (dir) {
                    case DIR_UP -> {
                        path.moveTo(w * 0.18f, h * 0.66f);
                        path.lineTo(w * 0.50f, h * 0.34f);
                        path.lineTo(w * 0.82f, h * 0.66f);
                    }
                    case DIR_DOWN -> {
                        path.moveTo(w * 0.18f, h * 0.34f);
                        path.lineTo(w * 0.50f, h * 0.66f);
                        path.lineTo(w * 0.82f, h * 0.34f);
                    }
                    case DIR_LEFT -> {
                        path.moveTo(w * 0.66f, h * 0.18f);
                        path.lineTo(w * 0.34f, h * 0.50f);
                        path.lineTo(w * 0.66f, h * 0.82f);
                    }
                    default -> {
                        path.moveTo(w * 0.34f, h * 0.18f);
                        path.lineTo(w * 0.66f, h * 0.50f);
                        path.lineTo(w * 0.34f, h * 0.82f);
                    }
                }
                canvas.drawPath(path, paint);
            }
        }
    }
}
