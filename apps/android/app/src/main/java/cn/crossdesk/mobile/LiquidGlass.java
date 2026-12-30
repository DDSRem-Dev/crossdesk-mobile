package cn.crossdesk.mobile;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Canonical Adaptive Liquid Glass & Micro-Aurora Design System for Android (Dark + Light Modes).
 *
 * Implements Duoasa/Liquid-Glass-Design-Spec tokens, optical layering (no glass-on-glass),
 * smoothstep feathered glass shells, concentric continuous corners, tabular numerals,
 * tactile press feedback, and AGSL RuntimeShader enhancement on API 33+ with layered Canvas
 * optical shaders on API 26–32.
 */
final class LiquidGlass {

    // -------------------------------------------------------------------------
    // Theme Modes (Follow System / Light / Dark)
    // -------------------------------------------------------------------------
    static final String THEME_PREF_KEY = "appThemeMode";
    static final int THEME_SYSTEM = 0;
    static final int THEME_LIGHT = 1;
    static final int THEME_DARK = 2;

    private static boolean lightTheme = false;

    static boolean isLightTheme() {
        return lightTheme;
    }

    static boolean isDark() {
        return !lightTheme;
    }

    static ThemeMode.Choice readThemeChoice(android.content.SharedPreferences preferences) {
        if (!preferences.contains("themeMode") && preferences.contains(THEME_PREF_KEY)) {
            int legacy = preferences.getInt(THEME_PREF_KEY, THEME_SYSTEM);
            ThemeMode.Choice migrated = legacy == THEME_LIGHT ? ThemeMode.Choice.LIGHT
                    : legacy == THEME_DARK ? ThemeMode.Choice.DARK : ThemeMode.Choice.SYSTEM;
            ThemeMode.save(preferences, migrated);
            return migrated;
        }
        return ThemeMode.read(preferences);
    }

    static boolean applyThemeChoice(Context ctx, ThemeMode.Choice choice) {
        int mode = choice == ThemeMode.Choice.LIGHT ? THEME_LIGHT
                : choice == ThemeMode.Choice.DARK ? THEME_DARK : THEME_SYSTEM;
        return applyTheme(ctx, mode);
    }

    /**
     * Resolves and applies Dark or Light Liquid Glass tokens across LiquidGlass, MobileUi, and UuTheme.
     * Returns true if the resolved light/dark polarity changed.
     */
    static boolean applyTheme(Context ctx, int mode) {
        boolean nextLight;
        if (mode == THEME_LIGHT) {
            nextLight = true;
        } else if (mode == THEME_DARK) {
            nextLight = false;
        } else {
            int nightMask = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            nextLight = (nightMask != Configuration.UI_MODE_NIGHT_YES);
        }
        boolean changed = (nextLight != lightTheme);
        lightTheme = nextLight;

        if (lightTheme) {
            ACCENT_BLUE = 0xFF0284C7;
            ACCENT_BLUE_DEEP = 0xFF0369A1;
            ACCENT_EMERALD = 0xFF059669;
            ACCENT_EMERALD_GLASS = 0x26059669;
            ACCENT_EMERALD_FALLBACK = 0xFF059669;
            ACCENT_AMBER = 0xFFD97706;
            ACCENT_VIOLET = 0xFF4F46E5;
            ACCENT_CYAN = 0xFF0891B2;
            ACCENT_CORAL = 0xFFE11D48;

            CANVAS_BASE = 0xFFEEF5FB;
            SCRIM_TOP = 0xE6F7FBFF;
            SCRIM_BOTTOM = 0xF2E6F0F9;
            INSET_CARD = 0xB8FFFFFF;
            INSET_CARD_SOLID = 0xF5FCFEFF;
            INPUT_FIELD = 0xDCFFFFFF;
            STATUS_PILL = 0xCCFFFFFF;
            SEGMENT_TRACK = 0x110C1929;
            CHIP_SURFACE = 0x140284C7;
            SWIPE_ROW_BG = 0xFFF4F9FD;

            INK_PRIMARY = 0xF50C1929;
            INK_SECONDARY = 0xE03E5570;
            INK_TERTIARY = 0xC7647D99;
            INK_ON_PRIMARY = 0xFFFFFFFF;
            INK_ON_PRIMARY_DISABLED = 0xB8FFFFFF;
            GLASS_TEXT_SHADOW = 0x00000000;

            BORDER_TOP_LIT_0 = 0xF5FFFFFF;
            BORDER_TOP_LIT_1 = 0x52FFFFFF;
            BORDER_TOP_LIT_2 = 0x1A0C2440;
            CARD_STROKE = 0x170C2440;
            HAIRLINE = 0x160C2440;
            FOCUS_RING = 0xA80284C7;
        } else {
            ACCENT_BLUE = 0xFF38BDF8;
            ACCENT_BLUE_DEEP = 0xFF0EA5E9;
            ACCENT_EMERALD = 0xFF34D399;
            ACCENT_EMERALD_GLASS = 0x5C10B981;
            ACCENT_EMERALD_FALLBACK = 0xFF10B981;
            ACCENT_AMBER = 0xFFFBBF24;
            ACCENT_VIOLET = 0xFF818CF8;
            ACCENT_CYAN = 0xFF67E8F9;
            ACCENT_CORAL = 0xFFFB7185;

            CANVAS_BASE = 0xFF070D17;
            SCRIM_TOP = 0xDB070E1A;
            SCRIM_BOTTOM = 0xEB0A1322;
            INSET_CARD = 0x85132033;
            INSET_CARD_SOLID = 0xF20E1828;
            INPUT_FIELD = 0xA30A1526;
            STATUS_PILL = 0x8F0D1B2E;
            SEGMENT_TRACK = 0x7A060D18;
            CHIP_SURFACE = 0x1C38BDF8;
            SWIPE_ROW_BG = 0xFF0B1422;

            INK_PRIMARY = 0xF5F3F8FF;
            INK_SECONDARY = 0xD6A9BFD6;
            INK_TERTIARY = 0xAD758FA8;
            INK_ON_PRIMARY = 0xFF041524;
            INK_ON_PRIMARY_DISABLED = 0x85041524;
            GLASS_TEXT_SHADOW = 0x57000000;

            BORDER_TOP_LIT_0 = 0x52D9F5FF;
            BORDER_TOP_LIT_1 = 0x1AFFFFFF;
            BORDER_TOP_LIT_2 = 0x1A38BDF8;
            CARD_STROKE = 0x21BAE6FD;
            HAIRLINE = 0x1ABAE6FD;
            FOCUS_RING = 0xB838BDF8;
        }
        MobileUi.syncTheme();
        UuTheme.syncTheme();
        return changed;
    }

    // -------------------------------------------------------------------------
    // Dynamic Glacier Mist Theme Accents
    // -------------------------------------------------------------------------
    static int ACCENT_BLUE = 0xFF38BDF8;
    static int ACCENT_BLUE_DEEP = 0xFF0EA5E9;
    static int ACCENT_EMERALD = 0xFF34D399;
    static int ACCENT_EMERALD_GLASS = 0x5C10B981;
    static int ACCENT_EMERALD_FALLBACK = 0xFF10B981;
    static int ACCENT_AMBER = 0xFFFBBF24;
    static int ACCENT_VIOLET = 0xFF818CF8;
    static int ACCENT_CYAN = 0xFF67E8F9;
    static int ACCENT_CORAL = 0xFFFB7185;

