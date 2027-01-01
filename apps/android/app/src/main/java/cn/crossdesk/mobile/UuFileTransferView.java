package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * M7 Layer 7 Glacier Mist Liquid Glass Full-Screen File Transfer & Remote PC Directory Browser:
 * - Full-bleed Glacier Mist Aurora + Floating Scroll-Edge Glass Header + Single-Side Cutout Avoidance
 * - 42dp tactile capsule Back & circular Close buttons (instant 1-tap response)
 * - Step-by-step parent directory navigation + clickable path breadcrumbs + hardware Back parity
 * - 3 Action Cards: 发送照片＆视频 | 发送文件 | 从电脑下载
 * - 3 Task Tabs: 传输中 | 已接收 (with duplicate-save confirmation) | 已发送
 */
@SuppressLint("ViewConstructor")
final class UuFileTransferView extends FrameLayout {

    interface HostActions {
        void onPickPhotosAndVideos();
        void onPickAnyFile();
        void onSaveReceivedFile(File file);
        void onToast(String message);
        default void onPageStateChanged(boolean open) {}
    }

    static final class TransferRecord {
        final String id;
        String name;
        double progress; // 0..1, or <0 on failure
        boolean sending;
        boolean failed;
        File receivedFile;
        boolean savedOnce;

        TransferRecord(String id, String name, double progress, boolean sending, File receivedFile) {
            this.id = id;
            this.name = name;
            this.progress = progress < 0 ? 0 : Math.min(1.0, progress);
            this.sending = sending;
            this.failed = progress < 0;
            this.receivedFile = receivedFile;
        }

        boolean isCompleted() {
            return !failed && (progress >= 1.0 || receivedFile != null);
        }
    }

    private static final class BreadcrumbSegment {
        final String title;
        final String path;
        BreadcrumbSegment(String title, String path) {
            this.title = title;
            this.path = path;
        }
    }

    private final NativeSession session;
    private final HostActions hostActions;

    private final List<TransferRecord> records = new ArrayList<>();
    private final Set<String> selectedRemotePaths = new HashSet<>();
    private final Deque<String> dirHistory = new ArrayDeque<>();

    private boolean isOpen = false;
    private boolean browsingRemotePc = false;
    private int activeTab = 0; // 0=传输中, 1=已接收, 2=已发送
    private String hostDisplayName = "";

    // Safe / cutout insets pushed from UuSessionRootView (px)
    private int safeL = 0, safeT = 0, safeR = 0, safeB = 0;

    // Remote PC Directory Browser State
    private int activeListRequestId = 0;
    private boolean listLoading = false;
    private String currentRemotePath = "";
    private String parentRemotePath = "";
    private String listError = "";
    private JSONArray currentEntries = new JSONArray();
    private int savedBrowserScrollY = 0;
    private ScrollView activeBrowserScroll = null;

