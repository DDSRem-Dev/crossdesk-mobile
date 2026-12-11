#!/usr/bin/env python3
"""
Generate libs/uu_session/src/uu_vk_presets_data.cpp from the official UU keymap dataset.
Normalizes all pure keyboard+mouse plans (clean integer IDs, folder owner_id remapping,
category tags, search tokens, compact lossless JSON) and zlib-compresses them in blocks
of 16 plans so any individual plan loads in <0.2ms with minimal RAM and binary footprint.
"""

import json
import os
import sys
import zlib

DEFAULT_SOURCE = "/Users/rem/Documents/Git/uu_163_apk_research/analysis/official-keymaps"
OUT_CPP = "/Users/rem/Documents/Git/crossdesk-mobile/libs/uu_session/src/uu_vk_presets_data.cpp"
BLOCK_SIZE = 16

DEFAULT_PC_PLAN = {
    "plan_id": "default_pc",
    "config_info": {
        "name": "默认键鼠方案",
        "source": "builtin",
        "plan_type": "keyboard",
        "category": "通用",
    },
    "virtual_keys": [
        {"id": 1, "type": "direction_swipehold", "label": "W+A+S+D", "display_name": "WASD", "description": "",
         "icon": {"visibility": True, "radius": 70, "position": {"layout": "global", "rel_x": 20.42, "rel_y": 72.33}}},
        {"id": 2, "type": "single_key", "label": "MOUSE_PRIMARY", "display_name": "左键", "description": "",
         "icon": {"visibility": True, "radius": 18, "position": {"layout": "global", "rel_x": 77.61, "rel_y": 75.42}},
         "extra": {"press_can_be_dragged": True}},
        {"id": 3, "type": "single_key", "label": "MOUSE_SECONDARY", "display_name": "右键", "description": "",
         "icon": {"visibility": True, "radius": 18, "position": {"layout": "global", "rel_x": 82.95, "rel_y": 75.25}},
         "extra": {"press_can_be_dragged": True}},
        {"id": 4, "type": "single_key", "label": "ALT_LEFT", "display_name": "Alt", "description": "",
         "icon": {"visibility": True, "radius": 18, "position": {"layout": "global", "rel_x": 32.0, "rel_y": 90.0}}},
        {"id": 5, "type": "single_key", "label": "CTRL_LEFT", "display_name": "Ctrl", "description": "",
         "icon": {"visibility": True, "radius": 18, "position": {"layout": "global", "rel_x": 38.0, "rel_y": 90.0}}},
        {"id": 6, "type": "single_key", "label": "1", "display_name": "1", "description": "",
         "icon": {"visibility": True, "radius": 18, "position": {"layout": "global", "rel_x": 88.3, "rel_y": 28.25}}},
        {"id": 7, "type": "single_key", "label": "2", "display_name": "2", "description": "",
         "icon": {"visibility": True, "radius": 18, "position": {"layout": "global", "rel_x": 88.3, "rel_y": 38.25}}},
        {"id": 8, "type": "single_key", "label": "3", "display_name": "3", "description": "",
         "icon": {"visibility": True, "radius": 18, "position": {"layout": "global", "rel_x": 88.3, "rel_y": 48.25}}},
        {"id": 9, "type": "single_key", "label": "4", "display_name": "4", "description": "",
         "icon": {"visibility": True, "radius": 18, "position": {"layout": "global", "rel_x": 88.3, "rel_y": 58.25}}},
        {"id": 10, "type": "single_key", "label": "ESCAPE", "display_name": "Esc", "description": "",
         "icon": {"visibility": True, "radius": 22, "position": {"layout": "global", "rel_x": 11.48, "rel_y": 5.76}}},
        {"id": 11, "type": "directional_mouse_scroll", "label": "mouse_scroll_all", "display_name": "", "description": "",
         "icon": {"visibility": True, "radius": 18, "position": {"layout": "global", "rel_x": 11.0, "rel_y": 45.0}},
         "extra": {"sensitivity": 50}},
        {"id": 12, "type": "single_key", "label": "SPACE", "display_name": "Space", "description": "",
         "icon": {"visibility": True, "radius": 22, "position": {"layout": "global", "rel_x": 78.68, "rel_y": 88.65}}},
        {"id": 13, "type": "single_key", "label": "ENTER", "display_name": "Enter", "description": "",
         "icon": {"visibility": True, "radius": 22, "position": {"layout": "global", "rel_x": 85.83, "rel_y": 88.77}}},
    ],
}

