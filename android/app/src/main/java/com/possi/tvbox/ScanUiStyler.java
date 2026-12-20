package com.possi.tvbox;

import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;

import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * 网盘扫码层换皮：饭太硬的加固蜘蛛要登录百度 / UC 等网盘时，会自己弹一个
 * 纯二维码的 AlertDialog + 系统 Toast。
 * 这里不改蜘蛛逻辑，只轮询 WindowManagerGlobal 里新冒出来的窗口：
 *  1) 把蜘蛛 AlertDialog 的 custom 内容换成 Possi 液态玻璃卡片（TV 深色 / 手机浅色·深色）；
 *  2) 蜘蛛那条「网盘源需使用 UC 浏览器 APP 扫码登录…」的提示揉进卡片标题，
 *     系统 Toast（手机由 SystemToastHook 在入口拦下，TV 兜底扫 TYPE_TOAST 窗口）不再独立弹出；
 *  3) 解码二维码 URL，识别对应网盘；若本机装了对应网盘 App，卡片上给出
 *     「用本机 XX 直接授权」按钮，点一下直接打开 App 的确认登录页；
 *  4) 弹窗窗口保留，返回键依旧交给蜘蛛的 OnDismissListener 取消登录。
 */
public final class ScanUiStyler {

    private static final String TAG = "PossiScan";

    private static final String TAG_CARD = "possi_scan_card";
    private static final String TAG_QR = "possi_scan_qr";
    private static final String TAG_TITLE = "possi_scan_title";
    private static final String TAG_SUB = "possi_scan_sub";
    private static final String TAG_HINT = "possi_scan_hint";
    private static final String TAG_AUTH = "possi_scan_auth";
    private static final long WATCH_MS = 5 * 60 * 1000L;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static WeakReference<Activity> ACT;
    private static volatile long watchUntil = 0L;

    /* 手机版（液态玻璃浅/深色）还是 TV 深色 */
    private static volatile boolean phoneStyle = false;
    private static volatile boolean darkStyle = false;

    /* 蜘蛛提示里写的网盘名（UC浏览器 / 百度网盘 / …），用于卡片标题与授权按钮 */
    private static volatile String provider = "";

    private static WeakReference<ImageView> curOrig;
    private static WeakReference<ImageView> curQr;
    private static WeakReference<View> curCard;
    private static Drawable curDrawable;
    private static boolean tokenQrMode;
    private static String tokenQrTip = "";

    private static volatile String curQrUrl = "";
    private static volatile String curDialogText = "";
    private static volatile Bitmap curQrBmp;
    private static volatile int qrGen = 0;
    private static volatile boolean launchedAuth = false;
    private static volatile int autoAuthGen = -1;

    private static final class Pal {
        final int sheet, line, pill, ink, ink2, ink3, qrBg, primaryBg, primaryInk;

        Pal(int sheet, int line, int pill, int ink, int ink2, int ink3, int qrBg, int primaryBg, int primaryInk) {
            this.sheet = sheet;
            this.line = line;
            this.pill = pill;
            this.ink = ink;
            this.ink2 = ink2;
            this.ink3 = ink3;
            this.qrBg = qrBg;
            this.primaryBg = primaryBg;
            this.primaryInk = primaryInk;
        }
    }

    private static final Pal TV_PAL = new Pal(
            0xF21A1A1C, 0x26FFFFFF, 0x14FFFFFF, 0xFFF4F4F6, 0x99F4F4F6, 0x66F4F4F6,
            0xFFFFFFFF, 0xFFFFFFFF, 0xFF17171A);

    private static final Pal PHONE_LIGHT_PAL = new Pal(
            0xF7FFFFFF, 0x1F0C0D10, 0x120C0D10, 0xFF0C0D10, 0x990C0D10, 0x6B0C0D10,
            0xFFFFFFFF, 0xFF0C0D10, 0xFFFFFFFF);

    private static final Pal PHONE_DARK_PAL = new Pal(
            0xF2181A21, 0x24FFFFFF, 0x1AFFFFFF, 0xFFF3F3F5, 0xB8FFFFFF, 0x8AFFFFFF,
            0xFFFFFFFF, 0xFFF3F3F5, 0xFF0C0D10);

    private static Pal curPal = TV_PAL;

