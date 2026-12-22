package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.InputType;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

/**
 * High-FPS native Android Canvas VT100/xterm-256color/TrueColor/CJK renderer.
 * Reads packed 4-int cells directly from {@link UuSshNative#copyPackedGrid} with zero JSON overhead.
 */
@SuppressLint("ViewConstructor")
final class UuTerminalCanvasView extends View {

    interface Callbacks {
        int getActiveTabId();
        int consumeModifierMask();
        void onSendText(String utf8, int mods);
        void onSendSpecialKey(int specialKey, int mods);
        void onSendCtrlC();
        void onResize(int cols, int rows);
        void onScrollOffsetChanged(int offset, int maxLines);
        void onFontSizeChanged(float sp);
        void onToast(String message);
    }

    private static final int DEFAULT_BG = 0xFF070D16;
    private static final int DEFAULT_FG = 0xFFE6EDF7;
    private static final int CURSOR_COLOR = 0xD938BDF8;

    private final UuSshNative nativeTerm;
    private final Callbacks callbacks;

    private final Paint bgPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Typeface regularTypeface;
    private Typeface boldTypeface;
    private Typeface italicTypeface;

    private float fontSizeSp = 13f;
    private float cellW = 16f;
    private float cellH = 34f;
    private float baselineOffset = 24f;
    private int reportedCols = 0;
    private int reportedRows = 0;

    private final int[] gridHeader = new int[12];
    private int[] gridCells = new int[120 * 50 * 4];
    private int lastCellCount = 0;
    private int scrollOffset = 0;
    private float scrollAccumY = 0f;

    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;

    UuTerminalCanvasView(Context context, UuSshNative nativeTerm, Callbacks callbacks) {
        super(context);
        this.nativeTerm = nativeTerm;
        this.callbacks = callbacks;

        setFocusable(true);
        setFocusableInTouchMode(true);
        setBackgroundColor(DEFAULT_BG);

        regularTypeface = LiquidGlass.monoMedium(context);
        boldTypeface = LiquidGlass.monoBold(context);
        italicTypeface = Typeface.create(regularTypeface, Typeface.ITALIC);

        updateFontSize(13f);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float next = Math.max(10f, Math.min(22f, fontSizeSp * detector.getScaleFactor()));
                if (Math.abs(next - fontSizeSp) >= 0.35f) {
                    updateFontSize(next);
                    callbacks.onFontSizeChanged(fontSizeSp);
                }
                return true;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                requestFocus();
                InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(UuTerminalCanvasView.this, InputMethodManager.SHOW_IMPLICIT);
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                int tabId = callbacks.getActiveTabId();
                if (tabId <= 0 || gridHeader[0] <= 0) return;
                int padTop = UuTheme.dp(getContext(), 6);
                int row = Math.max(0, (int) ((e.getY() - padTop) / Math.max(1f, cellH)));
                String text = nativeTerm.extractText(tabId, scrollOffset, row, 0, row, Math.max(0, gridHeader[0] - 1));
                if (text != null && !text.trim().isEmpty()) {
                    ClipboardManager cm = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("terminal", text.trim()));
                    callbacks.onToast("已复制当前行");
                }
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                scrollAccumY += -distanceY;
                int lines = (int) (scrollAccumY / Math.max(10f, cellH));
                if (lines == 0) return true;
                scrollAccumY -= lines * Math.max(10f, cellH);

