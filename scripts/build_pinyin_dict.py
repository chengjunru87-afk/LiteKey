#!/usr/bin/env python3
"""
Download and compile modern Simplified Chinese Pinyin lexicon from rime-ice
into compact TSV assets for RuBridge Android IME.
"""
from __future__ import annotations

import collections
import os
import re
import urllib.request
from pathlib import Path

PROJECT_DIR = Path(__file__).resolve().parent.parent
ASSETS_DIR = PROJECT_DIR / "app" / "src" / "main" / "assets"
CACHE_DIR = PROJECT_DIR / "scripts" / ".dict_cache"

URLS = {
    "8105": [
        "https://cdn.jsdelivr.net/gh/iDvel/rime-ice@main/cn_dicts/8105.dict.yaml",
        "https://fastly.jsdelivr.net/gh/iDvel/rime-ice@main/cn_dicts/8105.dict.yaml",
        "https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/8105.dict.yaml",
    ],
    "base": [
        "https://cdn.jsdelivr.net/gh/iDvel/rime-ice@main/cn_dicts/base.dict.yaml",
        "https://fastly.jsdelivr.net/gh/iDvel/rime-ice@main/cn_dicts/base.dict.yaml",
        "https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/base.dict.yaml",
    ],
}

PINYIN_SYLLABLE_RE = re.compile(r"^[a-z]+$")

# High-value Russia / travel / academic / daily chat phrases to ensure top-tier recall
BONUS_WORDS = [
    ("e luo si", "俄罗斯", 500000),
    ("mo si ke", "莫斯科", 400000),
    ("sheng bi de bao", "圣彼得堡", 300000),
    ("e yu", "俄语", 450000),
    ("e wen", "俄文", 350000),
    ("lu bu", "卢布", 300000),
    ("ha sa ke si tan", "哈萨克斯坦", 250000),
    ("wu zi bie ke si tan", "乌兹别克斯坦", 250000),
    ("ta shi gan", "塔什干", 250000),
    ("fan yi", "翻译", 500000),
    ("bu hao yi si", "不好意思", 600000),
    ("mei wen ti", "没问题", 600000),
    ("mei guan xi", "没关系", 600000),
    ("ma fan ni le", "麻烦你了", 500000),
    ("duo shao qian", "多少钱", 500000),
    ("zai na li", "在哪里", 500000),
    ("shen me shi hou", "什么时候", 550000),
    ("wei shen me", "为什么", 600000),
    ("zen me yang", "怎么样", 550000),
    ("ke yi ma", "可以吗", 500000),
    ("hao de", "好的", 700000),
    ("xie xie", "谢谢", 700000),
    ("ni hao", "你好", 800000),
    ("nin hao", "您好", 600000),
    ("zai jian", "再见", 600000),
    ("dao shi", "导师", 350000),
    ("jiao shou", "教授", 350000),
    ("lun wen", "论文", 400000),
    ("he tong", "合同", 350000),
    ("wei xin", "微信", 550000),
    ("dian bao", "电报", 300000),
]


def fetch_file(name: str, urls: list[str]) -> Path:
    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    target = CACHE_DIR / f"{name}.dict.yaml"
    if target.exists() and target.stat().st_size > 10_000:
        print(f"[cache] Using {target}")
        return target
    last_err = None
    for url in urls:
        try:
            print(f"[download] {url} -> {target}")
            req = urllib.request.Request(url, headers={"User-Agent": "RuBridgeIME-DictBuilder/1.0"})
            with urllib.request.urlopen(req, timeout=60) as resp:
                data = resp.read()
            if len(data) > 10_000:
                target.write_bytes(data)
                print(f"[ok] Downloaded {len(data):,} bytes")
                return target
        except Exception as exc:
            print(f"[warn] Failed {url}: {exc}")
            last_err = exc
    raise RuntimeError(f"All mirrors failed for {name}: {last_err}")


