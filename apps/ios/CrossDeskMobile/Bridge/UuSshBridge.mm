#import "UuSshBridge.h"
#include "ssh_terminal/c_api.h"

#include <cstring>
#include <memory>
#include <mutex>

namespace {

struct BridgeCallbackState {
  std::mutex mutex;
  bool alive = true;
  __weak UuSshBridge *owner = nil;
};

size_t TranslateSshKeyIos(void * /*user*/, const char *key, char *out_buf, size_t out_cap) {
  if (!key || !out_buf || out_cap == 0) return 0;
  @autoreleasepool {
    NSString *nsKey = [NSString stringWithUTF8String:key];
    if (!nsKey) return 0;
    NSString *localized = NSLocalizedString(nsKey, @"");
    const char *utf8 = [localized UTF8String];
    if (!utf8) return 0;
    const size_t len = std::strlen(utf8);
    const size_t n = std::min(len, out_cap - 1);
    std::memcpy(out_buf, utf8, n);
    out_buf[n] = '\0';
    return n;
  }
}

NSString *DecodeLossyUTF8(const char *raw, size_t len) {
  if (!raw || len == 0) return @"";
  NSString *str = [[NSString alloc] initWithBytes:raw length:len encoding:NSUTF8StringEncoding];
  if (str) return str;
  // Lossy decode fallback so malformed bytes from remote shells never turn into nil / empty.
  NSString *converted = nil;
  NSData *data = [NSData dataWithBytesNoCopy:const_cast<char *>(raw) length:len freeWhenDone:NO];
  [NSString stringEncodingForData:data
                  encodingOptions:@{
                    NSStringEncodingDetectionSuggestedEncodingsKey: @[@(NSUTF8StringEncoding)],
                    NSStringEncodingDetectionAllowLossyKey: @YES,
                  }
                  convertedString:&converted
              usedLossyConversion:NULL];
  if (converted) return converted;
  NSString *latin1 =
      [[NSString alloc] initWithBytes:raw length:len encoding:NSISOLatin1StringEncoding];
  return latin1 ?: @"";
}

NSString *DecodeLossyCString(const char *raw) {
  if (!raw || raw[0] == '\0') return @"";
  return DecodeLossyUTF8(raw, std::strlen(raw));
}

UuSshBridge *LockOwner(void *user) {
  if (!user) return nil;
  auto *sp = static_cast<std::shared_ptr<BridgeCallbackState> *>(user);
  if (!sp || !(*sp)) return nil;
  std::lock_guard<std::mutex> lock((*sp)->mutex);
  if (!(*sp)->alive) return nil;
  return (*sp)->owner;
}

}  // namespace

@interface UuTermGridSnapshot ()
@property(nonatomic, readwrite) NSInteger cols;
@property(nonatomic, readwrite) NSInteger rows;
@property(nonatomic, readwrite) NSInteger cursorRow;
@property(nonatomic, readwrite) NSInteger cursorCol;
@property(nonatomic, readwrite) BOOL cursorVisible;
@property(nonatomic, readwrite) NSInteger cursorShape;
@property(nonatomic, readwrite) BOOL altScreen;
@property(nonatomic, readwrite) BOOL bracketedPaste;
@property(nonatomic, readwrite) NSInteger scrollbackLines;
@property(nonatomic, readwrite) NSInteger scrollOffset;
@property(nonatomic, readwrite) NSInteger mouseMode;
@property(nonatomic, readwrite) uint64_t revision;
@property(nonatomic, readwrite) NSData *cellsData;
@end

@implementation UuTermGridSnapshot
@end

static NSString *ConsumeCString(char *raw) {
  if (!raw) return @"";
  NSString *str = DecodeLossyCString(raw);
  cd_term_free_string(raw);
  return str;
}