                boolean altScreen = gridHeader[6] != 0;
                if (altScreen) {
                    int key = lines > 0 ? UuSshNative.KEY_UP : UuSshNative.KEY_DOWN;
                    int steps = Math.min(5, Math.abs(lines));
                    for (int i = 0; i < steps; i++) callbacks.onSendSpecialKey(key, 0);
                } else {
                    int maxLines = Math.max(0, gridHeader[8]);
                    scrollOffset = Math.max(0, Math.min(maxLines, scrollOffset + lines));
                    callbacks.onScrollOffsetChanged(scrollOffset, maxLines);
                    refreshGrid();
                }
                return true;
            }
        });
    }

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
        recalculateGridSize();
        invalidate();
    }

    float getFontSizeSp() { return fontSizeSp; }

    void setScrollOffset(int offset) {
        this.scrollOffset = Math.max(0, offset);
        refreshGrid();
    }

    int getScrollOffset() { return scrollOffset; }

    void refreshGrid() {
        int tabId = callbacks.getActiveTabId();
        if (tabId <= 0) {
            lastCellCount = 0;
            invalidate();
            return;
        }
        int res = nativeTerm.copyPackedGrid(tabId, scrollOffset, gridHeader, gridCells);
        if (res < 0) {
            int needed = -res;
            gridCells = new int[needed * 4];
            res = nativeTerm.copyPackedGrid(tabId, scrollOffset, gridHeader, gridCells);
        }
        lastCellCount = Math.max(0, res);
        scrollOffset = Math.max(0, gridHeader[9]);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        recalculateGridSize();
    }

    private void recalculateGridSize() {
        int padH = UuTheme.dp(getContext(), 8);
        int padV = UuTheme.dp(getContext(), 6);
        float usableW = getWidth() - padH * 2f;
        float usableH = getHeight() - padV * 2f;
        if (usableW <= 40 || usableH <= 40 || cellW <= 0 || cellH <= 0) return;
        int cols = Math.max(20, Math.min(300, (int) Math.floor(usableW / cellW)));
        int rows = Math.max(6, Math.min(120, (int) Math.floor(usableH / cellH)));
        if (cols != reportedCols || rows != reportedRows) {
            reportedCols = cols;
            reportedRows = rows;
            callbacks.onResize(cols, rows);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        if (!scaleDetector.isInProgress()) {
            gestureDetector.onTouchEvent(event);
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Software IME & Hardware Keyboard Input
    // -------------------------------------------------------------------------
    @Override
    public boolean onCheckIsTextEditor() { return true; }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
        return new BaseInputConnection(this, false) {
            @Override
            public boolean commitText(CharSequence text, int newCursorPosition) {
                if (text != null && text.length() > 0) {
                    String s = text.toString();
                    int mods = callbacks.consumeModifierMask();
                    if ("\n".equals(s)) {
                        callbacks.onSendSpecialKey(UuSshNative.KEY_ENTER, mods);
                    } else {
                        callbacks.onSendText(s, mods);
                    }
                }
                return true;
            }

            @Override
            public boolean deleteSurroundingText(int beforeLength, int afterLength) {
                for (int i = 0; i < Math.max(1, beforeLength); i++) {
                    callbacks.onSendSpecialKey(UuSshNative.KEY_BACKSPACE, 0);
                }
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
        int mods = callbacks.consumeModifierMask();
        if (event.isShiftPressed()) mods |= UuSshNative.MOD_SHIFT;
        if (event.isAltPressed()) mods |= UuSshNative.MOD_ALT;
        if (event.isCtrlPressed()) mods |= UuSshNative.MOD_CTRL;

        if ((mods & UuSshNative.MOD_CTRL) != 0 && keyCode == KeyEvent.KEYCODE_C) {
            callbacks.onSendCtrlC();
            return true;
        }
        int special = switch (keyCode) {
            case KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    (mods & UuSshNative.MOD_SHIFT) != 0 ? UuSshNative.KEY_SHIFT_ENTER : UuSshNative.KEY_ENTER;
            case KeyEvent.KEYCODE_ESCAPE -> UuSshNative.KEY_ESCAPE;
            case KeyEvent.KEYCODE_TAB ->
                    (mods & UuSshNative.MOD_SHIFT) != 0 ? UuSshNative.KEY_SHIFT_TAB : UuSshNative.KEY_TAB;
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
            callbacks.onSendSpecialKey(special, mods);
            return true;
        }
        int unicode = event.getUnicodeChar(event.getMetaState() & ~(KeyEvent.META_CTRL_MASK | KeyEvent.META_ALT_MASK));
        if (unicode > 0) {
            callbacks.onSendText(new String(Character.toChars(unicode)), mods);
            return true;
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // High-FPS Packed Cell Canvas Drawing
    // -------------------------------------------------------------------------
    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(DEFAULT_BG);
        int cols = gridHeader[0];
        int rows = gridHeader[1];
        if (cols <= 0 || rows <= 0 || lastCellCount < cols * rows) return;

        float ox = UuTheme.dp(getContext(), 8);
        float oy = UuTheme.dp(getContext(), 6);

        for (int r = 0; r < rows; r++) {
            float y = oy + r * cellH;
            int rowBase = r * cols;
            for (int c = 0; c < cols; c++) {
                int base = (rowBase + c) * 4;
                int cp = gridCells[base];
                int fg = gridCells[base + 1];
                int bg = gridCells[base + 2];
                int meta = gridCells[base + 3];
                int attrs = meta & 0xFFFF;
                int width = (meta >>> 16) & 0xFF;
                if (width == 0) continue; // Trailing half of CJK wide glyph

                float spanW = cellW * Math.max(1, width);
                float x = ox + c * cellW;

                boolean reverse = (attrs & (1 << 4)) != 0;
                boolean bold = (attrs & (1 << 0)) != 0;
                boolean italic = (attrs & (1 << 1)) != 0;
                boolean underline = (attrs & (1 << 2)) != 0;
                boolean strike = (attrs & (1 << 3)) != 0;
                boolean faint = (attrs & (1 << 6)) != 0;

                int effFg = fg != 0 ? fg : DEFAULT_FG;
                int effBg = bg;
                if (reverse) {
                    int tmp = effFg;
                    effFg = effBg != 0 ? effBg : DEFAULT_BG;
                    effBg = tmp;
                }
                if (faint) {
                    int alpha = Math.round(((effFg >>> 24) & 0xFF) * 0.58f);
                    effFg = (alpha << 24) | (effFg & 0x00FFFFFF);
                }

                if (effBg != 0) {
                    bgPaint.setColor(effBg);
                    canvas.drawRect(x, y, x + spanW, y + cellH, bgPaint);
                }

                if (cp != 0x20 && cp != 0) {
                    textPaint.setTypeface(bold ? boldTypeface : (italic ? italicTypeface : regularTypeface));
                    textPaint.setColor(effFg);
                    char[] chars = Character.toChars(cp);
                    canvas.drawText(chars, 0, chars.length, x, y + baselineOffset, textPaint);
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
        }

        // Cursor at live bottom
        int cursorRow = gridHeader[2];
        int cursorCol = gridHeader[3];
        boolean cursorVisible = gridHeader[4] != 0;
        int cursorShape = gridHeader[5];
        int actualScrollOffset = gridHeader[9];
        if (cursorVisible && actualScrollOffset == 0 &&
                cursorRow >= 0 && cursorRow < rows && cursorCol >= 0 && cursorCol < cols) {
            float cx = ox + cursorCol * cellW;
            float cy = oy + cursorRow * cellH;
            bgPaint.setColor(CURSOR_COLOR);
            if (cursorShape == 2) {
                canvas.drawRect(cx, cy + cellH - 3f, cx + cellW, cy + cellH, bgPaint);
            } else if (cursorShape == 3) {
                canvas.drawRect(cx, cy + 1f, cx + 3f, cy + cellH - 1f, bgPaint);
            } else {
                canvas.drawRect(cx, cy + 1f, cx + cellW, cy + cellH - 1f, bgPaint);
            }
        }
    }
}
