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
import java.util.List;

/**
 * M4 Layer 5 + Layer 6:
 * - UuFloatingBallView: 40dp draggable ball (>50px drag threshold, 400ms 4-edge snap, 2000ms idle peek).
 * - Heterogeneous Orientation-Adaptive 4-Item Primary Nav Bar (#B3000000):
 *   Landscape right vertical strip (操作, 键盘, 显示桌面, 显示所有窗口) vs
 *   Portrait bottom horizontal bar (显示所有窗口, 显示桌面, 键盘, 操作).
 * - UuControlCenterView (#D918191E): Back-stack sub-drawers (Main, 显示, 安全, 外设, 更多, 网络状态, 高级选项).
 */
@SuppressLint("ViewConstructor")
final class UuNavAndControlCenter extends FrameLayout {

    interface Actions {
        void onRequestDisconnect();
        void onToggleRotateScreen();
        boolean isAudioMuted();
        void onToggleAudioMute();
        boolean isViewOnly();
        void onToggleViewOnly();
        void onEnterPictureInPicture();
        void onToggleMicrophone();
        void onToggleKeyboardPanel();
        void onControlModeUpdated();
        void onVirtualMouseToggled(boolean visible);
        void onOpenVkPlanLibrary();
        void onOpenVkCanvasEditor();
        void onSelectDisplay(int index);
        void onSelectResolution(RemoteDisplayResolutions.Mode mode);
        void onChangeVideoSetting(int field, int value);
        void onRetryVideoSettings();
        void onTogglePrivacyScreen();
        void onOpenManualClipboard();
        void onOpenFileTransferPage();
        void onOpenOnboardingGuide();
        void onEnhancementsUpdated();
        void onPhysicalKeySettingsUpdated();
    }

    private enum SubPage {
        MAIN, DISPLAY, SECURITY, PERIPHERALS, MORE, NETWORK_STATS, ADVANCED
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
    private SubPage currentPage = SubPage.MAIN;

    private boolean navCollapsedToBall = false;
    private boolean drawerOpen = false;
    private boolean isLandscape = true;

    // Live session snapshots pushed from MainActivity
    private String hostName = "";
    private String hostPlatform = "windows";
    private JSONArray displays = new JSONArray();
    private int selectedDisplay = 0;
    private RemoteVideoSettings videoSettings = new RemoteVideoSettings(1);
    private RemoteDisplayResolutions displayResolutions = new RemoteDisplayResolutions();
    private RemoteNetworkStatistics.Snapshot latestStats = null;
    private TextView liveNetworkSummaryText = null;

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
        drawerHost.setBackground(UuTheme.roundRect(UuTheme.DRAWER_BG, UuTheme.dpF(context, 14),
                Math.max(1, UuTheme.dp(context, 1)), UuTheme.DIVIDER_DARK));
        drawerHost.setElevation(UuTheme.dpF(context, 10));
        drawerHost.setVisibility(GONE);
        drawerHost.setClickable(true);
        addView(drawerHost, new LayoutParams(UuTheme.dp(context, 330), LayoutParams.MATCH_PARENT));

        // Primary 4-item Navigation Bar (Layer 5)
        primaryNavContainer = new LinearLayout(context);
        primaryNavContainer.setBackgroundColor(UuTheme.NAV_BAR_BG);
        primaryNavContainer.setElevation(UuTheme.dpF(context, 8));
        primaryNavContainer.setClickable(true);
        addView(primaryNavContainer);

        // 40dp Floating Ball (Layer 5 collapsed state)
        floatingBall = new FloatingBallView(context);
        int ballPx = UuTheme.dp(context, 40);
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
            currentPage = backStack.pop();
            renderDrawerContent();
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
        currentPage = SubPage.MAIN;
        scrimView.setVisibility(VISIBLE);
        drawerHost.setVisibility(VISIBLE);
        syncNavAndBallVisibility();
        positionDrawerAndNav();
        renderDrawerContent();
    }