static void OnGridDirty(void *user, int32_t tabId) {
  UuSshBridge *bridge = LockOwner(user);
  if (!bridge) return;
  __weak UuSshBridge *weakSelf = bridge;
  dispatch_async(dispatch_get_main_queue(), ^{
    UuSshBridge *strongSelf = weakSelf;
    if (strongSelf && [strongSelf.delegate respondsToSelector:@selector(sshBridge:gridDidChangeForTab:)]) {
      [strongSelf.delegate sshBridge:strongSelf gridDidChangeForTab:tabId];
    }
  });
}

static void OnTabUpdated(void *user, const char *tabJson) {
  UuSshBridge *bridge = LockOwner(user);
  if (!bridge || !tabJson) return;
  NSString *jsonCopy = DecodeLossyCString(tabJson);
  if (jsonCopy.length == 0) jsonCopy = @"{}";
  __weak UuSshBridge *weakSelf = bridge;
  dispatch_async(dispatch_get_main_queue(), ^{
    UuSshBridge *strongSelf = weakSelf;
    if (strongSelf && [strongSelf.delegate respondsToSelector:@selector(sshBridge:tabDidUpdateJSON:)]) {
      [strongSelf.delegate sshBridge:strongSelf tabDidUpdateJSON:jsonCopy];
    }
  });
}

static void OnClipboard(void *user, int32_t tabId, const char *utf8) {
  UuSshBridge *bridge = LockOwner(user);
  if (!bridge || !utf8) return;
  NSString *text = DecodeLossyCString(utf8);
  __weak UuSshBridge *weakSelf = bridge;
  dispatch_async(dispatch_get_main_queue(), ^{
    UuSshBridge *strongSelf = weakSelf;
    if (strongSelf && [strongSelf.delegate respondsToSelector:@selector(sshBridge:didReceiveClipboardText:forTab:)]) {
      [strongSelf.delegate sshBridge:strongSelf didReceiveClipboardText:text forTab:tabId];
    }
  });
}

static void OnBell(void *user, int32_t tabId) {
  UuSshBridge *bridge = LockOwner(user);
  if (!bridge) return;
  __weak UuSshBridge *weakSelf = bridge;
  dispatch_async(dispatch_get_main_queue(), ^{
    UuSshBridge *strongSelf = weakSelf;
    if (strongSelf && [strongSelf.delegate respondsToSelector:@selector(sshBridge:didRingBellForTab:)]) {
      [strongSelf.delegate sshBridge:strongSelf didRingBellForTab:tabId];
    }
  });
}

static void OnSendP2pFrameForDevice(void *user, const char *deviceId, const char *data, size_t len) {
  UuSshBridge *bridge = LockOwner(user);
  if (!bridge || !data || len == 0) return;
  NSData *payload = [NSData dataWithBytes:data length:len];
  NSString *dev = DecodeLossyCString(deviceId);
  id<UuSshBridgeDelegate> delegate = bridge.delegate;
  if ([delegate respondsToSelector:@selector(sshBridge:sendP2pFrame:forDevice:)]) {
    [delegate sshBridge:bridge sendP2pFrame:payload forDevice:dev];
  } else if ([delegate respondsToSelector:@selector(sshBridge:sendP2pFrame:)]) {
    [delegate sshBridge:bridge sendP2pFrame:payload];
  }
}

static void OnSendP2pSignalForDevice(void *user, const char *deviceId,
                                     uint16_t termNum, int32_t sigCode) {
  UuSshBridge *bridge = LockOwner(user);
  if (!bridge) return;
  NSString *dev = DecodeLossyCString(deviceId);
  id<UuSshBridgeDelegate> delegate = bridge.delegate;
  if ([delegate respondsToSelector:@selector(sshBridge:sendP2pOobSignal:termNum:forDevice:)]) {
    [delegate sshBridge:bridge sendP2pOobSignal:sigCode termNum:termNum forDevice:dev];
  } else if ([delegate respondsToSelector:@selector(sshBridge:sendP2pOobSignal:termNum:)]) {
    [delegate sshBridge:bridge sendP2pOobSignal:sigCode termNum:termNum];
  }
}

