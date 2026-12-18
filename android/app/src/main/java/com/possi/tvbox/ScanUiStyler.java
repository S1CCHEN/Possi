package com.possi.tvbox;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * 网盘扫码层换皮：饭太硬的加固蜘蛛要登录百度/UC 网盘时，会自己弹一个
 * 纯二维码的 AlertDialog + 系统 Toast（黑底白码 + 底部一条长句子），
 * 和 Possi 的深色玻璃面板完全不搭。
 *
 * 这里不改蜘蛛逻辑（二维码、轮询登录、按返回取消都照旧），只轮询
 * WindowManagerGlobal 里新冒出来的窗口：
 *  1) 把蜘蛛 AlertDialog 的 custom 内容换成 Possi 风格的深玻璃卡片，
 *     原 ImageView 留着（GONE）并定时同步它上面的二维码位图，验证码刷新也不丢；
 *  2) 把蜘蛛那条「网盘源需使用百度网盘APP扫码登录（…Doh或DNS）」的
 *     系统 Toast 隐藏，文案揉进卡片里重新排版；
 *  3) 弹窗窗口本身保留，返回键依旧交给蜘蛛的 OnDismissListener 收尾。
 */
final class ScanUiStyler {

    /* 和播放器弹窗 / 网页 tokens 同一套：近黑半透 + 极细白描边 + 白字层级 */
    private static final int C_SHEET = 0xF21A1A1C;
    private static final int C_LINE = 0x26FFFFFF;
    private static final int C_PILL = 0x14FFFFFF;
    private static final int C_INK = 0xFFF4F4F6;
    private static final int C_INK2 = 0x99F4F4F6;
    private static final int C_INK3 = 0x66F4F4F6;
    private static final int C_QR_BG = 0xFFFFFFFF;

    private static final String TAG_CARD = "possi_scan_card";
    private static final String TAG_QR = "possi_scan_qr";
    private static final String TAG_TITLE = "possi_scan_title";
    private static final String TAG_SUB = "possi_scan_sub";
    private static final long WATCH_MS = 5 * 60 * 1000L;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static WeakReference<MainActivity> ACT;
    private static volatile long watchUntil = 0L;

    /* 蜘蛛 Toast 里写的网盘名（百度网盘 / UC浏览器 / …），用于卡片标题动态适配 */
    private static String provider = "";
    private static long providerAt = 0L;

    /* 记住当前装扮过的蜘蛛弹窗，用来同步二维码刷新 */
    private static WeakReference<ImageView> curOrig;
    private static WeakReference<ImageView> curQr;
    private static Drawable curDrawable;
    /* 有些蜘蛛二维码弹窗不是网盘登录，而是「扫码推送 Cookie / Token」（我的云盘配置等） */
    private static boolean tokenQrMode;
    private static String tokenQrTip = "";

    private ScanUiStyler() {
    }

    /** 蜘蛛调用开始前 arm 一下：之后 5 分钟内出现的扫码弹窗/提示都会被换皮 */
    static void arm(MainActivity a) {
        if (a != null) ACT = new WeakReference<>(a);
        provider = "";
        providerAt = 0L;
        watchUntil = SystemClock.uptimeMillis() + WATCH_MS;
        H.removeCallbacks(tick);
        H.postDelayed(tick, 120L);
    }

    private static final Runnable tick = new Runnable() {
        @Override
        public void run() {
            MainActivity a = ACT != null ? ACT.get() : null;
            boolean alive = a != null && !a.isFinishing() && !a.isDestroyed();
            boolean active = alive && stylePass();
            long now = SystemClock.uptimeMillis();
            if (alive && (active || now < watchUntil)) {
                H.postDelayed(tick, active ? 200L : 150L);
            } else {
                clearRefs();
            }
        }
    };

    private static void clearRefs() {
        curOrig = null;
        curQr = null;
        curDrawable = null;
        tokenQrMode = false;
        tokenQrTip = "";
    }