    void closeControlCenter() {
        if (!drawerOpen) return;
        drawerOpen = false;
        backStack.clear();
        currentPage = SubPage.MAIN;
        scrimView.setVisibility(GONE);
        drawerHost.setVisibility(GONE);
        liveNetworkSummaryText = null;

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
        scrimView.setVisibility(GONE);
        drawerHost.setVisibility(GONE);
        navCollapsedToBall = true;
        syncNavAndBallVisibility();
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
        this.hostName = name == null ? "" : name;
        this.hostPlatform = platform == null || platform.isEmpty() ? "windows" : platform;
        this.displays = displayList == null ? new JSONArray() : displayList;
        this.selectedDisplay = selectedDisp;
        if (drawerOpen) renderDrawerContent();
    }

    void updateVideoSettings(RemoteVideoSettings settings) {
        if (settings != null) this.videoSettings = settings;
        if (drawerOpen && (currentPage == SubPage.MAIN || currentPage == SubPage.DISPLAY)) {
            renderDrawerContent();
        }
    }

    void updateDisplayResolutions(RemoteDisplayResolutions resolutions, int selectedDisp) {
        if (resolutions != null) this.displayResolutions = resolutions;
        this.selectedDisplay = selectedDisp;
        if (drawerOpen && currentPage == SubPage.DISPLAY) {
            renderDrawerContent();
        }
    }

    void updateNetworkStatistics(RemoteNetworkStatistics.Snapshot snapshot) {
        this.latestStats = snapshot;
        if (drawerOpen && currentPage == SubPage.NETWORK_STATS && liveNetworkSummaryText != null) {
            liveNetworkSummaryText.setText(formatDetailedNetworkStats(snapshot));
        }
    }

