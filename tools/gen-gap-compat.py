#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
把 CSS 里的 `gap` 转成旧内核（Chrome < 84）能用的写法，生成 css/gap-compat.css。

背景
----
极米投影仪是 Android 8.0 + WebView Chrome 62，实测：
    gap: 20px  用在 grid 上 -> 列间距 0、行间距 0（被解析器丢弃）
    gap: 20px  用在 flex 上 -> 间距 0（被丢弃）
    grid-gap: 20px 用在 grid 上 -> 20px  ✓

（`gap` 简写用于 grid 要 Chrome 66+，用于 flex 要 Chrome 84+；
  而 `grid-gap` 从 Chrome 57 就有，所以 grid 容器走 `grid-gap`。）

策略
----
* grid 容器  -> `.no-flexgap <sel> { grid-gap: <row> <col>; }`
                （grid 子项上写 margin 不会产生槽位，只会把卡片压窄，所以绝不能再用 margin）
* flex 容器  -> `.no-flexgap <sel> > *:not(:last-child) { margin-right|margin-bottom: <col|row>; }`

只有 <html> 带 `.no-flexgap` 类时才生效，新内核完全不受影响。

用法: python tools/gen-gap-compat.py
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CSS_DIR = os.path.join(ROOT, 'web', 'css')
OUT = os.path.join(CSS_DIR, 'gap-compat.css')
SOURCES = ['base.css', 'screens.css', 'overlays.css', 'boot.css']

BLOCK_RE = re.compile(r'([^{}]+)\{([^{}]*)\}')
COMMENT_RE = re.compile(r'/\*.*?\*/', re.S)
GAP_RE = re.compile(r'(?:^|;)\s*gap\s*:\s*([^;]+)')
DISPLAY_RE = re.compile(r'(?:^|;)\s*display\s*:\s*([a-z-]+)')


def strip_comments(text):
    return COMMENT_RE.sub('', text)


def parse_blocks(css):
    """产出 (selector, body)，跳过 @ 开头的块（@keyframes / @media / @font-face）"""
    css = strip_comments(css)
    for m in BLOCK_RE.finditer(css):
        sel = ' '.join(m.group(1).split())
        body = m.group(2)
        if not sel or sel.startswith('@'):
            continue
        yield sel, body


def split_selector(sel):
    """拆分逗号选择器，过滤掉无法加前缀的"""
    out = []
    for part in sel.split(','):
        p = part.strip()
        if not p:
            continue
        if p.startswith(':root') or p.startswith('html') or p.startswith('*'):
            continue
        out.append(p)
    return out


def resolve_display(selector, display_map):
    """解析选择器的 display：先精确匹配，再逐级去掉最左边的复合选择器重试。

    例如 `#screen-home .rail-track` 在 display_map 里没有，就去掉 `#screen-home`
    取 `.rail-track`（它定义了 display:flex）。
    """
    if selector in display_map:
        return display_map[selector]
    parts = selector.split()
    for i in range(1, len(parts)):
        tail = ' '.join(parts[i:])
        if tail in display_map:
            return display_map[tail]
    return None


def main():
    rules = []          # [(file, selector, body)]
    display_map = {}    # selector -> display

    for name in SOURCES:
        path = os.path.join(CSS_DIR, name)
        if not os.path.exists(path):
            continue
        with open(path, 'r', encoding='utf-8') as f:
            css = f.read()
        for sel, body in parse_blocks(css):
            rules.append((name, sel, body))
            d = DISPLAY_RE.search(body)
            if d:
                for p in split_selector(sel):
                    display_map[p] = d.group(1).strip()

    seen = set()
    grid_rules = []
    flex_rules = []
    stat = {'grid': 0, 'flex': 0, 'unknown': 0}

    for name, sel, body in rules:
        m = GAP_RE.search(body)
        if not m:
            continue
        value = m.group(1).strip()
        if value in ('0', '0px', 'normal', 'initial', 'inherit', 'unset'):
            continue

        parts = value.split()
        # CSS `gap: <row-gap> <column-gap>`，顺序不能弄反
        row = parts[0]
        col = parts[1] if len(parts) > 1 else parts[0]
        if row in ('0', '0px') and col in ('0', '0px'):
            continue

        vertical = bool(re.search(r'flex-direction\s*:\s*column', body))

        for s in split_selector(sel):
            key = (s, row, col, vertical)
            if key in seen:
                continue
            seen.add(key)

            display = resolve_display(s, display_map)
            if display == 'grid':
                stat['grid'] += 1
                grid_rules.append('.no-flexgap %s { grid-gap: %s %s; }' % (s, row, col))
            else:
                if display in ('flex', 'inline-flex'):
                    stat['flex'] += 1
                else:
                    stat['unknown'] += 1
                if vertical:
                    flex_rules.append(
                        '.no-flexgap %s > *:not(:last-child) { margin-bottom: %s; }' % (s, row))
                else:
                    flex_rules.append(
                        '.no-flexgap %s > *:not(:last-child) { margin-right: %s; }' % (s, col))

    lines = [
        '/* 自动生成，请勿手改 —— 由 tools/gen-gap-compat.py 从 base/screens/overlays/boot.css 抽取 */',
        '/* 只在 <html class="no-flexgap">（Chrome < 84，如极米投影仪 Android 8.0）时生效 */',
        '/*',
        ' * 两条路线：',
        ' *   grid 容器 -> grid-gap（Chrome 57+ 就支持；子项 margin 在 grid 里不产生槽位，会压窄卡片）',
        ' *   flex 容器 -> 子项 margin（Chrome 84 才支持 flex gap）',
        ' */',
        '',
        '/* ---------- grid 容器：%d 条 ---------- */' % len(grid_rules),
    ]
    lines.extend(grid_rules)
    lines.append('')
    lines.append('/* ---------- flex 容器：%d 条 ---------- */' % len(flex_rules))
    lines.extend(flex_rules)
    lines.append('')

    with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
        f.write('\n'.join(lines))

    print('generated %s' % os.path.relpath(OUT, ROOT))
    print('  grid 规则 %d 条 / flex 规则 %d 条 / display 未知按 flex 处理 %d 条'
          % (stat['grid'], stat['flex'], stat['unknown']))
    return 0


if __name__ == '__main__':
    sys.exit(main())
