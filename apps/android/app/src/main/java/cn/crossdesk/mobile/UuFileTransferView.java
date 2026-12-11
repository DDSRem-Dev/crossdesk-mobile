package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * M7 Layer 7 UU Full-Screen Light-Theme File Transfer Page & Remote PC Directory Browser:
 * - 3 Action Cards: 发送照片＆视频 | 发送文件 | 从电脑下载文件到手机 (Remote PC Directory Browser over "file_browser" v1)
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

    private final NativeSession session;
    private final HostActions hostActions;

    private final List<TransferRecord> records = new ArrayList<>();
    private final Set<String> selectedRemotePaths = new HashSet<>();

    private boolean isOpen = false;
    private boolean browsingRemotePc = false;
    private int activeTab = 0; // 0=传输中, 1=已接收, 2=已发送
    private String hostDisplayName = "";

    // Remote PC Directory Browser State
    private int activeListRequestId = 0;
    private boolean listLoading = false;
    private String currentRemotePath = "";
    private String parentRemotePath = "";
    private String listError = "";
    private JSONArray currentEntries = new JSONArray();

    UuFileTransferView(Context context, NativeSession session, HostActions hostActions) {
        super(context);
        this.session = session;
        this.hostActions = hostActions;
        setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.BRAND_BLUE));
        setClickable(true);
        setElevation(UuTheme.dpF(context, 18));
        setVisibility(GONE);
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
        setVisibility(VISIBLE);
        render();
        hostActions.onPageStateChanged(true);
    }

    void closePage() {
        cancelActiveListIfNeeded();
        browsingRemotePc = false;
        isOpen = false;
        removeAllViews();
        setVisibility(GONE);
        hostActions.onPageStateChanged(false);
    }

    boolean handleBackPressed() {
        if (!isOpen) return false;
        if (browsingRemotePc) {
            cancelActiveListIfNeeded();
            browsingRemotePc = false;
            render();
            return true;
        }
        closePage();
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
                currentRemotePath = event.optString("path", currentRemotePath);
                parentRemotePath = event.optString("parent", "");
                currentEntries = event.optJSONArray("entries");
                if (currentEntries == null) currentEntries = new JSONArray();
                listError = "";
            } else {
                listError = "无法读取该远端目录 (" + event.optString("error", "访问受限") + ")";
                currentEntries = new JSONArray();
            }
            if (isOpen && browsingRemotePc) render();
        } else if ("download_queued".equals(evType)) {
            if (event.optBoolean("ok", false)) {
                hostActions.onToast("已向被控端发起下载，请在“传输中 / 已接收”查看");
                browsingRemotePc = false;
                activeTab = 0;
                if (isOpen) render();
            } else {
                hostActions.onToast("下载请求失败：" + event.optString("error", "远端拒绝"));
            }
        } else if ("download_notice".equals(evType)) {
            if (!event.optBoolean("ok", true)) {
                hostActions.onToast("远端文件下载中断：" + event.optString("error", ""));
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

    private void requestRemoteDirectory(String path) {
        if (!session.supportsFileBrowser()) {
            listError = "当前被控端版本暂未开启远端目录浏览功能";
            listLoading = false;
            render();
            return;
        }
        cancelActiveListIfNeeded();
        selectedRemotePaths.clear();
        listLoading = true;
        listError = "";
        render();
        session.listRemoteDirectory(path, reqId -> {
            if (reqId <= 0) {
                listLoading = false;
                listError = "目录请求发送失败，请重试";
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
        removeAllViews();
        if (browsingRemotePc) {
            renderRemotePcBrowser();
        } else {
            renderTransferMainPage();
        }
    }

    private void renderTransferMainPage() {
        Context ctx = getContext();
        LinearLayout page = new LinearLayout(ctx);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = UuTheme.dp(ctx, 14);
        page.setPadding(pad, UuTheme.dp(ctx, 10), pad, UuTheme.dp(ctx, 10));

        // Header
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = UuTheme.label(ctx, "‹ 返回远控", 14, UuTheme.BRAND_BLUE, true);
        back.setPadding(UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 6));
        back.setOnClickListener(v -> closePage());
        top.addView(back);

        String titleStr = "文件传输" + (hostDisplayName.isEmpty() ? "" : (" · " + hostDisplayName));
        TextView title = UuTheme.label(ctx, titleStr, 16, UuTheme.TEXT_PRIMARY_LIGHT, true);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(top);
        page.addView(UuTheme.divider(ctx, false));

        // 3 Top Action Cards (Report 27 §12.1)
        LinearLayout cardsRow = new LinearLayout(ctx);
        cardsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = UuTheme.dp(ctx, 10);
        crLp.bottomMargin = UuTheme.dp(ctx, 10);

        boolean canSend = !session.isViewOnly();
        cardsRow.addView(makeActionCard(ctx, R.drawable.uu_ic_photo, "发送照片＆视频", "从手机相册选择", canSend, () -> {
            if (canSend) hostActions.onPickPhotosAndVideos();
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View g1 = new View(ctx);
        cardsRow.addView(g1, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 8), 1));

        cardsRow.addView(makeActionCard(ctx, R.drawable.uu_ic_folder, "发送文件", "浏览本机文档", canSend, () -> {
            if (canSend) hostActions.onPickAnyFile();
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View g2 = new View(ctx);
        cardsRow.addView(g2, new LinearLayout.LayoutParams(UuTheme.dp(ctx, 8), 1));

        cardsRow.addView(makeActionCard(ctx, R.drawable.uu_ic_download, "从电脑下载", "浏览远端磁盘目录", canSend, () -> {
            if (!canSend) return;
            browsingRemotePc = true;
            requestRemoteDirectory("@roots");
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        page.addView(cardsRow, crLp);

        // 3 Task Tabs: 传输中 | 已接收 | 已发送
        List<TransferRecord> transferring = new ArrayList<>();
        List<TransferRecord> received = new ArrayList<>();
        List<TransferRecord> sent = new ArrayList<>();
        for (TransferRecord r : records) {
            if (!r.isCompleted() && !r.failed) transferring.add(r);
            else if (!r.sending) received.add(r);
            else sent.add(r);
        }

        LinearLayout tabRow = new LinearLayout(ctx);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        int tp = UuTheme.dp(ctx, 3);
        tabRow.setPadding(tp, tp, tp, tp);
        tabRow.setBackground(UuTheme.roundRect(LiquidGlass.SEGMENT_TRACK, UuTheme.dpF(ctx, LiquidGlass.R_MD),
                Math.max(1, UuTheme.dp(ctx, 0.5f)), LiquidGlass.CARD_STROKE));
        String[] tabNames = {
                "传输中 (" + transferring.size() + ")",
                "已接收 (" + received.size() + ")",
                "已发送 (" + sent.size() + ")"
        };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            boolean sel = (activeTab == i);
            TextView tab = UuTheme.label(ctx, tabNames[i], 12.5f,
                    sel ? LiquidGlass.INK_PRIMARY : UuTheme.TEXT_SECONDARY_LIGHT, sel);
            LiquidGlass.setTabular(tab);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 8));
            if (sel) {
                tab.setBackground(LiquidGlass.accentGlassButtonDrawable(ctx, LiquidGlass.ACCENT_BLUE, LiquidGlass.R_SM));
            }
            tab.setOnClickListener(v -> {
                activeTab = idx;
                render();
            });
            tabRow.addView(tab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        page.addView(tabRow);

        // Task List
        List<TransferRecord> activeList = (activeTab == 0) ? transferring : ((activeTab == 1) ? received : sent);
        ScrollView scroll = new ScrollView(ctx);
        LinearLayout listCol = new LinearLayout(ctx);
        listCol.setOrientation(LinearLayout.VERTICAL);
        listCol.setPadding(0, UuTheme.dp(ctx, 10), 0, UuTheme.dp(ctx, 10));

        if (activeList.isEmpty()) {
            TextView empty = UuTheme.label(ctx, "暂无传输记录", 13.5f, UuTheme.TEXT_SECONDARY_LIGHT, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, UuTheme.dp(ctx, 36), 0, UuTheme.dp(ctx, 36));
            listCol.addView(empty);
        } else {
            for (TransferRecord rec : activeList) {
                listCol.addView(makeTransferRecordRow(ctx, rec));
            }
        }

        scroll.addView(listCol);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addView(page, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private View makeActionCard(Context ctx, int iconRes, String title, String subtitle,
                                boolean enabled, Runnable onClick) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        int p = UuTheme.dp(ctx, 10);
        card.setPadding(p, UuTheme.dp(ctx, 12), p, UuTheme.dp(ctx, 12));
        card.setBackground(LiquidGlass.secondaryGlassButtonDrawable(ctx, LiquidGlass.R_LG));
        card.setAlpha(enabled ? 1.0f : 0.42f);
        if (enabled) LiquidGlass.attachPressFeedback(card, false);

        card.addView(UuTheme.iconView(ctx, iconRes, UuTheme.BRAND_BLUE, 24));
        TextView t = UuTheme.label(ctx, title, 12.5f, UuTheme.TEXT_PRIMARY_LIGHT, true);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = UuTheme.dp(ctx, 5);
        card.addView(t, tLp);

        TextView sub = UuTheme.label(ctx, subtitle, 10.5f, UuTheme.TEXT_SECONDARY_LIGHT, false);
        sub.setGravity(Gravity.CENTER);
        card.addView(sub);

        if (enabled) card.setOnClickListener(v -> onClick.run());
        return card;
    }

    private View makeTransferRecordRow(Context ctx, TransferRecord rec) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int p = UuTheme.dp(ctx, 11);
        card.setPadding(p, p, p, p);
        card.setBackground(LiquidGlass.insetCardDrawable(ctx, LiquidGlass.R_LG));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UuTheme.dp(ctx, 7);
        card.setLayoutParams(lp);

        LinearLayout infoCol = new LinearLayout(ctx);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.addView(UuTheme.label(ctx, rec.name, 13.5f, UuTheme.TEXT_PRIMARY_LIGHT, true));

        int pct = (int) Math.round(rec.progress * 100.0);
        String statusText = rec.failed ? "传输失败"
                : (rec.isCompleted() ? (rec.sending ? "已发送至电脑" : "已接收完成")
                : ((rec.sending ? "正在发送 · " : "正在接收 · ") + pct + "%"));
        infoCol.addView(UuTheme.label(ctx, statusText, 11.5f,
                rec.failed ? UuTheme.DANGER_RED : UuTheme.TEXT_SECONDARY_LIGHT, false));

        if (!rec.isCompleted() && !rec.failed) {
            ProgressBar bar = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(pct);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 6));
            bLp.topMargin = UuTheme.dp(ctx, 4);
            infoCol.addView(bar, bLp);
        }
        card.addView(infoCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!rec.sending && rec.receivedFile != null && rec.receivedFile.exists()) {
            TextView saveBtn = UuTheme.pillButton(ctx, rec.savedOnce ? "再次保存" : "保存到本机", true, () -> {
                if (rec.savedOnce) {
                    new LiquidGlass.GlassDialog(ctx, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                            .setTitle("重复导出确认")
                            .setMessage("该文件已导出保存过一次，是否再次保存到本机目录？")
                            .setNegative("取消", null)
                            .setPositive("再次保存", () -> hostActions.onSaveReceivedFile(rec.receivedFile))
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
        LinearLayout page = new LinearLayout(ctx);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = UuTheme.dp(ctx, 14);
        page.setPadding(pad, UuTheme.dp(ctx, 10), pad, UuTheme.dp(ctx, 10));

        // Top Navigation Bar
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = UuTheme.label(ctx, "‹ 返回传输", 13.5f, UuTheme.BRAND_BLUE, true);
        back.setPadding(UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 6));
        back.setOnClickListener(v -> {
            cancelActiveListIfNeeded();
            browsingRemotePc = false;
            render();
        });
        top.addView(back);

        String pathTitle = (currentRemotePath == null || currentRemotePath.isEmpty() || "@roots".equals(currentRemotePath))
                ? "电脑磁盘 / 根目录" : currentRemotePath;
        TextView pathTv = UuTheme.label(ctx, pathTitle, 13.5f, UuTheme.TEXT_PRIMARY_LIGHT, true);
        pathTv.setMaxLines(1);
        top.addView(pathTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView rootsBtn = UuTheme.pillButton(ctx, "磁盘列表", false, () -> requestRemoteDirectory("@roots"));
        top.addView(rootsBtn);

        if (parentRemotePath != null && !parentRemotePath.isEmpty()) {
            TextView upBtn = UuTheme.pillButton(ctx, "上级目录", false, () -> requestRemoteDirectory(parentRemotePath));
            LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            uLp.leftMargin = UuTheme.dp(ctx, 6);
            top.addView(upBtn, uLp);
        }

        TextView refBtn = UuTheme.pillButton(ctx, "刷新", false, () ->
                requestRemoteDirectory(currentRemotePath.isEmpty() ? "@roots" : currentRemotePath));
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.leftMargin = UuTheme.dp(ctx, 6);
        top.addView(refBtn, rLp);

        page.addView(top);
        page.addView(UuTheme.divider(ctx, false));

        // Directory Content List
        ScrollView scroll = new ScrollView(ctx);
        LinearLayout listCol = new LinearLayout(ctx);
        listCol.setOrientation(LinearLayout.VERTICAL);
        listCol.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 8));

        if (listLoading) {
            TextView loading = UuTheme.label(ctx, "正在读取远端电脑目录…", 13.5f, UuTheme.TEXT_SECONDARY_LIGHT, false);
            loading.setGravity(Gravity.CENTER);
            loading.setPadding(0, UuTheme.dp(ctx, 36), 0, UuTheme.dp(ctx, 36));
            listCol.addView(loading);
        } else if (!listError.isEmpty()) {
            TextView err = UuTheme.label(ctx, listError, 13.5f, UuTheme.DANGER_RED, false);
            err.setGravity(Gravity.CENTER);
            err.setPadding(0, UuTheme.dp(ctx, 36), 0, UuTheme.dp(ctx, 36));
            listCol.addView(err);
        } else if (currentEntries.length() == 0) {
            TextView empty = UuTheme.label(ctx, "此目录为空", 13.5f, UuTheme.TEXT_SECONDARY_LIGHT, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, UuTheme.dp(ctx, 36), 0, UuTheme.dp(ctx, 36));
            listCol.addView(empty);
        } else {
            for (int i = 0; i < currentEntries.length(); i++) {
                JSONObject entry = currentEntries.optJSONObject(i);
                if (entry == null) continue;
                String name = entry.optString("name", "");
                String rawPath = entry.optString("path", "");
                String kind = entry.optString("kind", "");
                boolean isRoots = "@roots".equals(currentRemotePath) || currentRemotePath.isEmpty();
                String fullPath = rawPath;
                if (fullPath.isEmpty() && !name.isEmpty()) {
                    if (isRoots) {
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
                        || isRoots;
                long sizeBytes = entry.optLong("size", -1);
                final String targetPath = fullPath;

                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                int rp = UuTheme.dp(ctx, 10);
                row.setPadding(rp, UuTheme.dp(ctx, 9), rp, UuTheme.dp(ctx, 9));
                row.setBackground(LiquidGlass.insetCardDrawable(ctx, LiquidGlass.R_MD));
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = UuTheme.dp(ctx, 6);
                row.setLayoutParams(rowLp);

                if (!isDir && !targetPath.isEmpty()) {
                    CheckBox cb = new CheckBox(ctx);
                    cb.setButtonTintList(ColorStateList.valueOf(LiquidGlass.ACCENT_BLUE));
                    cb.setChecked(selectedRemotePaths.contains(targetPath));
                    cb.setOnCheckedChangeListener((b, checked) -> {
                        if (checked) selectedRemotePaths.add(targetPath);
                        else selectedRemotePaths.remove(targetPath);
                        render();
                    });
                    row.addView(cb);
                }

                ImageView ic = UuTheme.iconView(ctx,
                        isDir ? R.drawable.uu_ic_folder : R.drawable.uu_ic_file_transfer,
                        isDir ? UuTheme.BRAND_BLUE : UuTheme.TEXT_SECONDARY_LIGHT, 20);
                row.addView(ic);

                LinearLayout meta = new LinearLayout(ctx);
                meta.setOrientation(LinearLayout.VERTICAL);
                meta.setPadding(UuTheme.dp(ctx, 10), 0, UuTheme.dp(ctx, 8), 0);
                meta.addView(UuTheme.label(ctx, name.isEmpty() ? targetPath : name, 13.5f, UuTheme.TEXT_PRIMARY_LIGHT, isDir));
                if (!isDir && sizeBytes >= 0) {
                    meta.addView(UuTheme.label(ctx, formatBytes(sizeBytes), 11f, UuTheme.TEXT_SECONDARY_LIGHT, false));
                }
                row.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (isDir) {
                    TextView openTv = UuTheme.label(ctx, "打开 ›", 12, UuTheme.BRAND_BLUE, true);
                    row.addView(openTv);
                    row.setOnClickListener(v -> requestRemoteDirectory(targetPath));
                } else {
                    row.setOnClickListener(v -> {
                        if (selectedRemotePaths.contains(targetPath)) selectedRemotePaths.remove(targetPath);
                        else selectedRemotePaths.add(targetPath);
                        render();
                    });
                }
                listCol.addView(row);
            }
        }

        scroll.addView(listCol);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Sticky Bottom Download Action Bar
        LinearLayout bottomBar = new LinearLayout(ctx);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(0, UuTheme.dp(ctx, 8), 0, 0);

        bottomBar.addView(UuTheme.label(ctx, "已选择 " + selectedRemotePaths.size() + " 项",
                13, UuTheme.TEXT_PRIMARY_LIGHT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        boolean canDl = !selectedRemotePaths.isEmpty() && !session.isViewOnly();
        TextView dlBtn = UuTheme.pillButton(ctx, "下载选中文件到手机", canDl, () -> {
            if (!canDl) return;
            List<String> paths = new ArrayList<>(selectedRemotePaths);
            session.downloadRemoteFiles(paths, reqId -> {
                if (reqId <= 0) {
                    hostActions.onToast("发起远端下载失败，请确认连接正常");
                }
            });
        });
        bottomBar.addView(dlBtn);
        page.addView(bottomBar);

        addView(page, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}
