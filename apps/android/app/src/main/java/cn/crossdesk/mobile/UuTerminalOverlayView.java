package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * Full-screen Glacier Mist Multi-Tab Dual-Track Terminal Workbench for Android.
 * Supports:
 * - Track A: Standard Direct/ProxyJump SSHv2 + Strict TOFU SHA-256 + SFTP + Live `-L` Port Forwarding
 * - Track B: Zero-SSH Persistent P2P Remote PTY + Session Re-Attach + 0ms OOB SIGINT
 * - Docked Glacier Mist Mobile Extra-Key Bar (Esc, Tab, sticky/locked Ctrl/Alt, ^C, Shift+Enter, Arrows, Symbols, Paste, Snippets)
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
        void onRequestUploadFile(String remoteDir, int tabId, Runnable onUploaded);
        void onShareDownloadedFile(File localFile);
        void onDismissed();
    }

    private final Activity activity;
    private final UuSshNative nativeTerm = UuSshNative.shared();
    private final SshHostStore hostStore;
    private final HostCallbacks hostCallbacks;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private UuTerminalCanvasView canvasView;
    private LinearLayout tabsStrip;
    private TextView scrollbackPill;
    private LinearLayout statusOverlay;
    private TextView statusTitleView;
    private TextView statusSubView;
    private TextView statusReconnectBtn;
    private LinearLayout symbolRow;
    private TextView ctrlKeyBtn;
    private TextView altKeyBtn;
    private TextView sftpBtn;
    private TextView forwardBtn;
    private TextView p2pListBtn;

    private int activeTabId = 0;
    private int ctrlState = 0; // 0=off, 1=latched, 2=locked
    private int altState = 0;
    private int lastCols = 80;
    private int lastRows = 24;
    private boolean tofuDialogShowing = false;
    private int tofuDialogTabId = 0;

    private final UuSshNative.Observer observer = new UuSshNative.Observer() {
        @Override
        public void onGridDirty(int tabId) {
            if (tabId == activeTabId && canvasView != null) {
                canvasView.refreshGrid();
            }
        }

        @Override
        public void onTabUpdated(String tabJson) {
            refreshTabsUi();
            if (canvasView != null) canvasView.refreshGrid();
        }

        @Override
        public void onOscClipboard(int tabId, String text) {
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && text != null) {
                cm.setPrimaryClip(ClipData.newPlainText("CrossDeskTerminal", text));
                toast("已通过 OSC 52 同步远端剪贴板");
            }
        }

        @Override
        public void onBell(int tabId) {
            if (canvasView != null) canvasView.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
        }
    };

    UuTerminalOverlayView(Activity activity, HostCallbacks hostCallbacks) {
        this.activity = activity;
        this.hostStore = SshHostStore.get(activity);
        this.hostCallbacks = hostCallbacks;
    }

    private int dp(float v) { return UuTheme.dp(activity, v); }
    private void toast(String msg) { Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show(); }

    boolean isShowing() { return dialog != null && dialog.isShowing(); }

    void openSshHost(SshHostStore.HostRecord host) {
        hostStore.markUsed(host.id);
        String cfg = hostStore.buildConnectConfigJson(host, null, null, null, null, lastCols, lastRows);
        int tabId = nativeTerm.openSsh(host.displayName(), cfg);
        if (tabId > 0) {
            nativeTerm.associateTabHostRecord(tabId, host.id);
            activeTabId = tabId;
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
                    "private_key".equals(authKind) ? "" : password,
                    "private_key".equals(authKind) ? pem : "",
                    "private_key".equals(authKind) ? passphrase : "");
            openSshHost(rec);
        } else {
            String cfg = hostStore.buildConnectConfigJson(rec, password, pem, passphrase, null, lastCols, lastRows);
            int tabId = nativeTerm.openSsh(rec.displayName(), cfg);
            if (tabId > 0) {
                activeTabId = tabId;
                show();
            }
        }
    }

    void openP2pTerminal(String title) {
        int tabId = nativeTerm.openP2p(title == null || title.isEmpty() ? "远程终端" : title,
                hostStore.effectiveP2pShellForController(), "", lastCols, lastRows, true);
        if (tabId > 0) {
            activeTabId = tabId;
            nativeTerm.requestP2pList();
            show();
        }
    }

    void show() {
        if (isShowing()) {
            refreshTabsUi();
            if (canvasView != null) canvasView.refreshGrid();
            return;
        }
        dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF070D16);
        root.setFitsSystemWindows(true);

        // 1. Top Multi-Tab & Actions Bar
        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xF50B1422);
        topBar.setPadding(dp(8), dp(6), dp(8), dp(6));

        TextView closeBtn = roundIconBtn("↓", Color.WHITE, () -> dialog.dismiss());
        topBar.addView(closeBtn, new LinearLayout.LayoutParams(dp(32), dp(32)));

        HorizontalScrollView tabScroll = new HorizontalScrollView(activity);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabsStrip = new LinearLayout(activity);
        tabsStrip.setOrientation(LinearLayout.HORIZONTAL);
        tabsStrip.setGravity(Gravity.CENTER_VERTICAL);
        tabsStrip.setPadding(dp(6), 0, dp(6), 0);
        tabScroll.addView(tabsStrip);
        topBar.addView(tabScroll, new LinearLayout.LayoutParams(0, dp(34), 1));

        sftpBtn = actionPillBtn("SFTP", LiquidGlass.ACCENT_BLUE, this::openSftpDialog);
        topBar.addView(sftpBtn, marginStart(dp(4)));

        forwardBtn = actionPillBtn("-L", LiquidGlass.ACCENT_EMERALD, this::openPortForwardsDialog);
        topBar.addView(forwardBtn, marginStart(dp(4)));

        p2pListBtn = actionPillBtn("会话", LiquidGlass.ACCENT_EMERALD, this::openP2pSessionsDialog);
        topBar.addView(p2pListBtn, marginStart(dp(4)));

        TextView moreBtn = roundIconBtn("⋯", Color.WHITE, null);
        moreBtn.setOnClickListener(this::showMoreMenu);
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        moreLp.setMarginStart(dp(4));
        topBar.addView(moreBtn, moreLp);

        root.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        // 2. Main Terminal Canvas + Overlays
        FrameLayout body = new FrameLayout(activity);
        body.setBackgroundColor(0xFF070D16);

        canvasView = new UuTerminalCanvasView(activity, nativeTerm, new UuTerminalCanvasView.Callbacks() {
            public int getActiveTabId() { return activeTabId; }
            public int consumeModifierMask() { return consumeLatchedModifiers(); }
            public void onSendText(String utf8, int mods) {
                if (activeTabId > 0) {
                    canvasView.setScrollOffset(0);
                    hideScrollPill();
                    nativeTerm.sendText(activeTabId, utf8, mods);
                }
            }
            public void onSendSpecialKey(int specialKey, int mods) {
                if (activeTabId > 0) {
                    canvasView.setScrollOffset(0);
                    hideScrollPill();
                    nativeTerm.sendSpecialKey(activeTabId, specialKey, mods);
                }
            }
            public void onSendCtrlC() {
                if (activeTabId > 0) {
                    canvasView.setScrollOffset(0);
                    hideScrollPill();
                    nativeTerm.sendSignal(activeTabId, 2); // 0ms OOB SIGINT on P2P, 0x03 on SSH!
                }
            }
            public void onResize(int cols, int rows) {
                lastCols = cols;
                lastRows = rows;
                if (activeTabId > 0) nativeTerm.resize(activeTabId, cols, rows);
            }
            public void onScrollOffsetChanged(int offset, int maxLines) {
                if (offset > 0) {
                    scrollbackPill.setText("历史回滚 +" + offset + " 行 · 回到底部");
                    scrollbackPill.setVisibility(View.VISIBLE);
                } else {
                    hideScrollPill();
                }
            }
            public void onFontSizeChanged(float sp) {
                activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
                        .edit().putFloat("terminalFontSizeSp", sp).apply();
            }
            public void onToast(String message) { toast(message); }
        });
        float savedSp = activity.getSharedPreferences("settings", Context.MODE_PRIVATE).getFloat("terminalFontSizeSp", 13f);
        canvasView.updateFontSize(savedSp);
        body.addView(canvasView, new FrameLayout.LayoutParams(-1, -1));

        // Scrollback Pill
        scrollbackPill = new TextView(activity);
        scrollbackPill.setTextColor(Color.WHITE);
        LiquidGlass.applyMono(scrollbackPill, 11.5f, true);
        scrollbackPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable sbBg = new GradientDrawable();
        sbBg.setCornerRadius(dp(999));
        sbBg.setColor(0xD90EA5E9);
        scrollbackPill.setBackground(sbBg);
        scrollbackPill.setVisibility(View.GONE);
        scrollbackPill.setOnClickListener(v -> {
            canvasView.setScrollOffset(0);
            hideScrollPill();
        });
        FrameLayout.LayoutParams sbLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        sbLp.topMargin = dp(10);
        body.addView(scrollbackPill, sbLp);

        // Status Overlay (connecting / error)
        statusOverlay = new LinearLayout(activity);
        statusOverlay.setOrientation(LinearLayout.VERTICAL);
        statusOverlay.setGravity(Gravity.CENTER);
        statusOverlay.setPadding(dp(20), dp(18), dp(20), dp(18));
        GradientDrawable stBg = new GradientDrawable();
        stBg.setCornerRadius(dp(18));
        stBg.setColor(0xE80D1829);
        stBg.setStroke(Math.max(1, dp(0.75f)), 0x4438BDF8);
        statusOverlay.setBackground(stBg);
        statusTitleView = new TextView(activity);
        statusTitleView.setTextColor(Color.WHITE);
        LiquidGlass.applyHeadline(statusTitleView, 15.5f, true);
        statusOverlay.addView(statusTitleView);
        statusSubView = new TextView(activity);
        statusSubView.setTextColor(0xCCA9BFD6);
        LiquidGlass.applyMono(statusSubView, 11.5f, false);
        statusSubView.setPadding(0, dp(6), 0, dp(10));
        statusSubView.setGravity(Gravity.CENTER);
        statusOverlay.addView(statusSubView);
        statusReconnectBtn = LiquidGlass.primaryButton(activity, "重新连接", true, this::reconnectActiveTab);
        statusOverlay.addView(statusReconnectBtn, new LinearLayout.LayoutParams(-2, dp(36)));
        statusOverlay.setVisibility(View.GONE);
        FrameLayout.LayoutParams stLp = new FrameLayout.LayoutParams(dp(300), -2, Gravity.CENTER);
        body.addView(statusOverlay, stLp);

        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        // 3. Docked Mobile Extra-Key Bar (tightly attached above IME)
        root.addView(buildExtraKeyBar(), new LinearLayout.LayoutParams(-1, -2));

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setOnDismissListener(d -> {
            nativeTerm.removeObserver(observer);
            if (hostCallbacks != null) hostCallbacks.onDismissed();
        });
        nativeTerm.addObserver(observer);
        dialog.show();
        refreshTabsUi();
        canvasView.refreshGrid();
        main.postDelayed(() -> {
            if (canvasView != null) {
                canvasView.requestFocus();
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(canvasView, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 200);
    }

    private void hideScrollPill() {
        if (scrollbackPill != null) scrollbackPill.setVisibility(View.GONE);
    }

    // -------------------------------------------------------------------------
    // Mobile Extra-Key Bar
    // -------------------------------------------------------------------------
    private View buildExtraKeyBar() {
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundColor(0xF50B1422);
        container.setPadding(0, dp(4), 0, dp(4));

        // Optional Row 2: Paste, Snippets, Symbols, Home/End/PgUp/PgDn
        HorizontalScrollView symScroll = new HorizontalScrollView(activity);
        symScroll.setHorizontalScrollBarEnabled(false);
        symbolRow = new LinearLayout(activity);
        symbolRow.setOrientation(LinearLayout.HORIZONTAL);
        symbolRow.setPadding(dp(6), 0, dp(6), dp(4));
        symbolRow.addView(extraKeyBtn("粘贴", LiquidGlass.ACCENT_BLUE, this::pasteFromClipboard), marginEnd(dp(4)));
        symbolRow.addView(extraKeyBtn("片段", LiquidGlass.ACCENT_EMERALD, this::openSnippetsDialog), marginEnd(dp(4)));
        String[] syms = {"~", "/", "-", "|", "_", ":", "\"", "'", "{", "}", "[", "]", "$", "&", ">", "<", "\\"};
        for (String sym : syms) {
            symbolRow.addView(extraKeyBtn(sym, Color.WHITE, () -> sendTextToActive(sym)), marginEnd(dp(4)));
        }
        symbolRow.addView(extraKeyBtn("Home", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_HOME)), marginEnd(dp(4)));
        symbolRow.addView(extraKeyBtn("End", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_END)), marginEnd(dp(4)));
        symbolRow.addView(extraKeyBtn("PgUp", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_PAGE_UP)), marginEnd(dp(4)));
        symbolRow.addView(extraKeyBtn("PgDn", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_PAGE_DOWN)), marginEnd(dp(4)));
        symScroll.addView(symbolRow);
        symScroll.setVisibility(View.GONE);
        container.addView(symScroll, new LinearLayout.LayoutParams(-1, -2));

        // Row 1: Esc, Tab, Ctrl, Alt, ^C, ⇧↵, Arrows, 符号, Hide IME
        HorizontalScrollView primaryScroll = new HorizontalScrollView(activity);
        primaryScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(6), 0, dp(6), 0);

        row.addView(extraKeyBtn("Esc", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_ESCAPE)), marginEnd(dp(4)));
        row.addView(extraKeyBtn("Tab", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_TAB)), marginEnd(dp(4)));

        ctrlKeyBtn = extraKeyBtn("Ctrl", Color.WHITE, () -> {
            ctrlState = (ctrlState + 1) % 3;
            updateModifierVisuals();
        });
        row.addView(ctrlKeyBtn, marginEnd(dp(4)));

        altKeyBtn = extraKeyBtn("Alt", Color.WHITE, () -> {
            altState = (altState + 1) % 3;
            updateModifierVisuals();
        });
        row.addView(altKeyBtn, marginEnd(dp(4)));

        row.addView(extraKeyBtn("^C", LiquidGlass.ACCENT_CORAL, () -> {
            if (activeTabId > 0) nativeTerm.sendSignal(activeTabId, 2);
        }), marginEnd(dp(4)));

        row.addView(extraKeyBtn("⇧↵", LiquidGlass.ACCENT_CYAN, () -> sendSpecialToActive(UuSshNative.KEY_SHIFT_ENTER)), marginEnd(dp(4)));
        row.addView(extraKeyBtn("←", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_LEFT)), marginEnd(dp(4)));
        row.addView(extraKeyBtn("↓", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_DOWN)), marginEnd(dp(4)));
        row.addView(extraKeyBtn("↑", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_UP)), marginEnd(dp(4)));
        row.addView(extraKeyBtn("→", Color.WHITE, () -> sendSpecialToActive(UuSshNative.KEY_RIGHT)), marginEnd(dp(4)));

        row.addView(extraKeyBtn("符号", LiquidGlass.ACCENT_BLUE, () -> {
            boolean show = symScroll.getVisibility() != View.VISIBLE;
            symScroll.setVisibility(show ? View.VISIBLE : View.GONE);
        }), marginEnd(dp(4)));

        row.addView(extraKeyBtn("⌨▾", Color.WHITE, () -> {
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && canvasView != null) imm.hideSoftInputFromWindow(canvasView.getWindowToken(), 0);
        }));

        primaryScroll.addView(row);
        container.addView(primaryScroll, new LinearLayout.LayoutParams(-1, -2));
        return container;
    }

    private TextView extraKeyBtn(String label, int fgColor, Runnable action) {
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
        tv.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            action.run();
        });
        return tv;
    }

    private void updateModifierVisuals() {
        applyModStyle(ctrlKeyBtn, "Ctrl", ctrlState);
        applyModStyle(altKeyBtn, "Alt", altState);
    }

    private void applyModStyle(TextView btn, String name, int state) {
        if (btn == null) return;
        btn.setText(state == 2 ? (name + "🔒") : name);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        if (state == 0) {
            btn.setTextColor(Color.WHITE);
            bg.setColor(0x1AFFFFFF);
            bg.setStroke(Math.max(1, dp(0.6f)), 0x24FFFFFF);
        } else if (state == 1) {
            btn.setTextColor(LiquidGlass.ACCENT_BLUE);
            bg.setColor(0x4D38BDF8);
            bg.setStroke(Math.max(1, dp(1f)), LiquidGlass.ACCENT_BLUE);
        } else {
            btn.setTextColor(LiquidGlass.ACCENT_EMERALD);
            bg.setColor(0x4D34D399);
            bg.setStroke(Math.max(1, dp(1f)), LiquidGlass.ACCENT_EMERALD);
        }
        btn.setBackground(bg);
    }

    private int consumeLatchedModifiers() {
        int mask = 0;
        if (ctrlState != 0) mask |= UuSshNative.MOD_CTRL;
        if (altState != 0) mask |= UuSshNative.MOD_ALT;
        boolean changed = false;
        if (ctrlState == 1) { ctrlState = 0; changed = true; }
        if (altState == 1) { altState = 0; changed = true; }
        if (changed) updateModifierVisuals();
        return mask;
    }

    private void sendTextToActive(String text) {
        if (activeTabId <= 0) return;
        nativeTerm.sendText(activeTabId, text, consumeLatchedModifiers());
    }

    private void sendSpecialToActive(int key) {
        if (activeTabId <= 0) return;
        nativeTerm.sendSpecialKey(activeTabId, key, consumeLatchedModifiers());
    }

    private void pasteFromClipboard() {
        if (activeTabId <= 0) return;
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
            CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(activity);
            if (cs != null && cs.length() > 0) {
                nativeTerm.pasteText(activeTabId, cs.toString());
                return;
            }
        }
        toast("剪贴板为空");
    }

    // -------------------------------------------------------------------------
    // Tab Strip & State Sync
    // -------------------------------------------------------------------------
    private void refreshTabsUi() {
        if (!isShowing() || tabsStrip == null) return;
        tabsStrip.removeAllViews();
        JSONObject activeTabObj = null;
        try {
            JSONArray arr = new JSONArray(nativeTerm.tabsJson());
            if (arr.length() == 0) {
                activeTabId = 0;
            } else {
                boolean found = false;
                for (int i = 0; i < arr.length(); i++) {
                    if (arr.getJSONObject(i).optInt("tabId") == activeTabId) { found = true; break; }
                }
                if (!found) activeTabId = arr.getJSONObject(arr.length() - 1).optInt("tabId");
            }

            for (int i = 0; i < arr.length(); i++) {
                JSONObject tab = arr.getJSONObject(i);
                int tid = tab.optInt("tabId");
                boolean selected = (tid == activeTabId);
                if (selected) activeTabObj = tab;
                tabsStrip.addView(buildTabPill(tab, selected), marginEnd(dp(6)));
            }
        } catch (Exception ignored) {}

        // "+" button to add SSH or P2P tab
        TextView addTabBtn = roundIconBtn("+", LiquidGlass.ACCENT_BLUE, this::openNewTabPicker);
        tabsStrip.addView(addTabBtn, new LinearLayout.LayoutParams(dp(28), dp(28)));

        // Sync active tab toolbar actions & overlay
        if (activeTabObj == null) {
            sftpBtn.setVisibility(View.GONE);
            forwardBtn.setVisibility(View.GONE);
            p2pListBtn.setVisibility(View.GONE);
            statusOverlay.setVisibility(View.VISIBLE);
            statusTitleView.setText("当前没有终端标签");
            statusSubView.setText("点击顶部 + 新建 SSH 或 P2P 远程终端");
            statusReconnectBtn.setVisibility(View.GONE);
            return;
        }

        boolean isP2p = "p2p".equals(activeTabObj.optString("track"));
        sftpBtn.setVisibility(isP2p ? View.GONE : View.VISIBLE);
        forwardBtn.setVisibility(isP2p ? View.GONE : View.VISIBLE);
        p2pListBtn.setVisibility(isP2p ? View.VISIBLE : View.GONE);

        int st = activeTabObj.optInt("state", 0);
        if (st == 0) {
            statusOverlay.setVisibility(View.VISIBLE);
            statusTitleView.setText("正在建立终端连接…");
            statusSubView.setText(activeTabObj.optString("subtitle", ""));
            statusReconnectBtn.setVisibility(View.GONE);
        } else if (st == 4) {
            statusOverlay.setVisibility(View.VISIBLE);
            statusTitleView.setText("终端连接失败");
            statusSubView.setText(activeTabObj.optString("lastError", "请检查网络或凭据"));
            statusReconnectBtn.setVisibility(View.VISIBLE);
        } else if (st == 2 && activeTabObj.has("hostKeyPrompt")) {
            statusOverlay.setVisibility(View.GONE);
            JSONObject prompt = activeTabObj.optJSONObject("hostKeyPrompt");
            int tid = activeTabObj.optInt("tabId");
            if (prompt != null && (!tofuDialogShowing || tofuDialogTabId != tid)) {
                showTofuPromptDialog(tid, prompt);
            }
        } else {
            statusOverlay.setVisibility(View.GONE);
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
        pill.setPadding(dp(8), 0, dp(5), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(selected ? 0x3838BDF8 : 0x14FFFFFF);
        bg.setStroke(Math.max(1, dp(0.6f)), selected ? 0x8C38BDF8 : 0x20FFFFFF);
        pill.setBackground(bg);

        View dot = new View(activity);
        GradientDrawable dd = new GradientDrawable();
        dd.setShape(GradientDrawable.OVAL);
        dd.setColor(state == 1 ? LiquidGlass.ACCENT_EMERALD : (state == 0 || state == 2 ? LiquidGlass.ACCENT_AMBER : LiquidGlass.ACCENT_CORAL));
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
        titleTv.setTextColor(selected ? Color.WHITE : 0xB8FFFFFF);
        titleTv.setTextSize(11.5f);
        titleTv.setSingleLine(true);
        titleTv.setMaxWidth(dp(110));
        pill.addView(titleTv);

        TextView xBtn = new TextView(activity);
        xBtn.setText("×");
        xBtn.setTextColor(0x99FFFFFF);
        xBtn.setTextSize(13f);
        xBtn.setGravity(Gravity.CENTER);
        xBtn.setPadding(dp(6), 0, dp(3), 0);
        xBtn.setOnClickListener(v -> {
            nativeTerm.closeTab(tid, false);
            refreshTabsUi();
            checkP2pTabsEmpty();
            if (activeTabId == 0) dialog.dismiss();
            else if (canvasView != null) canvasView.refreshGrid();
        });
        pill.addView(xBtn);

        pill.setOnClickListener(v -> {
            activeTabId = tid;
            refreshTabsUi();
            if (canvasView != null) canvasView.refreshGrid();
        });
        pill.setMinimumHeight(dp(28));
        return pill;
    }

    private void reconnectActiveTab() {
        if (activeTabId <= 0) return;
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
                hostCallbacks.onP2pTabsEmpty();
            } catch (Exception ignored) {}
        };
        if (waitForRemoteFlush) {
            // Let outbound Opcode::Close flush through MiniRTC SCTP before
            // tearing down a headless terminal-only P2P session.
            main.postDelayed(check, 900);
        } else {
            main.postDelayed(check, 200);
        }
    }

    private void checkP2pTabsEmpty() {
        checkP2pTabsEmpty(false);
    }

    private void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(activity, anchor);
        menu.getMenu().add(0, 1, 0, "放大字号 (" + Math.round(canvasView.getFontSizeSp()) + "sp)");
        menu.getMenu().add(0, 2, 1, "缩小字号");
        menu.getMenu().add(0, 3, 2, "粘贴剪贴板 (Bracketed)");
        menu.getMenu().add(0, 4, 3, "快捷命令片段");
        menu.getMenu().add(0, 11, 4, "默认 Shell · " + SshHostStore.shellShortLabel(hostStore.getDefaultTerminalShell()));
        menu.getMenu().add(0, 5, 5, "清屏");
        menu.getMenu().add(0, 6, 6, "重新连接");
        if (hostCallbacks.isTerminalOnlyP2p()) {
            menu.getMenu().add(0, 8, 7, "切换到远程桌面画面");
        }
        String rid = hostCallbacks.getRemoteDeviceId();
        SshHostStore.HostRecord linkedSsh = (rid != null && !rid.isEmpty()) ? hostStore.fallbackForDevice(rid) : null;
        if (linkedSsh != null) {
            menu.getMenu().add(0, 9, 8, "用 SSH 通道打开新标签");
        }
        if (hostCallbacks.isP2pAvailable()) {
            menu.getMenu().add(0, 10, 9, "用 P2P 免 SSH 打开新标签");
        }
        menu.getMenu().add(0, 7, 10, "终止远端 Shell 并关闭标签");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1 -> canvasView.updateFontSize(canvasView.getFontSizeSp() + 1f);
                case 2 -> canvasView.updateFontSize(canvasView.getFontSizeSp() - 1f);
                case 3 -> pasteFromClipboard();
                case 4 -> openSnippetsDialog();
                case 11 -> openDefaultShellDialog();
                case 5 -> { if (activeTabId > 0) { nativeTerm.clear(activeTabId); canvasView.refreshGrid(); } }
                case 6 -> reconnectActiveTab();
                case 8 -> {
                    if (dialog != null && dialog.isShowing()) dialog.dismiss();
                    hostCallbacks.onUpgradeToDesktop();
                }
                case 9 -> {
                    if (linkedSsh != null) openSshHost(linkedSsh);
                }
                case 10 -> openP2pTerminal(hostCallbacks.getRemoteDeviceName());
                case 7 -> {
                    if (activeTabId > 0) {
                        nativeTerm.closeTab(activeTabId, true);
                        refreshTabsUi();
                        checkP2pTabsEmpty(true);
                        if (activeTabId == 0) dialog.dismiss();
                    }
                }
            }
            return true;
        });
        menu.show();
    }

    private void openDefaultShellDialog() {
        ScrollView sv = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);
        Dialog[] holder = new Dialog[1];

        String current = hostStore.getDefaultTerminalShell();
        int curIdx = SshHostStore.shellPresetIndex(current);

        for (int i = 0; i < SshHostStore.SHELL_PRESET_VALUES.length; i++) {
            final int idx = i;
            String label = (idx == curIdx ? "✓ " : "") + SshHostStore.SHELL_PRESET_LABELS[idx];
            TextView btn = idx == curIdx
                    ? LiquidGlass.primaryButton(activity, label, true, () -> {
                        if (holder[0] != null) holder[0].dismiss();
                    })
                    : LiquidGlass.secondaryButton(activity, label, true, () -> {
                        hostStore.setDefaultTerminalShell(SshHostStore.SHELL_PRESET_VALUES[idx]);
                        toast("默认 Shell 已设为 " + SshHostStore.SHELL_PRESET_SHORT_LABELS[idx] + "（新会话生效）");
                        if (holder[0] != null) holder[0].dismiss();
                    });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(38));
            if (i > 0) lp.topMargin = dp(6);
            box.addView(btn, lp);
        }

        EditText customInput = new EditText(activity);
        customInput.setHint("自定义命令（如 pwsh -NoProfile 或 /opt/homebrew/bin/fish -l）");
        customInput.setTextColor(LiquidGlass.INK_PRIMARY);
        customInput.setHintTextColor(LiquidGlass.INK_SECONDARY);
        customInput.setSingleLine(true);
        customInput.setText(curIdx == SshHostStore.SHELL_CUSTOM_INDEX ? current : "");
        customInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(LiquidGlass.INSET_CARD);
        bg.setStroke(Math.max(1, dp(0.75f)), LiquidGlass.CARD_STROKE);
        customInput.setBackground(bg);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, dp(42));
        ilp.topMargin = dp(10);
        box.addView(customInput, ilp);

        holder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle("全局默认终端 Shell")
                .setView(sv)
                .setNegative("取消", null)
                .setPositive("应用自定义", () -> {
                    String val = customInput.getText().toString().trim();
                    if (!val.isEmpty()) {
                        hostStore.setDefaultTerminalShell(val);
                        toast("默认 Shell 已设为 " + val + "（新会话生效）");
                    }
                })
                .show();
    }

    // -------------------------------------------------------------------------
    // Strict TOFU Host Key Verification / MITM Warning Dialog
    // -------------------------------------------------------------------------
    private void showTofuPromptDialog(int tabId, JSONObject prompt) {
        tofuDialogShowing = true;
        tofuDialogTabId = tabId;
        boolean changed = prompt.optBoolean("isChanged");
        String hostPort = prompt.optString("host") + ":" + prompt.optInt("port");
        String algo = prompt.optString("algorithm");
        String fp = prompt.optString("fingerprintSha256");
        String expected = prompt.optString("expectedFingerprintSha256");

        String msg = changed
                ? "远程主机 " + hostPort + " (" + algo + ") 公钥指纹已变化，可能存在重装或中间人攻击风险！\n\n旧指纹：\n" + expected + "\n\n新指纹：\n" + fp
                : "首次连接 " + hostPort + " (" + algo + ")，请核对以下 SHA-256 公钥指纹：\n\n" + fp;

        new LiquidGlass.GlassDialog(activity, changed ? LiquidGlass.AuroraPreset.WARNING_AMBER : LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle(changed ? "⚠ 主机公钥指纹已变更！" : "核对 SSH 主机指纹")
                .setMessage(msg)
                .setNegative(changed ? "断开（推荐）" : "取消", () -> {
                    tofuDialogShowing = false;
                    nativeTerm.closeTab(tabId, false);
                    refreshTabsUi();
                })
                .setPositive(changed ? "接受风险并更新" : "信任并连接", () -> {
                    tofuDialogShowing = false;
                    String recordId = nativeTerm.hostRecordIdForTab(tabId);
                    if (recordId != null && !fp.isEmpty()) hostStore.pinFingerprint(recordId, fp);
                    nativeTerm.reconnectSsh(tabId, fp);
                    refreshTabsUi();
                })
                .setOnDismissListener(d -> tofuDialogShowing = false)
                .show();
    }

    // -------------------------------------------------------------------------
    // SFTP File Manager Dialog
    // -------------------------------------------------------------------------
    private void openSftpDialog() {
        if (activeTabId <= 0) return;
        final int tabId = activeTabId;
        final String[] currentPath = {"."};

        Dialog sftpDlg = new Dialog(activity);
        sftpDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));

        LinearLayout hdr = new LinearLayout(activity);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(12), dp(10), dp(12), dp(10));
        hdr.addView(LiquidGlass.secondaryButton(activity, "关闭", true, sftpDlg::dismiss));
        TextView titleTv = new TextView(activity);
        titleTv.setText("SFTP 文件管理");
        titleTv.setTextColor(LiquidGlass.INK_PRIMARY);
        titleTv.setGravity(Gravity.CENTER);
        LiquidGlass.applyHeadline(titleTv, 15.5f, true);
        hdr.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1));
        TextView uploadBtn = LiquidGlass.primaryButton(activity, "上传", true, null);
        hdr.addView(uploadBtn);
        root.addView(hdr);

        LinearLayout pathBar = new LinearLayout(activity);
        pathBar.setOrientation(LinearLayout.HORIZONTAL);
        pathBar.setGravity(Gravity.CENTER_VERTICAL);
        pathBar.setPadding(dp(12), dp(6), dp(12), dp(6));
        TextView upBtn = LiquidGlass.secondaryButton(activity, "↑ 上级", true, null);
        pathBar.addView(upBtn);
        TextView pathTv = new TextView(activity);
        pathTv.setText(".");
        pathTv.setTextColor(LiquidGlass.INK_PRIMARY);
        LiquidGlass.applyMono(pathTv, 12f, false);
        pathTv.setPadding(dp(8), 0, dp(8), 0);
        pathTv.setSingleLine(true);
        pathBar.addView(pathTv, new LinearLayout.LayoutParams(0, -2, 1));
        TextView mkdirBtn = LiquidGlass.secondaryButton(activity, "+ 目录", true, null);
        pathBar.addView(mkdirBtn);
        root.addView(pathBar);

        ScrollView sc = new ScrollView(activity);
        LinearLayout listHost = new LinearLayout(activity);
        listHost.setOrientation(LinearLayout.VERTICAL);
        listHost.setPadding(dp(12), dp(6), dp(12), dp(20));
        sc.addView(listHost);
        root.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1));

        Runnable[] loadDir = new Runnable[1];
        loadDir[0] = () -> {
            pathTv.setText(currentPath[0]);
            listHost.removeAllViews();
            TextView loading = new TextView(activity);
            loading.setText("正在读取远端目录…");
            loading.setTextColor(LiquidGlass.INK_SECONDARY);
            loading.setPadding(dp(8), dp(16), dp(8), dp(16));
            listHost.addView(loading);
            String target = currentPath[0];
            Executors.newSingleThreadExecutor().execute(() -> {
                String json = nativeTerm.sftpList(tabId, target);
                main.post(() -> {
                    listHost.removeAllViews();
                    try {
                        JSONObject res = new JSONObject(json);
                        if (!res.optBoolean("ok")) {
                            TextView err = new TextView(activity);
                            err.setText("读取失败: " + res.optString("error"));
                            err.setTextColor(LiquidGlass.ACCENT_CORAL);
                            listHost.addView(err);
                            return;
                        }
                        JSONArray entries = res.optJSONArray("entries");
                        if (entries == null || entries.length() == 0) {
                            TextView emp = new TextView(activity);
                            emp.setText("空目录");
                            emp.setTextColor(LiquidGlass.INK_SECONDARY);
                            listHost.addView(emp);
                            return;
                        }
                        for (int i = 0; i < entries.length(); i++) {
                            JSONObject e = entries.getJSONObject(i);
                            String name = e.optString("name");
                            String path = e.optString("path");
                            boolean isDir = e.optBoolean("isDir");
                            long size = e.optLong("size");

                            LinearLayout row = new LinearLayout(activity);
                            row.setOrientation(LinearLayout.HORIZONTAL);
                            row.setGravity(Gravity.CENTER_VERTICAL);
                            row.setPadding(dp(12), dp(10), dp(10), dp(10));
                            GradientDrawable rBg = new GradientDrawable();
                            rBg.setCornerRadius(dp(12));
                            rBg.setColor(LiquidGlass.INSET_CARD);
                            row.setBackground(rBg);

                            LinearLayout txt = new LinearLayout(activity);
                            txt.setOrientation(LinearLayout.VERTICAL);
                            TextView nTv = new TextView(activity);
                            nTv.setText((isDir ? "📁 " : "📄 ") + name);
                            nTv.setTextColor(LiquidGlass.INK_PRIMARY);
                            LiquidGlass.applyHeadline(nTv, 13.5f, false);
                            txt.addView(nTv);
                            TextView sTv = new TextView(activity);
                            sTv.setText(isDir ? "目录" : (size + " B"));
                            sTv.setTextColor(LiquidGlass.INK_SECONDARY);
                            LiquidGlass.applyMono(sTv, 11f, false);
                            txt.addView(sTv);
                            row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));

                            row.setOnClickListener(v -> {
                                if (isDir) {
                                    currentPath[0] = path;
                                    loadDir[0].run();
                                } else {
                                    toast("正在下载 " + name + "…");
                                    File outDir = new File(activity.getCacheDir(), "sftp");
                                    outDir.mkdirs();
                                    File localFile = new File(outDir, name);
                                    Executors.newSingleThreadExecutor().execute(() -> {
                                        String dJson = nativeTerm.sftpDownload(tabId, path, localFile.getAbsolutePath());
                                        main.post(() -> {
                                            try {
                                                JSONObject dr = new JSONObject(dJson);
                                                if (dr.optBoolean("ok")) {
                                                    toast("已下载 " + name);
                                                    if (hostCallbacks != null) hostCallbacks.onShareDownloadedFile(localFile);
                                                } else {
                                                    toast("下载失败: " + dr.optString("error"));
                                                }
                                            } catch (Exception ignored) {}
                                        });
                                    });
                                }
                            });

                            TextView delBtn = LiquidGlass.secondaryButton(activity, "删", true, () -> {
                                Executors.newSingleThreadExecutor().execute(() -> {
                                    String rJson = nativeTerm.sftpRemove(tabId, path, isDir);
                                    main.post(() -> {
                                        try {
                                            JSONObject rr = new JSONObject(rJson);
                                            if (rr.optBoolean("ok")) loadDir[0].run();
                                            else toast("删除失败: " + rr.optString("error"));
                                        } catch (Exception ignored) {}
                                    });
                                });
                            });
                            row.addView(delBtn, new LinearLayout.LayoutParams(-2, dp(30)));

                            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
                            rLp.bottomMargin = dp(8);
                            listHost.addView(row, rLp);
                        }
                    } catch (Exception ignored) {}
                });
            });
        };

        upBtn.setOnClickListener(v -> {
            String p = currentPath[0];
            if (".".equals(p) || "/".equals(p)) {
                currentPath[0] = "/";
            } else {
                int slash = p.lastIndexOf('/');
                currentPath[0] = slash <= 0 ? "/" : p.substring(0, slash);
            }
            loadDir[0].run();
        });

        mkdirBtn.setOnClickListener(v -> {
            EditText nameEt = new EditText(activity);
            nameEt.setHint("新文件夹名称");
            nameEt.setTextColor(LiquidGlass.INK_PRIMARY);
            new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                    .setTitle("新建远程目录")
                    .setView(nameEt)
                    .setNegative("取消", null)
                    .setPositive("创建", () -> {
                        String n = nameEt.getText().toString().trim();
                        if (n.isEmpty()) return;
                        String nextPath = currentPath[0].endsWith("/") ? (currentPath[0] + n) : (currentPath[0] + "/" + n);
                        Executors.newSingleThreadExecutor().execute(() -> {
                            String rJson = nativeTerm.sftpMkdir(tabId, nextPath);
                            main.post(() -> {
                                try {
                                    if (new JSONObject(rJson).optBoolean("ok")) loadDir[0].run();
                                    else toast("创建目录失败");
                                } catch (Exception ignored) {}
                            });
                        });
                    }).show();
        });

        uploadBtn.setOnClickListener(v -> {
            if (hostCallbacks != null) {
                hostCallbacks.onRequestUploadFile(currentPath[0], tabId, () -> main.post(loadDir[0]));
            }
        });

        sftpDlg.setContentView(root);
        Window sw = sftpDlg.getWindow();
        if (sw != null) sw.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        sftpDlg.show();
        loadDir[0].run();
    }

    // -------------------------------------------------------------------------
    // Live Local (-L) Port Forwarding Manager Dialog
    // -------------------------------------------------------------------------
    private void openPortForwardsDialog() {
        if (activeTabId <= 0) return;
        final int tabId = activeTabId;
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);

        LinearLayout listBox = new LinearLayout(activity);
        listBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(listBox);

        Runnable[] reload = new Runnable[1];
        reload[0] = () -> {
            listBox.removeAllViews();
            try {
                JSONArray arr = new JSONArray(nativeTerm.portForwardsJson(tabId));
                if (arr.length() == 0) {
                    TextView emp = new TextView(activity);
                    emp.setText("暂无活跃本地转发隧道");
                    emp.setTextColor(LiquidGlass.INK_SECONDARY);
                    listBox.addView(emp);
                }
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject f = arr.getJSONObject(i);
                    String rid = f.optString("ruleId");
                    LinearLayout row = new LinearLayout(activity);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(6), 0, dp(6));
                    TextView tv = new TextView(activity);
                    tv.setText((f.optBoolean("listening") ? "● " : "○ ")
                            + f.optString("localHost") + ":" + f.optInt("localPort")
                            + " → " + f.optString("remoteHost") + ":" + f.optInt("remotePort")
                            + "\n连接:" + f.optInt("activeConnections")
                            + " ↑" + f.optLong("bytesTx") + "B ↓" + f.optLong("bytesRx") + "B");
                    tv.setTextColor(LiquidGlass.INK_PRIMARY);
                    LiquidGlass.applyMono(tv, 11f, false);
                    row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1));
                    row.addView(LiquidGlass.secondaryButton(activity, "停止", true, () -> {
                        nativeTerm.removePortForward(tabId, rid);
                        reload[0].run();
                    }));
                    listBox.addView(row);
                }
            } catch (Exception ignored) {}
        };
        reload[0].run();

        LinearLayout addRow = new LinearLayout(activity);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setPadding(0, dp(10), 0, 0);
        EditText lpEt = new EditText(activity);
        lpEt.setHint("本地端口");
        lpEt.setText("1455");
        lpEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        lpEt.setTextColor(LiquidGlass.INK_PRIMARY);
        EditText rhEt = new EditText(activity);
        rhEt.setHint("远端主机");
        rhEt.setText("127.0.0.1");
        rhEt.setTextColor(LiquidGlass.INK_PRIMARY);
        EditText rpEt = new EditText(activity);
        rpEt.setHint("远端端口");
        rpEt.setText("1455");
        rpEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        rpEt.setTextColor(LiquidGlass.INK_PRIMARY);
        addRow.addView(lpEt, new LinearLayout.LayoutParams(0, -2, 1));
        addRow.addView(rhEt, new LinearLayout.LayoutParams(0, -2, 1.3f));
        addRow.addView(rpEt, new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(addRow);

        TextView startBtn = LiquidGlass.primaryButton(activity, "启动本地转发 (-L)", true, () -> {
            try {
                JSONObject rule = new JSONObject();
                rule.put("id", java.util.UUID.randomUUID().toString());
                rule.put("label", "Live -L");
                rule.put("localHost", "127.0.0.1");
                rule.put("localPort", Integer.parseInt(lpEt.getText().toString().trim()));
                rule.put("remoteHost", rhEt.getText().toString().trim());
                rule.put("remotePort", Integer.parseInt(rpEt.getText().toString().trim()));
                rule.put("autoStart", true);
                JSONObject r = new JSONObject(nativeTerm.addPortForward(tabId, rule.toString()));
                if (!r.optBoolean("ok")) toast("启动失败: " + r.optString("error"));
                reload[0].run();
            } catch (Exception e) {
                toast("参数错误");
            }
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(-1, dp(38));
        sbLp.topMargin = dp(8);
        content.addView(startBtn, sbLp);

        new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle("本地端口转发 (-L)")
                .setView(content)
                .setPositive("完成", null)
                .show();
    }

    // -------------------------------------------------------------------------
    // Snippets Dialog
    // -------------------------------------------------------------------------
    private void openSnippetsDialog() {
        ScrollView sv = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        Dialog[] dlgHolder = new Dialog[1];
        Runnable[] populate = new Runnable[1];
        populate[0] = () -> {
            box.removeAllViews();
            for (SshHostStore.Snippet s : hostStore.allSnippets()) {
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(10));
                bg.setColor(LiquidGlass.INSET_CARD);
                row.setBackground(bg);

                TextView t = new TextView(activity);
                t.setText(s.title + "  [" + s.category + "]");
                t.setTextColor(LiquidGlass.INK_PRIMARY);
                LiquidGlass.applyHeadline(t, 13.5f, false);
                row.addView(t);

                TextView c = new TextView(activity);
                c.setText(s.command);
                c.setTextColor(LiquidGlass.INK_SECONDARY);
                LiquidGlass.applyMono(c, 11.5f, false);
                row.addView(c);

                row.setOnClickListener(v -> {
                    if (activeTabId > 0) {
                        String payload = s.autoEnter ? (s.command + "\r") : s.command;
                        nativeTerm.sendRaw(activeTabId, payload.getBytes(StandardCharsets.UTF_8));
                    }
                    if (dlgHolder[0] != null) dlgHolder[0].dismiss();
                });
                if (!s.builtin) {
                    row.setOnLongClickListener(v -> {
                        hostStore.deleteCustomSnippet(s.id);
                        populate[0].run();
                        return true;
                    });
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = dp(6);
                box.addView(row, lp);
            }
        };
        populate[0].run();

        dlgHolder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle("快捷命令片段（点击即发送）")
                .setView(sv)
                .setNeutral("+ 新建片段", () -> {
                    LinearLayout addBox = new LinearLayout(activity);
                    addBox.setOrientation(LinearLayout.VERTICAL);
                    EditText tEt = new EditText(activity);
                    tEt.setHint("标题");
                    tEt.setTextColor(LiquidGlass.INK_PRIMARY);
                    EditText cEt = new EditText(activity);
                    cEt.setHint("命令内容");
                    cEt.setTextColor(LiquidGlass.INK_PRIMARY);
                    addBox.addView(tEt);
                    addBox.addView(cEt);
                    new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                            .setTitle("新增命令片段")
                            .setView(addBox)
                            .setNegative("取消", null)
                            .setPositive("保存", () -> {
                                String tt = tEt.getText().toString().trim();
                                String cc = cEt.getText().toString().trim();
                                if (!tt.isEmpty() && !cc.isEmpty()) hostStore.addCustomSnippet(tt, cc, true);
                            }).show();
                })
                .setPositive("关闭", null)
                .show();
    }

    // -------------------------------------------------------------------------
    // P2P Persistent Sessions & New Tab Picker Dialogs
    // -------------------------------------------------------------------------
    private void openP2pSessionsDialog() {
        nativeTerm.requestP2pList();
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        Dialog[] holder = new Dialog[1];

        LinearLayout topActions = new LinearLayout(activity);
        topActions.setOrientation(LinearLayout.HORIZONTAL);
        TextView newBtn = LiquidGlass.primaryButton(activity, "+ 新建持久化终端", true, () -> {
            if (holder[0] != null) holder[0].dismiss();
            openP2pTerminal(hostCallbacks != null ? hostCallbacks.getRemoteDeviceName() : "P2P 终端");
        });
        LinearLayout.LayoutParams newLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        topActions.addView(newBtn, newLp);

        LinearLayout listContainer = new LinearLayout(activity);
        listContainer.setOrientation(LinearLayout.VERTICAL);

        Runnable[] rebuild = new Runnable[1];
        TextView refreshBtn = LiquidGlass.secondaryButton(activity, "刷新", true, () -> {
            nativeTerm.requestP2pList();
            main.postDelayed(() -> { if (rebuild[0] != null) rebuild[0].run(); }, 250);
        });
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(dp(64), dp(38));
        refLp.leftMargin = dp(8);
        topActions.addView(refreshBtn, refLp);
        box.addView(topActions, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(-1, -2);
        listLp.topMargin = dp(8);
        box.addView(listContainer, listLp);

        rebuild[0] = () -> {
            listContainer.removeAllViews();
            try {
                JSONArray tabsArr = new JSONArray(nativeTerm.tabsJson());
                java.util.HashSet<Integer> attachedNums = new java.util.HashSet<>();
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
                            "清理未打开的后台会话 (" + dc + ")", true, () -> {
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
                                toast("已清理 " + dc + " 个后台持久化会话");
                                rebuild[0].run();
                            });
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(36));
                    clp.bottomMargin = dp(8);
                    listContainer.addView(cleanBtn, clp);
                }
                if (arr.length() == 0) {
                    TextView empty = new TextView(activity);
                    empty.setText("暂无可恢复的远端持久化会话");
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
                    String stateLabel = "running".equals(s.optString("state")) ? "运行中" : "已退出";
                    boolean isAttached = attachedNums.contains(termNum);

                    LinearLayout row = new LinearLayout(activity);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);

                    TextView attachBtn = LiquidGlass.secondaryButton(activity,
                            title + (isAttached ? " [已打开]" : "") + " · " + stateLabel
                                    + " (" + s.optInt("cols") + "×" + s.optInt("rows") + ")",
                            true, () -> {
                                int tid = nativeTerm.attachP2p(termId, termNum, title, 0, lastCols, lastRows);
                                if (tid > 0) {
                                    activeTabId = tid;
                                    refreshTabsUi();
                                    if (canvasView != null) canvasView.refreshGrid();
                                }
                                if (holder[0] != null) holder[0].dismiss();
                            });
                    row.addView(attachBtn, new LinearLayout.LayoutParams(0, dp(40), 1f));

                    TextView delBtn = LiquidGlass.destructiveButton(activity, "删除", true, () -> {
                        nativeTerm.terminateP2pSession(termNum);
                        refreshTabsUi();
                        if (canvasView != null) canvasView.refreshGrid();
                        toast("已终止并删除远端会话 " + title);
                        rebuild[0].run();
                    });
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(58), dp(40));
                    dlp.leftMargin = dp(6);
                    row.addView(delBtn, dlp);

                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                    rlp.topMargin = dp(6);
                    listContainer.addView(row, rlp);
                }
            } catch (Exception ignored) {}
        };
        rebuild[0].run();
        main.postDelayed(() -> { if (rebuild[0] != null && holder[0] != null && holder[0].isShowing()) rebuild[0].run(); }, 350);

        holder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.ACTIVE_EMERALD)
                .setTitle("远端 P2P 持久化会话")
                .setView(box)
                .setPositive("关闭", null)
                .show();
        if (holder[0] != null) {
            holder[0].setOnDismissListener(d -> {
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

        if (hostCallbacks != null && hostCallbacks.isP2pAvailable()) {
            TextView p2pBtn = LiquidGlass.primaryButton(activity,
                    "+ 新建免 SSH P2P 终端 (" + hostCallbacks.getRemoteDeviceName() + ")", true, () -> {
                        if (holder[0] != null) holder[0].dismiss();
                        openP2pTerminal(hostCallbacks.getRemoteDeviceName());
                    });
            box.addView(p2pBtn, new LinearLayout.LayoutParams(-1, dp(40)));
        }

        TextView addSshBtn = LiquidGlass.secondaryButton(activity, "+ 新建 SSH 主机配置", true, () -> {
            if (holder[0] != null) holder[0].dismiss();
            new SshHostEditorDialog(activity, null, "", "", record -> openSshHost(record)).show();
        });
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-1, dp(38));
        aLp.topMargin = dp(8);
        box.addView(addSshBtn, aLp);

        for (SshHostStore.HostRecord h : hostStore.standaloneHosts()) {
            TextView row = LiquidGlass.secondaryButton(activity, h.displayName() + " · " + h.endpointSummary(), true, () -> {
                if (holder[0] != null) holder[0].dismiss();
                openSshHost(h);
            });
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, dp(38));
            hLp.topMargin = dp(6);
            box.addView(row, hLp);
        }

        holder[0] = new LiquidGlass.GlassDialog(activity, LiquidGlass.AuroraPreset.BRAND_BLUE)
                .setTitle("新建终端标签")
                .setView(sv)
                .setPositive("关闭", null)
                .show();
    }

    private TextView roundIconBtn(String text, int color, Runnable onClick) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(15f);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x1AFFFFFF);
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
        tv.setPadding(dp(8), 0, dp(8), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(LiquidGlass.withAlpha(accent, 0.16f));
        bg.setStroke(Math.max(1, dp(0.6f)), LiquidGlass.withAlpha(accent, 0.4f));
        tv.setBackground(bg);
        tv.setMinimumHeight(dp(28));
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private LinearLayout.LayoutParams marginStart(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(28));
        lp.setMarginStart(px);
        return lp;
    }

    private LinearLayout.LayoutParams marginEnd(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(34));
        lp.setMarginEnd(px);
        return lp;
    }
}