def parse_rime_yaml(path: Path):
    in_body = False
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            stripped = line.strip()
            if not in_body:
                if stripped == "...":
                    in_body = True
                continue
            if not stripped or stripped.startswith("#"):
                continue
            parts = stripped.split("\t")
            if len(parts) < 2:
                continue
            text = parts[0].strip()
            pinyin = parts[1].strip().lower()
            weight = 10
            if len(parts) >= 3:
                try:
                    weight = int(parts[2].strip())
                except ValueError:
                    weight = 10
            yield text, pinyin, weight


def main() -> None:
    ASSETS_DIR.mkdir(parents=True, exist_ok=True)
    chars_path = fetch_file("8105", URLS["8105"])
    base_path = fetch_file("base", URLS["base"])

    # 1. Single characters: map syllable -> {char: max_weight}
    char_map: dict[str, dict[str, int]] = collections.defaultdict(dict)
    for text, pinyin, weight in parse_rime_yaml(chars_path):
        if len(text) != 1:
            continue
        if not PINYIN_SYLLABLE_RE.match(pinyin):
            continue
        prev = char_map[pinyin].get(text, -1)
        if weight > prev:
            char_map[pinyin][text] = weight

    chars_out = ASSETS_DIR / "pinyin_chars.tsv"
    total_char_entries = 0
    with chars_out.open("w", encoding="utf-8") as out:
        for syl in sorted(char_map.keys()):
            ranked = sorted(char_map[syl].items(), key=lambda kv: (-kv[1], kv[0]))
            # Keep compact "char:weight" (top 80 chars per syllable is more than enough)
            items = []
            for ch, w in ranked[:80]:
                # Normalize weight to compact integer (log-friendly positive score)
                items.append(f"{ch}:{max(1, w)}")
                total_char_entries += 1
            out.write(f"{syl}\t{','.join(items)}\n")
    print(f"[chars] Wrote {len(char_map)} syllables, {total_char_entries} entries -> {chars_out} ({chars_out.stat().st_size:,} bytes)")

    # 2. Multi-character words: keep top 55,000 words of length 2..6
    word_map: dict[tuple[str, str], int] = {}
    for text, pinyin, weight in parse_rime_yaml(base_path):
        if not (2 <= len(text) <= 6):
            continue
        syllables = pinyin.split()
        if len(syllables) != len(text):
            continue
        if not all(PINYIN_SYLLABLE_RE.match(s) for s in syllables):
            continue
        key = (" ".join(syllables), text)
        if weight > word_map.get(key, -1):
            word_map[key] = weight

    for py, text, weight in BONUS_WORDS:
        key = (py, text)
        word_map[key] = max(word_map.get(key, 0), weight)

    ranked_words = sorted(word_map.items(), key=lambda kv: (-kv[1], kv[0][0], kv[0][1]))
    top_words = ranked_words[:55000]

    words_out = ASSETS_DIR / "pinyin_words.tsv"
    with words_out.open("w", encoding="utf-8") as out:
        for (py_spaced, text), weight in top_words:
            # Format: joined_pinyin \t initials \t text \t weight
            syls = py_spaced.split(" ")
            joined = "".join(syls)
            initials = "".join(s[0] for s in syls)
            out.write(f"{joined}\t{initials}\t{text}\t{max(1, weight)}\n")

    print(f"[words] Wrote {len(top_words)} words -> {words_out} ({words_out.stat().st_size:,} bytes)")

    # 3. Build compact next-word association table (prefix -> ranked continuations)
    next_map: dict[str, dict[str, int]] = collections.defaultdict(dict)

    # Curated high-frequency conversational & Russia-context continuations
    curated_next = {
        "我": ["们", "想", "的", "在", "是", "要", "已经", "觉得", "明天", "现在"],
        "你": ["好", "们", "的", "在", "看", "有", "觉得", "明天", "现在", "那边"],
        "他": ["们", "的", "说", "在", "已经", "明天", "现在", "还没"],
        "她": ["们", "的", "说", "在", "已经", "明天", "现在", "还没"],
        "你好": ["请问", "呀", "吗", "谢谢", "麻烦", "打扰了", "最近"],
        "您好": ["请问", "麻烦", "谢谢", "打扰了", "我想"],
        "谢谢": ["你", "您", "啦", "帮忙", "大家", "了"],
        "不": ["好意思", "用谢", "客气", "知道", "行", "太", "确定", "方便"],
        "不好意思": ["打扰了", "麻烦你了", "刚才", "来晚了", "请问"],
        "麻烦": ["你了", "您了", "帮我", "发一下", "问一下", "看一下"],
        "可以": ["吗", "的", "帮我", "发给我", "啊", "直接"],
        "今天": ["天气", "下午", "晚上", "上午", "有空", "很", "要", "去"],
        "明天": ["见", "下午", "上午", "晚上", "有空", "一起", "去", "几点"],
        "现在": ["方便吗", "有空吗", "在", "已经", "去", "发给你", "几点"],
        "什么时候": ["有空", "方便", "开始", "出发", "回来", "见面", "到"],
        "怎么": ["样", "办", "去", "了", "说", "联系"],
        "没": ["问题", "关系", "事", "有", "收到", "时间", "办法"],
        "好的": ["没问题", "谢谢", "收到", "明白", "那我", "一会儿见"],
        "俄罗斯": ["人", "语", "那边", "朋友", "留学", "签证", "机票", "时间"],
        "莫斯科": ["时间", "这边", "那边", "大学", "机场", "天气", "地铁"],
        "俄语": ["怎么说", "翻译", "老师", "课", "语法", "词汇"],
        "论文": ["修改", "查重", "投稿", "导师", "答辩", "格式", "已经"],
        "导师": ["说", "那边", "已经", "让", "发给", "联系"],
        "微信": ["发给你", "联系", "上", "说", "号"],
        "发": ["给你", "给我", "过去了", "一下", "消息", "邮件"],
        "收": ["到了", "到了吗", "到消息"],
        "已经": ["到了", "发给你了", "好了", "结束了", "出发了", "收到了"],
        "请问": ["一下", "这个", "明天", "怎么", "在哪里", "多少钱"],
    }
    for prefix, cands in curated_next.items():
        for idx, cand in enumerate(cands):
            next_map[prefix][cand] = 5_000_000 - idx * 100_000

    # Derive natural continuations from the 55,000-word lexicon
    for (_, text), weight in top_words:
        if weight < 400:
            continue
        tlen = len(text)
        if tlen == 2:
            p, s = text[0], text[1]
            if weight > next_map[p].get(s, 0):
                next_map[p][s] = weight
        elif tlen == 3:
            p1, s1 = text[0], text[1:]
            p2, s2 = text[:2], text[2:]
            if weight > next_map[p1].get(s1, 0):
                next_map[p1][s1] = weight
            if weight > next_map[p2].get(s2, 0):
                next_map[p2][s2] = weight
        elif tlen == 4:
            p2, s2 = text[:2], text[2:]
            if weight > next_map[p2].get(s2, 0):
                next_map[p2][s2] = weight

    # Keep top 4,500 most frequent prefixes, top 10 continuations each
    prefix_ranked = sorted(
        next_map.items(),
        key=lambda kv: (-max(kv[1].values()), kv[0])
    )[:4500]

    next_out = ASSETS_DIR / "pinyin_next.tsv"
    with next_out.open("w", encoding="utf-8") as out:
        for prefix, cand_dict in prefix_ranked:
            top_cands = [k for k, _ in sorted(cand_dict.items(), key=lambda x: (-x[1], x[0]))[:10]]
            out.write(f"{prefix}\t{','.join(top_cands)}\n")

    print(f"[next] Wrote {len(prefix_ranked)} triggers -> {next_out} ({next_out.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
