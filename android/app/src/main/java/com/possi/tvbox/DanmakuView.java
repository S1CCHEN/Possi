package com.possi.tvbox;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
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
 * - 时间轴：播放器每 200ms 同步一次进度，弹幕层自己用 uptimeMillis 在两次同步之间插值，
 *   每一帧用 postInvalidateOnAnimation 跟随 vsync 重绘 —— 不会每 200ms 跳一次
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
        long spawnPos;
    }

    private final List<Item> items = new ArrayList<>();
    private final List<Active> active = new ArrayList<>();
    private final long[] laneFreeAt = new long[MAX_LANES];
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private int cursor;
    /** 最近一次与播放器同步的进度，以及对应的 uptime 锚点 */
    private long positionMs;
    private long anchorUptime;
    private boolean playing = true;
    private boolean enabled = true;
    private float textSp = 17f;
    private float textPx = 30f;
    private float laneHeight;
    private int laneCount = 7;
    private int laneCursor = 0;
    /** 一颗弹幕横穿一屏的秒数（默认 12s） */
    private float speedSec = 12f;
    /** 不透明度百分比（30 / 50 / 70 / 85 / 100） */
    private int alphaPct = 100;
    /** 显示区域：弹幕最多占画面高度的百分比（30 / 50 / 75 / 100） */
    private int areaPct = 50;

    public DanmakuView(Context context) {
        super(context);
        textPaint.setStyle(Paint.Style.FILL);
        anchorUptime = SystemClock.uptimeMillis();
        setTextSizeSp(textSp);
    }

    /** 当前实际播放进度：两次 200ms 同步之间按系统时钟平滑外推 */
    private long livePositionMs() {
        if (!playing) return positionMs;
        return positionMs + Math.max(0L, SystemClock.uptimeMillis() - anchorUptime);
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
        laneHeight = Math.max(8f, textPx * 1.70f);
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
        seekTo(livePositionMs());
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
        laneCursor = 0;
    }

    private void recomputeCursor() {
        int i = 0;
        long from = Math.max(0L, livePositionMs() - 1500L);
        while (i < items.size() && items.get(i).time < from) i++;
        cursor = i;
    }

    /** 播放器推进度；发生跳变（快进/换集）时重算游标并清场，小幅变化只校准锚点 */
    public void setPosition(long ms) {
        long cur = livePositionMs();
        if (ms < cur - 1200L || ms > cur + 2600L) {
            seekTo(ms);
            return;
        }
        positionMs = ms;
        anchorUptime = SystemClock.uptimeMillis();
        if (!playing) invalidate();
    }

    private void seekTo(long ms) {
        positionMs = Math.max(0L, ms);
        anchorUptime = SystemClock.uptimeMillis();
        active.clear();
        resetLanes();
        recomputeCursor();
        invalidate();
    }

    public void setPlaying(boolean p) {
        if (playing == p) return;
        if (p) {
            anchorUptime = SystemClock.uptimeMillis();
            playing = true;
            if (enabled) postInvalidateOnAnimation();
        } else {
            positionMs = livePositionMs();
            anchorUptime = SystemClock.uptimeMillis();
            playing = false;
            invalidate();
        }
    }

    public void setDanmakuEnabled(boolean on) {
        enabled = on;
        setVisibility(on ? VISIBLE : GONE);
        if (on && playing) postInvalidateOnAnimation();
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

        long pos = livePositionMs();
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
            if (it.time > pos + 90L) break;
            if (it.time < pos - 2000L) { cursor++; continue; }
            float tw = textPaint.measureText(it.text);
            int lane = pickLane(pos);
            if (lane < 0) break;
            /* 同一轨道下一条要等上一条尾巴完全进屏并留出字距，否则密集弹幕会首尾贴在一起 */
            float gap = Math.max(68f, textPx * 1.45f);
            laneFreeAt[lane] = pos + (long) ((tw + gap) / speed) + 50L;
            Active a = new Active();
            a.item = it;
            a.lane = lane;
            a.width = tw;
            a.spawnPos = pos;
            active.add(a);
            cursor++;
        }

        /* 2. 淘汰已经走完的 */
        for (int i = active.size() - 1; i >= 0; i--) {
            Active a = active.get(i);
            float age = pos - a.spawnPos;
            float x = w - age * speed;
            if (x + a.width < 0) active.remove(i);
        }

        /* 3. 画：单次填充 + text shadow（硬件加速下走字形缓存） */
        int a255 = Math.round(255f * alphaPct / 100f);
        textPaint.setAlpha(a255);
        for (int i = 0; i < active.size(); i++) {
            Active a = active.get(i);
            float age = pos - a.spawnPos;
            if (age < 0) continue;
            float x = w - age * speed;
            if (x > w) continue;
            float y = top + a.lane * laneHeight + laneHeight * 0.68f;
            textPaint.setColor(a.item.color);
            canvas.drawText(a.item.text, x, y, textPaint);
        }

        /* 4. 跟随 vsync 请求下一帧；暂停/关闭后自然停止 */
        if (playing && enabled) postInvalidateOnAnimation();
    }

    private int pickLane(long time) {
        /* 轮转挑轨道：同屏稀疏时也铺开到不同行，不全都堆在最上面一行 */
        int n = laneCount;
        for (int k = 0; k < n; k++) {
            int i = (laneCursor + k) % n;
            if (laneFreeAt[i] <= time) {
                laneCursor = (i + 1) % n;
                return i;
            }
        }
        return -1;
    }
}