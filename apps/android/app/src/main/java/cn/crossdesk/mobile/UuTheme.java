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
 * Shared NetEase UU Remote v4.50.1 visual design tokens and geometric UI builders.
 */
final class UuTheme {
    // Core UU Brand & Dark Session Palette
    static final int BRAND_BLUE = 0xFF3A7BFC;
    static final int BRAND_BLUE_PRESSED = 0xFF2B64D9;
    static final int SELECTED_BORDER_BLUE = 0xFF639CFF;
    static final int BRAND_BLUE_TRANSLUCENT = 0x333A7BFC;

    static final int NAV_BAR_BG = 0xB3000000;          // 70% black primary nav strip
    static final int DRAWER_BG = 0xD918191E;           // 85% dark control center drawer
    static final int CARD_DARK_BG = 0xFF25262E;        // Control center card fill
    static final int CARD_DARK_ELEVATED = 0xFF2F313B;  // Segmented / button fill
    static final int EDITOR_DARK_BG = 0xFF28282F;      // Fullscreen key/macro/folder editor bg
    static final int KEYBOARD_DARK_BG = 0xEB1B1C22;    // Docked & floating PC keyboard panel
    static final int KEYCAP_BG = 0xFF32343F;
    static final int KEYCAP_SPECIAL_BG = 0xFF272932;
    static final int KEYCAP_ACTIVE_BG = 0xFF3A7BFC;

    static final int FLOATING_BALL_BG = 0xCC1E2028;
    static final int FLOATING_BALL_RING = 0x66FFFFFF;
    static final int VK_CAPSULE_FILL = 0x4D14161C;
    static final int VK_CAPSULE_STROKE = 0xB3FFFFFF;
    static final int VK_LOCKED_FILL = 0x803A7BFC;

    // Text & Divider Tokens (Dark)
    static final int TEXT_PRIMARY_DARK = 0xFFFFFFFF;
    static final int TEXT_SECONDARY_DARK = 0xFFA6AAB8;
    static final int TEXT_MUTED_DARK = 0xFF6E7282;
    static final int DIVIDER_DARK = 0x24FFFFFF;

    // Light Theme Tokens (Plan Library & File Transfer Page)
    static final int LIGHT_PAGE_BG = 0xFFF5F6FA;
    static final int LIGHT_CARD_BG = 0xFFFFFFFF;
    static final int LIGHT_SUBTLE_BG = 0xFFEEF1F7;
    static final int TEXT_PRIMARY_LIGHT = 0xFF1A1C24;
    static final int TEXT_SECONDARY_LIGHT = 0xFF6B7080;
    static final int DIVIDER_LIGHT = 0xFFE3E6EE;

    // Semantic Status Colors
    static final int DANGER_RED = 0xFFFF4D4F;
    static final int WARNING_YELLOW_BG = 0xE63D2E08;
    static final int WARNING_YELLOW_TEXT = 0xFFFFC53D;
    static final int SUCCESS_GREEN = 0xFF36CFC9;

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
        gd.setStroke(Math.max(1, dp(ctx, 1.2f)), strokeColor, dpF(ctx, 4), dpF(ctx, 3));
        return gd;
    }

    static Drawable rippleRoundRect(Context ctx, int fillColor, float radiusDp, int strokeWidthPx, int strokeColor) {
        GradientDrawable content = roundRect(fillColor, dpF(ctx, radiusDp), strokeWidthPx, strokeColor);
        GradientDrawable mask = roundRect(Color.WHITE, dpF(ctx, radiusDp), 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, mask);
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
        tv.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return tv;
    }

    static TextView pillButton(Context ctx, String text, boolean primary, Runnable onClick) {
        TextView btn = label(ctx, text, 13, Color.WHITE, true);
        btn.setGravity(Gravity.CENTER);
        int padH = dp(ctx, 14);
        int padV = dp(ctx, 7);
        btn.setPadding(padH, padV, padH, padV);
        btn.setBackground(rippleRoundRect(ctx,
                primary ? BRAND_BLUE : CARD_DARK_ELEVATED,
                8,
                primary ? 0 : Math.max(1, dp(ctx, 1)),
                primary ? 0 : DIVIDER_DARK));
        btn.setOnClickListener(v -> {
            if (onClick != null) onClick.run();
        });
        return btn;
    }

    static View divider(Context ctx, boolean dark) {
        View v = new View(ctx);
        v.setBackgroundColor(dark ? DIVIDER_DARK : DIVIDER_LIGHT);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 0.8f))));
        return v;
    }
}
