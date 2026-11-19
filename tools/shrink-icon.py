# -*- coding: utf-8 -*-
"""把 launcher 图标里的绿色标记按比例缩小（保持白色/深色底板不变）。

用户反馈：Possi 桌面图标绿色部分比之前做的 TVBox 图标大一圈，
        绿色标记应该缩到和 TVBox 一样的留白比例。
第二轮反馈（2026-10-30）：标记看着「不正」，再缩小一点。
        原因：标记左右不对称（左边粗竖条 + 右边细尖角），按外接框居中时
        墨迹重心偏左，视觉上就偏了。改成按墨迹质心居中。

做法：定位绿色像素的外接矩形 -> 用底板底色抹掉 -> 按 SCALE 缩放后贴回，
      贴合位置按「墨迹质心对准画布中心」计算（不是外接框中心）。
      前景层（ic_launcher_foreground.png，透明底）只做等比缩放 + 质心居中。
"""
import os
import sys
from PIL import Image

SCALE = 0.88          # 绿色标记第二轮缩放系数（叠加在上一轮的 0.84 之上）
RES = os.path.join(os.path.dirname(os.path.abspath(__file__)),
                   '..', 'android', 'app', 'src', 'main', 'res')
DENSITIES = ['mdpi', 'hdpi', 'xhdpi', 'xxhdpi', 'xxxhdpi']


def is_mark(px):
    r, g, b, a = px
    if a < 40:
        return False
    return g > r + 18 and g > b + 18


def mark_bbox(im):
    w, h = im.size
    px = im.load()
    minx, miny, maxx, maxy = w, h, -1, -1
    for y in range(h):
        for x in range(w):
            if is_mark(px[x, y]):
                if x < minx:
                    minx = x
                if x > maxx:
                    maxx = x
                if y < miny:
                    miny = y
                if y > maxy:
                    maxy = y
    if maxx < 0:
        return None
    return (minx, miny, maxx + 1, maxy + 1)


def ink_centroid(im, box, pred):
    """外接框内墨迹的质心（整图坐标）。标记左右不对称，靠这个点在视觉上居中"""
    px = im.load()
    sx = sy = n = 0
    for y in range(box[1], box[3]):
        for x in range(box[0], box[2]):
            if pred(px[x, y]):
                sx += x
                sy += y
                n += 1
    if not n:
        return ((box[0] + box[2] - 1) / 2.0, (box[1] + box[3] - 1) / 2.0)
    return (sx / float(n), sy / float(n))


def place_top_left(im, box, mode):
    """缩放后标记的左上角坐标：让墨迹质心落在画布中心"""
    if mode == 'mark':
        c = ink_centroid(im, box, lambda p: is_mark(p))
    else:
        c = ink_centroid(im, box, lambda p: p[3] > 40)
    lcx = c[0] - box[0]
    lcy = c[1] - box[1]
    tx = im.size[0] / 2.0 - 0.5 - lcx * SCALE
    ty = im.size[1] / 2.0 - 0.5 - lcy * SCALE
    return (int(round(tx)), int(round(ty)))


def shrink_on_tile(path):
    """白底 / 深底 icon：抹掉旧标记，缩放后贴回（质心居中）"""
    im = Image.open(path).convert('RGBA')
    box = mark_bbox(im)
    if not box:
        print('  !! no green mark in', path)
        return
    # 底板底色：取标记矩形正上方一点点、靠中心的位置，避开标记本身
    probe = im.getpixel(((box[0] + box[2]) // 2, max(2, box[1] - 6)))
    if probe[3] < 200:
        probe = im.getpixel((im.size[0] // 2, 3))
    bg = (probe[0], probe[1], probe[2], 255)

    top = place_top_left(im, box, 'mark')
    mark = im.crop(box)
    new_w = max(1, int(round(mark.size[0] * SCALE)))
    new_h = max(1, int(round(mark.size[1] * SCALE)))
    mark = mark.resize((new_w, new_h), Image.LANCZOS)

    # 用底板底色盖掉原标记（矩形完全落在底板内部，见注释里的实测数据）
    im.paste(Image.new('RGBA', (box[2] - box[0], box[3] - box[1]), bg), (box[0], box[1]))
    im.paste(mark, top, mark)
    im.save(path)
    print('  ok', os.path.basename(path), im.size, 'mark', box, '->', (new_w, new_h), 'at', top)


def shrink_alpha(path):
    """透明底（自适应图标前景 / 单色层）：等比缩放 + 质心居中"""
    im = Image.open(path).convert('RGBA')
    box = im.split()[3].getbbox()
    if not box:
        print('  !! empty alpha in', path)
        return
    top = place_top_left(im, box, 'alpha')
    mark = im.crop(box)
    new_w = max(1, int(round(mark.size[0] * SCALE)))
    new_h = max(1, int(round(mark.size[1] * SCALE)))
    mark = mark.resize((new_w, new_h), Image.LANCZOS)
    out = Image.new('RGBA', im.size, (0, 0, 0, 0))
    out.paste(mark, top, mark)
    out.save(path)
    print('  ok', os.path.basename(path), im.size, 'alpha', box, '->', (new_w, new_h), 'at', top)


def main():
    for d in DENSITIES:
        folder = os.path.join(RES, 'mipmap-' + d)
        if not os.path.isdir(folder):
            continue
        print(d)
        for name in ('ic_launcher.png', 'ic_launcher_dark.png'):
            p = os.path.join(folder, name)
            if os.path.exists(p):
                shrink_on_tile(p)
        p = os.path.join(folder, 'ic_launcher_foreground.png')
        if os.path.exists(p):
            shrink_alpha(p)
    p = os.path.join(RES, 'drawable-nodpi', 'ic_launcher_mono.png')
    if os.path.exists(p):
        print('nodpi')
        shrink_alpha(p)


if __name__ == '__main__':
    main()