    /** 扫一轮窗口；返回 true 表示当前还有扫码弹窗/待隐藏的扫码 Toast */
    private static boolean stylePass() {
        List<View> views = new ArrayList<>();
        List<WindowManager.LayoutParams> params = new ArrayList<>();
        if (!readWindows(views, params)) return false;

        boolean active = false;
        /* 第一轮先处理 Toast：把网盘名（百度网盘 / UC浏览器…）先抠出来，卡片标题才能一次写对 */
        for (int i = 0; i < views.size(); i++) {
            View root = views.get(i);
            if (root == null) continue;
            WindowManager.LayoutParams lp = i < params.size() ? params.get(i) : null;
            int type = lp != null ? lp.type : 0;
            if (type == WindowManager.LayoutParams.TYPE_TOAST) {
                TextView tv = findToastText(root);
                if (tv != null) {
                    String s = String.valueOf(tv.getText());
                    if (isScanInstruction(s)) {
                        String p = extractProvider(s);
                        if (!p.isEmpty()) {
                            provider = p;
                            providerAt = SystemClock.uptimeMillis();
                        }
                        if (root.getAlpha() != 0f) root.setAlpha(0f);
                    } else if (root.getAlpha() != 0f) {
                        /* 蜘蛛弹出的其它系统 Toast（超时 / 提示等）也拦下来换成 Possi 浅色胶囊 */
                        root.setAlpha(0f);
                        if (s != null && !s.isEmpty()) {
                            MainActivity a = ACT != null ? ACT.get() : null;
                            if (a != null) PossiToast.show(a, s);
                        }
                    }
                }
            }
        }
        /* 第二轮处理 AlertDialog（带 android.R.id.custom 且有二维码 ImageView） */
        for (int i = 0; i < views.size(); i++) {
            View root = views.get(i);
            if (root == null) continue;
            WindowManager.LayoutParams lp = i < params.size() ? params.get(i) : null;
            int type = lp != null ? lp.type : 0;
            if (type == WindowManager.LayoutParams.TYPE_TOAST) continue;
            if (styleDialog(root)) active = true;
        }
        if (providerAt > 0 && SystemClock.uptimeMillis() - providerAt > 10000L) {
            provider = "";
            providerAt = 0L;
        }
        return active;
    }

    /** 从「网盘源需使用百度网盘APP扫码登录（…）」里取出「百度网盘」 */
    private static String extractProvider(String s) {
        if (s == null) return "";
        int i = s.indexOf("使用");
        if (i < 0) return "";
        int start = i + 2;
        int j = s.indexOf("APP", start);
        if (j <= start) j = s.indexOf("扫码", start);
        if (j <= start) j = s.indexOf("（", start);
        if (j <= start) return "";
        return s.substring(start, j).trim();
    }

    private static String curProvider() {
        if (providerAt <= 0) return "";
        if (SystemClock.uptimeMillis() - providerAt > 10000L) return "";
        return provider;
    }

    private static boolean readWindows(List<View> views, List<WindowManager.LayoutParams> params) {
        try {
            Class<?> c = Class.forName("android.view.WindowManagerGlobal");
            Object inst = c.getMethod("getInstance").invoke(null);
            Field fv = c.getDeclaredField("mViews");
            fv.setAccessible(true);
            Field fp = c.getDeclaredField("mParams");
            fp.setAccessible(true);
            Object vo = fv.get(inst);
            Object po = fp.get(inst);
            if (vo instanceof List) {
                for (Object o : (List<?>) vo) {
                    if (o instanceof View) views.add((View) o);
                }
            }
            if (po instanceof List) {
                for (Object o : (List<?>) po) {
                    if (o instanceof WindowManager.LayoutParams) {
                        params.add((WindowManager.LayoutParams) o);
                    }
                }
            }
            return !views.isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 在 Toast 视图树里找带非空文案的 TextView */
    private static TextView findToastText(View v) {
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            String s = cs == null ? "" : cs.toString();
            return s.isEmpty() ? null : (TextView) v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView t = findToastText(g.getChildAt(i));
                if (t != null) return t;
            }
        }
        return null;
    }

    /** 蜘蛛那条「网盘源需使用百度网盘APP扫码登录（…Doh或DNS）」——已写进卡片，不再重复弹 */
    private static boolean isScanInstruction(String s) {
        if (s == null) return false;
        if (s.contains("网盘源")) return true;
        return s.contains("使用") && s.contains("扫码")
                && (s.contains("APP") || s.contains("Doh") || s.contains("DNS"));
    }

