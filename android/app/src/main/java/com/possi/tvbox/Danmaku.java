package com.possi.tvbox;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Possi · 弹幕拉取
 *
 * TVBox 的 spider 协议本身不带弹幕，这里走两条路：
 *   A) 直链反查：接口模板里带 {url}，把视频直链塞进去查（很多影视仓的分支这么干）
 *   B) 标题匹配：接口模板里带 {title}，先搜剧集再按 episodeId 取弹幕（弹弹play 那一套）
 *
 * 内置候选里两种都有，按顺序试，谁先返回非空就用谁 —— 公共弹幕服务经常挂，
 * 挂一个就换下一个，不至于让「弹幕」这个开关变成摆设。
 * 用户在设置里填了自己的接口，就只用自己的，不试候选。
 *
 * 返回格式各站不统一，这里同时兼容四种：
 *   1) {"data":[{time,text,color}]} / {"comments":[...]} / 直接数组
 *   2) 字段名 t/m/c、time/msg、position 等常见别名
 *   3) 弹弹play：{"comments":[{"p":"12.5,1,25,16777215,...","m":"文字"}]}
 *   4) B 站 XML：<d p="12.5,1,25,16777215,...">文字</d>
 * 拉不到就当这个片源没有弹幕，不弹错误框、不影响播放。
 */
public final class Danmaku {

    /** 老版本设置页文案里引用的默认接口，保留给外部调用 */
    public static final String DEFAULT_API = "https://dmku.hls.one/?ac=dm&url={url}";

    /**
     * 内置候选（按顺序尝试）：
     *   前两个是直链反查的老接口，后两个是弹弹play 兼容的公共实例。
     *   都连不上时弹幕就是「暂无」，不会阻塞播放。
     */
    private static final String[] CANDIDATES = {
            "https://dmku.hls.one/?ac=dm&url={url}",
            "https://api.danmu.icu/api/v2",
            "https://fc.lyz05.cn/87654321/api/v2",
            "https://danmu.56uxi.com/api/v2"
    };

    public interface Callback {
        void onResult(List<DanmakuView.Item> items, String error);
    }

    private Danmaku() {
    }

