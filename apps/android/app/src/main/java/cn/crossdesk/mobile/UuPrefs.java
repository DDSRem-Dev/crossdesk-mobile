package cn.crossdesk.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Persistent user configuration and JSON storage for the UU Remote session UI:
 * control modes, D5 enhancements, auto-hide policy, per-platform shortcuts, and VK plans.
 */
final class UuPrefs {
    private static final String PREF_FILE = "uu_session_prefs";

    // Toolbar auto-hide policy
    static final int AUTO_HIDE_WHEN_VK = 0;
    static final int AUTO_HIDE_ALWAYS = 1;
    static final int AUTO_HIDE_NEVER = 2;

    // Landscape right-edge peripheral rail mode
    static final int RIGHT_RAIL_OFF = 0;
    static final int RIGHT_RAIL_SCROLL_ONLY = 1;
    static final int RIGHT_RAIL_FULL = 2;

    private final SharedPreferences sp;

    UuPrefs(Context context) {
        this.sp = context.getApplicationContext().getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
    }

    // Primary input mode (0 = Screen Touch, 1 = Mouse Pointer, 2 = Raw Multi-Touch)
    int baseControlMode() {
        return Math.max(0, Math.min(2, sp.getInt("base_control_mode", UuNativeEngine.MODE_NORMAL_TOUCH)));
    }

    void setBaseControlMode(int mode) {
        sp.edit().putInt("base_control_mode", Math.max(0, Math.min(2, mode))).apply();
    }

    boolean keymappingEnabled() {
        return sp.getBoolean("keymapping_enabled", false);
    }

    void setKeymappingEnabled(boolean enabled) {
        sp.edit().putBoolean("keymapping_enabled", enabled).apply();
    }

    boolean virtualMouseVisible() {
        return sp.getBoolean("virtual_mouse_visible", false);
    }

    void setVirtualMouseVisible(boolean visible) {
        sp.edit().putBoolean("virtual_mouse_visible", visible).apply();
    }

    int toolbarAutoHidePolicy() {
        return Math.max(0, Math.min(2, sp.getInt("toolbar_auto_hide", AUTO_HIDE_WHEN_VK)));
    }

    void setToolbarAutoHidePolicy(int policy) {
        sp.edit().putInt("toolbar_auto_hide", Math.max(0, Math.min(2, policy))).apply();
    }

    int landscapeRightRailMode() {
        return Math.max(0, Math.min(2, sp.getInt("landscape_right_rail_mode", RIGHT_RAIL_FULL)));
    }

    void setLandscapeRightRailMode(int mode) {
        sp.edit().putInt("landscape_right_rail_mode", Math.max(0, Math.min(2, mode))).apply();
    }

    boolean landscapeRightRailCollapsed() {
        return sp.getBoolean("landscape_right_rail_collapsed", false);
    }

    void setLandscapeRightRailCollapsed(boolean collapsed) {
        sp.edit().putBoolean("landscape_right_rail_collapsed", collapsed).apply();
    }

    boolean pinMicrophoneToTopBar() {
        return sp.getBoolean("pin_mic_top_bar", true);
    }

    void setPinMicrophoneToTopBar(boolean pinned) {
        sp.edit().putBoolean("pin_mic_top_bar", pinned).apply();
    }

    boolean suppressClipboardToast() {
        return sp.getBoolean("suppress_clipboard_toast", false);
    }

    void setSuppressClipboardToast(boolean suppress) {
        sp.edit().putBoolean("suppress_clipboard_toast", suppress).apply();
    }

    // D5 Optional Enhancements + Advanced Switches
    boolean longPressRightClick() {
        return sp.getBoolean("d5_long_press_right_click", false);
    }

    void setLongPressRightClick(boolean enabled) {
        sp.edit().putBoolean("d5_long_press_right_click", enabled).apply();
    }

    boolean floatingPcKeyboard() {
        return sp.getBoolean("d5_floating_pc_keyboard", false);
    }

    void setFloatingPcKeyboard(boolean enabled) {
        sp.edit().putBoolean("d5_floating_pc_keyboard", enabled).apply();
    }

    float floatingKeyboardScale() {
        return Math.max(0.75f, Math.min(1.0f, sp.getFloat("d5_floating_kb_scale", 0.90f)));
    }

    void setFloatingKeyboardScale(float scale) {
        sp.edit().putFloat("d5_floating_kb_scale", Math.max(0.75f, Math.min(1.0f, scale))).apply();
    }

    boolean persistentModifierLock() {
        return sp.getBoolean("d5_persistent_modifier_lock", false);
    }