SINGLE_JOYSTICK_PLAN = {
    "plan_id": "single_joystick",
    "config_info": {
        "name": "单摇杆",
        "source": "builtin",
        "plan_type": "keyboard",
        "category": "通用",
    },
    "virtual_keys": [
        {"id": 1, "type": "direction_swipehold", "label": "W+A+S+D", "display_name": "WASD", "description": "",
         "icon": {"visibility": True, "radius": 72, "position": {"layout": "global", "rel_x": 17.5, "rel_y": 72.0}}},
    ],
}

CATEGORY_RULES = [
    ("办公效率", [
        "办公", "mac办公", "cad", "office", "wps", "剪映", "code", "excel", "word", "ppt", "ps", "编程",
    ]),
    ("通用", [
        "通用方案", "通用按键", "单摇杆", "默认键鼠",
    ]),
    ("开放二次元", [
        "原神", "鸣潮", "崩坏", "星穹铁道", "绝区零", "无限暖暖", "明日方舟", "终末地", "战双",
        "尘白禁区", "幻塔", "碧蓝幻想", "蓝色星原", "洛克王国", "二重螺旋", "归龙潮", "仙剑",
        "女神异闻录", "空之轨迹", "歧路旅人", "星塔旅人", "剑与远征", "无尽梦回", "星痕共鸣",
        "代号：界", "nikke", "limbus", "伊莫", "数码宝贝", "星布谷地", "星绘友晴天", "风启之旅",
        "光与影", "33号远征队", "艾恩葛朗特", "因缘精灵", "遗忘之海", "拾光旅人", "异环",
    ]),
    ("射击战术", [
        "三角洲", "cs2", "无畏契约", "apex", "守望先锋", "pubg", "绝地求生", "塔科夫", "暗区突围",
        "彩虹六号", "战地", "使命召唤", "绝地潜兵", "命运2", "穿越火线", "漫威争锋", "远光84",
        "无主之地", "生化危机", "求生之路", "泰坦陨落", "堡垒之夜", "doom", "毁灭战士", "荒野大镖客",
        "gta", "赛博朋克", "合金装备", "战争机器", "杀手：", "消逝的光芒", "看门狗", "荒野行动",
        "和平精英", "界外狂潮", "终极角逐", "逃离鸭科夫", "命运扳机", "失落星船", "马拉松",
        "pragmata", "007", "第一后裔", "星际战甲", "arc raiders", "pioner", "深岩银河",
        "天外世界", "原子陨落", "toxic commando", "sand:", "road to vostok", "死锁", "deadlock",
        "解限机", "无主星渊", "矩阵",
    ]),
    ("动作魂系", [
        "黑神话", "悟空", "怪物猎人", "艾尔登法环", "只狼", "影之刃", "剑星", "永劫无间",
        "燕云十六声", "三国无双", "仁王", "明末", "鬼武者", "忍者龙剑传", "空洞骑士", "刺客信条",
        "浪人崛起", "噬血代码", "失落之魂", "如龙", "人中之龙", "狂战士卡赞", "ai limit",
        "无限机兵", "洛奇英雄传", "chivalry", "恶魔城", "鬼泣", "卧龙", "死亡搁浅", "最后生还者",
        "死亡岛", "死神魂魄", "精灵与萤火意志", "我独自升级", "龙之剑", "红色沙漠", "hell is us",
        "秘影曼德拉", "雾影猎人", "灰雨钢锋", "失落城堡", "tears of metal", "fatekeep",
        "头号追击", "权力的游戏", "猛鬼追魂", "吸血鬼", "救世立方", "梦之形",
    ]),
    ("MMO网游", [
        "魔兽世界", "最终幻想14", "剑网三", "剑网3", "逆水寒", "诛仙", "天涯明月刀", "地下城与勇士",
        "dnf", "暗黑破坏神", "流放之路", "命运方舟", "激战2", "剑灵", "永恒之塔", "天下",
        "天谕", "黑色沙漠", "梦幻西游", "大话西游", "冒险岛", "天龙八部", "热血江湖", "仙境传说",
        "奇迹mu", "问道", "倩女幽魂", "龙之谷", "彩虹岛", "qq三国", "射雕", "剑侠情缘",
        "尤弥尔", "上古世纪", "最后纪元", "火炬之光", "王者荣耀世界", "英勇之地", "赤壁",
        "创世灰烬", "昆法尔", "万龙觉醒", "沙丘", "圣灵重塑",
    ]),
    ("MOBA策略", [
        "英雄联盟", "云顶之弈", "魔兽争霸", "星际争霸", "文明", "群星", "stellaris", "钢铁雄心",
        "欧陆风云", "博德之门", "杀戮尖塔", "暗黑地牢", "影之诗", "雀魂", "三国杀", "三国志",
        "背包乱斗", "鬼谷八荒", "太吾绘卷", "觅长生", "逆转裁判", "命运石之门", "苏丹的游戏",
        "战锤40k", "英雄无敌", "纪元", "断箭", "bloons", "地球不屈", "万民长歌", "索拉斯塔",
        "吾今有世家", "nova roma", "超英派遣", "opus",
    ]),
    ("竞速模拟", [
        "极限竞速", "地平线", "极品飞车", "qq飞车", "巅峰极速", "欧洲卡车", "索尼克赛车",
        "carx", "车祸模拟器", "战争雷霆", "坦克世界", "战舰世界", "nba", "实况足球", "钓鱼",
        "冰与火之舞", "roadcraft",
    ]),
    ("联机休闲", [
        "双影奇境", "双人成行", "人类一败涂地", "猛兽派对", "鹅鸭杀", "蛋仔派对", "胡闹厨房",
        "小小梦魇", "光·遇", "第五人格", "恶魔轮盘", "完蛋", "你画我猜", "garry", "午夜谋杀",
        "星引擎", "波比", "奇异人生", "底特律", "pokemmo", "among us", "乐高", "蝙蝠侠",
        "家有恶邻", "超自然行动组", "千禧梦", "零红蝶", "午夜行者", "寻找伪人", "地精捣蛋团",
        "浣熊推币机", "ratatan", "let's patiti", "big walk", "神探杰克鼠", "种呱得呱", "酒鬼女神",
        "午夜轮班", "失落双子", "乐浮岛", "隔离区",
    ]),
    ("生存沙盒", [
        "我的世界", "幻兽帕鲁", "泰拉瑞亚", "饥荒", "森林之子", "方舟", "rust", "七日杀",
        "无人深空", "潜水员戴夫", "星露谷", "灵魂面甲", "潜渊症", "模拟人生", "inzoi",
        "上古卷轴", "霍格沃茨", "霍格沃兹", "深海迷航", "守墓人", "石油大亨", "scum", "人渣",
        "明日之后", "动物园之星", "双点", "以撒", "土豆兄弟", "雨中冒险", "天国：拯救",
        "schedule i", "星际裂变", "检疫区", "地狱超市", "幻想生活", "星砂岛", "hytale",
        "spacecraft", "失控进化", "深空当铺", "avowed", "宣誓", "孤山独影", "警区",
        "地下城追踪者", "megabonk", "遥遥西土", "灰烬之国", "渊舟蚀影", "球比伦",
        "轮回保险", "懊悔谷", "异变金属", "作弊猎豹", "rob run", "meccha",
    ]),
]