static void OnP2pListUpdated(void *user, const char *deviceId) {
  UuSshBridge *bridge = LockOwner(user);
  if (!bridge) return;
  NSString *dev = DecodeLossyCString(deviceId);
  __weak UuSshBridge *weakSelf = bridge;
  dispatch_async(dispatch_get_main_queue(), ^{
    UuSshBridge *strongSelf = weakSelf;
    if (strongSelf &&
        [strongSelf.delegate respondsToSelector:@selector(sshBridge:p2pListDidUpdateForDevice:)]) {
      [strongSelf.delegate sshBridge:strongSelf p2pListDidUpdateForDevice:dev];
    }
  });
}

@implementation UuSshBridge {
  CdTermHandle *_handle;
  std::shared_ptr<BridgeCallbackState> *_cbCtx;
}

- (instancetype)init {
  self = [super init];
  if (self) {
    auto state = std::make_shared<BridgeCallbackState>();
    state->owner = self;
    _cbCtx = new std::shared_ptr<BridgeCallbackState>(std::move(state));
    cd_term_set_translator(NULL, TranslateSshKeyIos);
    _handle = cd_term_create();
    cd_term_set_callbacks(_handle, _cbCtx,
                          OnGridDirty, OnTabUpdated, OnClipboard, OnBell,
                          NULL, NULL);
    cd_term_set_p2p_device_callbacks(_handle, _cbCtx,
                                     OnSendP2pFrameForDevice,
                                     OnSendP2pSignalForDevice,
                                     OnP2pListUpdated);
  }
  return self;
}

- (void)dealloc {
  if (_cbCtx && *_cbCtx) {
    std::lock_guard<std::mutex> lock((*_cbCtx)->mutex);
    (*_cbCtx)->alive = false;
    (*_cbCtx)->owner = nil;
  }
  if (_handle) {
    cd_term_set_callbacks(_handle, NULL, NULL, NULL, NULL, NULL, NULL, NULL);
    cd_term_set_p2p_device_callbacks(_handle, NULL, NULL, NULL, NULL);
    // cd_term_destroy joins all background SSH workers before returning,
    // guaranteeing no callback can dereference _cbCtx afterwards.
    cd_term_destroy(_handle);
    _handle = NULL;
  }
  if (_cbCtx) {
    delete _cbCtx;
    _cbCtx = nullptr;
  }
}

- (int32_t)openSshTabWithTitle:(NSString *)title configJSON:(NSString *)configJSON {
  return cd_term_open_ssh_json(_handle, title.UTF8String, configJSON.UTF8String);
}

- (BOOL)reconnectSshTab:(int32_t)tabId acceptFingerprint:(nullable NSString *)fingerprint {
  return cd_term_reconnect_ssh(_handle, tabId, fingerprint ? fingerprint.UTF8String : "") != 0;
}

- (BOOL)submitAuthChallengeJSON:(NSString *)answersJSON forTab:(int32_t)tabId {
  return cd_term_submit_auth_challenge_json(_handle, tabId, answersJSON.UTF8String) != 0;
}

- (BOOL)cancelAuthChallengeForTab:(int32_t)tabId {
  return cd_term_cancel_auth_challenge(_handle, tabId) != 0;
}

- (int32_t)openP2pTabWithTitle:(NSString *)title
                         shell:(NSString *)shell
                           cwd:(NSString *)cwd
                          cols:(int32_t)cols
                          rows:(int32_t)rows
                    persistent:(BOOL)persistent {
  return [self openP2pTabForDevice:@""
                             title:title
                             shell:shell
                               cwd:cwd
                              cols:cols
                              rows:rows
                        persistent:persistent];
}

- (int32_t)openP2pTabForDevice:(NSString *)deviceId
                         title:(NSString *)title
                         shell:(NSString *)shell
                           cwd:(NSString *)cwd
                          cols:(int32_t)cols
                          rows:(int32_t)rows
                    persistent:(BOOL)persistent {
  return cd_term_open_p2p_for_device(_handle, deviceId.UTF8String, title.UTF8String,
                                     shell.UTF8String, cwd.UTF8String,
                                     cols, rows, persistent ? 1 : 0);
}