    private ScanUiStyler() {
    }

    private static Pal pal() {
        if (!phoneStyle) return TV_PAL;
        return darkStyle ? PHONE_DARK_PAL : PHONE_LIGHT_PAL;
    }

    /** 手机 Activity onResume 时登记宿主，扫码层/Toast 才能挂在当前页面上 */
    public static void setHost(Activity a) {
        if (a != null) ACT = new WeakReference<>(a);
    }

    public static void setPhoneStyle(boolean phone, boolean dark) {
        phoneStyle = phone;
        darkStyle = dark;
    }

    /** 蜘蛛调用开始前 arm 一下：之后 5 分钟内出现的扫码弹窗/提示都会被换皮 */
    public static void arm(Activity a) {
        if (a != null) ACT = new WeakReference<>(a);
        provider = "";
        watchUntil = SystemClock.uptimeMillis() + WATCH_MS;
        H.removeCallbacks(tick);
        H.postDelayed(tick, 120L);
    }

    /** 兼容 TV MainActivity 旧签名 */
    public static void arm(MainActivity a) {
        arm((Activity) a);
    }

    /** 数据引擎（隐藏 WebView）发起 spider 调用前调用：宿主由 onResume 登记 */
    public static void armHost() {
        H.post(new Runnable() {
            @Override
            public void run() {
                Activity a = ACT != null ? ACT.get() : null;
                if (a != null && !a.isFinishing() && !a.isDestroyed()) arm(a);
            }
        });
    }

    /**
     * SystemToastHook 截获到的系统 Toast 文案：扫码提示只更新卡片文案，不再弹；
     * 其它提示转成 Possi 玻璃胶囊。
     */
    public static void consumeToastText(String text) {
        if (text == null || text.isEmpty()) return;
        if (isScanInstruction(text)) {
            String p = extractProvider(text);
            if (!p.isEmpty()) provider = p;
            return;
        }
        Activity a = ACT != null ? ACT.get() : null;
        if (a != null && !a.isFinishing() && !a.isDestroyed()) {
            PossiToast.show(a, text);
        }
    }

    private static final Runnable tick = new Runnable() {
        @Override
        public void run() {
            Activity a = ACT != null ? ACT.get() : null;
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
        curCard = null;
        curDrawable = null;
        tokenQrMode = false;
        tokenQrTip = "";
        curQrUrl = "";
        curDialogText = "";
        launchedAuth = false;
        provider = "";
        qrGen++;
    }

    /** 扫一轮窗口；返回 true 表示当前还有扫码弹窗/待隐藏的扫码 Toast */
    private static boolean stylePass() {
        List<View> views = new ArrayList<>();
        List<WindowManager.LayoutParams> params = new ArrayList<>();
        if (!readWindows(views, params)) return false;

        boolean active = false;
        /* 第一轮处理 Toast 窗口（仅 TV / 未拦截成功的兜底；手机已被 SystemToastHook 在入口拦下） */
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
                        if (!p.isEmpty()) provider = p;
                        if (root.getAlpha() != 0f) root.setAlpha(0f);
                    } else if (root.getAlpha() != 0f) {
                        root.setAlpha(0f);
                        if (s != null && !s.isEmpty()) {
                            Activity a = ACT != null ? ACT.get() : null;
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
        return active;
    }

    /** 从「网盘源需使用 UC浏览器 APP扫码登录（…）」里取出「UC浏览器」 */
    private static String extractProvider(String s) {
        if (s == null) return "";
        int i = s.indexOf("使用");
        if (i < 0) return "";
        int start = i + 2;
        int j = s.indexOf("APP", start);
        if (j <= start) j = s.indexOf("App", start);
        if (j <= start) j = s.indexOf("扫码", start);
        if (j <= start) j = s.indexOf("（", start);
        if (j <= start) return "";
        return s.substring(start, j).trim();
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
        } catch (Throwable t) {
            Log.w(TAG, "readWindows: " + t);
            return false;
        }
    }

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

    private static boolean isScanInstruction(String s) {
        if (s == null) return false;
        if (s.contains("网盘源")) return true;
        if (s.contains("扫码") && (s.contains("登录") || s.contains("授权"))) return true;
        return s.contains("使用") && s.contains("扫码")
                && (s.contains("APP") || s.contains("App") || s.contains("Doh") || s.contains("DNS"));
    }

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
            if (qr == null) return false;
            FrameLayout box = (FrameLayout) custom;
            String origText = collectOriginalText(box);
            curDialogText = origText == null ? "" : origText;
            tokenQrMode = isTokenQrText(origText);
            tokenQrTip = origText == null ? "" : origText.trim();
            curQrUrl = "";
            curQrBmp = qr;
            launchedAuth = false;
            curPal = pal();
            injectCard(box, orig, qr);
            curOrig = new WeakReference<>(orig);
            curDrawable = orig.getDrawable();
            final int gen = ++qrGen;
            decodeQrAsync(qr, gen);
            return true;
        }