    // -------------------------------------------------------------------------
    // Dynamic Surfaces (Arctic Deep Glass in Dark, Glacier Mist Crystal in Light)
    // -------------------------------------------------------------------------
    static int CANVAS_BASE = 0xFF070D17;
    static int SCRIM_TOP = 0xDB070E1A;
    static int SCRIM_BOTTOM = 0xEB0A1322;
    static int INSET_CARD = 0x85132033;
    static int INSET_CARD_SOLID = 0xF20E1828;
    static final int INSET_CARD_DRAWER = 0x2EFFFFFF;
    static final int DRAWER_INSET = 0x52081222;
    static int INPUT_FIELD = 0xA30A1526;
    static int STATUS_PILL = 0x8F0D1B2E;
    static int SEGMENT_TRACK = 0x7A060D18;
    static int CHIP_SURFACE = 0x1C38BDF8;
    static int SWIPE_ROW_BG = 0xFF0B1422;
    static final int ISLAND_DARK_CARD = 0xAD081222;

    // -------------------------------------------------------------------------
    // Dynamic Ink
    // -------------------------------------------------------------------------
    static int INK_PRIMARY = 0xF5F3F8FF;
    static int INK_SECONDARY = 0xD6A9BFD6;
    static int INK_TERTIARY = 0xAD758FA8;
    static int INK_ON_PRIMARY = 0xFF041524;
    static int INK_ON_PRIMARY_DISABLED = 0x85041524;
    static int GLASS_TEXT_SHADOW = 0x57000000;

    // -------------------------------------------------------------------------
    // Dynamic Borders & Hairlines
    // -------------------------------------------------------------------------
    static int BORDER_TOP_LIT_0 = 0x52D9F5FF;
    static int BORDER_TOP_LIT_1 = 0x1AFFFFFF;
    static int BORDER_TOP_LIT_2 = 0x1A38BDF8;
    static int CARD_STROKE = 0x21BAE6FD;
    static int HAIRLINE = 0x1ABAE6FD;
    static int FOCUS_RING = 0xB838BDF8;

    // -------------------------------------------------------------------------
    // Converged Concentric Corner Radii & Control Heights (dp)
    // -------------------------------------------------------------------------
    static final int R_XS = 8;
    static final int R_SM = 10;
    static final int R_MD = 12;
    static final int R_LG = 14;
    static final int R_XL = 16;
    static final int R_2XL = 22;
    static final int R_3XL = 24;
    static final int R_4XL = 26;

    static final int H_XS = 20;
    static final int H_SM = 28;
    static final int H_MD = 36;
    static final int H_LG = 44;

    static final PathInterpolator DISCLOSURE_EASE = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    static final DecelerateInterpolator PRESS_EASE = new DecelerateInterpolator(1.6f);

    enum AuroraPreset {
        BRAND_BLUE(0xFF0EA5E9, 0xFF2DD4BF, 0xFF3B82F6, 0xFF38BDF8),
        SUBSTAGE_INDIGO(0xFF38BDF8, 0xFF818CF8, 0xFF2DD4BF, 0xFF67E8F9),
        ACTIVE_EMERALD(0xFF10B981, 0xFF38BDF8, 0xFF0891B2, 0xFF34D399),
        WARNING_AMBER(0xFFF59E0B, 0xFFFB7185, 0xFFD97706, 0xFFFBBF24);

        final int stop0, stop1, stop2, radialAccent;
        AuroraPreset(int s0, int s1, int s2, int radial) {
            this.stop0 = s0;
            this.stop1 = s1;
            this.stop2 = s2;
            this.radialAccent = radial;
        }
    }

    private LiquidGlass() {}

    static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    static float dpf(Context ctx, float v) {
        return v * ctx.getResources().getDisplayMetrics().density;
    }

    static int withAlpha(int color, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    private static Typeface fontDisplayBold;
    private static Typeface fontDisplaySemiBold;
    private static Typeface fontMonoMedium;
    private static Typeface fontMonoBold;

    static Typeface displayBold(Context ctx) {
        if (fontDisplayBold == null && ctx != null) {
            try {
                fontDisplayBold = Typeface.createFromAsset(ctx.getAssets(), "fonts/PlusJakartaSans-Bold.ttf");
            } catch (Exception ignored) {
                fontDisplayBold = Typeface.create("sans-serif-medium", Typeface.BOLD);
            }
        }
        return fontDisplayBold != null ? fontDisplayBold : Typeface.create("sans-serif-medium", Typeface.BOLD);
    }

    static Typeface displaySemiBold(Context ctx) {
        if (fontDisplaySemiBold == null && ctx != null) {
            try {
                fontDisplaySemiBold = Typeface.createFromAsset(ctx.getAssets(), "fonts/PlusJakartaSans-SemiBold.ttf");
            } catch (Exception ignored) {
                fontDisplaySemiBold = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            }
        }
        return fontDisplaySemiBold != null ? fontDisplaySemiBold : Typeface.create("sans-serif-medium", Typeface.NORMAL);
    }

    static Typeface monoMedium(Context ctx) {
        if (fontMonoMedium == null && ctx != null) {
            try {
                fontMonoMedium = Typeface.createFromAsset(ctx.getAssets(), "fonts/JetBrainsMono-Medium.ttf");
            } catch (Exception ignored) {
                fontMonoMedium = Typeface.MONOSPACE;
            }
        }
        return fontMonoMedium != null ? fontMonoMedium : Typeface.MONOSPACE;
    }

    static Typeface monoBold(Context ctx) {
        if (fontMonoBold == null && ctx != null) {
            try {
                fontMonoBold = Typeface.createFromAsset(ctx.getAssets(), "fonts/JetBrainsMono-Bold.ttf");
            } catch (Exception ignored) {
                fontMonoBold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
            }
        }
        return fontMonoBold != null ? fontMonoBold : Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
    }

    static void applyDisplay(TextView tv, float sp) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(displayBold(tv.getContext()));
        tv.setLetterSpacing(-0.025f);
    }

