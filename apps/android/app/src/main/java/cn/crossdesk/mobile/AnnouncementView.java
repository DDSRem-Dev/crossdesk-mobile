package cn.crossdesk.mobile;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.Consumer;
import static cn.crossdesk.mobile.MobileUi.DANGER_FILL;

/** Grouped announcement list and plain-text detail styled with Liquid Glass & Dark Micro-Aurora. */
@android.annotation.SuppressLint("ViewConstructor")
final class AnnouncementView extends ScrollView {
    private final MobileUi ui;
    private final AnnouncementInbox inbox;
    private final LinearLayout content;
    private final Consumer<AnnouncementInbox.Item> open;
    private final Runnable authorize;
    private final boolean detail;
    final long id, revision;
    private final SimpleDateFormat dates = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
    private TextView countLabel;
    private Dialog deleteDialog;
    private float downX, downY;
    private boolean pulling, canPull;
    private final int slop;

    AnnouncementView(MobileUi ui, AnnouncementInbox inbox, AnnouncementInbox.Item selected,
                     Consumer<AnnouncementInbox.Item> open, Runnable authorize) {
        super(ui.context);
        this.ui = ui;
        this.inbox = inbox;
        this.open = open;
        this.authorize = authorize;
        detail = selected != null;
        id = detail ? selected.id : 0;
        revision = detail ? selected.revision : 0;
        slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        setId(R.id.page_scroll);
        setFillViewport(true);
        setScrollBarStyle(SCROLLBARS_OUTSIDE_OVERLAY);
        setBackgroundColor(Color.TRANSPARENT);
        content = ui.column();
        content.setPadding(ui.dp(20), ui.dp(detail ? 16 : 12), ui.dp(20), ui.dp(28));
        addView(content, new ScrollView.LayoutParams(-1, -2));
        setOnScrollChangeListener((v, x, y, oldX, oldY) -> { if (y > oldY) loadVisiblePage(); });
        render();
    }

    void render() {
        int y = getScrollY();
        content.removeAllViews();
        countLabel = null;
        if (detail) renderDetail(); else renderList();
        post(() -> { if (isAttachedToWindow()) { scrollTo(0, y); loadVisiblePage(); } });
    }

    private String date(AnnouncementInbox.Item item) { return dates.format(new Date(item.updatedAt * 1000)); }

    private TextView message(String value, int color) {
        TextView text = ui.text(value, 13, false);
        text.setTextColor(color);
        text.setLineSpacing(ui.dp(3), 1);
        return text;
    }
    private void renderList() {
        if (inbox.readSaveFailed) { content.addView(message(L10n.tr("无法保存本地阅读状态，请重试。"), ui.red)); ui.gap(content, 12); }
        if (inbox.deleteFailed) { content.addView(message(L10n.tr("无法删除这条公告，请重试。"), ui.red)); ui.gap(content, 12); }
        if (!inbox.isConnected()) {
            LinearLayout banner = ui.column();
            ui.card(banner, LiquidGlass.R_LG);
            banner.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
            banner.addView(message(L10n.tr("连接服务器后可获取最新公告。"), ui.secondary));
            ui.gap(banner, 10);
            banner.addView(ui.primary(L10n.tr("连接服务器"), authorize), ui.size(-1, LiquidGlass.H_MD));
            content.addView(banner);
            ui.gap(content, 12);
        } else if (inbox.failed) {
            LinearLayout error = ui.row();
            ui.card(error, LiquidGlass.R_LG);
            error.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
            error.addView(message(L10n.tr("公告加载失败，请重试。"), ui.warning), new LinearLayout.LayoutParams(0, -2, 1));
            error.addView(LiquidGlass.secondaryButton(getContext(), L10n.tr("重试"), true, inbox::refresh), ui.size(72, LiquidGlass.H_MD));
            content.addView(error);
            ui.gap(content, 12);
        }
        LinearLayout header = ui.row();
        header.setPaddingRelative(ui.dp(6), 0, ui.dp(6), 0);
        header.setMinimumHeight(ui.dp(40));
        countLabel = ui.text(L10n.format("共 {0} 条 · {1} 条未读", inbox.total, inbox.unread), 12, false);
        countLabel.setTextColor(ui.secondary);
        LiquidGlass.setTabular(countLabel);
        header.addView(countLabel, new LinearLayout.LayoutParams(0, -2, 1));
        if (inbox.unread > 0) {
            TextView readAll = ui.action(L10n.tr("全部已读"), ui.blue, inbox::markAllRead);
            readAll.setTextSize(13);
            readAll.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            readAll.setPaddingRelative(ui.dp(8), 0, 0, 0);
            header.addView(readAll, new LinearLayout.LayoutParams(-2, -2));
        }
        content.addView(header, ui.size(-1, -2));

        LinearLayout card = ui.column();
        ui.card(card, LiquidGlass.R_LG);
        content.addView(card);
        for (AnnouncementInbox.Item item : inbox.items) {
            if (card.getChildCount() > 0) ui.divider(card);
            card.addView(itemRow(item), ui.size(-1, -2));
        }
        if (inbox.loading) {
            LinearLayout loading = ui.row();
            loading.setGravity(Gravity.CENTER);
            loading.setPadding(0, ui.dp(20), 0, ui.dp(20));
            ProgressBar spinner = new ProgressBar(getContext());
            spinner.setIndeterminateTintList(ColorStateList.valueOf(ui.blue));
            loading.addView(spinner, ui.size(20, 20));
            TextView label = message(L10n.tr("加载中…"), ui.secondary);
            label.setPadding(ui.dp(10), 0, 0, 0);
            loading.addView(label);
            card.addView(loading);
        } else if (inbox.items.size() < inbox.total && !inbox.failed) {
            TextView more = ui.action(L10n.tr("加载更多"), ui.blue, inbox::loadMore);
            more.setEnabled(inbox.isConnected());
            card.addView(more, ui.size(-1, LiquidGlass.H_LG));
        } else if (inbox.loaded && inbox.total == 0 && !inbox.failed && inbox.isConnected()) {
            TextView empty = message(L10n.tr("暂无公告"), ui.secondary);
            empty.setGravity(Gravity.CENTER);
            card.addView(empty, ui.size(-1, 120));
        }
    }

