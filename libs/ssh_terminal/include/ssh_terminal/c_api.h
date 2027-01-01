#ifndef CROSSDESK_SSH_TERMINAL_C_API_H_
#define CROSSDESK_SSH_TERMINAL_C_API_H_

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct CdTermHandle CdTermHandle;

// Packed binary cell format for 60/120fps native rendering on iOS CoreText / Android Canvas / Slint.
// Zero JSON parsing per frame!
typedef struct CdTermGridHeader {
  int32_t cols;
  int32_t rows;
  int32_t cursor_row;
  int32_t cursor_col;
  int32_t cursor_visible;
  int32_t cursor_shape;
  int32_t alt_screen;
  int32_t bracketed_paste;
  int32_t scrollback_lines;
  int32_t scroll_offset;
  uint64_t revision;
  int32_t mouse_mode;
} CdTermGridHeader;

typedef struct CdTermPackedCell {
  uint32_t codepoint;
  uint32_t fg_argb;
  uint32_t bg_argb;
  uint16_t attrs;
  uint8_t width;
  uint8_t reserved;
} CdTermPackedCell;

typedef void (*CdTermGridDirtyCb)(void* user, int32_t tab_id);
typedef void (*CdTermTabUpdatedCb)(void* user, const char* tab_json);
typedef void (*CdTermClipboardCb)(void* user, int32_t tab_id, const char* utf8_text);
typedef void (*CdTermBellCb)(void* user, int32_t tab_id);
typedef void (*CdTermSendP2pFrameCb)(void* user, const char* data, size_t len);
typedef void (*CdTermSendP2pSignalCb)(void* user, uint16_t term_num, int32_t signal_code);
typedef void (*CdTermSendP2pFrameForDeviceCb)(void* user, const char* device_id,
                                              const char* data, size_t len);
typedef void (*CdTermSendP2pSignalForDeviceCb)(void* user, const char* device_id,
                                               uint16_t term_num, int32_t signal_code);
typedef void (*CdTermP2pListUpdatedCb)(void* user, const char* device_id);

CdTermHandle* cd_term_create(void);
void cd_term_destroy(CdTermHandle* h);

void cd_term_set_callbacks(CdTermHandle* h, void* user,
                           CdTermGridDirtyCb on_dirty,
                           CdTermTabUpdatedCb on_tab_updated,
                           CdTermClipboardCb on_clipboard,
                           CdTermBellCb on_bell,
                           CdTermSendP2pFrameCb on_send_p2p_frame,
                           CdTermSendP2pSignalCb on_send_p2p_signal);

void cd_term_set_p2p_device_callbacks(CdTermHandle* h, void* user,
                                      CdTermSendP2pFrameForDeviceCb on_send_p2p_frame_for_device,
                                      CdTermSendP2pSignalForDeviceCb on_send_p2p_signal_for_device,
                                      CdTermP2pListUpdatedCb on_p2p_list_updated);

// JSON config for SSH tab (host, port, username, authKind, password, privateKeyPem, passphrase,
// expectedFingerprint, acceptFingerprint, startupCommand, cols, rows, jumpHops[], portForwards[]).
int32_t cd_term_open_ssh_json(CdTermHandle* h, const char* title, const char* config_json);
int cd_term_reconnect_ssh(CdTermHandle* h, int32_t tab_id, const char* accept_fingerprint);
int cd_term_submit_auth_challenge_json(CdTermHandle* h, int32_t tab_id, const char* answers_json);
int cd_term_cancel_auth_challenge(CdTermHandle* h, int32_t tab_id);

// Track B: Zero-SSH P2P terminal
int32_t cd_term_open_p2p(CdTermHandle* h, const char* title, const char* shell,
                         const char* cwd, int32_t cols, int32_t rows, int persistent);
int32_t cd_term_open_p2p_for_device(CdTermHandle* h, const char* device_id,
                                    const char* title, const char* shell,
                                    const char* cwd, int32_t cols, int32_t rows, int persistent);
int32_t cd_term_attach_p2p(CdTermHandle* h, const char* remote_term_id, uint16_t remote_term_num,
                           const char* title, uint64_t known_offset, int32_t cols, int32_t rows);
int32_t cd_term_attach_p2p_for_device(CdTermHandle* h, const char* device_id,
                                      const char* remote_term_id, uint16_t remote_term_num,
                                      const char* title, uint64_t known_offset,
                                      int32_t cols, int32_t rows);
void cd_term_request_p2p_list(CdTermHandle* h);
void cd_term_request_p2p_list_for_device(CdTermHandle* h, const char* device_id);
void cd_term_terminate_p2p_session(CdTermHandle* h, uint16_t remote_term_num);
void cd_term_terminate_p2p_session_for_device(CdTermHandle* h, const char* device_id,
                                              uint16_t remote_term_num);
void cd_term_handle_p2p_frame(CdTermHandle* h, const char* data, size_t len);
void cd_term_handle_p2p_frame_for_device(CdTermHandle* h, const char* device_id,
                                         const char* data, size_t len);
