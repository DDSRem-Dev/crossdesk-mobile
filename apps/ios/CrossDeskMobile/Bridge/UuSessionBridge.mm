#import "UuSessionBridge.h"

#include <algorithm>
#include <memory>
#include <string>
#include <vector>

#include <uu_session/uu_bridge_api.h>

namespace {

NSString *ToNS(const std::string &s) {
  return [NSString stringWithUTF8String:s.c_str()] ?: @"";
}

std::string FromNS(NSString *s) {
  return s.UTF8String ? std::string(s.UTF8String) : std::string();
}

}  // namespace

@implementation UuSessionBridge {
  std::unique_ptr<crossdesk::uu::UuBridgeContext> _ctx;
}

- (instancetype)init {
  self = [super init];
  if (self) {
    _ctx = std::make_unique<crossdesk::uu::UuBridgeContext>();
  }
  return self;
}

- (NSString *)updateMetricsWithDensity:(float)density
                                  slop:(float)slop
                        containerWidth:(NSInteger)cw
                       containerHeight:(NSInteger)ch
                           remoteWidth:(NSInteger)rw
                          remoteHeight:(NSInteger)rh
                             insetLeft:(NSInteger)inL
                              insetTop:(NSInteger)inT
                            insetRight:(NSInteger)inR
                           insetBottom:(NSInteger)inB
                           keyboardTop:(NSInteger)kbTop {
  return ToNS(_ctx->UpdateMetrics(density, slop, static_cast<int>(cw), static_cast<int>(ch),
                                  static_cast<int>(rw), static_cast<int>(rh), static_cast<int>(inL),
                                  static_cast<int>(inT), static_cast<int>(inR),
                                  static_cast<int>(inB), static_cast<int>(kbTop)));
}

- (void)setEnhancementsWithLongPressRight:(BOOL)longPressRight
                         floatingKeyboard:(BOOL)floatingKb
                       persistentModifier:(BOOL)persistentMod
                              mouseFollow:(BOOL)mouseFollows
                            antiOcclusion:(BOOL)antiOcclusion {
  _ctx->SetEnhancements(longPressRight, floatingKb, persistentMod, mouseFollows, antiOcclusion);
}

- (void)setPointerOptionsWithInvertWheel:(BOOL)invertWheel
                       fixedMousePointer:(BOOL)fixedMousePointer
                            fixedPicture:(BOOL)fixedPicture {
  _ctx->SetPointerOptions(invertWheel, fixedMousePointer, fixedPicture);
}

- (void)setVirtualMouseStyle:(NSInteger)style {
  _ctx->SetVirtualMouseStyle(static_cast<int>(style));
}

- (NSString *)syncRemoteCursorU:(float)u v:(float)v {
  return ToNS(_ctx->SyncRemoteCursor(u, v));
}

- (NSString *)triggerButtonClick:(NSInteger)button
                               u:(float)u
                               v:(float)v
                useCurrentCursor:(BOOL)useCurrentCursor
                           nowMs:(int64_t)nowMs {
  return ToNS(_ctx->TriggerButtonClick(static_cast<int>(button), u, v, useCurrentCursor, nowMs));
}

- (void)setHostCapabilitiesForPlatform:(NSString *)platform
                         relativeMouse:(BOOL)relMouse
                          preciseWheel:(BOOL)preciseWheel
                           nativeTouch:(BOOL)nativeTouch
                             textInput:(BOOL)textInput
                        windowsService:(BOOL)winService {
  _ctx->SetHostCapabilities(FromNS(platform), relMouse, preciseWheel, nativeTouch, textInput,
                            winService, false);
}

- (void)setHostCapabilitiesForPlatform:(NSString *)platform
                         relativeMouse:(BOOL)relMouse
                          preciseWheel:(BOOL)preciseWheel
                           nativeTouch:(BOOL)nativeTouch
                             textInput:(BOOL)textInput
                        windowsService:(BOOL)winService
                  cursorCaptureControl:(BOOL)cursorCaptureControl {
  _ctx->SetHostCapabilities(FromNS(platform), relMouse, preciseWheel, nativeTouch, textInput,
                            winService, cursorCaptureControl);
}

