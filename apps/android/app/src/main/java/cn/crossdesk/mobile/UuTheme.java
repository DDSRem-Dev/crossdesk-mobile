package cn.crossdesk.mobile;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Shared in-session Liquid Glass & Dark Micro-Aurora visual design tokens and builders.
 */
final class UuTheme {
    // Canonical Glacier Mist Luminous Accents (dynamic so Light/Dark switch syncs cleanly!)
    static int BRAND_BLUE = LiquidGlass.ACCENT_BLUE;
    static int BRAND_BLUE_PRESSED = LiquidGlass.ACCENT_BLUE_DEEP;
    static int SELECTED_BORDER_BLUE = 0xFF67DAFC;
    static int BRAND_BLUE_TRANSLUCENT = 0x3338BDF8;

    // Translucent Arctic Dark Glass & Inset Surface Palette (in-session video overlays)
    static final int NAV_BAR_BG = 0xB8070F1C;
    static final int DRAWER_BG = 0xD608111F;
    static final int CARD_DARK_BG = 0x52081222;
    static final int CARD_DARK_ELEVATED = 0x1CBAE6FD;
    static int EDITOR_DARK_BG = LiquidGlass.CANVAS_BASE;
    static final int KEYBOARD_DARK_BG = 0xE608101D;
    static final int KEYCAP_BG = 0x21D1EEFF;
    static final int KEYCAP_SPECIAL_BG = 0x12BAE6FD;
    static int KEYCAP_ACTIVE_BG = LiquidGlass.ACCENT_BLUE;

    static final int FLOATING_BALL_BG = 0xB8081222;
    static final int FLOATING_BALL_RING = 0x52BAE6FD;
    static final int VK_CAPSULE_FILL = 0x62081222;
    static final int VK_CAPSULE_STROKE = 0x80BAE6FD;
    static final int VK_LOCKED_FILL = 0x8C38BDF8;

    // Canonical Fixed Dark HUD Ink & Hairline Tokens (in-session video overlays)
    static final int TEXT_PRIMARY_DARK = 0xF5F3F8FF;
    static final int TEXT_SECONDARY_DARK = 0xC4A9BFD6;
    static final int TEXT_MUTED_DARK = 0x8F758FA8;
    static final int DIVIDER_DARK = 0x1ABAE6FD;

    // Theme-Adaptive Fullscreen Page Tokens (Plan Library & File Transfer)
    static int LIGHT_PAGE_BG = LiquidGlass.CANVAS_BASE;
    static int LIGHT_CARD_BG = LiquidGlass.INSET_CARD;
    static int LIGHT_SUBTLE_BG = LiquidGlass.SEGMENT_TRACK;
    static int TEXT_PRIMARY_LIGHT = LiquidGlass.INK_PRIMARY;
    static int TEXT_SECONDARY_LIGHT = LiquidGlass.INK_SECONDARY;
    static int DIVIDER_LIGHT = LiquidGlass.HAIRLINE;

    // Semantic Status Colors (dynamically synced for Light/Dark)
    static int DANGER_RED = LiquidGlass.ACCENT_CORAL;
    static final int WARNING_YELLOW_BG = 0xE0291D08;
    static int WARNING_YELLOW_TEXT = LiquidGlass.ACCENT_AMBER;
    static int SUCCESS_GREEN = LiquidGlass.ACCENT_EMERALD;

