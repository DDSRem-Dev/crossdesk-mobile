#include <cassert>
#include <cmath>
#include <iostream>
#include <string>
#include <unordered_map>
#include <vector>

#include <nlohmann/json.hpp>

#include "uu_session/uu_embedded_data.h"
#include "uu_session/uu_folder_engine.h"
#include "uu_session/uu_gesture_arbiter.h"
#include "uu_session/uu_keymap_ledger.h"
#include "uu_session/uu_macro_engine.h"
#include "uu_session/uu_remote_file_browser.h"
#include "uu_session/uu_session_facade.h"
#include "uu_session/uu_viewport.h"
#include "uu_session/uu_vk_engine.h"
#include "uu_session/uu_vk_presets.h"

using namespace crossdesk::uu;

namespace {

void Require(bool cond, const char* expr, int line) {
  if (!cond) {
    std::cerr << "Require failed at line " << line << ": " << expr << "\n";
    std::abort();
  }
}
#define REQUIRE(expr) Require((expr), #expr, __LINE__)

void AssertNear(float actual, float expected, float eps = 1e-4f) {
  if (std::abs(actual - expected) > eps) {
    std::cerr << "AssertNear failed: actual=" << actual << " expected=" << expected << "\n";
    std::abort();
  }
}

void TestViewportAndCoordinates() {
  UuViewport vp;
  DeviceMetrics dm;
  dm.density = 3.0f;
  dm.scaled_touch_slop_px = 24.0f;
  dm.container_width_px = 2400;
  dm.container_height_px = 1080;  // Ultrawide phone showing 16:9 (1920x1080) with 240px left/right bars
  dm.remote_frame_width = 1920;
  dm.remote_frame_height = 1080;
  vp.SetDeviceMetrics(dm);

  // Taps inside letterbox black bars (x=100 < 240, x=2300 > 2160) must be strictly rejected!
  assert(!vp.ScreenToNormalizedDesktop(100.0f, 540.0f).has_value());
  assert(!vp.ScreenToNormalizedDesktop(2300.0f, 540.0f).has_value());

  // Center tap maps to (0.5, 0.5)
  auto center = vp.ScreenToNormalizedDesktop(1200.0f, 540.0f);
  assert(center.has_value());
  AssertNear(center->first, 0.5f);
  AssertNear(center->second, 0.5f);

  // Scale bounds [0.8, 6.0]: out-of-range discarded, < 1.0 springs back on Finish
  REQUIRE(!vp.ApplyPinchScaleFactor(0.75f, 1200.0f, 540.0f));
  REQUIRE(vp.ApplyPinchScaleFactor(0.85f, 1200.0f, 540.0f));
  AssertNear(vp.Snapshot().scale, 0.85f);
  vp.FinishScaleOrPanGesture();
  AssertNear(vp.Snapshot().scale, 1.0f);

  REQUIRE(vp.ApplyPinchScaleFactor(3.0f, 1200.0f, 540.0f));
  REQUIRE(!vp.ApplyPinchScaleFactor(2.5f, 1200.0f, 540.0f));  // 7.5 > 6.0 -> discarded!
  AssertNear(vp.Snapshot().scale, 3.0f);

  // Space B percentage round-trip
  auto [lx, ty] = UuViewport::VkPercentToTopLeftPx(25.0f, 75.0f, 100.0f, 100.0f, 2000.0f, 1000.0f);
  AssertNear(lx, 450.0f);
  AssertNear(ty, 700.0f);
  auto [rx, ry] = UuViewport::VkTopLeftPxToPercent(lx, ty, 100.0f, 100.0f, 2000.0f, 1000.0f);
  AssertNear(rx, 25.0f);
  AssertNear(ry, 75.0f);
}

void TestKeyMapperAndReleaseLedger() {
  UuKeyMapper km;
  ReleaseLedger ledger;
  std::vector<OutboundCommand> out;

  // Greedy longest-canonical-name parser handles "+ =" key inside shortcut!
  auto vks_plus = km.ParseShortcutToWindowsVks("Ctrl+= +");
  assert(vks_plus.size() == 2);
  assert(vks_plus[0] == 0x11 && vks_plus[1] == 0xBB);

  // Invalid token rejects entire shortcut
  assert(km.ParseShortcutToWindowsVks("Ctrl+NO_SUCH_KEY").empty());

  // Platform display alias formatting
  assert(UuKeyMapper::FormatChordForPlatform("Win+Alt+Esc", crossdesk::HostPlatform::MacOS) ==
         "Cmd+Opt+Esc");
  assert(UuKeyMapper::FormatChordForPlatform("Win+D", crossdesk::HostPlatform::Windows) ==
         "Win+D");

  // Combo mode sticky modifier -> single key -> auto-releases modifier while keeping Combo ON (Report 28!)
  EnhancementSwitches sw{};
  km.SetComboModeEnabled(true, ledger, out);
  km.OnScreenKeyTouchDown("Ctrl", ledger, out);
  assert(out.empty());  // TouchDown in combo mode does not press modifier yet
  km.OnScreenKeyTouchUp("Ctrl", false, sw, ledger, out);
  assert(km.IsModifierLatched("Ctrl"));
  assert(ledger.IsWireKeyHeld(0x11));

  out.clear();
  km.OnScreenKeyTouchDown("A", ledger, out);
  km.OnScreenKeyTouchUp("A", false, sw, ledger, out);
  assert(!km.IsModifierLatched("Ctrl"));
  assert(!ledger.IsWireKeyHeld(0x11));
  assert(!ledger.HasAnyHeld());
  assert(km.ComboModeEnabled());  // Checkbox stays checked!

  // D5 Persistent modifier lock
  sw.persistent_modifier_lock = true;
  out.clear();
  km.OnScreenKeyTouchUp("Shift", true /* lock gesture */, sw, ledger, out);
  assert(km.IsModifierPersistentLocked("Shift"));
  km.OnScreenKeyTouchDown("4", ledger, out);
  km.OnScreenKeyTouchUp("4", false, sw, ledger, out);
  assert(ledger.IsWireKeyHeld(0x10));  // Shift stays locked after pressing '4'!

  // Reference-counted ReleaseLedger: physical + virtual holding same VK only emits 1 down and 1 final up
  ReleaseLedger ref_ledger;
  auto c1 = ref_ledger.AcquireKey(InputSourceKind::PhysicalKeyboard, 1, 59, 0x10);
  auto c2 = ref_ledger.AcquireKey(InputSourceKind::VkSingleOrMouse, 2, 0x10, 0x10);
  assert(c1.has_value() && !c2.has_value());
  auto r1 = ref_ledger.ReleaseKeySlot(InputSourceKind::PhysicalKeyboard, 1, 59);
  assert(!r1.has_value());
  auto r2 = ref_ledger.ReleaseKeySlot(InputSourceKind::VkSingleOrMouse, 2, 0x10);
  assert(r2.has_value());
  assert(!ref_ledger.HasAnyHeld());
}

void TestGestureArbiterAndWheelMath() {
  // Piecewise wheel formula (UU Spec §3.2): <20 -> ceil(a), 20..39.99 -> ceil(2a), >=40 -> ceil(4a)
  assert(UuGestureArbiter::ComputeTouchPiecewiseWheelDelta(10.2f, false) == 11);
  assert(UuGestureArbiter::ComputeTouchPiecewiseWheelDelta(25.0f, false) == 50);
  assert(UuGestureArbiter::ComputeTouchPiecewiseWheelDelta(-45.0f, false) == -180);
  assert(UuGestureArbiter::ComputeTouchPiecewiseWheelDelta(15.0f, true) == -15);

  UuSessionFacade session;
  DeviceMetrics dm;
  dm.container_width_px = 1920;
  dm.container_height_px = 1080;
  dm.remote_frame_width = 1920;
  dm.remote_frame_height = 1080;
  dm.scaled_touch_slop_px = 20.0f;
  session.UpdateDeviceMetrics(dm);
  session.DrainOutboundCommands();

  // Single tap (<300ms) -> left_down on UP, then left_up after [70, 100)ms
  TouchPointSample p0{0, 960.0f, 540.0f};
  session.OnTouchEvent(TouchEventAction::Down, 0, {p0}, 1000);
  session.OnTouchEvent(TouchEventAction::Up, 0, {}, 1080);
  assert(session.Ledger().IsMouseButtonHeld(LedgerMouseButton::Left));
  session.Tick(1200);
  assert(!session.Ledger().HasAnyHeld());
  session.DrainOutboundCommands();

  // Touch drag + 2nd finger short tap -> MUST release left drag before sending right click!
  session.OnTouchEvent(TouchEventAction::Down, 0, {{0, 500.0f, 500.0f}}, 2000);
  session.OnTouchEvent(TouchEventAction::Move, 0, {{0, 560.0f, 500.0f}}, 2040);
  assert(session.Ledger().IsMouseButtonHeld(LedgerMouseButton::Left));
  session.OnTouchEvent(TouchEventAction::Down, 1, {{0, 560.0f, 500.0f}, {1, 700.0f, 500.0f}},
                       2060);
  session.OnTouchEvent(TouchEventAction::Up, 1, {{0, 560.0f, 500.0f}}, 2120);
  assert(!session.Ledger().IsMouseButtonHeld(LedgerMouseButton::Left));
  assert(session.Ledger().IsMouseButtonHeld(LedgerMouseButton::Right));
  session.Tick(2250);
  session.OnTouchEvent(TouchEventAction::Up, 0, {}, 2260);
  assert(!session.Ledger().HasAnyHeld());
}

void TestMacroValidatorAndRunner() {
  // Exact Report 27 §10.2 & Report 21 DEX table assertions!
  MacroIntervalFieldValidator v(125);
  assert(v.OnTextChanged("abc") == "125");
  assert(v.OnTextChanged("0") == "0");
  assert(v.OnFocusLost() == "0");

  v.Reset(15);
  assert(v.OnTextChanged("") == "");
  assert(v.ModelValueMs() == 15);
  assert(v.OnFocusLost() == "15");  // Restores 15, NOT default 300!

  v.Reset(1);
  assert(v.OnTextChanged("12") == "12");
  assert(v.OnTextChanged("123") == "123");
  assert(v.OnTextChanged("1234") == "1234");
  assert(v.OnTextChanged("12345") == "12345");
  assert(v.OnTextChanged("123456") == "12345");  // 6th digit rejected back to 12345, NOT clamped to 99999!

  v.Reset(9);
  assert(v.OnTextChanged("99999") == "99999");
  assert(v.OnTextChanged("999999") == "99999");

  v.Reset(300);
  assert(v.OnTextChanged("0000012") == "0000012");  // 7 chars preserved while focused!
  assert(v.OnFocusLost() == "12");                  // Normalized on blur!

  // Macro draft orphan-delay removal & >=12 steps support
  MacroEditorDraft draft;
  draft.AssignKeyToSelected("A", "A");
  std::string toast;
  for (int i = 1; i < 14; ++i) {
    assert(draft.InsertSuccessorAfterSelected(&toast));
    // While placeholder is unfilled, selecting step 0 must fail with exact toast
    assert(!draft.SelectStep(0, &toast));
    assert(toast == "请先编辑当前按键");
    draft.AssignKeyToSelected("A", "A");
  }
  assert(draft.CanSave());
  assert(draft.Steps().size() == 27);  // 14 keys + 13 delays
  draft.DeleteKeyStepAt(0);
  assert(draft.Steps().size() == 25);  // Head key + adjacent delay both removed!
  assert(draft.Steps()[0].action != MacroStepAction::Delay);
}

void TestFolderGeometryAndSlotGuards() {
  // Exact Report 26 §6.1 host fixture assertions (density = 1.0f)!
  {
    auto m = UuFolderGeometry::ComputeWheelMetrics(5, 0.5f, 1.0f, 4);
    AssertNear(m.effective_rate_h, -0.491f, 1e-6f);
    assert(m.capped_n_px == 71 && m.uncapped_o_px == 71);
    assert(m.current_size_s_px == 72);
    assert(m.outer_radius_i_px == 31 && m.inner_radius_j_px == 10 && m.icon_radius_k_px == 9);
    AssertNear(
        UuFolderGeometry::ComputeInterpolatedFloatP(86, 320, 5, 0.5f, 7.0f, 32.0f),
        5.03815794f, 1e-5f);
  }
  {
    auto m = UuFolderGeometry::ComputeWheelMetrics(5, 1.0f, 1.0f, 5);
    AssertNear(m.effective_rate_h, 5.0f, 1e-6f);
    assert(m.capped_n_px == 139 && m.uncapped_o_px == 139);
    assert(m.current_size_s_px == 140);
    assert(m.outer_radius_i_px == 65 && m.inner_radius_j_px == 21 && m.icon_radius_k_px == 20);
    // 5-slot center angles MUST be {306, 18, 90, 162, 234} (Report 27 §11.5)!
    assert(m.sectors.size() == 5);
    AssertNear(m.sectors[0].center_angle_deg, 306.0f);
    AssertNear(m.sectors[1].center_angle_deg, 18.0f);
    AssertNear(m.sectors[2].center_angle_deg, 90.0f);
    AssertNear(m.sectors[3].center_angle_deg, 162.0f);
    AssertNear(m.sectors[4].center_angle_deg, 234.0f);
  }
  {
    auto m = UuFolderGeometry::ComputeWheelMetrics(5, 2.0f, 1.0f, 6);
    AssertNear(m.effective_rate_h, 15.983f, 1e-5f);
    assert(m.capped_n_px == 139 && m.uncapped_o_px == 274);
    assert(m.current_size_s_px == 274);
    assert(m.outer_radius_i_px == 132 && m.inner_radius_j_px == 42 && m.icon_radius_k_px == 20);
  }
  {
    auto m = UuFolderGeometry::ComputeWheelMetrics(20, 2.0f, 1.0f, 2);
    AssertNear(m.effective_rate_h, 45.983f, 1e-4f);
    assert(m.capped_n_px == 324 && m.uncapped_o_px == 644);
    assert(m.current_size_s_px == 644);
    assert(m.outer_radius_i_px == 317 && m.inner_radius_j_px == 103 && m.icon_radius_k_px == 51);
  }

  // FolderEditorModel [A, S] -> Add empty slot -> [A, empty, S] -> Delete slot A -> [empty, S] (N=2, K=1)!
  FolderEditorModel table(FolderKind::Table);
  assert(table.ToggleInitialCandidate(1, "A", "A"));
  assert(table.ToggleInitialCandidate(2, "S", "S"));
  assert(table.CanEnterArrangementPage());
  table.EnterArrangementFromInitialSelection();
  assert(table.SlotCountN() == 2 && table.NonEmptyKeyCountK() == 2);

  std::string toast;
  table.SelectSlot(0);
  assert(!table.CanDeleteSelectedSlot());  // N=2 cannot delete slot
  assert(table.AddEmptySlotAfterSelected(&toast));
  assert(toast == "栏位已添加");
  assert(table.SlotCountN() == 3 && table.VisualCellCountM() == 4);
  assert(table.SelectedSlot().value() == 1 && table.Slots()[1].is_empty);

  // Now delete slot 0 ('A') -> legally yields [empty, S] (N=2, K=1)!
  table.SelectSlot(0);
  assert(table.DeleteSelectedSlot(&toast));
  assert(toast == "栏位已移除");
  assert(table.SlotCountN() == 2 && table.NonEmptyKeyCountK() == 1);
  assert(table.Slots()[0].is_empty && table.Slots()[1].label == "S");
}

void TestVkEngine8WayAndDefaultPlan() {
  auto plan = UuVkEngine::LoadDefaultPlan();
  assert(!plan.widgets.empty());

  // 8-way sector masks: R=4, DR=12, D=8, DL=9, L=1, UL=3, U=2, UR=6
  assert(UuVkEngine::Compute8WayDirectionMask(50.0f, 0.0f, 100.0f, 0.1f) == 4);
  assert(UuVkEngine::Compute8WayDirectionMask(-50.0f, 0.0f, 100.0f, 0.1f) == 1);
  assert(UuVkEngine::Compute8WayDirectionMask(0.0f, -50.0f, 100.0f, 0.1f) == 2);
  assert(UuVkEngine::Compute8WayDirectionMask(0.0f, 50.0f, 100.0f, 0.1f) == 8);
  assert(UuVkEngine::Compute8WayDirectionMask(40.0f, -40.0f, 100.0f, 0.1f) == (2 | 4));
  assert(UuVkEngine::Compute8WayDirectionMask(5.0f, 0.0f, 100.0f, 0.1f) == 0);  // Inside deadzone
}

void TestTouchCursorSafetyZoneRotationAndKeyboard() {
  // 1. Touch mode tap emits ViewportUpdated and moves local cursor to tapped point
  {
    UuSessionFacade session;
    DeviceMetrics dm;
    dm.density = 3.0f;
    dm.scaled_touch_slop_px = 24.0f;
    dm.container_width_px = 1179;
    dm.container_height_px = 2556;  // iPhone 15 Pro portrait (393x852 @3x)
    dm.remote_frame_width = 1920;
    dm.remote_frame_height = 1080;
    session.UpdateDeviceMetrics(dm);
    session.DrainOutboundCommands();

    const auto init_snap = session.Viewport().Snapshot();
    const float tap_x = init_snap.frame_left_px + init_snap.frame_width_px * 0.25f;
    const float tap_y = init_snap.frame_top_px + init_snap.frame_height_px * 0.75f;
    session.OnTouchEvent(TouchEventAction::Down, 0, {{0, tap_x, tap_y}}, 100);
    session.OnTouchEvent(TouchEventAction::Up, 0, {}, 160);
    auto cmds = session.DrainOutboundCommands();
    bool got_vp_update = false;
    for (const auto& c : cmds) {
      if (c.kind == OutboundCommand::Kind::ViewportUpdated) {
        got_vp_update = true;
        AssertNear(c.viewport.cursor_norm_u, 0.25f, 1e-3f);
        AssertNear(c.viewport.cursor_norm_v, 0.75f, 1e-3f);
      }
    }
    assert(got_vp_update);
  }

  // 2. 10% outside-canvas safety zone on all 4 sides + mouse edge-pull at 1x
  {
    UuViewport vp;
    DeviceMetrics dm;
    dm.density = 3.0f;
    dm.container_width_px = 2556;
    dm.container_height_px = 1179;  // Landscape
    dm.remote_frame_width = 1920;
    dm.remote_frame_height = 1080;
    vp.SetDeviceMetrics(dm);

    // Push mouse cursor down to bottom edge at 1x -> lifts canvas bottom 10% off screen bottom
    vp.SetCursorNormalized(0.5f, 0.95f);
    vp.MoveCursorByScreenDelta(0.0f, 300.0f);
    auto snap = vp.Snapshot();
    AssertNear(snap.frame_top_px + snap.frame_height_px, 1179.0f * 0.90f, 1.5f);

    // Zoom 2x and pan far left -> left edge pulls 10% inward from left screen border
    vp.ResetZoom();
    assert(vp.ApplyPinchScaleFactor(2.0f, 1278.0f, 589.5f));
    vp.ApplyPanDelta(5000.0f, 0.0f, true);
    snap = vp.Snapshot();
    AssertNear(snap.frame_left_px, 2556.0f * 0.10f, 1.5f);

    // Pan far right -> right edge pulls 10% inward from right screen border
    vp.ApplyPanDelta(-10000.0f, 0.0f, true);
    snap = vp.Snapshot();
    AssertNear(snap.frame_left_px + snap.frame_width_px, 2556.0f * 0.90f, 1.5f);

    // 3. Auto-rotation Landscape -> Portrait resets zoom/pan and refits canvas cleanly
    DeviceMetrics portrait = dm;
    portrait.container_width_px = 1179;
    portrait.container_height_px = 2556;
    portrait.safe_inset_top = 177;  // 59pt @3x
    vp.SetDeviceMetrics(portrait);
    snap = vp.Snapshot();
    AssertNear(snap.scale, 1.0f);
    AssertNear(snap.translation_x_px, 0.0f);
    AssertNear(snap.translation_y_px, 0.0f);
    AssertNear(snap.frame_width_px, 1179.0f, 1.0f);

    // 4. Portrait keyboard open lifts unzoomed desktop cleanly above keyboard_top
    vp.SetKeyboardOcclusionTop(1500, true);
    snap = vp.Snapshot();
    assert(snap.frame_top_px >= 177.0f);
    assert(snap.frame_top_px + snap.frame_height_px <= 1500.0f);

    // Closing keyboard restores centered position
    vp.SetKeyboardOcclusionTop(0, true);
    snap = vp.Snapshot();
    AssertNear(snap.translation_y_px, 0.0f, 1.0f);
  }

  // 5. macOS ShowDesktop emits balanced extended VK_F11 (0x7A) for native Mission Control Show Desktop;
  //    Windows emits Win+D (0x5B + 0x44)
  {
    UuSessionFacade mac_session;
    mac_session.SetHostCapabilities(crossdesk::HostPlatform::MacOS, true, true, false, true, false);
    mac_session.TriggerSystemAction(SystemActionKind::ShowDesktop);
    auto cmds = mac_session.DrainOutboundCommands();
    assert(cmds.size() == 2);
    assert(cmds[0].kind == OutboundCommand::Kind::SendWireAction &&
           cmds[0].wire_action.type == crossdesk::ControlType::keyboard &&
           cmds[0].wire_action.k.key_value == 0x7A &&
           cmds[0].wire_action.k.scan_code == 0x57 &&
           cmds[0].wire_action.k.extended &&
           cmds[0].wire_action.k.flag == crossdesk::KeyFlag::key_down);
    assert(cmds[1].kind == OutboundCommand::Kind::SendWireAction &&
           cmds[1].wire_action.type == crossdesk::ControlType::keyboard &&
           cmds[1].wire_action.k.key_value == 0x7A &&
           cmds[1].wire_action.k.scan_code == 0x57 &&
           cmds[1].wire_action.k.extended &&
           cmds[1].wire_action.k.flag == crossdesk::KeyFlag::key_up);
    assert(!mac_session.Ledger().HasAnyHeld());

    UuSessionFacade win_session;
    win_session.SetHostCapabilities(crossdesk::HostPlatform::Windows, true, true, false, true, false);
    win_session.TriggerSystemAction(SystemActionKind::ShowDesktop);
    auto win_cmds = win_session.DrainOutboundCommands();
    bool saw_win = false, saw_d = false;
    for (const auto& c : win_cmds) {
      if (c.kind == OutboundCommand::Kind::SendWireAction &&
          c.wire_action.type == crossdesk::ControlType::keyboard) {
        if (c.wire_action.k.key_value == 0x5B) saw_win = true;
        if (c.wire_action.k.key_value == 0x44) saw_d = true;
      }
    }
    assert(saw_win && saw_d);
    assert(!win_session.Ledger().HasAnyHeld());
  }

  // 6. All docked PC keyboard punctuation/arrows/modifiers & floating numpad keys map to valid VKs
  {
    UuKeyMapper km;
    const char* docked_keys[] = {
        "Esc", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "Back",
        "Tab", "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "Del",
        "Caps Lock", "A", "S", "D", "F", "G", "H", "J", "K", "L", "Enter",
        "Shift", "Z", "X", "C", "V", "B", "N", "M", "Up", "Down", "Left", "Right",
        "Ctrl", "Win", "Alt", "Space",
        "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12",
        "Ins", "Home", "PgUp", "End", "PgDn", "PrtScr", "ScrLK", "Pause",
        "`", "-", "=", "[", "]", "\\", ";", "'", ",", ".", "/"
    };
    for (const char* k : docked_keys) {
      assert(km.UiKeyNameToWindowsVk(k) > 0);
    }
    assert(km.UiKeyNameToWindowsVk("-") == 0xBD);
    assert(km.UiKeyNameToWindowsVk(".") == 0xBE);
    assert(km.UiKeyNameToWindowsVk("/") == 0xBF);
    assert(km.UiKeyNameToWindowsVk("`") == 0xC0);
    assert(km.UiKeyNameToWindowsVk("[") == 0xDB);
    assert(km.UiKeyNameToWindowsVk("]") == 0xDD);
    assert(km.UiKeyNameToWindowsVk("\\") == 0xDC);
    assert(km.UiKeyNameToWindowsVk(";") == 0xBA);
    assert(km.UiKeyNameToWindowsVk("'") == 0xDE);
    assert(km.UiKeyNameToWindowsVk(",") == 0xBC);
    assert(km.UiKeyNameToWindowsVk("=") == 0xBB);
    assert(km.AndroidKeyCodeToUiName(160) == "NumEnter");
    assert(km.UiKeyNameToWindowsVk("NumEnter") == 0x0D);
    assert(km.UiKeyNameToWindowsVk(km.AndroidKeyCodeToUiName(154)) == 0x6F);
    assert(km.UiKeyNameToWindowsVk(km.AndroidKeyCodeToUiName(156)) == 0x6D);
    assert(km.UiKeyNameToWindowsVk(km.AndroidKeyCodeToUiName(158)) == 0x6E);
  }
}

void TestBuiltinVkPresetLibraryAnd3DView() {
  std::size_t count = 0;
  const auto* tbl = crossdesk::uu::presets::GetBuiltinVkPresetTable(&count);
  assert(tbl != nullptr && count >= 490);

  const std::string cat_json = crossdesk::uu::presets::GetBuiltinVkPresetCatalogJson();
  auto cat_arr = nlohmann::json::parse(cat_json, nullptr, false);
  assert(cat_arr.is_array() && cat_arr.size() == count);

  UuKeyMapper km;
  std::size_t total_widgets = 0;
  std::size_t total_folders = 0;
  std::size_t total_folder_children = 0;
  std::size_t total_function_keys = 0;
  std::size_t total_3d_plans = 0;

  for (std::size_t i = 0; i < count; ++i) {
    const std::string raw = crossdesk::uu::presets::GetBuiltinVkPresetJson(tbl[i].plan_id);
    assert(!raw.empty());
    auto doc_opt = UuVkEngine::ParsePlanJson(raw, tbl[i].plan_id);
    assert(doc_opt.has_value());
    const auto& doc = *doc_opt;
    assert(doc.plan_id == tbl[i].plan_id);
    assert(!doc.widgets.empty());
    if (doc.game_view_control.has_value() && doc.game_view_control->is_open) {
      ++total_3d_plans;
    }

    std::unordered_map<int32_t, std::string> id_to_type;
    for (const auto& w : doc.widgets) {
      assert(w.id > 0);
      assert(id_to_type.find(w.id) == id_to_type.end());
      id_to_type[w.id] = w.type;
      ++total_widgets;
      if (w.type == "collection_round" || w.type == "collection_table") {
        ++total_folders;
      } else if (w.type == "function_key") {
        ++total_function_keys;
      } else if (w.type == "single_key") {
        const bool special = (w.label == "MOUSE_PRIMARY" || w.label == "MOUSE_SECONDARY" ||
                              w.label == "MOUSE_TERTIARY" || w.label == "visibility_switch" ||
                              w.label == "keyboard_switch" || w.label == "right_mouse_mode" ||
                              w.label == "quick_zoom");
        if (!special) {
          assert(km.UiKeyNameToWindowsVk(w.label) > 0);
        }
      } else if (w.type == "combination_key") {
        const auto targets = km.ParseVkCombinationTargets(w.label);
        assert(!targets.empty());
      }
    }

    for (const auto& w : doc.widgets) {
      if (w.owner_folder_id.has_value()) {
        auto it = id_to_type.find(*w.owner_folder_id);
        assert(it != id_to_type.end());
        assert(it->second == "collection_round" || it->second == "collection_table");
        ++total_folder_children;
      }
    }
  }
  assert(total_widgets > 10000);
  assert(total_folders > 400);
  assert(total_folder_children > 2500);
  assert(total_function_keys > 50);
  assert(total_3d_plans > 350);

  // Verify raw UU string widget IDs + string owner_id + null game_view_control fields parse cleanly
  const std::string raw_uu_string_ids = R"({
    "config_info": {"name": "RawImportTest", "source": "custom"},
    "game_view_control": {
      "is_open": true,
      "game_touch_forbidden": false,
      "config": {"sensitivity_x": 4.0, "sensitivity_y": 3.0, "zone": "full"},
      "in_scene": {"drag": {"enable": true, "type": "right", "mouse_move": null, "move_to_click": null}}
    },
    "virtual_keys": [
      {"id": "f_abc", "type": "collection_round", "label": "collection_round", "display_name": "", "description": "技能",
       "icon": {"visibility": true, "radius": 20, "position": {"layout": "global", "rel_x": 80, "rel_y": 60}},
       "extra": {"round_part": 4}},
      {"id": "k_xyz", "type": "single_key", "label": "DELETE", "display_name": "Del", "description": "拆除",
       "icon": {"visibility": true, "radius": 18, "position": {"layout": "global", "rel_x": 80, "rel_y": 60}},
       "collection_info": {"owner_id": "f_abc", "index": 0}},
      {"id": "fn_z", "type": "function_key", "label": "quick_zoom", "display_name": "放大", "description": "",
       "icon": {"visibility": true, "radius": 18, "position": {"layout": "global", "rel_x": 90, "rel_y": 20}},
       "extra": {"zoom_factor": 2.0}}
    ]
  })";
  auto parsed = UuVkEngine::ParsePlanJson(raw_uu_string_ids, "raw_test");
  assert(parsed.has_value());
  assert(parsed->widgets.size() == 3);
  assert(parsed->widgets[1].owner_folder_id.has_value());
  assert(*parsed->widgets[1].owner_folder_id == parsed->widgets[0].id);
  assert(parsed->widgets[1].label == "FORWARD_DEL");
  assert(parsed->game_view_control.has_value() && parsed->game_view_control->drag_type == "right");

  // Verify function_key quick_zoom + MMO right-drag game_view_control runtime execution
  UuSessionFacade facade;
  DeviceMetrics dm;
  dm.density = 3.0f;
  dm.container_width_px = 2400;
  dm.container_height_px = 1080;
  dm.remote_frame_width = 1920;
  dm.remote_frame_height = 1080;
  facade.UpdateDeviceMetrics(dm);
  facade.SetActiveVkPlan(*parsed);
  facade.SetKeymappingEnabled(true, 1000);
  facade.DrainOutboundCommands();

  facade.OnVkWidgetTouchDown(parsed->widgets[2].id, 2160.0f, 216.0f, 1010);
  facade.OnVkWidgetTouchUpOrCancel(parsed->widgets[2].id, false, 1060);
  auto zcmds = facade.DrainOutboundCommands();
  bool zoomed = false;
  for (const auto& c : zcmds) {
    if (c.kind == OutboundCommand::Kind::ViewportUpdated && c.viewport.scale > 1.5f) zoomed = true;
  }
  assert(zoomed);

  std::vector<TouchPointSample> pts{{1, 1600.0f, 540.0f, 1.0f}};
  facade.OnTouchEvent(TouchEventAction::Down, 1, pts, 1100);
  pts[0].x_px = 1660.0f;
  pts[0].y_px = 520.0f;
  facade.OnTouchEvent(TouchEventAction::Move, 1, pts, 1120);
  auto mcmds = facade.DrainOutboundCommands();
  bool saw_right_down = false, saw_rel_move = false;
  for (const auto& c : mcmds) {
    if (c.kind == OutboundCommand::Kind::SendWireAction &&
        c.wire_action.type == crossdesk::ControlType::mouse &&
        c.wire_action.m.flag == crossdesk::MouseFlag::right_down) {
      saw_right_down = true;
    }
    if (c.kind == OutboundCommand::Kind::SendRelativeMouse) {
      saw_rel_move = true;
    }
  }
  assert(saw_right_down && saw_rel_move);
  facade.OnTouchEvent(TouchEventAction::Up, 1, {}, 1150);
  auto ucmds = facade.DrainOutboundCommands();
  bool saw_right_up = false;
  for (const auto& c : ucmds) {
    if (c.kind == OutboundCommand::Kind::SendWireAction &&
        c.wire_action.type == crossdesk::ControlType::mouse &&
        c.wire_action.m.flag == crossdesk::MouseFlag::right_up) {
      saw_right_up = true;
    }
  }
  assert(saw_right_up);
  assert(!facade.Ledger().HasAnyHeld());
}