    void setPersistentModifierLock(boolean enabled) {
        sp.edit().putBoolean("d5_persistent_modifier_lock", enabled).apply();
    }

    boolean virtualMouseFollowsPointer() {
        return sp.getBoolean("virtual_mouse_follows_pointer", false);
    }

    void setVirtualMouseFollowsPointer(boolean enabled) {
        sp.edit().putBoolean("virtual_mouse_follows_pointer", enabled).apply();
    }

    boolean fixedMousePointer() {
        return sp.getBoolean("fixed_mouse_pointer", false);
    }

    void setFixedMousePointer(boolean enabled) {
        sp.edit().putBoolean("fixed_mouse_pointer", enabled).apply();
    }

    boolean invertWheel() {
        return sp.getBoolean("invert_wheel", false);
    }

    void setInvertWheel(boolean enabled) {
        sp.edit().putBoolean("invert_wheel", enabled).apply();
    }

    boolean fixedPicture() {
        return sp.getBoolean("fixed_picture", false);
    }

    void setFixedPicture(boolean enabled) {
        sp.edit().putBoolean("fixed_picture", enabled).apply();
    }

    // Unified Virtual Mouse Style: 0 = FreeCursor (default), 1 = CenteredPan.
    int virtualMouseStyle() {
        if (sp.contains("virtual_mouse_style")) {
            return sp.getInt("virtual_mouse_style", 0) == 1 ? 1 : 0;
        }
        return fixedMousePointer() ? 1 : 0;
    }

    void setVirtualMouseStyle(int style) {
        int clamped = (style == 1) ? 1 : 0;
        sp.edit()
                .putInt("virtual_mouse_style", clamped)
                .putBoolean("fixed_mouse_pointer", clamped == 1)
                .putBoolean("fixed_picture", false)
                .putBoolean("virtual_mouse_follows_pointer", false)
                .apply();
    }

    // Unified Smart Mouse Mode for external physical mice: 0=Smart, 1=Controller, 2=Controlled.
    int physicalMouseMode() {
        return Math.max(0, Math.min(2, sp.getInt("physical_mouse_mode", 0)));
    }

    void setPhysicalMouseMode(int mode) {
        sp.edit().putInt("physical_mouse_mode", Math.max(0, Math.min(2, mode))).apply();
    }

    // Relative game mouse speed percentage (20..300, default 100).
    int gameMouseSpeedPercent() {
        return Math.max(20, Math.min(300, sp.getInt("game_mouse_speed_pct", 100)));
    }

    void setGameMouseSpeedPercent(int pct) {
        sp.edit().putInt("game_mouse_speed_pct", Math.max(20, Math.min(300, pct))).apply();
    }

    boolean adaptiveAntiOcclusion() {
        return sp.getBoolean("adaptive_anti_occlusion", true);
    }

    void setAdaptiveAntiOcclusion(boolean enabled) {
        sp.edit().putBoolean("adaptive_anti_occlusion", enabled).apply();
    }

    boolean showNetworkHud() {
        return sp.getBoolean("show_network_hud", false);
    }

    void setShowNetworkHud(boolean enabled) {
        sp.edit().putBoolean("show_network_hud", enabled).apply();
    }

    boolean lockOnDisconnect() {
        return sp.getBoolean("lock_on_disconnect", false);
    }

    void setLockOnDisconnect(boolean enabled) {
        sp.edit().putBoolean("lock_on_disconnect", enabled).apply();
    }

