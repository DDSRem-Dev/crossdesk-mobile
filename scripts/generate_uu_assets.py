#!/usr/bin/env python3
"""Generate clean geometric VectorDrawables (Android) and SVG Vector Imagesets (iOS) for UU Session UI."""

import json
from pathlib import Path

REPO = Path("/Users/rem/Documents/Git/crossdesk-mobile")
ANDROID_DRAWABLE_DIR = REPO / "apps/android/app/src/main/res/drawable"
IOS_ASSETS_DIR = REPO / "apps/ios/CrossDeskMobile/Assets.xcassets/UuIcons"

# 24x24 clean geometric stroke/fill vector paths (original geometric authoring, zero NetEase assets)
# Each entry is a list of (pathData, is_filled) tuples on a 24x24 viewport.
ICONS = {
    "uu_ic_operations": [
        ("M4 7H20M4 17H20", False),
        ("M9 7A2 2 0 1 1 5 7A2 2 0 1 1 9 7Z", False),
        ("M19 17A2 2 0 1 1 15 17A2 2 0 1 1 19 17Z", False),
    ],
    "uu_ic_keyboard": [
        ("M3 6H21A1.5 1.5 0 0 1 22.5 7.5V16.5A1.5 1.5 0 0 1 21 18H3A1.5 1.5 0 0 1 1.5 16.5V7.5A1.5 1.5 0 0 1 3 6Z", False),
        ("M5.5 10H6.5M9.5 10H10.5M13.5 10H14.5M17.5 10H18.5M5.5 13H6.5M17.5 13H18.5M8 15H16", False),
    ],
    "uu_ic_show_desktop": [
        ("M3 4.5H21A1.5 1.5 0 0 1 22.5 6V16A1.5 1.5 0 0 1 21 17.5H3A1.5 1.5 0 0 1 1.5 16V6A1.5 1.5 0 0 1 3 4.5Z", False),
        ("M8 20H16M12 17.5V20M5 14H19", False),
    ],
    "uu_ic_show_windows": [
        ("M3.5 4.5H10.5V10.5H3.5ZM13.5 4.5H20.5V10.5H13.5ZM3.5 13.5H10.5V19.5H3.5ZM13.5 13.5H20.5V19.5H13.5Z", False),
    ],
    "uu_ic_exit": [
        ("M10 4H5A1.5 1.5 0 0 0 3.5 5.5V18.5A1.5 1.5 0 0 0 5 20H10", False),
        ("M14 16L19 12L14 8M9 12H19", False),
    ],
    "uu_ic_rotate": [
        ("M6 4H14A2 2 0 0 1 16 6V18A2 2 0 0 1 14 20H6A2 2 0 0 1 4 18V6A2 2 0 0 1 6 4Z", False),
        ("M19 8A5 5 0 0 1 19 16M19 16L17 14.5M19 16L21 14.5", False),
    ],
    "uu_ic_audio_on": [
        ("M4 9.5H7.5L12.5 5.5V18.5L7.5 14.5H4Z", False),
        ("M16 9A4.5 4.5 0 0 1 16 15M18.5 6.5A8 8 0 0 1 18.5 17.5", False),
    ],
    "uu_ic_audio_off": [
        ("M4 9.5H7.5L12.5 5.5V18.5L7.5 14.5H4Z", False),
        ("M16 9.5L21 14.5M21 9.5L16 14.5", False),
    ],
    "uu_ic_view_only": [
        ("M2 12C4.5 7 8 5 12 5C16 5 19.5 7 22 12C19.5 17 16 19 12 19C8 19 4.5 17 2 12Z", False),
        ("M15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12Z", False),
    ],
    "uu_ic_pip": [
        ("M3 5H21V19H3Z", False),
        ("M12 11H19V17H12Z", True),
    ],
    "uu_ic_touch_mode": [
        ("M12 11V5.5A1.5 1.5 0 0 0 9 5.5V13L6.8 11.4A1.4 1.4 0 0 0 4.8 13.4L8.8 18.5C9.5 19.4 10.6 20 11.8 20H16.5A2.5 2.5 0 0 0 19 17.5V12.5A1.5 1.5 0 0 0 16 12.5", False),
        ("M12 11.5A1.5 1.5 0 0 1 15 11.5V13", False),
    ],
    "uu_ic_pointer_mode": [
        ("M6 3L18 12.5L12.2 13.5L15 19.5L12.5 20.7L9.7 14.7L6 18.5Z", False),
    ],
    "uu_ic_virtual_mouse": [
        ("M7 8A5 5 0 0 1 17 8V16A5 5 0 0 1 7 16Z", False),
        ("M12 3V10M7 10H17", False),
    ],
    "uu_ic_keymapping": [
        ("M6 8H18A4 4 0 0 1 21.5 13.8L19.8 17.8A2.2 2.2 0 0 1 16 18.2L14.2 16H9.8L8 18.2A2.2 2.2 0 0 1 4.2 17.8L2.5 13.8A4 4 0 0 1 6 8Z", False),
        ("M7.5 10.5V13.5M6 12H9M15.5 11H16.5M17.5 13H18.5", False),
    ],
    "uu_ic_display": [
        ("M3 4.5H21V15.5H3ZM9 19.5H15M12 15.5V19.5", False),
    ],
    "uu_ic_safety": [
        ("M12 3L19.5 6V11.5C19.5 16.2 16.3 19.8 12 21C7.7 19.8 4.5 16.2 4.5 11.5V6Z", False),
        ("M9.5 12L11.2 13.8L15 10", False),
    ],
    "uu_ic_peripherals": [
        ("M7 7V4M17 7V4M5 7H19V13A7 7 0 0 1 5 13ZM12 20V22", False),
    ],
    "uu_ic_more": [
        ("M6 12A1.6 1.6 0 1 1 2.8 12A1.6 1.6 0 1 1 6 12Z", True),
        ("M13.6 12A1.6 1.6 0 1 1 10.4 12A1.6 1.6 0 1 1 13.6 12Z", True),
        ("M21.2 12A1.6 1.6 0 1 1 18 12A1.6 1.6 0 1 1 21.2 12Z", True),
    ],
    "uu_ic_system_ops": [
        ("M12 3V11M7 5.8A8 8 0 1 0 17 5.8", False),
    ],
    "uu_ic_file_transfer": [
        ("M3.5 6.5H9.5L11.5 8.5H20.5V18.5H3.5Z", False),
        ("M9 14H15M13 12L15 14L13 16", False),
    ],
    "uu_ic_network": [
        ("M5 18V14M9.5 18V11M14 18V8M18.5 18V5", False),
    ],
    "uu_ic_guide": [
        ("M12 21A9 9 0 1 1 12 3A9 9 0 1 1 12 21Z", False),
        ("M9.8 9.2A2.4 2.4 0 1 1 13.2 11.5C12.4 12 12 12.6 12 13.6M12 16.8V17.1", False),
    ],
    "uu_ic_lock": [
        ("M6 11H18V20H6ZM8.5 11V7.5A3.5 3.5 0 0 1 15.5 7.5V11", False),
    ],
    "uu_ic_clipboard": [
        ("M8.5 4.5H15.5V6.5H8.5ZM6 5.5H8.5M15.5 5.5H18V20H6V5.5", False),
        ("M9 11H15M9 15H13", False),
    ],
    "uu_ic_mic_on": [
        ("M9 6A3 3 0 0 1 15 6V11A3 3 0 0 1 9 11Z", False),
        ("M6 11A6 6 0 0 0 18 11M12 17V20.5M9 20.5H15", False),
    ],
    "uu_ic_mic_off": [
        ("M9 6A3 3 0 0 1 15 6V11A3 3 0 0 1 9 11Z", False),
        ("M6 11A6 6 0 0 0 18 11M12 17V20.5M4 4L20 20", False),
    ],
    "uu_ic_add_slot": [
        ("M12 5V19M5 12H19", False),
    ],
    "uu_ic_del_slot": [
        ("M5 12H19", False),
    ],
    "uu_ic_replace_key": [
        ("M5 8H18L15 5M19 16H6L9 19", False),
    ],
    "uu_ic_remove_key": [
        ("M5 7H19M9 7V5H15V7M7 7L8 19H16L17 7", False),
    ],
    "uu_ic_wheel_folder": [
        ("M12 21A9 9 0 1 1 12 3A9 9 0 1 1 12 21Z", False),
        ("M12 15A3 3 0 1 1 12 9A3 3 0 1 1 12 15Z", False),
        ("M12 3V9M12 15V21M3 12H9M15 12H21", False),
    ],
    "uu_ic_table_folder": [
        ("M4 5H20V19H4ZM12 5V19M4 10H20M4 14.5H20", False),
    ],
    "uu_ic_macro": [
        ("M13 3L5.5 13.5H12L11 21L18.5 10.5H12Z", False),
    ],
    "uu_ic_joystick": [
        ("M12 21A9 9 0 1 1 12 3A9 9 0 1 1 12 21Z", False),
        ("M12 6.5L10.5 8.5H13.5ZM12 17.5L10.5 15.5H13.5ZM6.5 12L8.5 10.5V13.5ZM17.5 12L15.5 10.5V13.5Z", True),
    ],
    "uu_ic_close": [
        ("M6 6L18 18M18 6L6 18", False),
    ],
    "uu_ic_back": [
        ("M15 5L8 12L15 19", False),
    ],
    "uu_ic_edit": [
        ("M4 20H8L18.5 9.5L14.5 5.5L4 16V20ZM13 7L17 11", False),
    ],
    "uu_ic_check": [
        ("M5 12.5L10 17.5L19 7.5", False),
    ],
    "uu_ic_nav_operate": [
        ("M4 7H20M4 17H20", False),
        ("M9 7A2 2 0 1 1 5 7A2 2 0 1 1 9 7Z", False),
        ("M19 17A2 2 0 1 1 15 17A2 2 0 1 1 19 17Z", False),
    ],
    "uu_ic_nav_keyboard": [
        ("M3 6H21A1.5 1.5 0 0 1 22.5 7.5V16.5A1.5 1.5 0 0 1 21 18H3A1.5 1.5 0 0 1 1.5 16.5V7.5A1.5 1.5 0 0 1 3 6Z", False),
        ("M5.5 10H6.5M9.5 10H10.5M13.5 10H14.5M17.5 10H18.5M5.5 13H6.5M17.5 13H18.5M8 15H16", False),
    ],
    "uu_ic_nav_desktop": [
        ("M3 4.5H21A1.5 1.5 0 0 1 22.5 6V16A1.5 1.5 0 0 1 21 17.5H3A1.5 1.5 0 0 1 1.5 16V6A1.5 1.5 0 0 1 3 4.5Z", False),
        ("M8 20H16M12 17.5V20M5 14H19", False),
    ],
    "uu_ic_nav_windows": [
        ("M3.5 4.5H10.5V10.5H3.5ZM13.5 4.5H20.5V10.5H13.5ZM3.5 13.5H10.5V19.5H3.5ZM13.5 13.5H20.5V19.5H13.5Z", False),
    ],
    "uu_ic_chevron_down": [
        ("M6 9L12 15L18 9", False),
    ],
    "uu_ic_chevron_right": [
        ("M9 6L15 12L9 18", False),
    ],
    "uu_ic_security": [
        ("M12 3L19.5 6V11.5C19.5 16.2 16.3 19.8 12 21C7.7 19.8 4.5 16.2 4.5 11.5V6Z", False),
        ("M9.5 12L11.2 13.8L15 10", False),
    ],
    "uu_ic_peripheral": [
        ("M7 7V4M17 7V4M5 7H19V13A7 7 0 0 1 5 13ZM12 20V22", False),
    ],
    "uu_ic_settings": [
        ("M12 15.2A3.2 3.2 0 1 1 12 8.8A3.2 3.2 0 1 1 12 15.2Z", False),
        ("M12 3.5V5.5M12 18.5V20.5M3.5 12H5.5M18.5 12H20.5M5.8 5.8L7.3 7.3M16.7 16.7L18.2 18.2M18.2 5.8L16.7 7.3M7.3 16.7L5.8 18.2", False),
    ],
    "uu_ic_floating_ball": [
        ("M12 20A8 8 0 1 1 12 4A8 8 0 1 1 12 20Z", False),
        ("M12 15.5A3.5 3.5 0 1 1 12 8.5A3.5 3.5 0 1 1 12 15.5Z", True),
    ],
    "uu_ic_photo": [
        ("M3.5 5.5H20.5V18.5H3.5Z", False),
        ("M8.5 10.5A1.5 1.5 0 1 1 8.5 7.5A1.5 1.5 0 1 1 8.5 10.5Z", True),
        ("M4 17L9.5 12L13.5 15.5L16.5 13L20 17", False),
    ],
    "uu_ic_folder": [
        ("M3.5 6.5H9.5L11.5 8.5H20.5V18.5H3.5Z", False),
    ],
    "uu_ic_download": [
        ("M12 4.5V14.5M8 11L12 15L16 11", False),
        ("M4.5 16.5V19.5H19.5V16.5", False),
    ],
}


