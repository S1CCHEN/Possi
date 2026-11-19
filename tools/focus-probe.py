#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""首页焦点导航探针（分两步，避开 Windows 上 Python 直接调 Edge 拿不到 stdout 的问题）

用法:
    python tools/focus-probe.py gen      # 生成 web/_fp.html（注入 tools/focus-probe.js）
    # 然后用 PowerShell 跑 Edge --dump-dom 输出到 shots/focus-probe.html
    python tools/focus-probe.py parse    # 解析结果
"""
import io
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
INDEX = os.path.join(ROOT, 'web', 'index.html')
PROBE_JS = os.path.join(ROOT, 'tools', 'focus-probe.js')
TMP_HTML = os.path.join(ROOT, 'web', '_fp.html')
OUT = os.path.join(ROOT, 'shots', 'focus-probe.html')


def gen():
    html = io.open(INDEX, encoding='utf-8').read()
    js = io.open(PROBE_JS, encoding='utf-8').read()
    tag = '<script>\n' + js + '\n</script>\n</body>'
    if '</body>' not in html:
        print('no </body>')
        return 1
    html = html.replace('</body>', tag, 1)
    io.open(TMP_HTML, 'w', encoding='utf-8').write(html)
    print('generated ' + TMP_HTML)
    return 0


def parse():
    dom = io.open(OUT, encoding='utf-8', errors='replace').read()
    # 只认 <pre id="fprobe"> 里的内容 —— script 源码里也有 FPROBE[ 字面量，不能直接全局搜
    m = re.search(r'<pre id="fprobe">(.*?)</pre>', dom, re.S)
    if not m:
        print('NO fprobe <pre> (dom len=%d)' % len(dom))
        return 1
    inner = m.group(1)
    raw = re.sub(r'^FPROBE\[', '', inner.strip())
    raw = re.sub(r'\]ENDFP$', '', raw)
    try:
        arr = json.loads(raw)
    except Exception:
        print('RAW:', raw[:3000])
        return 1
    for line in arr:
        print(line)
    return 0


if __name__ == '__main__':
    cmd = sys.argv[1] if len(sys.argv) > 1 else 'parse'
    sys.exit(gen() if cmd == 'gen' else parse())
