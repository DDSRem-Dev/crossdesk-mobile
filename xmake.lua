set_project("crossdesk")
set_xmakever("3.1.1")
set_license("GPL-3.0-only")

local source_dir = os.getenv("CROSSDESK_SOURCE_DIR") or os.scriptdir()
local desktop_platform = is_plat("windows", "macosx", "linux") or
    (not is_plat("iphoneos", "android", "harmony") and is_host("windows", "macosx", "linux"))

add_rules("mode.release", "mode.debug")
set_languages("c++17")
set_encodings("utf-8")
if is_plat("windows") then
    -- Shared wire targets and third-party packages must use the same CRT as
    -- the native applications; a setting inside apps/cli does not reach them.
    set_runtimes("MT")
end
add_requires("nlohmann_json 3.11.3")

option("CROSSDESK_BUILD_DESKTOP")
    set_default(false)
    set_showmenu(true)
    set_description("Build the desktop client")
option_end()

option("CROSSDESK_BUILD_CLI")
    set_default(false)
    set_showmenu(true)
    set_description("Build the terminal controller")
option_end()

local build_desktop = desktop_platform and has_config("CROSSDESK_BUILD_DESKTOP")
local build_cli = has_config("CROSSDESK_BUILD_CLI")
if build_cli and not desktop_platform then
    raise("CrossDesk CLI supports Windows, macOS and Linux")
end

if desktop_platform and os.isfile(path.join(source_dir, "apps/desktop/xmake/options.lua")) then
    includes(path.join(source_dir, "apps/desktop/xmake/options.lua"))
    setup_options_and_dependencies(build_desktop)
end

if build_desktop then
    includes(path.join(source_dir, "apps/desktop/xmake/platform.lua"))
    includes(path.join(source_dir, "apps/desktop/xmake/rules/slint.lua"))
    includes(path.join(source_dir, "apps/desktop/xmake/rules/about_resources.lua"))
    includes(path.join(source_dir, "apps/desktop/xmake/rules/build_identity.lua"))
    includes(path.join(source_dir, "apps/desktop/xmake/targets.lua"))

    setup_platform_settings()
end

if build_desktop or build_cli then
    local desktop_src = path.join(source_dir, "apps/desktop/src")
    target("path_manager")
        set_kind("object")
        if not build_desktop and is_mode("debug") then
            add_defines("CROSSDESK_DEBUG")
        end
        if is_config("CROSSDESK_PORTABLE", true) then
            add_defines("CROSSDESK_PORTABLE=1")
        end
        add_files(path.join(desktop_src, "path_manager/*.cpp"))
        if is_plat("windows") then
            add_files(path.join(desktop_src, "platform/windows/path_backend.cpp"))
            add_syslinks("Shell32", "Ole32", {public = true})
        elseif is_plat("macosx") then
            add_files(path.join(desktop_src, "platform/macos/path_backend.cpp"))
        elseif is_plat("linux") then
            add_files(path.join(desktop_src, "platform/linux/path_backend.cpp"))
        end
        add_includedirs(desktop_src, path.join(desktop_src, "path_manager"), {public = true})
    target_end()
end

local wire_dir = path.join(source_dir, "libs/wire")
local uu_dir = path.join(source_dir, "libs/uu_session")
local ssh_term_dir = path.join(source_dir, "libs/ssh_terminal")
local host_pty_dir = path.join(source_dir, "libs/host_pty")

-- Always make pure-C99 libvterm available across all platforms (desktop, iOS, tests).
includes(path.join(source_dir, "deps/thirdparty/libvterm"))

-- Desktop (options.lua) and iOS (below) already pin openssl3 3.3.2; standalone host
-- C++ unit-test builds resolve system/xrepo openssl3 for libssh2 without rebuilding desktop deps.
if not build_desktop and not is_plat("iphoneos") then
    add_requires("openssl3")
end
includes(path.join(source_dir, "deps/thirdparty/libssh2"))

target("crossdesk_wire")
    set_kind("static")
    add_packages("nlohmann_json", {public = true})
    add_files(path.join(wire_dir, "src/*.cpp"))
    add_headerfiles(path.join(wire_dir,
        "include/(*.h)"))
    add_includedirs(path.join(wire_dir, "include"), {public = true})
target_end()

target("uu_session")
    set_kind("static")
    set_languages("c++17")
    add_deps("crossdesk_wire")
    add_packages("nlohmann_json", {public = true})
    add_syslinks("z", {public = true})
    add_files(path.join(uu_dir, "src/*.cpp"))
    add_headerfiles(path.join(uu_dir, "include/(uu_session/*.h)"))
    add_includedirs(path.join(uu_dir, "include"), path.join(source_dir, "libs/controller/include"), {public = true})
target_end()

target("crossdesk_ssh_terminal")
    set_kind("static")
    set_languages("c++17")
    add_deps("crossdesk_wire", "crossdesk_vterm", "crossdesk_ssh2")
    add_packages("nlohmann_json", "openssl3", {public = true})
    if is_plat("windows") then
        add_defines("_CRT_SECURE_NO_WARNINGS", "WIN32_LEAN_AND_MEAN", "NOMINMAX")
        add_cxflags("/wd4267", "/wd4244", "/wd4100", "/wd4996")
    else
        add_cxflags("-fPIC")
    end
    add_files(path.join(ssh_term_dir, "src/*.cpp"))
    add_headerfiles(path.join(ssh_term_dir, "include/(ssh_terminal/*.h)"))
    add_includedirs(path.join(ssh_term_dir, "include"), {public = true})
