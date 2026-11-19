# -*- coding: utf-8 -*-
"""
生成「拼音索引」，给电视端搜索用。

为什么需要它：
  music-api 的搜索只做「整串等值」的拼音匹配 —— 传 SHDXFN 能精确命中「说好的幸福呢」，
  传 SHD 却只会返回英文歌名 SHD（它不认拼音前缀）；传 shuohaodexingfu 更是 0 条。
  影视聚合搜索同样不认拼音，只认中文片名。
  所以在本地建一份索引：用户打 SHD 就用前缀匹配出候选，再拿中文名去搜，准确度最高。

数据从哪来（踩过的坑都写在这儿，别再走回头路）：
  · 音乐：netease 按歌手搜 → 返回一堆合作曲和翻唱，周杰伦的「七里香」「稻香」根本不在前 50，
    不能单独用；joox 按歌手搜 → 只有 15 首左右，但**全是他本人的正经曲目**，质量极高，
    缺点是繁体。两者合并，再用「歌手名必须出现在结果的 artist 列表里」把翻唱和 beat 广告
    滤掉，最后 zhconv 转简体（搜索源要简体，pypinyin 繁简都能注音）。
  · 影视：tools/film-titles.txt 是人工维护的片名种子库（一行一部，顺序即热度序）。
    这份表不用联网，改完直接重跑脚本即可；片名带副标题的会自动补一条「冒号前的短名」，
    这样「复仇者联盟4：终局之战」既能用 FZLM4 也能用 FZLM 命中。

输出（紧凑数组，比对象省三成体积）：
  window.POSSI_PY_INDEX = [["QTX","qingtianx","晴天"], ..., ["SHWJ","shenghuaweiji","生化危机",0]]
  第 4 位只在影视条目上出现，0 = 影视（缺省 = 音乐）。前端用它做「当前场景优先」。

原始抓取结果缓存在 tools/.py-cache.json，重跑只补缺，不重复打接口。
  python tools/gen-pinyin-index.py            增量
  python tools/gen-pinyin-index.py --force    全量重抓
"""
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request

import zhconv
from pypinyin import lazy_pinyin, pinyin, Style

API = 'https://music-api.gdstudio.xyz/api.php'
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
CACHE = os.path.join(HERE, '.py-cache.json')
FILMS = os.path.join(HERE, 'film-titles.txt')
MUSIC_SEEDS = os.path.join(HERE, 'music-titles.txt')
CACHE_VER = 2

# 华语热门歌手：按这个名单抓，覆盖绝大多数人会搜的歌
ARTISTS = [
    '周杰伦', '林俊杰', '陈奕迅', '邓紫棋', '薛之谦', '李荣浩', '毛不易', '华晨宇',
    '张杰', '王力宏', '陶喆', '五月天', 'Beyond', '张学友', '刘德华', '孙燕姿',
    '梁静茹', '田馥甄', 'S.H.E', '蔡依林', '王菲', '那英', '汪峰', '许嵩',
    '汪苏泷', '徐良', '周传雄', '张信哲', '李克勤', '谭咏麟', '张国荣', '梅艳芳',
    '罗大佑', '李宗盛', '赵雷', '朴树', '许巍', '逃跑计划', '痛仰乐队', '万能青年旅店',
    '新裤子', '草东没有派对', '告五人', '房东的猫', '陈粒', '程璧', '好妹妹', '隔壁老樊',
    '张碧晨', '周深', '黄霄雲', '张韶涵', '杨丞琳', '林宥嘉', '萧敬腾', '杨宗纬',
    '品冠', '光良', '戴佩妮', '陈绮贞', '张悬', '苏打绿', '吴青峰', '田震',
    '刀郎', '凤凰传奇', '乌兰图雅', '降央卓玛', '腾格尔', '韩红', '宋祖英', '祖海',
    '谭维维', '张靓颖', '李宇春', '周笔畅', '张含韵', '何洁', '尚雯婕', '郁可唯',
    '刘惜君', '徐佳莹', 'alin', 'A-Lin', '莫文蔚', '郑秀文', '杨千嬅', '容祖儿',
    'Twins', '谢霆锋', '陈小春', '古巨基', '侧田', '卫兰', '邓丽欣', '吴雨霏',
    '麦浚龙', '张敬轩', '王菀之', '薛凯琪', '方大同', '林忆莲', '叶倩文', '关淑怡',
    '彭羚', '许美静', '许茹芸', '辛晓琪', '万芳', '齐豫', '潘越云', '黄莺莺',
    '蔡琴', '费玉清', '邓丽君', '凤飞飞', '欧阳菲菲', '李玟', '张惠妹', '黄小琥',
    '动力火车', '信乐团', '苏见信', '庾澄庆', '伍佰', '张震岳', '陈升', '黄品源',
    '任贤齐', '杜德伟', '小虫', '巫启贤', '文章', '高明骏', '优客李林', '凡人二重唱',
]

