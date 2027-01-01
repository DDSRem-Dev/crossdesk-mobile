#include <smart_mouse_controller.h>
#include <smart_mouse_handoff.h>

#include <cmath>
#include <iostream>

namespace {

bool Expect(bool cond, const char* msg) {
  if (cond) return true;
  std::cerr << "FAIL: " << msg << '\n';
  return false;
}

crossdesk::SmartMouseGuards ReadyGuards() {
  crossdesk::SmartMouseGuards g{};
  g.connected = true;
  g.relative_mouse_supported = true;
  g.control_enabled = true;
  g.window_active = true;
  g.pointer_in_video = true;
  g.ui_blocking = false;
  return g;
}

crossdesk::CursorState MakeCursor(crossdesk::CursorRenderMode mode,
                                  crossdesk::CursorHiddenReason reason =
                                      crossdesk::CursorHiddenReason::unspecified,
                                  float x = 0.5f,
                                  float y = 0.5f,
                                  int display_id = 0) {
  crossdesk::CursorState cs{};
  cs.seq = 1;
  cs.visible = (mode == crossdesk::CursorRenderMode::separate ||
                mode == crossdesk::CursorRenderMode::embedded);
  cs.shape = cs.visible ? crossdesk::RemoteCursorShape::default_cursor
                        : crossdesk::RemoteCursorShape::none;
  cs.position_valid = true;
  cs.position_update = true;
  cs.x = x;
  cs.y = y;
  cs.display_id = display_id;
  cs.render_mode = mode;
  cs.hidden_reason = reason;
  return cs;
}

}  // namespace