    void syncFromHostPreferences(SharedPreferences sessionDefaults, SharedPreferences globalPrefs) {
        if (sessionDefaults == null) return;
        SharedPreferences.Editor ed = sp.edit();
        if (sessionDefaults.contains("nativeTouch") && sessionDefaults.getBoolean("nativeTouch", false)) {
            ed.putInt("base_control_mode", UuNativeEngine.MODE_RAW_MULTI_TOUCH);
        } else if (sessionDefaults.contains("relativeMouse")) {
            ed.putInt("base_control_mode", sessionDefaults.getBoolean("relativeMouse", true)
                    ? UuNativeEngine.MODE_NORMAL_POINTER : UuNativeEngine.MODE_NORMAL_TOUCH);
        }
        if (sessionDefaults.contains(VirtualMousePreference.KEY)) {
            ed.putBoolean("virtual_mouse_visible", sessionDefaults.getBoolean(VirtualMousePreference.KEY, false));
        }
        if (sessionDefaults.contains(VirtualMousePreference.FIXED_POINTER_KEY)) {
            ed.putBoolean("fixed_mouse_pointer", sessionDefaults.getBoolean(VirtualMousePreference.FIXED_POINTER_KEY, false));
        }
        if (sessionDefaults.contains(VirtualMousePreference.FOLLOW_POINTER_KEY)) {
            ed.putBoolean("virtual_mouse_follows_pointer", sessionDefaults.getBoolean(VirtualMousePreference.FOLLOW_POINTER_KEY, false));
        } else if (sessionDefaults.contains("mouseBarFollowsPointer")) {
            ed.putBoolean("virtual_mouse_follows_pointer", sessionDefaults.getBoolean("mouseBarFollowsPointer", false));
        }
        if (sessionDefaults.contains(VirtualMousePreference.INVERT_WHEEL_KEY)) {
            ed.putBoolean("invert_wheel", sessionDefaults.getBoolean(VirtualMousePreference.INVERT_WHEEL_KEY, false));
        }
        if (sessionDefaults.contains("fixedPicture")) {
            ed.putBoolean("fixed_picture", sessionDefaults.getBoolean("fixedPicture", false));
        }
        if (sessionDefaults.contains("gameMode")) {
            ed.putBoolean("keymapping_enabled", sessionDefaults.getBoolean("gameMode", false));
        }
        if (globalPrefs != null) {
            if (globalPrefs.contains("rightCtrlAsWin")) {
                ed.putBoolean("phys_right_ctrl_to_win", globalPrefs.getBoolean("rightCtrlAsWin", true));
            }
            if (globalPrefs.contains("altCapsAsAltTab")) {
                ed.putBoolean("phys_left_alt_caps_to_tab", globalPrefs.getBoolean("altCapsAsAltTab", true));
            }
        }
        ed.apply();
    }

    // Physical Keyboard Remapping
    boolean rightCtrlToWin() {
        return sp.getBoolean("phys_right_ctrl_to_win", true);
    }

    void setRightCtrlToWin(boolean enabled) {
        sp.edit().putBoolean("phys_right_ctrl_to_win", enabled).apply();
    }

    boolean rightAltToEsc() {
        return sp.getBoolean("phys_right_alt_to_esc", false);
    }

    void setRightAltToEsc(boolean enabled) {
        sp.edit().putBoolean("phys_right_alt_to_esc", enabled).apply();
    }

    boolean leftAltCapsToTab() {
        return sp.getBoolean("phys_left_alt_caps_to_tab", true);
    }

    void setLeftAltCapsToTab(boolean enabled) {
        sp.edit().putBoolean("phys_left_alt_caps_to_tab", enabled).apply();
    }

    // Floating ball edge placement: edge 0=left, 1=right, 2=top, 3=bottom; ratio [0.08..0.92]
    int floatingBallEdge() {
        return sp.getInt("ball_edge", 1);
    }

    float floatingBallRatio() {
        return Math.max(0.08f, Math.min(0.92f, sp.getFloat("ball_ratio", 0.35f)));
    }

    void saveFloatingBallPlacement(int edge, float ratio) {
        sp.edit()
                .putInt("ball_edge", Math.max(0, Math.min(3, edge)))
                .putFloat("ball_ratio", Math.max(0.08f, Math.min(0.92f, ratio)))
                .apply();
    }

    boolean onboardingSeen() {
        return sp.getBoolean("onboarding_seen_v1", false);
    }

    void setOnboardingSeen(boolean seen) {
        sp.edit().putBoolean("onboarding_seen_v1", seen).apply();
    }

    // Global VK Settings (Report 27 §8.4)
    int vkOpacityPct() {
        return Math.max(10, Math.min(100, sp.getInt("vk_opacity_pct", 85)));
    }

    void setVkOpacityPct(int pct) {
        sp.edit().putInt("vk_opacity_pct", Math.max(10, Math.min(100, pct))).apply();
    }

    float vkDisplayScale() {
        return Math.max(0.5f, Math.min(3.0f, sp.getFloat("vk_display_scale", 1.0f)));
    }

    void setVkDisplayScale(float scale) {
        sp.edit().putFloat("vk_display_scale", Math.max(0.5f, Math.min(3.0f, scale))).apply();
    }

    int vkCameraSensitivity() {
        return Math.max(0, Math.min(100, sp.getInt("vk_camera_sens", 50)));
    }

    void setVkCameraSensitivity(int sens) {
        sp.edit().putInt("vk_camera_sens", Math.max(0, Math.min(100, sens))).apply();
    }

    boolean vkPinchZoomEnabled() {
        return sp.getBoolean("vk_pinch_zoom", false);
    }

    void setVkPinchZoomEnabled(boolean enabled) {
        sp.edit().putBoolean("vk_pinch_zoom", enabled).apply();
    }

    boolean vkClickVibrate() {
        return sp.getBoolean("vk_click_vibrate", true);
    }