# 两路各取多少：joox 只有 30 条（且去重后约 15），netease 50 条
QUERIES = [
    ('joox', 30),
    ('netease', 50),
]

RE_BRACKET = re.compile(r'\s*[\(（\[【].*?[\)）\]】]')
# 副标题分隔符：冒号 / 间隔号 / 破折号。用它切出短名做别名
RE_SUB = re.compile(r'\s*[:：·・—–]\s*')

KIND_FILM = 0
KIND_MUSIC = 1


def api(params):
    url = API + '?' + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0'})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                d = json.loads(r.read().decode('utf-8'))
            return d if isinstance(d, list) else []
        except Exception as e:
            if attempt == 2:
                print('   ! %s' % e)
                return []
            time.sleep(1.0)
    return []


def py_align(text, style):
    """
    逐字注音，返回和 text 等长的读音列表（非汉字原样返回）。

    为什么不能一个字一个字地 lazy_pinyin：
      「长」单字默认读 zhang，于是「漫长的季节」会被注成 MZDJJ —— 而所有人
      都会打 MCDJJ。pypinyin 带词组词典，整串传进去才能拿到「漫长 = man chang」。
      errors 回调把非汉字拆成单字返回，保证结果和原串 1:1 对齐，好按位取用。
    """
    seq = pinyin(text, style=style, errors=lambda x: [[c] for c in x])
    out = []
    for i, item in enumerate(seq):
        ch = text[i] if i < len(text) else ''
        v = item[0] if item else ''
        if '\u4e00' <= ch <= '\u9fff':
            out.append(v or '')
        else:
            out.append(ch)
    return out


def initials(text):
    """汉字 -> 拼音首字母大写串；英文/数字保留并大写；标点空格丢掉"""
    out = []
    for ch, v in zip(text, py_align(text, Style.FIRST_LETTER)):
        if '\u4e00' <= ch <= '\u9fff':
            if v:
                out.append(v[0].upper())
        elif ch.isalnum():
            out.append(ch.upper())
    return ''.join(out)


def fullpinyin(text):
    """汉字 -> 全拼小写串（不带声调）；英文/数字原样保留；标点空格丢掉"""
    out = []
    for ch, v in zip(text, py_align(text, Style.NORMAL)):
        if '\u4e00' <= ch <= '\u9fff':
            if v:
                out.append(v.lower())
        elif ch.isalnum():
            out.append(ch.lower())
    return ''.join(out)


def clean_name(name):
    """去掉 (Live) / （女声版） / [Remix] 这类尾巴，再转简体。
       不清理的话「说好的幸福呢」「说好的幸福呢 (Live)」「说好的幸福呢 (DJ版)」
       会各占一条，索引白白胖三倍，搜出来的还是同一首歌。"""
    s = RE_BRACKET.sub('', name)
    s = re.sub(r'\s+', ' ', s).strip()
    if not s:
        s = name.strip()
    return zhconv.convert(s, 'zh-cn').strip()


def alias_of(name):
    """「复仇者联盟4：终局之战」→「复仇者联盟4」；没有副标题就返回空串"""
    parts = RE_SUB.split(name)
    if len(parts) < 2:
        return ''
    short = parts[0].strip()
    if len(short) < 2 or short == name:
        return ''
    return short


def load_cache():
    if os.path.exists(CACHE):
        try:
            with open(CACHE, 'r', encoding='utf-8') as f:
                c = json.load(f)
            if c.get('ver') == CACHE_VER:
                return c
        except Exception:
            pass
    return {'ver': CACHE_VER, 'done': {}, 'titles': []}


