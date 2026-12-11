package cn.crossdesk.mobile;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * M6 Layer 3 + Layer 7 Complete Gaming Virtual Controls (VKWidget) Suite:
 * - L3 Runtime Multi-Touch Overlay: all 8 widget types, 8-way WASD wheel + quadrant-3 dynamic joystick,
 *   movable drag, tap-to-lock wave ring, macro circular progress ring, and C++ IEEE-754 float32
 *   expandable Wheel (2..6 slots, 5-slot 306 deg) & Table (2..10 slots, even-px gradient divider) folders.
 * - L7 Plan Library Modal (light theme): apply/duplicate/export/import/delete + Global VK Settings.
 * - L7 Canvas Editor: live HUD drag positioning, size/alpha/mode inspector, dirty-exit confirmation.
 * - L7 Sub-Editors (#FF28282F): 3-category Key Picker, Combo Picker, Macro Timeline Editor, and 2-Stage Folder Editor.
 */
@SuppressLint("ViewConstructor")
final class UuVkOverlayAndEditors extends FrameLayout {

    interface Callbacks {
        void onToast(String message);
        void onActivePlanApplied();
        default void onModalStateChanged(boolean open) {}
    }

    private final NativeSession session;
    private final UuNativeEngine engine;
    private final UuPrefs prefs;
    private final Callbacks callbacks;

    private final RuntimeVkCanvas runtimeCanvas;
    private final FrameLayout modalLayerHost;

    private boolean runtimeEnabled = false;
    private boolean modalOpen = false;
    private Runnable modalBackHandler = null;

    // Parsed runtime plan cache
    private JSONObject activePlanDoc = new JSONObject();
    private final List<JSONObject> topLevelWidgets = new ArrayList<>();
    private final Map<Integer, JSONObject> widgetById = new HashMap<>();
    private final Map<Integer, List<JSONObject>> folderChildren = new HashMap<>();

    // Canvas Editor state
    private JSONObject editorDraftPlan = null;
    private int editorSelectedWidgetId = -1;
    private boolean editorDirty = false;

    UuVkOverlayAndEditors(Context context, NativeSession session, UuNativeEngine engine,
                          UuPrefs prefs, Callbacks callbacks) {
        super(context);
        this.session = session;
        this.engine = engine;
        this.prefs = prefs;
        this.callbacks = callbacks;

        setClipChildren(false);

        // Layer 3: Runtime Multi-Touch VKWidget Canvas
        runtimeCanvas = new RuntimeVkCanvas(context);
        addView(runtimeCanvas, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Layer 7: Modal Host for Plan Library, Canvas Editor, Macro & Folder Sub-Editors
        modalLayerHost = new FrameLayout(context);
        modalLayerHost.setVisibility(GONE);
        modalLayerHost.setElevation(UuTheme.dpF(context, 20));
        modalLayerHost.setClickable(true);
        addView(modalLayerHost, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        reloadActivePlanIntoEngine();
    }

    boolean isModalOpen() {
        return modalOpen;
    }

    boolean handleBackPressed() {
        if (modalOpen && modalBackHandler != null) {
            modalBackHandler.run();
            return true;
        }
        return false;
    }

    void setRuntimeKeymappingActive(boolean enabled) {
        this.runtimeEnabled = enabled && !session.isViewOnly();
        runtimeCanvas.setVisibility(this.runtimeEnabled && !modalOpen ? VISIBLE : GONE);
        runtimeCanvas.invalidate();
    }

    void reloadActivePlanIntoEngine() {
        syncGlobalVkSettingsToEngine();
        JSONObject doc = prefs.findVkPlan(prefs.activeVkPlanId());
        this.activePlanDoc = doc;
        engine.loadVkPlan(doc.toString());
        rebuildRuntimeWidgetIndex(doc);
        runtimeCanvas.invalidate();
    }

    void syncGlobalVkSettingsToEngine() {
        engine.setVkGlobalSettings(
                prefs.vkOpacityPct(),
                prefs.vkDisplayScale(),
                prefs.vkCameraSensitivity(),
                prefs.vkPinchZoomEnabled(),
                prefs.vkClickVibrate());
        runtimeCanvas.invalidate();
    }

    void refreshRuntimeOverlay() {
        if (runtimeCanvas.getVisibility() == VISIBLE) {
            runtimeCanvas.invalidate();
        }
    }

    private void rebuildRuntimeWidgetIndex(JSONObject planDoc) {
        topLevelWidgets.clear();
        widgetById.clear();
        folderChildren.clear();
        if (planDoc == null) return;
        JSONArray arr = planDoc.optJSONArray("virtual_keys");
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w == null) continue;
            int id = w.optInt("id", i + 1);
            widgetById.put(id, w);
            JSONObject colInfo = w.optJSONObject("collection_info");
            if (colInfo != null && colInfo.has("owner_id")) {
                int ownerId = colInfo.optInt("owner_id", -1);
                folderChildren.computeIfAbsent(ownerId, k -> new ArrayList<>()).add(w);
            } else {
                topLevelWidgets.add(w);
            }
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        runtimeCanvas.invalidate();
    }

    // =========================================================================
    // Widget Pixel Radius & Display Helpers
    // =========================================================================
    private float widgetRadiusPx(JSONObject w, float globalScale) {
        float density = getResources().getDisplayMetrics().density;
        JSONObject icon = w.optJSONObject("icon");
        int rate = icon != null ? icon.optInt("rate", 5) : 5;
        String type = w.optString("type", "single_key");
        boolean isWheel = "direction_swipehold".equals(type) || "letter_wheel".equals(type);
        float baseDp = isWheel ? (44f + rate * 3.2f) : (16f + rate * 2.1f);
        return baseDp * density * globalScale;
    }

    private String shortDisplayForWidget(JSONObject w) {
        String type = w.optString("type", "single_key");
        String label = w.optString("label", "");
        String disp = w.optString("display_name", "");
        String desc = w.optString("description", "");
        if ("collection_round".equals(type)) return desc.isEmpty() ? "轮盘夹" : desc;
        if ("collection_table".equals(type)) return desc.isEmpty() ? "表格夹" : desc;
        if ("macro_key".equals(type)) return desc.isEmpty() ? (disp.isEmpty() ? "宏" : disp) : desc;
        if ("combination_key".equals(type)) return desc.isEmpty() ? (disp.isEmpty() ? label : disp) : desc;
        if ("directional_mouse_scroll".equals(type)) return "滚轮↕";
        if ("oneway_mouse_scroll".equals(type)) {
            JSONObject ex = w.optJSONObject("extra");
            boolean down = ex != null && "down".equalsIgnoreCase(ex.optString("direction"));
            return down ? "滚轮↓" : "滚轮↑";
        }
        return switch (label) {
            case "MOUSE_PRIMARY" -> "左键";
            case "MOUSE_SECONDARY" -> "右键";
            case "MOUSE_TERTIARY" -> "中键";
            case "visibility_switch" -> "显隐";
            case "keyboard_switch" -> "键盘";
            case "right_mouse_mode" -> "视角";
            case "quick_zoom" -> "放大";
            default -> !disp.isEmpty() ? disp : label;
        };
    }

    // =========================================================================
    // Layer 3: Multi-Touch Runtime VKWidget Overlay Canvas
    // =========================================================================
    private final class RuntimeVkCanvas extends View {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF ovalRect = new RectF();

        private static final class ActivePointerBinding {
            int widgetId;
            float lastX, lastY;
            float wheelCenterX, wheelCenterY;
            float wheelRadius;
            boolean dynamicProxy;
            boolean collapseFolderOnUp;
        }

        private final SparseArray<ActivePointerBinding> pointerBindings = new SparseArray<>();
        private final Set<Integer> backgroundPointers = new HashSet<>();
        private final float[] bgPacked = new float[40];

        private void forwardBackgroundPointers(int uuAction, int changedId, MotionEvent ev) {
            int count = 0;
            for (int i = 0; i < ev.getPointerCount() && count < 10; i++) {
                int id = ev.getPointerId(i);
                if (!backgroundPointers.contains(id)) continue;
                int base = count * 4;
                bgPacked[base] = id;
                bgPacked[base + 1] = ev.getX(i);
                bgPacked[base + 2] = ev.getY(i);
                bgPacked[base + 3] = Math.max(0f, Math.min(1f, ev.getPressure(i)));
                count++;
            }
            if (count > 0) {
                engine.onTouchEvent(uuAction, changedId, bgPacked, count);
            }
        }

        RuntimeVkCanvas(Context ctx) {
            super(ctx);
            strokePaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
            textPaint.setColor(Color.WHITE);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            subTextPaint.setColor(0xCCFFFFFF);
            subTextPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w != oldw || h != oldh) {
                for (int i = 0; i < pointerBindings.size(); i++) {
                    ActivePointerBinding b = pointerBindings.valueAt(i);
                    engine.onVkTouch(3, b.widgetId, b.lastX, b.lastY, 0f, 0f, b.wheelRadius);
                }
                pointerBindings.clear();
                backgroundPointers.clear();
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!runtimeEnabled || session.isViewOnly()) return;
            int vw = getWidth(), vh = getHeight();
            if (vw <= 0 || vh <= 0) return;

            float density = getResources().getDisplayMetrics().density;
            float globalScale = prefs.vkDisplayScale();
            float globalOpacity = prefs.vkOpacityPct() / 100f;

            JSONObject status = engine.getVkRuntimeStatus();
            boolean allVisible = status.optBoolean("allVisible", true);
            Map<Integer, JSONObject> runtimeMap = new HashMap<>();
            JSONArray wStatArr = status.optJSONArray("widgets");
            if (wStatArr != null) {
                for (int i = 0; i < wStatArr.length(); i++) {
                    JSONObject ws = wStatArr.optJSONObject(i);
                    if (ws != null) runtimeMap.put(ws.optInt("id"), ws);
                }
            }

            List<JSONObject> expandedFoldersToDraw = new ArrayList<>();

            for (JSONObject w : topLevelWidgets) {
                JSONObject icon = w.optJSONObject("icon");
                if (icon != null && !icon.optBoolean("visibility", true)) continue;

                String type = w.optString("type", "single_key");
                String label = w.optString("label", "");
                if (!allVisible && !"visibility_switch".equals(label)) {
                    continue; // Only visibility_switch stays visible when hidden!
                }

                int id = w.optInt("id");
                JSONObject ws = runtimeMap.get(id);
                boolean locked = ws != null && ws.optBoolean("locked", false);
                boolean expanded = ws != null && ws.optBoolean("expanded", false);
                boolean macroRun = ws != null && ws.optBoolean("macroRunning", false);
                float macroProg = ws != null ? (float) ws.optDouble("macroProgress", 0.0) : 0f;

                if (expanded && ("collection_round".equals(type) || "collection_table".equals(type))) {
                    expandedFoldersToDraw.add(w);
                    if ("collection_round".equals(type)) continue; // Wheel replaces anchor while expanded
                }

                JSONObject pos = icon != null ? icon.optJSONObject("position") : null;
                float cx = (float) (pos != null ? pos.optDouble("rel_x", 50.0) : 50.0) / 100f * vw;
                float cy = (float) (pos != null ? pos.optDouble("rel_y", 50.0) : 50.0) / 100f * vh;
                float r = widgetRadiusPx(w, globalScale);

                int widgetAlphaPct = (icon != null && icon.has("alpha")) ? icon.optInt("alpha", 100) : 100;
                int alpha255 = Math.max(28, Math.min(255, Math.round(255f * globalOpacity * (widgetAlphaPct / 100f))));

                // Check if currently pressed by an active touch
                ActivePointerBinding activeBind = findBindingForWidget(id);
                boolean pressed = (activeBind != null);
                if (pressed && activeBind.dynamicProxy) {
                    cx = activeBind.wheelCenterX;
                    cy = activeBind.wheelCenterY;
                }

                if ("direction_swipehold".equals(type) || "letter_wheel".equals(type)) {
                    draw8WayWheelWidget(canvas, w, cx, cy, r, alpha255, density, activeBind);
                } else {
                    drawStandardWidget(canvas, w, type, cx, cy, r, alpha255, density, pressed, locked, macroRun, macroProg);
                }
            }

            // Draw expanded wheel / table folders on top of standard runtime keys
            for (JSONObject folder : expandedFoldersToDraw) {
                String type = folder.optString("type");
                if ("collection_round".equals(type)) {
                    drawExpandedWheelFolder(canvas, folder, vw, vh, globalScale, density);
                } else if ("collection_table".equals(type)) {
                    drawExpandedTableFolder(canvas, folder, vw, vh, globalScale, density);
                }
            }

            // Keep animating smoothly while any macro progress ring is running
            if (wStatArr != null) {
                for (int i = 0; i < wStatArr.length(); i++) {
                    JSONObject ws = wStatArr.optJSONObject(i);
                    if (ws != null && ws.optBoolean("macroRunning", false)) {
                        postInvalidateDelayed(32);
                        break;
                    }
                }
            }
        }

        private void drawStandardWidget(Canvas canvas, JSONObject w, String type, float cx, float cy, float r,
                                        int alpha255, float density, boolean pressed, boolean locked,
                                        boolean macroRunning, float macroProgress) {
            boolean isPill = "combination_key".equals(type) || "collection_table".equals(type)
                    || "directional_mouse_scroll".equals(type);
            float hw = isPill ? r * 1.32f : r;
            float hh = isPill ? r * 0.88f : r;
            float aScale = alpha255 / 255f;

            // Optical Liquid Glass smoked gradient fill (brighter top refraction, deeper bottom floor)
            int topCol = (pressed || locked)
                    ? LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, Math.min(1f, 0.56f * aScale + 0.14f))
                    : LiquidGlass.withAlpha(0xFF1A2236, Math.min(1f, 0.52f * aScale));
            int botCol = (pressed || locked)
                    ? LiquidGlass.withAlpha(0xFF2855B8, Math.min(1f, 0.44f * aScale + 0.12f))
                    : LiquidGlass.withAlpha(0xFF0A0D16, Math.min(1f, 0.40f * aScale));
            fillPaint.setShader(new LinearGradient(cx, cy - hh, cx, cy + hh, topCol, botCol, Shader.TileMode.CLAMP));

            // Top-lit continuous optical rim gradient
            int rimTop = (pressed || locked)
                    ? LiquidGlass.withAlpha(0xFF9AC0FF, Math.min(1f, 0.90f * aScale))
                    : LiquidGlass.withAlpha(Color.WHITE, Math.min(1f, 0.42f * aScale));
            int rimBot = (pressed || locked)
                    ? LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, Math.min(1f, 0.50f * aScale))
                    : LiquidGlass.withAlpha(Color.WHITE, Math.min(1f, 0.14f * aScale));
            strokePaint.setShader(new LinearGradient(cx, cy - hh, cx, cy + hh, rimTop, rimBot, Shader.TileMode.CLAMP));
            strokePaint.setStrokeWidth((locked ? 2.2f : 1.25f) * density);

            if (isPill) {
                ovalRect.set(cx - hw, cy - hh, cx + hw, cy + hh);
                canvas.drawRoundRect(ovalRect, hh, hh, fillPaint);
                canvas.drawRoundRect(ovalRect, hh, hh, strokePaint);
            } else {
                canvas.drawCircle(cx, cy, r, fillPaint);
                canvas.drawCircle(cx, cy, r, strokePaint);
                if (locked) {
                    strokePaint.setShader(null);
                    strokePaint.setColor(LiquidGlass.withAlpha(LiquidGlass.ACCENT_BLUE, 0.48f * aScale));
                    canvas.drawCircle(cx, cy, r + 4f * density, strokePaint);
                }
            }
            fillPaint.setShader(null);
            strokePaint.setShader(null);

            if (macroRunning) {
                arcPaint.setColor(UuTheme.BRAND_BLUE);
                arcPaint.setStrokeWidth(3.0f * density);
                ovalRect.set(cx - r + 2 * density, cy - r + 2 * density, cx + r - 2 * density, cy + r - 2 * density);
                canvas.drawArc(ovalRect, -90f, 360f * Math.max(0.03f, macroProgress), false, arcPaint);
            }

            String text = shortDisplayForWidget(w);
            textPaint.setTextSize(Math.max(10f * density, Math.min(14f * density, r * 0.54f)));
            textPaint.setShadowLayer(2f * density, 0f, 0.5f * density, LiquidGlass.GLASS_TEXT_SHADOW);
            textPaint.setAlpha(Math.min(255, alpha255 + 40));
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float ty = cy - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(text, cx, ty, textPaint);
        }

        private void draw8WayWheelWidget(Canvas canvas, JSONObject w, float cx, float cy, float r,
                                         int alpha255, float density, ActivePointerBinding bind) {
            float aScale = alpha255 / 255f;
            fillPaint.setShader(new android.graphics.RadialGradient(cx, cy - r * 0.3f, r * 1.2f,
                    LiquidGlass.withAlpha(0xFF1C2438, 0.46f * aScale),
                    LiquidGlass.withAlpha(0xFF0A0D16, 0.34f * aScale), Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r, fillPaint);
            fillPaint.setShader(null);

            strokePaint.setShader(new LinearGradient(cx, cy - r, cx, cy + r,
                    LiquidGlass.withAlpha(Color.WHITE, 0.42f * aScale),
                    LiquidGlass.withAlpha(Color.WHITE, 0.12f * aScale), Shader.TileMode.CLAMP));
            strokePaint.setStrokeWidth(1.35f * density);
            canvas.drawCircle(cx, cy, r, strokePaint);
            strokePaint.setShader(null);

            // Active sector arc + thumb knob
            float knobX = cx, knobY = cy;
            if (bind != null) {
                float dx = bind.lastX - cx;
                float dy = bind.lastY - cy;
                float dist = (float) Math.hypot(dx, dy);
                float maxK = r * 0.65f;
                if (dist > maxK && dist > 1e-3f) {
                    knobX = cx + dx / dist * maxK;
                    knobY = cy + dy / dist * maxK;
                } else {
                    knobX = cx + dx;
                    knobY = cy + dy;
                }
                JSONObject ex = w.optJSONObject("extra");
                float dz = ex != null ? (float) ex.optDouble("deadzone_percent", 0.1) : 0.1f;
                int mask = UuNativeEngine.compute8WayDirectionMask(dx, dy, r, dz);
                if (mask != 0) {
                    float deg = (float) Math.toDegrees(Math.atan2(dy, dx));
                    arcPaint.setColor(UuTheme.BRAND_BLUE);
                    arcPaint.setStrokeWidth(4f * density);
                    ovalRect.set(cx - r, cy - r, cx + r, cy + r);
                    canvas.drawArc(ovalRect, deg - 28f, 56f, false, arcPaint);
                }
            }

            // Direction labels (W/A/S/D or Arrows)
            String rawLabel = w.optString("label", "W+A+S+D");
            boolean arrows = rawLabel.contains("Up");
            String[] dirs = arrows ? new String[]{"↑", "←", "↓", "→"} : new String[]{"W", "A", "S", "D"};
            subTextPaint.setTextSize(11.5f * density);
            subTextPaint.setAlpha(Math.min(255, alpha255 + 30));
            Paint.FontMetrics fm = subTextPaint.getFontMetrics();
            float mid = -(fm.ascent + fm.descent) / 2f;
            float lr = r * 0.68f;
            canvas.drawText(dirs[0], cx, cy - lr + mid, subTextPaint);
            canvas.drawText(dirs[1], cx - lr, cy + mid, subTextPaint);
            canvas.drawText(dirs[2], cx, cy + lr + mid, subTextPaint);
            canvas.drawText(dirs[3], cx + lr, cy + mid, subTextPaint);

            fillPaint.setColor(bind != null ? UuTheme.BRAND_BLUE : 0x88FFFFFF);
            canvas.drawCircle(knobX, knobY, r * 0.26f, fillPaint);
        }

        private void drawExpandedWheelFolder(Canvas canvas, JSONObject folder, int vw, int vh,
                                             float globalScale, float density) {
            int folderId = folder.optInt("id");
            JSONObject icon = folder.optJSONObject("icon");
            int rate = icon != null ? icon.optInt("rate", 5) : 5;
            JSONObject ex = folder.optJSONObject("extra");
            int slotsN = Math.max(2, Math.min(6, ex != null ? ex.optInt("round_part", 4) : 4));

            JSONObject geom = UuNativeEngine.computeWheelGeometry(rate, globalScale, density, slotsN);
            float outerR = (float) geom.optDouble("outerRadiusPx", 90 * density);
            float innerR = (float) geom.optDouble("innerRadiusPx", 30 * density);
            float sp = (float) geom.optDouble("nominalTextSp", 12.0);

            JSONObject pos = icon != null ? icon.optJSONObject("position") : null;
            float cx = (float) (pos != null ? pos.optDouble("rel_x", 50.0) : 50.0) / 100f * vw;
            float cy = (float) (pos != null ? pos.optDouble("rel_y", 50.0) : 50.0) / 100f * vh;
            cx = Math.max(outerR + 6 * density, Math.min(vw - outerR - 6 * density, cx));
            cy = Math.max(outerR + 6 * density, Math.min(vh - outerR - 6 * density, cy));

            // Map slotIndex -> child widget
            Map<Integer, JSONObject> slotMap = mapChildrenBySlot(folderId);

            // Outer ring fill
            fillPaint.setColor(0xDD1F212A);
            canvas.drawCircle(cx, cy, outerR, fillPaint);

            strokePaint.setColor(0x55FFFFFF);
            strokePaint.setStrokeWidth(1.2f * density);
            canvas.drawCircle(cx, cy, outerR, strokePaint);
            canvas.drawCircle(cx, cy, innerR, strokePaint);

            JSONArray sectors = geom.optJSONArray("sectors");
            if (sectors != null) {
                textPaint.setTextSize(Math.max(10f, Math.min(15f, sp)) * density);
                Paint.FontMetrics fm = textPaint.getFontMetrics();
                float mid = -(fm.ascent + fm.descent) / 2f;

                for (int i = 0; i < sectors.length(); i++) {
                    JSONObject sec = sectors.optJSONObject(i);
                    if (sec == null) continue;
                    int slotIdx = sec.optInt("index", i);
                    float startRad = (float) Math.toRadians(sec.optDouble("startDeg", 0));
                    canvas.drawLine(
                            cx + (float) Math.cos(startRad) * innerR,
                            cy + (float) Math.sin(startRad) * innerR,
                            cx + (float) Math.cos(startRad) * outerR,
                            cy + (float) Math.sin(startRad) * outerR,
                            strokePaint);

                    JSONObject child = slotMap.get(slotIdx);
                    if (child != null) {
                        float lx = cx + (float) sec.optDouble("labelX", 0);
                        float ly = cy + (float) sec.optDouble("labelY", 0);
                        textPaint.setColor(Color.WHITE);
                        canvas.drawText(shortDisplayForWidget(child), lx, ly + mid, textPaint);
                    }
                }
            }

            // Center close circle
            fillPaint.setColor(UuTheme.CARD_DARK_ELEVATED);
            canvas.drawCircle(cx, cy, innerR, fillPaint);
            textPaint.setTextSize(13f * density);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            canvas.drawText("×", cx, cy - (fm.ascent + fm.descent) / 2f, textPaint);
        }

        private void drawExpandedTableFolder(Canvas canvas, JSONObject folder, int vw, int vh,
                                             float globalScale, float density) {
            RectF panelOut = new RectF();
            List<RectF> cellRects = new ArrayList<>();
            Map<Integer, JSONObject> slotMap = computeExpandedTableRects(folder, vw, vh, globalScale, density, panelOut, cellRects);

            fillPaint.setColor(0xE61F212A);
            canvas.drawRoundRect(panelOut, 10f * density, 10f * density, fillPaint);
            strokePaint.setColor(UuTheme.SELECTED_BORDER_BLUE);
            strokePaint.setStrokeWidth(1.3f * density);
            canvas.drawRoundRect(panelOut, 10f * density, 10f * density, strokePaint);

            // Gradient center divider
            Paint gradPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            gradPaint.setShader(new LinearGradient(panelOut.centerX(), panelOut.top, panelOut.centerX(), panelOut.bottom,
                    new int[]{0x00FFFFFF, 0x55FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
            gradPaint.setStrokeWidth(Math.max(2f, 1.5f * density));
            canvas.drawLine(panelOut.centerX(), panelOut.top + 6 * density, panelOut.centerX(), panelOut.bottom - 6 * density, gradPaint);

            textPaint.setTextSize(12f * density);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float mid = -(fm.ascent + fm.descent) / 2f;

            for (int i = 0; i < cellRects.size(); i++) {
                RectF r = cellRects.get(i);
                JSONObject child = slotMap.get(i);
                if (child != null) {
                    fillPaint.setColor(UuTheme.KEYCAP_BG);
                    canvas.drawRoundRect(r, 6f * density, 6f * density, fillPaint);
                    textPaint.setColor(Color.WHITE);
                    canvas.drawText(shortDisplayForWidget(child), r.centerX(), r.centerY() + mid, textPaint);
                }
            }
        }

        private Map<Integer, JSONObject> mapChildrenBySlot(int folderId) {
            Map<Integer, JSONObject> out = new HashMap<>();
            List<JSONObject> list = folderChildren.get(folderId);
            if (list != null) {
                for (JSONObject c : list) {
                    JSONObject ci = c.optJSONObject("collection_info");
                    if (ci != null) out.put(ci.optInt("index", -1), c);
                }
            }
            return out;
        }

        private Map<Integer, JSONObject> computeExpandedTableRects(
                JSONObject folder, int vw, int vh, float globalScale, float density,
                RectF outPanel, List<RectF> outCells) {
            int folderId = folder.optInt("id");
            Map<Integer, JSONObject> slotMap = mapChildrenBySlot(folderId);
            JSONObject icon = folder.optJSONObject("icon");
            int rate = icon != null ? icon.optInt("rate", 5) : 5;
            JSONObject ex = folder.optJSONObject("extra");
            int slotsN = Math.max(2, Math.min(10, ex != null ? ex.optInt("round_part", Math.max(2, slotMap.size())) : 4));

            JSONObject geom = UuNativeEngine.computeTableGeometry(rate, globalScale, density, slotsN, Math.max(1, slotMap.size()));
            JSONArray cells = geom.optJSONArray("cells");
            int cellW = geom.optInt("cellWidthPx", Math.round(64 * density));
            int cellH = geom.optInt("cellHeightPx", Math.round(38 * density));
            int rows = Math.max(1, geom.optInt("rowCount", (slotsN + 1) / 2));
            int div = geom.optInt("dividerPx", 2);
            float pad = 6f * density;

            float totalW = cellW * 2 + div + pad * 2;
            float totalH = rows * cellH + Math.max(0, rows - 1) * div + pad * 2;

            JSONObject pos = icon != null ? icon.optJSONObject("position") : null;
            float ax = (float) (pos != null ? pos.optDouble("rel_x", 50.0) : 50.0) / 100f * vw;
            float ay = (float) (pos != null ? pos.optDouble("rel_y", 50.0) : 50.0) / 100f * vh;
            float anchorR = widgetRadiusPx(folder, globalScale);

            // Quadrant flip so table panel never overflows screen edge
            float left = (ax + anchorR + 8 * density + totalW <= vw)
                    ? (ax + anchorR + 8 * density)
                    : Math.max(6 * density, ax - anchorR - 8 * density - totalW);
            float top = Math.max(6 * density, Math.min(vh - totalH - 6 * density, ay - totalH / 2f));

            outPanel.set(left, top, left + totalW, top + totalH);
            outCells.clear();
            if (cells != null) {
                for (int i = 0; i < cells.length(); i++) {
                    JSONObject c = cells.optJSONObject(i);
                    if (c == null) continue;
                    outCells.add(new RectF(
                            left + pad + c.optInt("left"),
                            top + pad + c.optInt("top"),
                            left + pad + c.optInt("right"),
                            top + pad + c.optInt("bottom")));
                }
            }
            return slotMap;
        }

        private ActivePointerBinding findBindingForWidget(int widgetId) {
            for (int i = 0; i < pointerBindings.size(); i++) {
                ActivePointerBinding b = pointerBindings.valueAt(i);
                if (b != null && b.widgetId == widgetId) return b;
            }
            return null;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!runtimeEnabled || session.isViewOnly()) return false;
            int action = event.getActionMasked();
            int idx = event.getActionIndex();
            int pid = event.getPointerId(idx);

            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                float tx = event.getX(idx);
                float ty = event.getY(idx);
                ActivePointerBinding hit = hitTestWidgetOrFolder(tx, ty);
                if (hit == null) {
                    // If any folder was expanded and user tapped outside, collapse folders
                    JSONObject st = engine.getVkRuntimeStatus();
                    JSONArray arr = st.optJSONArray("widgets");
                    boolean anyExp = false;
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.optJSONObject(i);
                            if (o != null && o.optBoolean("expanded", false)) anyExp = true;
                        }
                    }
                    if (anyExp) {
                        engine.collapseAllVkFolders();
                        invalidate();
                        return true;
                    }
                    if (pointerBindings.size() > 0) {
                        backgroundPointers.add(pid);
                        forwardBackgroundPointers(0, pid, event);
                        return true;
                    }
                    // Pass untouched background touch straight through to Layer 2!
                    return false;
                }
                pointerBindings.put(pid, hit);
                engine.onVkTouch(0, hit.widgetId, tx - hit.wheelCenterX + hit.wheelCenterX, ty, 0f, 0f, hit.wheelRadius);
                if (hit.dynamicProxy) {
                    // Immediately evaluate initial 8-way direction offset if dynamic
                    engine.onVkTouch(1, hit.widgetId, tx, ty, 0f, 0f, hit.wheelRadius);
                }
                invalidate();
                return true;
            }

            if (action == MotionEvent.ACTION_MOVE) {
                boolean handled = false;
                for (int i = 0; i < event.getPointerCount(); i++) {
                    int id = event.getPointerId(i);
                    ActivePointerBinding b = pointerBindings.get(id);
                    if (b == null) continue;
                    handled = true;
                    float x = event.getX(i);
                    float y = event.getY(i);
                    float dx = x - b.lastX;
                    float dy = y - b.lastY;
                    b.lastX = x;
                    b.lastY = y;
                    // For wheels, pass coordinates relative to wheel center + down anchor handled inside C++
                    engine.onVkTouch(1, b.widgetId, x, y, dx, dy, b.wheelRadius);
                }
                if (!backgroundPointers.isEmpty()) {
                    forwardBackgroundPointers(1, pid, event);
                }
                if (handled) invalidate();
                return handled || pointerBindings.size() > 0 || !backgroundPointers.isEmpty();
            }

            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                if (backgroundPointers.contains(pid)) {
                    forwardBackgroundPointers(2, pid, event);
                    backgroundPointers.remove(pid);
                    return true;
                }
                ActivePointerBinding b = pointerBindings.get(pid);
                if (b != null) {
                    pointerBindings.remove(pid);
                    engine.onVkTouch(2, b.widgetId, b.lastX, b.lastY, 0f, 0f, b.wheelRadius);
                    if (b.collapseFolderOnUp) {
                        engine.collapseAllVkFolders();
                    }
                    invalidate();
                    return true;
                }
                return pointerBindings.size() > 0;
            }

            if (action == MotionEvent.ACTION_CANCEL) {
                for (int i = 0; i < pointerBindings.size(); i++) {
                    ActivePointerBinding b = pointerBindings.valueAt(i);
                    engine.onVkTouch(3, b.widgetId, b.lastX, b.lastY, 0f, 0f, b.wheelRadius);
                }
                pointerBindings.clear();
                if (!backgroundPointers.isEmpty()) {
                    forwardBackgroundPointers(3, pid, event);
                    backgroundPointers.clear();
                }
                invalidate();
                return true;
            }
            return false;
        }

        private ActivePointerBinding hitTestWidgetOrFolder(float tx, float ty) {
            int vw = getWidth(), vh = getHeight();
            if (vw <= 0 || vh <= 0) return null;
            float density = getResources().getDisplayMetrics().density;
            float globalScale = prefs.vkDisplayScale();

            JSONObject status = engine.getVkRuntimeStatus();
            boolean allVisible = status.optBoolean("allVisible", true);
            Map<Integer, Boolean> expandedMap = new HashMap<>();
            JSONArray wStatArr = status.optJSONArray("widgets");
            if (wStatArr != null) {
                for (int i = 0; i < wStatArr.length(); i++) {
                    JSONObject ws = wStatArr.optJSONObject(i);
                    if (ws != null && ws.optBoolean("expanded", false)) {
                        expandedMap.put(ws.optInt("id"), true);
                    }
                }
            }

            // 1. Hit-test expanded Wheel / Table folders first (topmost in L3)
            for (int i = topLevelWidgets.size() - 1; i >= 0; i--) {
                JSONObject folder = topLevelWidgets.get(i);
                int fid = folder.optInt("id");
                if (!Boolean.TRUE.equals(expandedMap.get(fid))) continue;
                String type = folder.optString("type");
                if ("collection_round".equals(type)) {
                    JSONObject icon = folder.optJSONObject("icon");
                    int rate = icon != null ? icon.optInt("rate", 5) : 5;
                    JSONObject ex = folder.optJSONObject("extra");
                    int slotsN = Math.max(2, Math.min(6, ex != null ? ex.optInt("round_part", 4) : 4));
                    JSONObject geom = UuNativeEngine.computeWheelGeometry(rate, globalScale, density, slotsN);
                    float outerR = (float) geom.optDouble("outerRadiusPx", 90 * density);
                    float innerR = (float) geom.optDouble("innerRadiusPx", 30 * density);
                    JSONObject pos = icon != null ? icon.optJSONObject("position") : null;
                    float cx = (float) (pos != null ? pos.optDouble("rel_x", 50.0) : 50.0) / 100f * vw;
                    float cy = (float) (pos != null ? pos.optDouble("rel_y", 50.0) : 50.0) / 100f * vh;
                    cx = Math.max(outerR + 6 * density, Math.min(vw - outerR - 6 * density, cx));
                    cy = Math.max(outerR + 6 * density, Math.min(vh - outerR - 6 * density, cy));

                    float dist = (float) Math.hypot(tx - cx, ty - cy);
                    if (dist <= innerR) {
                        // Center close button toggles folder closed
                        ActivePointerBinding b = new ActivePointerBinding();
                        b.widgetId = fid;
                        b.lastX = tx;
                        b.lastY = ty;
                        return b;
                    }
                    if (dist <= outerR) {
                        float deg = (float) Math.toDegrees(Math.atan2(ty - cy, tx - cx));
                        if (deg < 0f) deg += 360f;
                        JSONArray sectors = geom.optJSONArray("sectors");
                        Map<Integer, JSONObject> slotMap = mapChildrenBySlot(fid);
                        if (sectors != null) {
                            for (int s = 0; s < sectors.length(); s++) {
                                JSONObject sec = sectors.optJSONObject(s);
                                if (sec == null) continue;
                                float st = (float) sec.optDouble("startDeg", 0);
                                float sw = (float) sec.optDouble("sweepDeg", 90);
                                float rel = deg - st;
                                while (rel < 0f) rel += 360f;
                                while (rel >= 360f) rel -= 360f;
                                if (rel <= sw) {
                                    JSONObject child = slotMap.get(sec.optInt("index", s));
                                    if (child != null) {
                                        ActivePointerBinding b = new ActivePointerBinding();
                                        b.widgetId = child.optInt("id");
                                        b.lastX = tx;
                                        b.lastY = ty;
                                        b.collapseFolderOnUp = true;
                                        return b;
                                    }
                                }
                            }
                        }
                    }
                } else if ("collection_table".equals(type)) {
                    RectF panel = new RectF();
                    List<RectF> cells = new ArrayList<>();
                    Map<Integer, JSONObject> slotMap = computeExpandedTableRects(folder, vw, vh, globalScale, density, panel, cells);
                    if (panel.contains(tx, ty)) {
                        for (int cIdx = 0; cIdx < cells.size(); cIdx++) {
                            if (cells.get(cIdx).contains(tx, ty)) {
                                JSONObject child = slotMap.get(cIdx);
                                if (child != null) {
                                    ActivePointerBinding b = new ActivePointerBinding();
                                    b.widgetId = child.optInt("id");
                                    b.lastX = tx;
                                    b.lastY = ty;
                                    b.collapseFolderOnUp = true;
                                    return b;
                                }
                            }
                        }
                    }
                }
            }

            // 2. Hit-test top-level widgets in reverse Z order
            JSONObject dynamicQuad3Wheel = null;
            for (int i = topLevelWidgets.size() - 1; i >= 0; i--) {
                JSONObject w = topLevelWidgets.get(i);
                JSONObject icon = w.optJSONObject("icon");
                if (icon != null && !icon.optBoolean("visibility", true)) continue;
                String label = w.optString("label", "");
                if (!allVisible && !"visibility_switch".equals(label)) continue;

                String type = w.optString("type", "single_key");
                JSONObject ex = w.optJSONObject("extra");
                if (("direction_swipehold".equals(type) || "letter_wheel".equals(type))
                        && ex != null && ex.optInt("bind_quadrant", 0) == 3) {
                    dynamicQuad3Wheel = w;
                }

                JSONObject pos = icon != null ? icon.optJSONObject("position") : null;
                float cx = (float) (pos != null ? pos.optDouble("rel_x", 50.0) : 50.0) / 100f * vw;
                float cy = (float) (pos != null ? pos.optDouble("rel_y", 50.0) : 50.0) / 100f * vh;
                float r = widgetRadiusPx(w, globalScale);
                float hitR = ("combination_key".equals(type) || "collection_table".equals(type)) ? r * 1.32f : r;

                if (Math.hypot(tx - cx, ty - cy) <= hitR) {
                    ActivePointerBinding b = new ActivePointerBinding();
                    b.widgetId = w.optInt("id");
                    b.lastX = tx;
                    b.lastY = ty;
                    b.wheelCenterX = cx;
                    b.wheelCenterY = cy;
                    b.wheelRadius = r;
                    return b;
                }
            }

            // 3. Bottom-left quadrant-3 dynamic joystick proxy fallback (Report 27 §9.2)
            if (allVisible && dynamicQuad3Wheel != null && tx < vw * 0.45f && ty > vh * 0.50f) {
                ActivePointerBinding b = new ActivePointerBinding();
                b.widgetId = dynamicQuad3Wheel.optInt("id");
                b.lastX = tx;
                b.lastY = ty;
                b.wheelCenterX = tx;
                b.wheelCenterY = ty;
                b.wheelRadius = widgetRadiusPx(dynamicQuad3Wheel, globalScale);
                b.dynamicProxy = true;
                return b;
            }
            return null;
        }
    }

    // =========================================================================
    // Modal Lifecycle Helper
    // =========================================================================
    private void showModal(View content, Runnable onBack) {
        boolean wasOpen = modalOpen;
        modalOpen = true;
        modalBackHandler = onBack;
        runtimeCanvas.setVisibility(GONE);
        modalLayerHost.removeAllViews();
        modalLayerHost.addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        modalLayerHost.setVisibility(VISIBLE);
        if (!wasOpen) callbacks.onModalStateChanged(true);
    }

    private void closeModal() {
        boolean wasOpen = modalOpen;
        modalOpen = false;
        modalBackHandler = null;
        modalLayerHost.removeAllViews();
        modalLayerHost.setVisibility(GONE);
        runtimeCanvas.setVisibility(runtimeEnabled && !session.isViewOnly() ? VISIBLE : GONE);
        runtimeCanvas.invalidate();
        if (wasOpen) callbacks.onModalStateChanged(false);
    }

    // =========================================================================
    // Layer 7A: Plan Library Modal (Light Theme) & Global VK Settings
    // =========================================================================
    void openPlanLibraryModal() {
        Context ctx = getContext();
        LinearLayout page = new LinearLayout(ctx);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.BRAND_BLUE));
        int pad = UuTheme.dp(ctx, 16);
        page.setPadding(pad, UuTheme.dp(ctx, 12), pad, UuTheme.dp(ctx, 12));

        // Top Bar (responsive 2-row header on narrow portrait widths)
        int availW = getWidth() > 0 ? getWidth() : ctx.getResources().getDisplayMetrics().widthPixels;
        boolean compactWidth = availW < UuTheme.dp(ctx, 520);

        TextView backBtn = UuTheme.label(ctx, "‹ 返回", 14, UuTheme.TEXT_PRIMARY_LIGHT, true);
        backBtn.setPadding(UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 6));
        backBtn.setOnClickListener(v -> closeModal());

        TextView title = UuTheme.label(ctx, "虚拟按键方案管理", 16, UuTheme.TEXT_PRIMARY_LIGHT, true);
        title.setSingleLine(true);

        TextView settingsBtn = UuTheme.pillButton(ctx, "全局设置", false, this::showGlobalVkSettingsDialog);
        TextView importBtn = UuTheme.pillButton(ctx, "导入JSON", false, this::showImportPlanDialog);
        TextView newBtn = UuTheme.pillButton(ctx, "＋ 新建方案", true, () -> {
            try {
                JSONObject blank = new JSONObject();
                blank.put("plan_id", "");
                JSONObject info = new JSONObject();
                info.put("name", "自定义方案");
                info.put("source", "custom");
                blank.put("config_info", info);
                blank.put("virtual_keys", new JSONArray());
                JSONObject saved = prefs.upsertUserVkPlan(blank);
                if (saved != null) {
                    prefs.setActiveVkPlanId(saved.optString("plan_id"));
                    prefs.setKeymappingEnabled(true);
                    reloadActivePlanIntoEngine();
                    callbacks.onActivePlanApplied();
                    openCanvasEditorForPlan(saved);
                }
            } catch (Exception ignored) {
            }
        });

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(backBtn);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (compactWidth) {
            top.addView(newBtn);
            page.addView(top);

            LinearLayout subBar = new LinearLayout(ctx);
            subBar.setOrientation(LinearLayout.HORIZONTAL);
            subBar.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = UuTheme.dp(ctx, 8);
            subLp.bottomMargin = UuTheme.dp(ctx, 6);
            subBar.addView(settingsBtn);
            LinearLayout.LayoutParams imLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            imLp.leftMargin = UuTheme.dp(ctx, 8);
            subBar.addView(importBtn, imLp);
            page.addView(subBar, subLp);
        } else {
            top.addView(settingsBtn);
            LinearLayout.LayoutParams imLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            imLp.leftMargin = UuTheme.dp(ctx, 6);
            top.addView(importBtn, imLp);
            LinearLayout.LayoutParams nwLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nwLp.leftMargin = UuTheme.dp(ctx, 6);
            top.addView(newBtn, nwLp);
            page.addView(top);
        }
        page.addView(UuTheme.divider(ctx, false));

        // Plans Scroll List
        ScrollView scroll = new ScrollView(ctx);
        LinearLayout listCol = new LinearLayout(ctx);
        listCol.setOrientation(LinearLayout.VERTICAL);
        listCol.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 12));

        List<JSONObject> plans = prefs.loadAllVkPlans();
        String activeId = prefs.activeVkPlanId();
        for (JSONObject plan : plans) {
            String pid = plan.optString("plan_id");
            JSONObject info = plan.optJSONObject("config_info");
            String name = info != null ? info.optString("name", "未命名方案") : "未命名方案";
            boolean builtin = "default_pc".equals(pid) || (info != null && "builtin".equals(info.optString("source")));
            boolean isCurrent = pid.equals(activeId);
            JSONArray keys = plan.optJSONArray("virtual_keys");
            int keyCount = keys != null ? keys.length() : 0;

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            int cp = UuTheme.dp(ctx, 12);
            card.setPadding(cp, cp, cp, cp);
            card.setBackground(isCurrent
                    ? LiquidGlass.accentGlassButtonDrawable(ctx, LiquidGlass.ACCENT_BLUE, LiquidGlass.R_LG)
                    : LiquidGlass.insetCardDrawable(ctx, LiquidGlass.R_LG));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.bottomMargin = UuTheme.dp(ctx, 8);
            card.setLayoutParams(cLp);

            LinearLayout metaCol = new LinearLayout(ctx);
            metaCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout titleRow = new LinearLayout(ctx);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            titleRow.addView(UuTheme.label(ctx, name, 14.5f, LiquidGlass.INK_PRIMARY, true));
            if (isCurrent) {
                TextView badge = LiquidGlass.microBadge(ctx, "使用中",
                        LiquidGlass.ACCENT_EMERALD_GLASS,
                        LiquidGlass.withAlpha(LiquidGlass.ACCENT_EMERALD, 0.55f),
                        LiquidGlass.INK_PRIMARY);
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-2, -2);
                bLp.leftMargin = UuTheme.dp(ctx, 8);
                titleRow.addView(badge, bLp);
            }
            metaCol.addView(titleRow);
            TextView subLabel = UuTheme.label(ctx,
                    (builtin ? "内置官方默认方案" : "自定义方案") + " · 共 " + keyCount + " 个控件",
                    12f, UuTheme.TEXT_SECONDARY_LIGHT, false);
            LiquidGlass.setTabular(subLabel);
            subLabel.setPadding(0, UuTheme.dp(ctx, 3), 0, 0);
            metaCol.addView(subLabel);
            card.addView(metaCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView applyBtn = UuTheme.pillButton(ctx, isCurrent ? "使用中" : "应用", !isCurrent, () -> {
                prefs.setActiveVkPlanId(pid);
                prefs.setKeymappingEnabled(true);
                reloadActivePlanIntoEngine();
                callbacks.onActivePlanApplied();
                callbacks.onToast("已应用方案：" + name);
                openPlanLibraryModal();
            });
            card.addView(applyBtn);

            TextView editBtn = UuTheme.pillButton(ctx, "编辑", false, () -> openCanvasEditorForPlan(plan));
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            eLp.leftMargin = UuTheme.dp(ctx, 6);
            card.addView(editBtn, eLp);

            TextView moreBtn = UuTheme.pillButton(ctx, "⋯", false, () -> showPlanMoreDialog(plan, name, builtin));
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mLp.leftMargin = UuTheme.dp(ctx, 6);
            card.addView(moreBtn, mLp);

            listCol.addView(card);
        }

        scroll.addView(listCol);
        page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        showModal(page, this::closeModal);
    }

    private void showPlanMoreDialog(JSONObject plan, String name, boolean builtin) {
        Context ctx = getContext();
        List<String> items = new ArrayList<>();
        items.add("复制为新方案");
        items.add("导出 JSON 到剪贴板");
        if (!builtin) items.add("删除此方案");

        new LiquidGlass.GlassDialog(ctx, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle(name)
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    d.dismiss();
                    if (which == 0) {
                        try {
                            JSONObject dup = new JSONObject(plan.toString());
                            dup.put("plan_id", "");
                            JSONObject info = dup.optJSONObject("config_info");
                            if (info != null) info.put("name", name + " 副本");
                            prefs.upsertUserVkPlan(dup);
                            callbacks.onToast("已创建方案副本");
                            openPlanLibraryModal();
                        } catch (Exception ignored) {
                        }
                    } else if (which == 1) {
                        ClipboardManager cm = ctx.getSystemService(ClipboardManager.class);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("CrossDesk_VK_Plan", plan.toString()));
                            callbacks.onToast("方案 JSON 已复制到本机剪贴板");
                        }
                    } else if (which == 2 && !builtin) {
                        prefs.deleteUserVkPlan(plan.optString("plan_id"));
                        reloadActivePlanIntoEngine();
                        callbacks.onToast("方案已删除");
                        openPlanLibraryModal();
                    }
                })
                .setNegative("取消", null)
                .show();
    }

    private void showImportPlanDialog() {
        Context ctx = getContext();
        EditText input = LiquidGlass.styledInput(ctx, "粘贴虚拟按键方案 JSON…",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(4);
        input.setMaxLines(8);
        new LiquidGlass.GlassDialog(ctx, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle("导入虚拟按键方案")
                .setView(input)
                .setNegative("取消", null)
                .setPositive("导入", () -> {
                    String raw = input.getText().toString().trim();
                    try {
                        JSONObject parsed = new JSONObject(raw);
                        if (!parsed.has("virtual_keys")) {
                            callbacks.onToast("无效的方案 JSON：缺少 virtual_keys");
                            return;
                        }
                        parsed.put("plan_id", "");
                        JSONObject saved = prefs.upsertUserVkPlan(parsed);
                        if (saved != null) {
                            prefs.setActiveVkPlanId(saved.optString("plan_id"));
                            reloadActivePlanIntoEngine();
                            callbacks.onToast("方案导入成功");
                            openPlanLibraryModal();
                        }
                    } catch (Exception e) {
                        callbacks.onToast("JSON 格式解析失败");
                    }
                })
                .show();
    }

    private void showGlobalVkSettingsDialog() {
        Context ctx = getContext();
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);

        // Opacity Slider (10..100%)
        TextView opLabel = UuTheme.label(ctx, "全局按键不透明度：" + prefs.vkOpacityPct() + "%", 13.5f, LiquidGlass.INK_PRIMARY, true);
        LiquidGlass.setTabular(opLabel);
        col.addView(opLabel);
        SeekBar opBar = new SeekBar(ctx);
        opBar.setMax(90);
        opBar.setProgress(prefs.vkOpacityPct() - 10);
        opBar.setOnSeekBarChangeListener(new SimpleSeekListener(val -> {
            int pct = val + 10;
            opLabel.setText("全局按键不透明度：" + pct + "%");
            prefs.setVkOpacityPct(pct);
            syncGlobalVkSettingsToEngine();
        }));
        col.addView(opBar);

        // Scale Slider (0.5x..2.5x)
        TextView scLabel = UuTheme.label(ctx, String.format(java.util.Locale.ROOT, "全局按键尺寸缩放：%.2fx", prefs.vkDisplayScale()),
                13.5f, LiquidGlass.INK_PRIMARY, true);
        LiquidGlass.setTabular(scLabel);
        scLabel.setPadding(0, UuTheme.dp(ctx, 8), 0, 0);
        col.addView(scLabel);
        SeekBar scBar = new SeekBar(ctx);
        scBar.setMax(200);
        scBar.setProgress(Math.round((prefs.vkDisplayScale() - 0.5f) * 100f));
        scBar.setOnSeekBarChangeListener(new SimpleSeekListener(val -> {
            float sc = 0.5f + val / 100f;
            scLabel.setText(String.format(java.util.Locale.ROOT, "全局按键尺寸缩放：%.2fx", sc));
            prefs.setVkDisplayScale(sc);
            syncGlobalVkSettingsToEngine();
        }));
        col.addView(scBar);

        // Camera Sensitivity (0..100)
        TextView camLabel = UuTheme.label(ctx, "拖动视角灵敏度：" + prefs.vkCameraSensitivity(), 13.5f, LiquidGlass.INK_PRIMARY, true);
        LiquidGlass.setTabular(camLabel);
        camLabel.setPadding(0, UuTheme.dp(ctx, 8), 0, 0);
        col.addView(camLabel);
        SeekBar camBar = new SeekBar(ctx);
        camBar.setMax(100);
        camBar.setProgress(prefs.vkCameraSensitivity());
        camBar.setOnSeekBarChangeListener(new SimpleSeekListener(val -> {
            camLabel.setText("拖动视角灵敏度：" + val);
            prefs.setVkCameraSensitivity(val);
            syncGlobalVkSettingsToEngine();
        }));
        col.addView(camBar);

        LinearLayout swCard = new LinearLayout(ctx);
        swCard.setOrientation(LinearLayout.VERTICAL);
        swCard.setBackground(LiquidGlass.insetCardDrawable(ctx, LiquidGlass.R_LG));
        swCard.setPadding(UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 6));
        LinearLayout.LayoutParams swCardLp = new LinearLayout.LayoutParams(-1, -2);
        swCardLp.topMargin = UuTheme.dp(ctx, 12);

        LinearLayout pinchRow = new LinearLayout(ctx);
        pinchRow.setGravity(Gravity.CENTER_VERTICAL);
        pinchRow.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 8));
        pinchRow.addView(UuTheme.label(ctx, "按键映射下允许双指缩放画面", 13f, LiquidGlass.INK_PRIMARY, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        LiquidGlass.GlassSwitch pinchSw = new LiquidGlass.GlassSwitch(ctx);
        pinchSw.setChecked(prefs.vkPinchZoomEnabled(), false, false);
        pinchSw.setOnCheckedChangeListener((b, v) -> { prefs.setVkPinchZoomEnabled(v); syncGlobalVkSettingsToEngine(); });
        pinchRow.addView(pinchSw);
        swCard.addView(pinchRow);
        swCard.addView(LiquidGlass.hairlineDivider(ctx, 0));

        LinearLayout vibRow = new LinearLayout(ctx);
        vibRow.setGravity(Gravity.CENTER_VERTICAL);
        vibRow.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 8));
        vibRow.addView(UuTheme.label(ctx, "点击虚拟按键触觉震动反馈", 13f, LiquidGlass.INK_PRIMARY, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        LiquidGlass.GlassSwitch vibSw = new LiquidGlass.GlassSwitch(ctx);
        vibSw.setChecked(prefs.vkClickVibrate(), false, false);
        vibSw.setOnCheckedChangeListener((b, v) -> { prefs.setVkClickVibrate(v); syncGlobalVkSettingsToEngine(); });
        vibRow.addView(vibSw);
        swCard.addView(vibRow);
        col.addView(swCard, swCardLp);

        new LiquidGlass.GlassDialog(ctx, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle("按键映射全局设置")
                .setView(col)
                .setPositive("完成", null)
                .show();
    }

    private static final class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        private final java.util.function.IntConsumer onChange;
        SimpleSeekListener(java.util.function.IntConsumer onChange) { this.onChange = onChange; }
        @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            if (fromUser) onChange.accept(progress);
        }
        @Override public void onStartTrackingTouch(SeekBar seekBar) {}
        @Override public void onStopTrackingTouch(SeekBar seekBar) {}
    }

    // =========================================================================
    // Layer 7B: Interactive VK Layout Canvas Editor
    // =========================================================================
    void openCanvasEditorForActivePlan() {
        openCanvasEditorForPlan(prefs.findVkPlan(prefs.activeVkPlanId()));
    }

    private void openCanvasEditorForPlan(JSONObject sourcePlan) {
        try {
            editorDraftPlan = new JSONObject(sourcePlan.toString());
        } catch (Exception e) {
            editorDraftPlan = new JSONObject();
        }
        editorDirty = false;
        editorSelectedWidgetId = firstTopLevelWidgetId(editorDraftPlan);
        renderCanvasEditor();
    }

    private int firstTopLevelWidgetId(JSONObject plan) {
        JSONArray arr = plan != null ? plan.optJSONArray("virtual_keys") : null;
        if (arr == null) return -1;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w != null && !w.has("collection_info")) return w.optInt("id", -1);
        }
        return -1;
    }

    private int allocateNextWidgetId() {
        int maxId = 100;
        JSONArray arr = editorDraftPlan.optJSONArray("virtual_keys");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject w = arr.optJSONObject(i);
                if (w != null) maxId = Math.max(maxId, w.optInt("id", 0));
            }
        }
        return maxId + 1;
    }

    private JSONObject findDraftWidget(int id) {
        JSONArray arr = editorDraftPlan != null ? editorDraftPlan.optJSONArray("virtual_keys") : null;
        if (arr == null) return null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w != null && w.optInt("id") == id) return w;
        }
        return null;
    }

    private void confirmExitCanvasEditor() {
        if (!editorDirty) {
            closeModal();
            return;
        }
        new LiquidGlass.GlassDialog(getContext(), LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle("退出编辑？")
                .setMessage("退出将不会保留按键方案的未保存改动。")
                .setNegative("继续编辑", null)
                .setDestructive("退出", this::closeModal)
                .show();
    }

    private void renderCanvasEditor() {
        Context ctx = getContext();
        FrameLayout root = new FrameLayout(ctx);
        root.setBackgroundColor(0x55000000); // Live remote video visible beneath!

        // Free-Drag Widget Canvas
        FrameLayout stage = new FrameLayout(ctx);
        root.addView(stage, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        stage.post(() -> populateEditorStageWidgets(ctx, stage));
        stage.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            if ((r - l) != (orr - ol) || (b - t) != (ob - ot)) {
                stage.post(() -> populateEditorStageWidgets(ctx, stage));
            }
        });

        // Top Floating Action Toolbar
        HorizontalScrollView topScroll = new HorizontalScrollView(ctx);
        topScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        int tp = UuTheme.dp(ctx, 8);
        topBar.setPadding(tp, UuTheme.dp(ctx, 6), tp, UuTheme.dp(ctx, 6));
        topBar.setBackground(LiquidGlass.dockGlass(ctx, LiquidGlass.R_XL));

        JSONObject info = editorDraftPlan.optJSONObject("config_info");
        String curName = info != null ? info.optString("name", "自定义方案") : "自定义方案";
        TextView renameBtn = UuTheme.pillButton(ctx, "✎ " + curName, false, () -> {
            EditText et = LiquidGlass.styledInput(ctx, "方案名称", InputType.TYPE_CLASS_TEXT);
            et.setText(curName);
            new LiquidGlass.GlassDialog(ctx, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                    .setTitle("重命名按键方案")
                    .setView(et)
                    .setNegative("取消", null)
                    .setPositive("确定", () -> {
                        String nn = et.getText().toString().trim();
                        if (!nn.isEmpty()) {
                            try {
                                JSONObject ci = editorDraftPlan.optJSONObject("config_info");
                                if (ci == null) {
                                    ci = new JSONObject();
                                    editorDraftPlan.put("config_info", ci);
                                }
                                ci.put("name", nn);
                                editorDirty = true;
                                renderCanvasEditor();
                            } catch (Exception ignored) {
                            }
                        }
                    })
                    .show();
        });
        topBar.addView(renameBtn);

        addToolbarGapButton(ctx, topBar, "＋单个按键", false, () -> openSingleKeyPickerModal(null));
        addToolbarGapButton(ctx, topBar, "＋组合键", false, () -> openComboKeyEditorModal(null));
        addToolbarGapButton(ctx, topBar, "＋宏按键", false, () -> openMacroTimelineEditorModal(null));
        addToolbarGapButton(ctx, topBar, "＋收纳夹", false, this::promptCreateFolderKind);
        addToolbarGapButton(ctx, topBar, "清空", false, () -> new LiquidGlass.GlassDialog(ctx, LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle("清空画布？")
                .setMessage("确定清空画布上的全部按键吗？")
                .setNegative("取消", null)
                .setDestructive("清空", () -> {
                    try {
                        editorDraftPlan.put("virtual_keys", new JSONArray());
                        editorSelectedWidgetId = -1;
                        editorDirty = true;
                        renderCanvasEditor();
                    } catch (Exception ignored) {
                    }
                }).show());
        addToolbarGapButton(ctx, topBar, "取消", false, this::confirmExitCanvasEditor);
        addToolbarGapButton(ctx, topBar, "保存", true, () -> {
            JSONObject saved = prefs.upsertUserVkPlan(editorDraftPlan);
            if (saved != null) {
                prefs.setActiveVkPlanId(saved.optString("plan_id"));
                prefs.setKeymappingEnabled(true);
                reloadActivePlanIntoEngine();
                callbacks.onActivePlanApplied();
                callbacks.onToast("按键方案已保存并启用");
            }
            closeModal();
        });

        topScroll.addView(topBar);
        LayoutParams topLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        topLp.topMargin = UuTheme.dp(ctx, 8);
        root.addView(topScroll, topLp);

        // Bottom Selected Widget Attribute Inspector
        JSONObject selWidget = findDraftWidget(editorSelectedWidgetId);
        if (selWidget != null) {
            root.addView(buildBottomWidgetInspector(ctx, selWidget));
        }

        showModal(root, this::confirmExitCanvasEditor);
    }

    private void addToolbarGapButton(Context ctx, LinearLayout bar, String text, boolean primary, Runnable onClick) {
        TextView btn = UuTheme.pillButton(ctx, text, primary, onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = UuTheme.dp(ctx, 6);
        bar.addView(btn, lp);
    }

    private void populateEditorStageWidgets(Context ctx, FrameLayout stage) {
        stage.removeAllViews();
        int sw = stage.getWidth(), sh = stage.getHeight();
        if (sw <= 0 || sh <= 0) return;

        JSONArray arr = editorDraftPlan.optJSONArray("virtual_keys");
        if (arr == null) return;

        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w == null || w.has("collection_info")) continue;
            final int wid = w.optInt("id");
            boolean selected = (wid == editorSelectedWidgetId);

            JSONObject icon = w.optJSONObject("icon");
            JSONObject pos = icon != null ? icon.optJSONObject("position") : null;
            float relX = (float) (pos != null ? pos.optDouble("rel_x", 50.0) : 50.0);
            float relY = (float) (pos != null ? pos.optDouble("rel_y", 50.0) : 50.0);
            int rPx = Math.round(widgetRadiusPx(w, 1.0f));
            int boxW = ("combination_key".equals(w.optString("type")) || "collection_table".equals(w.optString("type")))
                    ? Math.round(rPx * 2.5f) : (rPx * 2);
            int boxH = rPx * 2;
            String wType = w.optString("type", "single_key");
            boolean isWheelDial = "letter_wheel".equals(wType) || "direction_swipehold".equals(wType);

            View node;
            if (isWheelDial) {
                String[] dirs = w.optString("label", "W+A+S+D").split("\\+");
                final String dU = dirs.length > 0 && !dirs[0].isEmpty() ? dirs[0] : "W";
                final String dL = dirs.length > 1 && !dirs[1].isEmpty() ? dirs[1] : "A";
                final String dD = dirs.length > 2 && !dirs[2].isEmpty() ? dirs[2] : "S";
                final String dR = dirs.length > 3 && !dirs[3].isEmpty() ? dirs[3] : "D";
                final boolean selFinal = selected;
                node = new View(ctx) {
                    private final Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
                    private final Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
                    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
                    @Override protected void onDraw(Canvas c) {
                        float cx = getWidth() / 2f, cy = getHeight() / 2f;
                        float r = Math.min(cx, cy) - UuTheme.dpF(ctx, 2);
                        fp.setStyle(Paint.Style.FILL);
                        fp.setColor(selFinal ? UuTheme.VK_LOCKED_FILL : 0x77141822);
                        c.drawCircle(cx, cy, r, fp);
                        sp.setStyle(Paint.Style.STROKE);
                        sp.setStrokeWidth(UuTheme.dpF(ctx, selFinal ? 2.2f : 1.3f));
                        sp.setColor(selFinal ? UuTheme.SELECTED_BORDER_BLUE : 0xAAFFFFFF);
                        c.drawCircle(cx, cy, r, sp);
                        fp.setColor(0x55FFFFFF);
                        c.drawCircle(cx, cy, r * 0.24f, fp);
                        tp.setColor(Color.WHITE);
                        tp.setTextAlign(Paint.Align.CENTER);
                        tp.setTypeface(Typeface.DEFAULT_BOLD);
                        tp.setTextSize(Math.max(UuTheme.dpF(ctx, 11), r * 0.26f));
                        float off = r * 0.65f;
                        float baseShift = (tp.descent() + tp.ascent()) / 2f;
                        c.drawText(dU, cx, cy - off - baseShift, tp);
                        c.drawText(dD, cx, cy + off - baseShift, tp);
                        c.drawText(dL, cx - off, cy - baseShift, tp);
                        c.drawText(dR, cx + off, cy - baseShift, tp);
                    }
                };
            } else {
                TextView tvNode = UuTheme.label(ctx, shortDisplayForWidget(w), 11.5f, Color.WHITE, true);
                tvNode.setGravity(Gravity.CENTER);
                tvNode.setBackground(UuTheme.roundRect(
                        selected ? UuTheme.VK_LOCKED_FILL : 0x88181A22,
                        boxH / 2f,
                        Math.max(2, UuTheme.dp(ctx, selected ? 2.2f : 1.2f)),
                        selected ? UuTheme.SELECTED_BORDER_BLUE : 0xAAFFFFFF));
                node = tvNode;
            }

            LayoutParams lp = new LayoutParams(boxW, boxH, Gravity.TOP | Gravity.LEFT);
            stage.addView(node, lp);
            node.setTranslationX(relX / 100f * sw - boxW / 2f);
            node.setTranslationY(relY / 100f * sh - boxH / 2f);

            node.setOnTouchListener(new OnTouchListener() {
                float downRawX, downRawY, startTx, startTy;
                boolean dragged;
                @SuppressLint("ClickableViewAccessibility")
                @Override
                public boolean onTouch(View v, MotionEvent ev) {
                    switch (ev.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN -> {
                            downRawX = ev.getRawX();
                            downRawY = ev.getRawY();
                            startTx = v.getTranslationX();
                            startTy = v.getTranslationY();
                            dragged = false;
                            if (editorSelectedWidgetId != wid) {
                                editorSelectedWidgetId = wid;
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_MOVE -> {
                            float dx = ev.getRawX() - downRawX;
                            float dy = ev.getRawY() - downRawY;
                            if (!dragged && Math.hypot(dx, dy) > UuTheme.dpF(ctx, 4)) {
                                dragged = true;
                            }
                            if (dragged) {
                                float ntx = Math.max(0, Math.min(sw - boxW, startTx + dx));
                                float nty = Math.max(0, Math.min(sh - boxH, startTy + dy));
                                v.setTranslationX(ntx);
                                v.setTranslationY(nty);
                                float newRelX = Math.max(2f, Math.min(98f, ((ntx + boxW / 2f) / sw) * 100f));
                                float newRelY = Math.max(2f, Math.min(98f, ((nty + boxH / 2f) / sh) * 100f));
                                updateWidgetPositionInDraft(w, newRelX, newRelY);
                                editorDirty = true;
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP -> {
                            post(UuVkOverlayAndEditors.this::renderCanvasEditor);
                            return true;
                        }
                    }
                    return false;
                }
            });
        }
    }

    private void updateWidgetPositionInDraft(JSONObject w, float relX, float relY) {
        try {
            JSONObject icon = w.optJSONObject("icon");
            if (icon == null) {
                icon = new JSONObject();
                w.put("icon", icon);
            }
            JSONObject pos = icon.optJSONObject("position");
            if (pos == null) {
                pos = new JSONObject();
                pos.put("layout", "global");
                icon.put("position", pos);
            }
            pos.put("rel_x", relX);
            pos.put("rel_y", relY);
        } catch (Exception ignored) {
        }
    }

    private View buildBottomWidgetInspector(Context ctx, JSONObject w) {
        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int p = UuTheme.dp(ctx, 10);
        bar.setPadding(p, UuTheme.dp(ctx, 7), p, UuTheme.dp(ctx, 7));
        bar.setBackground(LiquidGlass.dockGlass(ctx, LiquidGlass.R_XL));

        String type = w.optString("type", "single_key");
        JSONObject icon = w.optJSONObject("icon");
        int rate = icon != null ? icon.optInt("rate", 5) : 5;
        int alpha = icon != null ? icon.optInt("alpha", 100) : 100;

        bar.addView(UuTheme.label(ctx, "当前: " + shortDisplayForWidget(w) + "  ", 12.5f, UuTheme.SELECTED_BORDER_BLUE, true));

        // Size Rate 1..20 Stepper
        addToolbarGapButton(ctx, bar, "尺寸 -", false, () -> {
            setWidgetIconInt(w, "rate", Math.max(1, rate - 1));
            renderCanvasEditor();
        });
        TextView rateTv = UuTheme.label(ctx, " " + rate + " ", 12.5f, Color.WHITE, true);
        bar.addView(rateTv);
        addToolbarGapButton(ctx, bar, "尺寸 +", false, () -> {
            setWidgetIconInt(w, "rate", Math.min(20, rate + 1));
            renderCanvasEditor();
        });

        // Opacity 20..100 Stepper
        addToolbarGapButton(ctx, bar, "透明度 " + alpha + "%", false, () -> {
            int next = alpha <= 30 ? 100 : (alpha - 20);
            setWidgetIconInt(w, "alpha", next);
            renderCanvasEditor();
        });

        // Hold / Movable / Tap-to-Lock mode toggle for normal single_key
        String label = w.optString("label", "");
        boolean isFunc = "visibility_switch".equals(label) || "keyboard_switch".equals(label)
                || "right_mouse_mode".equals(label) || "quick_zoom".equals(label);
        if ("single_key".equals(type) && !isFunc) {
            JSONObject ex = w.optJSONObject("extra");
            boolean movable = ex != null && ex.optBoolean("press_can_be_dragged", false);
            boolean tapLock = ex != null && ex.optBoolean("press_and_lock", false);
            String modeName = movable ? "模式:拖动视角" : (tapLock ? "模式:点击锁定" : "模式:常规长按");
            addToolbarGapButton(ctx, bar, modeName, false, () -> {
                try {
                    JSONObject extra = w.optJSONObject("extra");
                    if (extra == null) {
                        extra = new JSONObject();
                        w.put("extra", extra);
                    }
                    if (!movable && !tapLock) {
                        extra.put("press_can_be_dragged", true);
                        extra.put("press_and_lock", false);
                    } else if (movable) {
                        extra.put("press_can_be_dragged", false);
                        extra.put("press_and_lock", true);
                    } else {
                        extra.put("press_can_be_dragged", false);
                        extra.put("press_and_lock", false);
                    }
                    editorDirty = true;
                    renderCanvasEditor();
                } catch (Exception ignored) {
                }
            });
        }

        // Edit Content Button
        addToolbarGapButton(ctx, bar, "编辑内容", true, () -> {
            switch (type) {
                case "combination_key" -> openComboKeyEditorModal(w);
                case "macro_key" -> openMacroTimelineEditorModal(w);
                case "collection_round" -> openFolderEditorModal(true, w);
                case "collection_table" -> openFolderEditorModal(false, w);
                default -> openSingleKeyPickerModal(w);
            }
        });

        // Delete Button
        TextView delBtn = UuTheme.label(ctx, "删除", 12.5f, Color.WHITE, true);
        delBtn.setPadding(UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 7), UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 7));
        delBtn.setBackground(UuTheme.rippleRoundRect(ctx, UuTheme.DANGER_RED, 8, 0, 0));
        delBtn.setOnClickListener(v -> deleteDraftWidget(w.optInt("id")));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.leftMargin = UuTheme.dp(ctx, 8);
        bar.addView(delBtn, dLp);

        scroll.addView(bar);
        LayoutParams bLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bLp.bottomMargin = UuTheme.dp(ctx, 10);
        scroll.setLayoutParams(bLp);
        return scroll;
    }

    private void setWidgetIconInt(JSONObject w, String field, int val) {
        try {
            JSONObject icon = w.optJSONObject("icon");
            if (icon == null) {
                icon = new JSONObject();
                w.put("icon", icon);
            }
            icon.put(field, val);
            editorDirty = true;
        } catch (Exception ignored) {
        }
    }

    private void deleteDraftWidget(int targetId) {
        JSONArray arr = editorDraftPlan.optJSONArray("virtual_keys");
        if (arr == null) return;
        JSONArray next = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            if (item.optInt("id") == targetId) continue;
            JSONObject ci = item.optJSONObject("collection_info");
            // If deleting a folder, unbind its children back to canvas rather than losing them
            if (ci != null && ci.optInt("owner_id", -1) == targetId) {
                item.remove("collection_info");
            }
            next.put(item);
        }
        try {
            editorDraftPlan.put("virtual_keys", next);
            editorDirty = true;
            editorSelectedWidgetId = firstTopLevelWidgetId(editorDraftPlan);
            renderCanvasEditor();
        } catch (Exception ignored) {
        }
    }

    private JSONObject createDefaultWidgetObject(String type, String label, String displayName, String desc) {
        try {
            int id = allocateNextWidgetId();
            JSONObject w = new JSONObject();
            w.put("id", id);
            w.put("type", type);
            w.put("label", label);
            w.put("display_name", displayName);
            w.put("description", desc);

            JSONObject icon = new JSONObject();
            icon.put("visibility", true);
            icon.put("radius", 18.0);
            icon.put("rate", 5);
            icon.put("alpha", 90);
            JSONObject pos = new JSONObject();
            pos.put("layout", "global");
            pos.put("rel_x", 50.0);
            pos.put("rel_y", 50.0);
            icon.put("position", pos);
            w.put("icon", icon);

            JSONObject extra = new JSONObject();
            extra.put("round_part", 4);
            extra.put("zoom_factor", 2.0);
            extra.put("deadzone_percent", 0.12);
            extra.put("sensitivity", 50);
            w.put("extra", extra);
            return w;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void upsertWidgetInDraft(JSONObject widget) {
        try {
            JSONArray arr = editorDraftPlan.optJSONArray("virtual_keys");
            if (arr == null) {
                arr = new JSONArray();
                editorDraftPlan.put("virtual_keys", arr);
            }
            int wid = widget.optInt("id");
            boolean replaced = false;
            JSONArray updated = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject cur = arr.optJSONObject(i);
                if (cur != null && cur.optInt("id") == wid) {
                    updated.put(widget);
                    replaced = true;
                } else if (cur != null) {
                    updated.put(cur);
                }
            }
            if (!replaced) updated.put(widget);
            editorDraftPlan.put("virtual_keys", updated);
            editorSelectedWidgetId = wid;
            editorDirty = true;
        } catch (Exception ignored) {
        }
    }

    // =========================================================================
    // Layer 7C: Single-Key 3-Category Picker (#FF28282F)
    // =========================================================================
    private void openSingleKeyPickerModal(JSONObject editingWidget) {
        final int[] catIdx = {0};
        Runnable renderPicker = new Runnable() {
            @Override
            public void run() {
                Context ctx = getContext();
                LinearLayout page = new LinearLayout(ctx);
                page.setOrientation(LinearLayout.VERTICAL);
                page.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));
                int pad = UuTheme.dp(ctx, 14);
                page.setPadding(pad, UuTheme.dp(ctx, 10), pad, UuTheme.dp(ctx, 10));

                LinearLayout top = new LinearLayout(ctx);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                top.addView(UuTheme.pillButton(ctx, "返回画布", false, UuVkOverlayAndEditors.this::renderCanvasEditor));

                TextView title = UuTheme.label(ctx, "选择虚拟控件类型", 16, Color.WHITE, true);
                title.setGravity(Gravity.CENTER);
                top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                String[] cats = {"键盘按键", "鼠标与滚轮", "功能与轮盘"};
                for (int c = 0; c < 3; c++) {
                    final int ci = c;
                    TextView tab = UuTheme.pillButton(ctx, cats[c], catIdx[0] == c, () -> {
                        catIdx[0] = ci;
                        run();
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.leftMargin = UuTheme.dp(ctx, 6);
                    top.addView(tab, lp);
                }
                page.addView(top);

                ScrollView scroll = new ScrollView(ctx);
                GridLayout grid = new GridLayout(ctx);
                grid.setColumnCount(catIdx[0] == 0 ? 8 : 3);
                grid.setPadding(0, UuTheme.dp(ctx, 12), 0, UuTheme.dp(ctx, 12));

                record Spec(String type, String label, String disp, String extraField, Object extraVal) {}
                List<Spec> specs = new ArrayList<>();
                if (catIdx[0] == 0) {
                    String[] keys = {
                            "Esc", "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12",
                            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "Backspace",
                            "Tab", "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "[", "]", "\\",
                            "Caps Lock", "A", "S", "D", "F", "G", "H", "J", "K", "L", ";", "'", "Enter",
                            "Shift", "Z", "X", "C", "V", "B", "N", "M", ",", ".", "/",
                            "Ctrl", "Win", "Alt", "Space", "Up", "Down", "Left", "Right",
                            "Insert", "Delete", "Home", "End", "PageUp", "PageDown"
                    };
                    for (String k : keys) specs.add(new Spec("single_key", k, k, null, null));
                } else if (catIdx[0] == 1) {
                    // Strictly compatible with unmodified official CrossDesk host (no mouse side buttons)
                    specs.add(new Spec("single_key", "MOUSE_PRIMARY", "鼠标左键", null, null));
                    specs.add(new Spec("single_key", "MOUSE_SECONDARY", "鼠标右键", null, null));
                    specs.add(new Spec("single_key", "MOUSE_TERTIARY", "鼠标中键", null, null));
                    specs.add(new Spec("directional_mouse_scroll", "SCROLL_2WAY", "双向滑动滚轮", null, null));
                    specs.add(new Spec("oneway_mouse_scroll", "SCROLL_UP", "单向连续上滚", "direction", "up"));
                    specs.add(new Spec("oneway_mouse_scroll", "SCROLL_DOWN", "单向连续下滚", "direction", "down"));
                } else {
                    specs.add(new Spec("letter_wheel", "W+A+S+D", "八向 WASD 移动轮盘", null, null));
                    specs.add(new Spec("direction_swipehold", "Up+Left+Down+Right", "八向方向键轮盘", null, null));
                    specs.add(new Spec("letter_wheel", "W+A+S+D", "左下角动态摇杆 (WASD)", "bind_quadrant", 3));
                    specs.add(new Spec("single_key", "visibility_switch", "全局按键显隐开关", null, null));
                    specs.add(new Spec("single_key", "keyboard_switch", "呼出/收起软键盘", null, null));
                    specs.add(new Spec("single_key", "right_mouse_mode", "右键视角拖拽开关", null, null));
                    specs.add(new Spec("single_key", "quick_zoom", "画面快捷 2x 放大", null, null));
                }

                for (Spec sp : specs) {
                    TextView cap = UuTheme.label(ctx, sp.disp(), 12.5f, Color.WHITE, true);
                    cap.setGravity(Gravity.CENTER);
                    cap.setPadding(UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 10));
                    cap.setBackground(UuTheme.rippleRoundRect(ctx, UuTheme.KEYCAP_BG, 8, 0, 0));
                    cap.setOnClickListener(v -> {
                        try {
                            JSONObject target = editingWidget != null
                                    ? editingWidget
                                    : createDefaultWidgetObject(sp.type(), sp.label(), sp.disp(), "");
                            target.put("type", sp.type());
                            target.put("label", sp.label());
                            target.put("display_name", sp.disp());
                            if (sp.extraField() != null) {
                                JSONObject ex = target.optJSONObject("extra");
                                if (ex == null) {
                                    ex = new JSONObject();
                                    target.put("extra", ex);
                                }
                                ex.put(sp.extraField(), sp.extraVal());
                            }
                            upsertWidgetInDraft(target);
                            renderCanvasEditor();
                        } catch (Exception ignored) {
                        }
                    });
                    GridLayout.LayoutParams gLp = new GridLayout.LayoutParams(
                            GridLayout.spec(GridLayout.UNDEFINED, 1f),
                            GridLayout.spec(GridLayout.UNDEFINED, 1f));
                    gLp.width = 0;
                    gLp.height = UuTheme.dp(ctx, 44);
                    int m = UuTheme.dp(ctx, 3);
                    gLp.setMargins(m, m, m, m);
                    grid.addView(cap, gLp);
                }

                scroll.addView(grid);
                page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                showModal(page, UuVkOverlayAndEditors.this::renderCanvasEditor);
            }
        };
        renderPicker.run();
    }

    // =========================================================================
    // Layer 7D: Combination Key (2..4 Keys) Editor Modal (#FF28282F)
    // =========================================================================
    private void openComboKeyEditorModal(JSONObject editingWidget) {
        final List<String> chosen = new ArrayList<>();
        final String[] titleHolder = {""};
        if (editingWidget != null) {
            String lbl = editingWidget.optString("label", "");
            for (String p : lbl.split("\\+")) {
                if (!p.isEmpty() && chosen.size() < 4) chosen.add(p);
            }
            titleHolder[0] = editingWidget.optString("description", "");
        }

        Runnable render = new Runnable() {
            @Override
            public void run() {
                Context ctx = getContext();
                LinearLayout page = new LinearLayout(ctx);
                page.setOrientation(LinearLayout.VERTICAL);
                page.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));
                int pad = UuTheme.dp(ctx, 14);
                page.setPadding(pad, UuTheme.dp(ctx, 10), pad, UuTheme.dp(ctx, 10));

                LinearLayout top = new LinearLayout(ctx);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                top.addView(UuTheme.pillButton(ctx, "取消", false, UuVkOverlayAndEditors.this::renderCanvasEditor));

                TextView title = UuTheme.label(ctx, "组合键编辑 (选择 2–4 个按键)", 15, Color.WHITE, true);
                title.setGravity(Gravity.CENTER);
                top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                top.addView(UuTheme.pillButton(ctx, "保存组合键", true, () -> {
                    if (chosen.size() < 2) {
                        callbacks.onToast("组合键至少需要选择 2 个按键");
                        return;
                    }
                    String joined = String.join("+", chosen);
                    String desc = titleHolder[0].trim().isEmpty() ? joined : titleHolder[0].trim();
                    try {
                        JSONObject target = editingWidget != null
                                ? editingWidget
                                : createDefaultWidgetObject("combination_key", joined, desc, desc);
                        target.put("type", "combination_key");
                        target.put("label", joined);
                        target.put("display_name", desc);
                        target.put("description", desc);
                        upsertWidgetInDraft(target);
                        renderCanvasEditor();
                    } catch (Exception ignored) {
                    }
                }));
                page.addView(top);

                // Preview + Name Row
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 8));

                TextView preview = UuTheme.label(ctx,
                        chosen.isEmpty() ? "未选择按键" : ("已选: " + String.join(" + ", chosen)),
                        13, Color.WHITE, true);
                preview.setPadding(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 8));
                preview.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_BG, UuTheme.dpF(ctx, 8), 0, 0));
                row.addView(preview, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                EditText nameEt = new EditText(ctx);
                nameEt.setHint("按键显示名（选填）");
                nameEt.setHintTextColor(UuTheme.TEXT_MUTED_DARK);
                nameEt.setTextColor(Color.WHITE);
                nameEt.setTextSize(13f);
                nameEt.setSingleLine(true);
                nameEt.setText(titleHolder[0]);
                nameEt.setPadding(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 8), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 8));
                nameEt.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_BG, UuTheme.dpF(ctx, 8), 0, 0));
                nameEt.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
                    @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
                    @Override public void afterTextChanged(Editable s) { titleHolder[0] = s.toString(); }
                });
                LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f);
                nLp.leftMargin = UuTheme.dp(ctx, 8);
                row.addView(nameEt, nLp);
                page.addView(row);

                // Key grid (includes PC keys + Mouse Left/Right/Middle!)
                ScrollView scroll = new ScrollView(ctx);
                GridLayout grid = new GridLayout(ctx);
                grid.setColumnCount(8);
                String[] candidates = {
                        "Ctrl", "Shift", "Alt", "Win", "MOUSE_PRIMARY", "MOUSE_SECONDARY", "MOUSE_TERTIARY", "Space",
                        "Tab", "Esc", "Enter", "Backspace", "Up", "Down", "Left", "Right",
                        "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "[", "]", "\\", ";",
                        "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12", "Insert", "Delete", "Home", "End",
                        "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "A", "S", "D", "F", "G", "H",
                        "J", "K", "L", "Z", "X", "C", "V", "B", "N", "M", "'", ",", ".", "/"
                };
                for (String key : candidates) {
                    boolean sel = chosen.contains(key);
                    String disp = switch (key) {
                        case "MOUSE_PRIMARY" -> "鼠标左键";
                        case "MOUSE_SECONDARY" -> "鼠标右键";
                        case "MOUSE_TERTIARY" -> "鼠标中键";
                        default -> key;
                    };
                    TextView cap = UuTheme.label(ctx, disp, 11.5f, Color.WHITE, sel);
                    cap.setGravity(Gravity.CENTER);
                    cap.setBackground(UuTheme.roundRect(sel ? UuTheme.BRAND_BLUE : UuTheme.KEYCAP_BG, UuTheme.dpF(ctx, 6), 0, 0));
                    cap.setOnClickListener(v -> {
                        if (sel) chosen.remove(key);
                        else if (chosen.size() >= 4) callbacks.onToast("组合键最多支持 4 个按键");
                        else chosen.add(key);
                        run();
                    });
                    GridLayout.LayoutParams gLp = new GridLayout.LayoutParams(
                            GridLayout.spec(GridLayout.UNDEFINED, 1f),
                            GridLayout.spec(GridLayout.UNDEFINED, 1f));
                    gLp.width = 0;
                    gLp.height = UuTheme.dp(ctx, 38);
                    int m = UuTheme.dp(ctx, 2);
                    gLp.setMargins(m, m, m, m);
                    grid.addView(cap, gLp);
                }
                scroll.addView(grid);
                page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                showModal(page, UuVkOverlayAndEditors.this::renderCanvasEditor);
            }
        };
        render.run();
    }

    // =========================================================================
    // Layer 7E: Macro Timeline Editor (#FF28282F, C++ MacroEditorDraft Backed)
    // =========================================================================
    private void openMacroTimelineEditorModal(JSONObject editingWidget) {
        final String[] macroTitle = {editingWidget != null ? editingWidget.optString("description", "宏连招") : "宏连招"};
        try {
            JSONObject loadCmd = new JSONObject().put("op", "load");
            if (editingWidget != null && editingWidget.has("macro_sequence")) {
                loadCmd.put("sequence", editingWidget.optJSONArray("macro_sequence"));
            } else {
                loadCmd.put("sequence", new JSONArray());
            }
            engine.macroDraftCommand(loadCmd);
        } catch (Exception ignored) {
        }
        renderMacroEditorState(editingWidget, macroTitle, null);
    }

    private void renderMacroEditorState(JSONObject editingWidget, String[] macroTitle, JSONObject stateOverride) {
        Context ctx = getContext();
        JSONObject state = stateOverride;
        if (state == null) {
            try {
                state = engine.macroDraftCommand(new JSONObject().put("op", "noop"));
            } catch (Exception e) {
                state = new JSONObject();
            }
        }
        final JSONObject curState = state;
        String toast = curState.optString("toast", "");
        if (!toast.isEmpty()) callbacks.onToast(toast);

        LinearLayout page = new LinearLayout(ctx);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));
        int pad = UuTheme.dp(ctx, 14);
        page.setPadding(pad, UuTheme.dp(ctx, 10), pad, UuTheme.dp(ctx, 10));

        // Header: 取消 | Title Input | 清空 | 保存
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(UuTheme.pillButton(ctx, "取消", false, this::renderCanvasEditor));

        EditText titleEt = new EditText(ctx);
        titleEt.setText(macroTitle[0]);
        titleEt.setHint("宏名称");
        titleEt.setTextColor(Color.WHITE);
        titleEt.setHintTextColor(UuTheme.TEXT_MUTED_DARK);
        titleEt.setTextSize(14f);
        titleEt.setSingleLine(true);
        titleEt.setPadding(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 6));
        titleEt.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_BG, UuTheme.dpF(ctx, 7), 0, 0));
        titleEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { macroTitle[0] = s.toString(); }
        });
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.setMargins(UuTheme.dp(ctx, 10), 0, UuTheme.dp(ctx, 10), 0);
        top.addView(titleEt, tLp);

        top.addView(UuTheme.pillButton(ctx, "清空", false, () -> new LiquidGlass.GlassDialog(ctx, LiquidGlass.AuroraPreset.WARNING_AMBER)
                .setTitle("清空宏步骤？")
                .setMessage("确定清空全部宏步骤吗？")
                .setNegative("取消", null)
                .setDestructive("清空", () -> {
                    try {
                        JSONObject next = engine.macroDraftCommand(new JSONObject().put("op", "clear"));
                        renderMacroEditorState(editingWidget, macroTitle, next);
                    } catch (Exception ignored) {
                    }
                }).show()));

        boolean canSave = curState.optBoolean("canSave", false);
        TextView saveBtn = UuTheme.pillButton(ctx, "保存宏", canSave, () -> {
            if (!canSave) {
                callbacks.onToast("请先编辑当前按键");
                return;
            }
            try {
                String nm = macroTitle[0].trim().isEmpty() ? "宏" : macroTitle[0].trim();
                JSONObject target = editingWidget != null
                        ? editingWidget
                        : createDefaultWidgetObject("macro_key", "MACRO", nm, nm);
                target.put("type", "macro_key");
                target.put("display_name", nm);
                target.put("description", nm);
                target.put("macro_sequence", curState.optJSONArray("exported"));
                upsertWidgetInDraft(target);
                renderCanvasEditor();
            } catch (Exception ignored) {
            }
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.leftMargin = UuTheme.dp(ctx, 6);
        top.addView(saveBtn, sLp);
        page.addView(top);

        // Horizontal Timeline Strip (Key steps + inline 0..99999 Delay inputs + "+ 添加下一步")
        HorizontalScrollView timelineScroll = new HorizontalScrollView(ctx);
        timelineScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = new LinearLayout(ctx);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(0, UuTheme.dp(ctx, 10), 0, UuTheme.dp(ctx, 10));

        JSONArray steps = curState.optJSONArray("steps");
        int selIdx = curState.optInt("selectedIndex", 0);
        String selectedAction = "click";

        if (steps != null) {
            for (int i = 0; i < steps.length(); i++) {
                final int stepIndex = i;
                JSONObject st = steps.optJSONObject(i);
                if (st == null) continue;
                String act = st.optString("action", "click");
                if ("delay".equals(act)) {
                    // Inline C++ MacroDelayInputValidator EditText (0..99999 ms, 6th digit rejected!)
                    LinearLayout delayBox = new LinearLayout(ctx);
                    delayBox.setOrientation(LinearLayout.HORIZONTAL);
                    delayBox.setGravity(Gravity.CENTER_VERTICAL);
                    delayBox.setPadding(UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 4), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 4));
                    delayBox.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_BG, UuTheme.dpF(ctx, 6), 0, 0));

                    EditText delayEt = new EditText(ctx);
                    delayEt.setInputType(InputType.TYPE_CLASS_NUMBER);
                    delayEt.setText(String.valueOf(st.optInt("delayMs", 300)));
                    delayEt.setTextColor(UuTheme.SELECTED_BORDER_BLUE);
                    delayEt.setTextSize(12f);
                    delayEt.setBackground(null);
                    delayEt.setMinWidth(UuTheme.dp(ctx, 38));
                    delayEt.setGravity(Gravity.CENTER);

                    final boolean[] selfEdit = {false};
                    delayEt.addTextChangedListener(new TextWatcher() {
                        @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                        @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                        @Override public void afterTextChanged(Editable s) {
                            if (selfEdit[0]) return;
                            try {
                                JSONObject resp = engine.macroDraftCommand(new JSONObject()
                                        .put("op", "edit_delay")
                                        .put("index", stepIndex)
                                        .put("text", s.toString())
                                        .put("blur", false));
                                String accepted = resp.optString("delayText", s.toString());
                                if (!accepted.equals(s.toString())) {
                                    selfEdit[0] = true;
                                    delayEt.setText(accepted);
                                    delayEt.setSelection(accepted.length());
                                    selfEdit[0] = false;
                                }
                            } catch (Exception ignored) {
                            }
                        }
                    });
                    delayEt.setOnFocusChangeListener((v, hasFocus) -> {
                        if (!hasFocus) {
                            try {
                                JSONObject resp = engine.macroDraftCommand(new JSONObject()
                                        .put("op", "edit_delay")
                                        .put("index", stepIndex)
                                        .put("text", delayEt.getText().toString())
                                        .put("blur", true));
                                String norm = resp.optString("delayText", "0");
                                selfEdit[0] = true;
                                delayEt.setText(norm);
                                selfEdit[0] = false;
                            } catch (Exception ignored) {
                            }
                        }
                    });
                    delayBox.addView(delayEt);
                    delayBox.addView(UuTheme.label(ctx, "ms", 10.5f, UuTheme.TEXT_SECONDARY_DARK, false));
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    dLp.setMargins(UuTheme.dp(ctx, 4), 0, UuTheme.dp(ctx, 4), 0);
                    strip.addView(delayBox, dLp);
                } else {
                    boolean isSel = (stepIndex == selIdx);
                    if (isSel) selectedAction = act;
                    boolean placeholder = st.optBoolean("placeholder", false);
                    String disp = placeholder ? "待选按键" : st.optString("displayName", st.optString("key"));
                    String actTag = "press".equals(act) ? "按下" : ("release".equals(act) ? "抬起" : "点击");

                    FrameLayout cardWrap = new FrameLayout(ctx);
                    LinearLayout stepCard = new LinearLayout(ctx);
                    stepCard.setOrientation(LinearLayout.VERTICAL);
                    stepCard.setGravity(Gravity.CENTER);
                    stepCard.setPadding(UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 6), UuTheme.dp(ctx, 12), UuTheme.dp(ctx, 6));
                    stepCard.setBackground(placeholder
                            ? UuTheme.dashedRoundRect(ctx, 0x223A7BFC, 8, isSel ? UuTheme.SELECTED_BORDER_BLUE : UuTheme.DIVIDER_DARK)
                            : UuTheme.roundRect(isSel ? UuTheme.BRAND_BLUE : UuTheme.KEYCAP_BG, UuTheme.dpF(ctx, 8),
                                    isSel ? Math.max(1, UuTheme.dp(ctx, 1.5f)) : 0, UuTheme.SELECTED_BORDER_BLUE));
                    stepCard.addView(UuTheme.label(ctx, disp, 12.5f, Color.WHITE, true));
                    stepCard.addView(UuTheme.label(ctx, actTag, 10f, UuTheme.TEXT_SECONDARY_DARK, false));
                    stepCard.setOnClickListener(v -> {
                        try {
                            JSONObject next = engine.macroDraftCommand(new JSONObject().put("op", "select").put("index", stepIndex));
                            renderMacroEditorState(editingWidget, macroTitle, next);
                        } catch (Exception ignored) {
                        }
                    });
                    cardWrap.addView(stepCard, new LayoutParams(UuTheme.dp(ctx, 74), UuTheme.dp(ctx, 48)));

                    if (steps.length() > 1) {
                        TextView del = UuTheme.label(ctx, "×", 11, Color.WHITE, true);
                        del.setGravity(Gravity.CENTER);
                        del.setBackground(UuTheme.circle(UuTheme.DANGER_RED, 0, 0));
                        int bs = UuTheme.dp(ctx, 16);
                        LayoutParams bLp = new LayoutParams(bs, bs, Gravity.TOP | Gravity.RIGHT);
                        del.setOnClickListener(v -> {
                            try {
                                JSONObject next = engine.macroDraftCommand(new JSONObject().put("op", "delete").put("index", stepIndex));
                                renderMacroEditorState(editingWidget, macroTitle, next);
                            } catch (Exception ignored) {
                            }
                        });
                        cardWrap.addView(del, bLp);
                    }
                    strip.addView(cardWrap);
                }
            }
        }

        // Trailing "+ 添加下一步"
        TextView addNext = UuTheme.pillButton(ctx, "＋ 下一步", false, () -> {
            try {
                JSONObject next = engine.macroDraftCommand(new JSONObject().put("op", "add_next"));
                renderMacroEditorState(editingWidget, macroTitle, next);
            } catch (Exception ignored) {
            }
        });
        LinearLayout.LayoutParams anLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        anLp.leftMargin = UuTheme.dp(ctx, 8);
        strip.addView(addNext, anLp);

        timelineScroll.addView(strip);
        page.addView(timelineScroll);

        // Step Action Mode Selector (点击 | 按下 | 抬起)
        LinearLayout actBar = new LinearLayout(ctx);
        actBar.setOrientation(LinearLayout.HORIZONTAL);
        actBar.setGravity(Gravity.CENTER_VERTICAL);
        actBar.setPadding(0, 0, 0, UuTheme.dp(ctx, 6));
        actBar.addView(UuTheme.label(ctx, "当前步骤触发动作：", 12, UuTheme.TEXT_SECONDARY_DARK, false));
        String[][] actModes = {{"click", "点击(按下并抬起)"}, {"press", "仅按下"}, {"release", "仅抬起"}};
        for (String[] am : actModes) {
            boolean sel = am[0].equals(selectedAction);
            TextView pill = UuTheme.pillButton(ctx, am[1], sel, () -> {
                try {
                    JSONObject next = engine.macroDraftCommand(new JSONObject().put("op", "set_action").put("action", am[0]));
                    renderMacroEditorState(editingWidget, macroTitle, next);
                } catch (Exception ignored) {
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = UuTheme.dp(ctx, 6);
            actBar.addView(pill, lp);
        }
        page.addView(actBar);

        // Key Picker Grid for Assigning Key to Selected Step
        ScrollView keyScroll = new ScrollView(ctx);
        GridLayout grid = new GridLayout(ctx);
        grid.setColumnCount(8);
        String[] macroKeys = {
                "MOUSE_PRIMARY", "MOUSE_SECONDARY", "MOUSE_TERTIARY", "Space", "Enter", "Esc", "Tab", "Backspace",
                "Ctrl", "Shift", "Alt", "Win", "Up", "Down", "Left", "Right",
                "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "[", "]", "\\", ";",
                "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12", "Insert", "Delete", "Home", "End",
                "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "A", "S", "D", "F", "G", "H",
                "J", "K", "L", "Z", "X", "C", "V", "B", "N", "M", "'", ",", ".", "/"
        };
        for (String mk : macroKeys) {
            String disp = switch (mk) {
                case "MOUSE_PRIMARY" -> "左键";
                case "MOUSE_SECONDARY" -> "右键";
                case "MOUSE_TERTIARY" -> "中键";
                default -> mk;
            };
            TextView cap = UuTheme.label(ctx, disp, 11.5f, Color.WHITE, true);
            cap.setGravity(Gravity.CENTER);
            cap.setBackground(UuTheme.rippleRoundRect(ctx, UuTheme.KEYCAP_BG, 6, 0, 0));
            cap.setOnClickListener(v -> {
                try {
                    JSONObject next = engine.macroDraftCommand(new JSONObject()
                            .put("op", "assign_key")
                            .put("key", mk)
                            .put("displayName", disp));
                    renderMacroEditorState(editingWidget, macroTitle, next);
                } catch (Exception ignored) {
                }
            });
            GridLayout.LayoutParams gLp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED, 1f),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            gLp.width = 0;
            gLp.height = UuTheme.dp(ctx, 36);
            int m = UuTheme.dp(ctx, 2);
            gLp.setMargins(m, m, m, m);
            grid.addView(cap, gLp);
        }
        keyScroll.addView(grid);
        page.addView(keyScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        showModal(page, this::renderCanvasEditor);
    }

    // =========================================================================
    // Layer 7F: 2-Stage Wheel (2..6) & Table (2..10) Folder Editor (#FF28282F)
    // =========================================================================
    private void promptCreateFolderKind() {
        new LiquidGlass.GlassDialog(getContext(), LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle("新建按键收纳夹")
                .setItems(new String[]{"轮盘收纳夹 (2–6 个扇区栏位)", "表格收纳夹 (2–10 个双列栏位)"}, (d, which) -> {
                    d.dismiss();
                    openFolderEditorModal(which == 0, null);
                })
                .setNegative("取消", null)
                .show();
    }

    private List<JSONObject> collectFolderCandidateWidgets(int editingFolderId) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = editorDraftPlan.optJSONArray("virtual_keys");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w == null) continue;
            String t = w.optString("type");
            if ("collection_round".equals(t) || "collection_table".equals(t)
                    || "direction_swipehold".equals(t) || "letter_wheel".equals(t)) {
                continue;
            }
            String lbl = w.optString("label");
            if ("visibility_switch".equals(lbl)) continue;
            JSONObject ci = w.optJSONObject("collection_info");
            if (ci == null || ci.optInt("owner_id", -1) == editingFolderId) {
                out.add(w);
            }
        }
        return out;
    }

    private void openFolderEditorModal(boolean isWheel, JSONObject editingFolder) {
        String kind = isWheel ? "wheel" : "table";
        final String[] folderTitle = {editingFolder != null
                ? editingFolder.optString("description", isWheel ? "轮盘夹" : "表格夹")
                : (isWheel ? "轮盘夹" : "表格夹")};
        int folderId = editingFolder != null ? editingFolder.optInt("id", -1) : -1;

        try {
            engine.folderDraftCommand(new JSONObject().put("kind", kind).put("op", "reset"));
            if (editingFolder != null) {
                JSONObject ex = editingFolder.optJSONObject("extra");
                int slotsN = ex != null ? ex.optInt("round_part", 4) : 4;
                Map<Integer, JSONObject> existingBySlot = new HashMap<>();
                for (JSONObject c : collectFolderCandidateWidgets(folderId)) {
                    JSONObject ci = c.optJSONObject("collection_info");
                    if (ci != null && ci.optInt("owner_id", -1) == folderId) {
                        existingBySlot.put(ci.optInt("index", -1), c);
                    }
                }
                JSONArray slotsArr = new JSONArray();
                for (int s = 0; s < slotsN; s++) {
                    JSONObject child = existingBySlot.get(s);
                    if (child != null) {
                        slotsArr.put(new JSONObject()
                                .put("empty", false)
                                .put("widgetId", child.optInt("id"))
                                .put("label", child.optString("label"))
                                .put("displayName", shortDisplayForWidget(child)));
                    } else {
                        slotsArr.put(new JSONObject().put("empty", true).put("widgetId", -1));
                    }
                }
                JSONObject loaded = engine.folderDraftCommand(new JSONObject()
                        .put("kind", kind)
                        .put("op", "load_slots")
                        .put("slots", slotsArr));
                renderFolderStage2Arrangement(isWheel, editingFolder, folderTitle, loaded);
                return;
            }
        } catch (Exception ignored) {
        }
        renderFolderStage1CandidateSelection(isWheel, null, folderTitle);
    }

    private void renderFolderStage1CandidateSelection(boolean isWheel, JSONObject editingFolder, String[] folderTitle) {
        Context ctx = getContext();
        String kind = isWheel ? "wheel" : "table";
        int folderId = editingFolder != null ? editingFolder.optInt("id", -1) : -1;
        final Set<Integer> selectedIds = new HashSet<>();

        Runnable render = new Runnable() {
            @Override
            public void run() {
                JSONObject state;
                try {
                    state = engine.folderDraftCommand(new JSONObject().put("kind", kind).put("op", "noop"));
                } catch (Exception e) {
                    state = new JSONObject();
                }
                final JSONObject curState = state;
                boolean canNext = curState.optBoolean("canEnterArrangement", false);

                LinearLayout page = new LinearLayout(ctx);
                page.setOrientation(LinearLayout.VERTICAL);
                page.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));
                int pad = UuTheme.dp(ctx, 14);
                page.setPadding(pad, UuTheme.dp(ctx, 10), pad, UuTheme.dp(ctx, 10));

                LinearLayout top = new LinearLayout(ctx);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                top.addView(UuTheme.pillButton(ctx, "取消", false, UuVkOverlayAndEditors.this::renderCanvasEditor));

                String rangeHint = isWheel ? "2–6" : "2–10";
                TextView title = UuTheme.label(ctx,
                        "选择收纳按键 (已选 " + selectedIds.size() + " 个，需选 " + rangeHint + " 个)",
                        14.5f, Color.WHITE, true);
                title.setGravity(Gravity.CENTER);
                top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                // Quick add new single key candidate directly into draft so user never gets stuck with <2 keys
                TextView quickKey = UuTheme.pillButton(ctx, "＋快速补键", false, () -> {
                    String[] defaults = {"1", "2", "3", "4", "5", "6", "F1", "F2", "Q", "E", "R", "F"};
                    String pick = defaults[selectedIds.size() % defaults.length];
                    JSONObject created = createDefaultWidgetObject("single_key", pick, pick, "");
                    upsertWidgetInDraft(created);
                    run();
                });
                top.addView(quickKey);

                TextView nextBtn = UuTheme.pillButton(ctx, "下一步：排布栏位", canNext, () -> {
                    if (!canNext) {
                        callbacks.onToast("请先选择 " + rangeHint + " 个按键");
                        return;
                    }
                    try {
                        JSONObject arranged = engine.folderDraftCommand(new JSONObject()
                                .put("kind", kind)
                                .put("op", "enter_arrange")
                                .put("density", getResources().getDisplayMetrics().density));
                        renderFolderStage2Arrangement(isWheel, editingFolder, folderTitle, arranged);
                    } catch (Exception ignored) {
                    }
                });
                LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nLp.leftMargin = UuTheme.dp(ctx, 6);
                top.addView(nextBtn, nLp);
                page.addView(top);

                ScrollView scroll = new ScrollView(ctx);
                GridLayout grid = new GridLayout(ctx);
                grid.setColumnCount(5);
                grid.setPadding(0, UuTheme.dp(ctx, 12), 0, UuTheme.dp(ctx, 12));

                List<JSONObject> candidates = collectFolderCandidateWidgets(folderId);
                for (JSONObject cand : candidates) {
                    int wid = cand.optInt("id");
                    boolean sel = selectedIds.contains(wid);
                    String disp = shortDisplayForWidget(cand);

                    TextView card = UuTheme.label(ctx, disp, 13, Color.WHITE, sel);
                    card.setGravity(Gravity.CENTER);
                    card.setBackground(UuTheme.roundRect(
                            sel ? UuTheme.BRAND_BLUE : UuTheme.KEYCAP_BG,
                            UuTheme.dpF(ctx, 8),
                            sel ? Math.max(2, UuTheme.dp(ctx, 2)) : 0,
                            sel ? UuTheme.SELECTED_BORDER_BLUE : 0));
                    card.setOnClickListener(v -> {
                        try {
                            JSONObject resp = engine.folderDraftCommand(new JSONObject()
                                    .put("kind", kind)
                                    .put("op", "toggle_candidate")
                                    .put("widgetId", wid)
                                    .put("label", cand.optString("label"))
                                    .put("displayName", disp));
                            if (resp.optBoolean("accepted", false)) {
                                if (sel) selectedIds.remove(wid);
                                else selectedIds.add(wid);
                            } else {
                                callbacks.onToast("已达到该收纳夹最大按键数上限");
                            }
                            run();
                        } catch (Exception ignored) {
                        }
                    });
                    GridLayout.LayoutParams gLp = new GridLayout.LayoutParams(
                            GridLayout.spec(GridLayout.UNDEFINED, 1f),
                            GridLayout.spec(GridLayout.UNDEFINED, 1f));
                    gLp.width = 0;
                    gLp.height = UuTheme.dp(ctx, 48);
                    int m = UuTheme.dp(ctx, 4);
                    gLp.setMargins(m, m, m, m);
                    grid.addView(card, gLp);
                }

                scroll.addView(grid);
                page.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
                showModal(page, UuVkOverlayAndEditors.this::renderCanvasEditor);
            }
        };
        render.run();
    }

    private void renderFolderStage2Arrangement(boolean isWheel, JSONObject editingFolder,
                                               String[] folderTitle, JSONObject state) {
        Context ctx = getContext();
        String kind = isWheel ? "wheel" : "table";
        float density = getResources().getDisplayMetrics().density;

        String toast = state.optString("toast", "");
        if (!toast.isEmpty()) callbacks.onToast(toast);

        int selectedSlot = state.optInt("selectedSlot", -1);
        boolean canAddSlot = state.optBoolean("canAddSlot", false);
        boolean canDeleteSlot = state.optBoolean("canDeleteSlot", false);
        boolean canRemoveKey = state.optBoolean("canRemoveKey", false);
        int slotCountN = state.optInt("slotCountN", 4);
        JSONArray slots = state.optJSONArray("slots");

        boolean selectedSlotEmpty = true;
        if (slots != null && selectedSlot >= 0 && selectedSlot < slots.length()) {
            JSONObject sObj = slots.optJSONObject(selectedSlot);
            selectedSlotEmpty = sObj == null || sObj.optBoolean("empty", true);
        }

        LinearLayout page = new LinearLayout(ctx);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackground(LiquidGlass.auroraPage(LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO));
        int pad = UuTheme.dp(ctx, 12);
        page.setPadding(pad, UuTheme.dp(ctx, 8), pad, UuTheme.dp(ctx, 10));

        // 42dp Top Bar: 返回 | Folder Name | ＋添加栏位 | 删除栏位 | 保存 (Report 27 §11.3)
        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.addView(UuTheme.pillButton(ctx, "取消", false, this::renderCanvasEditor));

        EditText nameEt = new EditText(ctx);
        nameEt.setText(folderTitle[0]);
        nameEt.setTextColor(Color.WHITE);
        nameEt.setTextSize(13.5f);
        nameEt.setSingleLine(true);
        nameEt.setPadding(UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 5), UuTheme.dp(ctx, 10), UuTheme.dp(ctx, 5));
        nameEt.setBackground(UuTheme.roundRect(UuTheme.CARD_DARK_BG, UuTheme.dpF(ctx, 6), 0, 0));
        nameEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { folderTitle[0] = s.toString(); }
        });
        LinearLayout.LayoutParams nmLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nmLp.setMargins(UuTheme.dp(ctx, 8), 0, UuTheme.dp(ctx, 8), 0);
        topBar.addView(nameEt, nmLp);

        addToolbarGapButton(ctx, topBar, "＋添加栏位", canAddSlot, () -> {
            try {
                JSONObject next = engine.folderDraftCommand(new JSONObject()
                        .put("kind", kind).put("op", "add_slot").put("density", density));
                renderFolderStage2Arrangement(isWheel, editingFolder, folderTitle, next);
            } catch (Exception ignored) {
            }
        });

        addToolbarGapButton(ctx, topBar, "删除栏位", canDeleteSlot, () -> {
            try {
                JSONObject next = engine.folderDraftCommand(new JSONObject()
                        .put("kind", kind).put("op", "delete_slot").put("density", density));
                renderFolderStage2Arrangement(isWheel, editingFolder, folderTitle, next);
            } catch (Exception ignored) {
            }
        });

        addToolbarGapButton(ctx, topBar, "保存收纳夹", true, () ->
                commitFolderArrangementToDraft(isWheel, editingFolder, folderTitle[0], slotCountN, slots));

        page.addView(topBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 42)));

        // 42dp Animated (100ms) Secondary Bar when a slot is selected!
        if (selectedSlot >= 0) {
            LinearLayout secBar = new LinearLayout(ctx);
            secBar.setOrientation(LinearLayout.HORIZONTAL);
            secBar.setGravity(Gravity.CENTER_VERTICAL);
            secBar.setAlpha(0f);
            secBar.addView(UuTheme.label(ctx, "栏位 #" + (selectedSlot + 1) + " 操作：", 12.5f, UuTheme.SELECTED_BORDER_BLUE, true));

            if (!selectedSlotEmpty) {
                addToolbarGapButton(ctx, secBar, "替换按键", false, () ->
                        promptAssignKeyToFolderSlot(isWheel, editingFolder, folderTitle));
                addToolbarGapButton(ctx, secBar, "移除按键", canRemoveKey, () -> {
                    if (!canRemoveKey) {
                        callbacks.onToast("收纳夹至少需要保留 1 个有效按键");
                        return;
                    }
                    try {
                        JSONObject next = engine.folderDraftCommand(new JSONObject()
                                .put("kind", kind).put("op", "remove_key").put("density", density));
                        renderFolderStage2Arrangement(isWheel, editingFolder, folderTitle, next);
                    } catch (Exception ignored) {
                    }
                });
            } else {
                addToolbarGapButton(ctx, secBar, "＋添加按键到此空栏位", true, () ->
                        promptAssignKeyToFolderSlot(isWheel, editingFolder, folderTitle));
            }
            LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UuTheme.dp(ctx, 42));
            sbLp.topMargin = UuTheme.dp(ctx, 4);
            page.addView(secBar, sbLp);
            secBar.animate().alpha(1f).setDuration(100L).start();
        }

        // Interactive Slot Arrangement Grid / Wheel Preview
        LinearLayout previewBox = new LinearLayout(ctx);
        previewBox.setOrientation(LinearLayout.VERTICAL);
        previewBox.setGravity(Gravity.CENTER);
        GridLayout slotGrid = new GridLayout(ctx);
        slotGrid.setColumnCount(isWheel ? Math.min(3, slotCountN) : 2);

        if (slots != null) {
            for (int i = 0; i < slots.length(); i++) {
                final int slotIdx = i;
                JSONObject sObj = slots.optJSONObject(i);
                boolean empty = sObj == null || sObj.optBoolean("empty", true);
                String text = empty ? ("空栏位 #" + (i + 1)) : ("#" + (i + 1) + "  " + sObj.optString("displayName"));
                boolean isSel = (i == selectedSlot);

                TextView cell = UuTheme.label(ctx, text, 13, empty ? UuTheme.TEXT_MUTED_DARK : Color.WHITE, !empty || isSel);
                cell.setGravity(Gravity.CENTER);
                cell.setBackground(empty
                        ? UuTheme.dashedRoundRect(ctx, 0x1AFFFFFF, 10, isSel ? UuTheme.SELECTED_BORDER_BLUE : UuTheme.DIVIDER_DARK)
                        : UuTheme.roundRect(isSel ? UuTheme.BRAND_BLUE : UuTheme.KEYCAP_BG, UuTheme.dpF(ctx, 10),
                                Math.max(2, UuTheme.dp(ctx, 2)), isSel ? Color.WHITE : Color.TRANSPARENT));
                cell.setOnClickListener(v -> {
                    try {
                        JSONObject next = engine.folderDraftCommand(new JSONObject()
                                .put("kind", kind).put("op", "select_slot")
                                .put("index", isSel ? -1 : slotIdx)
                                .put("density", density));
                        renderFolderStage2Arrangement(isWheel, editingFolder, folderTitle, next);
                    } catch (Exception ignored) {
                    }
                });
                GridLayout.LayoutParams gLp = new GridLayout.LayoutParams();
                gLp.width = UuTheme.dp(ctx, 132);
                gLp.height = UuTheme.dp(ctx, 54);
                int m = UuTheme.dp(ctx, 6);
                gLp.setMargins(m, m, m, m);
                slotGrid.addView(cell, gLp);
            }
        }
        previewBox.addView(slotGrid);
        page.addView(previewBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        showModal(page, this::renderCanvasEditor);
    }

    private void promptAssignKeyToFolderSlot(boolean isWheel, JSONObject editingFolder, String[] folderTitle) {
        Context ctx = getContext();
        String kind = isWheel ? "wheel" : "table";
        String[] quickKeys = {"1", "2", "3", "4", "5", "6", "Q", "E", "R", "F", "G", "Z", "X", "C", "V", "Tab", "Space", "F1", "F2", "F3"};
        new LiquidGlass.GlassDialog(ctx, LiquidGlass.AuroraPreset.SUBSTAGE_INDIGO)
                .setTitle("选择放入此栏位的按键")
                .setItems(quickKeys, (d, which) -> {
                    d.dismiss();
                    String k = quickKeys[which];
                    JSONObject child = createDefaultWidgetObject("single_key", k, k, "");
                    upsertWidgetInDraft(child);
                    try {
                        JSONObject next = engine.folderDraftCommand(new JSONObject()
                                .put("kind", kind)
                                .put("op", "assign_key")
                                .put("widgetId", child.optInt("id"))
                                .put("label", k)
                                .put("displayName", k)
                                .put("density", getResources().getDisplayMetrics().density));
                        renderFolderStage2Arrangement(isWheel, editingFolder, folderTitle, next);
                    } catch (Exception ignored) {
                    }
                })
                .setNegative("取消", null)
                .show();
    }

    private void commitFolderArrangementToDraft(boolean isWheel, JSONObject editingFolder,
                                                String rawName, int slotCountN, JSONArray slots) {
        try {
            String type = isWheel ? "collection_round" : "collection_table";
            String title = rawName == null || rawName.trim().isEmpty() ? (isWheel ? "轮盘夹" : "表格夹") : rawName.trim();
            JSONObject folder = editingFolder != null
                    ? editingFolder
                    : createDefaultWidgetObject(type, type, title, title);
            folder.put("type", type);
            folder.put("display_name", title);
            folder.put("description", title);
            JSONObject ex = folder.optJSONObject("extra");
            if (ex == null) {
                ex = new JSONObject();
                folder.put("extra", ex);
            }
            ex.put("round_part", slotCountN);
            upsertWidgetInDraft(folder);

            int fid = folder.optInt("id");
            // Clear old bindings to this folder first
            JSONArray all = editorDraftPlan.optJSONArray("virtual_keys");
            if (all != null) {
                for (int i = 0; i < all.length(); i++) {
                    JSONObject w = all.optJSONObject(i);
                    if (w == null) continue;
                    JSONObject ci = w.optJSONObject("collection_info");
                    if (ci != null && ci.optInt("owner_id", -1) == fid) {
                        w.remove("collection_info");
                    }
                }
            }
            // Apply new slot bindings
            if (slots != null) {
                for (int s = 0; s < slots.length(); s++) {
                    JSONObject slot = slots.optJSONObject(s);
                    if (slot == null || slot.optBoolean("empty", true)) continue;
                    int cid = slot.optInt("widgetId", -1);
                    JSONObject child = findDraftWidget(cid);
                    if (child != null) {
                        child.put("collection_info", new JSONObject().put("owner_id", fid).put("index", s));
                    }
                }
            }
            editorSelectedWidgetId = fid;
            editorDirty = true;
            renderCanvasEditor();
        } catch (Exception ignored) {
        }
    }
}