    UuFileTransferView(Context context, NativeSession session, HostActions hostActions) {
        super(context);
        this.session = session;
        this.hostActions = hostActions;
        setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.BRAND_BLUE));
        setClickable(true);
        setElevation(UuTheme.dpF(context, 18));
        setVisibility(GONE);
    }

    void setSafeInsets(int left, int top, int right, int bottom) {
        if (safeL == left && safeT == top && safeR == right && safeB == bottom) return;
        safeL = left;
        safeT = top;
        safeR = right;
        safeB = bottom;
        if (isOpen) render();
    }

    boolean isPageOpen() {
        return isOpen;
    }

    void setHostDisplayName(String name) {
        this.hostDisplayName = name == null ? "" : name;
        if (isOpen) render();
    }

    void openPage() {
        isOpen = true;
        browsingRemotePc = false;
        dirHistory.clear();
        savedBrowserScrollY = 0;
        setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.BRAND_BLUE));
        setVisibility(VISIBLE);
        render();
        hostActions.onPageStateChanged(true);
    }

    void closePage() {
        cancelActiveListIfNeeded();
        browsingRemotePc = false;
        dirHistory.clear();
        savedBrowserScrollY = 0;
        activeBrowserScroll = null;
        isOpen = false;
        removeAllViews();
        setVisibility(GONE);
        hostActions.onPageStateChanged(false);
    }

    private boolean isAtRoots() {
        return currentRemotePath == null || currentRemotePath.isEmpty() || "@roots".equals(currentRemotePath);
    }

    /**
     * Step-by-step Back navigation:
     * - Inside a nested remote folder -> steps up one directory level
     * - At @roots -> returns to File Transfer main page
     * - On main page -> closes File Transfer modal
     */
    private void navigateUpOrBack() {
        cancelActiveListIfNeeded();
        if (!browsingRemotePc) {
            closePage();
            return;
        }
        if (isAtRoots()) {
            browsingRemotePc = false;
            dirHistory.clear();
            savedBrowserScrollY = 0;
            render();
            return;
        }
        String target = resolveParentPath();
        while (!dirHistory.isEmpty()) {
            String top = dirHistory.peek();
            if (currentRemotePath.equals(top) || target.equals(top)) {
                dirHistory.pop();
            } else {
                break;
            }
        }
        savedBrowserScrollY = 0;
        requestRemoteDirectory(target, false);
    }

    private void navigateToBreadcrumb(String target) {
        cancelActiveListIfNeeded();
        if ("@roots".equals(target)) {
            dirHistory.clear();
        } else {
            while (!dirHistory.isEmpty() && !target.equals(dirHistory.peek())) {
                dirHistory.pop();
            }
            if (!dirHistory.isEmpty() && target.equals(dirHistory.peek())) {
                dirHistory.pop();
            }
        }
        savedBrowserScrollY = 0;
        requestRemoteDirectory(target, false);
    }

    private String resolveParentPath() {
        if (parentRemotePath != null && !parentRemotePath.isEmpty() && !parentRemotePath.equals(currentRemotePath)) {
            return parentRemotePath;
        }
        if (!dirHistory.isEmpty()) {
            String prev = dirHistory.peek();
            if (prev != null && !prev.isEmpty() && !prev.equals(currentRemotePath)) {
                return prev;
            }
        }
        return computeParentPath(currentRemotePath);
    }

    private static String computeParentPath(String path) {
        if (path == null) return "@roots";
        String trimmed = path.trim();
        if (trimmed.isEmpty() || "@roots".equals(trimmed) || "/".equals(trimmed)) {
            return "@roots";
        }
        if (trimmed.length() <= 3 && trimmed.length() >= 2 && trimmed.charAt(1) == ':') {
            return "@roots";
        }
        boolean isWindows = trimmed.contains("\\") || (trimmed.length() >= 2 && trimmed.charAt(1) == ':');
        char sep = isWindows ? '\\' : '/';
        String s = trimmed;
        while (s.length() > 1 && (s.endsWith("/") || s.endsWith("\\"))) {
            s = s.substring(0, s.length() - 1);
        }
        int lastSep = s.lastIndexOf(sep);
        if (lastSep < 0) return "@roots";
        String prefix = s.substring(0, lastSep);
        if (prefix.isEmpty()) return isWindows ? "@roots" : "/";
        if (isWindows && prefix.length() == 2 && prefix.charAt(1) == ':') {
            return prefix + "\\";
        }
        return prefix;
    }

    private List<BreadcrumbSegment> buildBreadcrumbs() {
        List<BreadcrumbSegment> out = new ArrayList<>();
        out.add(new BreadcrumbSegment(L10n.tr("电脑磁盘"), "@roots"));
        if (isAtRoots()) return out;

        String p = currentRemotePath;
        boolean isWindows = p.contains("\\") || (p.length() >= 2 && p.charAt(1) == ':');
        if (isWindows) {
            String[] parts = p.split("[\\\\/]+");
            StringBuilder acc = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                String part = parts[i];
                if (part.isEmpty()) continue;
                if (i == 0 && part.endsWith(":")) {
                    acc.append(part).append("\\");
                } else if (acc.length() == 0) {
                    acc.append(part);
                } else if (acc.charAt(acc.length() - 1) == '\\') {
                    acc.append(part);
                } else {
                    acc.append("\\").append(part);
                }
                out.add(new BreadcrumbSegment(part, acc.toString()));
            }
        } else {
            out.add(new BreadcrumbSegment("/", "/"));
            String[] parts = p.split("/");
            StringBuilder acc = new StringBuilder();
            for (String part : parts) {
                if (part.isEmpty()) continue;
                acc.append("/").append(part);
                out.add(new BreadcrumbSegment(part, acc.toString()));
            }
        }
        return out;
    }

    boolean handleBackPressed() {
        if (!isOpen) return false;
        navigateUpOrBack();
        return true;
    }

    void onFileTransferUpdate(String name, double progress, boolean sending, File received) {
        if (name == null || name.isEmpty()) return;
        TransferRecord target = null;
        for (TransferRecord r : records) {
            if (r.sending == sending && r.name.equals(name) && !r.failed && !r.isCompleted()) {
                target = r;
                break;
            }
        }
        if (target == null && received != null) {
            for (TransferRecord r : records) {
                if (!r.sending && r.name.equals(received.getName()) && !r.failed) {
                    target = r;
                    break;
                }
            }
        }
        if (target == null) {
            target = new TransferRecord(name + "_" + System.nanoTime(), name, progress, sending, received);
            records.add(0, target);
        } else {
            if (progress < 0) {
                target.failed = true;
                target.progress = 0;
            } else {
                target.progress = Math.min(1.0, Math.max(target.progress, progress));
            }
            if (received != null) {
                target.receivedFile = received;
                target.progress = 1.0;
            }
        }
        if (target.isCompleted()) {
            activeTab = sending ? 2 : 1;
        }
        if (isOpen && !browsingRemotePc) render();
    }

    void onRemoteFileBrowserEvent(JSONObject event) {
        if (event == null) return;
        String evType = event.optString("event", "");
        if ("list_result".equals(evType)) {
            int reqId = event.optInt("requestId", -1);
            if (reqId != activeListRequestId) return;
            activeListRequestId = 0;
            listLoading = false;
            if (event.optBoolean("ok", false)) {
                String resolved = event.optString("path", currentRemotePath);
                currentRemotePath = resolved;
                String rawParent = event.optString("parent", "");
                if (resolved == null || resolved.isEmpty() || "@roots".equals(resolved)) {
                    parentRemotePath = "";
                } else if (rawParent.isEmpty() || rawParent.equals(resolved)) {
                    parentRemotePath = "@roots";
                } else {
                    parentRemotePath = rawParent;
                }
                currentEntries = event.optJSONArray("entries");
                if (currentEntries == null) currentEntries = new JSONArray();
                listError = "";
            } else {
                listError = L10n.format("无法读取该远端目录 ({0})", event.optString("error", L10n.tr("访问受限")));
                currentEntries = new JSONArray();
            }
            if (isOpen && browsingRemotePc) render();
        } else if ("download_queued".equals(evType)) {
            if (event.optBoolean("ok", false)) {
                hostActions.onToast(L10n.tr("已向被控端发起下载，请在“传输中 / 已接收”查看"));
                browsingRemotePc = false;
                dirHistory.clear();
                activeTab = 0;
                if (isOpen) render();
            } else {
                hostActions.onToast(L10n.format("下载请求失败：{0}", event.optString("error", L10n.tr("远端拒绝"))));
            }
        } else if ("download_notice".equals(evType)) {
            if (!event.optBoolean("ok", true)) {
                hostActions.onToast(L10n.format("远端文件下载中断：{0}", event.optString("error", "")));
            }
        }
    }

    private void cancelActiveListIfNeeded() {
        if (activeListRequestId > 0) {
            session.cancelRemoteDirectoryList(activeListRequestId);
            activeListRequestId = 0;
        }
        listLoading = false;
    }

    private void requestRemoteDirectory(String path, boolean pushHistory) {
        if (!session.supportsFileBrowser()) {
            listError = L10n.tr("当前被控端版本暂未开启远端目录浏览功能");
            listLoading = false;
            render();
            return;
        }
        cancelActiveListIfNeeded();
        if (pushHistory && currentRemotePath != null && !currentRemotePath.isEmpty() && !currentRemotePath.equals(path)) {
            if (!currentRemotePath.equals(dirHistory.peek())) {
                dirHistory.push(currentRemotePath);
            }
        }
        currentRemotePath = path;
        parentRemotePath = ("@roots".equals(path) || path.isEmpty()) ? "" : computeParentPath(path);
        selectedRemotePaths.clear();
        listLoading = true;
        listError = "";
        savedBrowserScrollY = 0;
        render();
        session.listRemoteDirectory(path, reqId -> {
            if (reqId <= 0) {
                listLoading = false;
                listError = L10n.tr("目录请求发送失败，请重试");
            } else {
                activeListRequestId = reqId;
            }
            if (isOpen && browsingRemotePc) render();
        });
    }

    // =========================================================================
    // Render Dispatch
    // =========================================================================
    private void render() {
        if (activeBrowserScroll != null && browsingRemotePc) {
            savedBrowserScrollY = activeBrowserScroll.getScrollY();
        }
        activeBrowserScroll = null;
        removeAllViews();
        if (browsingRemotePc) {
            renderRemotePcBrowser();
        } else {
            renderTransferMainPage();
        }
    }

    private int padL(Context ctx) { return Math.max(UuTheme.dp(ctx, 14), safeL + UuTheme.dp(ctx, 6)); }
    private int padR(Context ctx) { return Math.max(UuTheme.dp(ctx, 14), safeR + UuTheme.dp(ctx, 6)); }
    private int padT(Context ctx) { return Math.max(UuTheme.dp(ctx, 10), safeT + UuTheme.dp(ctx, 4)); }
    private int padB(Context ctx) { return Math.max(UuTheme.dp(ctx, 12), safeB + UuTheme.dp(ctx, 6)); }

    private void renderTransferMainPage() {
        Context ctx = getContext();
        int pL = padL(ctx), pR = padR(ctx), pT = padT(ctx), pB = padB(ctx);

        FrameLayout frame = new FrameLayout(ctx);

        // Edge-to-edge ScrollView gliding smoothly behind floating glass header
        ScrollView scroll = new ScrollView(ctx);
        scroll.setClipToPadding(false);
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pL, pT + UuTheme.dp(ctx, 62), pR, pB + UuTheme.dp(ctx, 14));

        // 3 Top Action Cards
        LinearLayout cardsRow = new LinearLayout(ctx);
        cardsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.bottomMargin = UuTheme.dp(ctx, 12);

        boolean canSend = !session.isViewOnly();
        cardsRow.addView(makeActionCard(ctx, R.drawable.uu_ic_photo, L10n.tr("发送照片＆视频"), L10n.tr("从手机相册选择"), canSend, () -> {
            if (canSend) hostActions.onPickPhotosAndVideos();
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        cardsRow.addView(new View(ctx), new LinearLayout.LayoutParams(UuTheme.dp(ctx, 10), 1));

        cardsRow.addView(makeActionCard(ctx, R.drawable.uu_ic_folder, L10n.tr("发送文件"), L10n.tr("浏览本机文档"), canSend, () -> {
            if (canSend) hostActions.onPickAnyFile();
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        cardsRow.addView(new View(ctx), new LinearLayout.LayoutParams(UuTheme.dp(ctx, 10), 1));

        cardsRow.addView(makeActionCard(ctx, R.drawable.uu_ic_download, L10n.tr("从电脑下载"), L10n.tr("浏览远端磁盘目录"), canSend, () -> {
            if (!canSend) return;
            browsingRemotePc = true;
            dirHistory.clear();
            currentRemotePath = "@roots";
            parentRemotePath = "";
            requestRemoteDirectory("@roots", false);
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        content.addView(cardsRow, crLp);

        // 3 Task Tabs: 传输中 | 已接收 | 已发送
        List<TransferRecord> transferring = new ArrayList<>();
        List<TransferRecord> received = new ArrayList<>();
        List<TransferRecord> sent = new ArrayList<>();
        for (TransferRecord r : records) {
            if (!r.isCompleted() && !r.failed) transferring.add(r);
            else if (!r.sending) received.add(r);
            else sent.add(r);
        }

        boundTransferRows.clear();
        lastTransferCount = transferring.size();
        lastReceivedCount = received.size();
        lastSentCount = sent.size();

        LinearLayout tabRow = new LinearLayout(ctx);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        int tp = UuTheme.dp(ctx, 4);
        tabRow.setPadding(tp, tp, tp, tp);
        tabRow.setBackground(UuTheme.roundRect(LiquidGlass.SEGMENT_TRACK, UuTheme.dpF(ctx, LiquidGlass.R_MD),
                Math.max(1, UuTheme.dp(ctx, 0.5f)), LiquidGlass.CARD_STROKE));
        String[] tabNames = {
                L10n.format("传输中 ({0})", transferring.size()),
                L10n.format("已接收 ({0})", received.size()),
                L10n.format("已发送 ({0})", sent.size())
        };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            boolean sel = (activeTab == i);
            TextView tab = UuTheme.label(ctx, tabNames[i], 12.5f,
                    sel ? LiquidGlass.INK_ON_PRIMARY : UuTheme.TEXT_SECONDARY_LIGHT, sel);
            boundTabLabels[i] = tab;
            LiquidGlass.setTabular(tab);
            tab.setGravity(Gravity.CENTER);
            tab.setMinHeight(UuTheme.dp(ctx, 34));
            if (sel) {
                tab.setBackground(UuTheme.roundRect(LiquidGlass.ACCENT_BLUE, UuTheme.dpF(ctx, LiquidGlass.R_SM), 0, 0));
            }
            tab.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                activeTab = idx;
                render();
            });
            tabRow.addView(tab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.bottomMargin = UuTheme.dp(ctx, 12);
        content.addView(tabRow, trLp);

        // Task List
        List<TransferRecord> activeList = (activeTab == 0) ? transferring : ((activeTab == 1) ? received : sent);
        if (activeList.isEmpty()) {
            LinearLayout emptyBox = new LinearLayout(ctx);
            emptyBox.setOrientation(LinearLayout.VERTICAL);
            emptyBox.setGravity(Gravity.CENTER);
            emptyBox.setPadding(UuTheme.dp(ctx, 16), UuTheme.dp(ctx, 42), UuTheme.dp(ctx, 16), UuTheme.dp(ctx, 42));
            emptyBox.setBackground(LiquidGlass.insetCardDrawable(ctx, LiquidGlass.R_XL));
            emptyBox.addView(UuTheme.iconView(ctx, R.drawable.uu_ic_file_transfer,
                    LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.55f), 32));
            TextView empty = UuTheme.label(ctx,
                    L10n.tr(activeTab == 0 ? "当前没有正在传输的文件" : (activeTab == 1 ? "暂无已接收的文件" : "暂无已发送的文件")),
                    13.5f, UuTheme.TEXT_SECONDARY_LIGHT, false);
            empty.setPadding(0, UuTheme.dp(ctx, 8), 0, 0);
            emptyBox.addView(empty);
            content.addView(emptyBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            for (TransferRecord rec : activeList) {
                content.addView(makeTransferRecordRow(ctx, rec));
            }
        }

        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Floating Scroll-Edge Glass Header
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(pL, pT, pR, UuTheme.dp(ctx, 12));
        header.setBackground(LiquidGlass.floatingHeaderBackdrop());

        TextView back = LiquidGlass.headerBackButton(ctx, L10n.tr("返回"), this::closePage);
        header.addView(back);

        LinearLayout titleCol = new LinearLayout(ctx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(UuTheme.dp(ctx, 10), 0, UuTheme.dp(ctx, 8), 0);
        titleCol.addView(UuTheme.label(ctx, L10n.tr("文件传输"), 17f, UuTheme.TEXT_PRIMARY_LIGHT, true));
        if (!hostDisplayName.isEmpty()) {
            TextView sub = UuTheme.label(ctx, L10n.format("正在与 {0} 互传文件", hostDisplayName), 11.5f, UuTheme.TEXT_SECONDARY_LIGHT, false);
            sub.setSingleLine(true);
            titleCol.addView(sub);
        }
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = LiquidGlass.headerCloseButton(ctx, this::closePage);
        header.addView(close);

        frame.addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP));
        addView(frame, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private View makeActionCard(Context ctx, int iconRes, String title, String subtitle,
                                boolean enabled, Runnable onClick) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        int p = UuTheme.dp(ctx, 10);
        card.setPadding(p, UuTheme.dp(ctx, 13), p, UuTheme.dp(ctx, 13));
        card.setBackground(LiquidGlass.heroCardGlass(ctx, LiquidGlass.R_LG));
        card.setClipToOutline(true);
        card.setAlpha(enabled ? 1.0f : 0.45f);
        if (enabled) LiquidGlass.attachPressFeedback(card, false);

        FrameLayout badge = new FrameLayout(ctx);
        badge.setBackground(UuTheme.circle(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, enabled ? 0.14f : 0.06f), 0, 0));
        ImageView iv = UuTheme.iconView(ctx, iconRes, enabled ? LiquidGlass.ACCENT_BLUE : LiquidGlass.INK_TERTIARY, 21);
        badge.addView(iv, new FrameLayout.LayoutParams(UuTheme.dp(ctx, 21), UuTheme.dp(ctx, 21), Gravity.CENTER));
        card.addView(badge, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 40), UuTheme.dp(ctx, 40)));

        TextView t = UuTheme.label(ctx, title, 12.5f, UuTheme.TEXT_PRIMARY_LIGHT, true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = UuTheme.dp(ctx, 6);
        card.addView(t, tLp);

        TextView sub = UuTheme.label(ctx, subtitle, 10.5f, UuTheme.TEXT_SECONDARY_LIGHT, false);
        sub.setGravity(Gravity.CENTER);
        sub.setSingleLine(true);
        card.addView(sub);

        if (enabled) {
            card.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                onClick.run();
            });
        }
        return card;
    }

    private static final class TransferRowViews {
        final TransferRecord record;
        final TextView statusTv;
        final ProgressBar progressBar;
        boolean completed;
        boolean failed;
        TransferRowViews(TransferRecord rec, TextView statusTv, ProgressBar progressBar) {
            this.record = rec;
            this.statusTv = statusTv;
            this.progressBar = progressBar;
            this.completed = rec.isCompleted();
            this.failed = rec.failed;
        }
    }
    private final List<TransferRowViews> boundTransferRows = new ArrayList<>();
    private final TextView[] boundTabLabels = new TextView[3];
    private int lastTransferCount = -1, lastReceivedCount = -1, lastSentCount = -1;

    private boolean tryUpdateTransferRowsInPlace() {
        if (browsingRemotePc || boundTransferRows.isEmpty()) return false;
        List<TransferRecord> transferring = new ArrayList<>();
        List<TransferRecord> received = new ArrayList<>();
        List<TransferRecord> sent = new ArrayList<>();
        for (TransferRecord r : records) {
            if (!r.isCompleted() && !r.failed) transferring.add(r);
            else if (!r.sending) received.add(r);
            else sent.add(r);
        }
        if (transferring.size() != lastTransferCount
                || received.size() != lastReceivedCount
                || sent.size() != lastSentCount) {
            return false;
        }
        List<TransferRecord> activeList = (activeTab == 0) ? transferring : ((activeTab == 1) ? received : sent);
        if (activeList.size() != boundTransferRows.size()) return false;
        for (int i = 0; i < activeList.size(); i++) {
            TransferRecord rec = activeList.get(i);
            TransferRowViews holder = boundTransferRows.get(i);
            if (holder.record != rec || holder.completed != rec.isCompleted() || holder.failed != rec.failed) {
                return false;
            }
            int pct = (int) Math.round(rec.progress * 100.0);
            if (holder.progressBar != null) {
                holder.progressBar.setProgress(pct);
            }
            if (!rec.isCompleted() && !rec.failed) {
                holder.statusTv.setText(L10n.format(rec.sending ? "正在发送 · {0}%" : "正在接收 · {0}%", pct));
            }
        }
        return true;
    }

    void onFilesChanged() {
        if (!isPageOpen()) return;
        if (tryUpdateTransferRowsInPlace()) return;
        render();
    }

    private SessionFiles.Transfer findRetryableTransfer(TransferRecord rec) {
        if (session == null || session.files == null || !rec.sending || !rec.failed) return null;
        for (int i = session.files.size() - 1; i >= 0; i--) {
            SessionFiles.Transfer t = session.files.get(i);
            if (t.sending() && t.state == SessionFiles.State.FAILED && rec.name.equals(t.name)) {
                return t;
            }
        }
        return null;
    }

    private View makeTransferRecordRow(Context ctx, TransferRecord rec) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int p = UuTheme.dp(ctx, 12);
        card.setPadding(p, p, p, p);
        card.setBackground(LiquidGlass.insetCardDrawable(ctx, LiquidGlass.R_LG));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UuTheme.dp(ctx, 8);
        card.setLayoutParams(lp);

        LinearLayout infoCol = new LinearLayout(ctx);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.addView(UuTheme.label(ctx, rec.name, 13.5f, UuTheme.TEXT_PRIMARY_LIGHT, true));

        int pct = (int) Math.round(rec.progress * 100.0);
        String statusText = rec.failed ? L10n.tr("传输失败")
                : (rec.isCompleted() ? L10n.tr(rec.sending ? "已发送至电脑" : "已接收完成")
                : L10n.format(rec.sending ? "正在发送 · {0}%" : "正在接收 · {0}%", pct));
        TextView st = UuTheme.label(ctx, statusText, 11.5f,
                rec.failed ? UuTheme.DANGER_RED : UuTheme.TEXT_SECONDARY_LIGHT, false);
        LiquidGlass.setTabular(st);
        infoCol.addView(st);

        ProgressBar bar = null;
        if (!rec.isCompleted() && !rec.failed) {
            bar = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(pct);
            bar.setProgressTintList(ColorStateList.valueOf(LiquidGlass.ACCENT_BLUE));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 6));
            bLp.topMargin = UuTheme.dp(ctx, 5);
            infoCol.addView(bar, bLp);
        }
        boundTransferRows.add(new TransferRowViews(rec, st, bar));
        card.addView(infoCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (rec.failed && rec.sending && !session.isViewOnly()) {
            SessionFiles.Transfer retryTarget = findRetryableTransfer(rec);
            if (retryTarget != null) {
                TextView retryBtn = UuTheme.pillButton(ctx, L10n.tr("重试"), true, () -> {
                    rec.failed = false;
                    rec.progress = 0.0;
                    session.retryFile(retryTarget);
                    render();
                });
                card.addView(retryBtn);
            }
        } else if (!rec.sending && rec.receivedFile != null && rec.receivedFile.exists()) {
            TextView saveBtn = UuTheme.pillButton(ctx, L10n.tr(rec.savedOnce ? "再次保存" : "保存到本机"), !rec.savedOnce, () -> {
                if (rec.savedOnce) {
                    new LiquidGlass.GlassDialog(ctx, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                            .setTitle(L10n.tr("重复导出确认"))
                            .setMessage(L10n.tr("该文件已导出保存过一次，是否再次保存到本机目录？"))
                            .setNegative(L10n.tr("取消"), null)
                            .setPositive(L10n.tr("再次保存"), () -> hostActions.onSaveReceivedFile(rec.receivedFile))
                            .show();
                } else {
                    rec.savedOnce = true;
                    hostActions.onSaveReceivedFile(rec.receivedFile);
                    render();
                }
            });
            card.addView(saveBtn);
        }
        return card;
    }

    // =========================================================================
    // Remote PC Directory Browser ("从电脑下载文件到手机")
    // =========================================================================
    private void renderRemotePcBrowser() {
        Context ctx = getContext();
        int pL = padL(ctx), pR = padR(ctx), pT = padT(ctx), pB = padB(ctx);

        FrameLayout frame = new FrameLayout(ctx);

        boundTransferRows.clear();
        TextView[] selCounterHolder = new TextView[1];
        TextView[] dlBtnHolder = new TextView[1];
        Runnable updateSelectionFooter = () -> {
            if (selCounterHolder[0] != null) {
                selCounterHolder[0].setText(L10n.format("已选择 {0} 项", selectedRemotePaths.size()));
            }
            if (dlBtnHolder[0] != null) {
                boolean canDlNow = !selectedRemotePaths.isEmpty() && !session.isViewOnly();
                dlBtnHolder[0].setAlpha(canDlNow ? 1.0f : 0.48f);
                dlBtnHolder[0].setEnabled(canDlNow);
            }
        };

        // Edge-to-edge Directory List scrolling beneath floating header & sticky bottom bar
        ScrollView scroll = new ScrollView(ctx);
        scroll.setClipToPadding(false);
        activeBrowserScroll = scroll;

        LinearLayout listCol = new LinearLayout(ctx);
        listCol.setOrientation(LinearLayout.VERTICAL);
        listCol.setPadding(pL, pT + UuTheme.dp(ctx, 102), pR, pB + UuTheme.dp(ctx, 74));

        if (listLoading) {
            TextView loading = UuTheme.label(ctx, L10n.tr("正在读取远端电脑目录…"), 13.5f, UuTheme.TEXT_SECONDARY_LIGHT, false);
            loading.setGravity(Gravity.CENTER);
            loading.setPadding(0, UuTheme.dp(ctx, 44), 0, UuTheme.dp(ctx, 44));
            listCol.addView(loading);
        } else if (!listError.isEmpty()) {
            LinearLayout errBox = new LinearLayout(ctx);
            errBox.setOrientation(LinearLayout.VERTICAL);
            errBox.setGravity(Gravity.CENTER);
            errBox.setPadding(UuTheme.dp(ctx, 16), UuTheme.dp(ctx, 36), UuTheme.dp(ctx, 16), UuTheme.dp(ctx, 36));
            TextView err = UuTheme.label(ctx, listError, 13.5f, UuTheme.DANGER_RED, false);
            err.setGravity(Gravity.CENTER);
            errBox.addView(err);
            TextView retryBtn = UuTheme.pillButton(ctx, L10n.tr("重试"), false, () ->
                    requestRemoteDirectory(isAtRoots() ? "@roots" : currentRemotePath, false));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-2, -2);
            rLp.topMargin = UuTheme.dp(ctx, 12);
            errBox.addView(retryBtn, rLp);
            listCol.addView(errBox);
        } else if (currentEntries.length() == 0) {
            TextView empty = UuTheme.label(ctx, L10n.tr("此目录为空"), 13.5f, UuTheme.TEXT_SECONDARY_LIGHT, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, UuTheme.dp(ctx, 44), 0, UuTheme.dp(ctx, 44));
            listCol.addView(empty);
        } else {
            for (int i = 0; i < currentEntries.length(); i++) {
                JSONObject entry = currentEntries.optJSONObject(i);
                if (entry == null) continue;
                String name = entry.optString("name", "");
                String rawPath = entry.optString("path", "");
                String kind = entry.optString("kind", "");
                boolean roots = isAtRoots();
                String fullPath = rawPath;
                if (fullPath.isEmpty() && !name.isEmpty()) {
                    if (roots) {
                        fullPath = name;
                    } else {
                        boolean winSep = currentRemotePath.contains("\\")
                                || (currentRemotePath.length() >= 2 && currentRemotePath.charAt(1) == ':');
                        char sep = winSep ? '\\' : '/';
                        boolean hasEndSep = currentRemotePath.endsWith("/") || currentRemotePath.endsWith("\\");
                        fullPath = hasEndSep ? (currentRemotePath + name) : (currentRemotePath + sep + name);
                    }
                }
                boolean isDir = entry.optBoolean("directory", false)
                        || entry.optBoolean("is_dir", false)
                        || "dir".equalsIgnoreCase(kind)
                        || "directory".equalsIgnoreCase(kind)
                        || "drive".equalsIgnoreCase(kind)
                        || "root".equalsIgnoreCase(kind)
                        || roots;
                long sizeBytes = entry.optLong("size", -1);
                final String targetPath = fullPath;
                final boolean selected = selectedRemotePaths.contains(targetPath);

                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(UuTheme.dp(ctx, 50));
                int rp = UuTheme.dp(ctx, 12);
                row.setPadding(rp, UuTheme.dp(ctx, 9), rp, UuTheme.dp(ctx, 9));
                row.setBackground(selected
                        ? UuTheme.roundRect(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.13f),
                                UuTheme.dpF(ctx, LiquidGlass.R_LG), Math.max(1, UuTheme.dp(ctx, 1f)),
                                LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.65f))
                        : LiquidGlass.insetCardDrawable(ctx, LiquidGlass.R_LG));
                LiquidGlass.attachPressFeedback(row, false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = UuTheme.dp(ctx, 7);
                row.setLayoutParams(rowLp);

                CheckBox rowCheck = null;
                if (!isDir && !targetPath.isEmpty()) {
                    CheckBox cb = new CheckBox(ctx);
                    cb.setButtonTintList(ColorStateList.valueOf(LiquidGlass.ACCENT_BLUE));
                    cb.setChecked(selected);
                    cb.setClickable(false);
                    cb.setFocusable(false);
                    row.addView(cb);
                    rowCheck = cb;
                }

                ImageView ic = UuTheme.iconView(ctx,
                        isDir ? R.drawable.uu_ic_folder : R.drawable.uu_ic_file_transfer,
                        isDir ? LiquidGlass.ACCENT_BLUE : UuTheme.TEXT_SECONDARY_LIGHT, 20);
                row.addView(ic);

                LinearLayout meta = new LinearLayout(ctx);
                meta.setOrientation(LinearLayout.VERTICAL);
                meta.setPadding(UuTheme.dp(ctx, 10), 0, UuTheme.dp(ctx, 8), 0);
                meta.addView(UuTheme.label(ctx, name.isEmpty() ? targetPath : name, 13.5f, UuTheme.TEXT_PRIMARY_LIGHT, isDir));
                if (!isDir && sizeBytes >= 0) {
                    TextView sz = UuTheme.label(ctx, formatBytes(sizeBytes), 11f, UuTheme.TEXT_SECONDARY_LIGHT, false);
                    LiquidGlass.setTabular(sz);
                    meta.addView(sz);
                }
                row.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (isDir) {
                    TextView openTv = UuTheme.label(ctx, "›", 18, LiquidGlass.ACCENT_BLUE, true);
                    row.addView(openTv);
                    row.setOnClickListener(v -> {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        requestRemoteDirectory(targetPath, true);
                    });
                } else {
                    final CheckBox cbRef = rowCheck;
                    row.setOnClickListener(v -> {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        boolean nowSelected;
                        if (selectedRemotePaths.contains(targetPath)) {
                            selectedRemotePaths.remove(targetPath);
                            nowSelected = false;
                        } else {
                            selectedRemotePaths.add(targetPath);
                            nowSelected = true;
                        }
                        if (cbRef != null) cbRef.setChecked(nowSelected);
                        row.setBackground(nowSelected
                                ? UuTheme.roundRect(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.13f),
                                        UuTheme.dpF(ctx, LiquidGlass.R_LG), Math.max(1, UuTheme.dp(ctx, 1f)),
                                        LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.65f))
                                : LiquidGlass.insetCardDrawable(ctx, LiquidGlass.R_LG));
                        updateSelectionFooter.run();
                    });
                }
                listCol.addView(row);
            }
        }

        scroll.addView(listCol, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (savedBrowserScrollY > 0) {
            final int restoreY = savedBrowserScrollY;
            scroll.post(() -> scroll.scrollTo(0, restoreY));
        }
        frame.addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Floating Top Bar + Clickable Path Breadcrumb Strip
        LinearLayout topChrome = new LinearLayout(ctx);
        topChrome.setOrientation(LinearLayout.VERTICAL);
        topChrome.setPadding(pL, pT, pR, UuTheme.dp(ctx, 10));
        topChrome.setBackground(LiquidGlass.floatingHeaderBackdrop());

        LinearLayout headerRow = new LinearLayout(ctx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView backBtn = LiquidGlass.headerBackButton(ctx, L10n.tr(isAtRoots() ? "传输页" : "上一级"), this::navigateUpOrBack);
        headerRow.addView(backBtn);

        TextView titleTv = UuTheme.label(ctx, L10n.tr("远程电脑文件"), 16f, UuTheme.TEXT_PRIMARY_LIGHT, true);
        titleTv.setSingleLine(true);
        titleTv.setPadding(UuTheme.dp(ctx, 10), 0, UuTheme.dp(ctx, 8), 0);
        headerRow.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView refBtn = UuTheme.pillButton(ctx, L10n.tr("刷新"), false, () ->
                requestRemoteDirectory(isAtRoots() ? "@roots" : currentRemotePath, false));
        headerRow.addView(refBtn);

        TextView closeBtn = LiquidGlass.headerCloseButton(ctx, this::closePage);
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(UuTheme.dp(ctx, 42), UuTheme.dp(ctx, 42));
        clLp.leftMargin = UuTheme.dp(ctx, 8);
        headerRow.addView(closeBtn, clLp);

        topChrome.addView(headerRow);

        // Clickable Horizontal Path Breadcrumbs
        HorizontalScrollView crumbScroll = new HorizontalScrollView(ctx);
        crumbScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout crumbRow = new LinearLayout(ctx);
        crumbRow.setOrientation(LinearLayout.HORIZONTAL);
        crumbRow.setGravity(Gravity.CENTER_VERTICAL);
        List<BreadcrumbSegment> crumbs = buildBreadcrumbs();
        for (int i = 0; i < crumbs.size(); i++) {
            final BreadcrumbSegment seg = crumbs.get(i);
            final boolean isLast = (i == crumbs.size() - 1);
            TextView chip = UuTheme.label(ctx, seg.title, 12f,
                    isLast ? UuTheme.TEXT_PRIMARY_LIGHT : LiquidGlass.ACCENT_BLUE, isLast);
            chip.setSingleLine(true);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(UuTheme.dp(ctx, 30));
            chip.setPadding(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 4), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 4));
            chip.setBackground(UuTheme.roundRect(
                    isLast ? LiquidGlass.INSET_CARD : LiquidGlass.CHIP_SURFACE,
                    UuTheme.dpF(ctx, 999), Math.max(1, UuTheme.dp(ctx, 0.5f)), LiquidGlass.CARD_STROKE));
            if (!isLast) {
                LiquidGlass.attachPressFeedback(chip, false);
                chip.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    navigateToBreadcrumb(seg.path);
                });
            }
            crumbRow.addView(chip);
            if (!isLast) {
                TextView sepTv = UuTheme.label(ctx, " › ", 12f, LiquidGlass.INK_TERTIARY, true);
                crumbRow.addView(sepTv);
            }
        }
        crumbScroll.addView(crumbRow);
        crumbScroll.post(() -> crumbScroll.fullScroll(HorizontalScrollView.FOCUS_RIGHT));
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.topMargin = UuTheme.dp(ctx, 8);
        topChrome.addView(crumbScroll, csLp);

        frame.addView(topChrome, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Floating Bottom Glass Download Action Bar
        LinearLayout bottomBar = new LinearLayout(ctx);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(UuTheme.dp(ctx, 14), UuTheme.dp(ctx, 9), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 9));
        bottomBar.setBackground(LiquidGlass.heroCardGlass(ctx, LiquidGlass.R_XL));
        bottomBar.setClipToOutline(true);

        TextView selTv = UuTheme.label(ctx, L10n.format("已选择 {0} 项", selectedRemotePaths.size()),
                13, UuTheme.TEXT_PRIMARY_LIGHT, true);
        LiquidGlass.setTabular(selTv);
        selCounterHolder[0] = selTv;
        bottomBar.addView(selTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        boolean canDl = !selectedRemotePaths.isEmpty() && !session.isViewOnly();
        TextView dlBtn = UuTheme.pillButton(ctx, L10n.tr("下载选中文件"), true, () -> {
            if (selectedRemotePaths.isEmpty() || session.isViewOnly()) return;
            List<String> paths = new ArrayList<>(selectedRemotePaths);
            session.downloadRemoteFiles(paths, reqId -> {
                if (reqId <= 0) {
                    hostActions.onToast(L10n.tr("发起远端下载失败，请确认连接正常"));
                }
            });
        });
        dlBtn.setAlpha(canDl ? 1.0f : 0.48f);
        dlBtn.setEnabled(canDl);
        dlBtnHolder[0] = dlBtn;
        bottomBar.addView(dlBtn);

        LayoutParams bbLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        bbLp.leftMargin = pL;
        bbLp.rightMargin = pR;
        bbLp.bottomMargin = pB;
        frame.addView(bottomBar, bbLp);

        addView(frame, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}
