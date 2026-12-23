#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include <ssh_terminal/c_api.h>

namespace {

struct SshJniContext {
  JavaVM* vm = nullptr;
  jobject java_owner = nullptr;
  jmethodID on_dirty = nullptr;
  jmethodID on_tab_updated = nullptr;
  jmethodID on_clipboard = nullptr;
  jmethodID on_bell = nullptr;
  jmethodID on_send_p2p_frame = nullptr;
  jmethodID on_send_p2p_signal = nullptr;
  CdTermHandle* handle = nullptr;
  std::atomic<bool> destroyed{false};
};

struct ScopedJniEnv {
  JavaVM* vm = nullptr;
  JNIEnv* env = nullptr;
  bool attached = false;

  explicit ScopedJniEnv(JavaVM* jvm) : vm(jvm) {
    if (!vm) return;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
      if (vm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
        attached = true;
      } else {
        env = nullptr;
      }
    }
  }
  ~ScopedJniEnv() {
    if (attached && vm) vm->DetachCurrentThread();
  }
};

SshJniContext* Ctx(jlong ptr) {
  return reinterpret_cast<SshJniContext*>(ptr);
}

std::string JStr(JNIEnv* env, jstring s) {
  if (!s) return {};
  const char* chars = env->GetStringUTFChars(s, nullptr);
  std::string out = chars ? chars : "";
  if (chars) env->ReleaseStringUTFChars(s, chars);
  return out;
}

jstring ConsumeCString(JNIEnv* env, char* raw) {
  if (!raw) return env->NewStringUTF("");
  jstring out = env->NewStringUTF(raw);
  cd_term_free_string(raw);
  return out;
}

void CbGridDirty(void* user, int32_t tab_id) {
  auto* ctx = static_cast<SshJniContext*>(user);
  if (!ctx || ctx->destroyed.load() || !ctx->on_dirty) return;
  ScopedJniEnv scope(ctx->vm);
  if (!scope.env) return;
  scope.env->CallVoidMethod(ctx->java_owner, ctx->on_dirty, static_cast<jint>(tab_id));
  if (scope.env->ExceptionCheck()) scope.env->ExceptionClear();
}

void CbTabUpdated(void* user, const char* tab_json) {
  auto* ctx = static_cast<SshJniContext*>(user);
  if (!ctx || ctx->destroyed.load() || !ctx->on_tab_updated) return;
  ScopedJniEnv scope(ctx->vm);
  if (!scope.env) return;
  jstring jstr = scope.env->NewStringUTF(tab_json ? tab_json : "{}");
  scope.env->CallVoidMethod(ctx->java_owner, ctx->on_tab_updated, jstr);
  if (jstr) scope.env->DeleteLocalRef(jstr);
  if (scope.env->ExceptionCheck()) scope.env->ExceptionClear();
}

void CbClipboard(void* user, int32_t tab_id, const char* utf8_text) {
  auto* ctx = static_cast<SshJniContext*>(user);
  if (!ctx || ctx->destroyed.load() || !ctx->on_clipboard) return;
  ScopedJniEnv scope(ctx->vm);
  if (!scope.env) return;
  jstring jstr = scope.env->NewStringUTF(utf8_text ? utf8_text : "");
  scope.env->CallVoidMethod(ctx->java_owner, ctx->on_clipboard, static_cast<jint>(tab_id), jstr);
  if (jstr) scope.env->DeleteLocalRef(jstr);
  if (scope.env->ExceptionCheck()) scope.env->ExceptionClear();
}

void CbBell(void* user, int32_t tab_id) {
  auto* ctx = static_cast<SshJniContext*>(user);
  if (!ctx || ctx->destroyed.load() || !ctx->on_bell) return;
  ScopedJniEnv scope(ctx->vm);
  if (!scope.env) return;
  scope.env->CallVoidMethod(ctx->java_owner, ctx->on_bell, static_cast<jint>(tab_id));
  if (scope.env->ExceptionCheck()) scope.env->ExceptionClear();
}