    private View itemRow(AnnouncementInbox.Item item) {
        LinearLayout row = ui.row();
        row.setBackgroundColor(LiquidGlass.SWIPE_ROW_BG);
        row.setPadding(ui.dp(16), ui.dp(15), ui.dp(14), ui.dp(15));
        LinearLayout words = ui.column();
        LinearLayout top = ui.row();
        top.setGravity(Gravity.TOP);
        View dot = item.read ? new View(getContext()) : LiquidGlass.semanticDot(getContext(), ui.blue);
        LinearLayout.LayoutParams dotLayout = ui.size(10, 10);
        dotLayout.topMargin = ui.dp(5);
        dotLayout.rightMargin = ui.dp(10);
        top.addView(dot, dotLayout);
        TextView title = ui.text(item.title, 15, !item.read);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(title, ui.size(-1, -2));
        ui.gap(words, 6);
        TextView date = ui.text(date(item), 12, false);
        date.setTextColor(ui.mutedIcon);
        LiquidGlass.setTabular(date);
        words.addView(date);
        top.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(top, new LinearLayout.LayoutParams(0, -2, 1));
        TextView chevron = ui.text("›", 22, false);
        chevron.setTextColor(ui.mutedIcon);
        chevron.setPadding(ui.dp(10), 0, 0, 0);
        row.addView(chevron);
        row.setContentDescription(item.title + "，" + date(item) + "，" + (item.read ? L10n.tr("已读") : L10n.tr("未读")));
        row.setFocusable(true);
        row.setOnClickListener(v -> open.accept(item));
        row.setOnLongClickListener(v -> { confirmDelete(item); return true; });
        return new SwipeRow(row, () -> confirmDelete(item));
    }

