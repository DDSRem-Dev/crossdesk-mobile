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
    // Canonical Liquid Glass Luminous Accents
    static final int BRAND_BLUE = LiquidGlass.ACCENT_BLUE;             // #5C94FA
    static final int BRAND_BLUE_PRESSED = 0xFF427CE8;
    static final int SELECTED_BORDER_BLUE = 0xFF7CABFF;
    static final int BRAND_BLUE_TRANSLUCENT = 0x335C94FA;

    // Translucent Dark Glass & Inset Surface Palette
    static final int NAV_BAR_BG = 0xBF0B0E16;                          // Feathered dark dock fallback
    static final int DRAWER_BG = 0xE00C0F18;                           // Translucent dark glass drawer fallback
    static final int CARD_DARK_BG = 0x42000000;                        // Single-layer dark inset card inside drawer
    static final int CARD_DARK_ELEVATED = 0x1AFFFFFF;                  // Subtle glass button / segment fill
    static final int EDITOR_DARK_BG = LiquidGlass.CANVAS_BASE;         // Fullscreen editor aurora base
    static final int KEYBOARD_DARK_BG = 0xEB0E111B;                    // Docked & floating PC keyboard shell
    static final int KEYCAP_BG = 0x1EFFFFFF;                           // Luminous translucent alphanumeric keycap
    static final int KEYCAP_SPECIAL_BG = 0x10FFFFFF;                   // Subtle translucent modifier keycap
    static final int KEYCAP_ACTIVE_BG = LiquidGlass.ACCENT_BLUE;

    static final int FLOATING_BALL_BG = 0xB8101420;
    static final int FLOATING_BALL_RING = 0x4DFFFFFF;
    static final int VK_CAPSULE_FILL = 0x5C0E121E;                     // Optical smoked glass VK capsule
    static final int VK_CAPSULE_STROKE = 0x80FFFFFF;
    static final int VK_LOCKED_FILL = 0x8C5C94FA;

    // Canonical Fixed Dark HUD Ink & Hairline Tokens (in-session video overlays)
    static final int TEXT_PRIMARY_DARK = 0xF5FFFFFF;      // white 0.96
    static final int TEXT_SECONDARY_DARK = 0x9EFFFFFF;    // white 0.62
    static final int TEXT_MUTED_DARK = 0x75FFFFFF;        // white 0.46
    static final int DIVIDER_DARK = 0x12FFFFFF;           // white 0.07

    // Theme-Adaptive Fullscreen Page Tokens (Plan Library & File Transfer)
    static int LIGHT_PAGE_BG = LiquidGlass.CANVAS_BASE;
    static int LIGHT_CARD_BG = LiquidGlass.INSET_CARD;
    static int LIGHT_SUBTLE_BG = LiquidGlass.SEGMENT_TRACK;
    static int TEXT_PRIMARY_LIGHT = LiquidGlass.INK_PRIMARY;
    static int TEXT_SECONDARY_LIGHT = LiquidGlass.INK_SECONDARY;
    static int DIVIDER_LIGHT = LiquidGlass.HAIRLINE;

    static void syncTheme() {
        LIGHT_PAGE_BG = LiquidGlass.CANVAS_BASE;
        LIGHT_CARD_BG = LiquidGlass.INSET_CARD;
        LIGHT_SUBTLE_BG = LiquidGlass.SEGMENT_TRACK;
        TEXT_PRIMARY_LIGHT = LiquidGlass.INK_PRIMARY;
        TEXT_SECONDARY_LIGHT = LiquidGlass.INK_SECONDARY;
        DIVIDER_LIGHT = LiquidGlass.HAIRLINE;
    }

    // Luminous Semantic Status Colors (fixed luminous for dark video HUDs)
    static final int DANGER_RED = 0xFFFF7A75;
    static final int WARNING_YELLOW_BG = 0xE0291D08;
    static final int WARNING_YELLOW_TEXT = 0xFFFABE52;
    static final int SUCCESS_GREEN = 0xFF4CDB90;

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
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif",
                bold ? Typeface.BOLD : Typeface.NORMAL));
        return tv;
    }

    /** Compact Liquid Glass CTA: Primary white-tinted glass (#0F0F0F ink) or Secondary clear glass. */
    static TextView pillButton(Context ctx, String text, boolean primary, Runnable onClick) {
        TextView btn = primary
                ? LiquidGlass.primaryButton(ctx, text, true, onClick)
                : LiquidGlass.secondaryButton(ctx, text, true, onClick);
        btn.setMinHeight(dp(ctx, 32));
        btn.setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 14), dp(ctx, 6));
        return btn;
    }

    static View divider(Context ctx, boolean dark) {
        return LiquidGlass.hairlineDivider(ctx, 10);
    }
}
