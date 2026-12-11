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

    boolean pinMicrophoneToTopBar() {
        return sp.getBoolean("pin_mic_top_bar", true);
    }

    void setPinMicrophoneToTopBar(boolean pinned) {
        sp.edit().putBoolean("pin_mic_top_bar", pinned).apply();
    }

    boolean clipboardAutoSync() {
        return sp.getBoolean("clipboard_auto_sync", true);
    }

    void setClipboardAutoSync(boolean enabled) {
        sp.edit().putBoolean("clipboard_auto_sync", enabled).apply();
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
        if (sessionDefaults.contains("mouseBarFollowsPointer")) {
            ed.putBoolean("virtual_mouse_follows_pointer", sessionDefaults.getBoolean("mouseBarFollowsPointer", false));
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

    // VK Plan Library Management
    String activeVkPlanId() {
        return sp.getString("active_vk_plan_id", "default_pc");
    }

    void setActiveVkPlanId(String planId) {
        sp.edit().putString("active_vk_plan_id", planId == null || planId.isEmpty() ? "default_pc" : planId).apply();
    }

    static void normalizePlanWidgetIds(JSONObject planDoc) {
        if (planDoc == null) return;
        JSONArray arr = planDoc.optJSONArray("virtual_keys");
        if (arr == null) return;
        java.util.Set<Integer> used = new java.util.HashSet<>();
        int nextId = 1;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w == null) continue;
            int id = w.optInt("id", 0);
            if (id > 0 && !used.contains(id)) {
                used.add(id);
                nextId = Math.max(nextId, id + 1);
            }
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w == null) continue;
            int id = w.optInt("id", 0);
            if (id <= 0 || !used.remove(id)) {
                while (used.contains(nextId)) nextId++;
                try {
                    w.put("id", nextId++);
                } catch (Exception ignored) {
                }
            }
        }
    }

    List<JSONObject> loadAllVkPlans() {
        List<JSONObject> out = new ArrayList<>();
        JSONObject catalog = UuNativeEngine.getStaticCatalog("windows");
        JSONObject builtin = catalog.optJSONObject("defaultVkPlan");
        if (builtin != null) {
            try {
                JSONObject copy = new JSONObject(builtin.toString());
                copy.put("plan_id", "default_pc");
                JSONObject info = copy.optJSONObject("config_info");
                if (info == null) {
                    info = new JSONObject();
                    copy.put("config_info", info);
                }
                info.put("name", "默认键鼠方案");
                info.put("source", "builtin");
                normalizePlanWidgetIds(copy);
                out.add(copy);
            } catch (Exception ignored) {
            }
        }
        String raw = sp.getString("user_vk_plans_v1", "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject p = arr.optJSONObject(i);
                if (p != null && !"default_pc".equals(p.optString("plan_id"))) {
                    normalizePlanWidgetIds(p);
                    out.add(p);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    void saveUserVkPlans(List<JSONObject> allPlans) {
        JSONArray userArr = new JSONArray();
        if (allPlans != null) {
            for (JSONObject p : allPlans) {
                if (p == null) continue;
                String id = p.optString("plan_id");
                JSONObject info = p.optJSONObject("config_info");
                String src = info != null ? info.optString("source") : "";
                if ("default_pc".equals(id) || "builtin".equals(src)) continue;
                userArr.put(p);
            }
        }
        sp.edit().putString("user_vk_plans_v1", userArr.toString()).apply();
    }

    JSONObject findVkPlan(String planId) {
        List<JSONObject> plans = loadAllVkPlans();
        for (JSONObject p : plans) {
            if (p.optString("plan_id").equals(planId)) return p;
        }
        return plans.isEmpty() ? new JSONObject() : plans.get(0);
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
            if (id.isEmpty() || "default_pc".equals(id) || "builtin".equals(info.optString("source"))) {
                id = "plan_" + UUID.randomUUID().toString().substring(0, 8);
                copy.put("plan_id", id);
                if ("默认键鼠方案".equals(info.optString("name")) || info.optString("name").isEmpty()) {
                    info.put("name", "我的方案");
                }
            }
            info.put("source", "custom");
            normalizePlanWidgetIds(copy);

            List<JSONObject> all = loadAllVkPlans();
            boolean replaced = false;
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).optString("plan_id").equals(id)) {
                    all.set(i, copy);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) all.add(copy);
            saveUserVkPlans(all);
            return copy;
        } catch (Exception e) {
            return null;
        }
    }

    void deleteUserVkPlan(String planId) {
        if (planId == null || "default_pc".equals(planId)) return;
        List<JSONObject> all = loadAllVkPlans();
        all.removeIf(p -> planId.equals(p.optString("plan_id")));
        saveUserVkPlans(all);
        if (planId.equals(activeVkPlanId())) {
            setActiveVkPlanId("default_pc");
        }
    }
}