def save_cache(cache):
    with open(CACHE, 'w', encoding='utf-8') as f:
        json.dump(cache, f, ensure_ascii=False, separators=(',', ':'))


def fetch_music(force):
    cache = {'ver': CACHE_VER, 'done': {}, 'titles': []} if force else load_cache()
    done = cache.get('done') or {}
    titles = cache.get('titles') or []
    seen = set(titles)

    todo = [a for a in ARTISTS if a not in done]
    print('音乐缓存 %d 首，待抓 %d / %d 位歌手' % (len(titles), len(todo), len(ARTISTS)))

    for i, artist in enumerate(todo):
        got = 0
        for src, cnt in QUERIES:
            rows = api({'types': 'search', 'source': src, 'name': artist,
                        'count': cnt, 'pages': 1})
            for it in rows:
                name = (it.get('name') or '').strip()
                if not name:
                    continue
                # 歌手必须出现在结果的 artist 列表里，否则就是翻唱 / beat 广告。
                # 注意：joox 返回的歌手名是繁体（周杰倫），得先转简体再比，
                # 否则周杰伦的整份 joox 曲库会被当成「别人的歌」全滤掉。
                arts = zhconv.convert('/'.join(it.get('artist') or []), 'zh-cn')
                if artist.lower() not in arts.lower():
                    continue
                t = clean_name(name)
                if not t or t in seen:
                    continue
                # 太长的多半是「A + B + C (Live)」这种串烧，别进索引
                if len(t) > 14:
                    continue
                seen.add(t)
                titles.append(t)
                got += 1
            time.sleep(0.2)
        done[artist] = 1
        print('[%3d/%d] %-10s +%d  (总 %d)' % (i + 1, len(todo), artist, got, len(titles)))
        # 每 10 位存一次盘，中途断了不用从头再来
        if (i + 1) % 10 == 0:
            cache['done'] = done
            cache['titles'] = titles
            save_cache(cache)

    cache['done'] = done
    cache['titles'] = titles
    save_cache(cache)
    return titles


def load_films():
    """
    读片名种子库：一行一部，# 开头是注释，顺序即热度序。

    支持给某一部片手写额外的首字母键：  蜘蛛侠|SPD
    （一个片名后面可以用逗号接多个：复仇者联盟|FZLM,FZLM1）
    有些片子的「大家会打的缩写」跟拼音首字母对不上 —— 蜘蛛侠谁都会打 SPD，
    可拼音首字母是 ZZX。这种就只能人工补一条键，别再指望算法猜。
    """
    if not os.path.exists(FILMS):
        return []
    out = []
    byname = {}
    with open(FILMS, 'r', encoding='utf-8') as f:
        for line in f:
            t = line.strip()
            if not t or t.startswith('#'):
                continue
            name, _, keys = t.partition('|')
            name = clean_name(name)
            if len(name) < 2 or len(name) > 20:
                continue
            extra = []
            for k in re.split(r'[,，\s]+', keys or ''):
                k = re.sub(r'[^0-9A-Za-z]', '', k).upper()
                if len(k) >= 2:
                    extra.append(k)
            row = byname.get(name)
            if row is None:
                row = {'name': name, 'keys': []}
                byname[name] = row
                out.append(row)
            for k in extra:
                if k not in row['keys']:
                    row['keys'].append(k)
    return out

 
def load_music_seeds():
    """
    音乐种子库（tools/music-titles.txt）：歌手名 / 专辑名 / 热门歌名。
    抓来的 5000 首歌只有「歌名」，而用户搜音乐经常是打歌手名（ZJL）或专辑名
    （FTX）—— 这些以前根本不在索引里，预测自然差。种子库就是补这个缺口：
      · 歌手名排最前，打 ZJL 直接命中「周杰伦」，拿歌手名搜接口能带回整页的歌
      · 专辑 / 经典歌名紧随其后
    解析规则和 film-titles.txt 完全一致（含 | 手写键）。
    """
    if not os.path.exists(MUSIC_SEEDS):
        return []
    out = []
    byname = {}
    with open(MUSIC_SEEDS, 'r', encoding='utf-8') as f:
        for line in f:
            t = line.strip()
            if not t or t.startswith('#'):
                continue
            name, _, keys = t.partition('|')
            name = clean_name(name)
            if len(name) < 2 or len(name) > 20:
                continue
            extra = []
            for k in re.split(r'[,，\s]+', keys or ''):
                k = re.sub(r'[^0-9A-Za-z]', '', k).upper()
                if len(k) >= 2:
                    extra.append(k)
            row = byname.get(name)
            if row is None:
                row = {'name': name, 'keys': []}
                byname[name] = row
                out.append(row)
            for k in extra:
                if k not in row['keys']:
                    row['keys'].append(k)
    return out