void CbSendP2pFrame(void* user, const char* data, size_t len) {
  auto* ctx = static_cast<SshJniContext*>(user);
  if (!ctx || ctx->destroyed.load() || !ctx->on_send_p2p_frame || !data || len == 0) return;
  ScopedJniEnv scope(ctx->vm);
  if (!scope.env) return;
  jbyteArray arr = scope.env->NewByteArray(static_cast<jsize>(len));
  if (!arr) return;
  scope.env->SetByteArrayRegion(arr, 0, static_cast<jsize>(len),
                                reinterpret_cast<const jbyte*>(data));
  scope.env->CallVoidMethod(ctx->java_owner, ctx->on_send_p2p_frame, arr);
  scope.env->DeleteLocalRef(arr);
  if (scope.env->ExceptionCheck()) scope.env->ExceptionClear();
}

void CbSendP2pSignal(void* user, uint16_t term_num, int32_t signal_code) {
  auto* ctx = static_cast<SshJniContext*>(user);
  if (!ctx || ctx->destroyed.load() || !ctx->on_send_p2p_signal) return;
  ScopedJniEnv scope(ctx->vm);
  if (!scope.env) return;
  scope.env->CallVoidMethod(ctx->java_owner, ctx->on_send_p2p_signal,
                            static_cast<jint>(term_num), static_cast<jint>(signal_code));
  if (scope.env->ExceptionCheck()) scope.env->ExceptionClear();
}

jint CopyPackedGridImpl(JNIEnv* env, jlong ptr, jint tab_id, jint scroll_offset,
                        jboolean light_theme, jintArray out_header, jintArray out_cells) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle || !out_header) return 0;
  CdTermGridHeader hdr{};
  const int32_t count = cd_term_copy_packed_grid_ex(ctx->handle, tab_id, scroll_offset,
                                                    light_theme ? 1 : 0, &hdr, nullptr, 0);
  if (count <= 0) return 0;

  jint hbuf[13] = {
      hdr.cols,
      hdr.rows,
      hdr.cursor_row,
      hdr.cursor_col,
      hdr.cursor_visible,
      hdr.cursor_shape,
      hdr.alt_screen,
      hdr.bracketed_paste,
      hdr.scrollback_lines,
      hdr.scroll_offset,
      static_cast<jint>(hdr.revision & 0xFFFFFFFFu),
      static_cast<jint>((hdr.revision >> 32) & 0xFFFFFFFFu),
      hdr.mouse_mode,
  };
  const jsize hlen = env->GetArrayLength(out_header);
  if (hlen >= 13) {
    env->SetIntArrayRegion(out_header, 0, 13, hbuf);
  } else if (hlen >= 12) {
    env->SetIntArrayRegion(out_header, 0, 12, hbuf);
  }
  if (!out_cells) return count;

  const int32_t cap = env->GetArrayLength(out_cells) / 4;
  if (cap < count) return -count;

  std::vector<CdTermPackedCell> cells(static_cast<size_t>(count));
  const int32_t written = cd_term_copy_packed_grid_ex(
      ctx->handle, tab_id, scroll_offset, light_theme ? 1 : 0, &hdr, cells.data(), count);
  if (written <= 0) return 0;

  std::vector<jint> packed(static_cast<size_t>(written) * 4);
  for (int32_t i = 0; i < written; ++i) {
    const auto& c = cells[static_cast<size_t>(i)];
    packed[static_cast<size_t>(i) * 4 + 0] = static_cast<jint>(c.codepoint);
    packed[static_cast<size_t>(i) * 4 + 1] = static_cast<jint>(c.fg_argb);
    packed[static_cast<size_t>(i) * 4 + 2] = static_cast<jint>(c.bg_argb);
    packed[static_cast<size_t>(i) * 4 + 3] =
        static_cast<jint>(static_cast<uint32_t>(c.attrs) | (static_cast<uint32_t>(c.width) << 16));
  }
  env->SetIntArrayRegion(out_cells, 0, written * 4, packed.data());
  return written;
}

}  // namespace

