package cn.crossdesk.mobile;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** Shared Liquid Glass visual primitives for non-session pages. Values are in dp/sp. */
final class MobileUi {
    static final int DANGER_FILL = 0xFFD63026;
    static int BACKGROUND = LiquidGlass.CANVAS_BASE;
    static int INK = LiquidGlass.INK_PRIMARY;
    static int SECONDARY = LiquidGlass.INK_SECONDARY;
    static int TERTIARY = LiquidGlass.INK_TERTIARY;
    static int LINE = LiquidGlass.HAIRLINE;
    static int BLUE = LiquidGlass.ACCENT_BLUE;
    static int RED = LiquidGlass.ACCENT_CORAL;
    static int GREEN = LiquidGlass.ACCENT_EMERALD;
    static int AMBER = LiquidGlass.ACCENT_AMBER;

    static void syncTheme() {
        BACKGROUND = LiquidGlass.CANVAS_BASE;
        INK = LiquidGlass.INK_PRIMARY;
        SECONDARY = LiquidGlass.INK_SECONDARY;
        TERTIARY = LiquidGlass.INK_TERTIARY;
        LINE = LiquidGlass.HAIRLINE;
        BLUE = LiquidGlass.ACCENT_BLUE;
        RED = LiquidGlass.ACCENT_CORAL;
        GREEN = LiquidGlass.ACCENT_EMERALD;
        AMBER = LiquidGlass.ACCENT_AMBER;
    }

    // Converged Liquid Glass continuous corner & segmented metrics.
    static final int SETTINGS_CARD_RADIUS = LiquidGlass.R_LG; // 14dp single-layer inset cards
    static final int SEGMENT_HEIGHT = LiquidGlass.H_MD;       // 36dp
    static final int SEGMENT_INSET = 3;

    final Context context;
    final boolean dark;
    final int background, surface, input, ink, secondary, mutedIcon, line, blue, red, green;
    final int primaryFill, control, selection, accentSurface, warning, warningSurface, errorSurface, successSurface;

    MobileUi(Context context) {
        this.context = context;
        dark = LiquidGlass.isDark();
        background = LiquidGlass.CANVAS_BASE;
        surface = LiquidGlass.INSET_CARD_SOLID;
        input = LiquidGlass.INPUT_FIELD;
        ink = LiquidGlass.INK_PRIMARY;
        secondary = LiquidGlass.INK_SECONDARY;
        mutedIcon = LiquidGlass.INK_TERTIARY;
        line = LiquidGlass.HAIRLINE;
        blue = LiquidGlass.ACCENT_BLUE;
        red = LiquidGlass.ACCENT_CORAL;
        green = LiquidGlass.ACCENT_EMERALD;
        primaryFill = LiquidGlass.ACCENT_BLUE;
        control = LiquidGlass.SEGMENT_TRACK;
        selection = dark ? 0x2EB8E6FF : Color.WHITE;
        accentSurface = dark ? 0xFF102A42 : 0xFFD9F1FD;
        warning = LiquidGlass.ACCENT_AMBER;
        warningSurface = dark ? 0xFF3A2D14 : 0xFFFEF3C7;
        errorSurface = dark ? 0xFF3B1A26 : 0xFFFFE4E8;
        successSurface = dark ? 0xFF0E3329 : 0xFFD1FAE5;
    }