target_end()

target("crossdesk_host_pty")
    set_kind("static")
    set_languages("c++17")
    add_deps("crossdesk_wire", "crossdesk_ssh_terminal")
    if is_plat("linux") then
        add_syslinks("util", {public = true})
    end
    if is_plat("windows") then
        add_defines("_CRT_SECURE_NO_WARNINGS", "WIN32_LEAN_AND_MEAN", "NOMINMAX")
        add_cxflags("/wd4267", "/wd4244", "/wd4100", "/wd4996")
    else
        add_cxflags("-fPIC")
    end
    add_files(path.join(host_pty_dir, "src/*.cpp"))
    add_headerfiles(path.join(host_pty_dir, "include/(host_pty/*.h)"))
    add_includedirs(path.join(host_pty_dir, "include"), {public = true})
target_end()

if os.isdir(path.join(ssh_term_dir, "tests")) then
    target("ssh_terminal_test")
        set_kind("binary")
        set_default(false)
        add_deps("crossdesk_ssh_terminal", "crossdesk_host_pty")
        add_files(path.join(ssh_term_dir, "tests/ssh_terminal_test.cpp"))
    target_end()
end

if os.isdir(path.join(uu_dir, "tests")) then
    target("uu_session_test")
        set_kind("binary")
        set_default(false)
        add_deps("uu_session")
        add_files(path.join(uu_dir, "tests/uu_session_test.cpp"))
    target_end()
end

if os.isdir(path.join(source_dir, "libs/controller/tests")) then
    target("smart_mouse_test")
        set_kind("binary")
        set_default(false)
        add_deps("crossdesk_wire")
        add_includedirs(path.join(source_dir, "libs/controller/include"))
        add_files(path.join(source_dir, "libs/controller/tests/smart_mouse_test.cpp"))
    target_end()
end

-- iOS packages this controller helper alongside the wire and MiniRTC archives.
-- Keep crypto headers out of the Objective-C++ bridge's public include paths.
if is_plat("iphoneos") then
    includes(path.join(source_dir, "deps/submodules/minirtc/thirdparty/openssl"))
    add_requires("openssl3 3.3.2", {system = false, configs = {shared = false}})
    -- MiniRTC patches the TLS socket layout. Both static archives must use its recipe.
    includes(path.join(source_dir, "deps/submodules/minirtc/thirdparty/websocketpp"))
    includes(path.join(source_dir, "libs/controller/mobile_direct.lua"))
    add_requires("asio 1.32.0", "websocketpp 0.8.2", {system = false})
    target("crossdesk_mobile_trust")
        add_mobile_direct_connection(source_dir)
        set_kind("static")
        add_packages("nlohmann_json", "openssl3")
        add_includedirs(path.join(source_dir, "libs/controller/include"), path.join(wire_dir, "include"))
        add_files(path.join(source_dir, "libs/controller/src/mobile_device_trust.cpp"))
        add_files(path.join(source_dir, "libs/controller/src/mobile_game_layout.cpp"))
        add_files(path.join(source_dir, "libs/controller/src/mobile_keyboard_mapping.cpp"))
        add_files(path.join(source_dir, "libs/controller/src/mobile_display_resolution.cpp"))
        add_files(path.join(source_dir, "libs/controller/src/mobile_file_browser.cpp"))
        add_files(path.join(source_dir, "apps/desktop/src/gui/runtime/cursor_image_decode.cpp"), {defines = "CROSSDESK_MOBILE_CURSOR_DECODER"})
    target_end()
end

target("crossdesk_file_browser")
    set_kind("static")
    set_languages("c++20")
    add_deps("crossdesk_wire")
    add_includedirs(path.join(source_dir, "libs/controller/include"), {public = true})
    add_files(path.join(source_dir, "libs/controller/src/file_browser.cpp"))
target_end()

-- CLI source packages omit tests; full checkouts retain these existing targets.
if os.isdir(path.join(wire_dir, "tests")) then
    target("crossdesk_wire_test")
        set_kind("binary")
        set_default(false)
        add_deps("crossdesk_wire")
        add_files(path.join(wire_dir, "tests/wire_test.cpp"))
    target_end()

    target("keyboard_state_wire_test")
        set_kind("binary")
        set_default(false)
        add_deps("crossdesk_wire")
        add_files(path.join(wire_dir,
            "tests/keyboard_state_wire_test.cpp"))
    target_end()
end

if build_desktop then
    includes(path.join(source_dir, "deps/submodules"),
        path.join(source_dir, "deps/thirdparty"))
    setup_targets()
end

if build_cli then
    -- Desktop setup already includes MiniRTC and the shared OpenSSL recipe.
    if not build_desktop then
        add_requireconfs("**.openssl", "**.openssl3",
            {version = "3.3.2", system = false, override = true})
        includes(path.join(source_dir, "deps/thirdparty/openssl"))
        includes(path.join(source_dir, "deps/submodules/minirtc"))
    end
    includes(path.join(source_dir, "apps/cli/xmake.lua"))
end
