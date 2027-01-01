package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * M5 Layer 4 + Layer 7 Keyboard & Shortcut System:
 * - 3-Tab Panel: 输入法 (System IME InputConnection bridge) | 快捷键 (9/5-col grid) | 电脑键盘 (2-page docked + D5 floating JSON).
 * - Full-Screen #FF28282F Shortcut Editor Modal (1-4 ordered keys, alias, physical key capture, rotation-safe draft).
 * - Combo Mode sticky modifiers + D5 Persistent Modifier Lock (double-tap or 48dp swipe-up).
 */
@SuppressLint("ViewConstructor")
final class UuKeyboardAndShortcutViews extends FrameLayout {

    static final int TAB_IME = 0;
    static final int TAB_SHORTCUTS = 1;
    static final int TAB_PC_KEYBOARD = 2;

    interface Callbacks {
        void onKeyboardOcclusionChanged(int keyboardTopPx);
        void onPanelVisibilityChanged(boolean visible);
        default void onModalStateChanged(boolean open) {}
        default boolean onPreImeKeyEvent(KeyEvent event) { return false; }
        void onToast(String message);
    }

    private final NativeSession session;
    private final UuNativeEngine engine;
    private final UuPrefs prefs;
    private final Callbacks callbacks;

    private final RemoteKeyboardInput imeProxyEdit;
    private TextView imeStatusLabel;
    private final LinearLayout dockedPanel;
    private final FrameLayout tabBodyHost;
    private final FrameLayout floatingKbCard;
    private final FrameLayout modalEditorHost;

    private int activeTab = TAB_SHORTCUTS;
    private boolean panelVisible = false;
    private boolean isLandscape;
    private String hostPlatform = "windows";
    private int systemImeHeightPx = 0;
    private boolean systemImeVisible = false;
    private boolean imeAnimating = false;
    private long lastSummonImeMs = 0L;
    private final Runnable pendingImeFallbackPublish = this::publishOcclusionTop;

    // Shortcut Grid & Editor Draft State (preserved across rotation)
    private boolean shortcutEditMode = false;
    private boolean shortcutEditorModalOpen = false;
    private int editingShortcutIndex = -1;
    private final List<String> draftShortcutKeys = new ArrayList<>();
    private String draftShortcutAlias = "";
    private int portraitPickerPage = 0;

    // Built-in PC Keyboard State
    private int legacyPcPage = 0; // 0 = Page 1, 1 = Page 2
    private String floatingLayerKey = "main"; // main, symbol, fn
    private String floatingLandscapePad = "main"; // main, control, number
    private String cachedCatalogPlatform = null;
    private JSONObject cachedCatalogJson = null;
    private float floatingOffsetX = Float.NaN;
    private float floatingOffsetY = Float.NaN;
    private final long[] modLastTapTime = new long[4];

    private JSONObject getCachedStaticCatalog() {
        if (cachedCatalogJson != null && hostPlatform.equals(cachedCatalogPlatform)) {
            return cachedCatalogJson;
        }
        cachedCatalogPlatform = hostPlatform;
        cachedCatalogJson = UuNativeEngine.getStaticCatalog(hostPlatform);
        return cachedCatalogJson;
    }