    /** 装扮蜘蛛的二维码 AlertDialog；返回 true = 正在显示 */
    private static boolean styleDialog(View root) {
        View custom = null;
        try {
            custom = root.findViewById(android.R.id.custom);
        } catch (Throwable ignored) {
        }
        if (!(custom instanceof FrameLayout)) return false;

        View card = custom.findViewWithTag(TAG_CARD);
        ImageView orig = findOriginalQr((ViewGroup) custom);

        if (card == null) {
            if (orig == null) return false;
            Bitmap qr = grabBitmap(orig);
            if (qr == null) return false; // 还没量好/还没图，下一轮再来
            FrameLayout box = (FrameLayout) custom;
            String origText = collectOriginalText(box);
            tokenQrMode = isTokenQrText(origText);
            tokenQrTip = origText == null ? "" : origText.trim();
            injectCard(box, orig, qr);
            curOrig = new WeakReference<>(orig);
            curDrawable = orig.getDrawable();
            return true;
        }

        /* 已装扮过：二维码如果被蜘蛛刷新了，同步到我们的卡片上 */
        if (orig != null && orig.getDrawable() != curDrawable) {
            Bitmap fresh = grabBitmap(orig);
            if (fresh != null) {
                curDrawable = orig.getDrawable();
                ImageView mine = curQr != null ? curQr.get() : null;
                if (mine == null) {
                    View c = boxFindTag(card, TAG_QR);
                    if (c instanceof ImageView) mine = (ImageView) c;
                }
                if (mine != null) mine.setImageBitmap(fresh);
            }
        }
        updateCardTexts(card);
        return true;
    }

