# -*- coding: utf-8 -*-
"""
生成「汉字 -> 拼音首字母」小表（web/js/py-char.js）。

为什么需要它：
  索引里那 5000 多条是抓下来 / 人工整理的死数据，覆盖不到
  「豆瓣热播」「站点推荐」「刚刚搜出来的海报」这些实时出现的片名 / 歌名。
  而首字母预测恰恰最需要它们：用户搜过一遍的片名，第二次应该打首字母就出来。
  所以给运行时的「学习索引」配一张单字注音表：页面拿到任意中文标题，
  立刻能算出首字母串（如「漫长的季节」-> MCDJJ），不需要联网、不需要词典服务。

多音字怎么定（这一版的重点）：
  单字查表永远会错：「长」单字读 zhang，可「漫长」必须读 chang。
  所以先用整个语料（电影片名 + 音乐索引里的歌名）跑一遍**词组级**注音，
  统计每个字在真实片名歌名里最常读哪个声母，再用它当这张表的答案；
  语料里没出现过的字才退回单字默认读音。这样「漫长」的「长」就是 C 不是 Z。

体积：只存首字母（不存声调、不存全拼），3900 字约 15 KB，比再抓一份索引便宜得多。

输出：
  window.POSSI_PY_CHARS = "阿啊埃挨…"   // 按码位排序
  window.POSSI_PY_INIT  = "AAAI…"      // 与上一行逐字对应的大写首字母
  python tools/gen-py-chars.py
"""
import json
import os
import re
import sys
from collections import Counter

from pypinyin import lazy_pinyin, pinyin, Style

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
FILMS = os.path.join(HERE, 'film-titles.txt')
MUSIC_SEEDS = os.path.join(HERE, 'music-titles.txt')
CACHE = os.path.join(HERE, '.py-cache.json')
DST = os.path.join(ROOT, 'web', 'js', 'py-char.js')

# JS 字符串里不能直接出现的字符
RE_BAD = re.compile(r'["\\\n\r\u2028\u2029]')
CJK = re.compile(r'[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]')
RE_BRACKET = re.compile(r'\s*[\(（\[【].*?[\)）\]】]')


def gb2312_chars():
    """GB2312 一级字（3755 个常用字）：覆盖日常片名 / 歌名 99% 的用字"""
    out = []
    for hi in range(0xB0, 0xD8):
        for lo in range(0xA1, 0xFF):
            try:
                ch = bytes([hi, lo]).decode('gb2312')
            except Exception:
                continue
            out.append(ch)
    return out


def corpus():
    """语料：影视种子库 + 音乐缓存里的歌名（只用来定多音字读音，不写进输出）"""
    titles = []
    for path in (FILMS, MUSIC_SEEDS):
        if not os.path.exists(path):
            continue
        with open(path, 'r', encoding='utf-8') as f:
            for line in f:
                t = line.strip()
                if not t or t.startswith('#'):
                    continue
                t = RE_BRACKET.sub('', t.split('|')[0]).strip()
                if t:
                    titles.append(t)
    if os.path.exists(CACHE):
        try:
            with open(CACHE, 'r', encoding='utf-8') as f:
                titles.extend(json.load(f).get('titles') or [])
        except Exception:
            pass
    return titles


def main():
    # 1) 统计语料里每个字的声母读法（词组级注音，能区分「漫长」和「校长」）
    votes = {}
    for t in corpus():
        seq = pinyin(t, style=Style.FIRST_LETTER, errors=lambda x: [[c] for c in x])
        for i, item in enumerate(seq):
            ch = t[i] if i < len(t) else ''
            if not ch or not CJK.match(ch):
                continue
            ini = (item[0] if item else '').upper()
            if not ini or not ini.isalpha():
                continue
            votes.setdefault(ch, Counter())[ini] += 1

    # 2) 常用字 + 语料里出现过的字
    chars = set(gb2312_chars())
    chars.update(votes.keys())
    chars = sorted(chars, key=ord)

    out_chars = []
    out_inits = []
    skipped = 0
    for ch in chars:
        if RE_BAD.search(ch):
            skipped += 1
            continue
        ini = ''
        v = votes.get(ch)
        if v:
            ini = v.most_common(1)[0][0]
        if not ini:
            py = lazy_pinyin(ch, style=Style.FIRST_LETTER, errors='ignore')
            ini = py[0].upper() if py else ''
        if not ini or not ini.isalpha():
            skipped += 1
            continue
        out_chars.append(ch)
        out_inits.append(ini)

    body = ('/* 自动生成，勿手改。见 tools/gen-py-chars.py\n'
            '   汉字 -> 拼音首字母小表，运行时学习索引靠它给新片名注音 */\n'
            'window.POSSI_PY_CHARS=' + json.dumps(''.join(out_chars), ensure_ascii=False) + ';\n'
            'window.POSSI_PY_INIT=' + json.dumps(''.join(out_inits), ensure_ascii=False) + ';\n')
    with open(DST, 'w', encoding='utf-8') as f:
        f.write(body)
    print('汉字 %d 个（跳过 %d，其中语料定音 %d）-> %.1f KB -> %s'
          % (len(out_chars), skipped, len(votes), len(body.encode('utf-8')) / 1024.0, DST))


if __name__ == '__main__':
    sys.exit(main())
