package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen Glacier Mist Multi-Tab Dual-Track Terminal Workbench for Android.
 * Features:
 * - Track A: Direct / ProxyJump SSHv2 + Strict TOFU SHA-256 + Live 2FA/OTP + SFTP (tracked progress/cancel/rename) + Live -L Port Forwarding
 * - Track B: Zero-SSH Persistent P2P Remote PTY + Session Re-Attach + 0ms OOB SIGINT
 * - TargetSdk 36 Edge-to-Edge WindowInsets (statusBars + displayCutout + navigationBars + IME)
 * - Paired Dark / Light paper canvas theme + Zero-Scroll Row 1 adaptive extra-key bar with hold/scrub 4-way arrows
 * - Interactive long-press selection action bar with unwrapped URL launch
 */
@SuppressLint("ViewConstructor")
final class UuTerminalOverlayView {

    interface HostCallbacks {
        boolean isP2pAvailable();
        default boolean isTerminalOnlyP2p() { return false; }
        default String getRemoteDeviceId() { return ""; }
        String getRemoteDeviceName();
        default void onUpgradeToDesktop() {}
        default void onP2pTabsEmpty() {}
        default void onRestoreOrientation() {}
        default void onEnsureSshKeepAlive() {}
        void onRequestUploadFile(String remoteDir, int tabId, Runnable onUploaded);
        default void onRequestUploadFileTracked(String remoteDir, int tabId,
                                                java.util.function.BiConsumer<File, String> onStagedFileReady) {
            onRequestUploadFile(remoteDir, tabId, () -> {});
        }
        void onShareDownloadedFile(File localFile);
        void onDismissed();
    }

    private static final ExecutorService IO_POOL = Executors.newFixedThreadPool(3);

    private final Activity activity;
    private final UuSshNative nativeTerm = UuSshNative.shared();
    private final SshHostStore hostStore;
    private final HostCallbacks hostCallbacks;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private LinearLayout rootLayout;
    private LinearLayout topBar;
    private FrameLayout stageBody;
    private LinearLayout extraKeyContainer;
    private UuTerminalCanvasView canvasView;
    private LinearLayout tabsStrip;
    private LinearLayout topHudStack;
    private LinearLayout bottomHudStack;
    private TextView scrollbackPill;
    private TextView fontHudPill;
    private LinearLayout selectionActionBar;
    private TextView selectionOpenUrlBtn;
    private final List<TextView> selectionNeutralButtons = new ArrayList<>();
    private LinearLayout statusOverlay;
    private TextView statusTitleView;
    private TextView statusSubView;
    private TextView statusReconnectBtn;
    private TextView statusDismissBtn;
    private TextView statusEmptySshBtn;
    private TextView statusEmptyP2pBtn;
    private LinearLayout exitedBanner;
    private TextView exitedBannerText;
    private TextView exitedBannerBtn;
    private String lastTabsSignature = "";
    private HorizontalScrollView symbolScroll;
    private TextView ctrlKeyBtn;
    private TextView altKeyBtn;
    private TextView kbToggleBtn;
    private TextView sftpBtn;
    private int activeTabState = 0;
    private TextView forwardBtn;
    private TextView p2pListBtn;
    private TextView closeTopBtn;
    private TextView moreTopBtn;
    private final List<TextView> neutralExtraKeyButtons = new ArrayList<>();
    private final List<TextView> tintedExtraKeyButtons = new ArrayList<>();
    private LinearLayout arrowClusterPad;
    private final List<TextView> arrowClusterCells = new ArrayList<>();

    private int activeTabId = 0;
    private int ctrlState = 0; // 0=off, 1=latched, 2=locked
    private int altState = 0;
    private int lastCols = 80;
    private int lastRows = 24;
    private boolean imeVisible = false;
    private boolean canvasLight = false;
    private long lastBackPressMs = 0;
    private String currentSelectedText = "";
    private String currentSelectedUrl = null;
    private final Set<Integer> dismissedErrorTabs = new HashSet<>();

    private boolean tofuDialogShowing = false;
    private int tofuDialogTabId = 0;
    private boolean authDialogShowing = false;
    private int authDialogTabId = 0;
    private Runnable p2pListRefreshHook;
    private Runnable hideFontHudRunnable;

    private final UuSshNative.Observer observer = new UuSshNative.Observer() {
        @Override
        public void onGridDirty(int tabId) {
            if (tabId == activeTabId && canvasView != null) {
                canvasView.scheduleRefresh();
            }
        }

        @Override
        public void onTabUpdated(String tabJson) {
            refreshTabsUi();
            if (canvasView != null) canvasView.scheduleRefresh();
        }

        @Override
        public void onOscClipboard(int tabId, String text) {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && text != null) {
                cm.setPrimaryClip(ClipData.newPlainText("CrossDeskTerminal", text));
                toast(L10n.tr("已通过 OSC 52 同步远端剪贴板"));
            }
        }

        @Override
        public void onBell(int tabId) {
            if (canvasView != null) canvasView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        }