int main() {
  bool ok = true;

  // 1. Smart mode: 120ms debounce on hidden -> AutoLocked, 0ms exit + fixPoint warp on visible.
  {
    crossdesk::SmartMouseController sm;
    sm.SetGuards(ReadyGuards(), 100);
    auto d = sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::hidden,
                   crossdesk::CursorHiddenReason::system_hidden, 0.3f, 0.4f),
        0, 1000);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute &&
                     !d.want_relative_capture && d.next_tick_ms == 1120,
                 "hidden cursor must wait 120ms debounce before auto-locking");

    d = sm.Tick(1119);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute,
                 "119ms must not auto-lock yet");

    d = sm.Tick(1120);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::AutoLocked &&
                     d.want_relative_capture && d.want_host_embed_cursor &&
                     d.emit_lock_toast,
                 "120ms hidden must enter AutoLocked with embed_cursor and toast");

    // 0ms exit when remote cursor becomes visible + warp to remote coordinates.
    d = sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::separate,
                   crossdesk::CursorHiddenReason::unspecified, 0.72f, 0.28f),
        0, 1500);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute &&
                     !d.want_relative_capture && !d.want_host_embed_cursor &&
                     d.should_warp_to_remote &&
                     std::fabs(d.warp_remote_x - 0.72f) < 1e-4f &&
                     std::fabs(d.warp_remote_y - 0.28f) < 1e-4f,
                 "visible cursor must immediately unlock and warp to remote fixPoint");
  }

  // 2. Non-game hidden reasons must NOT trigger AutoLocked; confined_by_app MUST trigger.
  {
    crossdesk::SmartMouseController sm;
    sm.SetGuards(ReadyGuards(), 100);
    for (auto reason : {crossdesk::CursorHiddenReason::system_suppressed,
                        crossdesk::CursorHiddenReason::no_pointing_device,
                        crossdesk::CursorHiddenReason::sampling_failed,
                        crossdesk::CursorHiddenReason::secure_desktop_pending}) {
      sm.OnRemoteCursorState(
          MakeCursor(crossdesk::CursorRenderMode::hidden, reason), 0, 1000);
      auto d = sm.Tick(2000);
      ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute,
                   "non-game hidden reason must never trigger AutoLocked");
    }

    sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::hidden,
                   crossdesk::CursorHiddenReason::confined_by_app),
        0, 3000);
    auto d = sm.Tick(3120);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::AutoLocked,
                 "confined_by_app must trigger AutoLocked after debounce");
  }

  // 3. Typing-hide filter: typing followed by OS hiding cursor must NOT lock while idle,
  //    and moving pointer resets a fresh 120ms window so editors can unhide cursor first.
  {
    crossdesk::SmartMouseController sm;
    sm.SetGuards(ReadyGuards(), 100);
    sm.OnPointerActivity(500);
    sm.OnKeyboardActivity(1000);
    sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::hidden,
                   crossdesk::CursorHiddenReason::system_hidden),
        0, 1050);
    auto d = sm.Tick(5000);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute,
                 "typing-induced hide must not auto-lock even after 4s idle");

    // User moves mouse in editor: starts fresh 120ms window, does not lock immediately.
    d = sm.OnPointerActivity(5100);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute &&
                     d.next_tick_ms == 5220,
                 "pointer move after typing hide must re-arm 120ms confirmation");

    // Editor unhides cursor within 40ms -> never locked!
    d = sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::separate), 0, 5140);
    d = sm.Tick(5300);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute,
                 "editor unhiding cursor within 120ms must never lock");

    // Conversely, if cursor stays hidden for 120ms after pointer activity -> locks!
    sm.OnKeyboardActivity(6000);
    sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::hidden,
                   crossdesk::CursorHiddenReason::system_hidden),
        0, 6020);
    sm.OnPointerActivity(6200);
    d = sm.Tick(6320);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::AutoLocked,
                 "persistent hidden cursor 120ms after pointer move must AutoLock");
  }

  // 4. Controller mode ignores remote cursor hide; Controlled mode always locks.
  {
    crossdesk::SmartMouseController sm;
    sm.SetGuards(ReadyGuards(), 100);
    sm.SetUserMode(crossdesk::UserMouseMode::Controller, 100);
    sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::hidden,
                   crossdesk::CursorHiddenReason::system_hidden),
        0, 200);
    auto d = sm.Tick(500);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute &&
                     !d.want_relative_capture && !d.want_host_embed_cursor,
                 "Controller mode must never auto-lock");

    // Hotkey from Controller mode switches to Controlled and locks immediately.
    d = sm.OnToggleShortcut(600);
    ok &= Expect(sm.user_mode() == crossdesk::UserMouseMode::Controlled &&
                     d.lock_state == crossdesk::SmartMouseLockState::ForcedLocked &&
                     d.want_relative_capture && d.want_host_embed_cursor &&
                     d.emit_lock_toast,
                 "Hotkey from Controller mode must switch to Controlled and lock");

    // Hotkey again unlocks to SuspendedWaitingClick; clicking video relocks.
    d = sm.OnToggleShortcut(700);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::SuspendedWaitingClick &&
                     !d.want_relative_capture && d.emit_unlock_toast,
                 "Hotkey from Controlled lock must suspend waiting for click");

    d = sm.Tick(1200);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::SuspendedWaitingClick,
                 "SuspendedWaitingClick must not auto-relock on Tick");

    d = sm.OnVideoClick(1300);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::ForcedLocked &&
                     d.want_relative_capture,
                 "Clicking video must resume Controlled lock");
  }

  // 5. Smart mode single-hotkey 4-state cycle + safety guards (focus loss, UI block, region).
  {
    crossdesk::SmartMouseController sm;
    auto g = ReadyGuards();
    sm.SetGuards(g, 100);

    // Smart + Absolute -> hotkey -> ForcedLocked -> hotkey -> Absolute.
    auto d = sm.OnToggleShortcut(200);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::ForcedLocked &&
                     d.emit_lock_toast,
                 "Smart Absolute + hotkey -> ForcedLocked");
    d = sm.OnToggleShortcut(300);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute &&
                     d.emit_unlock_toast,
                 "Smart ForcedLocked (visible) + hotkey -> Absolute");

    // Enter AutoLocked, then lose window focus -> SuspendedWaitingClick.
    sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::hidden,
                   crossdesk::CursorHiddenReason::system_hidden),
        0, 400);
    d = sm.Tick(520);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::AutoLocked,
                 "Smart must enter AutoLocked");

    g.window_active = false;
    d = sm.SetGuards(g, 600);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::SuspendedWaitingClick &&
                     !d.want_relative_capture,
                 "Focus loss must immediately unlock to SuspendedWaitingClick");

    // Regaining focus alone does NOT hijack pointer until user clicks video.
    g.window_active = true;
    d = sm.SetGuards(g, 700);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::SuspendedWaitingClick,
                 "Regaining focus must stay suspended until video click");

    d = sm.OnVideoClick(750);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::AutoLocked,
                 "Video click must restore AutoLocked");

    // Opening HUD menu (ui_blocking = true) unlocks immediately.
    g.ui_blocking = true;
    d = sm.SetGuards(g, 800);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::SuspendedWaitingClick &&
                     !d.want_relative_capture,
                 "HUD menu must immediately release lock");

    g.ui_blocking = false;
    d = sm.SetGuards(g, 900);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::SuspendedWaitingClick,
                 "Closing HUD stays suspended until video click");

    // External lock lost (Android Esc / iOS revocation) also suspends safely.
    d = sm.OnVideoClick(950);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::AutoLocked,
                 "Click resumes lock before external loss test");
    d = sm.OnExternalLockLost(1000);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::SuspendedWaitingClick &&
                     d.emit_unlock_toast,
                 "External lock loss must transition to SuspendedWaitingClick");

    // Remote cursor becoming visible clears suspension back to Absolute.
    d = sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::separate), 0, 1100);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute,
                 "Visible cursor clears suspension back to Absolute");
  }

  // 6. Pointer outside video blocks AutoLock until pointer enters video.
  {
    crossdesk::SmartMouseController sm;
    auto g = ReadyGuards();
    g.pointer_in_video = false;
    sm.SetGuards(g, 100);
    sm.OnRemoteCursorState(
        MakeCursor(crossdesk::CursorRenderMode::hidden,
                   crossdesk::CursorHiddenReason::system_hidden),
        0, 200);
    auto d = sm.Tick(400);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute,
                 "Pointer outside video must not trigger AutoLocked");

    g.pointer_in_video = true;
    d = sm.SetGuards(g, 450);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::AutoLocked,
                 "Moving pointer into video while game cursor hidden engages AutoLocked");
  }

  // 7. Old host without relative_mouse_supported never locks even in Controlled mode.
  {
    crossdesk::SmartMouseController sm;
    auto g = ReadyGuards();
    g.relative_mouse_supported = false;
    sm.SetGuards(g, 100);
    auto d = sm.SetUserMode(crossdesk::UserMouseMode::Controlled, 200);
    ok &= Expect(d.lock_state == crossdesk::SmartMouseLockState::Absolute &&
                     !d.want_relative_capture,
                 "Host without relative mouse support must never lock");
  }

  // 8. Host-side SmartMouseHandoffFilter: 20 packets / 50ms abs->rel transition buffer.
  {
    crossdesk::SmartMouseHandoffFilter filter;
    crossdesk::Mouse m{};
    m.flag = crossdesk::MouseFlag::move;
    m.relative = false;
    m.x = 0.5f;
    m.y = 0.5f;
    ok &= Expect(!filter.FilterMouse(m, 0, 1920, 1080, 1000) && !m.relative,
                 "Visible cursor absolute move must not convert");

    // Host cursor hides -> arm 20-packet window.
    filter.OnCursorHiddenChanged(true);
    ok &= Expect(filter.remaining_transition_packets() == 20,
                 "Hidden transition must arm 20 packets");

    // In-flight absolute move arriving 16ms later converts to relative delta.
    m = {};
    m.flag = crossdesk::MouseFlag::move;
    m.relative = false;
    m.x = 0.5f + 10.0f / 1920.0f;
    m.y = 0.5f - 5.0f / 1080.0f;
    ok &= Expect(filter.FilterMouse(m, 0, 1920, 1080, 1016) && m.relative &&
                     std::fabs(m.dx - 10.0f) < 0.05f &&
                     std::fabs(m.dy + 5.0f) < 0.05f &&
                     filter.remaining_transition_packets() == 19,
                 "In-flight abs move within 50ms must convert to relative delta");

    // Gap >= 50ms ends transition window.
    m = {};
    m.flag = crossdesk::MouseFlag::move;
    m.relative = false;
    m.x = 0.6f;
    m.y = 0.6f;
    ok &= Expect(!filter.FilterMouse(m, 0, 1920, 1080, 1070) && !m.relative &&
                     filter.remaining_transition_packets() == 0,
                 "Gap >= 50ms must expire handoff window");

    // Re-arm and verify native relative packet immediately clears buffer.
    filter.OnCursorHiddenChanged(false);
    filter.OnCursorHiddenChanged(true);
    m = {};
    m.flag = crossdesk::MouseFlag::move;
    m.relative = true;
    m.dx = 4.0f;
    m.dy = -2.0f;
    ok &= Expect(!filter.FilterMouse(m, 0, 1920, 1080, 1100) &&
                     filter.remaining_transition_packets() == 0,
                 "Native relative packet must clear handoff buffer");

    // Re-arm and verify max 20 packets cap.
    filter.OnCursorHiddenChanged(false);
    m = {};
    m.flag = crossdesk::MouseFlag::move;
    m.x = 0.2f;
    m.y = 0.2f;
    filter.FilterMouse(m, 0, 1000, 1000, 2000);
    filter.OnCursorHiddenChanged(true);
    int converted = 0;
    for (int i = 1; i <= 25; ++i) {
      m = {};
      m.flag = crossdesk::MouseFlag::move;
      m.x = 0.2f + i * 0.01f;
      m.y = 0.2f;
      if (filter.FilterMouse(m, 0, 1000, 1000, 2000 + i * 10)) ++converted;
    }
    ok &= Expect(converted == 20, "Handoff must cap at 20 packets");
  }

  return ok ? 0 : 1;
}