def write_android_vector(name: str, layers: list[tuple[str, bool]]) -> None:
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        '    android:width="24dp"',
        '    android:height="24dp"',
        '    android:viewportWidth="24"',
        '    android:viewportHeight="24">',
    ]
    for path_data, filled in layers:
        if filled:
            lines.append(
                f'    <path android:fillColor="#FFFFFFFF" android:pathData="{path_data}" />'
            )
        else:
            lines.append(
                f'    <path android:fillColor="#00000000" android:strokeColor="#FFFFFFFF"'
                f' android:strokeWidth="1.8" android:strokeLineCap="round"'
                f' android:strokeLineJoin="round" android:pathData="{path_data}" />'
            )
    lines.append("</vector>\n")
    (ANDROID_DRAWABLE_DIR / f"{name}.xml").write_text("\n".join(lines), encoding="utf-8")


def write_ios_svg_imageset(name: str, layers: list[tuple[str, bool]]) -> None:
    imageset = IOS_ASSETS_DIR / f"{name}.imageset"
    imageset.mkdir(parents=True, exist_ok=True)
    svg_lines = [
        '<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24">',
    ]
    for path_data, filled in layers:
        if filled:
            svg_lines.append(f'  <path d="{path_data}" fill="#000000" />')
        else:
            svg_lines.append(
                f'  <path d="{path_data}" fill="none" stroke="#000000" stroke-width="1.8"'
                ' stroke-linecap="round" stroke-linejoin="round" />'
            )
    svg_lines.append("</svg>\n")
    svg_name = f"{name}.svg"
    (imageset / svg_name).write_text("\n".join(svg_lines), encoding="utf-8")
    contents = {
        "images": [{"filename": svg_name, "idiom": "universal"}],
        "info": {"author": "xcode", "version": 1},
        "properties": {
            "preserves-vector-representation": True,
            "template-rendering-intent": "template",
        },
    }
    (imageset / "Contents.json").write_text(
        json.dumps(contents, indent=2) + "\n", encoding="utf-8"
    )


def main() -> None:
    ANDROID_DRAWABLE_DIR.mkdir(parents=True, exist_ok=True)
    IOS_ASSETS_DIR.mkdir(parents=True, exist_ok=True)
    (IOS_ASSETS_DIR / "Contents.json").write_text(
        json.dumps(
            {
                "info": {"author": "xcode", "version": 1},
                "properties": {"provides-namespace": False},
            },
            indent=2,
        )
        + "\n",
        encoding="utf-8",
    )
    for name, layers in sorted(ICONS.items()):
        write_android_vector(name, layers)
        write_ios_svg_imageset(name, layers)
    print(f"Generated {len(ICONS)} Android VectorDrawables and {len(ICONS)} iOS SVG Vector Imagesets.")


if __name__ == "__main__":
    main()
