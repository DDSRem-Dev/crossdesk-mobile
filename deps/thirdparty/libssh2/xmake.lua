local ssh2_dir = os.scriptdir()

target("crossdesk_ssh2")
    set_kind("static")
    set_languages("c11")
    set_warnings("none")
    add_packages("openssl3", {public = true})
    add_defines("HAVE_CONFIG_H", "LIBSSH2_OPENSSL", "LIBSSH2_LIBRARY")
    if is_plat("windows") then
        add_defines("WIN32_LEAN_AND_MEAN", "_CRT_SECURE_NO_WARNINGS", "_WINSOCK_DEPRECATED_NO_WARNINGS")
        add_cflags("/TC", "/std:c11", "/WX-", {force = true})
        add_syslinks("ws2_32", "crypt32", "bcrypt", {public = true})
    else
        add_defines("_DEFAULT_SOURCE", "_GNU_SOURCE")
        add_cxflags("-fPIC")
    end
    add_includedirs(path.join(ssh2_dir, "include"), {public = true})
    add_includedirs(path.join(ssh2_dir, "src"))
    add_files(
        path.join(ssh2_dir, "src/agent.c"),
        path.join(ssh2_dir, "src/bcrypt_pbkdf.c"),
        path.join(ssh2_dir, "src/blowfish.c"),
        path.join(ssh2_dir, "src/chacha.c"),
        path.join(ssh2_dir, "src/channel.c"),
        path.join(ssh2_dir, "src/cipher-chachapoly.c"),
        path.join(ssh2_dir, "src/comp.c"),
        path.join(ssh2_dir, "src/crypt.c"),
        path.join(ssh2_dir, "src/crypto.c"),
        path.join(ssh2_dir, "src/global.c"),
        path.join(ssh2_dir, "src/hostkey.c"),
        path.join(ssh2_dir, "src/keepalive.c"),
        path.join(ssh2_dir, "src/kex.c"),
        path.join(ssh2_dir, "src/knownhost.c"),
        path.join(ssh2_dir, "src/mac.c"),
        path.join(ssh2_dir, "src/misc.c"),
        path.join(ssh2_dir, "src/openssl.c"),
        path.join(ssh2_dir, "src/packet.c"),
        path.join(ssh2_dir, "src/pem.c"),
        path.join(ssh2_dir, "src/poly1305.c"),
        path.join(ssh2_dir, "src/publickey.c"),
        path.join(ssh2_dir, "src/scp.c"),
        path.join(ssh2_dir, "src/session.c"),
        path.join(ssh2_dir, "src/sftp.c"),
        path.join(ssh2_dir, "src/transport.c"),
        path.join(ssh2_dir, "src/userauth.c"),
        path.join(ssh2_dir, "src/userauth_kbd_packet.c"),
        path.join(ssh2_dir, "src/version.c")
    )
    if is_plat("windows") then
        add_files(path.join(ssh2_dir, "src/agent_win.c"))
    end
target_end()
