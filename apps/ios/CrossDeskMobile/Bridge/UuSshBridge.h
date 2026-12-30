#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// Packed terminal grid snapshot for high-FPS CoreText rendering (zero JSON per frame).
@interface UuTermGridSnapshot : NSObject
@property(nonatomic, readonly) NSInteger cols;
@property(nonatomic, readonly) NSInteger rows;
@property(nonatomic, readonly) NSInteger cursorRow;
@property(nonatomic, readonly) NSInteger cursorCol;
@property(nonatomic, readonly) BOOL cursorVisible;
@property(nonatomic, readonly) NSInteger cursorShape;
@property(nonatomic, readonly) BOOL altScreen;
@property(nonatomic, readonly) BOOL bracketedPaste;
@property(nonatomic, readonly) NSInteger scrollbackLines;
@property(nonatomic, readonly) NSInteger scrollOffset;
@property(nonatomic, readonly) NSInteger mouseMode;
@property(nonatomic, readonly) uint64_t revision;
/// Raw array of `cols * rows` packed `CdTermPackedCell` structs (16 bytes each:
/// uint32 codepoint, uint32 fg_argb, uint32 bg_argb, uint16 attrs, uint8 width, uint8 reserved).
@property(nonatomic, readonly) NSData *cellsData;
@end

@protocol UuSshBridgeDelegate <NSObject>
@optional
- (void)sshBridge:(id)bridge gridDidChangeForTab:(int32_t)tabId;
- (void)sshBridge:(id)bridge tabDidUpdateJSON:(NSString *)tabJSON;
- (void)sshBridge:(id)bridge didReceiveClipboardText:(NSString *)text forTab:(int32_t)tabId;
- (void)sshBridge:(id)bridge didRingBellForTab:(int32_t)tabId;
- (void)sshBridge:(id)bridge sendP2pFrame:(NSData *)frameData;
- (void)sshBridge:(id)bridge sendP2pOobSignal:(int32_t)signalCode termNum:(uint16_t)termNum;
- (void)sshBridge:(id)bridge sendP2pFrame:(NSData *)frameData forDevice:(NSString *)deviceId;
- (void)sshBridge:(id)bridge
 sendP2pOobSignal:(int32_t)signalCode
          termNum:(uint16_t)termNum
        forDevice:(NSString *)deviceId;
- (void)sshBridge:(id)bridge p2pListDidUpdateForDevice:(NSString *)deviceId;
@end

/// Objective-C++ bridge around `libs/ssh_terminal` (`cd_term_*` C ABI).
/// Owns both Track A (libssh2 + ProxyJump + SFTP + Local -L forwarding) and Track B (Zero-SSH P2P PTY).
@interface UuSshBridge : NSObject
@property(nonatomic, weak, nullable) id<UuSshBridgeDelegate> delegate;

- (int32_t)openSshTabWithTitle:(NSString *)title configJSON:(NSString *)configJSON;
- (BOOL)reconnectSshTab:(int32_t)tabId acceptFingerprint:(nullable NSString *)fingerprint;
- (BOOL)submitAuthChallengeJSON:(NSString *)answersJSON forTab:(int32_t)tabId;
- (BOOL)cancelAuthChallengeForTab:(int32_t)tabId;

- (int32_t)openP2pTabWithTitle:(NSString *)title
                         shell:(NSString *)shell
                           cwd:(NSString *)cwd
                          cols:(int32_t)cols
                          rows:(int32_t)rows
                    persistent:(BOOL)persistent;
- (int32_t)openP2pTabForDevice:(NSString *)deviceId
                         title:(NSString *)title
                         shell:(NSString *)shell
                           cwd:(NSString *)cwd
                          cols:(int32_t)cols
                          rows:(int32_t)rows
                    persistent:(BOOL)persistent;
- (int32_t)attachP2pTabWithRemoteId:(NSString *)remoteTermId
                            termNum:(uint16_t)termNum
                              title:(NSString *)title
                        knownOffset:(uint64_t)knownOffset
                               cols:(int32_t)cols
                               rows:(int32_t)rows;
- (int32_t)attachP2pTabForDevice:(NSString *)deviceId
                        remoteId:(NSString *)remoteTermId
                         termNum:(uint16_t)termNum
                           title:(NSString *)title
                     knownOffset:(uint64_t)knownOffset
                            cols:(int32_t)cols
                            rows:(int32_t)rows;
