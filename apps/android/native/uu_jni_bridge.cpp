#include <jni.h>

#include <algorithm>
#include <string>
#include <vector>

#include <uu_session/uu_bridge_api.h>

namespace {

using crossdesk::uu::UuBridgeContext;

UuBridgeContext* Ctx(jlong handle) {
  return reinterpret_cast<UuBridgeContext*>(handle);
}

std::string JStr(JNIEnv* env, jstring s) {
  if (!s) return {};
  const char* chars = env->GetStringUTFChars(s, nullptr);
  std::string out = chars ? chars : "";
  if (chars) env->ReleaseStringUTFChars(s, chars);
  return out;
}

jstring ToJStr(JNIEnv* env, const std::string& s) {
  return env->NewStringUTF(s.c_str());
}

}  // namespace

#define UU_JNI(name) Java_cn_crossdesk_mobile_UuNativeEngine_##name

extern "C" {

JNIEXPORT jlong JNICALL UU_JNI(nCreate)(JNIEnv*, jclass) {
  return reinterpret_cast<jlong>(new UuBridgeContext());
}

JNIEXPORT void JNICALL UU_JNI(nDestroy)(JNIEnv*, jclass, jlong handle) {
  delete Ctx(handle);
}

JNIEXPORT jstring JNICALL UU_JNI(nUpdateMetrics)(
    JNIEnv* env, jclass, jlong handle, jfloat density, jfloat slop, jint cw, jint ch,
    jint rw, jint rh, jint in_l, jint in_t, jint in_r, jint in_b, jint kb_top) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->UpdateMetrics(density, slop, cw, ch, rw, rh, in_l, in_t, in_r, in_b,
                                              kb_top)
                         : "[]");
}

JNIEXPORT void JNICALL UU_JNI(nSetEnhancements)(
    JNIEnv*, jclass, jlong handle, jboolean long_press_right, jboolean floating_kb,
    jboolean persistent_mod, jboolean mouse_follows, jboolean anti_occlusion) {
  if (auto* ctx = Ctx(handle)) {
    ctx->SetEnhancements(long_press_right, floating_kb, persistent_mod, mouse_follows,
                         anti_occlusion);
  }
}

JNIEXPORT void JNICALL UU_JNI(nSetPointerOptions)(
    JNIEnv*, jclass, jlong handle, jboolean invert_wheel, jboolean fixed_mouse_pointer,
    jboolean fixed_picture) {
  if (auto* ctx = Ctx(handle)) {
    ctx->SetPointerOptions(invert_wheel, fixed_mouse_pointer, fixed_picture);
  }
}

JNIEXPORT void JNICALL UU_JNI(nSetVirtualMouseStyle)(
    JNIEnv*, jclass, jlong handle, jint style) {
  if (auto* ctx = Ctx(handle)) {
    ctx->SetVirtualMouseStyle(style);
  }
}

JNIEXPORT jstring JNICALL UU_JNI(nSyncRemoteCursor)(
    JNIEnv* env, jclass, jlong handle, jfloat u, jfloat v) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->SyncRemoteCursor(u, v) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nTriggerButtonClick)(
    JNIEnv* env, jclass, jlong handle, jint button, jfloat u, jfloat v,
    jboolean use_current_cursor, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->TriggerButtonClick(button, u, v, use_current_cursor, now_ms) : "[]");
}

JNIEXPORT void JNICALL UU_JNI(nSetHostCapabilities)(
    JNIEnv* env, jclass, jlong handle, jstring platform_str, jboolean rel_mouse,
    jboolean precise_wheel, jboolean native_touch, jboolean text_input, jboolean win_service,
    jboolean cursor_capture_control) {
  if (auto* ctx = Ctx(handle)) {
    ctx->SetHostCapabilities(JStr(env, platform_str), rel_mouse, precise_wheel, native_touch,
                             text_input, win_service, cursor_capture_control);
  }
}

JNIEXPORT jstring JNICALL UU_JNI(nSetUserMouseMode)(
    JNIEnv* env, jclass, jlong handle, jint mode, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->SetUserMouseMode(mode, now_ms) : "[]");
}