    void setVkClickVibrate(boolean enabled) {
        sp.edit().putBoolean("vk_click_vibrate", enabled).apply();
    }

    // Per-platform Shortcuts List
    static String normalizePlatformKey(String hostPlatform) {
        if (hostPlatform == null) return "windows";
        String p = hostPlatform.toLowerCase(java.util.Locale.ROOT);
        if (p.contains("mac")) return "macos";
        if (p.contains("linux")) return "linux";
        return "windows";
    }

    JSONArray loadShortcuts(String hostPlatform) {
        String key = "shortcuts_" + normalizePlatformKey(hostPlatform);
        String raw = sp.getString(key, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                if (arr.length() > 0) return arr;
            } catch (Exception ignored) {
            }
        }
        JSONObject catalog = UuNativeEngine.getStaticCatalog(normalizePlatformKey(hostPlatform));
        JSONArray defaults = catalog.optJSONArray("defaultShortcuts");
        return defaults != null ? defaults : new JSONArray();
    }

    void saveShortcuts(String hostPlatform, JSONArray shortcuts) {
        String key = "shortcuts_" + normalizePlatformKey(hostPlatform);
        if (shortcuts == null) {
            sp.edit().remove(key).apply();
        } else {
            sp.edit().putString(key, shortcuts.toString()).apply();
        }
    }

    void resetShortcuts(String hostPlatform) {
        sp.edit().remove("shortcuts_" + normalizePlatformKey(hostPlatform)).apply();
    }

    // VK Plan Library Management (490 built-in presets via C++ compressed catalog + unlimited user plans)
    record BuiltinPlanMeta(String planId, String name, String category, String tags,
                           int widgetCount, boolean has3dView) {}

    private static volatile List<BuiltinPlanMeta> cachedBuiltinCatalog = null;
    private static volatile java.util.Map<String, BuiltinPlanMeta> cachedBuiltinById = null;

    static List<BuiltinPlanMeta> loadBuiltinVkCatalog() {
        List<BuiltinPlanMeta> cached = cachedBuiltinCatalog;
        if (cached != null) return cached;
        List<BuiltinPlanMeta> list = new ArrayList<>();
        java.util.Map<String, BuiltinPlanMeta> byId = new java.util.HashMap<>();
        JSONArray arr = UuNativeEngine.getBuiltinVkPlanCatalog();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String pid = o.optString("plan_id");
            if (pid.isEmpty()) continue;
            BuiltinPlanMeta meta = new BuiltinPlanMeta(
                    pid,
                    o.optString("name", L10n.tr("未命名方案")),
                    o.optString("category", L10n.tr("通用")),
                    o.optString("tags", ""),
                    o.optInt("widget_count", 0),
                    o.optBoolean("has_3d_view", false));
            list.add(meta);
            byId.put(pid, meta);
        }
        cachedBuiltinById = java.util.Collections.unmodifiableMap(byId);
        cachedBuiltinCatalog = java.util.Collections.unmodifiableList(list);
        return cachedBuiltinCatalog;
    }

    static boolean isBuiltinVkPlanId(String planId) {
        if (planId == null || planId.isEmpty()) return false;
        if ("default_pc".equals(planId) || "single_joystick".equals(planId) || planId.startsWith("uu_")) {
            return true;
        }
        loadBuiltinVkCatalog();
        return cachedBuiltinById != null && cachedBuiltinById.containsKey(planId);
    }

    static JSONObject loadBuiltinVkPlan(String planId) {
        JSONObject plan = UuNativeEngine.getBuiltinVkPlan(planId);
        if (plan != null) {
            normalizePlanWidgetIds(plan);
        }
        return plan;
    }

    String activeVkPlanId() {
        return sp.getString("active_vk_plan_id", "default_pc");
    }

    void setActiveVkPlanId(String planId) {
        sp.edit().putString("active_vk_plan_id", planId == null || planId.isEmpty() ? "default_pc" : planId).apply();
    }

    String activeVkPlanName() {
        String id = activeVkPlanId();
        for (JSONObject p : loadUserVkPlans()) {
            if (id.equals(p.optString("plan_id"))) {
                JSONObject info = p.optJSONObject("config_info");
                String n = info != null ? info.optString("name") : "";
                if (!n.isEmpty()) return n;
            }
        }
        loadBuiltinVkCatalog();
        if (cachedBuiltinById != null) {
            BuiltinPlanMeta meta = cachedBuiltinById.get(id);
            if (meta != null) return meta.name();
        }
        return L10n.tr("默认键鼠方案");
    }

    static void normalizePlanWidgetIds(JSONObject planDoc) {
        if (planDoc == null) return;
        JSONArray arr = planDoc.optJSONArray("virtual_keys");
        if (arr == null) return;
        java.util.Set<Integer> used = new java.util.HashSet<>();
        java.util.Map<String, Integer> origToNew = new java.util.HashMap<>();
        int nextId = 1;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w == null) continue;
            Object rawId = w.opt("id");
            int assigned = 0;
            if (rawId instanceof Number num) {
                int cand = num.intValue();
                if (cand > 0 && !used.contains(cand)) {
                    assigned = cand;
                }
            }
            if (assigned <= 0) {
                while (used.contains(nextId)) nextId++;
                assigned = nextId++;
            }
            used.add(assigned);
            nextId = Math.max(nextId, assigned + 1);
            if (rawId != null && rawId != JSONObject.NULL) {
                origToNew.put(String.valueOf(rawId), assigned);
            }
            try {
                w.put("id", assigned);
            } catch (Exception ignored) {
            }
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w == null) continue;
            JSONObject col = w.optJSONObject("collection_info");
            if (col == null) continue;
            Object rawOwner = col.opt("owner_id");
            if (rawOwner != null && rawOwner != JSONObject.NULL) {
                Integer mapped = origToNew.get(String.valueOf(rawOwner));
                if (mapped != null) {
                    try {
                        col.put("owner_id", mapped.intValue());
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }

    List<JSONObject> loadUserVkPlans() {
        List<JSONObject> out = new ArrayList<>();
        String raw = sp.getString("user_vk_plans_v1", "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject p = arr.optJSONObject(i);
                if (p != null && !isBuiltinVkPlanId(p.optString("plan_id"))) {
                    normalizePlanWidgetIds(p);
                    out.add(p);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    List<JSONObject> loadAllVkPlans() {
        List<JSONObject> out = new ArrayList<>();
        JSONObject def = loadBuiltinVkPlan("default_pc");
        if (def != null) out.add(def);
        out.addAll(loadUserVkPlans());
        return out;
    }

    void saveUserVkPlans(List<JSONObject> plans) {
        JSONArray userArr = new JSONArray();
        if (plans != null) {
            for (JSONObject p : plans) {
                if (p == null) continue;
                String id = p.optString("plan_id");
                JSONObject info = p.optJSONObject("config_info");
                String src = info != null ? info.optString("source") : "";
                if (isBuiltinVkPlanId(id) || "builtin".equals(src)) continue;
                userArr.put(p);
            }
        }
        sp.edit().putString("user_vk_plans_v1", userArr.toString()).apply();
    }

    JSONObject findVkPlan(String planId) {
        if (planId != null && !planId.isEmpty()) {
            for (JSONObject p : loadUserVkPlans()) {
                if (planId.equals(p.optString("plan_id"))) return p;
            }
            JSONObject builtin = loadBuiltinVkPlan(planId);
            if (builtin != null) return builtin;
        }
        JSONObject def = loadBuiltinVkPlan("default_pc");
        return def != null ? def : new JSONObject();
    }

    JSONObject upsertUserVkPlan(JSONObject planDoc) {
        if (planDoc == null) return null;
        try {
            JSONObject copy = new JSONObject(planDoc.toString());
            String id = copy.optString("plan_id");
            JSONObject info = copy.optJSONObject("config_info");
            if (info == null) {
                info = new JSONObject();
                copy.put("config_info", info);
            }
            if (id.isEmpty() || isBuiltinVkPlanId(id) || "builtin".equals(info.optString("source"))) {
                id = "plan_" + UUID.randomUUID().toString().substring(0, 8);
                copy.put("plan_id", id);
                if (info.optString("name").isEmpty()) {
                    info.put("name", L10n.tr("我的方案"));
                }
            }
            info.put("source", "custom");
            normalizePlanWidgetIds(copy);

            List<JSONObject> userPlans = loadUserVkPlans();
            boolean replaced = false;
            for (int i = 0; i < userPlans.size(); i++) {
                if (userPlans.get(i).optString("plan_id").equals(id)) {
                    userPlans.set(i, copy);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) userPlans.add(copy);
            saveUserVkPlans(userPlans);
            return copy;
        } catch (Exception e) {
            return null;
        }
    }

    void deleteUserVkPlan(String planId) {
        if (planId == null || isBuiltinVkPlanId(planId)) return;
        List<JSONObject> userPlans = loadUserVkPlans();
        userPlans.removeIf(p -> planId.equals(p.optString("plan_id")));
        saveUserVkPlans(userPlans);
        if (planId.equals(activeVkPlanId())) {
            setActiveVkPlanId("default_pc");
        }
    }
}
