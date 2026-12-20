package com.possi.tvbox;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Possi · 弹幕层
 *
 * 压在 PlayerView 之上的一层极简「滚动弹幕」：
 * - 轨道数按「显示区域占比」动态计算（字号 × 1.6 为一行高，最多 16 行）
 * - 每条轨道记录上一颗弹幕尾巴完全进屏的时间，空出来才放下一个，避免叠字
 * - 时间轴完全跟播放器走（Activity 每 200ms 推一次 setPosition），暂停 / 快进 / 换集都自动对齐
 * - 匀速滚动（按屏宽归一），长弹幕自然占用轨道更久，不会追尾
 * - 只画一遍带阴影填充文字（不再描边两次）：描边会走字形轮廓三角化，一屏几十条时 GPU 很吃紧
 */
public class DanmakuView extends View {

    public static class Item {
        public long time;      // ms
        public String text;
        public int color = Color.WHITE;
    }

    private static final int MAX_LANES = 16;
    private static class Active {
        Item item;
        int lane;
        float width;
    }

    private final List<Item> items = new ArrayList<>();
    private final List<Active> active = new ArrayList<>();
    private final long[] laneFreeAt = new long[MAX_LANES];
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private int cursor;
    private long positionMs;
    private boolean playing = true;
    private boolean enabled = true;
    private float textSp = 17f;
    private float textPx = 30f;
    private float laneHeight;
    private int laneCount = 7;
    /** 一颗弹幕横穿一屏的秒数（默认 12s） */
    private float speedSec = 12f;
    /** 不透明度百分比（30 / 50 / 70 / 85 / 100） */
    private int alphaPct = 100;
    /** 显示区域：弹幕最多占画面高度的百分比（30 / 50 / 75 / 100） */
    private int areaPct = 50;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            invalidate();
            if (playing && enabled) handler.postDelayed(this, 16L);
        }
    };

    public DanmakuView(Context context) {
        super(context);
        textPaint.setStyle(Paint.Style.FILL);
        setTextSizeSp(textSp);
    }

    private void applyPaint() {
        float px = textPx;
        textPaint.setTextSize(px);
        int a = Math.round(255f * alphaPct / 100f);
        textPaint.setAlpha(a);
        /* 阴影只让文字在亮画面上也能看清；用 text shadow 走字形缓存，比 stroke 描边便宜得多 */
        textPaint.setShadowLayer(Math.max(2.5f, px * 0.085f), 0f, Math.max(1f, px * 0.055f),
                Color.argb(Math.round(a * 0.80f), 0, 0, 0));
    }

    /** 弹幕字号（sp）。改字号会重算轨道高度，已在飞的弹幕清掉，避免新旧字号混在一屏 */
    public void setTextSizeSp(float sp) {
        if (sp <= 0) sp = 17f;
        textSp = sp;
        textPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp,
                getResources().getDisplayMetrics());
        laneHeight = Math.max(8f, textPx * 1.60f);
        applyPaint();
        active.clear();
        resetLanes();
        recomputeCursor();
        invalidate();
    }

    /** 载入一批弹幕（自动按时间排序） */
    public void setItems(List<Item> list) {
        items.clear();
        if (list != null) items.addAll(list);
        Collections.sort(items, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return Long.compare(a.time, b.time);
            }
        });
        seekTo(positionMs);
    }

    public int count() {
        return items.size();
    }

    public void clear() {
        items.clear();
        active.clear();
        cursor = 0;
        resetLanes();
        invalidate();
    }

    private void resetLanes() {
        for (int i = 0; i < MAX_LANES; i++) laneFreeAt[i] = 0L;
    }

    private void recomputeCursor() {
        int i = 0;
        long from = Math.max(0L, positionMs - 1500L);
        while (i < items.size() && items.get(i).time < from) i++;
        cursor = i;
    }

    /** 播放器推进度；发生跳变（快进/换集）时重算游标并清场 */
    public void setPosition(long ms) {
        if (ms < positionMs - 1200L || ms > positionMs + 2600L) {
            seekTo(ms);
            return;
        }
        positionMs = ms;
        if (!playing) invalidate();
    }

    private void seekTo(long ms) {
        positionMs = ms;
        active.clear();
        resetLanes();
        recomputeCursor();
        invalidate();
    }

    public void setPlaying(boolean p) {
        if (playing == p) return;
        playing = p;
        handler.removeCallbacks(ticker);
        if (p && enabled) handler.post(ticker);
        else invalidate();
    }

    public void setDanmakuEnabled(boolean on) {
        enabled = on;
        setVisibility(on ? VISIBLE : GONE);
        handler.removeCallbacks(ticker);
        if (on) handler.post(ticker);
        else invalidate();
    }

    public boolean isDanmakuEnabled() {
        return enabled;
    }

    /** 一颗弹幕横穿一屏要几秒：越短越快 */
    public void setSpeedSec(float sec) {
        if (sec < 4f) sec = 4f;
        if (sec > 30f) sec = 30f;
        speedSec = sec;
        invalidate();
    }

    /** 不透明度 30~100 */
    public void setAlphaPct(int pct) {
        if (pct < 20) pct = 20;
        if (pct > 100) pct = 100;
        alphaPct = pct;
        applyPaint();
        invalidate();
    }

    /** 显示区域：弹幕最多占画面高度的百分比 */
    public void setAreaPct(int pct) {
        if (pct < 20) pct = 20;
        if (pct > 100) pct = 100;
        if (areaPct == pct) return;
        areaPct = pct;
        laneCount = 0; // 下一帧按新的区域重算轨道
        active.clear();
        resetLanes();
        recomputeCursor();
        invalidate();
    }

    public void release() {
        handler.removeCallbacks(ticker);
        active.clear();
        items.clear();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!enabled) return;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float top = h * 0.055f;
        float avail = Math.max(laneHeight, h * (areaPct / 100f) - top);
        int wantLanes = Math.max(1, Math.min(MAX_LANES, (int) (avail / laneHeight)));
        if (wantLanes != laneCount) {
            laneCount = wantLanes;
            active.clear();
            resetLanes();
            recomputeCursor();
        }

        float speed = Math.max(0.02f, w / Math.max(4f, speedSec) / 1000f);   // px / ms

        /* 1. 补放新弹幕 */
        int guard = 0;
        while (cursor < items.size() && guard++ < 30) {
            Item it = items.get(cursor);
            if (it.time > positionMs + 90L) break;
            if (it.time < positionMs - 6000L) { cursor++; continue; }
            float tw = textPaint.measureText(it.text);
            int lane = pickLane(positionMs);
            if (lane < 0) break;
            /* 同一轨道下一条要等上一条尾巴完全进屏并留出字距，否则密集弹幕会首尾贴在一起 */
            float gap = Math.max(48f, textPx * 1.15f);
            laneFreeAt[lane] = positionMs + (long) ((tw + gap) / speed) + 30L;
            Active a = new Active();
            a.item = it;
            a.lane = lane;
            a.width = tw;
            active.add(a);
            cursor++;
        }

        /* 2. 淘汰已经走完的 */
        for (int i = active.size() - 1; i >= 0; i--) {
            Active a = active.get(i);
            float age = positionMs - a.item.time;
            float x = w - age * speed;
            if (x + a.width < 0) active.remove(i);
        }

        /* 3. 画：单次填充 + text shadow（硬件加速下走字形缓存） */
        int a255 = Math.round(255f * alphaPct / 100f);
        textPaint.setAlpha(a255);
        for (int i = 0; i < active.size(); i++) {
            Active a = active.get(i);
            float age = positionMs - a.item.time;
            if (age < 0) continue;
            float x = w - age * speed;
            if (x > w) continue;
            float y = top + a.lane * laneHeight + laneHeight * 0.68f;
            textPaint.setColor(a.item.color);
            canvas.drawText(a.item.text, x, y, textPaint);
        }
    }

    private int pickLane(long time) {
        for (int i = 0; i < laneCount; i++) {
            if (laneFreeAt[i] <= time) return i;
        }
        return -1;
    }
}