void TestRemoteFileBrowserParentNormalization() {
  std::vector<nlohmann::json> sent_packets;
  std::vector<nlohmann::json> events;

  UuRemoteFileBrowser browser(
      [&](const std::string& payload) {
        sent_packets.push_back(nlohmann::json::parse(payload));
        return true;
      },
      [&](const std::string& ev) { events.push_back(nlohmann::json::parse(ev)); });

  // 1. @roots should emit empty parent
  const uint32_t req_roots = browser.RequestList("@roots");
  assert(req_roots > 0 && sent_packets.size() == 1);
  const uint32_t wire_roots = sent_packets.back()["id"].get<uint32_t>();
  const std::string reply_roots = nlohmann::json({
      {"type", "file_browser"},
      {"version", 1},
      {"op", "reply"},
      {"id", wire_roots},
      {"ok", true},
      {"path", "@roots"},
      {"parent", "@roots"},
      {"entries", {{{"name", "/"}, {"directory", true}}}},
  }).dump();
  assert(browser.TryHandleControlPacket(reply_roots.data(), reply_roots.size()));
  assert(events.size() == 1);
  assert(events.back()["event"] == "list_result");
  assert(events.back()["parent"] == "");

  // 2. macOS root "/" where host reports parent == "/" must normalize parent to "@roots"
  const uint32_t req_mac_root = browser.RequestList("/");
  const uint32_t wire_mac_root = sent_packets.back()["id"].get<uint32_t>();
  const std::string reply_mac_root = nlohmann::json({
      {"type", "file_browser"},
      {"version", 1},
      {"op", "reply"},
      {"id", wire_mac_root},
      {"ok", true},
      {"path", "/"},
      {"parent", "/"},
      {"entries", {{{"name", "Users"}, {"directory", true}}}},
  }).dump();
  assert(browser.TryHandleControlPacket(reply_mac_root.data(), reply_mac_root.size()));
  assert(events.back()["path"] == "/");
  assert(events.back()["parent"] == "@roots");

  // 3. Windows drive root "C:\\" where host reports parent == "C:\\" must normalize to "@roots"
  const uint32_t req_win_root = browser.RequestList("C:\\");
  const uint32_t wire_win_root = sent_packets.back()["id"].get<uint32_t>();
  const std::string reply_win_root = nlohmann::json({
      {"type", "file_browser"},
      {"version", 1},
      {"op", "reply"},
      {"id", wire_win_root},
      {"ok", true},
      {"path", "C:\\"},
      {"parent", "C:\\"},
      {"entries", {{{"name", "Users"}, {"directory", true}}}},
  }).dump();
  assert(browser.TryHandleControlPacket(reply_win_root.data(), reply_win_root.size()));
  assert(events.back()["parent"] == "@roots");

  // 4. Nested path preserves true parent
  const uint32_t req_nested = browser.RequestList("/Users/rem/Desktop");
  const uint32_t wire_nested = sent_packets.back()["id"].get<uint32_t>();
  const std::string reply_nested = nlohmann::json({
      {"type", "file_browser"},
      {"version", 1},
      {"op", "reply"},
      {"id", wire_nested},
      {"ok", true},
      {"path", "/Users/rem/Desktop"},
      {"parent", "/Users/rem"},
      {"entries", nlohmann::json::array()},
  }).dump();
  assert(browser.TryHandleControlPacket(reply_nested.data(), reply_nested.size()));
  assert(events.back()["parent"] == "/Users/rem");
}