- (int32_t)attachP2pTabWithRemoteId:(NSString *)remoteTermId
                            termNum:(uint16_t)termNum
                              title:(NSString *)title
                        knownOffset:(uint64_t)knownOffset
                               cols:(int32_t)cols
                               rows:(int32_t)rows {
  return [self attachP2pTabForDevice:@""
                            remoteId:remoteTermId
                             termNum:termNum
                               title:title
                         knownOffset:knownOffset
                                cols:cols
                                rows:rows];
}

- (int32_t)attachP2pTabForDevice:(NSString *)deviceId
                        remoteId:(NSString *)remoteTermId
                         termNum:(uint16_t)termNum
                           title:(NSString *)title
                     knownOffset:(uint64_t)knownOffset
                            cols:(int32_t)cols
                            rows:(int32_t)rows {
  return cd_term_attach_p2p_for_device(_handle, deviceId.UTF8String, remoteTermId.UTF8String,
                                       termNum, title.UTF8String, knownOffset, cols, rows);
}

- (void)requestP2pSessionList {
  [self requestP2pSessionListForDevice:@""];
}

- (void)requestP2pSessionListForDevice:(NSString *)deviceId {
  cd_term_request_p2p_list_for_device(_handle, deviceId.UTF8String);
}

- (void)terminateRemoteP2pSession:(uint16_t)remoteTermNum {
  [self terminateRemoteP2pSession:remoteTermNum forDevice:@""];
}

- (void)terminateRemoteP2pSession:(uint16_t)remoteTermNum forDevice:(NSString *)deviceId {
  cd_term_terminate_p2p_session_for_device(_handle, deviceId.UTF8String, remoteTermNum);
}

- (void)handleInboundP2pFrame:(NSData *)frameData {
  [self handleInboundP2pFrame:frameData forDevice:@""];
}

- (void)handleInboundP2pFrame:(NSData *)frameData forDevice:(NSString *)deviceId {
  if (frameData.length == 0) return;
  cd_term_handle_p2p_frame_for_device(_handle, deviceId.UTF8String,
                                      static_cast<const char *>(frameData.bytes), frameData.length);
}

- (void)markP2pDisconnectedForDevice:(NSString *)deviceId reason:(NSString *)reason {
  cd_term_mark_p2p_disconnected(_handle, deviceId.UTF8String, reason.UTF8String);
}

- (NSString *)p2pSessionsJSON {
  return [self p2pSessionsJSONForDevice:@""];
}

- (NSString *)p2pSessionsJSONForDevice:(NSString *)deviceId {
  return ConsumeCString(cd_term_copy_p2p_sessions_json_for_device(_handle, deviceId.UTF8String));
}

- (void)probeSshAlive {
  cd_term_probe_ssh_alive(_handle);
}

- (void)closeTab:(int32_t)tabId terminateRemote:(BOOL)terminateRemote {
  cd_term_close_tab(_handle, tabId, terminateRemote ? 1 : 0);
}

- (NSString *)tabsJSON {
  return ConsumeCString(cd_term_copy_tabs_json(_handle));
}

- (void)sendText:(NSString *)utf8 mods:(uint32_t)mods toTab:(int32_t)tabId {
  if (utf8.length == 0) return;
  cd_term_send_text(_handle, tabId, utf8.UTF8String, mods);
}

- (void)sendRawData:(NSData *)bytes toTab:(int32_t)tabId {
  if (bytes.length == 0) return;
  cd_term_send_raw(_handle, tabId, static_cast<const char *>(bytes.bytes), bytes.length);
}

- (void)sendSpecialKey:(int32_t)specialKey mods:(uint32_t)mods toTab:(int32_t)tabId {
  cd_term_send_special_key(_handle, tabId, specialKey, mods);
}

- (void)pasteText:(NSString *)utf8 toTab:(int32_t)tabId {
  if (utf8.length == 0) return;
  cd_term_paste_text(_handle, tabId, utf8.UTF8String);
}

