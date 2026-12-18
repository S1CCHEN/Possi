package com.possi.tvbox;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * Possi · 无限可能
 * 全屏 WebView 承载 web/ 下的电视端 UI；遥控按键交给页面里的焦点引擎处理。
 * 页面通过 window.PossiNative 调用原生能力：
 *   httpGet(url, ua, timeout)        源仓库 / 苹果CMS 接口（绕过 CORS）
 *   webdav(url, user, pass, depth)   WebDAV PROPFIND
 *   play(url, title, headers)        Media3 内置播放器
 *   playerInfo()                     播放器版本
 */
public class MainActivity extends Activity {

    private static final String START_URL = "file:///android_asset/web/index.html";
    /** 调试用：adb shell am start -n com.possi.tvbox/.MainActivity -e startUrl "file:///android_asset/web/index.html?nosplash=1&open=settings" */
    private static final String EXTRA_START_URL = "startUrl";

    private WebView webView;
    /** 播放器要切集数 / 拉下一集时得回到页面里问蜘蛛，这里留一个静态入口 */
    static MainActivity INSTANCE;
    /** 直播播放器请求码：选完直播源回来要通知页面重新拉频道 */
    private static final int REQ_LIVE = 1001;

    /** 给 PlayerActivity 用：在页面里跑一段 JS（切集数、续播都走它） */
    static void evalJs(final String js) {
        final MainActivity a = INSTANCE;
        if (a == null || a.webView == null) return;
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    a.webView.evaluateJavascript(js, null);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** PlayerActivity 彻底播不出来时回调：让页面按片名自动聚搜其他源 */
    static void notifyPlayError(final String title, final String ep, final String site) {
        MainActivity a = INSTANCE;
        if (a == null) return;
        try {
            evalJs("window.__possiPlayError&&window.__possiPlayError("
                    + org.json.JSONObject.quote(title == null ? "" : title) + ","
                    + org.json.JSONObject.quote(ep == null ? "" : ep) + ","
                    + org.json.JSONObject.quote(site == null ? "" : site) + ");");
        } catch (Throwable ignored) {
        }
    }

    /** 页面设置（图片缓存开关 / 开机自启）。跟 web 的 localStorage 分开存，
     *  因为开机自启要在 Activity 起来之前就能读到。BootReceiver 也要读，所以不加 private。 */
    static final String PREFS_SETTINGS = "possi_settings";
    /** 播放进度（继续观看）。由 PlayerActivity 写、页面读，键名两边必须一致。 */
    static final String PREFS_RESUME = "possi_resume";

    /** 递归统计目录大小，返回 [字节数, 文件数] */
    static long[] dirSize(File dir) {
        long bytes = 0;
        long count = 0;
        if (dir == null || !dir.exists()) return new long[]{0, 0};
        File[] files = dir.listFiles();
        if (files == null) return new long[]{0, 0};
        for (int i = 0; i < files.length; i++) {
            if (files[i].isDirectory()) {
                long[] sub = dirSize(files[i]);
                bytes += sub[0];
                count += sub[1];
            } else {
                bytes += files[i].length();
                count++;
            }
        }
        return new long[]{bytes, count};
    }

    /** 清空目录内容但保留目录本身 */
    static void deleteChildren(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (int i = 0; i < files.length; i++) {
            if (files[i].isDirectory()) deleteChildren(files[i]);
            files[i].delete();
        }
    }

    /** 删掉 mtime 早于 cut 的文件（缓存保留天数用） */
    static void trimDir(File dir, long cut) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (int i = 0; i < files.length; i++) {
            if (files[i].isDirectory()) trimDir(files[i], cut);
            else if (files[i].lastModified() < cut) files[i].delete();
        }
    }
    /** 冷启动启动图（黑底 + Logo），页面首帧画好后淡出 */
    private View splashView;

    /* ===== 详情页左上角的预览小窗（2026-10-30） =====
       Android WebView 自己播不了 m3u8，所以详情页那块 16:9 预览窗不放在网页里，
       而是叠一层原生 ExoPlayer 小窗在 WebView 上面：
       位置 / 尺寸由页面用 getBoundingClientRect 量好传进来（previewStart / previewRect），
       离开详情页或进全屏播放器时 previewStop 释放。小窗不吃触摸，手势照旧落到 WebView。 */
    private FrameLayout previewBox;
    private androidx.media3.ui.PlayerView previewView;
    private ExoPlayerCore previewCore;
    /** 当前小窗正在播的地址 + 起播点：同一个源只是挪了位置时不重建播放器 */
    private String previewSource = "";
    private String previewHeadersRaw = "";
    private long previewSourceStart = 0;
    /** 小窗最后起播的地址 + 起播点：排查「预览是不是从上次进度开始」时用 */
    static volatile String PREVIEW_DEBUG = "";
    /** 全屏播放器点返回时交过来的那个播放器（同一个进程，画面 / 声音不用重拉流）；
        页面那边接住（previewAdopt）之后就转给 previewHanded，这里清空 */
    static volatile androidx.media3.common.Player HANDOFF_PLAYER;
    /** 详情小窗点全屏时反向交给 PlayerActivity 的同一个播放器 */
    static volatile androidx.media3.common.Player FULL_HANDOFF_PLAYER;
    private androidx.media3.common.Player previewHanded;
    /** 最近一次交给全屏播放器的地址/请求头：交回小窗后再次全屏、续播记录都要用 */
    private String lastPlayedUrl = "";
    private String lastPlayedHeaders = "";
    /** 从详情进了全屏播放器、等它退场：回来时即使没有接棒也要通知页面收尾 */
    private boolean awaitingPlayerReturn = false;

    /** 冷启动启动图：和 web/css/boot.css 的开屏页同构。
     *
     *  以前这里只有一张孤立的 Logo（黑底 + 居中大图），而 web 开屏是
     *  「Logo + Possi + 无限可能 + 加载环 + 状态文字」—— 于是打开 App 会先闪一下
     *  大 Logo，再跳到完整的开屏页，观感是"闪了两次、还少了一半元素"。
     *
     *  现在原生这层就把元素补齐，JS 首帧接管时两层视觉完全一致，淡出无缝。
     *  所有尺寸都按 web 开屏的基准换算：1rem = 屏宽 × 1% = 屏宽/100
     *  （web 的 boot.css 里已固定成 --brem = 屏宽/100，不再受 fit() 改根字号影响），
     *  boot.css 里的数值直接乘过来，改 web 端只要同步改这里的数字。
     */
    private View buildSplash() {
        final FrameLayout splash = new FrameLayout(this);
        splash.setBackgroundColor(Color.BLACK);
        /* 尺寸必须等布局完成后再算：onCreate 里 getResources().getDisplayMetrics()
           拿到的是「主屏」尺寸，而某些机型/模拟器上应用窗口落在另一块屏
           （MuMu 实测主屏 1920×1080、应用窗口 1600×900），用主屏宽度算 rem
           会让整个开屏偏大一档、位置上飘，和 web 那层对不齐。 */
        splash.post(new Runnable() {
            @Override
            public void run() {
                int w = splash.getWidth();
                int h = splash.getHeight();
                if (w <= 0 || h <= 0) return;
                splash.addView(buildSplashContent(w, h), new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
            }
        });
        return splash;
    }

    /** 按实际窗口尺寸填充开屏内容；rem 基准与 web 开屏一致（屏宽/100，见 boot.css 的 --brem）。
     *
     *  间距不是照抄 boot.css 的 rem 值：Android 的字体度量比 CSS 行高小，
     *  同字号下每行都矮一点，累积到状态文字能偏 50px（1600×900 实测），
     *  交接时肉眼能看到文字往下掉一下。下面几个 topMargin 是按实测差值补过的
     *  （word +11px / slogan +13px / ring +19px / status +7px 换算成 rem），
     *  如果改了 web 端的字号，这几个数要重新量。
     */
    private View buildSplashContent(int wpx, int hpx) {
        FrameLayout box = new FrameLayout(this);
        /* 2026-10-31：整体放大到 120%（用户要求「开屏还是有点小」）。
           所有尺寸都乘在这个 rem 上，改这一个数就整体缩放；
           web 端 boot.css 的 --brem 必须同步改成 屏宽/100。 */
        float rem = wpx * 0.01f;

        /* 背景绿光晕：对齐 web 的 .boot-glow（62.4rem 径向渐变）。
           不加这层的话，web 开屏接管的瞬间背景会突然亮起一圈。 */
        int glowPx = Math.round(62.4f * rem);
        SplashGlow glow = new SplashGlow(this);
        box.addView(glow, new FrameLayout.LayoutParams(glowPx, glowPx, Gravity.CENTER));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        /* Logo：11.76rem 方框 + FIT_CENTER（图是 1024 方图，画面只占中间 52%，
           和 web 里 img 撑满 .boot-logo-wrap 的表现一致） */
        int logoPx = Math.round(11.76f * rem);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.splash_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        col.addView(logo, new LinearLayout.LayoutParams(logoPx, logoPx));

        /* 字标 Possi：3.144rem / 600 / 字距 .23em
           行高锁成 line-height:1（＝字号），和 web 的 .boot-word 一致。
           Android TextView 的高度由字体度量决定，通常比 CSS 行高小 15~20%，
           不锁的话下面每个元素的起点都会往上飘 —— 实测累积到状态文字偏了 47px。 */
        int wordLine = Math.round(3.144f * rem);
        TextView word = new TextView(this);
        word.setText("Possi");
        word.setTextColor(0xFFF5F5F7);
        word.setTextSize(TypedValue.COMPLEX_UNIT_PX, 3.144f * rem);
        word.setTypeface(Typeface.DEFAULT_BOLD);
        word.setLetterSpacing(0.23f);
        word.setIncludeFontPadding(false);
        word.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lpWord = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, wordLine);
        lpWord.topMargin = Math.round(2.45f * rem);
        /* 字距会加在每个字（含最后一个）后面，整体看起来右偏 ——
           和 web 的 padding-left 补偿同样处理 */
        lpWord.leftMargin = Math.round(0.23f * 3.144f * rem);
        col.addView(word, lpWord);

        /* 副标 无限可能：1.104rem / 字距 .52em / #6E6E76，行高继承 body 的 1.4 */
        TextView slogan = new TextView(this);
        slogan.setText("无限可能");
        slogan.setTextColor(0xFF6E6E76);
        slogan.setTextSize(TypedValue.COMPLEX_UNIT_PX, 1.104f * rem);
        slogan.setLetterSpacing(0.52f);
        slogan.setIncludeFontPadding(false);
        slogan.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lpSlogan = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Math.round(1.4f * 1.104f * rem));
        lpSlogan.topMargin = Math.round(2.12f * rem);
        lpSlogan.leftMargin = Math.round(0.52f * 1.104f * rem);
        col.addView(slogan, lpSlogan);