- (NSString *)setUserMouseMode:(NSInteger)mode nowMs:(int64_t)nowMs {
  return ToNS(_ctx->SetUserMouseMode(static_cast<int>(mode), nowMs));
}

- (NSInteger)userMouseMode {
  return _ctx->GetUserMouseMode();
}

- (NSInteger)smartMouseLockState {
  return _ctx->GetSmartMouseLockState();
}

- (NSString *)setPhysicalMouseConnected:(BOOL)connected nowMs:(int64_t)nowMs {
  return ToNS(_ctx->SetPhysicalMouseConnected(connected, nowMs));
}

- (void)setGameMouseSpeedPercent:(NSInteger)percent {
  _ctx->SetGameMouseSpeedPercent(static_cast<int>(percent));
}

- (NSString *)onRemoteCursorStateVisible:(BOOL)visible
                              renderMode:(NSInteger)renderMode
                            hiddenReason:(NSInteger)hiddenReason
                           positionValid:(BOOL)positionValid
                          positionUpdate:(BOOL)positionUpdate
                                       x:(float)x
                                       y:(float)y
                               displayId:(NSInteger)displayId
                         selectedDisplay:(NSInteger)selectedDisplay
                                   nowMs:(int64_t)nowMs {
  return ToNS(_ctx->OnRemoteCursorState(visible, static_cast<int>(renderMode),
                                        static_cast<int>(hiddenReason), positionValid,
                                        positionUpdate, x, y, static_cast<int>(displayId),
                                        static_cast<int>(selectedDisplay), nowMs));
}

- (NSString *)onPhysicalMouseLockChanged:(BOOL)actuallyLocked nowMs:(int64_t)nowMs {
  return ToNS(_ctx->OnPhysicalMouseLockChanged(actuallyLocked, nowMs));
}

- (NSString *)onToggleMouseLockShortcutNowMs:(int64_t)nowMs {
  return ToNS(_ctx->OnToggleMouseLockShortcut(nowMs));
}

- (NSString *)setUiBlockingForMouseLock:(BOOL)blocking nowMs:(int64_t)nowMs {
  return ToNS(_ctx->SetUiBlockingForMouseLock(blocking, nowMs));
}

- (NSString *)onVideoAreaTappedForMouseLockNowMs:(int64_t)nowMs {
  return ToNS(_ctx->OnVideoAreaTappedForMouseLock(nowMs));
}

- (void)notifyPendingDisplayChange {
  _ctx->NotifyPendingDisplayChange();
}

- (NSString *)onRemoteVideoSizeWithWidth:(NSInteger)width height:(NSInteger)height {
  return ToNS(_ctx->OnRemoteVideoSize(static_cast<int>(width), static_cast<int>(height)));
}

- (NSString *)resetViewportZoom {
  return ToNS(_ctx->ResetViewportZoom());
}

- (NSString *)setControlMode:(NSInteger)mode nowMs:(int64_t)nowMs {
  return ToNS(_ctx->SetControlMode(static_cast<int>(mode), nowMs));
}

- (NSInteger)controlMode {
  return _ctx->GetControlMode();
}

- (NSString *)setKeymappingEnabled:(BOOL)enabled nowMs:(int64_t)nowMs {
  return ToNS(_ctx->SetKeymappingEnabled(enabled, nowMs));
}

- (BOOL)isKeymappingEnabled {
  return _ctx->IsKeymappingEnabled();
}

- (NSString *)setViewOnly:(BOOL)viewOnly nowMs:(int64_t)nowMs {
  return ToNS(_ctx->SetViewOnly(viewOnly, nowMs));
}

- (NSString *)onPauseOrBackground:(int64_t)nowMs {
  return ToNS(_ctx->OnPauseOrBackground(nowMs));
}