- (void)requestP2pSessionList;
- (void)requestP2pSessionListForDevice:(NSString *)deviceId;
- (void)terminateRemoteP2pSession:(uint16_t)remoteTermNum;
- (void)terminateRemoteP2pSession:(uint16_t)remoteTermNum forDevice:(NSString *)deviceId;
- (void)handleInboundP2pFrame:(NSData *)frameData;
- (void)handleInboundP2pFrame:(NSData *)frameData forDevice:(NSString *)deviceId;
- (void)markP2pDisconnectedForDevice:(NSString *)deviceId reason:(NSString *)reason;
- (NSString *)p2pSessionsJSON;
- (NSString *)p2pSessionsJSONForDevice:(NSString *)deviceId;
- (void)probeSshAlive;

- (void)closeTab:(int32_t)tabId terminateRemote:(BOOL)terminateRemote;
- (NSString *)tabsJSON;

- (void)sendText:(NSString *)utf8 mods:(uint32_t)mods toTab:(int32_t)tabId;
- (void)sendRawData:(NSData *)bytes toTab:(int32_t)tabId;
- (void)sendSpecialKey:(int32_t)specialKey mods:(uint32_t)mods toTab:(int32_t)tabId;
- (void)pasteText:(NSString *)utf8 toTab:(int32_t)tabId;
- (void)sendSignal:(int32_t)signalCode toTab:(int32_t)tabId;
- (void)resizeTab:(int32_t)tabId cols:(int32_t)cols rows:(int32_t)rows;
- (void)clearTab:(int32_t)tabId;
- (BOOL)sendMouseEventForTab:(int32_t)tabId
                         row:(int32_t)row
                         col:(int32_t)col
                      button:(int32_t)button
                     pressed:(BOOL)pressed
                        mods:(uint32_t)mods;
- (BOOL)sendMouseMoveForTab:(int32_t)tabId
                        row:(int32_t)row
                        col:(int32_t)col
                       mods:(uint32_t)mods;
- (BOOL)sendFocus:(BOOL)focused forTab:(int32_t)tabId;

- (nullable UuTermGridSnapshot *)snapshotGridForTab:(int32_t)tabId scrollOffset:(int32_t)scrollOffset;
- (nullable UuTermGridSnapshot *)snapshotGridForTab:(int32_t)tabId
                                       scrollOffset:(int32_t)scrollOffset
                                         lightTheme:(BOOL)lightTheme;
- (NSString *)extractTextForTab:(int32_t)tabId
                   scrollOffset:(int32_t)scrollOffset
                       startRow:(int32_t)startRow
                       startCol:(int32_t)startCol
                         endRow:(int32_t)endRow
                         endCol:(int32_t)endCol;

// Live Local (-L) Port Forwarding
- (NSString *)addPortForwardJSON:(NSString *)ruleJSON forTab:(int32_t)tabId;
- (BOOL)removePortForward:(NSString *)ruleId forTab:(int32_t)tabId;
- (NSString *)portForwardsJSONForTab:(int32_t)tabId;

// SFTP (call from background queue)
- (NSString *)sftpListDir:(NSString *)remotePath forTab:(int32_t)tabId;
- (NSString *)sftpDownloadRemote:(NSString *)remotePath toLocal:(NSString *)localPath forTab:(int32_t)tabId;
- (NSString *)sftpUploadLocal:(NSString *)localPath toRemote:(NSString *)remotePath forTab:(int32_t)tabId;
- (int32_t)sftpBeginTransfer;
- (NSString *)sftpDownloadTracked:(int32_t)transferId
                           remote:(NSString *)remotePath
                          toLocal:(NSString *)localPath
                           forTab:(int32_t)tabId;
- (NSString *)sftpUploadTracked:(int32_t)transferId
                          local:(NSString *)localPath
                       toRemote:(NSString *)remotePath
                         forTab:(int32_t)tabId;
- (NSString *)sftpTransferProgressJSON:(int32_t)transferId;
- (BOOL)sftpCancelTransfer:(int32_t)transferId;
- (NSString *)sftpMkdir:(NSString *)remotePath forTab:(int32_t)tabId;
- (NSString *)sftpRename:(NSString *)oldPath to:(NSString *)newPath forTab:(int32_t)tabId;
- (NSString *)sftpRemove:(NSString *)remotePath isDir:(BOOL)isDir forTab:(int32_t)tabId;

+ (NSString *)testSshConnectionJSON:(NSString *)configJSON;
+ (NSString *)parseQuickTargetJSON:(NSString *)rawInput;
@end

NS_ASSUME_NONNULL_END