#define SSH_JNI(name) Java_cn_crossdesk_mobile_UuSshNative_##name

extern "C" {

JNIEXPORT jlong JNICALL SSH_JNI(nCreate)(JNIEnv* env, jobject thiz) {
  auto* ctx = new SshJniContext();
  env->GetJavaVM(&ctx->vm);
  ctx->java_owner = env->NewGlobalRef(thiz);
  jclass cls = env->GetObjectClass(thiz);
  ctx->on_dirty = env->GetMethodID(cls, "onNativeGridDirty", "(I)V");
  ctx->on_tab_updated = env->GetMethodID(cls, "onNativeTabUpdated", "(Ljava/lang/String;)V");
  ctx->on_clipboard = env->GetMethodID(cls, "onNativeClipboard", "(ILjava/lang/String;)V");
  ctx->on_bell = env->GetMethodID(cls, "onNativeBell", "(I)V");
  ctx->on_send_p2p_frame = env->GetMethodID(cls, "onNativeSendP2pFrame", "([B)V");
  ctx->on_send_p2p_signal = env->GetMethodID(cls, "onNativeSendP2pOobSignal", "(II)V");
  env->DeleteLocalRef(cls);

  ctx->handle = cd_term_create();
  cd_term_set_callbacks(ctx->handle, ctx, CbGridDirty, CbTabUpdated, CbClipboard, CbBell,
                        CbSendP2pFrame, CbSendP2pSignal);
  return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL SSH_JNI(nDestroy)(JNIEnv* env, jclass, jlong ptr) {
  auto* ctx = Ctx(ptr);
  if (!ctx) return;
  ctx->destroyed.store(true);
  if (ctx->handle) {
    cd_term_destroy(ctx->handle);
    ctx->handle = nullptr;
  }
  if (ctx->java_owner) {
    env->DeleteGlobalRef(ctx->java_owner);
    ctx->java_owner = nullptr;
  }
  delete ctx;
}

JNIEXPORT jint JNICALL SSH_JNI(nOpenSsh)(JNIEnv* env, jclass, jlong ptr, jstring title,
                                         jstring config_json) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle) return 0;
  return cd_term_open_ssh_json(ctx->handle, JStr(env, title).c_str(),
                               JStr(env, config_json).c_str());
}

JNIEXPORT jboolean JNICALL SSH_JNI(nReconnectSsh)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                                  jstring accept_fp) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle) return JNI_FALSE;
  return cd_term_reconnect_ssh(ctx->handle, tab_id, JStr(env, accept_fp).c_str()) != 0
             ? JNI_TRUE
             : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL SSH_JNI(nSubmitAuthChallenge)(JNIEnv* env, jclass, jlong ptr,
                                                         jint tab_id, jstring answers_json) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle) return JNI_FALSE;
  return cd_term_submit_auth_challenge_json(ctx->handle, tab_id,
                                            JStr(env, answers_json).c_str()) != 0
             ? JNI_TRUE
             : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL SSH_JNI(nCancelAuthChallenge)(JNIEnv*, jclass, jlong ptr, jint tab_id) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle) return JNI_FALSE;
  return cd_term_cancel_auth_challenge(ctx->handle, tab_id) != 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL SSH_JNI(nOpenP2p)(JNIEnv* env, jclass, jlong ptr, jstring title,
                                         jstring shell, jstring cwd, jint cols, jint rows,
                                         jboolean persistent) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle) return 0;
  return cd_term_open_p2p(ctx->handle, JStr(env, title).c_str(), JStr(env, shell).c_str(),
                          JStr(env, cwd).c_str(), cols, rows, persistent ? 1 : 0);
}

JNIEXPORT jint JNICALL SSH_JNI(nAttachP2p)(JNIEnv* env, jclass, jlong ptr, jstring remote_id,
                                           jint term_num, jstring title, jlong known_offset,
                                           jint cols, jint rows) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle) return 0;
  return cd_term_attach_p2p(ctx->handle, JStr(env, remote_id).c_str(),
                            static_cast<uint16_t>(term_num), JStr(env, title).c_str(),
                            static_cast<uint64_t>(known_offset), cols, rows);
}