def build(music_titles, film_titles, kwargs_seeds=()):
    """
    同一个首字母串最多留 8 条，再多也没人翻。
    影视和音乐分桶：同一个 SH 下面既可能有「生化危机」也可能有「神魂颠倒」，
    混在一个 8 条上限里会让影视片名被音乐挤光。
    """
    music_bucket = {}
    film_bucket = {}
    used = set()

    def put(bucket, name, kind, cap):
        ini = initials(name)
        full = fullpinyin(name)
        if len(ini) < 2 or len(ini) > 18 or len(full) < 2:
            return False
        key = ini + '\u0000' + name
        if key in used:
            return False
        arr = bucket.setdefault(ini, [])
        if len(arr) >= cap:
            return False
        used.add(key)
        row = [ini, full, name]
        if kind == KIND_FILM:
            row.append(KIND_FILM)
        arr.append(row)
        return True

    # 音乐种子库（歌手 / 专辑 / 热歌）先进桶：它们是「用户一定会搜的」，
    # 排在抓来的歌前面，ord 靠前；同一首歌手册里已经有了就靠 used 去重
    music_seeds = kwargs_seeds
    for row in music_seeds:
        put(music_bucket, row['name'], KIND_MUSIC, 10)
    for row in music_seeds:
        for k in row['keys']:
            arr = music_bucket.setdefault(k, [])
            if len(arr) >= 10:
                continue
            if any(x[2] == row['name'] for x in arr):
                continue
            arr.append([k, k.lower(), row['name']])
    # 抓来的歌保持原顺序（先 joox 的本人曲目、后 netease），前端排序只用来二分
    for name in music_titles:
        put(music_bucket, name, KIND_MUSIC, 10)

    # 影视：先正片名，再补别名（短名），别名不会盖掉正片名
    for row in film_titles:
        put(film_bucket, row['name'], KIND_FILM, 6)
    for row in film_titles:
        al = alias_of(row['name'])
        if al:
            put(film_bucket, al, KIND_FILM, 6)
    # 手写键（蜘蛛侠 -> SPD）：直接按给定的首字母串进桶，不改显示名
    for row in film_titles:
        for k in row['keys']:
            arr = film_bucket.setdefault(k, [])
            if len(arr) >= 6:
                continue
            if any(x[2] == row['name'] for x in arr):
                continue
            arr.append([k, k.lower(), row['name'], KIND_FILM])

    entries = []
    for ini, arr in music_bucket.items():
        entries.extend(arr)
    for ini, arr in film_bucket.items():
        entries.extend(arr)
    return entries


def main():
    force = '--force' in sys.argv
    music = fetch_music(force)
    films = load_films()
    seeds = load_music_seeds()
    print('影视种子 %d 部（含手写键 %d 条）· 音乐种子 %d 条（含手写键 %d 条）'
          % (len(films), sum(len(f['keys']) for f in films),
             len(seeds), sum(len(f['keys']) for f in seeds)))

    entries = build(music, films, load_music_seeds())

    out = ('/* 自动生成，勿手改。见 tools/gen-pinyin-index.py */\n'
           'window.POSSI_PY_INDEX=' +
           json.dumps(entries, ensure_ascii=False, separators=(',', ':')) + ';\n')

    dst = os.path.join(ROOT, 'web', 'js', 'pinyin-index.js')
    with open(dst, 'w', encoding='utf-8') as f:
        f.write(out)
    n_film = sum(1 for e in entries if len(e) > 3)
    print('音乐 %d 首 + 影视 %d 部 -> 索引 %d 条（其中影视 %d），文件 %.1f KB -> %s'
          % (len(music), len(films), len(entries), n_film,
             len(out.encode('utf-8')) / 1024.0, dst))


if __name__ == '__main__':
    main()