JNIEXPORT jint JNICALL UU_JNI(nGetUserMouseMode)(JNIEnv*, jclass, jlong handle) {
  auto* ctx = Ctx(handle);
  return ctx ? ctx->GetUserMouseMode() : 0;
}

JNIEXPORT jint JNICALL UU_JNI(nGetSmartMouseLockState)(JNIEnv*, jclass, jlong handle) {
  auto* ctx = Ctx(handle);
  return ctx ? ctx->GetSmartMouseLockState() : 0;
}

JNIEXPORT jstring JNICALL UU_JNI(nSetPhysicalMouseConnected)(
    JNIEnv* env, jclass, jlong handle, jboolean connected, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->SetPhysicalMouseConnected(connected, now_ms) : "[]");
}

JNIEXPORT void JNICALL UU_JNI(nSetGameMouseSpeedPercent)(
    JNIEnv*, jclass, jlong handle, jint percent) {
  if (auto* ctx = Ctx(handle)) ctx->SetGameMouseSpeedPercent(percent);
}

JNIEXPORT jstring JNICALL UU_JNI(nOnRemoteCursorState)(
    JNIEnv* env, jclass, jlong handle, jboolean visible, jint render_mode, jint hidden_reason,
    jboolean position_valid, jboolean position_update, jfloat x, jfloat y, jint display_id,
    jint selected_display, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnRemoteCursorState(visible, render_mode, hidden_reason,
                                                    position_valid, position_update, x, y,
                                                    display_id, selected_display, now_ms)
                         : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnPhysicalMouseLockChanged)(
    JNIEnv* env, jclass, jlong handle, jboolean actually_locked, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnPhysicalMouseLockChanged(actually_locked, now_ms) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnToggleMouseLockShortcut)(
    JNIEnv* env, jclass, jlong handle, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnToggleMouseLockShortcut(now_ms) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nSetUiBlockingForMouseLock)(
    JNIEnv* env, jclass, jlong handle, jboolean blocking, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->SetUiBlockingForMouseLock(blocking, now_ms) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnVideoAreaTappedForMouseLock)(
    JNIEnv* env, jclass, jlong handle, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnVideoAreaTappedForMouseLock(now_ms) : "[]");
}

JNIEXPORT void JNICALL UU_JNI(nNotifyPendingDisplayChange)(JNIEnv*, jclass, jlong handle) {
  if (auto* ctx = Ctx(handle)) ctx->NotifyPendingDisplayChange();
}

JNIEXPORT jstring JNICALL UU_JNI(nOnRemoteVideoSize)(
    JNIEnv* env, jclass, jlong handle, jint width, jint height) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnRemoteVideoSize(width, height) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nResetViewportZoom)(JNIEnv* env, jclass, jlong handle) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->ResetViewportZoom() : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nSetControlMode)(
    JNIEnv* env, jclass, jlong handle, jint mode, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->SetControlMode(mode, now_ms) : "[]");
}

JNIEXPORT jint JNICALL UU_JNI(nGetControlMode)(JNIEnv*, jclass, jlong handle) {
  auto* ctx = Ctx(handle);
  return ctx ? ctx->GetControlMode() : 0;
}

JNIEXPORT jstring JNICALL UU_JNI(nSetKeymappingEnabled)(
    JNIEnv* env, jclass, jlong handle, jboolean enabled, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->SetKeymappingEnabled(enabled, now_ms) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nSetViewOnly)(
    JNIEnv* env, jclass, jlong handle, jboolean view_only, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->SetViewOnly(view_only, now_ms) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnPauseOrBackground)(
    JNIEnv* env, jclass, jlong handle, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnPauseOrBackground(now_ms) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnTouchEvent)(
    JNIEnv* env, jclass, jlong handle, jint action, jint changed_id, jfloatArray packed_points,
    jint point_count, jlong now_ms) {
  auto* ctx = Ctx(handle);
  if (!ctx) return ToJStr(env, "[]");
  std::vector<float> buf;
  int n = 0;
  if (packed_points && point_count > 0) {
    n = std::min<int>(point_count, 10);
    buf.resize(static_cast<std::size_t>(n * 4));
    env->GetFloatArrayRegion(packed_points, 0, n * 4, buf.data());
  }
  return ToJStr(env, ctx->OnTouchEvent(action, changed_id, buf.empty() ? nullptr : buf.data(), n,
                                       now_ms));
}

