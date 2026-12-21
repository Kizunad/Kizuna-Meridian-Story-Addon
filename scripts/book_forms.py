#!/usr/bin/env python3
"""给客户端录像（-PstoryScene=book-forms）出拍摄单：从式卡和 PA 剪辑索引取每式的剪辑、时长、兵器。
用法：python3 scripts/book_forms.py <PA 树> <输出.tsv> <书,书,…>，然后
  kz client <本树> dialogue … -- -PstoryScene=book-forms -PstoryForms=<输出.tsv 的绝对路径>
拍摄单可在末尾加第九格拍法（off 左手持、rear 身后也站靶子、struck 守式挨一下、far 靶子站远些），没有式卡的书手写单子即可。
书名写 tempo 另拍《迸火急息集》运功前后的连打和走路（动作速度对比）。"""
import glob
import json
import math
import sys
import tomllib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MERIDIANS = {"wood": "liver,gallbladder", "fire": "heart,small_intestine", "earth": "spleen,stomach",
             "metal": "lung,large_intestine", "water": "kidney,bladder"}
WEAPON = {"meridian:sabers": "meridian_story:broad_tipped_steel_saber", "minecraft:spears": "minecraft:iron_spear",
          "meridian:hammers": "minecraft:mace", "minecraft:swords": "minecraft:iron_sword",
          "meridian:staves": "meridian_story:white_wax_staff"}


def channels(element):
    """内功式要开的本行两经，左右四条。"""
    names = MERIDIANS[element].split(",") if element else []
    return ",".join(f"{side}_{name}_meridian" for side in ("left", "right") for name in names)


def main(pa, out, books):
    assets = Path(pa) / "src/main/resources/assets/kizuna_players_animation"

    def ticks(clip):
        doc = json.load(open(assets / f"animations/{clip}.animation.json"))
        return math.ceil(max(a["animation_length"] for a in doc["animations"].values()) * 20)

    lang = json.load(open(ROOT / "fabric/src/main/resources/assets/meridian_story/lang/zh_cn.json"))
    rows = []
    for book in books.split(","):
        if book == "tempo":
            rows.append(["tempo", "", "", "", "", "0", "", channels("fire")])
            continue
        meta = tomllib.load(open(ROOT / f"docs/cards/{book}/book.toml", "rb"))
        cards = [tomllib.load(open(c, "rb")) for c in glob.glob(str(ROOT / f"docs/cards/{book}/*.card.toml"))]
        tag = meta.get("weapon_tag", "")
        for card in sorted(cards, key=lambda c: c["order"]):
            for form in card["forms"]:
                clip = form["clip"]
                name = lang[f"technique.meridian_story.{form['id']}"]
                rows.append([book, card["volume"], form["id"], name, clip, str(ticks(clip)),
                             WEAPON[tag] if tag else "", channels(form.get("element", ""))])
    Path(out).write_text("\n".join("\t".join(r) for r in rows) + "\n")
    print(len(rows), "段")


if __name__ == "__main__":
    main(*sys.argv[1:4])