void cd_term_mark_p2p_disconnected(CdTermHandle* h, const char* device_id, const char* reason);
char* cd_term_copy_p2p_sessions_json(CdTermHandle* h);
char* cd_term_copy_p2p_sessions_json_for_device(CdTermHandle* h, const char* device_id);
void cd_term_probe_ssh_alive(CdTermHandle* h);

void cd_term_close_tab(CdTermHandle* h, int32_t tab_id, int terminate_remote);
char* cd_term_copy_tabs_json(CdTermHandle* h);

// Input & VT
void cd_term_send_text(CdTermHandle* h, int32_t tab_id, const char* utf8, uint32_t mods);
void cd_term_send_raw(CdTermHandle* h, int32_t tab_id, const char* data, size_t len);
void cd_term_send_special_key(CdTermHandle* h, int32_t tab_id, int32_t special_key, uint32_t mods);
void cd_term_paste_text(CdTermHandle* h, int32_t tab_id, const char* utf8);
void cd_term_send_signal(CdTermHandle* h, int32_t tab_id, int32_t signal_code);
void cd_term_resize(CdTermHandle* h, int32_t tab_id, int32_t cols, int32_t rows);
void cd_term_clear(CdTermHandle* h, int32_t tab_id);
int cd_term_send_mouse_event(CdTermHandle* h, int32_t tab_id, int32_t row, int32_t col,
                             int32_t button, int pressed, uint32_t mods);
int cd_term_send_mouse_move(CdTermHandle* h, int32_t tab_id, int32_t row, int32_t col,
                            uint32_t mods);
int cd_term_send_focus(CdTermHandle* h, int32_t tab_id, int focused);

// High-speed packed grid copy: writes header + (rows*cols) CdTermPackedCell into caller buffer.
// Pass cells_out=NULL to query required cell count. Returns cell count written, or 0 if tab missing.
int32_t cd_term_copy_packed_grid(CdTermHandle* h, int32_t tab_id, int32_t scroll_offset,
                                 CdTermGridHeader* header_out,
                                 CdTermPackedCell* cells_out, int32_t max_cells);
int32_t cd_term_copy_packed_grid_ex(CdTermHandle* h, int32_t tab_id, int32_t scroll_offset,
                                    int light_theme,
                                    CdTermGridHeader* header_out,
                                    CdTermPackedCell* cells_out, int32_t max_cells);
char* cd_term_extract_text(CdTermHandle* h, int32_t tab_id, int32_t scroll_offset,
                           int32_t start_row, int32_t start_col,
                           int32_t end_row, int32_t end_col);

// Live Local (-L) Port Forwarding
char* cd_term_add_port_forward_json(CdTermHandle* h, int32_t tab_id, const char* rule_json);
int cd_term_remove_port_forward(CdTermHandle* h, int32_t tab_id, const char* rule_id);
char* cd_term_copy_port_forwards_json(CdTermHandle* h, int32_t tab_id);

// SFTP operations (returns newly allocated JSON result string; free with cd_term_free_string)
char* cd_term_sftp_list_json(CdTermHandle* h, int32_t tab_id, const char* remote_path);
char* cd_term_sftp_download_json(CdTermHandle* h, int32_t tab_id,
                                 const char* remote_path, const char* local_path);
char* cd_term_sftp_upload_json(CdTermHandle* h, int32_t tab_id,
                               const char* local_path, const char* remote_path);
int32_t cd_term_sftp_begin_transfer(CdTermHandle* h);
char* cd_term_sftp_download_tracked_json(CdTermHandle* h, int32_t tab_id, int32_t transfer_id,
                                         const char* remote_path, const char* local_path);
char* cd_term_sftp_upload_tracked_json(CdTermHandle* h, int32_t tab_id, int32_t transfer_id,
                                       const char* local_path, const char* remote_path);
char* cd_term_sftp_transfer_progress_json(CdTermHandle* h, int32_t transfer_id);
int cd_term_sftp_cancel_transfer(CdTermHandle* h, int32_t transfer_id);
char* cd_term_sftp_mkdir_json(CdTermHandle* h, int32_t tab_id, const char* remote_path);
char* cd_term_sftp_rename_json(CdTermHandle* h, int32_t tab_id,
                               const char* old_path, const char* new_path);
char* cd_term_sftp_remove_json(CdTermHandle* h, int32_t tab_id,
                               const char* remote_path, int is_dir);

// Standalone SSH Test Connection & Smart Target Parser
char* cd_term_test_ssh_json(const char* config_json);
char* cd_term_parse_quick_target_json(const char* raw_input);

// Global UI message translator hook (returns bytes written, excluding NUL; 0 => fallback to key)
typedef size_t (*CdTermTranslateCb)(void* user, const char* key, char* out_buf, size_t out_cap);
void cd_term_set_translator(void* user, CdTermTranslateCb cb);

void cd_term_free_string(char* str);

#ifdef __cplusplus
}
#endif

#endif  // CROSSDESK_SSH_TERMINAL_C_API_H_
