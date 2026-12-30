package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.util.SparseIntArray;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.TextAttribute;
import android.widget.OverScroller;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * High-FPS native Android Canvas VT100/xterm-256color/TrueColor/CJK renderer.
 * Features:
 * - Paired Light/Dark ANSI-16 palettes + inverted block cursor + hollow unfocused cursor
 * - Full composing IME InputConnection (Gboard / Chinese swipe / Sogou compatible)
 * - Choreographer 60Hz coalesced redraw + zero per-cell char[] allocation in onDraw
 * - Per-tab scrollback offsets + OverScroller inertial fling
 * - Interactive long-press word/multi-line text selection with draggable handles + unwrapped URL detection
 */
@SuppressLint("ViewConstructor")
final class UuTerminalCanvasView extends View {

    interface Callbacks {
        int getActiveTabId();
        int peekModifierMask();
        int consumeModifierMask();
        void onSendText(String utf8, int mods);
        void onSendSpecialKey(int specialKey, int mods);
        void onSendCtrlC();
        void onResize(int cols, int rows);
        void onScrollOffsetChanged(int offset, int maxLines);
        void onFontSizeChanged(float sp, boolean persist);
        void onSelectionChanged(boolean active, String selectedText, String detectedUrl);
        default void onSelectionChanged(boolean active, String selectedText, String detectedUrl, boolean selectionNearTop) {
            onSelectionChanged(active, selectedText, detectedUrl);
        }
        default void onRequestPaste() {}
        void onToast(String message);
    }

    private static final int DARK_BG = 0xFF070D16;
    private static final int DARK_FG = 0xFFE6EDF7;
    private static final int DARK_CURSOR = 0xE638BDF8;
    private static final int DARK_CURSOR_FG = 0xFF070D16;
    private static final int DARK_SEL_BG = 0x5C38BDF8;

    private static final int LIGHT_BG = 0xFFFFFFFF;
    private static final int LIGHT_FG = 0xFF1C2940;
    private static final int LIGHT_CURSOR = 0xE02563EB;
    private static final int LIGHT_CURSOR_FG = 0xFFFFFFFF;
    private static final int LIGHT_SEL_BG = 0x3D2563EB;

    private static final Pattern URL_PATTERN = Pattern.compile("https?://[^\\s<>\"'`)\\]}]+");

    private final UuSshNative nativeTerm;
    private final Callbacks callbacks;

    private final Paint bgPaint = new Paint();
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final char[] charBuf = new char[2];

    private Typeface regularTypeface;
    private Typeface boldTypeface;
    private Typeface italicTypeface;

    private boolean lightTheme = false;
    private float fontSizeSp = 13f;
    private float pinchStartSp = 13f;
    private float cellW = 16f;
    private float cellH = 34f;
    private float baselineOffset = 24f;
    private int reportedCols = 0;
    private int reportedRows = 0;
    private Runnable resizeDebounceRunnable;

    private final int[] gridHeader = new int[13];
    private int[] gridCells = new int[120 * 50 * 4];
    private int lastCellCount = 0;
    private long lastDrawnRevision = Long.MIN_VALUE;
    private int lastDrawnScrollOffset = -1;
    private int lastDrawnTabId = -1;
    private boolean lastDrawnLight = false;
    private final StringBuilder runTextBuf = new StringBuilder(128);
    private String imeComposingText = "";
    private final Editable imeEditable = new SpannableStringBuilder();
    private final SparseIntArray tabScrollOffsets = new SparseIntArray();
    private float scrollAccumY = 0f;

    // Inertial scrollback fling
    private final OverScroller scroller;
    private int lastFlingY = 0;
    private boolean flinging = false;

    // 60Hz Choreographer coalescing
    private boolean frameScheduled = false;
    private final Choreographer.FrameCallback frameCallback = frameTimeNanos -> {
        frameScheduled = false;
        refreshGridNow();
    };

    // Interactive long-press selection state
    private boolean hasSelection = false;
    private int selStartRow = 0, selStartCol = 0;
    private int selEndRow = 0, selEndCol = 0;
    private int draggingHandle = 0; // 0=none, 1=start, 2=end
    private String detectedUrl = null;

    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;

    UuTerminalCanvasView(Context context, UuSshNative nativeTerm, Callbacks callbacks) {
        super(context);
        this.nativeTerm = nativeTerm;
        this.callbacks = callbacks;
        this.scroller = new OverScroller(context);

        setFocusable(true);
        setFocusableInTouchMode(true);
        setBackgroundColor(DARK_BG);
        strokePaint.setStyle(Paint.Style.STROKE);

        regularTypeface = LiquidGlass.monoMedium(context);
        boldTypeface = LiquidGlass.monoBold(context);
        italicTypeface = Typeface.create(regularTypeface, Typeface.ITALIC);

        updateFontSize(13f);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                pinchStartSp = fontSizeSp;
                stopFling();
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float next = Math.max(10f, Math.min(22f, pinchStartSp * detector.getScaleFactor()));
                float snapped = Math.round(next * 2f) / 2f;
                if (Math.abs(snapped - fontSizeSp) >= 0.5f) {
                    updateFontSize(snapped);
                    callbacks.onFontSizeChanged(fontSizeSp, false);
                }
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                callbacks.onFontSizeChanged(fontSizeSp, true);
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                stopFling();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (hasSelection) {
                    clearSelection();
                    return true;
                }
                int tabId = callbacks.getActiveTabId();
                if (tabId > 0 && gridHeader[12] > 0) {
                    int[] rc = cellAtPoint(e.getX(), e.getY());
                    nativeTerm.sendMouseEvent(tabId, rc[0], rc[1], 1, true, 0);
                    nativeTerm.sendMouseEvent(tabId, rc[0], rc[1], 1, false, 0);
                }
                requestFocus();
                InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(UuTerminalCanvasView.this, InputMethodManager.SHOW_IMPLICIT);
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                stopFling();
                int tabId = callbacks.getActiveTabId();
                int cols = gridHeader[0];
                int rows = gridHeader[1];
                if (tabId <= 0 || cols <= 0 || rows <= 0 || lastCellCount < cols * rows) return;
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);