    public static void load(final String videoUrl, final String title,
                            final String apiTemplate, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<DanmakuView.Item> out = null;
                String err = null;
                try {
                    out = resolve(videoUrl, title, apiTemplate);
                } catch (Throwable e) {
                    err = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                final List<DanmakuView.Item> r = out;
                final String e2 = err;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onResult(r, e2);
                    }
                });
            }
        }, "possi-danmaku").start();
    }

    /** 用户填了接口就只试它；没填就依次试内置候选，第一个有结果的胜出 */
    private static List<DanmakuView.Item> resolve(String videoUrl, String title, String apiTemplate) {
        String custom = apiTemplate == null ? "" : apiTemplate.trim();
        if (!custom.isEmpty()) {
            try {
                List<DanmakuView.Item> one = fetch(videoUrl, title, custom);
                if (one != null && !one.isEmpty()) return one;
            } catch (Throwable ignored) {
            }
            return null;
        }
        for (String tpl : CANDIDATES) {
            try {
                List<DanmakuView.Item> one = fetch(videoUrl, title, tpl);
                if (one != null && !one.isEmpty()) return one;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }


    /**
     * 同步拉取（调用方放后台线程）：优先蜘蛛 playerContent 自带的 danmaku 代理地址
     * （玩偶哥哥等 FongMi 系源会返回 http://127.0.0.1:-1/proxy?do=danmu...，由内置代理转到
     *  spider 的 ProxyOrigin，能取到源站自己的弹幕），拿不到再回退 B 站正片弹幕 / 用户自定义接口。
     */
    public static List<DanmakuView.Item> fetchSmart(String videoUrl, String title,
                                                   String spiderDanmakuUrl, String apiTemplate) {
        return fetchSmart(videoUrl, title, spiderDanmakuUrl, apiTemplate, 0);
    }

    public static List<DanmakuView.Item> fetchSmart(String videoUrl, String title,
                                                   String spiderDanmakuUrl, String apiTemplate, int episode) {
        List<DanmakuView.Item> out = new ArrayList<>();
        String raw = spiderDanmakuUrl == null ? "" : spiderDanmakuUrl.trim();
        if (!raw.isEmpty()) {
            try {
                if (raw.startsWith("/")) raw = "http://127.0.0.1:-1" + raw;
                String fixed = SpiderHost.fixProxyUrl(raw);
                String body = get(fixed);
                List<DanmakuView.Item> one = (body != null && !body.trim().isEmpty()) ? parseAny(body) : null;
                if (one != null && !one.isEmpty()) out.addAll(one);
                Log.i("PossiDanmaku", "spider dm bodyLen=" + (body == null ? -1 : body.length())
                        + " parsed=" + (one == null ? 0 : one.size()));
                if (body != null && !body.isEmpty()) {
                    Log.i("PossiDanmaku", "spider dm head=" + body.substring(0, Math.min(240, body.length())).replace('\n', ' '));
                }
            } catch (Throwable e) {
                Log.i("PossiDanmaku", "spider dm failed: " + e);
            }
        }
        if (!out.isEmpty()) return out;
        /* 兜底 1：B 站正片弹幕（免鉴权，按片名匹配条目后取对应集 XML；请求带游客 buvid Cookie） */
        try {
            List<DanmakuView.Item> bili = fetchBili(title, episode);
            if (bili != null && !bili.isEmpty()) {
                Log.i("PossiDanmaku", "bili dm ok title=" + title + " ep=" + episode + " count=" + bili.size());
                out.addAll(bili);
            } else {
                Log.i("PossiDanmaku", "bili dm empty title=" + title + " ep=" + episode);
            }
        } catch (Throwable e) {
            Log.i("PossiDanmaku", "bili dm failed: " + e);
        }
        if (!out.isEmpty()) return out;
        /* 兜底 2：用户自定义弹幕接口模板 */
        String custom = apiTemplate == null ? "" : apiTemplate.trim();
        if (!custom.isEmpty()) {
            try {
                List<DanmakuView.Item> fallback = fetch(videoUrl, title, custom);
                if (fallback != null && !fallback.isEmpty()) out.addAll(fallback);
            } catch (Throwable e) {
                Log.i("PossiDanmaku", "custom dm failed: " + e);
            }
        }
        return out;
    }

    /**
     * 多源联合加载（设置 · 高级 · 弹幕源 · 联合加载）。
     *
     * 跟上面 load() 的区别：load() 是「按顺序试，谁先有弹幕就用谁」；
     * 这里把所有启用的源都请求一遍再合并去重 —— 单个源片库没收录时，
     * 另一个源能补上，这才是「联合」的意义。
     *
     * apis 为空时退回内置候选列表。
     */
    public static void loadMulti(final String videoUrl, final String title,
                                 final List<String> apis, final Callback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<DanmakuView.Item> merged = new ArrayList<>();
                java.util.HashSet<String> seen = new java.util.HashSet<>();
                String err = null;
                List<String> list = (apis == null || apis.isEmpty())
                        ? java.util.Arrays.asList(CANDIDATES) : apis;
                for (int i = 0; i < list.size(); i++) {
                    try {
                        List<DanmakuView.Item> one = fetch(videoUrl, title, list.get(i));
                        if (one == null || one.isEmpty()) continue;
                        for (int j = 0; j < one.size(); j++) {
                            DanmakuView.Item it = one.get(j);
                            if (seen.add(it.time + "|" + it.text)) merged.add(it);
                        }
                    } catch (Throwable e) {
                        if (err == null) err = e.getMessage() == null ? e.toString() : e.getMessage();
                    }
                }
                java.util.Collections.sort(merged, new java.util.Comparator<DanmakuView.Item>() {
                    @Override
                    public int compare(DanmakuView.Item a, DanmakuView.Item b) {
                        return Long.compare(a.time, b.time);
                    }
                });
                final List<DanmakuView.Item> r = merged.isEmpty() ? null : merged;
                final String e2 = (r == null) ? (err == null ? "暂无弹幕" : err) : null;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onResult(r, e2);
                    }
                });
            }
        }, "possi-danmaku-multi").start();
    }

    private static List<DanmakuView.Item> fetch(String videoUrl, String title, String tpl) throws Exception {
        boolean byTitle = tpl.indexOf("{title}") >= 0;
        boolean byUrl = tpl.indexOf("{url}") >= 0;
        /* 没写占位符但长得像弹弹play 的（以 /api/v2 结尾），按标题匹配走 */
        if (!byTitle && !byUrl && tpl.indexOf("/api/v2") >= 0) byTitle = true;
        if (!byTitle && !byUrl) byUrl = true;

        if (byUrl && !byTitle) {
            String url = tpl.replace("{url}", URLEncoder.encode(videoUrl == null ? "" : videoUrl, "UTF-8"));
            return parseAny(get(url));
        }
        return fetchByTitle(tpl, title);
    }

    /**
     * 标题匹配：{base}/search/episodes?anime=xxx → 取第一个 episodeId → {base}/comment/{id}
     * 兼容弹弹play 的 {"success":true,"data":{"animes":[{"episodes":[{"episodeId":..}]}]}}
     */
    private static List<DanmakuView.Item> fetchByTitle(String tpl, String title) throws Exception {
        String name = title == null ? "" : title.trim();
        if (name.isEmpty()) return null;
        String base = tpl.replace("{title}", "");
        /* 去掉模板里残留的查询串，统一按 /api/v2 的路径拼 */
        int q = base.indexOf('?');
        if (q >= 0) base = base.substring(0, q);
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);

        String searchUrl = base + "/search/episodes?anime=" + URLEncoder.encode(name, "UTF-8");
        String body = get(searchUrl);
        long epId = firstEpisodeId(body);
        if (epId <= 0) return null;

        String cmUrl = base + "/comment/" + epId + "?withRelated=true&chConvert=1";
        return parseAny(get(cmUrl));
    }

    private static long firstEpisodeId(String body) {
        if (body == null) return 0;
        try {
            int s = body.indexOf('{');
            if (s < 0) return 0;
            JSONObject root = new JSONObject(body.substring(s, body.lastIndexOf('}') + 1));
            JSONObject data = root.optJSONObject("data");
            JSONArray animes = data == null ? null : data.optJSONArray("animes");
            if (animes != null) {
                for (int i = 0; i < animes.length(); i++) {
                    JSONObject a = animes.optJSONObject(i);
                    if (a == null) continue;
                    JSONArray eps = a.optJSONArray("episodes");
                    if (eps == null || eps.length() == 0) continue;
                    JSONObject e = eps.optJSONObject(0);
                    if (e == null) continue;
                    long id = e.optLong("episodeId", 0);
                    if (id > 0) return id;
                }
            }
            /* 少数实现直接把 episodes 挂在 data 上 */
            JSONArray eps2 = data == null ? null : data.optJSONArray("episodes");
            if (eps2 != null && eps2.length() > 0) {
                JSONObject e = eps2.optJSONObject(0);
                if (e != null) return e.optLong("episodeId", 0);
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static List<DanmakuView.Item> parseAny(String body) {
        if (body == null || body.trim().isEmpty()) return null;
        List<DanmakuView.Item> list = parseJson(body);
        if (list == null) list = parseXml(body);
        return list;
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(9000);
        c.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 8.0.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/62.0.3202.73 Safari/537.36");
        c.setRequestProperty("Accept", "application/json, text/plain, */*");
        c.setInstanceFollowRedirects(true);
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) {
            c.disconnect();
            throw new Exception("弹幕接口 HTTP " + code);
        }
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        c.disconnect();
        String charset = "UTF-8";
        String ct = c.getContentType();
        if (ct != null && ct.toLowerCase().contains("gbk")) charset = "GBK";
        return new String(bos.toByteArray(), charset);
    }

    private static List<DanmakuView.Item> parseJson(String body) {
        String s = body.trim();
        int start = s.indexOf('[');
        int objStart = s.indexOf('{');
        if (start < 0 && objStart < 0) return null;
        try {
            JSONArray arr = null;
            if (objStart >= 0 && (start < 0 || objStart < start)) {
                JSONObject o = new JSONObject(s.substring(objStart, s.lastIndexOf('}') + 1));
                String[] keys = {"data", "comments", "danmaku", "list", "result", "items"};
                for (String k : keys) {
                    JSONArray a = o.optJSONArray(k);
                    if (a != null) { arr = a; break; }
                }
                if (arr == null) {
                    JSONObject d = o.optJSONObject("data");
                    if (d != null) {
                        for (String k : keys) {
                            JSONArray a = d.optJSONArray(k);
                            if (a != null) { arr = a; break; }
                        }
                    }
                }
            } else {
                arr = new JSONArray(s.substring(start, s.lastIndexOf(']') + 1));
            }
            if (arr == null) return null;
            List<DanmakuView.Item> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                DanmakuView.Item it = parseOne(o);
                if (it != null) out.add(it);
            }
            return out.isEmpty() ? null : out;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 单条弹幕。弹弹play 用 p="12.5,1,25,16777215,..." + m="文字"，
     * 其它接口用 time/text/color 这类平铺字段 —— 两条路都认。
     */
    private static DanmakuView.Item parseOne(JSONObject o) {
        DanmakuView.Item it = new DanmakuView.Item();
        String p = o.optString("p", "");
        if (p != null && p.indexOf(',') > 0) {
            String[] parts = p.split(",");
            double t;
            try {
                t = Double.parseDouble(parts[0].trim());
            } catch (Exception e) {
                t = -1;
            }
            if (t >= 0) {
                it.time = (long) (t * 1000d);
                it.text = firstString(o, "m", "text", "msg", "content", "body");
                if (it.text == null || it.text.trim().isEmpty()) return null;
                long color = -1;
                if (parts.length >= 4) {
                    try { color = Long.parseLong(parts[3].trim()); } catch (Exception ignored) { }
                }
                it.color = color > 0 ? (int) (0xFF000000L | (color & 0xFFFFFFL)) : 0xFFFFFFFF;
                return it;
            }
        }
        it.text = firstString(o, "text", "m", "msg", "content", "body");
        if (it.text == null || it.text.trim().isEmpty()) return null;
        double t = firstDouble(o, "time", "t", "progress", "position", "start");
        /* 有的接口给秒，有的给毫秒 */
        it.time = (long) (t > 100000 ? t : t * 1000d);
        long color = (long) firstDouble(o, "color", "c", "colour");
        it.color = color > 0 ? (int) (0xFF000000L | (color & 0xFFFFFFL)) : 0xFFFFFFFF;
        return it;
    }

    /* ======================= B 站正片弹幕（免鉴权，源站失效时的兜底） ======================= */

    private static volatile String biliCookie = "";
    private static volatile long biliCookieAt = 0L;

    private static String biliGet(String url, String referer) throws Exception {
        String ck = biliCookie;
        if (ck.isEmpty() || System.currentTimeMillis() - biliCookieAt > 3600_000L) {
            try {
                String spi = httpGetText("https://api.bilibili.com/x/frontend/finger/spi", "https://www.bilibili.com/", "");
                JSONObject o = new JSONObject(spi);
                JSONObject d = o.optJSONObject("data");
                if (d != null) {
                    ck = "buvid3=" + d.optString("b_3", "") + "; buvid4=" + d.optString("b_4", "");
                    biliCookie = ck;
                    biliCookieAt = System.currentTimeMillis();
                }
            } catch (Throwable ignored) {
            }
        }
        return httpGetText(url, referer == null ? "https://www.bilibili.com/" : referer, ck);
    }

    private static String httpGetText(String url, String referer, String cookie) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
        c.setRequestProperty("Accept", "application/json, text/plain, */*");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        if (referer != null) c.setRequestProperty("Referer", referer);
        if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setInstanceFollowRedirects(true);
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) {
            c.disconnect();
            throw new Exception("HTTP " + code);
        }
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        String enc = c.getContentEncoding();
        c.disconnect();
        byte[] raw = bos.toByteArray();
        /* B 站弹幕 XML 即使请求 identity 也会以 deflate 压缩返回，Android 的 HttpURLConnection 不会自动解 deflate */
        if (enc != null && enc.toLowerCase().contains("deflate")) {
            raw = inflate(raw);
        } else if (enc != null && enc.toLowerCase().contains("gzip")) {
            try {
                GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(raw));
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                while ((n = gz.read(buf)) > 0) out.write(buf, 0, n);
                gz.close();
                raw = out.toByteArray();
            } catch (Throwable ignored) {
            }
        }
        return new String(raw, "UTF-8");
    }

    private static byte[] inflate(byte[] data) {
        for (int mode = 0; mode < 2; mode++) {
            try {
                Inflater inf = new Inflater(mode == 1);
                InflaterInputStream zis = new InflaterInputStream(new ByteArrayInputStream(data), inf);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = zis.read(buf)) > 0) out.write(buf, 0, n);
                zis.close();
                inf.end();
                if (out.size() > 0) return out.toByteArray();
            } catch (Throwable ignored) {
            }
        }
        return data;
    }

    private static String cleanBiliTitle(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("<[^>]+>", "").trim();
    }

    private static String normTitle(String raw) {
        if (raw == null) return "";
        String t = cleanBiliTitle(raw);
        t = t.replaceAll("[（(【\\[].*?[）)】\\]]", "");
        t = t.replaceAll("[^0-9A-Za-z\\u4e00-\\u9fff]", "");
        return t.toLowerCase();
    }

    private static int lcsLen(String a, String b) {
        int n = a.length(), m = b.length();
        if (n == 0 || m == 0) return 0;
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int i = 1; i <= n; i++) {
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                cur[j] = ca == b.charAt(j - 1) ? prev[j - 1] + 1 : Math.max(prev[j], cur[j - 1]);
            }
            int[] t = prev; prev = cur; cur = t;
            java.util.Arrays.fill(cur, 0);
        }
        return prev[m];
    }

    private static double titleScore(String queryNorm, String candNorm) {
        if (queryNorm.isEmpty() || candNorm.isEmpty()) return 0;
        if (queryNorm.equals(candNorm)) return 1.0;
        if (queryNorm.contains(candNorm) || candNorm.contains(queryNorm)) {
            return 0.86 + 0.1 * Math.min(queryNorm.length(), candNorm.length()) / Math.max(queryNorm.length(), candNorm.length());
        }
        int l = lcsLen(queryNorm, candNorm);
        return (double) l / Math.max(queryNorm.length(), candNorm.length());
    }

    private static List<DanmakuView.Item> fetchBili(String title, int episode) {
        String name = cleanBiliTitle(title);
        if (name.isEmpty()) return null;
        String qn = normTitle(name);
        if (qn.isEmpty()) return null;
        JSONObject best = null;
        double bestScore = 0;
        String[] types = {"media_ft", "media_bangumi"};
        for (String type : types) {
            try {
                String url = "https://api.bilibili.com/x/web-interface/search/type?search_type=" + type + "&keyword=" + URLEncoder.encode(name, "UTF-8");
                String body = biliGet(url, "https://www.bilibili.com/");
                JSONObject root = new JSONObject(body);
                if (root.optInt("code", -1) != 0) continue;
                JSONObject data = root.optJSONObject("data");
                JSONArray arr = data == null ? null : data.optJSONArray("result");
                if (arr == null) continue;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject r = arr.optJSONObject(i);
                    if (r == null) continue;
                    double sc = titleScore(qn, normTitle(cleanBiliTitle(r.optString("title", ""))));
                    if (sc > bestScore) { bestScore = sc; best = r; }
                }
            } catch (Throwable e) {
                Log.i("PossiDanmaku", "bili search " + type + " err: " + e);
            }
        }
        if (best == null || bestScore < 0.62) {
            Log.i("PossiDanmaku", "bili no match score=" + bestScore);
            return null;
        }
        long sid = best.optLong("season_id", 0);
        if (sid <= 0) sid = best.optLong("pgc_season_id", 0);
        if (sid <= 0) return null;
        long epId = 0, cid = 0;
        try {
            String sb = biliGet("https://api.bilibili.com/pgc/view/web/season?season_id=" + sid, "https://www.bilibili.com/");
            JSONObject sr = new JSONObject(sb);
            JSONObject res = sr.optJSONObject("result");
            if (res == null) return null;
            JSONArray eps = res.optJSONArray("episodes");
            if (eps != null && eps.length() > 0) {
                int idx = episode <= 1 ? 0 : (episode - 1);
                if (idx >= eps.length()) {
                    Log.i("PossiDanmaku", "bili ep out of range ep=" + episode + " total=" + eps.length());
                    return null;
                }
                JSONObject e = eps.optJSONObject(idx);
                if (e != null) {
                    epId = e.optLong("id", 0);
                    cid = e.optLong("cid", 0);
                }
            }
            if (cid <= 0) {
                JSONArray secs = res.optJSONArray("section");
                if (secs != null) for (int i = 0; i < secs.length() && cid <= 0; i++) {
                    JSONObject sec = secs.optJSONObject(i);
                    JSONArray se = sec == null ? null : sec.optJSONArray("episodes");
                    if (se == null) continue;
                    for (int j = 0; j < se.length(); j++) {
                        JSONObject e = se.optJSONObject(j);
                        if (e == null) continue;
                        String et = (e.optString("title", "") + " " + e.optString("long_title", "")).toLowerCase();
                        if (et.contains("pv") || et.contains("预告") || et.contains("花絮") || et.contains("特辑") || et.contains("幕后")) continue;
                        epId = e.optLong("id", 0);
                        cid = e.optLong("cid", 0);
                        break;
                    }
                }
            }
        } catch (Throwable e) {
            Log.i("PossiDanmaku", "bili season err: " + e);
        }
        if (cid <= 0) {
            Log.i("PossiDanmaku", "bili no main episode (only PV / not online) sid=" + sid);
            return null;
        }
        String referer = epId > 0 ? "https://www.bilibili.com/bangumi/play/ep" + epId : "https://www.bilibili.com/";
        String xml = null;
        try {
            xml = biliGet("https://api.bilibili.com/x/v1/dm/list.so?oid=" + cid, referer);
        } catch (Throwable e) {
            Log.i("PossiDanmaku", "bili dm api err: " + e);
        }
        if (xml == null || xml.indexOf("<d ") < 0) {
            try {
                xml = biliGet("https://comment.bilibili.com/" + cid + ".xml", referer);
            } catch (Throwable e) {
                Log.i("PossiDanmaku", "bili dm comment err: " + e);
            }
        }
        return parseXml(xml);
    }


    private static final Pattern XML_D = Pattern.compile(
            "<d\\s+p=\"([^\"]*)\"[^>]*>([\\s\\S]*?)</d>", Pattern.CASE_INSENSITIVE);

    private static List<DanmakuView.Item> parseXml(String body) {
        if (body.indexOf("<d ") < 0 && body.indexOf("<d\t") < 0) return null;
        List<DanmakuView.Item> out = new ArrayList<>();
        Matcher m = XML_D.matcher(body);
        while (m.find()) {
            String[] parts = m.group(1).split(",");
            if (parts.length < 1) continue;
            double t;
            try { t = Double.parseDouble(parts[0].trim()); } catch (Exception e) { continue; }
            DanmakuView.Item it = new DanmakuView.Item();
            it.time = (long) (t * 1000d);
            it.text = m.group(2).trim();
            if (it.text.isEmpty()) continue;
            long color = -1;
            if (parts.length >= 4) {
                try { color = Long.parseLong(parts[3].trim()); } catch (Exception ignored) { }
            }
            it.color = color > 0 ? (int) (0xFF000000L | (color & 0xFFFFFFL)) : 0xFFFFFFFF;
            out.add(it);
        }
        return out.isEmpty() ? null : out;
    }

    private static String firstString(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "");
            if (v != null && !v.isEmpty() && !"null".equals(v)) return v;
        }
        return null;
    }

    private static double firstDouble(JSONObject o, String... keys) {
        for (String k : keys) {
            if (!o.has(k)) continue;
            double v = o.optDouble(k, Double.NaN);
            if (!Double.isNaN(v)) return v;
        }
        return 0d;
    }
}
