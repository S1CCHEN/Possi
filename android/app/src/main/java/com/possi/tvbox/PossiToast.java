package com.possi.tvbox;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/**
 * 原生层统一轻提示：复刻网页 #toast 的浅色胶囊
 * （rgba(238,238,240,.96) 底 + #17171a 字 + 底部居中 + 6.4rem 位置）。
 *
 * 以前原生活动里到处是系统 Toast.makeText，和网页的浅色胶囊完全是两幅面孔；
 * 播放器的「已自动切 IJK」「已加载字幕」等都走这里，扫码页的蜘蛛 Toast 也由
 * ScanUiStyler 拦下来转成这颗胶囊。
 */
public final class PossiToast {

    private static final int C_BG = 0xF2EEEEF0;
    private static final int C_INK = 0xFF17171A;
    /* 手机版：和首页底栏 / 搜索胶囊一致的液态玻璃胶囊（浅色 / 深色） */
    private static volatile boolean phoneStyle = false;
    private static volatile boolean darkStyle = false;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static WeakReference<View> currentView;
    private static WeakReference<ViewGroup> currentRoot;
    private static Runnable hideTask;

    private PossiToast() {
    }

    public static void setPhoneStyle(boolean phone, boolean dark) {
        phoneStyle = phone;
        darkStyle = dark;
    }

    public static void show(Activity act, String msg) {
        if (act == null || msg == null || msg.isEmpty()) return;
        if (act.isFinishing()) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            final Activity a = act;
            final String m = msg;
            H.post(new Runnable() {
                @Override
                public void run() {
                    show(a, m);
                }
            });
            return;
        }
        try {
            View rootView = act.findViewById(android.R.id.content);
            if (!(rootView instanceof ViewGroup)) return;
            final ViewGroup root = (ViewGroup) rootView;

            removeCurrent();

            final float dp = act.getResources().getDisplayMetrics().density;
            final int screenH = act.getResources().getDisplayMetrics().heightPixels;
            final int screenW = act.getResources().getDisplayMetrics().widthPixels;

            TextView tv = new TextView(act);
            tv.setText(msg);
            boolean phone = phoneStyle;
            int bgColor = phone ? (darkStyle ? 0xF0181A21 : 0xF2FFFFFF) : C_BG;
            int inkColor = phone ? (darkStyle ? 0xFFF3F3F5 : 0xFF0C0D10) : C_INK;
            int strokeColor = phone ? (darkStyle ? 0x24FFFFFF : 0x1F0C0D10) : 0;
            tv.setTextColor(inkColor);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setIncludeFontPadding(false);
            tv.setGravity(Gravity.CENTER);
            tv.setLineSpacing(0f, 1.16f);
            tv.setMaxLines(4);
            tv.setMaxWidth((int) (screenW * 0.86f));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(bgColor);
            bg.setCornerRadius(999f * dp);
            if (phone) bg.setStroke(Math.max(1, Math.round(dp)), strokeColor);
            tv.setBackground(bg);
            int padH = Math.round((phone ? 20f : 23f) * dp);
            int padV = Math.round((phone ? 12f : 11f) * dp);
            tv.setPadding(padH, padV, padH, padV);
            tv.setElevation((phone ? 18f : 14f) * dp);
            tv.setAlpha(0f);
            tv.setTranslationY(Math.round(22f * dp));

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            if (phone) {
                boolean landscape = act.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
                lp.bottomMargin = Math.round((landscape ? 56f : 108f) * dp);
            } else {
                lp.bottomMargin = Math.round(screenH * 0.108f); // 网页 6.4rem / 1080 ≈ 11.4%
            }
            root.addView(tv, lp);

            tv.animate().alpha(1f).translationY(0f).setDuration(180L).start();
            currentView = new WeakReference<>(tv);
            currentRoot = new WeakReference<>(root);

            final WeakReference<View> tvRef = new WeakReference<>(tv);
            final WeakReference<ViewGroup> rootRef = new WeakReference<>(root);
            if (hideTask != null) H.removeCallbacks(hideTask);
            hideTask = new Runnable() {
                @Override
                public void run() {
                    final View v = tvRef.get();
                    final ViewGroup r = rootRef.get();
                    if (v == null) return;
                    v.animate().alpha(0f).translationY(Math.round(14f * dp)).setDuration(220L)
                            .withEndAction(new Runnable() {
                                @Override
                                public void run() {
                                    if (r != null) r.removeView(v);
                                    View cur = currentView != null ? currentView.get() : null;
                                    if (cur == v) currentView = null;
                                }
                            }).start();
                }
            };
            H.postDelayed(hideTask, 2200L);
        } catch (Throwable ignored) {
        }
    }

    private static void removeCurrent() {
        if (hideTask != null) {
            H.removeCallbacks(hideTask);
            hideTask = null;
        }
        View old = currentView != null ? currentView.get() : null;
        ViewGroup root = currentRoot != null ? currentRoot.get() : null;
        if (old != null && root != null) {
            try {
                old.animate().cancel();
                root.removeView(old);
            } catch (Throwable ignored) {
            }
        }
        currentView = null;
        currentRoot = null;
    }
}
