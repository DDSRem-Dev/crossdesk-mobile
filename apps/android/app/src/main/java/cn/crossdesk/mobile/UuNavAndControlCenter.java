package cn.crossdesk.mobile;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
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
 *   Landscape right vertical strip (操作, 鼠标, 键盘, 桌面, 窗口) vs
 *   Portrait bottom horizontal bar (窗口, 桌面, 键盘, 鼠标, 操作).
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
        void onChangeVideoSetting(int field, int value);
        void onRetryVideoSettings();
        void onTogglePrivacyScreen();
        boolean isClipboardSyncEnabled();
        void setClipboardSyncEnabled(boolean enabled);
        void onOpenManualClipboard();
        void onOpenFileTransferPage();
        void onOpenOnboardingGuide();
        void onEnhancementsUpdated();
        default void onVkSettingsUpdated() {}
        void onPhysicalKeySettingsUpdated();
        default boolean isKeyboardMappingCustom() { return false; }
        default void onOpenKeyboardMapping() {}
        default boolean isGameMouseCaptured() { return false; }
        default void onToggleGameMouseCapture() {}
    }

    private enum SubPage {
        MAIN, DISPLAY, RESOLUTIONS, SECURITY, PERIPHERALS, MORE, NETWORK_STATS, ADVANCED, SYSTEM_OPS, VK_SETTINGS
    }

    private final NativeSession session;
    private final UuNativeEngine engine;
    private final UuPrefs prefs;
    private final Actions actions;
    private final Handler handler = new Handler(Looper.getMainLooper());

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
    private RemoteVideoSettings videoSettings = new RemoteVideoSettings();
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

        // Outside-tap scrim for Control Center Drawer (Layer 6 backdrop)
        scrimView = new View(context);
        scrimView.setBackgroundColor(0x55000000);
        scrimView.setVisibility(GONE);
        scrimView.setOnClickListener(v -> closeControlCenter());
        addView(scrimView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Control Center Drawer container (Layer 6)
        drawerHost = new FrameLayout(context);
        drawerHost.setBackground(LiquidGlass.drawerGlass(context, LiquidGlass.R_3XL));
        drawerHost.setClipToOutline(true);
        drawerHost.setElevation(UuTheme.dpF(context, 10));
        drawerHost.setVisibility(GONE);
        drawerHost.setClickable(true);
        addView(drawerHost, new LayoutParams(UuTheme.dp(context, 336), LayoutParams.MATCH_PARENT));

        // Primary 5-item Compact Navigation Bar (Layer 5)
        primaryNavContainer = new LinearLayout(context);
        primaryNavContainer.setBackground(LiquidGlass.dockGlass(context, LiquidGlass.R_LG));
        primaryNavContainer.setClipToOutline(true);
        primaryNavContainer.setElevation(UuTheme.dpF(context, 8));
        primaryNavContainer.setClickable(true);
        addView(primaryNavContainer);

        // 42dp Liquid Glass Floating Ball (Layer 5 collapsed state)
        floatingBall = new FloatingBallView(context);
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
    }

    void collapseToFloatingBall() {
        drawerOpen = false;
        backStack.clear();
        pageScrollPositions.clear();
        currentPage = SubPage.MAIN;
        scrimView.setVisibility(GONE);
        drawerHost.setVisibility(GONE);
        clearLiveDrawerRefs();
        navCollapsedToBall = true;
        syncNavAndBallVisibility();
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

    private static String buildResolutionSignature(RemoteDisplayResolutions resolutions, int selectedDisp) {
        StringBuilder sb = new StringBuilder();
        sb.append(selectedDisp).append('|').append(resolutions != null && resolutions.pending);
        RemoteDisplayResolutions.Display cur = resolutions != null ? resolutions.display(selectedDisp) : null;
        if (cur != null) {
            sb.append('|');
            if (cur.current != null) sb.append(cur.current.width).append('x').append(cur.current.height);
            sb.append('|');
            for (RemoteDisplayResolutions.Mode m : cur.modes) {
                sb.append(m.width).append('x').append(m.height).append(',');
            }
        }
        return sb.toString();
    }

    private static String formatDisplaySummary(RemoteVideoSettings vs) {
        String qualityName = switch (vs.selection.quality) {
            case 0 -> "流畅";
            case 2 -> "原画";
            default -> "高清";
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
                liveSecuritySummaryText.setText(active ? "隐私屏已开启" : "剪贴板同步");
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
        if (drawerOpen) renderDrawerContent();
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
            LayoutParams navLp = new LayoutParams(navW, navH, Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            navLp.rightMargin = edgeR;
            primaryNavContainer.setOrientation(LinearLayout.VERTICAL);
            int pH = UuTheme.dp(ctx, 3);
            int pV = UuTheme.dp(ctx, 4);
            primaryNavContainer.setPadding(pH, pV, pH, pV);
            primaryNavContainer.setLayoutParams(navLp);

            int rightOffset = navCollapsedToBall ? edgeR : (edgeR + navW + UuTheme.dp(ctx, 8));
            int maxDrawerW = getWidth() > 0 ? Math.max(UuTheme.dp(ctx, 220), getWidth() - rightOffset - edgeL - UuTheme.dp(ctx, 6)) : UuTheme.dp(ctx, 320);
            int drawerW = Math.min(UuTheme.dp(ctx, 344), maxDrawerW);
            LayoutParams dLp = new LayoutParams(drawerW, LayoutParams.MATCH_PARENT, Gravity.RIGHT | Gravity.TOP);
            dLp.rightMargin = rightOffset;
            dLp.leftMargin = edgeL;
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

        NavSpec opItem = new NavSpec("操作", R.drawable.uu_ic_nav_operate, drawerOpen, this::toggleControlCenter);
        NavSpec mouseItem = new NavSpec("鼠标", R.drawable.uu_ic_virtual_mouse, vmShowing, () -> {
            closeControlCenter();
            if (actions.isViewOnly()) {
                actions.onToast("仅观看模式下无法开启虚拟鼠标");
                return;
            }
            boolean next = !vmShowing;
            prefs.setVirtualMouseVisible(next);
            actions.onVirtualMouseToggled(next);
        });
        NavSpec kbItem = new NavSpec("键盘", R.drawable.uu_ic_nav_keyboard, kbOpen, () -> {
            closeControlCenter();
            actions.onToggleKeyboardPanel();
        });
        NavSpec deskItem = new NavSpec("桌面", R.drawable.uu_ic_nav_desktop, false, () -> {
            closeControlCenter();
            engine.triggerSystemAction(UuNativeEngine.SYS_SHOW_DESKTOP);
        });
        NavSpec winItem = new NavSpec("窗口", R.drawable.uu_ic_nav_windows, false, () -> {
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
            case MAIN -> hostName.isEmpty() ? "远控操作中心" : hostName;
            case DISPLAY -> "显示";
            case RESOLUTIONS -> "分辨率";
            case SECURITY -> "安全";
            case PERIPHERALS -> "外设";
            case MORE -> "更多";
            case NETWORK_STATS -> "网络状态";
            case ADVANCED -> "高级选项";
            case SYSTEM_OPS -> "系统快捷操作";
            case VK_SETTINGS -> "按键映射设置";
        };
        TextView titleTv = UuTheme.label(ctx, headerTitle, 15, Color.WHITE, true);
        titleTv.setMaxLines(1);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (currentPage != SubPage.MAIN) hLp.leftMargin = UuTheme.dp(ctx, 4);
        header.addView(titleTv, hLp);

        if (currentPage == SubPage.MAIN) {
            TextView foldPill = UuTheme.label(ctx, "收起工具栏", 11, UuTheme.TEXT_SECONDARY_DARK, false);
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

        strip.addView(makeQuickTile(ctx, "退出远控", R.drawable.uu_ic_exit, UuTheme.DANGER_RED, false, () -> {
            closeControlCenter();
            actions.onRequestDisconnect();
        }));
        strip.addView(makeQuickTile(ctx, "旋转屏幕", R.drawable.uu_ic_rotate, Color.WHITE, false,
                actions::onToggleRotateScreen));
        boolean muted = actions.isAudioMuted();
        strip.addView(makeQuickTile(ctx, muted ? "已静音" : "声音",
                muted ? R.drawable.uu_ic_audio_off : R.drawable.uu_ic_audio_on,
                Color.WHITE, !muted, () -> {
                    actions.onToggleAudioMute();
                    renderDrawerContent();
                }));
        boolean vo = actions.isViewOnly();
        strip.addView(makeQuickTile(ctx, "仅观看", R.drawable.uu_ic_view_only,
                Color.WHITE, vo, () -> {
                    actions.onToggleViewOnly();
                    renderDrawerContent();
                }));
        strip.addView(makeQuickTile(ctx, "小窗模式", R.drawable.uu_ic_pip, Color.WHITE, false, () -> {
            closeControlCenter();
            actions.onEnterPictureInPicture();
        }));
        if (session.supportsMicrophoneSharing() && prefs.pinMicrophoneToTopBar()) {
            boolean micOn = session.isMicrophoneSharing() || session.microphonePending();
            strip.addView(makeQuickTile(ctx, "麦克风",
                    micOn ? R.drawable.uu_ic_mic_on : R.drawable.uu_ic_mic_off,
                    Color.WHITE, micOn, () -> {
                        actions.onToggleMicrophone();
                        renderDrawerContent();
                    }));
        }
        quickScroll.addView(strip);
        body.addView(quickScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Keymapping Card (UU parity: expands Plan / Edit / Other Settings when enabled)
        LinearLayout vkCard = makeCard(ctx);
        boolean voDisabled = actions.isViewOnly();
        boolean kmEnabled = prefs.keymappingEnabled();

        addSwitchRow(ctx, vkCard, "启用按键映射", kmEnabled ? "" : "开启游戏虚拟按键与轮盘操控",
                kmEnabled, !voDisabled, checked -> {
                    prefs.setKeymappingEnabled(checked);
                    actions.onControlModeUpdated();
                    applyAutoHideRuleOnModeChange();
                    renderDrawerContent();
                });

        if (kmEnabled && !voDisabled) {
            String planName = prefs.activeVkPlanName();

            vkCard.addView(UuTheme.divider(ctx, true));
            addNavRow(ctx, vkCard, R.drawable.uu_ic_keymapping, "切换操控方案", planName, () -> {
                closeControlCenter();
                actions.onOpenVkPlanLibrary();
            });
            vkCard.addView(UuTheme.divider(ctx, true));
            addNavRow(ctx, vkCard, R.drawable.uu_ic_edit, "编辑当前方案", "", () -> {
                closeControlCenter();
                actions.onOpenVkCanvasEditor();
            });
            vkCard.addView(UuTheme.divider(ctx, true));
            addNavRow(ctx, vkCard, R.drawable.uu_ic_settings, "其他设置", "", () -> navigateTo(SubPage.VK_SETTINGS));
        }
        body.addView(vkCard);

        // 3. Touch / Pointer / Virtual Mouse Card
        LinearLayout inputCard = makeCard(ctx);
        int baseMode = prefs.baseControlMode();
        int segSelected = (baseMode == UuNativeEngine.MODE_NORMAL_POINTER) ? 1 : 0;
        inputCard.addView(makeSegmentedRow(ctx, new String[]{"屏幕触控", "鼠标指针"}, segSelected, !voDisabled, idx -> {
            prefs.setBaseControlMode(idx == 1 ? UuNativeEngine.MODE_NORMAL_POINTER : UuNativeEngine.MODE_NORMAL_TOUCH);
            if (prefs.keymappingEnabled()) {
                prefs.setKeymappingEnabled(false);
            }
            actions.onControlModeUpdated();
            renderDrawerContent();
        }));

        if (session.supportsNativeTouch()) {
            boolean rawTouch = prefs.baseControlMode() == UuNativeEngine.MODE_RAW_MULTI_TOUCH && !kmEnabled;
            boolean nativeTouchEnabled = !voDisabled && !kmEnabled;
            String ntSub = kmEnabled
                    ? "按键映射与原生多点触控手势存在冲突，无法开启"
                    : "将最多 10 指触控直接注入被控系统";
            addSwitchRow(ctx, inputCard, "原生多点触控直通", ntSub,
                    rawTouch, nativeTouchEnabled, checked -> {
                        prefs.setBaseControlMode(checked ? UuNativeEngine.MODE_RAW_MULTI_TOUCH
                                : UuNativeEngine.MODE_NORMAL_TOUCH);
                        actions.onControlModeUpdated();
                        renderDrawerContent();
                    });
        }

        addSwitchRow(ctx, inputCard, "虚拟鼠标", "悬浮触控板与独立左/中/右键及滚轮条",
                prefs.virtualMouseVisible(), !voDisabled, checked -> {
                    prefs.setVirtualMouseVisible(checked);
                    actions.onVirtualMouseToggled(checked);
                });
        body.addView(inputCard);

        // 4. Sub-Drawer Entry Card
        LinearLayout navCard = makeCard(ctx);
        String dispSummary = formatDisplaySummary(videoSettings);
        liveDisplaySummaryText = addNavRow(ctx, navCard, R.drawable.uu_ic_display, "显示", dispSummary, () -> navigateTo(SubPage.DISPLAY));
        navCard.addView(UuTheme.divider(ctx, true));

        String secSummary = session.privacyScreenState().active()
                ? "隐私屏已开启"
                : (actions.isClipboardSyncEnabled() ? "剪贴板同步已开启" : "隐私与安全");
        liveSecuritySummaryText = addNavRow(ctx, navCard, R.drawable.uu_ic_security, "安全", secSummary, () -> navigateTo(SubPage.SECURITY));
        navCard.addView(UuTheme.divider(ctx, true));

        int hidCount = listConnectedPeripherals().size();
        addNavRow(ctx, navCard, R.drawable.uu_ic_peripheral, "外设",
                hidCount > 0 ? (hidCount + " 个设备") : "无外接设备",
                () -> navigateTo(SubPage.PERIPHERALS));
        navCard.addView(UuTheme.divider(ctx, true));

        addNavRow(ctx, navCard, R.drawable.uu_ic_more, "更多", "文件 · 网络 · 高级", () -> navigateTo(SubPage.MORE));
        body.addView(navCard);

        // 5. Dedicated System Quick Actions Entry (matching UU Control Center Main bottom card)
        LinearLayout sysEntryCard = makeCard(ctx);
        addNavRow(ctx, sysEntryCard, R.drawable.uu_ic_system_ops, "系统快捷操作", "", () -> navigateTo(SubPage.SYSTEM_OPS));
        body.addView(sysEntryCard);
    }

    private void buildDisplayPage(Context ctx, LinearLayout body) {
        // Monitor Switcher (if multiple displays)
        if (displays.length() > 1) {
            LinearLayout dispCard = makeCard(ctx);
            dispCard.addView(sectionTitle(ctx, "远端显示器"));
            int count = Math.min(8, displays.length());
            String[] names = new String[count];
            for (int i = 0; i < count; i++) {
                JSONObject d = displays.optJSONObject(i);
                String n = d != null ? d.optString("name", "显示器 " + (i + 1)) : ("显示器 " + (i + 1));
                names[i] = (i + 1) + ": " + n;
            }
            dispCard.addView(makeSegmentedRow(ctx, names, Math.min(selectedDisplay, count - 1), true, idx -> {
                engine.notifyPendingDisplayChange();
                actions.onSelectDisplay(idx);
                renderDrawerContent();
            }));
            body.addView(dispCard);
        }

        // Video Quality / FPS / Preference
        LinearLayout videoCard = makeCard(ctx);
        boolean canEditVideo = session.supportsVideoSettings();
        videoCard.addView(sectionTitle(ctx, "画面质量"));
        videoCard.addView(makeSegmentedRow(ctx, new String[]{"流畅", "高清", "原画"},
                Math.max(0, Math.min(2, videoSettings.selection.quality)), canEditVideo,
                idx -> actions.onChangeVideoSetting(0, idx)));

        videoCard.addView(sectionTitle(ctx, "采集帧率"));
        boolean highFps = videoSettings.highFrameRate || session.supportsHighFrameRate();
        int[] fpsValues = highFps ? new int[]{30, 60, 120, 144} : new int[]{30, 60};
        String[] fpsLabels = highFps ? new String[]{"30", "60", "120", "144"} : new String[]{"30 FPS", "60 FPS"};
        int curFpsIdx = 0;
        for (int i = 0; i < fpsValues.length; i++) {
            if (fpsValues[i] == videoSettings.selection.frameRate) curFpsIdx = i;
        }
        videoCard.addView(makeSegmentedRow(ctx, fpsLabels, curFpsIdx, canEditVideo,
                idx -> actions.onChangeVideoSetting(1, fpsValues[idx])));

        TextView autoAdaptHint = new TextView(ctx);
        autoAdaptHint.setText("已启用自动画面调节：根据网络与编码负载动态平衡清晰度与帧率");
        autoAdaptHint.setTextColor(UuTheme.TEXT_SECONDARY_DARK);
        autoAdaptHint.setTextSize(11);
        LinearLayout.LayoutParams ahLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ahLp.topMargin = UuTheme.dp(ctx, 8);
        videoCard.addView(autoAdaptHint, ahLp);

        if (videoSettings.failed) {
            TextView retryBtn = UuTheme.pillButton(ctx, "画质调整失败，点击重试", false, actions::onRetryVideoSettings);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = UuTheme.dp(ctx, 8);
            videoCard.addView(retryBtn, rLp);
        }
        body.addView(videoCard);

        // Remote Resolution Picker Entry Row (UU parity: compact row -> subpage so anti-occlusion stays visible)
        RemoteDisplayResolutions.Display curDisp = displayResolutions.display(selectedDisplay);
        if (curDisp != null && !curDisp.modes.isEmpty()) {
            LinearLayout resCard = makeCard(ctx);
            String curResText = curDisp.current != null
                    ? (curDisp.current.width + " × " + curDisp.current.height)
                    : (curDisp.modes.size() + " 档可选");
            addNavRow(ctx, resCard, R.drawable.uu_ic_display, "分辨率", curResText, () -> navigateTo(SubPage.RESOLUTIONS));
            body.addView(resCard);
        }

        // Viewport helpers
        LinearLayout vpCard = makeCard(ctx);
        addSwitchRow(ctx, vpCard, "自动旋转屏幕", "手机全屏会话中，开启后画面随手机旋转，不受系统方向锁定影响",
                actions.isAutoRotateEnabled(), true, checked -> {
                    actions.setAutoRotateEnabled(checked);
                    renderDrawerContent();
                });
        vpCard.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, vpCard, "自适应防遮挡", "键盘弹出时根据光标位置智能上移画面",
                prefs.adaptiveAntiOcclusion(), true, checked -> {
                    prefs.setAdaptiveAntiOcclusion(checked);
                    actions.onEnhancementsUpdated();
                });
        TextView resetZoom = UuTheme.pillButton(ctx, "重置画面缩放至 100%", false, engine::resetViewportZoom);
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
            emptyCard.addView(UuTheme.label(ctx, "当前被控端未上报可选分辨率", 13, UuTheme.TEXT_SECONDARY_DARK, false));
            body.addView(emptyCard);
            return;
        }
        LinearLayout resCard = makeCard(ctx);
        for (int i = 0; i < curDisp.modes.size(); i++) {
            RemoteDisplayResolutions.Mode m = curDisp.modes.get(i);
            boolean isCurrent = curDisp.current != null && curDisp.current.same(m);
            TextView row = UuTheme.label(ctx,
                    m.width + " × " + m.height + (isCurrent ? "  (当前)" : ""),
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
            addSwitchRow(ctx, secCard, "开启被控端隐私屏", "黑屏隐藏远端显示器画面并阻止被控端键鼠操作",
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
        addSwitchRow(ctx, secCard, "远程结束后，被控端锁屏",
                hostLocks ? "被控端已默认开启断开自动锁屏" : "退出远控时优先锁定远程电脑屏幕",
                hostLocks || prefs.lockOnDisconnect(), !hostLocks, prefs::setLockOnDisconnect);
        body.addView(secCard);

        LinearLayout clipCard = makeCard(ctx);
        addSwitchRow(ctx, clipCard, "双向自动同步剪贴板", "仅本次会话有效。开启后可与被控端自动互相复制粘贴文本",
                actions.isClipboardSyncEnabled(), !actions.isViewOnly(), checked -> {
                    actions.setClipboardSyncEnabled(checked);
                    renderDrawerContent();
                });
        TextView manualClip = UuTheme.pillButton(ctx, "手动编辑 / 发送剪贴板文本", false, () -> {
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
        devCard.addView(sectionTitle(ctx, "已连接的实体键鼠外设"));
        List<String> devices = listConnectedPeripherals();
        if (devices.isEmpty()) {
            TextView empty = UuTheme.label(ctx, "当前未检测到外接 USB / 蓝牙键盘或鼠标", 12, UuTheme.TEXT_MUTED_DARK, false);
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

        LinearLayout remapCard = makeCard(ctx);
        remapCard.addView(sectionTitle(ctx, "实体键盘按键映射"));
        boolean knownHost = hostPlatform != null && !hostPlatform.isEmpty() && !"unknown".equals(hostPlatform);
        if (knownHost && !prefs.keymappingEnabled() && !actions.isViewOnly()) {
            addNavRow(ctx, remapCard, R.drawable.uu_ic_keyboard, "修饰键映射方案",
                    actions.isKeyboardMappingCustom() ? "已自定义" : "默认", () -> {
                        closeControlCenter();
                        actions.onOpenKeyboardMapping();
                    });
            remapCard.addView(UuTheme.divider(ctx, true));
        }
        addSwitchRow(ctx, remapCard, "右 Ctrl 映射为 Win / Cmd", "方便无 Win 键的外接便携键盘",
                prefs.rightCtrlToWin(), true, checked -> {
                    prefs.setRightCtrlToWin(checked);
                    actions.onPhysicalKeySettingsUpdated();
                });
        addSwitchRow(ctx, remapCard, "右 Alt 映射为 Esc", "快速触发远端 Esc 键",
                prefs.rightAltToEsc(), true, checked -> {
                    prefs.setRightAltToEsc(checked);
                    actions.onPhysicalKeySettingsUpdated();
                });
        addSwitchRow(ctx, remapCard, "左 Alt + Caps 映射为 Tab", "在 Windows / Linux 被控端替代系统拦截的 Alt+Tab",
                prefs.leftAltCapsToTab(), true, checked -> {
                    prefs.setLeftAltCapsToTab(checked);
                    actions.onPhysicalKeySettingsUpdated();
                });
        if (prefs.keymappingEnabled() && session.supportsRelativeMouse() && !actions.isViewOnly()) {
            remapCard.addView(UuTheme.divider(ctx, true));
            addSwitchRow(ctx, remapCard, "捕获外接鼠标指针（游戏模式）", "锁定外接鼠标用于视角控制，按 Ctrl+Alt+Enter 退出",
                    actions.isGameMouseCaptured(), true, checked -> {
                        closeControlCenter();
                        actions.onToggleGameMouseCapture();
                    });
        }
        body.addView(remapCard);

        if (session.supportsMicrophoneSharing()) {
            LinearLayout micCard = makeCard(ctx);
            boolean micOn = session.isMicrophoneSharing() || session.microphonePending();
            addSwitchRow(ctx, micCard, "转发本机麦克风到电脑", "用于远端语音输入或通话",
                    micOn, !actions.isViewOnly(), checked -> {
                        actions.onToggleMicrophone();
                        renderDrawerContent();
                    });
            addSwitchRow(ctx, micCard, "固定麦克风到顶部快捷栏", "在控制中心顶部快捷栏常驻显示",
                    prefs.pinMicrophoneToTopBar(), true, prefs::setPinMicrophoneToTopBar);
            body.addView(micCard);
        }
    }

    private void buildMorePage(Context ctx, LinearLayout body) {
        LinearLayout mainList = makeCard(ctx);
        addNavRow(ctx, mainList, R.drawable.uu_ic_file_transfer, "文件传输", "双向收发 · 下载", () -> {
            closeControlCenter();
            actions.onOpenFileTransferPage();
        });
        mainList.addView(UuTheme.divider(ctx, true));
        String rttDetail = latestStats != null ? RemoteNetworkStatistics.latency(latestStats.rtt) : "查看详情";
        liveMoreRttText = addNavRow(ctx, mainList, R.drawable.uu_ic_network, "网络状态", rttDetail,
                () -> navigateTo(SubPage.NETWORK_STATS));
        mainList.addView(UuTheme.divider(ctx, true));
        addNavRow(ctx, mainList, R.drawable.uu_ic_settings, "高级选项", "手势 · 悬浮键盘",
                () -> navigateTo(SubPage.ADVANCED));
        mainList.addView(UuTheme.divider(ctx, true));
        addNavRow(ctx, mainList, R.drawable.uu_ic_guide, "操控指南", "触控与手势图解", () -> {
            closeControlCenter();
            actions.onOpenOnboardingGuide();
        });
        body.addView(mainList);

        // Toolbar Auto-Hide Policy
        LinearLayout hideCard = makeCard(ctx);
        hideCard.addView(sectionTitle(ctx, "自动隐藏工具栏"));
        hideCard.addView(makeSegmentedRow(ctx,
                new String[]{"映射时隐藏", "全局隐藏", "不隐藏"},
                prefs.toolbarAutoHidePolicy(), true, idx -> {
                    prefs.setToolbarAutoHidePolicy(idx);
                    applyAutoHideRuleOnModeChange();
                }));
        body.addView(hideCard);
    }

    private void buildSystemOpsPage(Context ctx, LinearLayout body) {
        LinearLayout sysCard = makeCard(ctx);
        addNavRow(ctx, sysCard, R.drawable.uu_ic_lock, "锁定桌面", "", () -> {
            closeControlCenter();
            engine.triggerSystemAction(UuNativeEngine.SYS_LOCK_WORKSTATION);
        });
        sysCard.addView(UuTheme.divider(ctx, true));

        boolean isMac = "macos".equalsIgnoreCase(hostPlatform);
        addNavRow(ctx, sysCard, R.drawable.uu_ic_system_ops,
                isMac ? "强制退出应用" : "任务管理器",
                isMac ? "⌘⌥Esc" : "Ctrl+Shift+Esc", () -> {
                    closeControlCenter();
                    engine.triggerSystemAction(UuNativeEngine.SYS_TASK_MANAGER);
                });

        if ("windows".equalsIgnoreCase(hostPlatform)) {
            sysCard.addView(UuTheme.divider(ctx, true));
            addNavRow(ctx, sysCard, R.drawable.uu_ic_security, "安全选项", "Ctrl+Alt+Del", () -> {
                closeControlCenter();
                engine.triggerSystemAction(UuNativeEngine.SYS_CTRL_ALT_DEL);
            });
        }
        body.addView(sysCard);
    }

    private void buildVkSettingsPage(Context ctx, LinearLayout body) {
        LinearLayout card = makeCard(ctx);
        card.addView(sectionTitle(ctx, "基础设置"));

        card.addView(makeSliderRow(ctx, "键位透明度", prefs.vkOpacityPct() + "%", 10, 100, prefs.vkOpacityPct(), v -> {
            prefs.setVkOpacityPct(v);
            actions.onVkSettingsUpdated();
        }));
        card.addView(UuTheme.divider(ctx, true));

        int scaleProgress = Math.round(prefs.vkDisplayScale() * 10f);
        card.addView(makeSliderRow(ctx, "按键放大", String.format(java.util.Locale.ROOT, "%.1fx", prefs.vkDisplayScale()),
                5, 30, scaleProgress, v -> {
                    prefs.setVkDisplayScale(v / 10f);
                    actions.onVkSettingsUpdated();
                }));
        card.addView(UuTheme.divider(ctx, true));

        card.addView(makeSliderRow(ctx, "镜头灵敏度", prefs.vkCameraSensitivity() + "%", 0, 100, prefs.vkCameraSensitivity(), v -> {
            prefs.setVkCameraSensitivity(v);
            actions.onVkSettingsUpdated();
        }));
        card.addView(UuTheme.divider(ctx, true));

        addSwitchRow(ctx, card, "双指缩放", "按键映射启用时允许双指捏合缩放画面",
                prefs.vkPinchZoomEnabled(), true, checked -> {
                    prefs.setVkPinchZoomEnabled(checked);
                    actions.onVkSettingsUpdated();
                });
        body.addView(card);

        LinearLayout feedbackCard = makeCard(ctx);
        feedbackCard.addView(sectionTitle(ctx, "操作反馈"));
        addSwitchRow(ctx, feedbackCard, "点击按键时震动", "触发触觉震动反馈",
                prefs.vkClickVibrate(), true, checked -> {
                    prefs.setVkClickVibrate(checked);
                    actions.onVkSettingsUpdated();
                });
        body.addView(feedbackCard);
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
        addSwitchRow(ctx, hudCard, "常驻显示网络状态", "在画面左上角显示实时延迟与帧率浮窗",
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
            card.addView(UuTheme.label(ctx, "正在采集实时链路数据…", 13, UuTheme.TEXT_SECONDARY_DARK, false));
            return;
        }
        RemoteNetworkStatistics.Report rep = s.report;
        RemoteNetworkStatistics.Traffic videoTraffic = (rep != null && rep.traffic.length > 0) ? rep.traffic[0] : null;
        RemoteNetworkStatistics.Traffic totalTraffic = (rep != null && rep.traffic.length > 3) ? rep.traffic[3] : null;

        String rttHeader = "  网络延时：" + RemoteNetworkStatistics.latency(s.rtt);
        String[][] rows = {
                {"端到端帧延时", RemoteNetworkStatistics.latency(s.latency)},
                {"实时帧率", s.fps + " FPS (" + s.resolution() + ")"},
                {"视频接收码率", videoTraffic != null ? RemoteNetworkStatistics.bitrate(videoTraffic.inbound) : "—"},
                {"总下行 / 上行", (totalTraffic != null ? RemoteNetworkStatistics.bitrate(totalTraffic.inbound) : "—")
                        + " / " + (totalTraffic != null ? RemoteNetworkStatistics.bitrate(totalTraffic.outbound) : "—")},
                {"视频丢包率", videoTraffic != null ? RemoteNetworkStatistics.loss(videoTraffic.loss) : "—"},
                {"加密通道", s.mode() + ((rep != null && rep.srtp) ? " · SRTP" : "")},
                {"远端编码", s.remoteEncoder.isEmpty() ? "—" : s.remoteEncoder},
                {"本地解码", s.localDecoder.isEmpty() ? "—" : s.localDecoder},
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
        rttTv.setFontFeatureSettings("tnum");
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
            TextView v = UuTheme.label(ctx, rows[i][1], 12.5f, Color.WHITE, false);
            v.setFontFeatureSettings("tnum");
            v.setGravity(Gravity.END);
            liveNetworkValueViews[i] = v;
            r.addView(k, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 108), ViewGroup.LayoutParams.WRAP_CONTENT));
            r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(r);
        }
    }

    private void buildAdvancedPage(Context ctx, LinearLayout body) {
        LinearLayout card = makeCard(ctx);
        card.addView(sectionTitle(ctx, "交互增强开关"));
        addSwitchRow(ctx, card, "单指长按 (300ms) 触发右键",
                "关闭时保持默认单指长按左键拖拽，双指短按触发右键",
                prefs.longPressRightClick(), true, checked -> {
                    prefs.setLongPressRightClick(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, card, "启用悬浮可缩放电脑键盘",
                "在“电脑键盘”页使用可自由拖动与 75%–100% 缩放的悬浮比例键盘",
                prefs.floatingPcKeyboard(), true, checked -> {
                    prefs.setFloatingPcKeyboard(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, card, "修饰键双击或上滑持久锁定",
                "组合键模式下支持双击或上滑 48dp 持久锁定 Ctrl/Shift/Alt/Win",
                prefs.persistentModifierLock(), true, checked -> {
                    prefs.setPersistentModifierLock(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, card, "翻转滚轮方向",
                "反转双指滚动、虚拟鼠标滚轮与实体鼠标滚轮的垂直方向",
                prefs.invertWheel(), true, checked -> {
                    prefs.setInvertWheel(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, card, "固定虚拟鼠标指针",
                "开启后指针固定在视野中，拖动虚拟鼠标或指针会直接平移画面",
                prefs.fixedMousePointer(), true, checked -> {
                    prefs.setFixedMousePointer(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, card, "虚拟鼠标面板跟随光标",
                "开启后虚拟鼠标自动停靠在远程光标旁，关闭后可自由拖动位置",
                prefs.virtualMouseFollowsPointer(), true, checked -> {
                    prefs.setVirtualMouseFollowsPointer(checked);
                    actions.onEnhancementsUpdated();
                });
        card.addView(UuTheme.divider(ctx, true));
        addSwitchRow(ctx, card, "光标贴边时固定画面",
                "开启后光标移至屏幕边缘时不自动平移画布；关闭则自动平移",
                prefs.fixedPicture(), true, checked -> {
                    prefs.setFixedPicture(checked);
                    actions.onEnhancementsUpdated();
                });
        body.addView(card);
    }

    private String formatDetailedNetworkStats(RemoteNetworkStatistics.Snapshot s) {
        if (s == null) return "正在采集实时链路数据…";
        RemoteNetworkStatistics.Report rep = s.report;
        RemoteNetworkStatistics.Traffic videoTraffic = (rep != null && rep.traffic.length > 0) ? rep.traffic[0] : null;
        RemoteNetworkStatistics.Traffic totalTraffic = (rep != null && rep.traffic.length > 3) ? rep.traffic[3] : null;
        return String.format(java.util.Locale.ROOT,
                "连接方式：%s%s\n网络往返延迟 (RTT)：%s\n实时渲染帧率：%d FPS (%s)\n端到端画面延迟：%s\n视频接收码率：%s\n总下行 / 上行码率：%s / %s\n视频丢包率：%s\n远端编码 / 本地解码：%s / %s",
                s.mode(),
                (rep != null && rep.srtp) ? " · SRTP 加密" : "",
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
                String tag = (isMouse && isKb) ? "键鼠一体" : (isMouse ? "鼠标/触控板" : "实体键盘");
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
}
