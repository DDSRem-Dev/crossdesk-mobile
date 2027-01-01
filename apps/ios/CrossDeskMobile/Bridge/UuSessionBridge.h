#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// Objective-C++ bridge around crossdesk::uu::UuBridgeContext for SwiftUI / UIKit.
@interface UuSessionBridge : NSObject

- (instancetype)init;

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
                           keyboardTop:(NSInteger)kbTop;

- (void)setEnhancementsWithLongPressRight:(BOOL)longPressRight
                         floatingKeyboard:(BOOL)floatingKb
                       persistentModifier:(BOOL)persistentMod
                              mouseFollow:(BOOL)mouseFollows
                            antiOcclusion:(BOOL)antiOcclusion;

- (void)setPointerOptionsWithInvertWheel:(BOOL)invertWheel
                       fixedMousePointer:(BOOL)fixedMousePointer
                            fixedPicture:(BOOL)fixedPicture;
- (void)setVirtualMouseStyle:(NSInteger)style;
- (NSString *)syncRemoteCursorU:(float)u v:(float)v;
- (NSString *)triggerButtonClick:(NSInteger)button
                               u:(float)u
                               v:(float)v
                useCurrentCursor:(BOOL)useCurrentCursor
                           nowMs:(int64_t)nowMs;

- (void)setHostCapabilitiesForPlatform:(NSString *)platform
                         relativeMouse:(BOOL)relMouse
                          preciseWheel:(BOOL)preciseWheel
                           nativeTouch:(BOOL)nativeTouch
                             textInput:(BOOL)textInput
                        windowsService:(BOOL)winService;
- (void)setHostCapabilitiesForPlatform:(NSString *)platform
                         relativeMouse:(BOOL)relMouse
                          preciseWheel:(BOOL)preciseWheel
                           nativeTouch:(BOOL)nativeTouch
                             textInput:(BOOL)textInput
                        windowsService:(BOOL)winService
                  cursorCaptureControl:(BOOL)cursorCaptureControl;

- (NSString *)setUserMouseMode:(NSInteger)mode nowMs:(int64_t)nowMs;
- (NSInteger)userMouseMode;
- (NSInteger)smartMouseLockState;
- (NSString *)setPhysicalMouseConnected:(BOOL)connected nowMs:(int64_t)nowMs;
- (void)setGameMouseSpeedPercent:(NSInteger)percent;
- (NSString *)onRemoteCursorStateVisible:(BOOL)visible
                              renderMode:(NSInteger)renderMode
                            hiddenReason:(NSInteger)hiddenReason
                           positionValid:(BOOL)positionValid
                          positionUpdate:(BOOL)positionUpdate
                                       x:(float)x
                                       y:(float)y
                               displayId:(NSInteger)displayId
                         selectedDisplay:(NSInteger)selectedDisplay
                                   nowMs:(int64_t)nowMs;
- (NSString *)onPhysicalMouseLockChanged:(BOOL)actuallyLocked nowMs:(int64_t)nowMs;
- (NSString *)onToggleMouseLockShortcutNowMs:(int64_t)nowMs;
- (NSString *)setUiBlockingForMouseLock:(BOOL)blocking nowMs:(int64_t)nowMs;
- (NSString *)onVideoAreaTappedForMouseLockNowMs:(int64_t)nowMs;

- (void)notifyPendingDisplayChange;
- (NSString *)onRemoteVideoSizeWithWidth:(NSInteger)width height:(NSInteger)height;
- (NSString *)resetViewportZoom;

- (NSString *)setControlMode:(NSInteger)mode nowMs:(int64_t)nowMs;
- (NSInteger)controlMode;
- (NSString *)setKeymappingEnabled:(BOOL)enabled nowMs:(int64_t)nowMs;
- (BOOL)isKeymappingEnabled;
- (NSString *)setViewOnly:(BOOL)viewOnly nowMs:(int64_t)nowMs;
- (NSString *)onPauseOrBackground:(int64_t)nowMs;