        if (orig != null && orig.getDrawable() != curDrawable) {
            curDialogText = collectOriginalText((ViewGroup) custom);
            Bitmap fresh = grabBitmap(orig);
            if (fresh != null) {
                curDrawable = orig.getDrawable();
                ImageView mine = curQr != null ? curQr.get() : null;
                if (mine == null) {
                    View c = boxFindTag(card, TAG_QR);
                    if (c instanceof ImageView) mine = (ImageView) c;
                }
                if (mine != null) mine.setImageBitmap(fresh);
                curQrUrl = "";
                curQrBmp = fresh;
                final int gen = ++qrGen;
                decodeQrAsync(fresh, gen);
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

    private static boolean isTokenQrText(String s) {
        if (s == null || s.isEmpty()) return false;
        return s.contains("Cookie") || s.contains("Token") || s.contains("推送");
    }

    private static void updateCardTexts(View card) {
        View tvTitle = boxFindTag(card, TAG_TITLE);
        View tvSub = boxFindTag(card, TAG_SUB);
        View tvAuth = boxFindTag(card, TAG_AUTH);
        View tvHint = boxFindTag(card, TAG_HINT);
        if (tokenQrMode) {
            if (tvTitle instanceof TextView) ((TextView) tvTitle).setText("扫码完成授权");
            if (tvSub instanceof TextView) ((TextView) tvSub).setText(tokenQrTip.isEmpty() ? "请使用对应 App 扫码完成授权" : tokenQrTip);
            if (tvAuth != null) tvAuth.setVisibility(View.GONE);
            return;
        }
        String p = provider == null ? "" : provider.trim();
        NetdiskBrands.Brand brand = resolveBrand(card.getContext(), p);
        String showProvider = !p.isEmpty() ? p : (brand != null ? brand.appName : "");
        boolean installed = brand != null && isInstalled(card.getContext(), brand);
        boolean canAuth = brand != null && !curQrUrl.isEmpty() && installed;
        if (tvTitle instanceof TextView) {
            String t;
            if (brand != null && !installed) t = "登录「" + brand.appName + "」";
            else if (!showProvider.isEmpty()) t = "使用" + showProvider + "扫码登录";
            else t = "扫码登录网盘";
            ((TextView) tvTitle).setText(t);
        }
        if (tvSub instanceof TextView) {
            if (brand != null && !installed) {
                ((TextView) tvSub).setText("本机未安装「" + brand.appName + "」App，安装后即可一键授权");
            } else if (canAuth) {
                ((TextView) tvSub).setText(brand.browser
                        ? "打开「" + brand.appName + "」→「扫一扫」→ 相册选刚保存的二维码确认登录"
                        : "点击下方按钮由本机「" + brand.appName + "」识别二维码并确认授权");
            } else {
                ((TextView) tvSub).setText(showProvider.isEmpty()
                        ? "用手机扫一扫，完成后自动播放"
                        : ("用「" + showProvider + "」扫一扫，完成后自动播放"));
            }
        }
        if (tvAuth instanceof TextView) {
            TextView btn = (TextView) tvAuth;
            if (canAuth) {
                btn.setVisibility(View.VISIBLE);
                btn.setText(launchedAuth
                        ? ("已打开「" + brand.appName + "」，确认后返回")
                        : (brand.browser ? ("打开「" + brand.appName + "」扫一扫")
                                         : ("用本机「" + brand.appName + "」一键授权")));
            } else if (brand != null && !installed && brand.downloadUrl != null && !brand.downloadUrl.isEmpty()) {
                /* 没装对应网盘 App：给一个去安装的入口，装完回来就是一键授权 */
                btn.setVisibility(View.VISIBLE);
                btn.setText("安装「" + brand.appName + "」App");
            } else {
                btn.setVisibility(View.GONE);
            }
        }
        if (tvHint instanceof TextView && !launchedAuth) {
            ((TextView) tvHint).setText("授权后自动开始播放 · 返回键取消");
        }
    }

    private static NetdiskBrands.Brand resolveBrand(Context ctx, String p) {
        NetdiskBrands.Brand b = NetdiskBrands.match(p);
        if (b != null) return b;
        /* 弹窗原文（如「请使用夸克APP扫码登录」）比 URL host 可靠：夸克/UC 可能共用 uc.cn 域名 */
        if (!curDialogText.isEmpty()) {
            b = NetdiskBrands.match(curDialogText);
            if (b != null) return b;
        }
        if (!curQrUrl.isEmpty()) {
            try {
                b = NetdiskBrands.matchHost(Uri.parse(curQrUrl).getHost());
                if (b != null) return b;
            } catch (Throwable ignored) {
            }
            /* 整个 URL 文本里带网盘标识（如 /apps/xxx/scan_confirm?…uc…）也认 */
            b = NetdiskBrands.matchHost(curQrUrl);
            if (b != null) return b;
        }
        return null;
    }

    /**
     * 拉起本机网盘 App 完成授权：
     *  1) 浏览器类（UC / 夸克）→ 直接用 App 打开扫码确认 URL，App 自带登录态，确认页自动通过；
     *  2) 原生网盘 App（百度网盘 / 阿里云盘 / 天翼 / 迅雷 …）→ 把二维码图片通过 ACTION_SEND 交给
     *     App 的「识图扫码」页（如百度网盘 NetdiskOpenImage2ScanActivity），App 自己识别二维码后弹确认登录；
     *  3) 没有识图入口再退回 URL VIEW（App 注册过的域名）→ 启动页兜底。
     */
    private static Intent buildAuthIntent(Context ctx, NetdiskBrands.Brand brand, String url) {
        if (ctx == null || brand == null || url == null || url.isEmpty()) return null;
        if (brand.browser) {
            ComponentName comp = findBrowserViewTarget(ctx, brand, url);
            if (comp != null) {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.setComponent(comp);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                return i;
            }
        }
        Intent img = buildQrImageSendIntent(ctx, brand);
        if (img != null) return img;
        try {
            Intent probe = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            List<ResolveInfo> ris = ctx.getPackageManager().queryIntentActivities(probe, 0);
            if (ris != null) {
                for (String pkg : brand.packages) {
                    for (ResolveInfo ri : ris) {
                        if (ri.activityInfo != null && pkg.equals(ri.activityInfo.packageName)) {
                            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                            i.setComponent(new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            return i;
                        }
                    }
                }
            }
            for (String pkg : brand.packages) {
                if (!isInstalled(ctx, pkg)) continue;
                Intent li = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (li != null) {
                    li.setData(Uri.parse(url));
                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    return li;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static ComponentName findBrowserViewTarget(Context ctx, NetdiskBrands.Brand brand, String url) {
        try {
            Intent probe = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            List<ResolveInfo> ris = ctx.getPackageManager().queryIntentActivities(probe, 0);
            if (ris != null) {
                for (String pkg : brand.packages) {
                    for (ResolveInfo ri : ris) {
                        if (ri.activityInfo != null && pkg.equals(ri.activityInfo.packageName)) {
                            return new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                        }
                    }
                }
            }
            /* 夸克等不声明通用 http 隐式 VIEW（查不到 ResolveInfo），按已知浏览器主入口拉起 */
            for (String pkg : brand.packages) {
                if (!isInstalled(ctx, pkg)) continue;
                if ("com.quark.browser".equals(pkg)) return new ComponentName(pkg, "com.ucpro.MainActivity");
                Intent li = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (li != null && li.getComponent() != null) return li.getComponent();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 把二维码图片交给网盘 App 的识图扫码 Activity（ACTION_SEND image/*），App 识别后直接弹确认授权 */
    private static Intent buildQrImageSendIntent(Context ctx, NetdiskBrands.Brand brand) {
        Bitmap bmp = curQrBmp;
        if (ctx == null || brand == null || bmp == null) return null;
        try {
            Intent q = new Intent(Intent.ACTION_SEND);
            q.setType("image/*");
            List<ResolveInfo> ris = ctx.getPackageManager().queryIntentActivities(q, 0);
            if (ris == null) return null;
            ResolveInfo best = null;
            int bestScore = 0;
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo == null) continue;
                boolean pkgOk = false;
                for (String pkg : brand.packages) {
                    if (pkg.equals(ri.activityInfo.packageName)) { pkgOk = true; break; }
                }
                if (!pkgOk) continue;
                String an = ri.activityInfo.name.toLowerCase(java.util.Locale.ROOT);
                /* 按名字打分：明确「图片转扫码」的最高；OCR / 试卷 / 翻译 / 去水印这些「scan」类工具页不算 */
                int sc = 0;
                if (an.contains("image2scan") || an.contains("openimage2scan")) sc = 100;
                else if (an.contains("qr") || an.contains("qrcode") || an.contains("scanresult")) sc = 90;
                else if (an.contains("scan")) {
                    boolean tool = an.contains("paper") || an.contains("word") || an.contains("pdf")
                            || an.contains("eraser") || an.contains("translate") || an.contains("solve")
                            || an.contains("handwriting") || an.contains("watermark") || an.contains("excel")
                            || an.contains("ocr") || an.contains("ppt");
                    sc = tool ? 0 : 50;
                }
                if (sc <= 0) continue;
                if (bestScore < sc) { best = ri; bestScore = sc; }
                if (sc >= 100) break;
            }
            if (best == null) return null;
            Uri uri = saveQrToMediaStore(ctx, bmp);
            if (uri == null) return null;
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.setClipData(ClipData.newRawUri("qr", uri));
            i.setComponent(new ComponentName(best.activityInfo.packageName, best.activityInfo.name));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            Log.i(TAG, "qr image -> " + best.activityInfo.name);
            return i;
        } catch (Throwable t) {
            Log.w(TAG, "qr send intent: " + t);
            return null;
        }
    }

    /** 把当前二维码落到相册（Pictures/Possi），供网盘 App 的识图扫码页读取；先清掉上一张 */
    private static Uri saveQrToMediaStore(Context ctx, Bitmap bmp) {
        try {
            if (Build.VERSION.SDK_INT < 29) return null;
            android.content.ContentResolver cr = ctx.getContentResolver();
            try {
                cr.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        MediaStore.Images.Media.DISPLAY_NAME + " LIKE ?", new String[]{"possi_qr_%"});
            } catch (Throwable ignored) {
            }
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, "possi_qr_" + System.currentTimeMillis() + ".png");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Possi");
            Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return null;
            OutputStream os = cr.openOutputStream(uri);
            if (os == null) return null;
            bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
            os.close();
            return uri;
        } catch (Throwable t) {
            Log.w(TAG, "saveQr: " + t);
            return null;
        }
    }

    private static boolean isInstalled(Context ctx, NetdiskBrands.Brand brand) {
        if (ctx == null || brand == null || brand.packages == null) return false;
        for (String pkg : brand.packages) {
            if (isInstalled(ctx, pkg)) return true;
        }
        return false;
    }

    private static boolean isInstalled(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void launchLocalAuth(View card) {
        Activity a = ACT != null ? ACT.get() : null;
        if (a == null || curQrUrl.isEmpty()) return;
        Context ctx = card.getContext();
        NetdiskBrands.Brand brand = resolveBrand(ctx, provider == null ? "" : provider);
        if (brand == null) {
            PossiToast.show(a, "未识别到对应的网盘 App");
            return;
        }
        if (!isInstalled(ctx, brand)) {
            try {
                if (brand.downloadUrl != null && !brand.downloadUrl.isEmpty()) {
                    Intent dl = new Intent(Intent.ACTION_VIEW, Uri.parse(brand.downloadUrl));
                    dl.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    a.startActivity(dl);
                    return;
                }
            } catch (Throwable ignored) {
            }
            PossiToast.show(a, "本机未安装「" + brand.appName + "」App，安装后即可一键授权");
            updateCardTexts(card);
            return;
        }
        Intent i = buildAuthIntent(ctx, brand, curQrUrl);
        if (i == null) {
            PossiToast.show(a, "未找到「" + brand.appName + "」的授权入口");
            return;
        }
        try {
            /* 浏览器类（夸克 / UC）直接打开扫码 URL 通常只是普通网页、不会自动确认；
               把二维码存进相册，用户回到 App「扫一扫 → 相册」选这张图即可真正确认登录 */
            if (brand.browser && curQrBmp != null) saveQrToMediaStore(ctx, curQrBmp);
            a.startActivity(i);
            Log.i(TAG, "launched auth: " + brand.name + " -> "
                    + (i.getComponent() != null ? i.getComponent().flattenToShortString() : String.valueOf(i.getData())));
            launchedAuth = true;
            View hint = boxFindTag(card, TAG_HINT);
            if (hint instanceof TextView) {
                ((TextView) hint).setText(brand.browser
                        ? ("已打开「" + brand.appName + "」：点「扫一扫」→ 相册选刚保存的二维码确认，返回自动播放")
                        : "已打开「" + brand.appName + "」，确认授权后返回即可自动播放");
            }
            updateCardTexts(card);
        } catch (Throwable t) {
            PossiToast.show(a, "打开「" + brand.appName + "」失败");
        }
    }

    private static void decodeQrAsync(final Bitmap bmp, final int gen) {
        if (bmp == null) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String url = decodeQr(bmp);
                if (url == null || url.isEmpty()) return;
                H.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != qrGen) return;
                        curQrUrl = url;
                        curQrBmp = bmp;
                        Log.i(TAG, "qr decoded: " + url);
                        View card = curCard != null ? curCard.get() : null;
                        if (card != null) {
                            updateCardTexts(card);
                            if (!launchedAuth && autoAuthGen != gen) {
                                autoAuthGen = gen;
                                /* 二维码解出且本机装了对应网盘 App：自动拉起授权（浏览器类直接确认 / 原生 App 识图扫码） */
                                H.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (gen != qrGen || launchedAuth) return;
                                        View c = curCard != null ? curCard.get() : null;
                                        if (c == null) return;
                                        Context cx = c.getContext();
                                        NetdiskBrands.Brand brand = resolveBrand(cx, provider == null ? "" : provider);
                                        if (brand != null && isInstalled(cx, brand) && buildAuthIntent(cx, brand, curQrUrl) != null) {
                                            Log.i(TAG, "auto launch auth: " + brand.name + " " + curQrUrl);
                                            launchLocalAuth(c);
                                        } else if (brand != null && !isInstalled(cx, brand)) {
                                            Log.i(TAG, "auto launch skip, not installed: " + brand.appName);
                                            updateCardTexts(c);
                                        }
                                    }
                                }, 450L);
                            }
                        }
                    }
                });
            }
        }, "possi-scan-qr").start();
    }

    private static String decodeQr(Bitmap bmp) {
        try {
            int w = bmp.getWidth();
            int h = bmp.getHeight();
            if (w <= 0 || h <= 0) return "";
            int[] pixels = new int[w * h];
            bmp.getPixels(pixels, 0, w, 0, 0, w, h);
            RGBLuminanceSource src = new RGBLuminanceSource(w, h, pixels);
            BinaryBitmap bb = new BinaryBitmap(new HybridBinarizer(src));
            return new MultiFormatReader().decode(bb).getText();
        } catch (Throwable t) {
            return "";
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

    /* ---------------------------- Possi 液态玻璃卡片 ---------------------------- */

    private static void injectCard(FrameLayout custom, ImageView orig, Bitmap qrBmp) {
        Context ctx = custom.getContext();
        float dp = ctx.getResources().getDisplayMetrics().density;
        Pal pal = curPal;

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
        bg.setColor(pal.sheet);
        bg.setCornerRadius(28f * dp);
        bg.setStroke(Math.max(1, Math.round(dp)), pal.line);
        card.setBackground(bg);
        int padH = Math.round((phoneStyle ? 28f : 34f) * dp);
        card.setPadding(padH, Math.round((phoneStyle ? 26f : 30f) * dp),
                padH, Math.round((phoneStyle ? 22f : 26f) * dp));
        card.setElevation(18f * dp);
        card.setMinimumWidth(Math.round((phoneStyle ? 330f : 360f) * dp));
        curCard = new WeakReference<View>(card);

        TextView pill = new TextView(ctx);
        pill.setText(tokenQrMode ? "扫码授权" : "扫码登录");
        pill.setTextColor(pal.ink2);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        pill.setIncludeFontPadding(false);
        pill.setLetterSpacing(0.08f);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(pal.pill);
        pillBg.setCornerRadius(999f * dp);
        pillBg.setStroke(Math.max(1, Math.round(dp)), pal.line);
        pill.setBackground(pillBg);
        pill.setPadding(Math.round(14f * dp), Math.round(6f * dp),
                Math.round(14f * dp), Math.round(6f * dp));
        card.addView(pill, lpWrap(0));

        TextView title = new TextView(ctx);
        title.setTag(TAG_TITLE);
        title.setText(tokenQrMode ? "扫码完成授权" : "扫码登录网盘");
        title.setTextColor(pal.ink);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setIncludeFontPadding(false);
        title.setGravity(Gravity.CENTER);
        card.addView(title, lpWrap(Math.round(14f * dp)));

        TextView sub = new TextView(ctx);
        sub.setTag(TAG_SUB);
        sub.setText(tokenQrMode && !tokenQrTip.isEmpty()
                ? tokenQrTip : "用手机扫一扫，完成后自动播放");
        sub.setTextColor(pal.ink2);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        sub.setIncludeFontPadding(false);
        sub.setGravity(Gravity.CENTER);
        sub.setLineSpacing(0f, 1.18f);
        card.addView(sub, lpWrap(Math.round(8f * dp)));

        FrameLayout qrBox = new FrameLayout(ctx);
        GradientDrawable qrBg = new GradientDrawable();
        qrBg.setColor(pal.qrBg);
        qrBg.setCornerRadius(20f * dp);
        qrBox.setBackground(qrBg);
        int qrPad = Math.round(16f * dp);
        qrBox.setPadding(qrPad, qrPad, qrPad, qrPad);
        int qrSize = Math.round((phoneStyle ? 188f : 200f) * dp);

        ImageView mine = new ImageView(ctx);
        mine.setTag(TAG_QR);
        mine.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mine.setImageBitmap(qrBmp);
        FrameLayout.LayoutParams qlp = new FrameLayout.LayoutParams(qrSize, qrSize, Gravity.CENTER);
        qrBox.addView(mine, qlp);
        curQr = new WeakReference<>(mine);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = Math.round(20f * dp);
        boxLp.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(qrBox, boxLp);

        /* 本机网盘 App 一键授权按钮（解码出 URL + 识别网盘 + 本机安装了对应 App 才显示） */
        TextView auth = new TextView(ctx);
        auth.setTag(TAG_AUTH);
        auth.setText("用本机 App 直接授权");
        auth.setTextColor(pal.primaryInk);
        auth.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        auth.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        auth.setIncludeFontPadding(false);
        auth.setGravity(Gravity.CENTER);
        GradientDrawable authBg = new GradientDrawable();
        authBg.setColor(pal.primaryBg);
        authBg.setCornerRadius(999f * dp);
        auth.setBackground(authBg);
        auth.setPadding(Math.round(16f * dp), Math.round(12f * dp),
                Math.round(16f * dp), Math.round(12f * dp));
        auth.setVisibility(View.GONE);
        auth.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchLocalAuth(v.getParent() instanceof View ? (View) v.getParent() : v);
            }
        });
        LinearLayout.LayoutParams authLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        authLp.topMargin = Math.round(18f * dp);
        authLp.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(auth, authLp);

        TextView hint = new TextView(ctx);
        hint.setTag(TAG_HINT);
        hint.setText("授权后自动开始播放 · 返回键取消");
        hint.setTextColor(pal.ink3);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        hint.setIncludeFontPadding(false);
        hint.setGravity(Gravity.CENTER);
        card.addView(hint, lpWrap(Math.round(16f * dp)));

        TextView foot = new TextView(ctx);
        foot.setText("二维码失效请返回后重新点播放");
        foot.setTextColor(pal.ink3);
        foot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        foot.setIncludeFontPadding(false);
        foot.setGravity(Gravity.CENTER);
        card.addView(foot, lpWrap(Math.round(6f * dp)));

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