JNIEXPORT void JNICALL SSH_JNI(nRequestP2pList)(JNIEnv*, jclass, jlong ptr) {
  if (auto* ctx = Ctx(ptr); ctx && ctx->handle) cd_term_request_p2p_list(ctx->handle);
}

JNIEXPORT void JNICALL SSH_JNI(nTerminateP2pSession)(JNIEnv*, jclass, jlong ptr, jint term_num) {
  if (auto* ctx = Ctx(ptr); ctx && ctx->handle && term_num > 0) {
    cd_term_terminate_p2p_session(ctx->handle, static_cast<uint16_t>(term_num));
  }
}

JNIEXPORT void JNICALL SSH_JNI(nHandleP2pFrame)(JNIEnv* env, jclass, jlong ptr, jbyteArray data) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle || !data) return;
  const jsize len = env->GetArrayLength(data);
  if (len <= 0) return;
  std::vector<char> buf(static_cast<size_t>(len));
  env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte*>(buf.data()));
  if (!env->ExceptionCheck()) {
    cd_term_handle_p2p_frame(ctx->handle, buf.data(), buf.size());
  }
}

JNIEXPORT jstring JNICALL SSH_JNI(nP2pSessionsJson)(JNIEnv* env, jclass, jlong ptr) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle ? ConsumeCString(env, cd_term_copy_p2p_sessions_json(ctx->handle))
                            : env->NewStringUTF("[]");
}

JNIEXPORT void JNICALL SSH_JNI(nCloseTab)(JNIEnv*, jclass, jlong ptr, jint tab_id,
                                          jboolean terminate_remote) {
  if (auto* ctx = Ctx(ptr); ctx && ctx->handle) {
    cd_term_close_tab(ctx->handle, tab_id, terminate_remote ? 1 : 0);
  }
}

JNIEXPORT jstring JNICALL SSH_JNI(nTabsJson)(JNIEnv* env, jclass, jlong ptr) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle ? ConsumeCString(env, cd_term_copy_tabs_json(ctx->handle))
                            : env->NewStringUTF("[]");
}

JNIEXPORT void JNICALL SSH_JNI(nSendText)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                          jstring utf8, jint mods) {
  if (auto* ctx = Ctx(ptr); ctx && ctx->handle) {
    cd_term_send_text(ctx->handle, tab_id, JStr(env, utf8).c_str(), static_cast<uint32_t>(mods));
  }
}

JNIEXPORT void JNICALL SSH_JNI(nSendRaw)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                         jbyteArray data) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle || !data) return;
  const jsize len = env->GetArrayLength(data);
  if (len <= 0) return;
  std::vector<char> buf(static_cast<size_t>(len));
  env->GetByteArrayRegion(data, 0, len, reinterpret_cast<jbyte*>(buf.data()));
  if (!env->ExceptionCheck()) cd_term_send_raw(ctx->handle, tab_id, buf.data(), buf.size());
}

JNIEXPORT void JNICALL SSH_JNI(nSendSpecialKey)(JNIEnv*, jclass, jlong ptr, jint tab_id,
                                                jint special_key, jint mods) {
  if (auto* ctx = Ctx(ptr); ctx && ctx->handle) {
    cd_term_send_special_key(ctx->handle, tab_id, special_key, static_cast<uint32_t>(mods));
  }
}

JNIEXPORT void JNICALL SSH_JNI(nPasteText)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                           jstring utf8) {
  if (auto* ctx = Ctx(ptr); ctx && ctx->handle) {
    cd_term_paste_text(ctx->handle, tab_id, JStr(env, utf8).c_str());
  }
}

JNIEXPORT void JNICALL SSH_JNI(nSendSignal)(JNIEnv*, jclass, jlong ptr, jint tab_id,
                                            jint signal_code) {
  if (auto* ctx = Ctx(ptr); ctx && ctx->handle) {
    cd_term_send_signal(ctx->handle, tab_id, signal_code);
  }
}

