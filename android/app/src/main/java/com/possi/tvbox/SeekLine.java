package com.possi.tvbox;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * 播放器底部的进度线。
 *
 * 为什么不用 ProgressBar：ProgressBar 的横向样式在 1080p 电视上是一条很薄的
 * 直角方块，既不能给圆角，也没法控制线的粗细。
 *
 * 视觉分层（从下往上）：
 *   1. 轨道   —— 半透明白，压在玻璃面板上，不抢画面
 *   2. 缓冲段 —— 比轨道稍亮一档，让人知道「还能往前拖多少」
 *   3. 已播段 —— 柠檬绿渐变（跟主界面同一个强调色），圆角收口
 *   4. 光晕   —— 已播段外面套两层低透明度同色，模拟发光（不用 BlurMaskFilter，
 *               硬件层下会被忽略）
 *   5. 游标   —— 白芯 + 深色垫圈，亮画面暗画面都看得见
 *
 * 遥控聚焦到进度条时：轨道加粗、游标放大、光晕变强 —— 遥控器没有鼠标，
 * 只有「当前焦点在哪」这一条视觉线索，所以聚焦态必须一眼能认出来。
 */
public class SeekLine extends View {

    /* 轨道 / 缓冲 */
    private static final int C_TRACK = 0x24FFFFFF;
    private static final int C_TRACK_FOCUS = 0x47FFFFFF;
    private static final int C_BUF = 0x2EFFFFFF;

    /* 已播段：柠檬绿渐变，跟主界面的强调色一致（整屏只出现这一处彩色） */
    private static final int C_FILL_A = 0xFFB8FF4E;
    private static final int C_FILL_B = 0xFF6BE02C;
    private static final int C_GLOW = 0xFFA8F73C;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private final int trackH;

    private float ratio;      // 0..1 已播
    private float buffered;   // 0..1 已缓冲
    private boolean live;     // 直播：不画进度，只留一条轨道
    private boolean focused;  // 遥控焦点落在进度条上

    private LinearGradient fillGrad;
    private int gradW;

    public SeekLine(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        /* 5dp：细到不压画面，又足够在 3 米外看出「走了多少」。
           再细就成了一条发丝，电视上基本看不见；再粗就回到十年前那种笨进度条。 */
        trackH = Math.max(5, Math.round(5f * density));
        glowPaint.setStyle(Paint.Style.FILL);
        setWillNotDraw(false);
    }

    public void setRatio(float r) {
        if (r < 0f) r = 0f;
        if (r > 1f) r = 1f;
        if (Math.abs(r - ratio) < 0.0005f) return;
        ratio = r;
        invalidate();
    }

    public void setBuffered(float r) {
        if (r < 0f) r = 0f;
        if (r > 1f) r = 1f;
        if (buffered < ratio) buffered = ratio;
        if (Math.abs(r - buffered) < 0.002f) return;
        buffered = Math.max(r, ratio);
        invalidate();
    }

    public void setLive(boolean on) {
        if (live == on) return;
        live = on;
        invalidate();
    }

    public void setFocused(boolean on) {
        if (focused == on) return;
        focused = on;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w > 0 && w != gradW) {
            gradW = w;
            fillGrad = new LinearGradient(0f, 0f, w, 0f,
                    C_FILL_A, C_FILL_B, Shader.TileMode.CLAMP);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (fillGrad == null || gradW != w) {
            gradW = w;
            fillGrad = new LinearGradient(0f, 0f, w, 0f,
                    C_FILL_A, C_FILL_B, Shader.TileMode.CLAMP);
        }

        float cy = h / 2f;
        /* 聚焦时轨道加粗到 2 倍：遥控器焦点全靠这一眼认出来，差一点点都不够 */
        float r = (focused ? trackH * 2f : trackH) / 2f;

        /* 1. 轨道 */
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(focused ? C_TRACK_FOCUS : C_TRACK);
        rect.set(0f, cy - r, w, cy + r);
        canvas.drawRoundRect(rect, r, r, paint);

        if (live) return;

        /* 2. 缓冲段：只在比已播更长时才画，避免盖住已播段的圆角 */
        float bx = w * buffered;
        if (bx > 1f && buffered > ratio + 0.002f) {
            paint.setColor(C_BUF);
            rect.set(0f, cy - r, bx, cy + r);
            canvas.drawRoundRect(rect, r, r, paint);
        }

        /* 3+4. 已播段 + 一层很淡的外发光
           以前套两层光晕，1080p 上看是一坨发亮的绿雾，压住了画面。
           现在只留最外一层、透明度砍半，绿还是一眼能认出来，但不刺眼。 */
        float x = w * ratio;
        if (x > 0.5f) {
            float glowSpan = (focused ? 3.2f : 2.2f) * density;
            glowPaint.setColor((focused ? 0x33 : 0x1F) << 24 | (C_GLOW & 0x00FFFFFF));
            rect.set(0f, cy - r - glowSpan, x + glowSpan * 0.5f, cy + r + glowSpan);
            canvas.drawRoundRect(rect, r + glowSpan, r + glowSpan, glowPaint);

            paint.setShader(fillGrad);
            if (x <= r) {
                /* 刚开始播：宽度不足一个圆角，画圆比画圆角矩形干净 */
                canvas.drawCircle(x, cy, r, paint);
            } else {
                rect.set(0f, cy - r, x, cy + r);
                canvas.drawRoundRect(rect, r, r, paint);
            }
            paint.setShader(null);
        }

        /* 5. 游标：常态几乎不画（只一个小点），聚焦时才长成一个正经的圆 */
        float dotR = (focused ? 7.5f : 4.5f) * density;
        if (dotR > r * 3.4f) dotR = r * 3.4f;
        float dx = x;
        if (dx < dotR) dx = dotR;
        if (dx > w - dotR) dx = w - dotR;

        /* 暗影：亮画面上纯白圆点会糊掉，压一圈半透明黑垫住 */
        paint.setColor(0x59000000);
        canvas.drawCircle(dx, cy, dotR + (focused ? 3f : 1.2f) * density, paint);
        paint.setColor(0xFFFFFFFF);
        canvas.drawCircle(dx, cy, dotR, paint);
    }
}
