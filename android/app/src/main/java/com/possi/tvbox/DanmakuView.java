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
 * - 7 条轨道，每条记录「上一颗弹幕尾巴离开右边缘的时间」，空出来才放下一个，避免叠字
 * - 时间轴完全跟播放器走（Activity 每 200ms 推一次 setPosition），暂停 / 快进 / 换集都自动对齐
 * - 匀速滚动（像素/毫秒固定），长弹幕自然占用轨道更久，不会追尾
 */
public class DanmakuView extends View {

    public static class Item {
        public long time;      // ms
        public String text;
        public int color = Color.WHITE;
    }

    private static final int LANES = 7;
    /** 滚动速度：每毫秒走多少像素（按屏宽归一，1280 宽约 0.16px/ms，一颗弹幕横穿约 8 秒） */
    private static final float SPEED_RATIO = 0.000125f;
    private static final long LEAD_MS = 90L;

    private static class Active {
        Item item;
        int lane;
        float width;
    }

    private final List<Item> items = new ArrayList<>();
    private final List<Active> active = new ArrayList<>();
    private final long[] laneFreeAt = new long[LANES];
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private int cursor;
    private long positionMs;
    private boolean playing = true;
    private boolean enabled = true;
    private float textSp = 17f;
    private float laneHeight;
    /** 一颗弹幕横穿一屏的秒数（参考设计里的「速度」，默认 12s） */
    private float speedSec = 12f;
    /** 不透明度百分比（30 / 50 / 70 / 80 / 100） */
    private int alphaPct = 100;
    /** 显示区域：弹幕最多占画面高度的百分之多少（50 / 75 / 100） */
    private int areaPct = 50;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            invalidate();
            if (playing && enabled) handler.postDelayed(this, 33L);
        }
    };

    public DanmakuView(Context context) {
        super(context);
        textPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(0xB3000000);
        setTextSizeSp(textSp);
    }

    /**
     * 弹幕字号（sp）。设置 · 高级 · 弹幕字号 会调到这里。
     * 改字号要重算轨道高度，已经在飞的弹幕一并清掉 —— 否则新旧字号混在一屏里会错位。
     */
    public void setTextSizeSp(float sp) {
        if (sp <= 0) sp = 17f;
        textSp = sp;
        float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp,
                getResources().getDisplayMetrics());
        textPaint.setTextSize(px);
        strokePaint.setTextSize(px);
        strokePaint.setStrokeWidth(Math.max(2.5f, px * 0.15f));
        laneHeight = px * 1.85f;
        active.clear();
        for (int i = 0; i < laneFreeAt.length; i++) laneFreeAt[i] = 0;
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
        for (int i = 0; i < LANES; i++) laneFreeAt[i] = 0L;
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
        int i = 0;
        while (i < items.size() && items.get(i).time < ms) i++;
        cursor = i;
        invalidate();
    }

    public void setPlaying(boolean p) {
        if (playing == p) return;
        playing = p;
        handler.removeCallbacks(ticker);
        if (p) handler.post(ticker);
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
        invalidate();
    }

    /** 显示区域：弹幕最多占画面高度的百分比 */
    public void setAreaPct(int pct) {
        if (pct < 30) pct = 30;
        if (pct > 100) pct = 100;
        areaPct = pct;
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

        float speed = Math.max(0.02f, w / Math.max(4f, speedSec) / 1000f);   // px / ms
        float top = h * 0.055f;
        float laneH = Math.min(laneHeight, (h * (areaPct / 100f)) / LANES);

        /* 1. 补放新弹幕 */
        int guard = 0;
        while (cursor < items.size() && guard++ < 24) {
            Item it = items.get(cursor);
            if (it.time > positionMs + LEAD_MS) break;
            if (it.time < positionMs - 6000L) { cursor++; continue; }
            float tw = textPaint.measureText(it.text);
            int lane = pickLane(positionMs);
            if (lane < 0) break;
            laneFreeAt[lane] = positionMs + (long) (tw / speed) + 60L;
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

        /* 3. 画 */
        int a255 = Math.round(255f * alphaPct / 100f);
        strokePaint.setAlpha(Math.round(a255 * 0.70f));
        for (int i = 0; i < active.size(); i++) {
            Active a = active.get(i);
            float age = positionMs - a.item.time;
            if (age < 0) continue;
            float x = w - age * speed;
            if (x > w) continue;
            float y = top + a.lane * laneH + laneH * 0.66f;
            textPaint.setColor(a.item.color);
            textPaint.setAlpha(a255);
            canvas.drawText(a.item.text, x, y, strokePaint);
            canvas.drawText(a.item.text, x, y, textPaint);
        }
    }

    private int pickLane(long time) {
        for (int i = 0; i < LANES; i++) {
            if (laneFreeAt[i] <= time) return i;
        }
        return -1;
    }
}