    static void applyHeadline(TextView tv, float sp, boolean bold) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(bold ? displayBold(tv.getContext()) : displaySemiBold(tv.getContext()));
        tv.setLetterSpacing(-0.01f);
    }

    static void applyMono(TextView tv, float sp, boolean bold) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(bold ? monoBold(tv.getContext()) : monoMedium(tv.getContext()));
        tv.setFontFeatureSettings("tnum");
    }

    static void applyMicro(TextView tv, float sp, boolean bold) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(bold ? displayBold(tv.getContext()) : displaySemiBold(tv.getContext()));
        tv.setLetterSpacing(0.03f);
    }

    static void setTabular(TextView tv) {
        tv.setFontFeatureSettings("tnum");
    }

    static void applyGlassTextShadow(Context ctx, TextView tv) {
        tv.setShadowLayer(dpf(ctx, 2f), 0f, dpf(ctx, 0.5f), 0x52000000);
    }

    static void attachPressFeedback(View view, boolean isIcon) {
        final float targetScale = isIcon ? 0.96f : 0.985f;
        final long duration = isIcon ? 80L : 90L;
        view.setOnTouchListener((v, ev) -> {
            if (!v.isEnabled() || !ValueAnimator.areAnimatorsEnabled()) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(targetScale).scaleY(targetScale)
                        .setDuration(duration).setInterpolator(PRESS_EASE).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(duration + 30L).setInterpolator(DISCLOSURE_EASE).start();
            }
            return false;
        });
    }

    // -------------------------------------------------------------------------
    // Layer 1 + Layer 2: Adaptive Micro-Aurora Backdrop Drawable (AGSL on API 33+,
    // layered multi-radial Canvas shader on API 26–32)
    // -------------------------------------------------------------------------
    static final class AuroraDrawable extends Drawable {
        private final AuroraPreset preset;
        private final float cornerRadiusPx;
        private final boolean topLitBorder;
        private final boolean lightMode;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private Shader baseGradient;
        private Shader blob0, blob1, blob2, topGlow, borderShader;
        private Object agslShader; // Cached RuntimeShader on API 33+ (compiled once, uniforms updated on resize!)
        private boolean agslAttempted = false;

        AuroraDrawable(AuroraPreset preset, float cornerRadiusPx, boolean topLitBorder, boolean lightMode) {
            this.preset = preset;
            this.cornerRadiusPx = cornerRadiusPx;
            this.topLitBorder = topLitBorder;
            this.lightMode = lightMode;
            borderPaint.setStyle(Paint.Style.STROKE);
        }

        @SuppressLint("NewApi")
        private void rebuildShaders(Rect b) {
            float w = Math.max(1f, b.width());
            float h = Math.max(1f, b.height());
            rect.set(b);
            baseGradient = lightMode
                    ? new LinearGradient(0, 0, 0, h,
                            new int[]{0xFFF7FBFF, 0xFFEEF5FB, 0xFFE6F0F9},
                            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP)
                    : new LinearGradient(0, 0, 0, h,
                            new int[]{0xFF070D17, 0xFF060A12, 0xFF09111E},
                            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);

            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    if (!agslAttempted) {
                        agslAttempted = true;
                        String sksl = lightMode
                                ? "uniform float2 resolution;" +
                                  "uniform half4 c0; uniform half4 c1; uniform half4 c2; uniform half4 glow;" +
                                  "half4 main(float2 fragCoord) {" +
                                  "  float2 uv = fragCoord / max(resolution, float2(1.0));" +
                                  "  half3 base = mix(half3(0.969, 0.984, 1.000), half3(0.902, 0.941, 0.976), half(uv.y));" +
                                  "  float d0 = length((uv - float2(0.14, 0.06)) * float2(1.05, 1.30));" +
                                  "  float d1 = length((uv - float2(0.88, 0.16)) * float2(1.05, 1.40));" +
                                  "  float d2 = length((uv - float2(0.48, 0.92)) * float2(0.92, 1.50));" +
                                  "  float dg = length((uv - float2(0.50, -0.02)) * float2(1.10, 1.75));" +
                                  "  half3 col = mix(base, c0.rgb, half(exp(-d0 * d0 * 2.6) * 0.19));" +
                                  "  col = mix(col, c1.rgb, half(exp(-d1 * d1 * 3.0) * 0.16));" +
                                  "  col = mix(col, c2.rgb, half(exp(-d2 * d2 * 3.1) * 0.12));" +
                                  "  col = mix(col, glow.rgb, half(exp(-dg * dg * 3.8) * 0.12));" +
                                  "  return half4(col, 1.0);" +
                                  "}"
                                : "uniform float2 resolution;" +
                                  "uniform half4 c0; uniform half4 c1; uniform half4 c2; uniform half4 glow;" +
                                  "half4 main(float2 fragCoord) {" +
                                  "  float2 uv = fragCoord / max(resolution, float2(1.0));" +
                                  "  half3 base = mix(half3(0.027, 0.051, 0.090), half3(0.035, 0.067, 0.118), half(uv.y));" +
                                  "  float d0 = length((uv - float2(0.14, 0.06)) * float2(1.05, 1.30));" +
                                  "  float d1 = length((uv - float2(0.88, 0.16)) * float2(1.05, 1.40));" +
                                  "  float d2 = length((uv - float2(0.48, 0.92)) * float2(0.92, 1.50));" +
                                  "  float dg = length((uv - float2(0.50, -0.02)) * float2(1.10, 1.75));" +
                                  "  float a0 = exp(-d0 * d0 * 2.7) * 0.28;" +
                                  "  float a1 = exp(-d1 * d1 * 3.1) * 0.21;" +
                                  "  float a2 = exp(-d2 * d2 * 3.1) * 0.19;" +
                                  "  float ag = exp(-dg * dg * 4.0) * 0.18;" +
                                  "  half3 col = base + c0.rgb * half(a0) + c1.rgb * half(a1) + c2.rgb * half(a2) + glow.rgb * half(ag);" +
                                  "  return half4(col, 1.0);" +
                                  "}";
                        RuntimeShader rs = new RuntimeShader(sksl);
                        setColorUniform(rs, "c0", preset.stop0);
                        setColorUniform(rs, "c1", preset.stop1);
                        setColorUniform(rs, "c2", preset.stop2);
                        setColorUniform(rs, "glow", preset.radialAccent);
                        agslShader = rs;
                    }
                    if (agslShader instanceof RuntimeShader) {
                        ((RuntimeShader) agslShader).setFloatUniform("resolution", w, h);
                    }
                } catch (Throwable ignored) {
                    agslShader = null;
                }
            }

            if (agslShader == null) {
                float rMax = Math.max(w, h);
                float k = lightMode ? 0.50f : 1.0f;
                blob0 = new RadialGradient(w * 0.16f, h * 0.06f, rMax * 0.65f,
                        new int[]{withAlpha(preset.stop0, 0.24f * k), withAlpha(preset.stop0, 0.08f * k), 0x00000000},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
                blob1 = new RadialGradient(w * 0.85f, h * 0.14f, rMax * 0.56f,
                        new int[]{withAlpha(preset.stop1, 0.17f * k), withAlpha(preset.stop1, 0.05f * k), 0x00000000},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
                blob2 = new RadialGradient(w * 0.50f, h * 0.94f, rMax * 0.62f,
                        new int[]{withAlpha(preset.stop2, 0.15f * k), withAlpha(preset.stop2, 0.04f * k), 0x00000000},
                        new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP);
                topGlow = new RadialGradient(w * 0.50f, -h * 0.04f, Math.max(w * 0.55f, 220f),
                        new int[]{withAlpha(preset.radialAccent, 0.17f * k), 0x00000000},
                        new float[]{0f, 1f}, Shader.TileMode.CLAMP);
            }
            if (topLitBorder) {
                borderShader = lightMode
                        ? new LinearGradient(0, 0, 0, h,
                                new int[]{0xF0FFFFFF, 0x1E0F172A, 0x140F172A},
                                new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP)
                        : new LinearGradient(0, 0, 0, h,
                                new int[]{0x3DFFFFFF, 0x14FFFFFF, 0x0AFFFFFF},
                                new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP);
            }
        }

        @SuppressLint("NewApi")
        private static void setColorUniform(RuntimeShader rs, String name, int color) {
            rs.setFloatUniform(name,
                    Color.red(color) / 255f,
                    Color.green(color) / 255f,
                    Color.blue(color) / 255f, 1f);
        }

        @Override protected void onBoundsChange(Rect bounds) {
            if (!bounds.isEmpty()) rebuildShaders(bounds);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            if (baseGradient == null) rebuildShaders(b);
            rect.set(b);
            if (agslShader instanceof Shader) {
                paint.setShader((Shader) agslShader);
                if (cornerRadiusPx > 0) canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint);
                else canvas.drawRect(rect, paint);
            } else {
                paint.setShader(baseGradient);
                drawShape(canvas, rect, paint);
                paint.setShader(blob0);
                drawShape(canvas, rect, paint);
                paint.setShader(blob1);
                drawShape(canvas, rect, paint);
                paint.setShader(blob2);
                drawShape(canvas, rect, paint);
                paint.setShader(topGlow);
                drawShape(canvas, rect, paint);
            }
            paint.setShader(null);
            if (topLitBorder && borderShader != null) {
                float stroke = Math.max(1.5f, cornerRadiusPx > 0 ? 2f : 1.5f);
                borderPaint.setStrokeWidth(stroke);
                borderPaint.setShader(borderShader);
                RectF inset = new RectF(rect.left + stroke * 0.5f, rect.top + stroke * 0.5f,
                        rect.right - stroke * 0.5f, rect.bottom - stroke * 0.5f);
                canvas.drawRoundRect(inset, Math.max(0, cornerRadiusPx - stroke * 0.5f),
                        Math.max(0, cornerRadiusPx - stroke * 0.5f), borderPaint);
            }
        }

        private void drawShape(Canvas c, RectF r, Paint p) {
            if (cornerRadiusPx > 0) c.drawRoundRect(r, cornerRadiusPx, cornerRadiusPx, p);
            else c.drawRect(r, p);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); invalidateSelf(); }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static Drawable auroraPage(AuroraPreset preset) {
        return new AuroraDrawable(preset, 0f, false, lightTheme);
    }

    /** Always-dark Micro-Aurora page backdrop for in-session dark canvas editors. */
    static Drawable darkAuroraPage(AuroraPreset preset) {
        return new AuroraDrawable(preset, 0f, false, false);
    }

    static Drawable auroraModalShell(Context ctx, AuroraPreset preset, int radiusDp) {
        return new AuroraDrawable(preset, dpf(ctx, radiusDp), true, lightTheme);
    }

    // -------------------------------------------------------------------------
    // Layer 4: Smoothstep Feathered Optical Liquid Glass Shell
    // -------------------------------------------------------------------------
    static final class GlassShellDrawable extends Drawable {
        private final float radiusPx;
        private final float strokePx;
        private final float startOpacity;
        private final float floorOpacity;
        private final float anchorRatio;
        private final float featherRatio;
        private final float curvePower;
        private final int tintColor;
        private final float tintAlpha;
        private final boolean topSpecular;
        private final boolean lightMode;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint specularPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private Shader featherShader, tintShader, specularShader, borderShader;
        private Object agslGlassShader; // Cached API 33+ Fresnel & diagonal specular optical Liquid Glass shader
        private boolean agslGlassAttempted = false;

        GlassShellDrawable(float radiusPx, float strokePx,
                           float startOpacity, float floorOpacity,
                           float anchorRatio, float featherRatio, float curvePower,
                           int tintColor, float tintAlpha, boolean topSpecular, boolean lightMode) {
            this.radiusPx = radiusPx;
            this.strokePx = strokePx;
            this.startOpacity = startOpacity;
            this.floorOpacity = floorOpacity;
            this.anchorRatio = anchorRatio;
            this.featherRatio = featherRatio;
            this.curvePower = curvePower;
            this.tintColor = tintColor;
            this.tintAlpha = tintAlpha;
            this.topSpecular = topSpecular;
            this.lightMode = lightMode;
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(strokePx);
        }

        @SuppressLint("NewApi")
        private void rebuild(Rect b) {
            float w = Math.max(1f, b.width());
            float h = Math.max(1f, b.height());
            float r = Math.min(radiusPx, Math.min(w, h) * 0.5f);

            // API 33+: compile AGSL shader ONCE per drawable, only update resolution/radius uniforms on resize!
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    if (!agslGlassAttempted) {
                        agslGlassAttempted = true;
                        String sksl =
                                "uniform float2 resolution;" +
                                "uniform float radius;" +
                                "uniform float startA; uniform float floorA;" +
                                "uniform float lightMode;" +
                                "uniform half4 tintCol; uniform float tintA;" +
                                "float sdRoundBox(float2 p, float2 b, float r) {" +
                                "  float2 q = abs(p) - b + float2(r);" +
                                "  return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;" +
                                "}" +
                                "half4 main(float2 fragCoord) {" +
                                "  float2 uv = fragCoord / max(resolution, float2(1.0));" +
                                "  float2 center = resolution * 0.5;" +
                                "  float d = sdRoundBox(fragCoord - center, center, radius);" +
                                "  float edgeDist = max(0.0, -d);" +
                                "  float rimBand = max(3.0, min(resolution.x, resolution.y) * 0.14);" +
                                "  float fresnel = pow(clamp(1.0 - edgeDist / rimBand, 0.0, 1.0), 2.4);" +
                                "  float topLight = clamp(1.15 - (uv.x * 0.55 + uv.y * 0.95), 0.0, 1.0);" +
                                "  float diagSheen = exp(-pow((uv.x * 0.42 + uv.y * 0.90) - 0.12, 2.0) * 14.0);" +
                                "  float s = uv.y * uv.y * (3.0 - 2.0 * uv.y);" +
                                "  float alpha = mix(startA, floorA, s);" +
                                "  half3 base = lightMode > 0.5 ? half3(0.976, 0.992, 1.000) : half3(0.031, 0.067, 0.122);" +
                                "  half3 specCol = lightMode > 0.5 ? half3(1.000, 1.000, 1.000) : half3(0.840, 0.955, 1.000);" +
                                "  float glowD = length((uv - float2(0.22, 0.0)) * float2(1.0, 1.35));" +
                                "  float tintMix = exp(-glowD * glowD * 2.6) * tintA;" +
                                "  half3 col = mix(base, tintCol.rgb, half(tintMix));" +
                                "  float sheenAmt = (lightMode > 0.5 ? 0.42 : 0.13) * diagSheen;" +
                                "  float rimAmt = (lightMode > 0.5 ? 0.52 : 0.24) * fresnel * (0.35 + 0.65 * topLight);" +
                                "  col = mix(col, specCol, half(clamp(sheenAmt + rimAmt, 0.0, 0.72)));" +
                                "  float outA = clamp(alpha + rimAmt * 0.22, 0.0, 0.98);" +
                                "  return half4(col * half(outA), half(outA));" +
                                "}";
                        RuntimeShader rs = new RuntimeShader(sksl);
                        rs.setFloatUniform("startA", startOpacity);
                        rs.setFloatUniform("floorA", floorOpacity);
                        rs.setFloatUniform("lightMode", lightMode ? 1f : 0f);
                        int tc = tintColor != 0 ? tintColor : ACCENT_BLUE;
                        rs.setFloatUniform("tintCol",
                                Color.red(tc) / 255f, Color.green(tc) / 255f, Color.blue(tc) / 255f, 1f);
                        rs.setFloatUniform("tintA", lightMode ? tintAlpha * 0.60f : tintAlpha * 1.15f);
                        agslGlassShader = rs;
                    }
                    if (agslGlassShader instanceof RuntimeShader) {
                        RuntimeShader rs = (RuntimeShader) agslGlassShader;
                        rs.setFloatUniform("resolution", w, h);
                        rs.setFloatUniform("radius", r);
                    }
                } catch (Throwable ignored) {
                    agslGlassShader = null;
                }
            }

            final int samples = 10;
            int[] colors = new int[samples];
            float[] positions = new float[samples];
            int baseR = lightMode ? 250 : 8;
            int baseG = lightMode ? 253 : 17;
            int baseB = lightMode ? 255 : 31;
            for (int i = 0; i < samples; i++) {
                float p = i / (float) (samples - 1);
                positions[i] = p;
                float alpha;
                if (p <= anchorRatio) {
                    alpha = startOpacity;
                } else if (p >= anchorRatio + featherRatio || featherRatio <= 0.001f) {
                    alpha = floorOpacity;
                } else {
                    float t = (p - anchorRatio) / featherRatio;
                    float s = t * t * (3f - 2f * t);
                    float decay = (float) Math.pow(1f - s, curvePower);
                    alpha = floorOpacity + (startOpacity - floorOpacity) * decay;
                }
                colors[i] = Color.argb(Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f), baseR, baseG, baseB);
            }
            featherShader = new LinearGradient(0, 0, 0, h, colors, positions, Shader.TileMode.CLAMP);

            if (tintAlpha > 0.001f) {
                float effTint = lightMode ? tintAlpha * 0.55f : tintAlpha;
                tintShader = new RadialGradient(w * 0.24f, 0f, Math.max(w, h) * 0.88f,
                        new int[]{withAlpha(tintColor, effTint), withAlpha(tintColor, effTint * 0.25f), 0x00000000},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            } else {
                tintShader = null;
            }
            if (topSpecular) {
                specularShader = lightMode
                        ? new LinearGradient(0, 0, w * 0.55f, Math.min(h * 0.45f, 84f),
                                new int[]{0x85FFFFFF, 0x26FFFFFF, 0x00FFFFFF},
                                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP)
                        : new LinearGradient(0, 0, w * 0.55f, Math.min(h * 0.45f, 84f),
                                new int[]{0x26D9F5FF, 0x0AFFFFFF, 0x00FFFFFF},
                                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);
            }
            borderShader = lightMode
                    ? new LinearGradient(0, 0, w * 0.7f, h,
                            new int[]{0xFAFFFFFF, 0x66FFFFFF, 0x1D0C2440},
                            new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP)
                    : new LinearGradient(0, 0, w * 0.7f, h,
                            new int[]{0x59D9F5FF, 0x1CFFFFFF, 0x1C38BDF8},
                            new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP);
        }

        @Override protected void onBoundsChange(Rect bounds) {
            if (!bounds.isEmpty()) rebuild(bounds);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            if (featherShader == null) rebuild(b);
            rect.set(b);
            float r = Math.min(radiusPx, Math.min(rect.width(), rect.height()) * 0.5f);

            if (agslGlassShader instanceof Shader) {
                fillPaint.setShader((Shader) agslGlassShader);
                canvas.drawRoundRect(rect, r, r, fillPaint);
            } else {
                fillPaint.setShader(featherShader);
                canvas.drawRoundRect(rect, r, r, fillPaint);

                if (tintShader != null) {
                    tintPaint.setShader(tintShader);
                    canvas.drawRoundRect(rect, r, r, tintPaint);
                }
                if (topSpecular && specularShader != null) {
                    specularPaint.setShader(specularShader);
                    canvas.drawRoundRect(rect, r, r, specularPaint);
                }
            }
            if (borderShader != null && strokePx > 0f) {
                borderPaint.setShader(borderShader);
                float half = strokePx * 0.5f;
                RectF inset = new RectF(rect.left + half, rect.top + half, rect.right - half, rect.bottom - half);
                canvas.drawRoundRect(inset, Math.max(0f, r - half), Math.max(0f, r - half), borderPaint);
            }
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { fillPaint.setColorFilter(cf); invalidateSelf(); }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Translucent DARK feathered Liquid Glass shell for in-session HUDs over live desktop video. */
    static Drawable glassShell(Context ctx, int radiusDp, float startAlpha, float floorAlpha, int accentTint) {
        return new GlassShellDrawable(
                dpf(ctx, radiusDp), Math.max(1.5f, dpf(ctx, 0.75f)),
                startAlpha, floorAlpha,
                0.14f, 0.68f, 1.55f,
                accentTint, accentTint == 0 ? 0f : 0.14f, true, false);
    }

    /** Theme-adaptive elevated hero card shell (arctic optical glass in Dark, glacier crystal in Light). */
    static Drawable heroCardGlass(Context ctx, int radiusDp) {
        if (lightTheme) {
            return new GlassShellDrawable(
                    dpf(ctx, radiusDp), Math.max(1.5f, dpf(ctx, 0.85f)),
                    0.82f, 0.66f,
                    0.12f, 0.70f, 1.50f,
                    ACCENT_BLUE, 0.14f, true, true);
        }
        return glassShell(ctx, radiusDp, 0.58f, 0.38f, ACCENT_BLUE);
    }

    /** Scroll-edge feathered header backdrop that smoothly blends behind status bar / punch-hole. */
    static Drawable floatingHeaderBackdrop() {
        int topCol = lightTheme ? 0xDCF4FAFF : 0xDE070D17;
        int midCol = lightTheme ? 0xB8EEF5FB : 0xB8070D17;
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topCol, midCol, 0x00000000});
    }

    /** Default in-session control drawer glass (always dark & readable over live remote video). */
    static Drawable drawerGlass(Context ctx, int radiusDp) {
        return glassShell(ctx, radiusDp, 0.84f, 0.70f, 0xFF38BDF8);
    }

    /** Translucent primary nav bar & floating mouse / toolbar dock glass (always dark over video). */
    static Drawable dockGlass(Context ctx, int radiusDp) {
        return glassShell(ctx, radiusDp, 0.72f, 0.52f, 0xFF38BDF8);
    }

    /** Tactile 48dp capsule Liquid Glass Back button for fullscreen modals & sub-pages. */
    static TextView headerBackButton(Context ctx, String label, Runnable onClick) {
        TextView btn = new TextView(ctx);
        btn.setText("‹  " + label);
        btn.setTextColor(INK_PRIMARY);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setTypeface(displaySemiBold(ctx));
        btn.setGravity(Gravity.CENTER);
        btn.setIncludeFontPadding(false);
        btn.setSingleLine(true);
        btn.setMinHeight(dp(ctx, 42));
        btn.setMinimumHeight(dp(ctx, 42));
        btn.setPadding(dp(ctx, 14), 0, dp(ctx, 16), 0);
        btn.setBackground(secondaryGlassButtonDrawable(ctx, 999));
        btn.setClickable(true);
        btn.setFocusable(true);
        attachPressFeedback(btn, false);
        btn.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            if (onClick != null) onClick.run();
        });
        return btn;
    }

    /** Tactile 42dp circular Liquid Glass Close ("✕") button for fullscreen modals. */
    static TextView headerCloseButton(Context ctx, Runnable onClick) {
        TextView btn = new TextView(ctx);
        btn.setText("✕");
        btn.setTextColor(INK_PRIMARY);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btn.setGravity(Gravity.CENTER);
        btn.setIncludeFontPadding(false);
        int sz = dp(ctx, 42);
        btn.setMinWidth(sz);
        btn.setMinHeight(sz);
        btn.setWidth(sz);
        btn.setHeight(sz);
        btn.setBackground(secondaryGlassButtonDrawable(ctx, 999));
        btn.setClickable(true);
        btn.setFocusable(true);
        attachPressFeedback(btn, true);
        btn.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            if (onClick != null) onClick.run();
        });
        return btn;
    }

    /** Translucent dark optical glass pill/orb (floating ball, HUD pill, VK capsule). */
    static Drawable opticalOrb(Context ctx, int radiusDp, int accentTint, float accentAlpha) {
        return new GlassShellDrawable(
                dpf(ctx, radiusDp), Math.max(1.5f, dpf(ctx, 0.85f)),
                0.68f, 0.44f, 0.08f, 0.72f, 1.8f,
                accentTint, accentAlpha, true, false);
    }

    // -------------------------------------------------------------------------
    // Layer 3: Single-Layer Inset Card & 0.5dp Hairline Divider (NO glass-on-glass)
    // -------------------------------------------------------------------------
    static GradientDrawable insetCardDrawable(Context ctx, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(INSET_CARD);
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, lightTheme ? 0.7f : 0.5f)), CARD_STROKE);
        return d;
    }

    /** Always-dark inset card inside in-session dark drawers / virtual mouse panels. */
    static GradientDrawable drawerInsetCardDrawable(Context ctx, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0x4005070D);
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, 0.5f)), 0x14FFFFFF);
        return d;
    }

    static GradientDrawable inputFieldDrawable(Context ctx, int radiusDp, boolean focused) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(INPUT_FIELD);
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, focused ? 1.25f : 0.7f)), focused ? FOCUS_RING : CARD_STROKE);
        return d;
    }

    static GradientDrawable statusPillDrawable(Context ctx, int radiusDp, int tintColor) {
        GradientDrawable d = new GradientDrawable();
        if (lightTheme) {
            d.setColor(STATUS_PILL);
            d.setCornerRadius(dpf(ctx, radiusDp));
            d.setStroke(Math.max(1, dp(ctx, 0.7f)), tintColor == 0 ? CARD_STROKE : withAlpha(tintColor, 0.36f));
        } else {
            d.setColor(tintColor == 0 ? STATUS_PILL : withAlpha(tintColor, 0.14f));
            d.setCornerRadius(dpf(ctx, radiusDp));
            d.setStroke(Math.max(1, dp(ctx, 0.6f)), tintColor == 0 ? CARD_STROKE : withAlpha(tintColor, 0.28f));
        }
        return d;
    }

    static GradientDrawable microBadgeDrawable(Context ctx, int glassFillColor, int borderColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(glassFillColor);
        d.setCornerRadius(dpf(ctx, 999));
        d.setStroke(Math.max(1, dp(ctx, 0.6f)), borderColor);
        return d;
    }

    static GradientDrawable primaryGlassButtonDrawable(Context ctx, int radiusDp) {
        GradientDrawable d = lightTheme
                ? new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0xF70284C7, 0xF50369A1})
                : new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0xF738BDF8, 0xF50EA5E9});
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, 0.7f)), lightTheme ? 0x4CFFFFFF : 0x66E0F2FE);
        return d;
    }

    static GradientDrawable secondaryGlassButtonDrawable(Context ctx, int radiusDp) {
        GradientDrawable d = lightTheme
                ? new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0xDCFFFFFF, 0xB8F0F7FD})
                : new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0x26BAE6FD, 0x1438BDF8});
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, 0.7f)), lightTheme ? 0x240C2440 : 0x33BAE6FD);
        return d;
    }

    /** Always-dark translucent secondary glass button for in-session HUDs over remote video. */
    static GradientDrawable darkSecondaryGlassButtonDrawable(Context ctx, int radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x18FFFFFF, 0x0EFFFFFF});
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, 0.7f)), 0x29FFFFFF);
        return d;
    }

    static GradientDrawable accentGlassButtonDrawable(Context ctx, int accentColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                lightTheme
                        ? new int[]{withAlpha(accentColor, 0.18f), withAlpha(accentColor, 0.11f)}
                        : new int[]{withAlpha(accentColor, 0.34f), withAlpha(accentColor, 0.20f)});
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, 0.75f)), withAlpha(accentColor, lightTheme ? 0.44f : 0.56f));
        return d;
    }

    static GradientDrawable coralGlassButtonDrawable(Context ctx, int radiusDp) {
        return accentGlassButtonDrawable(ctx, ACCENT_CORAL, radiusDp);
    }

    static View hairlineDivider(Context ctx, int insetDp) {
        View v = new View(ctx);
        v.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 0.5f)));
        int inset = dp(ctx, insetDp);
        lp.setMarginStart(inset);
        lp.setMarginEnd(inset);
        v.setLayoutParams(lp);
        return v;
    }

    /** 6dp glowing semantic dot. */
    static View semanticDot(Context ctx, int color) {
        View dot = new View(ctx) {
            private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                float cx = getWidth() * 0.5f;
                float cy = getHeight() * 0.5f;
                float r = Math.min(cx, cy) * 0.48f;
                glowPaint.setShader(new RadialGradient(cx, cy, Math.min(cx, cy),
                        withAlpha(color, lightTheme ? 0.35f : 0.65f), 0x00000000, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, Math.min(cx, cy), glowPaint);
                corePaint.setColor(color);
                c.drawCircle(cx, cy, r, corePaint);
            }
        };
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return dot;
    }

    // -------------------------------------------------------------------------
    // Canonical Glass CTA Buttons
    // -------------------------------------------------------------------------
    static TextView primaryButton(Context ctx, String label, boolean compact, Runnable onClick) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextColor(INK_ON_PRIMARY);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 13 : 14);
        btn.setTypeface(displayBold(ctx));
        btn.setGravity(Gravity.CENTER);
        btn.setIncludeFontPadding(false);
        btn.setMinHeight(dp(ctx, compact ? H_MD : H_LG));
        btn.setPadding(dp(ctx, compact ? 12 : 16), 0, dp(ctx, compact ? 12 : 16), 0);
        btn.setBackground(primaryGlassButtonDrawable(ctx, compact ? R_SM : R_LG));
        btn.setElevation(dpf(ctx, 2f));
        btn.setClickable(true);
        btn.setFocusable(true);
        attachPressFeedback(btn, false);
        btn.setOnClickListener(v -> { if (onClick != null) onClick.run(); });
        btn.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return btn;
    }

    static TextView secondaryButton(Context ctx, String label, boolean compact, Runnable onClick) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextColor(INK_PRIMARY);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 12.5f : 13.5f);
        btn.setTypeface(displaySemiBold(ctx));
        btn.setGravity(Gravity.CENTER);
        btn.setIncludeFontPadding(false);
        btn.setMinHeight(dp(ctx, compact ? H_MD : H_LG));
        btn.setPadding(dp(ctx, compact ? 12 : 16), 0, dp(ctx, compact ? 12 : 16), 0);
        btn.setBackground(secondaryGlassButtonDrawable(ctx, compact ? R_SM : R_LG));
        btn.setClickable(true);
        btn.setFocusable(true);
        attachPressFeedback(btn, false);
        btn.setOnClickListener(v -> { if (onClick != null) onClick.run(); });
        btn.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return btn;
    }

    static TextView destructiveButton(Context ctx, String label, boolean compact, Runnable onClick) {
        TextView btn = secondaryButton(ctx, label, compact, onClick);
        btn.setTextColor(ACCENT_CORAL);
        btn.setTypeface(displayBold(ctx));
        btn.setBackground(coralGlassButtonDrawable(ctx, compact ? R_SM : R_LG));
        return btn;
    }

    static TextView microBadge(Context ctx, String text, int glassFill, int borderColor, int textColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tv.setTypeface(displaySemiBold(ctx));
        tv.setLetterSpacing(0.03f);
        tv.setTextColor(textColor);
        tv.setGravity(Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        tv.setSingleLine(true);
        tv.setPadding(dp(ctx, 8), dp(ctx, 2), dp(ctx, 8), dp(ctx, 2));
        tv.setMinHeight(dp(ctx, H_XS));
        tv.setBackground(microBadgeDrawable(ctx, glassFill, borderColor));
        return tv;
    }

    // -------------------------------------------------------------------------
    // Sleek Custom Liquid Glass Capsule Toggle Switch
    // -------------------------------------------------------------------------
    @SuppressLint("ViewConstructor")
    static final class GlassSwitch extends View {
        interface OnCheckedChangeListener {
            void onCheckedChanged(GlassSwitch toggle, boolean isChecked);
        }

        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final boolean forceDark;
        private boolean checked;
        private float progress; // 0 = off, 1 = on
        private int activeColor = ACCENT_BLUE;
        private ValueAnimator anim;
        private OnCheckedChangeListener listener;

        GlassSwitch(Context ctx) {
            this(ctx, false);
        }

        GlassSwitch(Context ctx, boolean forceDark) {
            super(ctx);
            this.forceDark = forceDark;
            this.activeColor = forceDark ? 0xFF38BDF8 : ACCENT_BLUE;
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(Math.max(1f, dpf(ctx, 0.75f)));
            setClickable(true);
            setFocusable(true);
            setOnClickListener(v -> {
                if (!isEnabled()) return;
                setChecked(!checked, true, true);
            });
        }

        void setActiveColor(int color) {
            this.activeColor = color;
            invalidate();
        }

        boolean isChecked() { return checked; }

        void setChecked(boolean value) {
            setChecked(value, isAttachedToWindow() && ValueAnimator.areAnimatorsEnabled(), false);
        }

        void setChecked(boolean value, boolean animate, boolean notify) {
            if (this.checked == value) return;
            this.checked = value;
            if (anim != null) { anim.cancel(); anim = null; }
            float target = value ? 1f : 0f;
            if (animate) {
                anim = ValueAnimator.ofFloat(progress, target);
                anim.setDuration(190);
                anim.setInterpolator(DISCLOSURE_EASE);
                anim.addUpdateListener(a -> {
                    progress = (float) a.getAnimatedValue();
                    invalidate();
                });
                anim.start();
            } else {
                progress = target;
                invalidate();
            }
            if (notify && listener != null) listener.onCheckedChanged(this, checked);
        }

        void setOnCheckedChangeListener(OnCheckedChangeListener l) {
            this.listener = l;
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(dp(getContext(), 46), dp(getContext(), 28));
        }

        @Override protected void onDraw(Canvas canvas) {
            boolean light = !forceDark && lightTheme;
            float w = getWidth();
            float h = getHeight();
            float pad = dpf(getContext(), 2f);
            float trackH = dpf(getContext(), 24f);
            float top = (h - trackH) * 0.5f;
            trackRect.set(pad, top, w - pad, top + trackH);
            float r = trackH * 0.5f;

            int offColor = light ? 0x260F172A : 0x26FFFFFF;
            int onColor = withAlpha(activeColor, light ? 0.92f : 0.82f);
            trackPaint.setColor(blendColor(offColor, onColor, progress));
            trackPaint.setAlpha(Math.round(Color.alpha(trackPaint.getColor()) * (isEnabled() ? 1f : 0.45f)));
            canvas.drawRoundRect(trackRect, r, r, trackPaint);

            borderPaint.setColor(blendColor(light ? 0x220F172A : 0x28FFFFFF, withAlpha(activeColor, 0.95f), progress));
            canvas.drawRoundRect(trackRect, r, r, borderPaint);

            float thumbInset = dpf(getContext(), 2.5f);
            float thumbR = (trackH - thumbInset * 2f) * 0.5f;
            float leftCx = trackRect.left + thumbInset + thumbR;
            float rightCx = trackRect.right - thumbInset - thumbR;
            float cx = leftCx + (rightCx - leftCx) * progress;
            float cy = trackRect.centerY();

            if (progress > 0.05f && isEnabled()) {
                glowPaint.setShader(new RadialGradient(cx, cy, thumbR * 1.65f,
                        withAlpha(activeColor, (light ? 0.22f : 0.35f) * progress), 0x00000000, Shader.TileMode.CLAMP));
                canvas.drawCircle(cx, cy, thumbR * 1.65f, glowPaint);
            }
            if (light) {
                thumbPaint.setShadowLayer(dpf(getContext(), 1.5f), 0f, dpf(getContext(), 0.7f), 0x280F172A);
            } else {
                thumbPaint.clearShadowLayer();
            }
            thumbPaint.setColor(isEnabled() ? 0xFAFFFFFF : 0x88FFFFFF);
            canvas.drawCircle(cx, cy, thumbR, thumbPaint);
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Switch");
            info.setCheckable(true);
            info.setChecked(checked);
        }

        private static int blendColor(int c0, int c1, float t) {
            int a = Math.round(Color.alpha(c0) + (Color.alpha(c1) - Color.alpha(c0)) * t);
            int r = Math.round(Color.red(c0) + (Color.red(c1) - Color.red(c0)) * t);
            int g = Math.round(Color.green(c0) + (Color.green(c1) - Color.green(c0)) * t);
            int b = Math.round(Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * t);
            return Color.argb(a, r, g, b);
        }
    }

    /** ScrollView capped at 56% viewport height so GlassDialog footer buttons never clip in landscape/IME. */
    private static final class MaxHeightScrollView extends ScrollView {
        MaxHeightScrollView(Context ctx) { super(ctx); }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxH = Math.max(dp(getContext(), 140),
                    Math.round(getResources().getDisplayMetrics().heightPixels * 0.56f));
            int capped = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, capped);
        }
    }

    // -------------------------------------------------------------------------
    // Unified Floating Aurora Modal Dialog
    // -------------------------------------------------------------------------
    static final class GlassDialog {
        private final Context ctx;
        private final AuroraPreset preset;
        private String title = "";
        private String message = "";
        private View customView;
        private String[] items;
        private int checkedItem = -2;
        private ItemClickListener itemListener;
        private String positiveLabel, negativeLabel, neutralLabel;
        private boolean positiveDestructive;
        private Runnable positiveAction, negativeAction, neutralAction;
        private boolean positiveAutoDismiss = true;
        private boolean cancelable = true;
        private boolean secure = false;
        private Dialog.OnDismissListener dismissListener;

        interface ItemClickListener {
            void onItemClick(Dialog dialog, int index);
        }

        GlassDialog(Context ctx) {
            this(ctx, AuroraPreset.BRAND_BLUE);
        }

        GlassDialog(Context ctx, AuroraPreset preset) {
            this.ctx = ctx;
            this.preset = preset;
        }

        GlassDialog setTitle(String title) { this.title = title != null ? title : ""; return this; }
        GlassDialog setMessage(String message) { this.message = message != null ? message : ""; return this; }
        GlassDialog setView(View v) { this.customView = v; return this; }
        GlassDialog setItems(String[] items, ItemClickListener l) {
            this.items = items; this.checkedItem = -2; this.itemListener = l; return this;
        }
        GlassDialog setSingleChoiceItems(String[] items, int checked, ItemClickListener l) {
            this.items = items; this.checkedItem = checked; this.itemListener = l; return this;
        }
        GlassDialog setPositive(String label, Runnable action) {
            this.positiveLabel = label; this.positiveAction = action; this.positiveDestructive = false; return this;
        }
        GlassDialog setDestructive(String label, Runnable action) {
            this.positiveLabel = label; this.positiveAction = action; this.positiveDestructive = true; return this;
        }
        GlassDialog setPositiveAutoDismiss(boolean auto) { this.positiveAutoDismiss = auto; return this; }
        GlassDialog setNegative(String label, Runnable action) {
            this.negativeLabel = label; this.negativeAction = action; return this;
        }
        GlassDialog setNeutral(String label, Runnable action) {
            this.neutralLabel = label; this.neutralAction = action; return this;
        }
        GlassDialog setCancelable(boolean c) { this.cancelable = c; return this; }
        GlassDialog setSecure(boolean s) { this.secure = s; return this; }
        GlassDialog setOnDismissListener(Dialog.OnDismissListener l) { this.dismissListener = l; return this; }

        Dialog show() {
            Dialog d = build();
            d.show();
            Window w = d.getWindow();
            if (w != null) {
                int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
                int targetW = Math.min(dp(ctx, 380), Math.max(dp(ctx, 290), screenW - dp(ctx, 40)));
                w.setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            return d;
        }

        Dialog build() {
            Dialog dialog = new Dialog(ctx);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCancelable(cancelable);
            dialog.setCanceledOnTouchOutside(cancelable);
            if (dismissListener != null) dialog.setOnDismissListener(dismissListener);

            LinearLayout shell = new LinearLayout(ctx);
            shell.setOrientation(LinearLayout.VERTICAL);
            shell.setBackground(auroraModalShell(ctx, preset, R_2XL));
            shell.setClipToOutline(true);
            shell.setPadding(dp(ctx, 20), dp(ctx, 20), dp(ctx, 20), dp(ctx, 18));

            if (!title.isEmpty()) {
                TextView tv = new TextView(ctx);
                tv.setText(title);
                tv.setTextColor(INK_PRIMARY);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
                tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tv.setLetterSpacing(-0.015f);
                shell.addView(tv, new LinearLayout.LayoutParams(-1, -2));
            }
            if (!message.isEmpty()) {
                TextView mv = new TextView(ctx);
                mv.setText(message);
                mv.setTextColor(INK_SECONDARY);
                mv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                mv.setLineSpacing(dpf(ctx, 3f), 1f);
                LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
                mp.topMargin = dp(ctx, title.isEmpty() ? 0 : 8);
                shell.addView(mv, mp);
            }

            if (items != null && items.length > 0) {
                LinearLayout listCard = new LinearLayout(ctx);
                listCard.setOrientation(LinearLayout.VERTICAL);
                listCard.setBackground(insetCardDrawable(ctx, R_LG));
                listCard.setClipToOutline(true);
                for (int i = 0; i < items.length; i++) {
                    if (i > 0) listCard.addView(hairlineDivider(ctx, 12));
                    final int idx = i;
                    LinearLayout row = new LinearLayout(ctx);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
                    row.setMinimumHeight(dp(ctx, H_LG));
                    TextView label = new TextView(ctx);
                    label.setText(items[i]);
                    label.setTextColor(idx == checkedItem ? ACCENT_BLUE : INK_PRIMARY);
                    label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                    label.setTypeface(Typeface.create("sans-serif-medium",
                            idx == checkedItem ? Typeface.BOLD : Typeface.NORMAL));
                    row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
                    if (checkedItem != -2) {
                        TextView check = new TextView(ctx);
                        check.setText(idx == checkedItem ? "✓" : "");
                        check.setTextColor(ACCENT_BLUE);
                        check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                        check.setTypeface(Typeface.DEFAULT_BOLD);
                        row.addView(check);
                    }
                    row.setClickable(true);
                    row.setFocusable(true);
                    attachPressFeedback(row, false);
                    row.setOnClickListener(v -> {
                        if (itemListener != null) itemListener.onItemClick(dialog, idx);
                        else dialog.dismiss();
                    });
                    listCard.addView(row, new LinearLayout.LayoutParams(-1, -2));
                }
                ScrollView sv = new MaxHeightScrollView(ctx);
                sv.addView(listCard, new ScrollView.LayoutParams(-1, -2));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(ctx, 14);
                shell.addView(sv, lp);
            }

            if (customView != null) {
                ScrollView wrap = new MaxHeightScrollView(ctx);
                wrap.setFillViewport(false);
                if (customView instanceof ScrollView && ((ScrollView) customView).getChildCount() == 1) {
                    View inner = ((ScrollView) customView).getChildAt(0);
                    ((ScrollView) customView).removeViewAt(0);
                    wrap.addView(inner, new ScrollView.LayoutParams(-1, -2));
                } else {
                    wrap.addView(customView, new ScrollView.LayoutParams(-1, -2));
                }
                LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, -2);
                vp.topMargin = dp(ctx, 14);
                shell.addView(wrap, vp);
            }

            boolean hasButtons = positiveLabel != null || negativeLabel != null || neutralLabel != null;
            if (hasButtons) {
                if (neutralLabel != null && positiveLabel != null && negativeLabel != null) {
                    TextView neutralBtn = secondaryButton(ctx, neutralLabel, true, () -> {
                        if (neutralAction != null) neutralAction.run();
                        dialog.dismiss();
                    });
                    LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, dp(ctx, H_MD));
                    np.topMargin = dp(ctx, 14);
                    shell.addView(neutralBtn, np);
                }

                LinearLayout btnRow = new LinearLayout(ctx);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(-1, -2);
                brp.topMargin = dp(ctx, neutralLabel != null && positiveLabel != null && negativeLabel != null ? 10 : 18);

                if (neutralLabel != null && (positiveLabel == null || negativeLabel == null)) {
                    TextView neutralBtn = secondaryButton(ctx, neutralLabel, false, () -> {
                        if (neutralAction != null) neutralAction.run();
                        dialog.dismiss();
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(ctx, H_LG), 1f);
                    if (positiveLabel != null || negativeLabel != null) lp.setMarginEnd(dp(ctx, 10));
                    btnRow.addView(neutralBtn, lp);
                }
                if (negativeLabel != null) {
                    TextView negBtn = secondaryButton(ctx, negativeLabel, false, () -> {
                        if (negativeAction != null) negativeAction.run();
                        dialog.dismiss();
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(ctx, H_LG), 1f);
                    if (positiveLabel != null) lp.setMarginEnd(dp(ctx, 10));
                    btnRow.addView(negBtn, lp);
                }
                if (positiveLabel != null) {
                    TextView posBtn = positiveDestructive
                            ? destructiveButton(ctx, positiveLabel, false, () -> {
                                if (positiveAction != null) positiveAction.run();
                                if (positiveAutoDismiss) dialog.dismiss();
                            })
                            : primaryButton(ctx, positiveLabel, false, () -> {
                                if (positiveAction != null) positiveAction.run();
                                if (positiveAutoDismiss) dialog.dismiss();
                            });
                    btnRow.addView(posBtn, new LinearLayout.LayoutParams(0, dp(ctx, H_LG), 1f));
                }
                shell.addView(btnRow, brp);
            }

            dialog.setContentView(shell);
            Window w = dialog.getWindow();
            if (w != null) {
                if (secure) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                w.setBackgroundDrawableResource(android.R.color.transparent);
                w.setDimAmount(lightTheme ? 0.30f : 0.52f);
                if (Build.VERSION.SDK_INT >= 31) {
                    try {
                        w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                        WindowManager.LayoutParams attrs = w.getAttributes();
                        attrs.setBlurBehindRadius(dp(ctx, 22));
                        w.setAttributes(attrs);
                    } catch (Throwable ignored) {}
                }
                @SuppressWarnings("deprecation")
                int resizeMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
                w.setSoftInputMode(resizeMode);
            }
            return dialog;
        }
    }

    /** Creates a styled theme-adaptive glass input EditText for dialogs & forms. */
    static EditText styledInput(Context ctx, String hint, int inputType) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setSingleLine((inputType & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        et.setTextColor(INK_PRIMARY);
        et.setHintTextColor(INK_TERTIARY);
        et.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        et.setMinHeight(dp(ctx, H_LG));
        et.setBackground(inputFieldDrawable(ctx, R_MD, false));
        et.setOnFocusChangeListener((v, focused) ->
                et.setBackground(inputFieldDrawable(ctx, R_MD, focused)));
        return et;
    }

    /** Standard section label above a single-layer inset card. */
    static TextView sectionHeader(Context ctx, String title) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextColor(INK_SECONDARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setPadding(dp(ctx, 14), dp(ctx, 14), dp(ctx, 14), dp(ctx, 8));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }
}
