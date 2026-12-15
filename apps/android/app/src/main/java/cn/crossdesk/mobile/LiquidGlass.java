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
            ACCENT_BLUE = 0xFF2563EB;
            ACCENT_EMERALD = 0xFF0D9F57;
            ACCENT_EMERALD_GLASS = 0x240D9F57;
            ACCENT_EMERALD_FALLBACK = 0xFF0D9F57;
            ACCENT_AMBER = 0xFFC77700;
            ACCENT_VIOLET = 0xFF6D4AE8;
            ACCENT_CYAN = 0xFF0284C7;
            ACCENT_CORAL = 0xFFDC2626;

            CANVAS_BASE = 0xFFF2F5FC;
            SCRIM_TOP = 0xE0FAFCFF;
            SCRIM_BOTTOM = 0xF0EFF4FC;
            INSET_CARD = 0xCCFFFFFF;
            INSET_CARD_SOLID = 0xF5FFFFFF;
            INPUT_FIELD = 0xE8FFFFFF;
            STATUS_PILL = 0xDBFFFFFF;
            SEGMENT_TRACK = 0x120F172A;
            CHIP_SURFACE = 0x120F172A;
            SWIPE_ROW_BG = 0xFFF8FAFF;

            INK_PRIMARY = 0xF50F172A;
            INK_SECONDARY = 0xE0475569;
            INK_TERTIARY = 0xC764748B;
            INK_ON_PRIMARY = 0xFFFFFFFF;
            INK_ON_PRIMARY_DISABLED = 0xB8FFFFFF;
            GLASS_TEXT_SHADOW = 0x00000000;

            BORDER_TOP_LIT_0 = 0xEBFFFFFF;
            BORDER_TOP_LIT_1 = 0x1A0F172A;
            BORDER_TOP_LIT_2 = 0x120F172A;
            CARD_STROKE = 0x180F172A;
            HAIRLINE = 0x180F172A;
            FOCUS_RING = 0x9E2563EB;
        } else {
            ACCENT_BLUE = 0xFF5C94FA;
            ACCENT_EMERALD = 0xFF4CDB90;
            ACCENT_EMERALD_GLASS = 0x662EDB7A;
            ACCENT_EMERALD_FALLBACK = 0xFF29B86B;
            ACCENT_AMBER = 0xFFFABE52;
            ACCENT_VIOLET = 0xFFAD8FFF;
            ACCENT_CYAN = 0xFF52D1EB;
            ACCENT_CORAL = 0xFFFF7A75;

            CANVAS_BASE = 0xFF0A0C12;
            SCRIM_TOP = 0xD610131C;
            SCRIM_BOTTOM = 0xE6141824;
            INSET_CARD = 0x38000000;
            INSET_CARD_SOLID = 0x66000000;
            INPUT_FIELD = 0x5C000000;
            STATUS_PILL = 0x3D000000;
            SEGMENT_TRACK = 0x47000000;
            CHIP_SURFACE = 0x18FFFFFF;
            SWIPE_ROW_BG = 0xFF10131C;

            INK_PRIMARY = 0xF5FFFFFF;
            INK_SECONDARY = 0x9EFFFFFF;
            INK_TERTIARY = 0x75FFFFFF;
            INK_ON_PRIMARY = 0xFF0F0F0F;
            INK_ON_PRIMARY_DISABLED = 0xFF424242;
            GLASS_TEXT_SHADOW = 0x52000000;

            BORDER_TOP_LIT_0 = 0x3DFFFFFF;
            BORDER_TOP_LIT_1 = 0x14FFFFFF;
            BORDER_TOP_LIT_2 = 0x0AFFFFFF;
            CARD_STROKE = 0x14FFFFFF;
            HAIRLINE = 0x12FFFFFF;
            FOCUS_RING = 0x61FFFFFF;
        }
        MobileUi.syncTheme();
        UuTheme.syncTheme();
        return changed;
    }

    // -------------------------------------------------------------------------
    // Dynamic Theme Accents
    // -------------------------------------------------------------------------
    static int ACCENT_BLUE = 0xFF5C94FA;
    static int ACCENT_EMERALD = 0xFF4CDB90;
    static int ACCENT_EMERALD_GLASS = 0x662EDB7A;
    static int ACCENT_EMERALD_FALLBACK = 0xFF29B86B;
    static int ACCENT_AMBER = 0xFFFABE52;
    static int ACCENT_VIOLET = 0xFFAD8FFF;
    static int ACCENT_CYAN = 0xFF52D1EB;
    static int ACCENT_CORAL = 0xFFFF7A75;

    // -------------------------------------------------------------------------
    // Dynamic Surfaces (dark in Dark mode, frosted porcelain in Light mode)
    // -------------------------------------------------------------------------
    static int CANVAS_BASE = 0xFF0A0C12;
    static int SCRIM_TOP = 0xD610131C;
    static int SCRIM_BOTTOM = 0xE6141824;
    static int INSET_CARD = 0x38000000;
    static int INSET_CARD_SOLID = 0x66000000;
    static final int INSET_CARD_DRAWER = 0x2EFFFFFF;
    static final int DRAWER_INSET = 0x42000000;
    static int INPUT_FIELD = 0x5C000000;
    static int STATUS_PILL = 0x3D000000;
    static int SEGMENT_TRACK = 0x47000000;
    static int CHIP_SURFACE = 0x18FFFFFF;
    static int SWIPE_ROW_BG = 0xFF10131C;
    static final int ISLAND_DARK_CARD = 0xA30F1118;

    // -------------------------------------------------------------------------
    // Dynamic Ink
    // -------------------------------------------------------------------------
    static int INK_PRIMARY = 0xF5FFFFFF;
    static int INK_SECONDARY = 0x9EFFFFFF;
    static int INK_TERTIARY = 0x75FFFFFF;
    static int INK_ON_PRIMARY = 0xFF0F0F0F;
    static int INK_ON_PRIMARY_DISABLED = 0xFF424242;
    static int GLASS_TEXT_SHADOW = 0x52000000;

    // -------------------------------------------------------------------------
    // Dynamic Borders & Hairlines
    // -------------------------------------------------------------------------
    static int BORDER_TOP_LIT_0 = 0x3DFFFFFF;
    static int BORDER_TOP_LIT_1 = 0x14FFFFFF;
    static int BORDER_TOP_LIT_2 = 0x0AFFFFFF;
    static int CARD_STROKE = 0x14FFFFFF;
    static int HAIRLINE = 0x12FFFFFF;
    static int FOCUS_RING = 0x61FFFFFF;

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
        BRAND_BLUE(0xFF2663EB, 0xFF38BDF8, 0xFF4F46E5, 0xFF5C94FA),
        SUBSTAGE_INDIGO(0xFF4238C9, 0xFF828CF7, 0xFF6E29D9, 0xFFAD8FFF),
        ACTIVE_EMERALD(0xFF059669, 0xFF34D399, 0xFF0385C7, 0xFF4CDB90),
        WARNING_AMBER(0xFFC2400D, 0xFFFA913D, 0xFFBF175C, 0xFFFABE52);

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
        private Object agslShader; // RuntimeShader on API 33+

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
                            new int[]{0xFFF7FAFF, 0xFFF1F5FC, 0xFFEEF3FB},
                            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP)
                    : new LinearGradient(0, 0, 0, h,
                            new int[]{0xFF0C101A, 0xFF0A0D14, 0xFF0D1018},
                            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);

            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    String sksl = lightMode
                            ? "uniform float2 resolution;" +
                              "uniform half4 c0; uniform half4 c1; uniform half4 c2; uniform half4 glow;" +
                              "half4 main(float2 fragCoord) {" +
                              "  float2 uv = fragCoord / max(resolution, float2(1.0));" +
                              "  half3 base = mix(half3(0.969, 0.980, 1.000), half3(0.933, 0.953, 0.984), half(uv.y));" +
                              "  float d0 = length((uv - float2(0.18, 0.08)) * float2(1.1, 1.35));" +
                              "  float d1 = length((uv - float2(0.84, 0.14)) * float2(1.1, 1.45));" +
                              "  float d2 = length((uv - float2(0.52, 0.92)) * float2(0.95, 1.55));" +
                              "  float dg = length((uv - float2(0.50, -0.04)) * float2(1.15, 1.8));" +
                              "  half3 col = mix(base, c0.rgb, half(exp(-d0 * d0 * 3.0) * 0.11));" +
                              "  col = mix(col, c1.rgb, half(exp(-d1 * d1 * 3.4) * 0.095));" +
                              "  col = mix(col, c2.rgb, half(exp(-d2 * d2 * 3.4) * 0.065));" +
                              "  col = mix(col, glow.rgb, half(exp(-dg * dg * 4.2) * 0.08));" +
                              "  return half4(col, 1.0);" +
                              "}"
                            : "uniform float2 resolution;" +
                              "uniform half4 c0; uniform half4 c1; uniform half4 c2; uniform half4 glow;" +
                              "half4 main(float2 fragCoord) {" +
                              "  float2 uv = fragCoord / max(resolution, float2(1.0));" +
                              "  half3 base = mix(half3(0.047, 0.059, 0.094), half3(0.039, 0.047, 0.074), half(uv.y));" +
                              "  float d0 = length((uv - float2(0.18, 0.08)) * float2(1.1, 1.35));" +
                              "  float d1 = length((uv - float2(0.84, 0.14)) * float2(1.1, 1.45));" +
                              "  float d2 = length((uv - float2(0.52, 0.92)) * float2(0.95, 1.55));" +
                              "  float dg = length((uv - float2(0.50, -0.04)) * float2(1.15, 1.8));" +
                              "  float a0 = exp(-d0 * d0 * 3.2) * 0.22;" +
                              "  float a1 = exp(-d1 * d1 * 3.6) * 0.16;" +
                              "  float a2 = exp(-d2 * d2 * 3.4) * 0.14;" +
                              "  float ag = exp(-dg * dg * 4.5) * 0.16;" +
                              "  half3 col = base + c0.rgb * half(a0) + c1.rgb * half(a1) + c2.rgb * half(a2) + glow.rgb * half(ag);" +
                              "  return half4(col, 1.0);" +
                              "}";
                    RuntimeShader rs = new RuntimeShader(sksl);
                    rs.setFloatUniform("resolution", w, h);
                    setColorUniform(rs, "c0", preset.stop0);
                    setColorUniform(rs, "c1", preset.stop1);
                    setColorUniform(rs, "c2", preset.stop2);
                    setColorUniform(rs, "glow", preset.radialAccent);
                    agslShader = rs;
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

        private void rebuild(Rect b) {
            float w = Math.max(1f, b.width());
            float h = Math.max(1f, b.height());
            final int samples = 10;
            int[] colors = new int[samples];
            float[] positions = new float[samples];
            int baseR = lightMode ? 253 : 11;
            int baseG = lightMode ? 254 : 14;
            int baseB = lightMode ? 255 : 22;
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
                tintShader = new RadialGradient(w * 0.5f, 0f, Math.max(w, h) * 0.85f,
                        new int[]{withAlpha(tintColor, effTint), withAlpha(tintColor, effTint * 0.25f), 0x00000000},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            } else {
                tintShader = null;
            }
            if (topSpecular) {
                specularShader = lightMode
                        ? new LinearGradient(0, 0, 0, Math.min(h * 0.34f, 64f),
                                new int[]{0x75FFFFFF, 0x24FFFFFF, 0x00FFFFFF},
                                new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP)
                        : new LinearGradient(0, 0, 0, Math.min(h * 0.34f, 64f),
                                new int[]{0x1EFFFFFF, 0x08FFFFFF, 0x00FFFFFF},
                                new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP);
            }
            borderShader = lightMode
                    ? new LinearGradient(0, 0, 0, h,
                            new int[]{0xF2FFFFFF, 0x1D0F172A, 0x140F172A},
                            new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP)
                    : new LinearGradient(0, 0, 0, h,
                            new int[]{0x3DFFFFFF, 0x14FFFFFF, 0x0AFFFFFF},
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

    /** Theme-adaptive elevated hero card shell (dark smoked glass in Dark mode, frosted crystal glass in Light mode). */
    static Drawable heroCardGlass(Context ctx, int radiusDp) {
        if (lightTheme) {
            return new GlassShellDrawable(
                    dpf(ctx, radiusDp), Math.max(1.5f, dpf(ctx, 0.85f)),
                    0.92f, 0.80f,
                    0.12f, 0.70f, 1.50f,
                    ACCENT_BLUE, 0.10f, true, true);
        }
        return glassShell(ctx, radiusDp, 0.42f, 0.24f, ACCENT_BLUE);
    }

    /** Default in-session control drawer glass (always dark & readable over live remote video). */
    static Drawable drawerGlass(Context ctx, int radiusDp) {
        return glassShell(ctx, radiusDp, 0.88f, 0.76f, 0xFF5C94FA);
    }

    /** Translucent primary nav bar & floating mouse / toolbar dock glass (always dark over video). */
    static Drawable dockGlass(Context ctx, int radiusDp) {
        return glassShell(ctx, radiusDp, 0.76f, 0.58f, 0xFF5C94FA);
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
                        new int[]{0xFA2563EB, 0xF51D4ED8})
                : new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0xF2FFFFFF, 0xE6F2F4F8});
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, 0.6f)), lightTheme ? 0x44FFFFFF : 0x66FFFFFF);
        return d;
    }

    static GradientDrawable secondaryGlassButtonDrawable(Context ctx, int radiusDp) {
        GradientDrawable d = lightTheme
                ? new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0xE8FFFFFF, 0xD6F6F9FF})
                : new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0x18FFFFFF, 0x0EFFFFFF});
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setStroke(Math.max(1, dp(ctx, 0.7f)), lightTheme ? 0x1F0F172A : 0x29FFFFFF);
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
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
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
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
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
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btn.setBackground(coralGlassButtonDrawable(ctx, compact ? R_SM : R_LG));
        return btn;
    }

    static TextView microBadge(Context ctx, String text, int glassFill, int borderColor, int textColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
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
            this.activeColor = forceDark ? 0xFF5C94FA : ACCENT_BLUE;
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
                ScrollView sv = new ScrollView(ctx);
                sv.addView(listCard, new ScrollView.LayoutParams(-1, -2));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(ctx, 14);
                shell.addView(sv, lp);
            }

            if (customView != null) {
                LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, -2);
                vp.topMargin = dp(ctx, 14);
                shell.addView(customView, vp);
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
                w.setBackgroundDrawableResource(android.R.color.transparent);
                w.setDimAmount(lightTheme ? 0.36f : 0.56f);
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