void TestV1712AndV1713ParityOptions() {
  // 1. Vertical scroll reversal (invert_wheel) affects virtual mouse and physical mouse scroll
  {
    UuSessionFacade f;
    f.SetHostCapabilities(crossdesk::HostPlatform::Windows, true, true, false, true, false);
    f.SetPointerOptions(false, false, false);
    f.OnPhysicalMouseScroll(0.0f, 1.0f);
    auto normal_cmds = f.DrainOutboundCommands();
    int normal_delta = 0;
    for (const auto& c : normal_cmds) {
      if (c.kind == OutboundCommand::Kind::SendWireAction &&
          c.wire_action.m.flag == crossdesk::MouseFlag::wheel_vertical) {
        normal_delta = c.wire_action.m.wheel_delta;
      }
    }
    assert(normal_delta == 120);

    f.SetPointerOptions(true, false, false);
    f.OnPhysicalMouseScroll(0.0f, 1.0f);
    auto inv_cmds = f.DrainOutboundCommands();
    int inv_delta = 0;
    for (const auto& c : inv_cmds) {
      if (c.kind == OutboundCommand::Kind::SendWireAction &&
          c.wire_action.m.flag == crossdesk::MouseFlag::wheel_vertical) {
        inv_delta = c.wire_action.m.wheel_delta;
      }
    }
    assert(inv_delta == -120);

    f.OnVirtualMouseScroll(20.0f);
    auto vm_cmds = f.DrainOutboundCommands();
    int vm_inv_delta = 0;
    for (const auto& c : vm_cmds) {
      if (c.kind == OutboundCommand::Kind::SendWireAction &&
          c.wire_action.m.flag == crossdesk::MouseFlag::wheel_vertical) {
        vm_inv_delta = c.wire_action.m.wheel_delta;
      }
    }
    assert(vm_inv_delta < 0);
  }

  // 2. Fixed picture suppresses edge panning; fixed mouse pointer pans zoomed canvas under cursor
  {
    UuSessionFacade f;
    DeviceMetrics dm;
    dm.density = 2.0f;
    dm.container_width_px = 1000;
    dm.container_height_px = 500;
    dm.remote_frame_width = 1920;
    dm.remote_frame_height = 1080;
    f.UpdateDeviceMetrics(dm);
    f.Viewport().ToggleQuickZoom(2.0f);
    f.DrainOutboundCommands();

    // fixed_picture = true -> pushing cursor toward edge must not pan tx
    f.SetPointerOptions(false, false, true);
    const float tx_before = f.Viewport().Snapshot().translation_x_px;
    f.OnVirtualMouseMove(600.0f, 0.0f);
    AssertNear(f.Viewport().Snapshot().translation_x_px, tx_before, 0.01f);

    // fixed_mouse_pointer = true -> dragging moves viewport opposite to drag
    f.SetPointerOptions(false, true, false);
    f.Viewport().SetCursorNormalized(0.5f, 0.5f);
    const float tx_pinned_before = f.Viewport().Snapshot().translation_x_px;
    f.OnVirtualMouseMove(50.0f, 0.0f);
    assert(f.Viewport().Snapshot().translation_x_px < tx_pinned_before - 10.0f);
  }

  // 3. Remote cursor sync works in ViewOnly & TriggerButtonClick emits mouse_click_compatibility
  {
    UuSessionFacade f;
    f.SetViewOnly(true, 100);
    f.DrainOutboundCommands();
    f.SyncRemoteCursorNormalized(0.25f, 0.75f);
    auto snap = f.Viewport().Snapshot();
    AssertNear(snap.cursor_norm_u, 0.25f, 0.001f);
    AssertNear(snap.cursor_norm_v, 0.75f, 0.001f);

    f.SetViewOnly(false, 200);
    f.DrainOutboundCommands();
    f.TriggerButtonClick(LedgerMouseButton::Left, 0.4f, 0.6f, false, 300);
    auto down_cmds = f.DrainOutboundCommands();
    bool saw_down = false;
    for (const auto& c : down_cmds) {
      if (c.kind == OutboundCommand::Kind::SendWireAction &&
          c.wire_action.m.flag == crossdesk::MouseFlag::left_down) {
        saw_down = true;
      }
    }
    assert(saw_down);
    f.Tick(500);
    auto up_cmds = f.DrainOutboundCommands();
    bool saw_compat_up = false;
    for (const auto& c : up_cmds) {
      if (c.kind == OutboundCommand::Kind::SendWireAction &&
          c.wire_action.m.flag == crossdesk::MouseFlag::left_up &&
          c.wire_action.mouse_click_compatibility) {
        saw_compat_up = true;
      }
    }
    assert(saw_compat_up);
  }
}