        @Override
        public void onP2pListRefreshed() {
            if (p2pListRefreshHook != null) p2pListRefreshHook.run();
        }
    };

    UuTerminalOverlayView(Activity activity, HostCallbacks hostCallbacks) {
        this.activity = activity;
        this.hostStore = SshHostStore.get(activity);
        this.hostCallbacks = hostCallbacks;
        this.canvasLight = LiquidGlass.isLightTheme();
        float dmW = activity.getResources().getDisplayMetrics().widthPixels;
        float dmH = activity.getResources().getDisplayMetrics().heightPixels;
        float estCellW = Math.max(8f, UuTheme.dp(activity, 8f));
        float estCellH = Math.max(16f, UuTheme.dp(activity, 18f));
        this.lastCols = Math.max(32, Math.min(160, (int) Math.floor(Math.max(160f, dmW - dp(16)) / estCellW)));
        this.lastRows = Math.max(14, Math.min(60, (int) Math.floor(Math.max(200f, dmH - dp(180)) / estCellH)));
    }

    private int dp(float v) { return UuTheme.dp(activity, v); }
    private void toast(String msg) { Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show(); }

    boolean isShowing() { return dialog != null && dialog.isShowing(); }

    void syncThemeIfShowing() {
        if (!isShowing()) return;
        boolean appLight = LiquidGlass.isLightTheme();
        if (canvasLight != appLight) {
            canvasLight = appLight;
            lastTabsSignature = "";
            applyChromeTheme();
            if (canvasView != null) canvasView.refreshGridNow();
        }
    }

    void destroy() {
        nativeTerm.removeObserver(observer);
        if (hideFontHudRunnable != null) main.removeCallbacks(hideFontHudRunnable);
        if (dialog != null && dialog.isShowing()) {
            try { dialog.dismiss(); } catch (Exception ignored) {}
        }
        neutralExtraKeyButtons.clear();
        tintedExtraKeyButtons.clear();
        selectionNeutralButtons.clear();
        arrowClusterCells.clear();
        arrowClusterPad = null;
        lastTabsSignature = "";
        dialog = null;
    }

    void openSshHost(SshHostStore.HostRecord host) {
        hostStore.markUsed(host.id);
        String cfg = hostStore.buildConnectConfigJson(host, null, null, null, null, lastCols, lastRows);
        int tabId = nativeTerm.openSsh(host.displayName(), cfg);
        if (tabId > 0) {
            nativeTerm.associateTabHostRecord(tabId, host.id);
            dismissedErrorTabs.remove(tabId);
            activeTabId = tabId;
            if (hostCallbacks != null) hostCallbacks.onEnsureSshKeepAlive();
            show();
        }
    }

    void openQuickSsh(String host, int port, String username, String authKind,
                      String password, String pem, String passphrase, boolean saveAsHost) {
        SshHostStore.HostRecord rec = new SshHostStore.HostRecord();
        rec.name = username + "@" + host;
        rec.host = host;
        rec.port = port;
        rec.username = username;
        rec.authKind = authKind;
        if (saveAsHost) {
            hostStore.upsertHost(rec,
                    "private_key".equals(authKind) ? null : password,
                    "private_key".equals(authKind) ? pem : null,
                    "private_key".equals(authKind) ? passphrase : null);
            openSshHost(rec);
        } else {
            String cfg = hostStore.buildConnectConfigJson(rec, password, pem, passphrase, null, lastCols, lastRows);
            int tabId = nativeTerm.openSsh(rec.displayName(), cfg);
            if (tabId > 0) {
                dismissedErrorTabs.remove(tabId);
                activeTabId = tabId;
                show();
            }
        }
    }

    void openP2pTerminal(String title) {
        int tabId = nativeTerm.openP2p(title == null || title.isEmpty() ? L10n.tr("远程终端") : title,
                hostStore.effectiveP2pShellForController(), "", lastCols, lastRows, true);
        if (tabId > 0) {
            dismissedErrorTabs.remove(tabId);
            activeTabId = tabId;
            nativeTerm.requestP2pList();
            show();
        }
    }

    boolean resumeExistingP2pTab() {
        try {
            JSONArray arr = new JSONArray(nativeTerm.tabsJson());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject tab = arr.getJSONObject(i);
                int st = tab.optInt("state", 0);
                if ("p2p".equals(tab.optString("track")) && st != 3 && st != 4) {
                    int tid = tab.optInt("tabId", 0);
                    if (tid > 0) {
                        activeTabId = tid;
                        show();
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    void show() {
        boolean appLight = LiquidGlass.isLightTheme();
        if (isShowing()) {
            if (canvasLight != appLight) {
                canvasLight = appLight;
                applyChromeTheme();
            } else {
                refreshTabsUi();
            }
            if (canvasView != null) canvasView.refreshGridNow();
            return;
        }
        canvasLight = appLight;

        dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        rootLayout = new LinearLayout(activity);
        rootLayout.setOrientation(LinearLayout.VERTICAL);

        // Edge-to-Edge WindowInsets for Android 15/16 (targetSdk 36) + real IME visibility tracking
        rootLayout.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets sys = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
                boolean nowIme = insets.isVisible(WindowInsets.Type.ime());
                if (nowIme != imeVisible) {
                    imeVisible = nowIme;
                    updateKbToggleVisual();
                }
                return WindowInsets.CONSUMED;
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                boolean nowIme = insets.getSystemWindowInsetBottom() > dp(120);
                if (nowIme != imeVisible) {
                    imeVisible = nowIme;
                    updateKbToggleVisual();
                }
                return insets.consumeSystemWindowInsets();
            }
        });

        // 1. Top Multi-Tab & Actions Bar
        topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(8), dp(6), dp(8), dp(6));

        closeTopBtn = roundIconBtn("↓", Color.WHITE, () -> dialog.dismiss());
        topBar.addView(closeTopBtn, new LinearLayout.LayoutParams(dp(34), dp(34)));

        HorizontalScrollView tabScroll = new HorizontalScrollView(activity);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabsStrip = new LinearLayout(activity);
        tabsStrip.setOrientation(LinearLayout.HORIZONTAL);
        tabsStrip.setGravity(Gravity.CENTER_VERTICAL);
        tabsStrip.setPadding(dp(6), 0, dp(6), 0);
        tabScroll.addView(tabsStrip);
        installGestureExclusion(tabScroll);
        topBar.addView(tabScroll, new LinearLayout.LayoutParams(0, dp(36), 1));

        sftpBtn = actionPillBtn("SFTP", LiquidGlass.ACCENT_BLUE, this::openSftpDialog);
        topBar.addView(sftpBtn, marginStart(dp(4)));

        forwardBtn = actionPillBtn("-L", LiquidGlass.ACCENT_EMERALD, this::openPortForwardsDialog);
        topBar.addView(forwardBtn, marginStart(dp(4)));

        p2pListBtn = actionPillBtn(L10n.tr("会话"), LiquidGlass.ACCENT_EMERALD, this::openP2pSessionsDialog);
        topBar.addView(p2pListBtn, marginStart(dp(4)));

        moreTopBtn = roundIconBtn("⋯", Color.WHITE, this::showGlacierActionSheet);
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        moreLp.setMarginStart(dp(4));
        topBar.addView(moreTopBtn, moreLp);

        rootLayout.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        // 2. Main Terminal Canvas + Overlays
        stageBody = new FrameLayout(activity);

        canvasView = new UuTerminalCanvasView(activity, nativeTerm, new UuTerminalCanvasView.Callbacks() {
            public int getActiveTabId() { return activeTabId; }
            public int peekModifierMask() { return peekCurrentModifiers(); }
            public int consumeModifierMask() { return consumeLatchedModifiers(); }
            public void onSendText(String utf8, int mods) {
                if (activeTabId > 0) {
                    resetScrollToBottom();
                    nativeTerm.sendText(activeTabId, utf8, mods);
                }
            }
            public void onSendSpecialKey(int specialKey, int mods) {
                if (activeTabId > 0) {
                    resetScrollToBottom();
                    nativeTerm.sendSpecialKey(activeTabId, specialKey, mods);
                }
            }
            public void onSendCtrlC() {
                if (activeTabId > 0) {
                    resetScrollToBottom();
                    nativeTerm.sendSignal(activeTabId, 2);
                }
            }
            public void onResize(int cols, int rows) {
                lastCols = cols;
                lastRows = rows;
                if (activeTabId > 0) nativeTerm.resize(activeTabId, cols, rows);
            }
            public void onScrollOffsetChanged(int offset, int maxLines) {
                if (offset > 0) {
                    scrollbackPill.setText(L10n.format("历史回滚 +{0} 行 · 回到底部", offset));
                    scrollbackPill.setVisibility(View.VISIBLE);
                } else {
                    hideScrollPill();
                }
            }
            public void onFontSizeChanged(float sp, boolean persist) {
                showFontSizeHud(Math.round(sp) + "sp");
                if (persist) {
                    activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
                            .edit().putFloat("terminalFontSizeSp", sp).apply();
                }
            }
            public void onSelectionChanged(boolean active, String selectedText, String detectedUrl) {
                onSelectionChanged(active, selectedText, detectedUrl, false);
            }
            public void onSelectionChanged(boolean active, String selectedText, String detectedUrl, boolean selectionNearTop) {
                currentSelectedText = selectedText != null ? selectedText : "";
                currentSelectedUrl = detectedUrl;
                if (selectionActionBar != null) {
                    LinearLayout desiredParent = selectionNearTop ? bottomHudStack : topHudStack;
                    if (desiredParent != null && selectionActionBar.getParent() != desiredParent) {
                        if (selectionActionBar.getParent() instanceof ViewGroup) {
                            ((ViewGroup) selectionActionBar.getParent()).removeView(selectionActionBar);
                        }
                        LinearLayout.LayoutParams selLp = new LinearLayout.LayoutParams(-2, -2);
                        selLp.topMargin = dp(6);
                        desiredParent.addView(selectionActionBar, selLp);
                    }
                    selectionActionBar.setVisibility(active ? View.VISIBLE : View.GONE);
                    if (selectionOpenUrlBtn != null) {
                        selectionOpenUrlBtn.setVisibility(
                                detectedUrl != null && !detectedUrl.isEmpty() ? View.VISIBLE : View.GONE);
                    }
                }
            }
            public void onRequestPaste() { pasteFromClipboard(); }
            public void onToast(String message) { toast(message); }
        });
        float savedSp = activity.getSharedPreferences("settings", Context.MODE_PRIVATE).getFloat("terminalFontSizeSp", 13f);
        canvasView.setLightTheme(canvasLight);
        canvasView.updateFontSize(savedSp);
        stageBody.addView(canvasView, new FrameLayout.LayoutParams(-1, -1));

        // Top HUD Stack (Font HUD + Interactive Selection Action Bar — never hides scrolled top rows!)
        topHudStack = new LinearLayout(activity);
        topHudStack.setOrientation(LinearLayout.VERTICAL);
        topHudStack.setGravity(Gravity.CENTER_HORIZONTAL);
        topHudStack.setPadding(dp(8), dp(8), dp(8), 0);

        fontHudPill = new TextView(activity);
        fontHudPill.setTextColor(Color.WHITE);
        LiquidGlass.applyMono(fontHudPill, 12f, true);
        fontHudPill.setPadding(dp(12), dp(5), dp(12), dp(5));
        GradientDrawable fhBg = new GradientDrawable();
        fhBg.setCornerRadius(dp(999));
        fhBg.setColor(0xF20369A1);
        fontHudPill.setBackground(fhBg);
        fontHudPill.setVisibility(View.GONE);
        topHudStack.addView(fontHudPill, new LinearLayout.LayoutParams(-2, -2));

        selectionActionBar = buildSelectionActionBar();
        selectionActionBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams selLp = new LinearLayout.LayoutParams(-2, -2);
        selLp.topMargin = dp(6);
        topHudStack.addView(selectionActionBar, selLp);

        stageBody.addView(topHudStack, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // Bottom HUD Stack (Scrollback pill + Exited banner — keeps top history rows 100% unobstructed!)
        bottomHudStack = new LinearLayout(activity);
        bottomHudStack.setOrientation(LinearLayout.VERTICAL);
        bottomHudStack.setGravity(Gravity.CENTER_HORIZONTAL);
        bottomHudStack.setPadding(dp(8), 0, dp(8), dp(10));

        scrollbackPill = new TextView(activity);
        scrollbackPill.setTextColor(Color.WHITE);
        LiquidGlass.applyMono(scrollbackPill, 11.5f, true);
        scrollbackPill.setPadding(dp(13), dp(7), dp(13), dp(7));
        GradientDrawable sbBg = new GradientDrawable();
        sbBg.setCornerRadius(dp(999));
        sbBg.setColor(canvasLight ? 0xF51D4ED8 : 0xF2153E75);
        sbBg.setStroke(Math.max(1, dp(0.75f)), canvasLight ? 0x45FFFFFF : 0x8838BDF8);
        scrollbackPill.setBackground(sbBg);
        scrollbackPill.setVisibility(View.GONE);
        scrollbackPill.setOnClickListener(v -> resetScrollToBottom());
        bottomHudStack.addView(scrollbackPill, new LinearLayout.LayoutParams(-2, -2));

        // Non-blocking bottom banner for Exited tabs (state == 4)
        exitedBanner = new LinearLayout(activity);
        exitedBanner.setOrientation(LinearLayout.HORIZONTAL);
        exitedBanner.setGravity(Gravity.CENTER_VERTICAL);
        exitedBanner.setPadding(dp(14), dp(8), dp(10), dp(8));
        GradientDrawable exBg = new GradientDrawable();
        exBg.setCornerRadius(dp(999));
        exBg.setColor(0xF4162030);
        exBg.setStroke(Math.max(1, dp(0.75f)), 0x99F59E0B);
        exitedBanner.setBackground(exBg);
        exitedBannerText = new TextView(activity);
        exitedBannerText.setTextColor(Color.WHITE);
        LiquidGlass.applyMono(exitedBannerText, 12f, false);
        exitedBanner.addView(exitedBannerText);
        exitedBannerBtn = LiquidGlass.primaryButton(activity, L10n.tr("重新连接"), true, this::reconnectActiveTab);
        LinearLayout.LayoutParams exBtnLp = new LinearLayout.LayoutParams(-2, dp(32));
        exBtnLp.setMarginStart(dp(10));
        exitedBanner.addView(exitedBannerBtn, exBtnLp);
        exitedBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(-2, -2);
        exLp.topMargin = dp(6);
        bottomHudStack.addView(exitedBanner, exLp);

        stageBody.addView(bottomHudStack, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // Status Overlay (Connecting state == 0, Disconnected/Error state == 3)
        statusOverlay = new LinearLayout(activity);
        statusOverlay.setOrientation(LinearLayout.VERTICAL);
        statusOverlay.setGravity(Gravity.CENTER);
        statusOverlay.setPadding(dp(20), dp(18), dp(20), dp(18));
        GradientDrawable stBg = new GradientDrawable();
        stBg.setCornerRadius(dp(18));
        stBg.setColor(0xF50D1829);
        stBg.setStroke(Math.max(1, dp(0.75f)), 0x6638BDF8);
        statusOverlay.setBackground(stBg);
        statusTitleView = new TextView(activity);
        statusTitleView.setTextColor(Color.WHITE);
        LiquidGlass.applyHeadline(statusTitleView, 15.5f, true);
        statusOverlay.addView(statusTitleView);
        statusSubView = new TextView(activity);
        statusSubView.setTextColor(0xCCA9BFD6);
        LiquidGlass.applyMono(statusSubView, 11.5f, false);
        statusSubView.setPadding(0, dp(6), 0, dp(12));
        statusSubView.setGravity(Gravity.CENTER);
        statusOverlay.addView(statusSubView);

        LinearLayout stActions = new LinearLayout(activity);
        stActions.setOrientation(LinearLayout.HORIZONTAL);
        stActions.setGravity(Gravity.CENTER);
        statusReconnectBtn = LiquidGlass.primaryButton(activity, L10n.tr("重新连接"), true, this::reconnectActiveTab);
        stActions.addView(statusReconnectBtn, new LinearLayout.LayoutParams(-2, dp(36)));
        statusDismissBtn = LiquidGlass.secondaryButton(activity, L10n.tr("查看输出"), true, () -> {
            if (activeTabId > 0) {
                dismissedErrorTabs.add(activeTabId);
                statusOverlay.setVisibility(View.GONE);
            }
        });
        LinearLayout.LayoutParams disLp = new LinearLayout.LayoutParams(-2, dp(36));
        disLp.setMarginStart(dp(8));
        stActions.addView(statusDismissBtn, disLp);

        statusEmptyP2pBtn = LiquidGlass.primaryButton(activity, L10n.tr("新建 P2P 终端"), true, () -> {
            if (hostCallbacks != null && hostCallbacks.isP2pAvailable()) {
                openP2pTerminal(hostCallbacks.getRemoteDeviceName());
            }
        });
        statusEmptyP2pBtn.setVisibility(View.GONE);
        stActions.addView(statusEmptyP2pBtn, new LinearLayout.LayoutParams(-2, dp(36)));

        statusEmptySshBtn = LiquidGlass.secondaryButton(activity, L10n.tr("连接 SSH 主机"), true, this::openNewTabPicker);
        statusEmptySshBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams esLp = new LinearLayout.LayoutParams(-2, dp(36));
        esLp.setMarginStart(dp(8));
        stActions.addView(statusEmptySshBtn, esLp);
        statusOverlay.addView(stActions);

        statusOverlay.setVisibility(View.GONE);
        FrameLayout.LayoutParams stLp = new FrameLayout.LayoutParams(dp(310), -2, Gravity.CENTER);
        stageBody.addView(statusOverlay, stLp);

        rootLayout.addView(stageBody, new LinearLayout.LayoutParams(-1, 0, 1));

        // 3. Zero-Scroll Adaptive Mobile Extra-Key Bar
        neutralExtraKeyButtons.clear();
        tintedExtraKeyButtons.clear();
        extraKeyContainer = buildExtraKeyBar();
        installGestureExclusion(extraKeyContainer);
        rootLayout.addView(extraKeyContainer, new LinearLayout.LayoutParams(-1, -2));

        applyChromeTheme();

        dialog.setContentView(rootLayout);
        dialog.setOnKeyListener((dlg, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                if (canvasView != null && !currentSelectedText.isEmpty()) {
                    canvasView.clearSelection();
                    return true;
                }
                if (imeVisible) {
                    hideIme();
                    return true;
                }
                long now = System.currentTimeMillis();
                if (now - lastBackPressMs < 1800) {
                    dialog.dismiss();
                } else {
                    lastBackPressMs = now;
                    toast(L10n.tr("再按一次返回收起终端（会话仍在后台保持）"));
                }
                return true;
            }
            return false;
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
            }
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (hostStore.isKeepScreenAwake()) {
                w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        }
        // Unlock landscape rotation on phones while terminal workbench is open (parity with iOS).
        activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
        dialog.setOnDismissListener(d -> {
            nativeTerm.removeObserver(observer);
            p2pListRefreshHook = null;
            lastTabsSignature = "";
            if (hostCallbacks != null) {
                hostCallbacks.onRestoreOrientation();
                hostCallbacks.onDismissed();
            }
        });
        nativeTerm.addObserver(observer);
        dialog.show();
        applyChromeTheme();
        refreshTabsUi();
        canvasView.refreshGridNow();
        main.postDelayed(() -> {
            if (canvasView != null && isShowing()) {
                canvasView.requestFocus();
                showIme();
            }
        }, 200);
    }

    private void installGestureExclusion(View v) {
        if (Build.VERSION.SDK_INT >= 29) {
            v.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
                if (r > l && b > t) {
                    view.setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, r - l, b - t)));
                }
            });
        }
    }

    private void applyChromeTheme() {
        canvasLight = LiquidGlass.isLightTheme();
        int bg = canvasLight ? 0xFFF1F5FA : 0xF50B1422;
        int stageBg = canvasLight ? 0xFFFFFFFF : 0xFF070D16;
        int fg = canvasLight ? 0xFF1C2940 : Color.WHITE;
        int btnFill = canvasLight ? 0x14000000 : 0x1AFFFFFF;

        if (rootLayout != null) rootLayout.setBackgroundColor(stageBg);
        if (stageBody != null) stageBody.setBackgroundColor(stageBg);
        if (topBar != null) topBar.setBackgroundColor(bg);
        if (extraKeyContainer != null) extraKeyContainer.setBackgroundColor(bg);
        if (dialog != null && dialog.getWindow() != null && Build.VERSION.SDK_INT >= 30
                && dialog.getWindow().peekDecorView() != null) {
            android.view.WindowInsetsController ic = dialog.getWindow().getInsetsController();
            if (ic != null) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(canvasLight ? mask : 0, mask);
            }
        }
        if (statusOverlay != null) {
            GradientDrawable stBg = new GradientDrawable();
            stBg.setCornerRadius(dp(18));
            stBg.setColor(canvasLight ? 0xF8F8FAFC : 0xF50D1829);
            stBg.setStroke(Math.max(1, dp(0.75f)), canvasLight ? 0x440284C7 : 0x6638BDF8);
            statusOverlay.setBackground(stBg);
            if (statusTitleView != null) statusTitleView.setTextColor(fg);
            if (statusSubView != null) statusSubView.setTextColor(canvasLight ? 0xCC3E5570 : 0xCCA9BFD6);
        }
        if (exitedBanner != null) {
            GradientDrawable exBg = new GradientDrawable();
            exBg.setCornerRadius(dp(999));
            exBg.setColor(canvasLight ? 0xF7FEF8EC : 0xF4162030);
            exBg.setStroke(Math.max(1, dp(0.75f)), canvasLight ? 0xAAD97706 : 0x99F59E0B);
            exitedBanner.setBackground(exBg);
            if (exitedBannerText != null) exitedBannerText.setTextColor(fg);
        }
        if (selectionActionBar != null) {
            GradientDrawable sb = new GradientDrawable();
            sb.setCornerRadius(dp(14));
            sb.setColor(canvasLight ? 0xF8F8FAFC : 0xF50F1B2E);
            sb.setStroke(Math.max(1, dp(0.75f)), canvasLight ? 0x440284C7 : 0x7738BDF8);
            selectionActionBar.setBackground(sb);
            for (TextView tv : selectionNeutralButtons) {
                tv.setTextColor(fg);
            }
        }
        if (closeTopBtn != null) {
            closeTopBtn.setTextColor(fg);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(btnFill);
            closeTopBtn.setBackground(d);
        }
        if (moreTopBtn != null) {
            moreTopBtn.setTextColor(fg);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(btnFill);
            moreTopBtn.setBackground(d);
        }
        if (scrollbackPill != null) {
            GradientDrawable sbBg = new GradientDrawable();
            sbBg.setCornerRadius(dp(999));
            sbBg.setColor(canvasLight ? 0xF51D4ED8 : 0xF2153E75);
            sbBg.setStroke(Math.max(1, dp(0.75f)), canvasLight ? 0x45FFFFFF : 0x8838BDF8);
            scrollbackPill.setBackground(sbBg);
        }
        if (canvasView != null) canvasView.setLightTheme(canvasLight);
        int keyFill = canvasLight ? 0x12000000 : 0x1AFFFFFF;
        int keyStroke = canvasLight ? 0x22000000 : 0x24FFFFFF;
        for (TextView tv : neutralExtraKeyButtons) {
            tv.setTextColor(fg);
            GradientDrawable kd = new GradientDrawable();
            kd.setCornerRadius(dp(8));
            kd.setColor(keyFill);
            kd.setStroke(Math.max(1, dp(0.6f)), keyStroke);
            tv.setBackground(kd);
        }
        for (TextView tv : tintedExtraKeyButtons) {
            GradientDrawable kd = new GradientDrawable();
            kd.setCornerRadius(dp(8));
            kd.setColor(keyFill);
            kd.setStroke(Math.max(1, dp(0.6f)), keyStroke);
            tv.setBackground(kd);
        }
        if (arrowClusterPad != null) {
            GradientDrawable ap = new GradientDrawable();
            ap.setCornerRadius(dp(8));
            ap.setColor(keyFill);
            ap.setStroke(Math.max(1, dp(0.6f)), keyStroke);
            arrowClusterPad.setBackground(ap);
        }
        for (TextView cell : arrowClusterCells) {
            cell.setTextColor(fg);
        }
        updateModifierVisuals();
        updateKbToggleVisual();
        refreshTabsUi();
    }

    private LinearLayout buildSelectionActionBar() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(5), dp(8), dp(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(0xF50F1B2E);
        bg.setStroke(Math.max(1, dp(0.75f)), 0x7738BDF8);
        bar.setBackground(bg);

        selectionOpenUrlBtn = selBarBtn(L10n.tr("打开链接"), LiquidGlass.ACCENT_EMERALD, () -> {
            String url = currentSelectedUrl;
            if (canvasView != null) canvasView.clearSelection();
            if (url != null && !url.isEmpty()) {
                openExternalUrl(url);
            }
        });
        selectionOpenUrlBtn.setVisibility(View.GONE);
        bar.addView(selectionOpenUrlBtn);

        bar.addView(selBarBtn(L10n.tr("复制"), LiquidGlass.ACCENT_BLUE, () -> {
            String txt = currentSelectedText;
            if (canvasView != null) canvasView.clearSelection();
            if (txt != null && !txt.trim().isEmpty()) {
                copyToClipboard(txt.trim(), L10n.tr("已复制选中文本"));
            }
        }));
        selectionNeutralButtons.clear();
        TextView copyAllBtn = selBarBtn(L10n.tr("整屏"), Color.WHITE, () -> {
            if (canvasView != null) {
                String all = canvasView.extractEntireViewport();
                canvasView.clearSelection();
                if (!all.isEmpty()) copyToClipboard(all, L10n.tr("已复制当前屏幕文本"));
            }
        });
        TextView pasteSelBtn = selBarBtn(L10n.tr("粘贴"), Color.WHITE, () -> {
            if (canvasView != null) canvasView.clearSelection();
            pasteFromClipboard();
        });
        TextView closeSelBtn = selBarBtn("✕", 0xB3FFFFFF, () -> {
            if (canvasView != null) canvasView.clearSelection();
        });
        selectionNeutralButtons.add(copyAllBtn);
        selectionNeutralButtons.add(pasteSelBtn);
        selectionNeutralButtons.add(closeSelBtn);
        bar.addView(copyAllBtn);
        bar.addView(pasteSelBtn);
        bar.addView(closeSelBtn);
        return bar;
    }

    private TextView selBarBtn(String text, int color, Runnable onClick) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(12.5f);
        tv.setPadding(dp(9), dp(5), dp(9), dp(5));
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private void showFontSizeHud(String text) {
        if (fontHudPill == null) return;
        fontHudPill.setText(L10n.format("字号 {0}", text));
        fontHudPill.setVisibility(View.VISIBLE);
        if (hideFontHudRunnable != null) main.removeCallbacks(hideFontHudRunnable);
        hideFontHudRunnable = () -> {
            if (fontHudPill != null) fontHudPill.setVisibility(View.GONE);
        };
        main.postDelayed(hideFontHudRunnable, 1100);
    }

    private void resetScrollToBottom() {
        if (canvasView != null) canvasView.setScrollOffset(0);
        hideScrollPill();
    }

    private void hideScrollPill() {
        if (scrollbackPill != null) scrollbackPill.setVisibility(View.GONE);
    }

    private void showIme() {
        if (canvasView == null) return;
        canvasView.requestFocus();
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(canvasView, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideIme() {
        if (canvasView != null) canvasView.clearFocus();
        if (rootLayout != null) rootLayout.clearFocus();
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        android.os.IBinder token = canvasView != null && canvasView.getWindowToken() != null
                ? canvasView.getWindowToken()
                : (rootLayout != null ? rootLayout.getWindowToken() : null);
        if (imm != null && token != null) imm.hideSoftInputFromWindow(token, 0);
        if (Build.VERSION.SDK_INT >= 30 && rootLayout != null) {
            android.view.WindowInsetsController ic = rootLayout.getWindowInsetsController();
            if (ic != null) ic.hide(WindowInsets.Type.ime());
        }
    }

    private void copyToClipboard(String text, String toastMsg) {
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && text != null) {
            cm.setPrimaryClip(ClipData.newPlainText("CrossDeskTerminal", text));
            toast(toastMsg);
        }
    }

    private void openExternalUrl(String url) {
        if (url == null || (!url.startsWith("http://") && !url.startsWith("https://"))) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            activity.startActivity(intent);
        } catch (Exception e) {
            toast(L10n.format("无法打开链接: {0}", e.getMessage()));
        }
    }

    // -------------------------------------------------------------------------
    // Zero-Scroll Adaptive Mobile Extra-Key Bar (Row 1 fits 100% width; ≥40dp targets)
    // -------------------------------------------------------------------------
    private LinearLayout buildExtraKeyBar() {
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(4), dp(4), dp(4), dp(5));

        // Expandable Row 2: Paste, Snippets, ⇧↵, Symbols, Home/End/PgUp/PgDn
        symbolScroll = new HorizontalScrollView(activity);
        symbolScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout symRow = new LinearLayout(activity);
        symRow.setOrientation(LinearLayout.HORIZONTAL);
        symRow.setPadding(dp(2), 0, dp(2), dp(5));

        symRow.addView(symbolChipBtn(L10n.tr("粘贴"), LiquidGlass.ACCENT_BLUE, this::pasteFromClipboard), marginEndH(dp(4), dp(36)));
        symRow.addView(symbolChipBtn(L10n.tr("片段"), LiquidGlass.ACCENT_EMERALD, this::openSnippetsDialog), marginEndH(dp(4), dp(36)));
        symRow.addView(symbolChipBtn("⇧↵", LiquidGlass.ACCENT_CYAN, () -> sendSpecialToActive(UuSshNative.KEY_SHIFT_ENTER)), marginEndH(dp(4), dp(36)));
        String[] syms = {"~", "/", "-", "|", "_", ":", "\"", "'", "{", "}", "[", "]", "$", "&", ">", "<", "\\"};
        for (String sym : syms) {
            symRow.addView(symbolChipBtn(sym, Color.WHITE, () -> sendTextToActive(sym)), marginEndH(dp(4), dp(36)));
        }
        symRow.addView(symbolChipBtn("Home", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_HOME)), marginEndH(dp(4), dp(36)));
        symRow.addView(symbolChipBtn("End", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_END)), marginEndH(dp(4), dp(36)));
        symRow.addView(symbolChipBtn("PgUp", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_PAGE_UP)), marginEndH(dp(4), dp(36)));
        symRow.addView(symbolChipBtn("PgDn", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_PAGE_DOWN)), marginEndH(dp(4), dp(36)));

        symbolScroll.addView(symRow);
        symbolScroll.setVisibility(View.GONE);
        container.addView(symbolScroll, new LinearLayout.LayoutParams(-1, -2));

        // Row 1: Zero-scroll weighted layout (all critical keys reachable in 1 tap!)
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        row.addView(flexKeyBtn("Esc", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_ESCAPE)), flexLp(1.0f, dp(3)));
        row.addView(flexKeyBtn("Tab", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_TAB)), flexLp(1.0f, dp(3)));

        ctrlKeyBtn = flexKeyBtn("Ctrl", Color.WHITE, () -> {
            ctrlState = (ctrlState + 1) % 3;
            updateModifierVisuals();
        });
        row.addView(ctrlKeyBtn, flexLp(1.05f, dp(3)));

        altKeyBtn = flexKeyBtn("Alt", Color.WHITE, () -> {
            altState = (altState + 1) % 3;
            updateModifierVisuals();
        });
        row.addView(altKeyBtn, flexLp(0.95f, dp(3)));

        row.addView(flexKeyBtn("^C", LiquidGlass.ACCENT_CORAL, () -> {
            if (activeTabId > 0) {
                resetScrollToBottom();
                nativeTerm.sendSignal(activeTabId, 2);
            }
        }), flexLp(0.95f, dp(3)));

        // Compact 4-way Arrow Cluster with 46dp height (23dp+ up/down halves), hold-to-repeat & drag scrub
        View arrowCluster = buildArrowClusterPad();
        LinearLayout.LayoutParams arrLp = new LinearLayout.LayoutParams(0, dp(46), 2.15f);
        arrLp.setMarginEnd(dp(3));
        row.addView(arrowCluster, arrLp);

        TextView[] symToggle = new TextView[1];
        symToggle[0] = flexKeyBtn("Sym", LiquidGlass.ACCENT_BLUE, () -> {
            boolean show = symbolScroll.getVisibility() != View.VISIBLE;
            if (show) {
                symbolScroll.setAlpha(0f);
                symbolScroll.setVisibility(View.VISIBLE);
                symbolScroll.animate().alpha(1f).setDuration(180).start();
                symToggle[0].setText("▴");
            } else {
                symbolScroll.animate().alpha(0f).setDuration(140).withEndAction(() -> {
                    symbolScroll.setVisibility(View.GONE);
                    symToggle[0].setText("Sym");
                }).start();
            }
        });
        row.addView(symToggle[0], flexLp(0.95f, dp(3)));

        kbToggleBtn = flexKeyBtn("▾", Color.WHITE, () -> {
            boolean currentlyVisible = imeVisible;
            if (Build.VERSION.SDK_INT >= 30 && rootLayout != null && rootLayout.getRootWindowInsets() != null) {
                currentlyVisible = rootLayout.getRootWindowInsets().isVisible(WindowInsets.Type.ime());
            }
            if (currentlyVisible) hideIme();
            else showIme();
        });
        row.addView(kbToggleBtn, flexLp(0.9f, 0));

        container.addView(row, new LinearLayout.LayoutParams(-1, dp(46)));
        return container;
    }

    @SuppressLint("ClickableViewAccessibility")
    private View buildArrowClusterPad() {
        LinearLayout pad = new LinearLayout(activity);
        arrowClusterPad = pad;
        pad.setOrientation(LinearLayout.HORIZONTAL);
        pad.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        bg.setColor(0x1AFFFFFF);
        bg.setStroke(Math.max(1, dp(0.6f)), 0x26FFFFFF);
        pad.setBackground(bg);

        arrowClusterCells.clear();
        TextView left = arrowCell("‹");
        LinearLayout mid = new LinearLayout(activity);
        mid.setOrientation(LinearLayout.VERTICAL);
        TextView up = arrowCell("⌃");
        TextView down = arrowCell("⌄");
        mid.addView(up, new LinearLayout.LayoutParams(-1, 0, 1f));
        mid.addView(down, new LinearLayout.LayoutParams(-1, 0, 1f));
        TextView right = arrowCell("›");
        arrowClusterCells.add(left);
        arrowClusterCells.add(up);
        arrowClusterCells.add(down);
        arrowClusterCells.add(right);

        pad.addView(left, new LinearLayout.LayoutParams(0, -1, 1f));
        pad.addView(mid, new LinearLayout.LayoutParams(0, -1, 1f));
        pad.addView(right, new LinearLayout.LayoutParams(0, -1, 1f));

        final int[] activeKey = {0};
        final boolean[] scrubbing = {false};
        final float[] downX = {0f}, downY = {0f}, carryX = {0f}, carryY = {0f};
        final Runnable updateArrowHighlight = () -> {
            int fgNormal = canvasLight ? 0xFF1C2940 : Color.WHITE;
            int[] map = {UuSshNative.KEY_LEFT, UuSshNative.KEY_UP, UuSshNative.KEY_DOWN, UuSshNative.KEY_RIGHT};
            for (int i = 0; i < Math.min(4, arrowClusterCells.size()); i++) {
                TextView cell = arrowClusterCells.get(i);
                boolean hit = (activeKey[0] == map[i]);
                cell.setTextColor(hit ? LiquidGlass.ACCENT_BLUE : fgNormal);
                cell.setBackground(hit ? UuTheme.roundRect(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.24f), dp(6), 0, 0) : null);
            }
        };
        final Runnable[] repeatTask = new Runnable[1];
        repeatTask[0] = () -> {
            if (activeKey[0] != 0 && !scrubbing[0]) {
                sendSpecialToActive(activeKey[0]);
                main.postDelayed(repeatTask[0], 65);
            }
        };

        pad.setOnTouchListener((v, ev) -> {
            int action = ev.getActionMasked();
            float w = Math.max(1f, v.getWidth());
            float h = Math.max(1f, v.getHeight());
            if (action == MotionEvent.ACTION_DOWN) {
                downX[0] = ev.getX();
                downY[0] = ev.getY();
                carryX[0] = 0f;
                carryY[0] = 0f;
                scrubbing[0] = false;
                float rx = ev.getX() / w;
                int key;
                if (rx < 0.33f) key = UuSshNative.KEY_LEFT;
                else if (rx > 0.67f) key = UuSshNative.KEY_RIGHT;
                else key = (ev.getY() < h * 0.5f) ? UuSshNative.KEY_UP : UuSshNative.KEY_DOWN;
                activeKey[0] = key;
                updateArrowHighlight.run();
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                sendSpecialToActive(key);
                main.removeCallbacks(repeatTask[0]);
                main.postDelayed(repeatTask[0], 320);
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dx = ev.getX() - downX[0];
                float dy = ev.getY() - downY[0];
                float thresh = dp(12);
                if (!scrubbing[0] && (Math.abs(dx) > thresh || Math.abs(dy) > thresh)) {
                    scrubbing[0] = true;
                    main.removeCallbacks(repeatTask[0]);
                    carryX[0] = dx;
                    carryY[0] = dy;
                }
                if (scrubbing[0]) {
                    float stepX = dp(15);
                    float stepY = dp(18);
                    float deltaX = dx - carryX[0];
                    float deltaY = dy - carryY[0];
                    if (Math.abs(deltaX) >= stepX) {
                        int k = deltaX > 0 ? UuSshNative.KEY_RIGHT : UuSshNative.KEY_LEFT;
                        activeKey[0] = k;
                        updateArrowHighlight.run();
                        sendSpecialToActive(k);
                        v.performHapticFeedback(Build.VERSION.SDK_INT >= 27
                                ? HapticFeedbackConstants.TEXT_HANDLE_MOVE
                                : HapticFeedbackConstants.CLOCK_TICK);
                        carryX[0] += deltaX > 0 ? stepX : -stepX;
                    }
                    if (Math.abs(deltaY) >= stepY) {
                        int k = deltaY > 0 ? UuSshNative.KEY_DOWN : UuSshNative.KEY_UP;
                        activeKey[0] = k;
                        updateArrowHighlight.run();
                        sendSpecialToActive(k);
                        v.performHapticFeedback(Build.VERSION.SDK_INT >= 27
                                ? HapticFeedbackConstants.TEXT_HANDLE_MOVE
                                : HapticFeedbackConstants.CLOCK_TICK);
                        carryY[0] += deltaY > 0 ? stepY : -stepY;
                    }
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                activeKey[0] = 0;
                scrubbing[0] = false;
                updateArrowHighlight.run();
                main.removeCallbacks(repeatTask[0]);
                return true;
            }
            return false;
        });
        return pad;
    }

    private TextView arrowCell(String glyph) {
        TextView tv = new TextView(activity);
        tv.setText(glyph);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(14f);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    private TextView flexKeyBtn(String label, int fgColor, Runnable action) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextColor(fgColor);
        LiquidGlass.applyMono(tv, 11.5f, true);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        bg.setColor(0x1AFFFFFF);
        bg.setStroke(Math.max(1, dp(0.6f)), 0x24FFFFFF);
        tv.setBackground(bg);
        if (fgColor == Color.WHITE) {
            neutralExtraKeyButtons.add(tv);
        } else {
            tintedExtraKeyButtons.add(tv);
        }
        tv.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            action.run();
        });
        return tv;
    }

    private TextView symbolChipBtn(String label, int fgColor, Runnable action) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextColor(fgColor);
        LiquidGlass.applyMono(tv, 12f, true);
        tv.setGravity(Gravity.CENTER);
        tv.setMinWidth(dp(36));
        tv.setPadding(dp(8), 0, dp(8), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        bg.setColor(0x1AFFFFFF);
        bg.setStroke(Math.max(1, dp(0.6f)), 0x24FFFFFF);
        tv.setBackground(bg);
        if (fgColor == Color.WHITE) {
            neutralExtraKeyButtons.add(tv);
        } else {
            tintedExtraKeyButtons.add(tv);
        }
        tv.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            action.run();
        });
        return tv;
    }

    private LinearLayout.LayoutParams flexLp(float weight, int endMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), weight);
        lp.setMarginEnd(endMarginPx);
        return lp;
    }

    private void updateKbToggleVisual() {
        if (kbToggleBtn == null) return;
        kbToggleBtn.setText(imeVisible ? "▾" : "KB");
        kbToggleBtn.setTextColor(imeVisible ? (canvasLight ? 0xFF1C2940 : Color.WHITE) : LiquidGlass.ACCENT_BLUE);
    }

    private void updateModifierVisuals() {
        applyModStyle(ctrlKeyBtn, "Ctrl", ctrlState);
        applyModStyle(altKeyBtn, "Alt", altState);
    }

    private void applyModStyle(TextView btn, String name, int state) {
        if (btn == null) return;
        // Fixed compact label so toggling locked state NEVER causes horizontal jitter!
        btn.setText(state == 2 ? (name + "•") : name);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        if (state == 0) {
            btn.setTextColor(canvasLight ? 0xFF1C2940 : Color.WHITE);
            bg.setColor(canvasLight ? 0x12000000 : 0x1AFFFFFF);
            bg.setStroke(Math.max(1, dp(0.6f)), canvasLight ? 0x22000000 : 0x24FFFFFF);
        } else if (state == 1) {
            btn.setTextColor(LiquidGlass.ACCENT_BLUE);
            bg.setColor(0x4038BDF8);
            bg.setStroke(Math.max(1, dp(1f)), LiquidGlass.ACCENT_BLUE);
        } else {
            btn.setTextColor(LiquidGlass.ACCENT_EMERALD);
            bg.setColor(0x4034D399);
            bg.setStroke(Math.max(1, dp(1f)), LiquidGlass.ACCENT_EMERALD);
        }
        btn.setBackground(bg);
    }

    private int peekCurrentModifiers() {
        int mask = 0;
        if (ctrlState != 0) mask |= UuSshNative.MOD_CTRL;
        if (altState != 0) mask |= UuSshNative.MOD_ALT;
        return mask;
    }

    private int consumeLatchedModifiers() {
        int mask = peekCurrentModifiers();
        boolean changed = false;
        if (ctrlState == 1) { ctrlState = 0; changed = true; }
        if (altState == 1) { altState = 0; changed = true; }
        if (changed) updateModifierVisuals();
        return mask;
    }

    private void sendTextToActive(String text) {
        if (activeTabId <= 0) return;
        resetScrollToBottom();
        nativeTerm.sendText(activeTabId, text, consumeLatchedModifiers());
    }

    private void sendSpecialToActive(int key) {
        if (activeTabId <= 0) return;
        resetScrollToBottom();
        nativeTerm.sendSpecialKey(activeTabId, key, consumeLatchedModifiers());
    }

    private void pasteFromClipboard() {
        if (activeTabId <= 0) return;
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
            CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(activity);
            if (cs != null && cs.length() > 0) {
                resetScrollToBottom();
                nativeTerm.pasteText(activeTabId, cs.toString());
                return;
            }
        }
        toast(L10n.tr("剪贴板为空"));
    }

    // -------------------------------------------------------------------------
    // Tab Strip & State Sync (Fixed: 3=Disconnected/Error, 4=Exited, 5=AuthChallenge)
    // -------------------------------------------------------------------------
    private JSONObject activeTabJson() {
        try {
            JSONArray arr = new JSONArray(nativeTerm.tabsJson());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (o.optInt("tabId") == activeTabId) return o;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void refreshTabsUi() {
        if (!isShowing() || tabsStrip == null) return;
        String rawTabs = nativeTerm.tabsJson();
        JSONObject activeTabObj = null;
        try {
            JSONArray arr = new JSONArray(rawTabs);
            if (arr.length() == 0) {
                activeTabId = 0;
            } else {
                boolean found = false;
                for (int i = 0; i < arr.length(); i++) {
                    if (arr.getJSONObject(i).optInt("tabId") == activeTabId) { found = true; break; }
                }
                if (!found) activeTabId = arr.getJSONObject(arr.length() - 1).optInt("tabId");
            }

            String sig = activeTabId + "|" + canvasLight + "|" + rawTabs;
            boolean rebuildStrip = !sig.equals(lastTabsSignature);
            if (rebuildStrip) {
                lastTabsSignature = sig;
                tabsStrip.removeAllViews();
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject tab = arr.getJSONObject(i);
                int tid = tab.optInt("tabId");
                boolean selected = (tid == activeTabId);
                if (selected) activeTabObj = tab;
                if (rebuildStrip) {
                    tabsStrip.addView(buildTabPill(tab, selected), marginEndH(dp(6), dp(30)));
                }
            }
            if (rebuildStrip) {
                TextView addTabBtn = roundIconBtn("+", LiquidGlass.ACCENT_BLUE, this::openNewTabPicker);
                tabsStrip.addView(addTabBtn, new LinearLayout.LayoutParams(dp(30), dp(30)));
            }
        } catch (Exception ignored) {}

        if (activeTabObj == null) {
            sftpBtn.setVisibility(View.GONE);
            forwardBtn.setVisibility(View.GONE);
            p2pListBtn.setVisibility(View.GONE);
            exitedBanner.setVisibility(View.GONE);
            statusOverlay.setVisibility(View.VISIBLE);
            statusTitleView.setText(L10n.tr("当前没有终端标签"));
            statusSubView.setText(L10n.tr("选择下方入口快速新建 SSH 或免 SSH P2P 终端"));
            statusReconnectBtn.setVisibility(View.GONE);
            statusDismissBtn.setVisibility(View.GONE);
            if (statusEmptyP2pBtn != null) {
                statusEmptyP2pBtn.setVisibility(hostCallbacks != null && hostCallbacks.isP2pAvailable() ? View.VISIBLE : View.GONE);
            }
            if (statusEmptySshBtn != null) statusEmptySshBtn.setVisibility(View.VISIBLE);
            return;
        }
        if (statusEmptyP2pBtn != null) statusEmptyP2pBtn.setVisibility(View.GONE);
        if (statusEmptySshBtn != null) statusEmptySshBtn.setVisibility(View.GONE);

        boolean isP2p = "p2p".equals(activeTabObj.optString("track"));
        // Matches C++ ssh_term::TerminalTabState:
        // 0=Connecting, 1=Connected, 2=HostKeyVerify, 3=Disconnected(Error), 4=Exited, 5=AuthChallenge
        int st = activeTabObj.optInt("state", 0);
        activeTabState = st;
        sftpBtn.setVisibility(isP2p ? View.GONE : View.VISIBLE);
        sftpBtn.setAlpha(st == 1 ? 1.0f : 0.45f);
        forwardBtn.setVisibility(isP2p ? View.GONE : View.VISIBLE);
        forwardBtn.setAlpha(st == 1 ? 1.0f : 0.45f);
        p2pListBtn.setVisibility(isP2p ? View.VISIBLE : View.GONE);
        if (st == 1) {
            dismissedErrorTabs.remove(activeTabId);
        }

        if (st == 0) {
            exitedBanner.setVisibility(View.GONE);
            statusOverlay.setVisibility(View.VISIBLE);
            statusTitleView.setText(L10n.tr("正在建立终端连接…"));
            statusSubView.setText(activeTabObj.optString("subtitle", ""));
            statusReconnectBtn.setVisibility(View.GONE);
            statusDismissBtn.setVisibility(View.GONE);
        } else if (st == 3) {
            exitedBanner.setVisibility(View.GONE);
            if (!dismissedErrorTabs.contains(activeTabId)) {
                hideIme();
                statusOverlay.setVisibility(View.VISIBLE);
                statusTitleView.setText(L10n.tr("终端连接失败 / 已断开"));
                String err = activeTabObj.optString("lastError", "");
                statusSubView.setText(err.isEmpty() ? L10n.tr("请检查网络或认证凭据") : err);
                statusReconnectBtn.setText(isP2p ? L10n.tr("新建 P2P 会话") : L10n.tr("重新连接"));
                statusReconnectBtn.setVisibility(View.VISIBLE);
                statusDismissBtn.setVisibility(View.VISIBLE);
            } else {
                statusOverlay.setVisibility(View.GONE);
            }
        } else if (st == 4) {
            statusOverlay.setVisibility(View.GONE);
            exitedBanner.setVisibility(View.VISIBLE);
            int code = activeTabObj.optInt("exitCode", 0);
            exitedBannerText.setText(L10n.format("进程已退出 (code: {0})", code));
            exitedBannerBtn.setText(isP2p ? L10n.tr("新建会话") : L10n.tr("重新连接"));
        } else if (st == 2 && activeTabObj.has("hostKeyPrompt")) {
            statusOverlay.setVisibility(View.GONE);
            exitedBanner.setVisibility(View.GONE);
            JSONObject prompt = activeTabObj.optJSONObject("hostKeyPrompt");
            int tid = activeTabObj.optInt("tabId");
            if (prompt != null && (!tofuDialogShowing || tofuDialogTabId != tid)) {
                hideIme();
                showTofuPromptDialog(tid, prompt);
            }
        } else if (st == 5 && activeTabObj.has("authChallenge")) {
            statusOverlay.setVisibility(View.GONE);
            exitedBanner.setVisibility(View.GONE);
            JSONObject challenge = activeTabObj.optJSONObject("authChallenge");
            int tid = activeTabObj.optInt("tabId");
            if (challenge != null && (!authDialogShowing || authDialogTabId != tid)) {
                hideIme();
                showAuthChallengeDialog(tid, challenge);
            }
        } else {
            statusOverlay.setVisibility(View.GONE);
            exitedBanner.setVisibility(View.GONE);
        }
    }

    private View buildTabPill(JSONObject tab, boolean selected) {
        int tid = tab.optInt("tabId");
        boolean isP2p = "p2p".equals(tab.optString("track"));
        int state = tab.optInt("state", 0);
        String title = tab.optString("title", "");
        if (title.isEmpty()) title = tab.optString("subtitle", "Term");

        LinearLayout pill = new LinearLayout(activity);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(9), 0, selected ? dp(5) : dp(9), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(selected ? (canvasLight ? 0x262563EB : 0x3838BDF8)
                : (canvasLight ? 0x10000000 : 0x14FFFFFF));
        bg.setStroke(Math.max(1, dp(0.6f)), selected ? 0x8C38BDF8
                : (canvasLight ? 0x1E000000 : 0x20FFFFFF));
        pill.setBackground(bg);

        View dot = new View(activity);
        GradientDrawable dd = new GradientDrawable();
        dd.setShape(GradientDrawable.OVAL);
        dd.setColor(state == 1 ? LiquidGlass.ACCENT_EMERALD
                : (state == 0 || state == 2 || state == 5 ? LiquidGlass.ACCENT_AMBER : LiquidGlass.ACCENT_CORAL));
        dot.setBackground(dd);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dLp.setMarginEnd(dp(5));
        pill.addView(dot, dLp);

        TextView badge = new TextView(activity);
        badge.setText(isP2p ? "P2P" : "SSH");
        badge.setTextColor(isP2p ? LiquidGlass.ACCENT_EMERALD : LiquidGlass.ACCENT_BLUE);
        LiquidGlass.applyMono(badge, 9.5f, true);
        badge.setPadding(0, 0, dp(4), 0);
        pill.addView(badge);

        TextView titleTv = new TextView(activity);
        titleTv.setText(title);
        int fg = canvasLight ? 0xFF1C2940 : Color.WHITE;
        titleTv.setTextColor(selected ? fg : (canvasLight ? 0xAA1C2940 : 0xB8FFFFFF));
        titleTv.setTextSize(11.5f);
        titleTv.setSingleLine(true);
        titleTv.setMaxWidth(dp(110));
        pill.addView(titleTv);

        // Show close button ONLY on active tab to prevent accidental close while switching tabs!
        if (selected) {
            final String finalTitle = title;
            TextView xBtn = new TextView(activity);
            xBtn.setText("×");
            xBtn.setTextColor(canvasLight ? 0x881C2940 : 0xAAFFFFFF);
            xBtn.setTextSize(14f);
            xBtn.setGravity(Gravity.CENTER);
            xBtn.setPadding(dp(7), 0, dp(4), 0);
            xBtn.setOnClickListener(v -> {
                if (state == 1) {
                    confirmCloseTab(tid, finalTitle, isP2p);
                } else {
                    closeTabAndSync(tid, false);
                }
            });
            pill.addView(xBtn);
        }

        pill.setOnClickListener(v -> {
            if (activeTabId == tid) return;
            activeTabId = tid;
            nativeTerm.resize(tid, lastCols, lastRows);
            refreshTabsUi();
            if (canvasView != null) canvasView.onActiveTabSwitched(tid);
        });
        pill.setMinimumHeight(dp(30));
        return pill;
    }

    private void confirmCloseTab(int tid, String title, boolean isP2p) {
        LiquidGlass.GlassDialog dlg = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle(L10n.tr("关闭终端标签？"))
                .setMessage(isP2p
                        ? L10n.format("「{0}」可仅收起标签让远端后台继续运行，或彻底终止远端 Shell。", title)
                        : L10n.format("关闭将断开与「{0}」的 SSH 会话与活动端口转发。", title))
                .setNegative(L10n.tr("取消"), null)
                .setPositive(isP2p ? L10n.tr("仅关闭（保留后台）") : L10n.tr("关闭并断开"), () -> closeTabAndSync(tid, false));
        if (isP2p) {
            dlg.setNeutral(L10n.tr("终止远端 Shell"), () -> closeTabAndSync(tid, true));
        }
        dlg.show();
    }

    private void closeTabAndSync(int tid, boolean terminateRemote) {
        nativeTerm.closeTab(tid, terminateRemote);
        dismissedErrorTabs.remove(tid);
        if (canvasView != null) canvasView.onTabRemoved(tid);
        refreshTabsUi();
        checkP2pTabsEmpty(terminateRemote);
        if (activeTabId == 0 && dialog != null && dialog.isShowing()) dialog.dismiss();
        else if (canvasView != null) canvasView.onActiveTabSwitched(activeTabId);
    }

    private void reconnectActiveTab() {
        if (activeTabId <= 0) return;
        dismissedErrorTabs.remove(activeTabId);
        JSONObject tab = activeTabJson();
        if (tab != null && "p2p".equals(tab.optString("track"))) {
            String termId = tab.optString("remoteTermId", "");
            int termNum = tab.optInt("remoteTermNum", 0);
            int st = tab.optInt("state", 0);
            if (!termId.isEmpty() && termNum > 0 && st != 4) {
                nativeTerm.attachP2p(termId, termNum, tab.optString("title", "P2P"),
                        tab.optLong("streamOffset", 0), lastCols, lastRows);
                refreshTabsUi();
            } else if (hostCallbacks != null && hostCallbacks.isP2pAvailable()) {
                int oldId = activeTabId;
                openP2pTerminal(tab.optString("title", hostCallbacks.getRemoteDeviceName()));
                nativeTerm.closeTab(oldId, false);
                refreshTabsUi();
            } else {
                toast(L10n.tr("当前 P2P 会话已离线，请先重新连接远端主机"));
            }
            return;
        }
        nativeTerm.reconnectSsh(activeTabId, "");
        refreshTabsUi();
    }

    private void checkP2pTabsEmpty(boolean waitForRemoteFlush) {
        Runnable check = () -> {
            try {
                JSONArray arr = new JSONArray(nativeTerm.tabsJson());
                for (int i = 0; i < arr.length(); i++) {
                    if ("p2p".equals(arr.getJSONObject(i).optString("track"))) return;
                }
                if (hostCallbacks != null) hostCallbacks.onP2pTabsEmpty();
            } catch (Exception ignored) {}
        };
        main.postDelayed(check, waitForRemoteFlush ? 900 : 200);
    }

    // -------------------------------------------------------------------------
    // Glacier Mist Action Sheet (Replaces white native PopupMenu!)
    // -------------------------------------------------------------------------
    private void showGlacierActionSheet() {
        JSONObject activeTab = activeTabJson();
        boolean isP2p = activeTab != null && "p2p".equals(activeTab.optString("track"));

        ScrollView sv = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);
        Dialog[] holder = new Dialog[1];

        // Keep Screen Awake toggle
        boolean awake = hostStore.isKeepScreenAwake();
        TextView awakeBtn = LiquidGlass.secondaryButton(activity,
                awake ? L10n.tr("保持屏幕常亮：已开启") : L10n.tr("保持屏幕常亮：已关闭"), true, () -> {
                    boolean next = !hostStore.isKeepScreenAwake();
                    hostStore.setKeepScreenAwake(next);
                    if (dialog != null && dialog.getWindow() != null) {
                        if (next) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                        else dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    }
                    toast(next ? L10n.tr("已开启终端屏幕常亮") : L10n.tr("已关闭屏幕常亮"));
                    if (holder[0] != null) holder[0].dismiss();
                });
        box.addView(awakeBtn, new LinearLayout.LayoutParams(-1, dp(38)));

        // Row: Font Size A- / current / A+ (live label update)
        LinearLayout fontRow = new LinearLayout(activity);
        fontRow.setOrientation(LinearLayout.HORIZONTAL);
        fontRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fRowLp = new LinearLayout.LayoutParams(-1, -2);
        fRowLp.topMargin = dp(8);
        TextView[] fontResetRef = new TextView[1];
        TextView fontMinus = LiquidGlass.secondaryButton(activity, L10n.tr("A- 缩小"), true, () -> {
            float next = Math.max(10f, canvasView.getFontSizeSp() - 1f);
            canvasView.updateFontSize(next);
            activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
                    .edit().putFloat("terminalFontSizeSp", next).apply();
            String label = Math.round(next) + "sp";
            if (fontResetRef[0] != null) fontResetRef[0].setText(label);
            showFontSizeHud(label);
        });
        fontResetRef[0] = LiquidGlass.secondaryButton(activity,
                Math.round(canvasView.getFontSizeSp()) + "sp", true, () -> {
                    canvasView.updateFontSize(13f);
                    activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
                            .edit().putFloat("terminalFontSizeSp", 13f).apply();
                    fontResetRef[0].setText("13sp");
                    showFontSizeHud("13sp");
                });
        TextView fontPlus = LiquidGlass.secondaryButton(activity, L10n.tr("A+ 放大"), true, () -> {
            float next = Math.min(22f, canvasView.getFontSizeSp() + 1f);
            canvasView.updateFontSize(next);
            activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
                    .edit().putFloat("terminalFontSizeSp", next).apply();
            String label = Math.round(next) + "sp";
            if (fontResetRef[0] != null) fontResetRef[0].setText(label);
            showFontSizeHud(label);
        });
        fontRow.addView(fontMinus, new LinearLayout.LayoutParams(0, dp(36), 1f));
        LinearLayout.LayoutParams fmLp = new LinearLayout.LayoutParams(0, dp(36), 0.7f);
        fmLp.setMarginStart(dp(6));
        fmLp.setMarginEnd(dp(6));
        fontRow.addView(fontResetRef[0], fmLp);
        fontRow.addView(fontPlus, new LinearLayout.LayoutParams(0, dp(36), 1f));
        box.addView(fontRow, fRowLp);

        addSheetAction(box, L10n.tr("清空终端屏幕"), false, () -> {
            if (holder[0] != null) holder[0].dismiss();
            if (activeTabId > 0) {
                resetScrollToBottom();
                nativeTerm.clear(activeTabId);
                canvasView.refreshGridNow();
            }
        });
        addSheetAction(box, isP2p ? L10n.tr("重连 / 新建 P2P 会话") : L10n.tr("重新连接 SSH"), false, () -> {
            if (holder[0] != null) holder[0].dismiss();
            reconnectActiveTab();
        });

        if (hostCallbacks != null && hostCallbacks.isTerminalOnlyP2p()) {
            addSheetAction(box, L10n.tr("切换到远程桌面画面"), false, () -> {
                if (holder[0] != null) holder[0].dismiss();
                if (dialog != null && dialog.isShowing()) dialog.dismiss();
                hostCallbacks.onUpgradeToDesktop();
            });
        }

        holder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("终端选项"))
                .setView(sv)
                .setNegative(L10n.tr("关闭"), null)
                .show();
    }

    private void addSheetAction(LinearLayout parent, String label, boolean destructive, Runnable onClick) {
        TextView btn = destructive
                ? LiquidGlass.destructiveButton(activity, label, true, onClick)
                : LiquidGlass.secondaryButton(activity, label, true, onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(38));
        lp.topMargin = dp(6);
        parent.addView(btn, lp);
    }

    // -------------------------------------------------------------------------
    // Live 2FA / Keyboard-Interactive Auth Challenge Dialog
    // -------------------------------------------------------------------------
    private void showAuthChallengeDialog(int tabId, JSONObject challenge) {
        authDialogShowing = true;
        authDialogTabId = tabId;

        String hostPort = challenge.optString("host") + ":" + challenge.optInt("port", 22);
        String title = challenge.optString("name", "");
        if (title.isEmpty()) title = L10n.tr("交互式身份验证 (2FA)");
        String instruction = challenge.optString("instruction", "");
        JSONArray prompts = challenge.optJSONArray("prompts");
        int count = (prompts != null && prompts.length() > 0) ? prompts.length() : 1;

        ScrollView sv = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        TextView hostTv = new TextView(activity);
        hostTv.setText(hostPort);
        hostTv.setTextColor(LiquidGlass.INK_SECONDARY);
        LiquidGlass.applyMono(hostTv, 12f, false);
        box.addView(hostTv);

        if (!instruction.isEmpty()) {
            TextView instTv = new TextView(activity);
            instTv.setText(instruction);
            instTv.setTextColor(LiquidGlass.INK_PRIMARY);
            instTv.setTextSize(13f);
            instTv.setPadding(0, dp(8), 0, dp(4));
            box.addView(instTv);
        }

        List<EditText> answerFields = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            JSONObject p = (prompts != null) ? prompts.optJSONObject(i) : null;
            String label = (p != null && !p.optString("text").isEmpty()) ? p.optString("text") : L10n.tr("验证码");
            boolean echo = (p == null) || p.optBoolean("echo", true);

            TextView lblTv = new TextView(activity);
            lblTv.setText(label);
            lblTv.setTextColor(LiquidGlass.INK_SECONDARY);
            lblTv.setTextSize(12f);
            lblTv.setPadding(0, dp(10), 0, dp(4));
            box.addView(lblTv);

            EditText et = styledInput(echo ? L10n.tr("请输入一次性验证码或回答") : L10n.tr("请输入验证口令"),
                    echo ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                         : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD),
                    true);
            if (!echo) et.setTransformationMethod(PasswordTransformationMethod.getInstance());
            box.addView(et, new LinearLayout.LayoutParams(-1, dp(42)));
            answerFields.add(et);
        }

        final boolean[] handled = {false};
        Dialog dlg = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(title)
                .setView(sv)
                .setNegative(L10n.tr("取消"), () -> {
                    handled[0] = true;
                    authDialogShowing = false;
                    nativeTerm.cancelAuthChallenge(tabId);
                })
                .setPositive(L10n.tr("提交验证"), () -> {
                    handled[0] = true;
                    authDialogShowing = false;
                    JSONArray arr = new JSONArray();
                    for (EditText et : answerFields) arr.put(et.getText().toString());
                    nativeTerm.submitAuthChallenge(tabId, arr.toString());
                })
                .setOnDismissListener(d -> {
                    authDialogShowing = false;
                    if (!handled[0]) nativeTerm.cancelAuthChallenge(tabId);
                })
                .show();
        if (dlg != null) {
            dlg.setCanceledOnTouchOutside(false);
        }
    }

    // -------------------------------------------------------------------------
    // Strict TOFU Host Key Verification / MITM Warning Dialog (Jump-Hop Aware!)
    // -------------------------------------------------------------------------
    private void showTofuPromptDialog(int tabId, JSONObject prompt) {
        tofuDialogShowing = true;
        tofuDialogTabId = tabId;
        boolean changed = prompt.optBoolean("isChanged");
        int jumpHopIdx = prompt.optInt("jumpHopIndex", -1);
        String host = prompt.optString("host");
        int port = prompt.optInt("port", 22);
        String hostPort = host + ":" + port;
        String algo = prompt.optString("algorithm");
        String fp = prompt.optString("fingerprintSha256");
        String expected = prompt.optString("expectedFingerprintSha256");

        String hopPrefix = jumpHopIdx >= 0 ? L10n.format("[跳板机 #{0}] ", (jumpHopIdx + 1)) : "";
        String msg = changed
                ? hopPrefix + L10n.format("远程主机 {0} ({1}) 公钥指纹已变化，可能存在重装或中间人攻击风险！\n\n旧指纹：\n{2}\n\n新指纹：\n{3}", hostPort, algo, expected, fp)
                : hopPrefix + L10n.format("首次连接 {0} ({1})，请核对以下 SHA-256 公钥指纹：\n\n{2}", hostPort, algo, fp);

        final boolean[] answered = {false};
        LiquidGlass.GlassDialog builder = new LiquidGlass.GlassDialog(activity,
                changed ? LiquidGlass.AuroraPreset.WARNING_AMBER : LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(changed ? L10n.tr("⚠ 主机公钥指纹已变更！") : (hopPrefix + L10n.tr("核对 SSH 主机指纹")))
                .setMessage(msg);
        Runnable acceptAction = () -> {
            answered[0] = true;
            tofuDialogShowing = false;
            if (!fp.isEmpty()) {
                if (jumpHopIdx >= 0) {
                    SshHostStore.HostRecord hop = hostStore.findByEndpoint(host, port);
                    if (hop != null) hostStore.pinFingerprint(hop.id, fp);
                } else {
                    String recordId = nativeTerm.hostRecordIdForTab(tabId);
                    if (recordId != null) hostStore.pinFingerprint(recordId, fp);
                }
            }
            nativeTerm.reconnectSsh(tabId, fp);
            refreshTabsUi();
        };
        Runnable rejectAction = () -> {
            answered[0] = true;
            tofuDialogShowing = false;
            closeTabAndSync(tabId, false);
        };
        if (changed) {
            // MITM warning: make "断开（推荐）" prominent primary and "接受风险并更新" secondary!
            builder.setPositive(L10n.tr("断开（推荐）"), rejectAction)
                    .setNegative(L10n.tr("接受风险并更新"), acceptAction);
        } else {
            builder.setNegative(L10n.tr("取消"), rejectAction)
                    .setPositive(L10n.tr("信任并连接"), acceptAction);
        }
        Dialog dlg = builder.setOnDismissListener(d -> {
            tofuDialogShowing = false;
            if (!answered[0]) closeTabAndSync(tabId, false);
        }).show();
        if (dlg != null) dlg.setCanceledOnTouchOutside(false);
    }

    // -------------------------------------------------------------------------
    // SFTP File Manager Dialog (Canonical "~", Tracked Progress/Cancel, Rename, Confirm Delete)
    // -------------------------------------------------------------------------
    private void openSftpDialog() {
        if (activeTabId <= 0) return;
        if (activeTabState != 1) {
            toast(L10n.tr("请先建立 SSH 连接后再使用 SFTP 文件管理"));
            return;
        }
        final int tabId = activeTabId;
        final String[] currentPath = {"~"};
        final List<JSONObject> allEntries = new ArrayList<>();
        final String[] filterQuery = {""};
        final int[] activeTransferId = {0};

        Dialog sftpDlg = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar);
        sftpDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));
        // Prevent search EditText from stealing initial focus so a single Back press closes SFTP cleanly
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.requestFocus();

        int sftpScreenW = activity.getResources().getDisplayMetrics().widthPixels;
        int sftpMaxW = dp(760);
        int sftpSidePad = sftpScreenW > sftpMaxW ? (sftpScreenW - sftpMaxW) / 2 : 0;

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets sys = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
                v.setPadding(sys.left + sftpSidePad, sys.top, sys.right + sftpSidePad, sys.bottom);
                return WindowInsets.CONSUMED;
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft() + sftpSidePad, insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight() + sftpSidePad, insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            }
        });

        LinearLayout hdr = new LinearLayout(activity);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(12), dp(10), dp(12), dp(10));
        hdr.addView(LiquidGlass.secondaryButton(activity, L10n.tr("关闭"), true, sftpDlg::dismiss));
        TextView titleTv = new TextView(activity);
        titleTv.setText(L10n.tr("SFTP 文件管理"));
        titleTv.setTextColor(LiquidGlass.INK_PRIMARY);
        titleTv.setGravity(Gravity.CENTER);
        LiquidGlass.applyHeadline(titleTv, 15.5f, true);
        hdr.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1));
        TextView uploadBtn = LiquidGlass.primaryButton(activity, L10n.tr("上传"), true, null);
        hdr.addView(uploadBtn);
        root.addView(hdr);

        LinearLayout pathBar = new LinearLayout(activity);
        pathBar.setOrientation(LinearLayout.HORIZONTAL);
        pathBar.setGravity(Gravity.CENTER_VERTICAL);
        pathBar.setPadding(dp(12), dp(4), dp(12), dp(6));
        TextView homeBtn = LiquidGlass.secondaryButton(activity, "~", true, null);
        pathBar.addView(homeBtn, new LinearLayout.LayoutParams(dp(36), dp(34)));
        TextView upBtn = LiquidGlass.secondaryButton(activity, "↑", true, null);
        LinearLayout.LayoutParams upLp = new LinearLayout.LayoutParams(dp(36), dp(34));
        upLp.setMarginStart(dp(5));
        pathBar.addView(upBtn, upLp);
        TextView pathTv = new TextView(activity);
        pathTv.setText("~");
        pathTv.setTextColor(LiquidGlass.INK_PRIMARY);
        LiquidGlass.applyMono(pathTv, 12f, false);
        pathTv.setPadding(dp(8), 0, dp(8), 0);
        pathTv.setSingleLine(true);
        pathBar.addView(pathTv, new LinearLayout.LayoutParams(0, -2, 1));
        TextView refreshBtn = LiquidGlass.secondaryButton(activity, "↻", true, null);
        pathBar.addView(refreshBtn, new LinearLayout.LayoutParams(dp(36), dp(34)));
        TextView mkdirBtn = LiquidGlass.secondaryButton(activity, L10n.tr("+ 目录"), true, null);
        LinearLayout.LayoutParams mkLp = new LinearLayout.LayoutParams(-2, dp(34));
        mkLp.setMarginStart(dp(5));
        pathBar.addView(mkdirBtn, mkLp);
        root.addView(pathBar);

        // Search filter bar
        EditText searchEt = styledInput(L10n.tr("筛选当前目录文件…"), InputType.TYPE_CLASS_TEXT, false);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-1, dp(38));
        sLp.setMargins(dp(12), dp(2), dp(12), dp(6));
        root.addView(searchEt, sLp);

        // Live Tracked Transfer Progress Banner with Cancel
        LinearLayout progressCard = new LinearLayout(activity);
        progressCard.setOrientation(LinearLayout.VERTICAL);
        progressCard.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable pcBg = new GradientDrawable();
        pcBg.setCornerRadius(dp(10));
        pcBg.setColor(0x2838BDF8);
        pcBg.setStroke(Math.max(1, dp(0.6f)), 0x6638BDF8);
        progressCard.setBackground(pcBg);
        LinearLayout pRow = new LinearLayout(activity);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        pRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView pLabel = new TextView(activity);
        pLabel.setTextColor(LiquidGlass.INK_PRIMARY);
        LiquidGlass.applyMono(pLabel, 11.5f, true);
        pRow.addView(pLabel, new LinearLayout.LayoutParams(0, -2, 1));
        TextView pCancel = LiquidGlass.destructiveButton(activity, L10n.tr("取消"), true, () -> {
            if (activeTransferId[0] > 0) {
                nativeTerm.sftpCancelTransfer(activeTransferId[0]);
                toast(L10n.tr("正在取消传输…"));
            }
        });
        pRow.addView(pCancel, new LinearLayout.LayoutParams(-2, dp(28)));
        progressCard.addView(pRow);
        ProgressBar pBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        pBar.setMax(100);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(-1, dp(6));
        pbLp.topMargin = dp(6);
        progressCard.addView(pBar, pbLp);
        progressCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams pcLp = new LinearLayout.LayoutParams(-1, -2);
        pcLp.setMargins(dp(12), 0, dp(12), dp(6));
        root.addView(progressCard, pcLp);

        ScrollView sc = new ScrollView(activity);
        LinearLayout listHost = new LinearLayout(activity);
        listHost.setOrientation(LinearLayout.VERTICAL);
        listHost.setPadding(dp(12), dp(4), dp(12), dp(20));
        sc.addView(listHost);
        root.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1));

        Runnable[] renderList = new Runnable[1];
        Runnable[] loadDir = new Runnable[1];

        Runnable[] pollProgress = new Runnable[1];
        pollProgress[0] = () -> {
            int tid = activeTransferId[0];
            if (tid <= 0 || !sftpDlg.isShowing()) return;
            try {
                JSONObject p = new JSONObject(nativeTerm.sftpTransferProgress(tid));
                if (p.optBoolean("active")) {
                    long done = p.optLong("transferred", 0);
                    long tot = p.optLong("total", 0);
                    int pct = tot > 0 ? (int) Math.min(100, (done * 100) / tot) : 0;
                    pBar.setProgress(pct);
                    pLabel.setText(L10n.format("传输中 {0}% ({1} / {2})", pct, formatBytes(done), formatBytes(tot)));
                    main.postDelayed(pollProgress[0], 100);
                }
            } catch (Exception ignored) {}
        };

        renderList[0] = () -> {
            listHost.removeAllViews();
            String q = filterQuery[0].toLowerCase(Locale.ROOT);
            int shown = 0;
            for (JSONObject e : allEntries) {
                String name = e.optString("name");
                if (!q.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(q)) continue;
                shown++;
                String path = e.optString("path");
                boolean isDir = e.optBoolean("isDir");
                boolean isSym = e.optBoolean("isSymlink");
                String linkTarget = e.optString("linkTarget", "");
                long size = e.optLong("size");

                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(8), dp(10));
                GradientDrawable rBg = new GradientDrawable();
                rBg.setCornerRadius(dp(12));
                rBg.setColor(LiquidGlass.INSET_CARD);
                row.setBackground(rBg);

                LinearLayout txt = new LinearLayout(activity);
                txt.setOrientation(LinearLayout.VERTICAL);
                TextView nTv = new TextView(activity);
                nTv.setText((isDir ? "📁 " : "📄 ") + name + (isSym ? " ↗" : ""));
                nTv.setTextColor(LiquidGlass.INK_PRIMARY);
                LiquidGlass.applyHeadline(nTv, 13.5f, false);
                nTv.setSingleLine(true);
                txt.addView(nTv);
                TextView sTv = new TextView(activity);
                String permStr = formatPermissions(e.optInt("permissions", 0), isDir, isSym);
                String detail = permStr + " · " + (isDir ? L10n.tr("目录") : formatBytes(size));
                if (isSym && !linkTarget.isEmpty()) detail += " → " + linkTarget;
                sTv.setText(detail);
                sTv.setTextColor(LiquidGlass.INK_SECONDARY);
                LiquidGlass.applyMono(sTv, 11f, false);
                sTv.setSingleLine(true);
                txt.addView(sTv);
                row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));

                row.setOnClickListener(v -> {
                    if (isDir) {
                        currentPath[0] = path;
                        loadDir[0].run();
                    } else if (activeTransferId[0] == 0) {
                        String safeLeaf = new File(name).getName();
                        if (safeLeaf.isEmpty() || ".".equals(safeLeaf) || "..".equals(safeLeaf)) {
                            toast(L10n.tr("无效的远端文件名"));
                            return;
                        }
                        File outDir = new File(activity.getCacheDir(), "sftp");
                        outDir.mkdirs();
                        File localFile = new File(outDir, safeLeaf);
                        try {
                            String rootCanon = outDir.getCanonicalPath();
                            String dstCanon = localFile.getCanonicalPath();
                            if (!dstCanon.startsWith(rootCanon + File.separator)) {
                                toast(L10n.tr("拒绝写入非法路径"));
                                return;
                            }
                        } catch (Exception ex) {
                            toast(L10n.tr("路径校验失败"));
                            return;
                        }
                        int tid = nativeTerm.sftpBeginTransfer();
                        activeTransferId[0] = tid;
                        pBar.setProgress(0);
                        pLabel.setText(L10n.format("下载 {0}…", safeLeaf));
                        progressCard.setVisibility(View.VISIBLE);
                        main.postDelayed(pollProgress[0], 100);
                        IO_POOL.execute(() -> {
                            String dJson = nativeTerm.sftpDownloadTracked(tabId, tid, path, localFile.getAbsolutePath());
                            main.post(() -> {
                                activeTransferId[0] = 0;
                                progressCard.setVisibility(View.GONE);
                                try {
                                    JSONObject dr = new JSONObject(dJson);
                                    if (dr.optBoolean("ok")) {
                                        toast(L10n.format("已下载 {0}", safeLeaf));
                                        if (hostCallbacks != null) hostCallbacks.onShareDownloadedFile(localFile);
                                    } else {
                                        toast(L10n.format("下载失败: {0}", dr.optString("error")));
                                    }
                                } catch (Exception ignored) {}
                            });
                        });
                    }
                });

                TextView renBtn = LiquidGlass.secondaryButton(activity, L10n.tr("改名"), true, () -> {
                    EditText et = styledInput(L10n.tr("新名称"), InputType.TYPE_CLASS_TEXT, true);
                    et.setText(name);
                    new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                            .setTitle(L10n.tr("重命名"))
                            .setView(et)
                            .setNegative(L10n.tr("取消"), null)
                            .setPositive(L10n.tr("保存"), () -> {
                                String clean = et.getText().toString().trim();
                                if (clean.isEmpty() || clean.equals(name)) return;
                                String parent = parentPath(path);
                                String next = "/".equals(parent) ? ("/" + clean) : (parent + "/" + clean);
                                IO_POOL.execute(() -> {
                                    String rJson = nativeTerm.sftpRename(tabId, path, next);
                                    main.post(() -> {
                                        try {
                                            JSONObject rr = new JSONObject(rJson);
                                            if (rr.optBoolean("ok")) loadDir[0].run();
                                            else toast(L10n.format("重命名失败: {0}", rr.optString("error")));
                                        } catch (Exception ignored) {}
                                    });
                                });
                            }).show();
                });
                LinearLayout.LayoutParams renLp = new LinearLayout.LayoutParams(-2, dp(30));
                renLp.setMarginEnd(dp(4));
                row.addView(renBtn, renLp);

                TextView delBtn = LiquidGlass.destructiveButton(activity, L10n.tr("删"), true, () -> {
                    new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.WARNING_AMBER)
                            .setTitle(L10n.tr("确认删除？"))
                            .setMessage(L10n.format(isDir ? "将永久删除远端目录 {0}，此操作不可撤销。" : "将永久删除远端文件 {0}，此操作不可撤销。", name))
                            .setNegative(L10n.tr("取消"), null)
                            .setPositive(L10n.tr("确认删除"), () -> IO_POOL.execute(() -> {
                                String rJson = nativeTerm.sftpRemove(tabId, path, isDir);
                                main.post(() -> {
                                    try {
                                        JSONObject rr = new JSONObject(rJson);
                                        if (rr.optBoolean("ok")) loadDir[0].run();
                                        else toast(L10n.format("删除失败: {0}", rr.optString("error")));
                                    } catch (Exception ignored) {}
                                });
                            })).show();
                });
                row.addView(delBtn, new LinearLayout.LayoutParams(-2, dp(30)));

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
                rLp.bottomMargin = dp(8);
                listHost.addView(row, rLp);
            }
            if (shown == 0) {
                TextView emp = new TextView(activity);
                emp.setText(allEntries.isEmpty() ? L10n.tr("空目录") : L10n.tr("无匹配文件"));
                emp.setTextColor(LiquidGlass.INK_SECONDARY);
                emp.setPadding(dp(8), dp(16), dp(8), dp(16));
                listHost.addView(emp);
            }
        };

        loadDir[0] = () -> {
            pathTv.setText(currentPath[0]);
            listHost.removeAllViews();
            TextView loading = new TextView(activity);
            loading.setText(L10n.tr("正在读取远端目录…"));
            loading.setTextColor(LiquidGlass.INK_SECONDARY);
            loading.setPadding(dp(8), dp(16), dp(8), dp(16));
            listHost.addView(loading);
            String target = currentPath[0];
            IO_POOL.execute(() -> {
                String json = nativeTerm.sftpList(tabId, target);
                main.post(() -> {
                    if (!sftpDlg.isShowing()) return;
                    try {
                        JSONObject res = new JSONObject(json);
                        if (!res.optBoolean("ok")) {
                            listHost.removeAllViews();
                            TextView err = new TextView(activity);
                            err.setText(L10n.format("读取失败: {0}", res.optString("error")));
                            err.setTextColor(LiquidGlass.ACCENT_CORAL);
                            listHost.addView(err);
                            return;
                        }
                        String resolved = res.optString("resolvedPath", "");
                        if (!resolved.isEmpty()) {
                            currentPath[0] = resolved;
                            pathTv.setText(resolved);
                        }
                        allEntries.clear();
                        JSONArray entries = res.optJSONArray("entries");
                        if (entries != null) {
                            for (int i = 0; i < entries.length(); i++) {
                                allEntries.add(entries.getJSONObject(i));
                            }
                        }
                        renderList[0].run();
                    } catch (Exception ignored) {}
                });
            });
        };

        searchEt.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterQuery[0] = s == null ? "" : s.toString().trim();
                renderList[0].run();
            }
            public void afterTextChanged(Editable s) {}
        });

        homeBtn.setOnClickListener(v -> { currentPath[0] = "~"; loadDir[0].run(); });
        refreshBtn.setOnClickListener(v -> loadDir[0].run());
        upBtn.setOnClickListener(v -> {
            currentPath[0] = parentPath(currentPath[0]);
            loadDir[0].run();
        });

        mkdirBtn.setOnClickListener(v -> {
            EditText nameEt = styledInput(L10n.tr("新文件夹名称"), InputType.TYPE_CLASS_TEXT, true);
            new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                    .setTitle(L10n.tr("新建远程目录"))
                    .setView(nameEt)
                    .setNegative(L10n.tr("取消"), null)
                    .setPositive(L10n.tr("创建"), () -> {
                        String n = nameEt.getText().toString().trim();
                        if (n.isEmpty()) return;
                        String nextPath = currentPath[0].endsWith("/") ? (currentPath[0] + n) : (currentPath[0] + "/" + n);
                        IO_POOL.execute(() -> {
                            String rJson = nativeTerm.sftpMkdir(tabId, nextPath);
                            main.post(() -> {
                                try {
                                    if (new JSONObject(rJson).optBoolean("ok")) loadDir[0].run();
                                    else toast(L10n.tr("创建目录失败"));
                                } catch (Exception ignored) {}
                            });
                        });
                    }).show();
        });

        uploadBtn.setOnClickListener(v -> {
            if (hostCallbacks != null && activeTransferId[0] == 0) {
                hostCallbacks.onRequestUploadFileTracked(currentPath[0], tabId, (stagedFile, remotePath) -> {
                    if (stagedFile == null || !stagedFile.exists()) return;
                    main.post(() -> {
                        if (!sftpDlg.isShowing() || activeTransferId[0] != 0) {
                            stagedFile.delete();
                            return;
                        }
                        int tid = nativeTerm.sftpBeginTransfer();
                        activeTransferId[0] = tid;
                        pBar.setProgress(0);
                        pLabel.setText(L10n.format("上传 {0}…", stagedFile.getName()));
                        progressCard.setVisibility(View.VISIBLE);
                        main.postDelayed(pollProgress[0], 100);
                        IO_POOL.execute(() -> {
                            String uJson;
                            try {
                                uJson = nativeTerm.sftpUploadTracked(tabId, tid, stagedFile.getAbsolutePath(), remotePath);
                            } finally {
                                stagedFile.delete();
                            }
                            main.post(() -> {
                                activeTransferId[0] = 0;
                                progressCard.setVisibility(View.GONE);
                                try {
                                    JSONObject ur = new JSONObject(uJson);
                                    if (ur.optBoolean("ok")) {
                                        toast(L10n.format("已上传 {0}", stagedFile.getName()));
                                        if (sftpDlg.isShowing()) loadDir[0].run();
                                    } else {
                                        toast(L10n.format("上传失败: {0}", ur.optString("error")));
                                    }
                                } catch (Exception ignored) {}
                            });
                        });
                    });
                });
            }
        });

        sftpDlg.setOnDismissListener(d -> {
            if (activeTransferId[0] > 0) {
                nativeTerm.sftpCancelTransfer(activeTransferId[0]);
                activeTransferId[0] = 0;
            }
        });
        sftpDlg.setContentView(root);
        Window sw = sftpDlg.getWindow();
        if (sw != null) {
            sw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            sw.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            sw.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            if (Build.VERSION.SDK_INT >= 30) {
                sw.setDecorFitsSystemWindows(false);
            }
            sw.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            sw.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            sw.setStatusBarColor(Color.TRANSPARENT);
            sw.setNavigationBarColor(Color.TRANSPARENT);
        }
        sftpDlg.show();
        if (sw != null && Build.VERSION.SDK_INT >= 30 && sw.peekDecorView() != null) {
            android.view.WindowInsetsController sic = sw.getInsetsController();
            if (sic != null) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                sic.setSystemBarsAppearance(LiquidGlass.isLightTheme() ? mask : 0, mask);
            }
        }
        loadDir[0].run();
    }

    // -------------------------------------------------------------------------
    // Live Local (-L) Port Forwarding Manager Dialog (ScrollView + OAuth 1455 + Copy/Open + 1s Poll)
    // -------------------------------------------------------------------------
    private void openPortForwardsDialog() {
        if (activeTabId <= 0) return;
        final int tabId = activeTabId;
        ScrollView sv = new ScrollView(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        sv.addView(content);

        LinearLayout listBox = new LinearLayout(activity);
        listBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(listBox);

        Dialog[] holder = new Dialog[1];
        Runnable[] reload = new Runnable[1];
        reload[0] = () -> {
            listBox.removeAllViews();
            try {
                JSONArray arr = new JSONArray(nativeTerm.portForwardsJson(tabId));
                if (arr.length() == 0) {
                    TextView emp = new TextView(activity);
                    emp.setText(L10n.tr("暂无活跃本地转发隧道"));
                    emp.setTextColor(LiquidGlass.INK_SECONDARY);
                    listBox.addView(emp);
                }
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject f = arr.getJSONObject(i);
                    String rid = f.optString("ruleId");
                    String localEp = f.optString("localHost", "127.0.0.1") + ":" + f.optInt("localPort");
                    LinearLayout row = new LinearLayout(activity);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(6), 0, dp(6));

                    TextView tv = new TextView(activity);
                    tv.setText((f.optBoolean("listening") ? "● " : "○ ")
                            + localEp + " → " + f.optString("remoteHost") + ":" + f.optInt("remotePort")
                            + "\n" + L10n.format("连接:{0}", f.optInt("activeConnections"))
                            + " ↑" + formatBytes(f.optLong("bytesTx"))
                            + " ↓" + formatBytes(f.optLong("bytesRx")));
                    tv.setTextColor(LiquidGlass.INK_PRIMARY);
                    LiquidGlass.applyMono(tv, 11f, false);
                    row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1));

                    TextView copyBtn = LiquidGlass.secondaryButton(activity, L10n.tr("复制"), true,
                            () -> copyToClipboard(localEp, L10n.format("已复制 {0}", localEp)));
                    LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-2, dp(30));
                    cLp.setMarginEnd(dp(4));
                    row.addView(copyBtn, cLp);

                    TextView openBtn = LiquidGlass.secondaryButton(activity, L10n.tr("打开"), true,
                            () -> openExternalUrl("http://" + localEp));
                    LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(-2, dp(30));
                    oLp.setMarginEnd(dp(4));
                    row.addView(openBtn, oLp);

                    row.addView(LiquidGlass.destructiveButton(activity, L10n.tr("停"), true, () -> {
                        nativeTerm.removePortForward(tabId, rid);
                        reload[0].run();
                    }), new LinearLayout.LayoutParams(-2, dp(30)));
                    listBox.addView(row);
                }
            } catch (Exception ignored) {}
        };
        reload[0].run();

        EditText labelEt = styledInput(L10n.tr("转发备注标签（可选）"), InputType.TYPE_CLASS_TEXT, false);
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(-1, dp(38));
        lbLp.topMargin = dp(10);
        content.addView(labelEt, lbLp);

        LinearLayout addRow = new LinearLayout(activity);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setPadding(0, dp(6), 0, 0);
        EditText lpEt = styledInput(L10n.tr("如 1455"), InputType.TYPE_CLASS_NUMBER, true);
        EditText rhEt = styledInput(L10n.tr("远端主机"), InputType.TYPE_CLASS_TEXT, true);
        rhEt.setText("127.0.0.1");
        EditText rpEt = styledInput(L10n.tr("如 1455"), InputType.TYPE_CLASS_NUMBER, true);
        addRow.addView(lpEt, new LinearLayout.LayoutParams(0, dp(40), 1));
        addRow.addView(rhEt, new LinearLayout.LayoutParams(0, dp(40), 1.3f));
        addRow.addView(rpEt, new LinearLayout.LayoutParams(0, dp(40), 1));
        content.addView(addRow);

        Runnable startRule = () -> {
            try {
                int lp = Integer.parseInt(lpEt.getText().toString().trim());
                int rp = Integer.parseInt(rpEt.getText().toString().trim());
                if (lp < 1 || lp > 65535 || rp < 1 || rp > 65535) {
                    toast(L10n.tr("端口必须在 1–65535 之间"));
                    return;
                }
                String lbl = labelEt.getText().toString().trim();
                JSONObject rule = new JSONObject();
                rule.put("id", java.util.UUID.randomUUID().toString());
                rule.put("label", lbl.isEmpty() ? "Live -L" : lbl);
                rule.put("localHost", "127.0.0.1");
                rule.put("localPort", lp);
                rule.put("remoteHost", rhEt.getText().toString().trim());
                rule.put("remotePort", rp);
                rule.put("autoStart", true);
                JSONObject r = new JSONObject(nativeTerm.addPortForward(tabId, rule.toString()));
                if (!r.optBoolean("ok")) {
                    toast(L10n.format("启动失败: {0}", r.optString("error")));
                } else {
                    labelEt.setText("");
                    lpEt.setText("");
                    rpEt.setText("");
                    if (hostCallbacks != null) hostCallbacks.onEnsureSshKeepAlive();
                    toast(L10n.format("已开启本地端口转发 127.0.0.1:{0}", lp));
                }
                reload[0].run();
            } catch (Exception e) {
                toast(L10n.tr("参数错误"));
            }
        };

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(-1, -2);
        brLp.topMargin = dp(8);
        TextView startBtn = LiquidGlass.primaryButton(activity, L10n.tr("启动转发"), true, startRule);
        TextView oauthBtn = LiquidGlass.secondaryButton(activity, "OAuth 1455", true, () -> {
            lpEt.setText("1455");
            rhEt.setText("127.0.0.1");
            rpEt.setText("1455");
            startRule.run();
        });
        btnRow.addView(startBtn, new LinearLayout.LayoutParams(0, dp(38), 1f));
        LinearLayout.LayoutParams oaLp = new LinearLayout.LayoutParams(-2, dp(38));
        oaLp.setMarginStart(dp(6));
        btnRow.addView(oauthBtn, oaLp);
        content.addView(btnRow, brLp);

        Runnable[] poll = new Runnable[1];
        poll[0] = () -> {
            if (holder[0] != null && holder[0].isShowing()) {
                reload[0].run();
                main.postDelayed(poll[0], 1000);
            }
        };

        holder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("本地端口转发 (-L)"))
                .setView(sv)
                .setPositive(L10n.tr("完成"), null)
                .setOnDismissListener(d -> main.removeCallbacks(poll[0]))
                .show();
        main.postDelayed(poll[0], 1000);
    }

    // -------------------------------------------------------------------------
    // Snippets Dialog (Search + Auto-Enter toggle + Edit + Delete Confirm)
    // -------------------------------------------------------------------------
    private void openSnippetsDialog() {
        LinearLayout outer = new LinearLayout(activity);
        outer.setOrientation(LinearLayout.VERTICAL);

        final String[] queryHolder = {""};
        EditText searchEt = styledInput(L10n.tr("搜索片段标题、分类或命令…"), InputType.TYPE_CLASS_TEXT, false);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-1, dp(38));
        sLp.bottomMargin = dp(8);
        outer.addView(searchEt, sLp);

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        outer.addView(box, new LinearLayout.LayoutParams(-1, -2));

        Dialog[] dlgHolder = new Dialog[1];
        Runnable[] populate = new Runnable[1];

        java.util.function.Consumer<SshHostStore.Snippet> openEditor = (existing) -> {
            LinearLayout addBox = new LinearLayout(activity);
            addBox.setOrientation(LinearLayout.VERTICAL);
            EditText tEt = styledInput(L10n.tr("标题"), InputType.TYPE_CLASS_TEXT, false);
            EditText cEt = styledInput(L10n.tr("Shell 命令内容"), InputType.TYPE_CLASS_TEXT, true);
            if (existing != null) {
                tEt.setText(existing.title);
                cEt.setText(existing.command);
            }
            addBox.addView(tEt, new LinearLayout.LayoutParams(-1, dp(42)));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(42));
            clp.topMargin = dp(8);
            addBox.addView(cEt, clp);

            boolean[] autoEnter = {existing == null || existing.autoEnter};
            LinearLayout swRow = new LinearLayout(activity);
            swRow.setOrientation(LinearLayout.HORIZONTAL);
            swRow.setGravity(Gravity.CENTER_VERTICAL);
            swRow.setPadding(0, dp(10), 0, 0);
            TextView swLbl = new TextView(activity);
            swLbl.setText(L10n.tr("发送后自动回车执行"));
            swLbl.setTextColor(LiquidGlass.INK_PRIMARY);
            swLbl.setTextSize(13f);
            swRow.addView(swLbl, new LinearLayout.LayoutParams(0, -2, 1));
            LiquidGlass.GlassSwitch sw = new LiquidGlass.GlassSwitch(activity);
            sw.setChecked(autoEnter[0], false, false);
            sw.setOnCheckedChangeListener((s, checked) -> autoEnter[0] = checked);
            swRow.addView(sw);
            addBox.addView(swRow);

            new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                    .setTitle(existing == null ? L10n.tr("新增命令片段") : L10n.tr("编辑命令片段"))
                    .setView(addBox)
                    .setNegative(L10n.tr("取消"), null)
                    .setPositive(L10n.tr("保存"), () -> {
                        String tt = tEt.getText().toString().trim();
                        String cc = cEt.getText().toString().trim();
                        if (!tt.isEmpty() && !cc.isEmpty()) {
                            if (existing == null) hostStore.addCustomSnippet(tt, cc, autoEnter[0]);
                            else hostStore.updateCustomSnippet(existing.id, tt, cc, autoEnter[0]);
                            populate[0].run();
                        }
                    }).show();
        };

        populate[0] = () -> {
            box.removeAllViews();
            String q = queryHolder[0].toLowerCase(Locale.ROOT);
            for (SshHostStore.Snippet s : hostStore.allSnippets()) {
                if (!q.isEmpty()
                        && !s.title.toLowerCase(Locale.ROOT).contains(q)
                        && !s.command.toLowerCase(Locale.ROOT).contains(q)
                        && !s.category.toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(8), dp(8), dp(8));
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(10));
                bg.setColor(LiquidGlass.INSET_CARD);
                row.setBackground(bg);

                LinearLayout info = new LinearLayout(activity);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView t = new TextView(activity);
                String snTitle = s.builtin ? L10n.tr(s.title) : s.title;
                t.setText(snTitle + " · " + L10n.tr(s.category) + (s.autoEnter ? "" : L10n.tr(" [仅填入]")));
                t.setTextColor(LiquidGlass.INK_PRIMARY);
                LiquidGlass.applyHeadline(t, 13.5f, false);
                info.addView(t);

                TextView c = new TextView(activity);
                c.setText(s.command);
                c.setTextColor(LiquidGlass.INK_SECONDARY);
                LiquidGlass.applyMono(c, 11.5f, false);
                info.addView(c);
                row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

                info.setOnClickListener(v -> {
                    if (activeTabId > 0) {
                        resetScrollToBottom();
                        String payload = s.autoEnter ? (s.command + "\r") : s.command;
                        nativeTerm.sendRaw(activeTabId, payload.getBytes(StandardCharsets.UTF_8));
                    }
                    if (dlgHolder[0] != null) dlgHolder[0].dismiss();
                });

                if (!s.builtin) {
                    TextView edBtn = LiquidGlass.secondaryButton(activity, L10n.tr("改"), true, () -> openEditor.accept(s));
                    LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(-2, dp(30));
                    eLp.setMarginEnd(dp(4));
                    row.addView(edBtn, eLp);
                    TextView delBtn = LiquidGlass.destructiveButton(activity, L10n.tr("删"), true, () -> {
                        new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.WARNING_AMBER)
                                .setTitle(L10n.tr("删除自定义片段？"))
                                .setMessage(L10n.format("确认删除「{0}」？", s.title))
                                .setNegative(L10n.tr("取消"), null)
                                .setPositive(L10n.tr("删除"), () -> {
                                    hostStore.deleteCustomSnippet(s.id);
                                    populate[0].run();
                                }).show();
                    });
                    row.addView(delBtn, new LinearLayout.LayoutParams(-2, dp(30)));
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = dp(6);
                box.addView(row, lp);
            }
        };
        searchEt.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                queryHolder[0] = s == null ? "" : s.toString().trim();
                populate[0].run();
            }
            public void afterTextChanged(Editable s) {}
        });
        populate[0].run();

        dlgHolder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("快捷命令片段（点击即发送）"))
                .setView(outer)
                .setNegative(L10n.tr("关闭"), null)
                .setPositive(L10n.tr("+ 新建片段"), () -> openEditor.accept(null))
                .show();
    }

    // -------------------------------------------------------------------------
    // P2P Persistent Sessions Dialog (ScrollView + Live ListResp Refresh + Confirm Delete)
    // -------------------------------------------------------------------------
    private void openP2pSessionsDialog() {
        nativeTerm.requestP2pList();
        ScrollView sv = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);
        Dialog[] holder = new Dialog[1];

        LinearLayout listContainer = new LinearLayout(activity);
        listContainer.setOrientation(LinearLayout.VERTICAL);

        Runnable[] rebuild = new Runnable[1];
        TextView refreshBtn = LiquidGlass.secondaryButton(activity, L10n.tr("刷新会话列表"), true, () -> nativeTerm.requestP2pList());
        box.addView(refreshBtn, new LinearLayout.LayoutParams(-1, dp(36)));

        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(-1, -2);
        listLp.topMargin = dp(8);
        box.addView(listContainer, listLp);

        rebuild[0] = () -> {
            listContainer.removeAllViews();
            try {
                JSONArray tabsArr = new JSONArray(nativeTerm.tabsJson());
                HashSet<Integer> attachedNums = new HashSet<>();
                for (int t = 0; t < tabsArr.length(); t++) {
                    JSONObject tj = tabsArr.getJSONObject(t);
                    if ("p2p".equals(tj.optString("track")) && tj.optInt("remoteTermNum") > 0) {
                        attachedNums.add(tj.optInt("remoteTermNum"));
                    }
                }
                JSONArray arr = new JSONArray(nativeTerm.p2pSessionsJson());
                int detachedCount = 0;
                for (int i = 0; i < arr.length(); i++) {
                    if (!attachedNums.contains(arr.getJSONObject(i).optInt("termNum"))) detachedCount++;
                }
                if (detachedCount > 0) {
                    final int dc = detachedCount;
                    TextView cleanBtn = LiquidGlass.destructiveButton(activity,
                            L10n.format("清理未打开的后台会话 ({0})", dc), true, () -> {
                                new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.WARNING_AMBER)
                                        .setTitle(L10n.tr("清理后台会话？"))
                                        .setMessage(L10n.format("将终止远端 {0} 个未打开的后台持久化 Shell。", dc))
                                        .setNegative(L10n.tr("取消"), null)
                                        .setPositive(L10n.tr("全部终止"), () -> {
                                            try {
                                                JSONArray cur = new JSONArray(nativeTerm.p2pSessionsJson());
                                                for (int j = 0; j < cur.length(); j++) {
                                                    int tn = cur.getJSONObject(j).optInt("termNum");
                                                    if (tn > 0 && !attachedNums.contains(tn)) {
                                                        nativeTerm.terminateP2pSession(tn);
                                                    }
                                                }
                                            } catch (Exception ignored) {}
                                            refreshTabsUi();
                                            nativeTerm.requestP2pList();
                                            toast(L10n.format("已清理 {0} 个后台持久化会话", dc));
                                            rebuild[0].run();
                                        }).show();
                            });
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(36));
                    clp.bottomMargin = dp(8);
                    listContainer.addView(cleanBtn, clp);
                }
                if (arr.length() == 0) {
                    TextView empty = new TextView(activity);
                    empty.setText(L10n.tr("暂无可恢复的远端持久化会话"));
                    empty.setTextColor(LiquidGlass.INK_SECONDARY);
                    empty.setTextSize(12.5f);
                    empty.setPadding(dp(4), dp(10), dp(4), dp(6));
                    listContainer.addView(empty);
                    return;
                }
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject s = arr.getJSONObject(i);
                    String termId = s.optString("termId");
                    int termNum = s.optInt("termNum");
                    String title = s.optString("title", "Terminal #" + termNum);
                    String shell = s.optString("shell", "");
                    String cwd = s.optString("cwd", "");
                    String stateLabel = "running".equals(s.optString("state")) ? L10n.tr("运行中") : L10n.tr("已退出");
                    boolean isAttached = attachedNums.contains(termNum);

                    LinearLayout row = new LinearLayout(activity);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);

                    StringBuilder btnLbl = new StringBuilder();
                    btnLbl.append(title).append(isAttached ? L10n.tr(" [已打开]") : "").append(" · ").append(stateLabel)
                            .append(" (").append(s.optInt("cols")).append("×").append(s.optInt("rows")).append(")");
                    if (!shell.isEmpty() || !cwd.isEmpty()) {
                        btnLbl.append("\n");
                        if (!shell.isEmpty()) btnLbl.append(shell);
                        if (!shell.isEmpty() && !cwd.isEmpty()) btnLbl.append(" · ");
                        if (!cwd.isEmpty()) btnLbl.append(cwd);
                    }
                    TextView attachBtn = LiquidGlass.secondaryButton(activity, btnLbl.toString(), true, () -> {
                        int tid = nativeTerm.attachP2p(termId, termNum, title, 0, lastCols, lastRows);
                        if (tid > 0) {
                            activeTabId = tid;
                            refreshTabsUi();
                            if (canvasView != null) canvasView.onActiveTabSwitched(tid);
                        }
                        if (holder[0] != null) holder[0].dismiss();
                    });
                    attachBtn.setSingleLine(false);
                    attachBtn.setMaxLines(2);
                    attachBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    attachBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
                    row.addView(attachBtn, new LinearLayout.LayoutParams(0, -2, 1f));

                    TextView delBtn = LiquidGlass.destructiveButton(activity, L10n.tr("删除"), true, () -> {
                        new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.WARNING_AMBER)
                                .setTitle(L10n.tr("终止并删除远端会话？"))
                                .setMessage(L10n.format("将终止远端会话「{0}」，其内运行进程会立即结束。", title))
                                .setNegative(L10n.tr("取消"), null)
                                .setPositive(L10n.tr("确认终止"), () -> {
                                    nativeTerm.terminateP2pSession(termNum);
                                    refreshTabsUi();
                                    if (canvasView != null) canvasView.refreshGridNow();
                                    nativeTerm.requestP2pList();
                                    toast(L10n.format("已终止并删除远端会话 {0}", title));
                                    rebuild[0].run();
                                }).show();
                    });
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(58), dp(40));
                    dlp.setMarginStart(dp(6));
                    row.addView(delBtn, dlp);

                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.topMargin = dp(6);
                    listContainer.addView(row, rlp);
                }
            } catch (Exception ignored) {}
        };
        rebuild[0].run();
        p2pListRefreshHook = () -> {
            if (holder[0] != null && holder[0].isShowing()) rebuild[0].run();
        };

        holder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.ACTIVE_EMERALD)
                .setTitle(L10n.tr("远端 P2P 持久化会话"))
                .setView(sv)
                .setPositive(L10n.tr("关闭"), null)
                .show();
        if (holder[0] != null) {
            holder[0].setOnDismissListener(d -> {
                p2pListRefreshHook = null;
                if (activeTabId == 0) {
                    checkP2pTabsEmpty(true);
                    if (dialog != null && dialog.isShowing()) dialog.dismiss();
                }
            });
        }
    }

    private void openNewTabPicker() {
        ScrollView sv = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);
        Dialog[] holder = new Dialog[1];

        boolean addedTopItem = false;
        if (hostCallbacks != null && hostCallbacks.isP2pAvailable()) {
            TextView p2pBtn = LiquidGlass.primaryButton(activity,
                    L10n.format("+ 新建免 SSH P2P 终端 ({0})", hostCallbacks.getRemoteDeviceName()), true, () -> {
                        if (holder[0] != null) holder[0].dismiss();
                        openP2pTerminal(hostCallbacks.getRemoteDeviceName());
                    });
            box.addView(p2pBtn, new LinearLayout.LayoutParams(-1, dp(40)));
            addedTopItem = true;
        }
        String rid = hostCallbacks != null ? hostCallbacks.getRemoteDeviceId() : "";
        SshHostStore.HostRecord linkedSsh = (rid != null && !rid.isEmpty()) ? hostStore.fallbackForDevice(rid) : null;
        if (linkedSsh != null) {
            TextView linkedBtn = LiquidGlass.secondaryButton(activity,
                    L10n.format("用关联 SSH 通道打开 ({0})", linkedSsh.endpointSummary()), true, () -> {
                        if (holder[0] != null) holder[0].dismiss();
                        openSshHost(linkedSsh);
                    });
            LinearLayout.LayoutParams lkLp = new LinearLayout.LayoutParams(-1, dp(38));
            if (addedTopItem) lkLp.topMargin = dp(6);
            box.addView(linkedBtn, lkLp);
            addedTopItem = true;
        }

        TextView addSshBtn = LiquidGlass.primaryButton(activity, L10n.tr("+ 新建 SSH 主机配置"), true, () -> {
            if (holder[0] != null) holder[0].dismiss();
            new SshHostEditorDialog(activity, null, "", "", record -> openSshHost(record)).show();
        });
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-1, dp(38));
        if (addedTopItem) aLp.topMargin = dp(8);
        box.addView(addSshBtn, aLp);

        for (SshHostStore.HostRecord h : hostStore.standaloneHosts()) {
            TextView row = LiquidGlass.secondaryButton(activity,
                    h.displayName() + " · " + h.endpointSummary() + " [" + h.authBadge() + "]", true, () -> {
                        if (holder[0] != null) holder[0].dismiss();
                        openSshHost(h);
                    });
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, dp(38));
            hLp.topMargin = dp(6);
            box.addView(row, hLp);
        }

        holder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(L10n.tr("新建终端标签"))
                .setView(sv)
                .setNegative(L10n.tr("关闭"), null)
                .show();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------
    private EditText styledInput(String hint, int inputType, boolean mono) {
        EditText et = new EditText(activity);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setTextColor(LiquidGlass.INK_PRIMARY);
        et.setHintTextColor(LiquidGlass.INK_TERTIARY);
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setBackground(LiquidGlass.inputFieldDrawable(activity, LiquidGlass.R_SM, false));
        if (mono) LiquidGlass.applyMono(et, 12.5f, false);
        else et.setTextSize(13.5f);
        return et;
    }

    private static String parentPath(String p) {
        if (p == null || p.isEmpty() || ".".equals(p) || "/".equals(p) || "~".equals(p)) return "/";
        String s = p;
        while (s.length() > 1 && s.endsWith("/")) s = s.substring(0, s.length() - 1);
        int slash = s.lastIndexOf('/');
        return slash <= 0 ? "/" : s.substring(0, slash);
    }

    private static String formatPermissions(int mode, boolean isDir, boolean isSym) {
        char kind = isSym ? 'l' : (isDir ? 'd' : '-');
        int bits = mode & 0777;
        char[] c = {
                kind,
                (bits & 0400) != 0 ? 'r' : '-', (bits & 0200) != 0 ? 'w' : '-', (bits & 0100) != 0 ? 'x' : '-',
                (bits & 0040) != 0 ? 'r' : '-', (bits & 0020) != 0 ? 'w' : '-', (bits & 0010) != 0 ? 'x' : '-',
                (bits & 0004) != 0 ? 'r' : '-', (bits & 0002) != 0 ? 'w' : '-', (bits & 0001) != 0 ? 'x' : '-'
        };
        return new String(c);
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        String[] units = {"KB", "MB", "GB", "TB"};
        double val = bytes / 1024.0;
        int idx = 0;
        while (val >= 1024.0 && idx < units.length - 1) {
            val /= 1024.0;
            idx++;
        }
        return String.format(Locale.US, "%.1f %s", val, units[idx]);
    }

    private TextView roundIconBtn(String text, int color, Runnable onClick) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(15f);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(canvasLight ? 0x14000000 : 0x1AFFFFFF);
        tv.setBackground(bg);
        if (onClick != null) tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private TextView actionPillBtn(String text, int accent, Runnable onClick) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(accent);
        LiquidGlass.applyMono(tv, 11f, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(9), 0, dp(9), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(LiquidGlass.withAlpha(accent, 0.16f));
        bg.setStroke(Math.max(1, dp(0.6f)), LiquidGlass.withAlpha(accent, 0.4f));
        tv.setBackground(bg);
        tv.setMinimumHeight(dp(30));
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private LinearLayout.LayoutParams marginStart(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(30));
        lp.setMarginStart(px);
        return lp;
    }

    private LinearLayout.LayoutParams marginEndH(int px, int heightPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, heightPx);
        lp.setMarginEnd(px);
        return lp;
    }
}