SEARCH_ALIASES = {
    "魔兽世界": "wow warcraft",
    "英雄联盟": "lol league",
    "云顶之弈": "tft",
    "反恐精英": "cs2 csgo",
    "CS2": "csgo counter strike",
    "无畏契约": "valorant val",
    "绝地求生": "pubg chiji 吃鸡",
    "三角洲": "delta force sjz",
    "黑神话": "wukong bmw heishenhua",
    "怪物猎人": "mhw mhr monster hunter 怪猎",
    "艾尔登法环": "elden ring 环",
    "只狼": "sekiro",
    "原神": "genshin ys",
    "鸣潮": "wuthering waves ww mc",
    "星穹铁道": "hsr star rail 崩铁",
    "绝区零": "zzz",
    "明日方舟": "arknights 舟 终末地",
    "我的世界": "minecraft mc",
    "幻兽帕鲁": "palworld",
    "最终幻想14": "ff14 ffxiv",
    "剑网": "jx3",
    "逆水寒": "nsh",
    "永劫无间": "naraka yjwj",
    "燕云十六声": "yanyun",
    "地下城与勇士": "dnf",
    "暗黑破坏神": "diablo d2 d3 d4",
    "流放之路": "poe",
    "博德之门": "bg3 baldur",
    "文明": "civ civilization",
    "饥荒": "dst dont starve",
    "泰拉瑞亚": "terraria",
    "星露谷": "stardew",
    "双人成行": "it takes two",
    "双影奇境": "split fiction",
    "办公-code": "vscode ide coding",
    "办公-office": "word excel ppt wps",
    "办公-剪映": "jianying capcut video",
    "办公-CAD": "autocad",
    "Mac办公": "macos mac",
    "逃离塔科夫": "eft tarkov",
    "使命召唤": "cod",
    "战地": "bf battlefield",
    "彩虹六号": "r6 siege",
    "守望先锋": "ow overwatch",
    "GTA5": "gta grand theft auto",
    "荒野大镖客": "rdr2",
    "极限竞速": "forza fh5",
    "极品飞车": "nfs",
    "欧洲卡车": "ets2",
    "空洞骑士": "hollow knight silksong",
    "无限暖暖": "nikki",
    "影之刃": "phantom blade",
}