void TestAdaptiveVideoSizePreservesZoom() {
  UuViewport vp;
  DeviceMetrics dm;
  dm.density = 3.0f;
  dm.scaled_touch_slop_px = 24.0f;
  dm.container_width_px = 2556;
  dm.container_height_px = 1179;
  dm.remote_frame_width = 1920;
  dm.remote_frame_height = 1080;
  vp.SetDeviceMetrics(dm);
  vp.OnRemoteVideoSizeChanged(1920, 1080);

  REQUIRE(vp.ApplyPinchScaleFactor(2.5f, 1278.0f, 589.5f));
  vp.ApplyPanDelta(120.0f, -80.0f, true);
  const auto zoomed = vp.Snapshot();
  AssertNear(zoomed.scale, 2.5f);
  AssertNear(zoomed.translation_x_px, 120.0f, 0.5f);
  AssertNear(zoomed.translation_y_px, -80.0f, 0.5f);

  // Adaptive WebRTC/MiniRTC resolution steps (same 16:9 ratio, incl. macroblock-aligned 640x368)
  // MUST preserve user's zoom and pan!
  for (const auto [w, h] : std::vector<std::pair<int, int>>{
           {1280, 720}, {640, 368}, {1440, 810}, {1600, 900}, {1920, 1080}, {2560, 1440}}) {
    vp.OnRemoteVideoSizeChanged(w, h);
    auto snap = vp.Snapshot();
    AssertNear(snap.scale, 2.5f);
    AssertNear(snap.translation_x_px, 120.0f, 1.0f);
    AssertNear(snap.translation_y_px, -80.0f, 1.0f);
  }

  // Transient 0x0 container metrics or 0x0 remote size must never reset zoom
  DeviceMetrics zero_container = dm;
  zero_container.container_width_px = 0;
  zero_container.container_height_px = 0;
  vp.SetDeviceMetrics(zero_container);
  AssertNear(vp.Snapshot().scale, 2.5f);

  DeviceMetrics zero_remote = dm;
  zero_remote.remote_frame_width = 0;
  zero_remote.remote_frame_height = 0;
  vp.SetDeviceMetrics(zero_remote);
  AssertNear(vp.Snapshot().scale, 2.5f);
  REQUIRE(vp.Metrics().remote_frame_width == 2560 && vp.Metrics().remote_frame_height == 1440);

  // Explicit display/resolution switch MUST reset zoom
  vp.NotifyPendingDisplayOrResolutionChange();
  vp.OnRemoteVideoSizeChanged(1920, 1080);
  AssertNear(vp.Snapshot().scale, 1.0f);
  AssertNear(vp.Snapshot().translation_x_px, 0.0f);

  // Genuine remote aspect-ratio / orientation flip MUST reset zoom
  REQUIRE(vp.ApplyPinchScaleFactor(2.0f, 1278.0f, 589.5f));
  vp.OnRemoteVideoSizeChanged(1080, 1920);
  AssertNear(vp.Snapshot().scale, 1.0f);

  REQUIRE(vp.ApplyPinchScaleFactor(2.0f, 1278.0f, 589.5f));
  vp.OnRemoteVideoSizeChanged(1920, 1440);  // portrait -> 4:3 landscape
  AssertNear(vp.Snapshot().scale, 1.0f);
}

