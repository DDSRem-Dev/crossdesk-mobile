local vterm_dir = os.scriptdir()

target("crossdesk_vterm")
    set_kind("static")
    set_languages("c11")
    set_warnings("none")
    if is_plat("windows") then
        add_defines("_CRT_SECURE_NO_WARNINGS")
        add_cflags("/TC", "/std:c11", "/WX-", {force = true})
    else
        add_defines("_DEFAULT_SOURCE")
        add_cxflags("-fPIC")
    end
    add_includedirs(path.join(vterm_dir, "include"), {public = true})
    add_includedirs(path.join(vterm_dir, "src"))
    add_files(
        path.join(vterm_dir, "src/encoding.c"),
        path.join(vterm_dir, "src/keyboard.c"),
        path.join(vterm_dir, "src/mouse.c"),
        path.join(vterm_dir, "src/parser.c"),
        path.join(vterm_dir, "src/pen.c"),
        path.join(vterm_dir, "src/screen.c"),
        path.join(vterm_dir, "src/state.c"),
        path.join(vterm_dir, "src/unicode.c"),
        path.join(vterm_dir, "src/vterm.c")
    )
target_end()