    static void syncTheme() {
        BRAND_BLUE = LiquidGlass.ACCENT_BLUE;
        BRAND_BLUE_PRESSED = LiquidGlass.ACCENT_BLUE_DEEP;
        BRAND_BLUE_TRANSLUCENT = LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.20f);
        EDITOR_DARK_BG = LiquidGlass.CANVAS_BASE;
        KEYCAP_ACTIVE_BG = LiquidGlass.ACCENT_BLUE;
        LIGHT_PAGE_BG = LiquidGlass.CANVAS_BASE;
        LIGHT_CARD_BG = LiquidGlass.INSET_CARD;
        LIGHT_SUBTLE_BG = LiquidGlass.SEGMENT_TRACK;
        TEXT_PRIMARY_LIGHT = LiquidGlass.INK_PRIMARY;
        TEXT_SECONDARY_LIGHT = LiquidGlass.INK_SECONDARY;
        DIVIDER_LIGHT = LiquidGlass.HAIRLINE;
        DANGER_RED = LiquidGlass.ACCENT_CORAL;
        WARNING_YELLOW_TEXT = LiquidGlass.ACCENT_AMBER;
        SUCCESS_GREEN = LiquidGlass.ACCENT_EMERALD;
    }

    private UuTheme() {}

    static int dp(Context ctx, float value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    static float dpF(Context ctx, float value) {
        return value * ctx.getResources().getDisplayMetrics().density;
    }

    static GradientDrawable roundRect(int fillColor, float radiusPx, int strokeWidthPx, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) {
            gd.setStroke(strokeWidthPx, strokeColor);
        }
        return gd;
    }

    static GradientDrawable circle(int fillColor, int strokeWidthPx, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(fillColor);
        if (strokeWidthPx > 0) {
            gd.setStroke(strokeWidthPx, strokeColor);
        }
        return gd;
    }

    static GradientDrawable dashedRoundRect(Context ctx, int fillColor, float radiusDp, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setCornerRadius(dpF(ctx, radiusDp));
        gd.setStroke(Math.max(1, dp(ctx, 1.1f)), strokeColor, dpF(ctx, 4), dpF(ctx, 3));
        return gd;
    }

    static Drawable rippleRoundRect(Context ctx, int fillColor, float radiusDp, int strokeWidthPx, int strokeColor) {
        GradientDrawable content = roundRect(fillColor, dpF(ctx, radiusDp), strokeWidthPx, strokeColor);
        GradientDrawable mask = roundRect(Color.WHITE, dpF(ctx, radiusDp), 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(0x28FFFFFF), content, mask);
    }

    static Drawable icon(Context ctx, int drawableRes, int tintColor) {
        Drawable raw = ctx.getDrawable(drawableRes);
        if (raw == null) return null;
        Drawable d = raw.mutate();
        d.setTint(tintColor);
        return d;
    }

    static ImageView iconView(Context ctx, int drawableRes, int tintColor, float sizeDp) {
        ImageView iv = new ImageView(ctx);
        iv.setImageDrawable(icon(ctx, drawableRes, tintColor));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int px = dp(ctx, sizeDp);
        iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
        return iv;
    }

    static TextView label(Context ctx, String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setIncludeFontPadding(false);
        tv.setTypeface(bold ? LiquidGlass.displaySemiBold(ctx) : Typeface.create("sans-serif", Typeface.NORMAL));
        if (bold && sp >= 15f) tv.setLetterSpacing(-0.015f);
        return tv;
    }

    /** Compact Liquid Glass CTA: adaptive to current Light/Dark theme. */
    static TextView pillButton(Context ctx, String text, boolean primary, Runnable onClick) {
        TextView btn = primary
                ? LiquidGlass.primaryButton(ctx, text, true, onClick)
                : LiquidGlass.secondaryButton(ctx, text, true, onClick);
        btn.setMinHeight(dp(ctx, 32));
        btn.setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 14), dp(ctx, 6));
        return btn;
    }

    /** Always-dark translucent pill button for in-session dark drawers/HUDs even when system theme is Light. */
    static TextView darkPillButton(Context ctx, String text, boolean primary, Runnable onClick) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btn.setTypeface(LiquidGlass.displayBold(ctx));
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setIncludeFontPadding(false);
        btn.setMinHeight(dp(ctx, 32));
        btn.setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 14), dp(ctx, 6));
        if (primary) {
            btn.setTextColor(0xFF041524);
            btn.setBackground(roundRect(0xFF38BDF8, dpF(ctx, 999), Math.max(1, dp(ctx, 0.7f)), 0x66E0F2FE));
        } else {
            btn.setTextColor(TEXT_PRIMARY_DARK);
            btn.setBackground(roundRect(0x28BAE6FD, dpF(ctx, 999), Math.max(1, dp(ctx, 0.7f)), 0x3DFFFFFF));
        }
        btn.setClickable(true);
        btn.setFocusable(true);
        LiquidGlass.attachPressFeedback(btn, false);
        btn.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            if (onClick != null) onClick.run();
        });
        return btn;
    }

    static View divider(Context ctx, boolean dark) {
        if (!dark) return LiquidGlass.hairlineDivider(ctx, 10);
        View v = new View(ctx);
        v.setBackgroundColor(DIVIDER_DARK);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 0.5f)));
        int m = dp(ctx, 10);
        lp.leftMargin = m;
        lp.rightMargin = m;
        v.setLayoutParams(lp);
        return v;
    }
}