    UuKeyboardAndShortcutViews(Context context, NativeSession session, UuNativeEngine engine,
                               UuPrefs prefs, Callbacks callbacks) {
        super(context);
        this.session = session;
        this.engine = engine;
        this.prefs = prefs;
        this.callbacks = callbacks;
        this.isLandscape = context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        setClipChildren(false);

        // 1x1 invisible RemoteKeyboardInput for System Soft IME (Tab 1) — full grapheme diffing & non-restarting Editable buffer
        imeProxyEdit = new RemoteKeyboardInput(context, new RemoteKeyboardInput.Sender() {
            @Override
            public boolean edit(int deletions, String text) {
                if (session.textEdit(deletions, text)) return true;
                callbacks.onToast(L10n.tr("被控端暂不支持直接输入该字符"));
                return false;
            }
            @Override
            public boolean multilineText(int deletions, String text) {
                if (session.textEditMultiline(deletions, text, hostPlatform)) return true;
                callbacks.onToast(L10n.tr("被控端暂不支持直接输入该多行文本"));
                return false;
            }
            @Override
            public void key(int code) {
                session.chord(code, new int[0], true);
            }
        });
        imeProxyEdit.setPreImeListener(callbacks::onPreImeKeyEvent);
        imeProxyEdit.setComposingListener(preview -> {
            if (imeStatusLabel != null && panelVisible && activeTab == TAB_IME) {
                imeStatusLabel.setText(preview == null || preview.isEmpty()
                        ? L10n.tr("系统输入法已就绪，输入文字将直接发送至被控电脑")
                        : (L10n.tr("正在组词：") + preview));
            }
        });
        LayoutParams imeLp = new LayoutParams(UuTheme.dp(context, 1), UuTheme.dp(context, 1), Gravity.BOTTOM | Gravity.LEFT);
        imeProxyEdit.setAlpha(0f);
        addView(imeProxyEdit, imeLp);

        // Docked 3-Tab Bottom Panel (Layer 4 - Liquid Glass Dock)
        dockedPanel = new LinearLayout(context);
        dockedPanel.setOrientation(LinearLayout.VERTICAL);
        dockedPanel.setBackground(LiquidGlass.glassShell(context, LiquidGlass.R_2XL, 0.90f, 0.80f, LiquidGlass.ACCENT_BLUE));
        dockedPanel.setClipToOutline(true);
        dockedPanel.setElevation(UuTheme.dpF(context, 7));
        dockedPanel.setClickable(true);
        dockedPanel.setVisibility(GONE);

        tabBodyHost = new FrameLayout(context);
        addView(dockedPanel, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // D5 Floating Proportional JSON PC Keyboard Card (Layer 4 floating)
        floatingKbCard = new FrameLayout(context);
        floatingKbCard.setBackground(LiquidGlass.drawerGlass(context, LiquidGlass.R_2XL));
        floatingKbCard.setClipToOutline(true);
        floatingKbCard.setElevation(UuTheme.dpF(context, 8));
        floatingKbCard.setClickable(true);
        floatingKbCard.setVisibility(GONE);
        addView(floatingKbCard, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT));

        // Full-Screen Dark Micro-Aurora Shortcut Editor Modal (Layer 7)
        modalEditorHost = new FrameLayout(context);
        modalEditorHost.setBackground(LiquidGlass.darkAuroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));
        modalEditorHost.setElevation(UuTheme.dpF(context, 20));
        modalEditorHost.setClickable(true);
        modalEditorHost.setVisibility(GONE);
        addView(modalEditorHost, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    boolean isPanelVisible() {
        return panelVisible;
    }

    boolean isFloatingPcKeyboardShowing() {
        return panelVisible && activeTab == TAB_PC_KEYBOARD && prefs.floatingPcKeyboard();
    }

    boolean isModalEditorOpen() {
        return shortcutEditorModalOpen;
    }

    boolean isImeProxyFocused() {
        return panelVisible && activeTab == TAB_IME && imeProxyEdit.hasFocus();
    }

    boolean prepareRemoteKeyForImeProxy() {
        return imeProxyEdit.prepareRemoteKey();
    }

    void setHostPlatform(String platform) {
        this.hostPlatform = platform == null || platform.isEmpty() ? "windows" : platform;
        if (panelVisible) renderActivePanel();
        if (shortcutEditorModalOpen) renderShortcutEditorModal();
    }

    void setImeAnimating(boolean animating) {
        if (this.imeAnimating == animating) return;
        this.imeAnimating = animating;
        if (!animating && panelVisible) {
            post(this::publishOcclusionTop);
        }
    }

    void onSystemImeAnimationProgress(int imeBottomPx) {
        if (!panelVisible || activeTab != TAB_IME) return;
        LayoutParams lp = (LayoutParams) dockedPanel.getLayoutParams();
        int targetBottom = Math.max(Math.max(0, imeBottomPx), safeB);
        if (lp != null && lp.bottomMargin != targetBottom) {
            lp.bottomMargin = targetBottom;
            dockedPanel.setLayoutParams(lp);
        }
    }

    void onSystemImeInsetsChanged(int imeHeightPx, boolean imeVisible) {
        int nextH = imeVisible ? Math.max(0, imeHeightPx) : 0;
        boolean wasVisible = this.systemImeVisible || this.systemImeHeightPx > 0;
        boolean nowVisible = imeVisible || nextH > 0;
        this.systemImeHeightPx = nextH;
        this.systemImeVisible = nowVisible;
        if (panelVisible) {
            if (activeTab == TAB_IME && wasVisible && !nowVisible) {
                if (android.os.SystemClock.uptimeMillis() - lastSummonImeMs > 450L) {
                    // User dismissed the system IME (Back gesture or IME hide key):
                    // close the IME panel cleanly instead of re-summoning the keyboard.
                    hidePanel();
                    return;
                }
            }
            if (activeTab == TAB_IME && !wasVisible && nowVisible) {
                removeCallbacks(pendingImeFallbackPublish);
                renderActivePanel();
                return;
            }
            LayoutParams lp = (LayoutParams) dockedPanel.getLayoutParams();
            int targetBottom = (activeTab == TAB_IME)
                    ? Math.max(this.systemImeHeightPx, safeB)
                    : Math.max(UuTheme.dp(getContext(), 4), safeB);
            if (lp.bottomMargin != targetBottom) {
                lp.bottomMargin = targetBottom;
                dockedPanel.setLayoutParams(lp);
            }
            if (!imeAnimating) {
                post(this::publishOcclusionTop);
            }
        }
    }

    private int safeL = 0, safeT = 0, safeR = 0, safeB = 0;

    void setSafeInsets(int left, int top, int right, int bottom) {
        if (safeL == left && safeT == top && safeR == right && safeB == bottom) return;
        safeL = left;
        safeT = top;
        safeR = right;
        safeB = bottom;
        if (panelVisible) renderActivePanel();
        if (shortcutEditorModalOpen) renderShortcutEditorModal();
    }

    void onOrientationChanged(boolean landscape) {
        if (this.isLandscape == landscape) return;
        this.isLandscape = landscape;
        floatingOffsetX = Float.NaN;
        floatingOffsetY = Float.NaN;
        if (panelVisible) renderActivePanel();
        if (shortcutEditorModalOpen) renderShortcutEditorModal();
    }

    void togglePanel() {
        if (panelVisible) hidePanel();
        else showPanel(activeTab);
    }

    void showPanel(int tab) {
        if (session.isViewOnly()) return;
        this.activeTab = Math.max(0, Math.min(2, tab));
        this.panelVisible = true;
        if (this.activeTab == TAB_IME) {
            lastSummonImeMs = android.os.SystemClock.uptimeMillis();
        }
        renderActivePanel();
        callbacks.onPanelVisibilityChanged(true);
        if (this.activeTab == TAB_IME) {
            post(this::summonSystemIme);
        }
    }

    void hidePanel() {
        if (!panelVisible && !shortcutEditorModalOpen) return;
        removeCallbacks(pendingImeFallbackPublish);
        panelVisible = false;
        shortcutEditMode = false;
        systemImeVisible = false;
        systemImeHeightPx = 0;
        imeAnimating = false;
        dockedPanel.setVisibility(GONE);
        floatingKbCard.setVisibility(GONE);
        session.cancelTextFocus();
        dismissSystemIme();
        engine.setComboMode(false);
        callbacks.onKeyboardOcclusionChanged(0);
        callbacks.onPanelVisibilityChanged(false);
    }

    boolean handleBackPressed() {
        if (shortcutEditorModalOpen) {
            closeShortcutEditorModal();
            return true;
        }
        if (panelVisible) {
            if (shortcutEditMode) {
                shortcutEditMode = false;
                renderActivePanel();
                return true;
            }
            hidePanel();
            return true;
        }
        return false;
    }

    boolean capturePhysicalKeyInEditorIfOpen(KeyEvent event) {
        if (!shortcutEditorModalOpen) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                closeShortcutEditorModal();
                return true;
            }
            // Allow typing into the alias EditText if focused
            View focus = findFocus();
            if (focus instanceof EditText && focus != imeProxyEdit) {
                return false;
            }
            String uiName = engine.androidKeyCodeToUiName(event.getKeyCode());
            if (uiName != null && !uiName.isEmpty()) {
                toggleDraftShortcutKey(uiName);
                return true;
            }
        }
        return shortcutEditorModalOpen && !(findFocus() instanceof EditText);
    }

    private void publishOcclusionTop() {
        if (!panelVisible) {
            callbacks.onKeyboardOcclusionChanged(0);
            return;
        }
        int h = getHeight();
        if (h <= 0) return;
        if (activeTab == TAB_PC_KEYBOARD && prefs.floatingPcKeyboard()) {
            callbacks.onKeyboardOcclusionChanged(0);
            return;
        }
        if (activeTab == TAB_IME) {
            if (imeAnimating) {
                // Defer viewport relocation until the IME transition settles.
                return;
            }
            if (!systemImeVisible && systemImeHeightPx <= 0) {
                long elapsed = android.os.SystemClock.uptimeMillis() - lastSummonImeMs;
                if (elapsed < 650L) {
                    // Avoid lifting twice (pre-IME hint bar -> settled IME height).
                    removeCallbacks(pendingImeFallbackPublish);
                    postDelayed(pendingImeFallbackPublish, 680L - elapsed);
                    return;
                }
            }
            if (systemImeHeightPx > 0) {
                // Use the collapsed header height deterministically instead of a stale
                // pre-collapse dockedPanel.getTop() value.
                int panelH = (dockedPanel.getChildCount() <= 1 && dockedPanel.getHeight() > 0)
                        ? dockedPanel.getHeight()
                        : UuTheme.dp(getContext(), 48);
                int topPx = Math.max(0, h - Math.max(systemImeHeightPx, safeB) - panelH);
                callbacks.onKeyboardOcclusionChanged(topPx);
                return;
            }
        }
        int topPx = dockedPanel.getTop();
        callbacks.onKeyboardOcclusionChanged(Math.max(0, topPx));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        boolean nextLand = w >= h;
        if (nextLand != isLandscape) {
            onOrientationChanged(nextLand);
        } else if (panelVisible) {
            post(this::publishOcclusionTop);
        }
    }

    // =========================================================================
    // Panel & 3-Tab Header Renderer
    // =========================================================================
    void refreshPresentation() {
        if (panelVisible) renderActivePanel();
    }

    private void renderActivePanel() {
        Context ctx = getContext();
        boolean useFloatingPc = (activeTab == TAB_PC_KEYBOARD && prefs.floatingPcKeyboard());

        if (activeTab != TAB_IME) {
            dismissSystemIme();
        }

        if (useFloatingPc) {
            dockedPanel.setVisibility(GONE);
            floatingKbCard.setVisibility(VISIBLE);
            renderFloatingPcKeyboard(ctx);
            callbacks.onKeyboardOcclusionChanged(0);
            return;
        }

        floatingKbCard.setVisibility(GONE);
        dockedPanel.setVisibility(VISIBLE);
        dockedPanel.removeAllViews();

        LayoutParams dLp = (LayoutParams) dockedPanel.getLayoutParams();
        int baseH = UuTheme.dp(ctx, isLandscape ? 14 : 8);
        dLp.leftMargin = Math.max(baseH, safeL + UuTheme.dp(ctx, 4));
        dLp.rightMargin = Math.max(baseH, safeR + UuTheme.dp(ctx, 4));
        dLp.bottomMargin = (activeTab == TAB_IME)
                ? Math.max(systemImeHeightPx, safeB)
                : Math.max(UuTheme.dp(ctx, 4), safeB);
        dockedPanel.setLayoutParams(dLp);

        // Top 3-Tab Header
        dockedPanel.addView(buildThreeTabHeader(ctx));

        boolean imeDockedAboveSoftKb = (activeTab == TAB_IME && (systemImeVisible || systemImeHeightPx > 0));
        if (!imeDockedAboveSoftKb) {
            dockedPanel.addView(UuTheme.divider(ctx, true));
            tabBodyHost.removeAllViews();
            switch (activeTab) {
                case TAB_IME -> buildImeTabBody(ctx, tabBodyHost);
                case TAB_SHORTCUTS -> buildShortcutsTabBody(ctx, tabBodyHost);
                case TAB_PC_KEYBOARD -> buildDockedLegacyPcKeyboardBody(ctx, tabBodyHost);
            }
            if (tabBodyHost.getParent() instanceof ViewGroup prevParent) {
                prevParent.removeView(tabBodyHost);
            }
            dockedPanel.addView(tabBodyHost, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        post(this::publishOcclusionTop);
    }

    private View buildThreeTabHeader(Context ctx) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int padH = UuTheme.dp(ctx, 10);
        bar.setPadding(padH, UuTheme.dp(ctx, 6), padH, UuTheme.dp(ctx, 6));

        String[] titles = {L10n.tr("输入法"), L10n.tr("快捷键"), L10n.tr("电脑键盘")};
        LinearLayout tabsWrap = new LinearLayout(ctx);
        tabsWrap.setOrientation(LinearLayout.HORIZONTAL);
        int p = UuTheme.dp(ctx, 2);
        tabsWrap.setPadding(p, p, p, p);
        tabsWrap.setBackground(UuTheme.roundRect(0x47000000, UuTheme.dpF(ctx, LiquidGlass.R_SM),
                Math.max(1, UuTheme.dp(ctx, 0.5f)), 0x14FFFFFF));

        for (int i = 0; i < 3; i++) {
            final int tabIdx = i;
            boolean sel = (activeTab == i);
            TextView tab = UuTheme.label(ctx, titles[i], 12.5f,
                    sel ? UuTheme.TEXT_PRIMARY_DARK : UuTheme.TEXT_SECONDARY_DARK, sel);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 6));
            if (sel) {
                tab.setBackground(LiquidGlass.accentGlassButtonDrawable(ctx, 0xFF5C94FA, LiquidGlass.R_XS));
            }
            tab.setOnClickListener(v -> {
                if (activeTab != tabIdx) {
                    shortcutEditMode = false;
                    activeTab = tabIdx;
                    if (activeTab == TAB_IME) {
                        lastSummonImeMs = android.os.SystemClock.uptimeMillis();
                    }
                    renderActivePanel();
                    callbacks.onPanelVisibilityChanged(panelVisible);
                    if (activeTab == TAB_IME) {
                        post(this::summonSystemIme);
                    }
                }
            });
            tabsWrap.addView(tab);
        }
        bar.addView(tabsWrap);

        View spacer = new View(ctx);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        // Contextual Right Action Buttons (always-dark docked glass panel -> darkPillButton)
        if (activeTab == TAB_SHORTCUTS) {
            if (shortcutEditMode) {
                TextView resetBtn = UuTheme.darkPillButton(ctx, L10n.tr("恢复默认"), false, () -> {
                    prefs.resetShortcuts(hostPlatform);
                    callbacks.onToast(L10n.tr("已恢复默认快捷键"));
                    renderActivePanel();
                });
                bar.addView(resetBtn);

                TextView doneBtn = UuTheme.darkPillButton(ctx, L10n.tr("完成"), true, () -> {
                    shortcutEditMode = false;
                    renderActivePanel();
                });
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dLp.leftMargin = UuTheme.dp(ctx, 6);
                bar.addView(doneBtn, dLp);
            } else {
                bar.addView(UuTheme.darkPillButton(ctx, L10n.tr("编辑"), false, () -> {
                    shortcutEditMode = true;
                    renderActivePanel();
                }));
            }
        } else if (activeTab == TAB_PC_KEYBOARD) {
            TextView floatBtn = UuTheme.darkPillButton(ctx, L10n.tr("悬浮键盘"), false, () -> {
                prefs.setFloatingPcKeyboard(true);
                engine.setEnhancements(prefs.longPressRightClick(), true,
                        prefs.persistentModifierLock(), prefs.virtualMouseFollowsPointer(),
                        prefs.adaptiveAntiOcclusion());
                renderActivePanel();
                callbacks.onPanelVisibilityChanged(panelVisible);
            });
            bar.addView(floatBtn);
        }

        ImageView closeBtn = UuTheme.iconView(ctx, R.drawable.uu_ic_chevron_down, Color.WHITE, 22);
        int cp = UuTheme.dp(ctx, 4);
        closeBtn.setPadding(cp, cp, cp, cp);
        closeBtn.setOnClickListener(v -> hidePanel());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 30), UuTheme.dp(ctx, 30));
        cLp.leftMargin = UuTheme.dp(ctx, 8);
        bar.addView(closeBtn, cLp);

        return bar;
    }

    // =========================================================================
    // Tab 1: System Soft IME InputConnection Bridge (backed by RemoteKeyboardInput)
    // =========================================================================
    private void summonSystemIme() {
        if (!panelVisible || activeTab != TAB_IME || session.isViewOnly()) return;
        lastSummonImeMs = android.os.SystemClock.uptimeMillis();
        imeProxyEdit.start();
        InputMethodManager imm = getContext().getSystemService(InputMethodManager.class);
        if (imm != null) {
            imm.showSoftInput(imeProxyEdit, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void dismissSystemIme() {
        imeProxyEdit.stop();
        clearFocus();
        InputMethodManager imm = getContext().getSystemService(InputMethodManager.class);
        android.os.IBinder token = getWindowToken() != null ? getWindowToken() : imeProxyEdit.getWindowToken();
        if (imm != null && token != null) {
            imm.hideSoftInputFromWindow(token, 0);
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController ic = getWindowInsetsController();
            if (ic != null) {
                ic.hide(android.view.WindowInsets.Type.ime());
            }
        }
    }

    private void buildImeTabBody(Context ctx, FrameLayout host) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int p = UuTheme.dp(ctx, 10);
        row.setPadding(p, UuTheme.dp(ctx, 8), p, UuTheme.dp(ctx, 8));

        String preview = imeProxyEdit.composingPreview();
        String hint = preview.isEmpty()
                ? L10n.tr("系统输入法已就绪，输入文字将直接发送至被控电脑")
                : (L10n.tr("正在组词：") + preview);
        imeStatusLabel = UuTheme.label(ctx, hint, 12.5f, UuTheme.TEXT_SECONDARY_DARK, false);
        row.addView(imeStatusLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView popBtn = UuTheme.darkPillButton(ctx, L10n.tr("弹出键盘"), true, this::summonSystemIme);
        row.addView(popBtn);
        host.addView(row);
    }

    // =========================================================================
    // Tab 2: 9-Column (Landscape) / 5-Column (Portrait) Shortcut Grid
    // =========================================================================
    private void buildShortcutsTabBody(Context ctx, FrameLayout host) {
        int cols = isLandscape ? 9 : 5;
        int maxHeight = UuTheme.dp(ctx, isLandscape ? 168 : 228);

        ScrollView scroll = new ScrollView(ctx);
        GridLayout grid = new GridLayout(ctx);
        grid.setColumnCount(cols);
        int pad = UuTheme.dp(ctx, 8);
        grid.setPadding(pad, pad, pad, pad);

        JSONArray shortcuts = prefs.loadShortcuts(hostPlatform);

        // Leading cell: "编辑" (normal mode) or dashed "＋ / 添加" (edit mode) matching UU parity
        if (shortcutEditMode) {
            LinearLayout addCap = new LinearLayout(ctx);
            addCap.setOrientation(LinearLayout.VERTICAL);
            addCap.setGravity(Gravity.CENTER);
            addCap.setBackground(UuTheme.dashedRoundRect(ctx, 0x1A5C94FA, 8, UuTheme.SELECTED_BORDER_BLUE));
            TextView plusTv = UuTheme.label(ctx, "＋", 15f, UuTheme.SELECTED_BORDER_BLUE, true);
            plusTv.setGravity(Gravity.CENTER);
            TextView addTv = UuTheme.label(ctx, L10n.tr("添加"), 10.5f, UuTheme.SELECTED_BORDER_BLUE, true);
            addTv.setGravity(Gravity.CENTER);
            addCap.addView(plusTv);
            addCap.addView(addTv);
            addCap.setOnClickListener(v -> openShortcutEditorModal(-1, "", ""));
            grid.addView(addCap, makeGridCellParams(ctx));
        } else {
            LinearLayout editCap = new LinearLayout(ctx);
            editCap.setOrientation(LinearLayout.VERTICAL);
            editCap.setGravity(Gravity.CENTER);
            editCap.setBackground(UuTheme.rippleRoundRect(ctx, 0x1A5C94FA, 8,
                    Math.max(1, UuTheme.dp(ctx, 0.8f)), 0x335C94FA));
            editCap.addView(UuTheme.iconView(ctx, R.drawable.uu_ic_edit, UuTheme.SELECTED_BORDER_BLUE, 15));
            TextView editTv = UuTheme.label(ctx, L10n.tr("编辑"), 10.5f, UuTheme.SELECTED_BORDER_BLUE, true);
            editTv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            etLp.topMargin = UuTheme.dp(ctx, 2);
            editCap.addView(editTv, etLp);
            editCap.setOnClickListener(v -> {
                shortcutEditMode = true;
                renderActivePanel();
            });
            grid.addView(editCap, makeGridCellParams(ctx));
        }

        for (int i = 0; i < shortcuts.length(); i++) {
            final int index = i;
            JSONObject item = shortcuts.optJSONObject(i);
            if (item == null) continue;
            final String keyName = item.optString("keyName", "");
            final String alias = item.optString("keyAlias", "");
            final String formatted = UuNativeEngine.formatChord(keyName, hostPlatform);

            FrameLayout cellWrap = new FrameLayout(ctx);
            LinearLayout cap = new LinearLayout(ctx);
            cap.setOrientation(LinearLayout.VERTICAL);
            cap.setGravity(Gravity.CENTER);
            cap.setPadding(UuTheme.dp(ctx, 4), UuTheme.dp(ctx, 5), UuTheme.dp(ctx, 4), UuTheme.dp(ctx, 5));
            cap.setBackground(UuTheme.rippleRoundRect(ctx, UuTheme.KEYCAP_BG, 8,
                    shortcutEditMode ? Math.max(1, UuTheme.dp(ctx, 1)) : 0,
                    shortcutEditMode ? UuTheme.DIVIDER_DARK : 0));

            // UU parity: top line = key chord (e.g. Ctrl+C), bottom line = alias (e.g. 复制)
            TextView mainTv = UuTheme.label(ctx, formatted.isEmpty() ? alias : formatted, 11.5f, Color.WHITE, true);
            LiquidGlass.applyMono(mainTv, 11.5f, true);
            mainTv.setMaxLines(1);
            mainTv.setGravity(Gravity.CENTER);
            cap.addView(mainTv);

            if (!alias.isEmpty() && !alias.equalsIgnoreCase(formatted)) {
                TextView subTv = UuTheme.label(ctx, alias, 10f, UuTheme.TEXT_SECONDARY_DARK, false);
                subTv.setMaxLines(1);
                subTv.setGravity(Gravity.CENTER);
                cap.addView(subTv);
            }

            cap.setOnClickListener(v -> {
                if (shortcutEditMode) {
                    openShortcutEditorModal(index, keyName, alias);
                } else {
                    engine.executeShortcut(keyName);
                }
            });
            cellWrap.addView(cap, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            if (shortcutEditMode) {
                TextView delBadge = UuTheme.label(ctx, "−", 12, Color.WHITE, true);
                delBadge.setGravity(Gravity.CENTER);
                delBadge.setBackground(UuTheme.circle(UuTheme.DANGER_RED, 0, 0));
                int bSize = UuTheme.dp(ctx, 18);
                LayoutParams bLp = new LayoutParams(bSize, bSize, Gravity.TOP | Gravity.RIGHT);
                delBadge.setOnClickListener(v -> deleteShortcutAt(index));
                cellWrap.addView(delBadge, bLp);
            }

            grid.addView(cellWrap, makeGridCellParams(ctx));
        }

        scroll.addView(grid, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        host.addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, maxHeight));
    }

    private GridLayout.LayoutParams makeGridCellParams(Context ctx) {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.height = UuTheme.dp(ctx, 46);
        int m = UuTheme.dp(ctx, 3);
        lp.setMargins(m, m, m, m);
        return lp;
    }

    private void deleteShortcutAt(int index) {
        JSONArray current = prefs.loadShortcuts(hostPlatform);
        JSONArray updated = new JSONArray();
        for (int i = 0; i < current.length(); i++) {
            if (i != index) updated.put(current.optJSONObject(i));
        }
        recomputeLevelsAndSave(updated);
        renderActivePanel();
    }

    private void recomputeLevelsAndSave(JSONArray arr) {
        int total = arr.length();
        for (int i = 0; i < total; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) {
                try {
                    o.put("level", total - i);
                } catch (Exception ignored) {
                }
            }
        }
        prefs.saveShortcuts(hostPlatform, arr);
    }

    // =========================================================================
    // Full-Screen #FF28282F Shortcut Editor Modal (Report 27 §6.2)
    // =========================================================================
    private void openShortcutEditorModal(int index, String keyName, String alias) {
        this.editingShortcutIndex = index;
        this.draftShortcutKeys.clear();
        if (keyName != null && !keyName.isEmpty()) {
            // Tokenize canonical chord preserving order
            for (String tok : splitCanonicalTokens(keyName)) {
                if (!draftShortcutKeys.contains(tok) && draftShortcutKeys.size() < 4) {
                    draftShortcutKeys.add(tok);
                }
            }
        }
        this.draftShortcutAlias = alias == null ? "" : alias;
        this.portraitPickerPage = 0;
        this.shortcutEditorModalOpen = true;
        modalEditorHost.setVisibility(VISIBLE);
        renderShortcutEditorModal();
        callbacks.onModalStateChanged(true);
    }

    private void closeShortcutEditorModal() {
        shortcutEditorModalOpen = false;
        modalEditorHost.removeAllViews();
        modalEditorHost.setVisibility(GONE);
        callbacks.onModalStateChanged(false);
    }

    private List<String> splitCanonicalTokens(String chord) {
        List<String> out = new ArrayList<>();
        if (chord == null || chord.isEmpty()) return out;
        // Handle '+' literal token safely
        int pos = 0;
        while (pos < chord.length()) {
            int plus = chord.indexOf('+', pos);
            if (plus == -1) {
                out.add(chord.substring(pos));
                break;
            }
            if (plus == pos) {
                out.add("+");
                pos += 2;
            } else {
                out.add(chord.substring(pos, plus));
                pos = plus + 1;
            }
        }
        return out;
    }

    private void toggleDraftShortcutKey(String canonicalKey) {
        if (draftShortcutKeys.contains(canonicalKey)) {
            draftShortcutKeys.remove(canonicalKey);
        } else {
            if (draftShortcutKeys.size() >= 4) {
                callbacks.onToast(L10n.tr("组合快捷键最多支持 4 个按键"));
                return;
            }
            draftShortcutKeys.add(canonicalKey);
        }
        renderShortcutEditorModal();
    }

    private void saveDraftShortcut() {
        if (draftShortcutKeys.isEmpty()) {
            callbacks.onToast(L10n.tr("请至少选择 1 个按键"));
            return;
        }
        String trimmedAlias = draftShortcutAlias == null ? "" : draftShortcutAlias.trim();
        if (trimmedAlias.isEmpty()) {
            callbacks.onToast(L10n.tr("请输入快捷键别名"));
            return;
        }
        String joined = String.join("+", draftShortcutKeys);
        JSONArray existing = prefs.loadShortcuts(hostPlatform);
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject item = existing.optJSONObject(i);
            if (item != null) list.add(item);
        }
        try {
            JSONObject entry = new JSONObject();
            entry.put("keyName", joined);
            entry.put("keyAlias", trimmedAlias);

            if (editingShortcutIndex >= 0 && editingShortcutIndex < list.size()) {
                list.set(editingShortcutIndex, entry);
                for (int i = list.size() - 1; i >= 0; i--) {
                    if (i != editingShortcutIndex && joined.equals(list.get(i).optString("keyName"))) {
                        list.remove(i);
                    }
                }
            } else {
                list.removeIf(o -> joined.equals(o.optString("keyName")));
                list.add(0, entry);
            }
            JSONArray out = new JSONArray();
            for (JSONObject o : list) out.put(o);
            recomputeLevelsAndSave(out);
            closeShortcutEditorModal();
            renderActivePanel();
            callbacks.onToast(L10n.tr("快捷键已保存"));
        } catch (Exception ignored) {
        }
    }

    private void renderShortcutEditorModal() {
        Context ctx = getContext();
        modalEditorHost.removeAllViews();

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(
                Math.max(UuTheme.dp(ctx, 14), safeL + UuTheme.dp(ctx, 6)),
                Math.max(UuTheme.dp(ctx, 10), safeT + UuTheme.dp(ctx, 4)),
                Math.max(UuTheme.dp(ctx, 14), safeR + UuTheme.dp(ctx, 6)),
                Math.max(UuTheme.dp(ctx, 10), safeB + UuTheme.dp(ctx, 4)));

        // Top Bar: 取消 | 按键编辑 | 保存
        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.addView(LiquidGlass.headerBackButton(ctx, L10n.tr("取消"), this::closeShortcutEditorModal));

        TextView title = UuTheme.label(ctx, L10n.tr("按键编辑"), 16, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        topBar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topBar.addView(UuTheme.darkPillButton(ctx, L10n.tr("保存"), true, this::saveDraftShortcut));
        root.addView(topBar);

        // Input Fields: Side-by-side in Landscape, Stacked in Portrait!
        LinearLayout fieldsWrap = new LinearLayout(ctx);
        fieldsWrap.setOrientation(isLandscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams fwLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fwLp.topMargin = UuTheme.dp(ctx, 10);

        // Field 1: Chord Preview + Clear
        LinearLayout chordBox = new LinearLayout(ctx);
        chordBox.setOrientation(LinearLayout.HORIZONTAL);
        chordBox.setGravity(Gravity.CENTER_VERTICAL);
        int boxPad = UuTheme.dp(ctx, 10);
        chordBox.setPadding(boxPad, UuTheme.dp(ctx, 8), boxPad, UuTheme.dp(ctx, 8));
        chordBox.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_BG, UuTheme.dpF(ctx, 8),
                Math.max(1, UuTheme.dp(ctx, 1)), UuTheme.SELECTED_BORDER_BLUE));

        String rawChord = draftShortcutKeys.isEmpty() ? "" : String.join("+", draftShortcutKeys);
        String dispChord = rawChord.isEmpty()
                ? L10n.tr("点击下方键盘选择 1–4 个按键")
                : UuNativeEngine.formatChord(rawChord, hostPlatform);
        TextView chordTv = UuTheme.label(ctx, L10n.format("快捷键：{0}", dispChord), 13,
                rawChord.isEmpty() ? UuTheme.TEXT_MUTED_DARK : Color.WHITE, !rawChord.isEmpty());
        chordBox.addView(chordTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!draftShortcutKeys.isEmpty()) {
            TextView clearBtn = UuTheme.label(ctx, L10n.tr("清空"), 12, UuTheme.SELECTED_BORDER_BLUE, true);
            clearBtn.setPadding(UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 2), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 2));
            clearBtn.setOnClickListener(v -> {
                draftShortcutKeys.clear();
                renderShortcutEditorModal();
            });
            chordBox.addView(clearBtn);
        }

        // Field 2: Alias EditText
        EditText aliasEdit = new EditText(ctx);
        aliasEdit.setHint(L10n.tr("输入别名（必填，最多12字）"));
        aliasEdit.setHintTextColor(UuTheme.TEXT_MUTED_DARK);
        aliasEdit.setTextColor(Color.WHITE);
        aliasEdit.setTextSize(13.5f);
        aliasEdit.setSingleLine(true);
        aliasEdit.setText(draftShortcutAlias);
        aliasEdit.setPadding(boxPad, UuTheme.dp(ctx, 8), boxPad, UuTheme.dp(ctx, 8));
        aliasEdit.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_BG, UuTheme.dpF(ctx, 8),
                Math.max(1, UuTheme.dp(ctx, 1)), UuTheme.DIVIDER_DARK));
        aliasEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                draftShortcutAlias = s == null ? "" : s.toString();
            }
        });

        if (isLandscape) {
            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f);
            leftLp.rightMargin = UuTheme.dp(ctx, 8);
            fieldsWrap.addView(chordBox, leftLp);
            fieldsWrap.addView(aliasEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f));
        } else {
            fieldsWrap.addView(chordBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            aLp.topMargin = UuTheme.dp(ctx, 8);
            fieldsWrap.addView(aliasEdit, aLp);
        }
        root.addView(fieldsWrap, fwLp);

        // Portrait 2-page switcher
        if (!isLandscape) {
            LinearLayout pageSwitch = new LinearLayout(ctx);
            pageSwitch.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams psLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            psLp.topMargin = UuTheme.dp(ctx, 8);
            String[] pNames = {L10n.tr("主键盘按键 (1/2)"), L10n.tr("功能与符号键 (2/2)")};
            for (int p = 0; p < 2; p++) {
                final int pageIdx = p;
                boolean sel = (portraitPickerPage == p);
                TextView tab = UuTheme.label(ctx, pNames[p], 12, Color.WHITE, sel);
                tab.setGravity(Gravity.CENTER);
                tab.setPadding(0, UuTheme.dp(ctx, 6), 0, UuTheme.dp(ctx, 6));
                tab.setBackground(UuTheme.roundRect(sel ? UuTheme.BRAND_BLUE : UuTheme.CARD_DARK_ELEVATED,
                        UuTheme.dpF(ctx, 6), 0, 0));
                tab.setOnClickListener(v -> {
                    portraitPickerPage = pageIdx;
                    renderShortcutEditorModal();
                });
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (p == 0) tLp.rightMargin = UuTheme.dp(ctx, 6);
                pageSwitch.addView(tab, tLp);
            }
            root.addView(pageSwitch, psLp);
        }

        // Key Picker Area
        ScrollView pickerScroll = new ScrollView(ctx);
        LinearLayout pickerRows = new LinearLayout(ctx);
        pickerRows.setOrientation(LinearLayout.VERTICAL);
        pickerRows.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 8));

        String[][] page1Rows = {
                {"Ctrl", "Shift", "Alt", "Win", "Esc", "Tab", "Caps Lock", "Space", "Backspace", "Enter"},
                {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"},
                {"Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"},
                {"A", "S", "D", "F", "G", "H", "J", "K", "L"},
                {"Z", "X", "C", "V", "B", "N", "M", "Up", "Down", "Left", "Right"}
        };
        String[][] page2Rows = {
                {"F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12"},
                {"Insert", "Delete", "Home", "End", "PageUp", "PageDown", "PrtSc", "ScrollLock", "Pause"},
                {"`", "-", "=", "[", "]", "\\", ";", "'", ",", ".", "/"}
        };

        if (isLandscape) {
            for (String[] r : page1Rows) pickerRows.addView(buildEditorPickerRow(ctx, r));
            for (String[] r : page2Rows) pickerRows.addView(buildEditorPickerRow(ctx, r));
        } else {
            String[][] activeRows = (portraitPickerPage == 0) ? page1Rows : page2Rows;
            for (String[] r : activeRows) pickerRows.addView(buildEditorPickerRow(ctx, r));
        }

        pickerScroll.addView(pickerRows);
        root.addView(pickerScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        modalEditorHost.addView(root, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private View buildEditorPickerRow(Context ctx, String[] keys) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 38));
        rLp.topMargin = UuTheme.dp(ctx, 4);
        row.setLayoutParams(rLp);

        for (String key : keys) {
            boolean selected = draftShortcutKeys.contains(key);
            String label = UuNativeEngine.formatChord(key, hostPlatform);
            TextView cap = UuTheme.label(ctx, label, 11f, Color.WHITE, selected);
            LiquidGlass.applyMono(cap, 11f, selected);
            cap.setGravity(Gravity.CENTER);
            cap.setMaxLines(1);
            cap.setBackground(UuTheme.roundRect(
                    selected ? UuTheme.BRAND_BLUE : UuTheme.KEYCAP_BG,
                    UuTheme.dpF(ctx, 6),
                    selected ? Math.max(1, UuTheme.dp(ctx, 1.5f)) : 0,
                    selected ? UuTheme.SELECTED_BORDER_BLUE : 0));
            cap.setOnClickListener(v -> toggleDraftShortcutKey(key));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            int m = UuTheme.dp(ctx, 2);
            cLp.setMargins(m, 0, m, 0);
            row.addView(cap, cLp);
        }
        return row;
    }

    // =========================================================================
    // Tab 3A: Docked 2-Page Legacy PC Keyboard + Persistent Modifier Bar
    // =========================================================================
    private void buildDockedLegacyPcKeyboardBody(Context ctx, FrameLayout host) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = UuTheme.dp(ctx, 6);
        col.setPadding(pad, UuTheme.dp(ctx, 4), pad, UuTheme.dp(ctx, 6));

        // Persistent Top Modifier Bar: 组合键 + Control / Shift / Alt(Opt) / Win(Cmd) + Page Switch
        col.addView(buildPersistentModifierBar(ctx, true));

        // 2-Page swipeable key rows (intercepts horizontal swipe cleanly without leaking key presses!)
        LinearLayout rowsWrap = new LinearLayout(ctx) {
            private float downX, downY;
            private boolean swiping = false;
            private final int slop = android.view.ViewConfiguration.get(ctx).getScaledTouchSlop();

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        downX = ev.getX();
                        downY = ev.getY();
                        swiping = false;
                        return false;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        if (Math.abs(dx) > slop * 1.4f && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                            swiping = true;
                            return true;
                        }
                    }
                }
                return false;
            }

            @SuppressLint("ClickableViewAccessibility")
            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_UP) {
                    float dx = ev.getX() - downX;
                    boolean wasSwiping = swiping;
                    swiping = false;
                    if (wasSwiping && Math.abs(dx) >= UuTheme.dpF(ctx, 40)) {
                        int target = dx < 0 ? 1 : 0;
                        if (target != legacyPcPage) {
                            legacyPcPage = target;
                            post(UuKeyboardAndShortcutViews.this::renderActivePanel);
                        }
                    }
                    return true;
                } else if (act == MotionEvent.ACTION_CANCEL) {
                    swiping = false;
                    return true;
                }
                return swiping || super.onTouchEvent(ev);
            }
        };
        rowsWrap.setOrientation(LinearLayout.VERTICAL);

        KeyCell[][][] pages = getLegacyKeyboardPages();
        KeyCell[][] activeRows = pages[legacyPcPage];
        for (KeyCell[] rowKeys : activeRows) {
            rowsWrap.addView(buildPcKeyRow(ctx, rowKeys));
        }

        // Horizontal swipe detector across key rows to flip Page 1 <-> Page 2
        col.addView(rowsWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Bottom 2-pill page indicator
        LinearLayout indicator = new LinearLayout(ctx);
        indicator.setOrientation(LinearLayout.HORIZONTAL);
        indicator.setGravity(Gravity.CENTER);
        indicator.setPadding(0, UuTheme.dp(ctx, 6), 0, UuTheme.dp(ctx, 2));
        for (int p = 0; p < 2; p++) {
            final int pageIdx = p;
            View pill = new View(ctx);
            boolean active = (legacyPcPage == p);
            pill.setBackground(UuTheme.roundRect(active ? UuTheme.BRAND_BLUE : 0x44FFFFFF, UuTheme.dpF(ctx, 3), 0, 0));
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    UuTheme.dp(ctx, active ? 26 : 14), UuTheme.dp(ctx, 4));
            pLp.setMargins(UuTheme.dp(ctx, 4), 0, UuTheme.dp(ctx, 4), 0);
            pill.setOnClickListener(v -> {
                legacyPcPage = pageIdx;
                renderActivePanel();
            });
            indicator.addView(pill, pLp);
        }
        col.addView(indicator);
        host.addView(col);
    }

    private View buildPersistentModifierBar(Context ctx, boolean includePageButton) {
        JSONObject modState = engine.getKeyboardModifierState();
        boolean comboOn = modState.optBoolean("combo", false);

        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, UuTheme.dp(ctx, 2), 0, UuTheme.dp(ctx, 5));

        // Combo Mode switch pill
        TextView comboBtn = UuTheme.label(ctx, L10n.tr(comboOn ? "组合键:开" : "组合键"), 11.5f, Color.WHITE, comboOn);
        comboBtn.setGravity(Gravity.CENTER);
        comboBtn.setPadding(UuTheme.dp(ctx, 9), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 9), UuTheme.dp(ctx, 6));
        comboBtn.setBackground(UuTheme.roundRect(
                comboOn ? UuTheme.BRAND_BLUE : UuTheme.KEYCAP_SPECIAL_BG,
                UuTheme.dpF(ctx, 6),
                Math.max(1, UuTheme.dp(ctx, 1)),
                comboOn ? UuTheme.SELECTED_BORDER_BLUE : UuTheme.DIVIDER_DARK));
        comboBtn.setOnClickListener(v -> {
            engine.setComboMode(!comboOn);
            refreshPresentation();
        });
        bar.addView(comboBtn);

        boolean isMac = "macos".equalsIgnoreCase(hostPlatform);
        String[] canonicalMods = {"Ctrl", "Shift", "Alt", "Win"};
        String[] displayMods = {"Ctrl", "Shift", isMac ? "Option" : "Alt", isMac ? "⌘ Cmd" : "Win"};
        String[] stateKeys = {"ctrl", "shift", "alt", "win"};
        String[] lockKeys = {"ctrlLocked", "shiftLocked", "altLocked", "winLocked"};

        for (int i = 0; i < 4; i++) {
            final int modIdx = i;
            final String canon = canonicalMods[i];
            boolean latched = modState.optBoolean(stateKeys[i], false);
            boolean locked = modState.optBoolean(lockKeys[i], false);

            String label = locked ? (displayMods[i] + " 🔒") : displayMods[i];
            TextView mBtn = UuTheme.label(ctx, label, 11.5f, Color.WHITE, latched || locked);
            mBtn.setGravity(Gravity.CENTER);
            mBtn.setBackground(UuTheme.roundRect(
                    (latched || locked) ? UuTheme.BRAND_BLUE : UuTheme.KEYCAP_SPECIAL_BG,
                    UuTheme.dpF(ctx, 6),
                    locked ? Math.max(2, UuTheme.dp(ctx, 2)) : 0,
                    locked ? Color.WHITE : 0));

            mBtn.setOnTouchListener(new OnTouchListener() {
                float downY;
                @SuppressLint("ClickableViewAccessibility")
                @Override
                public boolean onTouch(View v, MotionEvent ev) {
                    int act = ev.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        downY = ev.getY();
                        engine.onScreenKey(canon, true, false);
                        return true;
                    } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                        boolean lockGesture = false;
                        if (act == MotionEvent.ACTION_UP && prefs.persistentModifierLock() && comboOn) {
                            long now = ev.getEventTime();
                            boolean swipeUp = (downY - ev.getY()) >= UuTheme.dpF(ctx, 48);
                            boolean doubleTap = (now - modLastTapTime[modIdx]) <= 320;
                            modLastTapTime[modIdx] = now;
                            lockGesture = swipeUp || doubleTap;
                        }
                        engine.onScreenKey(canon, false, lockGesture);
                        post(UuKeyboardAndShortcutViews.this::refreshPresentation);
                        return true;
                    }
                    return false;
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UuTheme.dp(ctx, 34), 1f);
            lp.leftMargin = UuTheme.dp(ctx, 4);
            bar.addView(mBtn, lp);
        }

        if (includePageButton) {
            TextView flipBtn = UuTheme.label(ctx, L10n.tr(legacyPcPage == 0 ? "F1/符号 ›" : "‹ 主键盘"),
                    11.5f, UuTheme.SELECTED_BORDER_BLUE, true);
            flipBtn.setGravity(Gravity.CENTER);
            flipBtn.setPadding(UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 6));
            flipBtn.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_ELEVATED, UuTheme.dpF(ctx, 6), 0, 0));
            flipBtn.setOnClickListener(v -> {
                legacyPcPage = 1 - legacyPcPage;
                renderActivePanel();
            });
            LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, UuTheme.dp(ctx, 34));
            fLp.leftMargin = UuTheme.dp(ctx, 5);
            bar.addView(flipBtn, fLp);
        }
        return bar;
    }

    private record KeyCell(String key, float weight) {}

    private static KeyCell k(String key) {
        return new KeyCell(key, 1.0f);
    }

    private static KeyCell k(String key, float weight) {
        return new KeyCell(key, weight);
    }

    private KeyCell[][][] getLegacyKeyboardPages() {
        if (!isLandscape) {
            // Portrait Page 0 (6 rows, 10.0u grid; full symbols, digits, QWERTY, Space, Enter & inverted-T arrows)
            KeyCell[][] pPage1 = {
                    {k("-"), k("="), k("["), k("]"), k("\\"), k(";"), k("'"), k(","), k("."), k("/")},
                    {k("1"), k("2"), k("3"), k("4"), k("5"), k("6"), k("7"), k("8"), k("9"), k("0")},
                    {k("Q"), k("W"), k("E"), k("R"), k("T"), k("Y"), k("U"), k("I"), k("O"), k("P")},
                    {k("A", 0.95f), k("S", 0.95f), k("D", 0.95f), k("F", 0.95f), k("G", 0.95f),
                     k("H", 0.95f), k("J", 0.95f), k("K", 0.95f), k("L", 0.95f), k("Back", 1.45f)},
                    {k("Shift", 1.35f), k("Z", 0.95f), k("X", 0.95f), k("C", 0.95f), k("V", 0.95f),
                     k("B", 0.95f), k("N", 0.95f), k("M", 0.95f), k("Up", 1.0f), k("Del", 1.0f)},
                    {k("Esc", 1.1f), k("Tab", 1.1f), k("Space", 3.4f), k("Enter", 1.4f),
                     k("Left", 1.0f), k("Down", 1.0f), k("Right", 1.0f)}
            };
            // Portrait Page 1 (6 rows; F1-F12, editing cluster, modifiers & inverted-T arrows)
            KeyCell[][] pPage2 = {
                    {k("Esc"), k("Tab"), k("`"), k("PrtScr"), k("ScrLK"), k("Pause")},
                    {k("F1"), k("F2"), k("F3"), k("F4"), k("F5"), k("F6")},
                    {k("F7"), k("F8"), k("F9"), k("F10"), k("F11"), k("F12")},
                    {k("Ins"), k("Home"), k("PgUp"), k("Del"), k("End"), k("PgDn")},
                    {k("Caps Lock", 1.8f), k("Ctrl", 1.4f), k("Win", 1.4f), k("Alt", 1.4f),
                     k("Back", 2.0f), k("Up", 1.0f), k("Del", 1.0f)},
                    {k("Space", 5.0f), k("Enter", 2.0f), k("Left", 1.0f), k("Down", 1.0f), k("Right", 1.0f)}
            };
            return new KeyCell[][][]{pPage1, pPage2};
        }
        // Landscape Page 0 (13.0u grid; Up sits directly above Down in inverted-T!)
        KeyCell[][] page1 = {
                {k("Esc"), k("1"), k("2"), k("3"), k("4"), k("5"), k("6"), k("7"), k("8"), k("9"), k("0"), k("Back", 2.0f)},
                {k("Tab", 1.5f), k("Q"), k("W"), k("E"), k("R"), k("T"), k("Y"), k("U"), k("I"), k("O"), k("P"), k("Del", 1.5f)},
                {k("Caps Lock", 1.75f), k("A"), k("S"), k("D"), k("F"), k("G"), k("H"), k("J"), k("K"), k("L"), k("Enter", 2.25f)},
                {k("Shift", 2.0f), k("Z"), k("X"), k("C"), k("V"), k("B"), k("N"), k("M"), k(","), k("."), k("Up"), k("/")},
                {k("Ctrl", 1.5f), k("Win", 1.5f), k("Alt", 1.5f), k("Space", 5.5f), k("Left"), k("Down"), k("Right")}
        };
        // Landscape Page 1 (12.0u grid; F1-F12, nav/editing cluster, all symbols, inverted-T arrows)
        KeyCell[][] page2 = {
                {k("F1"), k("F2"), k("F3"), k("F4"), k("F5"), k("F6"), k("F7"), k("F8"), k("F9"), k("F10"), k("F11"), k("F12")},
                {k("Ins"), k("Home"), k("PgUp"), k("Del"), k("End"), k("PgDn"), k("PrtScr"), k("ScrLK"), k("Pause")},
                {k("`"), k("-"), k("="), k("["), k("]"), k("\\"), k(";"), k("'"), k(","), k("."), k("/"), k("Back")},
                {k("Esc", 1.5f), k("Tab", 1.5f), k("Caps Lock", 1.8f), k("Shift", 1.8f), k("Enter", 3.4f), k("Up"), k("Del")},
                {k("Ctrl", 1.5f), k("Win", 1.5f), k("Alt", 1.5f), k("Space", 4.5f), k("Left"), k("Down"), k("Right")}
        };
        return new KeyCell[][][]{page1, page2};
    }

    private View buildPcKeyRow(Context ctx, KeyCell[] keys) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int rowH = UuTheme.dp(ctx, isLandscape ? 34 : 36);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rowH);
        rLp.topMargin = UuTheme.dp(ctx, 3);
        row.setLayoutParams(rLp);

        for (KeyCell cell : keys) {
            row.addView(makeScreenKeyButton(ctx, cell.key(), displayLabelForPcKey(cell.key())),
                    makeWeightedKeyParams(ctx, cell.weight()));
        }
        return row;
    }

    private LinearLayout.LayoutParams makeWeightedKeyParams(Context ctx, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        int m = UuTheme.dp(ctx, 2);
        lp.setMargins(m, 0, m, 0);
        return lp;
    }

    private String displayLabelForPcKey(String key) {
        boolean isMac = "macos".equalsIgnoreCase(hostPlatform);
        return switch (key) {
            case "Back", "Backspace" -> "⌫";
            case "Caps Lock" -> "Caps";
            case "Enter" -> "↵";
            case "Space" -> L10n.tr("空格");
            case "Up" -> "↑";
            case "Down" -> "↓";
            case "Left" -> "←";
            case "Right" -> "→";
            case "Win" -> isMac ? "⌘" : "Win";
            case "Alt" -> isMac ? "Opt" : "Alt";
            default -> key;
        };
    }

    private View makeScreenKeyButton(Context ctx, String canonicalKey, String label) {
        boolean isSpecial = canonicalKey.length() > 1 && !canonicalKey.startsWith("F");
        int baseBg = isSpecial ? UuTheme.KEYCAP_SPECIAL_BG : UuTheme.KEYCAP_BG;
        TextView btn = UuTheme.label(ctx, label, isLandscape ? 11.5f : 12f, Color.WHITE, !isSpecial);
        LiquidGlass.applyMono(btn, isLandscape ? 11.5f : 12f, !isSpecial);
        btn.setGravity(Gravity.CENTER);
        btn.setMaxLines(1);
        btn.setBackground(UuTheme.roundRect(baseBg, UuTheme.dpF(ctx, 6), 0, 0));

        btn.setOnTouchListener(new OnTouchListener() {
            private boolean sentDown = false;
            private final Runnable sendDownRunnable = () -> {
                if (!sentDown) {
                    sentDown = true;
                    engine.onScreenKey(canonicalKey, true, false);
                }
            };

            @SuppressLint("ClickableViewAccessibility")
            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    sentDown = false;
                    btn.setBackground(UuTheme.roundRect(UuTheme.BRAND_BLUE, UuTheme.dpF(ctx, 6), 0, 0));
                    // Brief 55ms hold-to-commit grace so horizontal page swipes cancel cleanly without leaking keystrokes
                    btn.postDelayed(sendDownRunnable, 55L);
                    return true;
                } else if (act == MotionEvent.ACTION_UP) {
                    btn.removeCallbacks(sendDownRunnable);
                    btn.setBackground(UuTheme.roundRect(baseBg, UuTheme.dpF(ctx, 6), 0, 0));
                    if (!sentDown) {
                        engine.onScreenKey(canonicalKey, true, false);
                    }
                    engine.onScreenKey(canonicalKey, false, false);
                    sentDown = false;
                    if (engine.getKeyboardModifierState().optBoolean("combo", false)) {
                        post(UuKeyboardAndShortcutViews.this::refreshPresentation);
                    }
                    return true;
                } else if (act == MotionEvent.ACTION_CANCEL) {
                    btn.removeCallbacks(sendDownRunnable);
                    btn.setBackground(UuTheme.roundRect(baseBg, UuTheme.dpF(ctx, 6), 0, 0));
                    if (sentDown) {
                        engine.onScreenKey(canonicalKey, false, false);
                        sentDown = false;
                    }
                    return true;
                }
                return false;
            }
        });
        return btn;
    }

    // =========================================================================
    // Tab 3B: D5 Floating Draggable/Resizable (0.75x-1.0x) Proportional JSON Keyboard
    // =========================================================================
    private void renderFloatingPcKeyboard(Context ctx) {
        floatingKbCard.removeAllViews();
        float scale = prefs.floatingKeyboardScale();
        int parentW = getWidth() > 0 ? getWidth() : ctx.getResources().getDisplayMetrics().widthPixels;
        int parentH = getHeight() > 0 ? getHeight() : ctx.getResources().getDisplayMetrics().heightPixels;

        int baseW = Math.min(parentW - UuTheme.dp(ctx, 16), UuTheme.dp(ctx, isLandscape ? 600 : 390));
        int cardW = Math.max(UuTheme.dp(ctx, 270), Math.round(baseW * scale));

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = UuTheme.dp(ctx, 8);
        container.setPadding(pad, UuTheme.dp(ctx, 6), pad, pad);

        // Drag Handle + Layer Switcher + Scale (75% / 90% / 100%) + Dock/Close
        LinearLayout topHandle = new LinearLayout(ctx);
        topHandle.setOrientation(LinearLayout.HORIZONTAL);
        topHandle.setGravity(Gravity.CENTER_VERTICAL);
        topHandle.setPadding(0, 0, 0, UuTheme.dp(ctx, 4));

        TextView dragTitle = UuTheme.label(ctx, L10n.tr("⠿ 悬浮键盘"), 11.5f, UuTheme.TEXT_SECONDARY_DARK, true);
        topHandle.addView(dragTitle);

        if (isLandscape) {
            String[][] pads = {{"main", L10n.tr("主键")}, {"control", L10n.tr("方向/编辑")}, {"number", L10n.tr("小键盘")}};
            for (String[] pd : pads) {
                boolean sel = pd[0].equals(floatingLandscapePad);
                TextView pill = UuTheme.label(ctx, pd[1], 11, Color.WHITE, sel);
                pill.setPadding(UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 3), UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 3));
                pill.setBackground(UuTheme.roundRect(sel ? UuTheme.BRAND_BLUE : UuTheme.CARD_DARK_ELEVATED,
                        UuTheme.dpF(ctx, 5), 0, 0));
                pill.setOnClickListener(v -> {
                    floatingLandscapePad = pd[0];
                    renderFloatingPcKeyboard(ctx);
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.leftMargin = UuTheme.dp(ctx, 4);
                topHandle.addView(pill, lp);
            }
        } else {
            String[][] layers = {{"main", L10n.tr("主键")}, {"symbol", L10n.tr("符号")}, {"fn", "Fn"}};
            for (String[] ly : layers) {
                boolean sel = ly[0].equals(floatingLayerKey);
                TextView pill = UuTheme.label(ctx, ly[1], 11, Color.WHITE, sel);
                pill.setPadding(UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 3), UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 3));
                pill.setBackground(UuTheme.roundRect(sel ? UuTheme.BRAND_BLUE : UuTheme.CARD_DARK_ELEVATED,
                        UuTheme.dpF(ctx, 5), 0, 0));
                pill.setOnClickListener(v -> {
                    floatingLayerKey = ly[0];
                    renderFloatingPcKeyboard(ctx);
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.leftMargin = UuTheme.dp(ctx, 4);
                topHandle.addView(pill, lp);
            }
        }

        View sp = new View(ctx);
        topHandle.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));

        // Scale cycle button (75% -> 88% -> 100%)
        int pct = Math.round(scale * 100);
        TextView scaleBtn = UuTheme.label(ctx, pct + "%", 11, UuTheme.SELECTED_BORDER_BLUE, true);
        scaleBtn.setPadding(UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 3), UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 3));
        scaleBtn.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_ELEVATED, UuTheme.dpF(ctx, 5), 0, 0));
        scaleBtn.setOnClickListener(v -> {
            float next = scale < 0.82f ? 0.88f : (scale < 0.95f ? 1.0f : 0.75f);
            prefs.setFloatingKeyboardScale(next);
            renderFloatingPcKeyboard(ctx);
        });
        topHandle.addView(scaleBtn);

        TextView dockBtn = UuTheme.label(ctx, L10n.tr("停靠"), 11, Color.WHITE, false);
        dockBtn.setPadding(UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 3), UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 3));
        dockBtn.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_ELEVATED, UuTheme.dpF(ctx, 5), 0, 0));
        dockBtn.setOnClickListener(v -> {
            prefs.setFloatingPcKeyboard(false);
            engine.setEnhancements(prefs.longPressRightClick(), false,
                    prefs.persistentModifierLock(), prefs.virtualMouseFollowsPointer(),
                    prefs.adaptiveAntiOcclusion());
            renderActivePanel();
            callbacks.onPanelVisibilityChanged(panelVisible);
        });
        LinearLayout.LayoutParams dkLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dkLp.leftMargin = UuTheme.dp(ctx, 5);
        topHandle.addView(dockBtn, dkLp);

        ImageView closeIc = UuTheme.iconView(ctx, R.drawable.uu_ic_close, UuTheme.TEXT_SECONDARY_DARK, 18);
        closeIc.setOnClickListener(v -> hidePanel());
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 22), UuTheme.dp(ctx, 22));
        clLp.leftMargin = UuTheme.dp(ctx, 6);
        topHandle.addView(closeIc, clLp);

        topHandle.setOnTouchListener(new OnTouchListener() {
            float lastRawX, lastRawY;
            @SuppressLint("ClickableViewAccessibility")
            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    lastRawX = ev.getRawX();
                    lastRawY = ev.getRawY();
                    return true;
                } else if (ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    float dx = ev.getRawX() - lastRawX;
                    float dy = ev.getRawY() - lastRawY;
                    lastRawX = ev.getRawX();
                    lastRawY = ev.getRawY();
                    int marginX = UuTheme.dp(ctx, 8);
                    int cardH = floatingKbCard.getHeight() > 0 ? floatingKbCard.getHeight() : UuTheme.dp(ctx, 200);
                    floatingOffsetX = Math.max(marginX, Math.min(Math.max(marginX, parentW - cardW - marginX), floatingKbCard.getTranslationX() + dx));
                    floatingOffsetY = Math.max(UuTheme.dp(ctx, 6), Math.min(Math.max(UuTheme.dp(ctx, 6), parentH - cardH - UuTheme.dp(ctx, 6)), floatingKbCard.getTranslationY() + dy));
                    floatingKbCard.setTranslationX(floatingOffsetX);
                    floatingKbCard.setTranslationY(floatingOffsetY);
                    return true;
                }
                return false;
            }
        });
        container.addView(topHandle);

        // Persistent Modifier Bar inside Floating Keyboard
        container.addView(buildPersistentModifierBar(ctx, false));

        // Proportional JSON Key Area (cached catalog; supports landscape control/number sidebar!)
        LinearLayout proportionalRows = new LinearLayout(ctx);
        proportionalRows.setOrientation(LinearLayout.VERTICAL);
        int innerW = cardW - pad * 2;
        JSONObject catalog = getCachedStaticCatalog();
        JSONObject layouts = catalog != null ? catalog.optJSONObject("floatingLayouts") : null;
        String layoutKey = isLandscape ? "landscape" : floatingLayerKey;
        JSONObject layoutDoc = layouts != null ? layouts.optJSONObject(layoutKey) : null;
        boolean renderLandscapeSidebar = isLandscape && ("control".equals(floatingLandscapePad) || "number".equals(floatingLandscapePad));
        int rowH = Math.max(UuTheme.dp(ctx, 26), Math.round(UuTheme.dp(ctx, isLandscape ? 31 : 36) * scale));
        boolean isMac = "macos".equalsIgnoreCase(hostPlatform);

        if (renderLandscapeSidebar && layoutDoc != null && layoutDoc.optJSONObject("sidebar") != null) {
            JSONArray segments = layoutDoc.optJSONObject("sidebar").optJSONArray("segments");
            int segIdx = "control".equals(floatingLandscapePad) ? 0 : 1;
            JSONObject seg = segments != null ? segments.optJSONObject(segIdx) : null;
            JSONArray items = seg != null ? seg.optJSONArray("items") : null;
            if (items != null) {
                int cols = Math.max(1, seg.optInt("columns", 3));
                int maxRow = 4;
                for (int i = 0; i < items.length(); i++) {
                    JSONObject it = items.optJSONObject(i);
                    if (it != null) maxRow = Math.max(maxRow, it.optInt("row", 0));
                }
                for (int r = 0; r <= maxRow; r++) {
                    List<JSONObject> rowItems = new ArrayList<>();
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject it = items.optJSONObject(i);
                        if (it != null && it.optInt("row", -1) == r) rowItems.add(it);
                    }
                    if (rowItems.isEmpty()) continue;
                    rowItems.sort((a, b) -> Integer.compare(a.optInt("column", 0), b.optInt("column", 0)));
                    LinearLayout rowView = new LinearLayout(ctx);
                    rowView.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, rowH);
                    rLp.topMargin = UuTheme.dp(ctx, 3);
                    rowView.setLayoutParams(rLp);
                    int colCursor = 0;
                    for (JSONObject it : rowItems) {
                        int col = it.optInt("column", colCursor);
                        while (colCursor < col) {
                            rowView.addView(new View(ctx), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
                            colCursor++;
                        }
                        int span = Math.max(1, it.optInt("columnSpan", 1));
                        int keyCode = it.optInt("keyCode", 0);
                        String disp = it.optString("displayName", "");
                        String style = it.optString("style", "");
                        if ("disabled".equals(style) || (keyCode == 0 && disp.isEmpty())) {
                            rowView.addView(new View(ctx), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, span));
                        } else {
                            String uiKey = engine.androidKeyCodeToUiName(keyCode);
                            if (uiKey == null || uiKey.isEmpty()) uiKey = disp;
                            View keyBtn = makeFloatingProportionalKey(ctx, uiKey, disp.isEmpty() ? uiKey : disp,
                                    "functional".equals(style), false);
                            LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, span);
                            int m = UuTheme.dp(ctx, 2);
                            kp.setMargins(m, 0, m, 0);
                            rowView.addView(keyBtn, kp);
                        }
                        colCursor = col + span;
                    }
                    while (colCursor < cols) {
                        rowView.addView(new View(ctx), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
                        colCursor++;
                    }
                    proportionalRows.addView(rowView);
                }
            }
        } else {
            JSONArray keyRowList = layoutDoc != null ? layoutDoc.optJSONArray("keyRowList") : null;
            JSONObject stdParam = layoutDoc != null ? layoutDoc.optJSONObject("standardParam") : null;
            if (keyRowList != null && keyRowList.length() > 0) {
                float stdW = stdParam != null ? (float) stdParam.optDouble("standardKeyWidth", 28.0) : 28.0f;
                float stdStartM = stdParam != null ? (float) stdParam.optDouble("standardStartMargin", 6.0) : 6.0f;

                for (int r = 0; r < keyRowList.length(); r++) {
                    JSONObject rowObj = keyRowList.optJSONObject(r);
                    if (rowObj == null) continue;
                    JSONArray itemList = rowObj.optJSONArray("keyItemList");
                    if (itemList == null) continue;

                    LinearLayout rowView = new LinearLayout(ctx);
                    rowView.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, rowH);
                    rLp.topMargin = UuTheme.dp(ctx, 3);
                    rowView.setLayoutParams(rLp);

                    for (int kIdx = 0; kIdx < itemList.length(); kIdx++) {
                        JSONObject item = itemList.optJSONObject(kIdx);
                        if (item == null) continue;
                        int keyCode = item.optInt("keyCode", 0);
                        String disp = item.optString("displayName", "");
                        String style = item.optString("style", "");
                        boolean shiftReq = item.optBoolean("shiftRequired", false);
                        float wUnits = (float) item.optDouble("width", 1.0);
                        float startMUnits = (float) item.optDouble("startMargin", kIdx == 0 ? 0.0 : 1.0);
                        float endMUnits = (float) item.optDouble("endMargin", 0.0);

                        float startWeight = (startMUnits * stdStartM) / Math.max(1f, stdW);
                        if (startWeight > 0.04f) {
                            View gapView = new View(ctx);
                            rowView.addView(gapView, new LinearLayout.LayoutParams(0, 1, startWeight));
                        }

                        if ("disabled".equals(style) || (keyCode == 0 && disp.isEmpty())) {
                            View disabledSpacer = new View(ctx);
                            rowView.addView(disabledSpacer, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, wUnits));
                        } else if (keyCode < 0) {
                            String layerLabel = keyCode == -2 ? L10n.tr("符号") : (keyCode == -1 ? L10n.tr("主键") : (disp.isEmpty() ? L10n.tr("主键") : disp));
                            TextView layerBtn = UuTheme.label(ctx, layerLabel, 10.5f, UuTheme.SELECTED_BORDER_BLUE, true);
                            layerBtn.setGravity(Gravity.CENTER);
                            layerBtn.setBackground(UuTheme.roundRect(UuTheme.KEYCAP_SPECIAL_BG, UuTheme.dpF(ctx, 5), 0, 0));
                            layerBtn.setOnClickListener(v -> {
                                if (keyCode == -2) {
                                    floatingLayerKey = "symbol".equals(floatingLayerKey) ? "main" : "symbol";
                                } else if (keyCode == -3) {
                                    floatingLayerKey = "fn".equals(floatingLayerKey) ? "main" : "fn";
                                } else {
                                    floatingLayerKey = "main";
                                }
                                renderFloatingPcKeyboard(ctx);
                            });
                            rowView.addView(layerBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, wUnits));
                        } else {
                            String uiKey = engine.androidKeyCodeToUiName(keyCode);
                            if (uiKey == null || uiKey.isEmpty()) uiKey = disp;
                            String shown = disp.isEmpty() ? uiKey : disp;
                            if ("Space".equals(shown) || "Space".equals(uiKey)) shown = L10n.tr("空格");
                            else if (isMac && ("Win".equals(shown) || "Win".equals(uiKey) || "Right Win".equals(uiKey))) shown = "⌘";
                            else if (isMac && ("Alt".equals(shown) || "Alt".equals(uiKey) || "Right Alt".equals(uiKey))) shown = "Opt";
                            View keyBtn = makeFloatingProportionalKey(ctx, uiKey, shown,
                                    "functional".equals(style), shiftReq);
                            rowView.addView(keyBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, wUnits));
                        }

                        float endWeight = (endMUnits * stdStartM) / Math.max(1f, stdW);
                        if (endWeight > 0.04f) {
                            View endGap = new View(ctx);
                            rowView.addView(endGap, new LinearLayout.LayoutParams(0, 1, endWeight));
                        }
                    }
                    proportionalRows.addView(rowView);
                }
            } else {
                for (KeyCell[] r : getLegacyKeyboardPages()[0]) {
                    proportionalRows.addView(buildPcKeyRow(ctx, r));
                }
            }
        }

        container.addView(proportionalRows, new LinearLayout.LayoutParams(innerW, ViewGroup.LayoutParams.WRAP_CONTENT));
        floatingKbCard.addView(container, new LayoutParams(cardW, LayoutParams.WRAP_CONTENT));

        if (Float.isNaN(floatingOffsetX) || Float.isNaN(floatingOffsetY)) {
            floatingOffsetX = Math.max(UuTheme.dp(ctx, 8), (parentW - cardW) / 2f);
            floatingOffsetY = Math.max(UuTheme.dp(ctx, 24), parentH - UuTheme.dp(ctx, 280));
        }
        floatingKbCard.setTranslationX(Math.max(0, Math.min(parentW - cardW, floatingOffsetX)));
        floatingKbCard.setTranslationY(Math.max(0, Math.min(parentH - UuTheme.dp(ctx, 120), floatingOffsetY)));
    }

    private View makeFloatingProportionalKey(Context ctx, String canonicalKey, String label,
                                             boolean isFunctional, boolean shiftRequired) {
        int baseBg = isFunctional ? UuTheme.KEYCAP_SPECIAL_BG : UuTheme.KEYCAP_BG;
        TextView btn = UuTheme.label(ctx, label, isLandscape ? 10.5f : 11.5f, Color.WHITE, !isFunctional);
        btn.setGravity(Gravity.CENTER);
        btn.setMaxLines(1);
        btn.setBackground(UuTheme.roundRect(baseBg, UuTheme.dpF(ctx, 5), 0, 0));

        btn.setOnTouchListener((v, ev) -> {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                btn.setBackground(UuTheme.roundRect(UuTheme.BRAND_BLUE, UuTheme.dpF(ctx, 5), 0, 0));
                if (shiftRequired) engine.onScreenKey("Shift", true, false);
                engine.onScreenKey(canonicalKey, true, false);
                return true;
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                btn.setBackground(UuTheme.roundRect(baseBg, UuTheme.dpF(ctx, 5), 0, 0));
                engine.onScreenKey(canonicalKey, false, false);
                if (shiftRequired) engine.onScreenKey("Shift", false, false);
                if (engine.getKeyboardModifierState().optBoolean("combo", false)) {
                    post(this::refreshPresentation);
                }
                return true;
            }
            return false;
        });
        return btn;
    }
}