- (void)sendSignal:(int32_t)signalCode toTab:(int32_t)tabId {
  cd_term_send_signal(_handle, tabId, signalCode);
}

- (void)resizeTab:(int32_t)tabId cols:(int32_t)cols rows:(int32_t)rows {
  cd_term_resize(_handle, tabId, cols, rows);
}

- (void)clearTab:(int32_t)tabId {
  cd_term_clear(_handle, tabId);
}

- (BOOL)sendMouseEventForTab:(int32_t)tabId
                         row:(int32_t)row
                         col:(int32_t)col
                      button:(int32_t)button
                     pressed:(BOOL)pressed
                        mods:(uint32_t)mods {
  return cd_term_send_mouse_event(_handle, tabId, row, col, button, pressed ? 1 : 0, mods) != 0;
}

- (BOOL)sendMouseMoveForTab:(int32_t)tabId
                        row:(int32_t)row
                        col:(int32_t)col
                       mods:(uint32_t)mods {
  return cd_term_send_mouse_move(_handle, tabId, row, col, mods) != 0;
}

- (BOOL)sendFocus:(BOOL)focused forTab:(int32_t)tabId {
  return cd_term_send_focus(_handle, tabId, focused ? 1 : 0) != 0;
}

- (nullable UuTermGridSnapshot *)snapshotGridForTab:(int32_t)tabId scrollOffset:(int32_t)scrollOffset {
  return [self snapshotGridForTab:tabId scrollOffset:scrollOffset lightTheme:NO];
}

- (nullable UuTermGridSnapshot *)snapshotGridForTab:(int32_t)tabId
                                       scrollOffset:(int32_t)scrollOffset
                                         lightTheme:(BOOL)lightTheme {
  CdTermGridHeader hdr{};
  int32_t cap = cd_term_copy_packed_grid_ex(_handle, tabId, scrollOffset,
                                            lightTheme ? 1 : 0, &hdr, NULL, 0);
  if (cap <= 0) return nil;
  // Retry up to 3 times if a concurrent resize changed grid dimensions between
  // the size query and the cell copy so hdr.cols * hdr.rows ALWAYS matches cellsData.
  for (int attempt = 0; attempt < 3; ++attempt) {
    NSMutableData *buf =
        [NSMutableData dataWithLength:static_cast<NSUInteger>(cap) * sizeof(CdTermPackedCell)];
    CdTermGridHeader snapHdr{};
    const int32_t written = cd_term_copy_packed_grid_ex(
        _handle, tabId, scrollOffset, lightTheme ? 1 : 0, &snapHdr,
        static_cast<CdTermPackedCell *>(buf.mutableBytes), cap);
    if (written <= 0) return nil;
    const int32_t expected = snapHdr.cols * snapHdr.rows;
    if (expected > 0 && written == expected) {
      buf.length = static_cast<NSUInteger>(expected) * sizeof(CdTermPackedCell);
      UuTermGridSnapshot *snap = [[UuTermGridSnapshot alloc] init];
      snap.cols = snapHdr.cols;
      snap.rows = snapHdr.rows;
      snap.cursorRow = snapHdr.cursor_row;
      snap.cursorCol = snapHdr.cursor_col;
      snap.cursorVisible = snapHdr.cursor_visible != 0;
      snap.cursorShape = snapHdr.cursor_shape;
      snap.altScreen = snapHdr.alt_screen != 0;
      snap.bracketedPaste = snapHdr.bracketed_paste != 0;
      snap.scrollbackLines = snapHdr.scrollback_lines;
      snap.scrollOffset = snapHdr.scroll_offset;
      snap.mouseMode = snapHdr.mouse_mode;
      snap.revision = snapHdr.revision;
      snap.cellsData = buf;
      return snap;
    }
    if (expected <= 0) return nil;
    cap = expected;
  }
  return nil;
}