void TestPinchToSingleFingerPanContinuation() {
  for (SessionControlMode mode :
       {SessionControlMode::NormalTouch, SessionControlMode::NormalPointer}) {
    UuSessionFacade session;
    DeviceMetrics dm;
    dm.density = 3.0f;
    dm.scaled_touch_slop_px = 24.0f;
    dm.container_width_px = 2400;
    dm.container_height_px = 1080;
    dm.remote_frame_width = 1920;
    dm.remote_frame_height = 1080;
    session.UpdateDeviceMetrics(dm);
    session.SetControlMode(mode, 100);
    session.DrainOutboundCommands();

    // 1. Put 2 fingers down and pinch outward to zoom in (~2.0x)
    session.OnTouchEvent(TouchEventAction::Down, 1, {{1, 1000.0f, 540.0f}}, 1000);
    session.OnTouchEvent(TouchEventAction::Down, 2,
                         {{1, 1000.0f, 540.0f}, {2, 1400.0f, 540.0f}}, 1010);
    // Spread fingers apart beyond slop (vector angle 180 deg => Scale)
    session.OnTouchEvent(TouchEventAction::Move, 2,
                         {{1, 950.0f, 540.0f}, {2, 1450.0f, 540.0f}}, 1030);
    // Continue spreading to ~2x zoom while also shifting midpoint right by +40px
    session.OnTouchEvent(TouchEventAction::Move, 2,
                         {{1, 740.0f, 540.0f}, {2, 1740.0f, 540.0f}}, 1060);
    auto snap_after_pinch = session.Viewport().Snapshot();
    REQUIRE(snap_after_pinch.scale > 1.8f);
    AssertNear(snap_after_pinch.translation_x_px, 40.0f, 2.0f);
    session.DrainOutboundCommands();

    // 2. Lift finger 2 (secondary), keep finger 1 down -> immediately pan with finger 1!
    session.OnTouchEvent(TouchEventAction::Up, 2,
                         {{1, 740.0f, 540.0f}, {2, 1740.0f, 540.0f}}, 1080);
    session.OnTouchEvent(TouchEventAction::Move, 1, {{1, 860.0f, 480.0f}}, 1100);
    auto cmds_pan1 = session.DrainOutboundCommands();
    bool saw_vp_pan1 = false;
    bool saw_mouse_action = false;
    for (const auto& c : cmds_pan1) {
      if (c.kind == OutboundCommand::Kind::ViewportUpdated) saw_vp_pan1 = true;
      if (c.kind == OutboundCommand::Kind::SendWireAction) saw_mouse_action = true;
    }
    REQUIRE(saw_vp_pan1);
    REQUIRE(!saw_mouse_action);
    REQUIRE(!session.Ledger().HasAnyHeld());
    auto snap_after_pan1 = session.Viewport().Snapshot();
    AssertNear(snap_after_pan1.scale, snap_after_pinch.scale, 1e-3f);
    AssertNear(snap_after_pan1.translation_x_px, snap_after_pinch.translation_x_px + 120.0f, 1.5f);
    AssertNear(snap_after_pan1.translation_y_px, snap_after_pinch.translation_y_px - 60.0f, 1.5f);

    // 3. Put a 2nd finger (id=3) back down -> seamlessly resume pinch without re-classification!
    session.OnTouchEvent(TouchEventAction::Down, 3,
                         {{1, 860.0f, 480.0f}, {3, 1260.0f, 480.0f}}, 1120);
    session.OnTouchEvent(TouchEventAction::Move, 3,
                         {{1, 810.0f, 480.0f}, {3, 1410.0f, 480.0f}}, 1140);
    auto snap_after_resume_pinch = session.Viewport().Snapshot();
    REQUIRE(snap_after_resume_pinch.scale > snap_after_pan1.scale * 1.4f);
    session.DrainOutboundCommands();

    // 4. Now lift PRIMARY finger (id=1), keep finger 3 down -> pan with finger 3 (zero jump)!
    session.OnTouchEvent(TouchEventAction::Up, 1,
                         {{1, 810.0f, 480.0f}, {3, 1410.0f, 480.0f}}, 1160);
    session.OnTouchEvent(TouchEventAction::Move, 3, {{3, 1320.0f, 525.0f}}, 1180);
    auto snap_after_pan2 = session.Viewport().Snapshot();
    AssertNear(snap_after_pan2.translation_x_px,
               snap_after_resume_pinch.translation_x_px - 90.0f, 1.5f);
    AssertNear(snap_after_pan2.translation_y_px,
               snap_after_resume_pinch.translation_y_px + 45.0f, 1.5f);

    // 5. Final finger up finishes gesture cleanly and preserves zoom
    session.OnTouchEvent(TouchEventAction::Up, 3, {{3, 1320.0f, 525.0f}}, 1200);
    REQUIRE(!session.Ledger().HasAnyHeld());
    REQUIRE(session.Viewport().Snapshot().scale > 2.5f);
  }
}