- (NSString *)onTouchEvent:(NSInteger)action
           changedPointerId:(NSInteger)changedId
               packedPoints:(NSArray<NSNumber *> *)packedPoints
                 pointCount:(NSInteger)pointCount
                      nowMs:(int64_t)nowMs {
  const int n = std::min<int>(static_cast<int>(pointCount),
                              std::min<int>(10, static_cast<int>(packedPoints.count / 4)));
  std::vector<float> buf(static_cast<std::size_t>(n * 4));
  for (int i = 0; i < n * 4; ++i) {
    buf[static_cast<std::size_t>(i)] = packedPoints[static_cast<NSUInteger>(i)].floatValue;
  }
  return ToNS(_ctx->OnTouchEvent(static_cast<int>(action), static_cast<int>(changedId),
                                 buf.empty() ? nullptr : buf.data(), n, nowMs));
}

- (NSString *)onVirtualMouseMoveDx:(float)dx dy:(float)dy {
  return ToNS(_ctx->OnVirtualMouseMove(dx, dy));
}

- (NSString *)onVirtualMouseButton:(NSInteger)button isDown:(BOOL)isDown {
  return ToNS(_ctx->OnVirtualMouseButton(static_cast<int>(button), isDown));
}

- (NSString *)onVirtualMouseScrollDy:(float)dy {
  return ToNS(_ctx->OnVirtualMouseScroll(dy));
}

- (NSString *)onVirtualMouseHidden {
  return ToNS(_ctx->OnVirtualMouseHidden());
}

- (NSString *)onPhysicalMouseKind:(NSInteger)kind
                         deviceId:(NSInteger)deviceId
                                a:(float)a
                                b:(float)b
                             flag:(BOOL)flag {
  return ToNS(_ctx->OnPhysicalMouse(static_cast<int>(kind), static_cast<int>(deviceId), a, b, flag));
}

- (NSString *)onPhysicalKeyIosHid:(NSInteger)hidUsage
                         deviceId:(NSInteger)deviceId
                           isDown:(BOOL)isDown {
  return ToNS(_ctx->OnPhysicalKeyIosHid(static_cast<int>(deviceId), static_cast<int>(hidUsage),
                                        isDown));
}

- (void)setPhysicalKeySettingsWithRightCtrlToWin:(BOOL)rCtrlWin
                                   rightAltToEsc:(BOOL)rAltEsc
                                leftAltCapsToTab:(BOOL)altCapsTab {
  _ctx->SetPhysicalKeySettings(rCtrlWin, rAltEsc, altCapsTab);
}

- (NSString *)onDeviceDisconnected:(NSInteger)deviceId {
  return ToNS(_ctx->OnDeviceDisconnected(static_cast<int>(deviceId)));
}

- (NSString *)setKeyboardOcclusionTop:(NSInteger)topPx {
  return ToNS(_ctx->SetKeyboardOcclusion(static_cast<int>(topPx)));
}

- (NSString *)setComboMode:(BOOL)enabled {
  return ToNS(_ctx->SetComboMode(enabled));
}

- (NSString *)keyboardModifierStateJSON {
  return ToNS(_ctx->GetKeyboardModifierStateJson());
}

- (NSString *)onScreenKey:(NSString *)keyName isDown:(BOOL)isDown lockGesture:(BOOL)lockGesture {
  return ToNS(_ctx->OnScreenKey(FromNS(keyName), isDown, lockGesture));
}

- (NSString *)executeShortcut:(NSString *)canonicalChord {
  return ToNS(_ctx->ExecuteShortcut(FromNS(canonicalChord)));
}

- (NSString *)triggerSystemAction:(NSInteger)kind {
  return ToNS(_ctx->TriggerSystemAction(static_cast<int>(kind)));
}

- (NSString *)loadVkPlan:(NSString *)planJSON {
  return ToNS(_ctx->LoadVkPlan(FromNS(planJSON)));
}

- (NSString *)activeVkPlanJSON {
  return ToNS(_ctx->GetActiveVkPlanJson());
}

- (void)setVkGlobalSettingsWithOpacity:(NSInteger)opacity
                                 scale:(float)scale
                     cameraSensitivity:(NSInteger)camSens
                             pinchZoom:(BOOL)pinch
                          clickVibrate:(BOOL)vibrate {
  _ctx->SetVkGlobalSettings(static_cast<int>(opacity), scale, static_cast<int>(camSens), pinch,
                            vibrate);
}