def classify_category(name: str) -> str:
    low = name.lower()
    for cat, kws in CATEGORY_RULES:
        for kw in kws:
            if kw in low:
                return cat
    return "动作魂系" if ("动作" in name or "战" in name) else "生存沙盒"


def build_search_tags(name: str, internal_name: str, category: str) -> str:
    parts = [category]
    if internal_name and internal_name != name:
        parts.append(internal_name)
    for k, v in SEARCH_ALIASES.items():
        if k.lower() in name.lower():
            parts.append(v)
    return " ".join(parts)


def normalize_plan(plan_id: str, display_name: str, raw_doc: dict, category: str) -> tuple[dict, bool]:
    doc = {}
    doc["plan_id"] = plan_id

    raw_ci = raw_doc.get("config_info") if isinstance(raw_doc.get("config_info"), dict) else {}
    ci = {
        "name": display_name,
        "source": "builtin",
        "plan_type": "keyboard",
        "category": category,
    }
    if "viewport_x_sens" in raw_ci and raw_ci["viewport_x_sens"] not in (None, 1, 1.0):
        ci["viewport_x_sens"] = raw_ci["viewport_x_sens"]
    if "viewport_y_sens" in raw_ci and raw_ci["viewport_y_sens"] not in (None, 1, 1.0):
        ci["viewport_y_sens"] = raw_ci["viewport_y_sens"]
    doc["config_info"] = ci

    has_3d = False
    raw_gvc = raw_doc.get("game_view_control")
    if isinstance(raw_gvc, dict):
        doc["game_view_control"] = raw_gvc
        has_3d = bool(raw_gvc.get("is_open", False))

    raw_vks = raw_doc.get("virtual_keys") if isinstance(raw_doc.get("virtual_keys"), list) else []

    # Pass 1: filter unsupported side mouse single_keys & assign clean integer IDs 1..N
    kept = []
    orig_to_new_id = {}
    next_id = 1
    for w in raw_vks:
        if not isinstance(w, dict):
            continue
        wt = str(w.get("type") or "single_key")
        lb = str(w.get("label") or "")
        if wt == "single_key" and lb in ("MOUSE_BACK", "MOUSE_FORWARD"):
            continue
        new_id = next_id
        next_id += 1
        if "id" in w and w["id"] is not None:
            orig_to_new_id[str(w["id"])] = new_id
        kept.append((new_id, w))

    # Pass 2: build compact lossless widget objects with remapped collection_info.owner_id
    out_vks = []
    for new_id, w in kept:
        wt = str(w.get("type") or "single_key")
        lb = str(w.get("label") or "")
        if wt == "direction_swipehold" and not lb:
            lb = "W+A+S+D"
        if lb == "DELETE":
            lb = "FORWARD_DEL"

        nw = {
            "id": new_id,
            "type": wt,
            "label": lb,
            "display_name": str(w.get("display_name") or ""),
            "description": str(w.get("description") or ""),
        }

        raw_icon = w.get("icon") if isinstance(w.get("icon"), dict) else {}
        raw_pos = raw_icon.get("position") if isinstance(raw_icon.get("position"), dict) else {}
        icon_obj = {
            "visibility": bool(raw_icon.get("visibility", True)),
            "radius": round(float(raw_icon.get("radius", 18.0)), 2),
            "position": {
                "layout": "global",
                "rel_x": round(float(raw_pos.get("rel_x", 50.0)), 3),
                "rel_y": round(float(raw_pos.get("rel_y", 50.0)), 3),
            },
        }
        if "rate" in raw_icon and raw_icon["rate"] not in (None, 5):
            icon_obj["rate"] = int(raw_icon["rate"])
        if "alpha" in raw_icon and raw_icon["alpha"] is not None:
            icon_obj["alpha"] = int(raw_icon["alpha"])
        nw["icon"] = icon_obj

        raw_ex = w.get("extra") if isinstance(w.get("extra"), dict) else {}
        ex = {}
        if raw_ex.get("press_can_be_dragged"):
            ex["press_can_be_dragged"] = True
        if raw_ex.get("press_and_lock"):
            ex["press_and_lock"] = True
        if raw_ex.get("auto_hide"):
            ex["auto_hide"] = True
        if "movable_x_sens" in raw_ex and raw_ex["movable_x_sens"] not in (None, 1, 1.0):
            ex["movable_x_sens"] = round(float(raw_ex["movable_x_sens"]), 3)
        if "movable_y_sens" in raw_ex and raw_ex["movable_y_sens"] not in (None, 1, 1.0):
            ex["movable_y_sens"] = round(float(raw_ex["movable_y_sens"]), 3)
        if "zoom_factor" in raw_ex and raw_ex["zoom_factor"] not in (None, 1.5):
            ex["zoom_factor"] = round(float(raw_ex["zoom_factor"]), 3)
        if "deadzone_percent" in raw_ex and raw_ex["deadzone_percent"] not in (None, 0, 0.0):
            ex["deadzone_percent"] = round(float(raw_ex["deadzone_percent"]), 3)
        if "bind_quadrant" in raw_ex and raw_ex["bind_quadrant"] not in (None, 0):
            ex["bind_quadrant"] = int(raw_ex["bind_quadrant"])
        if "sensitivity" in raw_ex and raw_ex["sensitivity"] not in (None, 50):
            ex["sensitivity"] = int(raw_ex["sensitivity"])
        if raw_ex.get("direction"):
            ex["direction"] = str(raw_ex["direction"])
        if "round_part" in raw_ex and raw_ex["round_part"] is not None:
            ex["round_part"] = int(raw_ex["round_part"])
        if ex:
            nw["extra"] = ex

        raw_col = w.get("collection_info")
        if isinstance(raw_col, dict) and raw_col.get("owner_id") is not None:
            mapped_owner = orig_to_new_id.get(str(raw_col["owner_id"]))
            if mapped_owner is not None:
                nw["collection_info"] = {
                    "owner_id": mapped_owner,
                    "index": int(raw_col.get("index", 0)),
                }

        raw_macro = w.get("macro_sequence")
        if isinstance(raw_macro, list) and raw_macro:
            nw["macro_sequence"] = raw_macro

        out_vks.append(nw)

    doc["virtual_keys"] = out_vks
    return doc, has_3d