void TestSmartMouseAndVirtualMouseStyle() {
  // 1. VirtualMouseStyle collapses fragmented toggles cleanly
  {
    UuSessionFacade f;
    DeviceMetrics dm;
    dm.density = 2.0f;
    dm.container_width_px = 1000;
    dm.container_height_px = 500;
    dm.remote_frame_width = 1920;
    dm.remote_frame_height = 1080;
    f.UpdateDeviceMetrics(dm);
    f.Viewport().ToggleQuickZoom(2.0f);
    f.DrainOutboundCommands();

    f.SetVirtualMouseStyle(VirtualMouseStyle::FreeCursor);
    REQUIRE(!f.Switches().fixed_mouse_pointer);
    REQUIRE(!f.Switches().fixed_picture);

    f.SetVirtualMouseStyle(VirtualMouseStyle::CenteredPan);
    REQUIRE(f.Switches().fixed_mouse_pointer);
    f.Viewport().SetCursorNormalized(0.5f, 0.5f);
    const float tx_before = f.Viewport().Snapshot().translation_x_px;
    f.OnVirtualMouseMove(50.0f, 0.0f);
    REQUIRE(f.Viewport().Snapshot().translation_x_px < tx_before - 10.0f);
  }

  // 2. Physical mouse Smart Mouse auto-lock, 120ms debounce, speed scaling,
  //    host cursor capture 201 command, shortcut unlock, click-to-resume, and
  //    complete decoupling from keymappingEnabled!
  {
    UuSessionFacade f;
    f.SetHostCapabilities(crossdesk::HostPlatform::Windows, true, true, false, true, false, true);
    f.SetControlMode(SessionControlMode::NormalTouch, 100);
    REQUIRE(!f.KeymappingEnabled());
    f.SetPhysicalMouseConnected(true, 100);
    f.SetGameMouseSpeedPercent(200);
    f.DrainOutboundCommands();

    crossdesk::CursorState hidden{};
    hidden.visible = false;
    hidden.render_mode = crossdesk::CursorRenderMode::hidden;
    hidden.hidden_reason = crossdesk::CursorHiddenReason::system_hidden;
    hidden.position_valid = true;
    hidden.position_update = true;
    hidden.x = 0.5f;
    hidden.y = 0.5f;
    hidden.display_id = 0;

    f.OnRemoteCursorState(hidden, 0, 1000);
    REQUIRE(!f.IsPhysicalMouseLocked());
    int64_t next = f.Tick(1119);
    REQUIRE(!f.IsPhysicalMouseLocked());
    REQUIRE(next == 1120);

    f.Tick(1120);
    REQUIRE(f.IsPhysicalMouseLocked());
    auto lock_cmds = f.DrainOutboundCommands();
    bool saw_lock = false;
    bool saw_embed_on = false;
    for (const auto& c : lock_cmds) {
      if (c.kind == OutboundCommand::Kind::SetPhysicalPointerLock && c.bool_flag) saw_lock = true;
      if (c.kind == OutboundCommand::Kind::SetHostCursorCapture && c.bool_flag) saw_embed_on = true;
    }
    REQUIRE(saw_lock);
    REQUIRE(saw_embed_on);

    // Relative physical mouse delta applies 200% Game Mouse Speed scaling.
    f.OnPhysicalMouseMove(1, 5.0f, -3.0f, true);
    auto move_cmds = f.DrainOutboundCommands();
    bool saw_scaled_rel = false;
    for (const auto& c : move_cmds) {
      if (c.kind == OutboundCommand::Kind::SendRelativeMouse) {
        AssertNear(c.rel_dx, 10.0f, 0.01f);
        AssertNear(c.rel_dy, -6.0f, 0.01f);
        saw_scaled_rel = true;
      }
    }
    REQUIRE(saw_scaled_rel);

    // Hotkey unlocks to SuspendedWaitingClick and turns off host embed_cursor.
    f.OnToggleMouseLockShortcut(1500);
    REQUIRE(!f.IsPhysicalMouseLocked());
    REQUIRE(f.SmartMouseLockState() == crossdesk::SmartMouseLockState::SuspendedWaitingClick);
    auto unlock_cmds = f.DrainOutboundCommands();
    bool saw_unlock = false;
    bool saw_embed_off = false;
    for (const auto& c : unlock_cmds) {
      if (c.kind == OutboundCommand::Kind::SetPhysicalPointerLock && !c.bool_flag) saw_unlock = true;
      if (c.kind == OutboundCommand::Kind::SetHostCursorCapture && !c.bool_flag) saw_embed_off = true;
    }
    REQUIRE(saw_unlock);
    REQUIRE(saw_embed_off);

    // Clicking physical mouse while suspended swallows wake click and relocks!
    f.OnPhysicalMouseButton(1, LedgerMouseButton::Left, true);
    REQUIRE(f.IsPhysicalMouseLocked());
    auto wake_cmds = f.DrainOutboundCommands();
    bool sent_click = false;
    for (const auto& c : wake_cmds) {
      if (c.kind == OutboundCommand::Kind::SendWireAction) sent_click = true;
    }
    REQUIRE(!sent_click);

    // Opening HUD / control center immediately unlocks safely.
    f.SetUiBlockingForMouseLock(true, 1700);
    REQUIRE(!f.IsPhysicalMouseLocked());
    f.DrainOutboundCommands();

    // Closing HUD + tapping video resumes lock.
    f.SetUiBlockingForMouseLock(false, 1800);
    REQUIRE(!f.IsPhysicalMouseLocked());
    f.OnVideoAreaTappedForMouseLock(1850);
    REQUIRE(f.IsPhysicalMouseLocked());
    f.DrainOutboundCommands();

    // Visible remote cursor immediately unlocks (0ms) and warps cursor to fixPoint.
    crossdesk::CursorState vis{};
    vis.visible = true;
    vis.render_mode = crossdesk::CursorRenderMode::separate;
    vis.position_valid = true;
    vis.position_update = true;
    vis.x = 0.77f;
    vis.y = 0.23f;
    vis.display_id = 0;
    f.OnRemoteCursorState(vis, 0, 2000);
    REQUIRE(!f.IsPhysicalMouseLocked());
    AssertNear(f.Viewport().Snapshot().cursor_norm_u, 0.77f, 0.001f);
    AssertNear(f.Viewport().Snapshot().cursor_norm_v, 0.23f, 0.001f);
  }
}

}  // namespace

int main() {
  TestViewportAndCoordinates();
  TestKeyMapperAndReleaseLedger();
  TestGestureArbiterAndWheelMath();
  TestMacroValidatorAndRunner();
  TestFolderGeometryAndSlotGuards();
  TestVkEngine8WayAndDefaultPlan();
  TestTouchCursorSafetyZoneRotationAndKeyboard();
  TestBuiltinVkPresetLibraryAnd3DView();
  TestRemoteFileBrowserParentNormalization();
  TestV1712AndV1713ParityOptions();
  TestAdaptiveVideoSizePreservesZoom();
  TestPinchToSingleFingerPanContinuation();
  TestSmartMouseAndVirtualMouseStyle();
  std::cout << "ALL uu_session C++17 unit tests PASSED!\n";
  return 0;
}
