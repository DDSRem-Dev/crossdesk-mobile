/*
 * @Author: DI JUNKUN
 * @Date: 2026-09-04
 * Copyright (c) 2026 by DI JUNKUN, All Rights Reserved.
 */

#ifndef _UI_LOCALIZATION_H_
#define _UI_LOCALIZATION_H_

#include <slint.h>

#include <string>

#include "../../config_center/slint_backend_preference.h"
#include "../../privacy/privacy_screen_mode.h"
#include "../../platform/common/input/local_shortcuts.h"
#include "crossdesk_ui.h"
#include "localization.h"

namespace crossdesk::ui_localization {

inline slint::SharedString Text(const std::string& value) {
  return slint::SharedString(value);
}

template <typename Component>
void ApplyServerStrings(const Component& component, int language_index) {
  const int language = localization::detail::ClampLanguageIndex(language_index);
  auto& strings = component->template global<ui::ServerStrings>();
  const auto& badge = localization::Literal("被控中 · {0} 台", language);
  const auto count = badge.find("{0}");
  strings.set_controlled_prefix(Text(badge.substr(0, count)));
  strings.set_controlled_suffix(Text(count == std::string::npos ? "" : badge.substr(count + 3)));
  strings.set_heading(Text(localization::server_heading[language]));
  strings.set_connected(Text(localization::server_connected[language]));
  strings.set_send_file(Text(localization::server_send_file[language]));
  strings.set_disconnect(Text(localization::server_disconnect[language]));
  strings.set_disconnect_one(Text(localization::disconnect[language]));
  strings.set_disconnect_all(Text(localization::server_disconnect_all[language]));
  strings.set_confirm_disconnect(Text(localization::server_confirm_disconnect[language]));
  strings.set_cancel(Text(localization::cancel[language]));
}

inline int ApplyMainWindowStrings(
    const slint::ComponentHandle<ui::MainWindow>& window,
    int language_index) {
  const int language =
      localization::detail::ClampLanguageIndex(language_index);
  auto& gallery = window->global<ui::GalleryStrings>();
  gallery.set_language(language);
  const auto& retry = localization::Literal("请在 {0} 秒后重试", language);
  const auto split = retry.find("{0}");
  gallery.set_retry_prefix(Text(retry.substr(0, split)));
  gallery.set_retry_suffix(Text(split == std::string::npos ? "" : retry.substr(split + 3)));
  std::vector<slint::SharedString> literals;
  for (const auto* key : localization::detail::kSlintLiterals)
    literals.push_back(Text(localization::Literal(key, language)));
  gallery.set_texts(std::make_shared<slint::VectorModel<slint::SharedString>>(literals));
  std::vector<slint::SharedString> languages;
  for (const auto& option : localization::GetSupportedLanguages())
    languages.push_back(Text(option.display_name));
  languages.push_back(Text(localization::Literal("跟随系统", language)));
  window->set_language_options(std::make_shared<slint::VectorModel<slint::SharedString>>(languages));
  window->set_theme_options(std::make_shared<slint::VectorModel<slint::SharedString>>(
      std::vector{Text(localization::Literal("跟随系统主题", language)),
                  Text(localization::Literal("亮色", language)),
                  Text(localization::Literal("暗色", language))}));
#if defined(_WIN32) || defined(__APPLE__) || (defined(__linux__) && !defined(__OHOS__))
  std::vector<slint::SharedString> backends{
      Text(localization::Literal("自动", language)),
      SlintBackendName(SlintBackendPreference::gpu),
      SlintBackendName(SlintBackendPreference::software)};
  window->set_slint_backend_options(std::make_shared<slint::VectorModel<slint::SharedString>>(backends));
#endif
  auto& trust = window->global<ui::TrustStrings>();
  trust.set_pairing_required(Text(localization::trust_pairing_required[language]));
  trust.set_title(Text(localization::Literal("可信设备", language)));
  trust.set_only(Text(localization::Literal("仅允许可信设备控制", language)));
  trust.set_manage(Text(localization::Literal("管理可信设备", language)));
  trust.set_copy(Text(localization::Literal("复制配对信息", language)));
  trust.set_import_title(Text(localization::Literal("添加可信设备", language)));
  trust.set_add(Text(localization::Literal("添加", language)));
  trust.set_placeholder(Text(localization::Literal("粘贴控制端的配对信息", language)));
  trust.set_confirm(Text(localization::Literal("请核对控制端指纹。", language)));
  trust.set_saved(Text(localization::Literal("已信任的设备", language)));
  trust.set_sharing(Text(localization::Literal("本机配对信息", language)));
  trust.set_show_fingerprint(Text(localization::Literal("查看指纹", language)));
  trust.set_hide_fingerprint(Text(localization::Literal("收起指纹", language)));
  trust.set_empty(Text(localization::Literal("暂无可信设备", language)));
  trust.set_candidates(Text(localization::Literal("可添加的已连接设备", language)));
  trust.set_trust(Text(localization::Literal("信任此设备", language)));
  trust.set_remove(Text(localization::Literal("移除信任", language)));
  trust.set_close(Text(localization::message_close[language]));
  auto& feedback = window->global<ui::FeedbackStrings>();
  feedback.set_title(Text(localization::Literal("反馈与建议", language)));
  feedback.set_copy_current(Text(localization::Literal("复制诊断 ID", language)));
  feedback.set_copy_failure(Text(localization::Literal("复制最近故障信息", language)));
  feedback.set_copied(Text(localization::Literal("已复制到剪贴板", language)));
  feedback.set_copy_failed(Text(localization::Literal("复制失败，请重试", language)));
  feedback.set_github(Text(localization::Literal("前往 GitHub 反馈", language)));
  feedback.set_github_hint(Text(localization::Literal("报告问题或提出功能建议。", language)));
  feedback.set_export(Text(localization::Literal("导出诊断日志", language)));
  feedback.set_export_hint(Text(localization::Literal("将 CrossDesk、MiniRTC 日志和基本版本信息保存为 ZIP 文件。", language)));
  feedback.set_exporting(Text(localization::Literal("正在导出…", language)));
  feedback.set_attachment_hint(Text(localization::Literal("请在 GitHub Issue 中附上导出的 ZIP 日志包，便于排查问题。", language)));
  feedback.set_close(Text(localization::message_close[language]));
  auto& strings = window->global<ui::UiStrings>();
  strings.set_built_in_microphone(Text(localization::built_in_microphone[language]));
  strings.set_receive_microphone(Text(localization::receive_microphone[language]));
  strings.set_microphone_setup_description(Text(localization::microphone_setup_description[language]));
  strings.set_microphone_restart_description(Text(localization::microphone_restart_description[language]));
  strings.set_microphone_package_description(Text(localization::microphone_package_description[language]));
  strings.set_system_permissions(Text(localization::system_permissions[language]));
  strings.set_manage_system_permissions(Text(localization::manage_system_permissions[language]));
  strings.set_permission_migration_running(Text(localization::permission_migration_running[language]));
  strings.set_permission_migration_failed(Text(localization::permission_migration_failed[language]));
  strings.set_retry_permission_migration(Text(localization::retry_permission_migration[language]));
  strings.set_permission_later(Text(localization::permission_later[language]));
  strings.set_window_minimize(Text(localization::window_minimize[language]));
  strings.set_window_close(Text(localization::window_close[language]));
  strings.set_save(Text(localization::save[language]));
  strings.set_copyright(Text(localization::copyright_notice[language]));
  strings.set_license(Text(localization::license_notice[language]));
  auto& messages = window->global<ui::MessageStrings>();
  messages.set_messages(Text(localization::messages[language]));
  messages.set_unread(Text(localization::message_unread[language]));
  messages.set_read(Text(localization::message_read[language]));
  messages.set_read_all(Text(localization::message_read_all[language]));
  messages.set_empty(Text(localization::message_empty[language]));
  messages.set_select_message(Text(localization::message_select[language]));
  messages.set_retry(Text(localization::Literal("重试", language)));
  messages.set_loading(Text(localization::message_loading[language]));
  messages.set_read_save_error(Text(localization::message_read_save_error[language]));
  messages.set_close(Text(localization::message_close[language]));
  messages.set_delete_message(Text(localization::message_delete[language]));
  messages.set_delete_title(Text(localization::message_delete_title[language]));
  messages.set_delete_confirmation(Text(localization::message_delete_confirmation[language]));
  messages.set_delete_error(Text(localization::message_delete_error[language]));
  messages.set_cancel(Text(localization::cancel[language]));

  strings.set_local_desktop(Text(localization::local_desktop[language]));
  strings.set_remote_desktop(Text(localization::remote_desktop[language]));
  strings.set_view_only(Text(localization::Literal("仅观看", language)));
  strings.set_recent_connections(
      Text(localization::recent_connections[language]));
  strings.set_local_id(Text(localization::local_id[language]));
  strings.set_device_name(Text(localization::device_name[language]));
  strings.set_remote_id(Text(localization::remote_id[language]));
  strings.set_online(Text(localization::online[language]));
  strings.set_offline(Text(localization::offline[language]));
  strings.set_password(Text(localization::password[language]));
  strings.set_refresh_password(Text(localization::refresh_password[language]));
  strings.set_copied(
      Text(localization::local_id_copied_to_clipboard[language]));
  strings.set_connect(Text(localization::connect[language]));
  strings.set_settings(Text(localization::settings[language]));
  strings.set_about(Text(localization::about[language]));
  strings.set_sponsorship_title(Text(localization::sponsorship_title[language]));
  strings.set_sponsor_via_afdian(Text(localization::sponsor_via_afdian[language]));
  strings.set_ok(Text(localization::ok[language]));
  strings.set_bitrate_warning(Text(localization::Literal(
      "读取本地配置时，以下无效的起始码率已回落到默认值。", language)));
  strings.set_cancel(Text(localization::cancel[language]));
  strings.set_new_password(Text(localization::new_password[language]));
  strings.set_invalid_password(Text(localization::password_format_invalid[language]));
  strings.set_edit_alias(
      Text(localization::input_connection_alias[language]));
  strings.set_delete_connection(
      Text(localization::delete_connection[language]));
  strings.set_confirm_delete(
      Text(localization::confirm_delete_connection[language]));
  strings.set_language(Text(localization::language[language]));
  strings.set_codec(Text(localization::video_encode_format[language]));
  strings.set_theme_mode(Text(localization::Literal("主题模式", language)));
  strings.set_slint_backend(Text(localization::slint_backend[language]));
  strings.set_slint_backend_hint(Text(localization::slint_backend_hint[language]));
  strings.set_desktop_rate_control(Text(localization::desktop_rate_control[language]));
  strings.set_desktop_rate_control_hint(Text(localization::desktop_rate_control_hint[language]));
  strings.set_clipboard_sync(Text(localization::clipboard_sync[language]));
  strings.set_clipboard_sync_hint(Text(localization::clipboard_sync_hint[language]));
  strings.set_pause_video_when_minimized(
      Text(localization::pause_video_when_minimized[language]));
  strings.set_pause_video_when_minimized_hint(
      Text(localization::pause_video_when_minimized_hint[language]));
  strings.set_roughtime(Text(localization::roughtime[language]));
  strings.set_force_relay(Text(localization::force_relay[language]));
  strings.set_proxy_credential_hint(Text(localization::proxy_credential_hint[language]));
  strings.set_proxy_host_pending(Text(localization::proxy_host_pending[language]));
  strings.set_network_proxy(Text(localization::network_proxy[language]));
  strings.set_proxy_off(Text(localization::proxy_off[language]));
  strings.set_proxy_system(Text(localization::proxy_system[language]));
  strings.set_proxy_manual(Text(localization::proxy_manual[language]));
  strings.set_proxy_legacy(Text(localization::proxy_legacy[language]));
  strings.set_proxy_user(Text(localization::proxy_user[language]));
  strings.set_proxy_password(Text(localization::proxy_password[language]));
  strings.set_proxy_check(Text(localization::proxy_check[language]));
  strings.set_proxy_address(Text(localization::proxy_address[language]));
  strings.set_signaling_proxy_label(Text(localization::signaling_proxy[language]));
  strings.set_signaling_proxy_hint(Text(localization::signaling_proxy_hint[language]));
  strings.set_signal_server_label(Text(localization::signal_server_label[language]));
  strings.set_server_manage(Text(localization::server_manage[language]));
  strings.set_server_name(Text(localization::server_name[language]));
  strings.set_server_add(Text(localization::server_add[language]));
  strings.set_server_remove(Text(localization::server_remove[language]));
  strings.set_server_keep(Text(localization::server_keep[language]));
  strings.set_server_reuse(Text(localization::server_reuse[language]));
  strings.set_self_hosted(
      Text(localization::self_hosted_server_config[language]));
  strings.set_autostart(Text(localization::enable_autostart[language]));
#if defined(_WIN32) || defined(__APPLE__) || (defined(__linux__) && !defined(__OHOS__))
  strings.set_keep_awake(Text(localization::keep_awake[language]));
  strings.set_keep_awake_hint(Text(localization::keep_awake_hint[language]));
  window->set_keep_awake_options(std::make_shared<slint::VectorModel<slint::SharedString>>(
      std::vector{Text(localization::Literal("未开启", language)),
                  Text(localization::Literal("仅接通电源时", language)),
                  Text(localization::Literal("始终", language))}));
#endif
  strings.set_daemon(Text(localization::enable_daemon[language]));
  strings.set_auto_download_updates(Text(localization::auto_download_updates[language]));
#ifdef _WIN32
  strings.set_auto_download_updates_hint(Text(localization::windows_auto_download_updates_hint[language]));
#else
  strings.set_auto_download_updates_hint(Text(localization::auto_download_updates_hint[language]));
#endif
  strings.set_auto_install_updates(Text(localization::auto_install_updates[language]));
  strings.set_auto_install_updates_hint(Text(localization::auto_install_updates_hint[language]));
  strings.set_save_remote_previews(Text(localization::save_remote_previews[language]));
  strings.set_confirm_file_transfer_close(Text(localization::Literal("关闭独立文件传输窗口前确认", language)));
  strings.set_unknown_platform(Text(localization::unknown_platform[language]));
  strings.set_privacy_local_unlock(Text(localization::privacy_local_unlock[language]));
  strings.set_auto_virtual_display(Text(localization::auto_virtual_display[language]));
  strings.set_immersive_fullscreen(Text(localization::immersive_fullscreen[language]));
  strings.set_immersive_fullscreen_hint(Text(localization::immersive_fullscreen_hint[language]));
#if defined(_WIN32) || defined(__APPLE__) || (defined(__linux__) && !defined(__OHOS__))
  strings.set_privacy_mode(Text(localization::Literal("隐私屏模式", language)));
  std::vector<slint::SharedString> privacy_modes;
  std::vector<bool> privacy_modes_enabled;
  for (auto mode : kPrivacyScreenModes) {
    privacy_modes_enabled.push_back(IsPrivacyScreenModeSupported(mode));
    switch (mode) {
      case PrivacyScreenMode::cover:
        privacy_modes.emplace_back(localization::Literal("隐私提示画面", language));
        break;
      case PrivacyScreenMode::black:
        privacy_modes.emplace_back(localization::Literal("纯黑画面", language));
        break;
      case PrivacyScreenMode::display_off:
        privacy_modes.emplace_back(localization::Literal("关闭实体显示器", language));
        break;
    }
  }
  window->set_privacy_mode_options(
      std::make_shared<slint::VectorModel<slint::SharedString>>(std::move(privacy_modes)));
  window->set_privacy_modes_enabled(
      std::make_shared<slint::VectorModel<bool>>(std::move(privacy_modes_enabled)));
#endif
  strings.set_mute_local_audio(Text(localization::mute_local_audio[language]));
  strings.set_capture_all_audio_outputs(Text(localization::capture_all_audio_outputs[language]));
  strings.set_capture_all_audio_outputs_hint(Text(localization::capture_all_audio_outputs_hint[language]));
  strings.set_auto_switch_microphone_input(Text(localization::auto_switch_microphone_input[language]));
  strings.set_auto_switch_microphone_input_hint(Text(localization::auto_switch_microphone_input_hint[language]));
  strings.set_privacy_on_connect(Text(localization::privacy_on_connect[language]));
  strings.set_lock_on_disconnect(Text(localization::lock_on_disconnect[language]));
  strings.set_file_save_path(
      Text(localization::file_transfer_save_path[language]));
  strings.set_default_desktop(Text(localization::default_desktop[language]));
  strings.set_server_host(
      Text(localization::self_hosted_server_address[language]));
  strings.set_server_port(
      Text(localization::self_hosted_server_port[language]));
  strings.set_version(Text(localization::version[language]));
  strings.set_signal_connected(Text(localization::signal_connected[language]));
  strings.set_signal_checking(Text(localization::signal_checking[language]));
  strings.set_signal_disconnected(
      Text(localization::signal_disconnected[language]));
  strings.set_tls_error(Text(localization::signal_tls_cert_error[language]));
  strings.set_register_device(Text(localization::register_device[language]));
  strings.set_confirm_register_device(Text(localization::confirm_register_device[language]));
  strings.set_identity_rejected(Text(localization::identity_rejected[language]));
  strings.set_signal_reconnect(
      Text(localization::signal_reconnect[language]));
  strings.set_signal_reconnecting(
      Text(localization::signal_reconnecting[language]));
  strings.set_server_upgrading(Text(localization::server_upgrading[language]));
  strings.set_update_available(
      Text(localization::new_version_available[language]));
  strings.set_new_version(Text(localization::new_version[language]));
  strings.set_install_new_version(Text(localization::install_new_version[language]));
  strings.set_check_for_updates(Text(localization::check_for_updates[language]));
  strings.set_checking_for_updates(
      Text(localization::checking_for_updates[language]));
  strings.set_up_to_date(Text(localization::up_to_date[language]));
  strings.set_update_check_failed(
      Text(localization::update_check_failed[language]));
  strings.set_update_check_certificate_error(
      Text(localization::update_check_certificate_error[language]));
  strings.set_release_notes(Text(localization::release_notes[language]));
  strings.set_view_release_notes(Text(localization::view_release_notes[language]));
  strings.set_download(Text(localization::manual_download[language]));
  strings.set_install_update(Text(localization::install_update[language]));
  strings.set_retry_update(Text(localization::retry_update[language]));
  strings.set_update_waiting(Text(localization::update_download_retry[language]));
  strings.set_install_update_confirm(
      Text(localization::install_update_confirm[language]));
  strings.set_input_password(Text(localization::input_password[language]));
  strings.set_reinput_password(Text(localization::reinput_password[language]));
  strings.set_remember_password(
      Text(localization::remember_password[language]));
  strings.set_validate_password(
      Text(localization::validate_password[language]));
  strings.set_request_permissions(
      Text(localization::request_permissions[language]));
  strings.set_permission_required(
      Text(localization::permission_required_message[language]));
  strings.set_screen_recording_permission(
      Text(localization::screen_recording_permission[language]));
  strings.set_accessibility_permission(
      Text(localization::accessibility_permission[language]));
  strings.set_wayland_notice_title(
      Text(localization::wayland_notice_title[language]));
  strings.set_wayland_notice_subtitle(
      Text(localization::wayland_notice_subtitle[language]));
  strings.set_wayland_permission_title(
      Text(localization::wayland_permission_title[language]));
  strings.set_wayland_notice_message(
      Text(localization::wayland_notice_message[language]));
  strings.set_wayland_recommendation_title(
      Text(localization::wayland_recommendation_title[language]));
  strings.set_wayland_recommendation_message(
      Text(localization::wayland_recommendation_message[language]));
  strings.set_wayland_notice_acknowledge(
      Text(localization::wayland_notice_acknowledge[language]));
  strings.set_service_setup_title(
      Text(localization::windows_service_setup_title[language]));
  strings.set_service_setup_message(
      Text(localization::windows_service_setup_message[language]));
  strings.set_service_settings_label(
      Text(localization::windows_service_settings_label[language]));
  strings.set_install_service(
      Text(localization::install_windows_service[language]));
  strings.set_service_installed(
      Text(localization::windows_service_installed[language]));
  strings.set_repair_service(
      Text(localization::repair_windows_service[language]));
  strings.set_service_repair_title(
      Text(localization::windows_service_repair_title[language]));
  strings.set_service_repair_message(
      Text(localization::windows_service_repair_message[language]));
  strings.set_do_not_remind(
      Text(localization::do_not_remind_again[language]));
  strings.set_notification(Text(localization::notification[language]));
  strings.set_service_suppressed_message(
      Text(localization::windows_service_prompt_suppressed_message[language]));
  strings.set_self_hosted_settings(
      Text(localization::self_hosted_server_settings[language]));
  strings.set_access_website(Text(localization::access_website[language]));
  strings.set_release_date_label(Text(localization::release_date[language]));
  strings.set_later(Text(localization::cancel[language]));
  // 14-language localized strings for Terminal / SSH feature surfaces
  // Order: 0=zh-CN, 1=en, 2=ru, 3=zh-TW, 4=ja, 5=ko, 6=de, 7=fr, 8=es, 9=pt, 10=tr, 11=he, 12=vi, 13=ar
  auto pick14 = [&](const char* const (&arr)[14]) -> slint::SharedString {
    return Text(arr[std::clamp(language, 0, 13)]);
  };
  static constexpr const char* kAllowTerm[14] = {
      "允许免 SSH 远程终端", "Allow Zero-SSH remote terminal",
      "Разрешить терминал без SSH", "允許免 SSH 遠端終端",
      "SSH 不要のリモートターミナルを許可", "SSH 없는 원격 터미널 허용",
      "Zero-SSH-Remoteterminal zulassen", "Autoriser le terminal distant sans SSH",
      "Permitir terminal remoto sin SSH", "Permitir terminal remoto sem SSH",
      "SSH'siz uzak terminale izin ver", "אפשר מסוף מרוחק ללא SSH",
      "Cho phép terminal từ xa không cần SSH", "السماح بالطرفية البعيدة بدون SSH"};
  static constexpr const char* kAllowTermHint[14] = {
      "开启后，已连接且具备控制权限的主控端可通过加密 P2P 通道直接打开本机交互式终端，无需本机开启 SSH 服务。",
      "Allows connected controllers with control permission to open an interactive shell on this machine over the encrypted P2P channel without enabling SSH.",
      "Позволяет подключённым операторам с правами управления открывать интерактивный терминал по шифрованному P2P-каналу без SSH.",
      "開啟後，已連線且具備控制權限的主控端可透過加密 P2P 通道直接開啟本機互動式終端，無需開啟 SSH 服務。",
      "有効にすると、制御権限を持つ接続済みコントローラーが SSH を有効にせず暗号化 P2P 経由で対話型シェルを開けます。",
      "활성화하면 제어 권한이 있는 연결된 컨트롤러가 SSH 없이 암호화된 P2P 채널로 대화형 셸을 열 수 있습니다.",
      "Ermöglicht verbundenen Steuerungsgeräten mit Steuerungsrechten eine interaktive Shell über P2P ohne SSH.",
      "Permet aux contrôleurs connectés disposant du contrôle d'ouvrir un shell interactif via P2P chiffré sans SSH.",
      "Permite a los controladores conectados abrir una shell interactiva por P2P cifrado sin activar SSH.",
      "Permite que controladores conectados abram um shell interativo via P2P criptografado sem SSH.",
      "Kontrol yetkili bağlı cihazların SSH açmadan şifreli P2P üzerinden etkileşimli kabuk açmasına izin verir.",
      "מאפשר לבקרים מחוברים עם הרשאת שליטה לפתוח מעטפת אינטראקטיבית על גבי P2P מוצפן ללא SSH.",
      "Cho phép thiết bị điều khiển đã kết nối mở shell tương tác qua kênh P2P mã hóa mà không cần bật SSH.", "يسمح لأجهزة التحكم المتصلة ذات صلاحية التحكم بفتح طرفية تفاعلية عبر قناة P2P مشفّرة دون تفعيل SSH."};
  static constexpr const char* kHostShell[14] = {
      "本机被控终端 Shell", "Host controlled terminal shell",
      "Оболочка терминала хоста", "本機被控終端 Shell",
      "ホスト被制御ターミナル Shell", "호스트 원격 터미널 Shell",
      "Host-Terminal-Shell", "Shell du terminal hôte",
      "Shell de terminal del host", "Shell do terminal do host",
      "Ana bilgisayar terminal kabuğu", "מעטפת מסוף המארח",
      "Shell terminal của máy chủ", "صدفة الطرفية للمضيف"};
  static constexpr const char* kCustomShell[14] = {
      "自定义 Shell 命令", "Custom shell command",
      "Пользовательская команда Shell", "自訂 Shell 命令",
      "カスタム Shell コマンド", "사용자 지정 Shell 명령",
      "Benutzerdefinierter Shell-Befehl", "Commande Shell personnalisée",
      "Comando de shell personalizado", "Comando de shell personalizado",
      "Özel kabuk komutu", "פקודת מעטפת מותאמת",
      "Lệnh shell tùy chỉnh", "أمر صدفة مخصّص"};
  static constexpr const char* kCustomShellPh[14] = {
      "如 pwsh -NoProfile 或 /opt/homebrew/bin/fish -l",
      "e.g. pwsh -NoProfile or /opt/homebrew/bin/fish -l",
      "напр. pwsh -NoProfile или /usr/bin/fish -l",
      "如 pwsh -NoProfile 或 /opt/homebrew/bin/fish -l",
      "例: pwsh -NoProfile / /opt/homebrew/bin/fish -l",
      "예: pwsh -NoProfile 또는 /opt/homebrew/bin/fish -l",
      "z. B. pwsh -NoProfile oder /usr/bin/fish -l",
      "ex. pwsh -NoProfile ou /usr/bin/fish -l",
      "p. ej. pwsh -NoProfile o /usr/bin/fish -l",
      "ex. pwsh -NoProfile ou /usr/bin/fish -l",
      "örn. pwsh -NoProfile veya /usr/bin/fish -l",
      "לדוגמה pwsh -NoProfile או /bin/zsh -l",
      "vd. pwsh -NoProfile hoặc /usr/bin/fish -l", "مثل pwsh -NoProfile أو /usr/bin/fish -l"};
  static constexpr const char* kTermBtn[14] = {
      "终端", "Terminal", "Терминал", "終端", "ターミナル", "터미널",
      "Terminal", "Terminal", "Terminal", "Terminal", "Terminal", "מסוף", "Terminal", "الطرفية"};
  static constexpr const char* kTermTip[14] = {
      "远程终端 / SSH", "Remote terminal / SSH", "Удалённый терминал / SSH", "遠端終端 / SSH",
      "リモートターミナル / SSH", "원격 터미널 / SSH", "Remoteterminal / SSH", "Terminal distant / SSH",
      "Terminal remoto / SSH", "Terminal remoto / SSH", "Uzak terminal / SSH", "מסוף מרוחק / SSH",
      "Terminal từ xa / SSH", "طرفية بعيدة / SSH"};
  static constexpr const char* kOpenHostTerm[14] = {
      "打开主机终端", "Open host terminal", "Открыть терминал хоста", "開啟主機終端",
      "ホストターミナルを開く", "호스트 터미널 열기", "Host-Terminal öffnen", "Ouvrir le terminal hôte",
      "Abrir terminal del host", "Abrir terminal do host", "Ana bilgisayar terminalini aç", "פתח מסוף מארח",
      "Mở terminal máy chủ", "فتح طرفية المضيف"};
  static constexpr const char* kManageSsh[14] = {
      "管理 SSH 通道", "Manage SSH channel", "Управление каналом SSH", "管理 SSH 通道",
      "SSH チャネルを管理", "SSH 채널 관리", "SSH-Kanal verwalten", "Gérer le canal SSH",
      "Gestionar canal SSH", "Gerenciar canal SSH", "SSH kanalını yönet", "נהל ערוץ SSH",
      "Quản lý kênh SSH", "إدارة قناة SSH"};
  static constexpr const char* kToggleBarShortcut[14] = {
      "显示 / 隐藏操作栏", "Show / hide control bar", "Показать / скрыть панель",
      "顯示 / 隱藏操作列", "操作バーの表示 / 非表示", "제어 막대 표시 / 숨기기",
      "Steuerleiste anzeigen / ausblenden", "Afficher / masquer la barre",
      "Mostrar / ocultar barra", "Mostrar / ocultar barra",
      "Kontrol çubuğunu göster / gizle", "הצג / הסתר סרגל בקרה",
      "Hiện / ẩn thanh điều khiển", "إظهار / إخفاء شريط التحكم"};
  static constexpr const char* kToggleMouseLockShortcut[14] = {
      "锁定 / 解锁鼠标", "Lock / unlock mouse", "Заблокировать / разблокировать мышь",
      "鎖定 / 解鎖滑鼠", "マウスをロック / 解除", "마우스 잠금 / 해제",
      "Maus sperren / entsperren", "Verrouiller / déverrouiller la souris",
      "Bloquear / desbloquear ratón", "Bloquear / desbloquear mouse",
      "Fareyi kilitle / kilidi aç", "נעילה / שחרור עכבר",
      "Khóa / mở khóa chuột", "قفل / إلغاء قفل الماوس"};

  strings.set_allow_remote_terminal_label(pick14(kAllowTerm));
  strings.set_allow_remote_terminal_hint(pick14(kAllowTermHint));
  strings.set_default_terminal_shell_label(pick14(kHostShell));
  strings.set_custom_terminal_shell_label(pick14(kCustomShell));
  strings.set_custom_terminal_shell_placeholder(pick14(kCustomShellPh));
  strings.set_terminal_button(pick14(kTermBtn));
  strings.set_terminal_tooltip(pick14(kTermTip));
  strings.set_open_host_terminal(pick14(kOpenHostTerm));
  strings.set_manage_ssh_channel(pick14(kManageSsh));
  strings.set_toggle_control_bar_shortcut_label(pick14(kToggleBarShortcut));
  strings.set_toggle_mouse_lock_shortcut_label(pick14(kToggleMouseLockShortcut));

  static constexpr const char* kShareBtn[14] = {
      "一键分享", "Share", "Поделиться", "一鍵分享", "共有", "공유", "Teilen",
      "Partager", "Compartir", "Compartilhar", "Paylaş", "שתף", "Chia sẻ", "مشاركة"};
  static constexpr const char* kShareTitle[14] = {
      "一键远控分享", "One-Click Remote Share", "Поделиться доступом", "一鍵遠控分享",
      "ワンクリック共有", "원클릭 원격 공유", "Remote-Freigabe", "Partage rapide",
      "Compartir acceso", "Compartilhar acesso", "Tek tıkla paylaş", "שיתוף מהיר",
      "Chia sẻ nhanh", "مشاركة سريعة"};
  static constexpr const char* kShareIncPwd[14] = {
      "包含访问密码", "Include access password", "Включить пароль", "包含存取密碼",
      "パスワードを含める", "비밀번호 포함", "Passwort einschließen", "Inclure le mot de passe",
      "Incluir contraseña", "Incluir senha", "Parolayı dahil et", "כלול סיסמה",
      "Kèm mật khẩu", "تضمين كلمة المرور"};
  static constexpr const char* kShareUseTemp[14] = {
      "改用一次性临时密码", "Use one-time temp password", "Временный пароль", "改用一次性臨時密碼",
      "一時パスワードを使う", "일회용 임시 비밀번호", "Einmalpasswort nutzen", "Mot de passe temporaire",
      "Usar clave temporal", "Usar senha temporária", "Tek kullanımlık şifre", "סיסמה חד-פעמית",
      "Dùng mật khẩu tạm", "كلمة مرور مؤقتة"};
  static constexpr const char* kShareCopy[14] = {
      "复制分享口令", "Copy share card", "Копировать ссылку", "複製分享口令",
      "共有リンクをコピー", "공유 링크 복사", "Freigabelink kopieren", "Copier le lien",
      "Copiar enlace", "Copiar link", "Bağlantıyı kopyala", "העתק קישור",
      "Sao chép liên kết", "نسخ رابط المشاركة"};
  static constexpr const char* kShareCopied[14] = {
      "已复制分享口令", "Copied!", "Скопировано", "已複製", "コピーしました", "복사됨",
      "Kopiert", "Copié", "Copiado", "Copiado", "Kopyalandı", "הועתק", "Đã sao chép", "تم النسخ"};
  static constexpr const char* kShareQrHint[14] = {
      "手机端扫码直接连接，或复制口令发给对方", "Scan with CrossDesk Mobile or copy the share card",
      "Отсканируйте в CrossDesk Mobile или скопируйте ссылку", "手機端掃碼直連，或複製口令傳送給對方",
      "CrossDesk Mobileでスキャンするかリンクをコピー", "모바일 앱으로 스캔하거나 링크를 복사하세요",
      "Mit CrossDesk Mobile scannen oder Link kopieren", "Scannez avec CrossDesk Mobile ou copiez le lien",
      "Escanea con CrossDesk Mobile o copia el enlace", "Escaneie no CrossDesk Mobile ou copie o link",
      "CrossDesk Mobile ile tarayın veya kopyalayın", "סרוק באפליקציה או העתק קישור",
      "Quét bằng CrossDesk Mobile hoặc sao chép", "امسح بالتطبيق أو انسخ رابط المشاركة"};
  static constexpr const char* kShareDevice[14] = {
      "分享连接信息", "Share connection", "Поделиться хостом", "分享連線資訊",
      "接続情報を共有", "연결 정보 공유", "Verbindung teilen", "Partager l'appareil",
      "Compartir conexión", "Compartilhar conexão", "Bağlantıyı paylaş", "שתף חיבור",
      "Chia sẻ kết nối", "مشاركة الاتصال"};
  static constexpr const char* kImportBtn[14] = {
      "导入分享", "Import", "Импорт", "匯入分享", "インポート", "가져오기", "Importieren",
      "Importer", "Importar", "Importar", "İçe aktar", "ייבוא", "Nhập", "استيراد"};
  static constexpr const char* kImportTitle[14] = {
      "导入远控分享", "Import Remote Share", "Импорт подключения", "匯入遠控分享",
      "共有リンクのインポート", "원격 공유 가져오기", "Freigabe importieren", "Importer un partage",
      "Importar acceso", "Importar acesso", "Paylaşımı içe aktar", "ייבוא שיתוף",
      "Nhập chia sẻ", "استيراد المشاركة"};
  static constexpr const char* kImportPh[14] = {
      "粘贴 crossdesk:// 口令或整段分享文本…", "Paste crossdesk:// link or full share card…",
      "Вставьте ссылку crossdesk://…", "貼上 crossdesk:// 口令或整段分享文字…",
      "crossdesk:// リンクや共有テキストを貼り付け…", "crossdesk:// 링크 또는 공유 텍스트 붙여넣기…",
      "crossdesk://-Link oder Freigabetext einfügen…", "Collez le lien crossdesk://…",
      "Pega el enlace crossdesk://…", "Cole o link crossdesk://…",
      "crossdesk:// bağlantısını yapıştırın…", "הדבק קישור crossdesk://…",
      "Dán liên kết crossdesk://…", "الصق رابط crossdesk://…"};
  static constexpr const char* kImportParse[14] = {
      "识别口令", "Parse", "Распознать", "識別口令", "解析", "분석", "Erkennen",
      "Analyser", "Analizar", "Analisar", "Çözümle", "פענח", "Phân tích", "تحليل"};
  static constexpr const char* kImportConnect[14] = {
      "立即连接", "Connect now", "Подключиться", "立即連線", "今すぐ接続", "지금 연결",
      "Jetzt verbinden", "Connecter", "Conectar ahora", "Conectar agora",
      "Şimdi bağlan", "התחבר עכשיו", "Kết nối ngay", "اتصل الآن"};
  static constexpr const char* kImportTemp[14] = {
      "仅本次临时切换连接（断开自动切回）", "Connect temporarily (auto-restore server)",
      "Временно переключить (вернуть после)", "僅本次臨時切換連線（斷開自動切回）",
      "一時切替して接続（切断後に自動復元）", "임시 서버로 연결 (종료 시 자동 복원)",
      "Temporär verbinden (Server wiederherstellen)", "Connexion temporaire (restauration auto)",
      "Conectar temporalmente (restaurar servidor)", "Conectar temporariamente (restaurar servidor)",
      "Geçici bağlan (sunucu otomatik geri yüklenir)", "התחבר זמנית (שחזור אוטומטי)",
      "Kết nối tạm (tự khôi phục máy chủ)", "اتصال مؤقت (استعادة تلقائية للخادم)"};
  static constexpr const char* kImportSave[14] = {
      "保存该服务器并切换", "Save server & switch", "Сохранить и переключить", "儲存該伺服器並切換",
      "サーバーを保存して切替", "서버 저장 후 전환", "Speichern & wechseln", "Enregistrer et basculer",
      "Guardar y cambiar", "Salvar e alternar", "Kaydet ve geç", "שמור והחלף",
      "Lưu máy chủ & chuyển", "حفظ الخادم والتبديل"};
  static constexpr const char* kImportMismatch[14] = {
      "对方使用了不同的信令服务器节点", "This share uses a different signal server",
      "Другой сигнальный сервер", "對方使用了不同的信令伺服器節點",
      "異なるシグナリングサーバーです", "다른 시그널링 서버를 사용합니다",
      "Anderer Signalserver als aktuell", "Serveur différent de votre configuration",
      "Servidor diferente al actual", "Servidor diferente do atual",
      "Farklı bir sinyal sunucusu kullanıyor", "שרת איתות שונה מההגדרה הנוכחית",
      "Máy chủ khác với cấu hình hiện tại", "خادم مختلف عن الإعداد الحالي"};
  static constexpr const char* kImportPwdInc[14] = {
      "已含访问密码", "Password included", "Пароль включён", "已含存取密碼",
      "パスワード含む", "비밀번호 포함", "Mit Passwort", "Mot de passe inclus",
      "Con contraseña", "Com senha", "Parola dahil", "כולל סיסמה", "Có mật khẩu", "مع كلمة مرور"};
  static constexpr const char* kImportPwdReq[14] = {
      "连接时输入密码", "Password required on connect", "Пароль при подключении", "連線時輸入密碼",
      "接続時にパスワード入力", "연결 시 비밀번호 입력", "Passwort bei Verbindung", "Mot de passe requis",
      "Pedir contraseña", "Pedir senha", "Bağlanırken parola", "נדרשת סיסמה", "Nhập mật khẩu khi kết nối", "كلمة مرور عند الاتصال"};
  static constexpr const char* kBannerPrefix[14] = {
      "检测到 CrossDesk 分享口令", "CrossDesk share link detected", "Найдена ссылка CrossDesk",
      "偵測到 CrossDesk 分享口令", "CrossDesk 共有リンクを検出", "CrossDesk 공유 링크 감지됨",
      "CrossDesk-Freigabe erkannt", "Lien CrossDesk détecté", "Enlace CrossDesk detectado",
      "Link CrossDesk detectado", "CrossDesk paylaşımı algılandı", "זוהה קישור CrossDesk",
      "Phát hiện chia sẻ CrossDesk", "تم اكتشاف رابط CrossDesk"};
  static constexpr const char* kBannerAction[14] = {
      "导入连接", "Import", "Импорт", "匯入連線", "インポート", "가져오기", "Import",
      "Importer", "Importar", "Importar", "İçe aktar", "ייבא", "Nhập", "استيراد"};
  static constexpr const char* kCloseLbl[14] = {
      "关闭", "Close", "Закрыть", "關閉", "閉じる", "닫기", "Schließen",
      "Fermer", "Cerrar", "Fechar", "Kapat", "סגור", "Đóng", "إغلاق"};

  strings.set_share_local_button(pick14(kShareBtn));
  strings.set_share_dialog_title(pick14(kShareTitle));
  strings.set_share_include_password(pick14(kShareIncPwd));
  strings.set_share_use_temp_password(pick14(kShareUseTemp));
  strings.set_share_copy_card(pick14(kShareCopy));
  strings.set_share_copied_card(pick14(kShareCopied));
  strings.set_share_qr_hint(pick14(kShareQrHint));
  strings.set_share_device_action(pick14(kShareDevice));
  strings.set_import_share_button(pick14(kImportBtn));
  strings.set_import_dialog_title(pick14(kImportTitle));
  strings.set_import_paste_placeholder(pick14(kImportPh));
  strings.set_import_parse_button(pick14(kImportParse));
  strings.set_import_connect_now(pick14(kImportConnect));
  strings.set_import_temp_switch_connect(pick14(kImportTemp));
  strings.set_import_save_switch_connect(pick14(kImportSave));
  strings.set_import_server_mismatch(pick14(kImportMismatch));
  strings.set_import_password_included(pick14(kImportPwdInc));
  strings.set_import_password_prompt(pick14(kImportPwdReq));
  strings.set_import_banner_prefix(pick14(kBannerPrefix));
  strings.set_import_banner_action(pick14(kBannerAction));
  strings.set_close_label(pick14(kCloseLbl));
  return language;
}

inline int ApplyTerminalWindowStrings(
    const slint::ComponentHandle<ui::TerminalWindow>& window,
    int language_index) {
  const int lang = std::clamp(localization::detail::ClampLanguageIndex(language_index), 0, 13);
  auto& ts = window->global<ui::TerminalStrings>();
  auto pick = [&](const char* const (&arr)[14]) -> slint::SharedString {
    return Text(arr[lang]);
  };
  static constexpr const char* kHeroTitle[14] = {
      "CrossDesk 远程终端", "CrossDesk Remote Terminal", "Удалённый терминал CrossDesk",
      "CrossDesk 遠端終端", "CrossDesk リモートターミナル", "CrossDesk 원격 터미널",
      "CrossDesk Remoteterminal", "Terminal distant CrossDesk", "Terminal remoto CrossDesk",
      "Terminal remoto CrossDesk", "CrossDesk Uzak Terminal", "מסוף מרוחק CrossDesk",
      "Terminal từ xa CrossDesk", "طرفية CrossDesk البعيدة"};
  static constexpr const char* kHeroSub[14] = {
      "粘贴地址回车直连 SSH，支持 SSH Agent / ~/.ssh/config / 2FA 与免 SSH P2P 持久化终端",
      "Paste an address and press Enter for SSH, with SSH Agent, ~/.ssh/config, 2FA, and persistent Zero-SSH P2P terminals",
      "Вставьте адрес и нажмите Enter для SSH с поддержкой SSH Agent, ~/.ssh/config, 2FA и P2P-терминалов",
      "貼上地址按 Enter 直連 SSH，支援 SSH Agent / ~/.ssh/config / 2FA 與免 SSH P2P 持久化終端",
      "アドレスを貼り付けて Enter で SSH 接続。SSH Agent・~/.ssh/config・2FA・SSH 不要 P2P 永続ターミナル対応",
      "주소를 붙여넣고 Enter로 SSH 연결 · SSH Agent / ~/.ssh/config / 2FA 및 영구 P2P 터미널 지원",
      "Adresse einfügen und Enter drücken für SSH inkl. SSH-Agent, ~/.ssh/config, 2FA und Zero-SSH P2P",
      "Collez une adresse et validez pour SSH avec Agent SSH, ~/.ssh/config, 2FA et terminal P2P sans SSH",
      "Pega una dirección y pulsa Enter para SSH con SSH Agent, ~/.ssh/config, 2FA y terminal P2P sin SSH",
      "Cole um endereço e pressione Enter para SSH com SSH Agent, ~/.ssh/config, 2FA e terminal P2P sem SSH",
      "SSH için adres yapıştırıp Enter'a basın; SSH Agent, ~/.ssh/config, 2FA ve kalıcı P2P terminali destekler",
      "הדבק כתובת ולחץ Enter לחיבור SSH עם SSH Agent, ~/.ssh/config, 2FA ומסופי P2P ללא SSH",
      "Dán địa chỉ và nhấn Enter để kết nối SSH, hỗ trợ SSH Agent, ~/.ssh/config, 2FA và terminal P2P không cần SSH", "الصق عنوانًا واضغط Enter لاتصال SSH مع دعم SSH Agent و~/.ssh/config و2FA وطرفيات P2P الدائمة بدون SSH"};
  static constexpr const char* kQuickPh[14] = {
      "输入 user@host:port 或 ssh -p 22 user@host，回车连接…",
      "Enter user@host:port or ssh -p 22 user@host and press Enter…",
      "Введите user@host:port или ssh -p 22 user@host и нажмите Enter…",
      "輸入 user@host:port 或 ssh -p 22 user@host，按 Enter 連線…",
      "user@host:port または ssh -p 22 user@host を入力して Enter…",
      "user@host:port 또는 ssh -p 22 user@host 입력 후 Enter…",
      "user@host:port oder ssh -p 22 user@host eingeben und Enter drücken…",
      "Saisissez user@host:port ou ssh -p 22 user@host puis Entrée…",
      "Escribe user@host:port o ssh -p 22 user@host y pulsa Enter…",
      "Digite user@host:port ou ssh -p 22 user@host e pressione Enter…",
      "user@host:port veya ssh -p 22 user@host yazıp Enter'a basın…",
      "הזן user@host:port או ssh -p 22 user@host ולחץ Enter…",
      "Nhập user@host:port hoặc ssh -p 22 user@host rồi nhấn Enter…", "أدخل user@host:port أو ssh -p 22 user@host واضغط Enter…"};
  static constexpr const char* kConnect[14] = {
      "连接", "Connect", "Подкл.", "連線", "接続", "연결",
      "Verbinden", "Connecter", "Conectar", "Conectar", "Bağlan", "התחבר", "Kết nối", "اتصال"};
  static constexpr const char* kHosts[14] = {
      "主机", "Hosts", "Хосты", "主機", "ホスト", "호스트",
      "Hosts", "Hôtes", "Hosts", "Hosts", "Sunucular", "מארחים", "Máy chủ", "المضيفون"};
  static constexpr const char* kForwards[14] = {
      "-L 转发", "-L Tunnels", "-L Туннели", "-L 轉發", "-L 転送", "-L 포워딩",
      "-L Tunnel", "Tunnels -L", "Túneles -L", "Túneis -L", "-L Tüneller", "מנהרות -L", "Chuyển tiếp -L", "أنفاق -L"};
  static constexpr const char* kP2pSessions[14] = {
      "P2P 会话", "P2P Sessions", "Сессии P2P", "P2P 工作階段", "P2P セッション", "P2P 세션",
      "P2P-Sitzungen", "Sessions P2P", "Sesiones P2P", "Sessões P2P", "P2P Oturumları", "הפעלות P2P", "Phiên P2P", "جلسات P2P"};
  static constexpr const char* kSnippets[14] = {
      "片段", "Snippets", "Фрагменты", "片段", "スニペット", "스니펫",
      "Snippets", "Extraits", "Fragmentos", "Trechos", "Kod Parçaları", "קטעים", "Đoạn lệnh", "المقتطفات"};
  static constexpr const char* kUpload[14] = {
      "上传", "Upload", "Загрузить", "上傳", "アップロード", "업로드",
      "Hochladen", "Envoyer", "Subir", "Enviar", "Yükle", "העלאה", "Tải lên", "رفع"};
  static constexpr const char* kCopySel[14] = {
      "复制选中文本", "Copy Selection", "Копировать выделенное", "複製選取文字",
      "選択範囲をコピー", "선택 영역 복사", "Auswahl kopieren", "Copier la sélection",
      "Copiar selección", "Copiar seleção", "Seçimi kopyala", "העתק בחירה", "Sao chép vùng chọn", "نسخ المحدد"};
  static constexpr const char* kCopyScr[14] = {
      "复制屏幕文本", "Copy Screen Text", "Копировать экран", "複製螢幕文字",
      "画面テキストをコピー", "화면 텍스트 복사", "Bildschirmtext kopieren", "Copier l'écran",
      "Copiar pantalla", "Copiar tela", "Ekran metnini kopyala", "העתק טקסט מסך", "Sao chép màn hình", "نسخ نص الشاشة"};
  static constexpr const char* kPaste[14] = {
      "粘贴剪贴板", "Paste Clipboard", "Вставить", "貼上剪貼簿", "貼り付け", "붙여넣기",
      "Einfügen", "Coller", "Pegar", "Colar", "Yapıştır", "הדבק", "Dán", "لصق الحافظة"};
  static constexpr const char* kSigInt[14] = {
      "发送中断信号", "Send Interrupt", "Отправить SIGINT", "傳送中斷訊號",
      "割り込み送信", "인터럽트 전송", "Abbruch senden", "Envoyer interruption",
      "Enviar interrupción", "Enviar interrupção", "Kesme gönder", "שלח עצירה", "Gửi ngắt", "إرسال مقاطعة"};
  static constexpr const char* kClear[14] = {
      "清空终端屏幕", "Clear Terminal", "Очистить экран", "清除終端螢幕",
      "画面をクリア", "터미널 지우기", "Terminal leeren", "Effacer le terminal",
      "Limpiar terminal", "Limpar terminal", "Terminali temizle", "נקה מסוף", "Xóa màn hình", "مسح الطرفية"};
  static constexpr const char* kReconnect[14] = {
      "重新连接", "Reconnect", "Переподкл.", "重新連線", "再接続", "다시 연결",
      "Neu verbinden", "Reconnecter", "Reconectar", "Reconectar", "Yeniden bağlan", "התחבר מחדש", "Kết nối lại", "إعادة الاتصال"};
  static constexpr const char* kViewOutput[14] = {
      "查看输出", "View Output", "Вывод", "檢視輸出", "出力を表示", "출력 보기",
      "Ausgabe", "Voir sortie", "Ver salida", "Ver saída", "Çıktıyı gör", "הצג פלט", "Xem đầu ra", "عرض المخرجات"};
  static constexpr const char* kNewHost[14] = {
      "新建 SSH 主机", "New SSH Host", "Новый SSH-хост", "新增 SSH 主機",
      "新規 SSH ホスト", "새 SSH 호스트", "Neuer SSH-Host", "Nouvel hôte SSH",
      "Nuevo host SSH", "Novo host SSH", "Yeni SSH Sunucusu", "מארח SSH חדש", "Máy chủ SSH mới", "مضيف SSH جديد"};
  static constexpr const char* kEditHost[14] = {
      "编辑 SSH 主机", "Edit SSH Host", "Изменить SSH-хост", "編輯 SSH 主機",
      "SSH ホストを編集", "SSH 호스트 편집", "SSH-Host bearbeiten", "Modifier l'hôte SSH",
      "Editar host SSH", "Editar host SSH", "SSH Sunucusunu Düzenle", "ערוך מארח SSH", "Sửa máy chủ SSH", "تعديل مضيف SSH"};
  static constexpr const char* kTestConn[14] = {
      "测试连接", "Test", "Тест", "測試連線", "接続テスト", "연결 테스트",
      "Testen", "Tester", "Probar", "Testar", "Test et", "בדוק", "Kiểm tra", "اختبار"};
  static constexpr const char* kSaveConn[14] = {
      "保存并连接", "Save & Connect", "Сохранить и подключить", "儲存並連線",
      "保存して接続", "저장 후 연결", "Speichern & verbinden", "Enregistrer et connecter",
      "Guardar y conectar", "Salvar e conectar", "Kaydet ve bağlan", "שמור והתחבר", "Lưu và kết nối", "حفظ واتصال"};
  static constexpr const char* kShellAuto[14] = {
      "自动优选 (Win 优先 pwsh / POSIX 默认)", "Auto (Win prefers pwsh / POSIX default)",
      "Авто (Win: pwsh / POSIX: по умолчанию)", "自動優選 (Win 優先 pwsh / POSIX 預設)",
      "自動選択 (Win は pwsh 優先 / POSIX 既定)", "자동 선택 (Win pwsh 우선 / POSIX 기본)",
      "Automatisch (Win: pwsh / POSIX-Standard)", "Auto (Win : pwsh / POSIX par défaut)",
      "Auto (Win prefiere pwsh / POSIX predeterminado)", "Auto (Win prefere pwsh / padrão POSIX)",
      "Otomatik (Win pwsh / POSIX varsayılan)", "אוטומטי (Win: pwsh / POSIX ברירת מחדל)",
      "Tự động (Win ưu tiên pwsh / mặc định POSIX)", "تلقائي (يفضّل pwsh على Win / افتراضي POSIX)"};
  static constexpr const char* kShellSys[14] = {
      "跟随服务端默认", "Server Default", "По умолчанию сервера", "跟隨伺服端預設",
      "サーバー既定に従う", "서버 기본값 따르기", "Server-Standard", "Défaut du serveur",
      "Predeterminado del servidor", "Padrão do servidor", "Sunucu varsayılanı", "ברירת מחדל של השרת",
      "Mặc định máy chủ", "افتراضي الخادم"};
  static constexpr const char* kShellCustom[14] = {
      "自定义命令…", "Custom command…", "Своя команда…", "自訂命令…",
      "カスタムコマンド…", "사용자 지정 명령…", "Eigener Befehl…", "Commande personnalisée…",
      "Comando personalizado…", "Comando personalizado…", "Özel komut…", "פקודה מותאמת…",
      "Lệnh tùy chỉnh…", "أمر مخصّص…"};
  static constexpr const char* kCopyFp[14] = {
      "复制指纹", "Copy Fingerprint", "Копировать отпечаток", "複製指紋",
      "フィンガープリントをコピー", "지문 복사", "Fingerabdruck kopieren", "Copier l'empreinte",
      "Copiar huella", "Copiar impressão", "Parmak izini kopyala", "העתק טביעת אצבע", "Sao chép vân tay", "نسخ البصمة"};
  static constexpr const char* kSavedHosts[14] = {
      "已保存 SSH 主机", "Saved SSH Hosts", "Сохранённые SSH-хосты", "已儲存 SSH 主機",
      "保存済み SSH ホスト", "저장된 SSH 호스트", "Gespeicherte SSH-Hosts", "Hôtes SSH enregistrés",
      "Hosts SSH guardados", "Hosts SSH salvos", "Kayıtlı SSH Sunucuları", "מארחי SSH שמורים", "Máy chủ SSH đã lưu", "مضيفو SSH المحفوظون"};
  static constexpr const char* kSshHostsDrawer[14] = {
      "SSH 主机列表", "SSH Hosts", "Список SSH-хостов", "SSH 主機清單",
      "SSH ホスト一覧", "SSH 호스트 목록", "SSH-Hostliste", "Liste des hôtes SSH",
      "Lista de hosts SSH", "Lista de hosts SSH", "SSH Sunucu Listesi", "רשימת מארחי SSH", "Danh sách máy chủ SSH", "قائمة مضيفي SSH"};
  static constexpr const char* kImportSshCfg[14] = {
      "导入 ssh/config", "Import ssh/config", "Импорт ssh/config", "匯入 ssh/config",
      "ssh/config をインポート", "ssh/config 가져오기", "ssh/config importieren", "Importer ssh/config",
      "Importar ssh/config", "Importar ssh/config", "ssh/config içe aktar", "ייבא ssh/config", "Nhập ssh/config", "استيراد ssh/config"};
  static constexpr const char* kImportShort[14] = {
      "导入", "Import", "Импорт", "匯入", "インポート", "가져오기",
      "Import", "Importer", "Importar", "Importar", "İçe aktar", "ייבוא", "Nhập", "استيراد"};
  static constexpr const char* kSearchHostsPh[14] = {
      "搜索主机名称或地址…", "Search host name or address…", "Поиск имени или адреса…", "搜尋主機名稱或位址…",
      "ホスト名またはアドレスを検索…", "호스트 이름 또는 주소 검색…", "Hostname oder Adresse suchen…", "Rechercher un hôte ou une adresse…",
      "Buscar nombre o dirección de host…", "Pesquisar nome ou endereço…", "Sunucu adı veya adres ara…", "חפש שם מארח או כתובת…", "Tìm tên máy chủ hoặc địa chỉ…", "ابحث باسم المضيف أو العنوان…"};
  static constexpr const char* kSftpPathPh[14] = {
      "输入远端路径回车跳转…", "Enter remote path and press Enter…", "Введите удалённый путь и нажмите Enter…", "輸入遠端路徑按 Enter 跳轉…",
      "リモートパスを入力して Enter…", "원격 경로 입력 후 Enter…", "Remotepfad eingeben und Enter drücken…", "Saisissez le chemin distant puis Entrée…",
      "Introduce la ruta remota y pulsa Enter…", "Digite o caminho remoto e pressione Enter…", "Uzak yolu girip Enter'a basın…", "הזן נתיב מרוחק ולחץ Enter…", "Nhập đường dẫn từ xa rồi nhấn Enter…", "أدخل المسار البعيد واضغط Enter…"};
  static constexpr const char* kSftpMkdirPh[14] = {
      "新建文件夹名", "New folder name", "Имя новой папки", "新增資料夾名稱",
      "新しいフォルダ名", "새 폴더 이름", "Neuer Ordnername", "Nom du nouveau dossier",
      "Nombre de la nueva carpeta", "Nome da nova pasta", "Yeni klasör adı", "שם תיקייה חדשה", "Tên thư mục mới", "اسم المجلد الجديد"};
  static constexpr const char* kSftpMkdirBtn[14] = {
      "+ 目录", "+ Folder", "+ Папка", "+ 目錄", "+ フォルダ", "+ 폴더",
      "+ Ordner", "+ Dossier", "+ Carpeta", "+ Pasta", "+ Klasör", "+ תיקייה", "+ Thư mục", "+ مجلد"};
  static constexpr const char* kSftpSearchPh[14] = {
      "筛选当前目录文件…", "Filter files in current folder…", "Фильтр файлов в папке…", "篩選目前目錄檔案…",
      "現在のフォルダ内を絞り込み…", "현재 폴더 파일 필터링…", "Dateien im Ordner filtern…", "Filtrer les fichiers du dossier…",
      "Filtrar archivos de esta carpeta…", "Filtrar arquivos desta pasta…", "Bu klasördeki dosyaları filtrele…", "סנן קבצים בתיקייה זו…", "Lọc tệp trong thư mục này…", "تصفية الملفات في المجلد الحالي…"};
  static constexpr const char* kForwardsTitle[14] = {
      "本地端口转发 (-L)", "Local Port Forwarding (-L)", "Локальная переадресация (-L)", "本機連接埠轉發 (-L)",
      "ローカルポート転送 (-L)", "로컬 포트 포워딩 (-L)", "Lokale Portweiterleitung (-L)", "Redirection de port locale (-L)",
      "Reenvío de puerto local (-L)", "Encaminhamento de porta local (-L)", "Yerel Port Yönlendirme (-L)", "העברת פורטים מקומית (-L)", "Chuyển tiếp cổng cục bộ (-L)", "إعادة توجيه المنفذ المحلي (-L)"};
  static constexpr const char* kForwardsStart[14] = {
      "启动转发", "Start Forward", "Запустить", "啟動轉發", "転送を開始", "포워딩 시작",
      "Starten", "Démarrer", "Iniciar", "Iniciar", "Başlat", "הפעל העברה", "Bắt đầu", "بدء التوجيه"};
  static constexpr const char* kForwardsStop[14] = {
      "停止", "Stop", "Стоп", "停止", "停止", "중지",
      "Stopp", "Arrêter", "Detener", "Parar", "Durdur", "עצור", "Dừng", "إيقاف"};
  static constexpr const char* kSnippetsTitle[14] = {
      "快捷命令片段", "Command Snippets", "Быстрые команды", "快捷指令片段",
      "コマンドスニペット", "명령 스니펫", "Befehls-Snippets", "Extraits de commandes",
      "Fragmentos de comandos", "Trechos de comandos", "Komut Parçaları", "קטעי פקודות", "Đoạn lệnh nhanh", "مقتطفات الأوامر"};
  static constexpr const char* kSnippetsSearchPh[14] = {
      "搜索片段标题或命令…", "Search snippet title or command…", "Поиск фрагмента или команды…", "搜尋片段標題或指令…",
      "タイトルまたはコマンドを検索…", "스니펫 제목 또는 명령 검색…", "Snippet-Titel oder Befehl suchen…", "Rechercher un titre ou une commande…",
      "Buscar título o comando…", "Pesquisar título ou comando…", "Başlık veya komut ara…", "חפש כותרת או פקודה…", "Tìm tiêu đề hoặc lệnh…", "ابحث بعنوان المقتطف أو الأمر…"};
  static constexpr const char* kP2pTitle[14] = {
      "远端持久化 P2P 会话", "Persistent Remote P2P Sessions", "Постоянные P2P-сессии", "遠端持久化 P2P 工作階段",
      "リモート P2P 永続セッション", "원격 영구 P2P 세션", "Persistente P2P-Sitzungen", "Sessions P2P persistantes",
      "Sesiones P2P persistentes", "Sessões P2P persistentes", "Kalıcı Uzak P2P Oturumları", "הפעלות P2P מתמידות", "Phiên P2P từ xa bền vững", "جلسات P2P البعيدة الدائمة"};
  static constexpr const char* kP2pEmpty[14] = {
      "远端暂无持久化 P2P 会话。", "No persistent P2P sessions on remote.", "Нет сохранённых P2P-сессий.", "遠端暫無持久化 P2P 工作階段。",
      "リモートに永続 P2P セッションはありません。", "원격에 영구 P2P 세션이 없습니다.", "Keine persistenten P2P-Sitzungen vorhanden.", "Aucune session P2P persistante distante.",
      "No hay sesiones P2P persistentes.", "Nenhuma sessão P2P persistente remota.", "Uzakta kalıcı P2P oturumu yok.", "אין הפעלות P2P מתמידות מרוחקות.", "Không có phiên P2P bền vững từ xa.", "لا توجد جلسات P2P دائمة على المضيف البعيد."};
  static constexpr const char* kTabCopyTitle[14] = {
      "复制标签标题", "Copy Tab Title", "Копировать заголовок", "複製分頁標題",
      "タブタイトルをコピー", "탭 제목 복사", "Tab-Titel kopieren", "Copier le titre",
      "Copiar título de pestaña", "Copiar título da aba", "Sekme başlığını kopyala", "העתק כותרת לשונית", "Sao chép tiêu đề tab", "نسخ عنوان التبويب"};
  static constexpr const char* kTabCloseKeep[14] = {
      "关闭标签（保留后台）", "Close Tab (Keep Alive)", "Закрыть вкладку (в фоне)", "關閉分頁（保留背景）",
      "タブを閉じる（バックグラウンド維持）", "탭 닫기 (백그라운드 유지)", "Tab schließen (im Hintergrund halten)", "Fermer l'onglet (garder actif)",
      "Cerrar pestaña (mantener activo)", "Fechar aba (manter em segundo plano)", "Sekmeyi kapat (arka planda tut)", "סגור לשונית (השאר פעיל)", "Đóng tab (giữ chạy nền)", "إغلاق التبويب (إبقاء بالخلفية)"};
  static constexpr const char* kTabClose[14] = {
      "关闭标签", "Close Tab", "Закрыть вкладку", "關閉分頁",
      "タブを閉じる", "탭 닫기", "Tab schließen", "Fermer l'onglet",
      "Cerrar pestaña", "Fechar aba", "Sekmeyi kapat", "סגור לשונית", "Đóng tab", "إغلاق التبويب"};
  static constexpr const char* kTabCloseOthers[14] = {
      "关闭其他标签", "Close Other Tabs", "Закрыть другие вкладки", "關閉其他分頁",
      "他のタブを閉じる", "다른 탭 닫기", "Andere Tabs schließen", "Fermer les autres onglets",
      "Cerrar otras pestañas", "Fechar outras abas", "Diğer sekmeleri kapat", "סגור לשוניות אחרות", "Đóng các tab khác", "إغلاق التبويبات الأخرى"};
  static constexpr const char* kTabTerminateRemote[14] = {
      "终止远端会话", "Terminate Remote Session", "Завершить удалённую сессию", "終止遠端工作階段",
      "リモートセッションを終了", "원격 세션 종료", "Remotesitzung beenden", "Terminer la session distante",
      "Terminar sesión remota", "Encerrar sessão remota", "Uzak oturumu sonlandır", "סיים הפעלה מרוחקת", "Kết thúc phiên từ xa", "إنهاء الجلسة البعيدة"};
  static constexpr const char* kTabConfirmTerm[14] = {
      "再次点击确认终止", "Click again to confirm", "Нажмите ещё раз для подтверждения", "再次點擊確認終止",
      "もう一度クリックして終了を確定", "다시 클릭하여 종료 확인", "Zum Bestätigen erneut klicken", "Cliquez encore pour confirmer",
      "Pulsa de nuevo para confirmar", "Clique novamente para confirmar", "Onaylamak için tekrar tıklayın", "לחץ שוב לאישור סיום", "Nhấn lại để xác nhận", "انقر مجددًا لتأكيد الإنهاء"};
  static constexpr const char* kReconnectP2p[14] = {
      "新建 P2P 会话", "New P2P Session", "Новая P2P-сессия", "新增 P2P 工作階段",
      "新規 P2P セッション", "새 P2P 세션", "Neue P2P-Sitzung", "Nouvelle session P2P",
      "Nueva sesión P2P", "Nova sessão P2P", "Yeni P2P Oturumu", "הפעלת P2P חדשה", "Phiên P2P mới", "جلسة P2P جديدة"};
  static constexpr const char* kScrollPrefix[14] = {
      "历史回滚 +", "Scrollback +", "Прокрутка +", "歷史回捲 +",
      "履歴スクロール +", "스크롤백 +", "Verlauf +", "Historique +",
      "Historial +", "Histórico +", "Geçmiş +", "היסטוריה +", "Lịch sử +", "السجل +"};
  static constexpr const char* kScrollSuffix[14] = {
      " 行 · 点击回到底部", " lines · Click to jump to bottom", " строк · Нажмите, чтобы вернуться вниз", " 行 · 點擊回到底部",
      " 行 · クリックで最下部へ", " 줄 · 클릭하여 맨 아래로", " Zeilen · Zum Ende springen", " lignes · Cliquer pour revenir en bas",
      " líneas · Clic para ir al final", " linhas · Clique para ir ao final", " satır · En alta dönmek için tıklayın", " שורות · לחץ לחזרה לתחתית", " dòng · Nhấn để về cuối", " سطر · انقر للعودة للأسفل"};
  static constexpr const char* kConfirmDelete[14] = {
      "确认删除?", "Confirm Delete?", "Удалить?", "確認刪除?",
      "削除しますか？", "삭제할까요?", "Wirklich löschen?", "Confirmer la suppression ?",
      "¿Confirmar eliminación?", "Confirmar exclusão?", "Silinsin mi?", "לאשר מחיקה?", "Xác nhận xóa?", "تأكيد الحذف؟"};
  static constexpr const char* kTesting[14] = {
      "测试中…", "Testing…", "Проверка…", "測試中…", "テスト中…", "테스트 중…",
      "Wird getestet…", "Test en cours…", "Probando…", "Testando…", "Test ediliyor…", "בודק…", "Đang kiểm tra…", "جارٍ الاختبار…"};
  static constexpr const char* kTofuChanged[14] = {
      "主机公钥指纹已变更", "Host Key Fingerprint Changed", "Отпечаток ключа хоста изменился", "主機公鑰指紋已變更",
      "ホスト公開鍵指紋が変更されました", "호스트 공개 키 지문이 변경됨", "Hostschlüssel-Fingerabdruck geändert", "Empreinte de clé hôte modifiée",
      "La huella de clave del host cambió", "Impressão digital da chave alterada", "Sunucu anahtar parmak izi değişti", "טביעת אצבע של מפתח המארח השתנתה", "Vân tay khóa máy chủ đã thay đổi", "تغيّرت بصمة مفتاح المضيف"};
  static constexpr const char* kTofuNew[14] = {
      "核对 SSH 主机指纹", "Verify SSH Host Fingerprint", "Проверка отпечатка SSH-хоста", "核對 SSH 主機指紋",
      "SSH ホスト指紋の確認", "SSH 호스트 지문 확인", "SSH-Host-Fingerabdruck prüfen", "Vérifier l'empreinte SSH",
      "Verificar huella del host SSH", "Verificar impressão digital SSH", "SSH Sunucu Parmak İzini Doğrula", "אמת טביעת אצבע של מארח SSH", "Xác minh vân tay máy chủ SSH", "التحقق من بصمة مضيف SSH"};
  static constexpr const char* kTofuCancel[14] = {
      "取消连接", "Cancel", "Отмена", "取消連線", "接続をキャンセル", "연결 취소",
      "Abbrechen", "Annuler", "Cancelar", "Cancelar", "İptal", "ביטול", "Hủy kết nối", "إلغاء الاتصال"};
  static constexpr const char* kTofuAcceptChanged[14] = {
      "信任并覆盖指纹", "Trust & Replace", "Доверять и заменить", "信任並覆寫指紋",
      "信頼して指紋を更新", "신뢰하고 덮어쓰기", "Vertrauen & ersetzen", "Faire confiance et remplacer",
      "Confiar y reemplazar", "Confiar e substituir", "Güven ve üzerine yaz", "סמוך והחלף", "Tin cậy và thay thế", "الوثوق والاستبدال"};
  static constexpr const char* kTofuAcceptNew[14] = {
      "信任并连接", "Trust & Connect", "Доверять и подключиться", "信任並連線",
      "信頼して接続", "신뢰 후 연결", "Vertrauen & verbinden", "Faire confiance et connecter",
      "Confiar y conectar", "Confiar e conectar", "Güven ve bağlan", "סמוך והתחבר", "Tin cậy và kết nối", "الوثوق والاتصال"};
  static constexpr const char* kAuthTitle[14] = {
      "交互式身份验证 (2FA)", "Interactive Authentication (2FA)", "Интерактивная аутентификация (2FA)", "互動式身分驗證 (2FA)",
      "対話認証 (2FA)", "대화형 인증 (2FA)", "Interaktive Authentifizierung (2FA)", "Authentification interactive (2FA)",
      "Autenticación interactiva (2FA)", "Autenticação interativa (2FA)", "Etkileşimli Kimlik Doğrulama (2FA)", "אימות אינטראקטיבי (2FA)", "Xác thực tương tác (2FA)", "المصادقة التفاعلية (2FA)"};
  static constexpr const char* kAuthSubmit[14] = {
      "提交验证", "Submit", "Отправить", "提交驗證", "送信", "제출",
      "Senden", "Valider", "Enviar", "Enviar", "Gönder", "שלח", "Gửi xác thực", "إرسال"};
  static constexpr const char* kTerminate[14] = {
      "终止", "Terminate", "Завершить", "終止", "終了", "종료",
      "Beenden", "Terminer", "Terminar", "Encerrar", "Sonlandır", "סיים", "Kết thúc", "إنهاء"};
  static constexpr const char* kDelete[14] = {
      "删除", "Delete", "Удалить", "刪除", "削除", "삭제",
      "Löschen", "Supprimer", "Eliminar", "Excluir", "Sil", "מחק", "Xóa", "حذف"};
  static constexpr const char* kConfirm[14] = {
      "确认", "Confirm", "Подтвердить", "確認", "確認", "확인",
      "Bestätigen", "Confirmer", "Confirmar", "Confirmar", "Onayla", "אשר", "Xác nhận", "تأكيد"};

  ts.set_app_title(Text("CrossDesk Terminal"));
  ts.set_hero_title(pick(kHeroTitle));
  ts.set_hero_subtitle(pick(kHeroSub));
  ts.set_quick_placeholder(pick(kQuickPh));
  ts.set_connect_btn(pick(kConnect));
  ts.set_btn_hosts(pick(kHosts));
  ts.set_btn_sftp(Text("SFTP"));
  ts.set_btn_forwards(pick(kForwards));
  ts.set_btn_p2p(pick(kP2pSessions));
  ts.set_btn_snippets(pick(kSnippets));
  ts.set_saved_hosts_title(pick(kSavedHosts));
  ts.set_ssh_hosts_drawer(pick(kSshHostsDrawer));
  ts.set_import_ssh_config(pick(kImportSshCfg));
  ts.set_import_short(pick(kImportShort));
  ts.set_search_hosts_ph(pick(kSearchHostsPh));
  ts.set_sftp_upload(pick(kUpload));
  ts.set_sftp_path_ph(pick(kSftpPathPh));
  ts.set_sftp_mkdir_ph(pick(kSftpMkdirPh));
  ts.set_sftp_mkdir_btn(pick(kSftpMkdirBtn));
  ts.set_sftp_search_ph(pick(kSftpSearchPh));
  ts.set_forwards_title(pick(kForwardsTitle));
  ts.set_forwards_start(pick(kForwardsStart));
  ts.set_forwards_stop(pick(kForwardsStop));
  ts.set_snippets_title(pick(kSnippetsTitle));
  ts.set_snippets_search_ph(pick(kSnippetsSearchPh));
  ts.set_p2p_title(pick(kP2pTitle));
  ts.set_p2p_empty(pick(kP2pEmpty));
  ts.set_ctx_copy_sel(pick(kCopySel));
  ts.set_ctx_copy_screen(pick(kCopyScr));
  ts.set_ctx_paste(pick(kPaste));
  ts.set_ctx_sigint(pick(kSigInt));
  ts.set_ctx_clear(pick(kClear));
  ts.set_tab_copy_title(pick(kTabCopyTitle));
  ts.set_tab_reconnect(pick(kReconnect));
  ts.set_tab_close_keep(pick(kTabCloseKeep));
  ts.set_tab_close(pick(kTabClose));
  ts.set_tab_close_others(pick(kTabCloseOthers));
  ts.set_tab_terminate_remote(pick(kTabTerminateRemote));
  ts.set_tab_confirm_terminate(pick(kTabConfirmTerm));
  ts.set_reconnect_p2p(pick(kReconnectP2p));
  ts.set_reconnect_ssh(pick(kReconnect));
  ts.set_view_output(pick(kViewOutput));
  ts.set_scrollback_prefix(pick(kScrollPrefix));
  ts.set_scrollback_suffix(pick(kScrollSuffix));
  ts.set_editor_new_title(pick(kNewHost));
  ts.set_editor_edit_title(pick(kEditHost));
  ts.set_editor_close(Text(localization::message_close[lang]));
  ts.set_editor_delete(pick(kDelete));
  ts.set_editor_confirm_delete(pick(kConfirmDelete));
  ts.set_editor_test(pick(kTestConn));
  ts.set_editor_testing(pick(kTesting));
  ts.set_editor_save(Text(localization::save[lang]));
  ts.set_editor_save_connect(pick(kSaveConn));
  ts.set_tofu_title_changed(pick(kTofuChanged));
  ts.set_tofu_title_new(pick(kTofuNew));
  ts.set_tofu_copy_fp(pick(kCopyFp));
  ts.set_tofu_cancel(pick(kTofuCancel));
  ts.set_tofu_accept_changed(pick(kTofuAcceptChanged));
  ts.set_tofu_accept_new(pick(kTofuAcceptNew));
  ts.set_auth_default_title(pick(kAuthTitle));
  ts.set_auth_cancel(Text(localization::cancel[lang]));
  ts.set_auth_submit(pick(kAuthSubmit));
  ts.set_shell_auto(pick(kShellAuto));
  ts.set_shell_system(pick(kShellSys));
  ts.set_shell_custom(pick(kShellCustom));
  ts.set_cancel(Text(localization::cancel[lang]));
  ts.set_confirm(pick(kConfirm));
  ts.set_terminate(pick(kTerminate));
  auto lit = [&](const char* key) { return Text(localization::LiteralOrKey(key, lang)); };
  auto split_tpl = [&](const char* key, std::string& p, std::string& s) {
    const std::string tpl = localization::LiteralOrKey(key, lang);
    const auto pos = tpl.find("{0}");
    if (pos == std::string::npos) {
      p = tpl;
      s.clear();
    } else {
      p = tpl.substr(0, pos);
      s = tpl.substr(pos + 3);
    }
  };
  ts.set_status_ready(lit("就绪"));
  ts.set_jump_direct(lit("直连（无跳板机）"));
  ts.set_auth_code_label(lit("验证码"));
  ts.set_shortcuts_prefix(lit("快捷键："));
  ts.set_shortcut_new(lit(" 新建"));
  ts.set_shortcut_close(lit(" 关闭"));
  ts.set_shortcut_sidebar(lit(" 侧栏"));
  ts.set_shortcut_clear(lit(" 清屏"));
  ts.set_shortcut_tabs(lit(" 切标签"));
  ts.set_open_p2p_prefix(lit("打开 P2P 持久化终端 · "));
  ts.set_open_p2p_sub(lit("免 SSH 直连当前远端主机 · 断线保留后台进程 · 0ms Ctrl+C"));
  ts.set_import_ssh_tip(lit("从本机 ~/.ssh/config 一键导入主机"));
  ts.set_launchpad_no_hosts(lit("尚未保存 SSH 主机，可在上方输入地址直连、点击顶栏「+ SSH」新建，或从 ~/.ssh/config 导入。"));
  ts.set_jump_tag(lit(" · 跳板机"));
  ts.set_jump_short_tag(lit(" · 跳板"));
  ts.set_edit_host_tip(lit("编辑主机"));
  ts.set_import_ssh_drawer_tip(lit("导入本机 ~/.ssh/config 主机"));
  ts.set_collapse_sidebar_tip(lit("收起侧栏"));
  ts.set_drawer_no_hosts(lit("尚未保存 SSH 主机，点击顶栏「+ SSH」或上方「导入」本机 ~/.ssh/config。"));
  {
    std::string p, s;
    split_tpl("没有匹配「{0}」的主机。", p, s);
    ts.set_drawer_no_match_prefix(Text(p));
    ts.set_drawer_no_match_suffix(Text(s));
  }
  ts.set_sftp_home_tip(lit("返回主目录 (~)"));
  ts.set_sftp_up_tip(lit("返回上级目录"));
  ts.set_sftp_refresh_tip(lit("刷新目录"));
  ts.set_sftp_rename_title(lit("重命名文件 / 目录"));
  ts.set_sftp_rename_ph(lit("输入新名称"));
  ts.set_ok_btn(Text(localization::ok[lang]));
  ts.set_sftp_loading_text(lit("正在读取目录…"));
  ts.set_sftp_download_tip(lit("下载到本地"));
  ts.set_sftp_rename_tip(lit("重命名"));
  ts.set_sftp_delete_tip(lit("删除"));
  ts.set_pf_copy_addr_tip(lit("复制本地监听地址"));
  ts.set_pf_open_browser_prefix(lit("浏览器打开 "));
  ts.set_pf_add_label(lit("添加转发规则（本地端口 → 远端主机:端口）"));
  ts.set_pf_port_ph(lit("如 1455"));
  ts.set_pf_remote_host_ph(lit("远端主机"));
  ts.set_snippet_edit_title(lit("编辑自定义片段"));
  ts.set_snippet_new_title(lit("新建快捷片段"));
  ts.set_snippet_title_ph(lit("片段标题"));
  ts.set_snippet_cmd_ph(lit("Shell 命令（回车保存）"));
  ts.set_snippet_auto_run(lit("↵ 自动执行"));
  ts.set_snippet_fill_only(lit("✎ 仅填入"));
  ts.set_snippet_fill_only_tag(lit(" · 仅填入"));
  ts.set_snippet_auto_tip(lit("切换点击片段时是否自动发送回车执行"));
  ts.set_snippet_update_btn(lit("更新"));
  ts.set_snippet_save_btn(lit("+ 保存"));
  ts.set_snippet_edit_tip(lit("编辑片段"));
  ts.set_snippet_delete_tip(lit("删除片段"));
  ts.set_p2p_refresh_tip(lit("刷新会话列表"));
  {
    std::string p, s;
    split_tpl("清理未打开的后台会话 ({0})", p, s);
    ts.set_p2p_clean_prefix(Text(p));
    ts.set_p2p_clean_suffix(Text(s));
    split_tpl("确认终止 {0} 个后台会话?", p, s);
    ts.set_p2p_confirm_clean_prefix(Text(p));
    ts.set_p2p_confirm_clean_suffix(Text(s));
  }
  ts.set_p2p_opened_tag(lit(" [已打开]"));
  ts.set_p2p_delete_tip(lit("终止并删除此远端会话"));
  ts.set_font_dec_tip(lit("缩小字号"));
  ts.set_font_reset_tip(lit("点击重置字号为 14pt"));
  ts.set_font_inc_tip(lit("放大字号"));
  ts.set_editor_channel_prefix(lit("SSH 通道 · "));
  ts.set_editor_policy_label(lit("终端通道策略"));
  ts.set_editor_policy_p2p_fb(lit("优先 P2P（自动回退）"));
  ts.set_editor_policy_p2p_only(lit("仅 P2P"));
  ts.set_editor_policy_ssh(lit("优先 SSH"));
  ts.set_editor_quick_parse_label(lit("快速识别（可选）"));
  ts.set_editor_quick_parse_ph(lit("粘贴 ssh -p 22 user@host"));
  ts.set_editor_parse_btn(lit("识别"));
  ts.set_editor_name_label(lit("备注名称"));
  ts.set_editor_name_ph(lit("如：生产服务器 / Mac Studio"));
  ts.set_editor_host_label(lit("主机 IP / 域名"));
  ts.set_editor_host_ph(lit("192.168.1.10 或 example.com"));
  ts.set_editor_port_label(lit("端口"));
  ts.set_editor_user_label(lit("用户名"));
  ts.set_editor_auth_label(lit("认证方式"));
  ts.set_editor_auth_pwd(lit("密码"));
  ts.set_editor_auth_pem(lit("私钥 PEM"));
  ts.set_editor_auth_2fa(lit("2FA / 交互"));
  ts.set_editor_pwd_2fa_label(lit("主密码（可选，连接时自动弹出 2FA 验证码输入框）"));
  ts.set_editor_pwd_label(lit("SSH 密码（安全存入系统凭据库）"));
  ts.set_editor_pwd_2fa_ph(lit("留空则在连接时输入全部 2FA 提示"));
  ts.set_editor_pwd_ph(lit("输入登录密码"));
  ts.set_hide_pwd_tip(lit("隐藏密码"));
  ts.set_show_pwd_tip(lit("显示密码"));
  ts.set_editor_browse_key(lit("选择密钥文件…"));
  ts.set_editor_pem_ph(lit("-----BEGIN OPENSSH PRIVATE KEY-----\n粘贴完整多行私钥 PEM，或点击上方「选择密钥文件…」"));
  ts.set_editor_passphrase_ph(lit("私钥口令（选填）"));
  ts.set_hide_passphrase_tip(lit("隐藏口令"));
  ts.set_show_passphrase_tip(lit("显示口令"));
  ts.set_editor_agent_label(lit("本机 SSH Agent / 私钥路径（选填）"));
  ts.set_editor_agent_ph(lit("留空自动使用 ssh-agent 与 ~/.ssh/id_ed25519 / id_rsa"));
  ts.set_editor_agent_hint(lit("优先通过系统 SSH_AUTH_SOCK / Windows OpenSSH Agent 认证，自动回退读取本机默认密钥文件。"));
  ts.set_editor_shell_label(lit("默认 Shell"));
  ts.set_editor_shell_cmd(lit("命令提示符 (CMD)"));
  ts.set_editor_shell_custom_ph(lit("如 pwsh -NoProfile 或 /opt/homebrew/bin/fish -l"));
  ts.set_editor_jump_label(lit("跳板机 (ProxyJump)"));
  ts.set_editor_jump_a11y(lit("跳板机"));
  ts.set_editor_startup_label(lit("启动命令（可选）"));
  ts.set_editor_startup_ph(lit("如 tmux attach"));
  ts.set_editor_tofu_prefix(lit("TOFU 指纹: "));
  ts.set_editor_reset_btn(lit("重置"));
  ts.set_tofu_jump_prefix(lit("跳板机 #"));
  ts.set_tofu_old_fp_label(lit("旧指纹：\n"));
  ts.set_tofu_cur_fp_label(lit("\n\n当前指纹：\n"));
  ts.set_tofu_sha256_label(lit("SHA-256 指纹：\n"));
  ts.set_tofu_changed_warn(lit("远端主机指纹与之前保存的不一致，可能存在中间人攻击或系统重装。请核实后再决定是否信任。"));
  ts.set_tofu_new_hint(lit("首次连接到此服务器，确认指纹无误后将固定保存用于后续防劫持校验。"));
  ts.set_auth_code_ph(lit("请输入一次性验证码或回答"));
  ts.set_auth_secret_ph(lit("请输入验证口令"));
  ts.set_auth_answer_ph(lit("请输入回答"));
  ts.set_auth_pwd_ph(lit("请输入密码/口令"));
  return lang;
}

template <typename Window>
inline int ApplyStreamWindowStrings(
    const slint::ComponentHandle<Window>& window, int language_index,
    const shortcuts::Bindings& bindings = shortcuts::kDefaults) {
  const int language =
      localization::detail::ClampLanguageIndex(language_index);
  auto& strings = window->template global<ui::StreamStrings>();
  strings.set_window_minimize(Text(localization::window_minimize[language]));
  strings.set_window_maximize(Text(localization::window_maximize[language]));
  strings.set_window_restore(Text(localization::window_restore[language]));
  strings.set_window_close(Text(localization::window_close[language]));
  strings.set_remote_update_title(Text(localization::remote_update_title[language]));
  strings.set_remote_update(Text(localization::remote_update[language]));
  strings.set_remote_update_dismiss(Text(localization::remote_update_dismiss[language]));
  strings.set_open_display_window(Text(localization::Literal("在独立窗口中打开", language)));
  strings.set_cannot_open_display_window(Text(localization::Literal("无法将此屏幕分离为独立窗口。", language)));
  strings.set_display_window_quality_hint(Text(localization::Literal("同时显示多路画面可能会影响画质体验。", language)));
  strings.set_privacy_unlocked_title(Text(localization::privacy_unlocked_title[language]));
  strings.set_privacy_unlocked_message(Text(localization::privacy_unlocked_message[language]));
  strings.set_privacy_unlock_confirm(Text(localization::privacy_unlock_confirm[language]));
  strings.set_privacy_unlock_lock(Text(localization::privacy_unlock_lock[language]));
  strings.set_privacy_enable(Text(localization::privacy_enable[language]));
  strings.set_privacy_disable(Text(localization::privacy_disable[language]));
  strings.set_view_only(Text(localization::Literal("仅观看", language)));
  strings.set_view_only_notice(Text(localization::Literal("当前处于仅观看模式", language)));
  strings.set_enable_view_only(Text(localization::Literal("开启仅观看", language)));
  strings.set_send_shortcut(Text(localization::send_shortcut[language]));
  strings.set_resume_control(Text(localization::Literal("恢复控制", language)));
  strings.set_settings(Text(localization::settings[language]));
  const int l_early = (language >= 0 && language < 14) ? language : 1;
  static constexpr const char* kGameMouseSpeed[14] = {
      "游戏鼠标速度", "Game mouse speed", "Скорость игровой мыши", "遊戲滑鼠速度",
      "ゲームマウス速度", "게임 마우스 속도", "Spielmaus-Tempo", "Vitesse souris jeu",
      "Velocidad ratón juego", "Velocidade mouse jogo", "Oyun faresi hızı", "מהירות עכבר משחק",
      "Tốc độ chuột game", "سرعة ماوس الألعاب"};
  static constexpr const char* kMouseModeTitle[14] = {
      "鼠标模式", "Mouse mode", "Режим мыши", "滑鼠模式",
      "マウスモード", "마우스 모드", "Mausmodus", "Mode souris",
      "Modo de ratón", "Modo do mouse", "Fare modu", "מצב עכבר",
      "Chế độ chuột", "وضع الماوس"};
  static constexpr const char* kMouseModeSmart[14] = {
      "智能", "Smart", "Умный", "智慧", "スマート", "스마트", "Smart",
      "Auto", "Inteligente", "Inteligente", "Akıllı", "חכם", "Thông minh", "ذكي"};
  static constexpr const char* kMouseModeController[14] = {
      "主控", "Controller", "Локальная", "主控", "ローカル", "로컬", "Lokal",
      "Locale", "Local", "Local", "Yerel", "מקומי", "Cục bộ", "محلي"};
  static constexpr const char* kMouseModeControlled[14] = {
      "被控", "Controlled", "Удалённая", "被控", "リモート", "원격", "Remote",
      "Distante", "Remoto", "Remoto", "Uzak", "מרוחק", "Từ xa", "بعيد"};
  static constexpr const char* kMouseModeNoticeSmart[14] = {
      "智能鼠标", "Smart mouse", "Умная мышь", "智慧滑鼠", "スマートマウス", "스마트 마우스",
      "Smarte Maus", "Souris intelligente", "Ratón inteligente", "Mouse inteligente",
      "Akıllı fare", "עכבר חכם", "Chuột thông minh", "ماوس ذكي"};
  static constexpr const char* kMouseModeNoticeController[14] = {
      "使用主控端鼠标", "Controller mouse", "Мышь клиента", "使用主控端滑鼠",
      "ローカルマウス", "컨트롤러 마우스", "Lokale Maus", "Souris locale",
      "Ratón local", "Mouse local", "Yerel fare", "עכבר מקומי",
      "Chuột máy điều khiển", "ماوس المتحكم"};
  static constexpr const char* kMouseModeNoticeControlled[14] = {
      "使用被控端鼠标", "Controlled mouse", "Мышь хоста", "使用被控端滑鼠",
      "リモートマウス", "원격 마우스", "Entfernte Maus", "Souris distante",
      "Ratón remoto", "Mouse remoto", "Uzak fare", "עכבר מרוחק",
      "Chuột máy bị điều khiển", "ماوس الجهاز البعيد"};
  static constexpr const char* kMouseDescSmart[14] = {
      "自动切换桌面与游戏鼠标，自绘光标游戏可切主控",
      "Auto-switches desktop & game mouse; use Controller for custom-cursor games",
      "Автопереключение обычной и игровой мыши; для игр со своим курсором выберите «Локальная»",
      "自動切換桌面與遊戲滑鼠，自繪游標遊戲可切主控",
      "デスクトップとゲーム用マウスを自動切替（独自カーソルゲームはローカル推奨）",
      "데스크톱과 게임 마우스를 자동 전환 (자체 커서 게임은 로컬 권장)",
      "Wechselt automatisch zwischen Desktop- & Spielmaus (bei eigenem Cursor: Lokal)",
      "Bascule auto bureau/jeu ; choisissez Locale pour les jeux à curseur personnalisé",
      "Cambia automáticamente entre escritorio y juego; usa Local para cursores propios",
      "Alterna automaticamente desktop e jogo; use Local para cursores próprios",
      "Masaüstü ve oyun faresini otomatik değiştirir; özel imleçli oyunlarda Yerel seçin",
      "מחליף אוטומטית בין שולחן עבודה למשחק; למשחקי סמן מותאם בחר מקומי",
      "Tự động chuyển chuột thường & game; chọn Cục bộ cho game tự vẽ con trỏ",
      "تبديل تلقائي بين سطح المكتب والألعاب؛ اختر محلي لألعاب المؤشر المخصص"};
  static constexpr const char* kMouseDescController[14] = {
      "本地渲染指针，极低延迟跟手",
      "Local cursor rendering, zero-latency tracking",
      "Локальный курсор с минимальной задержкой",
      "本機渲染指標，極低延遲跟手",
      "ローカル描画カーソルで超低遅延操作",
      "로컬 커서 렌더링, 초저지연 조작",
      "Lokaler Mauszeiger ohne Verzögerung",
      "Curseur rendu localement, suivi ultra-réactif",
      "Cursor local sin latencia",
      "Cursor local com latência mínima",
      "Yerel imleç çizimi, sıfır gecikmeli takip",
      "סמן מקומי עם תגובה מיידית",
      "Hiển thị con trỏ cục bộ, phản hồi tức thì",
      "رسم المؤشر محلياً باستجابة فورية"};
  static constexpr const char* kMouseDescControlled[14] = {
      "始终锁定相对鼠标，高游戏兼容性",
      "Always locked relative mouse for maximum game compatibility",
      "Всегда заблокированная относительная мышь для игр",
      "始終鎖定相對滑鼠，高遊戲相容性",
      "常に相対マウスをロック（高いゲーム互換性）",
      "항상 상대 마우스 잠금 (최고의 게임 호환성)",
      "Immer relative Maus sperren für maximale Spielkompatibilität",
      "Souris relative toujours verrouillée pour une compatibilité jeu maximale",
      "Ratón relativo siempre bloqueado para máxima compatibilidad en juegos",
      "Mouse relativo sempre bloqueado para máxima compatibilidade em jogos",
      "Maksimum oyun uyumluluğu için göreceli fareyi her zaman kilitle",
      "עכבר יחסי נעול תמיד לתאימות משחקים מרבית",
      "Luôn khóa chuột tương đối để tương thích game tối đa",
      "قفل الماوس النسبي دائماً لأقصى توافق مع الألعاب"};
  static constexpr const char* kMouseLockedBadge[14] = {
      "已锁定", "Locked", "Заблок.", "已鎖定", "ロック中", "잠금됨", "Gesperrt",
      "Verrouillé", "Bloqueado", "Bloqueado", "Kilitli", "נעול", "Đã khóa", "مقفل"};
  static constexpr const char* kMouseUnlockedBadge[14] = {
      "未锁定", "Unlocked", "Свободна", "未鎖定", "解除中", "잠금 해제", "Frei",
      "Libre", "Libre", "Livre", "Serbest", "משוחרר", "Đã mở", "مفتوح"};
  static constexpr const char* kMouseRelUnsupported[14] = {
      "远端主机暂不支持相对鼠标", "Remote host does not support relative mouse",
      "Удалённый хост не поддерживает относительную мышь", "遠端主機暫不支援相對滑鼠",
      "リモートホストは相対マウスに非対応です", "원격 호스트가 상대 마우스를 지원하지 않습니다",
      "Entfernter Host unterstützt keine relative Maus", "L'hôte distant ne prend pas en charge la souris relative",
      "El equipo remoto no admite ratón relativo", "O host remoto não suporta mouse relativo",
      "Uzak ana bilgisayar göreceli fareyi desteklemiyor", "המארח המרוחק אינו תומך בעכבר יחסי",
      "Máy từ xa chưa hỗ trợ chuột tương đối", "الجهاز البعيد لا يدعم الماوس النسبي"};
  static constexpr const char* kMouseLockHintTpl[14] = {
      "游戏鼠标已锁定 · 按 {0} 解锁", "Game mouse locked · Press {0} to unlock",
      "Игровая мышь заблокирована · Нажмите {0} для выхода", "遊戲滑鼠已鎖定 · 按 {0} 解鎖",
      "ゲームマウスをロック中 · {0} で解除", "게임 마우스 잠금 · {0} 키로 해제",
      "Spielmaus gesperrt · {0} zum Entsperren", "Souris jeu verrouillée · {0} pour libérer",
      "Ratón de juego bloqueado · Pulsa {0} para liberar", "Mouse de jogo bloqueado · Pressione {0} para liberar",
      "Oyun faresi kilitlendi · Açmak için {0}", "עכבר המשחק ננעל · הקש {0} לשחרור",
      "Đã khóa chuột game · Nhấn {0} để mở khóa", "تم قفل ماوس الألعاب · اضغط {0} للفتح"};
  static constexpr const char* kMouseLockHintUnbound[14] = {
      "游戏鼠标已锁定 · 切换窗口可解锁", "Game mouse locked · Switch windows to unlock",
      "Игровая мышь заблокирована · Смените окно для выхода", "遊戲滑鼠已鎖定 · 切換視窗可解鎖",
      "ゲームマウスをロック中 · ウィンドウ切替で解除", "게임 마우스 잠금 · 창 전환으로 해제",
      "Spielmaus gesperrt · Fenster wechseln zum Entsperren", "Souris jeu verrouillée · Changez de fenêtre pour libérer",
      "Ratón de juego bloqueado · Cambia de ventana para liberar", "Mouse de jogo bloqueado · Alterne a janela para liberar",
      "Oyun faresi kilitlendi · Açmak için pencere değiştirin", "עכבר המשחק ננעל · עבור חלון לשחרור",
      "Đã khóa chuột game · Chuyển cửa sổ để mở khóa", "تم قفل ماوس الألعاب · بدّل النافذة للفتح"};
  static constexpr const char* kMouseUnlockResumeHint[14] = {
      "鼠标已解锁 · 点击画面恢复游戏鼠标", "Mouse unlocked · Click video to resume game mouse",
      "Мышь разблокирована · Нажмите на экран для возврата", "滑鼠已解鎖 · 點擊畫面恢復遊戲滑鼠",
      "マウス解除中 · 画面クリックでゲームマウス再開", "마우스 잠금 해제됨 · 화면을 클릭해 다시 잠금",
      "Maus entsperrt · Zum Fortsetzen ins Bild klicken", "Souris libérée · Cliquez sur l'écran pour reprendre",
      "Ratón liberado · Haz clic en el vídeo para reanudar", "Mouse liberado · Clique na tela para retomar",
      "Fare serbest · Devam etmek için ekrana tıklayın", "העכבר משוחרר · לחץ על המסך לחידוש",
      "Đã mở khóa chuột · Nhấp vào màn hình để tiếp tục", "تم فتح الماوس · انقر على الشاشة للاستئناف"};

  strings.set_mouse_mode_title(Text(kMouseModeTitle[l_early]));
  strings.set_mouse_modes(std::make_shared<slint::VectorModel<slint::SharedString>>(
      std::vector{Text(kMouseModeSmart[l_early]),
                  Text(kMouseModeController[l_early]),
                  Text(kMouseModeControlled[l_early])}));
  strings.set_mouse_mode_notices(std::make_shared<slint::VectorModel<slint::SharedString>>(
      std::vector{Text(kMouseModeNoticeSmart[l_early]),
                  Text(kMouseModeNoticeController[l_early]),
                  Text(kMouseModeNoticeControlled[l_early])}));
  strings.set_mouse_mode_descriptions(std::make_shared<slint::VectorModel<slint::SharedString>>(
      std::vector{Text(kMouseDescSmart[l_early]),
                  Text(kMouseDescController[l_early]),
                  Text(kMouseDescControlled[l_early])}));
  strings.set_mouse_locked_badge(Text(kMouseLockedBadge[l_early]));
  strings.set_mouse_unlocked_badge(Text(kMouseUnlockedBadge[l_early]));
  strings.set_mouse_relative_unsupported(Text(kMouseRelUnsupported[l_early]));
  const auto lock_shortcut = shortcuts::Label(bindings[shortcuts::ToggleMouseLock]);
  strings.set_mouse_lock_shortcut(Text(lock_shortcut));
  if (lock_shortcut.empty()) {
    strings.set_game_mode_exit_hint(Text(kMouseLockHintUnbound[l_early]));
  } else {
    std::string hint = kMouseLockHintTpl[l_early];
    if (const auto pos = hint.find("{0}"); pos != std::string::npos)
      hint.replace(pos, 3, lock_shortcut);
    strings.set_game_mode_exit_hint(Text(hint));
  }
  strings.set_mouse_unlocked_resume_hint(Text(kMouseUnlockResumeHint[l_early]));
  strings.set_mouse_sensitivity(Text(kGameMouseSpeed[l_early]));
  strings.set_wheel_sensitivity(Text(localization::wheel_sensitivity[language]));
  strings.set_keyboard(Text(localization::Literal("键盘", language)));
  auto& mapping = window->template global<ui::MappingStrings>();
  mapping.set_title(Text(localization::Literal("按键映射", language)));
  mapping.set_source(Text(localization::Literal("本地按键", language)));
  mapping.set_target(Text(localization::Literal("远端按键", language)));
  mapping.set_scheme(Text(localization::Literal("映射方案", language)));
  mapping.set_plain(Text(localization::Literal("原始按键", language)));
  mapping.set_shortcuts(Text(localization::Literal("快捷键习惯", language)));
  mapping.set_physical(Text(localization::Literal("物理位置", language)));
  mapping.set_custom(Text(localization::Literal("自定义", language)));
  mapping.set_reset(Text(localization::Literal("恢复默认", language)));
  mapping.set_save(Text(localization::Literal("保存", language)));
  mapping.set_cancel(Text(localization::Literal("取消", language)));
  mapping.set_device(Text(localization::Literal("仅此设备", language)));
  mapping.set_notice(Text(localization::Literal("部分快捷键可能只在本机生效，远端不会响应。", language)));
  strings.set_invert_wheel(Text(localization::invert_wheel[language]));
  strings.set_global_keyboard_hook(Text(localization::Literal("转发系统快捷键（全局键盘钩子）", language)));
  strings.set_video_settings_unavailable(
      Text(localization::video_settings_unavailable[language]));
  strings.set_video_quality(Text(localization::video_quality[language]));
  strings.set_frame_rate(Text(localization::video_frame_rate[language]));
  strings.set_follow_controller_window(Text(localization::follow_controller_resolution[language]));
  strings.set_remote_resolution(Text(localization::resolution[language]));
  strings.set_adaptation_policy(
      Text(localization::video_adaptation_policy[language]));
  strings.set_quality_low(Text(localization::video_quality_low[language]));
  strings.set_quality_medium(
      Text(localization::video_quality_medium[language]));
  strings.set_quality_high(Text(localization::video_quality_high[language]));
  strings.set_priority_frame_rate(
      Text(localization::video_priority_frame_rate[language]));
  strings.set_priority_quality(
      Text(localization::video_priority_quality[language]));
  strings.set_priority_balanced(
      Text(localization::video_priority_balanced[language]));
  strings.set_audio(Text(localization::audio_capture[language]));
  strings.set_clipboard_enable(Text(localization::clipboard_enable[language]));
  strings.set_clipboard_disable(Text(localization::clipboard_disable[language]));
  strings.set_clipboard_global_off(Text(localization::Literal("请先在设置中开启剪贴板同步", language)));
  strings.set_mute(Text(localization::mute[language]));
  strings.set_select_file(Text(localization::select_file[language]));
  strings.set_remote_terminal(Text(localization::LiteralOrKey("远程终端 (P2P / SSH)", language)));
  strings.set_file_browser_tooltip(Text(localization::Literal("文件传输", language) + "\n" +
      localization::Literal("打开后，对方可在本次连接中浏览本机目录并发送文件。", language)));
  strings.set_file_request_hint(Text(localization::Literal("对方希望传输文件，请点击文件夹按钮。", language)));
  strings.set_show_stats(
      Text(localization::show_net_traffic_stats[language]));
  strings.set_hide_stats(
      Text(localization::hide_net_traffic_stats[language]));
  strings.set_fullscreen(Text(localization::fullscreen[language]));
  strings.set_fullscreen_window(Text(localization::Literal("全屏显示此窗口", language)));
  strings.set_exit_fullscreen(Text(localization::exit_fullscreen[language]));
  strings.set_disconnect(Text(localization::disconnect[language]));
  strings.set_confirm_disconnect(
      Text(localization::stream_confirm_disconnect[language]));
  strings.set_automatic_lock_description(Text(localization::stream_automatic_lock[language]));
  strings.set_lock_remote(Text(localization::lock_remote[language]));
  strings.set_lock_and_disconnect(Text(localization::stream_lock_and_disconnect[language]));
  strings.set_other_controllers(Text(localization::stream_other_controllers[language]));
  strings.set_requesting_lock(Text(localization::stream_requesting_lock[language]));
  strings.set_lock_unconfirmed(Text(localization::stream_lock_unconfirmed[language]));
  strings.set_disconnect_description(
      Text(localization::stream_disconnect_description[language]));
  strings.set_cancel(Text(localization::cancel[language]));
  strings.set_file_transfer(
      Text(localization::file_transfer_progress[language]));
  strings.set_expand_control(Text(localization::expand_control_bar[language]));
  strings.set_collapse_control(
      Text(localization::collapse_control_bar[language]));
  strings.set_stats_in(Text(localization::in[language]));
  strings.set_stats_out(Text(localization::out[language]));
  strings.set_stats_loss_rate(Text(localization::loss_rate[language]));
  strings.set_fps_label(Text(localization::Literal("帧率", language)));
  strings.set_target_fps_label(Text(localization::Literal("目标帧率", language)));
  strings.set_stats_resolution(Text(localization::resolution[language]));
  strings.set_stats_video_latency(Text(localization::video_latency[language]));
  strings.set_stats_connection_latency(Text(localization::connection_latency[language]));
  strings.set_stats_connection_mode(
      Text(localization::connection_mode[language]));
  strings.set_stats_local_endpoint(Text(localization::Literal("本端地址", language)));
  strings.set_stats_remote_endpoint(Text(localization::Literal("对端地址", language)));
  strings.set_stats_controller(Text(localization::Literal("控制端", language)));
  strings.set_stats_host(Text(localization::Literal("被控端", language)));
  strings.set_stats_capture(Text(localization::Literal("采集方式", language)));
  strings.set_stats_encoder(Text(localization::remote_video_encoder[language]));
  strings.set_stats_decoder(Text(localization::local_video_decoder[language]));
  strings.set_stats_encryption(
      Text(localization::transport_encryption[language]));
  strings.set_stats_encryption_enabled(
      Text(localization::transport_encryption_enabled[language]));
  strings.set_stats_encryption_disabled(
      Text(localization::transport_encryption_disabled[language]));
  strings.set_release_to_detach(
      Text(localization::Literal("松开以在独立窗口显示", language)));
  strings.set_release_to_merge(
      Text(localization::Literal("松开以合并到此窗口", language)));

  static constexpr const char* kControlCenter[14] = {
      "控制中心", "Control Center", "Пункт управления", "控制中心",
      "コントロールセンター", "제어 센터", "Kontrollzentrum", "Centre de contrôle",
      "Centro de control", "Central de controle", "Denetim Merkezi", "מרכז הבקרה",
      "Trung tâm điều khiển", "مركز التحكم"};
  static constexpr const char* kPinBar[14] = {
      "固定操作栏", "Pin toolbar", "Закрепить панель", "固定操作列",
      "ツールバーを固定", "도구 모음 고정", "Leiste anheften", "Épingler la barre",
      "Fijar barra", "Fixar barra", "Çubuğu sabitle", "הצמד סרגל",
      "Ghim thanh công cụ", "تثبيت الشريط"};
  static constexpr const char* kUnpinBar[14] = {
      "取消固定（自动收起）", "Unpin (auto-hide)", "Открепить (автоскрытие)", "取消固定（自動收起）",
      "固定を解除（自動非表示）", "고정 해제 (자동 숨김)", "Lösen (automatisch ausblenden)",
      "Détacher (masquage auto)", "Desfijar (ocultar auto)", "Desafixar (ocultar auto)",
      "Sabitlemeyi kaldır", "בטל הצמדה", "Bỏ ghim (tự ẩn)", "إلغاء التثبيت (إخفاء تلقائي)"};
  static constexpr const char* kShortcutsSection[14] = {
      "快捷组合键", "Shortcuts", "Сочетания клавиш", "快捷組合鍵",
      "ショートカット", "단축키", "Tastenkürzel", "Raccourcis",
      "Atajos", "Atalhos", "Kısayollar", "קיצורי דרך",
      "Phím tắt", "الاختصارات"};
  static constexpr const char* kViewOnlyShort[14] = {
      "仅观看", "View Only", "Только просмотр", "僅觀看",
      "閲覧のみ", "보기 전용", "Nur ansehen", "Lecture seule",
      "Solo ver", "Somente ver", "Yalnızca izle", "צפייה בלבד",
      "Chỉ xem", "عرض فقط"};
  static constexpr const char* kPrivacyShort[14] = {
      "隐私屏", "Privacy", "Приватность", "隱私屏",
      "プライバシー", "프라이버시", "Privatsphäre", "Confidentialité",
      "Privacidad", "Privacidade", "Gizlilik", "פרטיות",
      "Riêng tư", "الخصوصية"};
  static constexpr const char* kGameModeShort[14] = {
      "游戏鼠标", "Game Mouse", "Игровой режим", "遊戲滑鼠",
      "ゲームモード", "게임 마우스", "Spielmodus", "Mode jeu",
      "Modo juego", "Modo jogo", "Oyun modu", "מצב משחק",
      "Chế độ game", "وضع الألعاب"};
  static constexpr const char* kMicShort[14] = {
      "麦克风", "Microphone", "Микрофон", "麥克風",
      "マイク", "마이크", "Mikrofon", "Microphone",
      "Micrófono", "Microfone", "Mikrofon", "מיקרופון",
      "Micrô", "الميكروفون"};
  static constexpr const char* kClipboardShort[14] = {
      "剪贴板", "Clipboard", "Буфер обмена", "剪貼簿",
      "クリップボード", "클립보드", "Zwischenablage", "Presse-papiers",
      "Portapapeles", "Área de transf.", "Pano", "לוח גזירה",
      "Bảng nhớ tạm", "الحافظة"};
  static constexpr const char* kCursorShort[14] = {
      "光标模式", "Cursor", "Курсор", "游標模式",
      "カーソル", "커서", "Cursor", "Curseur",
      "Cursor", "Cursor", "İmleç", "סמן",
      "Con trỏ", "المؤشر"};
  static constexpr const char* kCursorLocalShort[14] = {
      "本地", "Local", "Локальный", "本機",
      "ローカル", "로컬", "Lokal", "Local",
      "Local", "Local", "Yerel", "מקומי",
      "Cục bộ", "محلي"};
  static constexpr const char* kCursorRemoteShort[14] = {
      "远端", "Remote", "Удалённый", "遠端",
      "リモート", "원격", "Remote", "Distant",
      "Remoto", "Remoto", "Uzak", "מרוחק",
      "Từ xa", "بعيد"};
  static constexpr const char* kCursorHiddenShort[14] = {
      "隐藏", "Hidden", "Скрыт", "隱藏",
      "非表示", "숨김", "Ausgeblendet", "Masqué",
      "Oculto", "Oculto", "Gizli", "מוסתר",
      "Ẩn", "مخفي"};
  static constexpr const char* kDisplaySwitch[14] = {
      "切换显示器", "Switch display", "Переключить экран", "切換顯示器",
      "ディスプレイ切替", "디스플레이 전환", "Monitor wechseln", "Changer d'écran",
      "Cambiar pantalla", "Trocar tela", "Ekran değiştir", "החלף צג",
      "Chuyển màn hình", "تبديل الشاشة"};
  static constexpr const char* kHideControlBar[14] = {
      "完全隐藏操作栏", "Hide toolbar completely", "Скрыть панель полностью", "完全隱藏操作列",
      "操作バーを完全に隠す", "도구 모음 완전히 숨기기", "Leiste vollständig ausblenden",
      "Masquer totalement la barre", "Ocultar barra por completo", "Ocultar barra completamente",
      "Çubuğu tamamen gizle", "הסתר סרגל לגמרי", "Ẩn hoàn toàn thanh công cụ", "إخفاء الشريط بالكامل"};
  static constexpr const char* kHudShowNetworkStatus[14] = {
      "常显网络状态", "Show network status pill", "Всегда показывать статус сети", "常顯網路狀態",
      "ネットワーク状態を常時表示", "네트워크 상태 항상 표시", "Netzwerkstatus immer anzeigen",
      "Toujours afficher l'état réseau", "Mostrar estado de red siempre", "Sempre mostrar status da rede",
      "Ağ durumunu her zaman göster", "הצג תמיד מצב רשת", "Luôn hiển thị trạng thái mạng", "إظهار حالة الشبكة دائمًا"};
  static constexpr const char* kHiddenToastTpl[14] = {
      "操作栏已隐藏 · 按 {0} 重新显示", "Toolbar hidden · Press {0} to show",
      "Панель скрыта · Нажмите {0}, чтобы показать", "操作列已隱藏 · 按 {0} 重新顯示",
      "操作バーを非表示中 · {0} で再表示", "도구 모음 숨김 · {0} 키로 다시 표시",
      "Leiste ausgeblendet · {0} zum Einblenden", "Barre masquée · Appuyez sur {0} pour afficher",
      "Barra oculta · Pulsa {0} para mostrar", "Barra oculta · Pressione {0} para mostrar",
      "Çubuk gizlendi · Göstermek için {0}", "הסרגל מוסתר · הקש {0} להצגה",
      "Đã ẩn thanh công cụ · Nhấn {0} để hiện", "تم إخفاء الشريط · اضغط {0} للإظهار"};
  static constexpr const char* kHiddenToastUnbound[14] = {
      "操作栏已隐藏（未绑定快捷键）", "Toolbar hidden (shortcut unbound)",
      "Панель скрыта (клавиша не назначена)", "操作列已隱藏（未綁定快捷鍵）",
      "操作バーを非表示中（ショートカット未設定）", "도구 모음 숨김 (단축키 미지정)",
      "Leiste ausgeblendet (kein Kürzel)", "Barre masquée (aucun raccourci)",
      "Barra oculta (sin atajo)", "Barra oculta (sem atalho)",
      "Çubuk gizlendi (kısayol atanmadı)", "הסרגל מוסתר (ללא קיצור)",
      "Đã ẩn thanh công cụ (chưa gán phím tắt)", "تم إخفاء الشريط (بلا اختصار)"};
  const int l = (language >= 0 && language < 14) ? language : 1;
  strings.set_control_center(Text(kControlCenter[l]));
  strings.set_pin_control_bar(Text(kPinBar[l]));
  strings.set_unpin_control_bar(Text(kUnpinBar[l]));
  strings.set_shortcuts_section(Text(kShortcutsSection[l]));
  strings.set_view_only_short(Text(kViewOnlyShort[l]));
  strings.set_privacy_short(Text(kPrivacyShort[l]));
  strings.set_mic_short(Text(kMicShort[l]));
  strings.set_clipboard_short(Text(kClipboardShort[l]));
  strings.set_display_switch(Text(kDisplaySwitch[l]));
  strings.set_hide_control_bar(Text(kHideControlBar[l]));
  strings.set_hud_show_network_status(Text(kHudShowNetworkStatus[l]));
  const auto bar_shortcut = shortcuts::Label(bindings[shortcuts::ToggleControlBar]);
  strings.set_toggle_control_bar_shortcut(Text(bar_shortcut));
  if (bar_shortcut.empty()) {
    strings.set_control_bar_hidden_toast(Text(kHiddenToastUnbound[l]));
  } else {
    std::string toast = kHiddenToastTpl[l];
    if (const auto pos = toast.find("{0}"); pos != std::string::npos)
      toast.replace(pos, 3, bar_shortcut);
    strings.set_control_bar_hidden_toast(Text(toast));
  }
  strings.set_control_bar_hidden_toast_unbound(Text(kHiddenToastUnbound[l]));
  return language;
}

}  // namespace crossdesk::ui_localization


#endif
