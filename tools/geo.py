import json, re, sys, io

path = sys.argv[1] if len(sys.argv) > 1 else 'shots/dom.html'
html = open(path, encoding='utf-8', errors='replace').read()
# 取最后一个 GEO:: 片段（脚本源码里也有一处模板字符串）
idx = html.rfind('GEO::[')
if idx < 0:
    print('no geo payload')
    sys.exit(1)
end = html.find('::ENDGEO', idx)
data = json.loads(html[idx + 5:end])
for o in data:
    print('%-32s x=%-5s y=%-5s w=%-5s h=%-5s fs=%-9s fw=%s' % (
        o['sel'], o['x'], o['y'], o['w'], o['h'], o['fs'], o['fw']))
print('--- bg ---')
for o in data:
    print('%-32s bg=%s bgi=%s pad=%s' % (o['sel'], o['bg'], o['bgi'], o['pad']))