def c_escape(s: str) -> str:
    b = s.encode("utf-8")
    out = ['"']
    for byte in b:
        if byte == 0x22:
            out.append('\\"')
        elif byte == 0x5C:
            out.append("\\\\")
        elif 0x20 <= byte < 0x7F:
            out.append(chr(byte))
        else:
            out.append(f"\\{byte:03o}")
    out.append('"')
    return "".join(out)


def main():
    src_dir = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_SOURCE
    manifest_path = os.path.join(src_dir, "manifest.json")
    manifest = json.load(open(manifest_path, encoding="utf-8-sig"))

    all_entries = []  # list of (meta_dict, json_str)

    # 1. Built-in baseline presets
    for base_plan, tags in [
        (DEFAULT_PC_PLAN, "通用 default pc wasd 键鼠"),
        (SINGLE_JOYSTICK_PLAN, "通用 joystick wasd 摇杆"),
    ]:
        norm, has_3d = normalize_plan(
            base_plan["plan_id"],
            base_plan["config_info"]["name"],
            base_plan,
            "通用",
        )
        all_entries.append((
            {
                "plan_id": norm["plan_id"],
                "name": norm["config_info"]["name"],
                "category": "通用",
                "search_tags": tags,
                "widget_count": len(norm["virtual_keys"]),
                "has_3d_view": has_3d,
            },
            json.dumps(norm, ensure_ascii=False, separators=(",", ":")),
        ))

    # 2. All pure keyboard+mouse official UU presets
    skipped_gamepad = 0
    cat_counts = {"通用": 2}
    for entry in manifest["plans"]:
        raw_doc = json.load(open(os.path.join(src_dir, entry["config_file"]), encoding="utf-8-sig"))
        vks = raw_doc.get("virtual_keys") or []
        has_gp = (entry.get("keymapping_type") == "gamepad") or any(
            "gamepad" in str(w.get("label", "")).lower() for w in vks
        )
        if has_gp:
            skipped_gamepad += 1
            continue

        official_name = str(entry.get("name") or entry.get("config_name") or "").strip()
        internal_name = str(entry.get("config_name") or "").strip()
        plan_id = "uu_" + str(entry["id"])
        category = classify_category(official_name)
        cat_counts[category] = cat_counts.get(category, 0) + 1
        norm, has_3d = normalize_plan(plan_id, official_name, raw_doc, category)
        tags = build_search_tags(official_name, internal_name, category)
        all_entries.append((
            {
                "plan_id": plan_id,
                "name": official_name,
                "category": category,
                "search_tags": tags,
                "widget_count": len(norm["virtual_keys"]),
                "has_3d_view": has_3d,
            },
            json.dumps(norm, ensure_ascii=False, separators=(",", ":")),
        ))

    # Partition into compressed blocks of BLOCK_SIZE
    blocks = []  # list of (uncompressed_len, compressed_bytes)
    metas = []
    total_raw_bytes = 0
    total_comp_bytes = 0
    for idx in range(0, len(all_entries), BLOCK_SIZE):
        chunk = all_entries[idx : idx + BLOCK_SIZE]
        block_idx = len(blocks)
        block_arr = [json.loads(js) for _, js in chunk]
        raw_bytes = json.dumps(block_arr, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        comp_bytes = zlib.compress(raw_bytes, 9)
        # Round-trip sanity check
        assert zlib.decompress(comp_bytes) == raw_bytes
        total_raw_bytes += len(raw_bytes)
        total_comp_bytes += len(comp_bytes)
        blocks.append((len(raw_bytes), comp_bytes))
        for j, (m, _) in enumerate(chunk):
            m = dict(m)
            m["block_index"] = block_idx
            m["entry_in_block"] = j
            metas.append(m)

    # Emit C++ source
    lines = []
    lines.append("// AUTO-GENERATED by scripts/generate_uu_vk_presets.py — DO NOT EDIT BY HAND.")
    lines.append('#include "uu_session/uu_vk_presets.h"')
    lines.append("")
    lines.append("#include <cstdint>")
    lines.append("#include <mutex>")
    lines.append("#include <string>")
    lines.append("#include <unordered_map>")
    lines.append("#include <vector>")
    lines.append("#include <zlib.h>")
    lines.append("")
    lines.append("#include <nlohmann/json.hpp>")
    lines.append("")
    lines.append("namespace crossdesk::uu::presets {")
    lines.append("namespace {")
    lines.append("")
    lines.append("struct CompressedBlock {")
    lines.append("  uint32_t offset;")
    lines.append("  uint32_t compressed_size;")
    lines.append("  uint32_t uncompressed_size;")
    lines.append("};")
    lines.append("")

    # Emit single concatenated blob array for compact binary layout
    concat = bytearray()
    block_descs = []
    for raw_len, comp in blocks:
        block_descs.append((len(concat), len(comp), raw_len))
        concat.extend(comp)

    lines.append(f"constexpr uint8_t kCompressedBlocksBlob[{len(concat)}] = {{")
    for i in range(0, len(concat), 24):
        chunk_b = concat[i : i + 24]
        lines.append("    " + ",".join(f"0x{b:02x}" for b in chunk_b) + ",")
    lines.append("};")
    lines.append("")

    lines.append(f"constexpr CompressedBlock kBlockTable[{len(block_descs)}] = {{")
    for off, clen, ulen in block_descs:
        lines.append(f"    {{{off}u, {clen}u, {ulen}u}},")
    lines.append("};")
    lines.append("")

    lines.append(f"constexpr BuiltinVkPresetMeta kPresetMetaTable[{len(metas)}] = {{")
    for m in metas:
        lines.append(
            f"    {{{c_escape(m['plan_id'])}, {c_escape(m['name'])}, "
            f"{c_escape(m['category'])}, {c_escape(m['search_tags'])}, "
            f"{m['widget_count']}u, {'true' if m['has_3d_view'] else 'false'}, "
            f"{m['block_index']}u, {m['entry_in_block']}u}},"
        )
    lines.append("};")
    lines.append("")
    lines.append(r"""
std::string DecompressBlock(uint16_t block_index) {
  if (block_index >= sizeof(kBlockTable) / sizeof(kBlockTable[0])) return {};
  const auto& desc = kBlockTable[block_index];
  std::string out(desc.uncompressed_size, '\0');
  uLongf dest_len = static_cast<uLongf>(desc.uncompressed_size);
  const int rc = uncompress(reinterpret_cast<Bytef*>(out.data()), &dest_len,
                            kCompressedBlocksBlob + desc.offset,
                            static_cast<uLong>(desc.compressed_size));
  if (rc != Z_OK) return {};
  out.resize(static_cast<std::size_t>(dest_len));
  return out;
}

}  // namespace

const BuiltinVkPresetMeta* GetBuiltinVkPresetTable(std::size_t* out_count) {
  if (out_count) *out_count = sizeof(kPresetMetaTable) / sizeof(kPresetMetaTable[0]);
  return kPresetMetaTable;
}

std::string GetBuiltinVkPresetCatalogJson() {
  static std::once_flag once;
  static std::string cached_json;
  std::call_once(once, []() {
    nlohmann::json arr = nlohmann::json::array();
    for (const auto& m : kPresetMetaTable) {
      arr.push_back({
          {"plan_id", m.plan_id},
          {"name", m.name},
          {"category", m.category},
          {"tags", m.search_tags},
          {"widget_count", m.widget_count},
          {"has_3d_view", m.has_3d_view},
      });
    }
    cached_json = arr.dump(-1, ' ', false, nlohmann::json::error_handler_t::replace);
  });
  return cached_json;
}

std::string GetBuiltinVkPresetJson(std::string_view plan_id) {
  static std::once_flag map_once;
  static std::unordered_map<std::string_view, std::size_t> id_index;
  std::call_once(map_once, []() {
    const std::size_t n = sizeof(kPresetMetaTable) / sizeof(kPresetMetaTable[0]);
    id_index.reserve(n * 2);
    for (std::size_t i = 0; i < n; ++i) {
      id_index.emplace(kPresetMetaTable[i].plan_id, i);
    }
  });
  auto it = id_index.find(plan_id);
  if (it == id_index.end()) return {};
  const auto& meta = kPresetMetaTable[it->second];
  const std::string block_json = DecompressBlock(meta.block_index);
  if (block_json.empty()) return {};
  nlohmann::json arr = nlohmann::json::parse(block_json, nullptr, false);
  if (!arr.is_array() || meta.entry_in_block >= arr.size()) return {};
  return arr[meta.entry_in_block].dump(-1, ' ', false, nlohmann::json::error_handler_t::replace);
}

}  // namespace crossdesk::uu::presets
""")

    os.makedirs(os.path.dirname(OUT_CPP), exist_ok=True)
    with open(OUT_CPP, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")

    print(f"Generated {OUT_CPP}")
    print(f"Total embedded presets: {len(metas)} (skipped gamepad-only: {skipped_gamepad})")
    print(f"Blocks: {len(blocks)} x {BLOCK_SIZE} plans")
    print(f"Uncompressed JSON: {total_raw_bytes:,} bytes | Compressed blob: {total_comp_bytes:,} bytes ({100.0*total_comp_bytes/total_raw_bytes:.1f}%)")
    print("Categories:", json.dumps(cat_counts, ensure_ascii=False))


if __name__ == "__main__":
    main()