        /* 加载环：2.94rem，环粗 .216rem，转起来 */
        int ringPx = Math.round(2.94f * rem);
        SplashRing ring = new SplashRing(this, Math.max(2f, 0.216f * rem));
        LinearLayout.LayoutParams lpRing = new LinearLayout.LayoutParams(ringPx, ringPx);
        lpRing.topMargin = Math.round(5.27f * rem);
        lpRing.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(ring, lpRing);

        /* 状态文字：1.08rem / 字距 .14em / #73737B，行高同样按 1.4 锁死 */
        TextView status = new TextView(this);
        status.setText("正在加载组件…");
        status.setTextColor(0xFF73737B);
        status.setTextSize(TypedValue.COMPLEX_UNIT_PX, 1.08f * rem);
        status.setLetterSpacing(0.14f);
        status.setIncludeFontPadding(false);
        status.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lpStatus = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Math.round(1.4f * 1.08f * rem));
        lpStatus.topMargin = Math.round(1.91f * rem);
        lpStatus.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(status, lpStatus);

        box.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        /* 整体位置：web 的 .boot-center 有 margin-top: -3.5vh，但 web 是把
           center + foot 两个 flex 块一起居中，原生是一整块居中，两者重心不同。
           按实测差补到 -0.72%（1600×900 上差 25px，换算成屏高比例），
           交接瞬间内容才不跳。 */
        col.setTranslationY(-hpx * 0.0072f);
        return box;
    }

    /** 开屏背景绿光晕：对齐 web 的 .boot-glow
     *  radial-gradient(circle, rgba(99,222,51,.13) 0%, rgba(99,222,51,.045) 38%, rgba(99,222,51,0) 68%) */
    private static class SplashGlow extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        SplashGlow(Context c) {
            super(c);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            float r = Math.min(w, h) / 2f;
            if (r <= 0) return;
            paint.setShader(new RadialGradient(w / 2f, h / 2f, r,
                    new int[]{0x2163DE33, 0x0B63DE33, 0x0063DE33},
                    new float[]{0f, 0.38f, 0.68f}, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas cv) {
            if (paint.getShader() == null) return;
            cv.drawCircle(getWidth() / 2f, getHeight() / 2f,
                    Math.min(getWidth(), getHeight()) / 2f, paint);
        }
    }

    /** 开屏加载环：对齐 web 的 .boot-spinner —— 13% 白底环 + 绿色 3/4 弧 + 亮绿光点，顺时针转 */
    private static class SplashRing extends View {
        private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float stroke;
        private float deg;

        SplashRing(Context c, float strokePx) {
            super(c);
            stroke = strokePx;
            base.setStyle(Paint.Style.STROKE);
            base.setStrokeWidth(strokePx);
            base.setColor(0x21FFFFFF);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeWidth(strokePx);
            arc.setStrokeCap(Paint.Cap.ROUND);
            arc.setColor(0xFF63DE33);
            dot.setStyle(Paint.Style.FILL);
            dot.setColor(0xFFA8F73C);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f - stroke / 2f;
            if (r <= 0) return;
            cv.drawCircle(cx, cy, r, base);
            RectF box = new RectF(cx - r, cy - r, cx + r, cy + r);
            cv.drawArc(box, deg, 250f, false, arc);
            double a = Math.toRadians(deg);
            cv.drawCircle(cx + (float) Math.cos(a) * r, cy + (float) Math.sin(a) * r,
                    Math.max(1.5f, stroke * 0.95f), dot);
            deg += 2.6f;
            if (deg > 360f) deg -= 360f;
            postInvalidateOnAnimation();
        }
    }

    private void hideSplash() {
        final View v = splashView;
        if (v == null) return;
        splashView = null;
        v.animate().alpha(0f).setDuration(240).setListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (v.getParent() instanceof ViewGroup) {
                    ((ViewGroup) v.getParent()).removeView(v);
                }
            }
        }).start();
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        INSTANCE = this;
        /* 极米这类机器 logcat 是关的，崩溃栈只能自己落盘：
           adb shell run-as com.possi.tvbox cat files/crash.txt */
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    java.io.PrintWriter w = new java.io.PrintWriter(
                            new java.io.File(getFilesDir(), "crash.txt"));
                    w.println(new java.util.Date().toString() + "  thread=" + t.getName());
                    e.printStackTrace(w);
                    w.close();
                } catch (Throwable ignored) {
                }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        goFullscreen();
        SpiderHost.attach(this);
        ProxyServer.start();
        /* 安全 DNS（DoH）：必须在蜘蛛宿主开始发请求之前装好全局 ProxySelector */
        try {
            Doh.init(this);
        } catch (Throwable ignored) {
        }
        /* P2P 直播引擎：用户上一次开启过就随启动拉起，否则按需启动 */
        try {
            if (P2PEngine.enabled(this)) P2PEngine.start(this);
        } catch (Throwable ignored) {
        }
        SubSearch.init(this);

        /* 图片缓存关掉时，每次冷启动把上一轮的海报缓存清掉。
           本次会话内仍然写盘 —— 只是为了不把整张图 base64 搬进主线程（极米上那样会卡帧），
           语义就是「不跨会话保留」，用户看到的效果是每次启动重新下载。 */
        if (!getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE).getBoolean("imgCache", true)) {
            deleteChildren(new File(getCacheDir(), "img"));
        }

        webView = new WebView(this);
        // debug 包开启 WebView 远程调试：adb forward tcp:9333 localabstract:webview_devtools_remote_<pid>
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }
        webView.setBackgroundColor(Color.parseColor("#000000"));
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        /* 注意：默认不要 setLayerType(LAYER_TYPE_HARDWARE)。
           部分定制系统（实测极米投影仪 Android 8.0 + 定制 WebView）下，强制硬件层会让
           WebView 的 Surface 合成不出来 —— 页面在跑（帧计数在涨）但整屏全黑。
           保持默认图层类型，交给窗口级硬件加速即可。
           2026-10-29：这条现在由「设置 → 高级 → 图形兼容」控制，默认仍是「自动」
           （= 不动图层）。选过「开启 / 关闭」的机器在这里第一次上屏前就应用，
           免得先正常一帧再闪。 */
        applyHwAccel(getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                .getString("hwAccel", "自动"), false);

        // 极米等定制系统上，把 WebView 直接当 contentView 会让它的 Surface 合成不出来
        // （页面在跑、HTML 已加载，但整屏全黑）。套一层 FrameLayout 后正常。
        final android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.addView(webView, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));

        /* 详情页预览小窗：盖在 WebView 上、启动图之下（启动图是后面才 add 的） */
        previewBox = buildPreviewBox();
        root.addView(previewBox, new android.widget.FrameLayout.LayoutParams(0, 0));

        // 冷启动启动图：和 web 开屏页同构（Logo + 字标 + 副标 + 加载环 + 状态），
        // 页面画出第一帧后由 JS 调 splashDone() 撤掉 —— 两层视觉一致，交接无缝。
        final FrameLayout splash = (FrameLayout) buildSplash();
        root.addView(splash, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        splashView = splash;
        // 兜底：JS 和 onPageFinished 都没轮到也必须撤掉，不能一直盖着。
        // 45 秒：开屏现在要等源仓库 + 首页 + 音乐源，web 端硬超时是 40 秒，
        // 这里必须比它长，否则会先把原生图撤掉、露出还没画满的黑屏。
        splash.postDelayed(new Runnable() {
            @Override
            public void run() {
                hideSplash();
            }
        }, 45000);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setLoadsImagesAutomatically(true);
        s.setSupportZoom(false);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setTextZoom(100);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        // 允许 http 接口 / 直播源（Android 9+ 默认禁止明文）
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        webView.addJavascriptInterface(new NativeBridge(), "PossiNative");
        // 清一次缓存，避免旧的 index.html / CSS 被继续使用（改版后界面不生效的坑）
        // 注意：不清 localStorage，否则用户填的源仓库地址/WebDAV 账号会丢
        webView.clearCache(true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl() == null ? "" : request.getUrl().toString());
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                // 页面脚本执行前先挂上错误钩子，异常转发到 logcat（adb logcat -s PossiJS）
                view.evaluateJavascript(
                        "(function(){if(window.__possiErrHooked)return;window.__possiErrHooked=1;" +
                        "window.onerror=function(m,s,l,c,e){console.log('JSERR '+m+' @'+s+':'+l+':'+c);};" +
                        "window.addEventListener('unhandledrejection',function(ev){" +
                        "var r=ev.reason;console.log('JSPROMISE '+(r&&r.message?r.message:r));});})()",
                        null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // 极米等定制系统上，WebView 首帧有时合成不出来，强制刷一次即可恢复
                view.invalidate();
                root.invalidate();
                // 兜底：JS 那边没来得及回调也要在页面加载完后撤掉启动图
                root.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        hideSplash();
                    }
                }, 600);
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage cm) {
                android.util.Log.i("PossiJS", cm.message() + " @" + cm.lineNumber() + " " + cm.sourceId());
                return true;
            }
        });

        setContentView(root);
        String startUrl = resolveStartUrl(getIntent());
        android.util.Log.i("PossiJS", "load " + startUrl);
        webView.loadUrl(startUrl);
        webView.requestFocus();

        /* 调试入口：PlayerActivity 是 exported=false，adb shell 起不来它，
           只能借 MainActivity 这个已导出的入口转一手。
           参数走 files/dbg.json（不用 -e 传：adb shell 会把命令行里的双引号吃掉，
           中文还会乱码）。读一次就删，避免每次冷启动都跳进播放器。
           只在 debuggable 包生效，正式包完全不认。 */
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            String play = getIntent() == null ? null : getIntent().getStringExtra("dbgPlay");
            String title = getIntent() == null ? null : getIntent().getStringExtra("dbgTitle");
            String extra = getIntent() == null ? null : getIntent().getStringExtra("dbgExtra");
            File dbg = new File(getFilesDir(), "dbg.json");
            if (dbg.exists()) {
                try {
                    byte[] buf = new byte[(int) dbg.length()];
                    java.io.FileInputStream in = new java.io.FileInputStream(dbg);
                    int n = in.read(buf);
                    in.close();
                    org.json.JSONObject o = new org.json.JSONObject(
                            new String(buf, 0, Math.max(0, n), "UTF-8"));
                    if (o.has("url")) play = o.optString("url", play);
                    if (o.has("title")) title = o.optString("title", title);
                    if (o.has("extra")) {
                        org.json.JSONObject eo = o.optJSONObject("extra");
                        extra = eo != null ? eo.toString() : o.optString("extra", extra);
                    }
                } catch (Throwable ignored) {
                }
                dbg.delete();
            }
            if (play != null && !play.isEmpty()) {
                Intent pi = new Intent(this, PlayerActivity.class);
                pi.putExtra(PlayerActivity.EXTRA_URL, SpiderHost.fixProxyUrl(play));
                pi.putExtra(PlayerActivity.EXTRA_TITLE, title == null ? "" : title);
                pi.putExtra(PlayerActivity.EXTRA_EXTRA, extra == null ? "" : extra);
                startActivity(pi);
            }
        }
    }

    /** 只允许本地 assets/web 下的调试地址，避免外部随意注入页面 */
    private String resolveStartUrl(Intent intent) {
        String override = intent == null ? null : intent.getStringExtra(EXTRA_START_URL);
        if (override != null && override.startsWith("file:///android_asset/web/")) {
            return override;
        }
        return START_URL;
    }

    /** file:// 资源留在 WebView，其它链接交给系统浏览器 */
    private boolean handleUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        if (url.startsWith("file://") || url.startsWith("about:") || url.startsWith("data:")) {
            return false;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception ignored) {
        }
        return true;
    }

    private void goFullscreen() {
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            goFullscreen();
            if (webView != null) webView.requestFocus();
        }
    }

    /** 直播播放器里换了直播源：让页面用新源重新拉一遍频道再起播 */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_LIVE || resultCode != RESULT_OK || data == null) return;
        final int idx = data.getIntExtra(PlayerActivity.EXTRA_LIVE_SOURCE_INDEX, -1);
        if (idx < 0 || webView == null) return;
        webView.post(new Runnable() {
            @Override
            public void run() {
                try {
                    webView.evaluateJavascript(
                            "window.__possiLiveSource&&window.__possiLiveSource(" + idx + ");", null);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 遥控返回键：先让页面逐层关闭弹层，关闭不了再退到后台 */
    @Override
    public void onBackPressed() {
        if (webView == null) {
            super.onBackPressed();
            return;
        }
        webView.evaluateJavascript(
                "(function(){try{" +
                "var A=window.Possi||window.Polaris;" +
                "return !!(A&&A.back&&A.back());" +
                "}catch(e){return false;}})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (!"true".equals(value)) {
                            moveTaskToBack(true);
                        }
                    }
                });
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
        /* 进全屏播放器时本 Activity 会暂停：先把小窗静下来，别两路音频叠在一起 */
        if (previewCore != null) {
            try { previewCore.pause(); } catch (Throwable ignored) {}
        }
        if (previewHanded != null) {
            try { previewHanded.pause(); } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumedAt = System.currentTimeMillis();
        if (webView != null) {
            webView.onResume();
            webView.requestFocus();
        }
        goFullscreen();
        /* 从全屏播放器返回：详情页原样还在，小窗接着播 */
        if (previewCore != null && previewBox != null
                && previewBox.getVisibility() == View.VISIBLE) {
            try { previewCore.play(); } catch (Throwable ignored) {}
        }
        if (previewHanded != null && previewBox != null
                && previewBox.getVisibility() == View.VISIBLE) {
            try { previewHanded.play(); } catch (Throwable ignored) {}
        }
        /* 应用内更新：从「安装未知应用」授权页返回后继续安装 */
        AppUpdater.resumeInstallIfPending(this);
        /* 播放器交棒通常发生在 PlayerActivity 的 onStop/onDestroy 里，
           比这里晚一步，所以两边都问一次：这里先试，接棒那一刻再试 */
        if (HANDOFF_PLAYER != null) {
            awaitingPlayerReturn = false;
            askPageAdoptHandoff();
        } else if (awaitingPlayerReturn && webView != null) {
            /* 全屏退场但没得接（IJK / 已播完 / 出错）：也要通知页面把小窗收尾，
               别让页面一直以为全屏还在播 */
            webView.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!awaitingPlayerReturn) return;
                    awaitingPlayerReturn = false;
                    askPageAdoptHandoff();
                }
            }, 520L);
        }
    }

    /** 通知页面把小窗接住（页面不在详情页时会自己调 previewStop 把播放器放掉） */
    private void askPageAdoptHandoff() {
        if (webView == null) return;
        evalJs("window.__possiDetailAdopt&&window.__possiDetailAdopt();");
    }

    @Override
    protected void onDestroy() {
        if (INSTANCE == this) INSTANCE = null;
        previewHide();
        if (webView != null) {
            webView.loadUrl("about:blank");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    /* ==================== 详情页预览小窗 ====================
       网页那边把「地址 / 请求头 / 起播毫秒 / 预览框位置」一起算好传进来：
       位置是 CSS 像素，这里按 WebView 实际尺寸和 window.innerWidth 换算，
       这样不管页面有没有缩放都对得上。小窗自己不可点击，
       触摸事件会自然落到下面的 WebView（滚动、点封面都不受影响）。 */

    /** 小窗圆角：跟网页那边 .detail-preview 的 1rem 一致，按预览框宽度算，缩放变了也对 */
    private int previewRadius = 24;

    private FrameLayout buildPreviewBox() {
        FrameLayout box = new FrameLayout(this);
        box.setVisibility(View.GONE);
        box.setClickable(false);
        box.setFocusable(false);
        box.setClipToOutline(true);
        box.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                if (view.getWidth() <= 0 || view.getHeight() <= 0) return;
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), previewRadius);
            }
        });
        return box;
    }

    /** 把页面量出来的 CSS 像素矩形换到原生坐标；完全滚出屏幕时只藏起来，不停播 */
    private void previewMove(float x, float y, float w, float h, float vw, float vh) {
        if (previewBox == null || webView == null) return;
        int viewW = webView.getWidth();
        int viewH = webView.getHeight();
        if (viewW <= 0 || viewH <= 0) return;
        float sx = vw > 0 ? viewW / vw : 1f;
        float sy = vh > 0 ? viewH / vh : 1f;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.max(1, Math.round(w * sx)), Math.max(1, Math.round(h * sy)));
        lp.leftMargin = Math.round(x * sx);
        lp.topMargin = Math.round(y * sy);
        /* 网页 .detail-preview 宽 43.8rem、圆角 1rem：按同一比例换算，圆角才完全重合 */
        previewRadius = Math.max(6, Math.round(lp.width / 43.8f));
        previewBox.setLayoutParams(lp);
        previewBox.invalidateOutline();
        boolean onScreen = lp.topMargin + lp.height > 0 && lp.topMargin < viewH;
        previewBox.setVisibility(onScreen ? View.VISIBLE : View.INVISIBLE);
    }

    private void previewShow(org.json.JSONObject o) {
        previewMove((float) o.optDouble("x", 0), (float) o.optDouble("y", 0),
                (float) o.optDouble("w", 0), (float) o.optDouble("h", 0),
                (float) o.optDouble("vw", 0), (float) o.optDouble("vh", 0));
        String url = o.optString("url", "");
        if (url.isEmpty()) { previewHide(); return; }
        long start = Math.max(0, o.optLong("start", 0));
        String headers = o.optString("headers", "");
        String real = SpiderHost.fixProxyUrl(url);
        previewHeadersRaw = headers == null ? "" : headers;
        /* 同一个片源只是滚动换了位置 / 从暂停里回来：不重建播放器，画面不闪 */
        if (previewCore != null && previewSource.equals(real)
                && Math.abs(start - previewSourceStart) < 5000) {
            try { previewCore.play(); } catch (Throwable ignored) {}
            return;
        }
        previewHide();
        ensurePreviewView();
        previewCore = new ExoPlayerCore(this, previewView, 0, 12, 0);
        previewCore.setListener(new PossiPlayer.Listener() {
            @Override public void onStateChanged(int state) {}

            @Override public void onIsPlayingChanged(boolean playing) {}

            @Override public void onVideoSizeChanged(int w, int h) {}

            @Override public void onTracksChanged() {}

            @Override public void onError(String codeName, String message, boolean decodeError) {
                /* 续播地址可能过期 / 少请求头：让页面退回第一个线路第一集再试一次 */
                evalJs("window.__possiDetailPreviewFail&&window.__possiDetailPreviewFail();");
            }
        });
        previewSource = real;
        previewSourceStart = start;
        PREVIEW_DEBUG = real + " @" + start;
        /* previewHide() 会把小窗收成 GONE，这里必须把刚算好的矩形再套回去，
           否则播放器起来了、框还是 0×0 —— 视频就跑到整屏上去了 */
        previewMove((float) o.optDouble("x", 0), (float) o.optDouble("y", 0),
                (float) o.optDouble("w", 0), (float) o.optDouble("h", 0),
                (float) o.optDouble("vw", 0), (float) o.optDouble("vh", 0));
        try {
            previewCore.prepare(real, parseHeaderProps(headers), start, true, null, null);
        } catch (Throwable t) {
            previewHide();
        }
    }

    /** 小窗里的播放器视图按需创建一次（预览起播和接棒都用它） */
    private void ensurePreviewView() {
        if (previewView != null || previewBox == null) return;
        previewView = (androidx.media3.ui.PlayerView) android.view.LayoutInflater.from(this)
                .inflate(R.layout.view_live_player, previewBox, false);
        previewView.setClickable(false);
        previewView.setFocusable(false);
        previewView.setBackgroundColor(Color.BLACK);
        previewView.setKeepContentOnPlayerReset(true);
        previewBox.addView(previewView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** 关窗并释放播放器（离开详情页、进全屏播放器、Activity 销毁时都走这里） */
    private void previewHide() {
        if (previewCore != null) {
            try { previewCore.release(); } catch (Throwable ignored) {}
            previewCore = null;
        }
        /* 从全屏播放器接棒过来的那个实例也要放掉，不然关掉详情后声音还在响 */
        if (previewHanded != null) {
            try { previewView.setPlayer(null); } catch (Throwable ignored) {}
            try { previewHanded.release(); } catch (Throwable ignored) {}
            previewHanded = null;
        }
        if (HANDOFF_PLAYER != null) {
            try { HANDOFF_PLAYER.release(); } catch (Throwable ignored) {}
            HANDOFF_PLAYER = null;
        }
        if (FULL_HANDOFF_PLAYER != null) {
            try { FULL_HANDOFF_PLAYER.release(); } catch (Throwable ignored) {}
            FULL_HANDOFF_PLAYER = null;
        }
        previewSource = "";
        previewHeadersRaw = "";
        previewSourceStart = 0;
        if (previewBox != null) previewBox.setVisibility(View.GONE);
    }

    /** PlayerActivity 退场时把小窗播放器交过来：挂着等页面接（页面可能还没 resume） */
    static void offerHandoff(final androidx.media3.common.Player p) {
        if (p == null) return;
        if (HANDOFF_PLAYER != null && HANDOFF_PLAYER != p) {
            try { HANDOFF_PLAYER.release(); } catch (Throwable ignored) {}
        }
        HANDOFF_PLAYER = p;
        final MainActivity a = INSTANCE;
        if (a == null) {
            try { p.release(); } catch (Throwable ignored) {}
            HANDOFF_PLAYER = null;
            return;
        }
        a.awaitingPlayerReturn = false;
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                a.askPageAdoptHandoff();
            }
        });
    }

    /** PlayerActivity 进场取走详情小窗反向交过来的播放器 */
    static androidx.media3.common.Player takeFullHandoff() {
        androidx.media3.common.Player p = FULL_HANDOFF_PLAYER;
        FULL_HANDOFF_PLAYER = null;
        return p;
    }

    /** 把交过来的播放器贴到小窗里（页面传来矩形；同一实例，接着播不重拉流） */
    private boolean adoptHandoff(org.json.JSONObject o) {
        androidx.media3.common.Player p = HANDOFF_PLAYER;
        if (p == null) {
            /* 已经接过来过了：只把矩形对准，保持继续播（页面可能又调了一次 adopt） */
            if (previewHanded == null) return false;
            previewMove((float) o.optDouble("x", 0), (float) o.optDouble("y", 0),
                    (float) o.optDouble("w", 0), (float) o.optDouble("h", 0),
                    (float) o.optDouble("vw", 0), (float) o.optDouble("vh", 0));
            return true;
        }
        ensurePreviewView();
        if (previewCore != null) {
            try { previewCore.release(); } catch (Throwable ignored) {}
            previewCore = null;
        }
        previewMove((float) o.optDouble("x", 0), (float) o.optDouble("y", 0),
                (float) o.optDouble("w", 0), (float) o.optDouble("h", 0),
                (float) o.optDouble("vw", 0), (float) o.optDouble("vh", 0));
        previewView.setPlayer(p);
        previewHanded = p;
        HANDOFF_PLAYER = null;
        awaitingPlayerReturn = false;
        if (lastPlayedUrl != null && !lastPlayedUrl.isEmpty()) previewSource = lastPlayedUrl;
        if (lastPlayedHeaders != null && !lastPlayedHeaders.isEmpty()) previewHeadersRaw = lastPlayedHeaders;
        try {
            androidx.media3.common.MediaItem mi = p.getCurrentMediaItem();
            if (mi != null && mi.localConfiguration != null && mi.localConfiguration.uri != null) {
                previewSource = mi.localConfiguration.uri.toString();
            }
        } catch (Throwable ignored) {}
        long pos = 0;
        try { pos = p.getCurrentPosition(); } catch (Throwable ignored) {}
        previewSourceStart = pos;
        PREVIEW_DEBUG = "handoff @" + pos;
        try {
            p.setPlayWhenReady(true);
            p.play();
        } catch (Throwable ignored) {}
        return true;
    }

    /** 页面传的是「Key: Value」逐行文本（和 PlayerActivity 同一套） */
    private java.util.Map<String, String> parseHeaderProps(String raw) {
        java.util.Map<String, String> props = new java.util.HashMap<>();
        props.put("User-Agent", Net.UA_DEFAULT);
        if (raw == null || raw.trim().isEmpty()) return props;
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            int idx = line.indexOf(':');
            if (idx <= 0) continue;
            String key = line.substring(0, idx).trim();
            String value = line.substring(idx + 1).trim();
            if (key.isEmpty() || value.isEmpty()) continue;
            if ("user-agent".equalsIgnoreCase(key)) props.put("User-Agent", value);
            else props.put(key, value);
        }
        return props;
    }

    /* ============================ JS 桥 ============================ */

    /* ==================== 图形兼容（设置 → 高级 → 图形兼容） ====================
       自动 = 不指定图层，交给窗口级硬件加速（默认，最稳）；
       开启 = 强制 LAYER_TYPE_HARDWARE；
       关闭 = LAYER_TYPE_SOFTWARE 软件渲染。
       为什么要有这个开关：个别固件 / 驱动组合下 WebView 合成会花屏、撕裂，
       临时切一层能验证是不是渲染层的问题（参考版应用也是这么给的）。
       风险与救援：极米这类定制固件上强制 HARDWARE 会出现「页面在跑但整屏全黑」，
       所以配了一个不需要看见界面的救援键 —— 遥控器「菜单键」（本应用里没用它），
       按一下直接把图形兼容恢复成「自动」并重新应用图层。
       ======================================================================== */
    void applyHwAccel(String mode, boolean toastIt) {
        if (webView == null) return;
        int layer;
        String tip;
        if ("开启".equals(mode)) {
            layer = WebView.LAYER_TYPE_HARDWARE;
            tip = "已强制开启硬件加速 · 画面异常请按「菜单键」恢复自动";
        } else if ("关闭".equals(mode)) {
            layer = WebView.LAYER_TYPE_SOFTWARE;
            tip = "已切到软件渲染 · 画面异常请按「菜单键」恢复自动";
        } else {
            layer = WebView.LAYER_TYPE_NONE;
            tip = "图形兼容：自动（窗口级硬件加速）";
        }
        try {
            webView.setLayerType(layer, null);
            webView.invalidate();
        } catch (Throwable ignored) {
        }
        if (toastIt) {
            PossiToast.show(this, tip);
        }
    }

    /** 刚回到本页的时间点：全屏播放器按返回时，「按下」那半被播放器消费掉并 finish，
        「抬起」那半会落到本页，被当成又一次返回把详情浮层关掉 —— 小窗刚接住的
        播放器就被 previewStop 释放了。所以恢复后的这一小段时间里把返回键整个吞掉。 */
    private long resumedAt;

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getKeyCode() == android.view.KeyEvent.KEYCODE_BACK
                && System.currentTimeMillis() - resumedAt < 900L) {
            return true;
        }
        /* 菜单键 = 图形兼容的救援键。只有当前不是「自动」时才拦截，
           平时这个键照旧往下传，不改变任何原有手感。 */
        if (e.getAction() == android.view.KeyEvent.ACTION_UP
                && e.getKeyCode() == android.view.KeyEvent.KEYCODE_MENU) {
            String cur = getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                    .getString("hwAccel", "自动");
            if (!"自动".equals(cur)) {
                getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                        .edit().putString("hwAccel", "自动").apply();
                applyHwAccel("自动", true);
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private final class NativeBridge {

        NativeBridge() {
            /* 海报解码宽度：第一屏海报在 JS 调 applyPrefs() 之前就已经开始抓了，
               所以先把上次的档位读回来，别让首屏按 480 解一遍再切档 */
            imgMaxW = getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE).getInt("imgMaxW", 480);
        }

        /**
         * 页面已经画出开屏页了，撤掉盖在上面的原生启动图。
         * 冷启动时 WebView 要几百毫秒才出第一帧，这段时间以前是纯黑；
         * 现在原生先顶一张「黑底 + 居中 Logo」，页面一画好就淡出，视觉上无缝。
         */
        @JavascriptInterface
        public void splashDone() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    /* 不能收到 JS 回调就立刻撤：极米那台机器的 WebView 首帧
                       要 1 秒多才合成得出来，提前撤掉就是一片纯黑。
                       postVisualStateCallback 是等「这一帧真的画好了」再回调，
                       用它卡点最准。 */
                    if (webView == null || Build.VERSION.SDK_INT < 23) {
                        hideSplash();
                        return;
                    }
                    try {
                        webView.postVisualStateCallback(1L, new WebView.VisualStateCallback() {
                            @Override
                            public void onComplete(long requestId) {
                                hideSplash();
                            }
                        });
                    } catch (Throwable t) {
                        hideSplash();
                    }
                }
            });
        }

        /**
         * 强制拉起系统输入法（软键盘）。
         *
         * 为什么页面里 focus() 了还要原生补这一下：
         *   WebView 里给 <input> 调 focus()，Chromium 一般会自己请求输入法，
         *   但在盒子上、以及带硬键盘的机型上经常「请求了不弹」（实测 MuMu、
         *   部分定制 ROM 都是这样）。这里用 SHOW_FORCED 再顶一次，
         *   系统只要装了输入法就一定弹。页面里还有兜底：真没输入法会提示。
         */
        @JavascriptInterface
        public void showIme() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (webView == null) return;
                    try {
                        webView.requestFocus();
                        /* 有些 ROM（Flyme / 部分盒子）会把窗口软键盘状态压成
                           ALWAYS_HIDDEN 或干脆不理会 showSoftInput，
                           这里先把窗口状态显式掰成 ALWAYS_VISIBLE 再拉一次 */
                        getWindow().setSoftInputMode(
                                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                        InputMethodManager imm = (InputMethodManager)
                                getSystemService(INPUT_METHOD_SERVICE);
                        if (imm != null) {
                            boolean ok = imm.showSoftInput(webView, InputMethodManager.SHOW_FORCED);
                            imeDbg("showSoftInput=" + ok + " hasFocus=" + webView.hasFocus()
                                    + " active=" + imm.isActive(webView));
                            if (!ok) {
                                /* 返回 false 说明系统认为「没有可聚焦的编辑区」，
                                   再退一步用 toggle 强行唤起 */
                                imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0);
                                imeDbg("toggleSoftInput done");
                            }
                        } else {
                            imeDbg("imm=null");
                        }
                    } catch (Throwable t) {
                        imeDbg("ERR " + t);
                    }
                }
            });
        }

        /* 原生输入框：这台投影仪上 WebView 里的 <input> 唤不起输入法
           （Chromium 根本没建输入连接，showSoftInput 返回 true、系统里
           mInputShown 却一直是 false；用原生 EditText 试探则一切正常）。
           所以「系统键盘」改成弹一个原生输入框，把输入法交给系统，
           打完点确定再回传页面，和键盘上按「搜索」走同一条提交路。 */
        @JavascriptInterface
        public void nativeInput(String value, String hint) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        imeDbg("nativeInput shown");
                        PossiInputDialog.show(MainActivity.this, "系统输入法", null,
                                value, hint, new PossiInputDialog.Callback() {
                                    @Override
                                    public void onResult(String text) {
                                        /* 取消回 null；确定回传文本，页面按同一条提交路走 */
                                        if (text == null) {
                                            evalJs("window.__possiNativeInput&&window.__possiNativeInput(null);");
                                        } else {
                                            evalJs("window.__possiNativeInput&&window.__possiNativeInput("
                                                    + org.json.JSONObject.quote(text) + ");");
                                        }
                                        if (webView != null) webView.requestFocus();
                                    }
                                });
                    } catch (Throwable t) {
                        imeDbg("nativeInput ERR " + t);
                    }
                }
            });
        }

        private void evalJs(final String js) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (webView == null) return;
                    try {
                        webView.evaluateJavascript(js, null);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        /* 临时诊断：输入法调不起来时，把原生侧看到的状态落到 files/imelog.txt */
        private void imeDbg(String msg) {
            try {
                java.io.File f = new java.io.File(getFilesDir(), "imelog.txt");
                java.io.FileWriter w = new java.io.FileWriter(f, true);
                w.write(new java.text.SimpleDateFormat("HH:mm:ss.SSS").format(new java.util.Date())
                        + " " + msg + "\n");
                w.close();
            } catch (Throwable ignored) {
            }
        }

        /** 收起软键盘（搜索框失焦 / 关掉搜索页时调） */
        @JavascriptInterface
        public void hideIme() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (webView == null) return;
                    try {
                        /* 把 showIme 里掰成 ALWAYS_VISIBLE 的窗口状态还原，
                           不然下次进别的页面窗口会一直「想要键盘」 */
                        getWindow().setSoftInputMode(
                                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
                                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                        InputMethodManager imm = (InputMethodManager)
                                getSystemService(INPUT_METHOD_SERVICE);
                        if (imm != null) {
                            imm.hideSoftInputFromWindow(webView.getWindowToken(), 0);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        /**
         * 异步 HTTP GET：立即返回，结果通过 window.__possiNetDone(id, text) 回传。
         * 同步桥会阻塞 WebView 的 JS 线程，开屏动画、焦点都会卡住，所以页面默认走异步。
         */
        @JavascriptInterface
        public void httpGetAsync(final String url, final String ua, final int timeoutSec,
                                 final String cbId) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String result;
                    try {
                        result = Net.get(url, ua, timeoutSec);
                    } catch (Throwable e) {
                        result = "__ERROR__:" + message(e);
                    }
                    deliver(cbId, result);
                }
            }, "possi-http").start();
        }

        /**
         * 通用 HTTP 请求（音源脚本专用）：支持任意方法 + 自定义 header + body。
         * 结果同样走 __possiNetDone，内容是一段 JSON：
         *   {"status":200,"headers":{...},"body":"..."}
         */
        @JavascriptInterface
        public void httpRequestAsync(final String method, final String url,
                                     final String headersJson, final String body,
                                     final int timeoutSec, final String cbId) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String result;
                    try {
                        result = Net.request(method, url, headersJson, body, timeoutSec);
                    } catch (Throwable e) {
                        result = "__ERROR__:" + message(e);
                    }
                    deliver(cbId, result);
                }
            }, "possi-lx-http").start();
        }

        /* ---------------- 应用内更新 ---------------- */

        /** 返回应用版本与 ABI：{"code":3,"name":"2.3.0","abi":"armv7"} */
        @JavascriptInterface
        public String appInfo() {
            return AppUpdater.info(MainActivity.this);
        }

        /** 流式下载 GitHub Release 里的 APK；进度通过 window.__possiUpdate 回调 */
        @JavascriptInterface
        public boolean updateDownload(String url) {
            return AppUpdater.download(MainActivity.this, url);
        }

        @JavascriptInterface
        public void updateCancel() {
            AppUpdater.cancel();
        }

        /** 调起系统安装器：started / need-permission / no-apk / error:xxx */
        @JavascriptInterface
        public String updateInstall() {
            return AppUpdater.install(MainActivity.this);
        }

        /** 用系统浏览器打开外部链接（更新页兜底等） */
        @JavascriptInterface
        public void openExternal(final String url) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    handleUrl(url);
                }
            });
        }

        /* ---------------- 洛雪音源脚本仓库 ---------------- */

        /** 列出已导入的音源（只有元信息，不含脚本文本） */
        @JavascriptInterface
        public String lxList() {
            return LxStore.list(MainActivity.this);
        }

        /** 上次启动时疑似卡死的源 id 列表 */
        @JavascriptInterface
        public String lxPending() {
            return LxStore.pendingIds(MainActivity.this);
        }

        /** 读脚本原文（按需，单个可能上 MB） */
        @JavascriptInterface
        public String lxRead(String id) {
            return LxStore.read(MainActivity.this, id);
        }

        /** 新建：返回分配好的 id，失败返回空串 */
        @JavascriptInterface
        public String lxImport(String fileName, String code, String name) {
            if (code == null || code.length() == 0) return "";
            /* 优先用脚本自己声明的 @name 当 id，比文件名好认 */
            String meta = LxStore.metaName(code);
            String base = !meta.isEmpty() ? meta
                    : (name != null && !name.isEmpty() ? name : fileName);
            String id = LxStore.newId(MainActivity.this, base);
            if (!LxStore.save(MainActivity.this, id, code)) return "";
            LxStore.setName(MainActivity.this, id, !meta.isEmpty() ? meta
                    : (name == null || name.isEmpty() ? id : name));
            LxStore.setEnabled(MainActivity.this, id, true);
            return id;
        }

        @JavascriptInterface
        public boolean lxDelete(String id) {
            return LxStore.delete(MainActivity.this, id);
        }

        @JavascriptInterface
        public void lxSetEnabled(String id, boolean on) {
            LxStore.setEnabled(MainActivity.this, id, on);
        }

        @JavascriptInterface
        public void lxRename(String id, String name) {
            LxStore.setName(MainActivity.this, id, name);
        }

        @JavascriptInterface
        public void lxMarkPending(String id) {
            LxStore.markPending(MainActivity.this, id);
        }

        @JavascriptInterface
        public void lxClearPending(String id) {
            LxStore.clearPending(MainActivity.this, id);
        }

        /** 起扫码导入服务（手机上传 .js 到电视） */
        @JavascriptInterface
        public void lxScanStart() {
            LxImportServer.start(MainActivity.this, webView);
        }

        @JavascriptInterface
        public void lxScanStop() {
            LxImportServer.stop();
        }

        /** 异步 WebDAV PROPFIND：结果同样通过 __possiNetDone 回传 */
        @JavascriptInterface
        public void webdavAsync(final String url, final String user, final String pass,
                                final String depth, final String cbId) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String result;
                    try {
                        result = Net.propfind(url, user, pass, depth, 20);
                    } catch (Throwable e) {
                        result = "__ERROR__:" + message(e);
                    }
                    deliver(cbId, result);
                }
            }, "possi-dav").start();
        }

        /**
         * 异步抓图（带 Referer）：豆瓣等图床没有 Referer 会直接 418，
         * 而 WebView 里的 background-image 无法带自定义头，所以图片走原生抓 + base64 回传。
         * 结果通过 window.__possiImgDone(id, base64) 回传。
         */
        @JavascriptInterface
        public void imgGetAsync(final String url, final String referer, final String cbId) {
            imgFetchAsync(url, referer, cbId, 0);
        }

        /**
         * 指定宽度的缩图抓取：搜索页热播/历史那些 40px 小圆封面用。
         * 一张 360×540 JPEG 解出来 ~780KB / 18 万像素，7 张一起解在极米上要冻 300~400ms；
         * 160 宽只有 1/5 像素量，观感在 40px 圆里完全够，首帧轻得多。
         */
        @JavascriptInterface
        public void imgGetWAsync(final String url, final String referer, final String cbId, final int width) {
            imgFetchAsync(url, referer, cbId, width);
        }

        private void imgFetchAsync(final String url, final String referer, final String cbId, final int reqW) {
            final int width = reqW > 0 ? Math.max(64, Math.min(1280, reqW)) : imgMaxW;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String result;
                    try {
                        /* 先看磁盘缓存：同一个网站的海报第二次开屏就不用再抓了 */
                        File cacheFile = imgCacheFile(url, width);
                        if (cacheFile != null && cacheFile.exists() && cacheFile.length() > 0
                                && cacheFile.length() <= 4 * 1024 * 1024) {
                            cacheFile.setLastModified(System.currentTimeMillis()); // 近似 LRU
                            /* 直接回 file:// 路径，不再把整张图 base64 搬一遍：
                               极米（Chrome 62）上 data URI 的解码/解析都压在主线程，
                               一屏 20 张图同时在解，实测进放映厅头 20 秒 p50 32ms、
                               主线程慢帧 54/108；换成本地文件后解码走图片线程。 */
                            deliverImg(cbId, "file://" + cacheFile.getAbsolutePath());
                            return;
                        }
                        /* 旧版本缓存里有 w360/w640 的同一张图：直接读本地大图缩成新宽度，
                           不用为换档再把整排海报重新走一遍网络（升级后首屏/首滑更顺） */
                        if (width < 360) {
                            int[] oldWidths = { 360, 640 };
                            for (int oi = 0; oi < oldWidths.length; oi++) {
                                File big = imgCacheFile(url, oldWidths[oi]);
                                if (!big.exists() || big.length() <= 0 || big.length() > 4 * 1024 * 1024) continue;
                                byte[] raw = readSmallFile(big);
                                if (raw == null) continue;
                                byte[] sm = imgShrink(raw, width);
                                if (sm != null && sm.length > 0) {
                                    imgCacheWrite(cacheFile, sm);
                                    if (cacheFile.exists() && cacheFile.length() > 0) {
                                        deliverImg(cbId, "file://" + cacheFile.getAbsolutePath());
                                        return;
                                    }
                                }
                            }
                        }
                        byte[] data = Net.getBytes(url, Net.UA_DEFAULT, referer, 15);
                        if (data == null || data.length == 0) {
                            result = "__ERROR__:empty image";
                        } else if (data.length > 4 * 1024 * 1024) {
                            result = "__ERROR__:image too large";
                        } else {
                            byte[] small = imgShrink(data, width);
                            if (small != null && small.length > 0) {
                                imgCacheWrite(cacheFile, small);
                                /* 写盘成功就只回路径；万一写盘失败再退回 base64 */
                                if (cacheFile.exists() && cacheFile.length() > 0) {
                                    deliverImg(cbId, "file://" + cacheFile.getAbsolutePath());
                                    return;
                                }
                                result = android.util.Base64.encodeToString(small, android.util.Base64.NO_WRAP);
                            } else {
                                /* imgShrink 返回 null = BitmapFactory 解不开（AVIF / HEIC 等）。
                                   WebView 也解不开，退回原图 base64 只会把几百 KB 字符串塞进 DOM
                                   然后裂图，直接报错让页面用片名首字占位块兜底。 */
                                result = "__ERROR__:unsupported image";
                            }
                        }
                    } catch (Throwable e) {
                        result = "__ERROR__:" + message(e);
                    }
                    deliverImg(cbId, result);
                }
            }, "possi-img").start();
        }

        /**
         * 封面平均亮度（0~255）：歌词页文字自动反色用。
         * 网易云图床不带 CORS 头，网页里 canvas 一读就污染，只能在原生算。
         * 优先读磁盘缓存里那张缩图，没有才走网络；结果走 __possiLumaDone(cbId, lum)。
         */
        @JavascriptInterface
        public void imgLumaAsync(final String url, final String cbId) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String result;
                    try {
                        android.graphics.Bitmap bmp = null;
                        File cacheFile = imgCacheFile(url);
                        if (cacheFile != null && cacheFile.exists() && cacheFile.length() > 0) {
                            cacheFile.setLastModified(System.currentTimeMillis());
                            bmp = android.graphics.BitmapFactory.decodeFile(cacheFile.getAbsolutePath());
                        }
                        if (bmp == null) {
                            byte[] data = Net.getBytes(url, Net.UA_DEFAULT, null, 15);
                            if (data == null || data.length == 0) {
                                result = "__ERROR__:empty";
                            } else {
                                bmp = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length);
                            }
                        }
                        result = (bmp == null) ? "__ERROR__:decode" : lumaOf(bmp);
                    } catch (Throwable e) {
                        result = "__ERROR__:" + message(e);
                    }
                    deliverLuma(cbId, result);
                }
            }, "possi-luma").start();
        }

        /** 缩到 8x8 求平均亮度，一张图几次乘加，开销可以忽略 */
        private String lumaOf(android.graphics.Bitmap bmp) {
            try {
                android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(bmp, 8, 8, true);
                int[] px = new int[64];
                small.getPixels(px, 0, 8, 0, 0, 8, 8);
                double lum = 0;
                for (int p : px) {
                    int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
                    lum += 0.2126 * r + 0.7152 * g + 0.0722 * b;
                }
                return String.valueOf(Math.round(lum / px.length));
            } finally {
                bmp.recycle();
            }
        }

        /* ---------------- 海报图：缩图 + 磁盘缓存 ----------------
           极米上第一次进首页要抓 70+ 张海报，源图动辄 300~800KB。
           原样 base64 回传等于每个冷启动都把好几 MB 的字符串搬两遍
           （Java → JS → DOM），主线程被字符串拷贝和 GC 拖住，
           海报墙刚开始滚就掉帧、遥控像是「按了没反应」。
           这里做两件事：
           1) 超过卡片实际需要的宽度就缩图重编码（480px 宽 / JPEG 82），
              单张从几百 KB 降到几十 KB，1080p 投影上看不出差别；
           2) 按 URL 落盘缓存（上限 40MB，按最后使用时间淘汰），
              第二次开屏直接读文件，不走网络也不用等图。
           Android 8 自带的 BitmapFactory 就够用，不引入任何新依赖。

           2026-10-29：宽度不再写死，交给「设置 → 性能优化」三档决定
           （流畅优先 360 / 画质优先 640）。缓存文件名带上宽度 ——
           换了档位就是另一套文件，不会出现「切到画质优先但还在用 360 的老图」。 */
        private int imgMaxW = 480;
        private static final long IMG_CACHE_MAX_BYTES = 40L * 1024 * 1024;
        private final Object imgTrimLock = new Object();

        private String imgKey(String url) {
            try {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
                byte[] d = md.digest(String.valueOf(url).getBytes("UTF-8"));
                StringBuilder sb = new StringBuilder(d.length * 2);
                for (int i = 0; i < d.length; i++) sb.append(String.format("%02x", d[i]));
                return sb.toString();
            } catch (Throwable e) {
                return Integer.toHexString(String.valueOf(url).hashCode());
            }
        }

        private File imgCacheFile(String url) {
            return imgCacheFile(url, imgMaxW);
        }

        private File imgCacheFile(String url, int width) {
            File dir = new File(getCacheDir(), "img");
            if (!dir.exists()) dir.mkdirs();
            /* 宽度进文件名：性能优化换档 / 小缩略图不会互相命中错档 */
            return new File(dir, imgKey(url) + "-w" + width + ".jpg");
        }

        private byte[] imgCacheRead(File f) {
            if (f == null || !f.exists() || f.length() <= 0 || f.length() > 4 * 1024 * 1024) return null;
            try {
                byte[] buf = new byte[(int) f.length()];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                try {
                    int off = 0;
                    while (off < buf.length) {
                        int n = in.read(buf, off, buf.length - off);
                        if (n <= 0) break;
                        off += n;
                    }
                    if (off != buf.length) return null;
                } finally {
                    in.close();
                }
                f.setLastModified(System.currentTimeMillis()); // 近似 LRU
                return buf;
            } catch (Throwable e) {
                return null;
            }
        }

        private void imgCacheWrite(File f, byte[] data) {
            if (f == null || data == null || data.length == 0) return;
            try {
                File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
                java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
                try {
                    out.write(data);
                    out.flush();
                } finally {
                    out.close();
                }
                if (!tmp.renameTo(f)) tmp.delete();
                imgCacheTrim(f.getParentFile());
            } catch (Throwable e) {
                /* 写不进缓存不影响显示，下次再抓一遍就是了 */
            }
        }

        private void imgCacheTrim(File dir) {
            synchronized (imgTrimLock) {
                try {
                    File[] files = dir.listFiles();
                    if (files == null) return;
                    long total = 0;
                    for (int i = 0; i < files.length; i++) total += files[i].length();
                    if (total <= IMG_CACHE_MAX_BYTES) return;
                    java.util.Arrays.sort(files, new java.util.Comparator<File>() {
                        @Override
                        public int compare(File a, File b) {
                            return Long.compare(a.lastModified(), b.lastModified());
                        }
                    });
                    for (int i = 0; i < files.length && total > IMG_CACHE_MAX_BYTES; i++) {
                        long len = files[i].length();
                        if (files[i].delete()) total -= len;
                    }
                } catch (Throwable e) {
                    /* 淘汰失败也无所谓，下次再试 */
                }
            }
        }

        /** 读不超过 4MB 的小缓存文件（用于把旧档位缩图降采样成新档位） */
        private byte[] readSmallFile(File f) {
            java.io.FileInputStream in = null;
            try {
                long len = f.length();
                if (!f.isFile() || len <= 0 || len > 4 * 1024 * 1024) return null;
                in = new java.io.FileInputStream(f);
                byte[] buf = new byte[(int) len];
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n <= 0) break;
                    off += n;
                }
                if (off <= 0) return null;
                if (off == buf.length) return buf;
                byte[] cut = new byte[off];
                System.arraycopy(buf, 0, cut, 0, off);
                return cut;
            } catch (Throwable e) {
                return null;
            } finally {
                if (in != null) { try { in.close(); } catch (Exception ignored) { } }
            }
        }

        /** 原图太大就缩到 maxW 宽再压成 JPEG；解不开返回 null */
        private byte[] imgShrink(byte[] data, int maxW) {
            try {
                android.graphics.BitmapFactory.Options probe = new android.graphics.BitmapFactory.Options();
                probe.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, probe);
                int w = probe.outWidth;
                if (w <= 0) return null;
                if (w <= maxW) return data;
                int sample = 1;
                while (w / (sample * 2) >= maxW) sample *= 2;
                android.graphics.BitmapFactory.Options opt = new android.graphics.BitmapFactory.Options();
                opt.inSampleSize = sample;
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, opt);
                if (bmp == null) return data;
                android.graphics.Bitmap out = bmp;
                if (bmp.getWidth() > maxW) {
                    int th = Math.max(1, Math.round(bmp.getHeight() * (maxW / (float) bmp.getWidth())));
                    out = android.graphics.Bitmap.createScaledBitmap(bmp, maxW, th, true);
                }
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, bos);
                if (out != bmp) out.recycle();
                bmp.recycle();
                byte[] shrunk = bos.toByteArray();
                return (shrunk.length > 0 && shrunk.length < data.length) ? shrunk : data;
            } catch (Throwable e) {
                return data;
            }
        }

        /** 同步 HTTP GET：保留给不支持异步回调的场景 */
        @JavascriptInterface
        public String httpGet(String url, String ua, int timeoutSec) {
            try {
                return Net.get(url, ua, timeoutSec);
            } catch (Throwable e) {
                return errorText(e);
            }
        }

        /** 同步 WebDAV PROPFIND：返回原始 XML，失败以 __ERROR__: 开头 */
        @JavascriptInterface
        public String webdav(String url, String user, String pass, String depth) {
            try {
                return Net.propfind(url, user, pass, depth, 20);
            } catch (Throwable e) {
                return errorText(e);
            }
        }

        /**
         * 异步执行源仓库 spider（TVBox csp_* 爬虫）：立即返回，结果通过 __possiNetDone 回传。
         * op: home / category / search / detail / player
         */
        @JavascriptInterface
        public void spiderAsync(final String spider, final String api, final String ext,
                                final String op, final String a, final String b, final String c,
                                final String cbId) {
            /* 蜘蛛弹的网盘扫码层/系统 Toast 换皮成 Possi 风格（见 ScanUiStyler） */
            try { ScanUiStyler.arm(MainActivity.this); } catch (Throwable ignored) { }
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String result;
                    try {
                        result = SpiderHost.call(MainActivity.this, spider, api, ext, op, a, b, c);
                        if (result == null || result.trim().isEmpty()) {
                            result = "{}";
                        }
                    } catch (Throwable e) {
                        SpiderHost.note("spider " + op + "(" + api + ") error: " + message(e));
                        result = "__ERROR__:" + message(e);
                    }
                    deliver(cbId, result);
                }
            }, "possi-spider").start();
        }

        @JavascriptInterface
        public String spiderReady() {
            return "1";
        }

        /** 网盘扫码取消/超时后重置蜘蛛实例，下次播放会重新弹二维码 */
        @JavascriptInterface
        public int spiderReset() {
            try {
                return SpiderHost.resetInstances();
            } catch (Throwable e) {
                return 0;
            }
        }

        /** spider 内核的诊断日志（加固包排查用，极米上 logcat 是关的） */
        @JavascriptInterface
        public String spiderLog() {
            try {
                return SpiderHost.notes();
            } catch (Throwable e) {
                return "log error: " + message(e);
            }
        }

        /** 加固包内置代理的真实端口（0 = 没起来） */
        @JavascriptInterface
        public int proxyPort() {
            return SpiderHost.proxyPort();
        }

        /** 诊断：payload 类名（含关键词） */
        @JavascriptInterface
        public String payloadClasses(final String keyword) {
            try {
                return SpiderHost.payloadClasses(keyword);
            } catch (Throwable e) {
                return "err " + message(e);
            }
        }

        /** 诊断：某个 payload 类的方法/字段 */
        @JavascriptInterface
        public String payloadClass(final String name) {
            try {
                return SpiderHost.payloadClass(name);
            } catch (Throwable e) {
                return "err " + message(e);
            }
        }

        /** 诊断：反射调 payload 类无参方法 */
        @JavascriptInterface
        public String payloadInvoke(final String name, final String method) {
            try {
                return SpiderHost.payloadInvoke(name, method);
            } catch (Throwable e) {
                return "err " + message(e);
            }
        }

        /** 诊断：直接调 payload 的代理实现 */
        @JavascriptInterface
        public String proxyCall(final String doVal, final String url, final String headers) {
            try {
                return SpiderHost.callProxy(doVal, url, headers);
            } catch (Throwable e) {
                return "err " + message(e);
            }
        }

        /** 诊断：尝试拉起内置代理并真发一次 HTTP，结果走 __possiNetDone 回传 */
        @JavascriptInterface
        public void proxyProbe(final String sampleUrl, final String cbId) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String result;
                    try {
                        result = SpiderHost.probe(sampleUrl);
                    } catch (Throwable e) {
                        result = "err " + message(e);
                    }
                    deliver(cbId, result);
                }
            }, "possi-proxy").start();
        }

        /** 交给 Media3 内置播放器（支持自定义 UA / Referer 等请求头 + 画面缩放等偏好） */
        @JavascriptInterface
        public void play(final String url, final String title, final String headers) {
            play2(url, title, headers, "");
        }

        /** 带播放偏好（画面缩放 / 硬解）的版本；页面用 4 个参数调用 */
        @JavascriptInterface
        public void play2(final String url, final String title, final String headers,
                          final String extra) {
            if (url == null || url.isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent i = new Intent(MainActivity.this, PlayerActivity.class);
                        /* 蜘蛛原画线路给的是 127.0.0.1:-1/…（代理还没起时的占位端口），
                           这里把内置代理拉起来并换成真实端口，否则 EXO 只会
                           报 IO_UNSPECIFIED / Source error，点了集数就回桌面。 */
                        String realUrl = P2PEngine.adaptUrl(MainActivity.this,
                                SpiderHost.fixProxyUrl(url));
                        if (FULL_HANDOFF_PLAYER != null) {
                            try { FULL_HANDOFF_PLAYER.release(); } catch (Throwable ignored) {}
                            FULL_HANDOFF_PLAYER = null;
                        }
                        lastPlayedUrl = realUrl;
                        lastPlayedHeaders = headers == null ? "" : headers;
                        awaitingPlayerReturn = true;
                        i.putExtra(PlayerActivity.EXTRA_URL, realUrl);
                        i.putExtra(PlayerActivity.EXTRA_TITLE, title == null ? "" : title);
                        i.putExtra(PlayerActivity.EXTRA_HEADERS, headers == null ? "" : headers);
                        i.putExtra(PlayerActivity.EXTRA_EXTRA, extra == null ? "" : extra);
                        /* 播放器已经在最上面（选集里点了另一集）就复用同一个实例，
                           走 onNewIntent 换片源 —— 不用退出去再重新进一次，
                           画面不会闪一下黑再回来。 */
                        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        startActivity(i);
                    } catch (Throwable t) {
                        PossiToast.show(MainActivity.this, "播放器启动失败：" + message(t));
                    }
                }
            });
        }

        /* ---------------- 详情页预览小窗 ----------------
           json: {url, headers, start, x, y, w, h, vw, vh}
           页面在详情数据就绪后调用：有「继续观看」记录就从上次那条地址 + 进度起播，
           没有就从第一个线路的第一集起播。 */

        @JavascriptInterface
        public void previewStart(final String json) {
            if (json == null || json.isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        previewShow(new org.json.JSONObject(json));
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        /** 只更新小窗位置（详情页内部滚动时跟着走），不动播放器 */
        @JavascriptInterface
        public void previewRect(final String json) {
            if (json == null || json.isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        org.json.JSONObject o = new org.json.JSONObject(json);
                        previewMove((float) o.optDouble("x", 0), (float) o.optDouble("y", 0),
                                (float) o.optDouble("w", 0), (float) o.optDouble("h", 0),
                                (float) o.optDouble("vw", 0), (float) o.optDouble("vh", 0));
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public void previewStop() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    previewHide();
                }
            });
        }

        @JavascriptInterface
        public String previewDebug() {
            return PREVIEW_DEBUG;
        }

        /** 详情小窗点播放 / 聚焦确认：把正在播的同一个 ExoPlayer 直接交给全屏，
            不重新问蜘蛛要地址、不重拉流。成功返回 true；没有可交的小窗返回 false */
        @JavascriptInterface
        public boolean previewToFull(final String title, final String extra) {
            final boolean[] ok = {false};
            final java.util.concurrent.CountDownLatch latch =
                    new java.util.concurrent.CountDownLatch(1);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        androidx.media3.common.Player p = null;
                        if (previewHanded != null) {
                            p = previewHanded;
                            previewHanded = null;
                            if (previewView != null) previewView.setPlayer(null);
                        } else if (previewCore != null) {
                            ExoPlayerCore core = previewCore;
                            previewCore = null;
                            /* 只摘监听 / 画面绑定，不释放播放器 */
                            p = core.detachForHandoff();
                        }
                        if (p == null) {
                            ok[0] = false;
                            latch.countDown();
                            return;
                        }
                        String url = previewSource;
                        if (url == null || url.isEmpty()) url = lastPlayedUrl;
                        if (url == null || url.isEmpty()) {
                            try { p.release(); } catch (Throwable ignored) {}
                            ok[0] = false;
                            latch.countDown();
                            return;
                        }
                        if (previewBox != null) previewBox.setVisibility(View.GONE);
                        if (HANDOFF_PLAYER != null && HANDOFF_PLAYER != p) {
                            try { HANDOFF_PLAYER.release(); } catch (Throwable ignored) {}
                            HANDOFF_PLAYER = null;
                        }
                        FULL_HANDOFF_PLAYER = p;
                        lastPlayedUrl = url;
                        lastPlayedHeaders = previewHeadersRaw == null ? "" : previewHeadersRaw;
                        awaitingPlayerReturn = true;
                        long pos = 0;
                        try { pos = p.getCurrentPosition(); } catch (Throwable ignored) {}
                        PREVIEW_DEBUG = "toFull @" + pos;
                        Intent i = new Intent(MainActivity.this, PlayerActivity.class);
                        i.putExtra(PlayerActivity.EXTRA_URL, url);
                        i.putExtra(PlayerActivity.EXTRA_TITLE, title == null ? "" : title);
                        i.putExtra(PlayerActivity.EXTRA_HEADERS, lastPlayedHeaders);
                        i.putExtra(PlayerActivity.EXTRA_EXTRA, extra == null ? "" : extra);
                        i.putExtra(PlayerActivity.EXTRA_ADOPT_PLAYER, true);
                        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        startActivity(i);
                        ok[0] = true;
                    } catch (Throwable t) {
                        if (FULL_HANDOFF_PLAYER != null) {
                            try { FULL_HANDOFF_PLAYER.release(); } catch (Throwable ignored) {}
                            FULL_HANDOFF_PLAYER = null;
                        }
                        ok[0] = false;
                    }
                    latch.countDown();
                }
            });
            try { latch.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (Throwable ignored) {}
            return ok[0];
        }

        /** 接棒：把全屏播放器交回来的那个实例贴到小窗里。返回 false 让页面走普通续播 */
        @JavascriptInterface
        public boolean previewAdopt(final String json) {
            if (HANDOFF_PLAYER == null) return false;
            final boolean[] ok = {false};
            final java.util.concurrent.CountDownLatch latch =
                    new java.util.concurrent.CountDownLatch(1);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        ok[0] = adoptHandoff(new org.json.JSONObject(json == null ? "{}" : json));
                    } catch (Throwable t) {
                        ok[0] = false;
                    }
                    latch.countDown();
                }
            });
            try { latch.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (Throwable ignored) {}
            return ok[0];
        }

        /** 小窗现在播到哪了（毫秒）；页面点「播放」进全屏时从这里接着播。
            JS 桥不在主线程，ExoPlayer 只能在创建它的线程上访问，所以切到 UI 线程取。 */
        @JavascriptInterface
        public long previewPos() {
            final long[] out = {0L};
            final java.util.concurrent.CountDownLatch latch =
                    new java.util.concurrent.CountDownLatch(1);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (previewHanded != null) out[0] = Math.max(0L, previewHanded.getCurrentPosition());
                        else if (previewCore != null) out[0] = previewCore.position();
                    } catch (Throwable ignored) {
                    } finally {
                        latch.countDown();
                    }
                }
            });
            try { latch.await(800, java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (Throwable ignored) {}
            return out[0];
        }

        /* ---------------- 扫码推送源仓库 ----------------
           电视上打字太痛苦：在 8899 端口起一个极小的 HTTP 服务，
           电视显示二维码，手机微信扫开填「名称 + 地址」，提交后直接回传给页面。 */

        @JavascriptInterface
        public void startRepoServer() {
            RepoServer.start(MainActivity.this, webView);
        }

        @JavascriptInterface
        public void stopRepoServer() {
            RepoServer.stop();
        }

        /**
         * 直播：直接把频道表和直播源表交给 PlayerActivity 的直播模式。
         * 全屏播放、上下换台、返回弹频道列表、菜单键换源都在原生层做 ——
         * 页面这边不用保持前台，遥控响应也不会被 WebView 拖慢。
         */
        @JavascriptInterface
        public void playLive(final String json) {
            if (json == null || json.isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent i = new Intent(MainActivity.this, PlayerActivity.class);
                        i.putExtra(PlayerActivity.EXTRA_LIVE, json);
                        startActivityForResult(i, REQ_LIVE);
                    } catch (Throwable t) {
                        PossiToast.show(MainActivity.this, "直播播放器启动失败：" + message(t));
                    }
                }
            });
        }

        @JavascriptInterface
        public String playerInfo() {
            return PlayerActivity.info();
        }

        @JavascriptInterface
        public void toast(final String msg) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    PossiToast.show(MainActivity.this, msg == null ? "" : msg);
                }
            });
        }

        @JavascriptInterface
        public String deviceInfo() {
            return Build.MANUFACTURER + " " + Build.MODEL + " · Android " +
                    Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
        }

        /* ---------------- 缓存管理 ----------------
           设置 · 高级 · 缓存管理 用的三个入口。缓存目录就是 WebView 的 cacheDir，
           里面我们自己建了两块：img（海报，LRU 淘汰）和 spider_dex（spider 解压出的 dex）。 */

        @JavascriptInterface
        public String cacheInfo() {
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                File cacheDir = getCacheDir();
                File imgDir = new File(cacheDir, "img");
                File dexDir = new File(cacheDir, "spider_dex");
                long[] img = dirSize(imgDir);
                o.put("dir", cacheDir.getAbsolutePath());
                o.put("img", img[0]);
                o.put("imgCount", img[1]);
                o.put("dex", dirSize(dexDir)[0]);
                o.put("video", MediaCache.size(MainActivity.this));
                o.put("free", cacheDir.getUsableSpace());
                o.put("imgCache", getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                        .getBoolean("imgCache", true));
                return o.toString();
            } catch (Throwable e) {
                return "{}";
            }
        }

        /** kind: img / dex / all */
        @JavascriptInterface
        public void clearCache(final String kind) {
            final File cacheDir = getCacheDir();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String k = kind == null ? "all" : kind;
                        if ("img".equals(k) || "all".equals(k)) {
                            deleteChildren(new File(cacheDir, "img"));
                        }
                        if ("dex".equals(k) || "all".equals(k)) {
                            deleteChildren(new File(cacheDir, "spider_dex"));
                        }
                        if ("video".equals(k) || "all".equals(k)) {
                            MediaCache.clear(MainActivity.this);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "possi-cache").start();
        }

        /* ---------------- 图片缓存开关 ----------------
           关掉 = 不跨会话保留（冷启动时清空）。为什么不在下载时就跳过写盘：
           跳过就只能回 base64，一屏 20 张图全塞主线程，极米上直接卡帧。 */

        @JavascriptInterface
        public boolean getImgCache() {
            return getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE).getBoolean("imgCache", true);
        }

        /** 缓存保留天数：删掉超过 days 天没碰过的海报。0 / 负数 = 不处理 */
        @JavascriptInterface
        public void trimCache(final int days) {
            if (days <= 0) return;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        long cut = System.currentTimeMillis() - days * 24L * 3600L * 1000L;
                        trimDir(new File(getCacheDir(), "img"), cut);
                    } catch (Throwable ignored) {
                    }
                }
            }, "possi-cache-trim").start();
        }

        @JavascriptInterface
        public void setImgCache(final boolean on) {
            getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                    .edit().putBoolean("imgCache", on).apply();
            if (!on) {
                /* 关掉就立刻把已经存下的清掉，用户马上能在「缓存管理」里看到存储回来了 */
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        deleteChildren(new File(getCacheDir(), "img"));
                    }
                }, "possi-cache").start();
            }
        }

        /* ---------------- 安全 DNS（DoH） ---------------- */

        @JavascriptInterface
        public String getDoh() {
            return Doh.mode(MainActivity.this);
        }

        @JavascriptInterface
        public void setDoh(final String mode) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Doh.setMode(MainActivity.this, mode == null ? "off" : mode.trim());
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        /* ---------------- 视频磁盘缓存（EXO） ---------------- */

        @JavascriptInterface
        public boolean getVideoCache() {
            return getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                    .getBoolean("videoCache", true);
        }

        @JavascriptInterface
        public void setVideoCache(final boolean on) {
            getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                    .edit().putBoolean("videoCache", on).apply();
            if (!on) MediaCache.clear(MainActivity.this);
        }

        /* ---------------- P2P / TVBus 直播引擎 ---------------- */

        @JavascriptInterface
        public boolean getP2P() {
            return P2PEngine.enabled(MainActivity.this);
        }

        @JavascriptInterface
        public void setP2P(final boolean on) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        P2PEngine.setEnabled(MainActivity.this, on);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public String p2pStatus() {
            try {
                return P2PEngine.status(MainActivity.this);
            } catch (Throwable t) {
                return "{\"enabled\":false,\"running\":false,\"port\":0,\"error\":\""
                        + message(t).replace("\"", "'") + "\"}";
            }
        }

        @JavascriptInterface
        public String p2pAdaptUrl(final String url) {
            try {
                return P2PEngine.adaptUrl(MainActivity.this, url);
            } catch (Throwable t) {
                return url == null ? "" : url;
            }
        }

        /* ---------------- 开机自启 ---------------- */

        @JavascriptInterface
        public boolean getBootStart() {
            return getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE).getBoolean("bootStart", false);
        }

        @JavascriptInterface
        public void setBootStart(boolean on) {
            getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                    .edit().putBoolean("bootStart", on).apply();
        }

        /* ---------------- 性能优化：海报解码宽度 ----------------
           设置里「性能优化」三档落到这里：流畅优先 360 / 画质优先 640。
           只影响落盘缩图的宽度（也就是内存和解码耗时），不改布局。 */

        @JavascriptInterface
        public void setImgWidth(int w) {
            int width = w < 240 ? 240 : (w > 1280 ? 1280 : w);
            if (width == imgMaxW) return;
            imgMaxW = width;
            getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                    .edit().putInt("imgMaxW", width).apply();
        }

        /* ---------------- 图形兼容：WebView 图层类型 ---------------- */

        @JavascriptInterface
        public String getHwAccel() {
            return getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                    .getString("hwAccel", "自动");
        }

        @JavascriptInterface
        public void setHwAccel(final String mode) {
            final String m = (mode == null || mode.length() == 0) ? "自动" : mode;
            getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                    .edit().putString("hwAccel", m).apply();
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    applyHwAccel(m, true);
                }
            });
        }

        /* ---------------- 明暗主题桥 ----------------
           设置里的主题偏好存在 WebView 的 localStorage（api.js savePrefs），原生侧读不到。
           同时「跟随日出日落」是 Web JS 算的（06:30/18:00），原生不该再实现一遍。
           所以由 app.js 的 applyTheme() 每次算出最终 light/dark 后回写这里，
           PlayerActivity 启动时读同一个 key 决定直播层用哪套色板。 */
        @JavascriptInterface
        public void setThemeMode(String mode) {
            if (mode == null) return;
            String m = "light".equals(mode) ? "light" : "dark";
            try {
                getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE)
                        .edit().putString("themeMode", m).apply();
            } catch (Throwable ignored) {
            }
        }

        /* ---------------- 继续观看 ----------------
           PlayerActivity 退出时把进度写进 PREFS_RESUME，这里只负责读和删。 */

        @JavascriptInterface
        public String resumeList() {
            return getSharedPreferences(PREFS_RESUME, MODE_PRIVATE).getString("list", "[]");
        }

        @JavascriptInterface
        public void clearResume() {
            getSharedPreferences(PREFS_RESUME, MODE_PRIVATE).edit().remove("list").apply();
        }

        /** 删掉单条（id = 页面传的 title|url 的 hashCode 字符串） */
        @JavascriptInterface
        public void dropResume(String id) {
            if (id == null || id.isEmpty()) return;
            try {
                android.content.SharedPreferences sp =
                        getSharedPreferences(PREFS_RESUME, MODE_PRIVATE);
                org.json.JSONArray arr = new org.json.JSONArray(sp.getString("list", "[]"));
                org.json.JSONArray out = new org.json.JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject it = arr.optJSONObject(i);
                    if (it == null) continue;
                    if (id.equals(it.optString("id", ""))) continue;
                    out.put(it);
                }
                sp.edit().putString("list", out.toString()).apply();
            } catch (Throwable ignored) {
            }
        }

        private String errorText(Throwable e) {
            return "__ERROR__:" + message(e);
        }

        /** 把原生线程的结果送回页面（必须切回 UI 线程调用 evaluateJavascript） */
        private void deliver(final String cbId, final String result) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (webView == null) return;
                    try {
                        String js = "window.__possiNetDone&&window.__possiNetDone(" +
                                org.json.JSONObject.quote(cbId) + "," +
                                org.json.JSONObject.quote(result) + ");";
                        webView.evaluateJavascript(js, null);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        /** 亮度结果回传（回调名再分一路，歌词页自动反色用） */
        private void deliverLuma(final String cbId, final String result) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (webView == null) return;
                    try {
                        String js = "window.__possiLumaDone&&window.__possiLumaDone(" +
                                org.json.JSONObject.quote(cbId) + "," +
                                org.json.JSONObject.quote(result) + ");";
                        webView.evaluateJavascript(js, null);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        /** 图片结果回传（回调名不同，避免和文本通道串味） */
        private void deliverImg(final String cbId, final String result) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (webView == null) return;
                    try {
                        String js = "window.__possiImgDone&&window.__possiImgDone(" +
                                org.json.JSONObject.quote(cbId) + "," +
                                org.json.JSONObject.quote(result) + ");";
                        webView.evaluateJavascript(js, null);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        private String message(Throwable e) {
            String m = e.getMessage();
            if (m == null || m.isEmpty()) m = e.getClass().getSimpleName();
            return m;
        }
    }
}