/// packedPoints contains 4 floats per active touch: [pointerId, xPx, yPx, pressure]
- (NSString *)onTouchEvent:(NSInteger)action
           changedPointerId:(NSInteger)changedId
               packedPoints:(NSArray<NSNumber *> *)packedPoints
                 pointCount:(NSInteger)pointCount
                      nowMs:(int64_t)nowMs;

- (NSString *)onVirtualMouseMoveDx:(float)dx dy:(float)dy;
- (NSString *)onVirtualMouseButton:(NSInteger)button isDown:(BOOL)isDown;
- (NSString *)onVirtualMouseScrollDy:(float)dy;
- (NSString *)onVirtualMouseHidden;

- (NSString *)onPhysicalMouseKind:(NSInteger)kind
                         deviceId:(NSInteger)deviceId
                                a:(float)a
                                b:(float)b
                             flag:(BOOL)flag;
- (NSString *)onPhysicalKeyIosHid:(NSInteger)hidUsage
                         deviceId:(NSInteger)deviceId
                           isDown:(BOOL)isDown;
- (void)setPhysicalKeySettingsWithRightCtrlToWin:(BOOL)rCtrlWin
                                   rightAltToEsc:(BOOL)rAltEsc
                                leftAltCapsToTab:(BOOL)altCapsTab;
- (NSString *)onDeviceDisconnected:(NSInteger)deviceId;

- (NSString *)setKeyboardOcclusionTop:(NSInteger)topPx;
- (NSString *)setComboMode:(BOOL)enabled;
- (NSString *)keyboardModifierStateJSON;
- (NSString *)onScreenKey:(NSString *)keyName isDown:(BOOL)isDown lockGesture:(BOOL)lockGesture;
- (NSString *)executeShortcut:(NSString *)canonicalChord;
- (NSString *)triggerSystemAction:(NSInteger)kind;

- (NSString *)loadVkPlan:(NSString *)planJSON;
- (NSString *)activeVkPlanJSON;
- (void)setVkGlobalSettingsWithOpacity:(NSInteger)opacity
                                 scale:(float)scale
                     cameraSensitivity:(NSInteger)camSens
                             pinchZoom:(BOOL)pinch
                          clickVibrate:(BOOL)vibrate;
- (NSString *)onVkTouchAction:(NSInteger)action
                     widgetId:(NSInteger)widgetId
                            x:(float)x
                            y:(float)y
                           dx:(float)dx
                           dy:(float)dy
                  wheelRadius:(float)wheelRadius
                        nowMs:(int64_t)nowMs;
- (NSString *)vkRuntimeStatusJSON:(int64_t)nowMs;
- (void)setAllVkWidgetsVisible:(BOOL)visible;
- (void)collapseAllVkFolders;

- (NSString *)tick:(int64_t)nowMs nextWakeMs:(int64_t *)outNextWakeMs;
- (NSString *)androidKeyCodeToUiName:(NSInteger)androidCode;
- (NSString *)iosHidUsageToUiName:(NSInteger)hidUsage;
- (NSString *)macroDraftCommand:(NSString *)commandJSON;
- (NSString *)folderDraftCommand:(NSString *)commandJSON;

+ (NSString *)staticCatalogJSONForPlatform:(NSString *)platform;
+ (NSString *)builtinVkPlanCatalogJSON;
+ (NSString *)builtinVkPlanJSONForId:(NSString *)planId;
+ (NSString *)formatChord:(NSString *)canonicalChord forPlatform:(NSString *)platform;
+ (NSString *)computeWheelGeometryJSONWithRate:(NSInteger)rate
                                         scale:(float)scale
                                       density:(float)density
                                    slotCountN:(NSInteger)slotCountN;
+ (NSString *)computeTableGeometryJSONWithRate:(NSInteger)rate
                                         scale:(float)scale
                                       density:(float)density
                                    slotCountN:(NSInteger)slotCountN
                                     nonEmptyK:(NSInteger)nonEmptyK;
+ (NSInteger)compute8WayDirectionMaskWithDx:(float)dx
                                         dy:(float)dy
                              outerRadiusPx:(float)outerRadiusPx
                              deadzoneRatio:(float)deadzoneRatio;

@end

NS_ASSUME_NONNULL_END