    private static String collectOriginalText(ViewGroup parent) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parent.getChildCount(); i++) {
            View c = parent.getChildAt(i);
            if (TAG_CARD.equals(c.getTag())) continue;
            collectTextDeep(c, sb);
        }
        return sb.toString();
    }

    private static void collectTextDeep(View v, StringBuilder sb) {
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null && cs.length() > 0) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(cs.toString().trim());
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectTextDeep(g.getChildAt(i), sb);
        }
    }

    /** 原弹窗自带「扫码推送 Cookie / Token」这类文案时，按授权语义排版，不要误写成网盘登录 */
    private static boolean isTokenQrText(String s) {
        if (s == null || s.isEmpty()) return false;
        return s.contains("Cookie") || s.contains("Token") || s.contains("推送");
    }

    /** 网盘名可能比卡片晚到几百毫秒（Toast 先/后顺序不定），到了就同步标题和副标题 */
    private static void updateCardTexts(View card) {
        if (tokenQrMode) return;
        String p = curProvider();
        View tv = boxFindTag(card, TAG_TITLE);
        if (tv instanceof TextView) {
            ((TextView) tv).setText(p.isEmpty() ? "扫码登录网盘" : ("用" + p + "扫码登录"));
        }
        View sv = boxFindTag(card, TAG_SUB);
        if (sv instanceof TextView) {
            ((TextView) sv).setText(p.isEmpty()
                    ? "打开手机网盘 APP 扫一扫，完成后自动播放"
                    : ("打开手机「" + p + "」扫一扫，完成后自动播放"));
        }
    }

    private static View boxFindTag(View root, String tag) {
        if (root.getTag() instanceof String && tag.equals(root.getTag())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = boxFindTag(g.getChildAt(i), tag);
                if (f != null) return f;
            }
        }
        return null;
    }

    private static ImageView findOriginalQr(ViewGroup parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View c = parent.getChildAt(i);
            if (TAG_CARD.equals(c.getTag())) continue;
            ImageView iv = findQrDeep(c);
            if (iv != null) return iv;
        }
        return null;
    }

    private static ImageView findQrDeep(View v) {
        if (v instanceof ImageView) {
            if (TAG_QR.equals(v.getTag())) return null;
            ImageView iv = (ImageView) v;
            if (iv.getDrawable() != null) return iv;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ImageView iv = findQrDeep(g.getChildAt(i));
                if (iv != null) return iv;
            }
        }
        return null;
    }

    private static Bitmap grabBitmap(ImageView iv) {
        Drawable d = iv.getDrawable();
        if (d instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b != null) return b;
        }
        int w = iv.getWidth();
        int h = iv.getHeight();
        if (w <= 0) w = iv.getMeasuredWidth();
        if (h <= 0) h = iv.getMeasuredHeight();
        if (w <= 0 || h <= 0) return null;
        try {
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            iv.draw(c);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /* ---------------------------- Possi 风格卡片 ---------------------------- */

    private static void injectCard(FrameLayout custom, ImageView orig, Bitmap qrBmp) {
        Context ctx = custom.getContext();
        float dp = ctx.getResources().getDisplayMetrics().density;

        /* 原内容全部隐藏（保留引用给蜘蛛继续刷新二维码） */
        for (int i = 0; i < custom.getChildCount(); i++) {
            View c = custom.getChildAt(i);
            if (!TAG_CARD.equals(c.getTag())) c.setVisibility(View.GONE);
        }
        custom.setBackground(null);
        View p = custom.getParent() instanceof View ? (View) custom.getParent() : null;
        for (int k = 0; k < 3 && p != null; k++) {
            p.setBackground(null);
            p = p.getParent() instanceof View ? (View) p.getParent() : null;
        }

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setTag(TAG_CARD);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(C_SHEET);
        bg.setCornerRadius(28f * dp);
        bg.setStroke(Math.max(1, Math.round(dp)), C_LINE);
        card.setBackground(bg);
        card.setPadding(Math.round(34f * dp), Math.round(30f * dp),
                Math.round(34f * dp), Math.round(26f * dp));
        card.setElevation(18f * dp);
        card.setMinimumWidth(Math.round(360f * dp));

        /* 小胶囊：扫码登录 */
        TextView pill = new TextView(ctx);
        pill.setText(tokenQrMode ? "扫码授权" : "扫码登录");
        pill.setTextColor(C_INK2);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        pill.setIncludeFontPadding(false);
        pill.setLetterSpacing(0.08f);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(C_PILL);
        pillBg.setCornerRadius(999f * dp);
        pillBg.setStroke(Math.max(1, Math.round(dp)), C_LINE);
        pill.setBackground(pillBg);
        pill.setPadding(Math.round(14f * dp), Math.round(6f * dp),
                Math.round(14f * dp), Math.round(6f * dp));
        card.addView(pill, lpWrap(0));

        /* 标题（网盘名稍后由 updateCardTexts 按 Toast 里的实际平台刷新） */
        TextView title = new TextView(ctx);
        title.setTag(TAG_TITLE);
        title.setText(tokenQrMode ? "扫码完成授权" : "扫码登录网盘");
        title.setTextColor(C_INK);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setIncludeFontPadding(false);
        title.setGravity(Gravity.CENTER);
        card.addView(title, lpWrap(Math.round(16f * dp)));

        /* 副标题 */
        TextView sub = new TextView(ctx);
        sub.setTag(TAG_SUB);
        sub.setText(tokenQrMode && !tokenQrTip.isEmpty()
                ? tokenQrTip : "打开手机网盘 APP 扫一扫，完成后自动播放");
        sub.setTextColor(C_INK2);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        sub.setIncludeFontPadding(false);
        sub.setGravity(Gravity.CENTER);
        card.addView(sub, lpWrap(Math.round(8f * dp)));

        /* 白色二维码盒：圆角 20dp，二维码保持原生分辨率附近 */
        FrameLayout qrBox = new FrameLayout(ctx);
        GradientDrawable qrBg = new GradientDrawable();
        qrBg.setColor(C_QR_BG);
        qrBg.setCornerRadius(20f * dp);
        qrBox.setBackground(qrBg);
        int qrPad = Math.round(16f * dp);
        qrBox.setPadding(qrPad, qrPad, qrPad, qrPad);
        int qrSize = Math.round(200f * dp);

        ImageView mine = new ImageView(ctx);
        mine.setTag(TAG_QR);
        mine.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mine.setImageBitmap(qrBmp);
        FrameLayout.LayoutParams qlp = new FrameLayout.LayoutParams(qrSize, qrSize, Gravity.CENTER);
        qrBox.addView(mine, qlp);
        curQr = new WeakReference<>(mine);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = Math.round(22f * dp);
        boxLp.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(qrBox, boxLp);

        /* 底部说明 */
        TextView hint = new TextView(ctx);
        hint.setText("扫码后自动开始播放 · 返回键取消");
        hint.setTextColor(C_INK3);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        hint.setIncludeFontPadding(false);
        hint.setGravity(Gravity.CENTER);
        card.addView(hint, lpWrap(Math.round(18f * dp)));

        TextView foot = new TextView(ctx);
        foot.setText("若久等无反应，按返回后重新点播放可重新生成二维码");
        foot.setTextColor(C_INK3);
        foot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        foot.setIncludeFontPadding(false);
        foot.setGravity(Gravity.CENTER);
        card.addView(foot, lpWrap(Math.round(7f * dp)));

        updateCardTexts(card);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        custom.addView(card, lp);
    }

    private static LinearLayout.LayoutParams lpWrap(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        return lp;
    }
}