    private void confirmDelete(AnnouncementInbox.Item item) {
        if (deleteDialog != null) deleteDialog.dismiss();
        deleteDialog = new LiquidGlass.GlassDialog(getContext(), LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle(L10n.tr("删除公告"))
                .setMessage(L10n.tr("删除这条公告？"))
                .setNegative(L10n.tr("取消"), null)
                .setDestructive(L10n.tr("删除"), () -> inbox.dismiss(item))
                .setOnDismissListener(d -> deleteDialog = null)
                .show();
    }
    private void renderDetail() {
        AnnouncementInbox.Item item = inbox.find(id, revision);
        if (item == null) {
            content.addView(message(L10n.tr("这条公告已更新或删除，请返回公告列表查看。"), ui.secondary));
            return;
        }
        LinearLayout card = ui.column();
        ui.card(card, LiquidGlass.R_LG);
        card.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(20));
        card.addView(ui.text(item.title, 20, true));
        ui.gap(card, 10);
        TextView date = ui.text(date(item) + " · " + (item.read ? L10n.tr("已读") : L10n.tr("未读")), 12, false);
        date.setTextColor(ui.mutedIcon);
        LiquidGlass.setTabular(date);
        card.addView(date);
        ui.gap(card, 14);
        card.addView(LiquidGlass.hairlineDivider(getContext(), 0));
        ui.gap(card, 14);

        if (inbox.readSaveFailed) {
            card.addView(message(L10n.tr("无法保存本地阅读状态，请重试。"), ui.red));
            card.addView(ui.action(L10n.tr("重试保存阅读状态"), ui.blue, () -> inbox.markRead(item)));
            ui.gap(card, 12);
        }
        if (item.body.isEmpty()) {
            if (inbox.loading) {
                card.addView(message(L10n.tr("加载中…"), ui.secondary));
            } else if (inbox.isConnected()) {
                card.addView(ui.secondary(L10n.tr("重试"), () -> inbox.markRead(item)), ui.size(-1, LiquidGlass.H_MD));
            } else {
                card.addView(message(L10n.tr("连接服务器后可获取最新公告。"), ui.secondary));
            }
            content.addView(card);
            return;
        }
        TextView body = ui.text("", 15, false);
        body.setText(AnnouncementText.format(item.body));
        body.setTextColor(ui.ink);
        body.setTextIsSelectable(true);
        body.setMovementMethod(LinkMovementMethod.getInstance());
        body.setLinksClickable(true);
        body.setLinkTextColor(ui.blue);
        body.setLineSpacing(ui.dp(4), 1);
        card.addView(body, ui.size(-1, -2));
        content.addView(card);
    }

    private void loadVisiblePage() {
        if (!detail && isAttachedToWindow() && inbox.isConnected() && !inbox.loading && !inbox.failed && inbox.items.size() < inbox.total &&
                content.getHeight() > 0 && getHeight() > 0 && getScrollY() + getHeight() >= content.getHeight() - ui.dp(48)) {
            inbox.loadMore();
        }
    }

    private void trackPull(MotionEvent event) {
        if (!detail && inbox.isConnected() && !inbox.loading) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = event.getX(); downY = event.getY(); pulling = false; canPull = getScrollY() == 0;
            } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE && canPull && getScrollY() == 0 &&
                    event.getY() - downY > slop && event.getY() - downY > Math.abs(event.getX() - downX)) {
                pulling = true;
            }
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        trackPull(event);
        return pulling || super.onInterceptTouchEvent(event);
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        trackPull(event);
        if (!pulling) return super.onTouchEvent(event);
        boolean reached = event.getY() - downY >= ui.dp(72);
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE && countLabel != null) {
            countLabel.setText(reached ? L10n.tr("松开刷新") : L10n.tr("下拉刷新"));
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            pulling = false;
            if (reached && event.getActionMasked() == MotionEvent.ACTION_UP) inbox.refresh(); else render();
        }
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        if (deleteDialog != null) deleteDialog.dismiss();
        super.onDetachedFromWindow();
    }

    private final class SwipeRow extends FrameLayout {
        private final View front, remove;
        private float x, y, origin;
        private boolean dragging;
        SwipeRow(View front, Runnable delete) {
            super(ui.context);
            this.front = front;
            setClipChildren(true);
            remove = ui.action(L10n.tr("删除"), Color.WHITE, delete);
            remove.setBackgroundColor(DANGER_FILL);
            remove.setVisibility(INVISIBLE);
            remove.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            remove.setFocusable(false);
            addView(remove, new FrameLayout.LayoutParams(ui.dp(76), -1, Gravity.END));
            addView(front, new FrameLayout.LayoutParams(-1, -2));
        }
        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                front.animate().cancel(); x = event.getX(); y = event.getY(); origin = front.getTranslationX(); dragging = false;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE && Math.abs(event.getX() - x) > slop && Math.abs(event.getX() - x) > Math.abs(event.getY() - y)) {
                dragging = true; remove.setVisibility(VISIBLE); getParent().requestDisallowInterceptTouchEvent(true); return true;
            }
            return super.onInterceptTouchEvent(event);
        }
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!dragging) return super.onTouchEvent(event);
            int direction = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 1 : -1;
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                front.setTranslationX(direction * Math.max(0, Math.min(ui.dp(76), direction * (origin + event.getX() - x))));
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                boolean expanded = Math.abs(front.getTranslationX()) > ui.dp(38);
                dragging = false;
                front.animate().translationX(expanded ? direction * ui.dp(76) : 0).setDuration(150).withEndAction(() -> {
                    if (!expanded) remove.setVisibility(INVISIBLE);
                }).start();
                remove.setFocusable(expanded);
                remove.setImportantForAccessibility(expanded ? IMPORTANT_FOR_ACCESSIBILITY_YES : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            }
            return true;
        }
    }
}