    int dp(float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

    GradientDrawable background(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    Drawable fieldBackground() {
        StateListDrawable states = new StateListDrawable();
        GradientDrawable focused = background(dark ? 0xCC0D1D33 : Color.WHITE, 12);
        focused.setStroke(dp(1.5f), blue);
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        GradientDrawable normal = background(input, 12);
        normal.setStroke(Math.max(1, dp(0.75f)), line);
        states.addState(new int[]{}, normal);
        return states;
    }

    /** Single-layer inset card (NO glass-on-glass). */
    void card(View view, int radius) {
        view.setBackground(LiquidGlass.insetCardDrawable(context, radius));
        view.setClipToOutline(true);
    }

    /** Floating elevated Liquid Glass hero card with top-lit specular border. */
    FrameLayout shadowCard(View content, int radius) {
        content.setBackground(LiquidGlass.heroCardGlass(context, radius));
        content.setClipToOutline(true);
        FrameLayout wrapper = new FrameLayout(context);
        wrapper.setClipChildren(false);
        wrapper.setClipToPadding(false);
        wrapper.addView(content, new FrameLayout.LayoutParams(-1, -2));
        return wrapper;
    }

    LinearLayout column() {
        LinearLayout v = new LinearLayout(context);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    LinearLayout pageColumn(int maxWidth) {
        LinearLayout v = new LinearLayout(context) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (maxWidth > 0 && MeasureSpec.getSize(widthSpec) > dp(maxWidth))
                    widthSpec = MeasureSpec.makeMeasureSpec(dp(maxWidth), MeasureSpec.EXACTLY);
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    LinearLayout row() {
        LinearLayout v = new LinearLayout(context);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    TextView text(String title, int size, boolean bold) {
        TextView v = new TextView(context);
        v.setText(title);
        v.setTextSize(size);
        v.setTextColor(INK);
        v.setIncludeFontPadding(false);
        if (bold) {
            if (size >= 22) {
                v.setTypeface(LiquidGlass.displayBold(context));
                v.setLetterSpacing(-0.025f);
            } else {
                v.setTypeface(LiquidGlass.displaySemiBold(context));
                if (size >= 15) v.setLetterSpacing(-0.01f);
            }
        } else {
            v.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        }
        return v;
    }
    TextView action(String title, int color, Runnable click) {
        TextView v = text(title, 15, true);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(color);
        v.setMinHeight(dp(LiquidGlass.H_LG));
        v.setClickable(true);
        v.setFocusable(true);
        LiquidGlass.attachPressFeedback(v, false);
        v.setOnClickListener(ignored -> click.run());
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return v;
    }

    /** Primary Glass CTA. */
    TextView primary(String title, Runnable click) {
        TextView v = LiquidGlass.primaryButton(context, title, false, click);
        v.setMaxLines(2);
        v.setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        return v;
    }

    /** Secondary Clear Glass CTA. */
    TextView secondary(String title, Runnable click) {
        return LiquidGlass.secondaryButton(context, title, false, click);
    }

    /** Circular/squircle clear glass icon button with top-lit rim. */
    View iconButton(String icon, String label, Runnable click) {
        FrameLayout box = new FrameLayout(context);
        box.setBackground(LiquidGlass.secondaryGlassButtonDrawable(context, 999));
        Icon glyph = new Icon(context, icon, LiquidGlass.INK_PRIMARY);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER);
        box.addView(glyph, p);
        box.setContentDescription(label);
        box.setClickable(true);
        box.setFocusable(true);
        LiquidGlass.attachPressFeedback(box, true);
        box.setOnClickListener(v -> click.run());
        return box;
    }

    Icon icon(String name, int color) { return new Icon(context, name, color); }

    void gap(LinearLayout parent, int height) {
        parent.addView(new View(context), new LinearLayout.LayoutParams(1, dp(height)));
    }

    /** Canonical 0.5dp HairlineDivider inset 10dp left/right. */
    void divider(LinearLayout parent) {
        parent.addView(LiquidGlass.hairlineDivider(context, 10));
    }

    LinearLayout.LayoutParams size(int width, int height) {
        return new LinearLayout.LayoutParams(width < 0 ? width : dp(width), height < 0 ? height : dp(height));
    }

    @android.annotation.SuppressLint("ViewConstructor")
    static class Icon extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String name;
        Icon(Context context, String name, int color) {
            super(context);
            this.name = name;
            paint.setColor(color);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void setName(String value) {
            if (name.equals(value)) return;
            name = value;
            invalidate();
        }
        void setColor(int color) {
            if (paint.getColor() != color) {
                paint.setColor(color);
                invalidate();
            }
        }
        @Override protected void onDraw(Canvas c) {
            c.save();
            c.translate(getPaddingLeft(), getPaddingTop());
            c.scale((getWidth() - getPaddingLeft() - getPaddingRight()) / 24f,
                    (getHeight() - getPaddingTop() - getPaddingBottom()) / 24f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.75f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            switch (name) {
                case "settings":
                    Path gear = new Path();
                    float[] toothAngles = {-17, -10, 10, 17};
                    for (int tooth = 0; tooth < 8; tooth++) {
                        for (int corner = 0; corner < 4; corner++) {
                            double angle = Math.toRadians(tooth * 45 - 90 + toothAngles[corner]);
                            float radius = corner == 0 || corner == 3 ? 7.5f : 10f;
                            float x = 12 + radius * (float) Math.cos(angle), y = 12 + radius * (float) Math.sin(angle);
                            if (tooth == 0 && corner == 0) gear.moveTo(x, y); else gear.lineTo(x, y);
                        }
                    }
                    gear.close(); c.drawPath(gear, paint); c.drawCircle(12, 12, 3.2f, paint); break;
                case "envelope":
                    c.drawRoundRect(2, 5, 22, 19, 2.5f, 2.5f, paint); path(c, 3, 6, 12, 13, 21, 6); break;
                case "bell":
                    Path bell = new Path();
                    bell.moveTo(6, 16);
                    bell.lineTo(6, 10.5f);
                    bell.arcTo(6, 4.5f, 18, 16.5f, 180, 180, false);
                    bell.lineTo(18, 16);
                    bell.lineTo(20, 18.5f);
                    bell.lineTo(4, 18.5f);
                    bell.close();
                    c.drawPath(bell, paint);
                    c.drawArc(9.5f, 18.5f, 14.5f, 22, 0, 180, false, paint);
                    break;
                case "bolt":
                    path(c, 13.5f, 2.5f, 5.5f, 13.5f, 11.5f, 13.5f, 10.5f, 21.5f, 18.5f, 10.5f, 12.5f, 10.5f, 13.5f, 2.5f);
                    break;
                case "user":
                    c.drawCircle(12, 8.2f, 3.8f, paint);
                    c.drawArc(4.5f, 14.5f, 19.5f, 25f, 190, 160, false, paint);
                    break;
                case "search":
                    c.drawCircle(10.5f, 10.5f, 6.5f, paint);
                    c.drawLine(15.3f, 15.3f, 20.5f, 20.5f, paint);
                    break;
                case "grid":
                    c.drawRoundRect(3.5f, 3.5f, 10.2f, 10.2f, 1.8f, 1.8f, paint);
                    c.drawRoundRect(13.8f, 3.5f, 20.5f, 10.2f, 1.8f, 1.8f, paint);
                    c.drawRoundRect(3.5f, 13.8f, 10.2f, 20.5f, 1.8f, 1.8f, paint);
                    c.drawRoundRect(13.8f, 13.8f, 20.5f, 20.5f, 1.8f, 1.8f, paint);
                    break;
                case "list":
                    c.drawLine(8, 6.5f, 20.5f, 6.5f, paint);
                    c.drawLine(8, 12f, 20.5f, 12f, paint);
                    c.drawLine(8, 17.5f, 20.5f, 17.5f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    c.drawCircle(4.5f, 6.5f, 1.25f, paint);
                    c.drawCircle(4.5f, 12f, 1.25f, paint);
                    c.drawCircle(4.5f, 17.5f, 1.25f, paint);
                    break;
                case "star":
                case "star_filled":
                    Path star = new Path();
                    for (int i = 0; i < 10; i++) {
                        double a = Math.toRadians(i * 36 - 90);
                        float r = (i % 2 == 0) ? 9.5f : 4.2f;
                        float sx = 12 + r * (float) Math.cos(a);
                        float sy = 12.2f + r * (float) Math.sin(a);
                        if (i == 0) star.moveTo(sx, sy); else star.lineTo(sx, sy);
                    }
                    star.close();
                    if (name.equals("star_filled")) paint.setStyle(Paint.Style.FILL);
                    c.drawPath(star, paint);
                    break;
                case "network":
                    c.drawCircle(12, 12, 9, paint);
                    c.drawOval(8, 3, 16, 21, paint);
                    c.drawLine(3.3f, 9.2f, 20.7f, 9.2f, paint);
                    c.drawLine(3.3f, 14.8f, 20.7f, 14.8f, paint);
                    break;
                case "shield":
                    Path shield = new Path();
                    shield.moveTo(12, 2.5f);
                    shield.lineTo(19.5f, 5.5f);
                    shield.lineTo(19.5f, 12.0f);
                    shield.quadTo(19.5f, 18.0f, 12, 21.5f);
                    shield.quadTo(4.5f, 18.0f, 4.5f, 12.0f);
                    shield.lineTo(4.5f, 5.5f);
                    shield.close();
                    c.drawPath(shield, paint);
                    break;
                case "info":
                    c.drawCircle(12, 12, 9, paint);
                    c.drawLine(12, 11, 12, 16.5f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    c.drawCircle(12, 7.6f, 1.15f, paint);
                    break;
                case "palette":
                    c.drawCircle(12, 12, 9, paint);
                    c.drawLine(12, 3, 12, 21, paint);
                    paint.setStyle(Paint.Style.FILL);
                    c.drawArc(3, 3, 21, 21, -90, 180, true, paint);
                    break;
                case "laptop":
                    c.drawRoundRect(4, 4.5f, 20, 16, 1.8f, 1.8f, paint);
                    path(c, 2, 19.5f, 22, 19.5f);
                    break;
                case "terminal":
                    c.drawRoundRect(3, 4.5f, 21, 19.5f, 2.4f, 2.4f, paint);
                    path(c, 7, 9.5f, 10.5f, 12, 7, 14.5f);
                    c.drawLine(12.5f, 14.5f, 17, 14.5f, paint);
                    break;
                case "phone":
                    c.drawRoundRect(6.5f, 2.5f, 17.5f, 21.5f, 2.4f, 2.4f, paint);
                    c.drawLine(10.5f, 18.5f, 13.5f, 18.5f, paint);
                    break;
                case "copy":
                    c.drawRoundRect(8.5f, 8.5f, 20, 20, 2, 2, paint);
                    path(c, 15.5f, 8.5f, 15.5f, 5, 5, 5, 5, 15.5f, 8.5f, 15.5f);
                    break;
                case "history":
                    c.drawArc(4, 4, 21, 21, 215, 315, false, paint); path(c, 3, 4, 3, 10, 9, 10); path(c, 12, 7, 12, 13, 16, 15); break;
                case "back": path(c, 15, 4, 7, 12, 15, 20); break;
                case "chevron": path(c, 9, 5, 16, 12, 9, 19); break;
                case "home": path(c, 2, 11, 12, 3, 22, 11); path(c, 5, 9, 5, 21, 10, 21, 10, 14, 14, 14, 14, 21, 19, 21, 19, 9); break;
                case "drive": path(c, 2, 14, 5, 5, 19, 5, 22, 14); c.drawRoundRect(2, 13, 22, 20, 2, 2, paint); c.drawPoint(6, 16.5f, paint); break;
                case "up": path(c, 5, 11, 12, 4, 19, 11); path(c, 12, 4, 12, 20); break;
                case "upload":
                case "download":
                    path(c, 3, 15, 3, 20, 21, 20, 21, 15); path(c, 12, 3, 12, 15);
                    if (name.equals("upload")) path(c, 6, 9, 12, 3, 18, 9); else path(c, 6, 9, 12, 15, 18, 9);
                    break;
                case "check": path(c, 5, 12, 10, 17, 19, 7); break;
                case "document":
                    path(c, 5, 2, 14, 2, 20, 8, 20, 22, 5, 22, 5, 2); path(c, 14, 2, 14, 8, 20, 8);
                    path(c, 9, 12, 16, 12); path(c, 9, 16, 14, 16); break;
                case "sheet":
                    c.drawRoundRect(3, 3, 21, 21, 2, 2, paint); path(c, 3, 9, 21, 9); path(c, 3, 15, 21, 15); path(c, 10, 9, 10, 21); break;
                case "archive":
                    path(c, 3, 7, 12, 2, 21, 7, 21, 17, 12, 22, 3, 17, 3, 7, 12, 12, 21, 7);
                    path(c, 12, 12, 12, 22); path(c, 7.5f, 4.5f, 16.5f, 9.5f); break;
                case "photo":
                    c.drawRoundRect(2, 3, 22, 21, 2, 2, paint); c.drawCircle(8, 9, 2, paint);
                    path(c, 3, 19, 9, 13, 12, 16, 17, 10, 22, 15); break;
                case "film":
                    c.drawRoundRect(2, 4, 22, 20, 3, 3, paint); path(c, 10, 9, 15, 12, 10, 15, 10, 9); break;
                case "audiofile":
                    path(c, 9, 17, 9, 6, 20, 3, 20, 14); c.drawOval(3, 15, 9, 20, paint); c.drawOval(14, 12, 20, 17, paint); break;
                case "rotate":
                    c.drawRoundRect(8, 5, 16, 19, 1.5f, 1.5f, paint);
                    c.drawArc(2, 2, 22, 22, 155, 105, false, paint); path(c, 2, 12, 3, 16, 6, 13);
                    c.drawArc(2, 2, 22, 22, 335, 105, false, paint); path(c, 18, 11, 21, 8, 22, 12); break;
                case "refresh": c.drawArc(4, 4, 20, 20, 35, 310, false, paint); path(c, 20, 3, 20, 9, 14, 9); break;
                case "close": path(c, 6, 6, 18, 18); path(c, 18, 6, 6, 18); break;
                case "arrow": path(c, 4, 12, 20, 12); path(c, 14, 6, 20, 12, 14, 18); break;
                case "command":
                    for (int i = 0; i < 4; i++) {
                        c.drawArc(3, 3, 9, 9, 90, 270, false, paint);
                        c.drawLine(9, 6, 9, 18, paint);
                        c.rotate(90, 12, 12);
                    }
                    break;
                case "keyboard_hide":
                    c.drawRoundRect(2, 2, 22, 16, 2, 2, paint);
                    for (int y = 6; y <= 9; y += 3) for (int x = 6; x <= 18; x += 4) c.drawPoint(x, y, paint);
                    c.drawLine(7, 13, 17, 13, paint); path(c, 7, 20, 12, 23, 17, 20); break;
                case "gamepad":
                    path(c, 2, 16, 4, 7, 7, 5, 17, 5, 20, 7, 22, 16, 20, 19, 17, 18, 14, 15, 10, 15, 7, 18, 4, 19, 2, 16);
                    path(c, 6, 10, 10, 10); path(c, 8, 8, 8, 12); c.drawPoint(15, 11, paint); c.drawPoint(18, 9, paint); break;
                case "keyboard":
                    c.drawRoundRect(2, 5, 22, 19, 3, 3, paint);
                    for (int y = 9; y <= 12; y += 3) for (int x = 6; x <= 18; x += 4) c.drawPoint(x, y, paint);
                    c.drawLine(7, 16, 17, 16, paint); break;
                case "display":
                case "monitor_eye":
                    c.drawRoundRect(2, 3, 22, 17, 2, 2, paint);
                    path(c, 12, 17, 12, 21); path(c, 7, 21, 17, 21);
                    if (name.equals("display")) break;
                    Path eye = new Path();
                    eye.setFillType(Path.FillType.EVEN_ODD);
                    eye.moveTo(5, 10); eye.quadTo(12, 2, 19, 10); eye.quadTo(12, 18, 5, 10); eye.close();
                    eye.addCircle(12, 10, 2.3f, Path.Direction.CCW);
                    eye.addCircle(12, 10, 1, Path.Direction.CW);
                    paint.setStyle(Paint.Style.FILL);
                    c.drawPath(eye, paint);
                    break;
                case "sliders":
                    for (int y = 6; y <= 18; y += 6) { c.drawLine(3, y, 21, y, paint); c.drawCircle(y == 12 ? 15 : 8, y, 2, paint); } break;
                case "microphone": c.drawRoundRect(9, 2, 15, 14, 3, 3, paint); c.drawArc(5, 4, 19, 18, 0, 180, false, paint); path(c, 12, 18, 12, 22); path(c, 8, 22, 16, 22); break;
                case "audio": path(c, 3, 9, 7, 9, 12, 4, 12, 20, 7, 15, 3, 15, 3, 9); c.drawArc(10, 5, 21, 19, -65, 130, false, paint); break;
                case "mouse": c.drawRoundRect(5, 2, 19, 22, 7, 7, paint); path(c, 12, 3, 12, 10); break;
                case "invert_wheel":
                    c.drawRoundRect(1, 3, 13, 21, 6, 6, paint); path(c, 7, 6, 7, 10);
                    path(c, 19, 4, 19, 20); path(c, 16, 7, 19, 4, 22, 7); path(c, 16, 17, 19, 20, 22, 17);
                    break;
                case "cursor_follow":
                    path(c, 1, 2, 12, 9, 6.5f, 10, 10, 17, 7, 18.5f, 4, 12, 1, 16, 1, 2);
                    c.drawRoundRect(14, 9, 23, 22, 4.5f, 4.5f, paint);
                    path(c, 18.5f, 11.5f, 18.5f, 14);
                    break;
                case "cursor_lock":
                    path(c, 1, 2, 13, 10, 7, 11, 10, 17, 7, 18.5f, 4, 12, 1, 16, 1, 2);
                    c.drawRoundRect(12.5f, 16, 20, 22, 1.5f, 1.5f, paint);
                    break;
                case "cursor_shackle":
                    c.drawLine(14, 16, 14, 12.5f, paint);
                    c.drawArc(14, 10.25f, 18.5f, 14.75f, 180, 180, false, paint);
                    c.drawLine(18.5f, 12.5f, 18.5f, 16, paint);
                    break;
                case "folder": path(c, 2, 19, 2, 5, 9, 5, 12, 8, 22, 8, 22, 19, 2, 19); break;
                case "chart": path(c, 3, 3, 3, 21, 22, 21); path(c, 7, 17, 7, 13); path(c, 12, 17, 12, 8); path(c, 18, 17, 18, 4); break;
                case "lock": c.drawRoundRect(5, 10, 19, 22, 2, 2, paint); c.drawArc(8, 2, 16, 15, 180, 180, false, paint); c.drawPoint(12, 16, paint); break;
                case "key":
                    paint.setStyle(Paint.Style.FILL); c.drawCircle(7, 8, 5, paint);
                    paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(4); path(c, 10, 11, 19, 20); path(c, 15, 16, 18, 13); path(c, 18, 19, 21, 16);
                    paint.setStyle(Paint.Style.FILL); int keyColor = paint.getColor(); paint.setColor(LiquidGlass.CANVAS_BASE); c.drawCircle(6, 7, 1.5f, paint); paint.setColor(keyColor); break;
                case "unlock": c.drawRoundRect(5, 10, 19, 22, 2, 2, paint); c.drawArc(8, 2, 16, 15, 180, 150, false, paint); c.drawPoint(12, 16, paint); break;
                case "clipboard": c.drawRoundRect(4, 4, 20, 22, 2, 2, paint); c.drawRoundRect(8, 2, 16, 7, 2, 2, paint); break;
                case "eye": path(c, 2, 12, 6, 7, 12, 5, 18, 7, 22, 12, 18, 17, 12, 19, 6, 17, 2, 12); c.drawCircle(12, 12, 3, paint); break;
                case "eye_off":
                    Path hiddenEye = new Path();
                    hiddenEye.moveTo(10, 5); hiddenEye.cubicTo(15, 4, 19, 8, 22, 12);
                    hiddenEye.quadTo(20.4f, 14.7f, 18, 17);
                    hiddenEye.moveTo(6, 6); hiddenEye.quadTo(3.5f, 8.5f, 2, 12);
                    hiddenEye.cubicTo(7, 20, 13, 21, 18, 17);
                    hiddenEye.moveTo(10, 10); hiddenEye.cubicTo(8, 13, 11, 16, 14, 14);
                    c.drawPath(hiddenEye, paint); path(c, 3, 3, 21, 21); break;
                default: c.drawCircle(12, 12, 9, paint); path(c, 12, 10, 12, 17); c.drawPoint(12, 6, paint);
            }
            c.restore();
        }
        private void path(Canvas c, float... values) {
            Path p = new Path();
            p.moveTo(values[0], values[1]);
            for (int i = 2; i < values.length; i += 2) p.lineTo(values[i], values[i + 1]);
            c.drawPath(p, paint);
        }
    }
}
