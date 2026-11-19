# -*- coding: utf-8 -*-
"""从「绿绸带播放图标-短圆头版」母版生成全套 launcher 图标。

母版是 2048 的 RGB 整图（白底板 + 绿色绸带），但右下角带 AI 水印，且底板边缘
是软的（没有可复用的锐利描边）。这里不裁不缩放地重建：按母版量出来的底板
圆角半径、绿色标记外接框、边缘柔光，重新画一遍白底板，再把标记原样贴回。
这样水印消失、边缘干净，而且标记的尺寸/位置与母版 1:1。

输出：
  mipmap-*/ic_launcher.png           白底 48dp（从 2048 母版一次降采样，不再二次缩放）
  mipmap-*/ic_launcher_dark.png      深底版：把底板的白换成近黑，保留标记
  mipmap-*/ic_launcher_foreground.png 自适应图标前景（108dp 画布内按 72dp 可视区等比放标记）
  drawable-nodpi/ic_launcher_mono.png 单色层（13+ 主题图标）
"""
import os
from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
RES = os.path.join(ROOT, 'android', 'app', 'src', 'main', 'res')
MASTER = os.path.join(ROOT, 'assets-src', 'icon-master.png')
SOURCE = os.path.join(ROOT, 'assets-src', 'icon-source.png')

SIZE = 2048
RADIUS = 280          # 底板圆角半径（从母版边缘拟合：y=100 处内缩约 67px）
EDGE = 8              # 底板边缘柔光宽度
DARK = (10, 10, 12)   # 深色底板（与 colors.xml icon_bg_dark 一致）
DENSITIES = {'mdpi': 1, 'hdpi': 1.5, 'xhdpi': 2, 'xxhdpi': 3, 'xxxhdpi': 4}


def is_mark(p):
    r, g, b = p[0], p[1], p[2]
    return g > r + 15 and g > b + 15


def mark_bbox(im):
    px = im.load()
    w, h = im.size
    mnx, mny, mxx, mxy = w, h, -1, -1
    for y in range(h):
        for x in range(w):
            if is_mark(px[x, y]):
                mnx = min(mnx, x); mxx = max(mxx, x)
                mny = min(mny, y); mxy = max(mxy, y)
    return (mnx, mny, mxx + 1, mxy + 1)


def build_master():
    """白底板 + 边缘柔光 + 原位置贴回标记，输出 2048 母版"""
    src = Image.open(SOURCE).convert('RGB')
    box = mark_bbox(src)
    print('mark bbox', box, 'w%%=%.2f h%%=%.2f' % ((box[2] - box[0]) / float(SIZE) * 100,
                                                  (box[3] - box[1]) / float(SIZE) * 100))

    # 底板：白 + 边缘一圈柔光（复刻母版的软边）
    base = Image.new('RGBA', (SIZE, SIZE), (255, 255, 255, 255))
    ring = Image.new('RGBA', (SIZE, SIZE), (0, 0, 0, 0))
    d = ImageDraw.Draw(ring)
    d.rounded_rectangle([0, 0, SIZE - 1, SIZE - 1], radius=RADIUS,
                        outline=(120, 122, 130, 90), width=EDGE)
    ring = ring.filter(ImageFilter.GaussianBlur(5))
    base = Image.alpha_composite(base, ring)

    # 标记：整块裁出来贴回原位（裁块周围是纯白，和白底板无缝）
    base.paste(src.crop(box), (box[0], box[1]))
    base = base.convert('RGB')
    os.makedirs(os.path.dirname(MASTER), exist_ok=True)
    base.save(MASTER, optimize=True)
    print('master ->', MASTER)
    return base, box


def resize(im, size, sharpen=False):
    out = im.resize((size, size), Image.LANCZOS)
    if sharpen:
        out = out.filter(ImageFilter.UnsharpMask(radius=1.0, percent=28, threshold=2))
    return out


def dark_tile(master):
    """把白底板换成近黑：只改无彩色像素（标记本身是彩色的，保持原样）"""
    im = master.convert('RGB')
    px = im.load()
    for y in range(SIZE):
        for x in range(SIZE):
            r, g, b = px[x, y]
            sat = max(r, g, b) - min(r, g, b)
            if sat < 12:                       # 白 / 柔光边缘
                v = min(r, g, b)
                k = (255 - v) / 255.0          # 0=白，越大越靠边缘阴影
                px[x, y] = (int(DARK[0] + k * 26), int(DARK[1] + k * 26), int(DARK[2] + k * 28))
    return im


def foreground(master, box, canvas):
    """108dp 画布里按 72dp 可视区等比放标记（与白底图标观感一致）"""
    vis = canvas * (72.0 / 108.0)
    left0 = (canvas - vis) / 2.0
    mw = (box[2] - box[0]) / float(SIZE) * vis
    mh = (box[3] - box[1]) / float(SIZE) * vis
    ml = (box[0] / float(SIZE)) * vis + left0
    mt = (box[1] / float(SIZE)) * vis + left0
    mark = master.crop(box).resize((int(round(mw)), int(round(mh))), Image.LANCZOS)
    out = Image.new('RGB', (canvas, canvas), (255, 255, 255))
    out.paste(mark, (int(round(ml)), int(round(mt))))
    return out


def mono_layer(master, box, canvas):
    """单色层：用饱和度当 alpha（边缘和底板白底自然淡出）"""
    vis = canvas * (72.0 / 108.0)
    left0 = (canvas - vis) / 2.0
    mw = int(round((box[2] - box[0]) / float(SIZE) * vis))
    mh = int(round((box[3] - box[1]) / float(SIZE) * vis))
    mark = master.crop(box).resize((mw, mh), Image.LANCZOS).convert('RGB')
    px = mark.load()
    alpha = Image.new('L', mark.size, 0)
    ap = alpha.load()
    for y in range(mh):
        for x in range(mw):
            r, g, b = px[x, y]
            sat = max(r, g, b) - min(r, g, b)
            ap[x, y] = min(255, int(sat / 45.0 * 255))
    out = Image.new('RGBA', (canvas, canvas), (255, 255, 255, 0))
    black = Image.new('RGBA', (mw, mh), (255, 255, 255, 255))
    out.paste(black, (int(round((box[0] / float(SIZE)) * vis + left0)),
                      int(round((box[1] / float(SIZE)) * vis + left0))), alpha)
    return out


def main():
    master, box = build_master()
    dark = dark_tile(master)

    for name, scale in DENSITIES.items():
        folder = os.path.join(RES, 'mipmap-' + name)
        if not os.path.isdir(folder):
            os.makedirs(folder)
        icon = int(round(48 * scale))
        fg = int(round(108 * scale))
        resize(master, icon, sharpen=True).save(os.path.join(folder, 'ic_launcher.png'), optimize=True)
        resize(dark, icon, sharpen=True).save(os.path.join(folder, 'ic_launcher_dark.png'), optimize=True)
        foreground(master, box, fg).save(os.path.join(folder, 'ic_launcher_foreground.png'), optimize=True)
        print(' ', name, icon, 'px')

    mono = mono_layer(master, box, 432)
    mono.save(os.path.join(RES, 'drawable-nodpi', 'ic_launcher_mono.png'), optimize=True)
    print('  nodpi mono 432 px')


if __name__ == '__main__':
    main()