                int[] rc = cellAtPoint(e.getX(), e.getY());
                int row = rc[0];
                int col = rc[1];

                // 1. Try unwrapped URL spanning wrapped lines
                int[] urlSpan = detectUnwrappedUrlSpan(row, col, cols, rows);
                if (urlSpan != null) {
                    selStartRow = urlSpan[0];
                    selStartCol = urlSpan[1];
                    selEndRow = urlSpan[2];
                    selEndCol = urlSpan[3];
                    hasSelection = true;
                    notifySelectionState();
                    invalidate();
                    return;
                }

                // 2. Otherwise select contiguous word at tapped cell
                int cStart = col;
                int cEnd = col;
                if (isWordCell(row, col, cols)) {
                    while (cStart > 0 && isWordCell(row, cStart - 1, cols)) cStart--;
                    while (cEnd + 1 < cols && isWordCell(row, cEnd + 1, cols)) cEnd++;
                }
                selStartRow = row;
                selStartCol = cStart;
                selEndRow = row;
                selEndCol = cEnd;
                hasSelection = true;
                notifySelectionState();
                invalidate();
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                if (draggingHandle != 0) return true;
                applyScrollPixels(-distanceY);
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (draggingHandle != 0 || gridHeader[6] != 0) return false; // No fling in alt-screen
                int tabId = callbacks.getActiveTabId();
                int maxLines = Math.max(0, gridHeader[8]);
                if (tabId <= 0 || maxLines <= 0) return false;
                int curOffset = getScrollOffsetForTab(tabId);
                int curY = Math.round(curOffset * cellH);
                int maxY = Math.round(maxLines * cellH);
                lastFlingY = curY;
                flinging = true;
                scroller.fling(0, curY, 0, Math.round(velocityY), 0, 0, 0, maxY);
                postOnAnimation(flingStepper);
                return true;
            }
        });
    }

    private final Runnable flingStepper = new Runnable() {
        @Override
        public void run() {
            if (!flinging || !scroller.computeScrollOffset()) {
                flinging = false;
                return;
            }
            int currY = scroller.getCurrY();
            int dy = currY - lastFlingY;
            lastFlingY = currY;
            if (dy != 0) {
                applyScrollPixels(dy);
            }
            if (!scroller.isFinished()) {
                postOnAnimation(this);
            } else {
                flinging = false;
            }
        }
    };

    private void stopFling() {
        flinging = false;
        scroller.forceFinished(true);
        removeCallbacks(flingStepper);
    }

    private void applyScrollPixels(float dy) {
        int tabId = callbacks.getActiveTabId();
        if (tabId <= 0) return;
        float lineH = Math.max(10f, cellH);
        scrollAccumY += dy;
        int lines = (int) (scrollAccumY / lineH);
        if (lines == 0) return;
        scrollAccumY -= lines * lineH;

        boolean altScreen = gridHeader[6] != 0;
        int maxLines = Math.max(0, gridHeader[8]);
        int mouseMode = gridHeader[12];
        if (mouseMode > 0 && (altScreen || maxLines == 0)) {
            int btn = lines > 0 ? 4 : 5;
            int midRow = Math.max(0, gridHeader[1] / 2);
            int midCol = Math.max(0, gridHeader[0] / 2);
            int steps = Math.min(5, Math.abs(lines));
            for (int i = 0; i < steps; i++) nativeTerm.sendMouseEvent(tabId, midRow, midCol, btn, true, 0);
        } else if (altScreen) {
            int key = lines > 0 ? UuSshNative.KEY_UP : UuSshNative.KEY_DOWN;
            int steps = Math.min(5, Math.abs(lines));
            for (int i = 0; i < steps; i++) callbacks.onSendSpecialKey(key, 0);
        } else {
            int current = getScrollOffsetForTab(tabId);
            int next = Math.max(0, Math.min(maxLines, current + lines));
            if (next != current) {
                tabScrollOffsets.put(tabId, next);
                clearSelection();
                callbacks.onScrollOffsetChanged(next, maxLines);
                refreshGridNow();
            }
        }
    }

    void setLightTheme(boolean light) {
        if (this.lightTheme == light) return;
        this.lightTheme = light;
        setBackgroundColor(light ? LIGHT_BG : DARK_BG);
        refreshGridNow();
    }

    boolean isLightTheme() { return lightTheme; }

    void updateFontSize(float sp) {
        fontSizeSp = Math.max(10f, Math.min(22f, sp));
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, fontSizeSp,
                getResources().getDisplayMetrics());
        textPaint.setTypeface(regularTypeface);
        textPaint.setTextSize(px);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        cellW = Math.max(6f, textPaint.measureText("W"));
        cellH = Math.max(14f, (float) Math.ceil((fm.descent - fm.ascent) * 1.15f));
        baselineOffset = -fm.ascent + (cellH - (fm.descent - fm.ascent)) * 0.5f;
        recalculateGridSize(reportedCols == 0);
        invalidate();
    }

    float getFontSizeSp() { return fontSizeSp; }

    int getScrollOffsetForTab(int tabId) {
        return tabId > 0 ? Math.max(0, tabScrollOffsets.get(tabId, 0)) : 0;
    }

    void setScrollOffset(int offset) {
        int tabId = callbacks.getActiveTabId();
        if (tabId <= 0) return;
        tabScrollOffsets.put(tabId, Math.max(0, offset));
        refreshGridNow();
    }

    void onTabRemoved(int tabId) {
        tabScrollOffsets.delete(tabId);
        clearSelection();
    }

    void onActiveTabSwitched(int tabId) {
        stopFling();
        clearSelection();
        int off = getScrollOffsetForTab(tabId);
        refreshGridNow();
        callbacks.onScrollOffsetChanged(off, Math.max(0, gridHeader[8]));
    }

    void scheduleRefresh() {
        if (frameScheduled) return;
        frameScheduled = true;
        Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    void refreshGrid() {
        scheduleRefresh();
    }

    void refreshGridNow() {
        int tabId = callbacks.getActiveTabId();
        if (tabId <= 0) {
            lastCellCount = 0;
            lastDrawnTabId = -1;
            lastDrawnRevision = Long.MIN_VALUE;
            invalidate();
            return;
        }
        int scrollOffset = getScrollOffsetForTab(tabId);
        int res = nativeTerm.copyPackedGrid(tabId, scrollOffset, lightTheme, gridHeader, gridCells);
        if (res < 0) {
            int needed = -res;
            gridCells = new int[needed * 4];
            res = nativeTerm.copyPackedGrid(tabId, scrollOffset, lightTheme, gridHeader, gridCells);
        }
        lastCellCount = Math.max(0, res);
        int clamped = Math.max(0, gridHeader[9]);
        tabScrollOffsets.put(tabId, clamped);
        long rev = (((long) gridHeader[11]) << 32) | (gridHeader[10] & 0xFFFFFFFFL);
        if (tabId == lastDrawnTabId && rev == lastDrawnRevision
                && clamped == lastDrawnScrollOffset && lightTheme == lastDrawnLight) {
            return;
        }
        lastDrawnTabId = tabId;
        lastDrawnRevision = rev;
        lastDrawnScrollOffset = clamped;
        lastDrawnLight = lightTheme;
        invalidate();
    }

    String extractEntireViewport() {
        int tabId = callbacks.getActiveTabId();
        if (tabId <= 0 || gridHeader[0] <= 0 || gridHeader[1] <= 0) return "";
        return nativeTerm.extractText(tabId, getScrollOffsetForTab(tabId),
                0, 0, Math.max(0, gridHeader[1] - 1), Math.max(0, gridHeader[0] - 1));
    }

    void clearSelection() {
        if (!hasSelection && draggingHandle == 0) return;
        hasSelection = false;
        draggingHandle = 0;
        detectedUrl = null;
        callbacks.onSelectionChanged(false, "", null);
        invalidate();
    }

    private int[] normalizedSelection() {
        if (selStartRow < selEndRow || (selStartRow == selEndRow && selStartCol <= selEndCol)) {
            return new int[]{selStartRow, selStartCol, selEndRow, selEndCol};
        }
        return new int[]{selEndRow, selEndCol, selStartRow, selStartCol};
    }

    private void notifySelectionState() {
        int tabId = callbacks.getActiveTabId();
        if (!hasSelection || tabId <= 0) {
            detectedUrl = null;
            callbacks.onSelectionChanged(false, "", null);
            return;
        }
        int[] n = normalizedSelection();
        String txt = nativeTerm.extractText(tabId, getScrollOffsetForTab(tabId), n[0], n[1], n[2], n[3]);
        if (txt == null) txt = "";
        String unwrapped = txt.replace("\n", "");
        Matcher m = URL_PATTERN.matcher(unwrapped);
        String url = null;
        if (m.find()) {
            url = trimUrlTrailing(m.group());
        }
        detectedUrl = url;
        boolean nearTop = n[0] <= 2;
        callbacks.onSelectionChanged(true, txt, url, nearTop);
    }

    private static String trimUrlTrailing(String u) {
        while (u.length() > 8) {
            char last = u.charAt(u.length() - 1);
            if (last == '.' || last == ',' || last == ';' || last == ':' || last == ')') {
                u = u.substring(0, u.length() - 1);
            } else break;
        }
        return u;
    }

    private int[] cellAtPoint(float x, float y) {
        float ox = UuTheme.dp(getContext(), 8);
        float oy = UuTheme.dp(getContext(), 6);
        int cols = Math.max(1, gridHeader[0]);
        int rows = Math.max(1, gridHeader[1]);
        int col = Math.max(0, Math.min(cols - 1, (int) Math.floor((x - ox) / Math.max(1f, cellW))));
        int row = Math.max(0, Math.min(rows - 1, (int) Math.floor((y - oy) / Math.max(1f, cellH))));
        return new int[]{row, col};
    }

    private boolean isWordCell(int row, int col, int cols) {
        int cp = gridCells[(row * cols + col) * 4];
        if (cp == 0 || cp == 0x20) return false;
        if (cp > 127) return true;
        return Character.isLetterOrDigit(cp) || cp == '_' || cp == '-' || cp == '.'
                || cp == '/' || cp == ':' || cp == '@' || cp == '~';
    }

    private int[] detectUnwrappedUrlSpan(int tapRow, int tapCol, int cols, int rows) {
        int startR = Math.max(0, tapRow - 2);
        int endR = Math.min(rows - 1, tapRow + 2);
        StringBuilder sb = new StringBuilder();
        int maxCells = (endR - startR + 1) * (cols + 1);
        int[] mapRow = new int[maxCells];
        int[] mapCol = new int[maxCells];
        int len = 0;

        for (int r = startR; r <= endR; r++) {
            int lastNonSpace = -1;
            for (int c = cols - 1; c >= 0; c--) {
                int cp = gridCells[(r * cols + c) * 4];
                if (cp != 0 && cp != 0x20) { lastNonSpace = c; break; }
            }
            int limit = (lastNonSpace >= cols - 2) ? (cols - 1) : lastNonSpace;
            for (int c = 0; c <= limit; c++) {
                int base = (r * cols + c) * 4;
                int width = (gridCells[base + 3] >>> 16) & 0xFF;
                if (width == 0) continue;
                int cp = gridCells[base];
                char ch = (cp > 0 && cp <= 0xFFFF) ? (char) cp : ' ';
                sb.append(ch);
                if (len < maxCells) { mapRow[len] = r; mapCol[len] = c; len++; }
            }
            if (limit < cols - 2 && len < maxCells) {
                sb.append(' ');
                mapRow[len] = r;
                mapCol[len] = Math.max(0, limit);
                len++;
            }
        }

        Matcher m = URL_PATTERN.matcher(sb.toString());
        while (m.find()) {
            int sIdx = m.start();
            int eIdx = m.end() - 1;
            if (sIdx < 0 || eIdx >= len) continue;
            int sr = mapRow[sIdx], sc = mapCol[sIdx];
            int er = mapRow[eIdx], ec = mapCol[eIdx];
            boolean inside = (tapRow > sr || (tapRow == sr && tapCol >= sc))
                    && (tapRow < er || (tapRow == er && tapCol <= ec));
            if (inside) {
                return new int[]{sr, sc, er, ec};
            }
        }
        return null;
    }

    private int hitTestSelectionHandle(float px, float py) {
        if (!hasSelection) return 0;
        int[] n = normalizedSelection();
        float ox = UuTheme.dp(getContext(), 8);
        float oy = UuTheme.dp(getContext(), 6);
        float x1 = ox + n[1] * cellW;
        float y1 = oy + n[0] * cellH;
        float x2 = ox + (n[3] + 1) * cellW;
        float y2 = oy + (n[2] + 1) * cellH;
        float hitR = UuTheme.dp(getContext(), 28);
        double d1 = Math.hypot(px - x1, py - y1);
        double d2 = Math.hypot(px - x2, py - y2);
        if (d1 <= hitR && d1 <= d2) return 1;
        if (d2 <= hitR) return 2;
        return 0;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopFling();
        if (frameScheduled) {
            Choreographer.getInstance().removeFrameCallback(frameCallback);
            frameScheduled = false;
        }
        if (resizeDebounceRunnable != null) {
            removeCallbacks(resizeDebounceRunnable);
            resizeDebounceRunnable = null;
        }
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        int tabId = callbacks.getActiveTabId();
        if (tabId > 0) nativeTerm.sendFocus(tabId, gainFocus);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        recalculateGridSize(reportedCols == 0);
    }

    private void recalculateGridSize(boolean immediate) {
        int padH = UuTheme.dp(getContext(), 8);
        int padV = UuTheme.dp(getContext(), 6);
        float usableW = getWidth() - padH * 2f;
        float usableH = getHeight() - padV * 2f;
        if (usableW <= 40 || usableH <= 20 || cellW <= 0 || cellH <= 0) return;
        int cols = Math.max(16, Math.min(300, (int) Math.floor(usableW / cellW)));
        int rows = Math.max(2, Math.min(120, (int) Math.floor(usableH / cellH)));
        if (cols == reportedCols && rows == reportedRows) return;
        reportedCols = cols;
        reportedRows = rows;
        if (resizeDebounceRunnable != null) {
            removeCallbacks(resizeDebounceRunnable);
            resizeDebounceRunnable = null;
        }
        if (immediate) {
            callbacks.onResize(cols, rows);
            return;
        }
        resizeDebounceRunnable = () -> callbacks.onResize(reportedCols, reportedRows);
        postDelayed(resizeDebounceRunnable, 140);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN && hasSelection) {
            draggingHandle = hitTestSelectionHandle(event.getX(), event.getY());
            if (draggingHandle != 0) {
                stopFling();
                return true;
            }
        } else if (action == MotionEvent.ACTION_MOVE && draggingHandle != 0) {
            int[] rc = cellAtPoint(event.getX(), event.getY());
            if (draggingHandle == 1 && (selStartRow != rc[0] || selStartCol != rc[1])) {
                selStartRow = rc[0];
                selStartCol = rc[1];
                performHapticFeedback(Build.VERSION.SDK_INT >= 27
                        ? HapticFeedbackConstants.TEXT_HANDLE_MOVE
                        : HapticFeedbackConstants.CLOCK_TICK);
                notifySelectionState();
                invalidate();
            } else if (draggingHandle == 2 && (selEndRow != rc[0] || selEndCol != rc[1])) {
                selEndRow = rc[0];
                selEndCol = rc[1];
                performHapticFeedback(Build.VERSION.SDK_INT >= 27
                        ? HapticFeedbackConstants.TEXT_HANDLE_MOVE
                        : HapticFeedbackConstants.CLOCK_TICK);
                notifySelectionState();
                invalidate();
            }
            return true;
        } else if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && draggingHandle != 0) {
            draggingHandle = 0;
            notifySelectionState();
            return true;
        }

        scaleDetector.onTouchEvent(event);
        if (!scaleDetector.isInProgress()) {
            gestureDetector.onTouchEvent(event);
        }
        return true;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & InputDevice.SOURCE_CLASS_POINTER) != 0
                && event.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (Math.abs(vScroll) > 0.01f) {
                applyScrollPixels(vScroll * cellH * 3f);
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    // -------------------------------------------------------------------------
    // Full Composing CJK IME & Hardware Keyboard Input (API 33/34 compatible)
    // -------------------------------------------------------------------------
    @Override
    public boolean onCheckIsTextEditor() { return true; }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        // NEVER set TYPE_TEXT_VARIATION_VISIBLE_PASSWORD: it blocks Chinese/Japanese/Korean IME!
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE
                | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
        imeEditable.clear();
        return new BaseInputConnection(this, true) {
            @Override
            public Editable getEditable() {
                return imeEditable;
            }

            private void updateComposingPreview(String next) {
                String clean = next == null ? "" : next;
                if (!clean.equals(imeComposingText)) {
                    imeComposingText = clean;
                    invalidate();
                }
            }

            @Override
            public boolean setComposingText(CharSequence text, int newCursorPosition) {
                boolean ok = super.setComposingText(text, newCursorPosition);
                updateComposingPreview(text == null ? "" : text.toString());
                return ok;
            }

            @Override
            public boolean setComposingText(CharSequence text, int newCursorPosition, TextAttribute textAttribute) {
                return setComposingText(text, newCursorPosition);
            }

            @Override
            public boolean finishComposingText() {
                String pending = imeComposingText;
                imeEditable.clear();
                updateComposingPreview("");
                if (!pending.isEmpty()) {
                    sendCommittedString(pending);
                }
                return super.finishComposingText();
            }

            @Override
            public boolean commitText(CharSequence text, int newCursorPosition) {
                imeEditable.clear();
                updateComposingPreview("");
                if (text != null && text.length() > 0) {
                    sendCommittedString(text.toString());
                }
                return true;
            }

            @Override
            public boolean commitText(CharSequence text, int newCursorPosition, TextAttribute textAttribute) {
                return commitText(text, newCursorPosition);
            }

            private void sendCommittedString(String s) {
                clearSelection();
                int mods = callbacks.consumeModifierMask();
                String normalized = s.replace("\r\n", "\n");
                if ("\n".equals(normalized)) {
                    callbacks.onSendSpecialKey(UuSshNative.KEY_ENTER, mods);
                    return;
                }
                int start = 0;
                int nl;
                while ((nl = normalized.indexOf('\n', start)) >= 0) {
                    if (nl > start) {
                        callbacks.onSendText(normalized.substring(start, nl), mods);
                        mods = 0;
                    }
                    callbacks.onSendSpecialKey(UuSshNative.KEY_ENTER, 0);
                    start = nl + 1;
                }
                if (start < normalized.length()) {
                    callbacks.onSendText(normalized.substring(start), mods);
                }
            }

            @Override
            public boolean deleteSurroundingText(int beforeLength, int afterLength) {
                if (!imeComposingText.isEmpty()) {
                    super.deleteSurroundingText(beforeLength, afterLength);
                    updateComposingPreview(imeEditable.toString());
                    return true;
                }
                if (beforeLength <= 0) return true;
                clearSelection();
                int count = Math.min(beforeLength, 32);
                for (int i = 0; i < count; i++) {
                    callbacks.onSendSpecialKey(UuSshNative.KEY_BACKSPACE, 0);
                }
                return true;
            }

            @Override
            public boolean deleteSurroundingTextInCodePoints(int beforeLength, int afterLength) {
                return deleteSurroundingText(beforeLength, afterLength);
            }

            @Override
            public boolean performEditorAction(int editorAction) {
                imeEditable.clear();
                updateComposingPreview("");
                clearSelection();
                int mods = callbacks.consumeModifierMask();
                callbacks.onSendSpecialKey(UuSshNative.KEY_ENTER, mods);
                return true;
            }

            @Override
            public boolean sendKeyEvent(KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    return handleTerminalKeyDown(event);
                }
                return true;
            }
        };
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (handleTerminalKeyDown(event)) return true;
        return super.onKeyDown(keyCode, event);
    }

    private boolean handleTerminalKeyDown(KeyEvent event) {
        int keyCode = event.getKeyCode();
        // Never consume latched Ctrl/Alt on system or bare modifier keys!
        if (KeyEvent.isModifierKey(keyCode)
                || keyCode == KeyEvent.KEYCODE_BACK
                || keyCode == KeyEvent.KEYCODE_VOLUME_UP
                || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false;
        }

        int peekMods = callbacks.peekModifierMask();
        if (event.isShiftPressed()) peekMods |= UuSshNative.MOD_SHIFT;
        if (event.isAltPressed()) peekMods |= UuSshNative.MOD_ALT;
        if (event.isCtrlPressed()) peekMods |= UuSshNative.MOD_CTRL;

        if ((peekMods & UuSshNative.MOD_CTRL) != 0 && (peekMods & UuSshNative.MOD_SHIFT) != 0
                && keyCode == KeyEvent.KEYCODE_V) {
            callbacks.consumeModifierMask();
            clearSelection();
            callbacks.onRequestPaste();
            return true;
        }
        if ((peekMods & UuSshNative.MOD_CTRL) != 0 && keyCode == KeyEvent.KEYCODE_C) {
            callbacks.consumeModifierMask();
            clearSelection();
            callbacks.onSendCtrlC();
            return true;
        }
        int special = switch (keyCode) {
            case KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    (peekMods & UuSshNative.MOD_SHIFT) != 0 ? UuSshNative.KEY_SHIFT_ENTER : UuSshNative.KEY_ENTER;
            case KeyEvent.KEYCODE_ESCAPE -> UuSshNative.KEY_ESCAPE;
            case KeyEvent.KEYCODE_TAB ->
                    (peekMods & UuSshNative.MOD_SHIFT) != 0 ? UuSshNative.KEY_SHIFT_TAB : UuSshNative.KEY_TAB;
            case KeyEvent.KEYCODE_DEL -> UuSshNative.KEY_BACKSPACE;
            case KeyEvent.KEYCODE_FORWARD_DEL -> UuSshNative.KEY_DELETE;
            case KeyEvent.KEYCODE_DPAD_UP -> UuSshNative.KEY_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN -> UuSshNative.KEY_DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT -> UuSshNative.KEY_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT -> UuSshNative.KEY_RIGHT;
            case KeyEvent.KEYCODE_MOVE_HOME -> UuSshNative.KEY_HOME;
            case KeyEvent.KEYCODE_MOVE_END -> UuSshNative.KEY_END;
            case KeyEvent.KEYCODE_PAGE_UP -> UuSshNative.KEY_PAGE_UP;
            case KeyEvent.KEYCODE_PAGE_DOWN -> UuSshNative.KEY_PAGE_DOWN;
            case KeyEvent.KEYCODE_INSERT -> UuSshNative.KEY_INSERT;
            default -> (keyCode >= KeyEvent.KEYCODE_F1 && keyCode <= KeyEvent.KEYCODE_F12)
                    ? (UuSshNative.KEY_F1 + (keyCode - KeyEvent.KEYCODE_F1)) : 0;
        };
        if (special != 0) {
            int mods = callbacks.consumeModifierMask();
            if (event.isShiftPressed()) mods |= UuSshNative.MOD_SHIFT;
            if (event.isAltPressed()) mods |= UuSshNative.MOD_ALT;
            if (event.isCtrlPressed()) mods |= UuSshNative.MOD_CTRL;
            clearSelection();
            callbacks.onSendSpecialKey(special, mods);
            return true;
        }
        int unicode = event.getUnicodeChar(event.getMetaState() & ~(KeyEvent.META_CTRL_MASK | KeyEvent.META_ALT_MASK));
        if (unicode > 0) {
            int mods = callbacks.consumeModifierMask();
            if (event.isShiftPressed()) mods |= UuSshNative.MOD_SHIFT;
            if (event.isAltPressed()) mods |= UuSshNative.MOD_ALT;
            if (event.isCtrlPressed()) mods |= UuSshNative.MOD_CTRL;
            clearSelection();
            int n = Character.toChars(unicode, charBuf, 0);
            callbacks.onSendText(new String(charBuf, 0, n), mods);
            return true;
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // High-FPS Packed Cell Canvas Drawing (Zero Per-Cell Heap Allocation)
    // -------------------------------------------------------------------------
    @Override
    protected void onDraw(Canvas canvas) {
        final int defBg = lightTheme ? LIGHT_BG : DARK_BG;
        final int defFg = lightTheme ? LIGHT_FG : DARK_FG;
        final int curCol = lightTheme ? LIGHT_CURSOR : DARK_CURSOR;
        final int curFg = lightTheme ? LIGHT_CURSOR_FG : DARK_CURSOR_FG;
        final int selBg = lightTheme ? LIGHT_SEL_BG : DARK_SEL_BG;

        canvas.drawColor(defBg);
        int cols = gridHeader[0];
        int rows = gridHeader[1];
        if (cols <= 0 || rows <= 0 || lastCellCount < cols * rows) return;

        float ox = UuTheme.dp(getContext(), 8);
        float oy = UuTheme.dp(getContext(), 6);

        int cursorRow = gridHeader[2];
        int cursorCol = gridHeader[3];
        boolean cursorVisible = gridHeader[4] != 0;
        int cursorShape = gridHeader[5];
        int actualScrollOffset = gridHeader[9];
        boolean showLiveCursor = cursorVisible && actualScrollOffset == 0
                && cursorRow >= 0 && cursorRow < rows && cursorCol >= 0 && cursorCol < cols;
        boolean filledBlockCursor = showLiveCursor && isFocused() && cursorShape != 2 && cursorShape != 3;

        int[] sel = hasSelection ? normalizedSelection() : null;

        for (int r = 0; r < rows; r++) {
            float y = oy + r * cellH;
            int rowBase = r * cols;

            // Pass 1: Backgrounds, selection, and decorations
            for (int c = 0; c < cols; c++) {
                int base = (rowBase + c) * 4;
                int fg = gridCells[base + 1];
                int bg = gridCells[base + 2];
                int meta = gridCells[base + 3];
                int attrs = meta & 0xFFFF;
                int width = (meta >>> 16) & 0xFF;
                if (width == 0) continue;

                float spanW = cellW * Math.max(1, width);
                float x = ox + c * cellW;
                boolean reverse = (attrs & (1 << 4)) != 0;
                boolean underline = (attrs & (1 << 2)) != 0;
                boolean strike = (attrs & (1 << 3)) != 0;
                boolean faint = (attrs & (1 << 6)) != 0;

                int effFg = fg != 0 ? fg : defFg;
                int effBg = bg;
                if (reverse) {
                    int tmp = effFg;
                    effFg = effBg != 0 ? effBg : defBg;
                    effBg = tmp;
                }
                if (faint) {
                    int alpha = Math.round(((effFg >>> 24) & 0xFF) * 0.58f);
                    effFg = (alpha << 24) | (effFg & 0x00FFFFFF);
                }

                boolean isCursorCell = showLiveCursor && r == cursorRow && c == cursorCol;
                if (isCursorCell && filledBlockCursor) {
                    bgPaint.setColor(curCol);
                    canvas.drawRect(x, y + 1f, x + spanW, y + cellH - 1f, bgPaint);
                    effFg = curFg;
                } else if (effBg != 0) {
                    bgPaint.setColor(effBg);
                    canvas.drawRect(x, y, x + spanW, y + cellH, bgPaint);
                }

                if (sel != null) {
                    boolean inSel = (r > sel[0] || (r == sel[0] && c >= sel[1]))
                            && (r < sel[2] || (r == sel[2] && c <= sel[3]));
                    if (inSel) {
                        bgPaint.setColor(selBg);
                        canvas.drawRect(x, y, x + spanW, y + cellH, bgPaint);
                    }
                }

                if (underline) {
                    linePaint.setColor(effFg);
                    linePaint.setStrokeWidth(Math.max(1f, cellH * 0.055f));
                    canvas.drawLine(x, y + cellH - 2f, x + spanW, y + cellH - 2f, linePaint);
                }
                if (strike) {
                    linePaint.setColor(effFg);
                    linePaint.setStrokeWidth(Math.max(1f, cellH * 0.055f));
                    canvas.drawLine(x, y + cellH * 0.5f, x + spanW, y + cellH * 0.5f, linePaint);
                }
            }

            // Pass 2: Batched same-style ASCII glyph runs + validated Unicode single-cell draw
            runTextBuf.setLength(0);
            float runX = 0f;
            int runFg = 0;
            int runStyle = -1; // bit0=bold, bit1=italic

            for (int c = 0; c < cols; c++) {
                int base = (rowBase + c) * 4;
                int cp = gridCells[base];
                int fg = gridCells[base + 1];
                int bg = gridCells[base + 2];
                int meta = gridCells[base + 3];
                int attrs = meta & 0xFFFF;
                int width = (meta >>> 16) & 0xFF;
                if (width == 0) continue;

                if (cp == 0 || cp == 0x20 || !Character.isValidCodePoint(cp)) {
                    if (runTextBuf.length() > 0) {
                        flushRunText(canvas, runX, y + baselineOffset, runFg, runStyle);
                    }
                    continue;
                }

                boolean reverse = (attrs & (1 << 4)) != 0;
                boolean bold = (attrs & (1 << 0)) != 0;
                boolean italic = (attrs & (1 << 1)) != 0;
                boolean faint = (attrs & (1 << 6)) != 0;

                int effFg = fg != 0 ? fg : defFg;
                int effBg = bg;
                if (reverse) {
                    int tmp = effFg;
                    effFg = effBg != 0 ? effBg : defBg;
                }
                if (faint) {
                    int alpha = Math.round(((effFg >>> 24) & 0xFF) * 0.58f);
                    effFg = (alpha << 24) | (effFg & 0x00FFFFFF);
                }
                boolean isCursorCell = showLiveCursor && r == cursorRow && c == cursorCol;
                if (isCursorCell && filledBlockCursor) {
                    effFg = curFg;
                }

                int style = (bold ? 1 : 0) | (italic ? 2 : 0);
                float x = ox + c * cellW;
                boolean batchableAscii = (width == 1 && cp > 0x20 && cp <= 0x7E);
                if (batchableAscii) {
                    if (runTextBuf.length() == 0) {
                        runX = x;
                        runFg = effFg;
                        runStyle = style;
                        runTextBuf.append((char) cp);
                    } else if (effFg == runFg && style == runStyle
                            && Math.abs((runX + runTextBuf.length() * cellW) - x) < 1.5f) {
                        runTextBuf.append((char) cp);
                    } else {
                        flushRunText(canvas, runX, y + baselineOffset, runFg, runStyle);
                        runX = x;
                        runFg = effFg;
                        runStyle = style;
                        runTextBuf.append((char) cp);
                    }
                } else {
                    if (runTextBuf.length() > 0) {
                        flushRunText(canvas, runX, y + baselineOffset, runFg, runStyle);
                    }
                    applyTextStyle(effFg, style);
                    int n = Character.toChars(cp, charBuf, 0);
                    canvas.drawText(charBuf, 0, n, x, y + baselineOffset, textPaint);
                }
            }
            if (runTextBuf.length() > 0) {
                flushRunText(canvas, runX, y + baselineOffset, runFg, runStyle);
            }
        }
        textPaint.setTextSkewX(0f);

        // Draw inline CJK/IME preedit composing preview right at active cursor
        if (showLiveCursor && !imeComposingText.isEmpty()) {
            float cx = ox + cursorCol * cellW;
            float cy = oy + cursorRow * cellH;
            applyTextStyle(lightTheme ? 0xFF0F2B5B : 0xFFFFFFFF, 0);
            float tw = Math.max(cellW, textPaint.measureText(imeComposingText) + UuTheme.dp(getContext(), 6));
            float maxW = Math.max(cellW, getWidth() - cx - ox);
            float bw = Math.min(tw, maxW);
            bgPaint.setColor(lightTheme ? 0xF5E6F0FF : 0xF51F2D45);
            canvas.drawRect(cx, cy, cx + bw, cy + cellH, bgPaint);
            canvas.save();
            canvas.clipRect(cx, cy, cx + bw, cy + cellH);
            canvas.drawText(imeComposingText, cx + UuTheme.dp(getContext(), 3), cy + baselineOffset, textPaint);
            canvas.restore();
            bgPaint.setColor(curCol);
            canvas.drawRect(cx, cy + cellH - UuTheme.dp(getContext(), 2), cx + bw, cy + cellH, bgPaint);
        }

        // Draw non-block or unfocused hollow cursor outline
        if (showLiveCursor && !filledBlockCursor) {
            float cx = ox + cursorCol * cellW;
            float cy = oy + cursorRow * cellH;
            if (cursorShape == 2) {
                bgPaint.setColor(curCol);
                canvas.drawRect(cx, cy + cellH - 3f, cx + cellW, cy + cellH, bgPaint);
            } else if (cursorShape == 3) {
                bgPaint.setColor(curCol);
                canvas.drawRect(cx, cy + 1f, cx + 3f, cy + cellH - 1f, bgPaint);
            } else {
                strokePaint.setColor(curCol);
                strokePaint.setStrokeWidth(Math.max(1.5f, UuTheme.dp(getContext(), 1.2f)));
                canvas.drawRect(cx + 1f, cy + 1.5f, cx + cellW - 1f, cy + cellH - 1.5f, strokePaint);
            }
        }

        // Draw selection teardrop drag handles
        if (sel != null) {
            float rHandle = UuTheme.dp(getContext(), 5.5f);
            bgPaint.setColor(curCol);
            canvas.drawCircle(ox + sel[1] * cellW, oy + sel[0] * cellH, rHandle, bgPaint);
            canvas.drawCircle(ox + (sel[3] + 1) * cellW, oy + (sel[2] + 1) * cellH, rHandle, bgPaint);
        }
    }

    private void applyTextStyle(int color, int style) {
        boolean bold = (style & 1) != 0;
        boolean italic = (style & 2) != 0;
        textPaint.setTypeface(bold ? boldTypeface : (italic ? italicTypeface : regularTypeface));
        textPaint.setTextSkewX(italic ? -0.22f : 0f);
        textPaint.setColor(color);
    }

    private void flushRunText(Canvas canvas, float x, float baselineY, int color, int style) {
        if (runTextBuf.length() == 0) return;
        applyTextStyle(color, style);
        canvas.drawText(runTextBuf, 0, runTextBuf.length(), x, baselineY, textPaint);
        runTextBuf.setLength(0);
    }
}