JNIEXPORT jstring JNICALL UU_JNI(nOnVirtualMouseMove)(
    JNIEnv* env, jclass, jlong handle, jfloat dx, jfloat dy) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnVirtualMouseMove(dx, dy) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnVirtualMouseButton)(
    JNIEnv* env, jclass, jlong handle, jint button, jboolean down) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnVirtualMouseButton(button, down) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnVirtualMouseScroll)(
    JNIEnv* env, jclass, jlong handle, jfloat dy) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnVirtualMouseScroll(dy) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnVirtualMouseHidden)(JNIEnv* env, jclass, jlong handle) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnVirtualMouseHidden() : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnPhysicalMouse)(
    JNIEnv* env, jclass, jlong handle, jint kind, jint device_id, jfloat a, jfloat b,
    jboolean flag) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnPhysicalMouse(kind, device_id, a, b, flag) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnPhysicalKeyAndroid)(
    JNIEnv* env, jclass, jlong handle, jint device_id, jint key_code, jboolean down,
    jboolean repeat) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnPhysicalKeyAndroid(device_id, key_code, down, repeat) : "[]");
}

JNIEXPORT void JNICALL UU_JNI(nSetPhysicalKeySettings)(
    JNIEnv*, jclass, jlong handle, jboolean rctrl_win, jboolean ralt_esc, jboolean alt_caps_tab) {
  if (auto* ctx = Ctx(handle)) ctx->SetPhysicalKeySettings(rctrl_win, ralt_esc, alt_caps_tab);
}

JNIEXPORT jstring JNICALL UU_JNI(nOnDeviceDisconnected)(
    JNIEnv* env, jclass, jlong handle, jint device_id) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnDeviceDisconnected(device_id) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nSetKeyboardOcclusion)(
    JNIEnv* env, jclass, jlong handle, jint top_px) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->SetKeyboardOcclusion(top_px) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nSetComboMode)(
    JNIEnv* env, jclass, jlong handle, jboolean enabled) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->SetComboMode(enabled) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nGetKeyboardModifierState)(JNIEnv* env, jclass, jlong handle) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->GetKeyboardModifierStateJson() : "{}");
}

JNIEXPORT jstring JNICALL UU_JNI(nOnScreenKey)(
    JNIEnv* env, jclass, jlong handle, jstring key_name, jboolean down, jboolean lock_gesture) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnScreenKey(JStr(env, key_name), down, lock_gesture) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nExecuteShortcut)(
    JNIEnv* env, jclass, jlong handle, jstring canonical_chord) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->ExecuteShortcut(JStr(env, canonical_chord)) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nTriggerSystemAction)(
    JNIEnv* env, jclass, jlong handle, jint kind) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->TriggerSystemAction(kind) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nLoadVkPlan)(
    JNIEnv* env, jclass, jlong handle, jstring plan_json) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->LoadVkPlan(JStr(env, plan_json)) : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nGetActiveVkPlanJson)(JNIEnv* env, jclass, jlong handle) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->GetActiveVkPlanJson() : "{}");
}

JNIEXPORT void JNICALL UU_JNI(nSetVkGlobalSettings)(
    JNIEnv*, jclass, jlong handle, jint opacity, jfloat scale, jint cam_sens, jboolean pinch,
    jboolean vibrate) {
  if (auto* ctx = Ctx(handle)) ctx->SetVkGlobalSettings(opacity, scale, cam_sens, pinch, vibrate);
}

JNIEXPORT jstring JNICALL UU_JNI(nOnVkTouch)(
    JNIEnv* env, jclass, jlong handle, jint action, jint widget_id, jfloat x, jfloat y, jfloat dx,
    jfloat dy, jfloat wheel_radius, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->OnVkTouch(action, widget_id, x, y, dx, dy, wheel_radius, now_ms)
                         : "[]");
}

JNIEXPORT jstring JNICALL UU_JNI(nGetVkRuntimeStatus)(
    JNIEnv* env, jclass, jlong handle, jlong now_ms) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->GetVkRuntimeStatusJson(now_ms) : "{}");
}