JNIEXPORT void JNICALL SSH_JNI(nResize)(JNIEnv*, jclass, jlong ptr, jint tab_id, jint cols,
                                        jint rows) {
  if (auto* ctx = Ctx(ptr); ctx && ctx->handle) cd_term_resize(ctx->handle, tab_id, cols, rows);
}

JNIEXPORT void JNICALL SSH_JNI(nClear)(JNIEnv*, jclass, jlong ptr, jint tab_id) {
  if (auto* ctx = Ctx(ptr); ctx && ctx->handle) cd_term_clear(ctx->handle, tab_id);
}

JNIEXPORT jboolean JNICALL SSH_JNI(nSendMouseEvent)(JNIEnv*, jclass, jlong ptr, jint tab_id,
                                                    jint row, jint col, jint button,
                                                    jboolean pressed, jint mods) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle) return JNI_FALSE;
  return cd_term_send_mouse_event(ctx->handle, tab_id, row, col, button, pressed ? 1 : 0,
                                  static_cast<uint32_t>(mods)) != 0
             ? JNI_TRUE
             : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL SSH_JNI(nSendFocus)(JNIEnv*, jclass, jlong ptr, jint tab_id,
                                               jboolean focused) {
  auto* ctx = Ctx(ptr);
  if (!ctx || !ctx->handle) return JNI_FALSE;
  return cd_term_send_focus(ctx->handle, tab_id, focused ? 1 : 0) != 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL SSH_JNI(nCopyPackedGrid)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                                jint scroll_offset, jintArray out_header,
                                                jintArray out_cells) {
  return CopyPackedGridImpl(env, ptr, tab_id, scroll_offset, JNI_FALSE, out_header, out_cells);
}

JNIEXPORT jint JNICALL SSH_JNI(nCopyPackedGridEx)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                                  jint scroll_offset, jboolean light_theme,
                                                  jintArray out_header, jintArray out_cells) {
  return CopyPackedGridImpl(env, ptr, tab_id, scroll_offset, light_theme, out_header, out_cells);
}

JNIEXPORT jstring JNICALL SSH_JNI(nExtractText)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                                jint scroll_offset, jint sr, jint sc, jint er,
                                                jint ec) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_extract_text(ctx->handle, tab_id, scroll_offset, sr, sc,
                                                        er, ec))
             : env->NewStringUTF("");
}

JNIEXPORT jstring JNICALL SSH_JNI(nAddPortForward)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                                   jstring rule_json) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_add_port_forward_json(ctx->handle, tab_id,
                                                                 JStr(env, rule_json).c_str()))
             : env->NewStringUTF("{\"ok\":false,\"error\":\"No handle\"}");
}

JNIEXPORT jboolean JNICALL SSH_JNI(nRemovePortForward)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                                       jstring rule_id) {
  auto* ctx = Ctx(ptr);
  return (ctx && ctx->handle &&
          cd_term_remove_port_forward(ctx->handle, tab_id, JStr(env, rule_id).c_str()) != 0)
             ? JNI_TRUE
             : JNI_FALSE;
}

JNIEXPORT jstring JNICALL SSH_JNI(nPortForwardsJson)(JNIEnv* env, jclass, jlong ptr, jint tab_id) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_copy_port_forwards_json(ctx->handle, tab_id))
             : env->NewStringUTF("[]");
}

JNIEXPORT jstring JNICALL SSH_JNI(nSftpList)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                             jstring remote_path) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_sftp_list_json(ctx->handle, tab_id,
                                                          JStr(env, remote_path).c_str()))
             : env->NewStringUTF("{\"ok\":false,\"resolvedPath\":\"\",\"entries\":[]}");
}

JNIEXPORT jstring JNICALL SSH_JNI(nSftpDownload)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                                 jstring remote_path, jstring local_path) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_sftp_download_json(ctx->handle, tab_id,
                                                              JStr(env, remote_path).c_str(),
                                                              JStr(env, local_path).c_str()))
             : env->NewStringUTF("{\"ok\":false}");
}