    void refreshIfOpen() {
        rebuildPrimaryNavItems();
        if (drawerOpen) renderDrawerContent();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        boolean nextLand = w >= h;
        if (nextLand != isLandscape) {
            isLandscape = nextLand;
        }
        post(() -> {
            rebuildOrientationLayout();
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
        if (isLandscape) {
            int navW = UuTheme.dp(ctx, 54);
            LayoutParams navLp = new LayoutParams(navW, LayoutParams.MATCH_PARENT, Gravity.RIGHT | Gravity.TOP);
            primaryNavContainer.setOrientation(LinearLayout.VERTICAL);
            primaryNavContainer.setLayoutParams(navLp);

            int drawerW = Math.min(UuTheme.dp(ctx, 340), Math.max(UuTheme.dp(ctx, 260), getWidth() - navW - UuTheme.dp(ctx, 24)));
            LayoutParams dLp = new LayoutParams(drawerW, LayoutParams.MATCH_PARENT, Gravity.RIGHT | Gravity.TOP);
            dLp.rightMargin = navCollapsedToBall ? UuTheme.dp(ctx, 8) : navW;
            dLp.topMargin = UuTheme.dp(ctx, 6);
            dLp.bottomMargin = UuTheme.dp(ctx, 6);
            drawerHost.setLayoutParams(dLp);
        } else {
            int navH = UuTheme.dp(ctx, 56);
            LayoutParams navLp = new LayoutParams(LayoutParams.MATCH_PARENT, navH, Gravity.BOTTOM | Gravity.LEFT);
            primaryNavContainer.setOrientation(LinearLayout.HORIZONTAL);
            primaryNavContainer.setLayoutParams(navLp);

            int maxH = getHeight() > 0 ? Math.round(getHeight() * 0.68f) : UuTheme.dp(ctx, 440);
            LayoutParams dLp = new LayoutParams(LayoutParams.MATCH_PARENT, maxH, Gravity.BOTTOM | Gravity.LEFT);
            dLp.bottomMargin = navCollapsedToBall ? UuTheme.dp(ctx, 8) : navH;
            dLp.leftMargin = UuTheme.dp(ctx, 6);
            dLp.rightMargin = UuTheme.dp(ctx, 6);
            drawerHost.setLayoutParams(dLp);
        }
    }

    // =========================================================================
    // Heterogeneous 4-Item Primary Navigation Bar (Report 27 §2.2 & §7.2)
    // Landscape (top->bottom): 操作, 键盘, 显示桌面, 显示所有窗口 (+ 收起)
    // Portrait (left->right):  显示所有窗口, 显示桌面, 键盘, 操作
    // =========================================================================
    private void rebuildPrimaryNavItems() {
        Context ctx = getContext();
        primaryNavContainer.removeAllViews();
        primaryNavContainer.setGravity(Gravity.CENTER);

        record NavSpec(String title, int iconRes, boolean active, Runnable tap) {}

        NavSpec opItem = new NavSpec("操作", R.drawable.uu_ic_nav_operate, drawerOpen, this::toggleControlCenter);
        NavSpec kbItem = new NavSpec("键盘", R.drawable.uu_ic_nav_keyboard, false, () -> {
            closeControlCenter();
            actions.onToggleKeyboardPanel();
        });
        NavSpec deskItem = new NavSpec("显示桌面", R.drawable.uu_ic_nav_desktop, false, () -> {
            closeControlCenter();
            engine.triggerSystemAction(UuNativeEngine.SYS_SHOW_DESKTOP);
        });
        NavSpec winItem = new NavSpec("显示所有窗口", R.drawable.uu_ic_nav_windows, false, () -> {
            closeControlCenter();
            engine.triggerSystemAction(UuNativeEngine.SYS_SHOW_ALL_WINDOWS);
        });

        NavSpec[] ordered = isLandscape
                ? new NavSpec[]{opItem, kbItem, deskItem, winItem}
                : new NavSpec[]{winItem, deskItem, kbItem, opItem};

        for (NavSpec spec : ordered) {
            LinearLayout cell = new LinearLayout(ctx);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            int tint = spec.active() ? UuTheme.BRAND_BLUE : Color.WHITE;
            ImageView ic = UuTheme.iconView(ctx, spec.iconRes(), tint, 20);
            cell.addView(ic);

            TextView tv = UuTheme.label(ctx, spec.title(), 9.5f, tint, spec.active());
            tv.setGravity(Gravity.CENTER);
            tv.setMaxLines(1);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.topMargin = UuTheme.dp(ctx, 2);
            cell.addView(tv, tLp);

            cell.setBackground(UuTheme.rippleRoundRect(ctx,
                    spec.active() ? UuTheme.BRAND_BLUE_TRANSLUCENT : Color.TRANSPARENT, 8, 0, 0));
            cell.setOnClickListener(v -> spec.tap().run());

            LinearLayout.LayoutParams cellLp = isLandscape
                    ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                    : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            int m = UuTheme.dp(ctx, 2);
            cellLp.setMargins(m, m, m, m);
            primaryNavContainer.addView(cell, cellLp);
        }

        // Collapse-to-floating-ball button at tail of landscape strip
        if (isLandscape) {
            ImageView foldBtn = UuTheme.iconView(ctx, R.drawable.uu_ic_chevron_right, UuTheme.TEXT_SECONDARY_DARK, 18);
            int pad = UuTheme.dp(ctx, 8);
            foldBtn.setPadding(pad, pad, pad, pad);
            foldBtn.setOnClickListener(v -> collapseToFloatingBall());
            LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 34));
            primaryNavContainer.addView(foldBtn, fLp);
        }
    }

    // =========================================================================
    // Control Center Drawer Stack Renderer
    // =========================================================================
    private void navigateTo(SubPage next) {
        backStack.push(currentPage);
        currentPage = next;
        renderDrawerContent();
    }

