package com.possi.tvbox;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * 播放 / 暂停字形。
 *
 * 只画字形本身：播放 = 圆角三角，暂停 = 两根胶囊竖条。
 * 没有圆底、没有描边、没有文字 —— 底色由外面的焦点态负责。
 *
 * 造型上两条硬规矩（都是被截图挑过毛病才定下来的）：
 *   1. 暂停条必须是整颗胶囊（圆角 = 条宽一半），上下留足空 ——
 *      以前条高 1.12 倍字号 + 小圆角，看起来像上下被切平；
 *   2. 三角必须圆角 —— 尖角三角在深色底上像系统默认图标，
 *      圆角三角才有视频 App 的质感。圆角用「顶点处 quadTo 收弧」画。
 *
 * 暗影不用 Paint.shadowLayer：那玩意只有软件层才吃，而属性动画（alpha）
 * 会把 View 切成硬件层，两者一撞阴影直接丢、字形也跟着不见。
 * 这里改成「先画一遍深色错位的同一个字形」当影子，纯路径绘制，
 * 硬加速软加速都一样，任何芯片都不会翻车。
 */
public class PlayGlyph extends View {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final RectF bar = new RectF();
    private final float[] vx = new float[3];
    private final float[] vy = new float[3];

    private boolean playing;

    public PlayGlyph(Context c) {
        super(c);
        fill.setColor(0xFFFFFFFF);
        shadow.setColor(0x66000000);
        setWillNotDraw(false);
    }

    public void setPlaying(boolean on) {
        if (playing == on) return;
        playing = on;
        invalidate();
    }

    /**
     * 换字形颜色。焦点态下按钮底是白色圆盘，白字压白底等于消失，
     * 必须能把字形翻成深色。
     */
    public void setInk(int color) {
        if (fill.getColor() == color) return;
        fill.setColor(color);
        invalidate();
    }

    /** 白底上不需要投影，画出来只会像脏点 */
    public void setShadowOn(boolean on) {
        int want = on ? 0x66000000 : 0x00000000;
        if (shadow.getColor() == want) return;
        shadow.setColor(want);
        invalidate();
    }

    public boolean isPlaying() {
        return playing;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;
        /* 字形占画布 46%：四周各留 27%，影子有地方错开，
           暂停条也绝无可能碰到视图边界（用户一眼就能看出「被裁」） */
        float s = Math.min(w, h) * 0.46f;
        float d = getResources().getDisplayMetrics().density;
        float off = Math.max(1.5f, 2f * d);

        buildShape(cx, cy, s);
        shape.offset(off, off);
        canvas.drawPath(shape, shadow);
        shape.offset(-off, -off);
        canvas.drawPath(shape, fill);
    }

    /** 按当前播放态把 shape 填成三角或双条（以 cx,cy 为中心，s 为字高） */
    private void buildShape(float cx, float cy, float s) {
        shape.reset();
        if (playing) {
            /* 两根胶囊竖条：条宽 0.26s，高 1.0s，间距 0.34s。
               圆角取条宽一半 —— 整根就是一颗胶囊，头尾绝无平切感 */
            float bw = s * 0.26f;
            float bh = s;
            float gap = s * 0.34f;
            float r = bw / 2f;
            bar.set(cx - gap / 2f - bw, cy - bh / 2f, cx - gap / 2f, cy + bh / 2f);
            shape.addRoundRect(bar, r, r, Path.Direction.CW);
            bar.set(cx + gap / 2f, cy - bh / 2f, cx + gap / 2f + bw, cy + bh / 2f);
            shape.addRoundRect(bar, r, r, Path.Direction.CW);
        } else {
            /* 圆角三角：顶点按质心对齐（外接框居中会偏右），
               每个顶点沿两条邻边各退 r，再用 quadTo 过顶点收出圆弧 */
            float half = s * 0.62f;
            vx[0] = cx - half * 0.72f; vy[0] = cy - half;
            vx[1] = cx - half * 0.72f; vy[1] = cy + half;
            vx[2] = cx + half * 0.90f; vy[2] = cy;
            float r = s * 0.17f;
            for (int i = 0; i < 3; i++) {
                int prev = (i + 2) % 3, next = (i + 1) % 3;
                float d1x = vx[i] - vx[prev], d1y = vy[i] - vy[prev];
                float d2x = vx[next] - vx[i], d2y = vy[next] - vy[i];
                float l1 = (float) Math.sqrt(d1x * d1x + d1y * d1y);
                float l2 = (float) Math.sqrt(d2x * d2x + d2y * d2y);
                float p1x = vx[i] - d1x / l1 * r, p1y = vy[i] - d1y / l1 * r;
                float p2x = vx[i] + d2x / l2 * r, p2y = vy[i] + d2y / l2 * r;
                if (i == 0) shape.moveTo(p1x, p1y); else shape.lineTo(p1x, p1y);
                shape.quadTo(vx[i], vy[i], p2x, p2y);
            }
            shape.close();
        }
    }
}