JNIEXPORT jstring JNICALL SSH_JNI(nSftpUpload)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                               jstring local_path, jstring remote_path) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_sftp_upload_json(ctx->handle, tab_id,
                                                            JStr(env, local_path).c_str(),
                                                            JStr(env, remote_path).c_str()))
             : env->NewStringUTF("{\"ok\":false}");
}

JNIEXPORT jint JNICALL SSH_JNI(nSftpBeginTransfer)(JNIEnv*, jclass, jlong ptr) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle ? cd_term_sftp_begin_transfer(ctx->handle) : 0;
}

JNIEXPORT jstring JNICALL SSH_JNI(nSftpDownloadTracked)(JNIEnv* env, jclass, jlong ptr,
                                                        jint tab_id, jint transfer_id,
                                                        jstring remote_path, jstring local_path) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_sftp_download_tracked_json(
                                       ctx->handle, tab_id, transfer_id,
                                       JStr(env, remote_path).c_str(),
                                       JStr(env, local_path).c_str()))
             : env->NewStringUTF("{\"ok\":false}");
}

JNIEXPORT jstring JNICALL SSH_JNI(nSftpUploadTracked)(JNIEnv* env, jclass, jlong ptr,
                                                      jint tab_id, jint transfer_id,
                                                      jstring local_path, jstring remote_path) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_sftp_upload_tracked_json(
                                       ctx->handle, tab_id, transfer_id,
                                       JStr(env, local_path).c_str(),
                                       JStr(env, remote_path).c_str()))
             : env->NewStringUTF("{\"ok\":false}");
}

JNIEXPORT jstring JNICALL SSH_JNI(nSftpTransferProgress)(JNIEnv* env, jclass, jlong ptr,
                                                         jint transfer_id) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_sftp_transfer_progress_json(ctx->handle, transfer_id))
             : env->NewStringUTF("{\"active\":false,\"transferred\":0,\"total\":0}");
}

JNIEXPORT jboolean JNICALL SSH_JNI(nSftpCancelTransfer)(JNIEnv*, jclass, jlong ptr,
                                                        jint transfer_id) {
  auto* ctx = Ctx(ptr);
  return (ctx && ctx->handle && cd_term_sftp_cancel_transfer(ctx->handle, transfer_id) != 0)
             ? JNI_TRUE
             : JNI_FALSE;
}

JNIEXPORT jstring JNICALL SSH_JNI(nSftpMkdir)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                              jstring remote_path) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_sftp_mkdir_json(ctx->handle, tab_id,
                                                           JStr(env, remote_path).c_str()))
             : env->NewStringUTF("{\"ok\":false}");
}

JNIEXPORT jstring JNICALL SSH_JNI(nSftpRename)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                               jstring old_path, jstring new_path) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_sftp_rename_json(ctx->handle, tab_id,
                                                            JStr(env, old_path).c_str(),
                                                            JStr(env, new_path).c_str()))
             : env->NewStringUTF("{\"ok\":false}");
}

JNIEXPORT jstring JNICALL SSH_JNI(nSftpRemove)(JNIEnv* env, jclass, jlong ptr, jint tab_id,
                                               jstring remote_path, jboolean is_dir) {
  auto* ctx = Ctx(ptr);
  return ctx && ctx->handle
             ? ConsumeCString(env, cd_term_sftp_remove_json(ctx->handle, tab_id,
                                                            JStr(env, remote_path).c_str(),
                                                            is_dir ? 1 : 0))
             : env->NewStringUTF("{\"ok\":false}");
}

JNIEXPORT jstring JNICALL SSH_JNI(nTestSsh)(JNIEnv* env, jclass, jstring config_json) {
  return ConsumeCString(env, cd_term_test_ssh_json(JStr(env, config_json).c_str()));
}

JNIEXPORT jstring JNICALL SSH_JNI(nParseQuickTarget)(JNIEnv* env, jclass, jstring raw_input) {
  return ConsumeCString(env, cd_term_parse_quick_target_json(JStr(env, raw_input).c_str()));
}

}  // extern "C"
