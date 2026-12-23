#import "UuSshBridge.h"
#include "ssh_terminal/c_api.h"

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
  NSString *str = [NSString stringWithUTF8String:raw] ?: @"";
  cd_term_free_string(raw);
  return str;
}

static void OnGridDirty(void *user, int32_t tabId) {
  UuSshBridge *bridge = (__bridge UuSshBridge *)user;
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
  UuSshBridge *bridge = (__bridge UuSshBridge *)user;
  if (!bridge || !tabJson) return;
  NSString *jsonCopy = [NSString stringWithUTF8String:tabJson] ?: @"{}";
  __weak UuSshBridge *weakSelf = bridge;
  dispatch_async(dispatch_get_main_queue(), ^{
    UuSshBridge *strongSelf = weakSelf;
    if (strongSelf && [strongSelf.delegate respondsToSelector:@selector(sshBridge:tabDidUpdateJSON:)]) {
      [strongSelf.delegate sshBridge:strongSelf tabDidUpdateJSON:jsonCopy];
    }
  });
}

static void OnClipboard(void *user, int32_t tabId, const char *utf8) {
  UuSshBridge *bridge = (__bridge UuSshBridge *)user;
  if (!bridge || !utf8) return;
  NSString *text = [NSString stringWithUTF8String:utf8] ?: @"";
  __weak UuSshBridge *weakSelf = bridge;
  dispatch_async(dispatch_get_main_queue(), ^{
    UuSshBridge *strongSelf = weakSelf;
    if (strongSelf && [strongSelf.delegate respondsToSelector:@selector(sshBridge:didReceiveClipboardText:forTab:)]) {
      [strongSelf.delegate sshBridge:strongSelf didReceiveClipboardText:text forTab:tabId];
    }
  });
}

static void OnBell(void *user, int32_t tabId) {
  UuSshBridge *bridge = (__bridge UuSshBridge *)user;
  if (!bridge) return;
  __weak UuSshBridge *weakSelf = bridge;
  dispatch_async(dispatch_get_main_queue(), ^{
    UuSshBridge *strongSelf = weakSelf;
    if (strongSelf && [strongSelf.delegate respondsToSelector:@selector(sshBridge:didRingBellForTab:)]) {
      [strongSelf.delegate sshBridge:strongSelf didRingBellForTab:tabId];
    }
  });
}

static void OnSendP2pFrame(void *user, const char *data, size_t len) {
  UuSshBridge *bridge = (__bridge UuSshBridge *)user;
  if (!bridge || !data || len == 0) return;
  NSData *payload = [NSData dataWithBytes:data length:len];
  if ([bridge.delegate respondsToSelector:@selector(sshBridge:sendP2pFrame:)]) {
    [bridge.delegate sshBridge:bridge sendP2pFrame:payload];
  }
}

static void OnSendP2pSignal(void *user, uint16_t termNum, int32_t sigCode) {
  UuSshBridge *bridge = (__bridge UuSshBridge *)user;
  if (!bridge) return;
  if ([bridge.delegate respondsToSelector:@selector(sshBridge:sendP2pOobSignal:termNum:)]) {
    [bridge.delegate sshBridge:bridge sendP2pOobSignal:sigCode termNum:termNum];
  }
}

@implementation UuSshBridge {
  CdTermHandle *_handle;
}

- (instancetype)init {
  self = [super init];
  if (self) {
    _handle = cd_term_create();
    cd_term_set_callbacks(_handle, (__bridge void *)self,
                          OnGridDirty, OnTabUpdated, OnClipboard, OnBell,
                          OnSendP2pFrame, OnSendP2pSignal);
  }
  return self;
}

- (void)dealloc {
  if (_handle) {
    cd_term_set_callbacks(_handle, NULL, NULL, NULL, NULL, NULL, NULL, NULL);
    cd_term_destroy(_handle);
    _handle = NULL;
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
  return cd_term_open_p2p(_handle, title.UTF8String, shell.UTF8String, cwd.UTF8String,
                          cols, rows, persistent ? 1 : 0);
}

- (int32_t)attachP2pTabWithRemoteId:(NSString *)remoteTermId
                            termNum:(uint16_t)termNum
                              title:(NSString *)title
                        knownOffset:(uint64_t)knownOffset
                               cols:(int32_t)cols
                               rows:(int32_t)rows {
  return cd_term_attach_p2p(_handle, remoteTermId.UTF8String, termNum, title.UTF8String,
                            knownOffset, cols, rows);
}

- (void)requestP2pSessionList {
  cd_term_request_p2p_list(_handle);
}

- (void)terminateRemoteP2pSession:(uint16_t)remoteTermNum {
  cd_term_terminate_p2p_session(_handle, remoteTermNum);
}

- (void)handleInboundP2pFrame:(NSData *)frameData {
  if (frameData.length == 0) return;
  cd_term_handle_p2p_frame(_handle, static_cast<const char *>(frameData.bytes), frameData.length);
}

- (NSString *)p2pSessionsJSON {
  return ConsumeCString(cd_term_copy_p2p_sessions_json(_handle));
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
  const int32_t needed = cd_term_copy_packed_grid_ex(_handle, tabId, scrollOffset,
                                                     lightTheme ? 1 : 0, &hdr, NULL, 0);
  if (needed <= 0) return nil;
  NSMutableData *buf = [NSMutableData dataWithLength:static_cast<NSUInteger>(needed) * sizeof(CdTermPackedCell)];
  const int32_t written = cd_term_copy_packed_grid_ex(
      _handle, tabId, scrollOffset, lightTheme ? 1 : 0, &hdr,
      static_cast<CdTermPackedCell *>(buf.mutableBytes), needed);
  if (written <= 0) return nil;
  UuTermGridSnapshot *snap = [[UuTermGridSnapshot alloc] init];
  snap.cols = hdr.cols;
  snap.rows = hdr.rows;
  snap.cursorRow = hdr.cursor_row;
  snap.cursorCol = hdr.cursor_col;
  snap.cursorVisible = hdr.cursor_visible != 0;
  snap.cursorShape = hdr.cursor_shape;
  snap.altScreen = hdr.alt_screen != 0;
  snap.bracketedPaste = hdr.bracketed_paste != 0;
  snap.scrollbackLines = hdr.scrollback_lines;
  snap.scrollOffset = hdr.scroll_offset;
  snap.mouseMode = hdr.mouse_mode;
  snap.revision = hdr.revision;
  snap.cellsData = buf;
  return snap;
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
