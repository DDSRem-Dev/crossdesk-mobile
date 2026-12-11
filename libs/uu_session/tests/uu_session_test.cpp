#include <cassert>
#include <cmath>
#include <iostream>
#include <string>
#include <vector>

#include "uu_session/uu_embedded_data.h"
#include "uu_session/uu_folder_engine.h"
#include "uu_session/uu_gesture_arbiter.h"
#include "uu_session/uu_keymap_ledger.h"
#include "uu_session/uu_macro_engine.h"
#include "uu_session/uu_session_facade.h"
#include "uu_session/uu_viewport.h"
#include "uu_session/uu_vk_engine.h"

using namespace crossdesk::uu;

namespace {

void AssertNear(float actual, float expected, float eps = 1e-4f) {
  if (std::abs(actual - expected) > eps) {
    std::cerr << "AssertNear failed: actual=" << actual << " expected=" << expected << "\n";
    assert(false);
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
  assert(!vp.ApplyPinchScaleFactor(0.75f, 1200.0f, 540.0f));
  assert(vp.ApplyPinchScaleFactor(0.85f, 1200.0f, 540.0f));
  AssertNear(vp.Snapshot().scale, 0.85f);
  vp.FinishScaleOrPanGesture();
  AssertNear(vp.Snapshot().scale, 1.0f);

  assert(vp.ApplyPinchScaleFactor(3.0f, 1200.0f, 540.0f));
  assert(!vp.ApplyPinchScaleFactor(2.5f, 1200.0f, 540.0f));  // 7.5 > 6.0 -> discarded!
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

}  // namespace

int main() {
  TestViewportAndCoordinates();
  TestKeyMapperAndReleaseLedger();
  TestGestureArbiterAndWheelMath();
  TestMacroValidatorAndRunner();
  TestFolderGeometryAndSlotGuards();
  TestVkEngine8WayAndDefaultPlan();
  TestTouchCursorSafetyZoneRotationAndKeyboard();
  std::cout << "ALL uu_session C++17 unit tests PASSED!\n";
  return 0;
}