    private void renderDrawerContent() {
        Context ctx = getContext();
        drawerHost.removeAllViews();
        liveNetworkSummaryText = null;

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        int pad = UuTheme.dp(ctx, 12);
        outer.setPadding(pad, pad, pad, pad);

        // Header bar
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        if (currentPage != SubPage.MAIN) {
            ImageView backBtn = UuTheme.iconView(ctx, R.drawable.uu_ic_back, Color.WHITE, 20);
            int bp = UuTheme.dp(ctx, 4);
            backBtn.setPadding(bp, bp, bp, bp);
            backBtn.setOnClickListener(v -> handleBackPressed());
            header.addView(backBtn, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 28), UuTheme.dp(ctx, 28)));
        }

        String headerTitle = switch (currentPage) {
            case MAIN -> hostName.isEmpty() ? "远控操作中心" : hostName;
            case DISPLAY -> "显示设置";
            case SECURITY -> "安全与剪切板";
            case PERIPHERALS -> "外设与麦克风";
            case MORE -> "更多功能";
            case NETWORK_STATS -> "实时网络状态";
            case ADVANCED -> "高级选项";
        };
        TextView titleTv = UuTheme.label(ctx, headerTitle, 15, Color.WHITE, true);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (currentPage != SubPage.MAIN) hLp.leftMargin = UuTheme.dp(ctx, 6);
        header.addView(titleTv, hLp);

        if (currentPage == SubPage.MAIN) {
            TextView foldPill = UuTheme.label(ctx, "收起工具栏", 11, UuTheme.TEXT_SECONDARY_DARK, false);
            foldPill.setPadding(UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 4), UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 4));
            foldPill.setBackground(UuTheme.rippleRoundRect(ctx, UuTheme.CARD_DARK_ELEVATED, 6, 0, 0));
            foldPill.setOnClickListener(v -> collapseToFloatingBall());
            header.addView(foldPill);
        }

        ImageView closeIc = UuTheme.iconView(ctx, R.drawable.uu_ic_close, UuTheme.TEXT_SECONDARY_DARK, 20);
        int cp = UuTheme.dp(ctx, 4);
        closeIc.setPadding(cp, cp, cp, cp);
        closeIc.setOnClickListener(v -> closeControlCenter());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 28), UuTheme.dp(ctx, 28));
        cLp.leftMargin = UuTheme.dp(ctx, 6);
        header.addView(closeIc, cLp);

        outer.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, UuTheme.dp(ctx, 10), 0, UuTheme.dp(ctx, 6));

        switch (currentPage) {
            case MAIN -> buildMainPage(ctx, body);
            case DISPLAY -> buildDisplayPage(ctx, body);
            case SECURITY -> buildSecurityPage(ctx, body);
            case PERIPHERALS -> buildPeripheralsPage(ctx, body);
            case MORE -> buildMorePage(ctx, body);
            case NETWORK_STATS -> buildNetworkStatsPage(ctx, body);
            case ADVANCED -> buildAdvancedPage(ctx, body);
        }

        scroll.addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        outer.addView(scroll, sLp);
        drawerHost.addView(outer, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private void buildMainPage(Context ctx, LinearLayout body) {
        // 1. Horizontally scrollable Quick Action Strip
        HorizontalScrollView quickScroll = new HorizontalScrollView(ctx);
        quickScroll.setHorizontalScrollBarEnabled(false);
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

        // 2. Input & Keymapping Card
        LinearLayout inputCard = makeCard(ctx);
        boolean voDisabled = actions.isViewOnly();

        // Keymapping toggle + Active Plan Chip
        addSwitchRow(ctx, inputCard, "启用按键映射", "开启游戏虚拟按键与轮盘操控",
                prefs.keymappingEnabled(), !voDisabled, checked -> {
                    prefs.setKeymappingEnabled(checked);
                    actions.onControlModeUpdated();
                    applyAutoHideRuleOnModeChange();
                    renderDrawerContent();
                });

        JSONObject activePlan = prefs.findVkPlan(prefs.activeVkPlanId());
        JSONObject planInfo = activePlan.optJSONObject("config_info");
        String planName = planInfo != null ? planInfo.optString("name", "默认键鼠方案") : "默认键鼠方案";

        LinearLayout planRow = new LinearLayout(ctx);
        planRow.setOrientation(LinearLayout.HORIZONTAL);
        planRow.setGravity(Gravity.CENTER_VERTICAL);
        planRow.setPadding(0, UuTheme.dp(ctx, 4), 0, UuTheme.dp(ctx, 8));

        TextView planBtn = UuTheme.label(ctx, "当前方案：" + planName + " ›", 12, UuTheme.SELECTED_BORDER_BLUE, true);
        planBtn.setPadding(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 6));
        planBtn.setBackground(UuTheme.rippleRoundRect(ctx, UuTheme.CARD_DARK_ELEVATED, 7, 0, 0));
        planBtn.setOnClickListener(v -> {
            closeControlCenter();
            actions.onOpenVkPlanLibrary();
        });
        planRow.addView(planBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView editVkBtn = UuTheme.pillButton(ctx, "编辑布局", true, () -> {
            closeControlCenter();
            actions.onOpenVkCanvasEditor();
        });
        LinearLayout.LayoutParams evLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        evLp.leftMargin = UuTheme.dp(ctx, 8);
        planRow.addView(editVkBtn, evLp);
        inputCard.addView(planRow);

        inputCard.addView(UuTheme.divider(ctx, true));

        // Screen Touch vs Mouse Pointer segmented selector
        TextView modeHdr = UuTheme.label(ctx, "触屏交互模式", 12, UuTheme.TEXT_SECONDARY_DARK, false);
        modeHdr.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 6));
        inputCard.addView(modeHdr);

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

        addSwitchRow(ctx, inputCard, "虚拟鼠标面板", "悬浮触控板与独立左/中/右键及滚轮条",
                prefs.virtualMouseVisible(), !voDisabled, checked -> {
                    prefs.setVirtualMouseVisible(checked);
                    actions.onVirtualMouseToggled(checked);
                });

        if (session.supportsNativeTouch()) {
            boolean rawTouch = prefs.baseControlMode() == UuNativeEngine.MODE_RAW_MULTI_TOUCH;
            addSwitchRow(ctx, inputCard, "原生多点触控直通", "将最多 10 指触控直接注入被控系统",
                    rawTouch, !voDisabled, checked -> {
                        prefs.setBaseControlMode(checked ? UuNativeEngine.MODE_RAW_MULTI_TOUCH
                                : UuNativeEngine.MODE_NORMAL_TOUCH);
                        actions.onControlModeUpdated();
                        renderDrawerContent();
                    });
        }
        body.addView(inputCard);

        // 3. Sub-Drawer Entry Card
        LinearLayout navCard = makeCard(ctx);
        String qualityName = switch (videoSettings.selection.quality) {
            case 0 -> "流畅";
            case 2 -> "原画";
            default -> "高清";
        };
        String dispSummary = qualityName + " · " + videoSettings.selection.frameRate + "FPS";
        addNavRow(ctx, navCard, R.drawable.uu_ic_display, "显示", dispSummary, () -> navigateTo(SubPage.DISPLAY));
        navCard.addView(UuTheme.divider(ctx, true));

        String secSummary = session.privacyScreenState().active() ? "隐私屏已开启" : "剪切板同步";
        addNavRow(ctx, navCard, R.drawable.uu_ic_security, "安全", secSummary, () -> navigateTo(SubPage.SECURITY));
        navCard.addView(UuTheme.divider(ctx, true));

        int hidCount = listConnectedPeripherals().size();
        addNavRow(ctx, navCard, R.drawable.uu_ic_peripheral, "外设",
                hidCount > 0 ? (hidCount + " 个设备") : "键鼠映射 / 麦克风",
                () -> navigateTo(SubPage.PERIPHERALS));
        navCard.addView(UuTheme.divider(ctx, true));

        addNavRow(ctx, navCard, R.drawable.uu_ic_more, "更多", "文件传输 / 网络 / 高级", () -> navigateTo(SubPage.MORE));
        body.addView(navCard);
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

        videoCard.addView(sectionTitle(ctx, "编码自适应策略"));
        videoCard.addView(makeSegmentedRow(ctx, new String[]{"帧率优先", "画质优先", "均衡"},
                Math.max(0, Math.min(2, videoSettings.selection.preference)), canEditVideo,
                idx -> actions.onChangeVideoSetting(2, idx)));

        if (videoSettings.failed) {
            TextView retryBtn = UuTheme.pillButton(ctx, "画质调整失败，点击重试", false, actions::onRetryVideoSettings);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = UuTheme.dp(ctx, 8);
            videoCard.addView(retryBtn, rLp);
        }
        body.addView(videoCard);

        // Remote Resolution Picker
        RemoteDisplayResolutions.Display curDisp = displayResolutions.display(selectedDisplay);
        if (curDisp != null && !curDisp.modes.isEmpty()) {
            LinearLayout resCard = makeCard(ctx);
            resCard.addView(sectionTitle(ctx, "被控端屏幕分辨率"));
            int maxShown = Math.min(12, curDisp.modes.size());
            for (int i = 0; i < maxShown; i++) {
                RemoteDisplayResolutions.Mode m = curDisp.modes.get(i);
                boolean isCurrent = curDisp.current != null && curDisp.current.same(m);
                TextView row = UuTheme.label(ctx,
                        m.width + " × " + m.height + (isCurrent ? "  (当前)" : ""),
                        13, isCurrent ? UuTheme.SELECTED_BORDER_BLUE : Color.WHITE, isCurrent);
                row.setPadding(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 9), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 9));
                row.setBackground(UuTheme.rippleRoundRect(ctx,
                        isCurrent ? UuTheme.BRAND_BLUE_TRANSLUCENT : Color.TRANSPARENT, 7, 0, 0));
                row.setOnClickListener(v -> {
                    if (!actions.isViewOnly()) {
                        engine.notifyPendingDisplayChange();
                        actions.onSelectResolution(m);
                    }
                });
                resCard.addView(row);
            }
            body.addView(resCard);
        }

        // Viewport helpers
        LinearLayout vpCard = makeCard(ctx);
        addSwitchRow(ctx, vpCard, "键盘弹出自动上移防遮挡", "根据光标位置智能上移画面",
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

    private void buildSecurityPage(Context ctx, LinearLayout body) {
        LinearLayout secCard = makeCard(ctx);
        RemotePrivacyScreen ps = session.privacyScreenState();

        if (session.supportsPrivacyScreen()) {
            addSwitchRow(ctx, secCard, "开启被控端隐私屏", "黑屏隐藏远端显示器画面并阻止被控端键鼠操作",
                    ps.active(), !actions.isViewOnly(), checked -> {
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
        String lockDesc = Boolean.TRUE.equals(lockPol)
                ? "被控端已开启“断开连接后自动锁屏”"
                : "可在点击“退出远控”时选择“锁屏并断开”";
        TextView lockInfo = UuTheme.label(ctx, "断开连接锁屏策略：" + lockDesc, 12, UuTheme.TEXT_SECONDARY_DARK, false);
        lockInfo.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 8));
        secCard.addView(lockInfo);
        body.addView(secCard);

        LinearLayout clipCard = makeCard(ctx);
        addSwitchRow(ctx, clipCard, "自动同步双端剪切板", "远端复制或本机切回前台时自动同步文本",
                prefs.clipboardAutoSync(), true, prefs::setClipboardAutoSync);
        TextView manualClip = UuTheme.pillButton(ctx, "手动编辑 / 发送剪切板文本", false, () -> {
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
        addNavRow(ctx, mainList, R.drawable.uu_ic_file_transfer, "文件传输", "发送照片/文件 · 从电脑下载", () -> {
            closeControlCenter();
            actions.onOpenFileTransferPage();
        });
        mainList.addView(UuTheme.divider(ctx, true));
        addNavRow(ctx, mainList, R.drawable.uu_ic_network, "网络状态", "RTT 延迟 · 帧率 · 码率 · 丢包率",
                () -> navigateTo(SubPage.NETWORK_STATS));
        mainList.addView(UuTheme.divider(ctx, true));
        addNavRow(ctx, mainList, R.drawable.uu_ic_settings, "高级选项", "长按右键 · 悬浮键盘 · 修饰键持久锁定",
                () -> navigateTo(SubPage.ADVANCED));
        mainList.addView(UuTheme.divider(ctx, true));
        addNavRow(ctx, mainList, R.drawable.uu_ic_guide, "操控指南", "查看触控与指针手势图解", () -> {
            closeControlCenter();
            actions.onOpenOnboardingGuide();
        });
        body.addView(mainList);

        // Toolbar Auto-Hide Policy
        LinearLayout hideCard = makeCard(ctx);
        hideCard.addView(sectionTitle(ctx, "工具栏自动收起为悬浮球"));
        hideCard.addView(makeSegmentedRow(ctx,
                new String[]{"启用按键映射时", "始终收起", "从不收起"},
                prefs.toolbarAutoHidePolicy(), true, idx -> {
                    prefs.setToolbarAutoHidePolicy(idx);
                    applyAutoHideRuleOnModeChange();
                }));
        body.addView(hideCard);

        // System Quick Actions
        LinearLayout sysCard = makeCard(ctx);
        sysCard.addView(sectionTitle(ctx, "系统快捷操作"));
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.VERTICAL);

        TextView lockBtn = UuTheme.pillButton(ctx, "锁定电脑桌面", false, () -> {
            closeControlCenter();
            engine.triggerSystemAction(UuNativeEngine.SYS_LOCK_WORKSTATION);
        });
        row.addView(lockBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        boolean isMac = "macos".equalsIgnoreCase(hostPlatform);
        TextView tmBtn = UuTheme.pillButton(ctx, isMac ? "打开强制退出应用窗口" : "打开任务管理器 (Ctrl+Shift+Esc)", false, () -> {
            closeControlCenter();
            engine.triggerSystemAction(UuNativeEngine.SYS_TASK_MANAGER);
        });
        LinearLayout.LayoutParams tmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tmLp.topMargin = UuTheme.dp(ctx, 6);
        row.addView(tmBtn, tmLp);

        if ("windows".equalsIgnoreCase(hostPlatform)) {
            TextView cadBtn = UuTheme.pillButton(ctx, "发送 Ctrl + Alt + Del 安全指令", false, () -> {
                closeControlCenter();
                engine.triggerSystemAction(UuNativeEngine.SYS_CTRL_ALT_DEL);
            });
            LinearLayout.LayoutParams cadLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cadLp.topMargin = UuTheme.dp(ctx, 6);
            row.addView(cadBtn, cadLp);
        }
        sysCard.addView(row);
        body.addView(sysCard);
    }

    private void buildNetworkStatsPage(Context ctx, LinearLayout body) {
        LinearLayout card = makeCard(ctx);
        TextView statsTv = UuTheme.label(ctx, formatDetailedNetworkStats(latestStats), 13, Color.WHITE, false);
        statsTv.setLineSpacing(UuTheme.dpF(ctx, 4), 1.0f);
        liveNetworkSummaryText = statsTv;
        card.addView(statsTv);
        body.addView(card);
    }

    private void buildAdvancedPage(Context ctx, LinearLayout body) {
        LinearLayout card = makeCard(ctx);
        card.addView(sectionTitle(ctx, "交互增强开关"));
        addSwitchRow(ctx, card, "单指长按 (300ms) 触发右键",
                "关闭时保持 UU 默认单指长按左键拖拽，双指短按触发右键",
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
        addSwitchRow(ctx, card, "虚拟鼠标面板跟随光标",
                "开启后虚拟鼠标自动停靠在远程光标旁，关闭后可自由拖动位置",
                prefs.virtualMouseFollowsPointer(), true, checked -> {
                    prefs.setVirtualMouseFollowsPointer(checked);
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
        int p = UuTheme.dp(ctx, 11);
        card.setPadding(p, UuTheme.dp(ctx, 8), p, UuTheme.dp(ctx, 8));
        card.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_BG, UuTheme.dpF(ctx, 10), 0, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UuTheme.dp(ctx, 9);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView sectionTitle(Context ctx, String text) {
        TextView tv = UuTheme.label(ctx, text, 12, UuTheme.TEXT_SECONDARY_DARK, true);
        tv.setPadding(0, UuTheme.dp(ctx, 4), 0, UuTheme.dp(ctx, 6));
        return tv;
    }

    private View makeQuickTile(Context ctx, String title, int iconRes, int iconTint,
                               boolean active, Runnable onClick) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int bg = active ? UuTheme.BRAND_BLUE : UuTheme.CARD_DARK_BG;
        box.setBackground(UuTheme.rippleRoundRect(ctx, bg, 10, 0, 0));
        int p = UuTheme.dp(ctx, 8);
        box.setPadding(p, p, p, p);

        box.addView(UuTheme.iconView(ctx, iconRes, iconTint, 21));
        TextView tv = UuTheme.label(ctx, title, 10.5f,
                iconTint == UuTheme.DANGER_RED ? UuTheme.DANGER_RED : Color.WHITE, active);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = UuTheme.dp(ctx, 4);
        box.addView(tv, tLp);
        box.setOnClickListener(v -> onClick.run());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 64), UuTheme.dp(ctx, 60));
        lp.setMarginEnd(UuTheme.dp(ctx, 7));
        box.setLayoutParams(lp);
        return box;
    }

    private void addSwitchRow(Context ctx, LinearLayout parent, String title, String subtitle,
                              boolean checked, boolean enabled, java.util.function.Consumer<Boolean> onToggle) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, UuTheme.dp(ctx, 7), 0, UuTheme.dp(ctx, 7));

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(UuTheme.label(ctx, title, 13.5f, enabled ? Color.WHITE : UuTheme.TEXT_MUTED_DARK, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            col.addView(UuTheme.label(ctx, subtitle, 11f, UuTheme.TEXT_SECONDARY_DARK, false));
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        sw.setEnabled(enabled);
        sw.setOnCheckedChangeListener((btn, val) -> onToggle.accept(val));
        row.addView(sw);
        parent.addView(row);
    }

    private void addNavRow(Context ctx, LinearLayout parent, int iconRes, String title,
                           String detail, Runnable onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pv = UuTheme.dp(ctx, 10);
        row.setPadding(UuTheme.dp(ctx, 4), pv, UuTheme.dp(ctx, 4), pv);
        row.setBackground(UuTheme.rippleRoundRect(ctx, Color.TRANSPARENT, 8, 0, 0));

        row.addView(UuTheme.iconView(ctx, iconRes, Color.WHITE, 19));
        TextView t = UuTheme.label(ctx, title, 13.5f, Color.WHITE, true);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = UuTheme.dp(ctx, 10);
        row.addView(t, tLp);

        if (detail != null && !detail.isEmpty()) {
            TextView d = UuTheme.label(ctx, detail, 11.5f, UuTheme.TEXT_SECONDARY_DARK, false);
            row.addView(d);
        }
        ImageView chev = UuTheme.iconView(ctx, R.drawable.uu_ic_chevron_right, UuTheme.TEXT_MUTED_DARK, 16);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 16), UuTheme.dp(ctx, 16));
        cLp.leftMargin = UuTheme.dp(ctx, 4);
        row.addView(chev, cLp);

        row.setOnClickListener(v -> onClick.run());
        parent.addView(row);
    }

    private View makeSegmentedRow(Context ctx, String[] options, int selectedIdx,
                                  boolean enabled, java.util.function.IntConsumer onSelect) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        int p = UuTheme.dp(ctx, 3);
        bar.setPadding(p, p, p, p);
        bar.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_ELEVATED, UuTheme.dpF(ctx, 8), 0, 0));

        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            boolean sel = (i == selectedIdx);
            TextView chip = UuTheme.label(ctx, options[i], 12,
                    !enabled ? UuTheme.TEXT_MUTED_DARK : Color.WHITE, sel);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 7));
            if (sel) {
                chip.setBackground(UuTheme.roundRect(UuTheme.BRAND_BLUE, UuTheme.dpF(ctx, 6), 0, 0));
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
    // 40dp Draggable 4-Edge Snap & Idle-Peek Floating Ball (Report 27 §7.1)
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
            setBackground(UuTheme.circle(UuTheme.FLOATING_BALL_BG,
                    Math.max(1, UuTheme.dp(ctx, 1.5f)), UuTheme.FLOATING_BALL_RING));
            setElevation(UuTheme.dpF(ctx, 9));

            ImageView ic = UuTheme.iconView(ctx, R.drawable.uu_ic_floating_ball, Color.WHITE, 22);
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
            float half = size * 0.48f;
            float targetX = getTranslationX();
            float targetY = getTranslationY();
            switch (edge) {
                case 0 -> targetX = -half;
                case 1 -> targetX = parentW - size + half;
                case 2 -> targetY = -half;
                case 3 -> targetY = parentH - size + half;
            }
            animate().alpha(0.45f).translationX(targetX).translationY(targetY).setDuration(240).start();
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