JNIEXPORT void JNICALL UU_JNI(nSetAllVkWidgetsVisible)(
    JNIEnv*, jclass, jlong handle, jboolean visible) {
  if (auto* ctx = Ctx(handle)) ctx->SetAllVkWidgetsVisible(visible);
}

JNIEXPORT void JNICALL UU_JNI(nCollapseAllVkFolders)(JNIEnv*, jclass, jlong handle) {
  if (auto* ctx = Ctx(handle)) ctx->CollapseAllVkFolders();
}

JNIEXPORT jstring JNICALL UU_JNI(nTick)(
    JNIEnv* env, jclass, jlong handle, jlong now_ms, jlongArray out_next_wake) {
  auto* ctx = Ctx(handle);
  if (!ctx) return ToJStr(env, "[]");
  int64_t next_ms = 0;
  std::string out = ctx->Tick(now_ms, &next_ms);
  if (out_next_wake && env->GetArrayLength(out_next_wake) > 0) {
    jlong v = static_cast<jlong>(next_ms);
    env->SetLongArrayRegion(out_next_wake, 0, 1, &v);
  }
  return ToJStr(env, out);
}

JNIEXPORT jstring JNICALL UU_JNI(nGetStaticCatalogJson)(JNIEnv* env, jclass, jstring platform_str) {
  return ToJStr(env, UuBridgeContext::GetStaticCatalogJson(JStr(env, platform_str)));
}

JNIEXPORT jstring JNICALL UU_JNI(nGetBuiltinVkPlanCatalogJson)(JNIEnv* env, jclass) {
  return ToJStr(env, UuBridgeContext::GetBuiltinVkPlanCatalogJson());
}

JNIEXPORT jstring JNICALL UU_JNI(nGetBuiltinVkPlanJson)(JNIEnv* env, jclass, jstring plan_id) {
  return ToJStr(env, UuBridgeContext::GetBuiltinVkPlanJson(JStr(env, plan_id)));
}

JNIEXPORT jstring JNICALL UU_JNI(nFormatChord)(
    JNIEnv* env, jclass, jstring canonical_chord, jstring platform_str) {
  return ToJStr(env, UuBridgeContext::FormatChord(JStr(env, canonical_chord),
                                                  JStr(env, platform_str)));
}

JNIEXPORT jstring JNICALL UU_JNI(nComputeWheelGeometryJson)(
    JNIEnv* env, jclass, jint rate, jfloat scale, jfloat density, jint slot_count_n) {
  return ToJStr(env,
                UuBridgeContext::ComputeWheelGeometryJson(rate, scale, density, slot_count_n));
}

JNIEXPORT jstring JNICALL UU_JNI(nComputeTableGeometryJson)(
    JNIEnv* env, jclass, jint rate, jfloat scale, jfloat density, jint slot_count_n,
    jint non_empty_k) {
  return ToJStr(env, UuBridgeContext::ComputeTableGeometryJson(rate, scale, density, slot_count_n,
                                                               non_empty_k));
}

JNIEXPORT jint JNICALL UU_JNI(nCompute8WayDirectionMask)(
    JNIEnv*, jclass, jfloat dx, jfloat dy, jfloat outer_radius_px, jfloat deadzone_ratio) {
  return static_cast<jint>(
      UuBridgeContext::Compute8WayDirectionMask(dx, dy, outer_radius_px, deadzone_ratio));
}

JNIEXPORT jstring JNICALL UU_JNI(nAndroidKeyCodeToUiName)(
    JNIEnv* env, jclass, jlong handle, jint android_code) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->AndroidKeyCodeToUiName(android_code) : "");
}

JNIEXPORT jstring JNICALL UU_JNI(nMacroDraftCommand)(
    JNIEnv* env, jclass, jlong handle, jstring cmd_json) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->MacroDraftCommand(JStr(env, cmd_json)) : "{}");
}

JNIEXPORT jstring JNICALL UU_JNI(nFolderDraftCommand)(
    JNIEnv* env, jclass, jlong handle, jstring cmd_json) {
  auto* ctx = Ctx(handle);
  return ToJStr(env, ctx ? ctx->FolderDraftCommand(JStr(env, cmd_json)) : "{}");
}

}  // extern "C"