- (NSString *)onVkTouchAction:(NSInteger)action
                     widgetId:(NSInteger)widgetId
                            x:(float)x
                            y:(float)y
                           dx:(float)dx
                           dy:(float)dy
                  wheelRadius:(float)wheelRadius
                        nowMs:(int64_t)nowMs {
  return ToNS(_ctx->OnVkTouch(static_cast<int>(action), static_cast<int>(widgetId), x, y, dx, dy,
                              wheelRadius, nowMs));
}

- (NSString *)vkRuntimeStatusJSON:(int64_t)nowMs {
  return ToNS(_ctx->GetVkRuntimeStatusJson(nowMs));
}

- (void)setAllVkWidgetsVisible:(BOOL)visible {
  _ctx->SetAllVkWidgetsVisible(visible);
}

- (void)collapseAllVkFolders {
  _ctx->CollapseAllVkFolders();
}

- (NSString *)tick:(int64_t)nowMs nextWakeMs:(int64_t *)outNextWakeMs {
  return ToNS(_ctx->Tick(nowMs, outNextWakeMs));
}

- (NSString *)androidKeyCodeToUiName:(NSInteger)androidCode {
  return ToNS(_ctx->AndroidKeyCodeToUiName(static_cast<int>(androidCode)));
}

- (NSString *)iosHidUsageToUiName:(NSInteger)hidUsage {
  return ToNS(_ctx->IosHidUsageToUiName(static_cast<int>(hidUsage)));
}

- (NSString *)macroDraftCommand:(NSString *)commandJSON {
  return ToNS(_ctx->MacroDraftCommand(FromNS(commandJSON)));
}

- (NSString *)folderDraftCommand:(NSString *)commandJSON {
  return ToNS(_ctx->FolderDraftCommand(FromNS(commandJSON)));
}

+ (NSString *)staticCatalogJSONForPlatform:(NSString *)platform {
  return ToNS(crossdesk::uu::UuBridgeContext::GetStaticCatalogJson(FromNS(platform)));
}

+ (NSString *)builtinVkPlanCatalogJSON {
  return ToNS(crossdesk::uu::UuBridgeContext::GetBuiltinVkPlanCatalogJson());
}

+ (NSString *)builtinVkPlanJSONForId:(NSString *)planId {
  return ToNS(crossdesk::uu::UuBridgeContext::GetBuiltinVkPlanJson(FromNS(planId)));
}

+ (NSString *)formatChord:(NSString *)canonicalChord forPlatform:(NSString *)platform {
  return ToNS(crossdesk::uu::UuBridgeContext::FormatChord(FromNS(canonicalChord), FromNS(platform)));
}

+ (NSString *)computeWheelGeometryJSONWithRate:(NSInteger)rate
                                         scale:(float)scale
                                       density:(float)density
                                    slotCountN:(NSInteger)slotCountN {
  return ToNS(crossdesk::uu::UuBridgeContext::ComputeWheelGeometryJson(
      static_cast<int>(rate), scale, density, static_cast<int>(slotCountN)));
}

+ (NSString *)computeTableGeometryJSONWithRate:(NSInteger)rate
                                         scale:(float)scale
                                       density:(float)density
                                    slotCountN:(NSInteger)slotCountN
                                     nonEmptyK:(NSInteger)nonEmptyK {
  return ToNS(crossdesk::uu::UuBridgeContext::ComputeTableGeometryJson(
      static_cast<int>(rate), scale, density, static_cast<int>(slotCountN),
      static_cast<int>(nonEmptyK)));
}

+ (NSInteger)compute8WayDirectionMaskWithDx:(float)dx
                                         dy:(float)dy
                              outerRadiusPx:(float)outerRadiusPx
                              deadzoneRatio:(float)deadzoneRatio {
  return crossdesk::uu::UuBridgeContext::Compute8WayDirectionMask(dx, dy, outerRadiusPx,
                                                                  deadzoneRatio);
}

@end