- (NSString *)extractTextForTab:(int32_t)tabId
                   scrollOffset:(int32_t)scrollOffset
                       startRow:(int32_t)startRow
                       startCol:(int32_t)startCol
                         endRow:(int32_t)endRow
                         endCol:(int32_t)endCol {
  return ConsumeCString(cd_term_extract_text(_handle, tabId, scrollOffset,
                                             startRow, startCol, endRow, endCol));
}

- (NSString *)addPortForwardJSON:(NSString *)ruleJSON forTab:(int32_t)tabId {
  return ConsumeCString(cd_term_add_port_forward_json(_handle, tabId, ruleJSON.UTF8String));
}

- (BOOL)removePortForward:(NSString *)ruleId forTab:(int32_t)tabId {
  return cd_term_remove_port_forward(_handle, tabId, ruleId.UTF8String) != 0;
}

- (NSString *)portForwardsJSONForTab:(int32_t)tabId {
  return ConsumeCString(cd_term_copy_port_forwards_json(_handle, tabId));
}

- (NSString *)sftpListDir:(NSString *)remotePath forTab:(int32_t)tabId {
  return ConsumeCString(cd_term_sftp_list_json(_handle, tabId, remotePath.UTF8String));
}

- (NSString *)sftpDownloadRemote:(NSString *)remotePath toLocal:(NSString *)localPath forTab:(int32_t)tabId {
  return ConsumeCString(cd_term_sftp_download_json(_handle, tabId, remotePath.UTF8String, localPath.UTF8String));
}

- (NSString *)sftpUploadLocal:(NSString *)localPath toRemote:(NSString *)remotePath forTab:(int32_t)tabId {
  return ConsumeCString(cd_term_sftp_upload_json(_handle, tabId, localPath.UTF8String, remotePath.UTF8String));
}

- (int32_t)sftpBeginTransfer {
  return cd_term_sftp_begin_transfer(_handle);
}

- (NSString *)sftpDownloadTracked:(int32_t)transferId
                           remote:(NSString *)remotePath
                          toLocal:(NSString *)localPath
                           forTab:(int32_t)tabId {
  return ConsumeCString(cd_term_sftp_download_tracked_json(
      _handle, tabId, transferId, remotePath.UTF8String, localPath.UTF8String));
}

- (NSString *)sftpUploadTracked:(int32_t)transferId
                          local:(NSString *)localPath
                       toRemote:(NSString *)remotePath
                         forTab:(int32_t)tabId {
  return ConsumeCString(cd_term_sftp_upload_tracked_json(
      _handle, tabId, transferId, localPath.UTF8String, remotePath.UTF8String));
}

- (NSString *)sftpTransferProgressJSON:(int32_t)transferId {
  return ConsumeCString(cd_term_sftp_transfer_progress_json(_handle, transferId));
}

- (BOOL)sftpCancelTransfer:(int32_t)transferId {
  return cd_term_sftp_cancel_transfer(_handle, transferId) != 0;
}

- (NSString *)sftpMkdir:(NSString *)remotePath forTab:(int32_t)tabId {
  return ConsumeCString(cd_term_sftp_mkdir_json(_handle, tabId, remotePath.UTF8String));
}

- (NSString *)sftpRename:(NSString *)oldPath to:(NSString *)newPath forTab:(int32_t)tabId {
  return ConsumeCString(cd_term_sftp_rename_json(_handle, tabId, oldPath.UTF8String, newPath.UTF8String));
}

- (NSString *)sftpRemove:(NSString *)remotePath isDir:(BOOL)isDir forTab:(int32_t)tabId {
  return ConsumeCString(cd_term_sftp_remove_json(_handle, tabId, remotePath.UTF8String, isDir ? 1 : 0));
}

+ (NSString *)testSshConnectionJSON:(NSString *)configJSON {
  return ConsumeCString(cd_term_test_ssh_json(configJSON.UTF8String));
}

+ (NSString *)parseQuickTargetJSON:(NSString *)rawInput {
  return ConsumeCString(cd_term_parse_quick_target_json(rawInput.UTF8String));
}

@end
